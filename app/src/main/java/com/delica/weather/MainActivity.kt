package com.delica.weather

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvTemp: TextView
    private lateinit var tvLocation: TextView
    private lateinit var etApiKey: EditText
    private lateinit var etCity: EditText
    private lateinit var btnSave: Button
    private lateinit var switchCelsius: Switch

    private val prefs by lazy { getSharedPreferences("delica", MODE_PRIVATE) }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) startWeatherService()
        else tvStatus.text = "⚠️ Permissions denied — BLE won't work"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus    = findViewById(R.id.tvStatus)
        tvTemp      = findViewById(R.id.tvTemp)
        tvLocation  = findViewById(R.id.tvLocation)
        etApiKey    = findViewById(R.id.etApiKey)
        etCity      = findViewById(R.id.etCity)
        btnSave     = findViewById(R.id.btnSave)
        switchCelsius = findViewById(R.id.switchCelsius)

        // Pre-fill saved settings
        etApiKey.setText(prefs.getString("api_key", ""))
        etCity.setText(prefs.getString("city", ""))
        switchCelsius.isChecked = prefs.getBoolean("celsius", false)

        btnSave.setOnClickListener {
            prefs.edit()
                .putString("api_key", etApiKey.text.toString().trim())
                .putString("city", etCity.text.toString().trim())
                .putBoolean("celsius", switchCelsius.isChecked)
                .apply()
            tvStatus.text = "✅ Settings saved — restarting service..."
            stopWeatherService()
            requestPermsAndStart()
        }

        // Observe broadcast from service
        WeatherUpdateReceiver.listener = { tempStr, location ->
            runOnUiThread {
                tvTemp.text = tempStr
                tvLocation.text = location
                tvStatus.text = "📡 Broadcasting via BLE"
            }
        }

        requestPermsAndStart()
    }

    private fun requestPermsAndStart() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed += Manifest.permission.BLUETOOTH_ADVERTISE
            needed += Manifest.permission.BLUETOOTH_CONNECT
            needed += Manifest.permission.BLUETOOTH_SCAN
        } else {
            needed += Manifest.permission.BLUETOOTH
            needed += Manifest.permission.BLUETOOTH_ADMIN
        }
        needed += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }

        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) startWeatherService()
        else permLauncher.launch(missing.toTypedArray())
    }

    private fun startWeatherService() {
        val intent = Intent(this, WeatherService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        tvStatus.text = "🔄 Service starting..."
    }

    private fun stopWeatherService() {
        stopService(Intent(this, WeatherService::class.java))
    }

    override fun onDestroy() {
        super.onDestroy()
        WeatherUpdateReceiver.listener = null
    }
}
