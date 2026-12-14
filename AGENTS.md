# MyFinHub Android repository instructions

> **Mandatory start:** Read this file and `tracking/android-project-state.json`; consult the relevant portion of generated `docs/CURRENT_HANDOFF.md` and the permanent issue #27 as an evergreen index. Verify live `main` plus the active PR/CI before acting. Do not treat issue bodies, dated handoffs, prior chats or cached counters as current state. Read only paths needed by the active workstream; do not repeat completed audits without new evidence.

## Agent/chat execution contract — 2026-11-09

- **No timed expiration:** repository instructions and tracking remain valid across chats until changed in Git; ChatGPT/Codex conversations do not continue running when a session ends. A new agent resumes from repository evidence, never a promise of background execution.
- **Source priority:** latest explicit owner directive → live GitHub branch/PR/check/review evidence → canonical `tracking/android-project-state.json` for accepted progress and next task → generated `docs/CURRENT_HANDOFF.md` for orientation → stable scope documents. Historical Issues/PRs are evidence, not competing current-status authorities. When tracking lags live GitHub, reconcile it with the next substantive checkpoint.
- **Minimal startup:** read the compact generated handoff and active live PR/CI first. Read relevant `AGENTS.md` rules and only the specific canonical JSON fields required for the task. The JSON can exceed 200 KB; never repeatedly fetch all of it or historical STATUS/TODO/issues merely to discover the active workstream. Open direct dependencies on demand; GitHub live evidence outranks stale generated status.
- **Execution over progress narration:** complete an existing green active PR immediately (stable base and clean reviews), or repair a failed one in place. If CI is still pending, do useful directly relevant inspection rather than repeatedly polling or opening competing PRs. For new work, inspect only direct paths, classify unfinished scope as already implemented / demonstrably broken / external blocker / deferred; implement directly and group connected code, regression tests, UX and tracking into a substantial end-to-end batch. Prefer few coherent PRs over one-guard/one-assertion PRs. Save verified coherent checkpoints with commits and push when appropriate.
- **Batch grouping (not arbitrary new obligations):** A: Activity/classification/reporting (W3.2/W4.4); B: Plan/scheduled/forecast/savings/lending/budgets (W4.2/W4.3); C: provider/auth/sync/vault/Settings (W5.1–W5.4); D: Compose visual/accessibility and physical/release acceptance (W6.2/W6.4/D7/D8). Complete already-built, tested flows with real evidence rather than rebuilding or chasing incidental desktop parity. Split a batch only for actual dependencies, reviewability or session/quota risk.
- **One final CI pass per completed batch:** perform the narrowest available checks during editing, then push the reviewed batch once. If an actual failure occurs, fix its root cause in the same PR and validate the new exact final head. Do not bypass existing required gates. Documentation-only work should accompany a substantive feature checkpoint where possible.
- **Handoff:** current branch/PR and factual results/next action belong only in canonical tracking plus generated files. Avoid appending dynamic status to issue #27, AGENTS, the stable reconciliation plan or conversation prompts. Preserve owner physical S24 D7 and protected-release D8 as independent gates.



## Owner direction — audit #672 final product only (2026-12-14, latest)

- Do not request or publish another interim APK for #672. Integrated commits, review and CI are internal checkpoints. The next production release is authorized only when all 37 items have evidence-backed dispositions and every actionable in-scope defect is fixed and validated. Verified/no-change and protected/no-change are valid outcomes; unresolved material defects or missing required technical evidence block the final release.
- The already-triggered 1.0.4 publisher is historical release evidence, not final audit acceptance. Do not delete, overwrite or roll back published history. Preserve all security, encryption, key management, PIN/biometrics/auth, permissions, card storage/vault, foreground capture, clipboard and owner-selected data visibility; no Web/backend changes or production financial mutations. Keep existing protected technical gates. Physical limitations are explicitly unverified under the existing no-owner-testing rule, never invented as PASS.

## Owner direction — autonomous signed stable releases, no manual owner testing (2026-12-14)

