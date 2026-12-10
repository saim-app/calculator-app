# CalcSafe Vault — Native Android Foundation

This branch is separate from `main` and `vault-development`. The existing calculator and browser Vault remain unchanged.

## Current scope

- Native Android application shell.
- Android Keystore AES-256-GCM key, marked non-exportable.
- Strong-biometric authorization through AndroidX BiometricPrompt and a CryptoObject.
- GitHub Actions workflow to build a debug APK.

## Important limits

- The biometric test currently encrypts only a short test string.
- The native key is not yet connected to gallery media.
- PIN-based recovery/key wrapping is not implemented in this Android module.
- No media import, encrypted file storage, restore flow, or security audit is included yet.
- Do not store real private or valuable files in this prototype.

## Next engineering steps

1. Verify the Android project builds in GitHub Actions.
2. Add an Android-native encrypted media store using per-file AES-GCM IVs and authenticated metadata.
3. Design PIN recovery and biometric key-unlock flows without storing raw keys or PINs.
4. Integrate the native store with the Vault UI only after backup/recovery and failure cases are tested.
5. Perform a security review before production use.
