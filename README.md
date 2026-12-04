<p align="center"><img src="assets/banner.svg" alt="OLO by QuX Labs" /></p>

<h1 align="center">OLO — a wearable companion for a 0.96″ OLED</h1>

<p align="center"><strong>Android 15 (Kotlin + Compose) → ESP-12 → 128×64 SSD1306</strong></p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-ESP8266-7CE8FF?style=flat-square&labelColor=0D1014" alt="Platform: ESP8266" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-7CE8FF?style=flat-square&labelColor=0D1014" alt="Android: Kotlin + Compose" />
  <img src="https://img.shields.io/badge/Display-128%C3%9764%20OLED-7CE8FF?style=flat-square&labelColor=0D1014" alt="Display: 128x64 OLED" />
  <a href="https://ishu1519.pages.dev"><img src="https://img.shields.io/badge/Portfolio-ishu1519.pages.dev-9EEFFF?style=flat-square&labelColor=0D1014" alt="Portfolio: ishu1519.pages.dev" /></a>
</p>

---

## Overview

**OLO** turns a cheap 0.96″ SSD1306 OLED into a live, pocket-sized display for your phone.
An Android 15 app (Kotlin + Jetpack Compose) streams 1-bit frames over Wi-Fi to an ESP-12, which
drives the panel at up to 25 fps — synced lyrics, custom 1-bit art, modular watch faces, and
notification overlays, all on a 150 mAh LiPo that lasts for days in Save Mode.

The project is deliberately end-to-end: **phone app → dual-network socket router → ESP-12 firmware →
I²C panel**, with a shared 128×64 framebuffer format (SSD1306 vertical pages, 1,024 bytes per frame)
that is byte-for-byte identical on both sides.

<p align="center"><img src="assets/app_showcase.png" alt="OLO app — Home, Studio, Live Cast, System and Customizer screens" /></p>

## Key features

- **Live synced lyrics** — MediaSession tracking for YouTube Music, Spotify, Apple Music and local
  players, plus an LRCLIB client with LRC parsing and an offline demo track.
- **Studio** — photo → 1-bit vector/dither pipeline (Sobel edge detection, Floyd–Steinberg dithering),
  live 128×64 preview with tint, invert, contrast, pixel grid and bloom.
- **Streaming `.h` importer** — parses image2cpp / U8g2 / Adafruit GFX / Lopaka / YouTube animation
  packs directly from an `InputStream` (comments skipped on the fly, `FRAME_DELAY` → fps, partial
  frames dropped) with **no whole-file `String` and no OOM** on large packs.
- **Modular offline watch faces** — clock, battery, steps, weather widgets that keep working when
  the phone is away.
- **Live cast + overlay channel** — 1,025-byte UDP datagrams at up to 25 fps, with a separate
  overlay opcode for notifications and call banners.
- **1-minute forced light sleep** — Save Mode turns the radio off (`WiFi.forceSleepBegin()`),
  keeps RTC time advancing and wakes on the GPIO14 button.
- **OTA + LittleFS** — `.anim` storage in 3 MB LittleFS, `/last.txt` boot-resume, `POST /ota`
  firmware updates, and a `TEST` serial command for panel bring-up.

## Architecture

<p align="center"><img src="assets/architecture.svg" alt="OLO system architecture" /></p>

The app runs a **dual-network router**: the phone stays on 5G/Wi-Fi for LRCLIB and weather while a
second socket is bound to the ESP-12's SoftAP (`192.168.4.1`) for HTTP control and UDP casting.
Every frame is packed into the exact SSD1306 page layout (8 pages × 128 bytes) before it leaves
the phone, so the ESP-12 can blit it straight into the panel buffer.

### Binary wire protocol

| Channel | Direction | Payload |
| --- | --- | --- |
| `UDP :4210` | phone → ESP | **1,025 bytes**: `0x01` live / `0x02` overlay + 1,024-byte SSD1306 page buffer |
| `GET /status` | app → ESP | JSON: firmware, mode, IP, RSSI, heap, uptime, layout/animation state |
| `POST /sync` | app → ESP | `application/x-www-form-urlencoded`: `epoch`, `tz`, `temp`, `icon`, `steps`, `batt`, `chg` |
| `POST /layout` | app → ESP | 1,024-byte layout buffer (`byte 4` = font, `byte 7` = contrast) |
| `POST /upload?name=` | app → ESP | raw `.anim` stream (see below), committed atomically to LittleFS |
| `POST /ota` | app → ESP | firmware image (first byte `0xE9`), reboot on success |
| `DELETE /file?name=` | app → ESP | removes a saved animation from `/anim` |
| `GET /` | browser → ESP | minimal device status page |

