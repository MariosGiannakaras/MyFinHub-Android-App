package app.myfinhub.android.feature.receipt

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "receipt_chooser_light", widthDp = 412, heightDp = 915)
@Composable
fun ReceiptChooserLight() = ReceiptChooserFixture(false)

@PreviewTest
@Preview(name = "receipt_chooser_dark", widthDp = 412, heightDp = 915)
@Composable
fun ReceiptChooserDark() = ReceiptChooserFixture(true)

@PreviewTest
@Preview(name = "receipt_chooser_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f)
@Composable
fun ReceiptChooserLargeFont() = ReceiptChooserFixture(false)

@PreviewTest
@Preview(name = "receipt_chooser_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f)
@Composable
fun ReceiptChooserDarkLargeFont() = ReceiptChooserFixture(true)

@Composable
private fun ReceiptChooserFixture(dark: Boolean) {
    MyFinHubTheme(darkTheme = dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(contentAlignment = Alignment.Center) {
                Surface(
                    modifier = Modifier.width(328.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(Modifier.padding(24.dp)) {
                        Text(
                            "Εισαγωγή απόδειξης ή SMS",
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )
                        ReceiptImportChoices({}, {}, {}, {}, {}, onReceiptInbox = {})
                    }
                }
            }
        }
    }
}
