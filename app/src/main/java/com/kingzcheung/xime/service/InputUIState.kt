package com.kingzcheung.xime.service

import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.viewmodel.SchemaSwitchUiState

data class InputUIState(
    val rejectedCommitText: String? = null,
    val isAsciiMode: Boolean = false,
    val schemaName: String = "",
    val currentSchemaId: String = "",
    val schemas: List<SchemaInfo> = emptyList(),
    val schemaSwitches: List<SchemaSwitchUiState> = emptyList(),
    val enterKeyText: String = "发送",
    val darkMode: Int = 0,
    val themeId: String = SettingsPreferences.defaultKeyboardTheme,
    val clipboardImagesExpanded: Boolean = false,
    val keyboardHeightDp: Int = 0,
    val keyboardBottomPaddingDp: Int = 0,
    val keyboardOpacity: Float = 1f,
    val showKeyboardResize: Boolean = false,
    val resizePreviewHeightDp: Int = 0,
    val resizePreviewWidthDp: Int = 0,
    val floatingWidthDp: Int = 0,
    val fixedWidthDp: Int = 0,
    val fixedOffsetX: Int = 0,
    val resizeInitialFloating: Boolean = false,
    val resizeInitialSplit: Boolean = false,
    val resizeInitialX: Int = 0,
    val resizeInitialY: Int = 0,
    val associationEnabled: Boolean = false,
    val schemePreparing: String? = null,
    val stretchFactor: Float = 1f,
    val isDeploying: Boolean = false,
    val deploymentMessage: String = "",
    val isAddressField: Boolean = false,
    val inputSessionId: Long = 0,
    val t9ResetSignal: Long = 0,
    val swipeCancelEpoch: Long = 0,
    val t9RightCandidateSelectedCount: Long = 0,
    val t9SelectedCandidatePinyin: String = "",
    val toolbarButtons: List<String> = ToolbarButton.DEFAULT_VISIBLE.map { it.id },
    val menuButtons: List<String> = ToolbarButton.DEFAULT_MENU.map { it.id },
    val isFloatingMode: Boolean = false,
    val floatingOffsetX: Int = 0,
    val floatingOffsetY: Int = 0,
    val floatingRotation: Float = 0f,
    val showQuickSendForm: Boolean = false,
    val quickSendFormFocused: Boolean = false,
    val quickSendCodeFocused: Boolean = false,
    val quickSendEditingItemId: Long? = null,
    val quickSendEditingItemText: String = "",
    val quickSendEditingItemCode: String = "",
    val toolPanelInputFocused: Boolean = false,
    val clipboardSearchVisible: Boolean = false,
    val emojiSearchVisible: Boolean = false,
    val emojiSearchQuery: String = "",
    val clipboardSearchFloatingHeightDp: Int = 0,
    val hasEditorSelection: Boolean = false,
    val editorSelectionStart: Int = -1,
    val editorSelectionEnd: Int = -1,
) {
    val inputProfile: com.kingzcheung.xime.settings.InputProfile get() {
        val entry = schemas.firstOrNull { it.schemaId == currentSchemaId }
        return com.kingzcheung.xime.settings.InputProfiles.current(currentSchemaId, isAsciiMode, entry?.language, entry?.scheme)
    }
}
