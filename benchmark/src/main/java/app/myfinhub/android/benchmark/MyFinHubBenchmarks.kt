package app.myfinhub.android.benchmark

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TARGET_PACKAGE = "app.myfinhub.android"
private const val PRODUCT_ACTIVITY = "app.myfinhub.android.BenchmarkProductActivity"
private const val HOME_HEADING = "Διαθέσιμα τώρα"
private const val QUICK_ENTRY_ACTION_DESCRIPTION = "Δημιουργία νέας κίνησης"
private const val UI_TIMEOUT_MS = 10_000L
private const val UI_POLL_MS = 100L

private fun benchmarkProductIntent(
    largeLedger: Boolean = false,
    searchLedger: Boolean = false,
): Intent = Intent(Intent.ACTION_MAIN).apply {
    putExtra("app.myfinhub.android.benchmark.LARGE_LEDGER", largeLedger)
    putExtra("app.myfinhub.android.benchmark.SEARCH_LEDGER", searchLedger)
    component = ComponentName(TARGET_PACKAGE, PRODUCT_ACTIVITY)
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
}

private fun UiObject2.clickNearestClickable(message: String) {
    var candidate: UiObject2? = this
    while (candidate != null && !candidate.isClickable) {
        candidate = candidate.parent
    }
    checkNotNull(candidate) { message }.click()
}

private fun MacrobenchmarkScope.requireObject(
    message: String,
    finder: () -> UiObject2?,
): UiObject2 {
    repeat((UI_TIMEOUT_MS / UI_POLL_MS).toInt()) {
        finder()?.let { return it }
        Thread.sleep(UI_POLL_MS)
    }
    error(message)
}

private fun MacrobenchmarkScope.awaitProductHome(context: String) {
    check(device.wait(Until.hasObject(By.text(HOME_HEADING)), UI_TIMEOUT_MS)) {
        "$context did not reach the deterministic product host."
    }
    device.waitForIdle()
}

private fun MacrobenchmarkScope.openActivityFromHome(context: String) {
    val navigationTarget = requireObject("$context did not expose the Activity navigation target.") {
        device.findObject(By.text("Κινήσεις")) ?: device.findObject(By.desc("Κινήσεις"))
    }
    navigationTarget.click()
    check(device.wait(Until.hasObject(By.text("Αναζήτηση κινήσεων")), UI_TIMEOUT_MS)) {
        "$context did not reach Activity."
    }
    device.waitForIdle()
}

private fun MacrobenchmarkScope.openQuickEntryFromActivity(context: String) {
    val quickEntryAction = requireObject("$context did not expose Quick Entry from Activity.") {
        device.findObject(By.desc(QUICK_ENTRY_ACTION_DESCRIPTION)) ?:
            device.findObject(By.textContains("Νέα κίνηση")) ?:
            device.findObject(By.descContains("Νέα κίνηση"))
    }
    quickEntryAction.click()
    check(device.wait(Until.hasObject(By.text("Τι θέλεις να καταχωρίσεις;")), UI_TIMEOUT_MS)) {
        "$context did not reach the Quick Entry form."
    }
    device.waitForIdle()
}

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startup() = baselineProfileRule.collect(
        packageName = TARGET_PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait(benchmarkProductIntent())
        awaitProductHome("Baseline Profile startup")
    }

    @Test
    fun criticalJourneys() = baselineProfileRule.collect(
        packageName = TARGET_PACKAGE,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait(benchmarkProductIntent())
        openActivityFromHome("Baseline Profile journey")
        checkNotNull(device.findObject(By.scrollable(true))) {
            "Baseline Profile journey did not expose the Activity scroll surface."
        }.fling(Direction.DOWN)
        device.waitForIdle()
        openQuickEntryFromActivity("Baseline Profile journey")
    }
}

