<p align="center"><img src="assets/banner.svg" alt="OLO by QuX Labs" /></p>

<h1 align="center">OLO — a wearable companion for a 0.96″ OLED</h1>

<p align="center"><strong>Android 15 (Kotlin + Compose) → OLO → 128×64 OLED</strong></p>

<p align="center">
  <img src="https://img.shields.io/badge/Product-OLO%20by%20QuX%20Labs-7CE8FF?style=flat-square&labelColor=0D1014" alt="Product: OLO by QuX Labs" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-7CE8FF?style=flat-square&labelColor=0D1014" alt="Android: Kotlin + Compose" />
  <img src="https://img.shields.io/badge/Display-128%C3%9764%20OLED-7CE8FF?style=flat-square&labelColor=0D1014" alt="Display: 128x64 OLED" />
  <a href="https://ishu1519.pages.dev"><img src="https://img.shields.io/badge/Portfolio-ishu1519.pages.dev-9EEFFF?style=flat-square&labelColor=0D1014" alt="Portfolio: ishu1519.pages.dev" /></a>
</p>

---

## Overview

**OLO by QuX Labs** turns a cheap 0.96″ OLED into a live, pocket-sized display for your phone.
An Android 15 app (Kotlin + Jetpack Compose) streams 1-bit frames over Wi-Fi to OLO, which
drives the panel at up to 25 fps — synced lyrics, custom 1-bit art, modular watch faces, and
notification overlays, all on a 150 mAh LiPo that lasts for days with the radio off.

The product is deliberately end-to-end: **phone app → dual-network socket router → OLO firmware →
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
- **10 s Wi-Fi window** — every power-on raises the `OLO` access point for 10 s, then the radio turns
  off unless a phone joined. Offline mode keeps RTC time advancing, runs faces and games, and
  light-sleeps after 60 s idle (wake on the GPIO14 button).
- **Unbrickable OTA + LittleFS** — browser `/update` and app `POST /ota`, plus an RTC crash-loop
  guard that boots straight into recovery. `.anim` storage lives in 3 MB LittleFS with `/last.txt`
  boot-resume.
- **5 offline pocket games** — Cyber Dino, Flappy OLO, Shake Dice, Reflex Sprint and 10s Rush run
  procedurally on OLO, with persistent `/scores.bin` high scores.

## Offline Pocket Games

Five lightweight procedural games run **directly on OLO** (`0 = Cyber Dino`, `1 = Flappy OLO`,
`2 = Shake Dice & 8-Ball`, `3 = Reflex Sprint`, `4 = 10s Rush`) at ~30 fps on the same 128×64 framebuffer.
The firmware resets the 60 s light-sleep timer on every input, so the panel never sleeps mid-game, and
keeps working with the Wi-Fi radio off.

- **Cyber Dino** — tap `GPIO14` to jump over obstacles; shake `GPIO12` (when `shakeEnabled == 1`) triggers
  the EMP shield blast.
- **Flappy OLO** — tap `GPIO14` to flap; double-tap or shake restarts immediately on game over.
- **Shake Dice & 8-Ball** — tap `GPIO14` to cycle modes (`D6`, `2×D6`, coin flip, Magic 8-Ball); double-tap
  or shake rolls / reveals with a tumble animation.
- **Reflex Sprint** — random wait → `GO!` flash → tap `GPIO14` to record reaction time in `ms` (lower
  is better).
- **10s Rush** — tap `GPIO14` to start the 10 s countdown; count rapid taps (plus `GPIO12` shake pulses
  when enabled) with a rising progress bar.

Exit any game by holding `GPIO14` for 2.5 s; a 10 s hold still enters OTA Recovery Mode.

Games launch offline through the configured multi-click shortcut (`OpenGames`) or remotely over Wi-Fi via
`POST /launch_game?id=0..4` (and cycling shortcuts use the `2×` click). High scores persist in
`/scores.bin` on LittleFS and are served through `GET /scores`.

The Android app mirrors high scores via `GET /scores` and exposes a **Pocket games** card on the
Dashboard with a 1-tap **Play on OLO** pill per game.

## Architecture

<p align="center"><img src="assets/architecture.svg" alt="OLO system architecture" /></p>

The app runs a **dual-network router**: the phone stays on 5G/Wi-Fi for LRCLIB and weather while a
second socket is bound to OLO's access point (`192.168.4.1`) for HTTP control and UDP casting.
Every frame is packed into the exact OLED page layout (8 pages × 128 bytes) before it leaves
the phone, so OLO can blit it straight into the panel buffer.

### Binary wire protocol

