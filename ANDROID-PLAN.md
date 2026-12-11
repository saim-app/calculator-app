# CalcSafe Vault — Native Android Development Plan

This branch is separate from `main` and `vault-development`. The original Calculator and browser Vault must remain unchanged.

## Current native implementation (code exists; not yet built or device-tested)

- Android app module using Kotlin and AndroidX BiometricPrompt.
- Android Keystore AES-256-GCM media key; strong biometric authentication is required for media encryption/decryption operations.
- Separate non-exportable Android Keystore key encrypts metadata at rest. Metadata-key use is not biometric-gated.
- Photo/video document picker and encrypted copy saved in app-private `noBackupFilesDir/private_media`.
- Encrypted metadata index in SQLite, including an encrypted source MediaStore URI when one can be resolved.
- Decrypt-and-verify preview checks the GCM authentication tag and SHA-256 before exposing a temporary preview.
- Preview files are cleared on activity stop and stale preview files are cleaned on startup.
- Gallery hide/restore prototype uses Android's user-consent Trash request. It is limited to supported MediaStore media URIs. It requires biometric authentication and a fresh encrypted-copy integrity check before the hide request.
- The original is never deleted automatically by the app's own file-store code. The user must approve Android's system dialog.
- The encrypted Vault copy is retained when the original is moved to Android Trash or restored.

## Critical limitations and safety

- This source has NOT been compiled, installed, or tested on a phone. Do not describe it as working or production-secure.
- Android Trash is reversible only while the system retains the item. Android may permanently clear Trash after its retention period. This is not the same as storing the original forever.
- Some file providers do not expose a matching MediaStore URI. Those items can be encrypted into the Vault but cannot use this Gallery hide/restore path.
- The app stores a MediaStore URI in encrypted metadata to request restoration. If Android permanently removes the trashed source, restoration may no longer be possible; the encrypted Vault copy remains.
- The current metadata Keystore key is not biometric-gated. It protects metadata at rest but does not itself require user authentication for decryption.
- PIN, password, pattern, fingerprint fallback, and secure recovery are not yet implemented as a complete key hierarchy. Do not add a PIN by merely saving or copying a raw encryption key.
- Encrypted files and the SQLite index are under no-backup app storage. Backup/export and device-loss recovery are not yet designed. App uninstall, data clearing, or device loss can make the vault data unrecoverable.
- A crash or power failure can leave temporary plaintext preview data until the next app launch cleanup.
- No security audit or independent penetration test has been completed.

## Next engineering steps

1. Review the Gallery hide/restore source-URI handling and Android consent result behavior; test stale/missing URI cases.
2. Improve error handling and transactional consistency between encrypted media files and the SQLite index.
3. Design a safe key hierarchy for PIN/pattern and biometric unlock, including recovery and Keystore invalidation behavior.
4. Design backup/export and recovery before users store valuable private media.
5. Add robust restore behavior that does not assume Android Trash is permanent storage.
6. Build and compile in GitHub Actions only when explicitly requested; inspect build logs and fix errors.
7. Install and test on the user's Android phone with disposable test images/videos before any real private data.
8. Complete security review and production readiness work before Play Store or AdMob.
9. After GitHub work is complete, continue to the PWA Builder step in the same conversation, as requested.


## Key hierarchy design — must be reviewed before implementation

The current direct-media-key approach is a prototype and must not be expanded into a production PIN/Pattern feature as-is. Replacing or invalidating the current biometric key could make already-imported files unreadable.

Proposed target architecture (design only; not implemented yet):

