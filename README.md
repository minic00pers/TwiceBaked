# ReTato

Play your Steam copy of **Brotato** natively on Android handhelds and phones — with
Steam Workshop mods and a live second-screen panel on dual-screen devices like the
AYN Thor.

> ReTato contains **no game files**. You need to own Brotato on Steam. ReTato signs in
> to your Steam account with a QR code (scan it in the Steam mobile app — your password
> is never entered), downloads only the files your account owns, and runs them.

Inspired by [ff7-recomp-android](https://github.com/bhuiyah/ff7-recomp-android).
Unlike FF7, Brotato is a Godot game, so there's no machine code to recompile: ReTato
runs the game's own `Brotato.pck` on a Godot 3 runtime built for Android ARM64.

## Features (planned)

- **Steam sign-in by QR code**, game download with resume and repair, and a choice of
  Steam branch (public, beta, ...) with the installed branch and build shown
- **Native Godot 3 runtime** matching the game's engine version
- **Second screen** (AYN Thor and other dual-screen devices): HP bar, wave timer,
  weapon icons, and the full Primary / Secondary stats — always visible
- **Mod browser**: search and sort Brotato's Steam Workshop, install, update,
  enable/disable and order mods; loaded by the game's own Godot Mod Loader
- Controller and touch support

## Status

Early scaffold — **not built or tested yet.** Start with
[`tools/INSPECT_PCK.md`](tools/INSPECT_PCK.md) (Phase 0), then see
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for the design and phases.

## Layout

| Path | What |
|---|---|
| `app/` | Launcher + game host (Kotlin, Jetpack Compose) |
| `app/.../steam/` | QR sign-in, ownership check, depot download, Workshop (JavaSteam) |
| `app/.../game/` | `GameActivity` (Godot host), `SecondScreenPresentation` (bottom screen) |
| `godot-plugin/` | Godot Android plugin: `ReTatoCompanion` bridge, `Steam` stub |
| `companion-mod/` | GDScript mod that feeds the second screen (zipped into the APK) |
| `engine/` | Builds `godot-lib.release.aar` from the matching Godot 3.x commit |
| `tools/` | PC-side inspection guide |

## Building

Requirements: JDK 17, Android SDK (platform 36, build-tools 36.1.0, NDK 29.0.14206865), Python 3 + SCons.

```bash
GODOT_REF=<commit from Phase 0> bash engine/build_godot_lib.sh   # once
bash companion-mod/build_zip.sh
./gradlew :app:assembleDebug
```

## Legal

Brotato is © Blobfish. ReTato is an unofficial fan project, not affiliated with
Blobfish or Valve. An [official mobile version of Brotato](https://play.google.com/store/search?q=brotato&c=apps)
exists; ReTato is for players who own the Steam version and want its Workshop mods and
handheld features.
