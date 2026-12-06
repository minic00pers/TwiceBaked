# Releasing

APKs are published as GitHub Releases, one signed APK per version (the same way
[ff7-recomp-android](https://github.com/bhuiyah/ff7-recomp-android/releases) does it).
There is no Play Store build.

## One-time: a signing key

Android only installs an update over an existing install if both are signed with the same
key, so create one key and keep it (and its password) safe, outside the repo:

```bash
keytool -genkeypair -v -keystore C:/keys/twicebaked-release.jks -alias twicebaked \
  -keyalg RSA -keysize 4096 -validity 36500
```

Then point `local.properties` (git-ignored) at it:

```properties
release.storeFile=C:/keys/twicebaked-release.jks
release.storePassword=...
release.keyAlias=twicebaked
release.keyPassword=...
```

## Each release

1. Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`.
2. Rebuild the companion mod and the APK:
   ```bash
   bash companion-mod/build_zip.sh
   ./gradlew :app:assembleRelease
   ```
3. Tag and upload (the APK is `app/build/outputs/apk/release/app-release.apk`):
   ```bash
   cp app/build/outputs/apk/release/app-release.apk TwiceBaked-0.2.0.apk
   gh release create v0.2.0 TwiceBaked-0.2.0.apk --title "0.2.0: <summary>" --notes "<changes>"
   ```

Debug builds are signed with a different (per-machine) key, so switching between a debug
install and a release install needs an uninstall first, which deletes the app's data
(saves live in app storage).