- The owner explicitly states that they do not perform tests: implement requested changes and issue a new version autonomously at each coherent, verified integrated release checkpoint. This is standing authorization for signed **stable** Android updates through the existing protected production workflow, superseding older release-specific or standing-prerelease-only instructions and all older requirements to request physical owner approval before publication. Do not assign routine manual testing to the owner or withhold an otherwise technically validated release solely because physical observations are unavailable.
- Perform the integrated pre-APK audit by delta, all mandatory exact-head CI/real-stack/renderer/emulator checks, protected build/signing/permission/version/source/integrity gates, publication/readback and independent signed-artifact audit. Keep known material security, financial integrity, compatibility and actual release failures blocking. Do not disable technical checks, bypass Play Protect, misrepresent physical observations, access live financial data for tests, modify backend without authorization, or publish on unverified source.
- Explicitly record physical device, Play Protect classification, actual installed-data continuity, biometric/SMS and accessibility evidence as unverified where unavailable. This is owner acceptance of the residual uncertainty for routine stable releases, not a physical PASS. Keep #594 as separate evidence tracking, not a recurring owner task or release blocker solely for lack of observations. If an actual device failure is reported, investigate and correct it using available evidence. The protected main-only release process and source-gate rules remain unchanged.

## Owner direction — finish stable 1.0.0 (2026-12-11)

- The owner explicitly directs completion of production deployment without blocking on the outstanding physical S24 observations. This is a release-specific risk acceptance for the first stable 1.0.0 after rc36, not a physical PASS or general removal of future device acceptance requirements. Keep unobserved Play Protect, installed-data continuity, biometric/SMS, live-owner data and device accessibility evidence explicitly unverified. Known actual security or finance-integrity failures still block release; never bypass Play Protect, technical CI, source, signing, environment, request, or immutable publication gates.
- Preserve the 2026-12-06 main-only integration/release policy. Integrate the validated later Android history onto main with a history-preserving merge and exact-head checks. Keep the consumed main request unchanged during integration; issue a separate guarded stable release request only for a green, open main-targeted source PR. No new Web/backend changes or production financial mutations are authorized. Do not delete branch refs or rewrite history.

## Owner direction — autonomous continuation (2026-11-24)

- The owner explicitly requests normal autonomous continuation without waiting for their confirmation. Do not repeatedly request routine approvals, screenshots, or previously requested physical observations; proceed with independently actionable in-scope source, tests, review, CI, integration and read-only investigation.
- Keep unavailable physical-device observations, external classification and finance intent as explicit evidence limitations, not blockers to unrelated technical work. Owner authorization to proceed is not evidence that a physical test passed. Preserve D7/W6.4 physical acceptance, D8 protected release and stable-promotion requirements, production data and signer safety, and existing deferred-scope boundaries. Never invent a successful test or bypass a security gate.
- When no independently actionable, evidence-backed task remains, report the actual blocked state without repeatedly asking for confirmation or creating speculative work. Resume on new evidence or a newly authorized task. This does not authorize background work.

## Owner-required completion reporting and final deep pre-APK audit — 2026-11-22

- **Every substantive agent/chat response** must state the evidence-backed current stage and progress (deploy D completed/8, Web parity implementations/subtasks, and the current audit checkpoint completed/total when active), identify the live branch/PR, and separate source-only work, successful exact-head CI, merged code, and owner physical S24 acceptance. Do not use a made-up percentage. When an owner step is indispensable, explicitly say **"Απαιτείται δική σου ενέργεια"** with exact ordered instructions and the specific evidence to return; otherwise state that no owner action is required yet.
- **Before building or publishing any new distributable installable/release APK** (not routine compile/test artifacts), perform a separately tracked, evidence-backed *integrated deep audit*: mobile Home/Activity/Cards/Quick Entry/Settings real user journeys, large-font/dark/light/scroll/accessibility, all relevant source identity and mutation paths, finance totals/credit/payment, pending offline queue and reconnection, auth/session/biometric and sensitive-card/Recents capture, same-signer update/install/permissions, installed data continuity, external failures and actual owner-device observations. Inspect actual entry points and chained dependencies; do not claim acceptance from screenshot images alone.
- Record each category as verified by source, executed CI, direct physical device, blocked by owner/backend evidence, or not yet inspected. Identify severity, root cause, code/test evidence, mitigation and exact next action for each P0/P1 finding. Review accepted previous work by delta; do not redo completed visual audits without new evidence. Unresolved material defects or missing physical S24 evidence make the *stable release gate fail closed*; normal feature PR CI and emulator builds may continue to establish evidence. An owner-authorized signed physical-test prerelease follows the separate candidate rule below.
- Treat owner D7 physical approval, W6.4 real-contract verification and D8 protected signing/publication as independent gates. Stable release/promotion requires actual evidence of the prerequisite checks and owner authorization. **Owner standing authorization 2026-12-04 (supersedes per-candidate confirmation):** proceed autonomously with rc31 and subsequent signed prereleases for S24 testing without asking for approval again, after the integrated source audit, six exact-head CI checks and documented unresolved physical evidence, through the existing protected workflow; requiring the new binary's physical acceptance before producing it is circular. Owner risk acceptance authorizes the candidate, not invented test success or Play Protect clearance. Never bypass Play Protect, modify live financial data as an audit shortcut, weaken CI/signing gates or infer stable approval from a candidate.

