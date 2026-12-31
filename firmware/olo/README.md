# OLO Device Firmware

Firmware for **OLO by QuX Labs**: a 4 MB flash Wi-Fi module driving a
**128×64 SSD1306 I2C OLED**, paired with the OLO Android app.

- Firmware version: **2.2.0** (protocol 2)
- Built with PlatformIO + the Arduino core (platform `espressif8266@4.2.1`)
- Board target: `nodemcuv2`, flash layout `eagle.flash.4m3m.ld` (3 MB LittleFS)

---

## Wiring

| OLED | Board | GPIO |
|------|-------|------|
| VCC  | 3V3   | —    |
| GND  | GND   | —    |
| SDA  | D2    | GPIO4 |
| SCL  | D1    | GPIO5 |
| RESET| —     | not used (soft reset) |

Controls: button **GPIO14** to GND (`INPUT_PULLUP`, active-LOW), shake sensor
**GPIO12** to GND (`INPUT_PULLUP`), electret mic **A0** signal with switched
bias on **GPIO13** (10k series + 4.7k pull-down).

The display address is auto-detected at **0x3C** or **0x3D**, probed at 100 kHz
and stepped up to 400 kHz when the panel ACKs.

Power the module from **3.3 V only**.

---

## Build & flash

```powershell
# Build
$env:PYTHONIOENCODING="utf-8"; pio run -d firmware/olo

# Flash over USB
$env:PYTHONIOENCODING="utf-8"; pio run -d firmware/olo -t upload --upload-port COM8
```

Serial monitor: **115200 baud**.

---

## Power model

Every power-on raises the SoftAP for `bootWifiSec` seconds (5–60, default 10)
A 1.5 s `OLO` splash plays on cold boot; the window runs quietly underneath it with only a tiny 4×4 corner dot (no countdown text).

| Event | Result |
|-------|--------|
| A device joins during the window | Wi-Fi stays on |
| Every station gone for 15 s | Wi-Fi turns off, offline mode |
| 0 stations when the window ends | Wi-Fi turns off, offline mode |

Wi-Fi off runs `WiFi.softAPdisconnect(true)` → `WiFi.mode(WIFI_OFF)` →
`WiFi.forceSleepBegin()`. Offline mode keeps faces, the saved `.anim` loop, the
5 pocket games and the button alive, then Light Sleeps after 60 s idle (wake on
GPIO14 LOW, mic bias driven LOW for 0 µA).

---

## Wi-Fi

| Setting  | Value |
|----------|-------|
| SSID     | `OLO` |
| Password | `olo12345` |
| IP       | `192.168.4.1` |
| mDNS     | `http://olo.local/` |

The app's **System → Device link** defaults match these values. Join `OLO` from
Android Wi-Fi settings, then tap **Connect**.

To join a home network instead, send over serial (the board reboots):

```
WIFI <ssid>|<password>
```

---

## OTA recovery

Three independent safety nets:

1. **Browser upload** — hold GPIO14 at boot, or for 10 s at runtime, then open
   `http://192.168.4.1/update` (multipart form, no auto-off while in recovery).
2. **App upload** — `POST /ota` with the raw firmware image, available in normal
   mode and in recovery mode.
3. **Crash-loop guard** — 3 resets inside 15 s boot straight into OTA Recovery
   Mode. The counter lives in RTC user memory and clears after 20 s of healthy
   uptime.

Recovery shows `OTA READY / 192.168.4.1/update` on the panel and also serves
`/hello`, `/status` and ArduinoOTA.

`/ota` rejects any image whose first byte is not **`0xE9`**, so a wrong file
never bricks the device. LittleFS (animations, layout, config, credentials) is
preserved across OTA.

**v2.1.0 built-in VideoFrame_R4 + clean slate:** the inverted `VideoFrame_R4`
animation (124 frames @ 12 fps) is embedded in the app image (`olo_r4_anim.h`)
and written to `/anim/VideoFrame_R4.anim` on demand, so a single OTA `.bin`
always has the front-page animation even on a blank/old filesystem. On the
first boot after this OTA, a one-time migration (`/clean.v3` marker) wipes
legacy data (`/layout.bin`, `/config.bin`, `/scores.bin`, `/state.bin`,
`/last.txt`, saved `/anim/*`, saved Wi-Fi credentials) and sets the main face
to Saved Animation (`faceMode=2`) so VideoFrame_R4 plays on the front page.
All device features (Wi-Fi window, OTA recovery, games, mic, customizer)
remain available; send `WIPE` over serial to run the same factory reset later.

