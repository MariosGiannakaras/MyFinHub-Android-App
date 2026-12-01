# rc29 physical recording — native UX audit and corrections

Issue #579; reviewed installed **1.0.0-rc29 / 10028** recording and live
Android `develop` at `975c15cc771e59d75c968a1e3ed9dfa95c7f4fa8`.
This is a new physical-feedback delta, not a repeat of the completed #536
audit. The recording contains owner finance/device information and is not
included in source, tests, screenshots or the public issue.

## Objective and decisions

Daily-use companion: recognize current position, enter transactions quickly,
inspect the correct account/card, find settings without scrolling through
unrelated administration, and recover safely. Retain the three-root ADR,
Home cash/payroll/savings graphs and account-specific actions, canonical
finance and security contracts, the existing design tokens, and responsive
native Compose. No new finance feature, backend change or release.

| Area | Finding from recording / source | Correction |
|---|---|---|
| Navigation | Selected item's default secondaryContainer matches navigation background; selection too subtle | Explicit primary indicator and matching contrasting icon/label in adaptive bar/rail; same destinations and retained stacks. |
| Home | Repeated generic pending-obligation reason obscures actionable date; rectangular rows lack a navigation cue | Show known due date without inventing a paid date, retain urgency and reason fallback, group rounded rows and show chevron only on actionable targets. Preserve graph geometry, cash/payroll total and privacy. |
| Activity | Full-size create/filter controls and search scroll out of reach in a long ledger | Contextual, touch-sized new-entry and filter header actions after scrolling past initial controls; no duplicate actions at the top or on analytics-only scope. |
| Cards | Secure details are below credit transaction history, requiring unnecessary scrolling | Present existing secure-details section before credit history on companion detail. No change to reveal eligibility, encrypted storage, identity, clipboard or secure capture. |
| Quick Entry | Opening a contextual blank entry dispatches user-edit actions; Back prompts discard without any typed input. Reset retains previous contextual account, so generic expense can inherit it. | Atomic blank-entry initialization (configured default for generic entry; exact account/destination/card for contextual entry); pristine exit, user edits still dirty; preserve contextual IDs across finance refresh even before editing. Existing amount-prefilled statement and recurring paths retain discard protection. |
| Quick Entry layout | Common credit/more-type shortcuts occupy two rows while numeric IME is open | Responsive wrapping of related actions; dismiss IME when initiating chooser/type selection, preserving autofocus for ordinary entry. |
| Receipt/SMS | Action hierarchy mixes QR, camera/gallery as dialog buttons, SMS and alias management; cancel/back not explicit | Group receipt recognition choices and SMS choices with meaningful supporting labels, full-width accessible rows, bounded scroll and explicit cancel. Existing owner/request/permission/review guards remain. |
| Settings | Every session row is rendered ahead of updates, diagnostics, about and sign-out; identical browser labels hard to distinguish | Collapsed session group with count; expand explicitly, current session first then latest activity, local Greek last-active date when available. Preserve edit target validation, renaming and device-local preferences. |
| Auth/secure surfaces | Some video portions are black; source explicitly applies secure window/dialog policy for card secrets, bank SMS, aliases and QR scanner | Do not remove protections or infer a blank UI bug from screen recording. Physical touch/recovery and accessibility need independent owner evidence. |

## Validation and release boundary

- New source tests cover pristine contextual and generic starts, stale
  account/card refreshes, actual edited-draft discard, deep Activity
  controls, session disclosure/rename, and existing receipt launch routes.
- Update the production Settings screenshot fixture with synthetic sessions,
  inbox, notice count and support; add actual chooser content fixtures for
  light/dark/150%. Existing affected references must be re-rendered and
  reviewed. Do not copy the owner's video or accept changed/missing PNGs
  without inspecting the official renderer output.
- Local Gradle invocation failed before compilation because the Gradle 9.7.0
  distribution download was unreachable. This is **not** an Android test
  result. Static diff and canonical tracking checks are separate.
- Required exact-head hosted Android CI, Project Tracking, screenshot
  regression, both S24 emulator shards and aggregate must pass before
  integration. Physical S24 in-place acceptance and secure-screen behavior
  remain unverified. No new distributable APK or stable promotion.

## Element-level and interaction review — owner follow-up (PR #580)

