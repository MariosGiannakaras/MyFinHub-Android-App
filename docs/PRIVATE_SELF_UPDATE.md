# MyFinHub Android — private self-update contract

## Purpose

MyFinHub is privately distributed to the owner's supported Samsung Galaxy S24 Ultra and does not depend on Google Play for updates. The in-app updater is therefore an authenticated private distribution channel, not a public APK feed.

The updater is auxiliary to authentication and finance synchronization. A failed update check, download or installation must never log the user out, clear the encrypted server session, reset the local PIN, or alter the shared owner+AAL2 server-side card vault.

## Trust and distribution boundary

Signed Android APK/AAB distribution is restricted to the explicitly owner-authorized protected production publisher. The current approved process creates an immutable public GitHub prerelease containing only the approved signed binaries, checksums and safe metadata, alongside an authenticated private Supabase update channel. Signing keys, credentials, finance/customer data and personal secrets must never be attached to public releases or ordinary workflow artifacts.

The production update channel uses:

1. the normal MyFinHub owner session at AAL2;
2. `GET /api/android-update` on the MyFinHub backend for release metadata;
3. the private Supabase Storage bucket `android-releases` for the APK;
4. owner+AAL2 RLS for metadata and object download;
5. the public Supabase publishable key plus the current owner bearer token from the existing authenticated session.

The Android client contains no service-role key, storage admin credential, signing key, keystore password, or other release secret. The private object URL is not sufficient by itself to download an APK: Storage still requires the authenticated owner bearer token. Access therefore expires/revokes with the normal server session rather than introducing a second long-lived download credential.

## Release metadata contract

A published release exposes only the data required to verify and install it:

- `versionCode` — positive Android version code;
- `versionName` — human-readable version;
- `downloadUrl` — HTTPS private Storage object URL under the configured `android-releases` bucket;
- `sha256` — 64-character SHA-256 digest of the exact APK bytes;
- `sizeBytes` — exact APK size, bounded to 300 MiB;
- `mandatory` — product policy flag for the UI;
- `notes` — release notes;
- `publishedAt` — ISO-8601 publication timestamp.

The server validates stored metadata before returning it. The Android client validates it again and fails closed on malformed data.

## Android download verification

Before any install session is created, MyFinHub requires all of the following:

1. the current app session is present and AAL2;
2. the metadata endpoint and APK URL use the configured production endpoints;
3. the APK URL is HTTPS and belongs to the configured Supabase host/private bucket path;
4. the announced size is within the supported bound;
5. the download is streamed to app-private cache storage and never buffered as one unbounded payload;
6. the actual byte count exactly matches `sizeBytes`;
7. the calculated SHA-256 exactly matches `sha256`;
8. the archive package name equals the installed MyFinHub package;
9. the archive version code equals the release metadata and is strictly newer than the installed version;
10. the archive signer certificate digest set equals the signer of the currently installed MyFinHub app.

A failed size, digest, package, version or signer check deletes the candidate file and does not start PackageInstaller.

## Installation boundary

MyFinHub uses Android `PackageInstaller` with a full-install session. It does not attempt to bypass platform security.

For privately distributed builds Android may require the user to allow "Install unknown apps" for MyFinHub. Settings opens the OS screen scoped to the MyFinHub package. After returning, the owner must unlock MyFinHub again if its normal background lock engaged. Fresh authenticated metadata and full cached APK verification restore the ready-to-install state without requiring an unnecessary download. Returning from Settings does not start installation; the owner explicitly taps Install and confirms the Android prompt.

Direct MyFinHub builds retain only `REQUEST_INSTALL_PACKAGES` so users can initiate updates of this same signed package. `UPDATE_PACKAGES_WITHOUT_USER_ACTION` is deliberately omitted. On Android 12+ the installer explicitly sets `USER_ACTION_REQUIRED`, and the resulting `STATUS_PENDING_USER_ACTION` is handled by launching the system-provided confirmation intent. Earlier Android versions retain their ordinary confirmation path. A denial, Play Protect block or installer failure must not be bypassed; the already-installed app remains intact. Never disable Play Protect, suppress platform prompts or auto-install in the background.

A downloaded APK can change while the user is on Android's install-permission screen. Before starting any PackageInstaller session, the client re-reads and rechecks cached file size, SHA-256, package name, version and installed signer; a changed or invalid file is rejected and discarded. The verification and session installation operate off the UI thread, preserving the responsiveness of the Settings screen. The app never bypasses OS approval or Play Protect.

Installer results are recorded with their versionCode, independently of volatile login/UI state. A platform block stays non-retryable for that version across lock/restart; a later cancellation or stale callback cannot erase that block. An ordinary installer failure can be retried explicitly after fresh verification (or a new download if the cache was evicted). A missing or unlaunchable system confirmation becomes a recoverable failure, not a stuck pending state. Session revocation discards stale download progress and prevents an uncommitted install from continuing. Partial downloads are operation-local and removed on failure or cancellation; older cached APKs are removed only after the current release has been verified.

Google Play Protect classification is separate from MyFinHub's SHA-256/signature checks. A failed or contested classification requires developer review through Google's official Play Protect appeal process; removing a permission does not guarantee reclassification.

## Session continuity

Updating the package must preserve normal application data. The updater has no logout or credential-clearing API.

After Android replaces the APK and the app process restarts:

- the encrypted stored server session remains subject to the existing session validation/refresh contract;
- the existing local PIN enrollment remains available;
- biometric/PIN local unlock proceeds normally;
- PAN/expiry/CVV remain under the shared owner+AAL2 encrypted server card vault contract, with legacy device-local stores used only for migration when applicable;
- email/password/TOTP are requested only when the existing server session is actually expired, revoked, invalid, or otherwise requires re-authentication.

The physical Phase 6 upgrade smoke is authoritative for this continuity guarantee because hosted CI cannot reproduce the owner's production signing identity and real installed-app upgrade state.

## Publishing boundary — current protected channel

Production signing is already enrolled and must not be re-created or rotated. The only authorized publication mechanism is `.github/workflows/production-private-release.yml` using an exact-head validated open Android-owned release-source PR targeting `develop`, the guarded production request, and the protected existing signing/publisher credentials. Its versionCode must monotonically increase.

The trusted publisher first inspects the **built direct APK** with Android `aapt dump permissions` and refuses to continue if `UPDATE_PACKAGES_WITHOUT_USER_ACTION` is present or the expected user-initiated `REQUEST_INSTALL_PACKAGES` is absent. This tests the packaged manifest, including manifest merging. It then signs and verifies the direct APK with the enrolled production signer, checks package/version identity, uploads bytes to the authenticated private Supabase bucket, re-reads the exact content and publishes matching metadata last. It then creates a new immutable GitHub prerelease with the same signed APK, the signed Play-compatible AAB, checksums and safe metadata. A public source repository is never a location for private signing material, access tokens or personal data.

Latest published candidate: `1.0.0-rc17` / `10016` (2026-11-14) with the enrolled production signer, released from verified PR #460. The owner reported a Google Play Protect **Harmful app blocked** prompt during installation over rc16. Root cause is not proven; the rc17 manifest was unchanged from rc16 and APK-signature verification passed. Do not bypass the warning. The rc17 has not been owner-accepted on the physical Galaxy S24 Ultra. After new validated safety changes and Play Protect review, test an in-place update without uninstalling or clearing encrypted local data. See `docs/PRODUCTION_SIGNING_RELEASE.md`.