1. Generate one random 256-bit Vault Master Key (VMK) using Android's secure random generator.
2. Encrypt each media file with a per-file AES-256-GCM data key or a VMK-derived per-file key, using a unique random 96-bit IV and authenticated metadata.
3. Store the VMK only as authenticated encrypted wrappers, never as plaintext in preferences, database, logs, or files.
4. PIN and Pattern are separate unlock methods that derive independent wrapping keys using unique salts and a deliberately expensive password KDF. They wrap the same VMK; neither stores the PIN/Pattern itself.
5. Biometric unlock uses a separate Android Keystore AES-GCM key configured for per-operation strong-biometric authorization. It wraps the same VMK; the Cipher is passed through BiometricPrompt.CryptoObject.
6. Add attempt throttling and increasing delays for PIN/Pattern guesses. A local app-only counter is defense-in-depth, not a guarantee against a fully compromised/rooted device.
7. Define recovery before enabling real imports: changing biometrics, resetting the device lock screen, uninstalling the app, losing the device, or losing the PIN/Pattern must have explicit documented consequences. Do not claim account recovery if no recovery key exists.
8. Version every wrapped-key record and provide an explicit migration plan before changing existing encrypted media. Never silently replace/delete the current media key.
9. Keep metadata encryption separate from media-key wrapping; metadata key use is currently not biometric-gated.
10. Do not release or invite real private media until migration, backup/recovery, build, device testing, and independent security review are complete.

### Platform security references

- Android Keystore supports keys that require user authentication for each cryptographic operation through BiometricPrompt/CryptoObject. Biometric-only keys can be invalidated when new biometrics are enrolled; this behavior and recovery must be deliberately handled.
- Reference: https://developer.android.com/privacy-and-security/keystore
- Reference: https://developer.android.com/identity/sign-in/biometric-auth



## Master-key migration prototype status (not integrated)

The following scaffolding has now been added:
- SQLite database version 3 creates a dedicated `vault_key_wrappers` table for one versioned wrapped-master-key envelope.
- `VaultMasterKey.kt` generates a random 256-bit VMK and provides AES-GCM envelope wrap/unwrap helpers.
- `VaultKeyManager.kt` exposes ciphers for wrapping and unwrapping through the existing biometric-gated Keystore key.

This is deliberately NOT connected to import, preview, hide, or restore yet. Existing media still uses the original direct biometric-gated Keystore key. No existing encrypted media has been re-encrypted, and no old key has been replaced or deleted.

Important: this first transitional wrapper uses the same biometric-only Keystore key as the current media encryption. Android documents that such keys can be irreversibly invalidated after biometric enrollment changes unless configured otherwise. Therefore this prototype does not yet solve recovery and must not be presented as PIN/Pattern recovery or cross-device migration. The next work must introduce and test a genuine independent recovery wrapper before switching any media to the VMK.

## Build workflow

The GitHub Actions workflow is manual-only. Do not trigger it or create an APK unless the user explicitly asks.


## Passcode wrapper prototype and tests (not connected to app screens)

- Database schema version 4 supports multiple versioned key-wrapper records: biometric, PIN, pattern, or recovery wrapper types.
- `VaultPasscodeWrapper.kt` contains PBKDF2-HMAC-SHA256 (600,000 iterations) and AES-256-GCM wrapper primitives with a fresh 128-bit salt and 96-bit IV.
- The wrapper stores no PIN or pattern; it accepts a normalized passcode character array and wraps a 256-bit master key.
- Four JUnit tests have been added for successful unwrap, wrong-passcode rejection, ciphertext tampering, and fresh salt/IV generation.
- JUnit dependency is configured.
- These are code and test sources only. The tests have NOT been run. The passcode wrapper is NOT integrated into a UI, retry limiter, recovery flow, or media encryption. A short PIN/pattern remains vulnerable to offline guessing if the wrapper database is extracted; PBKDF2 slows guessing but does not eliminate it.
- The database schema and wrapper source are scaffolding; no master key is yet stored or used for existing media. Existing media encryption remains on the original Keystore key.

## Required order agreed with the user

