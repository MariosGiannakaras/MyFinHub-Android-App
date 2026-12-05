package app.myfinhub.android.feature.bankalert

import android.content.ActivityNotFoundException
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.myfinhub.android.AuthTestActivity
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BankSmsPermissionControlsComposeTest {
    @get:Rule val composeRule = createAndroidComposeRule<AuthTestActivity>()

    @Test
    fun notificationSettingsAndReadSettingsRemainActionableWithoutEmptyPermissionRequest() {
        val ui = mutableStateOf(bankSmsPermissionUi(true, true, true, false, true, false))
        val actions = mutableListOf<String>()
        val authority = mutableStateOf(true)
        composeRule.setContent {
            MyFinHubTheme {
                Column {
                    BankSmsCapturePermissionControls(
                        state = ui.value, canRequest = authority.value, canOpenSettings = authority.value,
                        onRequest = { actions.add("request") },
                        onReceiveSettings = { actions.add("receive") },
                        onNotificationSettings = { actions.add("notification") },
                    )
                    BankSmsReadPermissionSettings(
                        state = ui.value, canOpenSettings = authority.value, onReadSettings = { actions.add("read") },
                    )
                }
            }
        }
        composeRule.onNodeWithTag("bank_sms_capture_status").assertTextContains("Οι ειδοποιήσεις είναι απενεργοποιημένες.", substring = true)
        composeRule.onNodeWithTag("bank_sms_enable").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("notification", "read"), actions)
            ui.value = bankSmsPermissionUi(true, false, false, false, true, false)
        }
        composeRule.runOnIdle { authority.value = false }
        composeRule.onNodeWithTag("bank_sms_enable").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertIsNotEnabled()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertIsNotEnabled()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertIsNotEnabled()
        composeRule.runOnIdle { authority.value = true }
        composeRule.onNodeWithTag("bank_sms_receive_settings").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("notification", "read", "receive"), actions)
            ui.value = bankSmsPermissionUi(false, false, false, false, false, false)
        }
        composeRule.onNodeWithTag("bank_sms_enable").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("notification", "read", "receive", "request"), actions)
            ui.value = bankSmsPermissionUi(true, true, true, true, true, true)
        }
        composeRule.onNodeWithTag("bank_sms_enable").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertDoesNotExist()
    }

    @Test
    fun inboxDirectSettingsSurfaceHandlesDeniedAndRestoredGrants() {
        val ui = mutableStateOf(bankSmsPermissionUi(true, false, false, false, true, false))
        val actions = mutableListOf<String>()
        composeRule.setContent {
            MyFinHubTheme {
                Column {
                    BankSmsCaptureSettings(ui.value, true, { actions.add("sms") }, { actions.add("notification") })
                    BankSmsReadPermissionSettings(ui.value, true) { actions.add("read") }
                }
            }
        }
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("sms", "notification", "read"), actions)
            ui.value = bankSmsPermissionUi(true, true, true, true, true, true)
        }
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertDoesNotExist()
    }

    @Test
    fun settingsIntentsAreAppScopedAndFallbackStopsAtFirstSuccess() {
        val pkg = "app.myfinhub.android"
        val sms = bankSmsAppPermissionsIntent(pkg)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, sms.action)
        assertEquals("package:$pkg", sms.dataString)
        val app = bankSmsNotificationSettingsIntents(pkg, false)
        assertEquals(listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            app.map { it.action })
        val channel = bankSmsNotificationSettingsIntents(pkg, true)
        assertEquals(listOf(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS), channel.map { it.action })
        assertEquals(pkg, channel[0].getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals("bank_sms_review_v1", channel[0].getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals(pkg, channel[1].getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals("package:$pkg", channel[2].dataString)
        val attempted = mutableListOf<String?>()
        assertTrue(startBankSmsSettings(channel, { true }) {
            attempted.add(it.action)
            if (it.action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) throw ActivityNotFoundException()
        })
        assertEquals(channel.take(2).map { it.action }, attempted)
        attempted.clear()
        assertTrue(startBankSmsSettings(channel, { true }) {
            attempted.add(it.action)
            if (it.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) throw SecurityException()
        })
        assertEquals(channel.map { it.action }, attempted)
        assertFalse(startBankSmsSettings(app, { true }) { throw ActivityNotFoundException() })
        attempted.clear()
        assertFalse(startBankSmsSettings(app, { false }) { attempted.add(it.action) })
        assertTrue(attempted.isEmpty())
        var authorized = true
        assertFalse(startBankSmsSettings(channel, { authorized }) {
            attempted.add(it.action)
            authorized = false
            throw ActivityNotFoundException()
        })
        assertEquals(listOf(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS), attempted)
    }

}
