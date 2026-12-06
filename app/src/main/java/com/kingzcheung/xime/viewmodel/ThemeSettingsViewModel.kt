package com.kingzcheung.xime.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.BlankKeycapsTheme
import com.kingzcheung.xime.ui.theme.HhkbThemes
import com.kingzcheung.xime.ui.theme.KeyboardColorScheme
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.SoftBlueTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Volare 3.0 保留的 6 套平面主题。 */
internal val OFFERED_THEMES = setOf(
    SoftBlueTheme.ID,
    HhkbThemes.SNOW_ID,
    "sakura_pink",
    BlankKeycapsTheme.ID,
    HhkbThemes.CLASSIC_ID,
    "mint_green",
)

data class ThemeUiState(
    val darkMode: Int = 1,
    val colorTheme: String = SettingsPreferences.defaultKeyboardTheme,
    val colorThemes: List<KeyboardColorScheme> = KeyboardThemes.themes.filter { it.id in OFFERED_THEMES },
)

class ThemeSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _uiState = MutableStateFlow(
        ThemeUiState(
            darkMode = SettingsPreferences.getDarkMode(context),
            colorTheme = SettingsPreferences.getKeyboardTheme(context),
        )
    )
    val uiState: StateFlow<ThemeUiState> = _uiState.asStateFlow()

    fun setDarkMode(mode: Int) {
        SettingsPreferences.setDarkMode(context, mode)
        _uiState.update { it.copy(darkMode = mode) }
    }

    fun refreshThemes() {
        _uiState.update {
            it.copy(
                colorTheme = SettingsPreferences.getKeyboardTheme(context),
                colorThemes = KeyboardThemes.themes.filter { theme -> theme.id in OFFERED_THEMES },
            )
        }
    }

    fun setColorTheme(themeId: String) {
        SettingsPreferences.setKeyboardTheme(context, themeId)
        _uiState.update { it.copy(colorTheme = SettingsPreferences.getKeyboardTheme(context)) }
    }
}
