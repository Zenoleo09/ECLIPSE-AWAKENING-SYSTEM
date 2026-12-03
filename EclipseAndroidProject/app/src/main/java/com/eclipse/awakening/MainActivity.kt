package com.eclipse.awakening

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private val permissionRequestCode = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = true
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = WebViewClient()
        webView.addJavascriptInterface(RunBridge(), "AndroidRun")

        webView.loadUrl("file:///android_asset/index.html")
        requestRunPermissions()
    }

    private fun requestRunPermissions() {
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), permissionRequestCode)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequestCode) {
            val locationGranted =
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED

            if (!locationGranted) {
                Toast.makeText(this, "달리기를 측정하려면 위치 권한이 필요합니다.", Toast.LENGTH_LONG).show()
            }
        }
    }

    inner class RunBridge {
        @JavascriptInterface
        fun startGpsTracking() {
            runOnUiThread {
                val fineGranted = ContextCompat.checkSelfPermission(
                    this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                val coarseGranted = ContextCompat.checkSelfPermission(
                    this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED

                if (!fineGranted && !coarseGranted) {
                    requestRunPermissions()
                    Toast.makeText(this@MainActivity, "위치 권한을 먼저 허용해 주세요.", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                val intent = Intent(this@MainActivity, StepCounterService::class.java).apply {
                    action = StepCounterService.ACTION_START_GPS
                }
                ContextCompat.startForegroundService(this@MainActivity, intent)
            }
        }

        @JavascriptInterface
        fun stopGpsTracking() {
            val intent = Intent(this@MainActivity, StepCounterService::class.java).apply {
                action = StepCounterService.ACTION_STOP_GPS
            }
            startService(intent)
        }

        @JavascriptInterface
        fun getRunData(): String {
            val prefs = getSharedPreferences(StepCounterService.PREFS_NAME, MODE_PRIVATE)
            val running = prefs.getBoolean("gps_running", false)
            val distance = prefs.getFloat("distance_meters", 0f).toDouble()
            val duration = prefs.getLong("duration_seconds", 0L)
            val points = prefs.getInt("gps_points", 0)
            return """{"running":$running,"distanceMeters":$distance,"durationSeconds":$duration,"points":$points}"""
        }

        @JavascriptInterface
        fun isGpsAvailable(): Boolean {
            return ContextCompat.checkSelfPermission(
                this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    override fun onDestroy() {
        webView.removeJavascriptInterface("AndroidRun")
        webView.destroy()
        super.onDestroy()
    }
}
