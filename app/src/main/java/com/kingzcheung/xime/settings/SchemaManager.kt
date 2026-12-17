package com.kingzcheung.xime.settings

import android.content.Context
import android.util.Log
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

data class SchemaMeta(
    val schemaId: String,
    val name: String,
    val version: String = "",
    val author: String = "",
    val description: String = "",
    val language: InputLanguage = InputProfiles.builtin(schemaId).language,
    val scheme: InputScheme = InputProfiles.builtin(schemaId).scheme,

) {
    fun toSchemaInfo() = SchemaInfo(schemaId, name, version, author, description,
        isDownloaded = true, language = language, scheme = scheme)
}

/**
 * 方案中 `switches` 定义的一个开关项。
 * - [name] 非空时表示布尔开关（如 ascii_mode / full_shape / ascii_punct）。
 * - [options] 非空时表示多选一开关（如简繁切换，同一时刻只有一个 option 为 true）。
 * - [abbrev] 自定义缩写（可能每个状态一个），供菜单栏展示用；为空时取 states 首字符。
 * - [reset] 方案写的默认状态（states 的序号）；没写时为 null。
 */
data class SchemaSwitch(
    val name: String = "",
    val options: List<String> = emptyList(),
    val states: List<String> = emptyList(),
    val abbrev: List<String> = emptyList(),
    val reset: Int? = null,
)

/** 标点宽度/样式相关的方案选项名：full_shape / half_shape / ascii_punct 是同一件事的三种写法。 */
internal val PUNCTUATION_WIDTH_SWITCH_NAMES = setOf("full_shape", "half_shape", "ascii_punct")

/**
 * 该方案开关是否属于「标点宽度」。
 *
 * 界面只保留统一的「全角／半角」入口（见 [com.kingzcheung.xime.service.ImeSessionController]），
 * 方案里的 full_shape / half_shape / ascii_punct（含 options 选项组形式，如
 * `options: [full_shape, half_shape]`）都不再作为独立菜单项重复展示。
 */
internal fun isPunctuationWidthSwitch(switch: SchemaSwitch): Boolean =
    switch.name in PUNCTUATION_WIDTH_SWITCH_NAMES ||
        switch.options.any { it in PUNCTUATION_WIDTH_SWITCH_NAMES }

@Serializable
internal data class SchemaYaml(val schema: SchemaEntry)

@Serializable
internal data class SchemaEntry(
    @SerialName("schema_id") val schemaId: String = "",
    val name: String = "",
    val version: String = "",
    val description: String? = null,
    val language: String? = null,
    @SerialName("input_scheme") val inputScheme: String? = null,
)

object SchemaManager {
    private const val TAG = "SchemaManager"
    private val enabledChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val enabledSchemasChanged = enabledChanges.asSharedFlow()
    internal const val ASSET_INSTALL_MARKER = ".cyime-assets-installing"
    private const val CUSTOM_YAML = "default.custom.yaml"
    internal val yaml = Yaml(configuration = YamlConfiguration(strictMode = false, anchorsAndAliases = com.charleskorn.kaml.AnchorsAndAliases.Permitted(maxAliasCount = 256U)))

    fun getRimeDir(context: Context): File =
        File(context.filesDir, "rime")

    /** 清空 rime/ 目录除 default.yaml、xime.yaml 及受保护文件之外的所有文件。 */
    fun cleanRimeDir(context: Context) {
        val rimeDir = getRimeDir(context)
        if (!rimeDir.exists()) return
        rimeDir.listFiles()?.forEach { file ->
            val name = file.name
            if (name == "default.yaml" || name == "xime.yaml") return@forEach
            if (name == "custom_phrase.txt" || name.startsWith(".registry")) return@forEach
            // themes/ 存放用户导入或自定义的背景图片，全量清理时保留
            if (name == "themes") return@forEach
            if (file.isDirectory) {
                file.deleteRecursively()
            } else {
                file.delete()
            }
        }
        Log.i(TAG, "rime/ directory cleaned")
    }

    /** market 根目录（与 rime/ 同级，不属于 Rime 数据）。 */
    fun getMarketDir(context: Context): File =
        File(context.filesDir, "market")

