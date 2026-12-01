package app.myfinhub.android.feature.auth

/**
 * Main-thread-only single-flight gate. An opaque attempt can complete only once;
 * canceling a UI request cannot consume a subsequent request's callback.
 */
internal class LocalUnlockAttemptGate {
    private var active: Any? = null
    val isBusy: Boolean get() = active != null

    fun begin(): Any? {
        if (active != null) return null
        return Any().also { active = it }
    }

    fun finish(token: Any): Boolean {
        if (active !== token) return false
        active = null
        return true
    }

    fun invalidate(): Boolean {
        val hadAttempt = active != null
        active = null
        return hadAttempt
    }
}
