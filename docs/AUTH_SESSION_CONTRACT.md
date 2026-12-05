# Android auth and app-unlock contract

This document defines the Android-only authentication, secure-session and local app-unlock boundary for MyFinHub.

## User experience

- The Android user never enters Supabase, Vercel, API or project keys in the app.
- Project configuration is supplied at build/deployment time.
- The user performs normal account authentication when no valid server session exists.
- After a valid account session is established, session material is persisted encrypted at rest.
- Owner direction 2026-12-02: one canonical four-digit MyFinHub PIN, created in Android if absent; normal unlock uses that PIN or a server-verified biometric proof enrolled for the same protection.
- Do not ask for a different local PIN before the shared PIN. Legacy local verification may prove authorization once for first-time shared setup; it never becomes a server credential. A stored session without a legacy verifier or fresh account authentication must sign in again before setup.
- Biometric integration is a separate, required backend/client checkpoint; until it is safely implemented and validated, the unified PIN source checkpoint is not a distributable product acceptance.
- A revoked, expired or otherwise invalid server session returns the user to normal account authentication.

## Security boundaries

- Passwords and TOTP codes are never persisted.
- Access and refresh tokens are never stored in plaintext.
- A non-exportable Android Keystore AES key protects persisted session payloads.
- Ciphertext/IV metadata may live in app-private DataStore; the encryption key remains in Android Keystore.
- Authentication tokens, passwords, TOTP values, PIN values and finance payloads must not be logged.
- Backend authorization always requires a valid owner session, AAL2, active device and server-issued shared unlock ticket. A local biometric result alone is never authorization.
- Bearer requests fail closed; an invalid bearer token must never fall back to browser cookies.

## Session state machine

`NoSession -> AccountAuthentication -> AAL2 -> SessionStored -> Locked -> LocalUnlock -> SessionValidation -> App`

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

The legacy local PIN verifier remains protected for one-time shared PIN migration only. It must not be recoverable as plaintext. All new setup and recovery use the canonical server PIN contract below.

## Shared server app-lock compatibility (issue #345)

The 2026-12-02 owner decision supersedes the earlier optional two-gate Android flow.
Before prompting for local authentication or rendering finance, the auth shell validates the
stored owner session and reads authoritative `GET /api/auth/app-lock` status. Enabled status
routes directly to the shared PIN. Disabled status requires first-time shared PIN setup via
the existing owner+AAL2/active-device `configure` action, after fresh account authentication
or one-time legacy local proof. Setup never overwrites an existing PIN, and never grants finance
access: a successful setup can immediately verify the just-entered PIN in memory to obtain
the existing server-issued lease. A concurrent setup, rejected or unknown result does not unlock.
Recovery is a separate explicit password + fresh TOTP operation; its success never unlocks
finance, and the new PIN must be verified.

- All protected native finance, history, account/device metadata and card-vault requests share
  one process-memory authorization boundary. The unlock header is bound to the exact authenticated
  owner/bearer/AAL2 and publication generation; no cookie fallback or redirects. The same grant
  is required across the history precondition and finance PUT. HTTP 423 and explicit server
  app-lock-unavailability responses revoke current access without clearing encrypted auth
  credentials or automatically reissuing a financial write. Old responses cannot reopen finance
  or revoke a newer grant.
- Foreground user interaction may renew a live lease with the server `touch` action. The app
  independently enforces a conservative monotonic idle deadline; no background heartbeat.
  Background, session replacement, failed touch, logout, or loss of network with a live ticket
  removes local presentation/network authority. Background/logout attempt best-effort server
  lock; server expiry and existing device/session checks remain authoritative.
- Offline policy for mandatory shared protection: unknown, disabled or enabled-but-unverified
  state cannot establish finance authority without the server. Preserve encrypted cache and
  pending queue; never expose or synchronize them using a fabricated offline grant. Reconnect
  revalidates the session and prompts for the shared unlock. Any future offline biometric policy
  needs a separately reviewed server/device revocation contract.
- PIN, recovery credentials and bearer tickets never enter persistence, telemetry, diagnostics,
  or navigation arguments. UI uses transient, masked inputs. No live PIN activation, backend
  migration or production financial test is authorized by this implementation.

### Server-backed biometric integration (source candidate, not released)