    /** 每个方案在 market 下的独立子目录：market/{schemeId}/ */
    fun getMarketDir(context: Context, schemeId: String): File =
        File(getMarketDir(context), schemeId)

    internal fun getBuildDir(context: Context): File =
        File(getRimeDir(context), "build")

    private fun getCustomYamlFile(context: Context): File =
        File(getRimeDir(context), CUSTOM_YAML)

    fun isSchemaCompiled(context: Context, schemaId: String): Boolean {
        val buildDir = getBuildDir(context)
        return File(buildDir, "$schemaId.prism.bin").exists() ||
               File(buildDir, "$schemaId.schema.yaml").exists()
    }

    // F1: 把启用方案直接写进 default.yaml 的 schema_list（纯函数，可单测）
    fun replaceSchemaListBlock(defaultYamlText: String, enabled: List<String>): String {
        if (enabled.isEmpty()) return defaultYamlText
        // 保留原文件换行风格（CRLF/LF），避免把整文件换行符规范化
        val sep = if (defaultYamlText.contains("\r\n")) "\r\n" else "\n"
        val lines = defaultYamlText.lines()
        val headerIdx = lines.indexOfFirst {
            it.trim().substringBefore(':').trim().trim('\"', '\'') == "schema_list" && it.contains(':')
        }

        if (headerIdx < 0) {
            // 同时支持单行 flow-map 的个人补丁。
            val flowPatchIdx = lines.indexOfFirst { it.trim().startsWith("patch:") && it.substringAfter(':').trim().startsWith("{") }
            if (flowPatchIdx >= 0) {
                val value = enabled.joinToString(", ", "[", "]") { "{schema: $it}" }
                val line = lines[flowPatchIdx]
                val existingList = Regex("schema_list\\s*:\\s*\\[[^]]*]")
                val changed = if (existingList.containsMatchIn(line)) existingList.replace(line, "schema_list: $value")
                    else line.replaceFirst("{", "{schema_list: $value, ")
                return lines.toMutableList().apply { this[flowPatchIdx] = changed }.joinToString(sep)
            }
            // default.custom.yaml 的列表必须放在 patch 下，保留原有其它个人补丁。
            val patchIdx = lines.indexOfFirst { it.trim() == "patch:" }
            if (patchIdx >= 0) {
                val inserted = listOf("  schema_list:") + enabled.map { "    - schema: $it" }
                return (lines.take(patchIdx + 1) + inserted + lines.drop(patchIdx + 1)).joinToString(sep)
            }
            // 没有 schema_list 块：在文末追加一个
            val sb = StringBuilder(defaultYamlText)
            if (!defaultYamlText.endsWith("\n")) sb.append(sep)
            sb.append(sep).append("schema_list:").append(sep)
            enabled.forEach { sb.append("  - schema: ").append(it).append(sep) }
            return sb.toString()
        }

        // 吃掉紧跟其后的列表项行；保留缩进风格（默认两空格）
        var j = headerIdx + 1
        var indent = lines[headerIdx].takeWhile { it == ' ' || it == '\t' } + "  "
        var first = true
        while (j < lines.size && lines[j].trimStart().startsWith("-")) {
            if (first) {
                indent = lines[j].takeWhile { it == ' ' || it == '\t' }.ifEmpty { "  " }
                first = false
            }
            j++
        }

        val rebuilt = buildList {
            add(lines[headerIdx].takeWhile { it == ' ' || it == '\t' } + "schema_list:")
            enabled.forEach { add("$indent- schema: $it") }
        }
        return (lines.subList(0, headerIdx) + rebuilt + lines.subList(j, lines.size))
            .joinToString(sep)
    }

