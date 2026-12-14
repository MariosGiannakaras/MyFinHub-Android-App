# MyFinHub Android

Native Android client for MyFinHub. The Android product is implemented independently from the web UI while using the same server-authoritative MyFinHub auth, API and canonical finance contracts.

## Supported device

This app is intentionally developed for **one physical device only: the owner's Samsung Galaxy S24 Ultra**.

- `docs/SUPPORTED_DEVICE.md` is the device-acceptance source of truth.
- Tablet, foldable and desktop-like Android form factors are not supported targets.
- A hosted compact-phone emulator is used only as representative automated test infrastructure; it is not treated as an exact Samsung One UI / S24 Ultra simulation.
- The physical Galaxy S24 Ultra is the final authority for device-specific rendering, display/font settings and performance during Phase 6.

## Current state

Android uses the current three-destination native companion (Home, Activity, Cards), contextual Quick Entry and Android Settings. The latest signed stable release is [1.0.4 / 10040](https://github.com/MariosGiannakaras/MyFinHub-Android-App/releases/tag/v1.0.4), published 2026-12-14 from exact PR #678 source `5e45dbf1dde35c9cf0dbe699d558181da9e17f03` after required hosted checks and the protected publisher. It was already triggered before the owner's final-product-only directive and is not final #672 audit acceptance. Independent 1.0.4 APK audit #49370705100 passed on PR #679; prior 1.0.3 audit #49272374519 also passed. Actual physical S24, Play Protect and installed-data continuity remain unverified. Android uses its independent device-local PIN and native strong biometric/fallback on the same production backend as Web/Windows. Stable publication is separate from integration on main. Receipt OCR and opt-in private-build bank SMS capture/recovery are implemented; each import requires explicit review before any financial write. See the current tracker and live CI for acceptance evidence.

- Kotlin + Jetpack Compose
- Material 3 + Material 3 Adaptive
- Navigation 3
- application id: `app.myfinhub.android`
- compileSdk 37 / targetSdk 37 / minSdk 26
- AGP 9.3.0 / Gradle 9.7.0 / Java 17
- no WebView/site wrapper
- server-authoritative MyFinHub API/Supabase source of truth
- public source repository with no server secrets, signing material or private APKs

Operational auth/session, finance-sync and secure card-secret failures use a shared safe error-notice contract. System/operation failures are surfaced through a global Snackbar with an optional safe-details dialog; field validation remains inline. User-visible diagnostics must never expose raw server bodies, credentials, tokens, PAN or CVV.

For the current implementation/agent handoff, start at `AGENTS.md` and the **only hand-edited tracker** `tracking/android-project-state.json`; `docs/CURRENT_HANDOFF.md` is its compact generated resume view. `STATUS.md` and `TODO.md` are derived detailed views, not separate status authorities. Use live GitHub `main` and active PR/check results for changes newer than the tracker. Device/design/architecture references remain under `docs/`. Superseded checkpoint documents and original assets are recoverable from the immutable [rc30 source tree](https://github.com/MariosGiannakaras/MyFinHub-Android-App/tree/v1.0.0-rc30); historical branch heads from the earlier cleanup are preserved by [`archive/2026-12-01-retained-branches`](https://github.com/MariosGiannakaras/MyFinHub-Android-App/tree/archive/2026-12-01-retained-branches). The post-rc34 history-only consolidation preserves the exact later heads as ancestors of main, indexed in [the branch archive manifest](docs/BRANCH_ARCHIVE_MANIFEST_2026-12-06.json), without merging obsolete product files.

## Branch model

- `main`: sole permanent branch and integration/source baseline; stable publication still requires its separate explicit release gate.
- Short-lived `android/*` (preferred for Android batches), `feature/*`, `fix/*`, `research/*`, `chore/*`: issue-scoped work into `main`; remove after verified integration and preservation of unique history.
- Deferred extensions remain in Issues/documentation, not a long-lived branch. Historical branch heads and immutable release assets are retained independently.

See `CONTRIBUTING.md` for the full workflow.

## Build and validation contract

The normal non-device validation path is:

```bash
./gradlew test lint assembleDebug
```

Normal CI also validates benchmark/profile tooling and the optimized unsigned release path:

```bash
./gradlew :benchmark:assembleBenchmark
./gradlew assembleRelease analyzeReleaseR8Config
```

`.github/workflows/android-ci.yml` runs those checks and audits the processed release manifest plus unsigned-APK policy. `.github/workflows/android-ui-quality.yml` runs real screenshot regression and one representative compact-phone instrumentation suite for the S24 Ultra phone target.

The completed redesign/hardening acceptance includes canonical screenshot regression, hosted S24-target instrumentation, benchmark/Baseline Profile tooling compilation, unit/instrumentation compile, lint, debug assembly, optimized unsigned release/R8 analysis and the unsigned-release policy audit. For current test counts and acceptance, consult the **exact-head** hosted CI jobs rather than historical README totals.

Hosted-emulator Baseline Profile/Macrobenchmark runs remain available through the manual `.github/workflows/android-performance.yml` workflow as diagnostic evidence. The focused same-repository PR performance job measures small/large ledger search; the full manual Macrobenchmark suite also includes cold and warm startup, Home, Activity and Quick Entry. These synthetic hosted results are not device-specific S24 Ultra performance acceptance.

The benchmark/profile host exists only in profiling variants and must never appear in the production release manifest.

## Runtime configuration

The app contains only public client configuration needed to reach the deployed MyFinHub API and Supabase project. The end user is never asked to enter Vercel/Supabase project configuration or infrastructure keys. Server-only credentials and vault keys must never be packaged into the Android app.

Real production Auth/API validation on the physical Galaxy S24 Ultra is a Phase 6 release-candidate gate and must not be inferred from emulator or unit-test results.

## Security and release boundary

Never commit real FinanceData, `.env` files, credentials, JWT/refresh tokens, passwords, PINs, TOTP values, PAN/expiry/CVV, Supabase secret/service-role keys, `CARD_VAULT_KEY`, signing keystores/passwords or private APK binaries.

Routine CI intentionally produces only unsigned release artifacts. Production-signed APK/AAB artifacts are created only by the protected release workflow using the enrolled long-lived signer after exact-head validation; signing material must never enter the repository or ordinary CI artifacts.
