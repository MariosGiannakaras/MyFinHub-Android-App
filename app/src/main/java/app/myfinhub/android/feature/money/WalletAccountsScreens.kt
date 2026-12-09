package app.myfinhub.android.feature.money

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.myfinhub.android.core.ui.financialProviderForAccount
import app.myfinhub.android.designsystem.FinanceTone
import app.myfinhub.android.designsystem.MyFinHubAmountText
import app.myfinhub.android.designsystem.MyFinHubBackButton
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubFilterChip
import app.myfinhub.android.designsystem.MyFinHubIconBadge
import app.myfinhub.android.designsystem.MyFinHubIcons
import app.myfinhub.android.designsystem.MyFinHubPrimaryAction
import app.myfinhub.android.designsystem.MyFinHubProviderMark
import app.myfinhub.android.designsystem.MyFinHubCertifiedProviderMark
import app.myfinhub.android.designsystem.LocalFinancialProviderCatalog
import app.myfinhub.android.core.network.certifiedBrandAsset
import app.myfinhub.android.designsystem.MyFinHubScreenHeader
import app.myfinhub.android.designsystem.MyFinHubSectionCard
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.core.network.AccountMetadataRecord
import app.myfinhub.android.core.ui.AccountIbanRow
import app.myfinhub.android.core.ui.FinanceCacheNotice
import app.myfinhub.android.feature.utilities.AmountVisibilityPreference
import app.myfinhub.android.feature.money.InlineCreditCardWorkspace
import app.myfinhub.android.feature.utilities.AppAppearancePreference
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class WalletAccountGroup(val label: String) {
    DAILY("Καθημερινά"),
    SAVINGS("Αποταμίευση"),
    OTHER("Άλλοι λογαριασμοί"),
}

private enum class WalletSection(val label: String) {
    ACCOUNTS("Λογαριασμοί"),
    CARDS("Κάρτες"),
    DEBTS("Οφειλές"),
}

/** Same semantic account categories that drive the Web dashboard and saving eligibility. */
internal fun walletAccountGroup(account: MoneyAccount): WalletAccountGroup = when {
    account.canonicalKind == "savings" ||
        (account.canonicalKind == "bank" && account.bankAccountCategory == "savings") ||
        (account.bankAccountCategory == null && account.kind.contains("Αποταμί", ignoreCase = true)) ->
        WalletAccountGroup.SAVINGS
    account.excludeFromAvailable ||
        account.cashRole == "reserve" || account.cashType == "reserve" ||
        account.bankAccountCategory in setOf("term", "other") ->
        WalletAccountGroup.OTHER
    account.canonicalKind in setOf("bank", "cash") ||
        account.kind.contains("Τράπεζ", ignoreCase = true) ||
        account.kind.contains("Μετρη", ignoreCase = true) -> WalletAccountGroup.DAILY
    else -> WalletAccountGroup.OTHER
}

internal fun walletAccountsInGroup(state: MoneyUiState, group: WalletAccountGroup): List<MoneyAccount> =
    state.accounts.filter { walletAccountGroup(it) == group }

