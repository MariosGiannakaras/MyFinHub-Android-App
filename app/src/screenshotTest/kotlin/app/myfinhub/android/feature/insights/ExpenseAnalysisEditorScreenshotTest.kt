package app.myfinhub.android.feature.insights

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.core.data.*
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private fun demoAnalysis(): CanonicalExpenseAnalysis {
    val category = CanonicalExpenseCategoryChoice("demo-food","Τρόφιμα και καθημερινές αγορές",
        Json.parseToJsonElement("""{"id":"demo-food","kind":"expense","label":"Τρόφιμα και καθημερινές αγορές"}""").jsonObject,
        CanonicalExpenseClass.NEEDS)
    return CanonicalExpenseAnalysis(
        listOf(CanonicalExpenseAnalysisRow(CanonicalExpenseClass.NEEDS,145.20,0.1452),
            CanonicalExpenseAnalysisRow(CanonicalExpenseClass.WANTS,32.10,0.0321),
            CanonicalExpenseAnalysisRow(CanonicalExpenseClass.UNCLASSIFIED,-7.01,-0.00701)),
        emptyList(),1000.0,80.0,0.08,170.29,listOf(category),"2026-12","2026-12-09",true)
}

@PreviewTest
@Preview(name="expense_analysis_enabled_light",widthDp=412,heightDp=915,showBackground=true)
@Composable
fun ExpenseAnalysisEnabledLightScreenshot() {
    MyFinHubTheme(false) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ExpenseAnalysisCard(demoAnalysis(),true,onEdit={})
        }
    }
}

@PreviewTest
@Preview(name="expense_analysis_enabled_dark_large",widthDp=412,heightDp=1050,fontScale=1.5f,showBackground=true)
@Composable
fun ExpenseAnalysisEnabledDarkLargeScreenshot() {
    MyFinHubTheme(true) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ExpenseAnalysisCard(demoAnalysis(),true,onEdit={})
        }
    }
}

@PreviewTest
@Preview(name="expense_classification_choice_light",widthDp=412,heightDp=915,showBackground=true)
@Composable
fun ExpenseClassificationChoiceLightScreenshot() {
    MyFinHubTheme(false) {
        ClassificationChoiceDialog("Τρόφιμα και καθημερινές αγορές",CanonicalExpenseClass.NEEDS,
            "Χωρίς προεπιλογή","Η αλλαγή ισχύει μόνο στην αναλυτική προβολή.",{}, {})
    }
}

@PreviewTest
@Preview(name="expense_refund_choice_dark_large",widthDp=412,heightDp=915,fontScale=1.5f,showBackground=true)
@Composable
fun ExpenseRefundChoiceDarkLargeScreenshot() {
    MyFinHubTheme(true) {
        ClassificationChoiceDialog("Τρόφιμα και καθημερινές αγορές",CanonicalExpenseClass.WANTS,
            "Χωρίς ρητή ταξινόμηση",
            "Χωρίς ρητή επιλογή, η επιστροφή παραμένει μη ταξινομημένη. Επίλεξε τάξη μόνο εάν γνωρίζεις την αρχική δαπάνη.",{}, {})
    }
}
