package app.myfinhub.android.feature.bankalert

import android.content.Context
import android.util.AtomicFile
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.EncryptedPayload
import app.myfinhub.android.core.security.SecureValueCipher
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class PendingBankSms(
    val id: String,
    val kind: String,
    val cents: Long,
    val date: String,
    val time: String,
    val merchant: String,
    val lastFour: String,
    val country: String,
) {
    // Random local identifier, not a hash of SMS data. Reuse the normal event ID format
    // on explicit Save, including retry/offline replay, so reopening cannot duplicate it.
    val eventId: String get() = "evt-android-$id"
    fun alert(): BankAlertParser.Alert = BankAlertParser.Alert(
        BankAlertParser.Kind.valueOf(kind), cents, LocalDate.parse(date),
        LocalTime.parse(time), lastFour, merchant, country, "",
    )
    fun valid(): Boolean = runCatching {
        UUID.fromString(id).toString() == id && cents in 1..99_999_999 &&
            LocalDate.parse(date).year in 2000..2100 && LocalTime.parse(time).second == 0 &&
            validMerchantAliasName(merchant) && country.length <= 32 &&
            country.all { it.isLetter() || it == ' ' || it == '-' } &&
            when (BankAlertParser.Kind.valueOf(kind)) {
                BankAlertParser.Kind.CREDIT_PURCHASE -> lastFour.matches(Regex("[0-9]{4}"))
                BankAlertParser.Kind.PURCHASE -> lastFour.isEmpty()
                BankAlertParser.Kind.INCOMING_TRANSFER -> lastFour.isEmpty() && country.isEmpty() &&
                    merchant == BankAlertParser.INCOMING_TRANSFER_DESCRIPTION
                else -> false
            }
    }.getOrDefault(false)
}

@Serializable
private data class BankSmsEnvelope(
    val slot: String,
    val pending: List<PendingBankSms> = emptyList(),
    val seen: List<String> = emptyList(),
    // Bounded replay history must not evict the identity of a still-pending SMS.
    val pendingFingerprints: Map<String, String> = emptyMap(),
    // Pre-upgrade rows did not record their individual fingerprint. Retain the
    // existing history while such rows remain, without guessing their sent time.
    // Once all legacy rows are resolved, age it out one hash per new admission.
    val legacyPendingSeen: List<String> = emptyList(),
)

internal data class BankSmsCaptureConsent(val slot: String, val generation: String)

internal enum class BankSmsAdmission { ADDED, DUPLICATE, UNSUPPORTED, FULL, INACTIVE, FAILED }
internal data class BankSmsBroadcastStatus(val atMillis: Long, val outcome: BankSmsAdmission)

