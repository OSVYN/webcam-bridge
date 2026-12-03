package com.wicam.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.wicam.app.codec.StreamQuality
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest

/**
 * Owns the CameraX binding. Binds a [Preview] (for the on-screen surface) and an
 * [ImageAnalysis] (YUV_420_888 frames for the encoder) to a [LifecycleOwner].
 * Because the owner is the streaming service (not the Activity), capture keeps
 * running when the UI is backgrounded.
 *
 * Exposes camera controls: tap-to-focus, manual focus (where supported),
 * exposure compensation, and torch.
 */
class CameraController(private val appContext: Context) {

    private val tag = "CameraController"
    private val analysisExecutor: Executor = Executors.newSingleThreadExecutor()

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageAnalysis: ImageAnalysis? = null

    private var currentConfig = CameraConfig()
    private var boundLifecycleOwner: LifecycleOwner? = null
    private var previewSurfaceProvider: Preview.SurfaceProvider? = null

    /** Invoked on the analysis thread for each frame. Caller must NOT close the proxy. */
    var onFrame: ((androidx.camera.core.ImageProxy) -> Unit)? = null

    /** Camera capability snapshot for the UI (torch, exposure range). */
    data class Capabilities(
        val hasFlashUnit: Boolean = false,
        val exposureMin: Int = 0,
        val exposureMax: Int = 0,
        val exposureStep: Double = 0.0,
        val supportsManualFocus: Boolean = false,
        val minFocusDistance: Float = 0f,
    )

    @Volatile var capabilities = Capabilities()
        private set

    fun getProvider(onReady: (ProcessCameraProvider) -> Unit) {
        val future = ProcessCameraProvider.getInstance(appContext)
        future.addListener({
            try {
                cameraProvider = future.get()
                onReady(cameraProvider!!)
            } catch (e: Exception) {
                Log.e(tag, "failed to get camera provider", e)
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    /** Binds use cases. MUST be called on the main thread. */
    @OptIn(ExperimentalCamera2Interop::class)
    @SuppressLint("RestrictedApi")
    fun bind(lifecycleOwner: LifecycleOwner, config: CameraConfig) {
        val provider = cameraProvider ?: run {
            Log.w(tag, "provider not ready")
            return
        }
        provider.unbindAll()
        currentConfig = config
        boundLifecycleOwner = lifecycleOwner

        val quality = config.quality
        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(quality.width, quality.height),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        val previewBuilder = Preview.Builder().setResolutionSelector(resolutionSelector)
        val analysisBuilder = ImageAnalysis.Builder()
            .setResolutionSelector(resolutionSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)

        // Request a fixed camera frame-rate range (needed for 60 fps modes).
        Camera2Interop.Extender(analysisBuilder)
            .setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                Range(quality.fps, quality.fps)
            )

        val previewUseCase = previewBuilder.build().also { p ->
            previewSurfaceProvider?.let { p.setSurfaceProvider(it) }
        }
        val analysisUseCase = analysisBuilder.build().also { ia ->
            ia.setAnalyzer(analysisExecutor) { proxy ->
                try {
                    onFrame?.invoke(proxy)
                } catch (e: Exception) {
                    Log.w(tag, "frame handler error", e)
                } finally {
                    proxy.close()
                }
            }
        }

        preview = previewUseCase
        imageAnalysis = analysisUseCase

        try {
            camera = provider.bindToLifecycle(
                lifecycleOwner,
                config.cameraSelector,
                previewUseCase,
                analysisUseCase,
            )
            refreshCapabilities()
            Log.i(tag, "camera bound: front=${config.useFrontCamera} ${quality.label}")
        } catch (e: Exception) {
            Log.e(tag, "bindToLifecycle failed", e)
        }
    }

    fun setPreviewSurfaceProvider(provider: Preview.SurfaceProvider?) {
        previewSurfaceProvider = provider
        preview?.setSurfaceProvider(provider)
    }

    fun unbind() {
        cameraProvider?.unbindAll()
        camera = null
        preview = null
        imageAnalysis = null
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun refreshCapabilities() {
        val cam = camera ?: return
        val info = cam.cameraInfo
        val exposureState = info.exposureState
        val c2 = Camera2CameraInfo.from(info)
        val minFocus = c2.getCameraCharacteristic(
            CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE
        ) ?: 0f
        capabilities = Capabilities(
            hasFlashUnit = info.hasFlashUnit(),
            exposureMin = exposureState.exposureCompensationRange.lower,
            exposureMax = exposureState.exposureCompensationRange.upper,
            exposureStep = if (exposureState.exposureCompensationStep.denominator != 0)
                exposureState.exposureCompensationStep.doubleValue() else 0.0,
            supportsManualFocus = minFocus > 0f,
            minFocusDistance = minFocus,
        )
    }

    // ---- Camera controls -------------------------------------------------

    fun setTorch(enabled: Boolean) {
        camera?.cameraControl?.enableTorch(enabled)
    }

    fun setExposureIndex(index: Int) {
        camera?.cameraControl?.setExposureCompensationIndex(index)
    }

    /** Tap-to-focus at normalised coordinates (0..1) in the preview. */
    fun focusAt(normalizedX: Float, normalizedY: Float) {
        val control: CameraControl = camera?.cameraControl ?: return
        val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
        val point = factory.createPoint(normalizedX, normalizedY)
        val action = androidx.camera.core.FocusMeteringAction.Builder(point).build()
        control.startFocusAndMetering(action)
    }

    /**
     * Sets a manual focus distance (diopters, 0 = infinity .. minFocusDistance =
     * closest). Only effective where [Capabilities.supportsManualFocus] is true.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun setManualFocus(diopters: Float) {
        val cam = camera ?: return
        val c2 = Camera2CameraControl.from(cam.cameraControl)
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
            .build()
        c2.setCaptureRequestOptions(options)
    }

    /** Restores continuous autofocus. */
    @OptIn(ExperimentalCamera2Interop::class)
    fun setAutoFocus() {
        val cam = camera ?: return
        val c2 = Camera2CameraControl.from(cam.cameraControl)
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            )
            .build()
        c2.setCaptureRequestOptions(options)
    }

    fun currentConfig(): CameraConfig = currentConfig
}
