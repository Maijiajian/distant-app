package com.ourspace.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.ourspace.app.core.Dates
import com.ourspace.app.ui.theme.LocalCute
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

fun generateQrBitmap(text: String, size: Int = 640): ImageBitmap? {
    return try {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) 0xFF3A2B44.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        bmp.asImageBitmap()
    } catch (e: Exception) {
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CuteDatePickerDialog(
    initial: String?,
    title: String = "选择日期",
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalCute.current
    val initialMillis = remember(initial) {
        (Dates.parse(initial ?: "") ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val ms = state.selectedDateMillis
                if (ms != null) {
                    onPick(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().format(Dates.ISO))
                }
                onDismiss()
            }) { Text("确定", color = c.primaryDeep) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = c.sub) } }
    ) {
        DatePicker(
            state = state,
            title = { Column { Text(title, Modifier.padding(16.dp), color = c.text) } },
            showModeToggle = false
        )
    }
}