Review checkpoint: source head `5c78ac273384f95ddf9fad05c4a4d03174f25d62`.
Project Tracking run 46599551384 and Android CI run 46599551490 passed;
UI Quality run 46599551454 completed both emulator shards and aggregate
successfully, but the screenshot comparison failed on the intentionally
changed/new references. The regenerated official artifact 15463496307
(SHA-256 `202805bbd5619252315637a0f0574479fdeb959b87a0a4db1429ca1e196aacf3`)
contained 116 renders. Reviewed contact sheets of 88 daily-use/related
renders and all 18 changed/new renders, including light, dark and 150% font.
This is visual overview plus targeted source assessment, not pixel-by-pixel
acceptance, device touch testing, or a TalkBack run.

| Surface / control | Prior behavior or evidence | Correction or reason to retain |
|---|---|---|
| Shared icon vocabulary | Settings resembled a crosshair; savings showed dollar; slider tracks crossed their knobs; hidden eye had disconnected strokes | Replace with gear, currency-neutral piggy bank, separated slider tracks and recognizable slashed eye; maintain 24×24 rounded stroke family. Preserve explicit Web category glyph IDs/provider marks. |
| Primary action semantics | Implicit plus was used for committing a new transaction | No generic icon default. Explicit plus for create/open-new actions, check for submit/commit, progress indicator rather than plus/check during pending save. Keep text for all primary actions. |
| Navigation semantics | Icon repeated the adjacent tab label | Decorative icon; label owns accessible name, existing selected semantics remain. Stable test tags decouple navigation assertions from icon description. |
| Home account cards / privacy / attention | Reviewed 5 Home renders at light/dark/150%, full account variants, snackbar and attention details | Preserve actual charts, financial meaning, amount masking and account-specific links; prior correction to due date and row cues retained. No animation/extra card containers. |
| Activity search, filters, empty and pending | Reviewed list, account filter, empty/no-match, category, pending detail and edit light/dark/150% fixtures | Keep clear filters, empty-state distinction, read-only pending detail and prior deep-list controls; edit footer now explains no change, invalid fields or blocked/pending sync; progress during save. |
| Quick Entry | Footer disabled with no actionable cause; fields and toolbar appeared usable during commit though mutation is guarded; date had calendar-with-check | Use the actual reducer validation to explain first blocking condition next to Save; disable editor controls and Back during pending commit, close sheets/IME, preserve editability when sync-blocked and restore after failure; use calendar without check for date selector. Split add uses real plus icon; remaining allocation neutral until overallocated. |
| Receipt chooser / SMS | Text-only choices were hard to distinguish; reviewed grouped chooser, permission, pending alerts and confirmation at 150% | Add QR/camera/photo/message/tag glyphs with decorative semantics; preserve all action, explicit review and permission guards. Real camera/SMS delivery and screen-reader traversal remain physical QA. |
| Card stack, detail/create, secure access | Reviewed compact card stack, detail, inline credit workspace, add card, account detail and secure hidden/revealed/loading/offline/failure fixtures | Keep active-card indication, card-specific action context and restricted secure reveal; no visual acceptance of sensitive live capture. User-selected card appearance unchanged. |
| Settings / notices / diagnostics / updates | Reviewed compact/150%, notice history, diagnostics and update variants; text-only links; Android settings handoff could fail silently | Add distinct bell/message/history/info/gear/edit row icons, show failure message if both Android settings intents fail; existing row-sized controls, collapse and local preferences retained. |
| Auth / lock | Reviewed login, PIN enrollment, locked fallback, shared PIN prompt and unavailable state | Keep explicit field labels, PIN instructions, error/recovery actions and guarded auth; no change to authentication or protected storage. |
| Motion & accessibility | Shared press feedback uses Compose 120 ms retargeted scale; disclosures 120/180 ms; card-stack gesture has existing bespoke timing and reduced-motion branch | Add only native pending progress; no decorative motion on high-frequency typing or list actions. Retain existing gesture implementation pending real-device feel check; visual stills cannot verify duration, interruptibility, TalkBack or keyboard/IME interactions. |

Added focused regression coverage for reducer validation/feedback agreement,
Quick Entry pending field, date, kind, toolbar and save semantics, blocked
save reason, Activity missing historical payer feedback, and accessible
navigation test selectors. Added missing-amount 150% production screenshot
fixture. Fresh exact-head hosted validation is required: previously
regenerated PNGs are stale after this shared icon/feedback pass; do not
accept or mirror them. Review fresh official renders, then adopt only
verified candidates and rerun required gates. No production write or new APK.

