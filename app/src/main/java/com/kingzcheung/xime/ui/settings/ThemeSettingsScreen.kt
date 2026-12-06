package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.ui.i18n.Text
import com.kingzcheung.xime.ui.theme.KeyboardColorScheme
import com.kingzcheung.xime.viewmodel.ThemeSettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeSettingsContent(
    onBack: () -> Unit,
    onThemeChanged: () -> Unit = {},
) {
    val viewModel: ThemeSettingsViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var previewTheme by remember { mutableStateOf<KeyboardColorScheme?>(null) }
    val schemes = uiState.colorThemes

    KeyboardSettingsScaffold("主题与外观", onBack, preview = previewTheme == null) { modifier ->
        val listState = rememberSettingsSearchListState()
        LazyColumn(
            state = listState,
            modifier = modifier.settingsGutterScroll(listState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = keyboardPreviewContentPadding(),
        ) {
            item {
                Text(
                    text = "显示模式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            item {
                SettingsSection(title = "深浅色模式", content = {
                    Column(
                        modifier = Modifier.settingsSearchAnchor("深浅色模式").padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val modes = listOf(
                            1 to "跟随系统",
                            2 to "始终浅色",
                            3 to "始终深色",
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            modes.forEach { (mode, label) ->
                                val selected = uiState.darkMode == mode
                                IllustratedChoiceCard(
                                    title = label,
                                    selected = selected,
                                    onClick = {
                                        viewModel.setDarkMode(mode)
                                        onThemeChanged()
                                    },
                                    modifier = Modifier.weight(1f),
                                    tag = "dark-mode:$mode",
                                ) {
                                    Text(
                                        text = when (mode) {
                                            1 -> "自动"
                                            2 -> "浅色"
                                            else -> "深色"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                })
            }

            item {
                Text(
                    text = "键盘主题",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }

            item {
                Column(
                    modifier = Modifier.settingsSearchAnchor("键盘主题").fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    schemes.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            pair.forEach { theme ->
                                KeyboardThemeCard(
                                    theme = theme,
                                    isSelected = uiState.colorTheme == theme.id,
                                    onClick = { previewTheme = theme },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("theme-card:${theme.id}"),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }

    previewTheme?.let { theme ->
        ThemePreviewSheet(
            theme = theme,
            onApply = {
                viewModel.setColorTheme(theme.id)
                onThemeChanged()
                previewTheme = null
            },
            onDismiss = { previewTheme = null },
        )
    }
}
