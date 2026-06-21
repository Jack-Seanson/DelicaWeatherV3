package com.delica.weather

import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.os.*
import android.util.Log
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
    private var tempCharacteristic: BluetoothGattCharacteristic? = null
    private var currentTempF = 0.0f
    private var isRunning = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Starting..."))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isRunning) {
            isRunning = true
            setupGattServer()
            startAdvertising()
            startWeatherLoop()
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
        tempCharacteristic = char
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

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(android.os.ParcelUuid(SERVICE_UUID))
            .build()

        // Set device name so ESP32 can find it by name
        bm.adapter?.name = "DelicaWeather"

        advertiser?.startAdvertising(settings, data, object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                Log.d(TAG, "BLE advertising started")
            }
            override fun onStartFailure(errorCode: Int) {
                Log.e(TAG, "BLE advertising failed: $errorCode")
                updateNotification("⚠️ BLE advertising failed ($errorCode)")
            }
        })
    }

    // ─────────────────────────────────────────────────────
    //  Weather loop — fetch every 10 minutes
    // ─────────────────────────────────────────────────────
    private fun startWeatherLoop() {
        scope.launch {
            while (isActive) {
                fetchWeather()
                delay(WEATHER_INTERVAL_MS)
            }
        }
    }

    private suspend fun fetchWeather() {
        val prefs = getSharedPreferences("delica", Context.MODE_PRIVATE)
        val apiKey = prefs.getString("api_key", "") ?: ""
        val city   = prefs.getString("city", "") ?: ""

        if (apiKey.isEmpty() || city.isEmpty()) {
            Log.w(TAG, "API key or city not configured")
            updateNotification("⚠️ Set API key and city in the app")
            return
        }

        try {
            // OpenWeatherMap current weather — returns Kelvin by default
            val url = "https://api.openweathermap.org/data/2.5/weather?q=${city}&appid=${apiKey}&units=imperial"
            val response = URL(url).readText()
            val json = JSONObject(response)
            val tempF = json.getJSONObject("main").getDouble("temp").toFloat()
            val locationName = json.getString("name")

            currentTempF = tempF
            val display = "%.1f°F".format(tempF)
            Log.d(TAG, "Weather: $display in $locationName")

            updateNotification("📡 $display — $locationName")
            WeatherUpdateReceiver.listener?.invoke(display, locationName)

        } catch (e: Exception) {
            Log.e(TAG, "Weather fetch failed: ${e.message}")
            updateNotification("⚠️ Weather fetch failed: ${e.message}")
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
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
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
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        advertiser?.stopAdvertising(object : AdvertiseCallback() {})
        gattServer?.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
