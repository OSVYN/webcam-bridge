package com.wicam.app.ui

import android.Manifest
import android.os.Build
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.wicam.app.codec.StreamQuality
import com.wicam.app.ui.components.InfoRow
import com.wicam.app.ui.components.PairingCard
import com.wicam.app.ui.components.WiCamCard
import com.wicam.app.ui.components.WiCamFilterChip
import com.wicam.app.ui.theme.WiCamBlack
import com.wicam.app.ui.theme.WiCamGreen
import com.wicam.app.ui.theme.WiCamRed
import com.wicam.app.ui.theme.WiCamTextSecondary

@OptIn(ExperimentalPermissionsApi::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(viewModel: StreamViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    val permissions = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    val permissionState = rememberMultiplePermissionsState(permissions)
    val cameraGranted = permissionState.permissions
        .firstOrNull { it.permission == Manifest.permission.CAMERA }
        ?.status?.isGranted == true

    if (!cameraGranted) {
        PermissionRequest { permissionState.launchMultiplePermissionRequest() }
        return
    }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    // Once the service is ready AND camera permission is granted (we only reach
    // here when granted), enable the camera and attach the preview surface.
    androidx.compose.runtime.LaunchedEffect(state.serviceReady) {
        if (state.serviceReady) {
            viewModel.enableCamera()
            viewModel.setPreviewSurfaceProvider(previewView.surfaceProvider)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(WiCamBlack)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("WiCam", style = MaterialTheme.typography.headlineSmall)

        // --- Camera preview with status overlays ---
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black)
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            viewModel.focusAt(offset.x / size.width, offset.y / size.height)
                        }
                    },
            )
            StatusOverlay(
                streaming = state.streaming,
                clientCount = state.clientCount,
                resolutionLabel = "${state.quality.width}×${state.quality.height}",
                fps = if (state.streaming) state.measuredFps else state.quality.fps,
            )
        }

        // --- Start / Stop + camera switch + torch ---
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = { viewModel.toggleStreaming() },
                modifier = Modifier.weight(1f).height(54.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.streaming) WiCamRed else MaterialTheme.colorScheme.primary
                ),
                enabled = state.serviceReady && state.ipAddress != null,
            ) {
                Icon(
                    if (state.streaming) Icons.Filled.Stop else Icons.Filled.Videocam,
                    contentDescription = null,
                )
                Spacer(Modifier.size(8.dp))
                Text(if (state.streaming) "Stop streaming" else "Start streaming")
            }

            CircleIconButton(
                icon = Icons.Filled.Cameraswitch,
                description = "Switch camera",
                onClick = { viewModel.switchCamera() },
            )
            if (state.capabilities.hasFlashUnit) {
                CircleIconButton(
                    icon = if (state.torchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                    description = "Toggle torch",
                    active = state.torchOn,
                    onClick = { viewModel.setTorch(!state.torchOn) },
                )
            }
        }

        // --- Connection info ---
        WiCamCard {
            Text("Connection", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            InfoRow("Wi-Fi IP", state.ipAddress ?: "Not connected", valueMonospace = true)
            InfoRow("Port", state.port.toString(), valueMonospace = true)
            InfoRow(
                "Status",
                if (state.streaming) "Streaming" else "Idle",
            )
            InfoRow(
                "PC clients",
                state.clientCount.toString(),
            )
            if (state.streaming) {
                InfoRow("Measured FPS", state.measuredFps.toString(), valueMonospace = true)
                InfoRow("Bitrate", "${state.bitrateKbps} kbps", valueMonospace = true)
            }
            Spacer(Modifier.height(8.dp))
            Text("Stream URL (for OBS / VLC / FFmpeg)", color = WiCamTextSecondary, style = MaterialTheme.typography.labelSmall)
            Text(
                state.rtspUrl ?: "—",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // --- Quality selector ---
        WiCamCard {
            Text("Quality", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StreamQuality.values().forEach { q ->
                    WiCamFilterChip(
                        selected = state.quality == q,
                        label = q.label,
                        onClick = { viewModel.setQuality(q) },
                    )
                }
            }
            if (state.quality.requiresHighFrameRate) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "60 fps depends on your phone's camera & encoder. If the preview stutters, pick a 30 fps mode.",
                    color = WiCamTextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        // --- Exposure ---
        if (state.capabilities.exposureMax > state.capabilities.exposureMin) {
            WiCamCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Exposure", style = MaterialTheme.typography.titleMedium)
                    Text("${state.exposureIndex}", fontFamily = FontFamily.Monospace)
                }
                Slider(
                    value = state.exposureIndex.toFloat(),
                    onValueChange = { viewModel.setExposureIndex(it.toInt()) },
                    valueRange = state.capabilities.exposureMin.toFloat()..state.capabilities.exposureMax.toFloat(),
                )
            }
        }

        // --- Manual focus (where supported) ---
        if (state.capabilities.supportsManualFocus) {
            WiCamCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Focus", style = MaterialTheme.typography.titleMedium)
                    WiCamFilterChip(
                        selected = state.autoFocus,
                        label = "Auto",
                        onClick = { viewModel.setAutoFocus() },
                    )
                }
                if (!state.autoFocus) {
                    Slider(
                        value = state.manualFocusDiopters,
                        onValueChange = { viewModel.setManualFocus(it) },
                        valueRange = 0f..state.capabilities.minFocusDistance,
                    )
                }
                Text(
                    "Tap the preview to focus, or disable Auto for manual.",
                    color = WiCamTextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        // --- Pairing ---
        PairingCard(
            enabled = state.pairingEnabled,
            pin = state.pin,
            qrPayload = if (state.pairingEnabled) viewModel.qrPayload() else "",
            onToggle = { viewModel.setPairingEnabled(it) },
            onRegenerate = { viewModel.regeneratePairing() },
        )

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun StatusOverlay(streaming: Boolean, clientCount: Int, resolutionLabel: String, fps: Int) {
    Box(Modifier.fillMaxSize().padding(12.dp)) {
        // LIVE / IDLE badge
        Row(
            Modifier
                .align(Alignment.TopStart)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xAA000000))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (streaming) WiCamRed else WiCamTextSecondary)
            )
            Spacer(Modifier.size(6.dp))
            Text(
                if (streaming) "LIVE" else "IDLE",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
            if (streaming && clientCount > 0) {
                Spacer(Modifier.size(6.dp))
                Text("· $clientCount", style = MaterialTheme.typography.labelSmall, color = WiCamGreen)
            }
        }
        // Resolution + fps
        Text(
            "$resolutionLabel · ${fps}fps",
            modifier = Modifier
                .align(Alignment.TopEnd)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xAA000000))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun CircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = Color.White)
    }
}

@Composable
private fun PermissionRequest(onRequest: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(WiCamBlack).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("WiCam", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "WiCam needs camera access to stream video to your PC.",
            color = WiCamTextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRequest, shape = RoundedCornerShape(14.dp)) {
            Text("Grant camera permission")
        }
    }
}
