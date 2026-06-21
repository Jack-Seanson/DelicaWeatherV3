package com.delica.weather

/**
 * Simple singleton callback from WeatherService → MainActivity UI.
 * Not a broadcast receiver — just a static lambda reference.
 */
object WeatherUpdateReceiver {
    var listener: ((tempStr: String, location: String) -> Unit)? = null
}
