package com.kingzcheung.xime.ui.settings

import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable

@Composable
internal fun WindowsPairingScanner(
    onDismiss: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onCode: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        title = { Text("扫码配对已移除") },
        text = { Text("Volare 精简版已移除相机与二维码扫描模块，以保持输入法轻量与零相机权限。") }
    )
}
