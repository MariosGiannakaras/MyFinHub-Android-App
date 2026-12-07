# D7 integrated deep audit before the next distributable APK

**Audit start:** 2026-11-22. **Implementation baseline:** Android `develop` merge `c306ab4c9f4bf6ab3131cd0179eb2ef7bf35c4ca` (PR #506, six of six required gates green). **Scope:** native daily companion (Home / Activity / Cards / Quick Entry / device Settings), direct dependencies, offline finance, card secrets, update/install and source-backed user journeys. **Decision: BLOCKED — not a release approval.**

This is a living, evidence-based audit checkpoint, not a claim that inspecting a file or viewing a screenshot proves runtime correctness. Existing verified evidence is reused; source inspection, hosted test execution, actual phone operation and backend verification are separate evidence classes. The pre-APK decision must be reevaluated after this source branch is tested/merged and after any subsequent production source changes. The authoritative change status belongs only in `tracking/android-project-state.json`.

## Status by risk domain

| Domain | Scope and strongest evidence available | Status for distributable APK |
|---|---|---|
| 1. Primary navigation and workflows | Three root tabs Home / Activity / Cards; native secondary Settings and Quick Entry. Source-backed journey fixes #502–#505 each passed all six exact-head gates and merged. Home alert identity now checks the full scheduled source rather than first match. | **Source/hosted CI accepted on merged baseline; physical S24 still needed** |
| 2. UI/UX, responsive and accessibility | Official synthetic Compose screenshot artifact run `44927422834`: 102 PNGs grouped into 11 journeys, including dark/light/large-type reference variants; 15 reviewed contact sheets. Card Detail action correction #503 re-rendered three goldens. Compose semantics and scrolling tests cover selected flows. | **Partially verified; actual owner gestures, TalkBack, font scale and scroll on S24 outstanding** |
| 3. Financial ledger/account/credit math | Shared canonical projections, strict monetary value and date validation, unique source identity and real card-purchase/payment guards inspected. Past green exact-head Android unit/emulator tests exercise fixture flows. Historical owner GET failure and November credit records do not become resolved by this. | **Blocked on real finance GET and reported missing purchase linkage** |
| 4. Offline persistence and reconnect | `EncryptedFinanceLocalStore` uses Android Keystore encryption, preserves v1 keys, keeps server snapshot separate from durable pending intents and validates optimistic replay. *New audit finding:* `distinctBy(intentId)` previously coalesced all persisted intents before duplicate checking, silently discarding conflicting work. This checkpoint adds a legacy/generic merge that rejects conflicting IDs and never downgrades NEEDS_REVIEW. A failed restore now retains IV/ciphertext and places its owner slot under a durable recovery hold, rejecting overwrite and halting the ViewModel sync path. The former v1 single slot is read without deletion; new encrypted writes use SHA-256-fingerprinted per-owner slots so a different login cannot overwrite the previous owner's never-sent work. | **PRs #506 and #508 six exact-head gates SUCCESS and merged; physical encrypted-cache migration/recovery still unverified** |
| 5. Authentication, privacy and secrets | Source uses early API33+ Recents snapshot disable, pre-33 secure flag, restricted revealed-card `FLAG_SECURE` leases and transition grace; offline cache is owner-scoped. Private card copy actions are sensitive. Previous rc18 physical recording exposed full card secrets during navigation; #487 correction exists and rc19 includes it. | **Physical rc20 screenshot/Recents and screen-recording retest mandatory; PRs #509/#510 merged, offline-vault follow-up pending CI** |
| 6. Network failure/sync authorization | FinanceRepository separates read retries from non-retried money writes, guards stale response epochs, validates documents and fences rejected finance reads. Legacy owner GET `/api/data` HTTP400 `INVALID_DATA` was not reproducible in later read-only projections; old server logs have expired. | **Blocked — no verified resolution or authorized server change** |
| 7. Installer, release and integrity | Manifest disables Android backup, exported launcher only, internal update receiver, `REQUEST_INSTALL_PACKAGES` (user-confirmed install); no unattended-update permission in observed manifest. Protected production workflow resolves an exact green source PR, checks package/version/direct APK permissions and protected signer. rc17 was Play Protect-blocked; owner later reported rc18 allowed, but rc19/rc20 physical verification is pending. Public rc20/10019 supersedes rc19 for latest-version preflight, but neither version has an owner-completed physical acceptance record. | **Public rc20 publication metadata verified; no new build, release or installation authorized by this audit** |
| 8. Integrated physical acceptance and release decision | Owner Galaxy S24 Ultra only. Verify exact installed version/signer continuity, existing session/local cache and queue preservation, Recents/screen recording and card secret expiry, live GET and two historical card purchases, transaction create/pay/edit, offline→online exactly-once behavior, accessible scrolling and updates. | **Not run against a new candidate. D7 and D8 remain open** |

**Source review coverage:** 7/8 domains reviewed with available code/previous evidence. **Release-cleared:** 0/8; a source review alone does not clear a device-dependent domain. No percentage of application completion is inferred from these audit counts.

## Confirmed risks and priorities

1. **P0 / physical security acceptance:** rc18 screenshot recording showed PAN/expiry/CVV during a transition. The #487 root secure-window fix was in rc19, but there is no verified rc19 or newer rc20 Galaxy S24 Ultra screen-recording/Recents result. No new APK can be accepted based only on `FLAG_SECURE` source code or emulator snapshots.
2. **P0 / finance contract:** The owner-observed 2026-11-12 GET `/api/data` HTTP400 `INVALID_DATA` and two reported unlinked credit purchases remain unresolved. Do not change server finance, delete/recreate transactions or infer linkage without authoritative live evidence and authorization.
3. **P1 / pending mutation integrity, code finding:** In `EncryptedFinanceLocalStore.load`, `(generic + migratedLegacy).distinctBy(intentId)` made the following duplicate-ID check vacuous. Two different intents sharing an ID could have silently lost one operation during offline recovery. New helper `mergeRestoredPendingMutations` validates duplicates *within* each stored format, compares cross-format migration kind and payload exactly, preserves deterministic replay order, and promotes review state to `NEEDS_REVIEW` whenever either copy requires it. Unit tests cover distinct replay, matching migration, conflicting collision, same-format duplicates, and review-state safety. Test authoring is **not** a passed build.
4. **P1 / invalid encrypted cache recovery, source correction authored:** The previous `load()` called `clear()` on all decryption, replay and structural failures. The new path retains the original encrypted IV/ciphertext, persists either the legacy `finance_recovery_hold` or scoped `finance_recovery_hold_owner_<SHA256-userId>`, throws `FinanceLocalRestoreException` and refuses writes to the affected owner slot. A legacy/global hold also blocks new writes until deliberate destructive recovery. `FinanceProductViewModel.loadFresh` treats this as a non-retryable owner-facing recovery failure rather than proceeding to GET/replay/write, and offline mutation fallback also refuses creation. Android instrumentation tests force decryption failure and verify IV/ciphertext persistence and blocked overwrite across new store instances; six JVM migration tests also run. **PR #506 passed the required six exact-head gates and merged as `c306ab4`.** This quarantines rather than recovers the snapshot: no owner-friendly export/recovery UI or physical corrupted-cache test is complete; do not call it lossless recovery.
5. **P1 / owner-switch durability, source correction authored:** On the old single-slot `finance_offline_v1`, a second user's valid server GET could overwrite the earlier owner's encrypted pending queue. The new code saves each owner into an independent hashed-identity key pair within the existing encrypted DataStore; the old unscoped bytes remain unchanged. On a new install, the matching owner reads its own slot. On an upgrade, if that owner has no scoped data, loading falls back to the prior v1 slot; an owner mismatch safely returns null and the second owner writes only their own scoped slot, not over v1. A scoped owner mismatch or corrupted slot fails closed. Dedicated Android tests restore separate owners' queues, simulate a real v1 on-disk payload by moving the original Keystore ciphertext into legacy keys, switch owner before migration, verify the legacy bytes remain identical, and test per-owner corruption quarantine. The existing `clear()` remains explicit/destructive for the entire DataStore and is not called on login/logout. **PR #506 six exact-head gates passed; owner physical installed-data migration not verified.** Physical migration and installed-data acceptance remain open.
6. **P1 / release-source drift:** the newest publicly visible prerelease is rc20/10019, tag source `0285a8724605c025e39a049884bf552484c0fea7`. It predates merged PR #506 (and later Android `develop` changes), so its code is not the current integrated audit baseline. A green CI on these later branches cannot be used as the signer/Play Protect/physical approval for a new APK.

## Dependency-chain test matrix

| Journey | Checkpoints required | Current evidence/limitation |
|---|---|---|
| Home → Accounts → Activity Detail → Edit/Delete | Cash/payroll-only Home total; full 3 primary account history charts, privacy state; unique account & transaction IDs; no stale detail mutation | Existing Compose/unit CI plus #504; S24 tactile/accessibility result missing |
| Home scheduled alert → Detail → Hide / contextual Activity | Source-wide alert identity, duplicate source beyond top-two cutoff, live revalidation after refresh | #505 exact-head six gates green and merged; physical live data not exercised |
| Cards → secure details → Back/Recents/Quick Entry | Card identity, AAL2, masked/unmasked card secrets, screenshot/recording, no secret under outgoing scene, expiry/clipboard | Source/hosted tests and #487; rc19 physical capture pending |
| Expense → Credit Purchase → Partial Card Payment | Exact card/statement identity, signed amount and account balance, as-of debt, pending/success, no false zero-debt error, mutation acknowledgement | Golden/Compose and credit regression tests; actual owner card history/GET unresolved |
| Offline transaction → device process death → reconnect | Last accepted server state, encrypted owner-only snapshot, durable intent order, safe retries and NEEDS_REVIEW when response ambiguous | PR #506 duplicate migration, scoped-owner/legacy v1 and recovery-hold tests passed six exact-head CI gates; physical installed-data/owner-switch and exactly-once acceptance unresolved |
| Home visibility → Settings → Activity → app background | One local visibility setting and masked amounts; secure recent-task snapshot, re-lock, no unintended state reset | #504 Compose test green; physical Recents/biometric session retest missing |
| Protected private updater → in-place install | Same package/signing key, exact version, user confirmation, manifest check, preserved installed local data, Play Protect result | Release gates source checked; no new release authorized or physically accepted |

## Gate and permitted work

- During this checkpoint, continue **source changes, narrow unit/instrumentation tests, GitHub PR review and standard CI**. Do not run a protected production publisher, generate a new distributable signed APK or promote `main`.
- Audit completion requires no unresolved P0 and a documented disposition for every P1; verify all affected tests on the final exact branch head, both S24 emulator shards, all Compose golden comparisons, review actual rendered changes, and independently obtain physical S24 confirmation. A new release-source SHA needs revalidation, not copy-pasting a previous green result.
- Never use backend modifications, delete user finance records, bypass Play Protect, rotate the enrolled signer or unlock hidden finance administration to satisfy an audit item.
- **Owner action (when requesting physical gate):** test only a verified, explicitly identified release candidate on the supported Galaxy S24 Ultra, report displayed version, Play Protect and install result, confirm current session/local financial state survived, check card-secret screen recording and Recents, check canonical finance GET and card purchase/payment linkage, and report screenshots/codes **without card numbers, CVV, credentials or account secrets**. Device work is not performed by CI.

## Evidence boundaries and follow-up

Merged PRs #502 (card payment wording), #503 (Card Detail goldens), #504 (Activity ID/Settings privacy) and #505 (scheduled alert ID) each had six exact-head green gates and merged into `develop`. Their success is *not* proof of live backend, installed upgrade or physical owner acceptance. PR #506's immutable final source head `5d449b83e8e681f30923fd458ff7a37e243a09ca` passed all six mandatory gates (tracking, Android verify, 102 official Compose screenshots, S24 emulator shards 0 and 1, aggregate). It was squash merged to `develop` as `c306ab4c9f4bf6ab3131cd0179eb2ef7bf35c4ca`. Earlier Maven Central HTTP 429 dependency failures were unrelated to product screenshot differences and were not used as merge evidence. The deep audit remains open after source merge: signed release source, real phone and live finance acceptance are separate gates.

**Latest published candidate reconciliation — 2026-11-22.** Public GitHub Releases records `v1.0.0-rc20` / versionCode `10019` published on **2026-11-19 23:56 UTC** (2026-11-20 Greece time), newer than rc19. The direct APK asset is `MyFinHub-1.0.0-rc20-10019.apk`, **4,012,124 bytes**, with GitHub asset digest SHA-256 `f64c3bc9c2e6972896ab1ca3429ea6ef6c29fdd1e2a58f4ab0cddc70f1b23f6f`. The tag points to source commit `0285a8724605c025e39a049884bf552484c0fea7`. The release page describes an enrolled-signer direct APK and a Play-policy AAB, but this public metadata **does not** prove which APK is installed, its physical signer continuity, Play Protect disposition, real Galaxy S24 Ultra capture protection, preserved user data, GET /api/data or historical card purchase linkage. The rc20 owner test remains **not assessed**. Earlier rc19 observation remains historical evidence, not an alternative current release pointer. No new build or signing requested.

**Read-only phone preflight:** `scripts/s24_physical_preflight.py --expected-version-code 10019 --json` now accepts precisely the known rc20 code/name pair, while older rc19 is reported as older and unknown rc21 remains unrecognized. The output never claims signer verification, physical acceptance or Play Protect clearance. Do not install, bypass protection, inspect card secrets or collect credentials as part of this preflight. The 8-domain release decision remains **BLOCKED**.


## 03e additional failure-mode review: unreadable encrypted DataStore

**Confirmed source gap at the installed-file boundary.** The #506 encrypted-cache recovery
hold began *after* `context.financeOfflineDataStore.data.first()` returned. If reading
the preferences file itself throws an I/O or corruption exception, that error bypassed
`FinanceLocalRestoreException`, which is the ViewModel's fail-closed signal. A
failed `holdForRecovery()` write could likewise leak a raw storage exception instead
of the recovery signal. This is a structural gap, not proof that the owner's phone
currently has a corrupted DataStore.

**Correction integrated through PR #508:** Convert non-cancellation read and hold-write
failures into `FinanceLocalRestoreException`, preserving `CancellationException`
semantics. The existing `FinanceProductViewModel.loadFresh` handler can then refuse
server GET/queued write/replay, clear only volatile finance state and show its
nonretryable owner-guidance message that explicitly distinguishes no app-initiated deletion from guaranteed recoverability. The encrypted preferences file is **not cleared
or replaced**. When the underlying DataStore is unwritable, a durable hold cannot
be claimed to exist; the current attempt still fails closed. Recovery from actual
corruption is not implemented.

**Hermetic Android regressions authored:** inject a DataStore whose read throws
`IOException` while another valid cache retains its queued intent; inject a partial
owner slot whose hold write also throws; verify original IV/ciphertext and queued
work remain unchanged; verify cancellation is propagated, not mislabeled as
corruption. The existing owner-scoped/v1 migration and other #506 checks remain
unchanged. These tests passed all six final-head PR #508 gates and merged in `develop` as `27351d0231c24583a1ed8e33095034ea0681d677`. They do **not** establish physical corrupted-cache recovery.

**Gate:** owner physical S24 encrypted-install upgrade/capture/Recents, real finance
GET and historical card-linkage evidence are still independent blockers. Neither
this source correction nor hosted emulator testing authorizes a new signed APK.


## 03e additional privacy review: owner/bearer transition before Compose attachment

**Concrete source-level issue.** In `MyFinHubRoot`, `authState` can already be
`Ready` for user B or a refreshed bearer, but the finance and card-secret
ViewModels are attached in `LaunchedEffect(authState)` **after** the current
composition. Until that effect runs, the root previously forwarded the
observed old owner's `FinanceProductState.Ready`, potentially revealed
`CardSecretUiState.Revealed` (PAN/CVV), and a pending vault cleanup state
to the new authenticated screen. Owner-scoped IBAN and history were already
guarded during that gap; finance/vault screen state was not. This is
confirmed by reading the dataflow, not by a reported physical incident.

**Targeted fix authored on the same integrated D7 audit:** Shared
`matchesSensitiveUiSession` checks exact owner ID, access bearer and AAL,
not refresh-token text. The root masks finance presentation as `Loading`,
card secrets as `Hidden` and vault cleanup as `Idle` until the new
authentication identity matches the corresponding ViewModel's attached
session. This masking also applies to root-level auth-rejection effects,
finance diagnostics and root secure-vault cleanup decisions, avoiding
misattributing a stale authentication error to a new user. On owner switch,
`FinanceProductViewModel.attachSession` also immediately clears prior
`Ready` state and sync timestamp **before** asynchronous new-owner loading.
`CardSecretViewModel` already redacts the old vault state when attached;
the new root gate closes the earlier pre-attachment frame.

**Preventive tests authored:** JVM checks null/new-owner/bearer/AAL
mismatches and refresh-only preservation; JVM presentation tests verify
that stale finance errors, PAN/CVV and cleanup states cannot reach the new
session; S24 instrumentation now checks actual card-secret ViewModel
attachment and transition authority. **PR #509 passed all six exact-head GitHub checks at
`53b51b9952be2abbbdcbb91eb95c254f4bda3827` and squash merged to
`develop` as `75a42a8ce4ac459b25e49500cb6bbbf8567e312d`. This is
hosted source/test evidence, not physical S24 verification.**

**Release gate unchanged:** This is not proof that real Samsung Recents,
screen recording or a new in-place installed APK is secure. The latest
public rc20 predates these changes. No APK/publication, backend mutation,
or real finance data test is authorized by this checkpoint.

## 03e follow-up: same-owner authority reattachment and server snapshots

**Confirmed source-level gap after PR #509.** `FinanceProductViewModel.attachSession`
cancelled old bearer/AAL work but revoked visible `Ready` or `AuthRejected`
only for a *different owner*. A same-owner bearer rotation or assurance change
advanced `currentSession` before the asynchronous load, so the root's new
session match could temporarily reauthorize an old finance frame. Separately,
`MyFinHubRoot`'s in-memory account metadata/IBAN and history session keys
included owner and access bearer but omitted AAL, allowing an AAL-only
transition to reuse an earlier snapshot before its clearing effect.

**Correction on branch `android/d7-auth-transition-finance-metadata-boundary-20261122`:**
- Synchronously revoke the previous finance presentation and sync timestamp
  for every owner/bearer/AAL authorization transition, without discarding
  per-owner encrypted local snapshots or durable pending mutation intents.
- Bind account metadata/IBAN and finance-history snapshots to owner, bearer
  and AAL, preserving refresh-token-only changes as the same authority.
- Apply the exact session check to late server snapshot publication,
  IBAN write eligibility and subsequent response/reload publication.
- Fence delayed provider metadata, recurring-service assets, device-list
  and revocation callbacks by owner/bearer/AAL and online authority; cancel
  outstanding device-revocation controller work on authorization change.
- Add JVM regressions for owner, bearer, AAL, refresh-only, offline, and
  unauthenticated transitions, revoked finance presentation and delayed callbacks.

**Integration:** PR #510 final head `d2eb38398ca3397e27c899433f65b7c09c680809`
passed all six required exact-head checks (the first S24 shard passed on a
targeted rerun of an unrelated budget UI-test failure). It squash merged
to `develop` as `4ffdc13baf3141c4edf7de4a0a16222c714628de`.
No hosted CI result establishes physical S24 privacy acceptance.
Latest public rc20/10019 predates these corrections. The installed signer,
Play Protect, Recents/card recording, encrypted-cache continuity, finance
GET400 and missing historical credit-purchase linkage remain independent
release blockers. No new signed APK or backend changes are authorized.

## 03e follow-up: offline-ready card vault authority

**Confirmed source-level privacy defect after PR #510:** The root's card-vault
display authorization matched owner, bearer and AAL but did not check the
auth shell's `offline` flag. A successful AAL2 vault read could therefore
remain visible in `Ready(session, offline = true)` after failed server
revalidation with the *same* bearer. `CardSecretViewModel.attachSession`
similarly had no offline authority input and could continue allowing card
reads/writes or publish delayed responses without server revalidation.

**Correction on `android/d7-offline-card-vault-authority-20261122`:**
- Root hides card secrets and cleanup presentation synchronously for an
  offline-ready auth frame, even before its attachment effect runs.
- Card-secret controller accepts validated server-access authority separately
  from the owner/bearer/AAL identity. A same-session online-to-offline change
  revokes visible PAN/expiry/CVV and invalidates delayed reads/cleanup results.
- Offline card requests do not contact the server. Mutations remain blocked,
  caller credential buffers continue to be zeroed and no automatic secret
  re-reveal occurs on reconnect until an explicit card open.
- Owner transitions also clear hidden prior-owner card IDs, rather than only
  the visible PAN/CVV, and pending cleanup cannot cross the owner boundary.
- JVM and Android instrumented tests cover offline Ready masking, immediate
  redaction, blocked reads/writes, stale delayed server callbacks and
  old-owner card-pointer invalidation.

**Integration:** PR #511 final head `ca3fad7fb6069a921d85fd33fc202c44c9cc3591`
passed all six required exact-head checks and squash merged to `develop`
as `2fdac0fb6edd0cba5bc4bde8000c00f481375f16`. These are hosted
source/test results, not real Samsung screen-recording/Recents evidence,
signer/Play Protect or installed-data continuity. Public rc20/10019 predates
the changes; no new signed APK or backend mutation is authorized.

## 03e follow-up: server-confirmed card cleanup in a pre-attachment frame

**Confirmed source-level session race after PR #511.** The root
`LaunchedEffect(authState, financeState, cardSecretCleanupState)` checked
only whether the auth shell was online Ready at AAL2 before calling
`FinanceProductViewModel.serverConfirmedPendingSecretCleanupIds()` and
`CardSecretViewModel.purgeCard()`. Authentication changes can reach Ready
for a new owner/bearer *before* the attachment effect has replaced the
prior finance controller's server marker and the card-vault session.
The previous rendered-state masks do not guard this non-rendering action.
A stale card ID could therefore be selected for destructive vault cleanup.

**Source mitigation on `android/d7-vault-cleanup-session-guard-20261122`:**
- Gate automatic cleanup on **both** finance and card-vault ViewModels
  matching the current authenticated owner, bearer and AAL, with online
  AAL2 required and offline Ready rejected.
- Key the cleanup effect on both attachment authorization booleans to
  re-evaluate it after the controllers attach, without polling or
  suppressing legitimate confirmed cleanup.
- Independently reject explicit CardSecretViewModel purge initiation
  without online AAL2 authority.
- Add JVM transition cases and emulator-facing regressions proving
  downgraded/offline purge is inert and does not delete local vault values.

**Integration:** PR #512 exact head `f5592eb1f02e1f8cdfac365b3988ad1bab17a3cc`
passed all six required checks (Project Tracking, Android CI, screenshots,
both emulator shards and aggregate). Squash merged to `develop`
as `77e65e1944f7d78979d7a52645a4bd6ce6a75477`.
Physical S24 Recents/recording, encrypted-cache preservation, live GET and
historical purchase linkage remain unverified. D7 and D8 are blocked.

## 03e follow-up: network loss, finance cache provenance and revalidation

**Confirmed source gap after #512:** The controller's `networkStatus.drop(1)`
collector returned immediately on OFFLINE/UNKNOWN, leaving an existing
`FinanceProductState.Ready(offline = false)` visible after connectivity was
lost. On reconnection, no GET was scheduled when there were no pending
mutations, and during the next GET the cached `Ready` was re-labelled
`offline = false` before any server response. This could incorrectly
represent old balances as newly server-confirmed.

**Source correction on `android/d7-finance-cache-disclosure-revalidation-20261122`:**
- On disconnection, immediately mark a previously online finance presentation
  offline and preserve its projection and in-flight saving guard. Use the
  existing pending-count projection so pending work is disclosed rather than
  silently masked.
- Set `reloadWhenOnline` even without pending mutations, so reconnect runs
  a fresh read before claiming server authority.
- Keep previously cached/reconnected finance values labelled offline while
  the GET is still in flight; only an accepted response may restore online
  provenance. If connectivity drops during a successful read/write callback,
  leave the UI offline and keep a revalidation request queued.
- JVM truth-table tests distinguish validated online, offline, UNKNOWN and
  prior cached status. No new finance schema, store migration, backend write,
  release publication or secret permission changes.

**Integration:** PR #513 exact head `5dabe3fa994cf57d5c5bb6fcd76693595a4fd3d6`
passed all six required checks (Project Tracking, Android CI, screenshots,
both hosted S24 shards and the aggregate). Squash merged to `develop`
as `861259a2326b702f90463aeac6681430e6da4561`. No owner physical
S24, installed-data, GET400 or card-linkage issue is resolved by CI.

## 03e follow-up: auth-offline authority with network still connected

**Confirmed product privacy/provenance gap after PR #513.**
`AuthShellUiState.Ready(session, offline=true)` can occur after a failed
server-session revalidation while Android still reports a validated network.
If the same owner, bearer and AAL were previously online, the root's
`financeSessionAuthorized` still matched the prior attached token until
`LaunchedEffect(authState)`; and `FinanceProductViewModel.attachSession`
updated `automaticSyncAllowed=false` but kept its existing
`FinanceProductState.Ready(offline=false)`. The offline connectivity
collector added in PR #513 never runs in this case because connectivity
itself did not change. The screen could thus imply recently authenticated
online balances, while the auth shell had withdrawn server authority.

**Source correction on `android/d7-finance-auth-offline-authority-20261122`:**
- Finance presentation authority now includes the attached validated-online
  flag as well as exact owner/bearer/AAL identity. Root checks the expected
  flag from the auth shell before composing, masking the stale pre-attachment
  frame; refresh-token-only changes do not revoke the same authority.
- The attached online/offline flag is exposed via a separate reactive StateFlow,
  allowing Compose to re-evaluate the root gate even when the finance Ready
  state was already offline and would otherwise emit no new state on attach.
- On same-session online-to-offline validation failure, synchronously
  re-label the current projection as offline and preserve in-flight saving
  guard and encrypted pending mutations. Set `reloadWhenOnline` so the
  next validated attachment triggers a server read.
- Reconnected same-owner online attachment retains the offline presentation
  while the accepted GET is pending, as implemented by merged PR #513.
- JVM tests cover identical owner/bearer/AAL, refresh-only, changed bearer,
  owner and AAL, initial null attachment, and online/offline transition
  directions. No server schema, signing, installed data or permission changes.

**Integration:** PR #514 final head `2bdf6606ce9ac2ebbd6db20e84e202e0863acce3`
passed all six required exact-head checks (Project Tracking, Android CI,
screenshot regression, both S24 emulator shards and aggregate) and
squash merged to `develop` as `5621add63402fcd6189b680c03696abe92f79635`.
Physical S24, installed data, GET400 and historic card linkage remain
independent release blockers.

## 03e follow-up: server-scoped device and provider metadata after auth revalidation

**Confirmed source-level stale-state path after PR #514.**
The same-owner, same-bearer, same-AAL online→offline auth revalidation
transition updates `automaticSyncAllowed`, but previously retained
`DeviceSessionsUiSnapshot(loaded=true, revokingSessionId=...)`,
financial-provider catalog and recurring-service assets. The root masks them
while offline, but once validated online authentication resumes with the
unchanged bearer, `attachSession` may skip fresh metadata/device GET because
the old records are still nonempty/loaded. An interrupted other-device revoke
can therefore remain stuck in a permanent revoking state, even though the
server might already have processed the request.

**Source mitigation on `android/d7-session-metadata-revalidation-20261122`:**
- Treat changes between validated online and offline auth, in either
  direction, as a server-metadata authority transition even when owner,
  bearer and AAL are unchanged. Refresh-token-only rotation does not
  invalidate a still-validated session.
- On same-session online→offline revalidation failure, cancel metadata,
  recurring asset, device GET and revoke controller jobs; reset only the
  in-memory server-scoped snapshots. Retain encrypted finance cache and the
  durable pending money mutation queue.
- On verified online reattachment, empty/unloaded snapshots trigger fresh
  metadata/device GET, not an automatic retry of an ambiguous revoke POST.
- Give every auth authority change a monotonically increasing metadata epoch
  and check it (along with coroutine cancellation and exact owner/bearer/AAL)
  before publishing delayed server callbacks. This also fences ABA transitions.
- Add JVM cases for offline↔online, refresh-only, owner, bearer and AAL.
  No backend mutation or new permissions.

**Integration:** PR #515 final head `1f23d832e4ac63803b5e411a1c2e75c665cde5e7`
passed all six exact-head CI checks (tracking, Android CI, screenshot regression,
both S24 emulator shards, and aggregate) with no outstanding reviews or base drift.
Squash merged to `develop` as `f98a2ca058da63953a6891d0991abed803168ce2`.
Physical Galaxy S24, real GET400/credit linkage, installed signer/Play Protect,
Recents/capture and in-place encrypted update remain unverified release blockers.

## 03e follow-up: revoked card-vault display on physical network loss

**Confirmed source privacy gap after PR #515:** `AuthShellViewModel`
reacts to online reconnection for an *offline Ready* session, but does not
turn an existing `Ready(session, offline=false)` into offline on loss of
Android connectivity. The root's card-secret presentation and
`CardSecretViewModel.attachSession(allowServerAccess = !state.offline)`
were keyed only to the auth shell. A previously revealed PAN/expiry/CVV could
therefore remain visible when network becomes OFFLINE/UNKNOWN while auth
stays Ready; the card-secret ViewModel also retained an authorization for
more remote reads. This is a source-level finding, not confirmed S24
recording evidence.

**Source mitigation on `android/d7-card-vault-network-revocation-20261122`:**
- Require **both** non-offline authenticated Ready *and* validated
  `NetworkStatus.ONLINE` before exposing any observed card-secret state or
  vault cleanup to Compose. OFFLINE and UNKNOWN hide them immediately in
  the next recomposition, before attachment effects execute.
- Independently bind the card-secret controller attachment to
  `LaunchedEffect(authState, networkStatus)`, revoking revealed secrets,
  in-flight read/write generations and cleanup authority on lost or
  unvalidated connectivity even when the owner/bearer/AAL is unchanged.
  The finance cache and its offline pending queue stay unaffected.
- On reconnect, retain `Hidden` and do not automatically re-fetch PAN/CVV.
  A current authenticated user must explicitly open the card again.
- JVM tests cover online/offline/unknown versus auth-online/offline/logged-out;
  hosted Android instrumentation covers real `CardSecretViewModel`
  reveal → transport-loss redaction → blocked reveal → reconnect requiring
  an explicit reopen. These are **authored tests, not passed CI yet**.

**Integration:** PR #516 immutable head `01b11db5f2437e1ed505b021b26302618aef59fd`
passed all six required exact-head CI gates (tracking, Android CI, screenshots,
both S24 emulator shards, and aggregate) with no unresolved reviews or
base drift. Squash merged to `develop` as
`89addfc1172ef3bc2da942961d7942ac46f64874`. Physical privacy
and live backend acceptance are still outstanding.

## 03e follow-up: secure-card details screen after network reconnect

**Source-level user journey regression after PR #516.** Card-secret protection
correctly changes an already-revealed card to `CardSecretUiState.Hidden`
when validated connectivity disappears. Reconnection does not auto-reveal,
by design. However, `CanonicalCardSecureDetailsScreen` rendered its
`Hidden` branch as an indefinite **"Φόρτωση στοιχείων κάρτας…"**
spinner; its initial `LaunchedEffect(cardId, cardAvailable)` does not
re-run merely because connectivity or controller authorization recovered.
A user staying on the card's details route had no functional action to
request the required new read.

**Source correction on `android/d7-card-vault-hidden-recovery-20261122`:**
- Pass the root's already fail-closed `vaultSessionAuthorized` through
  `FinanceProductSurface` and `MyFinHubAppContent` to the secure card
  screen, without creating a new authority policy or exposing PAN/CVV.
- A `Hidden` card displays a precise "confirmed online session required"
  message while authority is unavailable. Once authorized, it shows a
  visible **"Προβολή στοιχείων"** action to explicitly request the vault
  read. Only an actual `Loading` state shows a progress spinner.
- Preserve the automatic one-time initial card-open behavior for already
  authorized entry, but do not trigger a read solely on network reconnection.
  The user controls reopening after a disconnected/unknown session.
- Add hosted Compose regression: offline Hidden -> online Hidden without
  automatic read -> explicit action -> offline once more with no retry
  button, and no fake loading spinner. No changes to persisted finance,
  backend, signing, permissions, or card-vault API.

**Integration:** PR #517 immutable head `eae54b8eccf715c7eb75452dacdc1eaceacd3c0f`
passed all six required exact-head CI gates (Project Tracking, Android CI,
screenshot regression, hosted S24 shards 0 and 1 and aggregate), without
outstanding reviews or base drift. Squash merged to `develop` as
`5a0ca1e72de9c2f17702c65d69b8beb47284257f`. Physical Galaxy S24
privacy/capture, in-place encrypted data and signer/Play Protect, real GET400
and two historical credit-purchase links remain unresolved release blockers.

## 03e follow-up: duplicate card-vault GET on secure-details entry

**Confirmed source-level duplicate remote secret read after PR #517.**
The production `MyFinHubAppContent` card-secure route uses
`DisposableEffect(route.cardId, hasUniqueCard)` to invoke
`onCardDetailOpened(route.cardId)`, which maps to
`CardSecretViewModel.openCard` and starts the initial authorized server
PAN/CVV read. Independently, `CanonicalCardSecureDetailsScreen` had its
own `LaunchedEffect(cardId, cardAvailable)` calling `onReveal` for the
same card as soon as it was composed. That second callback maps to
`CardSecretViewModel.reveal` and starts a second remote vault GET for
the same navigation event, invalidating the first request generation.
It also risks a new unsolicited read if a retained details route is
recomposed after session authorization changes.

**Correction on `android/d7-card-vault-single-open-read-20261122`:**
- Keep the production route's existing `onCardDetailOpened` as the
  *single* initial read owner and remove the child screen's automatic
  duplicate `onReveal` launch. Preserve all controller owner/AAL2,
  bearer, network and card identity checks; `openCard` already ignores
  a duplicate open for the same Revealed card.
- Maintain the explicit `Προβολή στοιχείων` button for authorized
  Hidden state after network restoration and the explicit failure retry.
  No re-reveal on connection recovery.
- Host instrumented Compose regression verifies mounting the secure
  details screen cannot trigger a second `onReveal` callback, including
  when secret values already appear; pressing the button does trigger
  exactly one. No new write, permissions, schema or signed APK.

**Integration:** PR #518 final immutable head `ac982db9e495531177840d60251f7acebe7be9cb`
passed all six required exact-head CI gates: Project Tracking, Android CI,
screenshot regression, both S24 emulator shards and instrumentation aggregate.
The initial S24 shard 1 run failed during Gradle resolution because Maven
Central returned HTTP 429, *before tests executed*. A targeted rerun of the
failed shard **at the same PR head** passed; no source code change was needed.
Reviews and base were clean. PR #518 squash merged to `develop` as
`6c6d94c177ebf6d609f3e106a9b81d243b72ff8c`.

**D7 handoff — no new source correction pending.** Native D7 source-reviewed
domains remain 7/8; release-cleared domains remain 0/8; deploy remains 6/8;
Web parity W6.4 stays 23/24. The remaining domain is owner physical acceptance,
not more emulator CI. Real Galaxy S24 Ultra requires signer/Play Protect,
same-install encrypted data continuity, Recents and screen-recording privacy
(PAN/CVV and navigation/dialog transitions). The live finance
`GET /api/data` HTTP 400 `INVALID_DATA` and the two November 12 unlinked
credit-purchase rows need separate read-only forensic evidence and an explicitly
approved production correction. Public signed rc20/10019 predates the current
merged source and does not validate it. No signed candidate, destructive
in-place installation, live financial write or D8 release is authorized.

## 2026-11-22 read-only live finance forensic checkpoint (after merged #519)

**Evidence class: authenticated Supabase project metadata/SQL inspection, not
an owner-authenticated HTTP GET or a physical Android run.** The linked
Supabase project reported ACTIVE_HEALTHY. All queries were SELECT-only and
returned *aggregate metadata*; no transaction payload, identity, PIN,
credentials, financial amounts or secret card values were exported.

The current stored finance state has revision **499**, relational_v1 mode,
and latest app_state update **2026-11-19 19:16:31 UTC**. The deployed database
function `public.rheomiq_read_state` calls owner/AAL access checking and then
`private.rheomiq_effective_data`; that stable composition function rebuilds
cards/statements/events from private normalized tables. Direct read-only SQL
composed one schema-v3 `RheomIQ` JSON document of **275,926 UTF-8 bytes**,
with **509 events, 6 active card records, 0 deleted-card records and
13 credit statements**. The read-only direct SQL composition is **not** a
proof that the owner-AAL2 `/api/data` REST route succeeds.

Focused consistency queries against all **509** relational event headers and
their linked legs found: **0** header-kind / JSON kind mismatches, **0**
event-date / JSON date mismatches, **0** non-positive header amounts,
**0** invalid leg account/zero leg values, **0** unexpected leg cardinalities,
and **0** card-purchase / card-payment sign-sum or card-ID anomalies under
their specific Web semantics. These are *selected structural checks*, not a
full `validateCompleteFinanceData` replay or general ledger certification.

**Credit-specific evidence:** the current private ledger has **10**
`card_purchase` records and **9** `card_payment` records, each kind's
latest recorded event date **2026-11-18**. Exactly **two** rows have event
date **2026-11-12**. Both are `expense` and neither has cardId,
statementId, a `funding` field or a nonzero creditDelta. They cannot be
counted as confirmed credit-card purchases. Do not infer these must be the
owner's two expected transactions, or automatically migrate/link them.

**Boundaries and next evidence:** The historical owner-captured
`GET /api/data` 400 `INVALID_DATA` has not been reproduced or disproven;
the original Vercel runtime request log has expired. `server/storage.ts`
shows the response may be mapped from an upstream invalid-data RPC or
thrown by server-side structural/domain validation after the data read.
Neither failure location can be established from the present SQL aggregates.
A fresh *owner-authorized* real request with sanitized status/request ID and
matched runtime error diagnostics is required. No backend data mutation,
reclassification, destructive recovery, public release, or signed APK is
authorized by this checkpoint. Physical Galaxy S24 Ultra W6.4 and D7/D8
acceptance still block release.

## 2026-11-23 D7 source correction: card-vault presentation on navigation

**Finding (P1, source-backed):** the Cards wallet's `CreditCardStack`
deliberately calls `onCardDetailOpened` when its active card changes and
renders returned PAN/expiry/CVV on the selected card face under a sensitive
window lease. On leaving that wallet face for another primary tab or a
non-vault Money route, the existing `onHideCardSecrets` callback was not
invoked anywhere by `MyFinHubAppContent`; in-memory `Revealed` could
therefore remain attached to the controller while that face was absent.
Secure card details already had an independent open/close disposal boundary.
This finding concerns **stale loaded-secret lifetime**, not a claim of
successful screen capture or of unauthorized data access.

**Proposed mitigation on `android/d7-card-secret-route-boundary-20261123`:**
limit retained card-secret presentation to `TopLevelDestination.MONEY` with
either `AppRoute.Money` (selected card face) or
`AppRoute.CardSecureDetails` (secure-details owner). All other routes and
tabs synchronously mask the secret UI value, while the existing wired
`CardSecretViewModel.hideSecrets()` callback revokes `Revealed` or
`Loading` and increments the request generation to fence delayed vault
GET results. A new `Loading`/`Revealed` state created by a token refresh
while the same non-vault route remains selected is also immediately revoked.
The root sensitive-window transition lease continues to protect outgoing
Nav3 frames. Card-face behavior and secure-detail manual retry stay unchanged.
A JVM policy test covers allowed/forbidden routes; hosted Compose navigation
regression covers tab departure, a late same-route secret and an in-flight
read on a second departure.

**Source integration verified 2026-11-23:** PR #521 final exact head
`bd39ee00e17bf93274dadd5a4d0cfa048adee00b` passed Project Tracking,
Android CI, screenshot regression, hosted S24 emulator shards 0/1 and the
fail-closed S24 instrumentation aggregate (**6/6**); mergeable, base current
and no review threads. Squash merged into `develop` as
`8336deb1891e183ccbdbb1716cb18624934dd7dc`. Two earlier PR-head
test failures were corrected before final-head validation: Compose nav
selector semantics required the unmerged-tree parent; the subsequent test
edit had an invalid `onNode` import. The integrated production change
remains confined to card-secret presentation and in-flight read revocation.

**Not an owner/device clearance:** no new backend access, permissions,
finance write, public APK or signer change. Real Galaxy S24 Ultra
Recents/screen recording, same-signer in-place encrypted-cache continuity,
Play Protect, PIN/biometric and ordinary finance flows remain unverified.
Separately, historical owner HTTP 400 `GET /api/data` and two Nov 12
credit-purchase associations remain unresolved. Latest signed rc20/10019
predates the merged source. D7 stays **6/8**, W6.4 **23/24**, source
audit **7/8** reviewed, **0/8** release-cleared.

## 2026-11-23 grouped PAN editor follow-up (source-only)

Web v1.7 Card Vault strict new-write validation already existed in Android rc20; it is not replaced here. On branch `android/d7-card-pan-grouped-entry-20261123`, new-card PAN entry is visually grouped 4×4 while masked with password accessibility semantics, and protected secure-details PAN edit groups visible digits without mutating the raw backing input. Preserved legacy read lengths up to 32 digits remain visible only inside the protected details editor; writing still requires exactly 16 digits. Values longer than 16 cannot silently be truncated into valid writes. JVM regressions cover obfuscation, historical presentation and selection/cursor offset mapping. No backend/schema, live finance, release signer, permissions, APK or owner physical acceptance changes. **Integration 2026-11-23:** PR #523 final exact head `359b063c23117c7e69af1eaa281926614402e535` passed all six required checks: Project Tracking, Android CI, screenshot regression, S24 hosted shards 0/1 and instrumentation aggregate. First head failed three Card Create screenshot comparisons due to an unrelated explanatory-copy edit; the copy was reverted in the final head and the screenshot gate passed. Reviews were clean, base current. Squash merged to `develop` as `169efdcdc551098a93597b0e898aff69fb66294c`. Post-merge Project Tracking passed; Android CI was still in progress when this checkpoint was recorded. This does not constitute S24 owner physical acceptance, new signed APK, real finance GET success or D8 release clearance.

## 2026-11-23 new-write HTTP boundary hardening (source-only)

The existing Android CardSecretViewModel and legacy migration already reject invalid Web v1.7 PAN (16 digits), CVV (3 digits) and expiration on writes. A narrow bypass was found: direct OkHttpMyFinHubApi.saveCardSecrets callers could send an invalid nonblank update to the backend without local validation. Branch android/d7-vault-http-new-write-contract-20261123 moves the single validator implementation into core.network with a feature-layer adapter, and validates the complete update before creating any HTTP request. MockWebServer tests cover rejected 15/17-digit PAN, expired/invalid expiry, 4-digit/fullwidth CVV, empty and mixed-invalid partial writes with zero network calls, plus a valid CVV-only write retaining the bearer and requested field. Legacy encrypted read compatibility is unchanged. This does not repair or diagnose production GET /api/data HTTP400 INVALID_DATA: Web readStore can reject invalid state or an upstream Supabase error. Owner-authenticated trace/source error is still required. No live finance mutation, Web/backend change, signed APK or physical D7/D8 clearance.

## 2026-11-23 CVV-only success must preserve unmatched legacy PAN/expiry (source-only)

Confirmed local-loss route: CardSecretViewModel.saveCvv() previously called deleteLegacyLocalCopies() after an authoritative CVV-only save. If encrypted legacy PAN/expiry remain incompatible with Web v1.7's strict new-write requirements (e.g. 19-digit legacy PAN and expired expiry), a CVV-only save cannot establish that those fields were ever migrated. Deleting the paired local details would permanently discard the last readable originals. The targeted change deletes only the old CVV cache after a successful CVV write and retains the older PAN/expiry cache for a later supported migration or manual correction. A focused Android instrumentation regression reopens the protected card view with synthetic server data to confirm older PAN/expiry remain readable and the newly written CVV remains available without a second write. Existing full PAN/expiry/Card Vault migration cleanup and secure session fences are unchanged. This is source-only until six exact-final-head CI checks pass and it merges; no physical S24 clearance, backend or production finance change, signer, new APK or D8 authorization.

## 2026-11-23 local legacy Card Vault non-destructive read failure (source-only)

Inspection of both `DataStoreEncryptedCardDetailsVault.load` and `DataStoreEncryptedCvvVault.load` found automatic destructive `delete(cardId)` on cipher/decode errors and malformed decrypted plaintext. For encrypted legacy PAN/expiry or CVV, that can remove the last recoverable ciphertext after a transient Keystore or parsing failure. The targeted source branch `android/d7-legacy-card-vault-nondestructive-recovery-20261123` returns no plaintext on failure, zeroes any decrypted intermediate bytes as before, **does not erase the original encrypted IV/ciphertext**, and retains the existing explicit delete API for committed cleanup. New Android instrumentation tests persist valid encrypted values, simulate both a failed decrypt and malformed decrypted bytes, and then read them successfully with the original Android Keystore cipher. This does not guarantee recovery of truly lost Keystore keys, certify owner data continuity, or authorize user-facing automatic retry, production finance changes, a distributable APK or D8. The 8-domain physical release gate remains blocked.

## 2026-11-23 partial legacy Card Vault migration ciphertext retention (source-only)

After PR #527 disabled auto-erase in the legacy vault readers, a dependent deletion path remained in `CardSecretViewModel.migrateMissingLegacyValues`: a valid CVV-only update could delete still-unreadable encrypted local PAN/expiry, and a valid PAN/expiry-only update could delete still-unreadable encrypted local CVV. A partial `saveCardSecrets` success only proves fields included in that write; it cannot prove absent legacy fields have migrated. This source correction deletes the old PAN/expiry vault only after both fields are known present on the server (either previously returned or included in the successful update), and the old CVV vault only after CVV is known present. Two instrumentation tests simulate one transient decrypt failure at a time, prove encrypted source survives the first partial upload, reopen the card and verify a second confirmed upload performs targeted cleanup. Session and generation fencing, failure fail-closed behavior and strict v1.7 new-write rules remain unchanged. Host CI is not physical owner acceptance. No changes to Web/backend, live money, release artifact, signer or D8.

## 2026-11-23 canonical vault absence gate before automatic legacy migration (source-only)

The authoritative Web `server/cardVaultHandler.ts` returns HTTP404 `CARD_SECRET_NOT_FOUND` only for a genuinely absent Card Vault record. Android previously mapped HTTP400/422 and all 404 into `ApiFailureKind.INVALID_DATA`, then `CardSecretViewModel.loadServerDetails` tried a legacy encrypted read and potentially server PUT after *any* such failure, including validation errors. This newly identified unsafe write path is corrected only in Android: preserve bounded allowlisted error code/status from 404, and permit automatic legacy upload solely after the exact `404/CARD_SECRET_NOT_FOUND` pair. An unrelated 404, 400 or 422 now fails closed without local secret migration, deletion or unintended remote write. MockWebServer verifies canonical 404 code, untrusted 404, and 400/422; Android instrumentation fakes prove no legacy write/deletion while the existing true-absence legacy migration tests remain. No Web/backend edits, production finance data changes, source of historical GET /api/data HTTP400 claim, signer, new APK, physical S24 acceptance or D8.

## 2026-11-23 legacy Card Vault cleanup must recheck authority after suspension (source-only)

The permanent-card `launchCleanup` path already fences second-vault deletion after a suspended first local DataStore delete. Three other paths lacked the same protection: (1) a fully populated authenticated server-vault read, (2) successful partial legacy migration and (3) a new-card full PAN/expiry/CVV server write. In each, local PAN/expiry deletion can suspend across a navigation hide, offline transition or AAL2 downgrade, while the old callback would still delete device-local CVV without revalidating authority. This source-only correction rechecks the original owner, bearer, assurance, server access and request generation between local deletes, and avoids a stale post-save server re-read. The partial migration branch also rechecks current open card and generation immediately before its second vault deletion. Three new Android instrumentation regressions use a delayed first delete and deliberately revoke authority before the second, confirming retained CVV, no extra writes or late secret presentation. Existing confirmed source cleanup and permanent-delete protocol are unchanged. This is not a physical S24 result, a new APK or clearance to mutate live finance; D7 6/8 and W6.4 23/24 remain pending owner evidence.

## 2026-11-24 authenticated GET 400 device-session timestamp root cause and Android-only safe retry (source-only)

Owner's installed rc20/10019 screen confirms `GET /api/data` HTTP400 (`MFH-API-INVALID_DATA-400`) and bounded request UUID `cf55cce9-0fe0-4006-9d6e-a61f421bb7ed`. Read-only Supabase unified logs at 2026-11-23 23:15–23:19 UTC (roughly the owner's screenshot time) show three HTTP400 `PATCH /rest/v1/myfinhub_device_sessions`, and three PostgreSQL `22023` errors with `DEVICE_SESSION_LAST_SEEN_INVALID` and `myfinhub_guard_device_session_update` trigger context. The database trigger guards monotonic `last_seen_at`; production Web `server/deviceSessionRegistry.ts` captures a timestamp and unconditionally touches device metadata during AAL2 `requireSession`. Out-of-order/concurrent touches can therefore fail with Web `DEVICE_REGISTRY_UNAVAILABLE` HTTP400, before any `rpc/rheomiq_read_state` call in this evidence window. The Android rc20 network adapter maps all 400/422 to generic `INVALID_DATA`, hiding this non-finance root. The exact Web backend production commit is `78325762d564d0aa04cc576d04e1f22b5c8d2871` (Vercel deployment `dpl_9wHq8RvDY4gWaAcBYE3KuShdFUHR`); no production request body or financial records were exposed. Read-only effective finance revision 499 passed independently executed canonical structural, card, category-identity, recurring and semantic validations. A missing raw-base `state.recurringCustom` field is filled by relational composition; it is not evidence of the owner's GET400 cause.

