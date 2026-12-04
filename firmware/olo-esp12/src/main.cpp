/*
 * OLO // ESP-12 companion firmware
 * by QuX Labs
 *
 * Hardware
 *   ESP8266EX (ESP-12E/F, 4 MB flash)
 *   SSD1306 128x64 I2C OLED, SDA = D2/GPIO4, SCL = D1/GPIO5, addr 0x3C or 0x3D
 *
 * Wireless
 *   First boot: SoftAP  SSID "OLO-ESP12"  password "olo12345"  IP 192.168.4.1
 *   Optional : serial command  WIFI <ssid>|<password>  saves credentials and reboots
 *              serial command  RESETWIFI            returns to SoftAP
 *
 * App protocol
 *   UDP  :4210  1,025-byte datagrams: [0]=0x01 live / 0x02 overlay, [1..1024]=SSD1306 page buffer
 *   POST /sync   application/x-www-form-urlencoded epoch,tz,temp,icon,steps,batt,chg
 *   POST /upload?name=...  raw .anim (QX header + frames), streamed to LittleFS
 *   POST /layout raw 16-byte layout.bin ("QX", version 1)
 *   GET  /status JSON {freeBytes,totalBytes,activeFace,files,firmware,ip}
 *   POST /ota    raw ESP8266 firmware image (starts with 0xE9), streamed to Update
 */

#include <Arduino.h>
#include <ESP8266WiFi.h>
#include <ESP8266mDNS.h>
#include <WiFiUdp.h>
#include <LittleFS.h>
#include <Updater.h>
#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>
#include <time.h>
#include <ArduinoOTA.h>

extern "C" {
#include <user_interface.h>
}

#ifndef OLO_FW_VERSION
#define OLO_FW_VERSION "1.0.0"
#endif

// ---------------------------------------------------------------------------
// Configuration
// ---------------------------------------------------------------------------

static const char *AP_SSID = "OLO-ESP12";
static const char *AP_PASS = "olo12345";
static const IPAddress AP_IP(192, 168, 4, 1);
static const IPAddress AP_MASK(255, 255, 255, 0);

static const uint16_t UDP_PORT = 4210;
static const int PIN_SDA = 4;  // D2
static const int PIN_SCL = 5;  // D1
static const int PIN_BUTTON = 14;  // D5 — single tactile button to GND, active-LOW

// LiPo + RT9080-33GJ5 power budgeting
static const float WIFI_TX_POWER_DBM = 8.5f;  // reduced TX power to prevent brownouts
static const uint32_t WAKE_HOLD_MS = 2000UL;  // hold GPIO14 this long to wake from Save Mode

// ---------------------------------------------------------------------------
// Globals
// ---------------------------------------------------------------------------

// Single push-button on GPIO14 (active-LOW).
bool buttonDown = false;
uint32_t buttonDownAtMs = 0;

// Save Mode: Wi-Fi is OFF, OLED shows minimal hint, only GPIO14 hold wakes.
bool saveMode = false;

// Developer OTA mode: animations + UDP paused, full RAM for /ota + ArduinoOTA.
bool devOtaMode = false;

// Wi-Fi master toggle (GPIO14 hold 2.5-4s). Independent of Save Mode.
bool wifiEnabled = true;

// Save Mode face cycling on short press.
uint8_t saveFace = 0; // 0=Saved GIF, 1=Modular Watch Face, 2=Static Art

// Save Mode idle tracking -> 1-minute light sleep.
uint32_t lastActivityMs = 0;

// RTC snapshot for advancing Unix time across light sleep.
uint32_t savedRtcTick = 0;
uint32_t savedUnixAtSleep = 0;
int32_t savedTzOffsetSec = 0;

// Saved .anim list for double-press cycling.
uint8_t animCycleIndex = 0;

// GPIO14 button timing.
uint32_t lastReleaseMs = 0;
uint8_t shortPressCount = 0;
bool hold10Fired = false;
bool progressShown = false;

static const uint32_t SHORT_MAX_MS = 500UL;
static const uint32_t DOUBLE_WINDOW_MS = 350UL;
static const uint32_t WIFI_TOGGLE_MIN_MS = 2500UL;
static const uint32_t WIFI_TOGGLE_MAX_MS = 4000UL;
static const uint32_t OTA_HOLD_MS = 10000UL;
static const uint32_t OTA_PROGRESS_START_MS = 5000UL;
static const uint32_t SAVE_IDLE_SLEEP_MS = 60000UL; // 1-minute light sleep

// ---------------------------------------------------------------------------
// Persistence: /state.bin + /layout.bin
// ---------------------------------------------------------------------------

struct OloState {
  uint32_t magic;        // 'OLST'
  uint32_t unixEpoch;
  int32_t tzOffsetSec;
  int16_t temp10;
  uint8_t weatherIcon;
  uint32_t steps;
  int8_t batt;
  uint8_t charging;
  char face[16];
  char anim[64];
  uint8_t syncValid;
  uint8_t reserved[7];
};



static const uint32_t MAX_ANIM_BYTES = 3000000UL;
static const uint32_t ANIM_HEADER = 6;
static const uint32_t FRAME_BYTES = 1024;
static const uint32_t LIVE_TIMEOUT_MS = 12000UL;

// ---------------------------------------------------------------------------
// Globals
// ---------------------------------------------------------------------------

Adafruit_SSD1306 display(128, 64, &Wire, -1, 400000UL, 400000UL);
bool displayOk = false;
uint8_t i2cAddress = 0;

WiFiServer httpServer(80);
WiFiUDP udp;

enum NetMode { NET_AP, NET_STA };
NetMode netMode = NET_AP;

// Last /sync payload
bool syncValid = false;
uint32_t syncEpoch = 0;
int32_t syncTz = 0;
int16_t syncTemp10 = 0;  // temperature in tenths of a degree C
uint8_t syncIcon = 0;
uint32_t syncSteps = 0;
int8_t syncBatt = -1;
bool syncCharging = false;
uint32_t syncAtMs = 0;

// Live UDP frame
uint8_t udpPacket[1025];
uint8_t liveFrame[FRAME_BYTES];
bool udpDirty = false;
bool liveMode = false;
uint32_t lastLiveMs = 0;
uint32_t lastFrameDrawMs = 0;

// Idle face
uint32_t lastIdleDraw = 0;
uint32_t lastSecond = 0xFFFFFFFFUL;

// Animation playback
File animFile;
bool animPlaying = false;
uint16_t animFrames = 0;
uint16_t animIndex = 0;
uint8_t animFps = 12;
uint8_t animFlags = 0;
uint32_t animNextMs = 0;

String activeFace = "dashboard";

// layout.bin state
uint8_t layoutBytes[16];
bool layoutValid = false;
uint8_t layoutContrast = 0xCF;

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

static size_t minSize(size_t a, size_t b) { return a < b ? a : b; }

static String ipText() {
  if (netMode == NET_AP) return WiFi.softAPIP().toString();
  return WiFi.localIP().toString();
}

static String netLabel() {
  return String(netMode == NET_AP ? "AP " : "STA ") + ipText();
}

static const char *weatherLabel(uint8_t icon) {
  static const char *names[8] = {"SUN", "CLOUD", "RAIN", "STORM", "SNOW", "FOG", "WIND", "MOON"};
  return names[icon & 0x07];
}

static void centerText(const String &text, uint8_t size, int16_t y) {
  int16_t x1 = 0, y1 = 0;
  uint16_t w = 0, h = 0;
  display.setTextSize(size);
  display.getTextBounds(text.c_str(), 0, 0, &x1, &y1, &w, &h);
  int16_t x = (128 - (int16_t)w) / 2 - x1;
  if (x < 0) x = 0;
  display.setCursor(x, y);
  display.print(text);
}

static String urlDecode(const String &in) {
  String out;
  out.reserve(in.length());
  for (size_t i = 0; i < in.length(); ++i) {
    char c = in[i];
    if (c == '+') {
      out += ' ';
    } else if (c == '%' && i + 2 < in.length()) {
      auto hex = [](char h) -> int {
        if (h >= '0' && h <= '9') return h - '0';
        if (h >= 'a' && h <= 'f') return h - 'a' + 10;
        if (h >= 'A' && h <= 'F') return h - 'A' + 10;
        return -1;
      };
      int hi = hex(in[i + 1]);
      int lo = hex(in[i + 2]);
      if (hi >= 0 && lo >= 0) {
        out += (char)((hi << 4) | lo);
        i += 2;
      } else {
        out += c;
      }
    } else {
      out += c;
    }
  }
  return out;
}

