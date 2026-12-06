# Android auth and app-unlock contract

This document defines the Android-only authentication, secure-session and local app-unlock boundary for MyFinHub.

## User experience

- The Android user never enters Supabase, Vercel, API or project keys in the app.
- Project configuration is supplied at build/deployment time.
- The user performs normal account authentication when no valid server session exists.
- After a valid account session is established, session material is persisted encrypted at rest.
- Owner direction 2026-12-05 supersedes the shared PIN requirement for Android: restore independent local PIN (4–12 digits), native strong biometrics and PIN fallback. Web and Windows keep their shared PIN. An existing local verifier survives the upgrade; a stored session without a local PIN must sign in again with password + TOTP before setting one. No shared PIN is requested, uploaded, changed or recovered by Android.
- A revoked, expired or otherwise invalid server session returns the user to normal account authentication.

## Security boundaries

- Passwords and TOTP codes are never persisted.
- Access and refresh tokens are never stored in plaintext.
- A non-exportable Android Keystore AES key protects persisted session payloads.
- Ciphertext/IV metadata may live in app-private DataStore; the encryption key remains in Android Keystore.
- Authentication tokens, passwords, TOTP values, PIN values and finance payloads must not be logged.
- Backend authorization always requires a valid owner session, AAL2, active device and server-issued independent native lease. A local biometric result alone is never authorization.
- Bearer requests fail closed; an invalid bearer token must never fall back to browser cookies.

## Session state machine

`NoSession -> AccountAuthentication -> AAL2 -> SessionStored -> Locked -> LocalUnlock -> SessionValidation -> NativeAppProof -> App`

Failure transitions:

- local biometric unavailable/failed -> offer local PIN fallback;
- local PIN invalid -> remain locked;
- encrypted session cannot be decrypted -> clear unusable session material and return to account authentication;
- refresh/access session rejected or revoked -> clear server session material and return to account authentication;
- logout -> clear persisted session material and return to `NoSession`.

## Configuration

The public repository must build without real backend values. Production values will be injected later through build/deployment configuration. Runtime UI may report that the build is not configured, but it must not present project-key input fields to the user.

Expected build-time values:

- MyFinHub API base URL;
- Supabase project URL;
- Supabase publishable key.

No service-role key, card-vault key, GitHub credential or signing password may be packaged into the application.

## Storage design

The final session store should persist only an encrypted envelope (IV + ciphertext + non-secret metadata) in app-private storage. Encryption/decryption is delegated to `SecureValueCipher` / Android Keystore. This avoids making DataStore itself a trust boundary and avoids deprecated `EncryptedSharedPreferences`.

The local PIN verifier uses the existing Android Keystore HMAC key and durable local attempt limiter; no plaintext PIN or server verifier. Reset after an explicit forgotten-PIN action clears the stored account session first and requires fresh account authentication for enrollment. Autofill excludes the PIN/TOTP host hierarchy and restores account-login autofill afterward.

## Independent Android app-lock contract (issue #345)

