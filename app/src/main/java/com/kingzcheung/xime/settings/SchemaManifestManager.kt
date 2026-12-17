package com.kingzcheung.xime.settings

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/** Preserve ownership and hash checks when updating bundled assets on an existing installation. */
object SchemaManifestManager {
    private const val TAG = "SchemaManifestManager"
    private const val BUILTIN_PACKAGE_ID = "builtin"

    fun getRegistryFile(context: Context): File = File(context.filesDir, ".registry.json")
    fun getManifestFile(context: Context, schemeId: String): File =
        File(context.filesDir, ".manifests/$schemeId.json")

    internal fun fileSha256(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                DigestInputStream(input, digest).use { dis ->
                    val buffer = ByteArray(8192)
                    while (dis.read(buffer) != -1) { }
                }
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (e: Exception) {
            Log.w(TAG, "sha256 failed for ${file.name}", e)
            null
        }
    }

    /** 受控内置迁移完成后同步所有权与恢复源，避免新内容被误判为个人修改。 */
    internal fun recordBuiltinReplacement(context: Context, relative: String, destination: File) {
        val registryFile = getRegistryFile(context)
        val registry = runCatching { JSONObject(registryFile.readText()) }.getOrNull() ?: return
        val entries = registry.optJSONObject("files") ?: return
        val entry = entries.optJSONObject(relative) ?: return
        if (jsonArrayToList(entry.optJSONArray("claimedBy") ?: JSONArray()) != listOf(BUILTIN_PACKAGE_ID)) return
        val hash = fileSha256(destination) ?: return
        val manifestFile = getManifestFile(context, BUILTIN_PACKAGE_ID)
        val manifest = runCatching { JSONObject(manifestFile.readText()) }.getOrNull() ?: return
        val manifestFiles = manifest.optJSONObject("files") ?: return
        entry.put("sha256", hash).put("size", destination.length())
        manifestFiles.put(relative, JSONObject().put("sha256", hash).put("size", destination.length()))
        copyToBuiltinBackup(destination, SchemaManager.getMarketDir(context, BUILTIN_PACKAGE_ID), relative)
        manifestFile.writeText(manifest.toString(2))
        registryFile.writeText(registry.toString(2))
    }

    /** 启动升级只允许更新仍由 builtin 单独管理且未被用户修改的旧文件。 */
    internal fun canUpdateBuiltinFile(entry: JSONObject?, currentHash: String?): Boolean =
        entry != null && currentHash != null && entry.optString("sha256") == currentHash &&
            jsonArrayToList(entry.optJSONArray("claimedBy") ?: JSONArray()) == listOf(BUILTIN_PACKAGE_ID)

    /** 备份文件到 market/builtin/，确保嵌套路径的父目录存在（如 lua/t9_preedit.lua）。 */
    internal fun copyToBuiltinBackup(src: File, builtinDir: File, relPath: String) {
        if (!src.exists()) return
        val dest = File(builtinDir, relPath)
        dest.parentFile?.mkdirs()
        src.copyTo(dest, overwrite = true)
    }

    internal fun jsonArrayToList(arr: JSONArray): List<String> {
        val result = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            result.add(arr.getString(i))
        }
        return result
    }
}
