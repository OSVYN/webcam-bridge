package com.wicam.app.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.wicam.app.MainActivity
import com.wicam.app.R
import com.wicam.app.camera.CameraConfig
import com.wicam.app.camera.CameraController
import com.wicam.app.codec.StreamQuality
import com.wicam.app.net.NetworkUtils
import com.wicam.app.net.NsdAdvertiser
import com.wicam.app.security.PairingManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the camera + streaming pipeline so capture keeps
 * running when the UI is backgrounded. It is both *started* (foreground, for
 * resilience) and *bound* (so the UI can observe state and send commands).
 *
 * It is a [LifecycleService], which lets CameraX bind to the service's own
 * lifecycle rather than the Activity's.
 */
class StreamingService : LifecycleService() {

    private val tag = "StreamingService"
    private val binder = LocalBinder()

    private lateinit var cameraController: CameraController
    private val streamManager = StreamManager()
    private lateinit var nsdAdvertiser: NsdAdvertiser
    private val pairing = PairingManager()
    private var controlServer: com.wicam.app.net.ControlServer? = null

    private val _state = MutableStateFlow(WiCamState())
    val state: StateFlow<WiCamState> = _state.asStateFlow()

    @Volatile private var providerReady = false
    @Volatile private var cameraRequested = false

    inner class LocalBinder : Binder() {
        val service: StreamingService get() = this@StreamingService
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        cameraController = CameraController(applicationContext)
        nsdAdvertiser = NsdAdvertiser(applicationContext)

        streamManager.onClientCountChanged = { count ->
            lifecycleScope.launch { _state.value = _state.value.copy(clientCount = count) }
        }

        cameraController.onFrame = { proxy -> streamManager.onCameraFrame(proxy) }

        _state.value = _state.value.copy(
            serviceReady = false,
            ipAddress = NetworkUtils.getLocalIpv4(),
            pin = pairing.pin,
            token = pairing.token,
            pairingEnabled = pairing.enabled,
        )

        cameraController.getProvider {
            providerReady = true
            _state.value = _state.value.copy(serviceReady = true)
            // Bind the camera only once the UI has confirmed CAMERA permission.
            if (cameraRequested) bindCameraNow()
        }

        startStatsLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // We only ever call startForegroundService() from startStreaming(), i.e.
        // after CAMERA permission is granted, so a camera-typed FGS is safe here.
        startForegroundSafely()
        return START_NOT_STICKY
    }

    // ---- Commands from the UI -------------------------------------------

    /** Called by the UI once the CAMERA permission has been granted. */
    fun enableCamera() {
        cameraRequested = true
        if (providerReady) bindCameraNow()
    }

    private fun bindCameraNow() {
        cameraController.bind(
            this,
            CameraConfig(useFrontCamera = _state.value.useFrontCamera, quality = _state.value.quality)
        )
        _state.value = _state.value.copy(capabilities = cameraController.capabilities)
    }

    fun setPreviewSurfaceProvider(provider: Preview.SurfaceProvider?) {
        cameraController.setPreviewSurfaceProvider(provider)
    }

    fun startStreaming() {
        val ip = NetworkUtils.getLocalIpv4()
        if (ip == null) {
            Log.w(tag, "no Wi-Fi address; cannot start streaming")
            return
        }
        // Promote to a started foreground service now that CAMERA is granted.
        androidx.core.content.ContextCompat.startForegroundService(
            this, Intent(this, StreamingService::class.java)
        )
        streamManager.start(ip, _state.value.quality, pairing.activeCredentials())

        // Start the quality/bitrate control channel for the desktop app.
        controlServer?.stop()
        controlServer = com.wicam.app.net.ControlServer(
            onQuality = { q -> lifecycleScope.launch { setQuality(q) } },
            onBitrateKbps = { kbps -> streamManager.setBitrate(kbps * 1000) },
        ).also {
            try { it.start() } catch (e: Exception) { Log.w(tag, "control server failed", e) }
        }

        nsdAdvertiser.register(
            serviceName = "WiCam-${Build.MODEL}".replace(' ', '-'),
            port = com.wicam.app.stream.rtsp.RtspServer.DEFAULT_PORT,
            token = pairing.activeToken(),
            deviceName = Build.MODEL,
        )
        _state.value = _state.value.copy(streaming = true, ipAddress = ip)
        updateNotification(streaming = true)
    }

