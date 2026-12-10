package com.atulelectronics.schoolbell

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.*
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var previewView: PreviewView
    private lateinit var connectivityManager: ConnectivityManager
    private var isScanning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        previewView = findViewById(R.id.previewView)
        val btnOnline: Button = findViewById(R.id.btnOnline)
        val btnOffline: Button = findViewById(R.id.btnOffline)
        val btnScanQr: Button = findViewById(R.id.btnScanQr)

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()

        requestAppPermissions()

        if (isInternetAvailable()) {
            loadOnlineMode()
        } else {
            checkAndConnectLocalWiFi()
        }

        btnOnline.setOnClickListener {
            stopCamera()
            loadOnlineMode()
        }

        btnOffline.setOnClickListener {
            stopCamera()
            checkAndConnectLocalWiFi()
        }

        btnOffline.setOnLongClickListener {
            stopCamera()
            showWiFiSetupDialog()
            true
        }

        btnScanQr.setOnClickListener {
            if (isScanning) stopCamera() else startOfflineQrScanner()
        }
    }

    private fun isInternetAvailable(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun loadOnlineMode() {
        connectivityManager.bindProcessToNetwork(null)
        webView.loadUrl("https://atulelectronics.online")
    }

    private fun checkAndConnectLocalWiFi() {
        val prefs = getSharedPreferences("BellAppPrefs", Context.MODE_PRIVATE)
        val savedSsid = prefs.getString("LOCAL_SSID", null)
        val savedPass = prefs.getString("LOCAL_PASS", null)

        if (savedSsid.isNullOrEmpty()) {
            showWiFiSetupDialog()
        } else {
            connectToSpecificWiFi(savedSsid, savedPass ?: "")
        }
    }

    private fun showWiFiSetupDialog() {
        val prefs = getSharedPreferences("BellAppPrefs", Context.MODE_PRIVATE)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 30, 50, 10)
        }

        val inputSsid = EditText(this).apply {
            hint = "Machine Wi-Fi (e.g. AES-BELL-9F4C)"
            setText(prefs.getString("LOCAL_SSID", ""))
        }
        val inputPass = EditText(this).apply {
            hint = "Wi-Fi Password (Default: 12345678)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("LOCAL_PASS", "12345678"))
        }

        layout.addView(inputSsid)
        layout.addView(inputPass)

        AlertDialog.Builder(this)
            .setTitle("Machine Wi-Fi Setup")
            .setMessage("Machine ka Wi-Fi naam aur password dalein (ya upar QR button se scan karein):")
            .setView(layout)
            .setPositiveButton("Save & Connect") { _, _ ->
                val ssid = inputSsid.text.toString().trim()
                val pass = inputPass.text.toString().trim()
                if (ssid.isNotEmpty()) {
                    saveWiFiAndConnect(ssid, pass)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveWiFiAndConnect(ssid: String, pass: String) {
        getSharedPreferences("BellAppPrefs", Context.MODE_PRIVATE).edit()
            .putString("LOCAL_SSID", ssid)
            .putString("LOCAL_PASS", pass)
            .apply()
        connectToSpecificWiFi(ssid, pass)
    }

    private fun connectToSpecificWiFi(ssid: String, pass: String) {
        Toast.makeText(this, "$ssid se connect ho raha hai...", Toast.LENGTH_SHORT).show()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val builder = WifiNetworkSpecifier.Builder().setSsid(ssid)
            if (pass.isNotEmpty()) builder.setWpa2Passphrase(pass)

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(builder.build())
                .build()

            connectivityManager.requestNetwork(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    connectivityManager.bindProcessToNetwork(network)
                    runOnUiThread {
                        Toast.makeText(applicationContext, "Connected! Dashboard khul raha hai...", Toast.LENGTH_SHORT).show()
                        webView.loadUrl("http://192.168.4.1")
                    }
                }

                override fun onUnavailable() {
                    runOnUiThread {
                        Toast.makeText(applicationContext, "$ssid nahi mila! Machine ON karein ya Long-Press se badlein.", Toast.LENGTH_LONG).show()
                    }
                }
            })
        } else {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            webView.loadUrl("http://192.168.4.1")
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun startOfflineQrScanner() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 101)
            return
        }
        isScanning = true
        previewView.visibility = View.VISIBLE
        Toast.makeText(this, "Machine ke Wi-Fi QR Code par camera rakhein", Toast.LENGTH_SHORT).show()

        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val scanner = BarcodeScanning.getClient()
            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            imageAnalysis.setAnalyzer(Executors.newSingleThreadExecutor()) { imageProxy ->
                val mediaImage = imageProxy.image
                if (mediaImage != null && isScanning) {
                    val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                    scanner.process(image)
                        .addOnSuccessListener { barcodes ->
                            for (barcode in barcodes) {
                                val raw = barcode.rawValue ?: ""
                                if (raw.startsWith("WIFI:")) {
                                    val ssid = raw.substringAfter("S:").substringBefore(";")
                                    val pass = raw.substringAfter("P:").substringBefore(";")
                                    if (ssid.isNotEmpty()) {
                                        runOnUiThread {
                                            stopCamera()
                                            Toast.makeText(this, "QR Scanned: $ssid", Toast.LENGTH_SHORT).show()
                                            saveWiFiAndConnect(ssid, pass)
                                        }
                                    }
                                }
                            }
                        }
                        .addOnCompleteListener { imageProxy.close() }
                } else {
                    imageProxy.close()
                }
            }

            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageAnalysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        isScanning = false
        previewView.visibility = View.GONE
    }

    private fun requestAppPermissions() {
        val perms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA)
        ActivityCompat.requestPermissions(this, perms, 100)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
