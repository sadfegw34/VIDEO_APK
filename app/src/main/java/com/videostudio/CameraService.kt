package com.videostudio

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import android.provider.MediaStore
import android.widget.Toast
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService

class CameraService : LifecycleService() {

    inner class LocalBinder : Binder() {
        val service: CameraService
            get() = this@CameraService
    }

    private val binder = LocalBinder()

    private var cameraProvider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    private var surfaceProvider: Preview.SurfaceProvider? = null

    private var cameraSelector =
        CameraSelector.DEFAULT_BACK_CAMERA

    private var initializing = false
    private var destroyed = false

    var state = "idle"
        private set

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    fun attachPreview(provider: Preview.SurfaceProvider) {
        surfaceProvider = provider
        preview?.setSurfaceProvider(provider)
        initializeCamera()
    }

    fun detachPreview() {
        surfaceProvider = null
        preview?.setSurfaceProvider(null)
    }

    fun switchCamera() {

        if (state != "idle" || initializing) {
            showMessage("녹화 종료 후 전환하세요.")
            return
        }

        val provider = cameraProvider ?: return

        val nextCamera = if (
            cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA
        ) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        try {

            if (!provider.hasCamera(nextCamera)) {
                showMessage("사용 가능한 카메라가 없습니다.")
                return
            }

            cameraSelector = nextCamera

            videoCapture = null

            initializeCamera()

        } catch (e: Exception) {
            showMessage("카메라 전환 실패: ${e.message}")
        }
    }

    private fun initializeCamera() {

        if (initializing || destroyed) return

        if (videoCapture != null) {
            startIfReady()
            return
        }

        initializing = true

        val future = ProcessCameraProvider.getInstance(this)

        future.addListener({

            if (destroyed) return@addListener

            try {

                val provider = future.get()
                cameraProvider = provider

                preview = Preview.Builder().build()

                surfaceProvider?.let {
                    preview?.setSurfaceProvider(it)
                }

                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            Quality.FHD,
                            FallbackStrategy
                                .lowerQualityOrHigherThan(
                                    Quality.FHD
                                )
                        )
                    )
                    .build()

                val capture =
                    VideoCapture.withOutput(recorder)

                provider.unbindAll()

                provider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview!!,
                    capture
                )

                videoCapture = capture
                initializing = false

                startIfReady()

            } catch (e: Exception) {

                initializing = false
                videoCapture = null

                showMessage(
                    "카메라 오류: ${e.message}"
                )

                finishRecording()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {

            "START_RECORDING" -> {

                if (state == "idle") {

                    state = "starting"

                    try {

                        startForeground(
                            1001,
                            createNotification(),
                            ServiceInfo
                                .FOREGROUND_SERVICE_TYPE_CAMERA
                        )

                        initializeCamera()
                        startIfReady()

                    } catch (e: Exception) {

                        showMessage(
                            "녹화 시작 실패: ${e.message}"
                        )

                        finishRecording()
                    }
                }
            }

            "STOP_RECORDING" -> {
                stopRecording()
            }

            else -> {
                if (state == "idle") stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun startIfReady() {

        if (state != "starting" ||
            recording != null ||
            destroyed) return

        val capture = videoCapture ?: return

        try {

            val name =
                "VIDEO_${System.currentTimeMillis()}.mp4"

            val values = ContentValues().apply {

                put(
                    MediaStore.Video.Media.DISPLAY_NAME,
                    name
                )

                put(
                    MediaStore.Video.Media.MIME_TYPE,
                    "video/mp4"
                )

                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "Movies/VideoStudio"
                )
            }

            val options =
                MediaStoreOutputOptions.Builder(
                    contentResolver,
                    MediaStore.Video.Media
                        .EXTERNAL_CONTENT_URI
                )
                    .setContentValues(values)
                    .build()

            recording = capture.output
                .prepareRecording(this, options)
                .start(
                    ContextCompat.getMainExecutor(this)
                ) { event ->

                    when (event) {

                        is VideoRecordEvent.Start -> {

                            if (state != "stopping") {

                                state = "recording"

                                getSystemService(
                                    NotificationManager::class.java
                                ).notify(
                                    1001,
                                    createNotification()
                                )
                            }
                        }

                        is VideoRecordEvent.Finalize -> {

                            recording = null

                            if (!event.hasError()) {

                                showMessage(
                                    "갤러리에 영상 저장 완료"
                                )

                            } else {

                                showMessage(
                                    "녹화 종료 오류: ${event.error}"
                                )
                            }

                            finishRecording()
                        }
                    }
                }

        } catch (e: Exception) {

            showMessage(
                "녹화 오류: ${e.message}"
            )

            finishRecording()
        }
    }

    private fun stopRecording() {

        if (state == "stopping") return

        val current = recording

        if (current != null) {

            state = "stopping"
            current.stop()

        } else {

            finishRecording()
        }
    }

    private fun finishRecording() {

        recording = null
        state = "idle"

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotification(): Notification {

        val channelId = "video_recording"

        val manager = getSystemService(
            NotificationManager::class.java
        )

        val channel = NotificationChannel(
            channelId,
            "동영상 촬영",
            NotificationManager.IMPORTANCE_LOW
        )

        manager.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CameraService::class.java)
                .setAction("STOP_RECORDING"),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, channelId)
            .setSmallIcon(
                android.R.drawable.ic_menu_camera
            )
            .setContentTitle("Video Studio")
            .setContentText(
                if (state == "recording")
                    "동영상 녹화 중"
                else
                    "녹화 준비 중"
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                "녹화 종료",
                stopIntent
            )
            .build()
    }

    private fun showMessage(message: String) {

        Toast.makeText(
            this,
            message,
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {

        stopRecording()

        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {

        destroyed = true

        recording?.close()
        recording = null

        cameraProvider?.unbindAll()

        super.onDestroy()
    }
}