static String safeAnimationName(const String &rawQueryValue) {
  String s = urlDecode(rawQueryValue);
  int slash = s.lastIndexOf('/');
  int backslash = s.lastIndexOf('\\');
  if (backslash > slash) slash = backslash;
  if (slash >= 0) s = s.substring(slash + 1);
  if (s.endsWith(".anim")) s = s.substring(0, s.length() - 5);

  String out;
  out.reserve(40);
  for (size_t i = 0; i < s.length() && out.length() < 40; ++i) {
    char c = s[i];
    if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' ||
        c == '_' || c == '.') {
      out += c;
    } else if (c == ' ') {
      out += '_';
    }
  }
  if (!out.length()) out = "upload";
  return out;
}

static String jsonEscape(const String &s) {
  String out;
  for (size_t i = 0; i < s.length(); ++i) {
    char c = s[i];
    if (c == '"' || c == '\\') out += '\\';
    out += c;
  }
  return out;
}

static uint32_t currentEpoch() {
  if (!syncValid) return 0;
  return syncEpoch + (millis() - syncAtMs) / 1000UL;
}

static void saveState() {
  OloState st;
  memset(&st, 0, sizeof(st));
  st.magic = 0x4F4C5354UL; // 'OLST'
  st.unixEpoch = currentEpoch();
  st.tzOffsetSec = syncTz;
  st.temp10 = syncTemp10;
  st.weatherIcon = syncIcon;
  st.steps = syncSteps;
  st.batt = syncBatt;
  st.charging = syncCharging ? 1 : 0;
  st.syncValid = syncValid ? 1 : 0;
  strncpy(st.face, activeFace.c_str(), sizeof(st.face) - 1);
  // active anim path if playing
  strncpy(st.anim, animPlaying ? "studio" : "", sizeof(st.anim) - 1);
  File f = LittleFS.open("/state.bin", "w");
  if (f) { f.write((uint8_t*)&st, sizeof(st)); f.close(); }
}

static void loadState() {
  File f = LittleFS.open("/state.bin", "r");
  if (!f) return;
  OloState st;
  if (f.read((uint8_t*)&st, sizeof(st)) == sizeof(st) && st.magic == 0x4F4C5354UL) {
    syncEpoch = st.unixEpoch;
    syncTz = st.tzOffsetSec;
    syncTemp10 = st.temp10;
    syncIcon = st.weatherIcon;
    syncSteps = st.steps;
    syncBatt = st.batt;
    syncCharging = st.charging != 0;
    syncValid = st.syncValid != 0;
    syncAtMs = millis();
    if (st.face[0]) activeFace = String(st.face);
    Serial.printf("[state] restored epoch=%lu tz=%ld face=%s sync=%u\n",
                  (unsigned long)syncEpoch, (long)syncTz, st.face, syncValid ? 1 : 0);
  }
  f.close();
}

// ---------------------------------------------------------------------------
// RTC time advancement across light sleep (ESP8266 system RTC keeps counting)
// ---------------------------------------------------------------------------

static uint32_t rtcSeconds() {
  uint32_t cali = system_rtc_clock_cali_proc(); // ~us per tick * 1000
  uint64_t ticks = system_get_rtc_time();
  if (cali == 0) return 0;
  return (uint32_t)((ticks * (uint64_t)cali) / 1000000ULL);
}

static void snapshotForSleep() {
  savedRtcTick = system_get_rtc_time();
  savedUnixAtSleep = currentEpoch();
  savedTzOffsetSec = syncTz;
}

static void advanceTimeOnWake() {
  uint32_t cali = system_rtc_clock_cali_proc();
  uint32_t nowRtc = system_get_rtc_time();
  if (cali == 0 || nowRtc < savedRtcTick) return;
  uint32_t elapsedSec = (uint32_t)(((uint64_t)(nowRtc - savedRtcTick) * cali) / 1000000ULL);
  if (syncValid) {
    syncEpoch = savedUnixAtSleep + elapsedSec;
    syncAtMs = millis();
  }
  lastIdleDraw = 0;
}

// ---------------------------------------------------------------------------
// Display
// ---------------------------------------------------------------------------

static const uint8_t CONTRAST_FLOOR = 0x40;   // never let contrast hit 0x00 -> black panel
static const uint8_t CONTRAST_DEFAULT = 0xCF; // safe default
static void applyContrast(uint8_t value) {
  uint8_t v = value < CONTRAST_FLOOR ? CONTRAST_FLOOR : value;
  layoutContrast = v;
  if (!displayOk) return;
  display.ssd1306_command(SSD1306_SETCONTRAST);
  display.ssd1306_command(v);
}

// 9-clock SCL bus-clear + STOP to release a slave whose SDA is stuck LOW after reset.
// fwd
static void i2cBusClear();

// 9-clock SCL bus-clear + STOP. Only run when SDA is stuck LOW after reset;
// pulsing SCL on a healthy bus can disturb the panel on ESP8266.
static void i2cBusClearIfNeeded() {
  pinMode(PIN_SDA, INPUT_PULLUP);
  delayMicroseconds(10);
  if (digitalRead(PIN_SDA) == HIGH) return; // SDA not stuck LOW; nothing to clear
  i2cBusClear();
}

static void i2cBusClear() {
  pinMode(PIN_SDA, INPUT_PULLUP);
  pinMode(PIN_SCL, OUTPUT);
  digitalWrite(PIN_SCL, HIGH);
  delayMicroseconds(10);
  for (int i = 0; i < 9; i++) {
    digitalWrite(PIN_SCL, LOW); delayMicroseconds(5);
    digitalWrite(PIN_SCL, HIGH); delayMicroseconds(5);
  }
  // STOP condition: SDA low -> high while SCL high.
  pinMode(PIN_SDA, OUTPUT);
  digitalWrite(PIN_SDA, LOW); delayMicroseconds(5);
  digitalWrite(PIN_SCL, HIGH); delayMicroseconds(5);
  digitalWrite(PIN_SDA, HIGH); delayMicroseconds(5);
  pinMode(PIN_SDA, INPUT_PULLUP);
  pinMode(PIN_SCL, INPUT_PULLUP);
  delayMicroseconds(10);
}

static bool probeI2c(uint8_t addr) {
  Wire.beginTransmission(addr);
  return Wire.endTransmission() == 0;
}

static bool initDisplay() {
  delay(120); // let OLED rail stabilize after power-up / reset
  i2cBusClearIfNeeded();
  Wire.begin(PIN_SDA, PIN_SCL);
  Wire.setClock(100000); // probe + init at 100 kHz first

  i2cAddress = 0;
  const uint8_t candidates[2] = {0x3C, 0x3D};
  for (int attempt = 0; attempt < 3 && !i2cAddress; attempt++) {
    if (attempt > 0) { delay(50); i2cBusClearIfNeeded(); Wire.begin(PIN_SDA, PIN_SCL); Wire.setClock(100000); }
    for (uint8_t a : candidates) {
      if (probeI2c(a)) { i2cAddress = a; break; }
    }
  }
  Serial.printf("[oled] probe 0x3C=%d 0x3D=%d\n", probeI2c(0x3C) ? 1 : 0, probeI2c(0x3D) ? 1 : 0);
  if (!i2cAddress) {
    Serial.println(F("[oled] no SSD1306 found on 0x3C/0x3D"));
    return false;
  }

  // init the panel at 100 kHz
  if (!display.begin(SSD1306_SWITCHCAPVCC, i2cAddress, true, false)) {
    Serial.println(F("[oled] SSD1306 begin failed"));
    return false;
  }

  // Step up to 400 kHz; verify ACK; fall back to 100 kHz if the panel NACKs.
  Wire.setClock(400000);
  if (!probeI2c(i2cAddress)) {
    Wire.setClock(100000);
    Serial.println(F("[oled] 400kHz NACK, falling back to 100kHz"));
  }

  display.setRotation(0);
  display.dim(false);
  display.ssd1306_command(SSD1306_DISPLAYON); // explicitly un-blank
  display.clearDisplay();
  display.display();
  applyContrast(CONTRAST_DEFAULT);             // safe contrast floor + default 0xCF
  Serial.printf("[oled] SSD1306 ready at 0x%02X @ %lu kHz\n", i2cAddress,
                (unsigned long)(probeI2c(i2cAddress) ? 400UL : 100UL));
  return true;
}