## Exact-head visual acceptance checkpoint — PR #580

On source head `dfdffdb15045e8c0c149cc7398e3ba92b4fa6bed`, Project
Tracking run 46603304655 and Android CI run 46603304640 succeeded.
UI Quality run 46603304695: both S24 emulator shards and aggregate passed
(jobs 142489660539, 142489660968, 142495393648); screenshot-regression
job 142489660914 failed at the comparison with the old references and
successfully regenerated candidates. Downloaded exact-head artifact
15465560398 and verified SHA-256
`bb36cebe142a4900a45b2367ee6623f99585d6943b81c96ad586ca85acbb52df`.

Reviewed all 43 changed/new candidate renders (39 modified, 4 new);
74 others byte-identical, no removals, total 117. Checked image difference
bounds and candidate contact sheets for Home graphs/attention and selected
navigation, Activity edit reason and pending icons, card security section
placement, savings/legacy retained screens, Quick Entry check/calendar and
missing-amount footer, receipt chooser and Settings in light/dark/150%
where provided. Deltas match intended changes; 150% content extending below
the viewport is intentional scroll content: Quick Entry, Activity, Settings
and ReceiptImportChoices have vertical scrolling. The receipt preview is
content-only; production AlertDialog retains explicit Cancel separately.
No physical interaction/TalkBack acceptance inferred. Adopted only the
43 reviewed official PNGs, with all public mirrors synchronized from the
goldens; the final baseline commit requires fresh exact-head CI before
integration. No release or production finance writes.

## Structural daily-workspace redesign — owner follow-up #581

PR #580 final head `b520a5b27b94b7b935b464a9b26aeafd12b6ddcf`
passed all six required checks (Tracking 46609666459, Android CI
46609666510, UI Quality 46609666460, both emulator shards, screenshots
and aggregate). Squash merged develop
`7a2dc77f61fcb8be372a0bc38a960ee5632411bc`. The owner requested
a broader rearrangement beyond icons. This next source checkpoint
reorganizes daily-use tasks rather than restyling each component:

| Surface | Observed problem | New interaction hierarchy |
|---|---|---|
| Home | Available balance and creation competed with separate headings; only two attention rows shown and source truncated at three | One balance/action group; count every due expense, show the oldest first, disclose all remaining via separately lazy-composed rows and collapse control. Preserve the three main Web-style account cards with full history/metadata/actions. |
| Activity | Creation and filters duplicated/relocated as scrolling crossed an arbitrary list position | One persistent header with creation and filter count, accessible compact controls on narrow/large-font screens; search leads the ledger, clear scope remains available, true empty state directs users to creation. Read-only analytics retains its own scope. |
| Cards | Generic or card-specific transaction button appeared before the card it applied to | Put the deck first. Group selected identity, actionable debt/debit context, eligible purchase/payment and secondary generic entry under it. A missing/ambiguous card keeps only generic entry; no unsafe routing. |
| Quick Entry | Import preceded the type; 150% forced every fast type into a separate row; amount was not distinct from secondary fields | Responsive wrapping of everyday types, prominent amount, import as alternate entry after amount, visibly separate transaction details. Preserve validation, pending state, draft guards and reducer contracts. |

Validation: regression sources verify all eligible overdue items (oldest
first and distinct from future/nonexpense/closed rows), disclosure and
opening the eighth attention item, header creation before/deep into
history, accessible filter count and changed card action placement while
retaining debit/account and credit target checks. Local Gradle 9.7.0
distribution download is unavailable (network unreachable before
compilation). Hosted tests and fresh official render review are required;
do not adopt the old goldens or infer physical S24 usability. No
finance persistence, auth, vault, root navigation or release changes.

### Structural redesign visual validation — PR #582

Exact source head `defe16527e00cc2eb937261606ac705fa45828ec`:
Project Tracking 46614381205 and Android CI 46614381938 succeeded.
UI Quality 46614381236: S24 emulator shard 0 (142527524344,
250 tests), shard 1 (142527524213, 230 tests), both zero failures
and zero skips; aggregate 142536440492 succeeded. Screenshot job
142527523836 failed only at the expected old-reference comparison
(23 ImageComparisonAssertionErrors of 117), then successfully generated
official candidates. Artifact 15468659267 downloaded and SHA-256 verified
`250e6f46440cac1776910ad933ab127db9f7e4be6a58fdba4b925235914f4e45`.

