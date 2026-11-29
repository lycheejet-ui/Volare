package com.kingzcheung.xime.contacts

import android.Manifest
import android.app.Application
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ContactSuggestionsTest {
    private lateinit var app: Application

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        SettingsPreferences.setContactsSuggestionEnabled(app, false)
        ContactSuggestions.clearPickedContacts(app)
        ContactSuggestions.clear()
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
    }

    @After fun tearDown() {
        SettingsPreferences.setContactsSuggestionEnabled(app, false)
        ContactSuggestions.clearPickedContacts(app)
        ContactSuggestions.clear()
    }

    @Test fun contactsSuggestionDefaultsOffAndClearsWhenDisabled() {
        assertFalse(SettingsPreferences.isContactsSuggestionEnabled(app))
        ContactSuggestions.setContactsForTest(listOf(ContactIndex.RawContact("Tom Lee")))
        assertTrue(ContactSuggestions.isActive)

        ContactSuggestions.sync(app)
        assertFalse(ContactSuggestions.isActive)
        assertTrue(ContactSuggestions.itemsFor("tomlee", null).isEmpty())
    }

    @Test fun neverSuggestsOrExposesPhoneNumbers() {
        val raw = ContactIndex.RawContact(
            name = "ZhangSan",
            phones = listOf("13800138000"),
            phoneticName = "zhang san",
        )
        ContactSuggestions.setContactsForTest(listOf(raw))
        val items = ContactSuggestions.itemsFor("zhangsan", null)
        assertEquals(listOf("ZhangSan"), items.map { it.text })
        assertTrue(items.all { it.isName })
        assertFalse(ContactSuggestions.isContactText("13800138000"))
        assertTrue(ContactSuggestions.isContactText("ZhangSan"))
    }

    @Test fun xiaoheCodesSuggestContactNameWithoutExposingPhoneNumbers() {
        val raw = ContactIndex.RawContact(
            name = "欧阳轩",
            phones = listOf("13912345678"),
            phoneticName = "ou yang xuan",
        )
        ContactSuggestions.setContactsForTest(listOf(raw))
        val items = ContactSuggestions.itemsFor("ouyhxr", null, doublePinyin = true)
        assertEquals(listOf("欧阳轩"), items.map { it.text })
        assertTrue(items.none { item -> item.text.any(Char::isDigit) })
    }

    @Test fun importPickedContactWorksWithoutReadContactsPermissionAndClearsCleanly() {
        val uri = Uri.parse("content://com.android.contacts/contacts/lookup/test/1")
        val cursor = RoboCursor().apply {
            setColumnNames(listOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY))
            setResults(arrayOf(arrayOf("Alice Chen")))
        }
        val shadowResolver = shadowOf(app.contentResolver)
        shadowResolver.setCursor(uri, cursor)

        val imported = ContactSuggestions.importPickedContact(app, uri)
        assertEquals("Alice Chen", imported)
        assertTrue(SettingsPreferences.isContactsSuggestionEnabled(app))
        assertEquals(listOf("Alice Chen"), ContactSuggestions.pickedContactNames(app))

        ContactSuggestions.clearPickedContacts(app)
        assertTrue(ContactSuggestions.pickedContactNames(app).isEmpty())
    }

    @Test fun contactSuggestionsSourceContainsZeroPhoneQueries() {
        val src = File("src/main/java/com/kingzcheung/xime/contacts/ContactSuggestions.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/kingzcheung/xime/contacts/ContactSuggestions.kt")
        val text = src.readText()
        assertFalse(text.contains("CommonDataKinds.Phone"))
    }
}
