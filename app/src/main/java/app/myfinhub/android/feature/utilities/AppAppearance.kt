package app.myfinhub.android.feature.utilities

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

enum class AppAppearance(val storageValue: String, val label: String) {
    SYSTEM("system", "Σύστημα"),
    LIGHT("light", "Φωτεινό"),
    DARK("dark", "Σκούρο"),
    ;

    companion object {
        fun fromStorage(value: String?): AppAppearance = entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

object AppAppearancePreference {
    const val PREFERENCES_NAME = "myfinhub_local_preferences"
    const val KEY = "appearance"

    fun read(context: Context): AppAppearance = AppAppearance.fromStorage(
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).getString(KEY, null),
    )

    fun write(context: Context, appearance: AppAppearance) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, appearance.storageValue)
            .apply()
    }
}

/** Session-local disclosure, never persisted to disk or canonical FinanceData.
 * Every fresh process starts hidden; auth transitions and authority revocation
 * reset synchronously. All Compose reads observe this same snapshot state. */
object AmountVisibilityPreference {
    const val KEY = "amounts_visible" // legacy persisted key, ignored on read
    private var visible by mutableStateOf(false)

    @Suppress("UNUSED_PARAMETER")
    fun read(context: Context): Boolean = visible

    fun write(context: Context, visible: Boolean) {
        this.visible = visible
        // Remove the obsolete persisted preference, including installed upgrades.
        context.getSharedPreferences(AppAppearancePreference.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    fun reset(context: Context) {
        visible = false
        // Authentication must not depend on a successful preference migration.
        runCatching {
            val preferences = context.getSharedPreferences(AppAppearancePreference.PREFERENCES_NAME, Context.MODE_PRIVATE)
            if (preferences.contains(KEY)) preferences.edit().remove(KEY).apply()
        }
    }
}

internal const val HIDDEN_AMOUNT_TEXT = "•••• €"

internal fun amountVisibilityText(text: String, visible: Boolean): String =
    if (visible) text else HIDDEN_AMOUNT_TEXT

/** Snapshot observation is shared by every retained screen, not an independent local toggle. */
@Composable
fun rememberAmountVisibilityPreference(): Boolean = AmountVisibilityPreference.read(LocalContext.current)