/** Owner-bound bank SMS review. No raw SMS, account nickname, balance or inbox history on disk. */
internal class BankSmsInboxStore(
    context: Context,
    private val directory: File = File(context.applicationContext.noBackupFilesDir, "bank-sms-inbox"),
    private val cipher: SecureValueCipher = AndroidKeystoreCipher("myfinhub_bank_sms_inbox_v1"),
    private val notificationGateway: BankSmsNotificationGateway = AndroidBankSmsNotificationGateway(context),
) {
    private val preferences = context.applicationContext.getSharedPreferences("bank_sms_capture_consent", Context.MODE_PRIVATE)

    fun enabled(owner: String): Boolean = synchronized(lock) { captureConsent()?.slot == slot(owner) }
    fun captureConsent(): BankSmsCaptureConsent? = synchronized(lock) {
        val key = activeSlot() ?: return@synchronized null
        val generation = preferences.getString("generation", null)?.takeIf { value ->
            runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
        } ?: return@synchronized null
        BankSmsCaptureConsent(key, generation)
    }
    fun enable(owner: String): Boolean = synchronized(lock) {
        val key = slot(owner)
        read(key) // Do not enable over a corrupted/unreadable queue.
        if (captureConsent()?.slot == key) return@synchronized true
        preferences.edit().remove("recovery").remove("broadcast_at").remove("broadcast_outcome")
            .putString("owner", key).putString("generation", UUID.randomUUID().toString())
            .commit().also { committed ->
                if (committed) cancelNotification()
                changed()
            }
    }
    // Recovery is separately enabled by the owner. Existing rc27 receive-only consent
    // never implicitly authorizes access to the system inbox.
    fun recoveryConsent(owner: String): BankSmsCaptureConsent? = synchronized(lock) {
        captureConsent()?.takeIf { it.slot == slot(owner) && preferences.getBoolean("recovery", false) }
    }
    fun enableRecovery(owner: String): Boolean = synchronized(lock) {
        if (!enabled(owner)) return@synchronized false
        if (recoveryConsent(owner) != null) return@synchronized true
        preferences.edit().putBoolean("recovery", true)
            .putString("generation", UUID.randomUUID().toString()).commit().also { changed() }
    }
    fun disableRecovery(owner: String) = synchronized(lock) {
        if (recoveryConsent(owner) != null) {
            check(preferences.edit().remove("recovery")
                .putString("generation", UUID.randomUUID().toString()).commit())
            changed()
        }
    }
    fun broadcastStatus(owner: String): BankSmsBroadcastStatus? = synchronized(lock) {
        if (!enabled(owner)) return@synchronized null
        val at = preferences.getLong("broadcast_at", 0)
        val outcome = runCatching {
            BankSmsAdmission.valueOf(preferences.getString("broadcast_outcome", "").orEmpty())
        }.getOrNull()
        if (at > 0 && outcome != null) BankSmsBroadcastStatus(at, outcome) else null
    }
    fun recordBroadcast(consent: BankSmsCaptureConsent, outcome: BankSmsAdmission) = synchronized(lock) {
        if (captureConsent() == consent && outcome != BankSmsAdmission.INACTIVE) {
            // Only an enum and local observation time; never sender, SMS, amount or account.
            if (preferences.edit().putLong("broadcast_at", System.currentTimeMillis())
                    .putString("broadcast_outcome", outcome.name).commit()) changed()
        }
    }
    /** Post only for the current capture generation and an actionable durable queue.
     * Hold the same process-wide lock as revocation, owner replacement and queue resolution.
     */
    fun publishPendingNotification(consent: BankSmsCaptureConsent): Unit = synchronized(lock) {
        if (captureConsent() != consent) return@synchronized
        // Notification failure must never turn a successfully persisted SMS into an admission failure.
        runCatching {
            if (read(consent.slot).pending.isNotEmpty()) notificationGateway.post()
            else notificationGateway.clear()
        }
        Unit
    }

    /** Clean an old notification on startup/upgrade if the current queue is already empty. */
    fun clearNotificationIfEmpty(owner: String): Unit = synchronized(lock) {
        val key = slot(owner)
        if (captureConsent()?.slot != key) return@synchronized
        runCatching { if (read(key).pending.isEmpty()) notificationGateway.clear() }
        Unit
    }

    private fun cancelNotification() { runCatching { notificationGateway.clear() } }

    fun disable() = synchronized(lock) {
        if (activeSlot() != null) {
            check(preferences.edit().remove("owner").remove("generation").remove("recovery")
                .remove("broadcast_at").remove("broadcast_outcome").commit())
            changed()
        }
        cancelNotification()
    }
    fun reconcileOwner(owner: String?) = synchronized(lock) {
        if (owner == null || captureConsent()?.slot != slot(owner)) disable()
    }
    fun list(owner: String): List<PendingBankSms> = synchronized(lock) { read(slot(owner)).pending }
    fun discard(owner: String, id: String) = synchronized(lock) {
        val key = slot(owner)
        val current = read(key)
        val remaining = current.pending.filterNot { it.id == id }
        if (remaining != current.pending) {
            write(withRemaining(current, remaining))
            if (remaining.isEmpty() && captureConsent()?.slot == key) cancelNotification()
            changed()
        }
    }
    fun reconcileConfirmed(owner: String, confirmedIds: Set<String>) = synchronized(lock) {
        if (confirmedIds.isEmpty()) return@synchronized
        val key = slot(owner)
        val current = read(key)
        val remaining = current.pending.filterNot { it.eventId in confirmedIds }
        if (remaining != current.pending) {
            write(withRemaining(current, remaining))
            if (remaining.isEmpty() && captureConsent()?.slot == key) cancelNotification()
            changed()
        }
    }

    /** Both sources use the same sent timestamp and durable deduplication key. */
    fun receive(consent: BankSmsCaptureConsent, sender: String?, timestamp: Long, body: String): Boolean =
        admit(consent, sender, timestamp, body) == BankSmsAdmission.ADDED

    fun receiveRecovered(owner: String, consent: BankSmsCaptureConsent, sender: String?, timestamp: Long, body: String): BankSmsAdmission =
        synchronized(lock) {
            if (recoveryConsent(owner) != consent) BankSmsAdmission.INACTIVE
            else admit(consent, sender, timestamp, body)
        }

    fun admit(consent: BankSmsCaptureConsent, sender: String?, timestamp: Long, body: String): BankSmsAdmission = synchronized(lock) {
        if (captureConsent() != consent) return@synchronized BankSmsAdmission.INACTIVE
        val key = consent.slot
        if (!sender.orEmpty().trim().equals("Piraeus", ignoreCase = true) || timestamp <= 0) return@synchronized BankSmsAdmission.UNSUPPORTED
        val alert = BankAlertParser.parseIncomingPiraeus(body) ?: return@synchronized BankSmsAdmission.UNSUPPORTED
        val pending = PendingBankSms(
            UUID.randomUUID().toString(), alert.kind.name, alert.cents, alert.date.toString(),
            alert.time?.toString() ?: return@synchronized BankSmsAdmission.UNSUPPORTED,
            alert.merchant, alert.lastFour, alert.country,
        )
        if (!pending.valid()) return@synchronized BankSmsAdmission.UNSUPPORTED
        val fingerprint = hash(listOf(timestamp, pending.kind, pending.cents, pending.date, pending.time,
            merchantAliasKey(pending.merchant), pending.lastFour, pending.country).joinToString("\u0000"))
        val current = read(key)
        if (fingerprint in current.seen || fingerprint in current.pendingFingerprints.values ||
            fingerprint in current.legacyPendingSeen) return@synchronized BankSmsAdmission.DUPLICATE
        if (current.pending.size >= MAX_PENDING) return@synchronized BankSmsAdmission.FULL
        write(current.copy(
            pending = listOf(pending) + current.pending,
            seen = (current.seen + fingerprint).takeLast(MAX_SEEN),
            pendingFingerprints = current.pendingFingerprints + (pending.id to fingerprint),
            legacyPendingSeen = if (current.pending.any { it.id !in current.pendingFingerprints })
                current.legacyPendingSeen else current.legacyPendingSeen.drop(1),
        ))
        changed()
        BankSmsAdmission.ADDED
    }

    /** Refresh resolved identities in the bounded replay history before releasing their pin. */
    private fun withRemaining(current: BankSmsEnvelope, remaining: List<PendingBankSms>): BankSmsEnvelope {
        val remainingIds = remaining.mapTo(mutableSetOf()) { it.id }
        val retained = current.pendingFingerprints.filterKeys { it in remainingIds }
        val resolved = current.pendingFingerprints.filterKeys { it !in remainingIds }.values.toSet()
        return current.copy(
            pending = remaining,
            seen = (current.seen.filterNot { it in resolved } + resolved).takeLast(MAX_SEEN),
            pendingFingerprints = retained,
        )
    }

    private fun activeSlot(): String? = preferences.getString("owner", null)?.takeIf { it.matches(HEX) }
    private fun slot(owner: String): String { require(owner.isNotBlank()); return hash(owner) }
    private fun file(key: String) = AtomicFile(File(directory, "$key.bin"))
    private fun read(key: String): BankSmsEnvelope {
        require(key.matches(HEX))
        val atomic = file(key)
        val raw = try {
            atomic.openRead().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val count = input.read(chunk)
                    if (count == -1) break
                    require(output.size() + count <= MAX_BYTES)
                    output.write(chunk, 0, count)
                }
                output.toByteArray().also { require(it.size in 33..MAX_BYTES) }
            }
        } catch (missing: FileNotFoundException) {
            if (atomic.baseFile.exists() || File(atomic.baseFile.path + ".bak").exists() ||
                File(atomic.baseFile.path + ".new").exists()) throw missing
            return BankSmsEnvelope(key)
        }
        val buffer = ByteBuffer.wrap(raw)
        require(buffer.int == 12)
        val iv = ByteArray(12).also { buffer.get(it) }
        val encrypted = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val plain = cipher.decrypt(EncryptedPayload(iv, encrypted))
        val envelope = try { Json.decodeFromString<BankSmsEnvelope>(plain.toString(Charsets.UTF_8)) }
        finally { plain.fill(0) }
        require(envelope.slot == key && envelope.pending.size <= MAX_PENDING && envelope.seen.size <= MAX_SEEN)
        require(envelope.pending.all { it.valid() } && envelope.pending.map { it.id }.distinct().size == envelope.pending.size)
        require(envelope.seen.all { it.matches(HEX) } && envelope.seen.distinct().size == envelope.seen.size)
        val pendingIds = envelope.pending.mapTo(mutableSetOf()) { it.id }
        require(envelope.pendingFingerprints.keys.all { it in pendingIds } &&
            envelope.pendingFingerprints.values.all { it.matches(HEX) } &&
            envelope.pendingFingerprints.values.toSet().size == envelope.pendingFingerprints.size)
        require(envelope.legacyPendingSeen.size <= MAX_SEEN &&
            envelope.legacyPendingSeen.all { it.matches(HEX) } &&
            envelope.legacyPendingSeen.distinct().size == envelope.legacyPendingSeen.size)
        val hasLegacyPending = pendingIds.any { it !in envelope.pendingFingerprints }
        // An older envelope is still valid. No original PDU timestamp was saved,
        // so protect all still-known old hashes rather than infer a row mapping.
        return envelope.copy(legacyPendingSeen = when {
            hasLegacyPending && envelope.legacyPendingSeen.isEmpty() -> envelope.seen
            else -> envelope.legacyPendingSeen
        })
    }
    private fun write(envelope: BankSmsEnvelope) {
        require(directory.isDirectory || directory.mkdirs())
        val plain = Json.encodeToString(envelope).toByteArray(Charsets.UTF_8)
        val payload = try { cipher.encrypt(plain) } finally { plain.fill(0) }
        require(payload.initializationVector.size == 12)
        val bytes = ByteBuffer.allocate(4 + 12 + payload.ciphertext.size)
            .putInt(12).put(payload.initializationVector).put(payload.ciphertext).array()
        require(bytes.size <= MAX_BYTES)
        val atomic = file(envelope.slot)
        val stream = atomic.startWrite()
        try { stream.write(bytes); atomic.finishWrite(stream) }
        catch (failure: Exception) { atomic.failWrite(stream); throw failure }
    }

    companion object {
        private val lock = Any()
        private val HEX = Regex("[0-9a-f]{64}")
        internal const val MAX_PENDING = 128
        private const val MAX_SEEN = 1024
        private const val MAX_BYTES = 256 * 1024
        val revision = MutableStateFlow(0L)
        private fun changed() { revision.value += 1 }
        private fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
