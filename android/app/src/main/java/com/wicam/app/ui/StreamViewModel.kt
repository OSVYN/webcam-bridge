package com.wicam.app.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.camera.core.Preview
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wicam.app.codec.StreamQuality
import com.wicam.app.stream.StreamingService
import com.wicam.app.stream.WiCamState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * Binds to [StreamingService] and exposes its state + commands to Compose.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamViewModel(application: Application) : AndroidViewModel(application) {

    private val serviceFlow = MutableStateFlow<StreamingService?>(null)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            serviceFlow.value = (binder as? StreamingService.LocalBinder)?.service
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceFlow.value = null
        }
    }

    val uiState: StateFlow<WiCamState> =
        serviceFlow
            .flatMapLatest { svc -> svc?.state ?: MutableStateFlow(WiCamState()) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, WiCamState())

    init {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, StreamingService::class.java)
        // Bind only. The service promotes itself to a foreground service when
        // streaming starts (by then CAMERA permission is granted, which a
        // camera-typed foreground service requires on Android 14+).
        ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private val service: StreamingService? get() = serviceFlow.value

    /** Call once the CAMERA permission is granted so the service binds the camera. */
    fun enableCamera() = service?.enableCamera()

    fun setPreviewSurfaceProvider(provider: Preview.SurfaceProvider?) =
        service?.setPreviewSurfaceProvider(provider)

    fun toggleStreaming() {
        val svc = service ?: return
        if (svc.state.value.streaming) svc.stopStreaming() else svc.startStreaming()
    }

    fun switchCamera() = service?.switchCamera()
    fun setQuality(q: StreamQuality) = service?.setQuality(q)
    fun setTorch(on: Boolean) = service?.setTorch(on)
    fun setExposureIndex(i: Int) = service?.setExposureIndex(i)
    fun focusAt(x: Float, y: Float) = service?.focusAt(x, y)
    fun setManualFocus(d: Float) = service?.setManualFocus(d)
    fun setAutoFocus() = service?.setAutoFocus()
    fun setPairingEnabled(e: Boolean) = service?.setPairingEnabled(e)
    fun regeneratePairing() = service?.regeneratePairing()
    fun qrPayload(): String = service?.qrPayload() ?: ""

    override fun onCleared() {
        super.onCleared()
        try { getApplication<Application>().unbindService(connection) } catch (_: Exception) {}
    }
}
