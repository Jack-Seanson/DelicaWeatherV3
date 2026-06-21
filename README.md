# Delica Weather — Android App

BLE peripheral that broadcasts outside temperature to the Delica L300 van display.

## How it works

1. Fetches current weather from **OpenWeatherMap API** every 10 minutes
2. Stores the temperature in a **BLE GATT characteristic** (Service `12345678-1234-1234-1234-123456789abc`)
3. The **ESP32 van display** scans for a device named `DelicaWeather`, connects, reads the temp, disconnects
4. No pairing required — completely automatic

## Setup

### 1. Get a free OpenWeatherMap API key
- Go to [openweathermap.org/api](https://openweathermap.org/api)
- Sign up for free → "Current Weather Data" API
- Copy your API key (takes ~2 hours to activate after signup)

### 2. Open the app
- Paste your API key
- Enter your city (e.g. `Detroit, US` or `Chicago, US`)
- Tap **Save & Apply**

### 3. Keep the app running
- The service runs as a foreground service (persistent notification)
- Works with screen off
- Auto-restarts if killed

## BLE Protocol

| Field | Value |
|---|---|
| Device name | `DelicaWeather` |
| Service UUID | `12345678-1234-1234-1234-123456789abc` |
| Char UUID | `12345678-1234-1234-1234-123456789abd` |
| Char value | UTF-8 string, temp in °F, e.g. `"72.4"` |
| Permissions | Read only |

The ESP32 polls every 15 seconds. BLE data expires after 60 seconds on the ESP32 side (shows `--` if phone is out of range).

## Building

Open in Android Studio → sync Gradle → Run on your Pixel 4a or any Android 8+ device.

Minimum SDK: API 26 (Android 8.0)
Target SDK: API 34 (Android 14)