Android source-only mitigation on branch `android/d7-device-session-400-read-retry-20261124`: allowlist exactly `DEVICE_REGISTRY_UNAVAILABLE` as bounded response metadata, map this code **only at HTTP400** to retryable SERVER, and reuse existing `FinanceRepository` read-only maximum-two-attempt retry. Keep real `INVALID_DATA`, untrusted server codes and HTTP422 non-retryable; never automatically retry money writes or card-secret writes. JVM MockWebServer and repository tests cover safe code/UUID, secret-body exclusion, exact-status gating, bounded failure, recovery on the second GET and zero money writes. This narrows misleading Android diagnosis but does not resolve the underlying Web timestamp race; Web repair and any live backend/finance mutation require independent owner approval. The release-source PR #531 stays open for protected publisher protocol and cannot establish that a new APK is available. D7/W6.4/physical S24 gates remain pending.

## D8: integrated chained pre-owner audit (2026-11-30)

**Scope/evidence.** Reconstructed the 20d723b9 develop tree (926/926 tracked blob hashes matched), read the canonical tracking, existing D7 audit, production navigation/reducers, receipt OCR/QR, manual bank parsing, pending SMS receive/recovery/consent/owner storage, canonical save and duplicate identity, amount visibility, card vault and card form, and existing test/CI contracts. Visually surveyed the 110 checked-in Compose reference PNGs using contact sheets, including light/dark/large-font Home, Activity, Cards, Quick Entry, Settings, auth, pending/notice, Plan, Insights and retained legacy screens. These are reference images, not screenshots from a new build. Primary companion-only scope and hidden legacy features are deliberate; did not activate them. Prior PR #568 exact head 518e3e2c passed Android CI #46460835542, tracking #46460835482, screenshot and both representative API35 emulator shards/aggregate #46460835520, independent signed rc28 audit #46460835465, then squash-merged to develop 7abb66c89c6deec01783088fb677246371532794. These are hosted results for the prior head only.