**v2.2.0 built-in Love Me Not animation:** the 400-frame 128×64 "Love Me Not"
animation (from `techcurioussofficial-ux/ESP32-SH1106-LOVE-ME-NOT`) is embedded
PackBits-compressed in PROGMEM (`olo_lmn_anim.h`, 123,819 B packed → 409,600 B
raw) and expanded to `/anim/LoveMeNot.anim` (8 fps, looping) on demand. On the
first boot after this OTA (`/lmn.v1` marker) it is installed and set as the
main face; `VideoFrame_R4.anim` stays in `/anim` and can be selected with a
double-click cycle (or from the app). The panel is 128×64 SSD1306 I2C, so the
SH1106/ESP32 source frames are transposed to OLO's page layout — same 128×64
content, no wiring change.

---

## App protocol

### UDP :4210

Phone → OLO, exactly **1,025 bytes**: `[0]` `0x01` live frame or `0x02` overlay,
`[1..1024]` raw SSD1306 page buffer (8 pages × 128 columns). No frame for 12 s
returns to the idle face.

OLO → phone, **7 bytes**: `[0x03, event, clicks, holdLo, holdHi, shakeLevel, micLevel]`.

### HTTP :80

| Route | Method | Body / query | Response |
|-------|--------|--------------|----------|
| `/hello` | GET | — | `{"device":"OLO-QUX","proto":2,"fw":"2.2.0"}` |
| `/status` | GET | — | `freeBytes,totalBytes,activeFace,files,firmware,ip` |
| `/sync` | POST | form `epoch,tz,temp,icon,steps,batt,chg` | `{"ok":true}` |
| `/upload?name=` | POST | raw `.anim` stream | `{"ok":true,"name","frames","fps"}` |
| `/layout` | POST | raw 32-byte `layout.bin` v2 (`QX`; 16-byte v1 accepted + migrated) | `{"ok":true}` |
| `/config` | GET/POST | JSON `OloConfig` or raw struct | `OloConfig` JSON |
| `/scores` | GET | — | 5 game high scores |
| `/launch_game?id=` | POST | `0..4` | `{"ok":true,"game","name"}` |
| `/ota` | POST | raw firmware image (`0xE9`) | `OTA OK, rebooting` |
| `/update` | GET/POST | browser form | OTA Recovery only |

---

## Files on LittleFS

| Path | Purpose |
|------|---------|
| `/anim/<name>.anim` | Uploaded animations |
| `/anim/~upload.tmp` | Staging file during upload |
| `/layout.bin` | 32-byte v2 main-face layout (faceMode, clockStyle, slots, border/invert/burn-in) |
| `/config.bin` | Persistent `OloConfig` (button, shake, mic, window) |
| `/scores.bin` | 5 game high scores |
| `/state.bin` | Last sync + face |
| `/last.txt` | Last uploaded animation path |
| `/wifi.txt` | Saved STA credentials (optional) |

`.anim` format: magic `"QX"`, `uint16 LE` frame count, `uint8` fps, `uint8`
flags, then raw 1,024-byte frames. Flag `0x01` loops playback.

---

## Serial commands

| Command | Action |
|---------|--------|
| `WIFI <ssid>\|<password>` | Save credentials, reboot |
| `RESETWIFI` | Delete credentials, reboot to SoftAP |
| `WINDOW` | Open the boot Wi-Fi window now |
| `STATUS` | Firmware, power, window, stations, IP, face, FS |
| `CONFIG` | Print persistent config |
| `GAME <0-4>` | Launch a pocket game |
| `SCORES` | Print high scores |
| `MIC` | Live mic amplitude and level |
| `TEST` | Panel test + 60 s telemetry test mode |
| `SAVE` / `WAKE` | Offline mode on/off |
| `OTA` | Enter OTA Recovery Mode |
| `REBOOT` | Restart |
| `HELP` | List commands |