## Owner direction — independent Android PIN (2026-12-05)

- The owner explicitly approved removing Android's shared PIN and the necessary backend change. On 2026-12-06 the owner chose the normal signed physical-test prerelease on the same existing production Supabase/Vercel as Web and Windows, with no separate staging APK or USB requirement; dormant backend shared-PIN support may remain. Restore the original device-local Keystore PIN (4–12 digits) and Android system strong-biometric unlock/PIN fallback. Web/Windows shared PIN stays unchanged. Never request, configure, recover or transmit the common PIN from the new Android client.
- Preserve owner+AAL2/active-device/RLS and server authorization using the independent hardware-attested signed-app lease; no platform/UA/header-only exemption. See `docs/AUTH_SESSION_CONTRACT.md` and the Android-owned Web PR #699. Existing verifier survives upgrades; missing verifier requires fresh password + TOTP. Offline local proof permits encrypted owner cache/queue only, never protected API requests. Preserve all SMS and background-only Recents/foreground screenshot decisions.
- This replaces earlier #345 common-PIN compatibility and server biometric-enrollment requirements for Android. Do not publish a nonfunctional new APK before compatible backend integration/provisioning and all exact-head release gates. Physical S24 proof and stable production activation remain independent.

## Latest owner product direction — 2026-11-10

- **Android is a minimal daily-use companion.** Its three primary destinations are Αρχική, Κινήσεις, Κάρτες; the primary jobs are checking balances/recent activity and entering transactions quickly. **Exception explicitly required by the owner:** the three main Home accounts (cash, payroll, savings) retain the Web Dashboard account-card appearance and content **including their actual history curves, 30-day delta, account context/IBAN, savings comparison/target and account-specific actions**. Never flatten these three into amount-only rows. Only additional/secondary accounts remain compact. **Keep an accessible secondary Android Settings screen** for local appearance, visibility/privacy, device notifications, update/app version information and sign-out. Do not expose Web financial administration (budgets, taxonomy/provider/icon editing, backups, detailed reports) as regular Android navigation.
- Preserve existing finance/auth/offline/vault invariants and source identities. Hidden legacy UI code remains until independently safe to remove; do not strip persisted user data. Keep sign-out in native Android Settings and the quick privacy toggle on Home. Do not mistake simplified finance UI for removal of device/application settings.
- `docs/ADR-0002-mobile-top-level-navigation.md` supersedes the prior five-tab mobile navigation decision. On contextual workflows, use progressive disclosure rather than a new permanent root.

## Owner direction 2026-10-30 — native Android first, batch and final validation