    /**
     * F1: 把启用方案写回 `default.yaml` 的 schema_list。
     * librime 编译以 default.yaml 的真实 schema_list 为准（default.custom.yaml 的
     * patch 在本项目构建里不作用到词典编译阶段），所以必须直接改 default.yaml。
     *
     * @param schemaIds 缺省取当前启用列表；[setEnabledSchemas] 会显式传入避免重复读取。
     */
    fun applyEnabledSchemasToDefaultYaml(
        context: Context,
        schemaIds: List<String> = getEnabledSchemas(context)
    ) {
        if (schemaIds.isEmpty()) return
        val defaultYaml = File(getRimeDir(context), "default.yaml")
        if (!defaultYaml.exists()) return
        try {
            val text = defaultYaml.readText()
            val updated = replaceSchemaListBlock(text, schemaIds)
            if (updated != text) {
                defaultYaml.writeText(updated)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write default.yaml schema_list", e)
        }
    }

    // sha256 校验 + 导入保护（纯函数，可单测）
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun streamSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val dis = DigestInputStream(input, digest)
        val buffer = ByteArray(8192)
        while (dis.read(buffer) != -1) { }
        // 不关闭 dis——调用方负责管理流的生命周期
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun fileSha256(file: File): String? {
        return try {
            FileInputStream(file).use { streamSha256(it) }
        } catch (e: Exception) {
            Log.w(TAG, "sha256 failed for ${file.name}", e)
            null
        }
    }

    fun getReferencedDictName(context: Context, schemaId: String): String? {
        val schemaFile = File(getRimeDir(context), "$schemaId.schema.yaml")
        if (!schemaFile.exists()) return null
        return try {
            val content = schemaFile.readText()
            // matches "  dictionary: wubi86" or "translator/dictionary: wubi86" or inline {dictionary:wubi86}
            val regex = Regex("""dictionary\s*:\s*['\"]?(\w[\w-]*)['\"]?""")
            regex.find(content)?.groupValues?.getOrNull(1)
        } catch (e: Exception) { null }
    }

    fun hasDictFile(context: Context, schemaId: String): Boolean {
        val dictName = getReferencedDictName(context, schemaId) ?: schemaId
        val f = File(getRimeDir(context), "$dictName.dict.yaml")
        return f.exists()
    }

    fun schemaNeedsDict(context: Context, schemaId: String): Boolean {
        val dictName = getReferencedDictName(context, schemaId) ?: schemaId
        return !File(getRimeDir(context), "$dictName.dict.yaml").exists()
    }

    fun getSchemaIssues(context: Context, schemaId: String): List<String> {
        val issues = mutableListOf<String>()
        val schemaFile = File(getRimeDir(context), "$schemaId.schema.yaml")
        if (!schemaFile.exists()) {
            issues.add("缺少 .schema.yaml 文件")
            return issues
        }
        val dictName = getReferencedDictName(context, schemaId) ?: schemaId
        if (!File(getRimeDir(context), "$dictName.dict.yaml").exists()) {
            issues.add("缺少 $dictName.dict.yaml 词典文件，无法编译")
        }
        return issues
    }

    /** The combinations the keyboard can actually switch to after deployment. Call on IO. */
    internal fun keyboardMenuSchemas(context: Context): List<SchemaInfo> {
        val enabled = getEnabledSchemas(context).toSet()
        val languages = LanguagePreferences.enabled(context)
        val schemas = discoverSchemas(context).filter {
            it.schemaId in enabled && it.language in languages && isSchemaCompiled(context, it.schemaId)
        }
        return InputModes.ordered(context, schemas.map(SchemaMeta::toSchemaInfo))
    }

    fun discoverSchemas(context: Context): List<SchemaMeta> {
        val rimeDir = getRimeDir(context)
        if (!rimeDir.exists()) return emptyList<SchemaMeta>().also(InputProfiles::updateInstalled)

        val schemas = mutableListOf<SchemaMeta>()
        val schemaFiles = rimeDir.listFiles { f -> f.name.endsWith(".schema.yaml") }
            ?: return emptyList()

        for (file in schemaFiles) {
            if (file.name.removeSuffix(".schema.yaml") !in CyimeInputDefaults.recommended) continue
            val meta = parseSchemaYaml(file)
            if (meta != null) {
                schemas.add(meta)
            }
        }

        schemas.sortBy { it.name }
        InputProfiles.updateInstalled(schemas)
        return schemas
    }

    internal fun parseSchemaYaml(file: File): SchemaMeta? {
        return try {
            val text = file.readText().trimStart('\uFEFF')
            val schemaBlock = extractSchemaBlock(text) ?: return null
            val entry = yaml.decodeFromString(SchemaYaml.serializer(), schemaBlock).schema
            if (entry.schemaId.isEmpty()) return null

            val author = parseAuthorFromText(text)
            val declared = entry.language?.let {
                InputLanguage.fromId(it.trim().replace('_', '-').substringBefore('-').lowercase(java.util.Locale.ROOT))
            }
            val builtinLanguage = InputProfiles.builtin(entry.schemaId).language

            SchemaMeta(
                schemaId = entry.schemaId,
                name = ChineseSchemas.displayName(entry.schemaId, entry.name.ifEmpty { entry.schemaId }),
                version = entry.version,
                author = author,
                description = entry.description ?: "",
                language = declared ?: builtinLanguage,
                scheme = entry.inputScheme?.let(InputScheme::fromId) ?: InputProfiles.builtin(entry.schemaId).scheme,
            )
        } catch (e: Exception) {
            try { Log.w(TAG, "Failed to parse schema file: ${file.name}, error=${e.message}, skip", e) } catch (_: Exception) {}
            null
        }
    }

    /**
     * 从 YAML 文本中提取顶层 `schema:` 块及其子内容，返回一个可独立解析的 YAML 片段。
     * 避免 kaml 因为文件的其他部分（重复 `__include`、锚点等）而报错。
     */
    internal fun extractSchemaBlock(yamlText: String): String? = topLevelSection(yamlText, "schema")

    /** Isolate metadata without parsing unrelated Rime sections, preserving flow values and indentless lists. */
    private fun topLevelSection(text: String, key: String): String? {
        val lines = text.lines()
        val firstKey = lines.firstOrNull {
            val t = it.trim()
            t.isNotEmpty() && !t.startsWith('#') && !t.startsWith('%') && t.substringBefore(' ') != "---"
        } ?: return null
        val root = firstKey.length - firstKey.trimStart().length
        val header = "$key:"
        val start = lines.indexOfFirst { line ->
            val t = line.trimStart()
            line.length - t.length == root && t.startsWith(header) && (t.length == header.length || t[header.length].isWhitespace())
        }
        if (start < 0) return null
        val result = mutableListOf(lines[start].drop(root))
        for (line in lines.drop(start + 1)) {
            val t = line.trimStart()
            val indent = line.length - t.length
            if (t.isEmpty() || (indent <= root && t.startsWith('#'))) continue
            val listItem = (key == "switches" || key == "schema_list") && (t == "-" || t.startsWith("- "))
            if (indent <= root && !listItem && !t.startsWith('}') && !t.startsWith(']')) break
            result.add(line.drop(root))
        }
        return result.joinToString("\n")
    }

    private fun parseAuthorFromText(yamlText: String): String {
        val lines = yamlText.lines()
        var inAuthor = false
        for (line in lines) {
            val trimmed = line.trimStart()
            if (!inAuthor && trimmed.startsWith("author:")) {
                val rest = trimmed.removePrefix("author:").trim()
                if (rest.isNotEmpty()) return rest.removeSurrounding("\"").removePrefix("- ").trim()
                inAuthor = true
                continue
            }
            if (inAuthor) {
                if (trimmed.startsWith("- ")) {
                    return trimmed.removePrefix("- ").trim().removeSurrounding("\"")
                }
                if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                    inAuthor = false
                }
            }
        }
        return ""
    }