1. Finish and review GitHub source changes on `android-native`.
2. Only after the GitHub code work is complete, run code/build tests and resolve every build/test issue.
3. Then install the test APK on the user's Redmi 13 and perform guided testing using disposable photos/videos only. Never use valuable/private originals during initial tests.
4. Only after GitHub code and phone testing are complete, guide the user through PWA Builder. The user will operate PWA Builder on their own laptop, one step at a time with guidance.
5. Google Play and AdMob remain later stages; do not start them during GitHub completion.

Testing checklist (must be executed later, not merely documented):
- Clean build and unit tests on GitHub Actions.
- Fresh install, biometric unavailable, enrolled biometric, cancellation, wrong biometric.
- Import valid image/video; app killed during import; low storage; duplicate selection.
- Reopen app; metadata decrypt; GCM tamper; SHA mismatch; missing encrypted file.
- Hide consent approve/cancel; unsupported document provider; URI missing/stale; Android Trash expiration.
- Restore consent approve/cancel; restore after Trash expiration; duplicate media behavior.
- App background/foreground and crash cleanup of plaintext previews.
- Database upgrades from each supported prior schema version without data loss.
- PIN/pattern/recovery wrappers, retry throttling, biometric enrollment changes, Keystore invalidation and recovery, after those features are actually implemented.
- No real private media until all tests and security review pass.


## Offline recovery wrapper prototype (not integrated)

- `VaultRecoveryWrapper.kt` creates a random 256-bit recovery secret and encodes it as a human-readable code with a checksum.
- The recovery secret encrypts the 256-bit VMK using AES-256-GCM with a fresh 96-bit IV and versioned AAD.
- The recovery code is not a user-chosen word or short PIN. It has high random entropy and must be shown once for the user to write down/store offline.
- Anyone who obtains the recovery code and the matching encrypted wrapper can recover the VMK. Never log it, email it, or silently back it up.
- Unit tests cover recovery, invalid-code rejection, and uniqueness.
- This remains a primitive only. There is no screen to display/confirm the code, no database integration for recovery wrapper yet, no key rotation, and no full restore workflow. Do not use it with real data until implemented and tested.
- A lost recovery code cannot be reconstructed. If all other wrappers are lost or invalidated, encrypted media may become permanently inaccessible. This risk must be explained before setup.


## Unlock throttling prototype (not connected to PIN/Pattern screens)

- Database schema version 5 adds persistent per-method failure count and lockout-until timestamp.
- `VaultUnlockThrottle.kt` applies escalating local delays: after 5 failures 30 seconds; after 8 failures 2 minutes; after 11 failures 10 minutes; after 14 failures 30 minutes.
- Three unit tests cover the delay thresholds and cap.
- This is defense-in-depth only. SQLite state can be altered on a compromised/rooted device; it is not tamper-proof and cannot guarantee brute-force prevention.
- The throttle is not yet called by a PIN or Pattern UI because those screens and unlock flows are not implemented.

## Multi-wrapper setup coordinator prototype (not connected to UI or media encryption)

- `VaultKeySetup.kt` creates a random VMK and builds biometric, PIN, pattern, and recovery wrappers for that same key.
- It writes all four wrappers in one database transaction and refuses setup if wrapper records already exist.
- It clears the in-memory VMK and supplied passcode arrays after setup.
- The returned recovery code must be shown to the user and verified offline before any setup can be considered complete. There is currently no safe recovery-code confirmation screen; therefore this coordinator must not yet be called by the app.
- This setup still uses the existing biometric-gated media Keystore key as the biometric wrapper. It does not solve biometric-enrollment invalidation or replace the direct media encryption key.
- None of the new wrappers are used to encrypt/decrypt media yet. Existing Vault media continues to use the original per-operation biometric Keystore key.


## Master-key unlock coordinator prototype (not connected to UI/media)

