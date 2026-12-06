package app.myfinhub.android.app

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.test.junit4.createComposeRule
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.money.CardSecretUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

/** Card navigation must not impose its own screen-capture restrictions. */
class CardSecretsNavigationProtectionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun revealedVaultAndHideTransitionLeaveForegroundCaptureAvailable() {
        var secrets by mutableStateOf<CardSecretUiState>(CardSecretUiState.Hidden())
        var hostWindow: Window? = null
        composeRule.setContent {
            val host = LocalActivity.current
            SideEffect { hostWindow = host?.window }
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    cardSecretState = secrets,
                )
            }
        }
        composeRule.runOnIdle { assertNotNull(hostWindow) }
        composeRule.runOnIdle { assertEquals(false, isSecure(hostWindow)) }

        // The root must not impose capture restrictions even if vault state changes.
        composeRule.runOnIdle {
            secrets = CardSecretUiState.Revealed(
                cardId = "synthetic-card",
                pan = "4242424242424242",
                expiry = "12/30",
                cvv = "123",
            )
        }
        composeRule.runOnIdle {
            assertEquals(false, isSecure(hostWindow))
            secrets = CardSecretUiState.Hidden()
        }
        composeRule.runOnIdle { assertEquals(false, isSecure(hostWindow)) }
        // Independent background protection must not be changed by vault state.
        composeRule.runOnIdle {
            requireNotNull(hostWindow).addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            secrets = CardSecretUiState.Revealed("synthetic-card", "4242424242424242", "12/30", "123")
        }
        composeRule.runOnIdle {
            assertEquals(true, isSecure(hostWindow))
            secrets = CardSecretUiState.Hidden()
        }
        composeRule.runOnIdle {
            assertEquals(true, isSecure(hostWindow))
            requireNotNull(hostWindow).clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun isSecure(window: Window?): Boolean =
        window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE) != 0
}
