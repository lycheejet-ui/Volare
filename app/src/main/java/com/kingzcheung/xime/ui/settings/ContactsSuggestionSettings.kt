package com.kingzcheung.xime.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.PersonOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kingzcheung.xime.contacts.ContactSuggestions
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.i18n.Text

@Composable
internal fun ContactsSuggestionSettings() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isContactsSuggestionEnabled(context)) }
    var hasPermission by remember { mutableStateOf(ContactSuggestions.hasPermission(context)) }
    var pickedNames by remember { mutableStateOf(ContactSuggestions.pickedContactNames(context)) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        denied = !granted
        if (granted) {
            SettingsPreferences.setContactsSuggestionEnabled(context, true)
            enabled = true
            ContactSuggestions.sync(context)
            statusMessage = null
        } else if (pickedNames.isEmpty()) {
            SettingsPreferences.setContactsSuggestionEnabled(context, false)
            enabled = false
        }
    }

    val pickContactLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) {
            val imported = ContactSuggestions.importPickedContact(context, uri)
            pickedNames = ContactSuggestions.pickedContactNames(context)
            if (imported != null) {
                enabled = SettingsPreferences.isContactsSuggestionEnabled(context)
                denied = false
                statusMessage = "已导入：$imported"
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = ContactSuggestions.hasPermission(context)
        pickedNames = ContactSuggestions.pickedContactNames(context)
        enabled = SettingsPreferences.isContactsSuggestionEnabled(context)
        if (enabled && hasPermission) denied = false
    }

    SettingsSection(title = "通讯录人名建议") {
        Column {
            SettingsToggleItem(
                icon = Icons.TwoTone.PersonOutline,
                title = "输入时建议通讯录人名",
                subtitle = "仅读取联系人姓名与拼音注音，不读取电话号码；仅缓存在本机内存、不上传",
                checked = enabled && (hasPermission || pickedNames.isNotEmpty()),
                onCheckedChange = { checked ->
                    statusMessage = null
                    if (!checked) {
                        SettingsPreferences.setContactsSuggestionEnabled(context, false)
                        enabled = false
                        denied = false
                        ContactSuggestions.clear()
                    } else if (ContactSuggestions.hasPermission(context) || pickedNames.isNotEmpty()) {
                        hasPermission = ContactSuggestions.hasPermission(context)
                        SettingsPreferences.setContactsSuggestionEnabled(context, true)
                        enabled = true
                        denied = false
                        ContactSuggestions.sync(context)
                    } else {
                        denied = false
                        permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    }
                },
            )

            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (denied) {
                    Text(
                        text = "未获得通讯录权限，无法自动读取联系人列表。你可以在系统设置开启权限，或下方手动导入单个联系人。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                OutlinedButton(
                    onClick = { pickContactLauncher.launch(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("手动导入单个联系人（无需通讯录权限）")
                }
                if (pickedNames.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            ContactSuggestions.clearPickedContacts(context)
                            pickedNames = emptyList()
                            statusMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("清空手动导入的联系人（${pickedNames.size} 人）")
                    }
                }
                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