| Confirmed finding | Root cause and chained check | Correction/regression |
|---|---|---|
| Unsaved Quick Entry could be silently replaced by a reviewed notification/SMS or receipt | Host review consumed and reset the draft unconditionally, bypassing route-level Back guard; preserve owner/authorization, pending SMS identity and save-in-flight boundary. | Explicit secure replace/keep dialog; cancel preserves draft and leaves queue pending. Clean review still applies. Production app journey test covers cancellation, blocked mutation, deliberate replacement and clean prefill. |
| Bank draft kind could be changed, losing pending SMS identity and funding constraints | selectKind cleared bank metadata/ID; canonical event ID would become unrelated and original SMS remain pending. | Immutable bank kind through reducer and UI until explicit discard; test all bank kinds against all type actions, reset and normal receipt behavior. |
| Manual bank parser accepted malformed partial or negative amounts | Currency/money regex could match a numeric suffix or ignore separated/Unicode signs; mixed currency marker list diverged from receipt parser. | Context and currency count validation, exact known date/time/card exclusion, expanded bounded foreign markers; preserve exact observed debit/credit shapes. Standalone Java harness passed 33 synthetic assertions, including reproduced invalid cases. |
| OCR total/item counterpart had similar signed/partial numeric matching | moneyToken matched partial tokens, invalid candidates could be discarded and replaced with another plausible total. | Shared context check for total/split line, reject malformed or competing explicit totals, preserve valid grouped/wrapped values; Kotlin regression tests authored. |
| Amount hiding omitted pending SMS/read-only duplicate advisories | New read surfaces bypassed common preference, while review input is deliberately editable. | Apply shared mask/live preference on pending list and historical advisory; Compose host test checks off/on and explicit review input. Lock/owner guards and generic notification remain unchanged. |
| Retained card creation screen falsely described local storage; non-finite credit limit passed form condition | Golden screenshot wording contradicted authoritative encrypted server vault; UI used only a positive comparison rather than finite validation. | Correct copy and require finite positive limits; add Compose wording assertion. Three card-create reference variants need newly rendered, visually reviewed replacements; historical PNGs retained until review. |