| Channel | Direction | Payload |
| --- | --- | --- |
| `UDP :4210` | phone → OLO | **1,025 bytes**: `0x01` live / `0x02` overlay + 1,024-byte page buffer |
| `UDP :4210` | OLO → phone | **7 bytes**: `0x03`, event, clicks, holdLo, holdHi, shake, mic |
| `GET /hello` | app → OLO | `{"device":"OLO-QUX","proto":2,"fw":"2.0.0"}` |
| `GET /status` | app → OLO | JSON: firmware, mode, IP, RSSI, heap, uptime, layout/animation state |
| `POST /sync` | app → OLO | `application/x-www-form-urlencoded`: `epoch`, `tz`, `temp`, `icon`, `steps`, `batt`, `chg` |
| `POST /layout` | app → OLO | 32-byte layout v2 (face mode, clock style, top/bottom slots, border/invert/burn-in) |
| `POST /upload?name=` | app → OLO | raw `.anim` stream (see below), committed atomically to LittleFS |
| `POST /config` | app → OLO | button / shake / mic / Wi-Fi window JSON |
| `GET /scores` | app → OLO | five game high scores |
| `POST /launch_game?id=` | app → OLO | start game `0..4` |
| `POST /ota` | app → OLO | firmware image (first byte `0xE9`), reboot on success |
| `GET /update` | browser → OLO | multipart OTA form (OTA Recovery Mode) |
| `DELETE /file?name=` | app → OLO | removes a saved animation from `/anim` |
| `GET /` | browser → OLO | minimal device status page |

### `.anim` container

```
offset  size  field
0       2     magic "QX"
2       2     frameCount (uint16 little-endian)
4       1     fps (uint8)
5       1     flags (bit 0 = loop)
6       N×1024  raw page frames
```

## Hardware

### Wiring

| OLO board | Connects to | Notes |
| --- | --- | --- |
| `GPIO4` (D2) | OLED `SDA` | I²C data, 400 kHz after probe |
| `GPIO5` (D1) | OLED `SCL` | I²C clock, starts at 100 kHz then steps to 400 kHz |
| `3V3` | OLED `VCC` | via RT9080-33GJ5 rail |
| `GND` | OLED `GND` | common ground |
| `GPIO14` (D5) | Tactile button → `GND` | `INPUT_PULLUP`, active-LOW; click / double / triple / 5×, hold 2.5 s (exit game) or 10 s (OTA) |
| `GPIO12` (D6) | Optional shake sensor → `GND` | `INPUT_PULLUP`, hardware interrupt, 8 ms debounce |
| `A0` | Electret mic signal | 10-bit ADC, switched bias on `GPIO13` |
| `GPIO13` (D7) | Mic bias rail | `10k` series + `4.7k` pull-down, driven LOW for 0 µA |

### Minimal BOM

| Part | Qty | Purpose |
| --- | --- | --- |
| OLO module (4 MB flash, 802.11 b/g/n) | 1 | Wi-Fi MCU, firmware host |
| 0.96″ 128×64 I²C OLED (0x3C) | 1 | display |
| 150 mAh LiPo | 1 | battery |
| RT9080-33GJ5 LDO | 1 | 3.3 V rail (TX power capped at 8.5 dBm to avoid brown-outs) |
| TP4056 charge module | 1 | LiPo charging over USB |
| Tactile push button | 1 | GPIO14 input |
| Shake sensor | 1 (optional) | motion add-on |
| Electret mic capsule | 1 (optional) | sound-reactive faces |

> **Power note:** the 150 mAh cell + RT9080 rail cannot survive default TX power.
> Firmware pins `WiFi.setOutputPower(8.5f)` on every radio path, closes the access point when the
> 10 s window ends (or 15 s after the last phone leaves), and light-sleeps after one minute idle.

## Build & flash

### Android app

```bash
# debug
./gradlew assembleDebug

# release (R8 minify + resource shrink + lintVital)
./gradlew assembleRelease
```

Requires JDK 17+ and Android SDK 35. `minSdk 26`, `targetSdk 35`.

### OLO firmware

```bash
# build
pio run -d firmware/olo

# flash (set your USB-UART port, e.g. --upload-port COM8)
pio run -d firmware/olo -t upload
```

Every power-on raises the access point:

| Setting | Value |
| --- | --- |
| SSID | `OLO` |
| Password | `olo12345` |
| IP | `192.168.4.1` |
| UDP | `:4210` |
| Browser OTA | `http://192.168.4.1/update` |

Join that network from the phone, open the app, and tap **Sync now**. Serial commands:
`HELP`, `STATUS`, `CONFIG`, `WINDOW`, `MIC`, `GAME`, `SCORES`, `TEST`, `SAVE`, `WAKE`, `OTA`,
`REBOOT`, `RESETWIFI`.

## Repository layout

```
app/                    Android 15 app (Kotlin + Compose)
  src/main/java/com/qux/olo/
    core/oled/          framebuffer, fonts, .anim codec, .h parser
    data/               network router, device client, lyrics, notifications
    ui/                 Compose screens, view model, renderers
firmware/olo/           OLO firmware (PlatformIO, Arduino core)
hardware/WIRING.md      detailed wiring + power notes
assets/                 banner + architecture artwork
```

## Safety & hygiene

- No Wi-Fi credentials, keystores or signing material are committed.
- `local.properties`, `build/`, `.gradle/`, `.pio/` and internal QA dumps are git-ignored.
- The `OLO` access point password (`olo12345`) is a product default, not a user secret.

## License

Released under the **MIT License** — see [LICENSE](LICENSE). © 2026 Ishu1519.

## Credits

Built by **QuX Labs** — [ishu1519.pages.dev](https://ishu1519.pages.dev)

<p align="center"><sub>OLO · 128×64 · 1-bit · made for the pocket</sub></p>
