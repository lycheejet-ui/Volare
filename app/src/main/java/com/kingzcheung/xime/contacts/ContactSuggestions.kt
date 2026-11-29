package com.kingzcheung.xime.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.kingzcheung.xime.rime.HanziPinyin
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 本地通讯录人名建议宿主一侧（仅读取联系人姓名与拼音注音，绝不读取、索引或建议电话号码）。
 */
object ContactSuggestions {
    private const val TAG = "ContactSuggestions"
    private const val PICKED_PREFS = "volare_picked_contacts"
    private const val KEY_PICKED_LIST = "entries"
    private const val MAX_CONTACTS = 5000
    private const val RELOAD_DELAY_MS = 2_000L

    @Volatile private var index: ContactIndex? = null
    /** 每次清空或重读加一：在途的后台读取发现代际变了就丢掉结果。 */
    private val generation = AtomicInteger()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "contacts-index").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val RELOAD_TOKEN = Any()
    private var observer: ContentObserver? = null
    private var observedApp: Context? = null

    val isActive: Boolean get() = index != null

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * 按开关、通讯录权限及手动导入条目开始或停止；系统通讯录读取在后台线程完成。
     */
    fun sync(context: Context) {
        val app = context.applicationContext
        if (!SettingsPreferences.isContactsSuggestionEnabled(app)) {
            clear()
            return
        }
        val permitted = hasPermission(app)
        val picked = loadPickedContacts(app)
        if (!permitted && picked.isEmpty()) {
            clear()
            return
        }
        if (permitted) {
            ensureObserver(app)
        } else {
            unregisterObserver()
        }
        val gen = generation.get()
        worker.execute {
            if (generation.get() == gen) {
                load(app, gen, permitted, picked)
            }
        }
    }

    /** 丢掉内存里的通讯录，不再监听变化。 */
    fun clear() {
        generation.incrementAndGet()
        index = null
        unregisterObserver()
    }

    /** 当前编码对得上的人名（密码框由调用方挡，绝不返回号码）。按键线程调用，只查内存。 */
    internal fun itemsFor(letters: String?, digits: String?, doublePinyin: Boolean = false): List<ContactItem> {
        val table = index ?: return emptyList()
        if (letters == null && digits == null) return emptyList()
        val hits = table.lookup(letters, digits, doublePinyin)
        if (hits.isEmpty()) return emptyList()
        return ContactCandidates.items(hits, names = true, phones = false)
    }

    /** 剪贴板历史用：这段字是联系人名字时不记。 */
    fun isContactText(text: CharSequence?): Boolean {
        val table = index ?: return false
        return text != null && table.containsText(text.toString())
    }

    /**
     * 通过系统 PickContact 授权的单条联系人 URI 导入姓名（无需 READ_CONTACTS 权限）。
     */
    fun importPickedContact(context: Context, contactUri: Uri): String? {
        val app = context.applicationContext
        val raw = runCatching {
            app.contentResolver.query(
                contactUri,
                arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                null, null, null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull() ?: return null

        val existing = loadPickedContacts(app).toMutableList()
        if (existing.none { it.name == raw }) {
            existing += ContactIndex.RawContact(name = raw)
            savePickedContacts(app, existing)
        }
        SettingsPreferences.setContactsSuggestionEnabled(app, true)
        sync(app)
        return raw
    }

    fun pickedContactNames(context: Context): List<String> =
        loadPickedContacts(context.applicationContext).map { it.name }

    fun clearPickedContacts(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences(PICKED_PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_PICKED_LIST).apply()
        sync(app)
    }

    internal fun setContactsForTest(
        contacts: List<ContactIndex.RawContact>,
        readings: (Int) -> String? = { null },
    ) {
        generation.incrementAndGet()
        index = ContactIndex.build(
            contacts.map { ContactIndex.RawContact(name = it.name, phoneticName = it.phoneticName) },
            readings,
        )
    }

    private fun unregisterObserver() {
        val app = observedApp
        val current = observer
        if (app != null && current != null) runCatching { app.contentResolver.unregisterContentObserver(current) }
        observer = null
        observedApp = null
    }

    private fun ensureObserver(app: Context) {
        if (observer != null) return
        val created = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                // 通讯录改了：过一会儿重读一次（批量导入时只读最后一次）。
                main.removeCallbacksAndMessages(RELOAD_TOKEN)
                main.postAtTime({
                    if (observer === this && hasPermission(app) && SettingsPreferences.isContactsSuggestionEnabled(app)) {
                        val gen = generation.incrementAndGet()
                        val picked = loadPickedContacts(app)
                        worker.execute { if (generation.get() == gen) load(app, gen, permitted = true, picked = picked) }
                    }
                }, RELOAD_TOKEN, android.os.SystemClock.uptimeMillis() + RELOAD_DELAY_MS)
            }
        }
        runCatching {
            app.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, created)
            observer = created
            observedApp = app
        }.onFailure { FileLogger.w(TAG, "通讯录变化监听失败：${it.message}") }
    }

    private fun load(
        app: Context,
        gen: Int,
        permitted: Boolean,
        picked: List<ContactIndex.RawContact>,
    ) {
        try {
            val systemContacts = if (permitted) read(app) else emptyList()
            val seenNames = HashSet<String>(systemContacts.size + picked.size)
            val combined = ArrayList<ContactIndex.RawContact>(systemContacts.size + picked.size)
            for (c in systemContacts + picked) {
                if (seenNames.add(c.name)) combined += c
            }
            val built = ContactIndex.build(combined, HanziPinyin.readTable(app)::lookup)
            if (generation.get() == gen) index = built
            // 只记条数，不记名字。
            FileLogger.i(TAG, "通讯录已读入：${built.size} 人")
        } catch (_: SecurityException) {
            if (generation.get() == gen) {
                index = if (picked.isNotEmpty()) {
                    ContactIndex.build(picked, HanziPinyin.readTable(app)::lookup)
                } else null
            }
        } catch (error: Exception) {
            FileLogger.w(TAG, "通讯录读取失败：${error.javaClass.simpleName}")
        }
    }

    private fun read(app: Context): List<ContactIndex.RawContact> {
        val resolver = app.contentResolver
        val names = LinkedHashMap<Long, String>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext() && names.size < MAX_CONTACTS) {
                val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                names[c.getLong(0)] = name
            }
        }
        if (names.isEmpty()) return emptyList()

        val phonetics = HashMap<Long, String>()
        runCatching {
            resolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(
                    ContactsContract.Data.CONTACT_ID,
                    ContactsContract.CommonDataKinds.StructuredName.PHONETIC_FAMILY_NAME,
                    ContactsContract.CommonDataKinds.StructuredName.PHONETIC_MIDDLE_NAME,
                    ContactsContract.CommonDataKinds.StructuredName.PHONETIC_GIVEN_NAME,
                ),
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (id !in names || id in phonetics) continue
                    val fullPhonetic = listOfNotNull(
                        c.getString(1)?.trim()?.takeIf { it.isNotEmpty() },
                        c.getString(2)?.trim()?.takeIf { it.isNotEmpty() },
                        c.getString(3)?.trim()?.takeIf { it.isNotEmpty() },
                    ).joinToString(" ")
                    if (fullPhonetic.isNotEmpty()) {
                        phonetics[id] = fullPhonetic
                    }
                }
            }
        }

        return names.map { (id, name) ->
            ContactIndex.RawContact(
                name = name,
                phones = emptyList(),
                phoneticName = phonetics[id].orEmpty(),
            )
        }
    }

    private fun loadPickedContacts(app: Context): List<ContactIndex.RawContact> {
        val raw = app.getSharedPreferences(PICKED_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PICKED_LIST, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val name = obj.optString("n").trim()
                    if (name.isNotEmpty()) {
                        add(ContactIndex.RawContact(name = name, phoneticName = obj.optString("p")))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun savePickedContacts(app: Context, contacts: List<ContactIndex.RawContact>) {
        val array = JSONArray()
        for (c in contacts) {
            array.put(JSONObject().apply {
                put("n", c.name)
                if (c.phoneticName.isNotBlank()) put("p", c.phoneticName)
            })
        }
        app.getSharedPreferences(PICKED_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PICKED_LIST, array.toString()).apply()
    }
}
