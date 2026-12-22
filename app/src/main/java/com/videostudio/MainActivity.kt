package com.videostudio

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.*
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var preview: PreviewView
    private lateinit var recordButton: TextView
    private lateinit var previewFrame: FrameLayout

    private var cameraService: CameraService? = null
    private var bound = false
    private var hidden = false

    private val handler = Handler(Looper.getMainLooper())

    private val connection = object : ServiceConnection {

        override fun onServiceConnected(
            name: ComponentName,
            binder: IBinder
        ) {
            cameraService =
                (binder as CameraService.LocalBinder).service

            cameraService?.attachPreview(
                preview.surfaceProvider
            )

            updateButton()
        }

        override fun onServiceDisconnected(
            name: ComponentName
        ) {
            cameraService = null
            updateButton()
        }
    }

    private val updater = object : Runnable {
        override fun run() {
            updateButton()
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        root.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom
            )
            insets
        }

        webView = WebView(this)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(
                request: PermissionRequest
            ) {
                request.deny()
            }
        }

        webView.webViewClient = object : WebViewClient() {

            override fun onPageFinished(
                view: WebView,
                url: String
            ) {
                val uri = android.net.Uri.parse(url)

                if (uri.scheme == "https" &&
                    uri.host == "sadfegw34.github.io") {

                    view.evaluateJavascript(
                        """
                        document.getElementById('camera')
                            ?.style.setProperty(
                                'display','none','important'
                            );
                        """.trimIndent(),
                        null
                    )
                }
            }
        }

        root.addView(
            webView,
            FrameLayout.LayoutParams(-1, -1)
        )

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        recordButton = TextView(this).apply {
            text = "●"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.RED)
            setBackgroundColor(Color.rgb(38, 38, 38))
            contentDescription = "녹화 시작"
        }

        controls.addView(
            recordButton,
            LinearLayout.LayoutParams(dp(36), dp(28))
        )

        previewFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(25, 25, 25))
            contentDescription = "카메라 미리보기"
        }

        preview = PreviewView(this).apply {
            implementationMode =
                PreviewView.ImplementationMode.COMPATIBLE

            scaleType = PreviewView.ScaleType.FILL_CENTER
        }

        previewFrame.addView(
            preview,
            FrameLayout.LayoutParams(-1, -1)
        )

        controls.addView(
            previewFrame,
            LinearLayout.LayoutParams(dp(55), dp(42))
        )

        val position = FrameLayout.LayoutParams(
            dp(55),
            -2,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dp(63)
        }

        root.addView(controls, position)

        recordButton.setOnClickListener {
            toggleRecording()
        }

        previewFrame.setOnClickListener {
            if (!hasCameraPermission()) {
                requestPermissions(
                    arrayOf(Manifest.permission.CAMERA),
                    100
                )
            } else {
                hidden = !hidden

                previewFrame.alpha =
                    if (hidden) 0f else 1f
            }
        }

        previewFrame.setOnLongClickListener {

            if (!hidden && hasCameraPermission()) {
                cameraService?.switchCamera()
            }

            true
        }

        setContentView(root)

        webView.loadUrl(
            "https://sadfegw34.github.io/VIDEO/"
        )

        if (!hasCameraPermission()) {
            requestPermissions(
                arrayOf(Manifest.permission.CAMERA),
                100
            )
        }
    }

    private fun dp(value: Int): Int {
        return (
            value * resources.displayMetrics.density
        ).toInt()
    }

    private fun hasCameraPermission(): Boolean {
        return checkSelfPermission(
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun connectCamera() {
        if (bound || !hasCameraPermission()) return

        bound = bindService(
            Intent(this, CameraService::class.java),
            connection,
            Context.BIND_AUTO_CREATE
        )
    }

    private fun toggleRecording() {

        if (!hasCameraPermission()) {
            requestPermissions(
                arrayOf(Manifest.permission.CAMERA),
                100
            )
            return
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.POST_NOTIFICATIONS
                ),
                101
            )
            return
        }

        val service = cameraService

        if (service == null) {
            connectCamera()
            return
        }

        if (service.state == "starting" ||
            service.state == "stopping") return

        val intent = Intent(
            this,
            CameraService::class.java
        )

        if (service.state == "recording") {
            intent.action = "STOP_RECORDING"
            startService(intent)
        } else {
            intent.action = "START_RECORDING"

            ContextCompat.startForegroundService(
                this,
                intent
            )
        }
    }

    private fun updateButton() {

        val state = cameraService?.state ?: "idle"

        recordButton.text =
            if (state == "recording") "■" else "●"

        recordButton.contentDescription =
            if (state == "recording") {
                "녹화 중, 누르면 종료"
            } else {
                "녹화 시작"
            }

        recordButton.isEnabled =
            state != "starting" && state != "stopping"
    }

    override fun onStart() {
        super.onStart()
        webView.onResume()
        connectCamera()
        handler.post(updater)
    }

    override fun onStop() {
        handler.removeCallbacks(updater)
        webView.onPause()

        cameraService?.detachPreview()

        if (bound) {
            unbindService(connection)
            bound = false
        }

        cameraService = null

        super.onStop()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == 100 &&
            hasCameraPermission()) {
            connectCamera()
        }

        if (requestCode == 101 &&
            grantResults.firstOrNull() ==
            PackageManager.PERMISSION_GRANTED) {
            toggleRecording()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(updater)
        webView.destroy()
        super.onDestroy()
    }
}
