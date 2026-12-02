package app.myfinhub.android.feature.bankalert

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.Telephony
import androidx.core.content.ContextCompat
import app.myfinhub.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun hasBankSmsReadPermission(context: Context): Boolean =
    BuildConfig.BANK_SMS_CAPTURE_ENABLED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

internal const val BANK_SMS_RECOVERY_HOURS = 48
internal const val BANK_SMS_MAX_SCAN = 256

internal data class BankSmsScanResult(
    val added: Int = 0,
    val unsupported: Int = 0,
    val missingSentTime: Int = 0,
    val limited: Boolean = false,
    val failed: Boolean = false,
    val accessLost: Boolean = false,
)

/**
 * Optional foreground recovery, not a poller: query the platform SMS inbox
 * only for the exact known sender and a rolling 48h receipt-date window.
 * DATE_SENT is the PDU timestamp used by the live receiver; using DATE instead
 * could create a second event for a previously captured SMS. Missing sent
 * timestamps are skipped rather than guessed. No raw text leaves this scan.
 */
internal suspend fun recoverRecentBankSms(
    context: Context,
    owner: String,
    store: BankSmsInboxStore,
    consent: BankSmsCaptureConsent,
    now: Long = System.currentTimeMillis(),
): BankSmsScanResult = withContext(Dispatchers.IO) {
    if (!hasBankSmsReadPermission(context) || store.recoveryConsent(owner) != consent) {
        return@withContext BankSmsScanResult(accessLost = true)
    }
    val minimum = (now - BANK_SMS_RECOVERY_HOURS * 60L * 60L * 1000L).coerceAtLeast(0)
    val columns = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.DATE_SENT, Telephony.Sms.DATE, Telephony.Sms.BODY)
    // Plain SQL predicates only: Android 17's SMS provider validates selection grammar.
    // LIKE contains no wildcards, so ASCII case variations of this exact sender match.
    val selection = "${Telephony.Sms.ADDRESS} LIKE ? AND ${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} <= ?"
    try {
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, columns, selection,
            arrayOf("Piraeus", minimum.toString(), now.toString()),
            "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC",
        ) ?: return@withContext BankSmsScanResult(failed = true)
        cursor.use { scanBankSmsRows(it, owner, store, consent, minimum, now) { hasBankSmsReadPermission(context) } }
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
    catch (_: Exception) { BankSmsScanResult(failed = true) }
}

/** Same bounded row processing used by the actual platform cursor and synthetic tests. */
internal suspend fun scanBankSmsRows(
    cursor: Cursor,
    owner: String,
    store: BankSmsInboxStore,
    consent: BankSmsCaptureConsent,
    minimum: Long,
    now: Long,
    permitted: () -> Boolean,
): BankSmsScanResult {
    var result = BankSmsScanResult()
    try {
        var inspected = 0
        while (cursor.moveToNext()) {
            currentCoroutineContext().ensureActive()
            if (!permitted() || store.recoveryConsent(owner) != consent) {
                result = result.copy(accessLost = true)
                break
            }
            if (++inspected > BANK_SMS_MAX_SCAN) { result = result.copy(limited = true); break }
            val sender = cursor.getString(0)
            val sent = cursor.getLong(1)
            val received = cursor.getLong(2)
            // Recheck the provider filter, even on vendor-modified devices.
            if (!sender.orEmpty().trim().equals("Piraeus", ignoreCase = true) || received !in minimum..now) continue
            if (sent <= 0) { result = result.copy(missingSentTime = result.missingSentTime + 1); continue }
            val body = cursor.getString(3) ?: continue
            when (store.receiveRecovered(owner, consent, sender, sent, body)) {
                BankSmsAdmission.ADDED -> result = result.copy(added = result.added + 1)
                BankSmsAdmission.UNSUPPORTED -> result = result.copy(unsupported = result.unsupported + 1)
                BankSmsAdmission.FULL -> { result = result.copy(limited = true); break }
                BankSmsAdmission.INACTIVE -> { result = result.copy(accessLost = true); break }
                BankSmsAdmission.DUPLICATE -> Unit
                BankSmsAdmission.FAILED -> result = result.copy(failed = true)
            }
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
    catch (_: Exception) { result = result.copy(failed = true) }
    return result
}
