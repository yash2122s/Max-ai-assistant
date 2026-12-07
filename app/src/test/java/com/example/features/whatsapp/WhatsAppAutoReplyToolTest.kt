package com.example.features.whatsapp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.automation.contact.ContactResolver
import com.example.automation.engine.ExecutionRequest
import com.example.data.preferences.SettingsManager
import com.example.data.repository.JarvisRepository
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WhatsAppAutoReplyToolTest {

    private lateinit var context: Context
    private val tool = WhatsAppAutoReplyTool()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val settings = SettingsManager.getInstance(context)
        settings.isAutoReplyEnabled = false
        settings.isWhatsAppAutoReplyEnabled = false
        settings.whatsappAutoReplyScope = "ALL"
        settings.whatsappSelectedContacts = emptySet()
        settings.isAutoSendWithoutConfirmation = false
    }

    @Test
    fun configureForParticularNumberEnablesSelectedScopeAndSavesRule() = runBlocking {
        val args = JsonObject().apply {
            addProperty("contact", "+919876543210")
            addProperty("reply_message", "Busy now, call you later.")
        }
        val result = tool.execute(
            context,
            ExecutionRequest(action = "CONFIGURE_WHATSAPP_AUTO_REPLY", arguments = args, executionId = UUID.randomUUID())
        )

        assertTrue(result.success)
        val settings = SettingsManager.getInstance(context)
        assertTrue(settings.isAutoReplyEnabled)
        assertTrue(settings.isWhatsAppAutoReplyEnabled)
        assertEquals("SELECTED", settings.whatsappAutoReplyScope)
        assertTrue(settings.isAutoSendWithoutConfirmation)
        assertTrue(settings.whatsappSelectedContacts.contains("+919876543210"))
        assertTrue(ContactResolver.isSenderInSelectedContacts("9876543210", settings.whatsappSelectedContacts))

        val rules = JarvisRepository(context).getAllRules()
        assertTrue(rules.any {
            it.targetContact == "+919876543210" &&
                it.triggerKeyword == "*" &&
                it.replyMessage == "Busy now, call you later." &&
                it.enabled
        })
    }

    @Test
    fun disableRemovesNumberFromWhitelist() = runBlocking {
        val settings = SettingsManager.getInstance(context)
        settings.whatsappSelectedContacts = setOf("+919876543210", "Mom")

        val args = JsonObject().apply {
            addProperty("contact", "+919876543210")
            addProperty("enabled", false)
        }
        val result = tool.execute(
            context,
            ExecutionRequest(action = "CONFIGURE_WHATSAPP_AUTO_REPLY", arguments = args, executionId = UUID.randomUUID())
        )

        assertTrue(result.success)
        assertFalse(settings.whatsappSelectedContacts.contains("+919876543210"))
        assertTrue(settings.whatsappSelectedContacts.contains("Mom"))
    }
}