static void drawBattery(int8_t pct, bool charging) {
  const int x = 104;
  const int y = 2;
  display.drawRect(x, y, 20, 9, SSD1306_WHITE);
  display.fillRect(x + 20, y + 3, 2, 3, SSD1306_WHITE);
  int fill = pct < 0 ? 0 : (pct > 100 ? 100 : pct);
  int w = (fill * 16) / 100;
  if (w > 0) display.fillRect(x + 2, y + 2, w, 5, SSD1306_WHITE);
  if (charging) {
    display.drawLine(x + 9, y + 1, x + 9, y + 7, SSD1306_BLACK);
    display.drawLine(x + 6, y + 4, x + 12, y + 4, SSD1306_BLACK);
  }
}

// ---------------------------------------------------------------------------
// Premium 2.8-second product boot animation @ 30 FPS (procedural, minimal flash)
// ---------------------------------------------------------------------------
//   0.00-0.55s : crisp center pixel ignites and eases out horizontally into a glowing baseline divider
//   0.55-1.35s : OLO wordmark smoothly reveals (left-to-right wipe)
//   1.35-2.00s : "by QuX Labs" appears bottom-right
//   2.00-2.80s : clean hold with a subtle accent pulse before the dashboard
// ---------------------------------------------------------------------------

static float easeOut(float t) { if (t < 0) t = 0; if (t > 1) t = 1; return 1.0f - (1.0f - t) * (1.0f - t); }
static float clamp01(float t) { if (t < 0) t = 0; if (t > 1) t = 1; return t; }

static void runBootAnimation() {
  if (!displayOk) return;
  const int totalFrames = (int)(2.8f * 30.0f);  // ~84 frames at 30 FPS
  const uint16_t frameDelayMs = 1000 / 30;
  uint8_t *buf = display.getBuffer();

  for (int f = 0; f < totalFrames; ++f) {
    float t = (float)f / (float)(totalFrames - 1);
    memset(buf, 0, 1024);

    // ---- Phase 1 (0.00-0.55s): center pixel ignites -> horizontal baseline divider ----
    float p1 = clamp01(t / 0.196f);  // 0.55/2.8
    int cx = 64;
    int cy = 32;
    int dividerY = 44;
    float spread = easeOut(p1);
    int left = cx - (int)(spread * 56);
    int right = cx + (int)(spread * 56);
    if (left < 0) left = 0;
    if (right > 127) right = 127;
    // glowing baseline divider
    if (left <= right) {
      display.drawFastHLine(left, dividerY, right - left + 1, SSD1306_WHITE);
    }
    // center pixel "ignition"
    display.drawPixel(cx, cy, SSD1306_WHITE);
    if (p1 > 0.3f) display.drawPixel(cx, dividerY, SSD1306_WHITE);

    // ---- Phase 2 (0.55-1.35s): OLO wordmark smoothly reveals ----
    float p2 = clamp01((t - 0.196f) / (0.285f));  // (0.55..1.35)/2.8
    if (p2 > 0.0f) {
      display.setTextSize(4);
      display.setTextColor(SSD1306_WHITE);
      // measure OLO at size 4
      int16_t bx, by; uint16_t bw, bh;
      display.getTextBounds("OLO", 0, 0, &bx, &by, &bw, &bh);
      int ox = (128 - (int16_t)bw) / 2 - bx;
      int oy = 12;
      int revealX = ox + (int)(easeOut(p2) * (int16_t)bw);
      // clip reveal: draw full text, then clear right side
      display.setCursor(ox, oy);
      display.print("OLO");
      // erase unrevealed region on the right
      int clearFrom = revealX;
      if (clearFrom < ox + (int16_t)bw) {
        int eraseW = ox + (int16_t)bw - clearFrom;
        if (eraseW > 0) display.fillRect(clearFrom, oy, eraseW, bh, SSD1306_BLACK);
      }
    }

    // ---- Phase 3 (1.35-2.00s): by QuX Labs bottom-right ----
    float p3 = clamp01((t - 0.482f) / (0.231f));  // (1.35..2.0)/2.8
    if (p3 > 0.0f) {
      display.setTextSize(1);
      display.setTextColor(SSD1306_WHITE);
      const char *credit = "by QuX Labs";
      int16_t bx, by; uint16_t bw, bh;
      display.getTextBounds(credit, 0, 0, &bx, &by, &bw, &bh);
      int creditX = 127 - (int16_t)bw - bx;
      int creditY = 63 - (int16_t)bh - by;
      // fade-in via scanline reveal from bottom-right
      int revealY = creditY + (int16_t)bh - (int)(easeOut(p3) * (int16_t)bh);
      display.setCursor(creditX, creditY);
      display.print(credit);
      if (revealY > creditY) display.fillRect(creditX, creditY, bw + 2, revealY - creditY, SSD1306_BLACK);
    }

    // ---- Phase 4 (2.00-2.80s): hold + subtle accent pulse ----
    float p4 = clamp01((t - 0.714f) / (0.286f));  // 2.0/2.8..1
    if (p4 > 0.0f && dividerY < 64) {
      // gentle pulse on the divider
      int pulse = (f % 12) < 6 ? 1 : 0;
      if (pulse) display.drawFastHLine(left, dividerY, right - left + 1, SSD1306_WHITE);
    }

    display.display();
    delay(frameDelayMs);
    yield();
  }

  // Settle on a clean OLO + by QuX Labs hold for the last frame.
  display.clearDisplay();
  centerText("OLO", 4, 10);
  display.setTextSize(1);
  int16_t bx, by; uint16_t bw, bh;
  display.getTextBounds("by QuX Labs", 0, 0, &bx, &by, &bw, &bh);
  display.setCursor(127 - (int16_t)bw - bx, 63 - (int16_t)bh - by);
  display.print("by QuX Labs");
  display.display();
}

// Kept for compatibility; the product boot animation supersedes it.
static void showSplash() {
  runBootAnimation();
}

static void drawIdle() {
  if (!displayOk) return;
  lastIdleDraw = millis();
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);

  if (!syncValid) {
    centerText("OLO", 4, 8);
    centerText("by QuX Labs", 1, 36);
    centerText("waiting for /sync", 1, 47);
    display.setCursor(0, 56);
    display.setTextSize(1);
    display.print(netLabel());
    display.display();
    return;
  }

  uint32_t local = currentEpoch() + (int32_t)syncTz;
  time_t t = (time_t)local;
  struct tm tmv;
  gmtime_r(&t, &tmv);

  char hm[8];
  strftime(hm, sizeof(hm), "%H:%M", &tmv);
  display.setTextSize(2);
  display.setCursor(0, 0);
  display.print(hm);

  drawBattery(syncBatt, syncCharging);
  if (syncBatt >= 0) {
    display.setTextSize(1);
    display.setCursor(86, 3);
    display.print((int)syncBatt);
  }

  char dateLine[16];
  strftime(dateLine, sizeof(dateLine), "%a %d %b", &tmv);
  display.setTextSize(1);
  display.setCursor(0, 18);
  display.print(dateLine);

  display.drawFastHLine(0, 28, 128, SSD1306_WHITE);

  int tempAbs = syncTemp10 < 0 ? -syncTemp10 : syncTemp10;
  display.setCursor(0, 31);
  if (syncTemp10 < 0) display.print('-');
  display.print(tempAbs / 10);
  display.print('.');
  display.print(tempAbs % 10);
  display.print('C');
  display.print(' ');
  display.print(weatherLabel(syncIcon));

  display.setCursor(0, 42);
  display.print(F("STEPS "));
  display.print((unsigned long)syncSteps);

  display.setCursor(0, 53);
  display.print(netLabel());

  display.display();
}

static void drawConnecting() {
  if (!displayOk) return;
  display.clearDisplay();
  centerText("OLO", 4, 10);
  centerText("joining Wi-Fi", 1, 40);
  centerText("please wait", 1, 51);
  display.display();
}

// ---------------------------------------------------------------------------
// Animation playback
// ---------------------------------------------------------------------------

static void stopAnimPlayback() {
  if (animFile) animFile.close();
  animPlaying = false;
  animFrames = 0;
  animIndex = 0;
}