    /** 仅从 .schema.yaml 读取显示名，不依赖编译/启用状态。 */
    fun getSchemaDisplayName(context: Context, schemaId: String): String? {
        val file = File(getRimeDir(context), "$schemaId.schema.yaml")
        if (!file.exists()) return null
        return try {
            val entry = yaml.decodeFromString(SchemaYaml.serializer(), file.readText().trimStart('\uFEFF')).schema
            ChineseSchemas.displayName(schemaId, entry.name).ifEmpty { null }
        } catch (e: Exception) {
            try { Log.e(TAG, "Failed to parse schema name for $schemaId", e) } catch (_: Exception) {}
            null
        }
    }

    @Volatile private var recognizerLeads: Pair<String, Set<Char>>? = null

    /**
     * 当前方案 recognizer/patterns 里以固定字符开头的规则（`^V` 计算、`` ^` `` 部件组字）的开头字符（GitHub #118）。
     * 读方案文件、它的 .custom.yaml，再加部署后的 build/<id>.schema.yaml（__include、__patch 展开后的结果）。
     * 不算 default 预设里原样带进来的通用规则（/ 符号、大写），所以不改其他方案原来的按键。
     * 小写字母、数字不算：小写本来就交给 Rime，数字按 #106 的规则走。读不到返回空集。
     */
    fun recognizerLeadChars(context: Context, schemaId: String): Set<Char> {
        recognizerLeads?.takeIf { it.first == schemaId }?.let { return it.second }
        val dir = getRimeDir(context)
        fun read(file: File) = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
        val leads = runCatching {
            parseRecognizerLeads(read(File(dir, "$schemaId.schema.yaml")), read(File(dir, "$schemaId.custom.yaml")),
                read(File(getBuildDir(context), "$schemaId.schema.yaml")),
                read(File(getBuildDir(context), "default.yaml")).ifEmpty { read(File(dir, "default.yaml")) })
        }.getOrDefault(emptySet())
        // 还没部署完（build 里没有这个方案）时不记住，部署后再读一次。
        if (File(getBuildDir(context), "$schemaId.schema.yaml").isFile) recognizerLeads = schemaId to leads
        return leads
    }

