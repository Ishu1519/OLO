# OLO — Hardware Wiring Guide

Target board: **ESP-12F / NodeMCU v2** (`nodemcuv2`, ESP8266EX, 4 MB flash)
Display: **0.96″ SSD1306 128×64 I²C OLED** (address `0x3C`, `0x3D` fallback)
Power: **150 mAh LiPo → TP4056 → RT9080-33GJ5 → 3.3 V**

---

## 1. Pin map

| ESP-12 pin | GPIO | Connects to | Notes |
| --- | --- | --- | --- |
| `D1` | `GPIO5` | OLED `SCL` | I²C clock |
| `D2` | `GPIO4` | OLED `SDA` | I²C data |
| `3V3` | — | OLED `VCC` | regulated 3.3 V rail |
| `GND` | — | OLED `GND` | common ground |
| `D5` | `GPIO14` | Button → `GND` | `INPUT_PULLUP`, active-LOW |
| `D6` | `GPIO12` | *optional* SW-18015/520D → `GND` | shake/motion add-on |
| `VIN` / `5V` | — | TP4056 `OUT+` (or USB) | board regulator input |
| `GND` | — | TP4056 `OUT−` | common ground |

> The OLED is a 3.3 V part. Do **not** power it from 5 V.
> Both `SDA` and `SCL` need the OLED module's onboard pull-ups (most modules have them).

## 2. OLED (SSD1306 128×64)

```
OLED          ESP-12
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

`INPUT_PULLUP`, active-LOW. Timing in firmware v1.0.4:

| Gesture | Duration | Action |
| --- | --- | --- |
| Short press | < 400 ms | cycle Save-Mode face (Saved animation → Watch face → Static art) |
| Double press | two short presses | wake / next face |
| Hold | 2.5 – 4 s | toggle Wi-Fi (radio off ↔ SoftAP/STA) |
| Hold | 10 s | developer OTA mode (`ArduinoOTA` host `olo-esp12`) |

## 4. Optional shake sensor (GPIO12)

```
GPIO12 ──[ SW-18015 / 520D ]── GND
```

Optional add-on for motion-triggered face changes. The core build does not require it;
`GPIO12` is reserved for this input.

## 5. Power architecture

```
 USB 5V ──► TP4056 ──► LiPo 150 mAh ──► RT9080-33GJ5 ──► 3.3 V ──► ESP-12 + OLED
                              │
                              └── battery sense (optional ADC divider)
```

- **TX power is capped at 8.5 dBm** (`WiFi.setOutputPower(8.5f)`) on every radio path —
  the 150 mAh cell and the RT9080 cannot sustain default ESP8266 TX bursts without
  brown-out resets.
- Add a **100 µF** bulk capacitor across 3.3 V/GND near the ESP-12 and a **0.1 µF** ceramic
  at the OLED header.
- Save Mode (1 minute idle): `WiFi.mode(WIFI_OFF)` + `WiFi.forceSleepBegin()`, OLED shows a
  minimal face, RTC keeps time via `system_get_rtc_time()`; wake on GPIO14 hold.

## 6. Flashing over USB-UART

The bare ESP-12 needs a USB-UART adapter (CP2102 / CH340 / FTDI):

```
UART TX  ──► ESP RX
UART RX  ──► ESP TX
UART GND ──► ESP GND
UART 3V3 ──► ESP 3V3   (or 5V to VIN if the board has a regulator)
```

To enter the bootloader manually: pull `GPIO0` to `GND`, pulse `RST`/`EN` to `GND`, release,
then flash. Most NodeMCU boards do this automatically via DTR/RTS.

```bash
pio run -d firmware/olo-esp12 -t upload --upload-port COM4
```

## 7. Bring-up checklist

1. Power on with the OLED connected — expect the 2.8 s boot animation
   (`OLO` scanline reveal → `by QuX Labs` wipe).
2. Open the serial monitor at **115200** and confirm:
   - `[oled] probe 0x3C=1`
   - `[oled] SSD1306 ready at 0x3C @ 400 kHz`
   - `[fs] LittleFS ready: …`
   - `[wifi] SoftAP up OLO-ESP12  IP 192.168.4.1`
3. Send `TEST` → bright border + `OLO OK` + `by QuX Labs` must be visible on the glass.
4. Join `OLO-ESP12` (`olo12345`) and open `http://192.168.4.1/status`.
5. Send `SAVE` → panel dims and the radio turns off; press the button to wake.

## 8. Safety

- Never charge the LiPo unattended on a bare TP4056 without a protection circuit.
- Keep the antenna clear of the LiPo and the OLED flex.
- Do not raise TX power above 8.5 dBm on this power train.
- Disconnect the LiPo before re-soldering the panel header.
