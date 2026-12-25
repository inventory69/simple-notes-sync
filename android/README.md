# Android app

The app lives in `app/`, written in Kotlin with Jetpack Compose. How to build it, what a pull request needs and where to find what in the code is in [CONTRIBUTING.md](../CONTRIBUTING.md).

## Signed release builds

You only need this for an APK that updates an installed release. For everything else a debug build is enough, it installs next to the release version.

1. Put the keystore at `app/simple-notes-release.jks`.
2. Copy `key.properties.example` to `key.properties` and fill in the passwords and the key alias. Both files are in `.gitignore`, never commit them.
3. Build:
   ```bash
   ./gradlew assembleStandardRelease
   ```
   The APK is `app/build/outputs/apk/standard/release/app-standard-release.apk`.
4. Check the signature. The SHA-256 digest must match the one in the [README](../README.md):
   ```bash
   apksigner verify --print-certs app/build/outputs/apk/standard/release/app-standard-release.apk
   ```
   `apksigner` is in the `build-tools` folder of the Android SDK. `keytool` cannot read this signature.

Without `key.properties`, a release build is signed with the debug key and Android refuses to install it over a release.

## Scripts

The scripts in `scripts/` need the fish shell.

| Script | What |
|---|---|
| `build-release-local.fish` | Checks that keystore and `key.properties` exist, then builds the flavor you pick |
| `verify-secrets.fish` | Checks the signing secrets on GitHub and the local files |
| `create-keystore.fish` | Creates a new keystore and sets the secrets on GitHub. Only for a fork: an app signed with a new key cannot update existing installations |
