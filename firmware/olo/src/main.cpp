/*
 * OLO // device firmware
 * by QuX Labs
 *
 * Hardware
 *   4 MB flash, 802.11 b/g/n Wi-Fi
 *   SSD1306 128x64 I2C OLED, SDA = D2/GPIO4, SCL = D1/GPIO5, addr 0x3C or 0x3D
 *
 * Wireless
 *   First boot: SoftAP  SSID "OLO"  password "olo12345"  IP 192.168.4.1
 *   Optional : serial command  WIFI <ssid>|<password>  saves credentials and reboots
 *              serial command  RESETWIFI            returns to SoftAP
 *
 * App protocol (v2.0.0)
 *   UDP  :4210  phone -> OLO  1,025-byte datagrams: [0]=0x01 live / 0x02 overlay, [1..1024]=frame
 *               OLO -> phone  7-byte telemetry:
 *                 [0]=0x03, event, clicks, holdLo, holdHi, shakeLevel, micLevel
 *   GET  /hello  {"device":"OLO-QUX","proto":2,"fw":"2.0.0"} for app auto-detection
 *   POST /sync   application/x-www-form-urlencoded epoch,tz,temp,icon,steps,batt,chg
 *   POST /upload?name=...  raw .anim (QX header + frames), streamed to LittleFS
 *   POST /layout raw 32-byte layout.bin v2 ("QX", 16-byte v1 accepted)
 *   GET  /status JSON {freeBytes,totalBytes,activeFace,files,firmware,ip}
 *   GET  /config JSON OloConfig        POST /config JSON or raw OloConfig struct
 *   GET  /scores JSON game high scores POST /launch_game?id=N
 *   POST /ota    raw OLO firmware image (starts with 0xE9), streamed to Update
 *   GET  /update browser upload page in OTA Recovery Mode
 *
 * Power model (auto-off saver)
 *   Every power-on raises SoftAP "OLO" for bootWifiSec seconds (5..60, default 10)
 *   with only a tiny 4x4 px corner dot while the window is open.
 *     station joins -> stay ON until every station is gone for 15 continuous seconds
 *     0 stations    -> WiFi.softAPdisconnect(true); WiFi.mode(WIFI_OFF);
 *                      WiFi.forceSleepBegin(); delay(1); -> offline mode + 1-min Light Sleep
 *   Hold GPIO14 LOW at boot, or for 10 s at runtime -> OTA Recovery Mode (auto-off disabled).
 *   RTC crash-loop guard: 3 resets inside 15 s boot straight into permanent OTA Recovery Mode.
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
#include <ESP8266WebServer.h>
#include <ESP8266HTTPUpdateServer.h>
#include <time.h>
#include <ArduinoOTA.h>
#include "olo_r4_anim.h"   // built-in VideoFrame_R4 animation (PROGMEM)
#include "olo_lmn_anim.h"  // built-in Love Me Not animation (PackBits PROGMEM)

extern "C" {
#include <user_interface.h>
}

#ifndef OLO_FW_VERSION
#define OLO_FW_VERSION "2.2.0"
#endif

#define OLO_PROTOCOL_VERSION 2

// ---------------------------------------------------------------------------
// Configuration
// ---------------------------------------------------------------------------

static const char *AP_SSID = "OLO";
static const char *AP_PASS = "olo12345";
static const IPAddress AP_IP(192, 168, 4, 1);
static const IPAddress AP_MASK(255, 255, 255, 0);

static const uint16_t UDP_PORT = 4210;
static const uint16_t TELEMETRY_PORT = 4210;  // OLO replies to the phone's source port
static const int PIN_SDA = 4;  // D2
static const int PIN_SCL = 5;  // D1
static const int PIN_BUTTON = 14;  // D5 — single tactile button to GND, active-LOW
static const int PIN_SHAKE = 12;   // D6 — optional SW-18015/520D shake sensor to GND
static const int PIN_MIC_BIAS = 13;  // D7 — switched VCC bias for the electret mic (10k + 4.7k)
static const int PIN_MIC_ADC = A0;   // bare 2-pin electret signal

// LiPo + RT9080-33GJ5 power budgeting
static const float WIFI_TX_POWER_DBM = 8.5f;  // reduced TX power to prevent brownouts
static const uint32_t WAKE_HOLD_MS = 2000UL;  // hold GPIO14 this long to wake from Save Mode

// Auto-off saver: boot Wi-Fi window + disconnect grace.
static const uint16_t BOOT_WIFI_SEC_DEFAULT = 10;  // 5..60 from /config.bin
static const uint32_t WIFI_DISCONNECT_GRACE_MS = 15000UL;  // all stations gone this long -> Wi-Fi OFF

// ---------------------------------------------------------------------------
// Globals
// ---------------------------------------------------------------------------

// Single push-button on GPIO14 (active-LOW).
bool buttonDown = false;
uint32_t buttonDownAtMs = 0;

// Save Mode == offline ultra-low-power mode: Wi-Fi is OFF, faces/games stay usable.
bool saveMode = false;

// Developer OTA / OTA Recovery mode: animations + UDP paused, full RAM for /ota + /update.
bool devOtaMode = false;

// Wi-Fi master toggle. True while the SoftAP/STA link is up.
bool wifiEnabled = true;

// 10-second boot Wi-Fi window (auto-off saver).
bool wifiWindowActive = false;
uint32_t wifiWindowEndMs = 0;
uint32_t wifiWindowTotalMs = 0;
uint32_t lastStationSeenMs = 0;

// Runtime + boot 10 s hold -> OTA Recovery Mode.
bool otaHoldFired = false;
bool bootHoldPress = false;
bool gameExitHoldFired = false;

// Mic (A0 + switched GPIO13 bias).
bool micBiasOn = false;
uint8_t micLevel = 0;
uint32_t micLevelUntilMs = 0;
uint32_t micNextSampleMs = 0;

// RTC crash-loop guard (survives watchdog resets + WDT reboots).
static const uint32_t RTC_MAGIC = 0x4F4C4F54UL;  // 'OLOT'
struct OloRtcGuard {
  uint32_t magic;
  uint32_t bootCount;
  uint32_t lastBootSec;
  uint32_t reserved;
};
bool crashLoopRecovery = false;
bool rtcGuardCleared = false;

// Save Mode idle tracking -> 1-minute light sleep.
uint32_t lastActivityMs = 0;

// RTC snapshot for advancing Unix time across light sleep.
uint32_t savedRtcTick = 0;
uint32_t savedUnixAtSleep = 0;
int32_t savedTzOffsetSec = 0;

// Saved .anim list for double-press cycling.
uint8_t animCycleIndex = 0;

// GPIO14 multi-click timing (runtime values come from OloConfig).
bool hold10Fired = false;
bool progressShown = false;
bool holdActionFired = false;
uint8_t pendingClicks = 0;
uint32_t lastClickReleaseMs = 0;

static const uint32_t OTA_HOLD_MS = 10000UL;
static const uint32_t OTA_PROGRESS_START_MS = 5000UL;
static const uint32_t GAME_EXIT_HOLD_MS = 2500UL;  // mid-game hold exits the game
static const uint32_t SAVE_IDLE_SLEEP_MS = 60000UL; // 1-minute light sleep

// Persistent config + game scores (declared after the structs below).
bool scoresDirty = false;

// UDP telemetry target (learned from the last phone datagram).
IPAddress lastClientIp;
uint16_t lastClientPort = 0;
uint32_t lastClientMs = 0;
bool testMode = false;
uint32_t testModeUntilMs = 0;

// Shake sensor (GPIO12) pulse counter, updated from an IRAM ISR.
volatile uint32_t shakePulses = 0;
volatile uint32_t shakeLastPulseMs = 0;
uint32_t shakeWindowStartMs = 0;
uint8_t shakeLevel = 0;
uint32_t shakeLevelUntilMs = 0;

// Procedural Emo robot face.
uint8_t emoMood = 0;  // 0 neutral, 1 happy, 2 startled, 3 dizzy, 4 sleepy
uint32_t emoMoodUntil = 0;
uint32_t emoNextBlinkMs = 0;
uint32_t emoBlinkUntil = 0;
uint32_t emoNextGlanceMs = 0;
int8_t emoGlanceX = 0;
int8_t emoGlanceY = 0;
uint32_t emoLastDrawMs = 0;

// Offline pocket games.
int8_t activeGame = -1;
uint8_t gameState = 0;
uint32_t gameScore = 0;
uint32_t gameBest = 0;
uint32_t gameStartedMs = 0;
uint32_t gameLastTickMs = 0;
int16_t gamePosX = 0;
int16_t gamePosY = 0;
int16_t gameObjX = 0;
int16_t gameObjY = 0;
int16_t gameVelY = 0;
uint8_t gameDice = 1;
uint32_t gameAuxMs = 0;
uint32_t gameShakeCount = 0;
bool gameOver = false;
bool gameInverted = false;
uint32_t flashlightUntilMs = 0;

// ---- forward declarations (definitions later in this file) ----
static void drawIdle();
static void drawEmoFace();
static void applyConfiguredFace();
static bool saveLayoutCurrent();
static void cycleSavedAnimations();
static void openWifiWindow();
static void closeWifiRadio();
static void servicePower();
static void startNetwork();
static void enterSaveMode();
static void exitSaveMode();
static void enterDevOtaMode();
static void startOtaWeb();
static void launchGame(int8_t id);
static void exitGame();
static void setEmoMood(uint8_t mood, uint32_t holdMs = 2500);
static void applyContrast(uint8_t value);
static void sendTelemetry(uint8_t eventType, uint8_t clicks, uint16_t holdMs, uint8_t level);
static void configureShakeInput();
static bool saveConfig();
static bool saveScores();
static void nextFace();
static void toggleInvert();
static void drawFlashlight();
static void stopAnimPlayback();
static void serviceMic();
static void micBiasEnable();
static void micBiasDisable();
static uint8_t stationCount();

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

// ---------------------------------------------------------------------------
// Persistent device config (/config.bin) — survives OTA + reflashing
// ---------------------------------------------------------------------------

static const uint32_t CONFIG_MAGIC = 0x4F4C4346UL;  // 'OLCF'
static const uint8_t CONFIG_VERSION = 3;
static const uint32_t SCORES_MAGIC = 0x4F4C5343UL;  // 'OLSC'
static const uint8_t SCORES_VERSION = 2;

enum OfflineAction : uint8_t {
  OFF_NONE = 0,
  OFF_NEXT_FACE = 1,
  OFF_NEXT_ANIM = 2,
  OFF_TOGGLE_INVERT = 3,
  OFF_FLASHLIGHT = 4,
  OFF_OPEN_GAMES = 5,
  OFF_EMO_HAPPY = 6,
};

enum OnlineAction : uint8_t {
  ON_NONE = 0,
  ON_PLAY_PAUSE = 1,
  ON_NEXT_TRACK = 2,
  ON_PREV_TRACK = 3,
  ON_CALL_PICK = 4,
  ON_CALL_CUT = 5,
  ON_CAMERA_SHUTTER = 6,
  ON_DISMISS_ALERT = 7,
};

enum TelemetryEvent : uint8_t {
  EVT_CLICK = 1,
  EVT_HOLD = 2,
  EVT_SHAKE = 3,
  EVT_OTA = 4,
  EVT_BOOT = 5,
  EVT_GAME = 6,
  EVT_EMO = 7,
  EVT_MIC = 8,
};

// EVT_GAME payload: clicks = game id, holdMs low byte = GameEvent.
enum GameEvent : uint8_t {
  GAME_EV_START = 1,
  GAME_EV_ACTION = 2,
  GAME_EV_SCORE = 3,
  GAME_EV_OVER = 4,
  GAME_EV_EXIT = 5,
};

// EVT_MIC payload: clicks = 0, level = 1..3 beat strength.
enum MicAction : uint8_t {
  MIC_BEAT = 0,      // telemetry only: phone paints the beat
  MIC_EMO_REACT = 1, // face reacts (happy / startled)
  MIC_WAKE = 2,      // wake the panel / refresh the face
  MIC_GAME_SHAKE = 3,// counts toward Shake Meter
  MIC_OFF = 4,
};

struct OloConfig {
  uint32_t magic;
  uint8_t version;
  uint8_t reserved0;
  uint16_t clickWindowMs;   // 180..600, default 320
  uint16_t holdMs;          // 600..3000, default 1200
  uint16_t bootWifiSec;     // 5..60, default 10 - boot SoftAP window before auto-off
  uint8_t offlineActions[4];  // 1x, 2x, 3x, 5x while Wi-Fi OFF
  uint8_t onlineActions[4];   // 1x, 2x, 3x, 5x while Wi-Fi ON
  uint8_t autoCallButton;     // 1 = ringing call: 1x answer, 2x decline
  uint8_t shakeEnabled;       // 0 default: floating GPIO12 never false-triggers
  uint8_t shakeSensitivity;   // 0 Low [8], 1 Medium [5], 2 High [3] pulses
  uint8_t shakeAction;        // 0 EmoReact, 1 SwitchFace, 2 NextAnim, 3 Off
  uint8_t micEnabled;         // 0 default: A0 floating never false-triggers
  uint8_t micSensitivity;     // 0 Low, 1 Medium, 2 High
  uint8_t micAction;          // MicAction
  uint8_t reserved[5];
};

// v2 layout, kept only to migrate existing /config.bin files across OTA.
struct OloConfigV2 {
  uint32_t magic;
  uint8_t version;
  uint8_t reserved0;
  uint16_t clickWindowMs;
  uint16_t holdMs;
  uint8_t offlineActions[4];
  uint8_t onlineActions[4];
  uint8_t autoCallButton;
  uint8_t shakeEnabled;
  uint8_t shakeSensitivity;
  uint8_t shakeAction;
  uint8_t reserved[8];
};

struct OloScores {
  uint32_t magic;
  uint8_t version;
  uint8_t reserved[3];
  uint32_t high[5];  // 0 dino, 1 flappy, 2 dice, 3 reflex(ms), 4 shake
};

OloConfig config;
OloScores scores;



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

// OTA Recovery Mode web stack (binds port 80 only while recovery is active).
ESP8266WebServer otaWeb(80);
ESP8266HTTPUpdateServer otaUpdater;
bool otaWebStarted = false;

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

// layout.bin state (v2, 32 bytes; v1 16-byte files are migrated on load)
// [0..1] "QX", [2] version, [3] flags2, [4] font, [5] timer min, [6] tint,
// [7] contrast, [8] weather icon, [9] faceMode, [10] clockStyle,
// [11] topLeftSlot, [12] topRightSlot, [13] bottomSlot, [16] v1 flags mirror.
enum FaceMode : uint8_t { FACE_CUSTOM = 0, FACE_EMO = 1, FACE_SAVED_ANIM = 2, FACE_MINIMAL = 3 };
enum ClockStyle : uint8_t {
  CLOCK_BIG = 0,
  CLOCK_CENTER = 1,
  CLOCK_SPLIT = 2,
  CLOCK_ANALOG = 3,
  CLOCK_HIDDEN = 4
};
enum TopSlot : uint8_t { SLOT_OFF = 0, SLOT_DATE = 1, SLOT_BATTERY = 2, SLOT_STEPS = 3, SLOT_WEATHER = 4, SLOT_DAY = 5 };
enum BottomSlot : uint8_t {
  BSLOT_OFF = 0,
  BSLOT_DATE = 1,
  BSLOT_STEPS_WEATHER = 2,
  BSLOT_BATTERY_BAR = 3,
  BSLOT_VISUALIZER = 4
};

struct FaceLayout {
  uint8_t faceMode = FACE_CUSTOM;
  uint8_t clockStyle = CLOCK_BIG;
  uint8_t topLeft = SLOT_DATE;
  uint8_t topRight = SLOT_BATTERY;
  uint8_t bottom = BSLOT_STEPS_WEATHER;
  bool use24h = true;
  bool showSeconds = false;
  bool showBorder = false;
  bool invertDisplay = false;
  bool burnInShift = false;
  uint8_t fontId = 0;
  uint8_t timerMinutes = 25;
  uint8_t tintId = 0;
  uint8_t contrast = 0xCF;
  uint8_t weatherIcon = 0;
  uint8_t legacyFlags = 0x4F;  // v1 show* mirror (TIME|WEATHER|STEPS|BATTERY|24H)
};

static FaceLayout faceCfg;
uint8_t layoutBytes[32];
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
  if (!wifiEnabled) return String(F("OFFLINE"));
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
// Persistent config + scores
// ---------------------------------------------------------------------------

static uint16_t clampU16(uint16_t v, uint16_t lo, uint16_t hi) {
  return v < lo ? lo : (v > hi ? hi : v);
}

static void configDefaults() {
  memset(&config, 0, sizeof(config));
  config.magic = CONFIG_MAGIC;
  config.version = CONFIG_VERSION;
  config.clickWindowMs = 320;
  config.holdMs = 1200;
  config.bootWifiSec = BOOT_WIFI_SEC_DEFAULT;
  // Wi-Fi OFF: 1x NextFace, 2x NextAnim, 3x ToggleInvert, 5x EmoHappy
  config.offlineActions[0] = OFF_NEXT_FACE;
  config.offlineActions[1] = OFF_NEXT_ANIM;
  config.offlineActions[2] = OFF_TOGGLE_INVERT;
  config.offlineActions[3] = OFF_EMO_HAPPY;
  // Wi-Fi ON: 1x PlayPause, 2x NextTrack, 3x PrevTrack, 5x DismissAlert
  config.onlineActions[0] = ON_PLAY_PAUSE;
  config.onlineActions[1] = ON_NEXT_TRACK;
  config.onlineActions[2] = ON_PREV_TRACK;
  config.onlineActions[3] = ON_DISMISS_ALERT;
  config.autoCallButton = 1;
  config.shakeEnabled = 0;  // GPIO12 may float on boards without the sensor
  config.shakeSensitivity = 1;
  config.shakeAction = 0;
  config.micEnabled = 0;    // A0 may float on boards without the electret
  config.micSensitivity = 1;
  config.micAction = MIC_BEAT;
}

static void configSanitize() {
  config.clickWindowMs = clampU16(config.clickWindowMs, 180, 600);
  config.holdMs = clampU16(config.holdMs, 600, 3000);
  config.bootWifiSec = clampU16(config.bootWifiSec, 5, 60);
  for (uint8_t i = 0; i < 4; ++i) {
    if (config.offlineActions[i] > OFF_EMO_HAPPY) config.offlineActions[i] = OFF_NONE;
    if (config.onlineActions[i] > ON_DISMISS_ALERT) config.onlineActions[i] = ON_NONE;
  }
  config.autoCallButton = config.autoCallButton ? 1 : 0;
  config.shakeEnabled = config.shakeEnabled ? 1 : 0;
  if (config.shakeSensitivity > 2) config.shakeSensitivity = 2;
  if (config.shakeAction > 3) config.shakeAction = 0;
  config.micEnabled = config.micEnabled ? 1 : 0;
  if (config.micSensitivity > 2) config.micSensitivity = 2;
  if (config.micAction > MIC_OFF) config.micAction = MIC_BEAT;
}

static bool loadConfig() {
  configDefaults();
  File f = LittleFS.open("/config.bin", "r");
  if (!f) {
    Serial.println(F("[config] no /config.bin, writing defaults"));
    saveConfig();
    return false;
  }
  size_t sz = f.size();
  uint8_t raw[sizeof(OloConfig)];
  memset(raw, 0, sizeof(raw));
  size_t got = f.read(raw, sz < sizeof(raw) ? sz : sizeof(raw));
  f.close();

  // v3 (current)
  if (got == sizeof(OloConfig)) {
    OloConfig tmp;
    memcpy(&tmp, raw, sizeof(tmp));
    if (tmp.magic == CONFIG_MAGIC && tmp.version == CONFIG_VERSION) {
      config = tmp;
      configSanitize();
      Serial.printf("[config] loaded v3 click=%ums hold=%ums window=%us mic=%u shake=%u autoCall=%u\n",
                    config.clickWindowMs, config.holdMs, config.bootWifiSec, config.micEnabled,
                    config.shakeEnabled, config.autoCallButton);
      return true;
    }
  }

  // v2 -> v3 migration so an OTA never wipes the user's mappings.
  if (got == sizeof(OloConfigV2)) {
    OloConfigV2 old;
    memcpy(&old, raw, sizeof(old));
    if (old.magic == CONFIG_MAGIC && old.version == 2) {
      config.clickWindowMs = old.clickWindowMs;
      config.holdMs = old.holdMs;
      memcpy(config.offlineActions, old.offlineActions, 4);
      memcpy(config.onlineActions, old.onlineActions, 4);
      config.autoCallButton = old.autoCallButton;
      config.shakeEnabled = old.shakeEnabled;
      config.shakeSensitivity = old.shakeSensitivity;
      config.shakeAction = old.shakeAction;
      configSanitize();
      saveConfig();
      Serial.println(F("[config] migrated v2 -> v3 (bootWifiSec/mic added)"));
      return true;
    }
  }

  Serial.println(F("[config] invalid /config.bin, using defaults"));
  saveConfig();
  return false;
}

static bool saveConfig() {
  config.magic = CONFIG_MAGIC;
  config.version = CONFIG_VERSION;
  configSanitize();
  File f = LittleFS.open("/config.bin", "w");
  if (!f) return false;
  bool ok = f.write((uint8_t *)&config, sizeof(config)) == sizeof(config);
  f.close();
  return ok;
}

static void scoresDefaults() {
  memset(&scores, 0, sizeof(scores));
  scores.magic = SCORES_MAGIC;
  scores.version = SCORES_VERSION;
}

static void loadScores() {
  scoresDefaults();
  File f = LittleFS.open("/scores.bin", "r");
  if (!f) return;
  OloScores tmp;
  bool ok = f.read((uint8_t *)&tmp, sizeof(tmp)) == sizeof(tmp);
  f.close();
  if (ok && tmp.magic == SCORES_MAGIC && tmp.version == SCORES_VERSION) scores = tmp;
}

static bool saveScores() {
  scores.magic = SCORES_MAGIC;
  scores.version = SCORES_VERSION;
  File f = LittleFS.open("/scores.bin", "w");
  if (!f) return false;
  bool ok = f.write((uint8_t *)&scores, sizeof(scores)) == sizeof(scores);
  f.close();
  scoresDirty = false;
  return ok;
}

static void recordScore(uint8_t game, uint32_t value, bool lowerIsBetter) {
  bool better = scores.high[game] == 0 ||
                (lowerIsBetter ? value < scores.high[game] : value > scores.high[game]);
  if (value > 0 && better) {
    scores.high[game] = value;
    scoresDirty = true;
    saveScores();
    sendTelemetry(EVT_GAME, game, GAME_EV_SCORE, 0);
  }
}

// ---------------------------------------------------------------------------
// UDP telemetry (OLO -> phone): 7 bytes
//   [0x03, event, clicks, holdLo, holdHi, shakeLevel, micLevel]
// ---------------------------------------------------------------------------

static bool phoneClientActive() {
  return lastClientPort != 0 && (millis() - lastClientMs) < 15000UL;
}

static void sendTelemetry(uint8_t eventType, uint8_t clicks, uint16_t holdMs, uint8_t level) {
  if (!wifiEnabled || saveMode) return;
  if (!testMode && !phoneClientActive()) return;
  if (testMode && (int32_t)(millis() - testModeUntilMs) > 0) testMode = false;
  if (!testMode && lastClientPort == 0) return;

  uint8_t pkt[7];
  pkt[0] = 0x03;
  pkt[1] = eventType;
  pkt[2] = clicks;
  pkt[3] = (uint8_t)(holdMs & 0xFF);
  pkt[4] = (uint8_t)(holdMs >> 8);
  pkt[5] = level;
  pkt[6] = micLevel;
  udp.beginPacket(lastClientIp, lastClientPort ? lastClientPort : TELEMETRY_PORT);
  udp.write(pkt, sizeof(pkt));
  udp.endPacket();
  Serial.printf("[telemetry] evt=%u clicks=%u hold=%u shake=%u mic=%u -> %s:%u\n", eventType,
                clicks, holdMs, level, micLevel, lastClientIp.toString().c_str(), lastClientPort);
}

// ---------------------------------------------------------------------------
// Optional GPIO12 shake sensor: 8 ms ISR debounce, 450 ms sliding window
// ---------------------------------------------------------------------------

static void IRAM_ATTR onShakePulse() {
  uint32_t now = millis();
  if (now - shakeLastPulseMs < 8) return;
  shakeLastPulseMs = now;
  shakePulses++;
}

static void configureShakeInput() {
  pinMode(PIN_SHAKE, INPUT_PULLUP);
  detachInterrupt(digitalPinToInterrupt(PIN_SHAKE));
  if (config.shakeEnabled) {
    attachInterrupt(digitalPinToInterrupt(PIN_SHAKE), onShakePulse, FALLING);
    Serial.println(F("[shake] GPIO12 interrupt armed (8ms debounce)"));
  } else {
    Serial.println(F("[shake] GPIO12 disabled (config.shakeEnabled=0)"));
  }
  shakePulses = 0;
  shakeWindowStartMs = millis();
}

// ---------------------------------------------------------------------------
// Electret mic: A0 signal + switched GPIO13 bias (10k series + 4.7k pull-down)
// ---------------------------------------------------------------------------

static void micBiasEnable() {
  pinMode(PIN_MIC_BIAS, OUTPUT);
  digitalWrite(PIN_MIC_BIAS, HIGH);
  micBiasOn = true;
}

static void micBiasDisable() {
  pinMode(PIN_MIC_BIAS, OUTPUT);
  digitalWrite(PIN_MIC_BIAS, LOW);  // 0 uA standby while Light Sleeping
  micBiasOn = false;
}

static void configureMicInput() {
  micBiasDisable();
  if (!config.micEnabled) {
    micLevel = 0;
    Serial.println(F("[mic] A0 disabled (config.micEnabled=0)"));
    return;
  }
  micBiasEnable();
  delay(20);  // let the bias network settle
  micNextSampleMs = millis() + 50;
  Serial.printf("[mic] A0 enabled sensitivity=%u action=%u\n", config.micSensitivity,
                config.micAction);
}

// Peak-to-peak envelope over ~2 ms; the ADC is 10-bit (0..1023).
static uint16_t micPeakToPeak() {
  uint16_t lo = 1023;
  uint16_t hi = 0;
  for (uint8_t i = 0; i < 24; ++i) {
    uint16_t v = (uint16_t)analogRead(PIN_MIC_ADC);
    if (v < lo) lo = v;
    if (v > hi) hi = v;
  }
  return hi > lo ? (uint16_t)(hi - lo) : 0;
}

static uint8_t micAmplitudeToLevel(uint16_t amp) {
  uint16_t t1, t2, t3;
  if (config.micSensitivity == 0) {        // Low
    t1 = 140; t2 = 280; t3 = 460;
  } else if (config.micSensitivity == 2) { // High
    t1 = 50; t2 = 110; t3 = 190;
  } else {                                 // Medium
    t1 = 90; t2 = 180; t3 = 320;
  }
  if (amp >= t3) return 3;
  if (amp >= t2) return 2;
  if (amp >= t1) return 1;
  return 0;
}

static void serviceMic() {
  if (!config.micEnabled || devOtaMode) return;
  uint32_t now = millis();
  if ((int32_t)(now - micNextSampleMs) < 0) return;
  micNextSampleMs = now + 40;

  // Pause ADC polling during active UDP frame bursts: Wi-Fi + I2C own the CPU.
  if (liveMode && (now - lastLiveMs) < 2000UL) return;

  if (!micBiasOn) micBiasEnable();
  uint16_t amp = micPeakToPeak();
  uint8_t level = micAmplitudeToLevel(amp);

  if (level == 0) {
    if (micLevel && (int32_t)(now - micLevelUntilMs) > 0) micLevel = 0;
    return;
  }

  micLevel = level;
  micLevelUntilMs = now + 250;
  sendTelemetry(EVT_MIC, 0, amp, level);

  switch (config.micAction) {
    case MIC_EMO_REACT: setEmoMood(level >= 3 ? 2 : 1, 1200); break;
    case MIC_WAKE: lastIdleDraw = 0; break;
    case MIC_GAME_SHAKE:
      if (activeGame == 4 && gameState == 1) gameShakeCount += level;
      break;
    default: break;
  }
}

// ---------------------------------------------------------------------------
// RTC time advancement across light sleep (the system RTC keeps counting)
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
// pulsing SCL on a healthy bus can disturb the panel on this board.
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
// Phone-style 1.5-second boot splash @ 30 FPS (procedural, minimal flash)
// The OLO logo appears ONLY here, like a phone boot logo. It then hands over
// to the user's configured main face; nothing branded stays on screen.
//   0.00-0.45s : crisp center pixel ignites and eases out into a divider
//   0.45-1.05s : OLO wordmark reveals (left-to-right wipe)
//   1.05-1.50s : clean hold with a subtle divider pulse
// ---------------------------------------------------------------------------

static float easeOut(float t) { if (t < 0) t = 0; if (t > 1) t = 1; return 1.0f - (1.0f - t) * (1.0f - t); }
static float clamp01(float t) { if (t < 0) t = 0; if (t > 1) t = 1; return t; }

static void runBootSplash() {
  if (!displayOk) return;
  const int totalFrames = (int)(1.5f * 30.0f);  // 45 frames at 30 FPS = 1.5 s
  const uint16_t frameDelayMs = 1000 / 30;
  uint8_t *buf = display.getBuffer();

  for (int f = 0; f < totalFrames; ++f) {
    float t = (float)f / (float)(totalFrames - 1);
    memset(buf, 0, 1024);

    // ---- Phase 1 (0.00-0.55s): center pixel ignites -> horizontal baseline divider ----
    float p1 = clamp01(t / 0.30f);  // 0.45/1.5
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

    // ---- Phase 2 (0.45-1.05s): OLO wordmark smoothly reveals ----
    float p2 = clamp01((t - 0.30f) / 0.40f);  // (0.45..1.05)/1.5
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

    // ---- Phase 3 (1.05-1.50s): hold the settled OLO logo, divider breathing ----
    float p3 = clamp01((t - 0.70f) / 0.30f);  // (1.05..1.50)/1.5
    if (p3 > 0.0f) {
      // gentle pulse: a second divider line blinks every ~200 ms during the hold
      if ((f % 12) < 6) display.drawFastHLine(left, dividerY + 1, right - left + 1, SSD1306_WHITE);
    }

    // (the hold pulse lives in Phase 3 above; no further branding on screen)

    display.display();
    delay(frameDelayMs);
    yield();
  }

  // Settle on the clean OLO logo for the final frame, then hand over to the main face.
  display.clearDisplay();
  centerText("OLO", 4, 10);
  display.drawFastHLine(36, 44, 57, SSD1306_WHITE);
  display.display();
}

// Kept for compatibility; the 1.5 s boot splash supersedes it.
static void showSplash() {
  runBootSplash();
}

// Tiny corner antenna: a 4x4 px dot in the bottom-right corner while Wi-Fi
// is on (including the 10 s boot window). It vanishes the moment the radio
// turns off, replacing the old "WiFi Ns" countdown text.
static void drawWifiDot() {
  if (!wifiEnabled || devOtaMode) return;
  display.fillRect(124, 60, 4, 4, SSD1306_WHITE);
}

static uint8_t burnShiftBuf[1024];

// Burn-in protection: every minute the whole main face shifts by 1 px through
// a 4-step pattern, so static pixels never sit in one place.
static void applyBurnInShift() {
  uint32_t step = (syncValid ? (currentEpoch() / 60UL) : (millis() / 60000UL)) % 4UL;
  int dx = (step == 1 || step == 3) ? 1 : 0;
  int dy = (step == 2 || step == 3) ? 1 : 0;
  if (!dx && !dy) return;
  uint8_t *buf = display.getBuffer();
  memcpy(burnShiftBuf, buf, 1024);
  memset(buf, 0, 1024);
  for (int y = 0; y < 64; y++) {
    for (int x = 0; x < 128; x++) {
      int sx = x - dx, sy = y - dy;
      if (sx < 0 || sy < 0) continue;
      if (burnShiftBuf[sx + (sy >> 3) * 128] & (1 << (sy & 7))) {
        buf[x + (y >> 3) * 128] |= (uint8_t)(1 << (y & 7));
      }
    }
  }
}

// Main face renderer. activeFace "dashboard" draws the fully customizable
// Custom Watch (faceMode 0, /layout.bin v2); activeFace "minimal" draws the
// Clean Minimal Clock (faceMode 3). No product branding is drawn here — the
// OLO logo lives only in the 1.5 s boot splash. Unsynced time shows "--:--"
// placeholders instead of a brand screen.
static void drawIdle() {
  if (!displayOk) return;
  lastIdleDraw = millis();
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);

  uint32_t local = currentEpoch() + (int32_t)syncTz;
  time_t t = (time_t)local;
  struct tm tmv;
  gmtime_r(&t, &tmv);

  char timeBuf[8], dateBuf[16], dayBuf[12], secBuf[4], ampmBuf[4];
  if (syncValid) {
    strftime(timeBuf, sizeof(timeBuf), faceCfg.use24h ? "%H:%M" : "%I:%M", &tmv);
    strftime(dateBuf, sizeof(dateBuf), "%a %d %b", &tmv);
    strftime(dayBuf, sizeof(dayBuf), "%A", &tmv);
    strftime(ampmBuf, sizeof(ampmBuf), "%p", &tmv);
    snprintf(secBuf, sizeof(secBuf), ":%02d", tmv.tm_sec);
  } else {
    strcpy(timeBuf, "--:--");
    strcpy(dateBuf, "-- ---");
    strcpy(dayBuf, "---");
    strcpy(ampmBuf, "");
    secBuf[0] = 0;
  }

  auto textW = [](const char *s, uint8_t size) { return (int)strlen(s) * 6 * size; };
  char slotBuf[24];
  auto slotText = [&](uint8_t slot) {
    switch (slot) {
      case 1: snprintf(slotBuf, sizeof(slotBuf), "%s", dateBuf); break;
      case 2:
        if (syncBatt < 0) snprintf(slotBuf, sizeof(slotBuf), "--%%");
        else snprintf(slotBuf, sizeof(slotBuf), "%d%%%s", (int)syncBatt, syncCharging ? "+" : "");
        break;
      case 3: snprintf(slotBuf, sizeof(slotBuf), "%lu", (unsigned long)syncSteps); break;
      case 4: {
        int ta = syncTemp10 < 0 ? -syncTemp10 : syncTemp10;
        snprintf(slotBuf, sizeof(slotBuf), "%s%d.%dC %s", syncTemp10 < 0 ? "-" : "", ta / 10, ta % 10,
                 weatherLabel(syncIcon));
        break;
      }
      case 5: snprintf(slotBuf, sizeof(slotBuf), "%s", dayBuf); break;
      default: slotBuf[0] = 0; break;
    }
  };

  if (activeFace == "minimal") {
    // Clean Minimal Clock (faceMode 3): time + date, nothing else.
    display.setTextSize(3);
    int w = textW(timeBuf, 3);
    int x = (128 - w) / 2;
    if (x < 0) x = 0;
    display.setCursor(x, 14);
    display.print(timeBuf);
    if (faceCfg.showSeconds && secBuf[0]) {
      display.setTextSize(1);
      display.setCursor(x + w + 2, 30);
      display.print(secBuf);
    }
    if (!faceCfg.use24h && ampmBuf[0]) {
      display.setTextSize(1);
      display.setCursor(x + w + 2, 38);
      display.print(ampmBuf);
    }
    display.setTextSize(1);
    int dw = textW(dateBuf, 1);
    display.setCursor((128 - dw) / 2, 46);
    display.print(dateBuf);
  } else {
    // Custom Watch (faceMode 0): top slots, configurable clock, bottom slot.
    display.setTextSize(1);
    slotText(faceCfg.topLeft);
    if (slotBuf[0]) {
      display.setCursor(2, 1);
      display.print(slotBuf);
    }
    slotText(faceCfg.topRight);
    if (slotBuf[0]) {
      display.setCursor(126 - textW(slotBuf, 1), 1);
      display.print(slotBuf);
    }

    switch (faceCfg.clockStyle) {
      case CLOCK_BIG: {
        display.setTextSize(3);
        int w = textW(timeBuf, 3);
        int x = (128 - w) / 2;
        if (x < 0) x = 0;
        display.setCursor(x, 14);
        display.print(timeBuf);
        if (faceCfg.showSeconds && secBuf[0]) {
          display.setTextSize(1);
          display.setCursor(x + w + 2, 30);
          display.print(secBuf);
        }
        if (!faceCfg.use24h && ampmBuf[0]) {
          display.setTextSize(1);
          display.setCursor(x + w + 2, 38);
          display.print(ampmBuf);
        }
        break;
      }
      case CLOCK_CENTER: {
        display.setTextSize(2);
        int w = textW(timeBuf, 2);
        int x = (128 - w) / 2;
        if (x < 0) x = 0;
        display.setCursor(x, 24);
        display.print(timeBuf);
        if (faceCfg.showSeconds && secBuf[0]) {
          display.setTextSize(1);
          display.setCursor(x + w + 2, 36);
          display.print(secBuf);
        }
        if (!faceCfg.use24h && ampmBuf[0]) {
          display.setTextSize(1);
          display.setCursor(x + w + 2, 44);
          display.print(ampmBuf);
        }
        break;
      }
      case CLOCK_SPLIT: {
        display.setTextSize(2);
        display.setCursor(2, 18);
        display.print(timeBuf);
        if (faceCfg.showSeconds && secBuf[0]) {
          display.setTextSize(1);
          display.setCursor(4, 36);
          display.print(secBuf);
        }
        if (!faceCfg.use24h && ampmBuf[0]) {
          display.setTextSize(1);
          display.setCursor(4, 44);
          display.print(ampmBuf);
        }
        char splitDate[8];
        if (syncValid) strftime(splitDate, sizeof(splitDate), "%d %b", &tmv);
        else strcpy(splitDate, "-- ---");
        display.setTextSize(1);
        display.setCursor(126 - textW(splitDate, 1), 26);
        display.print(splitDate);
        break;
      }
      case CLOCK_ANALOG: {
        const int cx = 34, cy = 32, r = 25;
        display.drawCircle(cx, cy, r, SSD1306_WHITE);
        for (int i = 0; i < 12; i++) {
          float a = (i * 30.0f - 90.0f) * 0.0174533f;
          int x1 = cx + (int)(cosf(a) * (r - 3));
          int y1 = cy + (int)(sinf(a) * (r - 3));
          int x2 = cx + (int)(cosf(a) * (r - 1));
          int y2 = cy + (int)(sinf(a) * (r - 1));
          display.drawLine(x1, y1, x2, y2, SSD1306_WHITE);
        }
        if (syncValid) {
          float ha = (((tmv.tm_hour % 12) + tmv.tm_min / 60.0f) * 30.0f - 90.0f) * 0.0174533f;
          float ma = ((tmv.tm_min + tmv.tm_sec / 60.0f) * 6.0f - 90.0f) * 0.0174533f;
          display.drawLine(cx, cy, cx + (int)(cosf(ha) * 13), cy + (int)(sinf(ha) * 13), SSD1306_WHITE);
          display.drawLine(cx, cy, cx + (int)(cosf(ma) * 19), cy + (int)(sinf(ma) * 19), SSD1306_WHITE);
          if (faceCfg.showSeconds) {
            float sa = (tmv.tm_sec * 6.0f - 90.0f) * 0.0174533f;
            display.drawLine(cx, cy, cx + (int)(cosf(sa) * 21), cy + (int)(sinf(sa) * 21), SSD1306_WHITE);
          }
        }
        display.setTextSize(1);
        display.setCursor(68, 20);
        display.print(timeBuf);
        if (!faceCfg.use24h && ampmBuf[0]) {
          display.setCursor(68, 29);
          display.print(ampmBuf);
        }
        display.setCursor(68, 38);
        display.print(dateBuf);
        break;
      }
      default: break;  // CLOCK_HIDDEN: widgets only
    }

    // Bottom row slot.
    display.setTextSize(1);
    switch (faceCfg.bottom) {
      case BSLOT_DATE:
        display.setCursor(2, 54);
        display.print(dateBuf);
        break;
      case BSLOT_STEPS_WEATHER: {
        int ta = syncTemp10 < 0 ? -syncTemp10 : syncTemp10;
        char b[32];
        snprintf(b, sizeof(b), "%lu %s%d.%dC %s", (unsigned long)syncSteps,
                 syncTemp10 < 0 ? "-" : "", ta / 10, ta % 10, weatherLabel(syncIcon));
        display.setCursor(2, 54);
        display.print(b);
        break;
      }
      case BSLOT_BATTERY_BAR: {
        int pct = syncBatt < 0 ? 0 : (syncBatt > 100 ? 100 : syncBatt);
        display.drawRect(2, 57, 116, 5, SSD1306_WHITE);
        int w = (112 * pct) / 100;
        if (w > 0) display.fillRect(3, 58, w, 3, SSD1306_WHITE);
        break;
      }
      case BSLOT_VISUALIZER: {
        for (int i = 0; i < 20; i++) {
          int x = 2 + i * 6;
          uint32_t ph = (millis() / 110UL) + (uint32_t)i * 3UL;
          int h = 2 + (int)(ph % 7UL);
          if (config.micEnabled) h += (int)micLevel * 2;
          if (h > 9) h = 9;
          display.fillRect(x, 63 - h, 4, h, SSD1306_WHITE);
        }
        break;
      }
      default: break;
    }
  }

  if (faceCfg.showBorder) display.drawRect(0, 0, 128, 64, SSD1306_WHITE);
  if (faceCfg.burnInShift) applyBurnInShift();
  if (faceCfg.invertDisplay) {
    uint8_t *buf = display.getBuffer();
    for (int i = 0; i < 1024; i++) buf[i] = (uint8_t)~buf[i];
  }
  drawWifiDot();
  display.display();
}

static void drawConnecting() {
  if (!displayOk) return;
  display.clearDisplay();
  centerText("joining Wi-Fi", 1, 26);
  centerText("please wait", 1, 37);
  display.display();
}

// ---------------------------------------------------------------------------
// FACE_EMO — procedural 30 FPS robot face
// ---------------------------------------------------------------------------

static void setEmoMood(uint8_t mood, uint32_t holdMs) {
  emoMood = mood;
  emoMoodUntil = millis() + holdMs;
  activeFace = "emo";
  lastIdleDraw = 0;
  if (mood >= 1 && mood <= 3) sendTelemetry(EVT_EMO, mood, 0, 0);
  if (mood == 1) Serial.println(F("[emo] happy ^ ^"));
  else if (mood == 2) Serial.println(F("[emo] startled O_O"));
  else if (mood == 3) Serial.println(F("[emo] dizzy @_@"));
}

static void drawEmoFace() {
  if (!displayOk) return;
  uint32_t now = millis();
  if (emoMood != 0 && (int32_t)(now - emoMoodUntil) > 0) emoMood = 0;
  if (emoNextBlinkMs == 0) emoNextBlinkMs = now + 3000;
  if ((int32_t)(now - emoNextBlinkMs) >= 0) {
    emoBlinkUntil = now + 140;
    emoNextBlinkMs = now + 3000 + (now % 2000);  // blink every 3-5 s
  }
  bool blinking = (int32_t)(now - emoBlinkUntil) < 0;
  if ((int32_t)(now - emoNextGlanceMs) >= 0) {
    emoGlanceX = (int8_t)((now / 700) % 5) - 2;
    emoGlanceY = (int8_t)((now / 1100) % 3) - 1;
    emoNextGlanceMs = now + 1200 + (now % 1500);
  }

  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  const int eyeW = 30, eyeH = 34, eyeY = 14;
  const int leftX = 24, rightX = 74;
  int dx = emoGlanceX * 2;
  int dy = emoGlanceY;

  if (emoMood == 1) {  // happy ^ ^
    display.drawLine(leftX, eyeY + 24, leftX + 15, eyeY + 6, SSD1306_WHITE);
    display.drawLine(leftX + 15, eyeY + 6, leftX + 30, eyeY + 24, SSD1306_WHITE);
    display.drawLine(rightX, eyeY + 24, rightX + 15, eyeY + 6, SSD1306_WHITE);
    display.drawLine(rightX + 15, eyeY + 6, rightX + 30, eyeY + 24, SSD1306_WHITE);
    display.drawLine(48, 52, 64, 58, SSD1306_WHITE);
    display.drawLine(64, 58, 80, 52, SSD1306_WHITE);
  } else if (emoMood == 3) {  // dizzy @_@
    display.drawCircle(leftX + 15 + dx, eyeY + 17, 13, SSD1306_WHITE);
    display.drawCircle(rightX + 15 + dx, eyeY + 17, 13, SSD1306_WHITE);
    display.drawLine(leftX + 4, eyeY + 17, leftX + 26, eyeY + 17, SSD1306_WHITE);
    display.drawLine(leftX + 15, eyeY + 6, leftX + 15, eyeY + 28, SSD1306_WHITE);
    display.drawLine(rightX + 4, eyeY + 17, rightX + 26, eyeY + 17, SSD1306_WHITE);
    display.drawLine(rightX + 15, eyeY + 6, rightX + 15, eyeY + 28, SSD1306_WHITE);
    display.drawLine(46, 54, 52, 50, SSD1306_WHITE);
    display.drawLine(52, 50, 58, 54, SSD1306_WHITE);
    display.drawLine(58, 54, 64, 50, SSD1306_WHITE);
    display.drawLine(64, 50, 70, 54, SSD1306_WHITE);
    display.drawLine(70, 54, 76, 50, SSD1306_WHITE);
    display.drawLine(76, 50, 82, 54, SSD1306_WHITE);
  } else if (emoMood == 2) {  // startled O_O
    display.drawCircle(leftX + 15, eyeY + 17, 14, SSD1306_WHITE);
    display.drawCircle(rightX + 15, eyeY + 17, 14, SSD1306_WHITE);
    display.fillCircle(leftX + 15 + dx, eyeY + 17 + dy, 5, SSD1306_WHITE);
    display.fillCircle(rightX + 15 + dx, eyeY + 17 + dy, 5, SSD1306_WHITE);
    display.drawCircle(64, 55, 6, SSD1306_WHITE);
  } else if (blinking) {
    display.fillRect(leftX, eyeY + 15, eyeW, 4, SSD1306_WHITE);
    display.fillRect(rightX, eyeY + 15, eyeW, 4, SSD1306_WHITE);
    display.drawLine(50, 54, 78, 54, SSD1306_WHITE);
  } else {
    display.drawRoundRect(leftX, eyeY, eyeW, eyeH, 12, SSD1306_WHITE);
    display.drawRoundRect(rightX, eyeY, eyeW, eyeH, 12, SSD1306_WHITE);
    if (emoMood == 4) {  // sleepy half-lids before Light Sleep
      display.fillRect(leftX, eyeY + 18, eyeW, eyeH - 18, SSD1306_WHITE);
      display.fillRect(rightX, eyeY + 18, eyeW, eyeH - 18, SSD1306_WHITE);
      display.setTextSize(1);
      display.setCursor(100, 8); display.print(F("z"));
      display.setCursor(110, 2); display.print(F("z"));
    } else {
      display.fillCircle(leftX + 15 + dx, eyeY + 17 + dy, 6, SSD1306_WHITE);
      display.fillCircle(rightX + 15 + dx, eyeY + 17 + dy, 6, SSD1306_WHITE);
    }
    display.drawLine(52, 54, 76, 54, SSD1306_WHITE);
  }

  // antenna
  display.drawLine(64, 2, 64, 9, SSD1306_WHITE);
  display.fillCircle(64, 2, 2, SSD1306_WHITE);
  display.display();
  emoLastDrawMs = now;
}

// ---------------------------------------------------------------------------
// Offline pocket games
// ---------------------------------------------------------------------------

static const char *GAME_NAMES[5] = {"Cyber Dino", "Flappy OLO", "Shake Dice", "Reflex Sprint",
                                    "Shake Meter"};

static void gameResetBoard() {
  gameState = 0;
  gameOver = false;
  gameScore = 0;
  gameStartedMs = millis();
  gameLastTickMs = 0;
  gameDice = 1;
  gameShakeCount = 0;
  gamePosX = 16;
  gamePosY = 44;
  gameObjX = 128;
  gameObjY = 20;
  gameVelY = 0;
  gameAuxMs = 0;
  gameBest = scores.high[activeGame < 0 ? 0 : activeGame];
}

static void launchGame(int8_t id) {
  if (id < 0 || id > 4) return;
  if (animPlaying) stopAnimPlayback();
  liveMode = false;
  activeGame = id;
  gameResetBoard();
  activeFace = "game";
  lastIdleDraw = 0;
  display.clearDisplay();
  display.display();
  sendTelemetry(EVT_GAME, id, GAME_EV_START, 0);
  Serial.printf("[game] launch %d (%s)\n", id, GAME_NAMES[id]);
}

static void exitGame() {
  if (activeGame < 0) return;
  Serial.printf("[game] exit %d score=%lu best=%lu\n", activeGame, (unsigned long)gameScore,
                (unsigned long)gameBest);
  sendTelemetry(EVT_GAME, activeGame, GAME_EV_EXIT, 0);
  activeGame = -1;
  gameOver = false;
  applyConfiguredFace();
  if (activeFace == "dashboard" || activeFace == "minimal") drawIdle();
}

static void gameInput(uint8_t clicks) {
  uint32_t now = millis();
  if (activeGame < 0) return;

  if (gameOver) {
    gameResetBoard();
    return;
  }

  sendTelemetry(EVT_GAME, activeGame, GAME_EV_ACTION, 0);

  switch (activeGame) {
    case 0:  // Cyber Dino: tap = jump, double-tap = EMP blast (clear obstacle)
      if (gamePosY >= 44) gameVelY = -9;
      if (clicks >= 2) gameObjX = 128;
      break;
    case 1:  // Flappy OLO: tap = flap, double-tap = quick restart
      gameVelY = -6;
      if (clicks >= 2) gameResetBoard();
      break;
    case 2:  // Shake Dice & 8-Ball: tap cycles, double/shake rolls
      if (clicks >= 2) {
        gameDice = (uint8_t)random(1, 7);
        gameScore = gameDice;
        recordScore(2, gameDice, false);
        gameObjY = (int16_t)random(0, 6);  // 8-ball answer index
        gameAuxMs = now;
      } else {
        gameDice = (gameDice % 6) + 1;
        gameScore = gameDice;
      }
      break;
    case 3:  // Reflex Sprint
      if (gameState == 0) {
        gameState = 1;
        gameAuxMs = now + random(1500, 3500);
      } else if (gameState == 1) {
        uint32_t ms = now - gameStartedMs;
        gameScore = ms;
        gameState = 2;
        gameOver = true;
        recordScore(3, ms, true);
      } else {
        gameResetBoard();
        gameState = 1;
        gameAuxMs = now + random(1500, 3500);
      }
      break;
    case 4:  // 10s Shake Meter
      if (gameState == 0) {
        gameState = 1;
        gameStartedMs = now;
        gameShakeCount = 0;
      }
      break;
  }
}

static void drawDice(uint8_t value, int x, int y, int s) {
  display.drawRoundRect(x, y, s, s, 3, SSD1306_WHITE);
  int c = s / 4;
  int r = 2;
  auto pip = [&](int gx, int gy) {
    display.fillCircle(x + gx * c, y + gy * c, r, SSD1306_WHITE);
  };
  if (value == 1) pip(2, 2);
  else if (value == 2) { pip(1, 1); pip(3, 3); }
  else if (value == 3) { pip(1, 1); pip(2, 2); pip(3, 3); }
  else if (value == 4) { pip(1, 1); pip(3, 1); pip(1, 3); pip(3, 3); }
  else if (value == 5) { pip(1, 1); pip(3, 1); pip(2, 2); pip(1, 3); pip(3, 3); }
  else { pip(1, 1); pip(3, 1); pip(1, 2); pip(3, 2); pip(1, 3); pip(3, 3); }
}

static const char *EIGHT_BALL[6] = {"YES", "NO", "MAYBE", "ASK AGAIN", "CERTAIN", "DOUBT"};

static void serviceGame() {
  if (activeGame < 0 || !displayOk) return;
  uint32_t now = millis();
  if (now - gameLastTickMs < 33) return;
  uint32_t dt = gameLastTickMs == 0 ? 33 : (now - gameLastTickMs);
  gameLastTickMs = now;

  static int8_t overReported = -1;
  if (gameOver && overReported != activeGame) {
    overReported = activeGame;
    sendTelemetry(EVT_GAME, activeGame, GAME_EV_OVER, 0);
  } else if (!gameOver) {
    overReported = -1;
  }

  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  display.setTextSize(1);

  switch (activeGame) {
    case 0: {  // Cyber Dino
      if (!gameOver) {
        gamePosY += gameVelY;
        gameVelY += 2;
        if (gamePosY >= 44) { gamePosY = 44; gameVelY = 0; }
        gameObjX -= 4;
        if (gameObjX < -10) gameObjX = 128;
        gameScore += dt / 100;
        if (gameObjX < 30 && gameObjX > 6 && gamePosY > 32) {
          gameOver = true;
          recordScore(0, gameScore, false);
        }
      }
      display.drawFastHLine(0, 57, 128, SSD1306_WHITE);
      display.fillRect(16, gamePosY, 12, 13, SSD1306_WHITE);
      display.fillRect(gameObjX, 45, 8, 12, SSD1306_WHITE);
      display.setCursor(0, 0);
      display.print(F("DINO "));
      display.print((unsigned long)gameScore);
      if (gameOver) centerText("GAME OVER - TAP", 1, 4);
      break;
    }
    case 1: {  // Flappy OLO
      if (!gameOver) {
        gameVelY += 1;
        if (gameVelY > 8) gameVelY = 8;
        gamePosY += gameVelY;
        gameObjX -= 3;
        if (gameObjX < -14) {
          gameObjX = 128;
          gameObjY = (int16_t)random(6, 44);
          gameScore++;
          recordScore(1, gameScore, false);
        }
        if (gamePosY < 0 || gamePosY > 54) gameOver = true;
        if (gameObjX < 32 && gameObjX > 4 && (gamePosY < gameObjY || gamePosY > gameObjY + 22))
          gameOver = true;
      }
      display.fillRect(16, gamePosY, 12, 8, SSD1306_WHITE);
      display.fillRect(gameObjX, 0, 8, gameObjY, SSD1306_WHITE);
      display.fillRect(gameObjX, gameObjY + 22, 8, 64 - (gameObjY + 22), SSD1306_WHITE);
      display.setCursor(0, 0);
      display.print(F("FLAP "));
      display.print((unsigned long)gameScore);
      if (gameOver) centerText("TAP TO RESTART", 1, 4);
      break;
    }
    case 2: {  // Shake Dice & 8-Ball
      drawDice(gameDice, 18, 16, 40);
      display.setCursor(70, 14);
      display.print(F("DICE"));
      display.setCursor(70, 28);
      display.print(F("BEST "));
      display.print((unsigned long)scores.high[2]);
      display.setCursor(70, 42);
      if (gameAuxMs && now - gameAuxMs < 4000) display.print(EIGHT_BALL[gameObjY % 6]);
      else display.print(F("TAP/DOUBLE"));
      break;
    }
    case 3: {  // Reflex Sprint
      if (gameState == 0) {
        centerText("REFLEX", 2, 10);
        centerText("TAP WHEN GO", 1, 40);
      } else if (gameState == 1) {
        if ((int32_t)(now - gameAuxMs) < 0) {
          centerText("WAIT...", 2, 20);
        } else {
          display.fillRect(0, 0, 128, 64, SSD1306_WHITE);
          display.setTextColor(SSD1306_BLACK);
          centerText("TAP!", 3, 14);
          display.setTextColor(SSD1306_WHITE);
        }
      } else {
        centerText("REFLEX", 1, 6);
        char buf[16];
        snprintf(buf, sizeof(buf), "%lu ms", (unsigned long)gameScore);
        centerText(buf, 2, 22);
        centerText("TAP TO RETRY", 1, 50);
      }
      break;
    }
    case 4: {  // 10s Shake Meter
      if (gameState == 0) {
        centerText("SHAKE METER", 1, 8);
        centerText("TAP TO START", 2, 24);
        centerText("SHAKE 10s", 1, 52);
      } else {
        uint32_t elapsed = now - gameStartedMs;
        int secs = (int)(elapsed / 1000);
        if (elapsed >= 10000) {
          gameState = 2;
          gameOver = true;
          gameScore = gameShakeCount;
          recordScore(4, gameScore, false);
          elapsed = 10000;
        }
        int bar = (int)((elapsed * 120UL) / 10000UL);
        if (bar > 120) bar = 120;
        display.drawRect(4, 8, 120, 6, SSD1306_WHITE);
        display.fillRect(4, 8, bar, 6, SSD1306_WHITE);
        char buf[20];
        snprintf(buf, sizeof(buf), "%d.%us", secs, (unsigned)((elapsed / 100) % 10));
        centerText(buf, 1, 18);
        snprintf(buf, sizeof(buf), "SHAKES %lu", (unsigned long)gameShakeCount);
        centerText(buf, 2, 30);
        if (gameState == 2) centerText("TAP TO RETRY", 1, 52);
      }
      break;
    }
  }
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
static bool resumeLastAnimation() {
  File f = LittleFS.open("/last.txt", "r");
  if (!f) return false;
  String path = f.readStringUntil('\n');
  f.close();
  path.trim();
  if (path.length() && LittleFS.exists(path)) {
    if (startAnimPlayback(path)) {
      Serial.printf("[anim] resumed %s (%u frames @ %u fps)\n", path.c_str(), animFrames, animFps);
      lastIdleDraw = 0;
      return true;
    }
  }
  return false;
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
      if (faceCfg.faceMode != FACE_SAVED_ANIM) applyConfiguredFace();
      else activeFace = "dashboard";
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

static void sanitizeFaceLayout(FaceLayout &c) {
  if (c.faceMode > FACE_MINIMAL) c.faceMode = FACE_CUSTOM;
  if (c.clockStyle > CLOCK_HIDDEN) c.clockStyle = CLOCK_BIG;
  if (c.topLeft > SLOT_DAY) c.topLeft = SLOT_OFF;
  if (c.topRight > SLOT_DAY) c.topRight = SLOT_OFF;
  if (c.bottom > BSLOT_VISUALIZER) c.bottom = BSLOT_OFF;
}

// Parses a v1 (16-byte) or v2 (32-byte) layout image. v1 widget flags migrate
// to the v2 defaults so an old layout file keeps its previous look.
static bool parseFaceLayout(const uint8_t *b, size_t len, FaceLayout &out) {
  if (len < 16 || b[0] != 'Q' || b[1] != 'X') return false;
  out = FaceLayout();
  if (b[2] == 1) {
    uint8_t f = b[3];
    out.use24h = (f & 0x40) != 0;
    out.burnInShift = (f & 0x80) != 0;
    out.clockStyle = (f & 0x01) ? CLOCK_BIG : CLOCK_HIDDEN;
    out.fontId = b[4];
    out.timerMinutes = b[5];
    out.tintId = b[6];
    out.contrast = b[7];
    out.weatherIcon = b[8];
    out.legacyFlags = f;
    if (!(f & 0x08)) out.topRight = SLOT_OFF;                    // battery widget was hidden
    if (!(f & 0x04) && !(f & 0x02)) out.bottom = BSLOT_OFF;      // steps+weather were hidden
    return true;
  }
  if (b[2] != 2 || len < 32) return false;
  uint8_t fl = b[3];
  out.use24h = (fl & 0x01) != 0;
  out.showSeconds = (fl & 0x02) != 0;
  out.showBorder = (fl & 0x04) != 0;
  out.invertDisplay = (fl & 0x08) != 0;
  out.burnInShift = (fl & 0x10) != 0;
  out.fontId = b[4];
  out.timerMinutes = b[5];
  out.tintId = b[6];
  out.contrast = b[7];
  out.weatherIcon = b[8];
  out.faceMode = b[9];
  out.clockStyle = b[10];
  out.topLeft = b[11];
  out.topRight = b[12];
  out.bottom = b[13];
  out.legacyFlags = b[16];
  sanitizeFaceLayout(out);
  return true;
}

static void serializeFaceLayout(const FaceLayout &c, uint8_t *b) {
  memset(b, 0, 32);
  b[0] = 'Q';
  b[1] = 'X';
  b[2] = 2;
  uint8_t fl = 0;
  if (c.use24h) fl |= 0x01;
  if (c.showSeconds) fl |= 0x02;
  if (c.showBorder) fl |= 0x04;
  if (c.invertDisplay) fl |= 0x08;
  if (c.burnInShift) fl |= 0x10;
  b[3] = fl;
  b[4] = c.fontId;
  b[5] = c.timerMinutes;
  b[6] = c.tintId;
  b[7] = c.contrast;
  b[8] = c.weatherIcon;
  b[9] = c.faceMode;
  b[10] = c.clockStyle;
  b[11] = c.topLeft;
  b[12] = c.topRight;
  b[13] = c.bottom;
  b[16] = c.legacyFlags;
}

// ---------------------------------------------------------------------------
// Built-in VideoFrame_R4 animation (embedded in the app image, PROGMEM).
// A single OTA .bin therefore always has the front-page animation, even when
// LittleFS is empty/old. A one-time "clean slate" marker wipes legacy data.
// ---------------------------------------------------------------------------

static const char *BUILTIN_ANIM_PATH = "/anim/VideoFrame_R4.anim";
static const char *CLEAN_SLATE_MARKER = "/clean.v3";
static const char *BUILTIN_LMN_PATH = "/anim/LoveMeNot.anim";
static const char *LMN_MARKER = "/lmn.v1";

static bool writeBuiltinAnimFile() {
  LittleFS.remove(BUILTIN_ANIM_PATH);
  File f = LittleFS.open(BUILTIN_ANIM_PATH, "w");
  if (!f) return false;
  uint8_t chunk[1024];
  size_t total = 0;
  for (size_t off = 0; off < OLO_R4_ANIM_SIZE; off += sizeof(chunk)) {
    size_t n = OLO_R4_ANIM_SIZE - off;
    if (n > sizeof(chunk)) n = sizeof(chunk);
    memcpy_P(chunk, OLO_R4_ANIM + off, n);
    if (f.write(chunk, n) != n) {
      f.close();
      LittleFS.remove(BUILTIN_ANIM_PATH);
      return false;
    }
    total += n;
  }
  f.close();
  return total == OLO_R4_ANIM_SIZE;
}

static bool builtinAnimPresent() {
  if (!LittleFS.exists(BUILTIN_ANIM_PATH)) return false;
  File f = LittleFS.open(BUILTIN_ANIM_PATH, "r");
  if (!f) return false;
  bool ok = f.size() == OLO_R4_ANIM_SIZE;
  f.close();
  return ok;
}

static bool ensureBuiltinAnim() {
  if (builtinAnimPresent()) return true;
  bool ok = writeBuiltinAnimFile();
  Serial.printf("[anim] builtin VideoFrame_R4 %s (%u bytes)\n",
                ok ? "installed" : "install FAILED", (unsigned)OLO_R4_ANIM_SIZE);
  return ok;
}

// Built-in "Love Me Not" animation (400 frames @ 8 fps, 128x64, from the
// ESP32-SH1106-LOVE-ME-NOT project). Stored PackBits-compressed in PROGMEM
// and expanded into an OLO .anim file on demand.
static bool writeBuiltinLmnAnimFile() {
  LittleFS.remove(BUILTIN_LMN_PATH);
  File f = LittleFS.open(BUILTIN_LMN_PATH, "w");
  if (!f) return false;
  uint8_t hdr[6] = {'Q', 'X', (uint8_t)(OLO_LMN_FRAMES & 0xFF), (uint8_t)(OLO_LMN_FRAMES >> 8),
                    OLO_LMN_FPS, 0x01};
  if (f.write(hdr, sizeof(hdr)) != sizeof(hdr)) {
    f.close();
    LittleFS.remove(BUILTIN_LMN_PATH);
    return false;
  }
  uint8_t frame[FRAME_BYTES];
  size_t in = 0, out = 0, framePos = 0;
  bool ok = true;
  while (out < OLO_LMN_RAW_SIZE && ok) {
    if (in >= OLO_LMN_PACKED_SIZE) { ok = false; break; }
    uint8_t ctrl = pgm_read_byte(OLO_LMN_ANIM_PACKED + in++);
    if (ctrl < 128) {
      size_t n = (size_t)ctrl + 1;
      if (in + n > OLO_LMN_PACKED_SIZE || out + n > OLO_LMN_RAW_SIZE) { ok = false; break; }
      while (n--) {
        frame[framePos++] = pgm_read_byte(OLO_LMN_ANIM_PACKED + in++);
        out++;
        if (framePos == FRAME_BYTES) {
          if (f.write(frame, FRAME_BYTES) != FRAME_BYTES) { ok = false; break; }
          framePos = 0;
        }
      }
    } else {
      size_t n = 257 - ctrl;
      if (in >= OLO_LMN_PACKED_SIZE || out + n > OLO_LMN_RAW_SIZE) { ok = false; break; }
      uint8_t v = pgm_read_byte(OLO_LMN_ANIM_PACKED + in++);
      while (n--) {
        frame[framePos++] = v;
        out++;
        if (framePos == FRAME_BYTES) {
          if (f.write(frame, FRAME_BYTES) != FRAME_BYTES) { ok = false; break; }
          framePos = 0;
        }
      }
    }
  }
  f.close();
  if (!ok || framePos != 0 || out != OLO_LMN_RAW_SIZE) {
    LittleFS.remove(BUILTIN_LMN_PATH);
    return false;
  }
  return true;
}

static bool builtinLmnAnimPresent() {
  if (!LittleFS.exists(BUILTIN_LMN_PATH)) return false;
  File f = LittleFS.open(BUILTIN_LMN_PATH, "r");
  if (!f) return false;
  bool ok = f.size() == (size_t)ANIM_HEADER + (size_t)OLO_LMN_FRAMES * FRAME_BYTES;
  f.close();
  return ok;
}

static bool ensureBuiltinLmnAnim() {
  if (builtinLmnAnimPresent()) return true;
  bool ok = writeBuiltinLmnAnimFile();
  Serial.printf("[anim] builtin LoveMeNot %s (%u frames @ %u fps)\n",
                ok ? "installed" : "install FAILED", (unsigned)OLO_LMN_FRAMES,
                (unsigned)OLO_LMN_FPS);
  return ok;
}

// Removes user data / old saved animations / old layout+config and installs
// the built-in VideoFrame_R4 as the main face (faceMode = Saved Animation).
static void factoryWipeLittleFS() {
  static const char *victims[] = {"/layout.bin", "/config.bin", "/scores.bin", "/state.bin",
                                  "/last.txt", "/wifi.txt"};
  for (size_t i = 0; i < sizeof(victims) / sizeof(victims[0]); ++i) {
    if (LittleFS.exists(victims[i])) LittleFS.remove(victims[i]);
  }
  String oldAnims[24];
  int oldCount = 0;
  Dir dir = LittleFS.openDir("/anim");
  while (dir.next() && oldCount < 24) {
    if (dir.isFile()) oldAnims[oldCount++] = dir.fileName();
  }
  for (int i = 0; i < oldCount; ++i) {
    LittleFS.remove(String("/anim/") + oldAnims[i]);
  }

  configDefaults();
  saveConfig();
  scoresDefaults();
  saveScores();
  faceCfg = FaceLayout();
  layoutValid = false;

  ensureBuiltinAnim();
  ensureBuiltinLmnAnim();
  File last = LittleFS.open("/last.txt", "w");
  if (last) {
    last.print(BUILTIN_LMN_PATH);
    last.close();
  }
  FaceLayout fresh;
  fresh.faceMode = FACE_SAVED_ANIM;
  uint8_t raw[32];
  serializeFaceLayout(fresh, raw);
  File lf = LittleFS.open("/layout.bin", "w");
  if (lf) {
    lf.write(raw, 32);
    lf.close();
  }
  File mark = LittleFS.open(CLEAN_SLATE_MARKER, "w");
  if (mark) {
    mark.print("r4");
    mark.close();
  }
  File lmnMark = LittleFS.open(LMN_MARKER, "w");
  if (lmnMark) {
    lmnMark.print("lmn");
    lmnMark.close();
  }
  Serial.println(F("[fs] clean slate: wiped old data, Love Me Not + VideoFrame_R4 installed"));
}

static void cleanSlateIfNeeded() {
  if (LittleFS.exists(CLEAN_SLATE_MARKER)) return;
  factoryWipeLittleFS();
}

// One-time v2.2.0 install: add Love Me Not to /anim and make it the main face.
// Runs after the v2.1.0 clean slate (which already installs it) or on its own
// for devices upgrading from 2.1.0 so existing settings are preserved.
static void ensureLmnFrontPageIfNeeded() {
  if (LittleFS.exists(LMN_MARKER)) return;
  ensureBuiltinAnim();
  ensureBuiltinLmnAnim();
  File last = LittleFS.open("/last.txt", "w");
  if (last) {
    last.print(BUILTIN_LMN_PATH);
    last.close();
  }
  faceCfg.faceMode = FACE_SAVED_ANIM;
  serializeFaceLayout(faceCfg, layoutBytes);
  File lf = LittleFS.open("/layout.bin", "w");
  if (lf) {
    lf.write(layoutBytes, 32);
    lf.close();
  }
  layoutValid = true;
  File mark = LittleFS.open(LMN_MARKER, "w");
  if (mark) {
    mark.print("lmn");
    mark.close();
  }
  Serial.println(F("[anim] Love Me Not installed as the main face (400 frames @ 8 fps)"));
}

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

  cleanSlateIfNeeded();

  File f = LittleFS.open("/layout.bin", "r");
  if (f) {
    uint8_t data[32];
    size_t n = f.read(data, sizeof(data));
    f.close();
    FaceLayout parsed;
    if (n >= 16 && parseFaceLayout(data, n, parsed)) {
      faceCfg = parsed;
      layoutValid = true;
      serializeFaceLayout(faceCfg, layoutBytes);
      applyContrast(faceCfg.contrast);
    }
  }
  ensureLmnFrontPageIfNeeded();
}

static bool saveLayoutCurrent() {
  serializeFaceLayout(faceCfg, layoutBytes);
  File f = LittleFS.open("/layout.bin", "w");
  if (!f) return false;
  size_t written = f.write(layoutBytes, 32);
  f.close();
  if (written != 32) return false;
  layoutValid = true;
  applyContrast(faceCfg.contrast);
  saveState();  // persist face/widget changes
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

// GET /hello — cheap identity probe for automatic Android app detection.
static void sendHello(WiFiClient &client) {
  String json = F("{\"device\":\"OLO-QUX\",\"proto\":");
  json += String(OLO_PROTOCOL_VERSION);
  json += F(",\"fw\":\"");
  json += OLO_FW_VERSION;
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
  if (activeGame < 0 && !liveMode) applyConfiguredFace();
  saveState(); // persist on /sync
  Serial.printf("[sync] epoch=%lu tz=%ld temp=%dC steps=%lu batt=%d chg=%d\n",
                (unsigned long)syncEpoch, (long)syncTz, (int)syncTemp10 / 10,
                (unsigned long)syncSteps, (int)syncBatt, syncCharging ? 1 : 0);
  sendResponse(client, 200, "application/json", F("{\"ok\":true}"));
}

static void handleLayout(WiFiClient &client, const HttpRequest &req) {
  if (req.contentLength < 16) {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 400, "layout needs 16 or 32 bytes");
    return;
  }
  uint8_t buf[64];
  size_t got = 0;
  if (!readFixed(client, req.contentLength, buf, sizeof(buf), got)) {
    sendText(client, 400, "layout body incomplete");
    return;
  }
  FaceLayout parsed;
  if (!parseFaceLayout(buf, got, parsed)) {
    sendText(client, 400, "bad layout magic/version");
    return;
  }
  faceCfg = parsed;
  if (!saveLayoutCurrent()) {
    sendText(client, 500, "layout save failed");
    return;
  }
  if (activeGame < 0 && !liveMode) applyConfiguredFace();
  Serial.printf("[layout] v%u face=%u clock=%u TL=%u TR=%u B=%u font=%u contrast=%u\n",
                (unsigned)buf[2], faceCfg.faceMode, faceCfg.clockStyle, faceCfg.topLeft,
                faceCfg.topRight, faceCfg.bottom, faceCfg.fontId, faceCfg.contrast);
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
  // OLO firmware images begin with 0xE9. This also protects against
  // accidentally flashing the Android app's 96 KB demo blob.
  if (first != 0xE9) {
    drainBody(client, req.contentLength - 1);
    sendText(client, 400, "not an OLO firmware image (expected 0xE9)");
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

// ---------------------------------------------------------------------------
// /config, /scores, /launch_game
// ---------------------------------------------------------------------------

static bool jsonKeyInt(const String &body, const char *key, long &out) {
  String needle = String("\"") + key + "\"";
  int p = body.indexOf(needle);
  if (p < 0) return false;
  int colon = body.indexOf(':', p + (int)needle.length());
  if (colon < 0) return false;
  int i = colon + 1;
  int len = (int)body.length();
  while (i < len && (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n')) i++;
  int start = i;
  if (i < len && (body[i] == '-' || body[i] == '+')) i++;
  while (i < len && body[i] >= '0' && body[i] <= '9') i++;
  if (i == start) return false;
  out = body.substring(start, i).toInt();
  return true;
}

static bool jsonKeyArray4(const String &body, const char *key, uint8_t *out) {
  String needle = String("\"") + key + "\"";
  int p = body.indexOf(needle);
  if (p < 0) return false;
  int open = body.indexOf('[', p + (int)needle.length());
  if (open < 0) return false;
  int close = body.indexOf(']', open + 1);
  if (close < 0) return false;
  int idx = 0;
  int i = open + 1;
  while (i < close && idx < 4) {
    while (i < close && (body[i] == ' ' || body[i] == ',' || body[i] == '\r' || body[i] == '\n')) i++;
    int start = i;
    while (i < close && body[i] >= '0' && body[i] <= '9') i++;
    if (i > start) out[idx++] = (uint8_t)body.substring(start, i).toInt();
    else i++;
  }
  return idx > 0;
}

static void sendConfig(WiFiClient &client) {
  String json;
  json.reserve(360);
  json += F("{\"clickWindowMs\":");
  json += String(config.clickWindowMs);
  json += F(",\"holdMs\":");
  json += String(config.holdMs);
  json += F(",\"bootWifiSec\":");
  json += String(config.bootWifiSec);
  json += F(",\"offlineActions\":[");
  for (uint8_t i = 0; i < 4; ++i) {
    if (i) json += ',';
    json += String(config.offlineActions[i]);
  }
  json += F("],\"onlineActions\":[");
  for (uint8_t i = 0; i < 4; ++i) {
    if (i) json += ',';
    json += String(config.onlineActions[i]);
  }
  json += F("],\"autoCallButton\":");
  json += String(config.autoCallButton);
  json += F(",\"shakeEnabled\":");
  json += String(config.shakeEnabled);
  json += F(",\"shakeSensitivity\":");
  json += String(config.shakeSensitivity);
  json += F(",\"shakeAction\":");
  json += String(config.shakeAction);
  json += F(",\"micEnabled\":");
  json += String(config.micEnabled);
  json += F(",\"micSensitivity\":");
  json += String(config.micSensitivity);
  json += F(",\"micAction\":");
  json += String(config.micAction);
  json += F(",\"faceMode\":");
  json += String(faceCfg.faceMode);
  json += F(",\"clockStyle\":");
  json += String(faceCfg.clockStyle);
  json += F(",\"use24h\":");
  json += String(faceCfg.use24h ? 1 : 0);
  json += F(",\"showSeconds\":");
  json += String(faceCfg.showSeconds ? 1 : 0);
  json += F(",\"topLeftSlot\":");
  json += String(faceCfg.topLeft);
  json += F(",\"topRightSlot\":");
  json += String(faceCfg.topRight);
  json += F(",\"bottomSlot\":");
  json += String(faceCfg.bottom);
  json += F(",\"showBorder\":");
  json += String(faceCfg.showBorder ? 1 : 0);
  json += F(",\"invertDisplay\":");
  json += String(faceCfg.invertDisplay ? 1 : 0);
  json += F(",\"burnInShift\":");
  json += String(faceCfg.burnInShift ? 1 : 0);
  json += F(",\"protocol\":");
  json += String(OLO_PROTOCOL_VERSION);
  json += F(",\"firmware\":\"");
  json += OLO_FW_VERSION;
  json += F("\"}");
  sendResponse(client, 200, "application/json", json);
}

static void handleConfig(WiFiClient &client, const HttpRequest &req) {
  if (req.contentLength == 0 || req.contentLength > 1024) {
    if (req.contentLength) drainBody(client, req.contentLength);
    sendText(client, 413, "config body must be 1..1024 bytes");
    return;
  }
  uint8_t buf[1025];
  size_t got = 0;
  if (!readFixed(client, req.contentLength, buf, sizeof(buf), got)) {
    sendText(client, 400, "config body incomplete");
    return;
  }
  buf[got] = 0;

  bool applied = false;
  if (got == sizeof(OloConfig)) {
    OloConfig tmp;
    memcpy(&tmp, buf, sizeof(tmp));
    if (tmp.magic == CONFIG_MAGIC && tmp.version == CONFIG_VERSION) {
      config = tmp;
      applied = true;
    }
  }
  if (!applied) {
    String body((char *)buf);
    long v = 0;
    if (jsonKeyInt(body, "clickWindowMs", v)) config.clickWindowMs = (uint16_t)v;
    if (jsonKeyInt(body, "holdMs", v)) config.holdMs = (uint16_t)v;
    if (jsonKeyInt(body, "bootWifiSec", v)) config.bootWifiSec = (uint16_t)v;
    jsonKeyArray4(body, "offlineActions", config.offlineActions);
    jsonKeyArray4(body, "onlineActions", config.onlineActions);
    if (jsonKeyInt(body, "autoCallButton", v)) config.autoCallButton = (uint8_t)v;
    if (jsonKeyInt(body, "shakeEnabled", v)) config.shakeEnabled = (uint8_t)v;
    if (jsonKeyInt(body, "shakeSensitivity", v)) config.shakeSensitivity = (uint8_t)v;
    if (jsonKeyInt(body, "shakeAction", v)) config.shakeAction = (uint8_t)v;
    if (jsonKeyInt(body, "micEnabled", v)) config.micEnabled = (uint8_t)v;
    if (jsonKeyInt(body, "micSensitivity", v)) config.micSensitivity = (uint8_t)v;
    if (jsonKeyInt(body, "micAction", v)) config.micAction = (uint8_t)v;
    if (jsonKeyInt(body, "faceMode", v)) faceCfg.faceMode = (uint8_t)v;
    if (jsonKeyInt(body, "clockStyle", v)) faceCfg.clockStyle = (uint8_t)v;
    if (jsonKeyInt(body, "use24h", v)) faceCfg.use24h = v != 0;
    if (jsonKeyInt(body, "showSeconds", v)) faceCfg.showSeconds = v != 0;
    if (jsonKeyInt(body, "topLeftSlot", v)) faceCfg.topLeft = (uint8_t)v;
    if (jsonKeyInt(body, "topRightSlot", v)) faceCfg.topRight = (uint8_t)v;
    if (jsonKeyInt(body, "bottomSlot", v)) faceCfg.bottom = (uint8_t)v;
    if (jsonKeyInt(body, "showBorder", v)) faceCfg.showBorder = v != 0;
    if (jsonKeyInt(body, "invertDisplay", v)) faceCfg.invertDisplay = v != 0;
    if (jsonKeyInt(body, "burnInShift", v)) faceCfg.burnInShift = v != 0;
  }
  sanitizeFaceLayout(faceCfg);

  configSanitize();
  bool ok = saveConfig();
  ok = saveLayoutCurrent() && ok;
  configureShakeInput();
  configureMicInput();
  lastIdleDraw = 0;
  if (activeGame < 0 && !liveMode) applyConfiguredFace();
  Serial.printf("[config] saved click=%ums hold=%ums window=%us shake=%u mic=%u autoCall=%u face=%u clock=%u\n",
                config.clickWindowMs, config.holdMs, config.bootWifiSec, config.shakeEnabled,
                config.micEnabled, config.autoCallButton, faceCfg.faceMode, faceCfg.clockStyle);
  if (!ok) {
    sendText(client, 500, "config save failed");
    return;
  }
  sendConfig(client);
}

static void sendScores(WiFiClient &client) {
  String json;
  json.reserve(160);
  json += F("{\"dino\":");
  json += String(scores.high[0]);
  json += F(",\"flappy\":");
  json += String(scores.high[1]);
  json += F(",\"dice\":");
  json += String(scores.high[2]);
  json += F(",\"reflex\":");
  json += String(scores.high[3]);
  json += F(",\"shake\":");
  json += String(scores.high[4]);
  json += F("}");
  sendResponse(client, 200, "application/json", json);
}

static void handleLaunchGame(WiFiClient &client, const HttpRequest &req) {
  int pos = req.query.indexOf("id=");
  int id = pos >= 0 ? req.query.substring(pos + 3).toInt() : 0;
  if (id < 0 || id > 4) {
    sendText(client, 400, "game id must be 0..4");
    return;
  }
  launchGame((int8_t)id);
  String json = F("{\"ok\":true,\"game\":");
  json += String(id);
  json += F(",\"name\":\"");
  json += GAME_NAMES[id];
  json += F("\"}");
  sendResponse(client, 200, "application/json", json);
}

static void sendIndex(WiFiClient &client) {
  FSInfo info;
  LittleFS.info(info);
  unsigned long freeBytes = info.totalBytes > info.usedBytes ? info.totalBytes - info.usedBytes : 0;
  String html;
  html.reserve(900);
  html += F("<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
            "<body style='background:#000;color:#7CE8FF;font-family:monospace;padding:18px'>"
            "<h2>OLO by QuX Labs</h2><p>128x64 OLED &bull; UDP 4210 &bull; HTTP 80</p><pre>");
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

  if (req.method == "GET" && req.path == "/hello") {
    sendHello(client);
  } else if (req.method == "GET" && req.path == "/update") {
    sendText(client, 200,
             "OLO OTA Recovery only. Hold GPIO14 for 10s, then open http://192.168.4.1/update");
  } else if (req.method == "GET" && req.path == "/status") {
    sendStatus(client);
  } else if (req.method == "POST" && req.path == "/sync") {
    handleSync(client, req);
  } else if (req.method == "POST" && req.path == "/layout") {
    handleLayout(client, req);
  } else if (req.method == "POST" && req.path == "/upload") {
    handleUpload(client, req);
  } else if (req.method == "POST" && req.path == "/ota") {
    handleOta(client, req);
  } else if (req.method == "GET" && req.path == "/config") {
    sendConfig(client);
  } else if (req.method == "POST" && req.path == "/config") {
    handleConfig(client, req);
  } else if (req.method == "GET" && req.path == "/scores") {
    sendScores(client);
  } else if (req.method == "POST" && req.path == "/launch_game") {
    handleLaunchGame(client, req);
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
  Serial.println(F("  WINDOW                   open the boot Wi-Fi window now"));
  Serial.println(F("  STATUS                   print live status"));
  Serial.println(F("  CONFIG                   print persistent device config"));
  Serial.println(F("  GAME <0-4>               launch an offline game"));
  Serial.println(F("  SCORES                   print high scores"));
  Serial.println(F("  MIC                      print the live mic level"));
  Serial.println(F("  TEST                     panel test + 60s telemetry test mode"));
  Serial.println(F("  SAVE / WAKE / OTA        power + OTA Recovery mode"));
  Serial.println(F("  WIPE                     factory reset (old data wiped, Love Me Not front page)"));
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
    testMode = true;
    testModeUntilMs = millis() + 60000UL;
    activeFace = "test";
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
    openWifiWindow();
  } else if (line.equalsIgnoreCase("WINDOW")) {
    openWifiWindow();
  } else if (line.equalsIgnoreCase("MIC")) {
    uint16_t amp = micBiasOn ? micPeakToPeak() : 0;
    Serial.printf("[mic] enabled=%u sens=%u action=%u amp=%u level=%u bias=%u\n",
                  config.micEnabled, config.micSensitivity, config.micAction, amp, micLevel,
                  micBiasOn ? 1 : 0);
  } else if (line.equalsIgnoreCase("OTA")) {
    enterDevOtaMode();
  } else if (line.equalsIgnoreCase("WIPE")) {
    factoryWipeLittleFS();
    Serial.println(F("[fs] factory wipe done, rebooting"));
    delay(250);
    ESP.restart();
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
  } else if (line.startsWith("GAME ")) {
    int id = line.substring(5).toInt();
    if (id >= 0 && id <= 4) launchGame((int8_t)id);
    else Serial.println(F("Usage: GAME <0-4>"));
  } else if (line.equalsIgnoreCase("SCORES")) {
    Serial.printf("dino=%lu flappy=%lu dice=%lu reflex=%lums shake=%lu\n",
                  (unsigned long)scores.high[0], (unsigned long)scores.high[1],
                  (unsigned long)scores.high[2], (unsigned long)scores.high[3],
                  (unsigned long)scores.high[4]);
  } else if (line.equalsIgnoreCase("CONFIG")) {
    Serial.printf("clickWindowMs : %u\nholdMs        : %u\nbootWifiSec   : %u\n",
                  config.clickWindowMs, config.holdMs, config.bootWifiSec);
    Serial.printf("offline       : %u,%u,%u,%u\n", config.offlineActions[0],
                  config.offlineActions[1], config.offlineActions[2], config.offlineActions[3]);
    Serial.printf("online        : %u,%u,%u,%u\n", config.onlineActions[0],
                  config.onlineActions[1], config.onlineActions[2], config.onlineActions[3]);
    Serial.printf("autoCall      : %u\nshakeEnabled  : %u\nshakeSens     : %u\nshakeAction   : %u\n",
                  config.autoCallButton, config.shakeEnabled, config.shakeSensitivity,
                  config.shakeAction);
    Serial.printf("micEnabled    : %u\nmicSens       : %u\nmicAction     : %u\n",
                  config.micEnabled, config.micSensitivity, config.micAction);
    Serial.printf("faceMode      : %u\nclockStyle    : %u\nuse24h        : %u\nshowSeconds   : %u\n",
                  faceCfg.faceMode, faceCfg.clockStyle, faceCfg.use24h ? 1 : 0,
                  faceCfg.showSeconds ? 1 : 0);
    Serial.printf("topLeft       : %u\ntopRight      : %u\nbottom        : %u\nborder        : %u\ninvert        : %u\nburnIn        : %u\n",
                  faceCfg.topLeft, faceCfg.topRight, faceCfg.bottom,
                  faceCfg.showBorder ? 1 : 0, faceCfg.invertDisplay ? 1 : 0,
                  faceCfg.burnInShift ? 1 : 0);
  } else if (line.equalsIgnoreCase("STATUS")) {
    Serial.printf("firmware   : OLO-FW %s\n", OLO_FW_VERSION);
    Serial.printf("power      : %s\n", devOtaMode ? "OTA Recovery" : (saveMode ? "Offline (Wi-Fi OFF)" : "Wi-Fi ON"));
    Serial.printf("window     : %s (%lds left)\n", wifiWindowActive ? "open" : "closed",
                  wifiWindowActive ? (long)((int32_t)(wifiWindowEndMs - millis()) / 1000) : 0L);
    Serial.printf("stations   : %u\n", (unsigned)stationCount());
    Serial.printf("mode       : %s\n", netMode == NET_AP ? "SoftAP" : "STA");
    Serial.printf("ip         : %s\n", ipText().c_str());
    Serial.printf("rssi       : %d dBm\n", saveMode ? 0 : WiFi.RSSI());
    Serial.printf("face       : %s\n", activeFace.c_str());
    Serial.printf("synced     : %s\n", syncValid ? "yes" : "no");
    Serial.printf("layout     : %s contrast=%u faceMode=%u clock=%u\n", layoutValid ? "yes" : "no",
                  layoutContrast, faceCfg.faceMode, faceCfg.clockStyle);
    Serial.printf("anim       : %s frames=%u fps=%u\n", animPlaying ? "playing" : "idle", animFrames,
                  animFps);
    Serial.printf("game       : %d score=%lu best=%lu\n", activeGame, (unsigned long)gameScore,
                  (unsigned long)gameBest);
    Serial.printf("config     : click=%ums hold=%ums window=%us shake=%u mic=%u autoCall=%u\n",
                  config.clickWindowMs, config.holdMs, config.bootWifiSec, config.shakeEnabled,
                  config.micEnabled, config.autoCallButton);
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

// ---------------------------------------------------------------------------
// Auto-off power saver + complete GPIO14 button state machine
// ---------------------------------------------------------------------------

static uint8_t stationCount() {
  if (!wifiEnabled) return 0;
  if (netMode == NET_AP) return (uint8_t)WiFi.softAPgetStationNum();
  return WiFi.status() == WL_CONNECTED ? 1 : 0;
}

// Clean radio shutdown in the exact order the power model asks for.
static void closeWifiRadio() {
  wifiWindowActive = false;
  if (!wifiEnabled) return;
  udp.stop();
  httpServer.stop();
  WiFi.softAPdisconnect(true);
  WiFi.mode(WIFI_OFF);
  WiFi.forceSleepBegin();
  delay(1);
  wifiEnabled = false;
  Serial.println(F("[power] Wi-Fi OFF (softAPdisconnect + WIFI_OFF + forceSleepBegin)"));
}

// Switches the glass to the user's configured main face (faceMode) and logs
// it. Called at boot (after the splash), on /sync, /layout and /config face
// changes, when entering Offline Mode, after games, and on light-sleep wake.
static void applyConfiguredFace() {
  lastIdleDraw = 0;
  if (faceCfg.faceMode == FACE_EMO) {
    if (animPlaying) stopAnimPlayback();
    activeFace = "emo";
  } else if (faceCfg.faceMode == FACE_SAVED_ANIM) {
    if (!animPlaying) {
      bool started = resumeLastAnimation();
      if (!started && ensureBuiltinLmnAnim() && startAnimPlayback(BUILTIN_LMN_PATH)) {
        started = true;
        Serial.printf("[anim] builtin %s (%u frames @ %u fps)\n", BUILTIN_LMN_PATH,
                      animFrames, animFps);
      }
      if (!started && ensureBuiltinAnim() && startAnimPlayback(BUILTIN_ANIM_PATH)) {
        started = true;
        Serial.printf("[anim] builtin %s (%u frames @ %u fps)\n", BUILTIN_ANIM_PATH,
                      animFrames, animFps);
      }
      if (!started) activeFace = "dashboard";
    }
    // resumeLastAnimation/startAnimPlayback already set activeFace = "studio"
  } else if (faceCfg.faceMode == FACE_MINIMAL) {
    if (animPlaying) stopAnimPlayback();
    activeFace = "minimal";
  } else {
    if (animPlaying) stopAnimPlayback();
    activeFace = "dashboard";
  }
  Serial.printf("[face] main -> %s (mode=%u clock=%u)\n", activeFace.c_str(), faceCfg.faceMode,
                faceCfg.clockStyle);
}

// Offline ultra-low-power mode: faces, games and the button keep working.
static void enterSaveMode() {
  if (saveMode) return;
  saveMode = true;
  lastActivityMs = millis();
  liveMode = false;
  udpDirty = false;
  closeWifiRadio();
  saveState();
  applyConfiguredFace();
  if (displayOk) display.ssd1306_command(SSD1306_DISPLAYON);
  if (activeFace == "dashboard" || activeFace == "minimal") drawIdle();
  Serial.println(F("[power] Offline Mode ON (1-minute Light Sleep when idle)"));
}

static void exitSaveMode() {
  if (!saveMode) return;
  saveMode = false;
  advanceTimeOnWake();
  lastActivityMs = millis();
  lastLiveMs = millis();
  lastIdleDraw = 0;
  if (displayOk) display.ssd1306_command(SSD1306_DISPLAYON);
  Serial.println(F("[power] Offline Mode OFF"));
}

// Raise the SoftAP and (re)arm the auto-off Wi-Fi window.
static void openWifiWindow() {
  if (devOtaMode) return;
  if (!wifiEnabled) {
    WiFi.forceSleepWake();
    delay(1);
    wifiEnabled = true;
    startNetwork();
  }
  if (saveMode) exitSaveMode();
  wifiWindowTotalMs = (uint32_t)config.bootWifiSec * 1000UL;
  wifiWindowEndMs = millis() + wifiWindowTotalMs;
  wifiWindowActive = true;
  lastStationSeenMs = millis();
  lastIdleDraw = 0;
  Serial.printf("[wifi] window open %us -> %s\n", config.bootWifiSec, ipText().c_str());
}

// Auto-off state machine: window -> online -> 15 s station grace -> offline.
static void servicePower() {
  if (devOtaMode) return;  // OTA Recovery Mode never auto-offs
  uint32_t now = millis();
  uint8_t stations = stationCount();

  if (wifiWindowActive) {
    if (stations > 0) {
      wifiWindowActive = false;
      lastStationSeenMs = now;
      lastIdleDraw = 0;
      Serial.printf("[wifi] %u station(s) joined in window, staying ON\n", stations);
    } else if ((int32_t)(now - wifiWindowEndMs) >= 0) {
      Serial.println(F("[wifi] window expired with 0 stations"));
      enterSaveMode();
    }
    return;
  }

  if (!wifiEnabled) return;
  if (stations > 0) {
    lastStationSeenMs = now;
    return;
  }
  if (now - lastStationSeenMs >= WIFI_DISCONNECT_GRACE_MS) {
    Serial.println(F("[wifi] all stations gone 15s -> auto-off"));
    enterSaveMode();
  }
}

// Raise only the SoftAP (no STA attempt) for recovery.
static void startRecoveryAp() {
  WiFi.persistent(false);
  WiFi.mode(WIFI_AP);
  WiFi.setOutputPower(WIFI_TX_POWER_DBM);
  startAccessPoint();
  MDNS.begin("olo");
  MDNS.addService("http", "tcp", 80);
}

// Browser OTA: ESP8266HTTPUpdateServer at http://192.168.4.1/update.
// The raw app server releases port 80 first so both stacks never coexist.
static void startOtaWeb() {
  if (otaWebStarted) return;
  httpServer.stop();
  delay(60);
  otaUpdater.setup(&otaWeb, "/update");
  otaWeb.on("/", HTTP_GET, []() {
    String page = F("<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                    "<body style='background:#000;color:#7CE8FF;font-family:monospace;padding:18px'>"
                    "<h2>OLO // OTA RECOVERY</h2><pre>firmware : OLO-FW ");
    page += OLO_FW_VERSION;
    page += F("\nip       : ");
    page += ipText();
    page += F("\nssid     : ");
    page += AP_SSID;
    page += F("</pre><p><a style='color:#9EEFFF' href='/update'>/update</a> &bull; "
              "<a style='color:#9EEFFF' href='/hello'>/hello</a></p></body>");
    otaWeb.send(200, "text/html; charset=utf-8", page);
  });
  otaWeb.on("/hello", HTTP_GET, []() {
    String json = F("{\"device\":\"OLO-QUX\",\"proto\":");
    json += String(OLO_PROTOCOL_VERSION);
    json += F(",\"fw\":\"");
    json += OLO_FW_VERSION;
    json += F("\"}");
    otaWeb.send(200, "application/json", json);
  });
  otaWeb.on("/status", HTTP_GET, []() {
    String json = F("{\"firmware\":\"OLO-FW ");
    json += OLO_FW_VERSION;
    json += F("\",\"mode\":\"ota-recovery\",\"ip\":\"");
    json += ipText();
    json += F("\"}");
    otaWeb.send(200, "application/json", json);
  });
  // Keep the Android app's raw streaming path alive inside recovery mode.
  otaWeb.on("/ota", HTTP_POST, []() {
    WiFiClient &client = otaWeb.client();
    size_t len = (size_t)otaWeb.header("Content-Length").toInt();
    if (len < 1024) {
      otaWeb.send(400, "text/plain", "firmware body too small");
      return;
    }
    int first = readByteWithTimeout(client, 5000);
    if (first < 0 || first != 0xE9) {
      otaWeb.send(400, "text/plain", "not an OLO firmware image");
      return;
    }
    if (!Update.begin(len)) {
      otaWeb.send(500, "text/plain", "OTA begin failed");
      return;
    }
    size_t written = 0;
    bool ok = Update.write((uint8_t *)&first, 1) == 1;
    if (ok) ok = streamToUpdate(client, len - 1, written);
    if (!ok || written + 1 != len) {
      Update.end(false);
      otaWeb.send(400, "text/plain", "firmware transfer incomplete");
      return;
    }
    if (!Update.end(true) || !Update.isFinished()) {
      otaWeb.send(500, "text/plain", "OTA install failed");
      return;
    }
    otaWeb.send(200, "text/plain", "OTA OK, rebooting");
    delay(600);
    ESP.restart();
  });
  otaWeb.begin();
  otaWebStarted = true;
  Serial.printf("[ota] web recovery: http://%s/update\n", ipText().c_str());
}

static void enterDevOtaMode() {
  if (devOtaMode) return;
  devOtaMode = true;
  hold10Fired = true;   // no 10 s progress bar over the recovery screen
  progressShown = false;
  // Pause animations + UDP; free RAM for Update + ArduinoOTA.
  liveMode = false;
  udpDirty = false;
  wifiWindowActive = false;
  if (animPlaying) stopAnimPlayback();
  udp.stop();
  lastLiveMs = 0;
  WiFi.forceSleepWake();
  delay(1);
  wifiEnabled = true;
  startRecoveryAp();
  startOtaWeb();
  ArduinoOTA.setHostname("olo");
  ArduinoOTA.begin();
  if (displayOk) {
    display.clearDisplay();
    display.setTextSize(1);
    display.setTextColor(SSD1306_WHITE);
    display.setCursor(4, 6);  display.print(F("OTA READY"));
    display.setCursor(4, 18); display.print(F("192.168.4.1/update"));
    display.setCursor(4, 30); display.print(F("SSID ")); display.print(AP_SSID);
    display.setCursor(4, 42); display.print(F("POST /ota or USB"));
    display.setCursor(4, 54); display.print(F("auto-off disabled"));
    display.display();
  }
  Serial.println(F("[ota] OTA Recovery Mode: /update + /ota + ArduinoOTA, auto-off disabled"));
}

static void exitDevOtaMode() {
  if (!devOtaMode) return;
  devOtaMode = false;
  lastIdleDraw = 0;
  Serial.println(F("[ota] exiting OTA Recovery Mode"));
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

// ---------------------------------------------------------------------------
// Gesture dispatch (1x / 2x / 3x / 5x + hold)
// ---------------------------------------------------------------------------

static uint8_t gestureIndex(uint8_t clicks) {
  if (clicks <= 1) return 0;
  if (clicks == 2) return 1;
  if (clicks <= 4) return 2;
  return 3;
}

static void executeOfflineAction(uint8_t action) {
  switch (action) {
    case OFF_NEXT_FACE: nextFace(); break;
    case OFF_NEXT_ANIM: cycleSavedAnimations(); break;
    case OFF_TOGGLE_INVERT: toggleInvert(); break;
    case OFF_FLASHLIGHT: drawFlashlight(); break;
    case OFF_OPEN_GAMES: launchGame(0); break;
    case OFF_EMO_HAPPY: setEmoMood(1); break;
    default: break;
  }
}

static void dispatchGesture(uint8_t clicks) {
  uint8_t idx = gestureIndex(clicks);
  bool client = phoneClientActive();
  sendTelemetry(EVT_CLICK, clicks, 0, 0);
  if (activeGame >= 0) {
    gameInput(clicks);
    return;
  }
  if (wifiEnabled && client) {
    // The phone owns onlineActions (media / call / shutter / dismiss).
    Serial.printf("[button] %ux -> online action %u (phone)\n", clicks, config.onlineActions[idx]);
    return;
  }
  executeOfflineAction(config.offlineActions[idx]);
}

static void dispatchHold(uint32_t heldMs) {
  sendTelemetry(EVT_HOLD, 0, (uint16_t)(heldMs > 65535UL ? 65535UL : heldMs), 0);
  if (activeGame >= 0) {
    if (heldMs >= GAME_EXIT_HOLD_MS) exitGame();
    return;
  }
  Serial.printf("[button] hold %lu ms -> open Wi-Fi window\n", (unsigned long)heldMs);
  openWifiWindow();
}

static void nextFace() {
  if (animPlaying) stopAnimPlayback();
  if (activeFace == "dashboard") {
    activeFace = "emo";
  } else if (activeFace == "emo") {
    activeFace = "minimal";
  } else if (activeFace == "minimal") {
    activeFace = "dashboard";
    cycleSavedAnimations();
    return;
  } else {
    activeFace = "dashboard";
  }
  lastIdleDraw = 0;
  Serial.printf("[face] -> %s\n", activeFace.c_str());
}

static void toggleInvert() {
  gameInverted = !gameInverted;
  if (displayOk) display.invertDisplay(gameInverted);
  Serial.printf("[display] invert=%u\n", gameInverted ? 1 : 0);
}

static void drawFlashlight() {
  if (!displayOk) return;
  activeFace = "flashlight";
  flashlightUntilMs = millis() + 20000UL;
  display.fillRect(0, 0, 128, 64, SSD1306_WHITE);
  display.display();
  Serial.println(F("[face] flashlight 20s"));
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
    buttonDownAtMs = bootHoldPress ? 0 : now;  // boot hold counts from power-on
    hold10Fired = false;
    progressShown = false;
    holdActionFired = false;
    gameExitHoldFired = false;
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
      bootHoldPress = false;
      Serial.printf("[button] release after OTA hold (%lu ms)\n", (unsigned long)heldMs);
    } else if (bootHoldPress) {
      bootHoldPress = false;
      Serial.printf("[button] boot hold released after %lu ms (Wi-Fi mode)\n", (unsigned long)heldMs);
      lastIdleDraw = 0;
    } else if (holdActionFired) {
      // Hold already dispatched while pressed.
    } else if (heldMs < config.holdMs) {
      // Short click -> collect until clickWindowMs expires.
      if (pendingClicks > 0 && (now - lastClickReleaseMs) > config.clickWindowMs) pendingClicks = 0;
      if (pendingClicks < 250) pendingClicks++;
      lastClickReleaseMs = now;
      Serial.printf("[button] click #%u (%lu ms)\n", pendingClicks, (unsigned long)heldMs);
    }
  } else if (read && buttonDown) {
    // ---- still holding ----
    uint32_t heldMs = now - buttonDownAtMs;

    // Mid-game: a full 2.5 s hold exits the game (short taps stay in-game).
    if (activeGame >= 0 && !gameExitHoldFired && heldMs >= GAME_EXIT_HOLD_MS) {
      gameExitHoldFired = true;
      sendTelemetry(EVT_HOLD, 0, (uint16_t)(heldMs > 65535UL ? 65535UL : heldMs), 0);
      exitGame();
      return;
    }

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
        sendTelemetry(EVT_OTA, 0, 10000, 0);
        enterDevOtaMode();
      }
    } else if (!bootHoldPress && !holdActionFired && heldMs >= config.holdMs) {
      holdActionFired = true;
      dispatchHold(heldMs);
    }
  }

  // ---- click window expired: dispatch 1x/2x/3x/5x ----
  if (!buttonDown && pendingClicks > 0 && (now - lastClickReleaseMs) >= config.clickWindowMs) {
    uint8_t n = pendingClicks;
    pendingClicks = 0;
    dispatchGesture(n);
  }
}

// Optional GPIO12 shake -> telemetry + emo reaction / face action.
static void serviceShake() {
  if (!config.shakeEnabled) return;
  uint32_t now = millis();
  if (now - shakeWindowStartMs < 450) return;

  uint32_t pulses = shakePulses;
  shakePulses = 0;
  shakeWindowStartMs = now;
  if (pulses == 0) {
    if (shakeLevel && (int32_t)(now - shakeLevelUntilMs) > 0) shakeLevel = 0;
    return;
  }

  uint8_t need = config.shakeSensitivity == 0 ? 8 : (config.shakeSensitivity == 1 ? 5 : 3);
  if (pulses < need) return;

  uint8_t level = pulses >= (uint32_t)need * 2 ? 3 : (pulses >= (uint32_t)need + 2 ? 2 : 1);
  shakeLevel = level;
  shakeLevelUntilMs = now + 900;
  sendTelemetry(EVT_SHAKE, 0, 0, level);

  if (activeGame == 4 && gameState == 1) gameShakeCount += pulses;

  switch (config.shakeAction) {
    case 0: setEmoMood(level >= 3 ? 3 : 2); break;
    case 1: nextFace(); break;
    case 2: cycleSavedAnimations(); break;
    default: break;
  }
  Serial.printf("[shake] pulses=%lu level=%u\n", (unsigned long)pulses, level);
}


// 1-minute idle light sleep in Save Mode.
static void serviceSaveSleep() {
  if (!saveMode || buttonDown) return;
  if (activeGame >= 0) return;  // never sleep mid-game
  if (millis() - lastActivityMs < SAVE_IDLE_SLEEP_MS) return;

  // Persist before sleeping.
  saveState();
  snapshotForSleep();

  // Sleepy half-lids before the panel blanks.
  setEmoMood(4, 1200);
  for (int i = 0; i < 16; ++i) {
    drawEmoFace();
    delay(45);
    yield();
  }

  if (displayOk) { display.ssd1306_command(SSD1306_DISPLAYOFF); }
  // Wi-Fi already OFF in offline mode. Drop the mic bias to 0 uA standby.
  micBiasDisable();
  Serial.println(F("[power] 60s idle -> SSD1306_DISPLAYOFF + Light Sleep (wake on GPIO14 LOW)"));

  // Forced light sleep waking on GPIO14 LOW.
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
  if (config.micEnabled) micBiasEnable();
  lastActivityMs = millis();
  applyConfiguredFace();
  Serial.println(F("[power] woke from light sleep on GPIO14 LOW; time advanced via RTC"));
}

// ---------------------------------------------------------------------------
// Main loop services
// ---------------------------------------------------------------------------

static void serviceUdp() {
  int packetSize;
  while ((packetSize = udp.parsePacket()) > 0) {
    lastClientIp = udp.remoteIP();
    lastClientPort = udp.remotePort();
    lastClientMs = millis();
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

  if (activeGame >= 0) {
    serviceGame();
    return;
  }

  if (activeFace == "flashlight") {
    if ((int32_t)(millis() - flashlightUntilMs) > 0) {
      activeFace = "dashboard";
      lastIdleDraw = 0;
    } else {
      return;  // keep the panel lit
    }
  }

  if (activeFace == "emo") {
    drawEmoFace();
    return;
  }

  if (activeFace == "test") {
    if (testMode) return;  // keep the bring-up pattern on the glass
    activeFace = "dashboard";
    lastIdleDraw = 0;
  }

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
// RTC crash-loop guard: 3 resets inside 15 s -> permanent OTA Recovery Mode
// ---------------------------------------------------------------------------

static void rtcGuardCheck() {
  OloRtcGuard g;
  memset(&g, 0, sizeof(g));
  bool ok = ESP.rtcUserMemoryRead(0, (uint32_t *)&g, sizeof(g));
  if (!ok || g.magic != RTC_MAGIC) {
    memset(&g, 0, sizeof(g));
    g.magic = RTC_MAGIC;
    g.lastBootSec = rtcSeconds();
  }
  uint32_t nowSec = rtcSeconds();
  bool recent = nowSec >= g.lastBootSec && (nowSec - g.lastBootSec) <= 15;
  uint32_t delta = recent ? (nowSec - g.lastBootSec) : 0;
  g.bootCount = recent ? g.bootCount + 1 : 1;
  g.lastBootSec = nowSec;
  g.magic = RTC_MAGIC;
  ESP.rtcUserMemoryWrite(0, (uint32_t *)&g, sizeof(g));
  crashLoopRecovery = g.bootCount >= 3;
  Serial.printf("[rtc] bootCount=%lu delta=%lus guard=%s\n", (unsigned long)g.bootCount,
                (unsigned long)delta, crashLoopRecovery ? "OTA" : "normal");
}

// A boot that survives 20 s is healthy: reset the crash-loop counter.
static void rtcGuardClear() {
  OloRtcGuard g;
  memset(&g, 0, sizeof(g));
  g.magic = RTC_MAGIC;
  g.bootCount = 0;
  g.lastBootSec = rtcSeconds();
  ESP.rtcUserMemoryWrite(0, (uint32_t *)&g, sizeof(g));
  Serial.println(F("[rtc] healthy boot, crash-loop counter cleared"));
}

// ---------------------------------------------------------------------------
// Arduino entry points
// ---------------------------------------------------------------------------

void setup() {
  Serial.begin(115200);
  pinMode(PIN_BUTTON, INPUT_PULLUP);
  pinMode(PIN_SHAKE, INPUT_PULLUP);
  micBiasDisable();  // GPIO13 LOW -> 0 uA until the mic is enabled
  delay(50);         // spec: sample GPIO14 immediately after delay(50)

  bool bootHold = digitalRead(PIN_BUTTON) == LOW;

  Serial.println();
  Serial.println(F("OLO by QuX Labs"));
  Serial.printf("firmware %s  flash %u KB\n", OLO_FW_VERSION,
                (unsigned)(ESP.getFlashChipRealSize() / 1024));

  rtcGuardCheck();
  Serial.printf("[boot] GPIO14=%s  otaGuard=%s\n", bootHold ? "LOW" : "HIGH",
                crashLoopRecovery ? "RECOVERY" : "off");

  displayOk = initDisplay();
  initFilesystem();
  loadConfig();
  loadScores();
  loadState();
  configureShakeInput();
  configureMicInput();
  randomSeed(ESP.getCycleCount());

  // Default front page when no layout is stored: built-in VideoFrame_R4
  // (Saved Animation). cleanSlateIfNeeded() also writes this layout once.
  if (!layoutValid) faceCfg.faceMode = FACE_SAVED_ANIM;

  lastLiveMs = millis();
  lastIdleDraw = 0;
  lastActivityMs = millis();

  if (bootHold || crashLoopRecovery) {
    bootHoldPress = true;
    buttonDown = true;
    buttonDownAtMs = 0;
    runBootSplash();  // 1.5 s OLO logo, then the OTA Recovery screen
    enterDevOtaMode();
  } else {
    wifiEnabled = false;
    openWifiWindow();  // 10 s Wi-Fi window starts now, quietly under the splash
    runBootSplash();   // 1.5 s OLO logo only, then the user's main face
    applyConfiguredFace();
    Serial.printf("[boot] splash done at %lums, faceMode=%u clockStyle=%u\n",
                  (unsigned long)millis(), faceCfg.faceMode, faceCfg.clockStyle);
    if (displayOk && (activeFace == "dashboard" || activeFace == "minimal")) drawIdle();
  }

  printHelp();
}

void loop() {
  serviceButton();
  serviceShake();
  serviceMic();

  if (devOtaMode) {
    // OTA Recovery Mode: /update + /ota + ArduinoOTA, auto-off disabled.
    ArduinoOTA.handle();
    if (otaWebStarted) otaWeb.handleClient();
    serviceSerial();
    yield();
    return;
  }

  servicePower();

  if (wifiEnabled) {
    if (httpServer.hasClient()) {
      WiFiClient client = httpServer.available();
      if (client) handleHttpClient(client);
    }
    serviceUdp();
    MDNS.update();
  }

  serviceDisplay();
  serviceSerial();
  serviceSaveSleep();

  if (!rtcGuardCleared && millis() > 20000UL) {
    rtcGuardCleared = true;
    rtcGuardClear();
  }

  yield();
}