Compared all 117 official PNGs against the prior goldens: 23 changed,
94 byte-identical, no additions/removals. Reviewed each changed render
side by side at light/dark and 150% where provided:

- Home: full account renders preserve three primary account curves and
  account-specific actions; overview is visibly grouped and the counted
  disclosure makes hidden attention actionable. Snackbar remains above
  navigation. At 150% the first account gains viewport space.
- Activity: primary creation and filters are in the header, and the
  ledger starts earlier. Empty and no-match states remain distinct.
  The narrow/large-font header uses touch-sized accessible icon actions.
- Cards: deck precedes contextual identity and debit entry controls.
  At 150%, the readable active-card label remains useful for users who
  cannot read the smaller fixed-proportion card face; the summary
  anchors actions to the selection. Credit routing and payment are
  separately covered by the hosted journey tests.
- Quick Entry: daily types fit the natural width even at 150%, amount
  is visually dominant, and the section label separates details;
  payment, split and reconciliation retain their actual field semantics.
  Scrollable lower fields, including split allocation, may extend below
  the viewport; the persistent save footer remains visible.

Adopted only the 23 inspected official PNGs; verified the entire
117-image reference tree matches the artifact and synchronized all
29 public mirrors. A fresh exact-final-head six-gate run remains
mandatory before integration. Actual device gestures, TalkBack,
IME and physical S24 acceptance remain unverified. No APK or
production data change.

### Structural redesign integration and ledger viewport follow-through — #583

PR #582 exact final head `6be9b400986c5664105b10b133d1e8d265b8e474`
passed Project Tracking 46620209288, Android CI 46620209341 and
UI Quality 46620209175: screenshot job 142547648048, S24 shards
142547648079 (250 tests) and 142547647519 (230 tests), both zero
failures/skips, aggregate 142554497392. No review blocks; stable base.
Squash merged into develop `4adb4169a9bd0c93376784fd8ca791000deb7079`;
cloned develop tree `8e6fcdb58aeaa5b4168be87dffad3f1578ed8028`
is exactly the tested final-head tree.

Chained review of the now-permanent Activity filter control identified an
interaction gap: when the user applies a new filter from deep history
and stable row keys survive, LazyColumn can retain the previous reading
position, hiding the newly applicable summary and search. The viewport
now follows the *applied* query/type/account/category/date/month source
and sort, not the current finance snapshot. A changed scope requests the
start of the result list after remeasurement; unchanged/reapplied scope,
dismissal, refreshed rows and restored state do not reset position.
Analytics scope and all root/destination/finance semantics are unchanged.
Three new Compose journeys cover actual modal apply/reset (all 60
eligible IDs preserved), same-scope refresh/state restoration versus
sort change, and native detail/Back at a deep ledger position. The
Gradle wrapper distribution download failed before Kotlin compilation;
these tests are authored, not locally executed. Fresh hosted six-gate
validation remains mandatory. No screenshot pixels intentionally changed,
physical S24 acceptance or release created.

#### Native navigation failure and correction — PR #584

Initial exact head `5f4a52b2e088163a1584a3d4b6c215e571c6284e`:
Project Tracking 46642084178, Android CI 46642083399 and screenshot
142623559270 passed. UI Quality 46642083552 shard 0 (142623558808,
252 tests, zero failures/skips) passed. Shard 1 (142623559190,
231 tests, one failure) and aggregate 142630959099 failed.
The new native `returningFromTransactionDetailsKeepsTheSameHistoryPosition`
failed specifically at line 153, **after** tapping Back, since the
target row was no longer displayed. The modal filter, same-scope
refresh/restoration and other tests did not fail. Do not waive this
assertion or treat the original screen-local state as sufficient.

Root-cause inspection: primary `ActivityLedgerScreen` owned its
`rememberLazyListState` and scope observer inside the disposable
NavDisplay entry. Hoisted both to `MyFinHubAppContent`, beside its
primary navigation back stack, and inject the state only into
`AppRoute.Activity`; independent standalone/category ledgers retain
their own defaults. This also handles account-scope changes made while
Activity is detached. No global navigator decoration, finance write,
auth or vault change. The failing detail/Back assertion remains intact;
an additional native root switch/offscreen-scope regression exercises
same-scope retention and actual scope reset with unchanged row identities.
Local compile attempt remains blocked at Gradle distribution download;
fresh hosted exact-head six-gate validation required. No intentional
screenshot change or release.