    /**
     * 纯解析：方案的 recognizer: → patterns: 下各条，custom.yaml 里 `recognizer/patterns/<名字>: "..."` 的补丁，
     * 以及部署结果 [buildText] 里的规则（去掉和 [defaultText] 预设里同名同值的通用规则）。
     * 按行读，不整段交给 YAML 解析器：方案里一条重复的键或写法不规范的转义不能让所有规则都读不到。
     */
    internal fun parseRecognizerLeads(schemaText: String, customText: String = "", buildText: String = "",
        defaultText: String = ""): Set<Char> {
        val patterns = recognizerPatterns(schemaText).map { it.second }.toMutableList()
        Regex("""recognizer/patterns/[^:\s]+\s*:\s*(.+)""").findAll(customText).forEach { m ->
            patterns.add(yamlScalar(m.groupValues[1]))
        }
        val preset = recognizerPatterns(defaultText).toSet()
        recognizerPatterns(buildText).filterNot { it in preset }.forEach { patterns.add(it.second) }
        return patterns.mapNotNullTo(LinkedHashSet()) { regexLeadChar(it) }
    }

    /** 顶层 recognizer: 下 patterns: 里每一条（名字, 正则），块写法；读不到返回空。 */
    private fun recognizerPatterns(text: String): List<Pair<String, String>> {
        val block = topLevelSection(text.trimStart('\uFEFF'), "recognizer") ?: return emptyList()
        val lines = block.lines()
        val header = lines.indexOfFirst { it.trimStart().startsWith("patterns:") }
        if (header < 0) return emptyList()
        val indent = lines[header].length - lines[header].trimStart().length
        val entry = Regex("""^\s+("[^"]+"|'[^']+'|[^\s:#][^:]*?)\s*:\s+(.+)$""")
        val result = mutableListOf<Pair<String, String>>()
        for (line in lines.drop(header + 1)) {
            val t = line.trimStart()
            if (t.isEmpty() || t.startsWith("#")) continue
            if (line.length - t.length <= indent) break
            val m = entry.find(line) ?: continue
            result.add(yamlScalar(m.groupValues[1]) to yamlScalar(m.groupValues[2]))
        }
        return result
    }

    /** 一行 YAML 标量：去掉引号；双引号里的 \\ 还原成 \；不带引号时去掉行尾注释。 */
    private fun yamlScalar(raw: String): String {
        val v = raw.trim()
        return when {
            v.length >= 2 && v.startsWith('"') -> v.substring(1, v.lastIndexOf('"').coerceAtLeast(1)).replace("\\\\", "\\")
            v.length >= 2 && v.startsWith('\'') -> v.substring(1, v.lastIndexOf('\'').coerceAtLeast(1)).replace("''", "'")
            else -> v.substringBefore(" #").trim()
        }
    }