internal fun walletAvailableTotal(state: MoneyUiState): Double =
    walletAccountsInGroup(state, WalletAccountGroup.DAILY)
        .filterNot(MoneyAccount::excludeFromAvailable)
        .sumOf(MoneyAccount::balance)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanonicalWalletScreen(
    state: MoneyUiState,
    accountsRequest: Int = 0,
    initiallyShowCards: Boolean = false,
    initiallyShowDebts: Boolean = false,
    cardsOnly: Boolean = false,
    accountsOnly: Boolean = false,
    onBack: (() -> Unit)? = null,
    onOpenAccount: (String) -> Unit,
    onOpenNetPosition: () -> Unit,
    onOpenCard: (String) -> Unit,
    onAddCard: () -> Unit,
    cardSecretState: CardSecretUiState = CardSecretUiState.Hidden(),
    onCardActiveChanged: (String) -> Unit = {},
    onDeleteCard: (String) -> Unit = {},
    onRestoreCard: (String) -> Unit = {},
    onPayCreditCard: (String) -> Unit = {},
    onPayCreditStatement: ((String, String, Double) -> Unit)? = null,
    onAddCreditPurchase: (String) -> Unit = {},
    onOpenCreditActivity: (String) -> Unit = {},
    onOpenLoans: () -> Unit,
    onOpenLending: () -> Unit,
    amountsVisibleOverride: Boolean? = null,
    accountMetadata: Map<String, AccountMetadataRecord> = emptyMap(),
    accountMetadataLoaded: Boolean = false,
    fullActivityIdCounts: Map<String, Int>? = null,
    companionMode: Boolean = false,
    onOpenQuickEntry: () -> Unit = {},
    onAddDebitExpense: (String) -> Unit = {},
    transactionEntryEnabled: Boolean = true,
    financeCacheMode: Boolean = false,
    pendingFinanceChanges: Int = 0,
) {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.applicationContext.getSharedPreferences(AppAppearancePreference.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    var storedAmountsVisible by remember(context) { mutableStateOf(AmountVisibilityPreference.read(context)) }
    val amountsVisible = amountsVisibleOverride ?: storedAmountsVisible
    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AmountVisibilityPreference.KEY) storedAmountsVisible = AmountVisibilityPreference.read(context)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var selectedName by rememberSaveable(accountsRequest, initiallyShowCards, initiallyShowDebts) {
        mutableStateOf(
            when {
                initiallyShowDebts -> WalletSection.DEBTS.name
                initiallyShowCards -> WalletSection.CARDS.name
                else -> WalletSection.ACCOUNTS.name
            },
        )
    }
    val selected = when {
        cardsOnly -> WalletSection.CARDS
        accountsOnly -> WalletSection.ACCOUNTS
        else -> WalletSection.entries.firstOrNull { it.name == selectedName } ?: WalletSection.ACCOUNTS
    }
    var sectionSheetOpen by rememberSaveable { mutableStateOf(false) }
    var selectedCardId by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MyFinHubScreenHeader(
                title = when { cardsOnly -> "Κάρτες"; accountsOnly -> "Λογαριασμοί"; else -> "Πορτοφόλι" },
                navigation = if (accountsOnly) onBack?.let { back ->
                    { MyFinHubBackButton(back) }
                } else null,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("wallet_list"),
            contentPadding = PaddingValues(
                start = MyFinHubDesignMetrics.screenHorizontalPadding,
                top = padding.calculateTopPadding() + MyFinHubSpacing.xs,
                end = MyFinHubDesignMetrics.screenHorizontalPadding,
                bottom = MyFinHubDesignMetrics.productSnackbarBottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
        ) {
            if (financeCacheMode) {
                item("wallet-finance-cache") {
                    FinanceCacheNotice(
                        pendingFinanceChanges = pendingFinanceChanges,
                        modifier = Modifier.testTag("wallet_finance_cache_notice"),
                        dataWarning = "Οι συναλλαγές και οι οφειλές μπορεί να μην είναι ενημερωμένες.",
                    )
                }
            }
            if (!cardsOnly && !accountsOnly) {
                item("wallet-section-selector") {
                    WalletSectionSelector(
                        selected = selected,
                        onSelected = { section -> selectedName = section.name },
                        onOpenSheet = { sectionSheetOpen = true },
                    )
                }
            }
            when (selected) {
                WalletSection.ACCOUNTS -> walletAccountsContent(
                    state = state,
                    amountsVisible = amountsVisible,
                    onOpenAccount = onOpenAccount,
                    onOpenNetPosition = onOpenNetPosition,
                    showNetPosition = !accountsOnly,
                    accountMetadata = accountMetadata,
                    accountMetadataLoaded = accountMetadataLoaded,
                )
                WalletSection.CARDS -> walletCardsContent(
                    state = state,
                    cardSecretState = cardSecretState,
                    onCardActiveChanged = { id ->
                        selectedCardId = id
                        onCardActiveChanged(id)
                    },
                    selectedCardId = selectedCardId,
                    amountsVisible = amountsVisible,
                    onPayCreditCard = onPayCreditCard,
                    onPayCreditStatement = onPayCreditStatement,
                    onAddCreditPurchase = onAddCreditPurchase,
                    onOpenCreditActivity = onOpenCreditActivity,
                    fullActivityIdCounts = fullActivityIdCounts,
                    onOpenCard = onOpenCard,
                    onAddCard = onAddCard,
                    onDeleteCard = onDeleteCard,
                    onRestoreCard = onRestoreCard,
                    companionMode = companionMode,
                    onOpenQuickEntry = onOpenQuickEntry,
                    onAddDebitExpense = onAddDebitExpense,
                    transactionEntryEnabled = transactionEntryEnabled,
                )
                WalletSection.DEBTS -> walletDebtsContent(
                    state = state,
                    amountsVisible = amountsVisible,
                    onOpenCards = { selectedName = WalletSection.CARDS.name },
                    onOpenLoans = onOpenLoans,
                    onOpenLending = onOpenLending,
                )
            }
        }
    }

    if (sectionSheetOpen && !cardsOnly && !accountsOnly) {
        ModalBottomSheet(onDismissRequest = { sectionSheetOpen = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(
                    start = MyFinHubSpacing.lg,
                    end = MyFinHubSpacing.lg,
                    bottom = MyFinHubSpacing.xl,
                ),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                Text("Ενότητα πορτοφολιού", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                WalletSection.entries.forEach { section ->
                    val isCurrentSection = section == selected
                    Surface(
                        onClick = {
                            selectedName = section.name
                            sectionSheetOpen = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .semantics { this.selected = isCurrentSection },
                        shape = MaterialTheme.shapes.small,
                        color = if (isCurrentSection) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surface,
                    ) {
                        Row(
                            modifier = Modifier.padding(MyFinHubSpacing.md),
                            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(section.icon(), contentDescription = null)
                            Text(
                                section.label,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (isCurrentSection) {
                                Text(
                                    "Επιλεγμένο",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WalletSectionSelector(
    selected: WalletSection,
    onSelected: (WalletSection) -> Unit,
    onOpenSheet: () -> Unit,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    if (largeFont) {
        OutlinedButton(
            onClick = onOpenSheet,
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
        ) {
            Icon(selected.icon(), contentDescription = null)
            Spacer(Modifier.width(MyFinHubSpacing.xs))
            Text("Ενότητα: ${selected.label}")
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
        ) {
            WalletSection.entries.forEach { section ->
                MyFinHubFilterChip(
                    selected = section == selected,
                    onClick = { onSelected(section) },
                    label = section.label,
                    icon = section.icon(),
                    tone = FinanceTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun WalletSection.icon(): ImageVector = when (this) {
    WalletSection.ACCOUNTS -> MyFinHubIcons.Account
    WalletSection.CARDS -> MyFinHubIcons.Card
    WalletSection.DEBTS -> MyFinHubIcons.Plan
}

private fun LazyListScope.walletAccountsContent(
    state: MoneyUiState,
    amountsVisible: Boolean,
    onOpenAccount: (String) -> Unit,
    onOpenNetPosition: () -> Unit,
    showNetPosition: Boolean = true,
    accountMetadata: Map<String, AccountMetadataRecord>,
    accountMetadataLoaded: Boolean,
) {
    item("available-total") {
        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
            Text("Διαθέσιμα καθημερινά", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            MyFinHubAmountText(
                text = walletAmountText(walletAvailableTotal(state), amountsVisible),
                tone = if (walletAvailableTotal(state) >= 0.0) FinanceTone.Income else FinanceTone.Expense,
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                "Τραπεζικοί λογαριασμοί και μετρητά · η αποταμίευση εμφανίζεται ξεχωριστά",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (state.accounts.isEmpty()) {
        item("accounts-empty") {
            Text(
                "Δεν υπάρχουν διαθέσιμοι λογαριασμοί.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        val accountIdCounts = state.accounts.groupingBy { it.id }.eachCount()
        WalletAccountGroup.entries.forEach { group ->
            val accounts = walletAccountsInGroup(state, group)
            if (accounts.isNotEmpty()) {
                item("account-heading-${group.name}") {
                    Text(group.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                itemsIndexed(
                    accounts,
                    key = { index, account -> "account-${group.name}-$index-${account.id}" },
                ) { index, account ->
                    val unambiguousId = account.id.isNotBlank() &&
                        account.id == account.id.trim() && accountIdCounts[account.id] == 1
                    WalletAccountRow(
                        account = account,
                        amountsVisible = amountsVisible,
                        // A duplicated source ID must not display another account's IBAN.
                        ibanRecord = if (unambiguousId) accountMetadata[account.id] else null,
                        accountMetadataLoaded = accountMetadataLoaded && unambiguousId,
                        canOpen = unambiguousId,
                        onClick = { if (unambiguousId) onOpenAccount(account.id) },
                    )
                    if (!unambiguousId) {
                        Text(
                            "Μη μοναδική ή κενή ταυτότητα λογαριασμού · δεν είναι δυνατή η ασφαλής προβολή λεπτομερειών.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(bottom = MyFinHubSpacing.xs)
                                .testTag("wallet_account_identity_warning_${group.name}_$index"),
                        )
                    }
                }
            }
        }
    }

    if (showNetPosition) {
        item("net-position-link") {
            Surface(
                onClick = onOpenNetPosition,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    modifier = Modifier.padding(MyFinHubSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MyFinHubIconBadge(MyFinHubIcons.Money, FinanceTone.Neutral, null)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(state.financialPosition?.let(::financialPositionHeadline) ?: "Καθαρή θέση",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (state.financialPosition != null) "Περιουσία − τεκμηριωμένες υποχρεώσεις"
                            else "Λογαριασμοί + απαιτήσεις − δάνεια − πιστωτικό χρέος",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val position = state.financialPosition
                    if (position != null) {
                        MyFinHubAmountText(financialPositionAmount(position.amounts?.knownSubtotal, amountsVisible),
                            FinanceTone.Neutral)
                    } else MyFinHubAmountText(
                        walletAmountText(canonicalNetPosition(state), amountsVisible),
                        if (canonicalNetPosition(state) >= 0.0) FinanceTone.Income else FinanceTone.Expense,
                    )
                }
            }
        }
    }
}

@Composable
private fun WalletAccountRow(
    account: MoneyAccount,
    amountsVisible: Boolean,
    ibanRecord: AccountMetadataRecord?,
    accountMetadataLoaded: Boolean,
    canOpen: Boolean = true,
    onClick: () -> Unit,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    val amountText = walletAmountText(account.balance, amountsVisible)
    val tone = if (account.balance >= 0.0) FinanceTone.Income else FinanceTone.Expense
    Surface(
        onClick = onClick,
        enabled = canOpen,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = (if (amountsVisible) "${account.name}, $amountText"
                    else "${account.name}, ποσό κρυφό") +
                    if (canOpen) "" else ", μη διαθέσιμη ασφαλής προβολή"
            },
        color = MaterialTheme.colorScheme.background,
    ) {
        if (largeFont) {
            Column(
                modifier = Modifier.padding(vertical = MyFinHubSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                    verticalAlignment = Alignment.Top,
                ) {
                    WalletAccountMark(account)
                    Column(modifier = Modifier.weight(1f)) {
                        WalletAccountIdentity(account, Modifier.fillMaxWidth(), largeFont = true)
                        if (account.canonicalKind == "bank" || account.canonicalKind == "savings") {
                            AccountIbanRow(ibanRecord, accountMetadataLoaded, amountsVisible)
                        }
                    }
                }
                MyFinHubAmountText(amountText, tone, modifier = Modifier.align(Alignment.End))
            }
        } else {
            Row(
                modifier = Modifier.padding(vertical = MyFinHubSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WalletAccountMark(account)
                Column(modifier = Modifier.weight(1f)) {
                    WalletAccountIdentity(account, Modifier.fillMaxWidth(), largeFont = false)
                    if (account.canonicalKind == "bank" || account.canonicalKind == "savings") {
                        AccountIbanRow(ibanRecord, accountMetadataLoaded, amountsVisible)
                    }
                }
                MyFinHubAmountText(amountText, tone)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun WalletAccountIdentity(account: MoneyAccount, modifier: Modifier, largeFont: Boolean) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.micro)) {
        Text(
            account.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (largeFont) 2 else 1,
            overflow = if (largeFont) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
        Text(
            account.institution ?: account.kind,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (largeFont) 2 else 1,
            overflow = if (largeFont) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WalletAccountMark(account: MoneyAccount) {
    val record = LocalFinancialProviderCatalog.current.firstOrNull { it.id == account.providerId }
    val tone = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) "dark" else "light"
    val asset = record?.certifiedBrandAsset("logo", tone)
    if (record != null && asset != null) {
        MyFinHubCertifiedProviderMark(
            providerId = record.id, asset = asset,
            fallbackLabel = record.shortName,
            modifier = Modifier.size(40.dp),
            contentDescription = record.displayName,
        )
        return
    }
    val provider = financialProviderForAccount(account.id, account.institution ?: account.name, account.providerId)
    if (provider != null) {
        MyFinHubProviderMark(provider, modifier = Modifier.size(40.dp), contentDescription = provider.institutionLabel)
    } else {
        MyFinHubIconBadge(
            icon = when (walletAccountGroup(account)) {
                WalletAccountGroup.SAVINGS -> MyFinHubIcons.Savings
                WalletAccountGroup.DAILY -> if (account.kind.contains("Μετρη", ignoreCase = true)) MyFinHubIcons.Money else MyFinHubIcons.Account
                WalletAccountGroup.OTHER -> MyFinHubIcons.Account
            },
            tone = if (walletAccountGroup(account) == WalletAccountGroup.SAVINGS) FinanceTone.Savings else FinanceTone.Neutral,
            contentDescription = null,
        )
    }
}

@Composable
private fun CardCompanionEntryActions(
    card: MoneyCard?,
    onOpenQuickEntry: () -> Unit,
    onAddCreditPurchase: (String) -> Unit,
    onAddDebitExpense: (String) -> Unit,
    transactionEntryEnabled: Boolean,
    contextAction: @Composable () -> Unit = {},
) {
    val creditPurchase = canOpenCreditCardQuickEntry(card, payment = false)
    val debitExpense = canOpenDebitCardQuickEntry(card)
    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
        MyFinHubPrimaryAction(
            label = when {
                creditPurchase -> "Αγορά με πιστωτική"
                debitExpense -> "Έξοδο με χρεωστική"
                else -> "Γενική καταχώριση κίνησης"
            },
            icon = MyFinHubIcons.Add,
            onClick = {
                when {
                    card != null && creditPurchase -> onAddCreditPurchase(card.id)
                    card != null && debitExpense -> onAddDebitExpense(card.id)
                    else -> onOpenQuickEntry()
                }
            },
            enabled = transactionEntryEnabled,
            modifier = Modifier.fillMaxWidth().testTag("cards_primary_action"),
        )
        contextAction()
        if (creditPurchase || debitExpense) {
            TextButton(
                onClick = onOpenQuickEntry,
                enabled = transactionEntryEnabled,
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                    .testTag("cards_generic_transaction"),
            ) { Text("Γενική καταχώριση κίνησης") }
        }
    }
}

private fun LazyListScope.walletCardsContent(
    state: MoneyUiState,
    cardSecretState: CardSecretUiState,
    onCardActiveChanged: (String) -> Unit,
    selectedCardId: String?,
    amountsVisible: Boolean,
    onPayCreditCard: (String) -> Unit,
    onPayCreditStatement: ((String, String, Double) -> Unit)?,
    onAddCreditPurchase: (String) -> Unit,
    onOpenCreditActivity: (String) -> Unit,
    fullActivityIdCounts: Map<String, Int>?,
    onOpenCard: (String) -> Unit,
    onAddCard: () -> Unit,
    onDeleteCard: (String) -> Unit,
    onRestoreCard: (String) -> Unit,
    companionMode: Boolean,
    onOpenQuickEntry: () -> Unit,
    onAddDebitExpense: (String) -> Unit,
    transactionEntryEnabled: Boolean,
) {
    val allCardIdCounts = (state.cards + state.archivedCards)
        .groupingBy(MoneyCard::id).eachCount()
    val unsafeCardIds = (state.cards + state.archivedCards).filter { card ->
        card.id.isBlank() || card.id != card.id.trim() ||
            allCardIdCounts[card.id] != 1
    }.mapTo(mutableSetOf(), MoneyCard::id)
    // Archived records are ineligible for active actions but may be restored by unique ID.
    val unsafeActiveCardIds = unsafeCardIds + state.cards
        .filter { it.archivedAt != null }.map(MoneyCard::id)
    val displayedCard = if (selectedCardId == null) state.cards.firstOrNull()
        else state.cards.firstOrNull { it.id == selectedCardId }
    val contextualCard = displayedCard?.let { state.uniqueActiveCardForRoute(it.id) }
    if (!companionMode) item("cards-action") {
        if (state.cards.isEmpty()) {
            MyFinHubPrimaryAction(
                label = "Προσθήκη κάρτας",
                icon = MyFinHubIcons.Add,
                onClick = onAddCard,
                modifier = Modifier.fillMaxWidth().testTag("cards_primary_action"),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onAddCard,
                    modifier = Modifier
                        .testTag("cards_primary_action")
                        .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
                ) { Text("Νέα κάρτα") }
            }
        }
    }
    if (state.cards.isEmpty()) {
        item("cards-empty") {
            Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
                Text("Δεν υπάρχουν ενεργές κάρτες στο MyFinHub.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (companionMode) {
                    CardCompanionEntryActions(null, onOpenQuickEntry, onAddCreditPurchase,
                        onAddDebitExpense, transactionEntryEnabled)
                }
            }
        }
    } else {
        item("cards-stack") {
            CreditCardStack(
                cards = state.cards,
                secretState = cardSecretState,
                onActiveCardChanged = { cardId -> cardId?.let(onCardActiveChanged) },
                onOpenCard = onOpenCard,
                onDeleteCard = onDeleteCard,
                modifier = Modifier.fillMaxWidth(),
                allowArchive = !companionMode,
                unsafeCardIds = unsafeActiveCardIds,
            )
        }
        if (companionMode) {
            item("card-companion-summary") {
                val active = displayedCard
                if (active == null) {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
                        Text(
                            "Επίλεξε ενεργή κάρτα για ενέργειες κάρτας.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CardCompanionEntryActions(null, onOpenQuickEntry, onAddCreditPurchase,
                            onAddDebitExpense, transactionEntryEnabled)
                    }
                    return@item
                }
                val isCredit = canUseCreditCardActions(active)
                val creditSnapshot = if (isCredit) creditWorkspaceFinancialSnapshot(active) else null
                val safeCardIdentity = contextualCard != null
                MyFinHubSectionCard(
                    modifier = Modifier.fillMaxWidth().testTag("card_companion_summary"),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
                        Text("Επιλεγμένη κάρτα", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(active.nickname, style = MaterialTheme.typography.titleMedium)
                        if (!safeCardIdentity) {
                            Text(
                                "Μη μοναδική ή κενή ταυτότητα κάρτας · οι ενέργειες " +
                                    "είναι διαθέσιμες μόνο για μοναδική κάρτα.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("card_companion_identity_warning"),
                            )
                        }
                        if (isCredit) {
                            Text("Τρέχουσα οφειλή", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                creditSnapshot?.outstanding?.let { walletAmountText(it, amountsVisible) }
                                    ?: "Μη διαθέσιμο ποσό",
                                style = MaterialTheme.typography.titleLarge,
                            )
                        } else {
                            Text(
                                if (canOpenDebitCardQuickEntry(contextualCard))
                                    "Επίλεξε τον λογαριασμό χρέωσης στην καταχώριση εξόδου."
                                else
                                    "Οι αγορές χρεωστικής ή προπληρωμένης καταχωρίζονται ως κινήσεις λογαριασμού.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        CardCompanionEntryActions(contextualCard, onOpenQuickEntry, onAddCreditPurchase,
                            onAddDebitExpense, transactionEntryEnabled) {
                            if (isCredit) {
                                if (canOpenCreditCardQuickEntry(contextualCard, payment = true)) {
                                    FilledTonalButton(
                                        onClick = { onPayCreditCard(active.id) },
                                        enabled = transactionEntryEnabled,
                                        modifier = Modifier.fillMaxWidth()
                                            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                            .testTag("card_companion_payment"),
                                    ) { Text("Πληρωμή κάρτας") }
                                } else {
                                    if (safeCardIdentity) {
                                        Text(
                                            if (creditSnapshot?.outstanding == null)
                                                "Η οφειλή δεν είναι διαθέσιμη."
                                            else
                                                "Δεν υπάρχει οφειλή προς εξόφληση.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("card_companion_payment_unavailable_reason"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
        item("card-workspace") {
            val active = state.cards.firstOrNull { it.id == selectedCardId } ?: state.cards.first()
            if (active.id in unsafeActiveCardIds) {
                MyFinHubSectionCard(modifier = Modifier.fillMaxWidth()
                    .testTag("inline_credit_card_identity_warning")) {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                        Text(active.nickname, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Η ταυτότητα αυτής της κάρτας δεν είναι μοναδική ή είναι κενή. " +
                                "Οι αγορές, πληρωμές και σύνδεσμοι διαχείρισης " +
                                "δεν είναι διαθέσιμοι μέχρι να διορθωθούν τα δεδομένα.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            } else {
            InlineCreditCardWorkspace(
                card = active,
                statements = state.creditStatementsByCard[active.id].orEmpty(),
                amountsVisible = amountsVisible,
                onPayCard = { onPayCreditCard(active.id) },
                onPayStatement = onPayCreditStatement?.let { action ->
                    { statementId: String, remaining: Double ->
                        action(active.id, statementId, remaining)
                    }
                },
                fullStatementIdCounts = state.creditStatementSourceIdCounts,
                onAddPurchase = { onAddCreditPurchase(active.id) },
                onOpenActivity = onOpenCreditActivity,
                fullActivityIdCounts = fullActivityIdCounts,
                onOpenDetails = { onOpenCard(active.id) },
            )
            }
        }
        }
    }
    if (!companionMode && state.archivedCards.isNotEmpty()) {
        item("archived-card-heading") {
            Text(
                "Αρχειοθετημένες κάρτες",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        itemsIndexed(
            state.archivedCards,
            key = { index, card -> "archived-$index-${card.id}" },
        ) { index, card ->
            val restorable = card.id !in unsafeCardIds
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(vertical = MyFinHubSpacing.xs)
                    .testTag("archived_card_" + card.id),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                    Text(card.nickname, style = MaterialTheme.typography.titleMedium)
                    Text(
                        canonicalCardMaskedLastFour(card.last4)?.let { "${card.kind} · $it" } ?: card.kind,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { if (restorable) onRestoreCard(card.id) },
                        enabled = restorable,
                        modifier = Modifier
                            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("restore_archived_card_" + card.id),
                    ) { Text("Επαναφορά") }
                    if (!restorable) {
                        Text(
                            "Μη μοναδική ή κενή ταυτότητα κάρτας · η επαναφορά δεν είναι διαθέσιμη.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("archived_card_identity_warning_$index"),
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private fun LazyListScope.walletDebtsContent(
    state: MoneyUiState,
    amountsVisible: Boolean,
    onOpenCards: () -> Unit,
    onOpenLoans: () -> Unit,
    onOpenLending: () -> Unit,
) {
    item("debt-credit") {
        WalletAggregateRow(
            title = "Πιστωτικό χρέος",
            subtitle = if (state.aggregateCreditOutstanding != null) "Συνολικό υπόλοιπο · περιλαμβάνει και μη ενεργές κάρτες" else "Μερική εικόνα από διαθέσιμες πιστωτικές",
            amount = canonicalCreditOutstanding(state),
            amountsVisible = amountsVisible,
            onClick = onOpenCards,
        )
    }
    item("debt-loans") {
        WalletAggregateRow(
            title = "Δάνεια",
            subtitle = if (state.loans.isEmpty()) "Συνολικό υπόλοιπο · χωρίς αναλυτικές εγγραφές" else "${state.loans.size} διαθέσιμες εγγραφές",
            amount = state.loanOutstanding,
            amountsVisible = amountsVisible,
            onClick = onOpenLoans,
        )
    }
    item("debt-receivables") {
        WalletAggregateRow(
            title = "Απαιτήσεις",
            subtitle = if (state.lendingItems.isEmpty()) "Συνολικό ποσό · χωρίς αναλυτικές εγγραφές" else "${state.lendingItems.size} διαθέσιμες εγγραφές",
            amount = state.lendingReceivable,
            amountsVisible = amountsVisible,
            onClick = onOpenLending,
            receivable = true,
        )
    }
    item("debt-note") {
        Text(
            "Όπου δεν υπάρχουν αναλυτικές εγγραφές, εμφανίζεται το διαθέσιμο συνολικό ποσό χωρίς να υπονοείται μηδενική οφειλή ή απαίτηση.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WalletAggregateRow(
    title: String,
    subtitle: String,
    amount: Double,
    amountsVisible: Boolean,
    onClick: () -> Unit,
    receivable: Boolean = false,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
        if (largeFont) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = MyFinHubSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                    verticalAlignment = Alignment.Top,
                ) {
                    MyFinHubIconBadge(if (receivable) MyFinHubIcons.Income else MyFinHubIcons.Plan, FinanceTone.Neutral, null)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                MyFinHubAmountText(
                    walletAmountText(amount, amountsVisible),
                    FinanceTone.Neutral,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        } else {
            Row(
                modifier = Modifier.padding(vertical = MyFinHubSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MyFinHubIconBadge(if (receivable) MyFinHubIcons.Income else MyFinHubIcons.Plan, FinanceTone.Neutral, null)
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MyFinHubAmountText(walletAmountText(amount, amountsVisible), FinanceTone.Neutral)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun CanonicalNetPositionScreen(
    state: MoneyUiState,
    onBack: () -> Unit,
    amountsVisibleOverride: Boolean? = null,
) {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.applicationContext.getSharedPreferences(AppAppearancePreference.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    var storedAmountsVisible by remember(context) { mutableStateOf(AmountVisibilityPreference.read(context)) }
    val amountsVisible = amountsVisibleOverride ?: storedAmountsVisible
    var calculationExpanded by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AmountVisibilityPreference.KEY) storedAmountsVisible = AmountVisibilityPreference.read(context)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val accountAssets = state.accounts.sumOf(MoneyAccount::balance)
    val creditDebt = canonicalCreditOutstanding(state)
    val net = canonicalNetPosition(state)
    val partialCredit = state.aggregateCreditOutstanding == null

    Scaffold(
        topBar = {
            MyFinHubScreenHeader(
                title = "Καθαρή θέση",
                subtitle = state.asOfDate?.let { "Εικόνα έως ${formatWalletDate(it)}" }
                    ?: "Τελευταία διαθέσιμη canonical εικόνα",
                navigation = { MyFinHubBackButton(onBack) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = MyFinHubDesignMetrics.screenHorizontalPadding,
                top = padding.calculateTopPadding() + MyFinHubSpacing.xs,
                end = MyFinHubDesignMetrics.screenHorizontalPadding,
                bottom = MyFinHubDesignMetrics.navigationContentBottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
        ) {
            val position = state.financialPosition
            if (position != null) {
                item("financial-position") { FinancialPositionCard(position, amountsVisible) }
                return@LazyColumn
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                    Text("Σύνολο", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    MyFinHubAmountText(
                        walletAmountText(net, amountsVisible),
                        if (net >= 0.0) FinanceTone.Income else FinanceTone.Expense,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        "Λογαριασμοί + απαιτήσεις − δάνεια − πιστωτικό χρέος",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { Text("Περιουσιακά στοιχεία", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item { NetPositionRow("Λογαριασμοί", accountAssets, amountsVisible) }
            item { NetPositionRow("Απαιτήσεις", state.lendingReceivable, amountsVisible) }
            item { Text("Υποχρεώσεις", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item { NetPositionRow("Δάνεια", state.loanOutstanding, amountsVisible, liability = true) }
            item {
                NetPositionRow(
                    title = "Πιστωτικό χρέος",
                    amount = creditDebt,
                    amountsVisible = amountsVisible,
                    liability = true,
                    note = if (partialCredit) "Μερική εικόνα από ενεργές κάρτες" else "Περιλαμβάνει canonical χρέος ανεξάρτητα από ορατές ενεργές κάρτες",
                )
            }
            item {
                TextButton(onClick = { calculationExpanded = !calculationExpanded }) {
                    Text(if (calculationExpanded) "Απόκρυψη υπολογισμού" else "Προβολή υπολογισμού")
                }
            }
            if (calculationExpanded) {
                item {
                    MyFinHubSectionCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                            Text("Υπολογισμός", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Λογαριασμοί: ${walletAmountText(accountAssets, amountsVisible)}")
                            Text("+ Απαιτήσεις: ${walletAmountText(state.lendingReceivable, amountsVisible)}")
                            Text("− Δάνεια: ${walletAmountText(state.loanOutstanding, amountsVisible)}")
                            Text("− Πιστωτικό χρέος: ${walletAmountText(creditDebt, amountsVisible)}")
                            HorizontalDivider()
                            Text("= ${walletAmountText(net, amountsVisible)}", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetPositionRow(
    title: String,
    amount: Double,
    amountsVisible: Boolean,
    liability: Boolean = false,
    note: String? = null,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    val amountText = walletAmountText(amount, amountsVisible)
    if (largeFont) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = MyFinHubSpacing.xs), verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            MyFinHubAmountText(amountText, FinanceTone.Neutral, modifier = Modifier.align(Alignment.End))
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = MyFinHubSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            MyFinHubAmountText(amountText, FinanceTone.Neutral)
        }
    }
    if (liability) {
        Text(
            "Υποχρέωση",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private fun walletAmountText(value: Double, visible: Boolean): String =
    if (visible) NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR")).format(value) else "•••• €"

private fun formatWalletDate(raw: String): String = runCatching {
    LocalDate.parse(raw.take(10))
        .format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("el-GR")))
}.getOrDefault(raw)
