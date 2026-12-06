# TwiceBaked: notes for Claude

TwiceBaked runs the user's own Steam copy of Brotato (a Godot 3 game) on Android, on a
patched Godot 3.x runtime. See `README.md` for what it does and `docs/ARCHITECTURE.md`
for how. The repo is public: github.com/minic00pers/TwiceBaked.

## Hard rules

- **Never commit game files or decompiled game code.** No `.pck`, no game assets, no
  GDScript copied out of the game. Notes about the game record facts only (names,
  versions), as in `tools/INSPECT_PCK.md`. Screenshots in `docs/screenshots/` are fine.
- **Never log, print or screenshot the Steam QR sign-in link** (or any Steam token).
- **Commits use the GitHub noreply identity** `minic00pers
  <23217556+minic00pers@users.noreply.github.com>`, never a personal email.
- **Achievements stay on the device.** No Steam achievement sync and no Steam Cloud
  sync, by the owner's choice. `AchievementStore` stays: Brotato uses achievements as
  challenge completions.
- **Commit and push only when the owner says so.** Show the change working first.
- Never commit `local.properties` or the release keystore.

## Layout

| Path | What |
|---|---|
| `app/` | Launcher + game host, Kotlin/Compose, package `com.twicebaked.launcher` |
| `app/.../steam/` | QR sign-in, ownership, depot download, branches, Workshop (JavaSteam) |
| `app/.../game/` | `GameActivity` (Godot host), `SecondScreenPresentation` (bottom-screen panel) |
| `godot-plugin/` | Android plugin: `TwiceBakedCompanion` bridge and the `Steam` stub singleton |
| `companion-mod/` | GDScript mod (`TwiceBaked-Companion`) that pushes JSON snapshots to the panel |
| `engine/` | Builds `godot-lib.release.aar`; our engine changes are `engine/patches/*.patch` |
| `tools/icon/` | App icon scripts (public-domain photo by ZooFari) |

## Building

```bash
bash engine/build_godot_lib.sh        # once, or after changing engine/patches
bash companion-mod/build_zip.sh       # after ANY change under companion-mod/
./gradlew :app:assembleDebug
```

- `build_zip.sh` writes `app/src/main/assets/TwiceBaked-Companion.zip`, which is
  committed. If it's stale or missing, the APK ships without the companion mod and the
  second-screen panel stays blank. Re-run it whenever the mod changes.
- Engine rebuild by hand: in `engine/godot`, `python -m SCons -j16 platform=android
  target=release android_arch=arm64v8 tools=no`; then in
  `engine/godot/platform/android/java`, `./gradlew :lib:assembleTemplateRelease` (scons
  must be on PATH for this step); copy the AAR to `engine/out/`.
- When editing the patched engine sources in `engine/godot`, update the matching file in
  `engine/patches/` too: `engine/godot` is git-ignored and re-created from the patches.

## Releasing

Follow `docs/RELEASING.md`. Each release needs a higher `versionCode` (and a new
`versionName`) in `app/build.gradle.kts`, or Android and Obtainium won't treat it as an
update. Release builds are signed with the owner's key via `release.*` entries in
`local.properties`; debug and release builds can't be installed over each other.

## Testing

The test device is an AYN Thor (Android 13): a 1920x1080 top screen and a 1240x1080
bottom screen. Verify UI and panel changes on the device with ADB screenshots of both
displays. Gamepad focus must stay on the top screen when the bottom panel is touched.
Machine-specific setup (ADB path, display IDs) is in `CLAUDE.local.md`.
