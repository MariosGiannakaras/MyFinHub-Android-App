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
