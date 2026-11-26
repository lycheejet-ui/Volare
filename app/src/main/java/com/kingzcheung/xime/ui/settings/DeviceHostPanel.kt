package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.clipboard.sync.DeviceHost
import com.kingzcheung.xime.clipboard.sync.HostedDevice

@Composable
fun DeviceHostPanel() {
    val enabled by DeviceHost.enabled.collectAsState()
    val devices by DeviceHost.devices.collectAsState()
    val offer by DeviceHost.offer.collectAsState()
    val status by DeviceHost.status.collectAsState()
    DisposableEffect(Unit) { onDispose { DeviceHost.closeOffer() } }
    DeviceHostPanelContent(enabled, devices, offer, status, DeviceHost.deviceName(),
        onEnabled = DeviceHost::setEnabled, onShowCode = { DeviceHost.openOffer() },
        onCloseCode = DeviceHost::closeOffer, onRemove = DeviceHost::remove)
}

@Composable
internal fun DeviceHostPanelContent(
    enabled: Boolean,
    devices: List<HostedDevice>,
    offer: String?,
    status: String,
    @Suppress("UNUSED_PARAMETER") name: String,
    @Suppress("UNUSED_PARAMETER") onEnabled: (Boolean) -> Unit,
    @Suppress("UNUSED_PARAMETER") onShowCode: () -> Unit,
    onCloseCode: () -> Unit,
    onRemove: (HostedDevice) -> Unit,
) {
    if (offer != null) {
        LaunchedEffect(offer) { onCloseCode() }
    }
    if (!enabled && devices.isEmpty()) return
    SettingsSection(title = "多设备剪贴板（局域网）", content = {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
            devices.forEach { device ->
                Row(Modifier.fillMaxWidth()) {
                    Text(device.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { onRemove(device) }) { Text("移除") }
                }
            }
        }
    })
}