static bool startAnimPlayback(const String &path) {
  stopAnimPlayback();
  animFile = LittleFS.open(path, "r");
  if (!animFile) return false;
  uint8_t h[ANIM_HEADER];
  if (animFile.read(h, ANIM_HEADER) != ANIM_HEADER) {
    stopAnimPlayback();
    return false;
  }
  if (h[0] != 'Q' || h[1] != 'X') {
    stopAnimPlayback();
    return false;
  }
  animFrames = (uint16_t)h[2] | ((uint16_t)h[3] << 8);
  animFps = h[4] == 0 ? 12 : h[4];
  animFlags = h[5];
  if (!animFrames) {
    stopAnimPlayback();
    return false;
  }
  animIndex = 0;
  animNextMs = millis();
  animPlaying = true;
  activeFace = "studio";
  return true;
}

// Replay the last successfully uploaded animation after a reboot.
static void resumeLastAnimation() {
  File f = LittleFS.open("/last.txt", "r");
  if (!f) return;
  String path = f.readStringUntil('\n');
  f.close();
  path.trim();
  if (path.length() && LittleFS.exists(path)) {
    if (startAnimPlayback(path)) {
      Serial.printf("[anim] resumed %s (%u frames @ %u fps)\n", path.c_str(), animFrames, animFps);
      lastIdleDraw = 0;
    }
  }
}

static void serviceAnimation() {
  if (!animPlaying || !displayOk) return;
  if ((int32_t)(millis() - animNextMs) < 0) return;
  uint32_t offset = ANIM_HEADER + (uint32_t)animIndex * FRAME_BYTES;
  if (!animFile.seek(offset, SeekSet)) {
    stopAnimPlayback();
    lastIdleDraw = 0;
    return;
  }
  int n = animFile.read(display.getBuffer(), FRAME_BYTES);
  if (n != (int)FRAME_BYTES) {
    stopAnimPlayback();
    lastIdleDraw = 0;
    return;
  }
  display.display();
  animIndex++;
  if (animIndex >= animFrames) {
    if (animFlags & 0x01) {
      animIndex = 0;
    } else {
      stopAnimPlayback();
      activeFace = "dashboard";
      lastIdleDraw = 0;
      return;
    }
  }
  uint16_t fps = animFps < 1 ? 1 : animFps;
  animNextMs = millis() + (1000UL / fps);
}

// ---------------------------------------------------------------------------
// LittleFS + layout
// ---------------------------------------------------------------------------

static void initFilesystem() {
  LittleFSConfig cfg;
  cfg.setAutoFormat(true);
  LittleFS.setConfig(cfg);
  if (!LittleFS.begin()) {
    Serial.println(F("[fs] LittleFS mount failed"));
    return;
  }
  LittleFS.mkdir("/anim");
  FSInfo bootInfo;
  if (LittleFS.info(bootInfo)) {
    Serial.printf("[fs] LittleFS ready: %u / %u bytes used\n", (unsigned)bootInfo.usedBytes,
                  (unsigned)bootInfo.totalBytes);
  }

  File f = LittleFS.open("/layout.bin", "r");
  if (f && f.size() >= 16) {
    if (f.read(layoutBytes, 16) == 16 && layoutBytes[0] == 'Q' && layoutBytes[1] == 'X') {
      layoutValid = true;
      layoutContrast = layoutBytes[7];
      applyContrast(layoutContrast);
    }
  }
  if (f) f.close();
}

static bool saveLayout(const uint8_t *data, size_t len) {
  if (len < 16) return false;
  File f = LittleFS.open("/layout.bin", "w");
  if (!f) return false;
  size_t written = f.write(data, 16);
  f.close();
  if (written != 16) return false;
  memcpy(layoutBytes, data, 16);
  layoutValid = true;
  layoutContrast = layoutBytes[7];
  applyContrast(layoutContrast);
  saveState(); // persist face/widget changes
  return true;
}

// ---------------------------------------------------------------------------
// HTTP plumbing
// ---------------------------------------------------------------------------

struct HttpRequest {
  String method;
  String target;
  String path;
  String query;
  String contentType;
  size_t contentLength = 0;
};

static bool waitAvailable(WiFiClient &client, uint32_t timeoutMs) {
  uint32_t start = millis();
  while (client.connected() && !client.available()) {
    if (millis() - start > timeoutMs) return false;
    delay(1);
    yield();
  }
  return client.available() > 0;
}

static bool readRequest(WiFiClient &client, HttpRequest &req) {
  if (!waitAvailable(client, 3000)) return false;

  String line = client.readStringUntil('\n');
  line.trim();
  int retry = 0;
  while (line.isEmpty() && retry++ < 3) {
    line = client.readStringUntil('\n');
    line.trim();
  }
  int sp1 = line.indexOf(' ');
  int sp2 = line.indexOf(' ', sp1 + 1);
  if (sp1 <= 0 || sp2 <= sp1) return false;
  req.method = line.substring(0, sp1);
  req.target = line.substring(sp1 + 1, sp2);
  int q = req.target.indexOf('?');
  if (q >= 0) {
    req.path = req.target.substring(0, q);
    req.query = req.target.substring(q + 1);
  } else {
    req.path = req.target;
    req.query = "";
  }

  while (true) {
    if (!waitAvailable(client, 3000)) break;
    String header = client.readStringUntil('\n');
    header.trim();
    if (header.isEmpty()) break;
    int colon = header.indexOf(':');
    if (colon <= 0) continue;
    String key = header.substring(0, colon);
    key.trim();
    String value = header.substring(colon + 1);
    value.trim();
    if (key.equalsIgnoreCase("Content-Length")) {
      req.contentLength = (size_t)value.toInt();
    } else if (key.equalsIgnoreCase("Content-Type")) {
      req.contentType = value;
    }
  }
  return true;
}

static void sendResponse(WiFiClient &client, int code, const char *type, const String &body) {
  const char *reason = "OK";
  switch (code) {
    case 200: reason = "OK"; break;
    case 204: reason = "No Content"; break;
    case 400: reason = "Bad Request"; break;
    case 404: reason = "Not Found"; break;
    case 405: reason = "Method Not Allowed"; break;
    case 413: reason = "Payload Too Large"; break;
    case 500: reason = "Internal Server Error"; break;
    default: reason = "OK"; break;
  }
  client.print(F("HTTP/1.1 "));
  client.print(code);
  client.print(' ');
  client.print(reason);
  client.print(F("\r\nContent-Type: "));
  client.print(type);
  client.print(F("\r\nContent-Length: "));
  client.print((unsigned int)body.length());
  client.print(F("\r\nConnection: close\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\n\r\n"));
  if (body.length()) client.print(body);
}

static void sendText(WiFiClient &client, int code, const char *text) {
  sendResponse(client, code, "text/plain; charset=utf-8", String(text));
}

static bool drainBody(WiFiClient &client, size_t len) {
  uint8_t buf[256];
  uint32_t last = millis();
  while (len > 0) {
    int avail = client.available();
    if (avail > 0) {
      size_t want = minSize((size_t)avail, minSize(sizeof(buf), len));
      int n = client.read(buf, want);
      if (n > 0) {
        len -= (size_t)n;
        last = millis();
      }
    } else {
      if (!client.connected() || millis() - last > 5000) return false;
      delay(1);
      yield();
    }
  }
  return true;
}

static bool readFixed(WiFiClient &client, size_t len, uint8_t *dst, size_t cap, size_t &got) {
  got = 0;
  uint32_t last = millis();
  while (got < len) {
    int avail = client.available();
    if (avail > 0) {
      size_t room = cap > got ? cap - got : 0;
      if (!room) return drainBody(client, len - got);
      size_t want = minSize((size_t)avail, minSize(room, len - got));
      int n = client.read(dst + got, want);
      if (n > 0) {
        got += (size_t)n;
        last = millis();
      }
    } else {
      if (!client.connected() || millis() - last > 5000) return false;
      delay(1);
      yield();
    }
  }
  return true;
}

static bool streamToFile(WiFiClient &client, size_t len, File &file, size_t &written) {
  uint8_t buf[512];
  written = 0;
  uint32_t last = millis();
  while (written < len) {
    int avail = client.available();
    if (avail > 0) {
      size_t want = minSize((size_t)avail, minSize(sizeof(buf), len - written));
      int n = client.read(buf, want);
      if (n > 0) {
        if (file.write(buf, (size_t)n) != (size_t)n) return false;
        written += (size_t)n;
        last = millis();
      }
    } else {
      if (!client.connected() || millis() - last > 12000) return false;
      delay(1);
      yield();
    }
  }
  return true;
}

