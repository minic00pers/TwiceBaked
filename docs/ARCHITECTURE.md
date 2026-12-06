# TwiceBaked — architecture (Brotato on Android)

## The key difference from FF7Recomp

FF7Recomp has to *statically recompile* an x86 Windows `.exe` into ARM64 code,
because FF7's game logic is native machine code.

Brotato is a **Godot 3** game. Its game logic is GDScript bytecode and its assets
live in `Brotato.pck`. The `Brotato.exe` next to it is just the Godot engine
(a custom 3.x build with GodotSteam). So there is nothing to recompile from the
user's files. Instead we:

1. Build the **Godot 3.x Android runtime** ourselves, from the same engine commit
   Brotato ships with (plus any custom modules it needs), as `godot-lib.aar`.
2. Download the user's `Brotato.pck` from Steam.
3. Start the engine with `--main-pack <path to Brotato.pck>`.

The "build" step on the device is therefore just: download → verify → (optionally)
patch the PCK → launch. No on-device clang needed.

```
┌──────────────────────── Android app (Kotlin) ────────────────────────┐
│  Launcher UI (Compose)                                                │
│   ├─ Steam sign-in (QR)        ── steam/SteamSession.kt (JavaSteam)   │
│   ├─ Game files download       ── steam/GameDownloader.kt             │
│   ├─ Mod browser (Workshop)    ── steam/WorkshopClient.kt             │
│   └─ Play ──► GameActivity                                            │
│                                                                       │
│  GameActivity (top screen)                                            │
│   └─ Godot 3.x runtime (godot-lib.aar, built in engine/)              │
│        ├─ Brotato.pck  (user's Steam copy, --main-pack)               │
│        ├─ Godot Mod Loader (already inside Brotato) loads mods/*.zip  │
│        │    └─ companion-mod (ours) ──► push_state(json)              │
│        └─ Android plugin singletons (godot-plugin/)                   │
│             ├─ "TwiceBakedCompanion"  game ⇄ app bridge              │
│             └─ "Steam"                GodotSteam stub (if needed)     │
│                                                                       │
│  SecondScreenPresentation (bottom screen, AYN Thor display #1)        │
│   └─ HP bar / wave timer / weapon icons / Primary+Secondary stats     │
└───────────────────────────────────────────────────────────────────────┘
```

## Components

