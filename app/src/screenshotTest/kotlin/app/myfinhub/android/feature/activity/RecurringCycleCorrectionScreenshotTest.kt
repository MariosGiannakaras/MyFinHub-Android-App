package app.myfinhub.android.feature.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import app.myfinhub.android.core.data.RecurringCyclePaymentDraft
import app.myfinhub.android.core.data.ReviewedRecurringCyclePayment

@Composable
private fun RecurringCycleCorrectionFixture(dark: Boolean) {
    val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Κύριος λογαριασμός"}],
         "recurring":[{"id":"rent","name":"Ενδεικτικό πάγιο","active":true,"amount":20,
           "category":"Στέγαση","accountId":"cash","day":30,"firstExpectedDate":"2026-11-30"}]},
         "state":{"events":[]}}
    """.trimIndent()).jsonObject)
    val fields = RecurringCyclePaymentDraft("rent","2026-12-09","2026-11-30",false,"cash",5.0)
    val recipe = ReviewedRecurringCyclePayment.prepare(base,fields,"payment","2026-12-09T10:00:00Z")
    val state = projectCanonicalProduct(recipe.applyCandidate(base),LocalDate.parse("2026-12-09")).activityState
    val review = requireNotNull(state.items.single().recurringCycleReview)
    MyFinHubTheme(dark) {
        RecurringCycleCorrectionDialog(review,state.accountOptions,true,onDismiss={},onSave={})
    }
}

@PreviewTest
@Preview(name="recurring_cycle_correction_light",widthDp=412,heightDp=915,showBackground=true)
@Composable
fun RecurringCycleCorrectionLightScreenshot() = RecurringCycleCorrectionFixture(false)

@PreviewTest
@Preview(name="recurring_cycle_correction_dark_large",widthDp=412,heightDp=915,fontScale=1.5f,showBackground=true)
@Composable
fun RecurringCycleCorrectionDarkLargeScreenshot() = RecurringCycleCorrectionFixture(true)