### `.anim` container

```
offset  size  field
0       2     magic "QX"
2       2     frameCount (uint16 little-endian)
4       1     fps (uint8)
5       1     flags (bit 0 = loop)
6       N×1024  raw SSD1306 page frames
```

## Hardware

### Wiring

| ESP-12 (nodemcuv2) | Connects to | Notes |
| --- | --- | --- |
| `GPIO4` (D2) | OLED `SDA` | I²C data, 400 kHz after probe |
| `GPIO5` (D1) | OLED `SCL` | I²C clock, starts at 100 kHz then steps to 400 kHz |
| `3V3` | OLED `VCC` | via RT9080-33GJ5 rail |
| `GND` | OLED `GND` | common ground |
| `GPIO14` (D5) | Tactile button → `GND` | `INPUT_PULLUP`, active-LOW; short press / double press / hold 2.5–4 s (Wi-Fi) / hold 10 s (dev OTA) |
| `GPIO12` (D6) | Optional SW-18015/520D shake sensor → `GND` | optional add-on, not required for the core build |

### Minimal BOM

| Part | Qty | Purpose |
| --- | --- | --- |
| ESP-12F / nodemcuv2 (4 MB flash) | 1 | Wi-Fi MCU, firmware host |
| 0.96″ SSD1306 128×64 I²C OLED (0x3C) | 1 | display |
| 150 mAh LiPo | 1 | battery |
| RT9080-33GJ5 LDO | 1 | 3.3 V rail (TX power capped at 8.5 dBm to avoid brown-outs) |
| TP4056 charge module | 1 | LiPo charging over USB |
| Tactile push button | 1 | GPIO14 input |
| SW-18015/520D shake sensor | 1 (optional) | motion add-on |

> **Power note:** the 150 mAh cell + RT9080 rail cannot survive default ESP8266 TX power.
> Firmware pins `WiFi.setOutputPower(8.5f)` on every radio path and enters Save Mode
> (radio off + light sleep) after one minute of inactivity.

## Build & flash

### Android app

```bash
# debug
./gradlew assembleDebug

# release (R8 minify + resource shrink + lintVital)
./gradlew assembleRelease
```

Requires JDK 17+ and Android SDK 35. `minSdk 26`, `targetSdk 35`.

### ESP-12 firmware

```bash
# build
pio run -d firmware/olo-esp12

# flash (set your USB-UART port, e.g. --upload-port COM4)
pio run -d firmware/olo-esp12 -t upload
```

On first boot the ESP-12 raises a SoftAP:

| Setting | Value |
| --- | --- |
| SSID | `OLO-ESP12` |
| Password | `olo12345` |
| IP | `192.168.4.1` |
| UDP | `:4210` |

Join that network from the phone, open the app, and tap **Sync now**. Serial commands:
`HELP`, `STATUS`, `TEST`, `SAVE`, `WAKE`, `OTA`, `REBOOT`, `RESETWIFI`.

## Repository layout

```
app/                    Android 15 app (Kotlin + Compose)
  src/main/java/com/qux/olo/
    core/oled/          framebuffer, fonts, .anim codec, .h parser
    data/               network router, device client, lyrics, notifications
    ui/                 Compose screens, view model, renderers
firmware/olo-esp12/     ESP-12 firmware (PlatformIO, Arduino core)
hardware/WIRING.md      detailed wiring + power notes
assets/                 banner + architecture artwork
```

## Safety & hygiene

- No Wi-Fi credentials, keystores or signing material are committed.
- `local.properties`, `build/`, `.gradle/`, `.pio/` and internal QA dumps are git-ignored.
- The ESP-12 SoftAP password (`olo12345`) is a product default, not a user secret.

## License

Released under the **MIT License** — see [LICENSE](LICENSE). © 2026 Ishu1519.

## Credits

Built by **QuX Labs** — [ishu1519.pages.dev](https://ishu1519.pages.dev)

<p align="center"><sub>OLO · 128×64 · 1-bit · made for the pocket</sub></p>
