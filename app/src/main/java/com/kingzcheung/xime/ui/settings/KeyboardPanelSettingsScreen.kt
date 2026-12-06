package com.kingzcheung.xime.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.keyboard.KeyboardPanelLaunch
import com.kingzcheung.xime.settings.KeyboardHeightProfiles
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.rememberInlineQuickActionEditing
import kotlin.math.roundToInt

internal fun keyboardPanelTitle(panel: KeyboardPanelLaunch.Panel) = when (panel) {
    KeyboardPanelLaunch.Panel.RESIZE -> "键盘高度"
    KeyboardPanelLaunch.Panel.ARRANGE -> "工具栏与菜单排列"
}

@Composable
internal fun KeyboardPanelSettingsContent(panel: KeyboardPanelLaunch.Panel, onBack: () -> Unit) {
    if (panel == KeyboardPanelLaunch.Panel.RESIZE) {
        KeyboardHeightSettingsContent(onBack = onBack)
        return
    }
    KeyboardSettingsScaffold(keyboardPanelTitle(panel), onBack, preview = true, editPanel = panel) { modifier ->
        val context = LocalContext.current
        SettingsToggleItem(
            Icons.TwoTone.Edit, "在菜单里直接编辑",
            "在展开的菜单里直接调整按钮顺序和显示",
            checked = rememberInlineQuickActionEditing(),
            onCheckedChange = { SettingsPreferences.setInlineQuickActionEditing(context, it) },
        )
        Text(
            "点「编辑排列」后拖动按钮，点勾号保存。",
            modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KeyboardHeightSettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val bounds = remember(configuration.screenHeightDp, isLandscape) {
        KeyboardHeightProfiles.fixedBounds(context, isLandscape)
    }
    val defaultHeight = remember(configuration.screenHeightDp, isLandscape) {
        KeyboardHeightProfiles.defaultFixed(context, isLandscape)
    }
    var heightDp by remember(isLandscape) {
        mutableIntStateOf(KeyboardHeightProfiles.fixed(context, isLandscape))
    }
    KeyboardSettingsScaffold(
        title = "键盘高度",
        onBack = onBack,
        preview = true,
        editPanel = null,
    ) { modifier ->
        Column(
            modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isLandscape) "横屏键盘高度" else "竖屏键盘高度",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "${heightDp} dp",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Slider(
                value = heightDp.toFloat(),
                onValueChange = { raw ->
                    val next = raw.roundToInt().coerceIn(bounds)
                    if (next != heightDp) {
                        heightDp = next
                        SettingsPreferences.setKeyboardHeightDp(context, next, isLandscape)
                    }
                },
                valueRange = bounds.first.toFloat()..bounds.last.toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "调节范围：${bounds.first}–${bounds.last} dp（默认 ${defaultHeight} dp）。调节会实时应用到键盘高度。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = {
                    heightDp = defaultHeight
                    SettingsPreferences.setKeyboardHeightDp(context, defaultHeight, isLandscape)
                },
            ) {
                Text("恢复默认高度")
            }
        }
    }
}