#### Background lock continuity — PR #584 merged, follow-up #585

Owner specifically reported that backgrounding the app lost in-progress work.
PR #584's final head `b1411294083666addb63931ffcbe773fc24c5e49` passed
all six mandatory checks: Tracking 46649180038, Android CI 46649179934,
and UI Quality 46649179893 (screenshots, two S24 shards, aggregate).
Review state clean; merged develop `2e11c1f967ed21c79536b4fcabb68226274fed69`
has the exact tested tree `fc5729f35123e4aa641d89126758eea85361d7d0`.
Same-owner product navigation, ledger scope/viewport and unsubmitted Quick
Entry reproject after local/shared lock; auth and vault stay revoked.

Source audit of secondary editors found ordinary inputs and parent edit
selections still owned by disposable `remember` slots. #585 restores
ordinary user inputs in the existing owner-keyed in-memory saveable holder:
recurring/scheduled, budget period and category/subcategory, loan review,
card create metadata, card profile/billing/rate, account/counterparty, and
transaction-rule editor parents. Re-resolve targets against the current
projection; do not convert an unavailable edit into a new record. The
scheduled confirmation stores a one-way fingerprint of original source
fields, and changed sources disable confirmation with explanatory feedback.
Loan review is disabled while mutations are blocked. Card PAN/expiry/CVV
remain transient and require re-entry; a stable submitted ID is not a
second draft, and an unconfirmed request can exit to the card list for
review when no longer saving. No automatic replay. Seven instrumented
lifecycle scenarios plus the selected budget-month projection assertion
cover the highest-risk paths; authored but not locally compiled because
the Gradle distribution network is unavailable. Hosted final-head checks
and physical S24 acceptance remain distinct. No new persisted secret or
canonical-finance snapshot. Android process-death, forecast what-if
inputs, taxonomy/glyph/device/security editors and external camera/file
pickers are not claimed covered by this checkpoint.

#### External receipt and device settings continuation — #587

PR #586 passed all six gates at exact head
`fcb5039f03666f5cff6797f5702612cb35504bb2` (Tracking 46654714692,
Android CI 46654714745, UI Quality 46654714894). Review/base verified;
merged develop `14005d7f288a224b37f9fd90bd4f99f5a4cc0d9f` with
tested tree `c07507b1724b653c85931ab70bb4b58af23566bb`.

The receipt host already outlives the product subtree. Its review dialog
did not: edited amount, merchant, date, currency and split inputs are now
held by the exact ordinary in-memory receipt request. The camera, Android
photo picker and permission launches are correlated with opaque request
tokens even after cancellation/exit; an outstanding result must be
drained before another external request can launch. Same-owner shared/local
lock and explicit revalidation keep the request; definitive exit or owner
change clears it. Duplicate/conflict and bank confirmation choices are
rechecked rather than restored. Bank inbox navigation alone can resume;
the secure inbox rereads its current queue/consent/permissions. No raw SMS,
bank review, live QR preview or alias editor survives authority loss.

The normal mobile Settings screen now retains only the unsubmitted device
nickname and target/expansion state in the owner-keyed in-memory holder.
The restored editor waits for fresh metadata; a missing/ambiguous target,
real registry loss after loading, busy state or missing capability clears
the draft. No server state is changed before explicit Save.

Auth owner tests and pure external-result token tests accompany instrumented
receipt review, same-owner and exit, actual registered photo-picker callback
during modeled lock, bank inbox, and device nickname scenarios. Local
Gradle 9.7.0 distribution download fails (network unreachable); these
Android tests are authored, not locally executed. Fresh exact-head hosted
six-gate validation required. Legacy forecast, taxonomy/glyph and backup
screens are not reachable through normal product navigation; their hidden
editors are not claimed covered. Sensitive IBAN/security dialogs and Android
process-death are not claimed covered. No additional persistence, API or
production financial changes, release, or physical acceptance.

#### Account IBAN review integrity and feedback — #589

PR #588 exact head `5d8366e22616034ea6e645d53a8f0e84c7396254`
passed all six mandatory checks: Tracking 46666519452 (job 142709841184),
Android CI 46666519815 (142709840896), UI Quality 46666519561
(screenshot 142723689606, shard 0 142723686815, shard 1 142723769340,
aggregate 142733006054). The first shard's prebuild stopped on Maven
HTTP 429 and a targeted rerun completed successfully. Stable base and
clean reviews verified; squash merge `6e66fd3040ded4645f208cd155de5af8618e3e20`
has the exact tested tree `3b9abd52d6d9dda4a5e19abe0a93b344d6eb1296`.