- **Priority order:** correct broken Android user journeys, safe finance persistence, mobile usability/accessibility, then visual polish. The Web app is the authoritative **data/finance/security contract** and may supply domain test vectors, but it is **not** the UI/interaction/design template. Build idiomatic Kotlin/Jetpack Compose navigation, touch-sized actions, compact phone layouts, native privacy states, and meaningful responsive transitions rather than pixel-by-pixel web parity.
- **Avoid scope creep:** do not chase every unrelated Web feature, historical oddity or speculative corner case unless it affects correctness, safety, current user-visible behavior or an explicit owner request. Existing W1–W6 labels/counters remain historical progress bookkeeping, **not** a demand to clone desktop pages. Do not mark Web parity complete without evidence.
- **Larger product batches:** accumulate connected fixes, UI changes, component refactors and regression cases on the **existing active draft feature branch**. Prefer one reviewable PR per complete Android journey or substantial feature group, not one PR per guard, test assertion, file or status update. Inspect relevant source and self-review before the single final push. Do not run or repeatedly poll full CI for every edit; only targeted static checks during authoring.
- **One full final verification per feature batch** (not one global pass at the very end of the entire product): preserve repository's four exact-final-head PR merge gates — Project Tracking, Android CI, screenshot regression and hosted S24 instrumentation. They run once after the completed batch is pushed, with a necessary correction rerun only if an actual failure occurs. Never weaken or bypass safety checks to save time. Final physical Galaxy S24 owner acceptance is separate.
- Existing Android redesign is already implemented. Prefer closing concrete mobile feature gaps and real user-journey defects over continued narrow legacy-hardening work. Only perform backend/Web changes with fresh authorization. SMS #146 and native global PIN #345 remain out of scope until their separate gates.

## Web parity active workstream — mandatory for every future chat/agent

- Stable scope reference: `docs/WEB_ANDROID_RECONCILIATION_PLAN.md`, subject to the **newer owner-approved mobile-first and batched implementation direction above**. Current Web `MyFinHub/develop` is finance/backend reference ONLY, Android `main` is integration authority. The old `https://github.com/MariosGiannakaras/MyFinHub-Android-App/blob/v1.0.0-rc30/docs/UI_2026_REDESIGN_HANDOFF.md` is historical September redesign context, **not** a substitute for this plan.
- Current progress authority: `tracking/android-project-state.json` → `reconciliation_workstream.stages` (W1–W6, four subtasks each). `STATUS.md`, `TODO.md`, `docs/CURRENT_HANDOFF.md` are generated only by `python3 scripts/render_project_tracking.py`. Never maintain a second progress document or duplicate per-chat plan.
- Each substantive response MUST **lead with `Μέχρι deploy: X/8`**, from `tracking/android-project-state.json.deployment_progress`, plus current D-stage, branch/PR and validated/unmerged/physical-pending state. Also report `Web parity: X/6 implementations · Y/24 subtasks` when relevant to the workstream. Derive X/Y exclusively from completed, evidence-backed, integrated subtasks. Historical September redesign 10/10 and 40/40 must be labeled historical and not confused with current Web parity.
- A new chat/agent reads the minimal startup contract above, checks canonical state and the active live PR/check results, and opens the applicable plan/issue/handoff sections as needed. Resume the active unfinished batch without user repetition; do not redo completed audits absent new evidence. Keep next action, blockers and merged evidence durable in tracker, issues/PR/commits.
- Updated owner requirements (2026-11-10): Home's headline total = daily cash + payroll ONLY, excluding savings, other banks and cash reserve. **Preserve Cash, Payroll and Savings exactly as Web-style primary account cards, with visible real history charts, comparative/savings-target context, delta and per-account actions; only secondary account rows may be compact.** This account-card parity is an explicit exception to the general native-mobile adaptation rule. Keep Cards simple with useful credit-debt context and transaction entry. Native Android-only Settings, including app information and sign-out, remain accessible. Preserve native Compose, shared projections/mutations, security, offline and installed-data invariants. SMS import #146 stays excluded.
## Execution lanes, latency limit and merge authority

- Report **three independent lanes**: (A) implementation authored / self-review / actually executed local checks; (B) GitHub CI per-gate status tied to a specific commit; (C) PR integration and separate physical S24 owner acceptance. Never label code "tested" because tests were merely written.
- During development, prioritize implementation and inspect source/contracts, run narrow available checks, then commit a coherent batch. Do not launch a separate Android CI run for each file, documentation change or corrected test assertion. Bundle related fixes before pushing when possible.
- **No idle CI waiting in chat:** query workflow status once after publishing a final batch. If required gates are pending, report the exact verified state immediately; do not loop, repeatedly poll or spend minutes waiting for CI. On a later user turn, check the same immutable head and perform the next permitted action once gates are green. GitHub CI continues independently; never imply the assistant works in the background.
- **Low-latency tools:** batch independent GitHub reads, inspect only active PR and directly relevant paths, reuse retrieved state, avoid repeated repository scans, serial rereads, per-check narration and redundant status checks.
- **S24 test sharding:** two AndroidJUnitRunner matrix shards run the whole instrumented suite in parallel. The existing `s24-ultra-target-instrumented` required check is an aggregate AND gate: neither failed, skipped nor cancelled shards may pass. For the first sharding rollout, review both job logs and verify both shards have nonempty test sets and combined test coverage remains intact before merge. No test omissions or weakening are permitted.
- Never merge with required checks failed, skipped or pending. Before merge, verify all four required PR checks (Project Tracking, Android CI, screenshot regression, hosted S24 emulator) completed successfully on the same immutable final PR head. Separately flag post-merge CI and physical Galaxy S24 Ultra signoff.
- Detect and repair canonical tracking drift in the same substantive checkpoint; do not generate meta-only commits that restart full Android CI. Update the canonical JSON and regenerate all three derived files together. Current status must not refer to a merged branch as unmerged.
- Do not claim physical S24 acceptance, product parity, production release, or personal local test execution from CI results.

