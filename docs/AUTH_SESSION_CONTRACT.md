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

The local PIN verifier must likewise be stored as protected local material and must not be recoverable as plaintext. PIN setup/change/reset is an Android-local flow; resetting it may require normal account re-authentication when the protected local unlock state cannot be recovered.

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

### Required server-backed biometric integration (not implemented by the PIN checkpoint)

The currently verified Web `develop` contract at `264a6b98d784f0f5c6d8b6370e60bf990d9b33d1`
provides owner+AAL2/active-device status, configure, verify, recovery, lock and touch, but no
biometric challenge/enrollment/verification. Use a separately isolated Android-originated
backend change rather than cache even an encrypted common PIN, fabricate a ticket, or waive
the RLS gate. The required proof must be bound to the enrolled device, exact owner/session,
a fresh one-use challenge, and current PIN/security generation. Enrollment requires verified
shared PIN and server acceptance of the device's per-use authenticated non-exportable key;
server verification must validate key trust and the challenge signature, not a client boolean.
The database ticket-issuance boundary must independently enforce proof validity/one-use;
a publicly callable RPC accepting a claimed verification result would defeat RLS. PIN change,
recovery, disable, logout/device revocation and key invalidation need fail-closed handling.
The PIN remains the fallback for unavailable/cancelled biometrics. No key, token or PIN is
persisted as a substitute for this contract. Do not release this checkpoint as the completed
unified biometric feature.

### Acceptance gates before shared PIN activation or release

The Android JVM and hosted phone tests exercise the real client against MockWebServer and the
native lock/recovery presentation. These are not a substitute for isolated Web+Supabase
integration. In a disposable owner test environment, verify mandatory owner+AAL2 and active-device
policy; disabled, enabled, correct/wrong/rate-limited PIN; exact bearer header, expired/missing/
forged ticket (423), failed touch, lock, fresh password+TOTP recovery, direct JWT RLS denial
when locked, and relock on background/session change/network loss. Verify Android's cold
offline behavior and existing encrypted offline queue on the physical S24 before release.
Do not test with the owner's actual finance data or enable the production global PIN.
