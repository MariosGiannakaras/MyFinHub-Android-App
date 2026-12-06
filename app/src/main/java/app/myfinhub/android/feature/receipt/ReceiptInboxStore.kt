package app.myfinhub.android.feature.receipt

import android.content.Context
import android.util.AtomicFile
import app.myfinhub.android.core.security.AndroidKeystoreCipher
import app.myfinhub.android.core.security.EncryptedPayload
import app.myfinhub.android.core.security.SecureValueCipher
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class ReceiptInboxEnvelope(val ownerSlot: String, val drafts: List<ReceiptInboxDraft> = emptyList())

/** Keystore-encrypted, atomic, bounded, owner-scoped no-backup metadata. No upload or ledger access. */
internal class ReceiptInboxStore(
    context: Context,
    private val directory: File = File(context.applicationContext.noBackupFilesDir, "receipt-inbox"),
    private val cipher: SecureValueCipher = AndroidKeystoreCipher("myfinhub_receipt_inbox_v1"),
) {
    fun list(owner: String): List<ReceiptInboxDraft> = synchronized(lock) { read(slot(owner)).drafts }

    fun save(owner: String, draft: ReceiptInboxDraft, mayWrite: () -> Boolean): Boolean = synchronized(lock) {
        require(draft.valid() && draft.association == null)
        if (!mayWrite()) return@synchronized false
        val current = read(slot(owner))
        val prior = current.drafts.singleOrNull { it.id == draft.id }
        if (prior != null) return@synchronized prior == draft
        require(current.drafts.size < MAX_DRAFTS)
        if (!mayWrite()) return@synchronized false
        write(current.copy(drafts = listOf(draft) + current.drafts))
        true
    }

    /** Compare the reviewed local row and live purchase again; never changes FinanceData. */
    fun associate(owner: String, expected: ReceiptInboxDraft, anchor: ReceiptPurchaseAnchor,
        mayWrite: () -> Boolean): Boolean = synchronized(lock) {
        require(expected.valid() && expected.association == null && anchor.valid() && expected.matches(anchor))
        replace(owner, expected, expected.copy(association = anchor), mayWrite)
    }

    fun unlink(owner: String, expected: ReceiptInboxDraft, mayWrite: () -> Boolean): Boolean = synchronized(lock) {
        require(expected.association != null)
        replace(owner, expected, expected.copy(association = null), mayWrite)
    }

    fun discard(owner: String, expected: ReceiptInboxDraft, mayWrite: () -> Boolean): Boolean = synchronized(lock) {
        replace(owner, expected, null, mayWrite)
    }

    private fun replace(owner: String, expected: ReceiptInboxDraft, replacement: ReceiptInboxDraft?,
        mayWrite: () -> Boolean): Boolean {
        require(expected.valid() && (replacement == null || replacement.valid()))
        if (!mayWrite()) return false
        val current = read(slot(owner))
        if (current.drafts.singleOrNull { it.id == expected.id } != expected || !mayWrite()) return false
        write(current.copy(drafts = current.drafts.mapNotNull { if (it.id == expected.id) replacement else it }))
        return true
    }

    private fun slot(owner: String): String {
        require(owner.isNotBlank())
        return MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
    private fun file(key: String) = AtomicFile(File(directory, "$key.bin"))

    private fun read(key: String): ReceiptInboxEnvelope {
        val atomic = file(key)
        val raw = try {
            atomic.openRead().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    require(output.size() + count <= MAX_BYTES)
                    output.write(chunk, 0, count)
                }
                output.toByteArray().also { require(it.size in 33..MAX_BYTES) }
            }
        } catch (missing: FileNotFoundException) {
            if (atomic.baseFile.exists() || File(atomic.baseFile.path + ".bak").exists() ||
                File(atomic.baseFile.path + ".new").exists()) throw missing
            return ReceiptInboxEnvelope(key)
        }
        val buffer = ByteBuffer.wrap(raw)
        require(buffer.int == 12)
        val iv = ByteArray(12).also { buffer.get(it) }
        val encrypted = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val plain = cipher.decrypt(EncryptedPayload(iv, encrypted))
        val envelope = try { Json.decodeFromString<ReceiptInboxEnvelope>(plain.toString(Charsets.UTF_8)) }
        finally { plain.fill(0) }
        require(envelope.ownerSlot == key && envelope.drafts.size <= MAX_DRAFTS &&
            envelope.drafts.map { it.id }.distinct().size == envelope.drafts.size && envelope.drafts.all { it.valid() })
        return envelope
    }

    private fun write(envelope: ReceiptInboxEnvelope) {
        require(directory.isDirectory || directory.mkdirs())
        val plain = Json.encodeToString(envelope).toByteArray(Charsets.UTF_8)
        val payload = try { cipher.encrypt(plain) } finally { plain.fill(0) }
        require(payload.initializationVector.size == 12)
        val bytes = ByteBuffer.allocate(4 + 12 + payload.ciphertext.size)
            .putInt(12).put(payload.initializationVector).put(payload.ciphertext).array()
        require(bytes.size <= MAX_BYTES)
        val atomic = file(envelope.ownerSlot)
        val stream = atomic.startWrite()
        try { stream.write(bytes); atomic.finishWrite(stream) }
        catch (failure: Exception) { atomic.failWrite(stream); throw failure }
    }

    companion object {
        private val lock = Any()
        internal const val MAX_DRAFTS = 64
        private const val MAX_BYTES = 512 * 1024
    }
}
