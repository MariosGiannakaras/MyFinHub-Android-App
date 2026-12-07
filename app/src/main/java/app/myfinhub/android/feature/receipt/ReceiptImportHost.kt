package app.myfinhub.android.feature.receipt

import android.Manifest
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.myfinhub.android.feature.activity.ActivityCategoryOption
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.auth.AuthShellUiState
import app.myfinhub.android.feature.bankalert.BankSmsInboxStore
import app.myfinhub.android.feature.bankalert.PendingBankSms
import app.myfinhub.android.feature.bankalert.BankSmsInboxDialog
import app.myfinhub.android.feature.bankalert.BankSmsScanResult
import app.myfinhub.android.feature.bankalert.recoverRecentBankSms
import app.myfinhub.android.feature.bankalert.hasBankSmsReadPermission
import app.myfinhub.android.feature.bankalert.BankAlertParser
import app.myfinhub.android.feature.bankalert.BankMerchantAliasStore
import app.myfinhub.android.feature.bankalert.BankMerchantAliasesDialog
import app.myfinhub.android.feature.bankalert.merchantAliasKey
import app.myfinhub.android.feature.bankalert.validMerchantAliasName
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.myfinhub.android.feature.utilities.amountVisibilityText
import app.myfinhub.android.feature.utilities.rememberAmountVisibilityPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ReceiptImportController(
    val open: () -> Unit,
    val prefill: ReceiptPrefill?,
    val applyReviewed: suspend (mayApply: () -> Boolean) -> Boolean,
    val dismissReviewed: () -> Unit,
    val openBankInbox: (() -> Unit)? = null,
    val pendingBankSmsCount: Int = 0,
)
internal val LocalReceiptImportController = staticCompositionLocalOf<ReceiptImportController?> { null }

private enum class ReceiptPhase { CHOOSE, RECEIPT_INBOX, BANK_INBOX, BANK_TEXT, BANK_LOOKUP, BANK_ALIASES, CAMERA_PERMISSION, CAMERA_READY, CAMERA, QR_SCAN, PICKER, RECOGNIZE, REVIEW, ERROR }
private enum class ReceiptFailure { CAMERA_PERMISSION, CAMERA_LAUNCH, QR_LAUNCH, PICKER_LAUNCH, RECOGNITION, EXTERNAL_PENDING }
private data class ReceiptRequest(
    val ownerId: String,
    val phase: ReceiptPhase,
    val image: Uri? = null,
    val cameraFile: File? = null,
    val proposal: ReceiptProposal? = null,
    val failure: ReceiptFailure? = null,
    val qrOnly: Boolean = false,
    val pendingBankSmsId: String? = null,
    val returnToChooser: Boolean = true,
    // Preserve identity through copies so a stale camera callback cannot match a new request.
    val token: Any = Any(),
)

internal fun receiptOwner(auth: AuthShellUiState): String? = when (auth) {
    is AuthShellUiState.Ready -> auth.session.userId
    is AuthShellUiState.Locked -> auth.session.userId
    is AuthShellUiState.NativeUnavailable -> auth.session.userId
    else -> null
}

internal fun mayKeepReceiptRequest(
    ownerId: String,
    auth: AuthShellUiState,
    continuationOwner: String? = receiptOwner(auth),
): Boolean = if (auth == AuthShellUiState.Loading) {
    // Only the auth controller knows whether Loading is an actual same-owner unlock.
    continuationOwner == ownerId
} else receiptOwner(auth) == ownerId

private fun cameraDirectory(context: Context) = File(context.cacheDir, "receipt-capture")

/** Only the one private temporary output URI is granted to the camera Activity. */
internal class ReceiptCameraContract : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).apply {
            clipData = ClipData.newRawUri("receipt", input)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
}

/**
 * The activity-result launchers live above the lock/navigation shell. ON_STOP still locks
 * the app. The external result remains privately owner-bound in memory, with no persisted URI
 * permission or saved-instance state, until the same owner unlocks and finance is authorized.
 */
