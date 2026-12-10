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

## Build workflow

The GitHub Actions workflow is manual-only. Do not trigger it or create an APK unless the user explicitly asks.
