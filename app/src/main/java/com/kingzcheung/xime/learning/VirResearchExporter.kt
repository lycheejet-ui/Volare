package com.kingzcheung.xime.learning

import android.content.Context
import com.kingzcheung.xime.BuildConfig
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** Creates a user-visible ZIP of the VIR profile and text-free diagnostics. */
object VirResearchExporter {
    fun suggestedFileName(): String =
        "Volare-VIR-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".zip"

    /**
     * Writes a complete archive to a private cache file first, then copies it to the caller's stream.
     * This leaves the destination untouched if profile serialization or diagnostics fail. The caller
     * owns [output]; it is flushed but not closed. The return value is the exported profile event count.
     */
    fun exportToStream(
        context: Context,
        output: OutputStream,
        onProgress: ((Int) -> Unit)? = null,
    ): Int {
        val app = context.applicationContext ?: context
        VirResearchManager.initialize(app)
        PersonalInputRecorder.ensureInitialized(app)
        check(PersonalInputRecorder.flushAndAwait()) {
            "学习记录仍在写入，请稍后重试导出"
        }

        val diagnostics = PersonalInputRecorder.readCandidateExposureDiagnostics(app)
        check(!diagnostics.storeBlockedForIntegrity) {
            "学习数据存储完整性异常，已停止导出以免生成不完整档案"
        }

        val tempFile = File.createTempFile("volare-vir-", ".zip", app.cacheDir)
        var exportedCount = 0
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile))).use { zip ->
                zip.putNextEntry(ZipEntry(PROFILE_ENTRY))
                exportedCount = PersonalInputRecorder.exportToStream(app, zip, onProgress)
                zip.closeEntry()

                zip.putNextEntry(ZipEntry(DIAGNOSTICS_ENTRY))
                zip.write(buildDiagnosticsJson(diagnostics, exportedCount).toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry(README_ENTRY))
                zip.write(README.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            BufferedInputStream(FileInputStream(tempFile)).use { input ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
            output.flush()
            return exportedCount
        } finally {
            tempFile.delete()
        }
    }

    private fun buildDiagnosticsJson(
        summary: CandidateExposureDiagnostics,
        profileEventCount: Int,
    ): JSONObject = JSONObject()
        .put("schema_version", "vir-debug-v1")
        .put("exported_at_ms", System.currentTimeMillis())
        .put("app", JSONObject()
            .put("package", BuildConfig.APPLICATION_ID)
            .put("version_name", BuildConfig.VERSION_NAME)
            .put("version_code", BuildConfig.VERSION_CODE)
            .put("dev_tools", BuildConfig.DEV_TOOLS))
        .put("vir_capture_enabled", VirResearchManager.enabled.value)
        .put("recording", JSONObject()
            .put("status", summary.sessionStatus)
            .put("session_day", summary.sessionDay)
            .put("health", summary.recordingHealthStatus)
            .put("store_status", summary.storeStatus)
            .put("store_blocked_for_integrity", summary.storeBlockedForIntegrity))
        .put("events", JSONObject()
            .put("recorded", summary.eventCount)
            .put("limit", VirResearchManager.EVENT_LIMIT)
            .put("profile_event_count", profileEventCount)
            .put("with_candidate_exposure", summary.exposureEventCount))
        .put("candidate_exposure", JSONObject()
            .put("events", summary.exposureEventCount)
            .put("items", summary.exposureItemCount)
            .put("visible_intervals", summary.visibleIntervalCount)
            .put("surfaces", JSONObject().also { surfaces ->
                summary.surfaceCounts.forEach { (name, count) -> surfaces.put(name, count) }
            }))
        .put("storage", JSONObject()
            .put("bytes", summary.storageFileBytes)
            .put("pending_persistence", summary.pendingPersistenceCount)
            .put("persistence_failures", summary.persistenceFailureCount))
        .put("pem", com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.diagnostics().let { pem ->
            JSONObject()
                .put("total", pem.totalMemories)
                .put("shadow", pem.shadowCount)
                .put("suggest", pem.suggestCount)
                .put("promote", pem.promoteCount)
                .put("disabled", pem.disabledCount)
                .put("tombstones", pem.tombstoneCount)
                .put("hits", pem.totalHits)
                .put("rejections", pem.totalRejections)
        })

    private const val PROFILE_ENTRY = "personal_input_profile.json"
    private const val DIAGNOSTICS_ENTRY = "vir_diagnostics.json"
    private const val README_ENTRY = "README.txt"
    private const val COPY_BUFFER_SIZE = 64 * 1024

    private const val README =
        "Volare VIR 本地研究导出\n" +
            "personal_input_profile.json 包含记录的输入码、上屏文本和候选曝光数据，属于敏感个人数据。\n" +
            "vir_diagnostics.json 仅包含版本、状态和计数，不包含输入文本。\n" +
            "本导出不包含原始 app/Rime 日志。请仅分享给你信任的研究接收方。\n"
}