**Unresolved / not asserted as passing.** The retained non-companion card creation flow launches the vault and finance profile operations separately, and its submittedId disables exit if profile never appears. This is a source-level failure-path concern outside the active companion card-creation UI; do not claim atomic completion or introduce a new visible card management feature. It needs an isolated API/result-state regression and contract decision rather than a blind retry or a second vault write. The actual cause of rc27 SMS failure, physical rc28 delivery/recovery, new receipt/SMS dialog visuals, real camera/gallery/QR, TalkBack, Samsung Recents/clipboard, network transitions, Play Protect and installed upgrade continuity remain unverified. No device, Android SDK, emulator or reachable Gradle distribution was available locally; newly authored Kotlin/Compose tests have not executed here. Existing golden references do not cover the new receipt/SMS dialogs or the replacement confirmation. The current checkpoint requires exact-head CI and visual review of changed card-create references, without weakening tests. Local Python scripts: 129/129 passed on the updated base; Java parser: 33 assertions passed. No real owner records were accessed or changed, and no new distribution release was requested.


## D8 final general source audit before authorized rc29 (2026-12-01)

Base `develop` `b002da1feaa65ad53ae3ce7f97e69dcf77adfea8` was the integrated #576 reviewed bank handoff fix; its Git tree is `b2ca49de4754bc76064c8d87496cf3674aabcca9`. Prior exact-head CI covered both nonempty hosted shards (247+229; 476 tests total). The owner explicitly authorized another general audit and the protected signed test candidate, not promotion to stable.

| Domain | Source/previous hosted evidence and remaining boundary |
|---|---|
| Authentication/session/privacy | Background lock, owner/session authority, finance and card-secret clearing and navigation boundaries inspected; no real owner PIN/biometric or capture acceptance. |
| Canonical finance/offline/sync | Shared projection and guarded mutations/replay retained; no live finance writes or actual offline/upgrade acceptance. |
| Home/Activity/Cards | Current native entry paths, top-level and contextual navigation, amount privacy, active companion scope inspected; reference images are not new physical screenshots. |
| Quick Entry | Dirty Back protection, submit guard, explicit replacement and current reviewed bank prefill revalidation inspected; #575/#576 integrated. |
| Receipt and SMS | Local review, exact sender/owner-scoped queue/recovery, direct/Play permission separation, no automatic save; actual camera/gallery/QR and Piraeus delivery remain physical gates. |
| Accessibility/UX | Existing synthetic light/dark/large-font evidence and touch/navigation contracts retained; no new visual baseline; real TalkBack and One UI acceptance pending. |
| Distribution/updater | Confirmed defects below; enrolled signing, authenticated private endpoint, OS confirmation, no Play Protect bypass or stable promotion. |
| Physical S24 | **Not executed.** Genuine in-place upgrade, data/queue continuity, permission/delivery, Play Protect and functional acceptance remain separate. |

The updater discarded volatile state on background lock as required, but failed to recover verified cached bytes and could erase a terminal platform block on resume without a matching current release. The generic install retry and install-time permission-recovery callbacks could be no-ops. The correction restores cache only from fresh authenticated metadata/full digest, size, package, version and signer verification; persists exact-version terminal failure (especially non-retryable block); makes explicit retry/permission controls actionable; fences stale session progress and installer commit; uses unique partial files and handles missing/unlaunchable OS confirmation without crashing. Added focused JVM cache/outcome/cancellation and real Android status receiver regression cases. No new permissions, backend changes, finance writes, visual baseline changes, signing identity changes or relaxed gates. Locally the 130 Python script tests, canonical tracker, 29 reference mirrors and Git whitespace checks are available; execution of new Kotlin/Android regressions requires GitHub CI. Release availability is not inferred until protected publisher and independent artifact inspection actually succeed.


