package com.eclipse.awakening

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private val permissionRequestCode = 4102

    private var geoCallback: GeolocationPermissions.Callback? = null
    private var geoOrigin: String? = null
    private var pendingGeoRequest = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.setGeolocationEnabled(true)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                val fineGranted = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                val coarseGranted = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

                if (fineGranted || coarseGranted) {
                    callback.invoke(origin, true, false)
                } else {
                    geoOrigin = origin
                    geoCallback = callback
                    pendingGeoRequest = true
                    requestRunPermissions()
                }
            }
        }

        webView.webViewClient = WebViewClient()
        webView.addJavascriptInterface(RunBridge(), "AndroidRun")
        webView.loadUrl("file:///android_asset/index.html")

        requestRunPermissions()
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestRunPermissions() {
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = needed.filterNot { hasPermission(it) }

        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                this,
                missing.toTypedArray(),
                permissionRequestCode
            )
        } else if (pendingGeoRequest) {
            finishGeoRequest()
        }
    }

    private fun finishGeoRequest() {
        val callback = geoCallback
        val origin = geoOrigin
        val granted = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

        if (callback != null && origin != null) {
            callback.invoke(origin, granted, false)
        }

        geoCallback = null
        geoOrigin = null
        pendingGeoRequest = false

        if (!granted) {
            Toast.makeText(
                this,
                "달리기를 측정하려면 위치 권한을 허용해 주세요.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == permissionRequestCode) {
            if (pendingGeoRequest) {
                finishGeoRequest()
            } else {
                val locationGranted =
                    hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

                if (!locationGranted) {
                    Toast.makeText(
                        this,
                        "GPS 기능을 사용하려면 위치 권한이 필요합니다.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    inner class RunBridge {
        @JavascriptInterface
        fun startGpsTracking() {
            runOnUiThread {
                val locationGranted =
                    hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

                if (!locationGranted) {
                    requestRunPermissions()
                    Toast.makeText(
                        this@MainActivity,
                        "위치 권한을 먼저 허용해 주세요.",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@runOnUiThread
                }

                val serviceIntent = Intent(
                    this@MainActivity,
                    StepCounterService::class.java
                ).apply {
                    action = StepCounterService.ACTION_START_GPS
                }
                ContextCompat.startForegroundService(this@MainActivity, serviceIntent)
            }
        }

        @JavascriptInterface
        fun stopGpsTracking() {
            val serviceIntent = Intent(
                this@MainActivity,
                StepCounterService::class.java
            ).apply {
                action = StepCounterService.ACTION_STOP_GPS
            }
            startService(serviceIntent)
        }

        @JavascriptInterface
        fun getRunData(): String {
            val prefs = getSharedPreferences(
                StepCounterService.PREFS_NAME,
                MODE_PRIVATE
            )
            val running = prefs.getBoolean("gps_running", false)
            val distance = prefs.getFloat("distance_meters", 0f).toDouble()
            val duration = prefs.getLong("duration_seconds", 0L)
            val points = prefs.getInt("gps_points", 0)

            return """{"running":$running,"distanceMeters":$distance,"durationSeconds":$duration,"points":$points}"""
        }

        @JavascriptInterface
        fun isGpsAvailable(): Boolean {
            return hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    override fun onDestroy() {
        geoCallback?.invoke(geoOrigin ?: "", false, false)
        geoCallback = null
        geoOrigin = null
        webView.removeJavascriptInterface("AndroidRun")
        webView.destroy()
        super.onDestroy()
    }
}
