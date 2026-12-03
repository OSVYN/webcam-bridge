package com.wicam.app.camera

import androidx.camera.core.CameraSelector
import com.wicam.app.codec.StreamQuality

/** Current camera selection + quality. Immutable; a new instance is produced on change. */
data class CameraConfig(
    val useFrontCamera: Boolean = false,
    val quality: StreamQuality = StreamQuality.DEFAULT,
) {
    val cameraSelector: CameraSelector
        get() = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA
}
