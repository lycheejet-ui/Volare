package com.kingzcheung.xime.keyboard

import android.content.Context
import com.kingzcheung.xime.settings.IncognitoState
import java.io.File

/**
 * [TouchAdaptationModel] 的脱敏原子化磁盘存储（filesDir/volare_touch_adaptation.json）。
 */
object TouchAdaptationStore {

    private const val FILE_NAME = "volare_touch_adaptation.json"
    private val ioLock = Any()

    val model: TouchAdaptationModel = TouchAdaptationModel()

    internal fun storageFile(context: Context): File = File(context.filesDir, FILE_NAME)

    fun load(context: Context): Boolean = synchronized(ioLock) {
        val file = storageFile(context)
        if (!file.isFile) return false
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        return model.loadFromDesensitizedJson(text)
    }

    fun save(context: Context): Boolean = synchronized(ioLock) {
        if (IncognitoState.active) return false
        val file = storageFile(context)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        val json = model.toDesensitizedJson()
        return runCatching {
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun resetToDefault(context: Context): Boolean = synchronized(ioLock) {
        model.resetToDefault()
        val file = storageFile(context)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        runCatching { tmp.delete() }
        !file.exists() || runCatching { file.delete() }.getOrDefault(false)
    }
}
