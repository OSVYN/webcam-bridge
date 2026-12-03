package com.wicam.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wicam.app.util.QrCodeGenerator
import com.wicam.app.ui.theme.WiCamTextSecondary

/** Pairing panel: QR code + PIN, enable toggle, and regenerate. */
@Composable
fun PairingCard(
    enabled: Boolean,
    pin: String,
    qrPayload: String,
    onToggle: (Boolean) -> Unit,
    onRegenerate: () -> Unit,
) {
    WiCamCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Pairing", style = MaterialTheme.typography.titleMedium)
            Switch(checked = enabled, onCheckedChange = onToggle)
        }
        if (enabled) {
            Spacer(Modifier.height(12.dp))
            val bitmap = remember(qrPayload) {
                if (qrPayload.isNotEmpty()) QrCodeGenerator.generate(qrPayload, 480) else null
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Pairing QR code",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth(0.6f)
                        .aspectRatio(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("PIN", color = WiCamTextSecondary, style = MaterialTheme.typography.labelSmall)
                    Text(
                        pin,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                    )
                }
                IconButton(onClick = onRegenerate) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Regenerate pairing", modifier = Modifier.size(24.dp))
                }
            }
            Text(
                "Scan the QR in the WiCam desktop app, or enter the PIN manually.",
                color = WiCamTextSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