Owner-approved Android-only direction (2026-12-05). Backend handoff [MyFinHub PR #699](https://github.com/MariosGiannakaras/MyFinHub/pull/699) replaces the dependency on the shared PIN with a distinct native lease and identity proof. The owner chose on 2026-12-06 to test the normal signed Android prerelease using the common production Supabase and Vercel deployment, rather than a separate staging package/USB lane. Do not distribute before compatible deployed backend, matching trust provisioning and all required Android/Web exact-head gates. Actual signed S24 proof remains mandatory for stable acceptance, not a prerequisite to producing the authorized test binary. The previous rc33 common-PIN flow remains only for older installed clients; dormant backend support may remain, but is not a fallback in new Android.

- Account login/MFA and Supabase owner, AAL2, active device and canonical RLS remain mandatory. Local PIN/strong-biometric proof alone never authorizes online reads/writes. Android does not send any PIN, biometric data or assertion of a successful PIN to the backend.
- Only after a local unlock/enrollment and stored-session revalidation, request POST `/api/auth/app-lock-native` with `{"action":"begin"}`; the server creates a short-lived single-use nonce and returns mode enroll/unlock. A separate non-exportable hardware P-256 key is created with the raw nonce when enrolling; subsequent unlock signs with the existing key bound to exact owner/Auth session ID. Sign `myfinhub-android-native-lock/v1\n<mode>\n<nonce>` in UTF-8. Send `complete` with nonce, signature and leaf-first DER base64url chain only during enrollment. The server verifies official trust root, locked verified boot, approved package and signer, no-auth-required hardware signing, certificate revocation and signature; private HMAC binds the authority to the database-created nonce, owner/session, mode and credential. The key authenticates app identity, not a fingerprint or PIN.
- Only a successful completion returns the independent native five-minute lease. Memory-only ticket is bound to the exact bearer/AAL2/owner and process generation. All protected finance, history, device/account metadata and vault requests use `X-MyFinHub-Android-Unlock`; no ordinary shared unlock header, cookie or redirect fallback. HTTP 423 and explicit lock-unavailability invalidate only the matching generation. Old results cannot publish or revoke newer authority. Web PIN change/recovery/disable remains independent.
- Background/loss of online access, lease expiry, logout and failed touch synchronously stop presentation and requests. Actual foreground interaction alone renews the lease. Revoke the exact old token best effort; server expiry/revocation remains authoritative. Ignore stale local biometric callbacks and local PIN checks; a stale server completion is revoked best effort before returning. Recents privacy and foreground screenshots remain unchanged.
- Offline after existing local PIN or strong biometric success may present encrypted owner-scoped cached data and the existing durable offline queue; no protected API access (no fabricated ticket), no vault server reads, no automatic sync until online session and native lease verification. Missing local verifier, invalid/revoked online session, proof rejection and unavailable online authority fail closed; connection loss is not evidence that the Web PIN is disabled.
- A missing/rejected native key or enrollment without trust does not prompt for the common PIN. Retry local proof or sign out and re-authenticate when the key is lost. After successful native proof, retire obsolete shared-biometric aliases and their pointer only; preserve independent local PIN, encrypted session/cache, pending mutations and other data. Android strong biometrics rely only on the device enrollment state, with a direct public Settings action if not enrolled; normal PIN fallback is always available.
- Exact-head Android unit, Compose and screenshot/instrumentation gates and Web CI/CodeQL/isolated PostgreSQL must pass. Test existing verifier migration, fresh local PIN setup, PIN fallback/lockout/reset, native biometrics without server biometric enrollment, account validation, native proof/no key failure, offline cache-only, background/Recents, stale callback/lease, session revocation and no shared header/PIN. Existing local enrollment and locked screenshot cases are retained; retired shared-screen goldens remain historical evidence pending accepted replacement review. Verify approved release signer/roots/bridge provisioning, compatible production API and isolated real-stack regression before the protected candidate. The owner performs actual signed S24 attestation, key lifecycle, local unlock and device behavior with the normal candidate on the common deployment; never infer physical acceptance from CI or mutate financial data as an audit shortcut.

## Historical rc32/rc33 diagnosis (superseded by the owner direction above)

### rc32 biometric readiness and owner-observed password-save prompt (historical) (2026-12-05)

The signed rc32/10031 owner observation showed PIN-only unlock and an unrelated password-save prompt. Android already implements native cryptographic enrollment and unlock, and Web #688 is merged into Web develop at `801f5f0ddb4943c7506e387ac2b70ac94d3892f2` (exact-head Web CI, CodeQL, disposable real-stack and postmerge CI #47411857184 passed). Web main `d71e13dbaf5be2ad72bfef2cc850880f5d7d87f6` does not contain the Android biometric handler. This explains the release mismatch, not a measured physical endpoint or handset capability. The disposable real-stack tests use synthetic evidence, not signed physical Samsung key attestation.

The lock screen now distinguishes missing strong device enrollment, unavailable strong device capability and unavailable server status. Missing enrollment exposes an explicit public strong-biometric Settings action with security-settings fallback; returning refreshes the current lock challenge, or a fresh foreground challenge. The app never changes device enrollment itself. An available device and positive authoritative server status permit PIN-backed enrollment; unlock additionally needs the local key and enrolled server record. Recheck capability/status on failed biometric start. Existing server proof, auth transitions, invalidation, retry limits and lease publication are unchanged. During common/legacy PIN, TOTP and recovery challenges, exclude the auth view from autofill and cancel the provider session at entry/exit; restore the previous view flag and leave normal account login untouched. New pure state-policy and hosted Compose regressions cover these behaviors.

Before production biometric activation: the Web-owned isolated environment must have Google-trusted attestation roots (including the current 2026 root where applicable; see [Android hardware key attestation](https://developer.android.com/privacy-and-security/security-key-attestation)), approved signing certificate/package, migration, protected bridge credentials and revocation verification. Verify actual signed S24 enrollment, one-step unlock, key invalidation and PIN fallback against that isolated stack before separately authorized production activation. No production config/credentials, bypass or actual physical result in this checkpoint.

Hosted rc32 follow-up at Android #628 head `d3758ab91c5a40d0d7de6065aab5ea10d8d6bd66`: the pure native Kotlin checks passed, but API35 shard 0 reported that the inner Compose view still returned autofill importance YES rather than NO_EXCLUDE_DESCENDANTS. Compose owns the inner view's autofill importance ([AndroidX implementation](https://android.googlesource.com/platform/frameworks/support/+/dd97834aa54671ee1f56d65fa46668b4ffeb57e8/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt)). Apply the existing exclusion and entry/exit cancellation to its containing host View instead; restore the original host policy on removal. Update the actual hosted assertion to verify the parent exclusion, while preserving the original-policy restoration assertion. Account login and server/biometric proof rules remain unchanged. The corrected hosted/physical autofill result is not yet measured.