static bool streamToUpdate(WiFiClient &client, size_t len, size_t &written) {
  uint8_t buf[512];
  written = 0;
  uint32_t last = millis();
  while (written < len) {
    int avail = client.available();
    if (avail > 0) {
      size_t want = minSize((size_t)avail, minSize(sizeof(buf), len - written));
      int n = client.read(buf, want);
      if (n > 0) {
        if (Update.write(buf, (size_t)n) != (size_t)n) return false;
        written += (size_t)n;
        last = millis();
      }
    } else {
      if (!client.connected() || millis() - last > 12000) return false;
      delay(1);
      yield();
    }
  }
  return true;
}

// ---------------------------------------------------------------------------
// HTTP handlers
// ---------------------------------------------------------------------------

static void sendStatus(WiFiClient &client) {
  FSInfo info;
  if (!LittleFS.info(info)) {
    info.totalBytes = 0;
    info.usedBytes = 0;
  }
  unsigned long total = (unsigned long)info.totalBytes;
  unsigned long used = (unsigned long)info.usedBytes;
  unsigned long freeBytes = total > used ? total - used : 0;

  String json;
  json.reserve(512);
  json += F("{\"freeBytes\":");
  json += String(freeBytes);
  json += F(",\"totalBytes\":");
  json += String(total);
  json += F(",\"activeFace\":\"");
  json += activeFace;
  json += F("\",\"files\":[");
  bool first = true;
  Dir dir = LittleFS.openDir("/anim");
  while (dir.next()) {
    if (!dir.isFile()) continue;
    String name = dir.fileName();
    if (!name.endsWith(".anim")) continue;
    if (!first) json += ',';
    json += '"';
    json += jsonEscape(name);
    json += '"';
    first = false;
  }
  json += F("],\"firmware\":\"OLO-FW ");
  json += OLO_FW_VERSION;
  json += F("\",\"ip\":\"");
  json += ipText();
  json += F("\"}");
  sendResponse(client, 200, "application/json", json);
}

static void handleSync(WiFiClient &client, const HttpRequest &req) {
  if (req.contentLength == 0 || req.contentLength > 512) {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 413, "sync body too large");
    return;
  }
  uint8_t buf[513];
  size_t got = 0;
  if (!readFixed(client, req.contentLength, buf, 512, got)) {
    sendText(client, 400, "sync body incomplete");
    return;
  }
  buf[got] = 0;
  String body((char *)buf);

  auto param = [&body](const char *key) -> String {
    String needle = String(key) + '=';
    int start = 0;
    while ((start = body.indexOf(needle, start)) >= 0) {
      if (start == 0 || body[start - 1] == '&') {
        int end = body.indexOf('&', start);
        if (end < 0) end = body.length();
        return urlDecode(body.substring(start + needle.length(), end));
      }
      start += needle.length();
    }
    return String();
  };

  String epoch = param("epoch");
  String tz = param("tz");
  if (epoch.length()) syncEpoch = (uint32_t)epoch.toInt();
  if (tz.length()) syncTz = (int32_t)tz.toInt();
  String temp = param("temp");
  if (temp.length()) syncTemp10 = (int16_t)(temp.toFloat() * 10.0f);
  String icon = param("icon");
  if (icon.length()) syncIcon = (uint8_t)constrain(icon.toInt(), 0, 7);
  String steps = param("steps");
  if (steps.length()) syncSteps = (uint32_t)steps.toInt();
  String batt = param("batt");
  if (batt.length()) syncBatt = (int8_t)constrain(batt.toInt(), 0, 100);
  syncCharging = param("chg") == "1";

  syncValid = true;
  syncAtMs = millis();
  if (!liveMode) lastIdleDraw = 0;
  activeFace = "dashboard";
  saveState(); // persist on /sync
  Serial.printf("[sync] epoch=%lu tz=%ld temp=%dC steps=%lu batt=%d chg=%d\n",
                (unsigned long)syncEpoch, (long)syncTz, (int)syncTemp10 / 10,
                (unsigned long)syncSteps, (int)syncBatt, syncCharging ? 1 : 0);
  sendResponse(client, 200, "application/json", F("{\"ok\":true}"));
}

static void handleLayout(WiFiClient &client, const HttpRequest &req) {
  if (req.contentLength < 16) {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 400, "layout needs 16 bytes");
    return;
  }
  uint8_t buf[64];
  size_t got = 0;
  if (!readFixed(client, req.contentLength, buf, sizeof(buf), got)) {
    sendText(client, 400, "layout body incomplete");
    return;
  }
  if (got < 16 || buf[0] != 'Q' || buf[1] != 'X' || buf[2] != 1) {
    sendText(client, 400, "bad layout magic/version");
    return;
  }
  if (!saveLayout(buf, 16)) {
    sendText(client, 500, "layout save failed");
    return;
  }
  activeFace = "customizer";
  lastIdleDraw = 0;
  Serial.printf("[layout] saved contrast=%u font=%u\n", layoutBytes[7], layoutBytes[4]);
  sendResponse(client, 200, "application/json", F("{\"ok\":true}"));
}

static void handleUpload(WiFiClient &client, const HttpRequest &req) {
  if (req.contentLength < ANIM_HEADER + FRAME_BYTES || req.contentLength > MAX_ANIM_BYTES) {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 413, "animation size out of range");
    return;
  }

  String queryName;
  int namePos = req.query.indexOf("name=");
  if (namePos >= 0) {
    int end = req.query.indexOf('&', namePos);
    queryName = req.query.substring(namePos + 5, end < 0 ? req.query.length() : end);
  }
  String base = safeAnimationName(queryName);
  String finalPath = String("/anim/") + base + ".anim";
  String tempPath = F("/anim/~upload.tmp");

  stopAnimPlayback();
  LittleFS.remove(tempPath);
  File file = LittleFS.open(tempPath, "w");
  if (!file) {
    drainBody(client, req.contentLength);
    sendText(client, 500, "cannot open animation file");
    return;
  }
  size_t written = 0;
  bool ok = streamToFile(client, req.contentLength, file, written);
  file.close();
  if (!ok || written != req.contentLength) {
    LittleFS.remove(tempPath);
    sendText(client, 400, "animation upload incomplete");
    return;
  }

  File check = LittleFS.open(tempPath, "r");
  uint8_t h[ANIM_HEADER] = {0};
  bool valid = false;
  uint16_t frames = 0;
  uint8_t fps = 0;
  if (check) {
    if (check.read(h, ANIM_HEADER) == ANIM_HEADER && h[0] == 'Q' && h[1] == 'X') {
      frames = (uint16_t)h[2] | ((uint16_t)h[3] << 8);
      fps = h[4];
      size_t expected = ANIM_HEADER + (size_t)frames * FRAME_BYTES;
      valid = frames > 0 && expected == written;
    }
    check.close();
  }
  if (!valid) {
    LittleFS.remove(tempPath);
    sendText(client, 400, "invalid .anim file");
    return;
  }

  LittleFS.remove(finalPath);
  if (!LittleFS.rename(tempPath, finalPath)) {
    LittleFS.remove(tempPath);
    sendText(client, 500, "cannot commit animation");
    return;
  }

  File last = LittleFS.open("/last.txt", "w");
  if (last) {
    last.print(finalPath);
    last.close();
  }

  activeFace = "studio";
  startAnimPlayback(finalPath);
  Serial.printf("[upload] %s (%u frames @ %u fps)\n", finalPath.c_str(), frames, fps);

  String json = F("{\"ok\":true,\"name\":\"");
  json += jsonEscape(base);
  json += F("\",\"frames\":");
  json += String(frames);
  json += F(",\"fps\":");
  json += String(fps);
  json += '}';
  sendResponse(client, 200, "application/json", json);
}

static int readByteWithTimeout(WiFiClient &client, uint32_t timeoutMs) {
  uint32_t start = millis();
  while (!client.available()) {
    if (!client.connected() || millis() - start > timeoutMs) return -1;
    delay(1);
    yield();
  }
  return client.read();
}

