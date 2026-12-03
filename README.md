# BtGpsServer

Turn your Android phone into a fully functional **Bluetooth GPS NMEA Server (SPP)** — broadcast GPS location over classic Bluetooth (RFCOMM) so that head units, laptops, flight controllers, marine chartplotters, or another Android device can consume it as a standard NMEA 0183 stream.

Free, no time-limit, no in-app purchase.

---

## ✨ Features

- Bluetooth **SPP Server** (RFCOMM, UUID `00001101-0000-1000-8000-00805F9B34FB`)
- **Multi-client** concurrent connections
- NMEA 0183 sentence output (1 Hz):
  - `GGA` — position, fix quality, satellites, HDOP, altitude
  - `RMC` — recommended minimum navigation data
  - `VTG` — track / speed over ground
  - `GLL` — geographic position
  - `GSA` — DOP + active satellites (per constellation)
  - `GSV` — satellites in view (auto-paged, per constellation)
  - `HDT` — true heading
  - `HDG` — magnetic heading + declination
  - `XDR` — altitude + barometer (if available)
- **Smart Talker ID** switching: `GP` / `GL` / `GB` / `GA` / `GN` based on which constellations contributed to the fix
- Magnetic heading via `ROTATION_VECTOR` (accelerometer + magnetometer + gyro fusion)
- Live magnetic declination via `GeomagneticField`
- Foreground service + `WakeLock` to keep running in background
- Built with Kotlin, minSdk 24, targetSdk 34

---

## 📡 How it works

```
[Phone GPS chip]
      │
      ▼
[LocationManager.requestLocationUpdates(GPS_PROVIDER, 1Hz)]
      │
      ▼
[NMEA Builder]  ── $GPGGA / $GPRMC / $GPGSA / $GPGSV / $GPVTG / $GPHDT / $GPHDG / $GPXDR
      │            (XOR checksum, \r\n terminated)
      ▼
[BluetoothServerSocket.accept()  ←  standard SPP UUID]
      │
      ├── Laptop (OpenCPN, Streets & Trips, Garmin MobilePC)
      ├── Head unit (Bluetooth GPS Provider app)
      ├── Another Android (GPS Connector, Bluetooth GPS Provider)
      └── Arduino / Raspberry / drone FC
```

---

## 🚀 Usage

### On the phone (server)
1. Install the APK
2. Pair with the target device in **system Bluetooth settings** (default PIN `0000`)
3. Open **BtGpsServer**
4. Grant **Bluetooth** and **Location** permissions
5. Tap **START**
6. A foreground notification "BT GPS Server running" confirms it's live

### On the client
Connect to the phone via Bluetooth SPP (Serial Port Profile) with any NMEA-compatible app, e.g.:
- **GPS Connector** (Android) — uses external Bluetooth NMEA as mock location
- **Bluetooth GPS Provider** (Android / head units)
- **OpenCPN** (Windows / Linux marine chartplotter)
- **MagicMap / Garmin MobilePC / Streets & Trips**
- Your own serial-terminal / Python script reading the RFCOMM channel

---

## 🧰 Building from source

### Requirements
- JDK 17+
- Android SDK with:
  - `platforms;android-34`
  - `build-tools;34.0.0`
- Gradle 8.5+ (or use the wrapper)

### Steps
```bash
git clone https://github.com/a-long-long/BtGpsServer.git
cd BtGpsServer
# edit local.properties to point to your Android SDK:
#   sdk.dir=/path/to/Android/Sdk
gradle assembleDebug
# output at app/build/outputs/apk/debug/app-debug.apk
```

---

## 🔒 Permissions

| Permission | Why |
|---|---|
| `BLUETOOTH` / `BLUETOOTH_ADMIN` | Create RFCOMM server socket |
| `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` | Android 12+ runtime permission |
| `ACCESS_FINE_LOCATION` | GPS fix |
| `FOREGROUND_SERVICE` | Keep running in background |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Android 14+ foreground service type |
| `WAKE_LOCK` | Prevent CPU sleep while streaming |

---

## 📄 Sample NMEA output

```
$GNGGA,092750.000,3114.3300,N,12128.5000,E,1,12,0.8,11.4,M,0.0,M,,*5A
$GPGSA,A,3,01,03,08,,,,,,,,,,,1.0,0.8,0.6*2C
$GBGSA,A,3,21,22,23,24,,,,,,,,,,1.1,0.9,0.7*3F
$GPGSV,2,1,8,01,40,083,42,02,17,309,35,04,44,187,39,05,47,231,31*77
$GPGSV,2,2,8,07,31,201,38,09,12,110,22,11,55,059,43,14,22,279,29*73
$GBGSV,1,1,4,21,30,201,38,22,28,112,33,23,35,044,36,24,20,300,26*55
$GNRMC,092750.000,A,3114.3300,N,12128.5000,E,5.42,089.5,181226,,,A*67
$GNVTG,089.50,T,,M,5.42,N,10.04,K,A*33
$GNGLL,3114.3300,N,12128.5000,E,092750.000,A,A*4D
$GNHDT,089.50,T*3B
$GNHDG,045.20,4.5,E,,,,*1A
$GNXDR,C,11.4,M,ALT*5A
$GNXDR,P,1013.25,B,PRES*6C
```

---

## 🆚 Comparison with Meowsbox Bluetooth GPS Output

| Feature | BtGpsServer | Meowsbox BTGPS |
|---|:-:|:-:|
| SPP Server (RFCOMM) | ✅ | ✅ |
| Multi-client | ✅ | ✅ |
| GGA/RMC/VTG/GLL | ✅ | ✅ |
| GSA/GSV | ✅ | ✅ |
| HDT/HDG + declination | ✅ | ✅ |
| XDR (altitude + barometer) | ✅ | ✅ |
| Talker ID auto-switch | ✅ | ✅ |
| 10-min trial limit | ❌ | ✅ (paid) |
| In-app billing | ❌ | ✅ |
| Price | **Free** | $1.99+ |

---

## 📝 Notes / Limitations

- Classic Bluetooth only (no BLE) — matches traditional SPP GPS receivers
- Tested on Android 7.0 – 14
- Mag-heading requires the phone to have a magnetometer
- Barometer XDR is only emitted if the device has a pressure sensor (e.g. Pixel, Samsung flagship)
- Debug-signed APK — sideload with "Unknown sources" enabled

---

## 📄 License

MIT

---

## 📜 Changelog

See [CHANGELOG.md](./CHANGELOG.md) for version history.
