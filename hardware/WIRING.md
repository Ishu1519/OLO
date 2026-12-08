# OLO — Hardware Wiring Guide

Product: **OLO by QuX Labs**
Display: **0.96″ 128×64 I²C OLED** (address `0x3C`, `0x3D` fallback)
Power: **150 mAh LiPo → TP4056 → RT9080-33GJ5 → 3.3 V**

---

## 1. Pin map

| OLO pin | GPIO | Connects to | Notes |
| --- | --- | --- | --- |
| `D1` | `GPIO5` | OLED `SCL` | I²C clock |
| `D2` | `GPIO4` | OLED `SDA` | I²C data |
| `3V3` | — | OLED `VCC` | regulated 3.3 V rail |
| `GND` | — | OLED `GND` | common ground |
| `D5` | `GPIO14` | Button → `GND` | `INPUT_PULLUP`, active-LOW |
| `D6` | `GPIO12` | *optional* shake sensor → `GND` | motion add-on |
| `D7` | `GPIO13` | Mic bias rail | `10k` series + `4.7k` pull-down, LOW when idle |
| `A0` | `ADC` | Electret mic signal | 10-bit ADC, 0–1.0 V |
| `VIN` / `5V` | — | TP4056 `OUT+` (or USB) | board regulator input |
| `GND` | — | TP4056 `OUT−` | common ground |

> The OLED is a 3.3 V part. Do **not** power it from 5 V.
> Both `SDA` and `SCL` need the OLED module's onboard pull-ups (most modules have them).

## 2. OLED (128×64)

```
OLED          OLO
VCC  ────────  3V3
GND  ────────  GND
SCL  ────────  D1 (GPIO5)
SDA  ────────  D2 (GPIO4)
```

- Firmware probes the bus at **100 kHz** with 3 attempts, then steps to **400 kHz** with
  ACK verification and falls back to 100 kHz if the panel stops acknowledging.
- A stuck-low `SDA` is released with a 9-clock bus-clear **only when needed**
  (`i2cBusClearIfNeeded()`); pulsing `SCL` on a healthy bus can disturb the panel.
- If the panel stays blank: send `TEST` over serial — it draws a bright double border,
  `OLO OK` and `by QuX Labs` at contrast `0xCF`.

## 3. Button (GPIO14)

```
GPIO14 ──[ button ]── GND
```

`INPUT_PULLUP`, active-LOW. Timing in firmware v2.0.0:

| Gesture | Duration | Action |
| --- | --- | --- |
| Click | `clickWindowMs` (default 320 ms) | configured 1× action |
| Double / triple / 5× | within the click window | configured multi-click action |
| Hold | `holdMs` (default 1.2 s) | opens the Wi-Fi window |
| Hold | 2.5 s | exits the running pocket game |
| Hold | 10 s | OTA Recovery Mode (also GPIO14 LOW at boot) |

## 4. Optional shake sensor (GPIO12)

```
GPIO12 ──[ SW-18015 / 520D ]── GND
```

Optional add-on for motion-triggered faces and game input. `INPUT_PULLUP` with a hardware
interrupt and 8 ms debounce; disabled unless `shakeEnabled = 1` in `/config.bin`.

## 5. Optional microphone (A0 + GPIO13)

```
GPIO13 ──[ 10k ]──┬── A0 (signal)
                  └──[ 4.7k ]── GND
Mic VCC ── 3V3      Mic GND ── GND
```

`GPIO13` is the switched bias rail: it is driven **LOW** in offline/light sleep so the capsule
draws **0 µA**. Enable it in `/config.bin` with `micEnabled = 1`; `MIC` over serial prints the
live level.

## 6. Power architecture

```
 USB 5V ──► TP4056 ──► LiPo 150 mAh ──► RT9080-33GJ5 ──► 3.3 V ──► OLO + OLED
                              │
                              └── battery sense (optional ADC divider)
```

- **TX power is capped at 8.5 dBm** (`WiFi.setOutputPower(8.5f)`) on every radio path —
  the 150 mAh cell and the RT9080 cannot sustain default TX bursts without brown-out resets.
- Add a **100 µF** bulk capacitor across 3.3 V/GND near the module and a **0.1 µF** ceramic
  at the OLED header.
- Every power-on raises the `OLO` access point for `bootWifiSec` seconds (default 10). If no
  phone joins, the firmware runs `WiFi.softAPdisconnect(true)` → `WiFi.mode(WIFI_OFF)` →
  `WiFi.forceSleepBegin()` and continues offline with RTC time intact.
- After 60 s idle the device enters Light Sleep and wakes on GPIO14 LOW.

## 7. Flashing over USB-UART

The bare module needs a USB-UART adapter (CP2102 / CH340 / FTDI):

```
UART TX  ──► RX
UART RX  ──► TX
UART GND ──► GND
UART 3V3 ──► 3V3   (or 5V to VIN if the board has a regulator)
```

To enter the bootloader manually: pull `GPIO0` to `GND`, pulse `RST`/`EN` to `GND`, release,
then flash. Most NodeMCU-style boards do this automatically via DTR/RTS.

```bash
pio run -d firmware/olo -t upload --upload-port COM8
```

## 8. Bring-up checklist

1. Power on with the OLED connected — expect the 1.5 s `OLO` boot splash,
   then your configured main face (Custom Watch / Emo Robot / Saved Animation / Minimal Clock).
2. Open the serial monitor at **115200** and confirm:
   - `[oled] probe 0x3C=1`
   - `[oled] SSD1306 ready at 0x3C @ 400 kHz`
   - `[fs] LittleFS ready: …`
   - `[rtc] bootCount=1 … guard=normal`
   - `[wifi] SoftAP up OLO  IP 192.168.4.1`
   - `[wifi] window open 10s -> 192.168.4.1`
3. Send `TEST` → bright border + `OLO OK` + `by QuX Labs` must be visible on the glass.
4. Join `OLO` (`olo12345`) and open `http://192.168.4.1/hello`.
5. Let the window expire → `[power] Wi-Fi OFF` (corner dot vanishes) then `[power] Offline Mode ON`.
6. Hold the button 10 s → panel shows `OTA READY / 192.168.4.1/update`.

## 9. Safety

- Never charge the LiPo unattended on a bare TP4056 without a protection circuit.
- Keep the antenna clear of the LiPo and the OLED flex.
- Do not raise TX power above 8.5 dBm on this power train.
- Disconnect the LiPo before re-soldering the panel header.