## Active Android workstream boundary and continuity

- The owner authorized repository cleanup and implementation of the September 2026 Android redesign. Earlier audit-only restrictions and old minimum-polish/final-completion claims do not govern this workstream.
- The completed September redesign was Android-only. Post-redesign cross-repository backend/API work is allowed only when the owner explicitly requests it in the current conversation; the 2026-09-25 synchronized card-secret task is an explicit owner-approved exception. Keep any shared change minimal and isolated.
- `docs/WEB_ANDROID_RECONCILIATION_PLAN.md` is the active Web parity specification. `https://github.com/MariosGiannakaras/MyFinHub-Android-App/blob/v1.0.0-rc30/docs/UI_2026_REDESIGN_HANDOFF.md` is historical. Older design documents and rc7 correction plans are historical evidence, not competing visual acceptance contracts. Preserve security, canonical data and release invariants.
- Edit current progress only in `tracking/android-project-state.json`; generate STATUS.md, TODO.md and CURRENT_HANDOFF.md with `python3 scripts/render_project_tracking.py`. Keep task IDs stable and attach validation evidence to completed subtasks.
- Report `Μέχρι deploy: X/8` first, then current Web parity X/6 and Y/24 as relevant; older September redesign 10/10 and 40/40 remains historical and separate from overall progress (6/6). Preparation is a separate 4-step checkpoint; do not count documents as implemented Android screens. Identify unmerged, untested and physical-acceptance-pending work explicitly.
- Finish one coherent slice at a time. Batch related component, screen, regression and tracking changes into a reviewable checkpoint. Run appropriate local/targeted checks first; use broader validation/full CI once the batch is ready. Collect findings from the current run before publishing the next correction batch. Avoid individual-file pushes and metadata-only commits that unnecessarily restart Android pipelines. Never weaken assertions, bypass required gates or report unexecuted checks as passed. Publish each coherent checkpoint with current tracking and an exact next action in its PR to main.
- A new chat resumes the recorded active branch/PR and first unfinished subtask when one exists; a completed workstream is not a new implementation authorization. Never start deferred issue #146 (SMS/notification transaction import) without a new explicit owner request. Update the specification only for a concrete implementation discovery or owner decision, recording the reason.
- Preserve unrelated changes. Remove a legacy component only when its production route has a tested replacement and remaining references/previews are accounted for. Keep screenshot evidence until a replacement has been rendered and visually reviewed.
- Standing authorization for signed test APKs applies to coherent integrated release checkpoints, not every routine compile/test or incomplete redesign slice. Do not request repeated release-candidate approval. Keep package/signing identity and installed-data compatibility; stable release still requires explicit physical owner acceptance. Integration into main is not stable promotion.

## Mission

Build a native Android client for MyFinHub that preserves the product's finance semantics and security boundaries while providing a mobile-first Android experience. The app must not be a WebView, PWA shell, browser launcher, or thin wrapper around the web UI.

This repository is the primary home of the Android workstream. The Android workstream owns end-to-end Android architecture, app implementation, mobile UI/UX, authentication/session persistence, biometric/PIN unlock, API/backend integration required by Android, Android-specific security, Android tests/CI, synchronization with the shared backend, and final APK build/signing/distribution when release work is explicitly in scope.

## Source of truth

