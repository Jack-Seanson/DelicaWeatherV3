# Delica Weather — Android App

Companion app for the [Delica L300 van display](https://github.com/Jack-Seanson/delica-v2). Runs as a background service on your Android phone, fetches real outside air temperature via GPS, and broadcasts it to the van display over BLE.

**No API key required.** Uses [Open-Meteo](https://open-meteo.com/) (free, no signup).

---

## How it works

1. Requests GPS location from the phone
2. Fetches current outside temperature from **Open-Meteo** using your GPS coordinates (updates when location changes, minimum every 10 minutes)
3. Stores the temperature in a **BLE GATT characteristic**
4. The **ESP32 van display** scans for a device named `DelicaWeather`, connects, reads the temp, then disconnects — completely automatic, no pairing required

---

## Setup

1. Open the app on your Android phone
2. Grant **Bluetooth**, **Location**, and **Notification** permissions when prompted
3. The service starts automatically and shows a persistent notification with the current temperature
4. Keep the app running in the background — it works with the screen off

That's it. No API keys, no city entry, no configuration needed.

---

## BLE Protocol

| Field | Value |
|---|---|
| Device name | `DelicaWeather` |
| Service UUID | `12345678-1234-1234-1234-123456789abc` |
| Char UUID | `12345678-1234-1234-1234-123456789abd` |
| Char value | UTF-8 string, temp in °F, e.g. `"75.2"` |
| Permissions | Read only |

The ESP32 polls every 15 seconds. BLE data expires after 60 seconds on the ESP32 side (shows `--` if phone is out of range).

---

## Building

Open in **Android Studio** → sync Gradle → Run on any Android 8+ device.

- Minimum SDK: API 26 (Android 8.0 Oreo)
- Target SDK: API 34 (Android 14)

### Dependencies
- [Google Play Services Location](https://developers.google.com/android/reference/com/google/android/gms/location/package-summary) — fused GPS
- [Open-Meteo API](https://open-meteo.com/en/docs) — free weather, no key needed
- Kotlin Coroutines

---

## Permissions required

| Permission | Why |
|---|---|
| `ACCESS_FINE_LOCATION` | GPS for weather fetch + BLE on older Android |
| `BLUETOOTH_ADVERTISE` | Advertise as BLE peripheral |
| `BLUETOOTH_CONNECT` | GATT server |
| `FOREGROUND_SERVICE_LOCATION` | Run location updates in background (Android 14+) |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Run BLE server in background |
| `POST_NOTIFICATIONS` | Show persistent status notification |
