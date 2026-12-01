package app.myfinhub.android.feature.money

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import app.myfinhub.android.designsystem.MyFinHubBackButton
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.designsystem.MyFinHubPrimaryAction
import app.myfinhub.android.designsystem.MyFinHubScreenHeader
import app.myfinhub.android.designsystem.MyFinHubSectionCard
import app.myfinhub.android.designsystem.MyFinHubSpacing

@Composable
fun CanonicalCardSecureDetailsScreen(
    cardId: String,
    card: MoneyCard?,
    secretState: CardSecretUiState,
    serverAccessAllowed: Boolean = true,
    onReveal: () -> Unit,
    onSaveEditedSecrets: (String, CharArray?, CharArray?, CharArray?) -> Unit,
    onBack: () -> Unit,
) {
    // Never inherit a reveal from another card or from an unauthorized frame.
    val cardAvailable = card != null && cardId.isNotBlank() &&
        cardId == cardId.trim() && card.id == cardId
    val relevantState = if (cardAvailable && serverAccessAllowed) secretState.forCard(cardId)
        else if (secretState is CardSecretUiState.AuthRejected && cardAvailable) secretState
        else CardSecretUiState.Hidden(cardId)
    ProtectSensitiveCardWindow(relevantState is CardSecretUiState.Revealed)
    val saving = relevantState is CardSecretUiState.Saving
    BackHandler { if (!saving) onBack() }

    Scaffold(
        topBar = {
            MyFinHubScreenHeader(
                title = "Επεξεργασία στοιχείων κάρτας",
                subtitle = card?.nickname ?: "Κάρτα",
                navigation = { MyFinHubBackButton(onBack, enabled = !saving) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(MyFinHubDesignMetrics.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
        ) {
            if (!cardAvailable) {
                MyFinHubSectionCard(
                    modifier = Modifier.fillMaxWidth().testTag("card_secure_identity_unavailable"),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
                        Text("Τα ασφαλή στοιχεία αυτής της κάρτας δεν είναι διαθέσιμα.")
                        Text(
                            "Η κάρτα αφαιρέθηκε ή η ταυτότητά της δεν είναι μοναδική. " +
                                "Επίλεξέ την ξανά από τις Κάρτες μετά την αποκατάσταση των δεδομένων.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                            Text("Επιστροφή στην κάρτα")
                        }
                    }
                }
                return@Column
            }
            MyFinHubSectionCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
                    when (relevantState) {
                        is CardSecretUiState.Hidden -> {
                            if (serverAccessAllowed) {
                                Text("Ανάκτησε τα ασφαλή στοιχεία για να τα επεξεργαστείς.")
                                MyFinHubPrimaryAction(
                                    label = "Φόρτωση για επεξεργασία",
                                    onClick = onReveal,
                                    modifier = Modifier.fillMaxWidth(),
                                    icon = null,
                                )
                            } else {
                                Text("Απαιτείται επιβεβαιωμένη online σύνδεση για επεξεργασία των ασφαλών στοιχείων.")
                            }
                        }
                        is CardSecretUiState.Saving -> {
                            CircularProgressIndicator()
                            Text("Αποθήκευση ασφαλών στοιχείων…")
                        }
                        is CardSecretUiState.Loading -> {
                            CircularProgressIndicator()
                            Text("Ανάκτηση ασφαλών στοιχείων…")
                        }
                        is CardSecretUiState.Failure -> {
                            Text(relevantState.message, color = MaterialTheme.colorScheme.error)
                            if (relevantState.retryable) {
                                MyFinHubPrimaryAction(
                                    label = "Δοκιμή ξανά",
                                    onClick = onReveal,
                                    modifier = Modifier.fillMaxWidth(),
                                    icon = null,
                                )
                            }
                        }
                        CardSecretUiState.AuthRejected -> Text(
                            "Η ασφαλής συνεδρία έληξε. Χρειάζεται νέα σύνδεση.",
                            color = MaterialTheme.colorScheme.error,
                        )
                        is CardSecretUiState.Revealed -> {
                            // This composition is removed on revoked authority, save or reload.
                            // No rememberSaveable or parallel read-only sensitive-value rows.
                            key(relevantState.cardId) {
                                UnifiedCardSecretEditor(relevantState, onSaveEditedSecrets, onBack)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedCardSecretEditor(
    revealed: CardSecretUiState.Revealed,
    onSave: (String, CharArray?, CharArray?, CharArray?) -> Unit,
    onCancel: () -> Unit,
) {
    val originalPan = revealed.pan.orEmpty().filter { it in '0'..'9' }
    val originalExpiry = revealed.expiry.orEmpty()
    val originalCvv = revealed.cvv.orEmpty()
    var pan by remember(originalPan) { mutableStateOf(originalPan) }
    var expiry by remember(originalExpiry) { mutableStateOf(originalExpiry) }
    var cvv by remember(originalCvv) { mutableStateOf(originalCvv) }
    var validation by remember { mutableStateOf<String?>(null) }
    val panChanged = pan != originalPan
    val expiryChanged = expiry != originalExpiry
    val cvvChanged = cvv != originalCvv
    val dirty = panChanged || expiryChanged || cvvChanged

    Text(
        "Ενημέρωσε όσα πεδία χρειάζονται αλλαγή και αποθήκευσέ τα μαζί. Τα στοιχεία συγχρονίζονται κρυπτογραφημένα.",
        style = MaterialTheme.typography.bodyMedium,
    )
    MyFinHubOutlinedField(
        value = pan,
        onValueChange = { pan = it.filter { digit -> digit in '0'..'9' }.take(33); validation = null },
        label = "Αριθμός κάρτας",
        modifier = Modifier.testTag("card_secure_pan_editor").semantics { password() },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
    )
    MyFinHubOutlinedField(
        value = expiry,
        onValueChange = { input ->
            val digits = input.filter { it in '0'..'9' }.take(6)
            expiry = if (digits.length <= 2) digits else "${digits.take(2)}/${digits.drop(2)}"
            validation = null
        },
        label = "Λήξη (MM/YY ή MM/YYYY)",
        modifier = Modifier.testTag("card_secure_expiry_editor"),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
    )
    MyFinHubOutlinedField(
        value = cvv,
        onValueChange = { cvv = it.filter { digit -> digit in '0'..'9' }.take(4); validation = null },
        label = "CVV",
        modifier = Modifier.testTag("card_secure_cvv_editor"),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
    )
    revealed.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    validation?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    MyFinHubPrimaryAction(
        label = "Αποθήκευση αλλαγών",
        onClick = {
            validation = when {
                panChanged && CardVaultWriteContract.normalizePan(pan) == null ->
                    "Ο αριθμός κάρτας πρέπει να έχει ακριβώς 16 ψηφία."
                expiryChanged && CardVaultWriteContract.normalizeExpiry(expiry) == null ->
                    "Η λήξη πρέπει να είναι μη ληγμένη (MM/YY ή MM/YYYY)."
                cvvChanged && CardVaultWriteContract.normalizeCvv(cvv) == null ->
                    "Το CVV πρέπει να έχει ακριβώς 3 ψηφία."
                else -> null
            }
            // Unchanged legacy fields are not rewritten or subjected to new-write validation.
            if (dirty && validation == null) {
                onSave(
                    revealed.cardId,
                    pan.takeIf { panChanged }?.toCharArray(),
                    expiry.takeIf { expiryChanged }?.toCharArray(),
                    cvv.takeIf { cvvChanged }?.toCharArray(),
                )
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("card_secure_save"),
        enabled = dirty,
        icon = null,
    )
    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Επιστροφή") }
}

private fun CardSecretUiState.forCard(cardId: String): CardSecretUiState = when (this) {
    is CardSecretUiState.Hidden -> takeIf { this.cardId == null || this.cardId == cardId }
    is CardSecretUiState.Saving -> takeIf { this.cardId == cardId }
    is CardSecretUiState.Loading -> takeIf { this.cardId == cardId }
    is CardSecretUiState.Revealed -> takeIf { this.cardId == cardId }
    is CardSecretUiState.Failure -> takeIf { this.cardId == cardId }
    CardSecretUiState.AuthRejected -> this
} ?: CardSecretUiState.Hidden(cardId)