    /** `^V…` → V，`` ^\`… `` → `；开头是字符类、分组、点等不是固定字符时为 null。 */
    internal fun regexLeadChar(pattern: String): Char? {
        if (!pattern.startsWith("^") || pattern.length < 2) return null
        val first = pattern[1]
        val c = if (first == '\\') pattern.getOrNull(2)?.takeIf { !it.isLetterOrDigit() } ?: return null
            else first.takeIf { it !in "[(.|?*+{}^$" } ?: return null
        if (c.code !in 0x21..0x7E || c.isLowerCase() || c.isDigit()) return null
        return c
    }

    @Volatile private var bundledSchemaIds: Set<String>? = null

    /**
     * APK 自带的方案：assets 下 rime* 目录里的 *.schema.yaml。读不到 assets 时按自带处理，保持原来的行为。
     */
    fun isBundledSchema(context: Context, schemaId: String): Boolean {
        val ids = bundledSchemaIds ?: runCatching {
            val assets = context.assets
            assets.list("").orEmpty().filter { it.startsWith("rime") }.flatMap { dir ->
                assets.list(dir).orEmpty().filter { it.endsWith(".schema.yaml") }.map { it.removeSuffix(".schema.yaml") }
            }.toSet().takeIf { it.isNotEmpty() }
        }.getOrNull()?.also { bundledSchemaIds = it } ?: return true
        return schemaId in ids
    }

    /**
     * 读取方案顶层 `switches:` 中可展示的开关项（name 或 options 存在且有 states）。
     * `switches` 位于 schema 块之外，需单独解析。解析失败或不存在时返回空列表。
     */
    fun getSchemaSwitches(context: Context, schemaId: String): List<SchemaSwitch> {
        val file = File(getRimeDir(context), "$schemaId.schema.yaml")
        if (!file.exists()) return emptyList()
        return parseSchemaSwitches(file)
    }

    /** 纯解析：从 .schema.yaml 读取 switches。 */
    internal fun parseSchemaSwitches(file: File): List<SchemaSwitch> {
        return try {
            val text = file.readText().trimStart('\uFEFF')
            val block = extractSwitchesBlock(text) ?: return emptyList()
            val listNode = yaml.parseToYamlNode(block) as? YamlList ?: return emptyList()
            listNode.items.mapNotNull { item ->
                parseSwitchEntry(item as? YamlMap ?: return@mapNotNull null)
            }
        } catch (e: Exception) {
            try { Log.w(TAG, "Failed to parse switches for ${file.name}: ${e.message}", e) } catch (_: Exception) {}
            emptyList()
        }
    }

    private fun parseSwitchEntry(entry: YamlMap): SchemaSwitch? {
        val states = (entry["states"] as? YamlList)
            ?.items?.mapNotNull { (it as? YamlScalar)?.content }
            .orEmpty()
        if (states.isEmpty()) return null
        val name = (entry["name"] as? YamlScalar)?.content.orEmpty()
        val options = (entry["options"] as? YamlList)
            ?.items?.mapNotNull { (it as? YamlScalar)?.content }
            .orEmpty()
        val abbrev = parseAbbrev(entry["abbrev"])
        val reset = (entry["reset"] as? YamlScalar)?.content?.trim()?.toIntOrNull()
        return when {
            name.isNotBlank() -> SchemaSwitch(name = name, options = emptyList(), states = states, abbrev = abbrev, reset = reset)
            options.isNotEmpty() -> SchemaSwitch(name = "", options = options, states = states, abbrev = abbrev, reset = reset)
            else -> null
        }
    }

    /** abbrev 可以是单个字符串或每个状态一个的字符串列表。 */
    private fun parseAbbrev(node: YamlNode?): List<String> = when (node) {
        is YamlScalar -> listOf(node.content)
        is YamlList -> node.items.mapNotNull { (it as? YamlScalar)?.content }
        else -> emptyList()
    }

    /**
     * 从 YAML 文本中提取顶层 `switches:` 的列表项内容（不含 `switches:` 头行），
     * 返回一个可独立作为列表解析的 YAML 片段；不存在时返回 null。
     */
    internal fun extractSwitchesBlock(yamlText: String): String? =
        topLevelSection(yamlText, "switches")?.substringAfter("switches:")?.takeIf { it.isNotBlank() }

    /** 内置方案（保持默认启用顺序）。 */
    internal val BUILTIN_SCHEMAS = CyimeInputDefaults.recommended