static void handleOta(WiFiClient &client, const HttpRequest &req) {
  if (req.contentLength < 1024) {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 400, "firmware body too small");
    return;
  }
  int first = readByteWithTimeout(client, 5000);
  if (first < 0) {
    sendText(client, 400, "firmware body missing");
    return;
  }
  // ESP8266 firmware images begin with 0xE9. This also protects against
  // accidentally flashing the Android app's 96 KB demo blob.
  if (first != 0xE9) {
    drainBody(client, req.contentLength - 1);
    sendText(client, 400, "not an ESP8266 firmware image (expected 0xE9)");
    Serial.println(F("[ota] rejected: bad magic"));
    return;
  }
  if (!Update.begin((size_t)req.contentLength)) {
    drainBody(client, req.contentLength - 1);
    Serial.print(F("[ota] begin failed: "));
    Update.printError(Serial);
    sendText(client, 500, "OTA begin failed");
    return;
  }

  size_t written = 0;
  bool ok = Update.write((uint8_t *)&first, 1) == 1;
  if (ok) ok = streamToUpdate(client, req.contentLength - 1, written);
  size_t totalWritten = written + 1;
  if (!ok || totalWritten != req.contentLength) {
    Update.end(false);
    Serial.println(F("[ota] transfer incomplete"));
    sendText(client, 400, "firmware transfer incomplete");
    return;
  }
  if (!Update.end(true) || !Update.isFinished()) {
    Serial.print(F("[ota] finish failed: "));
    Update.printError(Serial);
    sendText(client, 500, "OTA install failed");
    return;
  }

  Serial.printf("[ota] installed %u bytes, rebooting\n", (unsigned)totalWritten);
  activeFace = "ota";
  sendText(client, 200, "OTA OK, rebooting");
  client.flush();
  delay(600);
  ESP.restart();
}

static void sendIndex(WiFiClient &client) {
  FSInfo info;
  LittleFS.info(info);
  unsigned long freeBytes = info.totalBytes > info.usedBytes ? info.totalBytes - info.usedBytes : 0;
  String html;
  html.reserve(900);
  html += F("<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
            "<body style='background:#000;color:#7CE8FF;font-family:monospace;padding:18px'>"
            "<h2>OLO // ESP-12</h2><p>SSD1306 128x64 &bull; UDP 4210 &bull; HTTP 80</p><pre>");
  html += F("firmware : OLO-FW ");
  html += OLO_FW_VERSION;
  html += F("\nip       : ");
  html += ipText();
  html += F("\nface     : ");
  html += activeFace;
  html += F("\nfree     : ");
  html += String(freeBytes);
  html += F(" bytes\nsynced   : ");
  html += syncValid ? F("yes") : F("no");
  html += F("</pre><p><a style='color:#9EEFFF' href='/status'>/status</a></p>"
            "<p>Connect the app to this IP, then cast from Live or Studio.</p></body>");
  sendResponse(client, 200, "text/html; charset=utf-8", html);
}

static void handleHttpClient(WiFiClient &client) {
  HttpRequest req;
  if (!readRequest(client, req)) {
    client.stop();
    return;
  }

  if (req.method == "GET" && req.path == "/status") {
    sendStatus(client);
  } else if (req.method == "POST" && req.path == "/sync") {
    handleSync(client, req);
  } else if (req.method == "POST" && req.path == "/layout") {
    handleLayout(client, req);
  } else if (req.method == "POST" && req.path == "/upload") {
    handleUpload(client, req);
  } else if (req.method == "POST" && req.path == "/ota") {
    handleOta(client, req);
  } else if (req.method == "DELETE" && req.path == "/file") {
    // DELETE /file?name=<name> — remove a saved animation from /anim
    String name;
    int np = req.query.indexOf("name=");
    if (np >= 0) {
      int end = req.query.indexOf('&', np);
      name = req.query.substring(np + 5, end < 0 ? req.query.length() : end);
    }
    // sanitize + restrict to /anim/*.anim
    name = safeAnimationName(name);
    String path = String("/anim/") + name + ".anim";
    bool removed = LittleFS.remove(path);
    if (LittleFS.exists("/last.txt")) { LittleFS.remove("/last.txt"); }
    if (animPlaying) stopAnimPlayback();
    lastIdleDraw = 0;
    saveState();
    if (removed) sendResponse(client, 200, "application/json", F("{\"ok\":true}"));
    else sendText(client, 404, "file not found");
  } else if (req.method == "GET" && (req.path == "/" || req.path == "/index.html")) {
    sendIndex(client);
  } else {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 404, "not found");
  }

  delay(2);
  client.flush();
  client.stop();
}

// ---------------------------------------------------------------------------
// Networking
// ---------------------------------------------------------------------------

static bool loadWifiCredentials(String &ssid, String &password) {
  File f = LittleFS.open("/wifi.txt", "r");
  if (!f) return false;
  ssid = f.readStringUntil('\n');
  password = f.readStringUntil('\n');
  f.close();
  ssid.trim();
  password.trim();
  return ssid.length() > 0;
}

static bool saveWifiCredentials(const String &ssid, const String &password) {
  File f = LittleFS.open("/wifi.txt", "w");
  if (!f) return false;
  f.print(ssid);
  f.print('\n');
  f.print(password);
  f.print('\n');
  f.close();
  return true;
}

static void startAccessPoint() {
  WiFi.mode(WIFI_AP);
  WiFi.softAPConfig(AP_IP, AP_IP, AP_MASK);
  bool ok = WiFi.softAP(AP_SSID, AP_PASS);
  netMode = NET_AP;
  Serial.printf("[wifi] SoftAP %s %s  IP %s\n", ok ? "up" : "FAILED", AP_SSID,
                WiFi.softAPIP().toString().c_str());
}

static void startNetwork() {
  String ssid, password;
  bool haveCreds = loadWifiCredentials(ssid, password);
  bool joined = false;

  // Reduced TX power for tiny 150 mAh LiPo + RT9080-33GJ5 regulator — prevents brownouts.
  WiFi.setOutputPower(WIFI_TX_POWER_DBM);

  if (haveCreds) {
    WiFi.persistent(false);
    WiFi.mode(WIFI_STA);
    WiFi.setAutoReconnect(true);
    WiFi.begin(ssid.c_str(), password.c_str());
    Serial.printf("[wifi] joining '%s'", ssid.c_str());
    drawConnecting();
    uint32_t start = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - start < 15000UL) {
      delay(250);
      Serial.print('.');
      yield();
    }
    Serial.println();
    joined = WiFi.status() == WL_CONNECTED;
  }

  if (joined) {
    netMode = NET_STA;
    Serial.printf("[wifi] STA connected  IP %s  RSSI %d\n", WiFi.localIP().toString().c_str(),
                  WiFi.RSSI());
  } else {
    if (haveCreds) {
      Serial.println(F("[wifi] saved network unavailable, falling back to SoftAP"));
      WiFi.disconnect(true);
      delay(100);
    }
    startAccessPoint();
  }

  MDNS.begin("olo");
  MDNS.addService("http", "tcp", 80);
  httpServer.begin();
  httpServer.setNoDelay(true);
  udp.begin(UDP_PORT);
  Serial.printf("[net] HTTP http://%s/  UDP :%u  mDNS http://olo.local/\n", ipText().c_str(),
                UDP_PORT);
}

// ---------------------------------------------------------------------------
// Serial console
// ---------------------------------------------------------------------------

static void printHelp() {
  Serial.println(F("Commands:"));
  Serial.println(F("  WIFI <ssid>|<password>   save credentials + reboot"));
  Serial.println(F("  RESETWIFI                delete credentials + reboot"));
  Serial.println(F("  STATUS                   print live status"));
  Serial.println(F("  REBOOT                   restart"));
  Serial.println(F("  HELP                     this list"));
}

// fwd declarations (defined in the Save Mode section below)
static void enterSaveMode();
static void exitSaveMode();
static void enterDevOtaMode();