@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartup() = measureStartup(StartupMode.COLD)

    @Test
    fun warmStartup() = measureStartup(StartupMode.WARM)

    private fun measureStartup(mode: StartupMode) = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(
            baselineProfileMode = BaselineProfileMode.UseIfAvailable,
            warmupIterations = 0,
        ),
        startupMode = mode,
        iterations = 3,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait(benchmarkProductIntent())
    }
}

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class CriticalJourneyBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    private val journeyMetrics = listOf(
        FrameTimingMetric(),
        MemoryUsageMetric(MemoryUsageMetric.Mode.Max),
    )

    private val baselineProfileCompilation = CompilationMode.Partial(
        baselineProfileMode = BaselineProfileMode.UseIfAvailable,
        warmupIterations = 0,
    )

    @Test
    fun home() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = journeyMetrics,
        compilationMode = baselineProfileCompilation,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait(benchmarkProductIntent())
            awaitProductHome("Home benchmark")
        },
    ) {
        val scrollable = checkNotNull(device.findObject(By.scrollable(true))) {
            "Home benchmark did not expose a scrollable Home surface."
        }
        scrollable.scroll(Direction.DOWN, .8f)
        device.waitForIdle()
        scrollable.scroll(Direction.UP, .8f)
        device.waitForIdle()
    }

    @Test
    fun activity() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = journeyMetrics,
        compilationMode = baselineProfileCompilation,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait(benchmarkProductIntent())
            awaitProductHome("Activity benchmark")
        },
    ) {
        openActivityFromHome("Activity benchmark")
        val scrollable = checkNotNull(device.findObject(By.scrollable(true))) {
            "Activity benchmark did not expose the Activity scroll surface."
        }
        scrollable.fling(Direction.DOWN)
        device.waitForIdle()
        scrollable.fling(Direction.UP)
        device.waitForIdle()
    }

    @Test
    fun smallLedgerSearch() = ledgerSearch(largeLedger = false)

    @Test
    fun largeLedgerSearch() = ledgerSearch(largeLedger = true)

    private fun ledgerSearch(largeLedger: Boolean) = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = journeyMetrics + listOf(
            TraceSectionMetric("MyFinHubBenchmarkActivityReduce", TraceSectionMetric.Mode.Sum, label = "activityReduceTotal"),
            TraceSectionMetric("MyFinHubBenchmarkActivityReduce", TraceSectionMetric.Mode.Count, label = "activityReduceCalls"),
        ) + listOf("First", "Repeat").flatMap { phase ->
            listOf("NoMatch", "Unique", "Clear").map { operation ->
                TraceSectionMetric(
                    "MyFinHubBenchmark${phase}${operation}",
                    TraceSectionMetric.Mode.Sum,
                    label = "activity${phase}${operation}",
                )
            }
        },
        compilationMode = baselineProfileCompilation,
        iterations = 7,
        setupBlock = {
            pressHome()
            startActivityAndWait(benchmarkProductIntent(largeLedger = largeLedger, searchLedger = true))
            awaitProductHome("Large ledger benchmark")
            openActivityFromHome("Large ledger benchmark setup")
        },
    ) {
        fun search(value: String) {
            requireObject("Large ledger search field missing.") {
                device.findObject(By.clazz("android.widget.EditText"))
            }.text = value
        }

        // First search includes lazy index preparation; the second trip
        // exercises the same immutable rows with their search indexes populated.
        repeat(2) {
            search("benchmark-no-such-row")
            check(device.wait(Until.hasObject(By.textContains("Δεν βρέθηκαν κινήσεις")), UI_TIMEOUT_MS)) {
                "Ledger did not reach the no-match state."
            }
            device.waitForIdle()
            search("result row")
            check(device.wait(Until.hasObject(By.text("Benchmark result row")), UI_TIMEOUT_MS)) {
                "Ledger did not render the unique oldest matching row."
            }
            device.waitForIdle()
            requireObject("Ledger clear-search action missing.") {
                device.findObject(By.desc("Καθαρισμός αναζήτησης"))
            }.click()
            check(device.wait(Until.hasObject(By.text("Benchmark first row")), UI_TIMEOUT_MS)) {
                "Ledger did not restore the full history."
            }
            device.waitForIdle()
        }
    }

    @Test
    fun quickEntry() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = journeyMetrics,
        compilationMode = baselineProfileCompilation,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait(benchmarkProductIntent())
            awaitProductHome("Quick Entry benchmark")
            openActivityFromHome("Quick Entry benchmark setup")
        },
    ) {
        openQuickEntryFromActivity("Quick Entry benchmark")
        val transferKind = requireObject("Quick Entry benchmark did not expose the Transfer kind.") {
            device.findObject(By.text("Μεταφορά"))
        }
        transferKind.clickNearestClickable("Quick Entry benchmark Transfer label had no clickable ancestor.")
        check(
            device.wait(
                Until.hasObject(By.textContains("εσωτερικές μεταφορές δεν μετρούν")),
                UI_TIMEOUT_MS,
            ),
        ) {
            "Quick Entry benchmark did not enter the Transfer state."
        }
        device.waitForIdle()

        val expenseKind = requireObject("Quick Entry benchmark did not expose the Expense kind.") {
            device.findObject(By.text("Έξοδο"))
        }
        expenseKind.clickNearestClickable("Quick Entry benchmark Expense label had no clickable ancestor.")
        check(
            device.wait(
                Until.gone(By.textContains("εσωτερικές μεταφορές δεν μετρούν")),
                UI_TIMEOUT_MS,
            ) && device.hasObject(By.text("Τι θέλεις να καταχωρίσεις;")),
        ) {
            "Quick Entry benchmark did not return to the Expense state."
        }
        device.waitForIdle()
    }
}
