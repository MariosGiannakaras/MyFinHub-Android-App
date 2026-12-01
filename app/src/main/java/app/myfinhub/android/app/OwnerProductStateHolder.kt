package app.myfinhub.android.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

/**
 * Preserve already-saveable product navigation and local UI state when the locked UI replaces
 * it. The product subtree is disposed, not hidden. Never write the suspended state to the
 * Activity bundle, or reuse it after a definitive owner change/logout.
 */
@Composable
internal fun rememberOwnerProductStateHolder(owner: String?): SaveableStateHolder {
    lateinit var holder: SaveableStateHolder
    key(owner) {
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            holder = rememberSaveableStateHolder()
        }
    }
    return holder
}