static void handleSerialCommand(String line) {
  line.trim();
  if (!line.length()) return;
  if (line.equalsIgnoreCase("TEST")) {
    // bright full-border box + large OLO OK + by QuX Labs to verify physical glass
    if (displayOk) {
      display.clearDisplay();
      display.ssd1306_command(SSD1306_DISPLAYON);
      display.setTextColor(SSD1306_WHITE);
      display.drawRect(0, 0, 128, 64, SSD1306_WHITE);
      display.drawRect(1, 1, 126, 62, SSD1306_WHITE);
      display.setTextSize(2);
      int16_t bx, by; uint16_t bw, bh;
      display.getTextBounds("OLO OK", 0, 0, &bx, &by, &bw, &bh);
      display.setCursor((128 - (int16_t)bw) / 2 - bx, 18);
      display.print("OLO OK");
      display.setTextSize(1);
      display.getTextBounds("by QuX Labs", 0, 0, &bx, &by, &bw, &bh);
      display.setCursor((128 - (int16_t)bw) / 2 - bx, 44);
      display.print("by QuX Labs");
      display.display();
      applyContrast(CONTRAST_DEFAULT);
    }
    Serial.println(F("[test] bright border + OLO OK + by QuX Labs drawn"));
  } else if (line.equalsIgnoreCase("HELP")) {
    printHelp();
  } else if (line.equalsIgnoreCase("REBOOT")) {
    ESP.restart();
  } else if (line.equalsIgnoreCase("RESETWIFI")) {
    LittleFS.remove("/wifi.txt");
    Serial.println(F("[wifi] credentials removed, rebooting to SoftAP"));
    delay(250);
    ESP.restart();
  } else if (line.equalsIgnoreCase("SAVE")) {
    enterSaveMode();
  } else if (line.equalsIgnoreCase("WAKE")) {
    exitSaveMode();
  } else if (line.equalsIgnoreCase("OTA")) {
    enterDevOtaMode();
  } else if (line.startsWith("WIFI ")) {
    String arg = line.substring(5);
    int bar = arg.indexOf('|');
    if (bar <= 0) {
      Serial.println(F("Usage: WIFI <ssid>|<password>"));
      return;
    }
    String ssid = arg.substring(0, bar);
    String pass = arg.substring(bar + 1);
    ssid.trim();
    pass.trim();
    if (!ssid.length()) {
      Serial.println(F("SSID cannot be empty"));
      return;
    }
    if (saveWifiCredentials(ssid, pass)) {
      Serial.printf("[wifi] saved '%s', rebooting\n", ssid.c_str());
      delay(250);
      ESP.restart();
    } else {
      Serial.println(F("[wifi] save failed"));
    }
  } else if (line.equalsIgnoreCase("STATUS")) {
    Serial.printf("firmware   : OLO-FW %s\n", OLO_FW_VERSION);
    Serial.printf("mode       : %s\n", netMode == NET_AP ? "SoftAP" : "STA");
    Serial.printf("ip         : %s\n", ipText().c_str());
    Serial.printf("rssi       : %d dBm\n", WiFi.RSSI());
    Serial.printf("face       : %s\n", activeFace.c_str());
    Serial.printf("synced     : %s\n", syncValid ? "yes" : "no");
    Serial.printf("layout     : %s contrast=%u\n", layoutValid ? "yes" : "no", layoutContrast);
    Serial.printf("anim       : %s frames=%u fps=%u\n", animPlaying ? "playing" : "idle", animFrames,
                  animFps);
    FSInfo info;
    LittleFS.info(info);
    Serial.printf("fs         : %u / %u used\n", (unsigned)info.usedBytes,
                  (unsigned)info.totalBytes);
  } else {
    Serial.println(F("Unknown command. Type HELP."));
  }
}

static void serviceSerial() {
  static String line;
  while (Serial.available()) {
    char c = (char)Serial.read();
    if (c == '\n') {
      handleSerialCommand(line);
      line = "";
    } else if (c != '\r') {
      if (line.length() < 160) line += c;
    }
  }
}

// ---------------------------------------------------------------------------
// Save Mode + complete GPIO14 button state machine
// ---------------------------------------------------------------------------

static void renderSaveFace() {
  if (!displayOk) return;
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  display.setTextSize(1);
  switch (saveFace) {
    case 0: // Saved GIF
      display.setCursor(2, 26); display.print(F("Saved GIF"));
      display.setCursor(2, 38); display.print(F("(resume animation)"));
      break;
    case 1: // Modular Watch Face
      drawIdle();
      display.setTextSize(1);
      display.setCursor(2, 58); display.print(F("SAVE"));
      display.display();
      return;
    case 2: // Static Art
    default:
      display.drawRect(0, 0, 128, 64, SSD1306_WHITE);
      display.setCursor(30, 28); display.print(F("Static Art"));
      break;
  }
  display.display();
}

static void enterSaveMode() {
  if (saveMode) return;
  saveMode = true;
  saveFace = 0;
  lastActivityMs = millis();
  liveMode = false;
  if (animPlaying && saveFace != 0) stopAnimPlayback();
  udp.stop();
  saveState();
  // Wi-Fi OFF in Save Mode.
  WiFi.mode(WIFI_OFF);
  WiFi.forceSleepBegin();
  delay(1);
  wifiEnabled = false;
  renderSaveFace();
  Serial.println(F("[power] Save Mode ON: WiFi.mode(WIFI_OFF); WiFi.forceSleepBegin();"));
}

static void exitSaveMode() {
  if (!saveMode) return;
  saveMode = false;
  // RTC keeps counting in light sleep; advance Unix time on wake.
  advanceTimeOnWake();
  WiFi.forceSleepWake();
  if (wifiEnabled) {
    WiFi.mode(WIFI_AP);
    WiFi.setOutputPower(WIFI_TX_POWER_DBM);
    udp.begin(UDP_PORT);
    startNetwork();
  }
  lastLiveMs = millis();
  lastIdleDraw = 0;
  lastActivityMs = millis();
  if (displayOk) { display.ssd1306_command(SSD1306_DISPLAYON); }
  saveState();
  Serial.println(F("[power] woke from Save Mode"));
  drawIdle();
}

static void toggleWiFi() {
  if (wifiEnabled) {
    wifiEnabled = false;
    WiFi.mode(WIFI_OFF);
    WiFi.forceSleepBegin();
    delay(1);
    Serial.println(F("[wifi] toggled OFF (hold 2.5-4s)"));
  } else {
    wifiEnabled = true;
    WiFi.forceSleepWake();
    WiFi.mode(WIFI_AP);
    WiFi.setOutputPower(WIFI_TX_POWER_DBM); // reduced TX power for LiPo
    udp.begin(UDP_PORT);
    startNetwork();
    Serial.println(F("[wifi] toggled ON (hold 2.5-4s): AP OLO-ESP12 @ 192.168.4.1"));
  }
}

static void enterDevOtaMode() {
  if (devOtaMode) return;
  devOtaMode = true;
  // Pause animations + UDP; free all RAM for OTA + ArduinoOTA.
  liveMode = false;
  if (animPlaying) stopAnimPlayback();
  udp.stop();
  lastLiveMs = 0;
  Serial.println(F("[ota] Developer OTA Mode: animations+UDP paused, full RAM; POST /ota + ArduinoOTA ready"));
  // ArduinoOTA over the same network; POST /ota custom handler remains available.
  ArduinoOTA.setHostname("olo-esp12");
  ArduinoOTA.begin();
  if (displayOk) {
    display.clearDisplay();
    display.setTextSize(1);
    display.setTextColor(SSD1306_WHITE);
    display.setCursor(4, 16); display.print(F("OTA READY"));
    display.setCursor(4, 28); display.print(ipText());
    display.display();
  }
  // ArduinoOTA runs in loop when devOtaMode is set (requires ArduinoOTA lib).
}

static void exitDevOtaMode() {
  if (!devOtaMode) return;
  devOtaMode = false;
  lastIdleDraw = 0;
  Serial.println(F("[ota] exiting Developer OTA Mode"));
  drawIdle();
}

static void cycleSavedAnimations() {
  // Gather .anim files in /anim and cycle.
  Dir dir = LittleFS.openDir("/anim");
  // Count first.
  int total = 0;
  while (dir.next()) if (dir.isFile() && dir.fileName().endsWith(".anim")) total++;
  if (total == 0) { Serial.println(F("[anim] no saved .anim files")); return; }
  animCycleIndex = (animCycleIndex + 1) % total;
  // Re-scan to pick the Nth.
  Dir dir2 = LittleFS.openDir("/anim");
  int idx = 0; String pick;
  while (dir2.next()) {
    if (!dir2.isFile() || !dir2.fileName().endsWith(".anim")) continue;
    if (idx == animCycleIndex) { pick = String("/anim/") + dir2.fileName(); break; }
    idx++;
  }
  if (pick.length()) {
    startAnimPlayback(pick);
    saveState();
    Serial.printf("[anim] double-press -> %s (#%d/%d)\n", pick.c_str(), animCycleIndex + 1, total);
  }
}

