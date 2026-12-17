package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.LanguagePreferences
import com.kingzcheung.xime.settings.LeaveEnglishOnOpen
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep focus callbacks responsive and serialize dictionary work with subsequent typing. */
internal class EditorInputPreparation(private val service: XimeInputMethodService) {
    fun schedule(restarting: Boolean, numberEditor: Boolean) {
        if (!RimeEngine.isInitialized() || service.uiState.value.isDeploying) return
        service.keyRouter.postRimeJob {
            val owner = InputCommandOwner.requireOwner()
            val engine = service.rimeEngine
            if (engine.isMaintaining()) return@postRimeJob
            val available = engine.getAvailableSchemas().toList()
            val saved = SettingsPreferences.getCurrentSchema(service)
            val selectable = selectableWithStored(saved, available, { SchemaManager.getEnabledSchemas(service) },
                { false }) { SchemaManager.isSchemaCompiled(service, it) }
            val policy = service.editorInputPolicy
            var target = policy.schemaOverride ?: LanguagePreferences.nativeSchema(saved, selectable, LanguagePreferences.enabled(service))
            if (target !in available && !SchemaManager.isSchemaCompiled(service, target)) {
                target = available.firstOrNull() ?: return@postRimeJob
            }
            val current = engine.getCurrentSchema()
            val nativeTarget = target
            if (nativeTarget.isEmpty()) return@postRimeJob
            service.schemaController.applyPageSizeSetting(nativeTarget)
            if (!prepareEditorEngine(current, nativeTarget, engine::switchSchema,
                    { engine.clearQueuedComposition(); engine.clearQueuedT9Composition() },
                    service.sessionController::restorePersistedSchemaOptions)) {
                FileLogger.w("InputLifecycle", "Editor preparation failed: schema unavailable")
                return@postRimeJob
            }
            // #404「打开键盘时退出英文」（默认关）：进新输入框时从英文切回方案自己的语言，和按语言键切回去一样写回。
            if (LeaveEnglishOnOpen.applies(LeaveEnglishOnOpen.enabled(service), restarting, policy.scoped,
                    policy.engineAsciiOverride(), engine.isAsciiMode(),
                    InputLanguage.forSchema(nativeTarget) in LanguagePreferences.enabled(service))) {
                engine.setOption("ascii_mode", false)
                service.sessionController.applyPunctuationWidth(false)
                service.sessionController.persistSchemaOption("ascii_mode", false)
            }
            val ascii = engine.isAsciiMode()
            withContext(Dispatchers.Main) {
                owner.requireCurrent(service.inputReadiness, service.uiState.value.inputSessionId)
                if (target != saved && !policy.scoped) SettingsPreferences.setCurrentSchema(service, target)
                val refreshName = service.uiState.value.currentSchemaId != target || service.uiState.value.schemas.isEmpty() ||
                    service.schemaNameStale
                service.schemaNameStale = false
                service.uiState.value = service.uiState.value.copy(currentSchemaId = target, isAsciiMode = ascii)
                if (policy.scoped) {
                    service.keyboardViewModel.switchMain(com.kingzcheung.xime.keyboard.MainType.FULL)
                }
                service.keyboardViewModel.applyPreparedEditorKeyboard(ascii, target, false,
                    restarting && !policy.scoped, policy.field.numberPanel ||
                        numberEditor && SettingsPreferences.isAutoNumberKeyboardEnabled(service))
                service.keyboardViewModel.synchronizeInputSession(service.uiState.value.inputSessionId,
                    service.uiState.value.t9ResetSignal, ascii, target)
                policy.completePreparation(ascii, target)
                if (refreshName) service.sessionController.updateSchemaName()
                else service.sessionController.refreshSchemaSwitches()
            }
        }
    }
}
