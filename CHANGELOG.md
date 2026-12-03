# Changelog

All notable changes to **BtGpsServer** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [1.3.0] - 2026-12-03

### Added
- **Smart Talker ID auto-switching** — `GGA` / `RMC` / `VTG` / `GLL` / `HDT` / `HDG` / `XDR` now use `GN` when the fix combines ≥2 constellations, otherwise the matching single-constellation prefix:
  - `GP` — GPS (USA)
  - `GL` — GLONASS (Russia)
  - `GB` — BeiDou (China)
  - `GA` — Galileo (EU)
  - `QZ` — QZSS (Japan)
- **GSA emitted per constellation** — a separate `G*GSA` sentence is now produced for each constellation contributing to the fix, listing only that constellation's active satellites
- **GSV grouped and paged per constellation** — satellites-in-view messages are now split into `GPGSV` / `GLGSV` / `GBGSV` / `GAGSV` groups with automatic 4-satellite paging
- Fallback `GPGSA,1,...` sentence when no satellites are currently used in the fix (better compatibility with legacy clients)

### Changed
- `Sat` data class now stores `constType` from `GnssStatus.getConstellationType()` for per-constellation grouping
- `primaryTalker` is recomputed on every NMEA cycle based on actual satellites used in the fix

---

## [1.2.0] - 2026-12-03

### Added
- **`$GPHDG` magnetic heading sentence** — driven by `Sensor.TYPE_ROTATION_VECTOR` (accelerometer + magnetometer + gyroscope fusion)
- **Real-time magnetic declination** via `GeomagneticField(lat, lon, alt, time)` — emitted as `E`/`W` suffix in HDG
- **`$GPXDR,P,...` barometer sentence** — emitted only when the device has `Sensor.TYPE_PRESSURE` (e.g. Pixel / Samsung flagship)
- Sensor lifecycle: rotation-vector + pressure listeners registered on service start, unregistered on stop

### Changed
- NMEA output switched from per-sentence `listOf` to a `StringBuilder`-based `emit()` pipeline for lower CPU overhead at 1 Hz

---

## [1.1.0] - 2026-12-03

### Added
- **`$GPGSA`** — DOP (PDOP / HDOP / VDOP) + up to 12 active satellite PRNs
- **`$GPGSV`** — satellites in view with SVID / elevation / azimuth / SNR, auto-paged (4 satellites per sentence)
- **`$GPGLL`** — geographic position fallback for legacy devices
- **`$GPHDT`** — true heading in degrees
- **`$GPXDR,C,...`** — altitude placeholder as a transduced sensor value
- `GnssStatus.Callback` wired into `LocationManager` — the app now keeps a live list of every visible satellite with SNR / elevation / azimuth

---

## [1.0.0] - 2026-12-03

### Added
- Initial release.
- Bluetooth **SPP Server** (RFCOMM) listening on UUID `00001101-0000-1000-8000-00805F9B34FB`
- **Multi-client** concurrent connections via `ConcurrentLinkedQueue<OutputStream>`
- NMEA output: `$GPGGA`, `$GPRMC`, `$GPVTG` (1 Hz)
- XOR checksum on every sentence
- Foreground service + `WakeLock` for background stability
- Permissions: `BLUETOOTH` / `BLUETOOTH_ADMIN` / `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` / `ACCESS_FINE_LOCATION` / `FOREGROUND_SERVICE` / `WAKE_LOCK`
- Simple `MainActivity` with START / STOP buttons

### Design goals
- **Free**, no trial timer, no in-app billing, no license check
- Drop-in replacement for Meowsbox "Bluetooth GPS Output"