@Composable
internal fun ReceiptImportHost(
    auth: AuthShellUiState,
    authorized: Boolean,
    activityItems: List<ActivityItem>,
    currentOwnerMayEdit: (String) -> Boolean,
    currentReceiptPurchaseMayAssociate: (ReceiptPurchaseAnchor) -> Boolean = { anchor ->
        receiptAssociationMatches(anchor, activityItems)
    },
    categoryOptions: List<ActivityCategoryOption> = emptyList(),
    bankInboxRequested: Boolean = false,
    onBankInboxOpened: () -> Unit = {},
    existingBankEventIds: Set<String> = emptySet(),
    activeBankDraftId: String? = null,
    currentBankSmsMayHandle: (PendingBankSms) -> Boolean = { true },
    continuationOwner: String? = receiptOwner(auth),
    qrScanner: @Composable ((ReceiptQrRead) -> Unit, () -> Unit, () -> Unit) -> Unit = { read, failure, dismiss ->
        ReceiptQrScanner(read, failure, dismiss)
    },
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val merchantAliases = remember(context) { BankMerchantAliasStore(context) }
    val bankSmsInbox = remember(context) { BankSmsInboxStore(context) }
    val receiptInbox = remember(context) { ReceiptInboxStore(context) }
    var request by remember { mutableStateOf<ReceiptRequest?>(null) }
    var reviewed by remember { mutableStateOf<Pair<String, ReceiptPrefill>?>(null) }
    val liveAuth by rememberUpdatedState(auth)
    val liveContinuationOwner by rememberUpdatedState(continuationOwner)
    val externalResults = remember { ReceiptExternalResultGate() }
    val mayEdit by rememberUpdatedState(currentOwnerMayEdit)
    val liveMayAssociate by rememberUpdatedState(currentReceiptPurchaseMayAssociate)
    val liveBankEventIds by rememberUpdatedState(existingBankEventIds)
    val liveBankDraftId by rememberUpdatedState(activeBankDraftId)
    val liveBankSmsMayHandle by rememberUpdatedState(currentBankSmsMayHandle)
    val bankReviewScope = rememberCoroutineScope()

    suspend fun pendingBankRow(owner: String, id: String): PendingBankSms? = try {
        withContext(Dispatchers.IO) { bankSmsInbox.list(owner).singleOrNull { it.id == id } }
    } catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { null }

    fun mayHandleBankRow(owner: String, pending: PendingBankSms): Boolean =
        mayEdit(owner) && pending.id != liveBankDraftId && pending.eventId !in liveBankEventIds &&
            liveBankSmsMayHandle(pending)

    fun clear() {
        request?.cameraFile?.delete()
        request = null
        reviewed = null
    }

    // A killed process has no owner-bound request; remove leftover private camera files.
    DisposableEffect(context) {
        cameraDirectory(context).listFiles()?.forEach { it.delete() }
        onDispose { clear() }
    }

    val cameraContract = remember { ReceiptCameraContract() }
    val pickerContract = remember { ActivityResultContracts.PickVisualMedia() }
    val camera = rememberLauncherForActivityResult(cameraContract) { success ->
        val active = request
        if (externalResults.consume(ReceiptExternalKind.CAMERA, active?.token) &&
            active?.phase == ReceiptPhase.CAMERA) {
            if (success && active.image != null && mayKeepReceiptRequest(active.ownerId, liveAuth, liveContinuationOwner)) {
                request = active.copy(phase = ReceiptPhase.RECOGNIZE)
            } else clear()
        }
    }
    val picker = rememberLauncherForActivityResult(pickerContract) { uri ->
        val active = request
        if (externalResults.consume(ReceiptExternalKind.PICKER, active?.token) &&
            active?.phase == ReceiptPhase.PICKER) {
            if (uri != null && uri.scheme == "content" && mayKeepReceiptRequest(active.ownerId, liveAuth, liveContinuationOwner)) {
                request = active.copy(phase = ReceiptPhase.RECOGNIZE, image = uri)
            } else clear()
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = request
        if (externalResults.consume(ReceiptExternalKind.PERMISSION, pending?.token) &&
            pending?.phase == ReceiptPhase.CAMERA_PERMISSION) {
            if (!mayKeepReceiptRequest(pending.ownerId, liveAuth, liveContinuationOwner)) clear()
            else request = pending.copy(
                phase = if (granted) ReceiptPhase.CAMERA_READY else ReceiptPhase.ERROR,
                failure = if (granted) null else ReceiptFailure.CAMERA_PERMISSION,
            )
        }
    }

    fun beginCamera(active: ReceiptRequest, qrOnly: Boolean) {
        if (!mayEdit(active.ownerId) || request != active) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED) {
            request = active.copy(phase = ReceiptPhase.CAMERA_READY, qrOnly = qrOnly)
        } else {
            if (!externalResults.begin(ReceiptExternalKind.PERMISSION, active.token)) {
                request = active.copy(phase = ReceiptPhase.ERROR, failure = ReceiptFailure.EXTERNAL_PENDING)
                return
            }
            request = active.copy(phase = ReceiptPhase.CAMERA_PERMISSION, qrOnly = qrOnly)
            try { permission.launch(Manifest.permission.CAMERA) }
            catch (_: Exception) {
                externalResults.abort(ReceiptExternalKind.PERMISSION, active.token)
                request = active.copy(phase = ReceiptPhase.ERROR, failure = ReceiptFailure.CAMERA_PERMISSION)
            }
        }
    }

    val readyOwner = (auth as? AuthShellUiState.Ready)?.session?.userId
        ?.takeIf { authorized }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var resumeTick by remember { mutableStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { resumed = true; resumeTick++ }
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val bankRevision by BankSmsInboxStore.revision.collectAsState()
    val recoveryConsent = remember(readyOwner, bankRevision) { readyOwner?.let(bankSmsInbox::recoveryConsent) }
    var scanResult by remember(readyOwner, recoveryConsent) { mutableStateOf<BankSmsScanResult?>(null) }
    var scanning by remember(readyOwner) { mutableStateOf(false) }
    var pendingCount by remember(readyOwner) { mutableStateOf(0) }
    LaunchedEffect(readyOwner, bankRevision, resumeTick, existingBankEventIds) {
        val owner = readyOwner ?: return@LaunchedEffect
        try {
            pendingCount = withContext(Dispatchers.IO) {
                bankSmsInbox.list(owner).count { it.eventId !in existingBankEventIds }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { pendingCount = 0 }
    }
    LaunchedEffect(readyOwner, resumed, resumeTick, recoveryConsent) {
        val owner = readyOwner ?: return@LaunchedEffect
        val consent = recoveryConsent ?: return@LaunchedEffect
        if (!resumed || !mayEdit(owner) || !hasBankSmsReadPermission(context)) return@LaunchedEffect
        scanning = true
        try {
            val result = recoverRecentBankSms(context, owner, bankSmsInbox, consent)
            if (mayEdit(owner) && bankSmsInbox.recoveryConsent(owner) == consent) {
                scanResult = result
                // Persisted queue and Home badge remain available even without notifications.
                if (result.added > 0) withContext(Dispatchers.IO) {
                    bankSmsInbox.publishPendingNotification(consent)
                }
            }
        } finally { scanning = false }
    }
    LaunchedEffect(auth) {
        val owner = when (auth) {
            is AuthShellUiState.Ready -> auth.session.userId
            is AuthShellUiState.Locked -> auth.session.userId
            is AuthShellUiState.NativeUnavailable -> auth.session.userId
            is AuthShellUiState.PinEnrollment -> auth.session.userId
            is AuthShellUiState.Mfa -> auth.session.userId
            AuthShellUiState.Loading -> return@LaunchedEffect
            else -> null
        }
        try {
            // Auth publication and encrypted credential persistence own consent
            // reconciliation. This effect only cleans an obsolete notification
            // and cannot revoke a newer owner's consent from a stale composition.
            if (owner != null) withContext(Dispatchers.IO) {
                bankSmsInbox.clearNotificationIfEmpty(owner)
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Fail closed. */ }
    }
    LaunchedEffect(bankInboxRequested, readyOwner, request, reviewed) {
        if (bankInboxRequested && readyOwner != null && request == null && reviewed == null && mayEdit(readyOwner)) {
            request = ReceiptRequest(readyOwner, ReceiptPhase.BANK_INBOX, returnToChooser = false)
            onBankInboxOpened()
        }
    }
    val active = request
    val requestOwner = active?.ownerId ?: reviewed?.first
    LaunchedEffect(auth, continuationOwner, requestOwner) {
        if (requestOwner != null && !mayKeepReceiptRequest(requestOwner, auth, continuationOwner)) clear()
    }
    // Ordinary edited receipt values belong to the exact in-memory request, not the
    // disposable review dialog. Sensitive bank review state is still cleared below.
    val reviewInputs = remember(active?.token, active?.proposal) {
        active?.proposal?.let(::ReceiptReviewInputs)
    }
    LaunchedEffect(active, readyOwner) {
        // Live QR, pasted SMS, lookup and bank review must not survive authority loss.
        // The inbox navigation alone may resume after an authorized same-owner unlock;
        // it re-reads current rows, consent and Android permissions, not a saved preview.
        if (active != null && (active.phase in setOf(ReceiptPhase.QR_SCAN, ReceiptPhase.BANK_TEXT, ReceiptPhase.BANK_LOOKUP, ReceiptPhase.BANK_ALIASES) ||
                active.proposal?.bankAlert != null) && active.ownerId != readyOwner) {
            if (request == active) clear()
            return@LaunchedEffect
        }
        if (active?.phase == ReceiptPhase.BANK_LOOKUP && active.ownerId == readyOwner &&
            request == active && mayEdit(active.ownerId)) {
            val proposal = active.proposal ?: return@LaunchedEffect
            if (active.pendingBankSmsId != null) {
                val pending = pendingBankRow(active.ownerId, active.pendingBankSmsId)
                if (request != active || !mayEdit(active.ownerId)) return@LaunchedEffect
                if (pending == null || !mayHandleBankRow(active.ownerId, pending)) {
                    request = active.copy(phase = ReceiptPhase.BANK_INBOX, pendingBankSmsId = null, proposal = null)
                    return@LaunchedEffect
                }
            }
            val descriptor = proposal.bankAlert?.merchant.orEmpty()
            val resolved = if (proposal.bankAlert?.kind == BankAlertParser.Kind.INCOMING_TRANSFER) proposal
            else try {
                val nickname = merchantAliases.list(active.ownerId).singleOrNull {
                    merchantAliasKey(it.bankName) == merchantAliasKey(descriptor)
                }?.nickname
                proposal.copy(merchant = nickname ?: descriptor)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { proposal.copy(bankAliasLookupFailed = true) }
            if (request == active && mayEdit(active.ownerId)) request = active.copy(phase = ReceiptPhase.REVIEW, proposal = resolved)
            return@LaunchedEffect
        }
        if (active?.phase == ReceiptPhase.CAMERA_READY && active.ownerId == readyOwner &&
            request == active && mayEdit(active.ownerId)) {
            if (active.qrOnly) {
                request = active.copy(phase = ReceiptPhase.QR_SCAN)
            } else {
                if (!externalResults.begin(ReceiptExternalKind.CAMERA, active.token)) {
                    request = active.copy(phase = ReceiptPhase.ERROR, failure = ReceiptFailure.EXTERNAL_PENDING)
                    return@LaunchedEffect
                }
                var file: File? = null
                try {
                    val directory = cameraDirectory(context)
                    check(directory.exists() || directory.mkdirs())
                    file = File.createTempFile("receipt-", ".jpg", directory)
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".receipt", file)
                    request = active.copy(phase = ReceiptPhase.CAMERA, image = uri, cameraFile = file)
                    camera.launch(uri)
                } catch (_: Exception) {
                    externalResults.abort(ReceiptExternalKind.CAMERA, active.token)
                    file?.delete()
                    request = active.copy(phase = ReceiptPhase.ERROR, image = null, cameraFile = null,
                        failure = ReceiptFailure.CAMERA_LAUNCH)
                }
            }
            return@LaunchedEffect
        }
        if (active?.phase != ReceiptPhase.RECOGNIZE || active.image == null ||
            active.ownerId != readyOwner || !mayEdit(active.ownerId)) return@LaunchedEffect
        try {
            val proposal = recognizeReceipt(context, active.image)
            if (request == active && mayEdit(active.ownerId)) {
                active.cameraFile?.delete()
                request = active.copy(phase = ReceiptPhase.REVIEW, image = null, cameraFile = null, proposal = proposal)
            }
        } catch (cancel: CancellationException) {
            // Lock or owner switch cancels publication. A same-owner unlock may retry the bounded read.
            throw cancel
        } catch (_: Exception) {
            if (request == active) {
                active.cameraFile?.delete()
                request = active.copy(phase = ReceiptPhase.ERROR, image = null, cameraFile = null,
                    failure = ReceiptFailure.RECOGNITION)
            }
        } catch (_: LinkageError) {
            // Missing native OCR library: normal manual entry must remain usable.
            if (request == active) {
                active.cameraFile?.delete()
                request = active.copy(phase = ReceiptPhase.ERROR, image = null, cameraFile = null,
                    failure = ReceiptFailure.RECOGNITION)
            }
        }
    }

    // A bank review is not an ordinary receipt image: even the reviewed
    // prefill awaiting draft replacement must be discarded on authority loss.
    val stagedReview = reviewed
    LaunchedEffect(readyOwner, stagedReview) {
        if (stagedReview?.second?.bankAlertKind != null &&
            stagedReview.first != readyOwner && reviewed === stagedReview) {
            reviewed = null
        }
    }

    val controller = readyOwner?.let { owner ->
        val staged = stagedReview?.takeIf { it.first == owner }
        ReceiptImportController(
            open = {
                if (request == null && reviewed == null && mayEdit(owner)) {
                    request = ReceiptRequest(owner, ReceiptPhase.CHOOSE)
                }
            },
            openBankInbox = {
                if (request == null && reviewed == null && mayEdit(owner)) {
                    request = ReceiptRequest(owner, ReceiptPhase.BANK_INBOX, returnToChooser = false)
                }
            },
            pendingBankSmsCount = pendingCount,
            prefill = staged?.second,
            applyReviewed = apply@{ mayApply ->
                if (staged == null || reviewed !== staged || !mayEdit(owner) || !mayApply()) return@apply false
                val id = staged.second.bankSmsInboxId
                if (id != null) {
                    // The replacement dialog can outlive the earlier receipt
                    // review read. Recheck the durable queue at the actual
                    // handoff, not just at receipt confirmation.
                    val pending = pendingBankRow(owner, id)
                    if (reviewed !== staged || !mayEdit(owner) || !mayApply()) return@apply false
                    if (pending == null || !mayHandleBankRow(owner, pending)) {
                        reviewed = null
                        request = ReceiptRequest(owner, ReceiptPhase.BANK_INBOX, returnToChooser = false)
                        return@apply false
                    }
                }
                reviewed = null
                true
            },
            dismissReviewed = {
                if (staged != null && reviewed === staged) reviewed = null
            },
        )
    }
    CompositionLocalProvider(LocalReceiptImportController provides controller) { content() }

    // Never display a result while locked or while finance for this owner is not attached.
    if (active == null || active.ownerId != readyOwner) return
    when (active.phase) {
        ReceiptPhase.CHOOSE -> AlertDialog(
            onDismissRequest = { clear() },
            title = { Text("Εισαγωγή απόδειξης ή SMS") },
            text = {
                ReceiptImportChoices(
                    onScanQr = { beginCamera(active, qrOnly = true) },
                    onCamera = { beginCamera(active, qrOnly = false) },
                    onGallery = {
                        if (mayEdit(active.ownerId) && request == active) {
                            if (externalResults.begin(ReceiptExternalKind.PICKER, active.token)) {
                                request = active.copy(phase = ReceiptPhase.PICKER)
                                try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                                catch (_: Exception) {
                                    externalResults.abort(ReceiptExternalKind.PICKER, active.token)
                                    request = active.copy(phase = ReceiptPhase.ERROR, failure = ReceiptFailure.PICKER_LAUNCH)
                                }
                            } else {
                                request = active.copy(phase = ReceiptPhase.ERROR, failure = ReceiptFailure.EXTERNAL_PENDING)
                            }
                        }
                    },
                    onBankInbox = {
                        if (mayEdit(active.ownerId) && request == active) {
                            request = active.copy(phase = ReceiptPhase.BANK_INBOX)
                        }
                    },
                    onReceiptInbox = {
                        if (mayEdit(active.ownerId) && request == active)
                            request = active.copy(phase = ReceiptPhase.RECEIPT_INBOX)
                    },
                    onAliases = {
                        if (mayEdit(active.ownerId) && request == active) {
                            request = active.copy(phase = ReceiptPhase.BANK_ALIASES)
                        }
                    },
                )
            },
            confirmButton = { TextButton(onClick = { clear() }) { Text("Ακύρωση") } },
        )
        ReceiptPhase.RECEIPT_INBOX -> ReceiptInboxDialog(
            owner = active.ownerId, store = receiptInbox, activityItems = activityItems,
            mayEdit = { request == active && mayEdit(active.ownerId) },
            mayAssociate = { anchor -> request == active && mayEdit(active.ownerId) && liveMayAssociate(anchor) },
            onDismiss = { if (request == active) request = active.copy(phase = ReceiptPhase.CHOOSE) },
        )
        ReceiptPhase.BANK_INBOX -> BankSmsInboxDialog(
            owner = active.ownerId, store = bankSmsInbox, aliases = merchantAliases,
            existingEventIds = existingBankEventIds,
            activeDraftId = activeBankDraftId,
            mayHandle = { pending ->
                request == active && mayEdit(active.ownerId) && pending.id != liveBankDraftId &&
                    pending.eventId !in liveBankEventIds && liveBankSmsMayHandle(pending)
            },
            scanResult = scanResult, scanning = scanning, onCheckNow = { resumeTick++ },
            mayEdit = { request == active && mayEdit(active.ownerId) },
            onReview = { pending ->
                if (request == active && mayEdit(active.ownerId) && pending.id != liveBankDraftId &&
                    pending.eventId !in liveBankEventIds && liveBankSmsMayHandle(pending)) {
                    val alert = pending.alert()
                    request = active.copy(phase = ReceiptPhase.BANK_LOOKUP, pendingBankSmsId = pending.id,
                        proposal = ReceiptProposal(merchant = alert.merchant, date = alert.date,
                            totalCents = alert.cents, currency = ReceiptCurrency.EUR, bankAlert = alert))
                }
            },
            onManual = { if (request == active && mayEdit(active.ownerId)) request = active.copy(phase = ReceiptPhase.BANK_TEXT) },
            onDismiss = { if (request == active) { if (active.returnToChooser) request = active.copy(phase = ReceiptPhase.CHOOSE) else clear() } },
        )
        ReceiptPhase.BANK_TEXT -> BankAlertTextDialog(
            onDismiss = {
                if (request == active && mayEdit(active.ownerId)) request = active.copy(phase = ReceiptPhase.BANK_INBOX)
                else clear()
            },
            onParsed = { alert ->
                if (request == active && mayEdit(active.ownerId)) {
                    request = active.copy(phase = ReceiptPhase.BANK_LOOKUP, proposal = ReceiptProposal(
                        merchant = alert.merchant, date = alert.date, totalCents = alert.cents,
                        currency = ReceiptCurrency.EUR, bankAlert = alert,
                    ))
                }
            },
        )
        ReceiptPhase.BANK_ALIASES -> BankMerchantAliasesDialog(
            owner = active.ownerId, store = merchantAliases,
            mayEdit = { request == active && mayEdit(active.ownerId) },
            onDismiss = { if (request == active) request = active.copy(phase = ReceiptPhase.CHOOSE) },
        )
        ReceiptPhase.BANK_LOOKUP -> AlertDialog(
            onDismissRequest = { clear() }, title = { Text("Εύρεση τοπικού ονόματος") },
            text = { CircularProgressIndicator() },
            confirmButton = { TextButton(onClick = { clear() }) { Text("Ακύρωση") } },
        )
        ReceiptPhase.QR_SCAN -> qrScanner(
            { result ->
                if (request == active && mayEdit(active.ownerId) && result.fiscal != null) {
                    request = active.copy(
                        phase = ReceiptPhase.REVIEW,
                        proposal = mergeReceiptQr(ReceiptProposal(), result),
                    )
                }
            },
            {
                if (request == active) request = active.copy(phase = ReceiptPhase.ERROR, failure = ReceiptFailure.QR_LAUNCH)
            },
            {
                if (request == active) request = active.copy(phase = ReceiptPhase.CHOOSE)
            },
        )
        ReceiptPhase.RECOGNIZE -> AlertDialog(
            onDismissRequest = { clear() },
            title = { Text("Αναγνώριση στη συσκευή") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text("Ανάγνωση QR και ελληνικού / αγγλικού κειμένου…")
                }
            },
            confirmButton = { TextButton(onClick = { clear() }) { Text("Ακύρωση") } },
        )
        ReceiptPhase.REVIEW -> active.proposal?.let { proposal ->
            ReceiptReviewDialog(
                proposal = proposal,
                retainedInputs = reviewInputs,
                activityItems = activityItems,
                categoryOptions = categoryOptions,
                onSaveReceipt = if (proposal.bankAlert == null) { prefill ->
                    val saved = try {
                        val draft = ReceiptInboxDraft.fromReviewed(prefill)
                        withContext(Dispatchers.IO) {
                            receiptInbox.save(active.ownerId, draft) {
                                request == active && mayEdit(active.ownerId)
                            }
                        }
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { false }
                    if (saved && request == active && mayEdit(active.ownerId)) {
                        active.cameraFile?.delete()
                        request = ReceiptRequest(active.ownerId, ReceiptPhase.RECEIPT_INBOX)
                    }
                    saved
                } else null,
                onDismiss = {
                    if (request == active && active.pendingBankSmsId != null && mayEdit(active.ownerId)) {
                        request = active.copy(phase = ReceiptPhase.BANK_INBOX, pendingBankSmsId = null, proposal = null)
                    } else clear()
                },
                onSaveAlias = proposal.bankAlert?.takeIf { it.kind in setOf(BankAlertParser.Kind.PURCHASE, BankAlertParser.Kind.CREDIT_PURCHASE) && validMerchantAliasName(it.merchant) }?.let { bank ->
                    val save: suspend (String) -> Boolean = { nickname ->
                        if (request != active || !mayEdit(active.ownerId)) false else try {
                            merchantAliases.put(active.ownerId, bank.merchant, nickname)
                            request == active && mayEdit(active.ownerId)
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { false }
                    }
                    save
                },
                onApply = { prefill ->
                    if (request == active && mayEdit(active.ownerId)) {
                        val pendingId = active.pendingBankSmsId
                        if (pendingId == null) {
                            reviewed = active.ownerId to prefill
                            request = null
                        } else bankReviewScope.launch {
                            // Re-read the durable queue before a reviewed SMS becomes a saveable draft.
                            val pending = pendingBankRow(active.ownerId, pendingId)
                            if (request != active || !mayEdit(active.ownerId)) return@launch
                            if (pending == null || !mayHandleBankRow(active.ownerId, pending)) {
                                request = active.copy(phase = ReceiptPhase.BANK_INBOX, pendingBankSmsId = null, proposal = null)
                            } else {
                                reviewed = active.ownerId to prefill.copy(bankSmsInboxId = pendingId)
                                request = null
                            }
                        }
                    }
                },
            )
        }
        ReceiptPhase.ERROR -> AlertDialog(
            onDismissRequest = { clear() },
            title = { Text(when (active.failure) {
                ReceiptFailure.CAMERA_PERMISSION -> "Δεν δόθηκε πρόσβαση στην κάμερα"
                ReceiptFailure.QR_LAUNCH -> "Δεν άνοιξε η σάρωση QR"
                ReceiptFailure.CAMERA_LAUNCH -> "Δεν άνοιξε η κάμερα"
                ReceiptFailure.PICKER_LAUNCH -> "Δεν άνοιξε η επιλογή φωτογραφίας"
                ReceiptFailure.EXTERNAL_PENDING -> "Εκκρεμεί προηγούμενη εξωτερική ενέργεια"
                else -> "Δεν έγινε αναγνώριση"
            }, modifier = Modifier.testTag("receipt_error_title")) },
            text = { Text(when (active.failure) {
                ReceiptFailure.CAMERA_PERMISSION -> "Μπορείς να επιλέξεις ήδη υπάρχουσα φωτογραφία ή να επιτρέψεις την κάμερα στις ρυθμίσεις Android."
                ReceiptFailure.QR_LAUNCH -> "Δοκίμασε ξανά ή εισήγαγε φωτογραφία της απόδειξης."
                ReceiptFailure.CAMERA_LAUNCH -> "Δοκίμασε ξανά ή επίλεξε φωτογραφία. Δεν έγινε αναγνώριση εικόνας."
                ReceiptFailure.PICKER_LAUNCH -> "Δοκίμασε ξανά ή χρησιμοποίησε την κάμερα. Δεν έγινε αναγνώριση εικόνας."
                ReceiptFailure.EXTERNAL_PENDING -> "Περίμενε να ολοκληρωθεί η προηγούμενη επιλογή ή άδεια και δοκίμασε ξανά. Δεν συσχετίζεται παλιό αποτέλεσμα με νέα απόδειξη."
                else -> "Χρησιμοποίησε καθαρή φωτογραφία JPEG ή PNG έως 12 MB, ή συνέχισε χειροκίνητα."
            }) },
            confirmButton = { TextButton(onClick = { request = ReceiptRequest(active.ownerId, ReceiptPhase.CHOOSE) }) { Text("Ξανά") } },
            dismissButton = { TextButton(onClick = { clear() }) { Text("Χειροκίνητα") } },
        )
        ReceiptPhase.CAMERA_PERMISSION, ReceiptPhase.CAMERA_READY, ReceiptPhase.CAMERA, ReceiptPhase.PICKER -> Unit
    }
}

@Composable
internal fun BankAlertTextDialog(
    onDismiss: () -> Unit,
    onParsed: (BankAlertParser.Alert) -> Unit,
) {
    // No automatic clipboard/inbox access or rememberSaveable. Raw text is disposed with the dialog.
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var rejected by remember { mutableStateOf(false) }
    var pasteUnavailable by remember { mutableStateOf(false) }
    fun acceptInput(value: String) {
        pasteUnavailable = false
        if (value.length <= 1500) { text = value; rejected = false }
        else { text = ""; rejected = true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Τραπεζικό SMS") },
        // Owner-requested screenshots, but inherit any host-level protection.
        properties = DialogProperties(securePolicy = SecureFlagPolicy.Inherit),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Αντέγραψε μόνο την ειδοποίηση Πειραιώς για αγορά με κάρτα, ανάληψη ή εισερχόμενο έμβασμα. Μην επικολλήσεις κωδικούς ασφαλείας. Δεν διαβάζονται άλλα μηνύματα.")
                TextButton(
                    onClick = {
                        // Explicit foreground action only. Never resolve clipboard URIs
                        // or inspect more than the one user-selected plain-text item.
                        val pasted = runCatching {
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.primaryClip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString()
                        }.getOrNull()
                        if (pasted.isNullOrBlank()) pasteUnavailable = true else acceptInput(pasted)
                    },
                    modifier = Modifier.testTag("bank_alert_paste"),
                ) { Text("Επικόλληση SMS") }
                OutlinedTextField(
                    value = text,
                    onValueChange = ::acceptInput,
                    label = { Text("Κείμενο ειδοποίησης") },
                    modifier = Modifier.fillMaxWidth().testTag("bank_alert_text"),
                    minLines = 3, maxLines = 6,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
                if (pasteUnavailable) Text(
                    "Δεν υπάρχει ένα κείμενο SMS στο πρόχειρο. Αντέγραψε μόνο το μήνυμα και δοκίμασε ξανά.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("bank_alert_paste_unavailable"),
                )
                if (rejected) Text(
                    "Δεν αναγνωρίστηκε με ασφάλεια μία υποστηριζόμενη κίνηση σε ευρώ. Επικόλλησε ολόκληρη την ειδοποίηση, χωρίς άλλα SMS ή κωδικούς. Αν δεν αναγνωριστεί, καταχώρισε την κίνηση χειροκίνητα.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("bank_alert_rejected"),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    val alert = BankAlertParser.parse(text)
                    if (alert == null) {
                        if (!BankAlertParser.canRetainRejectedText(text)) text = ""
                        rejected = true
                    }
                    else { text = ""; onParsed(alert) }
                },
                modifier = Modifier.testTag("bank_alert_parse"),
            ) { Text("Ανάλυση") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Ακύρωση") } },
    )
}

/** In-memory editable values only. Duplicate, QR and bank confirmations stay dialog-local. */
internal class ReceiptReviewInputs(proposal: ReceiptProposal) {
    val amount = mutableStateOf(proposal.totalCents?.takeIf { proposal.currency == ReceiptCurrency.EUR }
        ?.let(::receiptAmountText).orEmpty())
    val merchant = mutableStateOf(proposal.merchant)
    val date = mutableStateOf(proposal.date?.toString().orEmpty())
    val confirmedEuro = mutableStateOf(proposal.currency == ReceiptCurrency.EUR)
    val useSplit = mutableStateOf(false)
    val lines = mutableStateOf(proposal.items.map { receiptAmountText(it.cents) })
}

@Composable
internal fun ReceiptReviewDialog(
    proposal: ReceiptProposal,
    activityItems: List<ActivityItem>,
    onDismiss: () -> Unit,
    onApply: (ReceiptPrefill) -> Unit,
    categoryOptions: List<ActivityCategoryOption> = emptyList(),
    onSaveAlias: (suspend (String) -> Boolean)? = null,
    retainedInputs: ReceiptReviewInputs? = null,
    onSaveReceipt: (suspend (ReceiptPrefill) -> Boolean)? = null,
) {
    val amountsVisible = rememberAmountVisibilityPreference()
    val aliasScope = rememberCoroutineScope()
    var aliasBusy by remember(proposal) { mutableStateOf(false) }
    var inboxBusy by remember(proposal) { mutableStateOf(false) }
    var inboxError by remember(proposal) { mutableStateOf(false) }
    var aliasStatus by remember(proposal) { mutableStateOf<String?>(null) }
    val inputs = retainedInputs ?: remember(proposal) { ReceiptReviewInputs(proposal) }
    var amount by inputs.amount
    var merchant by inputs.merchant
    var date by inputs.date
    var confirmedEuro by inputs.confirmedEuro
    var useSplit by inputs.useSplit
    var lines by inputs.lines
    var duplicateConfirmed by remember(amount, date, merchant, activityItems, confirmedEuro) { mutableStateOf(false) }
    val qr = proposal.qrReview
    val fiscal = qr?.fiscal
    val qrDisagreement = qr?.requiresConfirmation == true
    var qrConfirmed by remember(proposal, amount, date, confirmedEuro) { mutableStateOf(false) }
    val bankAlert = proposal.bankAlert
    val withdrawal = bankAlert?.kind == BankAlertParser.Kind.WITHDRAWAL
    val creditPurchase = bankAlert?.kind == BankAlertParser.Kind.CREDIT_PURCHASE
    val incomingTransfer = bankAlert?.kind == BankAlertParser.Kind.INCOMING_TRANSFER
    var bankConfirmed by remember(proposal, amount, date, merchant) { mutableStateOf(false) }
    val suggestion = if (withdrawal || incomingTransfer) null else receiptCategorySuggestion(activityItems, categoryOptions, merchant)
    var useSuggestion by remember(suggestion, merchant, useSplit) { mutableStateOf(false) }
    val cents = receiptReviewedCents(amount)
    val parsedDate = runCatching { LocalDate.parse(date) }.getOrNull()?.takeIf { it.year in 2000..2100 }
    val matches = if (!confirmedEuro) emptyList() else if (withdrawal)
        bankWithdrawalMatches(activityItems, cents, parsedDate)
    else if (incomingTransfer) bankIncomingTransferMatches(activityItems, cents, parsedDate)
    else receiptPurchaseMatches(activityItems, cents, parsedDate, merchant)
    val reviewedLines = proposal.items.mapIndexedNotNull { index, item ->
        receiptReviewedCents(lines[index])?.let { ReceiptLine(item.label, it) }
    }
    // Split is only available for original confirmed EUR receipts, never foreign/unknown amounts.
    val parts = if (reviewedLines.size == proposal.items.size && proposal.currency == ReceiptCurrency.EUR)
        reviewedReceiptSplit(reviewedLines, cents, confirmedEuro) else emptyList()
    val reviewedPrefill = if (confirmedEuro && cents != null && parsedDate != null &&
        (!useSplit || parts.isNotEmpty()) && (!qrDisagreement || qrConfirmed)) ReceiptPrefill(
        receiptAmountText(cents), parsedDate.toString(), merchant.trim(),
        if (useSplit) parts else emptyList(),
        suggestion.takeIf { useSuggestion && !useSplit },
        bankAlert?.kind, bankAlert?.lastFour?.takeIf { creditPurchase },
    ) else null
    AlertDialog(
        onDismissRequest = { if (!inboxBusy) onDismiss() },
        title = { Text(if (bankAlert != null) "Έλεγχος τραπεζικής ειδοποίησης" else "Έλεγχος απόδειξης") },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.Inherit),
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (bankAlert != null) "Έλεγξε την κίνηση. Καμία καταχώριση δεν γίνεται πριν επιλέξεις λογαριασμό και πατήσεις Καταχώριση."
                    else "Έλεγξε τα στοιχεία της απόδειξης. Η καταχώριση γίνεται μόνο στην επόμενη φόρμα.")
                if (bankAlert != null) {
                    Text((when { withdrawal -> "Ανάληψη προς μετρητά"; creditPurchase -> "Αγορά με πιστωτική"; incomingTransfer -> "Εισερχόμενο έμβασμα"; else -> "Αγορά με χρεωστική" }) +
                        bankAlert.lastFour.takeIf { it.isNotBlank() }?.let { " · κάρτα •••• $it" }.orEmpty() +
                        bankAlert.accountHint.takeIf { it.isNotBlank() }?.let { " · λογ/μός SMS: $it" }.orEmpty() +
                        (bankAlert.time?.let { " · " + it.toString() } ?: "") +
                        bankAlert.country.takeIf { it.isNotBlank() }?.let { " · " + it }.orEmpty(),
                        modifier = Modifier.testTag("bank_alert_summary"))
                    Text("Το μήνυμα δεν επαληθεύεται από την τράπεζα. Δεν αντιστοιχίζεται αυτόματα λογαριασμός.")
                    if (incomingTransfer) Text("Αν είναι μεταφορά μεταξύ δικών σου λογαριασμών ή άλλη μη εισοδηματική πίστωση, καταχώρισέ την με τον κατάλληλο τύπο χειροκίνητα.")
                    ReceiptReviewConfirmationRow(
                        label = if (incomingTransfer) "Επιβεβαιώνω ότι πρόκειται για εξωτερικό έσοδο, όχι μεταφορά μεταξύ δικών μου λογαριασμών"
                            else if (creditPurchase) "Επιβεβαιώνω ότι ολοκληρώθηκε με πιστωτική κάρτα" else "Επιβεβαιώνω ότι ολοκληρώθηκε με χρεωστική κάρτα",
                        checked = bankConfirmed, onCheckedChange = { bankConfirmed = it },
                        modifier = Modifier.testTag("bank_alert_confirmation"),
                    )
                } else if (fiscal != null) {
                    Text(
                        "QR ΑΑΔΕ · " + receiptAmountText(fiscal.totalCents) + " € · " +
                            fiscal.issuedAt.toString().replace('T', ' '),
                        modifier = Modifier.testTag("receipt_qr_source"),
                    )
                    Text("Τα στοιχεία διαβάστηκαν από τον κωδικό, χωρίς ηλεκτρονική επαλήθευση.")
                    if (qrDisagreement) {
                        Text(
                            "Διαφορά QR και OCR. OCR: " +
                                (qr?.ocrTotalCents?.let(::receiptAmountText) ?: "—") + " · " +
                                (qr?.ocrDate?.toString() ?: "—") +
                                (if (qr?.ocrAmbiguous == true) " · Πολλαπλές τιμές OCR." else "") +
                                ". Έλεγξε ποσό, ημερομηνία και νόμισμα.",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("receipt_qr_conflict"),
                        )
                        ReceiptReviewConfirmationRow(
                            label = "Έλεγξα και επιβεβαιώνω τα τελικά στοιχεία",
                            checked = qrConfirmed, onCheckedChange = { qrConfirmed = it },
                            modifier = Modifier.testTag("receipt_qr_confirmation"),
                        )
                    }
                } else if (qr?.status == ReceiptQrStatus.AMBIGUOUS) {
                    Text("Βρέθηκαν διαφορετικοί QR κωδικοί. Χρησιμοποιήθηκε μόνο OCR.", color = MaterialTheme.colorScheme.error)
                } else if (qr?.status == ReceiptQrStatus.UNSUPPORTED) {
                    Text("Ο QR κωδικός δεν υποστηρίζεται. Χρησιμοποιήθηκε μόνο OCR, χωρίς άνοιγμα συνδέσμου.")
                } else {
                    Text("Το OCR μπορεί να κάνει λάθος.")
                }
                if (proposal.currency != ReceiptCurrency.EUR) {
                    Text(
                        if (proposal.currency == ReceiptCurrency.FOREIGN)
                            "Εντοπίστηκε ξένο νόμισμα. Δήλωσε το πραγματικό ποσό χρέωσης σε ευρώ."
                        else "Το νόμισμα δεν αναγνωρίστηκε. Επιβεβαίωσε το ποσό σε ευρώ.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (proposal.currency == ReceiptCurrency.UNKNOWN && proposal.totalCents != null)
                        Text("Αναγνωρισμένο σύνολο: " + receiptAmountText(proposal.totalCents))
                    ReceiptReviewConfirmationRow(
                        label = "Το ποσό που εισάγω είναι σε ευρώ",
                        checked = confirmedEuro, onCheckedChange = { confirmedEuro = it },
                        modifier = Modifier.testTag("receipt_currency_confirmation"),
                    )
                }
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it.take(20) },
                    label = { Text("Σύνολο (€)") }, modifier = Modifier.fillMaxWidth().testTag("receipt_review_amount"),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = merchant, onValueChange = { merchant = it.take(90); aliasStatus = null },
                    label = { Text(if (incomingTransfer) "Περιγραφή" else "Κατάστημα / περιγραφή") }, modifier = Modifier.fillMaxWidth().testTag("receipt_review_merchant"),
                    singleLine = true,
                )
                if (bankAlert != null && onSaveAlias != null) {
                    Text("Όνομα τράπεζας: " + bankAlert.merchant)
                    if (proposal.bankAliasLookupFailed) Text("Δεν ήταν διαθέσιμες οι τοπικές αντιστοιχίσεις.", color = MaterialTheme.colorScheme.error)
                    TextButton(
                        enabled = !aliasBusy && validMerchantAliasName(merchant) && merchantAliasKey(merchant) != merchantAliasKey(bankAlert.merchant),
                        onClick = {
                            val nickname = merchant
                            aliasBusy = true
                            aliasScope.launch {
                                aliasStatus = if (onSaveAlias(nickname)) "Αποθηκεύτηκε μόνο στη συσκευή." else "Η αντιστοίχιση δεν αποθηκεύτηκε."
                                aliasBusy = false
                            }
                        }, modifier = Modifier.testTag("bank_alert_save_alias"),
                    ) { Text("Αποθήκευση ονόματος στη συσκευή") }
                    aliasStatus?.let { Text(it, modifier = Modifier.testTag("bank_alert_alias_status")) }
                }
                OutlinedTextField(
                    value = date, onValueChange = { date = it.take(10) },
                    label = { Text("Ημερομηνία (ΕΕΕΕ-ΜΜ-ΗΗ)") }, modifier = Modifier.fillMaxWidth().testTag("receipt_review_date"),
                    singleLine = true,
                )
                if (suggestion != null && !useSplit) {
                    ReceiptReviewConfirmationRow(
                        label = "Πρόταση από προηγούμενες κινήσεις: " + suggestion.category +
                            suggestion.subcategory.takeIf(String::isNotBlank)?.let { " / " + it }.orEmpty(),
                        checked = useSuggestion, onCheckedChange = { useSuggestion = it },
                        modifier = Modifier.testTag("receipt_category_confirmation"),
                    )
                }
                if (matches.isNotEmpty()) {
                    Text("Πιθανή προηγούμενη καταχώριση", color = MaterialTheme.colorScheme.error)
                    matches.forEach { item ->
                        Text(item.rawDate + " · " + item.note.take(90) + " · " +
                            amountVisibilityText(receiptAmountText(cents ?: 0) + " €", amountsVisible))
                    }
                    ReceiptReviewConfirmationRow(
                        label = "Επιβεβαιώνω ότι πρόκειται για νέα κίνηση",
                        checked = duplicateConfirmed, onCheckedChange = { duplicateConfirmed = it },
                        modifier = Modifier.testTag("receipt_duplicate_confirmation"),
                    )
                }
                if (proposal.currency == ReceiptCurrency.EUR && proposal.items.size in 2..12) {
                    ReceiptReviewConfirmationRow(
                        label = "Κατανομή σε κατηγορίες ανά είδος",
                        checked = useSplit, onCheckedChange = { useSplit = it },
                        modifier = Modifier.testTag("receipt_split_confirmation"),
                    )
                    if (useSplit) {
                        proposal.items.forEachIndexed { index, item ->
                            OutlinedTextField(
                                value = lines[index], onValueChange = { value ->
                                    lines = lines.toMutableList().apply { set(index, value.take(20)) }
                                },
                                label = { Text(item.label) }, modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                        }
                        if (parts.isEmpty()) Text("Τα είδη πρέπει να ισούνται ακριβώς με το σύνολο.", color = MaterialTheme.colorScheme.error)
                        else Text("Επίλεξε κατηγορία και υποκατηγορία ανά είδος στην επόμενη φόρμα.")
                    }
                }
                if (onSaveReceipt != null && bankAlert == null) {
                    TextButton(
                        enabled = !inboxBusy && reviewedPrefill != null,
                        onClick = {
                            val prefill = reviewedPrefill ?: return@TextButton
                            inboxBusy = true; inboxError = false
                            aliasScope.launch {
                                try { inboxError = !onSaveReceipt(prefill) }
                                finally { inboxBusy = false }
                            }
                        },
                        modifier = Modifier.testTag("receipt_save_local"),
                    ) { Text("Αποθήκευση τοπικής απόδειξης / σύνδεση") }
                    if (inboxError) Text("Η απόδειξη δεν αποθηκεύτηκε στη συσκευή.",
                        color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !inboxBusy && !aliasBusy && confirmedEuro && cents != null && parsedDate != null &&
                    (matches.isEmpty() || duplicateConfirmed) && (!useSplit || parts.isNotEmpty()) &&
                    (!qrDisagreement || qrConfirmed) && (bankAlert == null || bankConfirmed),
                onClick = {
                    if (cents != null && parsedDate != null) onApply(ReceiptPrefill(
                        receiptAmountText(cents), parsedDate.toString(), merchant.trim(),
                        if (useSplit) parts else emptyList(),
                        suggestion.takeIf { useSuggestion && !useSplit },
                        bankAlert?.kind,
                        bankAlert?.lastFour?.takeIf { creditPurchase },
                    ))
                },
                modifier = Modifier.testTag("receipt_review_apply"),
            ) { Text("Συνέχεια") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !inboxBusy, modifier = Modifier.testTag("receipt_review_cancel")) { Text("Ακύρωση") } },
    )
}