    /**
     * 内置方案补齐（纯函数）：用户启用列表尾部按 [BUILTIN_SCHEMAS] 顺序追加缺失项，
     * 用户已有顺序与选择保持不变；无缺失时原样返回。
     *
     * 背景：老版本升级用户的 custom.yaml 早于新内置方案（如 t9_pinyin）创建，
     * 列表里没有它 → 方案永不部署 → 切九键引擎侧静默失败（按键无候选）。
     */
    internal fun mergeBuiltinSchemas(enabled: List<String>): List<String> {
        val missing = BUILTIN_SCHEMAS.filter { it !in enabled }
        return if (missing.isEmpty()) enabled else enabled + missing
    }

    /** null 表示没有设置列表；空集合表示用户明确写了 [] / 空列表。 */
    internal fun readEnabledSchemaList(text: String): List<String>? {
        val root = yaml.parseToYamlNode(text) as? YamlMap ?: return null
        val patch = root.entries.entries.firstOrNull { it.key.content == "patch" }?.value as? YamlMap
        val holder = patch ?: root
        val node = holder.entries.entries.firstOrNull { it.key.content == "schema_list" }?.value ?: return null
        return (node as? YamlList)?.items.orEmpty().mapNotNull { item ->
            val map = item as? YamlMap ?: return@mapNotNull null
            (map.entries.entries.firstOrNull { it.key.content == "schema" }?.value as? YamlScalar)
                ?.content?.takeIf { it.isNotBlank() }
        }
    }

    internal fun fallbackNativeSchema(available: Set<String>): List<String> = listOfNotNull(
        CyimeInputDefaults.recommended.firstOrNull { it in available }

    )

    /** 部署过程中界面暂用内置列表，迁移只能读取用户实际保存的顺序。 */
    internal fun readSavedEnabledSchemas(context: Context): List<String>? =
        getCustomYamlFile(context).takeIf { it.isFile }?.let { readEnabledSchemaList(it.readText()) }

