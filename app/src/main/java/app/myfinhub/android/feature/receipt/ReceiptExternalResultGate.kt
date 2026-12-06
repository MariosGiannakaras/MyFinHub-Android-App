package app.myfinhub.android.feature.receipt

internal enum class ReceiptExternalKind { CAMERA, PICKER, PERMISSION }

/**
 * Each Android activity-result contract has an unlabelled callback. Never issue a new
 * external request until the previous result is consumed, including across owner exit.
 * Only the opaque request token is retained; no URI, owner credentials, or receipt data.
 * All calls are on the host's main thread.
 */
internal class ReceiptExternalResultGate {
    private data class Pending(val kind: ReceiptExternalKind, val token: Any)
    private var pending: Pending? = null

    fun begin(kind: ReceiptExternalKind, token: Any): Boolean {
        if (pending != null) return false
        pending = Pending(kind, token)
        return true
    }

    fun consume(kind: ReceiptExternalKind, activeToken: Any?): Boolean {
        val original = pending ?: return false
        if (original.kind != kind) return false
        pending = null
        return original.token === activeToken
    }

    fun abort(kind: ReceiptExternalKind, token: Any) {
        if (pending?.kind == kind && pending?.token === token) pending = null
    }
}
