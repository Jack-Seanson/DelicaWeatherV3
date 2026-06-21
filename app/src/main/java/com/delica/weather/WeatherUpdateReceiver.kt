package com.delica.weather

/**
 * Simple singleton callbacks from WeatherService → MainActivity UI.
 */
object WeatherUpdateReceiver {
    var listener: ((tempStr: String, location: String) -> Unit)? = null
    var statusListener: ((status: String) -> Unit)? = null
}
