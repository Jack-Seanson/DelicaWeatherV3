package com.delica.weather

import android.Manifest
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.*
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.URL
import java.util.UUID

// ─────────────────────────────────────────────────────────
//  BLE UUIDs — must match ble_weather.h on the ESP32
// ─────────────────────────────────────────────────────────
val SERVICE_UUID = UUID.fromString("12345678-1234-1234-1234-123456789abc")
val CHAR_UUID    = UUID.fromString("12345678-1234-1234-1234-123456789abd")

class WeatherService : Service() {

    companion object {
        private const val TAG = "DelicaWeather"
        private const val CHANNEL_ID = "delica_weather"
        private const val NOTIF_ID   = 1
        private const val WEATHER_INTERVAL_MS = 10 * 60 * 1000L  // 10 min
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var advertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    private var currentTempF = 0.0f
    private var isRunning = false
    private var lastLocation: Location? = null

    // Fused location client for GPS
    private lateinit var fusedLocation: FusedLocationProviderClient
    private val locationRequest = LocationRequest.Builder(
        Priority.PRIORITY_LOW_POWER, WEATHER_INTERVAL_MS
    ).setMinUpdateIntervalMillis(60_000L).build()

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            lastLocation = result.lastLocation
            Log.d(TAG, "Location updated: ${lastLocation?.latitude}, ${lastLocation?.longitude}")
            scope.launch { fetchWeather() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Starting..."))
        fusedLocation = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isRunning) {
            isRunning = true
            setupGattServer()
            startAdvertising()
            startLocationUpdates()
        }
        return START_STICKY
    }

    // ─────────────────────────────────────────────────────
    //  GATT Server — ESP32 connects and reads temperature
    // ─────────────────────────────────────────────────────
    private fun setupGattServer() {
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        gattServer = bm.openGattServer(this, object : BluetoothGattServerCallback() {
            override fun onCharacteristicReadRequest(
                device: BluetoothDevice, requestId: Int, offset: Int,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (characteristic.uuid == CHAR_UUID) {
                    val value = "%.1f".format(currentTempF)
                    Log.d(TAG, "ESP32 read: $value°F")
                    gattServer?.sendResponse(
                        device, requestId, BluetoothGatt.GATT_SUCCESS,
                        0, value.toByteArray(Charsets.UTF_8)
                    )
                }
            }
        })

        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val char = BluetoothGattCharacteristic(
            CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        service.addCharacteristic(char)
        gattServer?.addService(service)
        Log.d(TAG, "GATT server ready")
    }

    // ─────────────────────────────────────────────────────
    //  BLE Advertising — phone appears as "DelicaWeather"
    // ─────────────────────────────────────────────────────
    private fun startAdvertising() {
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        advertiser = bm.adapter?.bluetoothLeAdvertiser

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .build()

        // Main ad packet: service UUID only (128-bit UUID + name overflows 31-byte limit)
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(android.os.ParcelUuid(SERVICE_UUID))
            .build()

        // Scan response carries the name so ESP32 can find "DelicaWeather"
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        bm.adapter?.name = "DelicaWeather"

        advertiser?.startAdvertising(settings, data, scanResponse, object : AdvertiseCallback() {
            override fun onStartSuccess(s: AdvertiseSettings?) { Log.d(TAG, "BLE advertising started") }
            override fun onStartFailure(errorCode: Int) {
                Log.e(TAG, "BLE advertising failed: $errorCode")
                updateNotification("⚠️ BLE advertising failed ($errorCode)")
            }
        })
    }

    // ─────────────────────────────────────────────────────
    //  Location — triggers weather fetch on GPS update
    // ─────────────────────────────────────────────────────
    private fun startLocationUpdates() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            updateNotification("⚠️ Location permission required")
            return
        }
        fusedLocation.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper())
        // Also try to get last known immediately
        fusedLocation.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                lastLocation = loc
                scope.launch { fetchWeather() }
            }
        }
    }

    // ─────────────────────────────────────────────────────
    //  Weather fetch — Open-Meteo, no API key required
    //  https://open-meteo.com/en/docs
    // ─────────────────────────────────────────────────────
    private suspend fun fetchWeather() {
        val loc = lastLocation ?: run {
            updateNotification("⏳ Waiting for GPS location...")
            return
        }

        try {
            val lat = "%.4f".format(loc.latitude)
            val lon = "%.4f".format(loc.longitude)
            // temperature_2m = current air temp in °C
            val url = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m" +
                "&temperature_unit=fahrenheit" +
                "&forecast_days=1"

            val response = URL(url).readText()
            val json = JSONObject(response)
            val tempF = json.getJSONObject("current").getDouble("temperature_2m").toFloat()

            currentTempF = tempF
            val display = "%.1f°F".format(tempF)
            Log.d(TAG, "Weather: $display at ($lat, $lon)")

            updateNotification("📡 $display")
            WeatherUpdateReceiver.listener?.invoke(display, "$lat, $lon")

        } catch (e: Exception) {
            Log.e(TAG, "Weather fetch failed: ${e.message}")
            updateNotification("⚠️ Fetch failed: ${e.message}")
        }
    }

    // ─────────────────────────────────────────────────────
    //  Notification helpers
    // ─────────────────────────────────────────────────────
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Delica Weather",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "BLE temperature broadcast" }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Delica Weather")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
        WeatherUpdateReceiver.statusListener?.invoke(text)
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        fusedLocation.removeLocationUpdates(locationCallback)
        advertiser?.stopAdvertising(object : AdvertiseCallback() {})
        gattServer?.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
