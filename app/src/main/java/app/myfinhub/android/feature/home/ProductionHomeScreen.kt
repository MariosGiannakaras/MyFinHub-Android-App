package app.myfinhub.android.feature.home

import android.content.Context
import app.myfinhub.android.core.ui.AccountIbanRow
import app.myfinhub.android.core.ui.FinanceCacheNotice
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.myfinhub.android.core.ui.financialProviderForAccount
import app.myfinhub.android.core.network.AccountMetadataRecord
import app.myfinhub.android.core.ui.FinancialProvider
import androidx.compose.foundation.shape.RoundedCornerShape
import app.myfinhub.android.designsystem.FinanceTone
import app.myfinhub.android.designsystem.MyFinHubAmountText
import app.myfinhub.android.designsystem.MyFinHubBrandMark
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubPalette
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
import app.myfinhub.android.feature.utilities.AmountVisibilityPreference
import app.myfinhub.android.feature.utilities.AppAppearancePreference
import java.text.NumberFormat
import java.util.Locale

/** Production Home: one usable-money figure, one primary action and only immediate context. */
@Composable
fun ProductionHomeScreen(
    state: HomeUiState,
    @Suppress("UNUSED_PARAMETER") onAction: (HomeAction) -> Unit,
    onOpenAttention: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenQuickEntry: () -> Unit,
    onAccountQuickEntry: ((String, HomePrimaryRole) -> Unit)? = null,
    onAccountTransactions: ((String) -> Unit)? = null,
    onOpenAccount: (String) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenAllAccounts: () -> Unit = {},
    onOpenRecent: (String) -> Unit = {},
    amountsVisibleOverride: Boolean? = null,
    accountMetadata: Map<String, AccountMetadataRecord> = emptyMap(),
    accountMetadataLoaded: Boolean = false,
    canOpenRecent: (String) -> Boolean = { true },
    /** Set only for canonical finance data rendered without a freshly accepted server read. */
    financeCacheMode: Boolean = false,
    pendingFinanceChanges: Int = 0,
    pendingBankSmsCount: Int = 0,
    onOpenBankSms: (() -> Unit)? = null,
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

    val primaryAccounts = homePrimaryAccounts(state.accounts)
    // Select only the FIRST source row for each primary role. Filtering by account
    // ID would silently hide imported rows sharing an ID with a primary account.
    val primarySourceOrdinals = HomePrimaryRole.entries.mapNotNull { role ->
        state.accounts.indexOfFirst { it.primaryRole == role }.takeIf { it >= 0 }
    }.toSet()
    val secondaryAccounts = state.accounts.filterIndexed { index, _ ->
        index !in primarySourceOrdinals
    }
    val visibleIdCounts = state.accounts.groupingBy(HomeAccount::id).eachCount()
    val sourceIdCounts = state.accountSourceIdCounts ?: visibleIdCounts
    val canAddressAccount: (String) -> Boolean = { id ->
        id.isNotBlank() && id == id.trim() &&
            visibleIdCounts[id] == 1 && sourceIdCounts[id] == 1
    }

    var attentionExpanded by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MyFinHubScreenHeader(
                title = "MyFinHub",
                navigation = { MyFinHubBrandMark() },
                trailing = {
                    IconButton(
                        onClick = { AmountVisibilityPreference.write(context, !amountsVisible) },
                        modifier = Modifier.size(MyFinHubDesignMetrics.minimumTouchTarget),
                    ) {
                        Icon(
                            imageVector = if (amountsVisible) MyFinHubIcons.VisibilityOff else MyFinHubIcons.Visibility,
                            contentDescription = if (amountsVisible) "Απόκρυψη ποσών" else "Εμφάνιση ποσών",
                            modifier = Modifier.size(MyFinHubDesignMetrics.standardIconSize),
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("home_settings"),
                    ) {
                        Icon(
                            imageVector = MyFinHubIcons.Settings,
                            contentDescription = "Ρυθμίσεις",
                            modifier = Modifier.size(MyFinHubDesignMetrics.standardIconSize),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("home_list"),
            contentPadding = PaddingValues(
                start = MyFinHubDesignMetrics.screenHorizontalPadding,
                top = MyFinHubSpacing.xs,
                end = MyFinHubDesignMetrics.screenHorizontalPadding,
                bottom = MyFinHubDesignMetrics.productSnackbarBottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
        ) {
            if (financeCacheMode) {
                item(key = "home-finance-cache") {
                    FinanceCacheNotice(
                        pendingFinanceChanges = pendingFinanceChanges,
                        modifier = Modifier.testTag("home_finance_cache_notice"),
                    )
                }
            }
            item {
                HomeAvailableSummary(
                    amount = state.liquidTotal,
                    amountsVisible = amountsVisible,
                    onOpenQuickEntry = onOpenQuickEntry,
                )
            }
            if (pendingBankSmsCount > 0 && onOpenBankSms != null) {
                item(key = "home-bank-sms") {
                    TextButton(
                        onClick = onOpenBankSms,
                        modifier = Modifier.fillMaxWidth().testTag("home_bank_sms_pending"),
                    ) { Text("Τραπεζικά SMS προς έλεγχο · $pendingBankSmsCount") }
                }
            }
            if (state.attentionItems.isNotEmpty()) {
                item(key = "home-attention") {
                    HomeAttentionSection(
                        items = state.attentionItems,
                        expanded = attentionExpanded,
                        onToggle = { attentionExpanded = !attentionExpanded },
                        canOpen = { state.uniqueAttention(it) != null },
                        onOpen = onOpenAttention,
                    )
                }
                if (attentionExpanded) {
                    items(
                        count = state.attentionItems.size - 1,
                        key = { index -> "home-attention-extra-${index + 1}" },
                    ) { index ->
                        val row = state.attentionItems[index + 1]
                        HomeAttentionRow(
                            item = row,
                            canOpen = state.uniqueAttention(row.id) != null,
                            rowTag = "home_attention_row_${index + 1}",
                            onOpen = { if (state.uniqueAttention(row.id) != null) onOpenAttention(row.id) },
                        )
                    }
                }
            }
            item {
                HomePrimaryAccountsSection(
                    accounts = primaryAccounts,
                    canAddressAccount = canAddressAccount,
                    amountsVisible = amountsVisible,
                    accountMetadata = accountMetadata,
                    accountMetadataLoaded = accountMetadataLoaded,
                    onOpenAccount = onOpenAccount,
                    onQuickEntry = onOpenQuickEntry,
                    onAccountQuickEntry = onAccountQuickEntry,
                    onAccountTransactions = onAccountTransactions,
                )
            }
            if (state.recentItems.isNotEmpty()) {
                item(key = "home-recent") {
                    HomeRecentSection(
                        items = state.recentItems.take(4),
                        amountsVisible = amountsVisible,
                        onOpen = onOpenRecent,
                        canOpen = canOpenRecent,
                    )
                }
            }
            if (secondaryAccounts.isNotEmpty()) {
                item {
                    HomeSecondaryAccountsSection(
                        accounts = secondaryAccounts,
                        canAddressAccount = canAddressAccount,
                        amountsVisible = amountsVisible,
                        onOpenAccount = onOpenAccount,
                    )
                }
            }
        }
    }
}

internal fun homePrimaryAccounts(accounts: List<HomeAccount>): List<HomeAccount> {
    return HomePrimaryRole.entries.mapNotNull { role ->
        accounts.firstOrNull { it.primaryRole == role }
    }
}

@Composable
private fun HomeAvailableSummary(
    amount: Double,
    amountsVisible: Boolean,
    onOpenQuickEntry: () -> Unit,
) {
    // One recognizable overview, separate from the required individual Web-style account cards.
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("home_available_overview"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(MyFinHubDesignMetrics.cardContentPadding),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
        ) {
            Text(
                text = "Διαθέσιμα τώρα",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            MyFinHubAmountText(
                text = if (amountsVisible) formatHomeEuro(amount) else "•••• €",
                tone = if (amount >= 0.0) FinanceTone.Income else FinanceTone.Expense,
                style = MaterialTheme.typography.displaySmall,
            )
            Text(
                text = "Μετρητά και μισθοδοσία",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (amountsVisible && amount.isFinite() && amount < 0.0) {
                Text(
                    "Το άθροισμα των καθημερινών υπολοίπων είναι αρνητικό.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MyFinHubPrimaryAction(
                label = "Νέα κίνηση",
                icon = MyFinHubIcons.Add,
                onClick = onOpenQuickEntry,
                modifier = Modifier.fillMaxWidth().testTag("home_global_quick_entry"),
            )
        }
    }
}

@Composable
private fun HomeRecentSection(
    items: List<HomeRecentItem>,
    amountsVisible: Boolean,
    onOpen: (String) -> Unit,
    canOpen: (String) -> Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
        Text(
            "Πρόσφατες κινήσεις",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Column(modifier = Modifier.fillMaxWidth().testTag("home_recent_summary")) {
            Column {
                items.forEachIndexed { index, item ->
                    val largeFont = LocalDensity.current.fontScale >= 1.3f
                    val amountTone = when (item.tone) {
                        HomeRecentTone.INCOME -> FinanceTone.Income
                        HomeRecentTone.EXPENSE -> FinanceTone.Expense
                        HomeRecentTone.TRANSFER -> FinanceTone.Transfer
                    }
                    val recentIdentity: @Composable (Modifier) -> Unit = { modifier ->
                        Column(modifier = modifier) {
                            Text(
                                item.title,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = if (largeFont) 3 else 2,
                            )
                            Text(
                                item.dateLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            item.reviewedClassificationLabel?.let { classification ->
                                Text(classification, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            item.personalShare?.let { share ->
                                Text(
                                    "Προσωπικό: " + if (amountsVisible) formatHomeEuro(share) else "•••• €",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("home_shared_personal_${item.id}"),
                                )
                            }
                        }
                    }
                    val recentAmount: @Composable () -> Unit = {
                        Column(horizontalAlignment = Alignment.End) {
                            if (item.personalShare != null) Text("Σύνολο πληρωμής",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            MyFinHubAmountText(
                                text = if (amountsVisible) formatHomeEuro(item.amount) else "•••• €",
                                tone = amountTone,
                            )
                        }
                    }
                    Surface(
                        onClick = { onOpen(item.id) },
                        enabled = canOpen(item.id),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("home_recent_${item.id}"),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        if (largeFont) {
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = MyFinHubDesignMetrics.rowHorizontalPadding,
                                    vertical = MyFinHubDesignMetrics.rowVerticalPadding,
                                ),
                                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                            ) {
                                recentIdentity(Modifier.fillMaxWidth())
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) { recentAmount() }
                            }
                        } else {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = MyFinHubDesignMetrics.rowHorizontalPadding,
                                    vertical = MyFinHubDesignMetrics.rowVerticalPadding,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                recentIdentity(Modifier.weight(1f))
                                recentAmount()
                            }
                        }
                    }
                    if (index != items.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeAttentionSection(
    items: List<HomeAttentionItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
    canOpen: (String) -> Boolean,
    onOpen: (String) -> Unit,
) {
    // All obligations are discoverable; the extra rows are separate lazy items.
    // The control stays just below the first obligation when expanded.
    val first = items.first()
    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
        Text(
            text = "Χρειάζεται προσοχή · ${items.size}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        HomeAttentionRow(
            item = first,
            canOpen = canOpen(first.id),
            rowTag = "home_attention_row_0",
            onOpen = { if (canOpen(first.id)) onOpen(first.id) },
        )
        if (items.size > 1) {
            TextButton(
                onClick = onToggle,
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                    .semantics { stateDescription = if (expanded) "Αναπτυγμένη" else "Συμπτυγμένη" }
                    .testTag(if (expanded) "home_attention_collapse" else "home_attention_show_more"),
            ) {
                Text(if (expanded) "Σύμπτυξη εκκρεμοτήτων"
                     else "Όλες οι εκκρεμότητες · ${items.size - 1} ακόμη")
            }
        }
    }
}

@Composable
private fun HomeAttentionRow(
    item: HomeAttentionItem,
    canOpen: Boolean,
    rowTag: String,
    onOpen: () -> Unit,
) {
    val tone = if (item.tone == HomeAttentionTone.URGENT) FinanceTone.Attention else FinanceTone.Neutral
    Surface(
        onClick = onOpen,
        enabled = canOpen,
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
            .testTag(rowTag),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = MyFinHubDesignMetrics.rowHorizontalPadding,
                vertical = MyFinHubDesignMetrics.rowVerticalPadding,
            ),
            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            MyFinHubIconBadge(
                icon = MyFinHubIcons.Attention,
                tone = tone,
                contentDescription = null,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
            ) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    item.dueDateLabel?.takeIf(String::isNotBlank)?.let { "Προθεσμία: $it" }
                        ?: item.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!canOpen) {
                    Text(
                        "Μη έγκυρη ή διπλή ταυτότητα υποχρέωσης · δεν ανοίγει.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    item.dueLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (item.tone == HomeAttentionTone.URGENT) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (canOpen) {
                Icon(
                    imageVector = MyFinHubIcons.ChevronDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MyFinHubDesignMetrics.compactIconSize)
                        .rotate(-90f).align(Alignment.CenterVertically),
                )
            }
        }
    }
}

@Composable
private fun HomePrimaryAccountsSection(
    accounts: List<HomeAccount>,
    canAddressAccount: (String) -> Boolean,
    amountsVisible: Boolean,
    accountMetadata: Map<String, AccountMetadataRecord>,
    accountMetadataLoaded: Boolean,
    onOpenAccount: (String) -> Unit,
    onQuickEntry: () -> Unit,
    onAccountQuickEntry: ((String, HomePrimaryRole) -> Unit)?,
    onAccountTransactions: ((String) -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
        Text("Κύριοι λογαριασμοί", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        HomePrimaryRole.entries.forEach { role ->
            val account = accounts.firstOrNull { it.primaryRole == role }
            if (account == null) {
                MyFinHubSectionCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                        Text(when (role) {
                            HomePrimaryRole.CASH -> "Μετρητά"
                            HomePrimaryRole.PAYROLL -> "Μισθοδοσίας"
                            HomePrimaryRole.SAVINGS -> "Αποταμιευτικός"
                        }, style = MaterialTheme.typography.titleMedium)
                        Text("Δεν έχει οριστεί αντίστοιχος λογαριασμός.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                val unambiguousId = canAddressAccount(account.id)
                HomePrimaryAccountCard(
                    account = account,
                    amountsVisible = amountsVisible,
                    canAddressAccount = unambiguousId,
                    ibanRecord = if (unambiguousId) accountMetadata[account.id] else null,
                    accountMetadataLoaded = accountMetadataLoaded && unambiguousId,
                    onQuickEntry = {
                        if (onAccountQuickEntry != null) onAccountQuickEntry(account.id, role)
                        else onQuickEntry()
                    },
                    onTransactions = {
                        if (onAccountTransactions != null) onAccountTransactions(account.id)
                        else onOpenAccount(account.id)
                    },
                )
            }
        }
    }
}

/** Chart labels must not claim a previous-month segment when the source has no month boundary. */
internal fun homeHistoryPeriodCaption(account: HomeAccount): String {
    val hasMonthBoundary = account.monthBoundaryIndex > 0 &&
        account.monthBoundaryIndex < account.balanceTrend.lastIndex
    return if (hasMonthBoundary) "Προηγ. μήνας · Τρέχων μήνας" else "Ιστορικό υπολοίπου"
}

/** The legend must agree with the chart: far-away goals are not drawn as target lines. */
internal fun homeVisibleChartTarget(account: HomeAccount): Double? {
    val values = account.balanceTrend
    val current = if (values.size > 1) values else listOf(
        values.firstOrNull() ?: account.balance, values.firstOrNull() ?: account.balance,
    )
    val original = current + account.previousMonthTrend
    val low = original.minOrNull() ?: 0.0
    val high = original.maxOrNull() ?: 0.0
    val span = maxOf(1.0, high - low)
    val allowance = maxOf(span * 2.5, maxOf(kotlin.math.abs(low), kotlin.math.abs(high), 1.0) * .08)
    return account.savingsTarget?.takeIf {
        it.isFinite() && it >= low - allowance && it <= high + allowance
    }
}

/** Accessibility describes available chart context, never a sensitive balance or numeric target. */
internal fun homeHistoryAccessibilityDescription(account: HomeAccount): String {
    val hasMonthBoundary = account.monthBoundaryIndex > 0 &&
        account.monthBoundaryIndex < account.balanceTrend.lastIndex
    val period = if (hasMonthBoundary) "προηγούμενος και τρέχων μήνας" else "διαθέσιμο ιστορικό"
    val comparison = if (account.previousMonthTrend.size > 1)
        ", σύγκριση με προηγούμενο μήνα" else ""
    return "Εξέλιξη υπολοίπου ${account.name}: ${period}${comparison}"
}


@Composable
private fun homeHistoryComparisonColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() > .5f) Color(0xFF5B7CAC)
    else Color(0xFFA9C5FF)

/** Only label a comparison or target when the corresponding chart line exists. */
@Composable
private fun HomeSavingsChartLegend(account: HomeAccount, mainColor: Color) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("home_savings_legend"),
        horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
    ) {
        HomeChartLegendMarker("Ιστορικό", mainColor)
        if (account.previousMonthTrend.size > 1) {
            HomeChartLegendMarker("Σύγκριση προηγ. μήνα", homeHistoryComparisonColor())
        }
        if (homeVisibleChartTarget(account) != null) {
            HomeChartLegendMarker("Στόχος", mainColor, dashed = true)
        }
    }
}

@Composable
private fun HomeChartLegendMarker(label: String, color: Color, dashed: Boolean = false) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(width = 18.dp, height = 8.dp)) {
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(0f, size.height / 2f),
                end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2f),
                strokeWidth = 2.dp.toPx(),
                pathEffect = if (dashed) PathEffect.dashPathEffect(
                    floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
                ) else null,
            )
        }
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Chart strokes keep their existing brand colors; small text needs its own contrast. */
internal fun homeAccountDeltaTextColor(role: HomePrimaryRole?, dark: Boolean): Color = when (role) {
    HomePrimaryRole.SAVINGS -> if (dark) Color(0xFF90B4FF) else Color(0xFF2463F4)
    HomePrimaryRole.PAYROLL -> if (dark) Color(0xFFC9A5FF) else Color(0xFF7541B5)
    else -> if (dark) MyFinHubPalette.darkPositive else MyFinHubPalette.lightPositive
}

@Composable
private fun HomePrimaryAccountCard(
    account: HomeAccount,
    amountsVisible: Boolean,
    canAddressAccount: Boolean,
    ibanRecord: AccountMetadataRecord?,
    accountMetadataLoaded: Boolean,
    onQuickEntry: () -> Unit,
    onTransactions: () -> Unit,
) {
    val savings = account.primaryRole == HomePrimaryRole.SAVINGS
    val delta = account.balanceChange30d
    val color = when {
        savings -> Color(0xFF2463F4)
        account.primaryRole == HomePrimaryRole.PAYROLL -> Color(0xFFA15CFF)
        else -> Color(0xFF31C77B)
    }
    val deltaTextColor = if ((delta ?: 0.0) < -.005) MaterialTheme.colorScheme.error
        else homeAccountDeltaTextColor(account.primaryRole, MaterialTheme.colorScheme.surface.luminance() < .5f)
    MyFinHubSectionCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
            val deltaLabel = delta?.let { change ->
                val arrow = if (change > .005) "↑" else if (change < -.005) "↓" else "→"
                val prefix = if (change > .005) "+" else if (change < -.005) "−" else ""
                "30ημ. $arrow " +
                    if (amountsVisible) prefix + formatHomeEuro(kotlin.math.abs(change)) else "•••• €"
            }
            val enlarged = LocalDensity.current.fontScale >= 1.3f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                verticalAlignment = Alignment.Top,
            ) {
                HomeAccountIdentityMark(account)
                Column(modifier = Modifier.weight(1f)) {
                    if (account.primaryRole == HomePrimaryRole.CASH) {
                        // Web renders one cash label followed by the wallet context;
                        // HomeAccountIdentity would duplicate "Μετρητά" here.
                        Text(account.name, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                        Text("Πορτοφόλι", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        HomeAccountIdentity(account, Modifier.fillMaxWidth())
                        AccountIbanRow(ibanRecord, accountMetadataLoaded, amountsVisible)
                    }
                }
                if (!enlarged && deltaLabel != null) {
                    Text(deltaLabel, style = MaterialTheme.typography.labelSmall,
                        color = deltaTextColor,
                        modifier = Modifier.testTag("home_account_delta_${account.id}")
                            .semantics {
                                contentDescription = if (amountsVisible) "Μεταβολή 30 ημερών: $deltaLabel"
                                    else "Μεταβολή 30 ημερών: κρυφό ποσό"
                            })
                }
            }
            if (enlarged && deltaLabel != null) {
                Text(deltaLabel, style = MaterialTheme.typography.labelMedium,
                    color = deltaTextColor,
                    modifier = Modifier.testTag("home_account_delta_${account.id}")
                        .semantics {
                            contentDescription = if (amountsVisible) "Μεταβολή 30 ημερών: $deltaLabel"
                                else "Μεταβολή 30 ημερών: κρυφό ποσό"
                        })
            }
            // At enlarged fonts, avoid overlaying the amount on top of the history curve.
            // Keep the same real Web-style chart and masked amount in both layouts.
            val balanceLabel = if (amountsVisible) formatHomeEuro(account.balance) else "•••• €"
            if (enlarged) {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                    Text(
                        balanceLabel,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                    HomeAccountTrendChart(account = account, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().height(83.dp)) {
                    HomeAccountTrendChart(
                        account = account,
                        modifier = Modifier.fillMaxWidth(.67f).align(Alignment.BottomEnd),
                    )
                    Text(
                        balanceLabel,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                }
            }
            if (savings) {
                Text(
                    homeHistoryPeriodCaption(account),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HomeSavingsChartLegend(account, color)
                Text(
                    text = when {
                        account.savingsTarget != null ->
                            "Στόχος " + if (amountsVisible) formatHomeEuro(account.savingsTarget) else "•••• €"
                        account.savingsTargetRate != null ->
                            "Στόχος ${(account.savingsTargetRate * 100).toInt()}% εσόδων"
                        else -> "Δεν έχει οριστεί στόχος"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    homeHistoryPeriodCaption(account),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!canAddressAccount) {
                Text(
                    "Μη μοναδική ή κενή ταυτότητα · οι ενέργειες λογαριασμού δεν είναι διαθέσιμες.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("home_primary_account_identity_warning_${account.primaryRole}"),
                )
            }
            val quickEntryAction: @Composable (Modifier) -> Unit = { modifier ->
                TextButton(
                    onClick = onQuickEntry,
                    enabled = canAddressAccount,
                    modifier = modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                        .testTag("home_account_quick_entry_${account.id}")
                        .semantics {
                            contentDescription = if (savings) "Μεταφορά για ${account.name}"
                                else "Νέα κίνηση για ${account.name}"
                        },
                ) { Text(if (savings) "Μεταφορά" else "Νέα κίνηση") }
            }
            val transactionsAction: @Composable (Modifier) -> Unit = { modifier ->
                TextButton(
                    onClick = onTransactions,
                    enabled = canAddressAccount,
                    modifier = modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
                ) { Text("Συναλλαγές") }
            }
            if (enlarged) {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                    quickEntryAction(Modifier.fillMaxWidth())
                    transactionsAction(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                ) {
                    quickEntryAction(Modifier.weight(1f))
                    transactionsAction(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun HomeAccountTrendChart(account: HomeAccount, modifier: Modifier = Modifier) {
    val mainColor = when (account.primaryRole) {
        HomePrimaryRole.CASH -> Color(0xFF31C77B)
        HomePrimaryRole.PAYROLL -> Color(0xFFA15CFF)
        HomePrimaryRole.SAVINGS, null -> Color(0xFF2463F4)
    }
    val comparisonColor = homeHistoryComparisonColor()
    val values = account.balanceTrend
    val comparison = account.previousMonthTrend
    Canvas(
        modifier = modifier.height(83.dp)
            .testTag("home_account_history_${account.id}")
            .semantics { contentDescription = homeHistoryAccessibilityDescription(account) },
    ) {
        val current = if (values.size > 1) values else listOf(values.firstOrNull() ?: account.balance,
            values.firstOrNull() ?: account.balance)
        val original = current + comparison
        val target = homeVisibleChartTarget(account)
        val all = original + listOfNotNull(target)
        val rawMin = all.minOrNull() ?: 0.0
        val rawMax = all.maxOrNull() ?: 0.0
        val rawSpan = maxOf(1.0, rawMax - rawMin)
        val minimum = rawMin - rawSpan * .07
        val maximum = rawMax + rawSpan * .07
        val span = maxOf(1.0, maximum - minimum)
        val horizontalPad = 3.dp.toPx()
        val verticalPad = 3.dp.toPx()
        val availableWidth = (size.width - 2 * horizontalPad).coerceAtLeast(1f)
        val availableHeight = (size.height - 2 * verticalPad).coerceAtLeast(1f)
        fun x(index: Int): Float =
            horizontalPad + availableWidth * index / current.lastIndex
        fun y(value: Double): Float =
            verticalPad + ((maximum - value) / span * availableHeight).toFloat()
        val boundary = account.monthBoundaryIndex.coerceIn(0, current.lastIndex)
        val boundaryX = x(boundary)
        // The three selected-month guides and the month-boundary curtain
        // are read-only chart geometry, not additional canonical data.
        if (boundary > 0 && boundaryX > horizontalPad + 1f) {
            drawLine(comparisonColor.copy(alpha = .38f),
                androidx.compose.ui.geometry.Offset(boundaryX, 0f),
                androidx.compose.ui.geometry.Offset(boundaryX, size.height), 1.dp.toPx())
        }
        for (fraction in listOf(.25f, .5f, .75f)) {
            val guideX = boundaryX + (size.width - horizontalPad - boundaryX) * fraction
            drawLine(comparisonColor.copy(alpha = .20f),
                androidx.compose.ui.geometry.Offset(guideX, 3.dp.toPx()),
                androidx.compose.ui.geometry.Offset(guideX, size.height - 3.dp.toPx()),
                .8.dp.toPx())
        }
        val points = current.mapIndexed { index, value -> HomeCurvePoint(x(index), y(value)) }
        fun drawCurve(first: Int, last: Int, color: Color, width: Float = 2.35f) {
            if (last <= first) return
            val segments = homeMonotoneSegments(points, first, last)
            if (segments.isEmpty()) return
            val path = Path().apply {
                moveTo(points[first].x, points[first].y)
                segments.forEach { segment ->
                    cubicTo(segment.control1.x, segment.control1.y,
                        segment.control2.x, segment.control2.y,
                        segment.end.x, segment.end.y)
                }
            }
            drawPath(path, color, style = Stroke(width = width.dp.toPx()))
        }
        if (comparison.size > 1) {
            val overlay = comparison.mapIndexed { index, value ->
                HomeCurvePoint(boundaryX + (size.width - horizontalPad - boundaryX) *
                    index / comparison.lastIndex, y(value))
            }
            val path = Path().apply {
                moveTo(overlay.first().x, overlay.first().y)
                homeMonotoneSegments(overlay).forEach { segment ->
                    cubicTo(segment.control1.x, segment.control1.y,
                        segment.control2.x, segment.control2.y, segment.end.x, segment.end.y)
                }
            }
            drawPath(path, comparisonColor, style = Stroke(width = 1.9.dp.toPx()))
        }
        target?.let {
            drawLine(mainColor.copy(alpha = .65f),
                androidx.compose.ui.geometry.Offset(boundaryX, y(it)),
                androidx.compose.ui.geometry.Offset(size.width - horizontalPad, y(it)),
                strokeWidth = 1.3.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f)))
        }
        if (boundary > 1) drawCurve(0, boundary - 1, mainColor.copy(alpha = .55f))
        if (boundary > 0) drawCurve(boundary - 1, boundary, mainColor.copy(alpha = .72f), 1.8f)
        drawCurve(boundary, current.lastIndex, mainColor)
        // Web: dots for changed selected-month closing balances only.
        for (index in maxOf(1, boundary)..(current.lastIndex - 1)) {
            if (kotlin.math.abs(current[index] - current[index - 1]) > .005) {
                drawCircle(mainColor, radius = 1.35.dp.toPx(),
                    center = androidx.compose.ui.geometry.Offset(x(index), y(current[index])))
            }
        }
        drawCircle(mainColor, radius = 2.35.dp.toPx(),
            center = androidx.compose.ui.geometry.Offset(x(current.lastIndex), y(current.last())))
    }
}

@Composable
private fun HomeSecondaryAccountsSection(
    accounts: List<HomeAccount>,
    canAddressAccount: (String) -> Boolean,
    amountsVisible: Boolean,
    onOpenAccount: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
        Text("Λοιποί λογαριασμοί", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        MyFinHubSectionCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
            Column {
                accounts.forEachIndexed { index, account ->
                    val unambiguousId = canAddressAccount(account.id)
                    HomeAccountRow(
                        account = account,
                        amountsVisible = amountsVisible,
                        canOpen = unambiguousId,
                        onClick = { if (unambiguousId) onOpenAccount(account.id) },
                    )
                    if (!unambiguousId) {
                        Text(
                            "Μη μοναδική ή κενή ταυτότητα · δεν είναι δυνατή η ασφαλής προβολή λογαριασμού.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(horizontal = MyFinHubDesignMetrics.rowHorizontalPadding)
                                .testTag("home_secondary_account_identity_warning_$index"),
                        )
                    }
                    if (index != accounts.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeAccountRow(
    account: HomeAccount,
    amountsVisible: Boolean,
    canOpen: Boolean,
    onClick: () -> Unit,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    val amountText = if (amountsVisible) formatHomeEuro(account.balance) else "•••• €"
    val tone = if (account.balance >= 0.0) FinanceTone.Income else FinanceTone.Expense
    Surface(
        onClick = onClick,
        enabled = canOpen,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = (if (amountsVisible) {
                    "${account.name}, $amountText"
                } else {
                    "${account.name}, ποσό κρυφό"
                }) + if (canOpen) "" else ", μη διαθέσιμη ασφαλής προβολή"
            },
        color = MaterialTheme.colorScheme.surface,
    ) {
        if (largeFont) {
            Column(
                modifier = Modifier.padding(
                    horizontal = MyFinHubDesignMetrics.rowHorizontalPadding,
                    vertical = MyFinHubDesignMetrics.rowVerticalPadding,
                ),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                    verticalAlignment = Alignment.Top,
                ) {
                    HomeAccountIdentityMark(account)
                    HomeAccountIdentity(account, Modifier.weight(1f))
                }
                MyFinHubAmountText(amountText, tone, modifier = Modifier.align(Alignment.End))
            }
        } else {
            Row(
                modifier = Modifier.padding(
                    horizontal = MyFinHubDesignMetrics.rowHorizontalPadding,
                    vertical = MyFinHubDesignMetrics.rowVerticalPadding,
                ),
                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HomeAccountIdentityMark(account)
                HomeAccountIdentity(account, Modifier.weight(1f))
                MyFinHubAmountText(amountText, tone)
            }
        }
    }
}

@Composable
private fun HomeAccountIdentity(account: HomeAccount, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.micro)) {
        Text(account.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            account.institution ?: account.role,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HomeAccountIdentityMark(account: HomeAccount) {
    // Only exact owner-assigned provider IDs can select downloaded artwork.
    // Never guess logos from a bank-name substring or allow foreign image hosts.
    val record = LocalFinancialProviderCatalog.current.firstOrNull { it.id == account.providerId }
    val tone = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) "dark" else "light"
    val asset = record?.certifiedBrandAsset("logo", tone)
    if (record != null && asset != null) {
        MyFinHubCertifiedProviderMark(
            providerId = record.id, asset = asset,
            fallbackLabel = record.shortName,
            modifier = Modifier.size(36.dp),
            contentDescription = record.displayName,
        )
        return
    }
    val provider = financialProviderForAccount(account.id, account.institution ?: account.name, account.providerId)
    if (provider != null) {
        // Piraeus' actual dark-blue mark needs a light contrasting surface in dark mode.
        // Never tint or recolor the bank's approved logo asset.
        if (provider == FinancialProvider.PIRAEUS) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = androidx.compose.ui.graphics.Color.White,
            ) {
                MyFinHubProviderMark(
                    provider = provider,
                    modifier = Modifier.size(36.dp).padding(4.dp),
                    contentDescription = provider.institutionLabel,
                )
            }
        } else {
            MyFinHubProviderMark(
                provider = provider,
                modifier = Modifier.size(36.dp),
                contentDescription = provider.institutionLabel,
            )
        }
        return
    }
    MyFinHubIconBadge(
        icon = when {
            account.group == HomeAccountGroup.SAVINGS -> MyFinHubIcons.Savings
            account.role.contains("Μετρη", ignoreCase = true) || account.name.contains("Μετρη", ignoreCase = true) -> MyFinHubIcons.Money
            else -> MyFinHubIcons.Account
        },
        tone = if (account.group == HomeAccountGroup.SAVINGS) FinanceTone.Savings else FinanceTone.Neutral,
        contentDescription = null,
    )
}

private fun formatHomeEuro(value: Double): String =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR")).format(value)