Android-originated Web draft [PR #688](https://github.com/MariosGiannakaras/MyFinHub/pull/688)
head `49662a24a6e0eecc1781032353ea291dfb5c5efd` adds the isolated
`/api/auth/app-lock-biometric` contract. Android only offers server-backed biometrics
when the server advertises availability and API 30+ strong biometric hardware is available.
When the common PIN is unset, setup permits opting into biometrics using the same just-entered
PIN; with an existing PIN, an explicit enrollment action verifies that PIN once. A successful
PIN verification issues the normal server lease and a two-minute, session-bound enrollment nonce.
The Keystore generates a non-exportable, hardware-enforced P-256 key for each enrollment,
authorized only by a strong biometric per operation and invalidated by biometric enrollment changes.
The platform prompt returns the exact initialized signing CryptoObject; the app signs the
server nonce and mode, sending the public certificate chain only at enrollment. The server
validates attestation, package/signing identity, revocation and signature; the DB consumes a
one-use challenge and enforces a server-only HMAC tied to the owner/session/current PIN generation.
Enrollment adds no new lease. Cancellation/failure can use the already verified live PIN lease;
a failed or cancelled biometric-only unlock never mints authority. Subsequent enrolled unlocks
start the biometric prompt automatically once per visible challenge and keep the same PIN fallback.
The local alias pointer is non-secret, stored only after server acceptance; no PIN, private key
bytes or unlock tokens are persisted. Loss of key, session change or PIN-generation change requires
PIN re-enrollment. Local legacy proof is migration-only, never shared-finance authorization.
Background/logout invalidates the prompt generation and rejects stale responses; any returned
stale ticket is revoked best effort under the mutation mutex. No offline unlock. Independently
review the proposed backend, run real-stack gates and validate signed physical S24 key
attestation, enrollment, unlock, invalidation, cancellation and session revocation before release.
The Web workstream owns backend integration and production provisioning; neither occurred here.

### Acceptance gates before shared PIN activation or release

The Android JVM and hosted phone tests exercise the real client against MockWebServer and the
native lock/recovery presentation. These are not a substitute for isolated Web+Supabase
integration. In a disposable owner test environment, verify mandatory owner+AAL2 and active-device
policy; disabled, enabled, correct/wrong/rate-limited PIN; exact bearer header, expired/missing/
forged ticket (423), failed touch, lock, fresh password+TOTP recovery, direct JWT RLS denial
when locked, and relock on background/session change/network loss. Verify Android's cold
offline behavior and existing encrypted offline queue on the physical S24 before release.
Do not test with the owner's actual finance data or enable the production global PIN.

### rc32 biometric readiness and owner-observed password-save prompt (2026-12-05)

The signed rc32/10031 owner observation showed PIN-only unlock and an unrelated password-save prompt. Android already implements native cryptographic enrollment and unlock, and Web #688 is merged into Web develop at `801f5f0ddb4943c7506e387ac2b70ac94d3892f2` (exact-head Web CI, CodeQL, disposable real-stack and postmerge CI #47411857184 passed). Web main `d71e13dbaf5be2ad72bfef2cc850880f5d7d87f6` does not contain the Android biometric handler. This explains the release mismatch, not a measured physical endpoint or handset capability. The disposable real-stack tests use synthetic evidence, not signed physical Samsung key attestation.

The lock screen now distinguishes missing strong device enrollment, unavailable strong device capability and unavailable server status. Missing enrollment exposes an explicit public strong-biometric Settings action with security-settings fallback; returning refreshes the current lock challenge, or a fresh foreground challenge. The app never changes device enrollment itself. An available device and positive authoritative server status permit PIN-backed enrollment; unlock additionally needs the local key and enrolled server record. Recheck capability/status on failed biometric start. Existing server proof, auth transitions, invalidation, retry limits and lease publication are unchanged. During common/legacy PIN, TOTP and recovery challenges, exclude the auth view from autofill and cancel the provider session at entry/exit; restore the previous view flag and leave normal account login untouched. New pure state-policy and hosted Compose regressions cover these behaviors.

Before production biometric activation: the Web-owned isolated environment must have Google-trusted attestation roots (including the current 2026 root where applicable; see [Android hardware key attestation](https://developer.android.com/privacy-and-security/security-key-attestation)), approved signing certificate/package, migration, protected bridge credentials and revocation verification. Verify actual signed S24 enrollment, one-step unlock, key invalidation and PIN fallback against that isolated stack before separately authorized production activation. No production config/credentials, bypass or actual physical result in this checkpoint.

Hosted rc32 follow-up at Android #628 head `d3758ab91c5a40d0d7de6065aab5ea10d8d6bd66`: the pure native Kotlin checks passed, but API35 shard 0 reported that the inner Compose view still returned autofill importance YES rather than NO_EXCLUDE_DESCENDANTS. Compose owns the inner view's autofill importance ([AndroidX implementation](https://android.googlesource.com/platform/frameworks/support/+/dd97834aa54671ee1f56d65fa46668b4ffeb57e8/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt)). Apply the existing exclusion and entry/exit cancellation to its containing host View instead; restore the original host policy on removal. Update the actual hosted assertion to verify the parent exclusion, while preserving the original-policy restoration assertion. Account login and server/biometric proof rules remain unchanged. The corrected hosted/physical autofill result is not yet measured.
