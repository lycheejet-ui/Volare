package com.kingzcheung.xime.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.AppSettingsAlt
import androidx.compose.material.icons.twotone.ToggleOn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kingzcheung.xime.R
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.delay

/**
 * 启动 Volare 时如果它不是系统默认输入法，先显示这一页，只处理「启用输入法」和「选择输入法」两件事；
 * 成为系统默认输入法后自动进入设置首页，之后不再显示任何引导。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefaultImeGuideScreen(onCompleted: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var imeEnabled by remember { mutableStateOf(isCyimeEnabled(context)) }
    var imeSelected by remember { mutableStateOf(isCyimeSelected(context)) }
    var completionReported by remember { mutableStateOf(false) }

    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // 系统输入法选择框关闭不一定触发 resume，停留在本页时定时刷新。
            while (true) {
                imeEnabled = isCyimeEnabled(context)
                imeSelected = isCyimeSelected(context)
                if (imeSelected) {
                    if (!completionReported) {
                        completionReported = true
                        onCompleted()
                    }
                    break
                }
                delay(500)
            }
        }
    }
    if (imeSelected) return

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("Volare", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFF4F2EC)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = "Volare",
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "启用 Volare",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "请在系统输入法列表中启用 Volare，并将 Volare 设为当前输入法。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            CompositionLocalProvider(LocalSettingsSearchAnchors provides false) {
                SettingsSection(title = stringResource(R.string.section_setup), searchKey = "配置选择", content = {
                    SettingsItem(
                        icon = Icons.TwoTone.AppSettingsAlt,
                        title = stringResource(R.string.item_enable_ime_title), searchKey = "启用输入法",
                        subtitle = stringResource(R.string.item_enable_ime_summary),
                        status = if (imeEnabled) stringResource(R.string.status_set) else stringResource(R.string.status_not_set),
                        statusTone = if (imeEnabled) SettingsStatusTone.OK else SettingsStatusTone.WARNING,
                        onClick = { openImeSettings(context) }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 56.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                    SettingsItem(
                        icon = Icons.TwoTone.ToggleOn,
                        title = stringResource(R.string.item_select_ime_title), searchKey = "选择输入法",
                        subtitle = stringResource(R.string.item_select_ime_summary),
                        status = if (imeSelected) stringResource(R.string.status_set) else stringResource(R.string.status_not_set),
                        statusTone = if (imeSelected) SettingsStatusTone.OK else SettingsStatusTone.WARNING,
                        onClick = { showImePicker(context) }
                    )
                })
            }
        }
    }
}

/** 打开系统输入法设置；个别系统没有这个页面时退回设置首页。 */
private fun openImeSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    } catch (e: ActivityNotFoundException) {
        Log.w("DefaultImeGuide", "No input method settings page", e)
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

/** 弹出系统输入法选择器；取不到 InputMethodManager 时退回系统输入法设置。 */
private fun showImePicker(context: Context) {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    if (imm != null) imm.showInputMethodPicker() else openImeSettings(context)
}