The production account detail IBAN dialogs previously only gated current
visibility when opening the action. While already open they could survive a
metadata unload/reload or eligibility/privacy change, and the root chose the
latest revision rather than the revision reviewed by the user. Both edit and
removal now reset volatile dialog state and raw input when account, eligible
kind, metadata revision/updated time, amount visibility, mutation callback or
saving changes. Dialogs use SecureOn; nothing is persisted across lock.
The reviewed revision (zero only for a loaded absent record) travels via
the routed account to the root, which revalidates current unique account,
metadata/session authority, privacy preference and revision before scheduling
the server write. Failed or ambiguous changes clear the metadata and
distinguish successful refresh from failed refresh. No optimistic write,
automatic resubmission, or API/backend change.

Exact source preparation commit `f7341acd8aeb8de6bc44be1438050cb427c63147`
was based on #588's final head; the merged develop has the same base tree.
Two added instrumented journeys and one JVM guard regression exercise stale
revision, privacy, loaded/capability/busy changes, ambiguous/missing/ineligible
targets, and fresh confirmed writes; existing edit/delete tests assert the
reviewed revision. Direct relevant call sites and privacy preference checked
against the exact repository; partial local source checkout prevents full
repository-wide compile verification. No Android tests run locally; hosted
exact-head six-gate validation required. Sensitive security workflows and
process-death recovery are not claimed covered, no physical S24 acceptance or
release. No new persisted data.

#### Local unlock challenge and credential interaction integrity — #591

PR #590 corrected exact head `2acbc4b09437a9adb80dc96368b5d63567dbdb5a`
passed all six mandatory gates: Tracking 46681117795 (job 142762425448),
Android CI 46681117934 (142762427873), UI Quality 46681117739 (screenshot
142762425819, shard 0 142762426167, shard 1 142762426008, aggregate
142772849417). Stable base and clean reviews verified; squash merge
`7a3805ed55e042ed12c87770982112dbeab6997d` has the exact tested tree
`1d7fbc965ad8474047d69e5460d5f2d602e16ead`.

Local authentication previously reused callbacks across same-owner locks
and did not serialize multiple PIN checks. Every replacement lock now has
a distinct transient identity; root and model accept only its foreground
callbacks. Lifecycle stop/disposal invalidates and cancels an outstanding
biometric prompt, clears volatile PIN input and prohibits late or duplicate
callback reuse. The platform gateway refuses to associate a new request
with an undrained terminal result. Retry and PIN fallback remain explicit;
errors have visible feedback and competing PIN/biometric actions show busy
or disabled states. PIN enrollment composition is keyed to the session.
A single PIN verification may drain across a stop; stale success cannot
reopen finance, and a real wrong PIN still consumes an attempt so that
backgrounding cannot evade throttling. Expired throttle cleanup is atomic
with concurrent failure edits. No new credential persistence, authority
bypass, API or financial mutation.

Added Compose regressions for replacement/exit and duplicate results,
biometric error fallback, and fresh PIN/busy interaction; JVM challenge
and gate regressions and an instrumented concurrent throttle regression.
Partial exact-blob checkout allows local tracking and source checks, not
Kotlin execution. Fresh exact-head six-gate CI required. Physical S24
biometric cancellation and retry, secure background/unlock continuity
and process-death behavior are not inferred from hosted tests. No release
or production changes.

#### Local unlock final CI and rc30 release-source handoff

The corrected #592 exact head `9b88bf03919094c07c2486536bf32f3c96f2f947`
passed all six mandatory checks: Tracking 46690408041, Android CI
46690408025, UI Quality 46690407907 (screenshot, both S24 shards and
aggregate). The initial split form display assertion was corrected to
scroll to each real control rather than require all simultaneously
visible with the IME; no assertion removed. Clean reviews and stable
base verified; squash merge `59a74c1b4a3226e5997adcce59304f9d3bef5bcc`
has identical tested changed blobs for all 15 paths. Owner authorizes
rc30 test APK; the integrated delta audit and remaining physical gates
are recorded in D7_INTEGRATED_PRE_APK_AUDIT.md (#594). No physical
acceptance, stable promotion or process-death guarantee inferred.