    fun getEnabledSchemas(context: Context): List<String> {
        val customFile = getCustomYamlFile(context)
        if (File(getRimeDir(context), ASSET_INSTALL_MARKER).exists()) return BUILTIN_SCHEMAS
        // UI can query while assets are still being copied. Return the intended defaults
        // without creating an empty custom list or marking migrations complete.
        if (getRimeDir(context).listFiles().orEmpty().none { it.name.endsWith(".schema.yaml") }) return BUILTIN_SCHEMAS
        if (!customFile.exists()) {
            return initializeEnabledSchemas(context)
        }

        try {
            val schemas = readEnabledSchemaList(customFile.readText())
            if (schemas != null && schemas.isEmpty()) {
                val available = getRimeDir(context).listFiles().orEmpty().filter { it.name.endsWith(".schema.yaml") }
                    .map { it.name.removeSuffix(".schema.yaml") }.toSet()
                val fallback = fallbackNativeSchema(available)
                setEnabledSchemas(context, fallback)
                // 明确空列表不是旧版本遗漏；不得在下一次读取时又补回全部模式。
                SettingsPreferences.setBuiltinSchemasMerged(context, true)
                SettingsPreferences.getPrefsPublic(context).edit()
                    .putBoolean("japanese_schemas_added_v1", true)
                    .putBoolean("cyime_chinese_defaults_v1", true).apply()
                return fallback
            }
            if (schemas == null) {
                return initializeEnabledSchemas(context)
            }
            if (schemas.isNotEmpty()) {
                // 内置方案补齐只执行一次（新版本首次运行，治老版本升级残留：
                // 列表无 t9_pinyin → 方案永不部署 → 切九键静默失败）。之后用户
                // 在方案管理中移除内置方案是有效选择，不得每次读取强行补回。
                // 补齐写回后 schema_list 计入部署 hash、build 产物按方案校验，
                // 缺失的方案会自动触发重部署。
                val merged = if (SettingsPreferences.isBuiltinSchemasMerged(context)) {
                    schemas
                } else {
                    val m = mergeBuiltinSchemas(schemas)
                    if (m != schemas) {
                        setEnabledSchemas(context, m)
                    }
                    SettingsPreferences.setBuiltinSchemasMerged(context, true)
                    m
                }
                val supported = CyimeInputDefaults.canonicalIds(merged, BUILTIN_SCHEMAS.toSet())
                    .ifEmpty { fallbackNativeSchema(BUILTIN_SCHEMAS.toSet()) }
                if (supported != merged) setEnabledSchemas(context, supported)
                return supported
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read custom.yaml", e)
        }

        return BUILTIN_SCHEMAS
    }

    /** No saved schema list: offer the same installed modes as the bundled first-install template. */
    private fun initializeEnabledSchemas(context: Context): List<String> {
        val available = getRimeDir(context).listFiles().orEmpty().filter { it.name.endsWith(".schema.yaml") }
            .map { it.name.removeSuffix(".schema.yaml") }.toSet()
        val defaults = CyimeInputDefaults.firstDefaults(freshInstall = true).filter { it in available }
            .ifEmpty { fallbackNativeSchema(available) }
        setEnabledSchemas(context, defaults)
        SettingsPreferences.setBuiltinSchemasMerged(context, true)
        return defaults
    }

    fun setEnabledSchemas(context: Context, requestedIds: List<String>) {
        val available = getRimeDir(context).listFiles().orEmpty().filter { it.name.endsWith(".schema.yaml") }
            .map { it.name.removeSuffix(".schema.yaml") }.toSet()
        // Rime 始终需要一个底层方案支撑固定英文模式；依赖方案不成为独立入口。
        val normalized = CyimeInputDefaults.withCompanions(CyimeInputDefaults.canonicalIds(requestedIds, available), available)
        val schemaIds = normalized.ifEmpty { fallbackNativeSchema(available) }
        val customFile = getCustomYamlFile(context)
        var changed = !customFile.exists()
        if (!customFile.exists()) {
            // 首次写入以 app 固定模板为基底（含 menu/page_size 等默认 patch），
            // 不再把整文件重写成只剩 schema_list 的空壳——那会丢掉 default.custom.yaml
            // 的全部补丁（menu/page_size 丢失后每页候选数漂移回引擎兜底值 5）
            if (!copyBuiltinDefaultCustom(context, customFile)) {
                // 模板复制失败兜底：保留旧行为，至少保证文件存在（getEnabledSchemas
                // 以文件存在为前提）且 schema_list 有效
                writeSchemaListOnlyCustom(customFile, schemaIds)
                applyEnabledSchemasToDefaultYaml(context, schemaIds)
                enabledChanges.tryEmit(Unit)
                return
            }
        }
        // 只替换 schema_list 块，保留 menu/switcher/key_binder 等其余 patch
        try {
            val text = customFile.readText()
            val updated = replaceSchemaListBlock(text, schemaIds)
            if (updated != text) {
                customFile.writeText(updated)
                changed = true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write custom.yaml schema_list", e)
        }
        // F1: 同步写进 default.yaml，确保 librime 真正编译启用的方案
        applyEnabledSchemasToDefaultYaml(context, schemaIds)
        if (changed) enabledChanges.tryEmit(Unit)
    }

    private fun writeSchemaListOnlyCustom(customFile: File, schemaIds: List<String>) {
        val sb = StringBuilder()
        sb.appendLine("patch:")
        sb.appendLine("  schema_list:")
        for (id in schemaIds) {
            sb.appendLine("    - schema: $id")
        }
        customFile.writeText(sb.toString())
    }

    /** 复制 app 固定的 assets/default.custom.yaml 模板（assets 根与 rime 目录同名，与 RimeConfigHelper 同步的是同一份）。 */
    private fun copyBuiltinDefaultCustom(context: Context, target: File): Boolean {
        return try {
            context.assets.open(CUSTOM_YAML).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy builtin $CUSTOM_YAML", e)
            false
        }
    }

    fun toggleSchema(context: Context, schemaId: String) {
        val enabled = getEnabledSchemas(context).toMutableList()
        if (schemaId in enabled) {
            enabled.remove(schemaId)
        } else {
            enabled.add(schemaId)
        }
        setEnabledSchemas(context, enabled)
    }

    fun isSchemaEnabled(context: Context, schemaId: String): Boolean {
        return schemaId in getEnabledSchemas(context)
    }

    /** 两个卸载入口使用同一个结果，失败时不改启用列表、下载文件或市场标记。 */
}
