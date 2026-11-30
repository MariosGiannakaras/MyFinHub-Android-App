package app.myfinhub.android.feature.bankalert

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
        composeRule.onNodeWithTag("bank_sms_enable").assertIsNotEnabled()
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertIsNotEnabled()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertIsNotEnabled()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertIsNotEnabled()
        composeRule.runOnIdle { authority.value = true }
        composeRule.onNodeWithTag("bank_sms_enable").performClick()
        composeRule.onNodeWithTag("bank_sms_receive_settings").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("notification", "read", "request", "receive"), actions)
            ui.value = bankSmsPermissionUi(true, true, true, true, true, true)
        }
        composeRule.onNodeWithTag("bank_sms_enable").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_receive_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_notification_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("bank_sms_read_settings").assertDoesNotExist()
    }
}