### D8 rc29 protected release checkpoint

2026-12-01 PR #577 exact head ffac4037964b59613962f678e26fe6841d7b4243 passed all six checks: Android CI #46541123373, tracking #46541123364, screenshot, S24 shards 247+230=477 and aggregate #46541123332. #576 prior total was 476 (247+229), not per-shard counts. Guarded request 4ae8dc666c3aa7051df891f0cf83b2b589b937de changed only production.json. Protected publisher #46543468209 succeeded after retry of transient Maven HTTP 429; source-gate exact source, production tests, build, same-enrolled signer, private publication and public checksum verified. Product PR #577 squash-merged develop 4f8854df578d2076e6be88a086318d1eb6fa9429; runtime tree matches exact release source apart from guarded request file. Public versioned prerelease v1.0.0-rc29 published 2026-12-01T00:24:50Z; APK 37141609 bytes, SHA-256 af03b3ed9dfb2a28994fa65e7855c11a1f215b6968be2cc849f0a5a91430c399, package app.myfinhub.android, code 10028, storage production/10028/MyFinHub-10028.apk, enrolled signer 4fbb940a1b51ab62b73d3b7a5b47f45c140f35c56c4a524734145999871ccb53. Local actual downloaded bytes/hash/ZIP verified; independent hosted apksigner/manifest/16 KiB/receipt asset audit added by this checkpoint, mandatory for merge. No physical S24/Play Protect acceptance inferred.

The independently verified physical device remains the eighth audit domain; no stable promotion.

## D8 final delta audit before owner-authorized rc30 — #594 (2026-12-01)

The owner explicitly requests the next APK after the rc29 daily-use
redesign/background-lock changes and repository cleanup. This authorizes a
protected signed physical-test prerelease, not a stable promotion. Current
authoritative develop `59a74c1b4a3226e5997adcce59304f9d3bef5bcc` includes the
eight integrations below since rc29's merged source
`4f8854df578d2076e6be88a086318d1eb6fa9429`. The current main
`1c94d6c8ecd0c519ed451c24b30a2a611245910c` is not that implementation.
The fresh open release-source PR is necessary because the protected source
gate rejects closed/merged PRs. The next code is planned by the existing
publisher; do not assume or publish a version code before the plan succeeds.

### Immutable integrated evidence

All listed exact-head workflow conclusions and PR merge status were
rechecked against GitHub on this checkpoint. The UI Quality workflow
contains screenshot, both nonempty hosted S24 emulator shards and
aggregate. #578 also ran the independent published APK audit. Detailed
per-job evidence and physical recording findings for earlier checkpoints
remain in RC29_DEVICE_UX_AUDIT_2026-12-01.md and their PRs.

| PR | Exact tested head | Tracking / Android / UI Quality runs | Merged change |
|---|---|---|---|
| #578 | cc8a31170cebb7bb3951284f320facbce1819539 | 46545335607 / 46545335565 / 46545335583; APK audit 46545335549 | Actual published rc29 identity, signer, permissions, ZIP/alignment and preflight evidence |
| #580 | b520a5b27b94b7b935b464a9b26aeafd12b6ddcf | 46609666459 / 46609666510 / 46609666460 | Daily-use element-level UX, selected tab, obligations, Quick Entry and device sessions |
| #582 | 6be9b400986c5664105b10b133d1e8d265b8e474 | 46620209288 / 46620209341 / 46620209175 | Structural Home, Activity, Cards, Quick Entry design; actual reviewed synthetic references |
| #584 | b1411294083666addb63931ffcbe773fc24c5e49 | 46649180038 / 46649179934 / 46649179893 | Ledger viewport scope and Back; owner-bound volatile presentation and navigation after lock |
| #586 | fcb5039f03666f5cff6797f5702612cb35504bb2 | 46654714692 / 46654714745 / 46654714894 | Secondary editor drafts, unique target resolution and confirmation freshness |
| #588 | 5d8366e22616034ea6e645d53a8f0e84c7396254 | 46666519452 / 46666519815 / 46666519561 | Receipt review, opaque external tokens, bank inbox and device nickname continuation |
| #590 | 2acbc4b09437a9adb80dc96368b5d63567dbdb5a | 46681117795 / 46681117934 / 46681117739 | Secure IBAN reviewed revision, authority and reload feedback |
| #592 | 9b88bf03919094c07c2486536bf32f3c96f2f947 | 46690408041 / 46690408025 / 46690407907 | Local unlock challenge, prompt cancellation, single-flight PIN and atomic throttle |

The final #592 head passed all six mandatory gates, including the two
shards (142795911657 and 142795912531), screenshot 142795912322 and
aggregate 142807164740. Its initial unrelated split-form visibility test
failed while the keyboard occupied the viewport; the final test scrolls
to each actual control before asserting it is visible. No assertion or
gate removed. Stable base and clean review were verified. All 15 changed
blob identities were checked equal after squash merge into current
develop. No Android execution locally on this release-only checkpoint.

### Integrated risk-domain decision (source and prior CI vs device)

| Domain | Checked evidence | Remaining physical/external boundary |
|---|---|---|
| 1. Primary navigation and workflows | #580/#582 preserve three root destinations, real primary account charts/context; permanent ledger actions, contextual Card actions, native Settings and focused Quick Entry. #584 tests root navigation and deep detail Back. | Real One UI gestures and navigation on S24. |
| 2. UI/UX/accessibility | Reviewed official light/dark/large-font synthetic refs and exact screenshot CI; scrolling and interaction tests. | Real TalkBack, font scale, IME, system insets and touch. |
| 3. Financial identity and mutation | #584/#586 fresh canonical reprojection, unique editor targets, no replay of a submitted draft; #590 revision, privacy and session recheck before mutation. No changed actual backend or production-finance writes. | Actual provider data, outstanding historical purchase linkage and owner financial intent remain unproven. |
| 4. Offline and reconnect | Existing encrypted durable queue/replay retained; same-owner in-memory Quick Entry excludes persisted/pending/in-flight work; no new DB/storage or automatic replay. | Real upgrade, interrupted process, offline/reconnect queue and data continuity. |
| 5. Auth/privacy/secrets | Direct root ON_STOP and OwnerProductStateHolder/LockedProductPresentation reviewed: disposes locked subtree, owner-keyed in-memory only, strips finance rows/options/totals and submitted drafts; no Activity bundle. AuthShellViewModel binds foreground result to exact challenge and retains PIN single-flight until drained; wrong attempt counts after stop. Receipt/account/vault boundaries and sensitive raw PIN/PAN/expiry/CVV/QR/SMS are not retained across revoked authority. | Physical biometric cancel/retry, PIN, same-owner and sign-out, Recents/clipboard/recording and killed-process behavior. |
| 6. Network failure/sync and imports | #588 rebinds external tokens and rereads bank inbox queue/consent/permissions; #590 rejects stale metadata and distinguishes reload failure. Existing explicit mutation/queue guards retained. | Actual camera/gallery/QR, normal bank SMS delivery including closed/reopen, separately consented recovery and network transitions. |
| 7. Release/installer | Exact rc29 actual artifact audit #578 passed. Whole integrated delta has no changed AndroidManifest.xml, build.gradle.kts or protected production-private-release.yml/source/request gates; current manifest backup disabled, existing permission set and user-confirmed install, package app.myfinhub.android, target/compile SDK 37. Enrolled signing identity unchanged by this source checkpoint. Actual rc30 checks require protected publisher, artifact bytes and independent inspection. | Real update/install, signer on device and Play Protect; no clearance or bypass. |
| 8. Physical S24 acceptance | NOT EXECUTED; user authorizes test APK only. | In-place upgrade without uninstall/clear, data/PIN/biometric/queue continuity, screen behavior and actual functional acceptance. |

No new unresolved P0/P1 regression was established by this delta review
of the already-tested integrated fixes. This does not certify the physical
device or live financial contract. No runtime source, permission, signing,
publisher workflow, API, artifact or production data is changed in this
release-source preparation. Fresh exact-head CI still required before
submitting the guarded request; source-gate/publisher and actual immutable
artifact checks must succeed before reporting rc30 available. Stable
promotion remains blocked by actual owner-device evidence.

Repository cleanup #593 removed 448 proven redundant refs and separately
archived 47 differentiated heads without merging at
`archive/2026-12-01-retained-branches` (6b0199be3bf21b8185354c070876020ca1329695).
Four permanent branch SHAs and existing release tags were preserved.
The protected release workflow still requires develop and a ready open
same-repository Android PR; do not delete the working/automation branches
or promote stale main while fulfilling this APK request.

## D8 rc30 published candidate — #594 / #595

2026-12-01: PR #595 final source c36c2d698a546219b5f51fb66788b244ae2b63c5 passed Project Tracking #46716435464, Android CI #46716435412 and Android UI Quality #46716435404 (all successful workflows). Guarded request 21d9d67fa9c165203a153b8005fda9f0d68ddde3; #595 squash merged develop c2fd3ddd1e2b3e936ed2ec029ac74baec972881f. Exact rc30 tag points to source head, merged tree differs solely in guarded production.json. Public immutable prerelease v1.0.0-rc30 published 2026-12-01T19:46:38Z, 10029; downloaded actual APK 37174377 bytes, SHA-256 98c1ae304e696adf8592773cdbcbbdb0d216580406e772efded957d113e81075, ZIP CRC passed (528 entries). Published metadata reports package app.myfinhub.android, enrolled certificate 4fbb940a1b51ab62b73d3b7a5b47f45c140f35c56c4a524734145999871ccb53, private path production/10029/MyFinHub-10029.apk. Independent hosted apksigner/manifest/receipt/16 KiB inspection and physical S24/Play Protect remain pending. No stable promotion. #596 cleanup removes 45 superseded historical documents, retired one-shot debug workflow, stale non-runtime marker and non-golden history image; every removed blob byte-identical to immutable rc30 source tag. All active workflows, runtime source, financial records, signer, golden screenshots and 29 mirrors retained. All exact-head gates including independent signed APK audit must pass before integration.

Protected production run #46728439260 independently confirmed all six jobs successful; guarded request post-merge Project Tracking #46728439325 and Android CI #46728439313 also successful. Local validation: 132 Python tests, current generated tracker and 29 screenshot mirrors passed; downloaded rc30 pinned OCR models and native 64-bit load alignment passed. Independent hosted apksigner and manifest audit remains pending.


## D8 final integrated delta audit before rc31 — #594 (2026-12-04)

Owner explicitly authorized rc31 and granted standing authorization for future signed S24 test APKs after the existing audit/checkpoint and protected publisher gates. Do not treat this as physical acceptance, permission to weaken controls, backend biometric activation or stable promotion. Current Android develop is `07c117d77b832a2b0569e6abf874045145f6dfe7` (tree `8e2545e78288af29517b229fd1d6c74e96289730`), compared with the published rc30 tag and its integrated release-source checkpoint `c2fd3ddd1e2b3e936ed2ec029ac74baec972881f`. The 22 integrations below were rechecked on exact immutable PR heads. All Tracking, Android CI and UI Quality runs succeeded; each UI run's screenshot, both S24 emulator shards and aggregate jobs were individually verified successful. #597 independent actual rc30 signed-byte audit 46737994898 and #603 isolated Android Shared PIN Real Stack 46852776455 also succeeded. Latest Android postmerge Tracking 47387178729 and CI 47387178731 succeeded. Source-only APK preparation does not change application runtime, baseline images, permissions, build, signer or publisher.

| PR | Exact tested head | Tracking / Android / UI Quality runs | Merged checkpoint |
|---|---|---|---|
| #597 | `6f0bddecbf5dee0fc837454b2b009498034d6066` | 46737994881 / 46737994916 / 46737994861 | `f08d5f4bbccd` chore(repo): remove superseded artifacts and reconcile rc30 release |
| #599 | `caa082865698232a1c03d2aec0f12001b6a20a2d` | 46751028439 / 46751028459 / 46751028431 | `2b2e0c8a63ef` fix(settings): restore guarded device session revocation |
| #601 | `193b5e3bde92d7ec6e0d91c83b2e9af2197bbf2b` | 46768726956 / 46768726804 / 46768726863 | `91743964ce6e` fix(cards): unify secure details editing |
| #602 | `b5e121407bb99c3afa2c87da479b5282cf8d24d4` | 46830840147 / 46830840247 / 46830840166 | `eed2b44695f3` fix(bank-sms): simplify secure inbox and distinguish recovery failures |
| #603 | `1f9fa8665bdcd6ef53dc96a80a1e675e3641a9be` | 46852776439 / 46852776437 / 46852776441 | `ce9ad9983808` Unify shared PIN setup and hardware biometric unlock (#345) |
| #607 | `a7e3b30df442e5f494150257cfa5f3e9aa9962d0` | 46892427937 / 46892427961 / 46892427938 | `aa56ef3ce51c` Native multi-source purchase funding and Activity breakdown (#604 A1) |
| #608 | `713004dedd398ef8c2cbd6d827486b088029e485` | 46904486762 / 46904487109 / 46904486757 | `f269a895a748` A1/A4: Correct canonical expense amount and funding sources |
| #609 | `d2addba7f5aaf54188206ead3546a0bb83ae6bcb` | 46987157006 / 46987156846 / 46987156849 | `72dad8dbc628` A2: Atomic linked banking fees and safe pair maintenance |
| #610 | `55b05fff3d9f91c814e309a654c78f7d14bf9263` | 47049964736 / 47049965021 / 47049964717 | `ce70eed33b85` A3: Actual loan installment payments and configured expense purpose |
| #611 | `1d75ab5d93fcefd7f304b6e7d26cbed965d017ff` | 47085847266 / 47085847126 / 47085847162 | `d4a9fa5b5d9a` A4a: Correct independent canonical activity financial fields |
| #612 | `133ee4ff4fd984d797d7539b7c905dfd264da244` | 47098106028 / 47098106302 / 47098106250 | `80dc97273eca` A4b: Correct independent canonical category splits |
| #613 | `726210ab2b9af678de719ab6b6490bad018bf543` | 47130660924 / 47130661111 / 47130660897 | `7f820eafd7e9` A4b: Correct linked principal and fee financials atomically |
| #614 | `4091179dac7a765d0c654d834dec99d643b64a86` | 47152349983 / 47152349980 / 47152350007 | `4d5883a882ec` A4b: Correct linked loan payments and installment counts |
| #615 | `b50610136a16896031befe789db648565f9c8b5c` | 47178179609 / 47178179545 / 47178179542 | `1624b2c32771` A4b: Correct linked recurring and completed scheduled payments |
| #616 | `56b16744cee8197524391cac58191910e6debab9` | 47200939743 / 47200939541 / 47200939933 | `112df97e6bb0` A5a: Require reviewed as-of reconciliation and exact offline replay |
| #617 | `364820cdfb0da3ee87c8040297f592dd121c4062` | 47303558612 / 47303558609 / 47303558587 | `feb7f0291af6` A5b: Correct reconciliation with a freshly reviewed signed delta |
| #618 | `783145bb723bcb58fd37acf46bc286e8a41c205a` | 47313625766 / 47313625777 / 47313625765 | `dba551827f2f` A6a: Derive category split totals from strict monetary input |
| #619 | `d7b0fa8bd1062748a5eef34df7f4139b8cd7936b` | 47317890692 / 47317890630 / 47317890671 | `ffe7ae8067aa` A6b: Validate legacy money and exact financial edit receipts |
| #620 | `880ac126e0b78c4b04251b803ffc915d0c0a61d0` | 47322499850 / 47322499884 / 47322499976 | `69a3a94b3cfc` A7: Confirm lending write-offs and non-posting repayment plans |
| #621 | `743c18c98e2681c8de102a0cc950c4a89cd5687e` | 47336145157 / 47336144970 / 47336144864 | `64bc6895c7cd` A8: Encrypt local receipt inbox and associate existing purchases |
| #622 | `9139932078ddba6ac98532020546ef28e0902ea6` | 47346891063 / 47346890803 / 47346890805 | `bf596cbad82a` P1: Require exact ordinary append and offline sync receipts |
| #623 | `c0e9f927cb35c29cb81723952010a4c5ef50cbb8` | 47383408470 / 47383408368 / 47383408544 | `07c117d77b83` Fix pending UI annotations after a blocked causal replay |

