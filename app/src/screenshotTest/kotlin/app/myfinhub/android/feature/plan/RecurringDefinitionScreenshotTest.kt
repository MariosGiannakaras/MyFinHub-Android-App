package app.myfinhub.android.feature.plan

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

@Composable
private fun RecurringDefinitionFixture(dark: Boolean) {
    val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","name":"Κύριος λογαριασμός","kind":"cash"}],
          "recurring":[{"id":"demo-bill","name":"Ενδεικτική παροχή ηλεκτρικού ρεύματος","active":true,
            "amount":60,"accountId":"cash","category":"Στέγαση","day":18,"firstExpectedDate":"2026-11-18",
            "amountMode":"variable","estimateMin":45,"estimateMax":80,
            "priceHistory":[{"effectiveDate":"2026-11-01","amount":50,"amountMode":"fixed"},
            {"effectiveDate":"2026-12-01","amount":60,"amountMode":"variable","estimateMin":45,"estimateMax":80}]}]},
          "state":{"events":[]}}
    """.trimIndent()).jsonObject)
    val state = projectCanonicalProduct(doc,LocalDate.parse("2026-12-09")).planState
    val item = state.recurringManageItems.single()
    MyFinHubTheme(dark) {
        CanonicalRecurringCreateDialog(
            accounts=state.scheduledAccounts, initial=item, mutationBlocked=false,
            onDismiss={}, onSave={}, metadataOnly=true,
        )
    }
}

@PreviewTest
@Preview(name="recurring_definition_light",widthDp=412,heightDp=915,showBackground=true)
@Composable
fun RecurringDefinitionLightScreenshot() = RecurringDefinitionFixture(false)

@PreviewTest
@Preview(name="recurring_definition_dark_large",widthDp=412,heightDp=915,fontScale=1.5f,showBackground=true)
@Composable
fun RecurringDefinitionDarkLargeScreenshot() = RecurringDefinitionFixture(true)

@PreviewTest
@Preview(name = "recurring_definition_landscape_large_font", widthDp = 915, heightDp = 412,
    fontScale = 1.5f, showBackground = true)
@Composable
fun RecurringDefinitionLandscapeLargeFontScreenshot() = RecurringDefinitionFixture(true)