The existing `MariosGiannakaras/MyFinHub` repository owns the canonical backend, Supabase schema/migrations, finance domain semantics, authorization model, validation rules, optimistic revision behavior, backups/audit behavior, and server-side card-secret vault. Do not duplicate or silently reinterpret these contracts in Android.

Another workstream owns general web/desktop implementation. Android work must not take over that scope.

When Android work depends on a backend change, inspect the current MyFinHub implementation and documentation first. Make only the minimum Android-required change and keep it isolated from unrelated web/desktop work.

## Cross-repository boundary for `MariosGiannakaras/MyFinHub`

Any Android-required change in the main MyFinHub repository must follow all of these rules:

- Never commit Android integration changes directly to `main`, or a branch owned by another workstream.
- Create and use an Android-owned branch with an explicit prefix such as `android/integration-*`, `android/auth-*`, `android/api-*`, or another equally clear Android-specific name.
- Do not refactor, clean up, reorganize, rename, or modernize unrelated web/desktop code, workflows, releases, documentation, architecture, or dependencies.
- Do not close, rewrite, or repurpose Issues/PRs owned by other workstreams unless it is strictly required for Android integration and the reason is documented.
- Keep every main-repo delta to the minimum necessary for the Android feature being implemented.
- Commits, Issues, PR titles/bodies, and relevant documentation must identify the change as originating from the Android workstream.
- Any cross-repo PR must target the repository's normal integration path but must remain an isolated Android-owned PR until the owning web/desktop workstream decides how/when to integrate it.

Every Android-originated main-repo change must explicitly record:

1. **Why required** — why Android cannot implement the feature correctly without this main-repo change.
2. **Exact change** — the minimal backend/shared contract delta.
3. **Android feature served** — the concrete Android screen/flow/capability that depends on it.
4. **Web/desktop impact** — whether behavior changes for web/desktop; expected default is no behavior change unless unavoidable and documented.
5. **Handoff note** — what the web/desktop workstream must know before integration/promotion.

If an Android requirement can be satisfied entirely inside `MyFinHub-Android-App`, do not modify `MyFinHub`.

## Android baseline

- Kotlin and Jetpack Compose.
- Material 3 and Material 3 Adaptive.
- Compose-first, single-activity navigation unless a documented Android platform requirement justifies otherwise.
- Navigation must support Android predictive back and preserve top-level destination state.
- Layout decisions use window size/posture, not hard-coded phone/tablet device labels.
- Do not lock orientation or assume one aspect ratio.
- UI state follows unidirectional data flow with lifecycle-aware ViewModels/StateFlow.
- Prefer platform/Jetpack components over custom substitutes when they provide equivalent behavior and accessibility semantics.

## Mobile design rules

- Do not port desktop layout geometry. Port user goals, information hierarchy, finance semantics, and workflows.
- Compact layouts use progressive disclosure, list/detail navigation, bottom sheets, dedicated edit screens, and contextual actions instead of desktop tables, multi-column forms, hover affordances, or dense toolbars.
- Primary compact navigation must remain within Material guidance (normally 3-5 stable top-level destinations).
- One primary quick action may use a FAB when contextually justified; avoid competing global FABs.
- Never make a destructive or essential operation gesture-only. Gestures may accelerate an action but must have a visible/accessibility equivalent.
- Interactive touch targets are at least 48dp.
- Support system font scaling, TalkBack semantics/traversal, sufficient contrast, reduced motion where applicable, keyboard/focus behavior, and non-touch input on larger devices.
- Sensitive values must not be exposed in agent-created screenshots, logs, accessibility labels, analytics, test fixtures, or preview/golden data. The owner-authorized foreground system capture exception is specified below.

## UI review/output rule

- Internal bootstrap shells, test harnesses, placeholder screens, infrastructure renders, and synthetic proof-of-render screenshots are validation evidence, not user-facing UI review material.
- Show the user screenshots only after a real application screen or coherent user flow has been implemented to a reviewable state.
- When a real UI checkpoint is ready, publish/render the actual Compose UI and present those images for review before treating the visual direction as settled.
- Screenshot tests may still use synthetic data, but the layout/component hierarchy must be the real application UI rather than a temporary bootstrap placeholder.

## Owner capture policy — 2026-12-05

