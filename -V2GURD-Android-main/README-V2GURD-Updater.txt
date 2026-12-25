V2GURD IN-APP UPDATER PATCH

This patch adds:
- Checks the latest stable GitHub Release on app launch (at most once every 6 hours).
- Shows an in-app update prompt when a newer release exists.
- Downloads the APK inside the app and opens Android's package installer.
- Uses Android FileProvider to share the downloaded APK safely.
- Keeps the existing MainActivity, Xray VPN service, subscription screen and user data.

IMPORTANT FIRST-TIME SETUP
1. Upload this ZIP to the repository root and let the existing ZIP extractor apply the files.
2. Add the separate workflow file V2GURD-release.yml at this exact repository path:
   .github/workflows/release.yml
   The existing extractor intentionally restores/preserves .github/workflows, so the workflow file inside a ZIP would not be applied.
3. Add four GitHub Actions repository secrets from the separate signing-secrets text file:
   V2GURD_KEYSTORE_BASE64
   V2GURD_KEYSTORE_PASSWORD
   V2GURD_KEY_ALIAS
   V2GURD_KEY_PASSWORD
4. Never commit or upload the signing-secrets text file or the .jks file into the repository.
5. Run the workflow "Publish V2GURD In-App Update" manually. Current release values for this ZIP: version_name=1.2.2 and version_code=5.
6. Because the currently installed app was built with a temporary debug signing key, it may not accept the first stable-key release as an update. For the one-time migration only, uninstall the old app and install the first signed release APK. Later updates use the same permanent key and do not require uninstalling.

Every future release:
- Increase version_name (for example 1.2.2).
- Increase version_code by at least 1 (for example 5).
- Run the release workflow. The app detects the new GitHub Release and offers the update.

The Android installer still requires the user's confirmation. This patch does not silently install APKs.
