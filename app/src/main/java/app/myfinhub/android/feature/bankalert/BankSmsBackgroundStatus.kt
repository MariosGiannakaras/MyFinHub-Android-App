package app.myfinhub.android.feature.bankalert

/** Read-only Android signals, never a proof of OEM policy or actual SMS delivery. */
internal data class BankSmsBackgroundStatus(
    val restricted: Boolean? = null,
    val powerSave: Boolean? = null,
    val powerAllowlisted: Boolean? = null,
) {
    val restrictionText: String get() = when (restricted) {
        true -> "Android: ενεργός περιορισμός παρασκηνίου."
        false -> "Android: δεν αναφέρθηκε περιορισμός παρασκηνίου."
        null -> "Android: ο περιορισμός παρασκηνίου δεν είναι γνωστός."
    }
    val powerSaveText: String get() = when (powerSave) {
        true -> "Εξοικονόμηση ενέργειας: ενεργή."
        false -> "Εξοικονόμηση ενέργειας: ανενεργή."
        null -> "Εξοικονόμηση ενέργειας: άγνωστη."
    }
    val optimizationText: String get() = when (powerAllowlisted) {
        true -> "Βελτιστοποίηση μπαταρίας: εξαίρεση ενεργή."
        false -> "Βελτιστοποίηση μπαταρίας: χωρίς εξαίρεση (δεν σημαίνει αποκλεισμό SMS)."
        null -> "Βελτιστοποίηση μπαταρίας: άγνωστη."
    }
}