    fun stopStreaming() {
        streamManager.stop()
        controlServer?.stop()
        controlServer = null
        nsdAdvertiser.unregister()
        _state.value = _state.value.copy(streaming = false, clientCount = 0, measuredFps = 0, bitrateKbps = 0)
        // Leave the foreground state; keep the service alive (bound) for preview.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    fun switchCamera() {
        val newFront = !_state.value.useFrontCamera
        val cfg = CameraConfig(useFrontCamera = newFront, quality = _state.value.quality)
        cameraController.bind(this, cfg)
        // Encoder must restart at new size if streaming.
        if (streamManager.streaming) streamManager.applyQuality(_state.value.quality)
        _state.value = _state.value.copy(
            useFrontCamera = newFront,
            capabilities = cameraController.capabilities,
            torchOn = false,
        )
    }

    fun setQuality(quality: StreamQuality) {
        val cfg = CameraConfig(useFrontCamera = _state.value.useFrontCamera, quality = quality)
        cameraController.bind(this, cfg)
        streamManager.applyQuality(quality)
        _state.value = _state.value.copy(quality = quality, capabilities = cameraController.capabilities)
    }

    fun setTorch(on: Boolean) {
        cameraController.setTorch(on)
        _state.value = _state.value.copy(torchOn = on)
    }

    fun setExposureIndex(index: Int) {
        cameraController.setExposureIndex(index)
        _state.value = _state.value.copy(exposureIndex = index)
    }

    fun focusAt(x: Float, y: Float) {
        cameraController.focusAt(x, y)
        cameraController.setAutoFocus()
        _state.value = _state.value.copy(autoFocus = true)
    }

    fun setManualFocus(diopters: Float) {
        cameraController.setManualFocus(diopters)
        _state.value = _state.value.copy(autoFocus = false, manualFocusDiopters = diopters)
    }

    fun setAutoFocus() {
        cameraController.setAutoFocus()
        _state.value = _state.value.copy(autoFocus = true)
    }

    fun setPairingEnabled(enabled: Boolean) {
        pairing.setEnabled(enabled)
        if (streamManager.streaming) {
            // Re-apply token to the running server.
            streamManager.stop()
            startStreaming()
        }
        _state.value = _state.value.copy(pairingEnabled = enabled)
    }

    fun regeneratePairing() {
        pairing.regenerate()
        _state.value = _state.value.copy(pin = pairing.pin, token = pairing.token)
        if (streamManager.streaming) { streamManager.stop(); startStreaming() }
    }

    fun qrPayload(): String {
        val ip = _state.value.ipAddress ?: "0.0.0.0"
        return pairing.buildQrPayload(ip, 8554, Build.MODEL)
    }

    // ---- Stats ----------------------------------------------------------

    private fun startStatsLoop() {
        lifecycleScope.launch {
            var lastFrames = 0L
            var lastBytes = 0L
            var lastTime = System.nanoTime()
            while (true) {
                delay(1000)
                val frames = streamManager.totalEncodedFrames.get()
                val bytes = streamManager.totalEncodedBytes.get()
                val now = System.nanoTime()
                val seconds = (now - lastTime) / 1_000_000_000.0
                if (seconds > 0 && streamManager.streaming) {
                    val fps = ((frames - lastFrames) / seconds).toInt()
                    val kbps = (((bytes - lastBytes) * 8) / 1000.0 / seconds).toInt()
                    _state.value = _state.value.copy(measuredFps = fps, bitrateKbps = kbps)
                }
                lastFrames = frames
                lastBytes = bytes
                lastTime = now
            }
        }
    }

    // ---- Foreground notification ---------------------------------------

    private fun startForegroundSafely() {
        val notification = buildNotification(_state.value.streaming)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(streaming: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(streaming))
    }

    private fun buildNotification(streaming: Boolean): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("WiCam")
            .setContentText(if (streaming) "Streaming to your PC" else "Ready")
            .setSmallIcon(R.drawable.ic_wicam_notification)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "WiCam Streaming", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "WiCam webcam streaming status" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        streamManager.stop()
        controlServer?.stop()
        nsdAdvertiser.unregister()
        cameraController.unbind()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "wicam_stream"
        private const val NOTIFICATION_ID = 42
    }
}