### 1. Steam sign-in (QR) — `steam/SteamSession.kt`
- Library: [JavaSteam](https://github.com/Longi94/JavaSteam) (MIT), same as FF7Recomp.
- Flow: connect → `authentication.beginAuthSessionViaQR()` → show `challengeUrl`
  as a QR code → user approves in the Steam mobile app → poll returns
  `accountName` + `refreshToken` → `steamUser.logOn(accessToken = refreshToken)`.
- Only the refresh token is stored (EncryptedSharedPreferences). The password is
  never typed into the app.
- Ownership check: `PICSGetProductInfo` / license list must include app **1942280**
  before any download starts.

### 2. Game files — `steam/GameDownloader.kt`
- App ID **1942280** (Brotato). Windows depot (ID to confirm via SteamDB / PICS).
- Only `Brotato.pck` is run (DLC content is inside it). JavaSteam's DepotDownloader
  can't filter by file, so the whole Windows depot (~380 MB) is downloaded.
- Verify SHA-1 per chunk (JavaSteam does this), resume on interruption.
- JavaSteam leaves several runtime libraries to the app; without them the download
  crashes: BouncyCastle (`bcprov-jdk18on`, and Android's built-in "BC" provider must be
  replaced, see `TwiceBakedApp.installFullBouncyCastle`), `zstd-jni` (the `@aar`) and
  `org.tukaani:xz`.
- DepotDownloader preallocates files and saves its manifest before chunks land, so an
  interrupted download leaves full-size zero-filled files it later treats as up to date.
  TwiceBaked writes `.twicebaked-complete` only after success; when that marker is missing, it deletes
  `.DepotDownloader/` before downloading again.
- Alternative path: "Pick my Brotato folder" (SAF) for users who copy files over USB.

### 3. Engine runtime — `engine/`
- `engine/build_godot_lib.sh` clones `godotengine/godot` at the **3.x commit that
  matches Brotato's build**, applies `engine/patches/*`, and builds
  `godot-lib.release.aar` for `arm64-v8a`.
- **Must verify on a PC first** (see `tools/INSPECT_PCK.md`):
  - exact engine version string (Brotato's log prints `Godot Engine v3.x...`);
  - PCK format version (engine refuses packs newer than itself);
  - GDScript bytecode version (`.gdc` must match the engine);
  - whether scripts hard-depend on custom modules (GodotSteam's `Steam` singleton,
    anything else). Missing classes = script parse errors at load.
- The 3.x Android host already appends `GodotHost.getCommandLine()` to the engine's
  arguments, so `GameActivity` passes `--main-pack` there. Four engine patches are needed:
  `engine/patches/0002-android-executable-path.patch`,
  `0003-release-invalid-method-guard.patch`,
  `0004-android-native-filesystem-access.patch` and
  `0005-android-track-mouse-mode.patch` (see `engine/patches/README.md`).

### 4. Steam API inside the game — `godot-plugin/` `Steam` stub (required)
- Brotato picks a store integration in `singletons/platforms/platform.gd` from export
  feature tags: `steam` → `steam.gd`, `epic`, `gog`, else `local.gd`. The Steam pack
  carries the `steam` tag, so `steam.gd` runs on Android too.
- `steam.gd` checks `Engine.has_singleton("Steam")` but then calls Steam methods
  unconditionally, so with no Steam singleton it hits null-instance errors. Falling back
  to `local.gd` isn't attractive either: it treats DLC as not owned.
- So TwiceBaked registers an Android plugin singleton named `Steam` that answers the calls
  `steam.gd` makes, with the same names and argument counts:
  `restartAppIfNecessary` → false, `steamInitEx` → `{status: 0}`, `isSubscribed` → true
  (ownership already checked at sign-in), `isDLCInstalled(app_id)` → from the account's
  real licenses (Abyssal Terrors 2868390, Primal Dread 4498220), and achievements kept on
  the device only (`AchievementStore`). They are never sent to Steam: progress on the
  device stays separate from Steam achievements and Steam Cloud, by choice.
- Return types must be ones Godot 3's JNI bridge converts: `org.godotengine.godot.Dictionary`
  for dictionaries, primitives / `String`, and arrays.

### 5. Mods — `steam/WorkshopClient.kt` + Godot Mod Loader
- Brotato already contains Godot Mod Loader. Workshop mods are `.zip` files that the
  loader reads from `steamapps/workshop/content/1942280/<id>/` on PC, or from a
  local `mods/` folder.
- Browse: `PublishedFile.QueryFiles` via `SteamUnifiedMessages` (appid 1942280,
  sort by trend/most-subscribed/recent, text search, tags). Thumbnails from
  `preview_url`.
- Download: `PublishedFile.GetDetails` → `hcontent_file` (UGC manifest) → download via
  ContentDownloader into `files/mods/<publishedfileid>/`; legacy items use `file_url`.
- Load order / enable / disable is written to the Mod Loader's user profile
  (`user://mod_user_profiles.json`) — format to confirm against Brotato's bundled
  loader version.
- Brotato's Mod Loader uses its "steam" options profile (`steam_workshop_enabled`), which
  ignores `--mods-path` and loads zips from `<game dir>/../../workshop/content/<app id>/<item>/`,
  reading the app id from `<game dir>/steam_data.json`, and only for items listed by
  `Steam.getSubscribedItems()`. So TwiceBaked lays out its storage like a Steam library:
  - `files/steamapps/common/Brotato/` — Brotato.pck (+ steam_data.json, written by TwiceBaked)
  - `files/steamapps/workshop/content/1942280/1..N/` — rebuilt before every launch by
    `ModManager.prepareForLaunch()`: `1` = companion mod, `2..N` = enabled mods.
  - Real Workshop IDs (~3 billion) don't fit the 32-bit `int[]` Godot 3's JNI can return,
    so the folders are small aliases and the `Steam` stub returns those numbers.
  - Downloaded Workshop items themselves stay in `files/workshop/<publishedfileid>/`.

### 6. Second screen (AYN Thor) — `game/SecondScreenPresentation.kt`
- The Thor's bottom panel is exposed to Android as a second `Display`.
  `DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)` → show an
  `android.app.Presentation` on it while `GameActivity` owns the top screen.
- Data source: our **companion mod** (`companion-mod/`), loaded by Mod Loader like any
  other mod, reads `RunData` each ~250 ms and calls
  `Engine.get_singleton("TwiceBakedCompanion").push_state(json)`.
- Bottom screen shows, in the game's own look: the HP bar (purple with the shield
  count while Tardigrade hit protection is up), wave + timer, the first six weapons as
  icons on tier-colored slots (with a "+N" badge when more are equipped), and the pause
  screen's Primary / Secondary stat pages, switched by touch.
- Values, labels and colors are computed by the companion mod the same way the game's
  stat screen does. Icons and the game's font are written to `user://companion_assets/`
  (cleared at each launch) and the snapshot refers to them by file name, so nothing
  from the game ships with TwiceBaked.
- The panel window is `FLAG_NOT_FOCUSABLE`: touching it never takes key focus from the
  game, so the gamepad keeps driving the top screen.
- Setting "Use the second screen" off releases the display for other apps.
- Single-screen devices: no panel (a swipe-in overlay is a possible later addition).

## Phases

| Phase | Goal | Done when |
|---|---|---|
| 0 | **Feasibility on PC** ✅ | `tools/INSPECT_PCK.md` filled in: engine commit, modules, Steam usage |
| 1 | Engine boots Brotato ✅ | `Brotato.pck` copied manually via adb, game reaches main menu on device (AYN Thor, 2026-12-04) |
| 2 | Steam QR + download ✅ | Fresh install → sign in → download → main menu, no adb (verified 2026-12-04; pck SHA-1 matches the PC copy) |
| 3 | Controls & polish ✅ | Controller + touch, resolution/scaling, saves in app storage (no Steam Cloud, by choice) |
| 4 | Second screen ✅ | Live stats on Thor bottom screen |
| 5 | Mod browser ✅ | Browse, download, enable, reorder Workshop mods; mods load in game |

All phases are done; TwiceBaked is playable on the AYN Thor.

## Risks

- **Custom engine**: Brotato runs `3.7.dev.custom_build.74e86be54`, a commit that is not public. We build upstream `3.x` instead. If the private build has engine changes the PCK
  relies on, we must reproduce them. Inspect first.
- **GPU**: Godot 3 GLES3 on Adreno/Mali can have shader issues; GLES2 fallback.
- **Official Android version exists** (Brotato on Google Play). This project is for
  people who own the Steam version and want Workshop mods / handheld features. We
  ship no game files, no keys, and nothing from the game.
- **Steam ToS**: same approach FF7Recomp / GameNative use (download only what the
  signed-in account owns). Users accept that risk.