### Integrated risk-domain review (source, hosted CI and external evidence)

| Domain | Checked evidence | Unfulfilled physical/external boundary |
|---|---|---|
| 1. Primary navigation and workflows | #599 Settings device revoke through current unique non-current device identity; #601 secure card editor from Wallet; #602 bank inbox; #607–#621 contextual Activity, Quick Entry and receipts. Actual root/finance product callbacks and the accepted preceding source/Compose previews retained; no new destination or desktop admin routes. | Real S24 gestures, navigation, successful device revoke and actual user journeys. |
| 2. UI/UX/accessibility | Previously reviewed integrated light/dark/large-font goldens retained; independently rechecked all 22 exact-head screenshot jobs. Linked payments, financial corrections, receipt selection and shared PIN have explicit guarded controls, no additional visual change in this checkpoint. | Real TalkBack, keyboard/insets, touch/screen visibility and One UI. |
| 3. Financial identity and mutation | A1–A8 integrated: unique source/real funding legs, exact positive cents, atomic principal/fee and independent/linked corrections, actual loan payments, preserved recurring/scheduled linkage, fresh as-of reconciliation, strict source precision, write-offs and non-posting plans. #622 CanonicalAppendReceipt checks singleton immutable complete JSON against effective legacy identity; only a proven stored unique deterministic credit cycle may differ. #623 marks only the applied prefix in Activity/card/budget. No new mutation of production data. | Actual live provider/owner financial semantics and historic association intent. |
| 4. Offline and reconnect | #608–#623 preserve immutable snapshot/receipt checks; canonical replay stops at conflict, full durable intent queue retained while projection shows valid prefix with revision notice, never partial write; FinanceProductViewModel and PendingUiProjection checked for applied count propagation. #621 encrypted owner-scoped no-backup AtomicFile receipt store with bounded metadata only; no receipt/finance automatic posting. | In-place installed encrypted data, restart/reconnect, queue migration, undo and actual offline conflict handling. |
| 5. Auth/privacy/secrets | #603 server status and same common PIN proof, optional authenticated-per-use Android Keystore ECDSA challenge+attestation, capability/endpoint failure falls back to PIN, no local authorization from key; verify stale lock/session checks and server lease before Ready. #601 masked changed-field-only protected vault editing, readback and memory clearing. Web #688 merged as 801f5f0ddb4943c7506e387ac2b70ac94d3892f2 after full CI 47395476289, CodeQL 47395477846, isolated DB RPC 47395476273; postmerge CI 47411857184 succeeded. | Trust roots, enrolled APK signer verification for server attestation, securely provisioned isolated bridge key and signed physical S24 attest/enroll/unlock/invalidation; Web production activation expressly not recorded. Also actual background/Recents/clipboard/auth fallback. |
| 6. Network failure/sync/imports | #602 strict Piraeus header normalization and revoked/lost access vs no results, bounded 48h consented recovery; #621 encrypted reviewed-receipt metadata association to a unique committed matching purchase, no raw OCR/SMS/image or upload, explicit link/unlink/discard and no ledger mutation. #622/623 exact receipt/conflict fixes. | Genuine bank SMS live/closed-app/recovery, camera/gallery/QR, permission changes, transport loss and full real data handling. |
| 7. Release/installer | rc30 actual signed audit #597 passed: signed enrolled identity, package, manifest, permission set, APK hash, ZIP/native alignment and receipt assets. Compared rc30 to current develop: no changed app manifest, Gradle build, production-private-release.yml, source/request gate or publisher. Retired one-shot debug workflow removed, independent public APK audit/preflight updated by #597. Preserve same package, key, user-confirmed installation and private updater; rc31 version code assigned by protected plan. | Actual rc31 publisher and independent artifact inspection, in-place update/installed continuity, Play Protect classification; no bypass. |
| 8. Physical S24 | **NOT EXECUTED** for the new delta. Prior D7 owner rc22 signoff is historical only. | Actual signed candidate in-place installation without uninstall/clear, PIN/biometric (backend gated), personal S24 journeys, data and Play Protect evidence. |

P1 ordinary append false acknowledgement and dependent replay presentation were concretely fixed by #622 and #623; #604 is closed. Prior integrated discrepancies #599/#601 are fixed in source and hosted CI. #146 and #345 remain open for device/external proof. No new unresolved source P0/P1 established by this delta review; software/hosted domains reviewed 7/8, actual physical acceptance and stable promotion not established. Start a fresh open Android-owned release-source PR to develop; require six exact-head checks, stable base and clean review, then mark ready and submit only the guarded request file. Leave latest actual published candidate rc30 until protected publication evidence exists. No backend provisioning or live financial mutations in release-source preparation.

Local preparation validation: canonical renderer and --check passed; 41 release gate/publisher tests, 26 physical preflight tests and 23/24 project tracking tests passed (the single filesystem PNG mirror test was not run locally because binary files are not mounted; all 29 public/golden pairs were independently confirmed identical by immutable Git blob SHA on the exact base). No local Android compiler/emulator or new Kotlin source change; fresh full hosted CI on the release-source head is required.


## D8 rc31 published candidate and PIN-only owner report — #594 / #345 (2026-12-05)

2026-12-05: rc31/10030 signed test prerelease published 2026-12-04T22:56:30Z. Source #624 exact head 247db67dae26e8284ea2ce332664e16f4ddff27e passed all six checks (Android CI #47418351817, Project Tracking #47418351850, UI Quality #47418351828: screenshot, both S24 shards and aggregate); clean reviews, source PR marked ready. Guarded request dd7dce08640536f8172c8a95d1103aae485fd1a9 changed only production.json; post-request Android CI #47440931752 and tracking #47440931838 SUCCESS. Protected publisher #47440931618 all six jobs SUCCESS; publish output confirms app.myfinhub.android, enrolled signer verification, private production/10030/MyFinHub-10030.apk, 37289065 bytes and SHA-256 ff4820780fd9c17616a37c5a4bc19b37d7a20af3ed8fd7128cf55b85cc990604. GitHub release v1.0.0-rc31 tag resolves to the exact tested source and the uploaded APK size/digest match the publisher output. #624 squash merged develop f706a54cf7c30a85b3d2c42d9b4d2e41283088ff; complete compared blob trees differ only in guarded request file. Postmerge tracking #47444175208 SUCCESS; Android CI #47444175259 in progress at inspection. No independently downloaded APK inspection or physical acceptance inferred.

Owner reports after rc31 publication that only PIN is offered, without a biometric enrollment option. Source at exact rc31 tag: AuthShellViewModel.biometricOptions requires capable hardware and a successful GET /api/auth/app-lock-biometric with available=true; failure returns false/false, and AuthShellScreen hides enrollment when canEnrollBiometric=false. Web #688 is integrated on develop 801f5f0ddb4943c7506e387ac2b70ac94d3892f2; Web main d71e13dbaf5be2ad72bfef2cc850880f5d7d87f6 explicitly excludes #688 API/migration changes and server/androidBiometricHandler.ts is absent there (404), while develop handler returns available=false without configured trust, requiring provisioned isolated bridge and RPC. This is a verified release/provisioning mismatch consistent with the owner symptom; actual phone version, endpoint response and hardware capability were not measured. Common PIN fail-closed fallback remains correct, not permission to bypass server proof. Coordinate Web-owned isolated trust roots, approved signer, matching private bridge key/migration and signed physical S24 attestation/enroll/unlock/invalidation before authorized production activation. No production config/secret/finance change.

Read-only audit/preflight source checkpoint extends pinned rc31 metadata/digest, same ten-permission policy, enrolled signer, SDK 26/37, protected SMS receiver, scoped receipt provider, DEX delta and 16 KiB actual ZIP/receipt audit; no runtime app change. Local 23 audit and 26 preflight tests PASS, canonical render/check and 23 runnable project-tracking tests PASS; 29 public/golden pairs matched immutable Git blob SHAs (filesystem PNG test not executed locally). Independent hosted signed-APK audit and all six exact-head checks pending.

## D8 final integrated delta audit before rc32 — #146 / #594 (2026-12-05)

The owner requests continuation of the signed physical-test candidate after the SMS permission audit and direct Settings navigation, and asks about Android 17 / One UI 9 support. Standing test-candidate authorization in AGENTS.md applies; stable deployment and production biometric provisioning still require distinct proof and authorization.

**Immutable basis:** rc31 tag/source 247db67dae26e8284ea2ce332664e16f4ddff27e; actual independently verified signed APK SHA-256 ff4820780fd9c17616a37c5a4bc19b37d7a20af3ed8fd7128cf55b85cc990604. #625 all seven gates including independent published-APK inspection #47445397036 PASS, merged fc19476c2d10528b8accb602bbe8416bb6415fe2. #626 final exact head dfa06e4e835b3be0bd455f6d019bfb46fe40cd3d, Android CI #47493075966 and tracking #47493075841 PASS, UI #47493075920 final attempt PASS (screenshot, shards 279/279 and 255/255, aggregate; first attempt had one unchanged AuthShell shared-biometric-enrollment interaction assertion failure, passed on rerun without source/test weakening). Both shards actually run stock API 35, **not** API 37 or Samsung One UI. Clean reviews/base; merged 02132f3bf6d7c6dc1a055eeb4a604f0db7a0fc7c, postmerge tracking #47498167616 PASS and Android CI #47498167661 in progress at inspection. No competing PR or later published version observed. Full Git blob comparison from rc31 to this develop identifies 17 changed files, all from the protected request, #625 and #626. The five app code/test files are BankSmsInboxDialog, BankSmsPermissionUi, BankSmsReceiver settings helpers, and their two regression classes. No other app source, manifest, build/dependency, finance/auth/backend, screenshot PNG or publisher/source/request gate delta. Existing source and actual signed artifact confirm SDK min26/target37 and 16 KiB native alignment; no new permissions.

| Integrated domain | Current exact delta/evidence | Still required on the physical candidate |
| --- | --- | --- |
| 1. Home/Activity/Cards/Quick Entry/Settings journeys | Prior rc31 integrated audit retained; only bank inbox Settings actions changed. #626 production UI/permission controls show directly actionable app and notification settings in the inbox and configuration; manual fallback and existing queue/review/save unchanged. | Real S24 navigation, actual permission screens and return to current owner inbox. |
| 2. Visual/accessibility/input/privacy presentation | #626 screenshot regression and all 534 representative API35 tests pass. No reference PNG changed. Existing scrollable inbox and theme/large-font policies unchanged. | One UI 9 light/dark, font scaling, IME/rotation, edge-to-edge, Recents. |
| 3. Source identity, authority and transaction writes | Same ledger mutation, canonical append/replay, duplicate/owner checks; SMS Settings actions gate current authority and direct distribution; no automatic Save or new grant. | Explicit genuine alert review, no unintended finance write. |
| 4. Finance totals/credit/payment and offline queue | Exact unchanged app and tests since rc31 except SMS UI/intent controls; accepted prior arithmetic/identity/receipt/conflict regressions retained, #626 current hosted CI passes. | Real readback, network loss/reconnect, installed data/queue continuity. |
| 5. Auth/session/biometric and sensitive-window security | Auth and vault code unchanged; failed representative shared biometric interaction passed exact-head retry. Web trust/provisioning and production endpoint availability still unestablished; PIN fallback remains mandatory if backend cannot authorize. Existing secure bank dialogs/revealed-card window policy and Recents suppression preserved. | Signed S24 remote-backed biometric enroll/unlock/invalidation, card/Recents protection; no production activation claim. |
| 6. Network failure/sync/imports | #626 first explicit opt-in requests missing runtime permissions; later denied/revoked grants expose direct public settings. SMS/read opens app-details; notifications target app or blocked existing channel and fall back to app notifications/app details. Resume refresh uses actual state. No receiver processing, parser, READ_SMS bounds, encrypted queue or finance call delta. #625 actual rc31 signer/permission inspection and #626 read-only preflight distinguish declared and current-user runtime grants. | Genuine Piraeus capture/48h recovery, notification/channel distinction; installer allowlist and grant eligibility remain unmeasured. Camera/picker/QR/OCR and network transport on API37. |
| 7. Release/installer | Same package/signing policy, build/manifest, protected publisher/request contract and user-confirmed updater as rc31. #625 independently verified actual signed rc31 bytes, same ten permissions as rc30, secure receiver/provider and native alignment. No new release published yet. | Protected publisher exact rc32 artifact, independent static inspection, in-place update with no uninstall/clear, installer/Play Protect and continuity. |
| 8. Physical S24 | **NOT EXECUTED** for the integrated delta. Latest signed rc31/10030 remains current. | Actual signed candidate on SM-S928B Android17/One UI9. No stable promotion. |