static void serviceButton() {
  static bool lastRaw = false;
  static uint32_t lastDebounceMs = 0;

  bool raw = digitalRead(PIN_BUTTON) == LOW;  // active-LOW
  uint32_t now = millis();

  // Simple 20ms debounce.
  if (raw != lastRaw) { lastDebounceMs = now; }
  lastRaw = raw;
  if (now - lastDebounceMs < 20) return;

  bool read = raw;  // debounced level
  if (read && !buttonDown) {
    // ---- press started ----
    buttonDown = true;
    buttonDownAtMs = now;
    hold10Fired = false;
    progressShown = false;
    lastActivityMs = now;
    Serial.println(F("[button] press"));
  } else if (!read && buttonDown) {
    // ---- released ----
    buttonDown = false;
    uint32_t heldMs = now - buttonDownAtMs;
    lastActivityMs = now;

    // Clear any progress bar drawn during hold.
    if (progressShown) { lastIdleDraw = 0; progressShown = false; }

    if (hold10Fired) {
      // Already entered OTA at 10s; nothing on release.
      Serial.printf("[button] release after OTA hold (%lu ms)\n", (unsigned long)heldMs);
    } else if (heldMs >= WIFI_TOGGLE_MIN_MS && heldMs <= WIFI_TOGGLE_MAX_MS) {
      // Hold 2.5-4s (on release): toggle Wi-Fi.
      Serial.printf("[button] hold %lu ms -> toggle Wi-Fi\n", (unsigned long)heldMs);
      toggleWiFi();
    } else if (heldMs < SHORT_MAX_MS) {
      // Short press -> double-press detection window.
      if (now - lastReleaseMs <= DOUBLE_WINDOW_MS) shortPressCount++;
      else shortPressCount = 1;
      lastReleaseMs = now;
      // Defer action until window expires to distinguish double.
    }
    // (holds 4s..10s without OTA: no action)
  } else if (read && buttonDown) {
    // ---- still holding ----
    uint32_t heldMs = now - buttonDownAtMs;

    // Hold 10s: after 5s show thin bottom progress bar, at 10s enter OTA.
    if (!hold10Fired && heldMs >= OTA_PROGRESS_START_MS) {
      progressShown = true;
      uint32_t span = OTA_HOLD_MS - OTA_PROGRESS_START_MS;
      uint32_t into = heldMs - OTA_PROGRESS_START_MS;
      int w = (int)((into * 128UL) / span);
      if (w > 128) w = 128;
      if (displayOk) {
        display.fillRect(0, 63, w, 1, SSD1306_WHITE);
        display.display();
      }
      if (heldMs >= OTA_HOLD_MS) {
        hold10Fired = true;
        enterDevOtaMode();
      }
    }
  }

  // ---- double-press window ----
  if (!buttonDown && shortPressCount > 0 && (now - lastReleaseMs) > DOUBLE_WINDOW_MS) {
    if (shortPressCount >= 2) {
      shortPressCount = 0;
      Serial.println(F("[button] double-press -> cycle saved .anim"));
      cycleSavedAnimations();
    } else {
      shortPressCount = 0;
      // Single short press:
      if (saveMode) {
        // wake + cycle Save Mode faces
        saveFace = (saveFace + 1) % 3;
        renderSaveFace();
        Serial.printf("[button] short -> Save Mode face %u\n", saveFace);
      } else {
        // wake from sleep (display on) if it was off
        if (displayOk) { display.ssd1306_command(SSD1306_DISPLAYON); }
        lastIdleDraw = 0;
        lastActivityMs = now;
        Serial.println(F("[button] short -> wake / touch"));
      }
    }
  }
}

// 1-minute idle light sleep in Save Mode.
static void serviceSaveSleep() {
  if (!saveMode || buttonDown) return;
  if (millis() - lastActivityMs < SAVE_IDLE_SLEEP_MS) return;

  // Persist before sleeping.
  saveState();
  snapshotForSleep();
  if (displayOk) { display.ssd1306_command(SSD1306_DISPLAYOFF); }
  // Wi-Fi already OFF in Save Mode.
  Serial.println(F("[power] 60s idle -> SSD1306_DISPLAYOFF + Light Sleep (wake on GPIO14 LOW)"));

  // ESP8266 forced light sleep waking on GPIO14 LOW.
  gpio_pin_wakeup_enable(PIN_BUTTON, GPIO_PIN_INTR_LOLEVEL);
  wifi_fpm_set_sleep_type(LIGHT_SLEEP_T);
  wifi_fpm_open();
  wifi_fpm_do_sleep(0xFFFFFFF); // sleep until GPIO wake

  // --- on wake ---
  wifi_fpm_close();
  wifi_fpm_do_wakeup();
  gpio_pin_wakeup_disable();
  advanceTimeOnWake();
  if (displayOk) { display.ssd1306_command(SSD1306_DISPLAYON); }
  lastActivityMs = millis();
  renderSaveFace();
  Serial.println(F("[power] woke from light sleep on GPIO14 LOW; time advanced via RTC"));
}

// ---------------------------------------------------------------------------
// Main loop services
// ---------------------------------------------------------------------------

static void serviceUdp() {
  int packetSize;
  while ((packetSize = udp.parsePacket()) > 0) {
    int len = udp.read(udpPacket, sizeof(udpPacket));
    if (len >= 1025 && (udpPacket[0] == 0x01 || udpPacket[0] == 0x02)) {
      memcpy(liveFrame, udpPacket + 1, FRAME_BYTES);
      udpDirty = true;
      liveMode = true;
      lastLiveMs = millis();
      activeFace = "live";
      if (animPlaying) stopAnimPlayback();
    }
    while (udp.available() > 0) udp.read();
  }
}

static void serviceDisplay() {
  if (!displayOk) return;

  if (liveMode) {
    if (udpDirty) {
      uint32_t now = millis();
      if (now - lastFrameDrawMs >= 33 || lastFrameDrawMs == 0) {
        memcpy(display.getBuffer(), liveFrame, FRAME_BYTES);
        display.display();
        lastFrameDrawMs = now;
        udpDirty = false;
      }
    }
    if (millis() - lastLiveMs > LIVE_TIMEOUT_MS) {
      liveMode = false;
      activeFace = "dashboard";
      lastIdleDraw = 0;
    }
    return;
  }

  if (animPlaying) {
    serviceAnimation();
    return;
  }

  uint32_t now = millis();
  uint32_t second = now / 1000UL;
  if (lastIdleDraw == 0 || now - lastIdleDraw >= 1000UL || second != lastSecond) {
    lastSecond = second;
    drawIdle();
  }
}

// ---------------------------------------------------------------------------
// Arduino entry points
// ---------------------------------------------------------------------------

void setup() {
  Serial.begin(115200);
  delay(250);
  Serial.println();
  Serial.println(F("OLO // ESP-12 companion"));
  Serial.printf("firmware %s  chip ESP8266EX  flash %u KB\n", OLO_FW_VERSION,
                (unsigned)(ESP.getFlashChipRealSize() / 1024));
  printHelp();

  displayOk = initDisplay();
  pinMode(PIN_BUTTON, INPUT_PULLUP);
  initFilesystem();
  loadState();
  runBootAnimation();
  startNetwork();

  lastLiveMs = millis();
  lastIdleDraw = 0;
  activeFace = "dashboard";
  drawIdle();
  resumeLastAnimation();
}

void loop() {
  serviceButton();

  if (saveMode) {
    // Save Mode: Wi-Fi OFF; only serial + button + idle light sleep are active.
    serviceSerial();
    serviceSaveSleep();
    yield();
    return;
  }

  if (devOtaMode) {
    // Developer OTA Mode: pause UDP; serve HTTP /ota + ArduinoOTA; full RAM.
    ArduinoOTA.handle();
    if (httpServer.hasClient()) {
      WiFiClient client = httpServer.available();
      if (client) handleHttpClient(client);
    }
    serviceSerial();
    yield();
    return;
  }

  if (httpServer.hasClient()) {
    WiFiClient client = httpServer.available();
    if (client) handleHttpClient(client);
  }

  serviceUdp();
  serviceDisplay();
  serviceSerial();
  MDNS.update();
  yield();
}