- The owner explicitly requests unrestricted user-initiated screenshots/screen recording whenever MyFinHub is visible in the foreground, **including explicitly revealed card values, IBAN, auth, bank SMS, receipt/QR and all dialogs**. Do not apply route-, dialog-, or reveal-based capture restrictions. This is a deliberate exception to the former revealed-card and SMS capture policy.
- On API 33+ disable Recents task thumbnails before rendering via `Activity.setRecentsScreenshotEnabled(false)`; the host alone protects its window when stopped and clears that protection when visible again. Pre-33 lacks a dedicated Recents API; use the activity pause/resume fallback, not an always-secure window. No new permission, auth, masking, vault, clipboard, owner/AAL2 or background-redaction change.
- Real financial/credential/secret values must never be embedded in agent-created screenshots, logs, test fixtures, golden images, repository artifacts or analytics. This rule does not prohibit the owner's explicitly requested on-device foreground capture. OS/device/admin restrictions are not overridden.

## Security invariants

- No service-role/secret Supabase key in the APK.
- No `CARD_VAULT_KEY` in the APK or repository.
- Finance mutations continue through the canonical MyFinHub API/security boundary unless an explicit architecture decision replaces that boundary with equivalent or stronger enforcement.
- Native bearer-session support must preserve valid Supabase session + configured owner UID + AAL2 + RLS/RPC + revision/validation requirements.
- Web/desktop cookie and same-origin protection must not be weakened to support Android.
- Durable FinanceData remains server-side by default; do not introduce a second canonical Room/SQLite finance database.
- PAN/expiry/CVV use the shared owner+AAL2 server-side encrypted card vault. Legacy Android Keystore card-detail/CVV stores are migration-only and must be cleared after a successful server sync; they are not the product source of truth.
- Never commit real finance data, credentials, JWTs, refresh tokens, PAN/expiry/CVV, vault keys, signing keystores/passwords, or APK/AAB binaries to Git history. Approved signed release binaries belong only in the explicitly authorized release/distribution channels.

## GitHub workflow

- Work is tracked by Issues.
- Use short-lived branches from `main` and PR back into `main` for Android-repository implementation/research batches.
- The sole permanent branch is `main` after the owner-directed post-rc34 consolidation. Preserve exact protected CI/source/release gates; integration on main does not imply stable publication or physical acceptance. Production signing/publication is deliberate and separately traceable to approved immutable source and release tags.
- Keep durable decisions in `docs/`; update current progress only in `tracking/android-project-state.json` and regenerate `STATUS.md`, `TODO.md`, and `docs/CURRENT_HANDOFF.md`. Keep historical decisions/evidence in Issues, PRs, and commits.
- Public source is intentional. At an owner-authorized release checkpoint (including standing authorization for signed physical-test prereleases), protected workflows may publish approved production-signed APK/AAB/checksum artifacts to GitHub Releases and the documented private update channel. Signing keys, passwords, tokens and other secrets must never be exposed as artifacts, release assets, logs or repository content.
- Routine development does not need signed APK production. Final APK/build/signing/distribution work happens only at an explicit release checkpoint.
- Google Play-distributed builds must use Google Play's update mechanism and must not request MyFinHub's direct package-install/self-update permissions.
- Pin third-party GitHub Actions by immutable commit SHA where practical. Prefer first-party GitHub/Gradle/Android tooling and least-privilege `GITHUB_TOKEN` permissions.

## Validation order

Run the narrowest relevant validation first, then broaden only as needed:

1. Kotlin/unit tests for changed domain/client logic.
2. Compose component/feature tests and screenshot validation.
3. Android Lint/static checks.
4. Instrumented Compose tests on build-managed devices for affected screen classes.
5. Full debug/release assembly as appropriate.
6. Release-path checks when explicitly requested: signing certificate fingerprint, APK verification, SHA-256, install/upgrade smoke, critical user journeys, and distribution.

Performance conclusions must come from release/benchmark builds. Use Macrobenchmark/Baseline Profiles for critical journeys rather than debug timings.

## Scope discipline

Do not invent new finance semantics while adapting the UI. Preserve unrelated user changes. Avoid broad cleanup, speculative features, whole-repository rewrites, or premature abstraction. Stop when the acceptance criteria for the tracked Issue/PR pass.
