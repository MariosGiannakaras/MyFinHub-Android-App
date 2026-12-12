package app.myfinhub.android

import android.os.Bundle
import android.os.Trace
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import app.myfinhub.android.app.MyFinHubAppContent
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.feature.activity.reduceActivity
import app.myfinhub.android.feature.activity.syntheticActivityItems
import app.myfinhub.android.feature.home.syntheticHomeUiState
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.reduceQuickEntry
import java.time.LocalDate

/**
 * Deterministic product host used only by the Baseline Profile target variant.
 *
 * The larger Activity data set makes scroll/frame/memory measurements representative
 * without placing synthetic finance data in the production path.
 */
class BenchmarkProductActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val largeLedger = intent.getBooleanExtra("app.myfinhub.android.benchmark.LARGE_LEDGER", false)
        val searchLedger = largeLedger || intent.getBooleanExtra("app.myfinhub.android.benchmark.SEARCH_LEDGER", false)
        val initialActivityState = ActivityUiState(items = representativeActivityItems(largeLedger, searchLedger))
        var searchActionCount = 0
        setContent {
            var activityState by remember { mutableStateOf(initialActivityState) }
            var quickEntryState by remember { mutableStateOf(QuickEntryUiState()) }
            MyFinHubTheme {
                MyFinHubAppContent(
                    homeState = syntheticHomeUiState(),
                    onHomeAction = {},
                    activityState = activityState,
                    onActivityAction = { action ->
                        if (searchLedger) {
                            val step = if (action is ActivityAction.QueryChanged) {
                                val phase = if (searchActionCount++ < 3) "First" else "Repeat"
                                val operation = when (action.value) {
                                    "benchmark-no-such-row" -> "NoMatch"
                                    "result row" -> "Unique"
                                    "" -> "Clear"
                                    else -> "Unexpected"
                                }
                                "MyFinHubBenchmark${phase}${operation}"
                            } else "MyFinHubBenchmarkUnexpectedAction"
                            Trace.beginSection("MyFinHubBenchmarkActivityReduce")
                            try {
                                Trace.beginSection(step)
                                try {
                                    activityState = reduceActivity(activityState, action)
                                } finally {
                                    Trace.endSection()
                                }
                            } finally {
                                Trace.endSection()
                            }
                        } else {
                            activityState = reduceActivity(activityState, action)
                        }
                    },
                    quickEntryState = quickEntryState,
                    onQuickEntryAction = { action ->
                        quickEntryState = reduceQuickEntry(quickEntryState, action)
                    },
                )
            }
        }
    }
}

private fun representativeActivityItems(largeLedger: Boolean, searchLedger: Boolean) = buildList {
    val templates = syntheticActivityItems()
    val count = if (largeLedger) 3_000 else 500
    repeat(count) { index ->
        val template = templates[index % templates.size]
        val date = if (searchLedger) LocalDate.of(2026, 8, 22)
            .minusDays((index / 8).toLong()).toString() else template.rawDate
        val marker = if (searchLedger) when (index) {
            0 -> "Benchmark first row"
            count - 1 -> "Benchmark result row"
            else -> null
        } else null
        add(
            template.copy(
                id = "benchmark-$index",
                dateLabel = if (searchLedger) date else "Δείγμα ${index + 1}",
                rawDate = date,
                title = marker ?: template.title,
                note = marker ?: template.note,
                subtitle = marker ?: "${template.subtitle} • benchmark ${index + 1}",
            ),
        )
    }
}