**Android 17 / One UI 9 compatibility delta:** Samsung's [One UI documentation](https://www.samsung.com/uk/mobile-phone-buying-guide/what-is-one-ui/) and [SM-S928B update notes](https://doc.samsungmobile.com/SM-S928B/029361240226/eng.html) identify One UI 9 as Android 17. The source targets and compiles API 37, not a separately targeted Samsung OS SDK. Reviewed relevant [Android 17 all-app changes](https://developer.android.com/about/versions/17/behavior-changes-all) and [target changes](https://developer.android.com/about/versions/17/behavior-changes-17) at this checkpoint, without claiming native runtime verification:

- SMS OTP protection intentionally does not need a workaround; the app rejects OTP and recognizes exact supported non-verification Piraeus purchase alerts. Installer eligibility/permission group and OEM settings navigation are separate tests. Public settings intents only; no hidden permission activity or privileged grant.
- Android 17 local network permission is not needed for the unchanged default public HTTPS finance/auth/update endpoints; never add a LAN permission speculatively. Default certificate transparency and actual TLS/mutation/reconnect behavior on the physical device remain test evidence, not bypassed.
- Receipt camera capture already explicitly passes scoped content URI plus both read/write grants; Android documents future removal of implicit grants. OCR bounds input 12 MiB, decoded edge 2000, serializes recognition and releases pixels; models are data assets and native libraries are packaged, not an app-added native dynamic code-loading path. Actual API37 camera/QR/OCR memory and native execution still required.
- Existing Android Keystore aliases/authority path and SecureOn bank dialogs / revealed-card FLAG_SECURE retained. Android 17 content capture changes reinforce window security; existing ordinary non-secret user screenshots remain deliberate, Recents suppression is not claimed to disable all content capture. No new blanket screenshot policy. Verify private surfaces, memory, keyboard focus/rotation and Samsung permission/installer UI physically.
- Updater requires explicit user confirmation using PackageInstaller. Android 17 background activity-launch restrictions and Samsung Auto Blocker ([Samsung support](https://www.samsung.com/us/support/answer/ANS10003636/)) can affect physical UI; never bypass platform blocking or silently infer success. The current workflow uses SDK 37 compilation, API35 merge instrumentation and a separate manually dispatched stock API37 diagnostic because previous hosted API37 boot/system_server failures prevented full completion. No completed API37 diagnostic for this exact merged head observed; the dedicated workflow does not represent Samsung hardware.

No new material source defect established by the scoped delta; seven software/hosted domains reviewed, eighth physical not executed. #146, #345 and #594 retain their physical/external blockers; do not infer stable release clearance. Start fresh open Android-owned release-source PR to develop, require all six exact-head checks, stable base and clean review, then submit only the guarded request specifying 1.0.0-rc32; protected publisher assigns version code. Keep rc31 as latest actual candidate until verified publisher evidence. Local release tests 44/44, artifact audit tests 23/23, physical preflight tests 30/30; canonical renderer and 23 runnable tracking tests, 29 immutable public/golden pairs verified separately. Full hosted gates and actual new signed bytes pending.

## D8 rc32 published signed physical-test candidate — #146 / #594 (2026-12-05)

Source #627 exact head 035f70eda8e0087f556af8e61afdf6af23fc3efc: all six gates successful (Project Tracking #47498616104, Android CI #47498616075, UI #47498616082 screenshot/both representative API35 shards and aggregate). Prior #626 merge Android CI and tracking both passed. Clean review, marked ready; guarded request ae485f2e1464b56f370b68d0bac6ea6b03545d93 changed only production.json; post-request Android CI #47502878403 and Project Tracking #47502878390 SUCCESS. Protected publisher #47502878396 all six jobs SUCCESS; publish job #145623026066 confirms app.myfinhub.android, compiled SDK37, version 1.0.0-rc32/10031, enrolled signer verification, private production/10031/MyFinHub-10031.apk, size 37289065 and SHA-256 e8198e3660975db1135ec69ce48e680fc1dd386a565e06f93727f54a9fc1bc8e. Public GitHub prerelease v1.0.0-rc32 published 2026-12-05T09:20:27Z, tag resolves to exact tested source and APK size/digest match the publisher output. #627 squash merged develop 393cc3999c4308aa2198650ddc8120315a2bb5d8; full immutable blob comparison with tag differs only in guarded request file. Postmerge tracking #47504416038 SUCCESS; Android CI #47504416074 in progress at inspection. No production stable promotion; signed physical-test publication is not device or Google security acceptance.

Follow-up independent artifact audit source pins rc32 digest, checks same ten approved permissions as rc31, target SDK37, enrolled signer, protected receiver, receipt provider, changed DEX, 16 KiB alignment and actual receipt assets. Read-only S24 preflight adds the exact published rc32/10031 pair without relaxing unknown/spoofed-version failure or current-user runtime permission privacy. Local signed audit tests 24/24 and preflight tests 30/30 PASS; independent actual downloaded APK audit and six exact-head checks pending. No runtime change or new APK in this checkpoint.

**Physical owner action now required for #146/#594:** install the signed rc32 in place using the existing updater or exact published APK (never uninstall/clear or bypass an installer/verifier block). On Android17/One UI9 check the SMS permission, notifications and channel via the new direct inbox actions; return to the app and confirm actual grants/consent, bounded recovery and a genuine supported purchase SMS in normally closed and reopened app. Review pending item once without unintended finance Save. Record only version, permission/diagnostic/channel outcomes and any Play Protect/installer error, not personal messages or credentials. Verify data/queue continuity. PIN-only #345 remains separately blocked by Web-owned trusted provisioning/attestation and production authorization; do not infer availability from current Android target.


### rc32 physical owner observation and follow-up — 2026-12-05

Owner recording confirms installed rc32/10031, common PIN-only unlock and an app-specific Google Password Manager save prompt; it does not establish that the PIN was saved, a biometric hardware capability or trusted backend proof. A bank Settings entry was briefly absent during readiness reattachment; source gates it on current authorized finance/receipt controller. The bank-dialog capture was black; owner explicitly requests screenshots and reports manual SMS text rejection. Actual text/template and permissions are not visible; no automatic receipt/recovery proof or stable approval. No private recording contents or credentials recorded.

Independent APK audit at #628 initial head `b56ec948af23ba6800bb66810980f429c3fe62bc` run #47504771113 succeeded (download, actual artifact inspection, report upload). Current #628 extends that checkpoint with anchored manual-only whitespace/copy handling, explicit clipboard paste and inherited screenshot policy for bank-related dialogs; automatic ingress, owner/consent and finance review/Save gates, Recents and card-vault capture protection unchanged. Local 53 Java parser assertions PASS; Kotlin and Compose regressions authored, new exact-head CI pending. No new signed candidate or production changes. Review this source delta and evidence before any next protected candidate; exact current actual SMS template remains unknown.


### Owner capture-policy clarification — 2026-12-05

The owner explicitly requests no in-app screenshot/screen-recording restrictions, including revealed card details, when the application is open; protect only background/Recents. This supersedes previous reveal-based window-protection expectations, not vault, session, finance or clipboard controls. Source scan of production Kotlin/Java/XML found and removed the separate root/card reveal leases and changed all remaining forced SecureOn dialog policies (IBAN edit/delete, receipt inbox, QR and receipt draft replacement) to Inherit. SMS dialogs already inherit. One host lifecycle installs API 33+ Recents suppression before rendering, secures stopped windows and clears on start/resume; on pre-33 it also protects on pause as a best-effort thumbnail fallback. Existing ON_STOP auth lock, vault/session clearing and redactions are unchanged. Renamed/revised three card/navigation capture-policy regressions and added a real ActivityScenario lifecycle regression; keep existing Recents, card identity, navigation and draft redaction assertions. Source-only, no local Android SDK/Gradle or physical S24/One UI9 verification, no new candidate. Owner may capture deliberately revealed secrets; agent artifacts must stay synthetic. OS/admin controls are outside the app.

### rc32 follow-up: biometric readiness and settings continuity (2026-12-05)

Source review: native attested biometric flow exists; Web #688 merged develop and exact-head CI/CodeQL/disposable real-stack plus postmerge CI passed. Web main does not contain the Android biometric handler. Retain the common PIN fallback and all server proof/lease/identity checks. Native lock screen explains unavailable hardware/enrollment/server, offers public strong enrollment settings for missing device enrollment, rechecks on return/failure and suppresses unrelated secret autofill while locked. The bank-SMS Settings row in the direct build remains visible but disabled during receipt-controller reconciliation; Play behavior and receipt authorization are unchanged. Pure Kotlin and hosted Compose regressions authored, not locally executed (no SDK/compiler). Prior #628 head a31bda93d4dbdf108aa22b0c15c571fa5c3df65e signed APK audit #47506233557 and tracking #47506233556 passed; Android CI #47506233577 and hosted UI #47506233595 were in progress at inspection. Local SMS parser 53 synthetic Java assertions passed. New exact-head CI pending. Actual signed S24 strong-key registration/unlock/invalidation and foreground/background capture, actual SMS delivery/manual paste/grants and installed continuity remain physical gates. Isolated Web trust-root/signer/migration/bridge provisioning and signed S24 evidence precede separate production activation. No stable promotion or new signed candidate.

### Exact-head emulator failure correction (2026-12-05)

#628 head d3758ab91c5a40d0d7de6065aab5ea10d8d6bd66: Android CI #47507254790, tracking #47507254792 and published APK audit #47507254784 SUCCESS; UI #47507254779 screenshot regression and shard 1 SUCCESS, shard 0 (job 145634307670) and aggregate FAILURE. Four failures: lock autofill importance expected NO_EXCLUDE_DESCENDANTS but Compose inner view reported YES; copied debit and generic purchase UI timed out waiting for review; generic withdrawal parser returned null. Reproduced old inline JDK Unicode flag as ICU 76 U_REGEX_RULE_SYNTAX; explicit Unicode whitespace class compiles with all 22 parser patterns under ICU, and 71 direct local Java assertions passed. Apply autofill exclusion/restoration to actual containing View instead of Compose-owned inner view. Keep all existing failing receipt journey assertions intact; add direct Android parser coverage and assert actual autofill host policy/restoration. No security proof, receipt authority, canonical finance or screenshot policy change. Exact corrected hosted rerun required; no release or physical acceptance inferred.

## D8 final integrated delta audit before rc33 — #146 / #345 / #594 (2026-12-05)

Owner standing authorization applies to the next signed physical-test prerelease, not production Web biometric activation or a stable release. Immutable source: published rc32/10031 tag `035f70eda8e0087f556af8e61afdf6af23fc3efc`, actual APK SHA-256 `e8198e3660975db1135ec69ce48e680fc1dd386a565e06f93727f54a9fc1bc8e`; #628 latest exact head `d34e17b7f190dfb914d36157ccae105000e23be0` passed Android CI #47512907404, tracking #47512907425, independent published APK inspection #47512907424 and UI #47512907434 (screenshot, both representative API35 emulator shards 286+257=543 tests and aggregate). First attempt of UI had one unchanged scheduled edit assertion fail; successful rerun on identical head, no weakened assertion or source/test change. Clean reviews/no threads and unchanged develop 393cc3999c4308aa2198650ddc8120315a2bb5d8; squash merged develop `3a05a1504bbcbd70283691ec92110dc29d4d0047`. After merge, tracking #47526497854 SUCCESS and Android CI #47526497844 in progress at inspection.

Review rc32-to-develop Git comparison (43 paths including guarded release request and squash ancestry; compare is diverged because previous release-source commits were squash merged). Production deltas are limited to capture lifecycle/dialog policy, auth biometric readiness and autofill presentation, manual SMS parsing/paste and stable bank Settings row; review existing exact changed entry files and dependencies. No PNG reference delta, no canonical ledger/finance/sync implementation delta, no manifest or build/dependency/production publisher/source/request gate delta. Direct exact blob identity checked for app build, main manifest, production workflow, publisher and both request/source gate scripts. Existing audited rc32 signer and permissions are not evidence of actual rc33 artifact.

| Integrated domain | Current exact source and hosted evidence | Remaining physical/external evidence |
| --- | --- | --- |
| 1. Home/Activity/Cards/Quick Entry/Settings journeys | Prior rc32 journey audit retained; Settings bank row visible on supported direct distribution but disabled without current receipt authority; Home still gates inbox actions, PIN screen explains missing device enrollment/server; manual SMS paste and review tested. Card/navigation/receipt dialog changes scoped to capture policy. #628 all 543 API35 instrumentation tests pass after retry, including scheduled edit. | Actual S24 navigation, pending badge, review and permission Settings return. |
| 2. Visual/accessibility/input/privacy presentation | Screenshot regression passes, unchanged reference images; foreground capture no longer forcibly disabled by card/receipt/account dialogs; single host installs Recents suppression API33+ and secures stopped window, pre33 pause fallback. Lock autofill exclusion on containing Compose host, restored on removal. Hosted regression covers foreground capture and lifecycle flags, PIN/TOTP exclusion, SMS settings row and paste; no source override of OS restrictions. | Actual One UI9/API37 screenshots, Recents, screen recording, light/dark, font scale, IME and real password-manager behavior. Stock API35 tests are not Samsung or API37 runtime verification. |
| 3. Source identity, authority and transaction writes | Same ledger/owner/consent guards and explicit review/Save, no automatic financial write. Strict incoming sender/layout retained; manual-only flat/wrapped equivalents anchored and bounded, explicit single plain-text clipboard item. ICU syntax corrected, 71 synthetic local Java assertions and all 22 Pattern compilations with ICU76 PASS; actual Android parser/receipt regressions now green. No new permission or consent. | Actual supported alert shape, grant state/consent and genuine receipt/recovery, one pending item, review plus explicit Save only. |
| 4. Finance totals/credit/payment | No changed canonical finance, balance/action/replay, credit allocation or payment source/domain logic; previous integrated evidence retained. All exact-head Android CI and UI tests green, including scheduled edit after unchanged retry. | Signed S24 real continuity and owner finance UX; avoid audit writes to live financial data. |
| 5. Pending offline queue and reconnection | No changed sync/offline persistence, mutation replay or queue identity/encryption; current receipt authority, owner/consent and protected finance constraints preserved. Exact-head tests green; previous integrated source/hosted evidence retained. | Existing installed pending state, reconnect, authorized owner scope, no unintended apply. |
| 6. Auth/session/biometric and sensitive data | SharedBiometricKeyStore still strong per-use hardware authentication/attestation, enrollment invalidation; ViewModel still requires positive authoritative status and verified server lease, rejects stale generation/session. Device enrollment via public Settings, recheck, common PIN fallback and no session/vault/identity bypass. Capture change does not change secret masking or vault clear/locks; owner explicitly permits foreground screenshots including revealed values. Web #688 merged develop, production handler absent; no isolated trust provisioning/signed physical proof. | Actual S24 hardware registration, one-step unlock, key invalidation, fallback; Web-owned isolated trust roots/signer/migration/bridge/revocation and separate production authorization; confirm actual password manager does not offer PIN save. |
| 7. Release/installer | #628 independently inspected existing signed rc32 APK and all gates pass. Same package, min26/target37/compile37, ten private permissions, signing/update policy, protected request/source/publisher scripts and manifest. Local release tests 44/44, signed audit tests 24/24 and S24 preflight tests 30/30 PASS. | Protected publisher exact rc33 source and signed bytes, independent actual APK audit, in-place update with no uninstall/clear, installed continuity and Play Protect. |
| 8. Owner physical S24 acceptance | NOT EXECUTED. Existing recording/report is limited to observed rc32 symptoms, not rc33 permission/delivery/capture/biometric or classification evidence. No stable approval. | Complete #146/#345/#594 and owner acceptance on actual signed S24 with sanitized evidence. |

Seven software/hosted domains reviewed, eighth physical not executed. No newly established unresolved material source P0/P1 in this scoped delta; prior SMS/IME failures resolved by exact hosted passes, one unchanged scheduled edit assertion succeeded on same-head retry (not evidence of no future intermittent failure). External/physical #146/#345/#594 still open; do not activate production biometrics, bypass Play Protect, or deploy stable. Prepare fresh Android-owned open release-source PR from exact merged develop for rc33, require all six exact-head checks, stable base, clean reviews and ready status, then only guarded production request for `1.0.0-rc33`. Version code is assigned by publisher; latest published candidate remains rc32 until verified publication.

## D8 rc33 published signed physical-test candidate — #146 / #345 / #594 (2026-12-05)

Source #629 exact head `599099184e14d2782d72c3ebd5e0bd25abe480c4` passed all six checks: Android CI #47526820667, tracking #47526820720 and UI #47526820673 screenshot, both representative API35 emulator shards and aggregate. #628 postmerge CI #47526497844 and tracking #47526497854 passed. Stable base and no blocking reviews/threads; marked ready (open). Guarded request `9f429cdfaf1661e7afc8a1a6d4e78ba400bcbe6b` changed only production.json; post-request Android CI #47533388134 and tracking #47533388206 passed. Protected publisher #47533388132 all six jobs SUCCESS; publish job #145718637678 verifies enrolled production signer, app.myfinhub.android, compiled SDK37, version 1.0.0-rc33/10032, private production/10032/MyFinHub-10032.apk, 37289065 bytes, SHA-256 `e6dc0be730350f37ff93a6c5e4e729e318ec347a98227488fefaeb468eff12db`. Publisher output reports GitHub release v1.0.0-rc33 at 15:09:10 UTC; actual tag resolves to tested source above. No independent direct asset-byte inspection yet (public release metadata lookup unavailable via connector); publisher upload/readback and signing checks succeeded. #629 squash merged develop `3130d00d5971984ece884f8be35c7dd4bee17100` after publication; base advanced only by guarded request with clean review. Postmerge tracking #47535523143 PASS and Android CI #47535523119 in progress at inspection.

Read-only independently downloaded APK inspection checkpoint pins rc33 digest and metadata source, preserves same ten permissions/enrolled signer/SDK26/37, protected SMS receiver/scoped receipt provider, required executable DEX delta and 16 KiB actual ZIP and receipt-asset audit; physical preflight recognizes rc33/10032 but never establishes signer, Play Protect, permissions or physical acceptance from version. Local standalone signed audit 26/26 and physical preflight 30/30 PASS; independent actual asset inspection and exact-head hosted validation pending. No new runtime app change or new APK request. Existing owner rc32 findings require actual rc33 testing without uninstalling; SMS receive/read/notification grants and consent/delivery/recovery, manual paste, all foreground screenshots except protected background/Recents, password manager behavior, installed data/Play Protect and separate Web isolated signed S24 biometric proof remain unverified. No stable promotion or Web production biometric activation.

## D8 rc34 independent local PIN signed physical-test candidate — #345 / #146 / #594 (2026-12-06)

Scope: integrated Android #631 (develop `e3e906838fd8f16ca13c89eef08abcfa2ea94249`) and compatible accepted Web #699; no additional runtime feature. Exact #631 CI/tracking/UI/isolated Kotlin seven-gate PASS and postmerge Android/tracking PASS. The owner chose normal signed APK verification on existing common production Supabase/Vercel, not USB/staging. Web #700 is the narrow compatible backend release; exact draft CI, direct CodeQL and disposable Real Stack PASS. Hosted 70/70 exact migrations, 30/30 RLS tables, anon native RPC denial, unchanged enabled shared PIN, verified matching private bridge and official trust roots/approved signer. Ready CI/Real Stack and production API deployment/smoke pending, so do not request publication yet.

| Domain | Source / executed evidence | Remaining physical or external evidence |
| --- | --- | --- |
| 1. Navigation/owner journeys | #631 replaces shared unlock route with local PIN/strong biometric and native identity proof; existing finance and receipt entry points retained. Hosted AuthShell/receipt and full UI gates passed. | Installed in-place upgrade, existing or newly enrolled local PIN, real navigation and data presentation. |
| 2. UI/accessibility | Existing local enrollment and locked screenshot cases restored; both representative API35 UI shards, screenshot and aggregate passed. No unrelated theme/visual-reference PNG or style changes in #631. | Real S24 Android/One UI, strong biometric prompt, Settings, autofill, foreground capture, accessibility. |
| 3. Finance/credit/payment | #631 does not modify canonical ledger, sync mutation semantics, financial models or payment implementations. Existing canonical tests and Android CI passed; native actual Kotlin loopback proved protected finance/device/account access and write contract against disposable data. | Owner read-only live continuity; no production finance mutations for verification. |
| 4. Offline/reconnection | Retains encrypted owner cache/queue, local proof permits cache-only when offline; fail closed on invalid authority. Existing native transport, generation and auth tests passed. | Actual offline unlock/cache, rejoin/lease renewal and installed queue continuity. |
| 5. Auth/privacy/vault | Local verifier and limiter retained, fresh password+TOTP for missing verifier, native strong biometric and PIN fallback; no common PIN transport. Native key identifies signed app, not fingerprint; stale/background lease revoke and vault/Recents protection. Web and Android isolated real-stack regression plus exact-head CI PASS. | Actual S24 hardware attestation with official trusted chain, key preservation/invalidation, one-step biometric/PIN fallback, secure storage continuity. |
| 6. Network/session authorization | Independent DB nonce and HMAC, owner+AAL2+active session+RLS, distinct native token, replay/forgery/cross-protocol/Web PIN independence, native expiry/touch/revoke; tested by Web and actual Kotlin isolated stacks. Hosted migration/provisioning verified, API promotion not yet complete. | Exact production deployment/smoke required before protected publisher; actual owner online grant on signed S24 after publication. |
| 7. Release/installer | #631 has no manifest, build/dependency, production publisher/request/source gate or reference PNG change; same package/signing policy. Prior rc33 enrolled signer/digest and release path retained. Fresh source gate validates exact rc34 checkpoint. | Signed rc34 publisher, actual installed upgrade and Play Protect; no clearance inferred. |
| 8. Physical S24 | NOT EXECUTED for independent local lock. Prior D7 owner approval is historical; #631 and synthetic attestation cannot measure S24 hardware. | Owner tests normal APK after compatible deployment/publication, without USB and without uninstalling or clearing data. |

Seven/eight reviewed by delta; eighth physical pending. No new unresolved source P0/P1 identified in the integrated scope; mandatory host/release gates and actual physical proof remain separate. The latest published candidate is rc33/10032; never mark rc34 as published before actual guarded publication. No stable promotion.

## D8 integrated delta audit before rc35 — #146 / #345 / #594 (2026-12-07)

Latest actual candidate rc34/10033: published GitHub prerelease metadata 2026-12-06T14:40:05Z, source tag `88b7b4384aeeb352aabafe3ceaabf1f493643f60`, reported asset SHA-256 `d454959ecf188924df1745807678c3a1e6d0023ca354769f295279fe88a3cbad`; independent signed-byte/installed evidence not inferred. Owner's recording demonstrated rejection/clearing of manual incoming-credit SMS; separate report of absent background messages establishes a physical symptom, not its cause. #635 exact head `a8e092c8abd2b096985c2578385e01038b34c53d` passed Android CI #47790049360, tracking #47790049442, UI #47790049383 (screenshot, both emulator shards and aggregate); clean reviews, merged develop `bf2fed0cbbf28ced0b4f5c9a9e1554d0c7e6c818`. Postmerge tracking #47792804734 SUCCESS, Android #47792804785 in progress at inspection. Local 133 synthetic Java assertions, 12 actual Kotlin parser tests, 25 ICU patterns, tracking 24/24 and preflight 30/30 PASS. The new source checkpoint adds only read-only SMS background diagnostics and user-initiated Settings navigation, with 2/2 standalone Kotlin status tests, Compose tests authored, 10/10 source-gate and 11/11 request-gate tests plus 30/30 preflight PASS. Review tag-to-develop and working-tree deltas rather than re-audit accepted prior work.

| Domain | Source/executed evidence | Remaining evidence |
| --- | --- | --- |
| 1. Navigation/owner journeys | #635 manual and automatic supported Piraeus incoming-credit route, explicit income review and required destination/category; exact-head CI and UI passed. New SMS configuration is accessible through existing owner-authorized Settings journey. | Real S24 paste, review and settings navigation; new head CI. |
| 2. UI/accessibility | Existing screenshots and both API35 emulator shards passed #635; only SMS configuration/status text and settings actions changed since then, no reference PNG change. New Compose tests cover statuses/actions/owner gate and real entry route; pending hosted execution. | Physical S24 One UI and accessibility, actual OEM Settings availability. |
| 3. Finance/credit/payment | #635 positive transaction cents, balances discarded; explicit external-income choice and canonical existing Quick Entry review/Save, no inferred own-account income, no automatic ledger write. Regression suite passed. No backend/canonical ledger delta. | Real review without validation-only production mutation. |
| 4. Offline/reconnection | Existing encrypted owner queue, stable dedup ID, consent and recovery retained; #635 tests cover credit intake. New read-only OS signals do not alter intake, network or cache. | Actual locked/offline arrival and reopening/recovery, owner queue continuity. |
| 5. Auth/privacy/vault | No auth/PIN/biometric, vault, native proof or screenshot-policy changes. All settings actions use current owner gate. No broad notification-reading or extra data collection. | Existing installed local PIN, strong-key registration/unlock, Recents/foreground capture and installed continuity. |
| 6. Network/session authorization | No transport, native session, financial mutation or backend contract change since published rc34; no external deployment requested by this checkpoint. | Actual physical native proof and owner online/offline continuity. |
| 7. Release/installer | Tag-to-source delta has no main manifest/build/dependencies/protected publisher/source gate/request gate changes, retains current package, signer and flavor permission boundaries. Existing gate and preflight tests passed. | Clean exact-head six checks and protected publication, actual update/Play Protect; no automatic clearance. |
| 8. Physical S24 | NOT ACCEPTED. Existing rc34 manual failure confirmed; background delivery cause and receipt/permission/channel status unverified. OS signals and Samsung public Settings route are diagnostics, not delivery fixes by themselves. | Owner confirms in-place update, consent/permissions, sleep policy, genuine supported foreground/background/locked SMS, queue vs notification, optional recovery, and #345/#594. |

Seven/eight reviewed by delta; hardware remains open, no stable promotion. No confirmed new source P0/P1 in reviewed delta; actual background failure remains unresolved pending physical evidence. Standing authorization permits the next signed physical-test prerelease only after exact-head host/review and protected gates pass. rc34 remains latest published until guarded rc35 publication.

### rc35 published signed physical-test candidate (2026-12-07)

#636 source `014574b09c19ddf384f8bf99d91f0b5d02acf4c3`, exact tree `b59e30961188191ed0d65072b63271e26a52c767`, all six required checks SUCCESS: Android CI #47794234213, tracking #47794234207, UI #47794234192 screenshot, both API35 phone shards and aggregate. First attempt shard 0 failed during Maven Central protobuf POM retrieval (HTTP 429), before tests, not an assertion. Unchanged-head rerun passed all UI jobs #146560639617/#146560641847/#146560704413/#146568028748; no weakened source/test. #635 postmerge Android CI #47792804785 and tracking #47792804734 SUCCESS. No review submissions or threads. Guarded request-only develop commit `5228966e7f310b900a27cf8bf2c7a0cec3b69bd4`; Android CI #47801607378 and tracking #47801607437 SUCCESS. Protected publisher #47801607273 all six jobs SUCCESS; publish #146573260173 verified enrolled signer, SDK37, package, signed APK/AAB, exact storage bytes and immutable GitHub release. Public release metadata independently confirms v1.0.0-rc35 prerelease at 2026-12-07T10:43:42Z, versionCode 10034, APK 37272681 bytes SHA-256 `a1f0d742dab5997b06c9ab071c177d372c1a5e5ae85653be1f105b7f5752a6ea`, tag resolves to tested source. The publisher log has a nonblocking shell command substitution warning while composing release notes (not a signer, artifact, source or upload error); do not infer runtime impact. #636 squash merged develop `d676a29e7e2138223397617e98aa9f440aeb6fd8` following verified request-only base delta.

Independent local download of both actual rc34 and rc35 APKs and release metadata: pinned SHA-256, sizes, source SHAs, ZIP CRC (528 entries/two DEX each) and OCR/native receipt assets validation PASS; both executable DEX entries changed. Metadata signers match; independent Android tool signature/manifest and ZIP alignment not locally verified (aapt/apksigner/zipalign unavailable). Extend existing read-only hosted signed-APK audit and version-only preflight to exact rc34 and rc35, rejecting SDK, signer, permission, source or DEX mismatch. Local 30/30 signed audit tests and 30/30 physical preflight tests PASS. No app/runtime or permission changes, no new candidate request, no USB requirement for owner. Physical #146/#345/#594 remains unaccepted: actual incoming-credit review, genuine background/locked SMS while the owner session is preserved, privilege/channel/queue/recovery and Samsung settings, installed continuity, Play Protect and biometrics still need real S24 evidence. rc35 is published for in-place physical testing; stable promotion remains closed.
