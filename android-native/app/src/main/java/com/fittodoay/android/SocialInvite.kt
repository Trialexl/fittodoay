package com.fittodoay.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

private const val prefix = BuildConfig.SERVER_URL + "/social?invite="
internal fun inviteUrl(id: Int): String {
    require(id > 0)
    return prefix + id
}

internal fun invitedAccount(uri: String?): Int? = uri?.removePrefix(prefix)?.toIntOrNull()
    ?.takeIf { it > 0 && uri == inviteUrl(it) }

internal fun inviteQr(id: Int) = QRCodeWriter().encode(inviteUrl(id), BarcodeFormat.QR_CODE,
    0, 0, mapOf(EncodeHintType.MARGIN to 0))

@Composable internal fun InviteButton(id: Int) {
    var open by remember(id) { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = id > 0) {
        Icon(Icons.Outlined.Add, null)
        Text("Пригласить")
    }
    if (!open) return
    val context = LocalContext.current
    val url = inviteUrl(id)
    val qr = remember(id) { inviteQr(id) }
    AlertDialog(containerColor = popupSurfaceColor(), onDismissRequest = { open = false },
        title = { Text("Пригласить друга") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ссылка открывает ваш профиль после входа. Она не даёт доступ к тренировкам.")
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    drawRect(Color.White)
                    val cell = (size.width / (qr.width + 8)).toInt().toFloat()
                    val margin = ((size.width - cell * qr.width) / 2).toInt().toFloat()
                    for (x in 0 until qr.width) for (y in 0 until qr.height) if (qr[x, y])
                        drawRect(Color.Black, Offset(margin + x * cell, margin + y * cell), Size(cell, cell))
                }
                Text(url, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = {
            Button(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                context.startActivity(Intent.createChooser(send, "Пригласить друга"))
            }) { Text("Поделиться") }
        }, dismissButton = {
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("FitTODOay", url))
                open = false
            }) { Text("Копировать") }
        })
}
