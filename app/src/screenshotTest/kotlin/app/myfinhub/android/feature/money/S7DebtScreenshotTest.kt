package app.myfinhub.android.feature.money

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest

private fun s7DebtState() = MoneyUiState(
    loanOutstanding = 4_240.0,
    lendingReceivable = 310.0,
    aggregateCreditOutstanding = 875.40,
)

@Composable
private fun DebtFixture(dark: Boolean) {
    MyFinHubTheme(dark) {
        CanonicalWalletScreen(
            state = s7DebtState(),
            initiallyShowDebts = true,
            onOpenAccount = {},
            onOpenNetPosition = {},
            onOpenCard = {},
            onAddCard = {},
            onOpenLoans = {},
            onOpenLending = {},
            amountsVisibleOverride = true,
        )
    }
}

@PreviewTest
@Preview(name = "s7_debts_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun S7DebtsLight() = DebtFixture(false)

@PreviewTest
@Preview(name = "s7_debts_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun S7DebtsDark() = DebtFixture(true)

@PreviewTest
@Preview(name = "s7_debts_large", widthDp = 412, heightDp = 1100, fontScale = 1.5f, showBackground = true)
@Composable
fun S7DebtsLarge() = DebtFixture(false)

@Composable
private fun LendingArchiveFixture(dark: Boolean) {
    MyFinHubTheme(dark) {
        CanonicalLendingScreen(
            state = MoneyUiState(
                lendingReceivable = 110.0,
                lendingItems = listOf(
                    LendingItem("active", "Άννα", 30.0, ""),
                    LendingItem("archived", "Νίκος", 80.0, ""),
                ),
                archivedLendingPeople = setOf("Νίκος"),
                lendingHistory = listOf(
                    LendingHistoryItem("a", "Άννα", "2026-10-11", "lent", 30.0,
                        "Καταχώριση δανεικών", 30.0),
                ),
            ),
            onBack = {},
        )
    }
}

@PreviewTest
@Preview(name = "s7_lending_archive_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun S7LendingArchiveLight() = LendingArchiveFixture(false)

@PreviewTest
@Preview(name = "s7_lending_archive_large", widthDp = 412, heightDp = 1100, fontScale = 1.5f, showBackground = true)
@Composable
fun S7LendingArchiveLarge() = LendingArchiveFixture(true)

@PreviewTest
@Preview(name = "s7_archive_confirm_light", widthDp = 412, heightDp = 400, showBackground = true)
@Composable
fun S7ArchiveConfirmLight() {
    MyFinHubTheme(false) {
        app.myfinhub.android.designsystem.MyFinHubSectionCard {
            CanonicalLendingArchiveConfirmation("Νίκος", true, true, {}, {})
        }
    }
}

@PreviewTest
@Preview(name = "s7_archive_restore_large", widthDp = 412, heightDp = 600, fontScale = 1.5f, showBackground = true)
@Composable
fun S7ArchiveRestoreLarge() {
    MyFinHubTheme(true) {
        app.myfinhub.android.designsystem.MyFinHubSectionCard {
            CanonicalLendingArchiveConfirmation("Νίκος", false, true, {}, {})
        }
    }
}
