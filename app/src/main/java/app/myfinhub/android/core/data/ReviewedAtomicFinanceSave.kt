package app.myfinhub.android.core.data

/** A dedicated recipe, never a generic raw document or a UI boolean, may
 * authorize one protected write after the corresponding deployment gate opens. */
internal fun CanonicalFinanceMutation.reviewedAtomicSaveRecipeOrNull(): CanonicalFinanceMutation? = when (this) {
    is AtomicSharedPurchaseMutation, is AtomicLoanLiabilityMutation, is ReviewedRecurringCyclePayment,
    is ReviewedRecurringPriceEdit, is ReviewedRecurringDefinitionEdit, is ReviewedExpenseAnalysisEdit -> this
    else -> null
}

/** Re-derive the exact entire candidate from the repository's reserved revision.
 * Pure validation only: this cannot write, acknowledge or enable either gate.
 * The atomic builders validate their respective protected closures and preserve
 * unrelated data. Full-document equality prevents a valid recipe from carrying
 * an unrelated raw change, partial group or loan-evidence rewrite. Ordinary
 * writes always use the stricter unchanged-protected-rows validation instead. */
internal fun requireExactReviewedAtomicSave(
    baseline: CanonicalFinanceDocument,
    candidate: CanonicalFinanceDocument,
    recipe: CanonicalFinanceMutation,
) {
    require(CanonicalDataIntegrity.validateDocument(candidate) == null)
    require(candidate.seed == baseline.seed)
    // Only the cycle-payment recipe may change its reviewed event; only the
    // price recipe may change its reviewed definition. Exact full-document
    // rederivation below is the narrow exception for each.
    if (recipe !is ReviewedRecurringCyclePayment && recipe !is ReviewedRecurringPriceEdit &&
        recipe !is ReviewedRecurringDefinitionEdit && recipe !is ReviewedExpenseAnalysisEdit)
        candidate.requireUnchangedExpandedFinanceMetadata(baseline)
    val derived = when (recipe) {
        is AtomicSharedPurchaseMutation -> recipe.applyCandidate(baseline)
        is AtomicLoanLiabilityMutation -> recipe.applyCandidate(baseline)
        is ReviewedRecurringCyclePayment -> recipe.applyCandidate(baseline)
        is ReviewedRecurringPriceEdit -> recipe.applyCandidate(baseline)
        is ReviewedRecurringDefinitionEdit -> recipe.applyCandidate(baseline)
        is ReviewedExpenseAnalysisEdit -> recipe.applyCandidate(baseline)
        else -> error("Not an atomic finance recipe.")
    }
    require(derived == candidate) { "Η αποθήκευση δεν συμφωνεί με την επιβεβαιωμένη αλλαγή." }
}
