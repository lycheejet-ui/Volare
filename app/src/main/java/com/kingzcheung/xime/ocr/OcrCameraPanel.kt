package com.kingzcheung.xime.ocr

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal object OcrTableMode {
    val format = kotlinx.coroutines.flow.MutableStateFlow<OcrTableLayout.Format?>(null)
}

@Composable
internal fun OcrCameraPanel(
    @Suppress("UNUSED_PARAMETER") active: Boolean,
    @Suppress("UNUSED_PARAMETER") background: Color,
    textColor: Color,
    accent: Color,
    onClose: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onConfirmed: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Volare 已精简移除拍照识别（OCR）功能", color = textColor)
            TextButton(onClick = onClose) {
                Text("关闭", color = accent)
            }
        }
    }
}
