package app.myfinhub.android.feature.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.app.projectCanonicalProduct
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.previewSharedAdvanceRepayment
import app.myfinhub.android.core.data.previewSharedPurchase
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

@PreviewTest
@Preview(name = "grouped_immediate_detail_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun GroupedImmediateDetailLightScreenshot() {
    GroupedPaymentDetailFixture(darkTheme = false, immediate = true)
}

@PreviewTest
@Preview(name = "grouped_advance_detail_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun GroupedAdvanceDetailDarkLargeFontScreenshot() {
    GroupedPaymentDetailFixture(darkTheme = true, immediate = false)
}

/** Use the real candidate builder, canonical projection and production detail screen;
 * no private data, transport, or enabled production writer. */
@Composable
private fun GroupedPaymentDetailFixture(darkTheme: Boolean, immediate: Boolean) {
    val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"},
          {"id":"bank","kind":"bank","name":"Λογαριασμός μισθοδοσίας και καθημερινών πληρωμών"}]},
         "state":{"settings":{"expenseCategoryTree":[{"name":"Τρόφιμα","subcategories":["Αγορά"]}]},"events":[]}}
    """.trimIndent()).jsonObject)
    val doc = base.previewSharedPurchase(SharedPurchaseDraft(
        mode = if (immediate) SharedPurchaseMode.IMMEDIATE else SharedPurchaseMode.ADVANCE,
        date = "2026-12-01", grossAmount = if (immediate) 5.0 else 25.0,
        thirdPartyAmount = if (immediate) 2.5 else 20.0,
        paymentAccountId = "cash", reimbursementAccountId = if (immediate) "bank" else null,
        person = "Αλέξης", category = "Τρόφιμα", subcategory = "Αγορά", note = "Μεσημεριανό",
    ), "root", "own", "2026-12-01T10:00:00Z")
    val withRepayment = if (immediate) doc else doc.previewSharedAdvanceRepayment(
        doc.requireSharedPurchaseSnapshot("root"), "returned", "2026-12-02", 7.0,
        "bank", "Αλέξης", "Μερική επιστροφή", "2026-12-02T10:00:00Z",
    )
    val activity = projectCanonicalProduct(withRepayment, LocalDate.parse("2026-12-07")).activityState
    MyFinHubTheme(darkTheme = darkTheme) {
        ActivityReadDetailScreen(
            item = activity.items.single { it.id == "root" },
            accountOptions = activity.accountOptions,
            mutationBlocked = true,
            onBack = {}, onEdit = {}, onDelete = {}, onDeleted = {},
            showSyntheticAmountsInPreview = true,
        )
    }
}
