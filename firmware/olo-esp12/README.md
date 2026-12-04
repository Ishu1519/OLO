# OLO // ESP-12 Companion Firmware

Firmware for the OLO wearable: an **ESP8266EX (ESP-12E/F, 4 MB flash)** driving a
**128×64 SSD1306 I2C OLED**, paired with the OLO Android app.

- Firmware version: **1.0.3**
- Built with PlatformIO + Arduino ESP8266 core `3.30102.0` (`espressif8266@4.2.1`)
- Board target: `nodemcuv2`, flash layout `eagle.flash.4m3m.ld` (3 MB LittleFS)

---

## Wiring

| SSD1306 | ESP-12 | ESP8266 pin |
|---------|--------|-------------|
| VCC     | 3V3    | —           |
| GND     | GND    | —           |
| SDA     | D2     | GPIO4       |
| SCL     | D1     | GPIO5       |
| RESET   | —      | not used (soft reset) |

The display address is auto-detected at **0x3C** or **0x3D**.
Power the module from **3.3 V only** — the ESP8266 is not 5 V tolerant.

---

## Build & flash

```powershell
# Build
$env:PYTHONIOENCODING="utf-8"; pio run -d firmware/olo-esp12

# Flash over USB (adjust upload_port in platformio.ini if needed)
$env:PYTHONIOENCODING="utf-8"; pio run -d firmware/olo-esp12 -t upload
```

The default upload port is **COM30** (CH340). Change `upload_port` in
`platformio.ini` to match your board.

Serial monitor: **115200 baud**.

---

## Wi-Fi

### Default access point (first boot)

| Setting  | Value           |
|----------|-----------------|
| SSID     | `OLO-ESP12`     |
| Password | `olo12345`      |
| IP       | `192.168.4.1`   |
| mDNS     | `http://olo.local/` |

The app's **System → Device link** defaults match these values. Turn **Demo Mode
off**, join `OLO-ESP12` from Android Wi-Fi settings, then tap **Connect**.

### Joining your own network (optional)

Send over serial, then the board reboots onto that network:

```
WIFI <ssid>|<password>
```

Other serial commands:

| Command     | Action                                   |
|-------------|------------------------------------------|
| `STATUS`    | Print firmware, IP, face, sync, FS state |
| `RESETWIFI` | Delete saved credentials, reboot to AP   |
| `REBOOT`    | Restart                                  |
| `HELP`      | List commands                            |

If saved credentials fail, the firmware falls back to the SoftAP automatically.

---

## App protocol

### UDP :4210 — live frames

Each datagram is exactly **1,025 bytes**:

```
[0]      0x01 live frame, or 0x02 five-second notification overlay
[1..1024] raw SSD1306 page buffer (8 pages × 128 columns)
```

A live frame pauses animation playback and switches `activeFace` to `live`.
If no frame arrives for 12 s, the device returns to the idle dashboard face.

### HTTP :80

| Route            | Method | Body / query                         | Response |
|------------------|--------|--------------------------------------|----------|
| `/status`        | GET    | —                                    | JSON: `freeBytes`, `totalBytes`, `activeFace`, `files`, `firmware`, `ip` |
| `/sync`          | POST   | form `epoch,tz,temp,icon,steps,batt,chg` | `{"ok":true}` |
| `/upload?name=`  | POST   | raw `.anim` stream                   | `{"ok":true,"name","frames","fps"}` |
| `/layout`        | POST   | raw 16-byte `layout.bin` (`QX`, v1)  | `{"ok":true}` |
| `/ota`           | POST   | raw ESP8266 firmware image (`0xE9`)  | `OTA OK, rebooting` |
| `/`              | GET    | —                                    | HTML device info page |

Placeholders such as `/sync` form fields are URL-decoded; `+` becomes a space.

---

## Files on LittleFS

| Path                 | Purpose                          |
|----------------------|----------------------------------|
| `/anim/<name>.anim`  | Uploaded animations              |
| `/anim/~upload.tmp`  | Staging file during upload       |
| `/layout.bin`        | 16-byte face layout              |
| `/last.txt`          | Last uploaded animation path     |
| `/wifi.txt`          | Saved STA credentials (optional) |

`.anim` format: magic `"QX"`, `uint16 LE` frame count, `uint8` fps,
`uint8` flags, then raw 1,024-byte frames. Flag `0x01` loops playback.

On boot the firmware replays the animation named in `/last.txt`, so the last
upload survives a reboot without re-uploading.

Uploads are validated before the staging file is renamed into place, so a
truncated transfer never replaces a working animation.

---

## OTA safety

- `/ota` rejects any image whose first byte is not **`0xE9`** (ESP8266 firmware
  magic). This prevents accidentally flashing the app's demo blob.
- The OTA update region is roughly **626–1024 KB**; keep firmware images under
  **~600 KB**. The current build is ~390 KB.
- LittleFS (animations, layout, Wi-Fi credentials) is preserved across OTA.
- After a successful update the board sends the response, waits 600 ms, and
  reboots.

To OTA from a PC on the same network:

```powershell
curl.exe --noproxy "*" -X POST -H "Content-Type: application/octet-stream" `
  --data-binary "@firmware/olo-esp12/.pio/build/olo_esp12/firmware.bin" `
  http://192.168.4.1/ota
```

---

## Idle face

Without live frames or animation, the OLED shows:

- Time (from the last `/sync` epoch + timezone)
- Battery percentage and charging bolt
- Date, temperature, weather icon
- Step count and current network/IP

Until the first `/sync`, it shows the OLO splash and `waiting for /sync`.