- `VaultKeyUnlocker.kt` now has methods to open the same VMK using the PIN wrapper, pattern wrapper, offline recovery wrapper, or a Cipher supplied after successful biometric authentication.
- PIN and pattern unlock paths check the persisted local throttle before attempting PBKDF2 unwrap, record failures, and clear the supplied passcode character arrays.
- Successful PIN/pattern unlock resets that method's failure count.
- Recovery-code and biometric unlock paths are not rate-limited by this PIN/pattern throttle; recovery attempts need a separate careful policy that does not permanently lock out the only recovery route.
- This coordinator is not called from MainActivity. It does not yet unlock the media store, and existing media still uses the original direct biometric Keystore key.
- Do not treat the VMK wrappers as active account authentication until a UI, recovery confirmation, key invalidation handling, and integration tests exist.

## Review note: database upgrade path

- The version-3 legacy key-wrapper table schema is explicitly recreated for older database versions before the version-3-to-4 table migration runs. This fixes the upgrade path for databases upgrading from earlier schema versions.
- Schema upgrades still need instrumentation tests using real old database fixtures; no migration test has been run yet.


## Dedicated biometric wrapper and VMK media-cipher preparation (not yet active)

- Added `VaultBiometricKeyManager.kt` with a dedicated Android Keystore AES-256-GCM key alias for wrapping the VMK. It is separate from the legacy media encryption key.
- Biometric unwrap now refuses to silently generate a replacement Keystore key if the original alias is missing. The user must use offline recovery; a recovery/re-enrollment screen is not implemented.
- `VaultKeyUnlocker.createBiometricUnwrapCipher()` prepares the decrypt Cipher from the stored VMK envelope IV for use with BiometricPrompt CryptoObject.
- Added `VaultMediaCipherFactory.kt` to define a versioned AES-256-GCM media format using the VMK, a fresh 96-bit IV, and version-bound AAD.
- Added four JVM unit-test cases for VMK media round-trip, ciphertext tampering, wrong-key rejection, and unique IVs.
- CRITICAL: `VaultMediaCipherFactory` is not connected to `PrivateMediaStore`. Existing encrypted media still uses the legacy biometric Keystore key. No data has been migrated or re-encrypted.
- The biometric manager, unlock coordinator, and media cipher factory have not been compiled or run. Their APIs and Android device behavior still require build and instrumented testing.
- Before migrating media, implement a dual-format reader, transactional migration journal, crash recovery, backup/export guidance, and tests proving that recovery works before any legacy key or file is retired.

## Source audit — 2026-12-11

A read-only review of the current Android branch confirmed these integration boundaries:

- The app module targets SDK 36, requires SDK 30+, and targets Java 17. The manual GitHub Actions workflow provisions Java 17 and Gradle 8.13. No build was triggered during this audit.
- `VaultKeySetup`, `VaultKeyUnlocker`, `VaultBiometricKeyManager`, and `VaultMediaCipherFactory` are present as preparation code, but `MainActivity` still imports and previews media through the legacy `VaultKeyManager` cipher.
- `PrivateMediaStore` still writes the legacy media format. It does not record a media-format version or use the VMK cipher factory.
- The SQLite index is currently schema version 5. It stores encrypted metadata and wrapper/attempt records, but has no migration journal for crash-safe conversion of media files.
- Existing JVM tests cover wrapper/cipher primitives and throttle thresholds, but have not been run. Database upgrade tests and Android/Keystore instrumentation tests are still missing.
- The current preview path authenticates/decrypts and checks SHA-256 before showing a file. Startup cleanup removes stale preview files, but crash/power-loss cleanup still needs device testing.
- No source files or app behavior were changed by this audit.

### Next safe implementation sequence

1. Add a versioned SQLite migration journal and tests without changing the active media format.
2. Add a dual-format media reader that can still read every legacy file.
3. Implement copy → authenticated verification → database switch → old-file cleanup as recoverable journal stages.
4. Add crash/restart and old-database fixture tests before enabling any migration.
5. Only then connect VMK encryption to new imports and the UI.
