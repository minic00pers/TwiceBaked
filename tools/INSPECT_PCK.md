# Phase 0 — inspect Brotato on a PC

Do this once, on a PC with Brotato installed from Steam. Nothing here is committed:
record only the **facts** in the table at the bottom (versions, names), never game files
or decompiled code.

1. **Engine version.** Run Brotato once, then open the log:
   `%APPDATA%\Brotato\logs\godot.log` (or run `Brotato.exe --verbose` from a terminal).
   The first line reads like `Godot Engine v3.x.y.<status>.<build> - https://godotengine.org`.
   - If it has a commit hash, that's `GODOT_REF`.
   - If not, take the closest `3.x` branch commit on or before the game's build date.

2. **PCK header.** Open `Brotato.pck` in [GDRE Tools](https://github.com/GDRETools/gdsdecomp)
   (Recover project → just view). Note:
   - pack format version and engine version recorded in the header;
   - whether the pack is **encrypted** (GDRE will ask for a key). If it is, stop:
     the runtime would need the key compiled in, and we won't ship that.

3. **Bytecode version.** GDRE shows the detected GDScript bytecode revision. The engine
   built from `GODOT_REF` must use the same revision.

4. **Steam usage.** In GDRE, decompile to a scratch folder outside this repo and search:
   ```
   grep -rn "Steam\." --include=*.gd .  | sort | uniq
   grep -rn "has_singleton" --include=*.gd .
   ```
   - If every `Steam.` call is behind `Engine.has_singleton("Steam")` (or a platform
     check), the game should run without the stub → remove the `Steam` meta-data entry
     from `godot-plugin/src/main/AndroidManifest.xml`.
   - Otherwise list every distinct `Steam.<method>` used and add each one to
     `SteamStubPlugin.kt` with the same name and argument count.

5. **Other native dependencies.** Search for `GDNative`, `.gdnlib`, `.dll`, and custom
   class names used with `ClassDB`. Any native library has no Android build and needs
   a replacement.

6. **Mod Loader.** Find Brotato's bundled loader (`addons/mod_loader/`). Note its
   version (`mod_loader.gd` / `ModLoaderStore.MODLOADER_VERSION`), and check it supports
   `--mods-path` and loading from a non-Steam path. Note its user-profile file name.

7. **Companion mod fields.** Check the guesses in
   `companion-mod/mods-unpacked/TwiceBaked-Companion/companion.gd` against the real
   `RunData`, `Utils`, `ProgressData` scripts and the run scene's node names. Fix names
   there.

8. **Depot.** In SteamDB (or `steam.apps.picsGetProductInfo` once sign-in works), find
   the Windows depot ID for app 1942280 and any DLC depots/app IDs. Put them in
   `GameDownloader.kt`.

## Findings

| Item | Value |
|---|---|
| Engine version string | v3.7.dev.custom_build.74e86be54 |
| GODOT_REF | `74e86be54` is **not** in godotengine/godot (Blobfish's own commit). Using upstream `3.x` pinned at `c27334b08d6365a4e9c3edd0371e0e7ddd2d8f99` (2026-11-26, reports 3.7.0.dev) |
| PCK format version | 1 (Godot 3) |
| Encrypted? | No |
| GDScript bytecode rev | 13 (GDRE). Revision not auto-detected; guessed 3.5.0 (a7aad78). Token + builtin-function tables are identical in 3.5-stable and 3.x tip, so if scripts decompile cleanly with that guess, stock 3.x reads them |
| Steam calls guarded? | **No, not effectively.** `steam.gd` `_init()` sets `steam` only if `has_singleton("Steam")`, then calls `steam.restartAppIfNecessary(...)` unconditionally → null-instance error with no Steam. → TwiceBaked must provide a `Steam` singleton (stub). |
| Native libraries | None (no .gdnlib/.gdns/.dll/.so in the recovered project) |
| Mod Loader version | 6.3.0 (`mod_loader_store.gd`). Supports `--mods-path` (CLI applied after the options profile) |
| Windows depot ID | Not hard-coded: `Manifests.gameDepots()` picks Windows/OS-neutral depots plus owned DLC depots from PICS at download time |
| DLC app/depot IDs | App IDs: base 1942280, Abyssal Terrors 2868390, Primal Dread 4498220. DLC content is **inside `Brotato.pck`** (install folder has one pack, ~282 MB), unlocked by `isDLCInstalled`. No separate DLC packs to load |
| Platform selection | `singletons/platforms/platform.gd`: `OS.has_feature("steam")` → `steam.gd`, `"epic"` → `epic.gd`, `"gog"` → `gog.gd`, else `local.gd`. The Steam pack's export feature tag should select `steam.gd` on Android too |
| `local.gd` DLC | Owned only on consoles or via `DebugService.owned_dlc_ids`, so falling back to local would lose DLC |
| Steam calls used | All in `SteamStubPlugin.kt`: `restartAppIfNecessary(int)`, `steamInitEx(int, bool)`→Dict `status`, `isSubscribed()`, `loggedOn()`, `getSteamID()`, `getCurrentGameLanguage()`, `isDLCInstalled(int)`, `getAchievement(String)`→Dict `achieved`, `setAchievement(String)`, `storeStats()`, `resetAllStats(bool)`, `activateGameOverlayToWebPage(String, int)`, `getSubscribedItems()`→Array; `debugAddDlc(int)` from `progress_data.gd` (debug path) |
| Mod Loader command line | `REQUIRE_CMD_LINE = false`, so mods load without `--enable-mods` |
| Achievements | Brotato "challenges" are Steam achievements: `is_challenge_completed` reads `getAchievement(id).achieved`, so they must persist on device |
| Mod Loader Workshop | Profile `addons/mod_loader/options/profiles/steam.tres`; `steam_workshop_enabled` → `_ModLoaderSteam.load_steam_workshop_zips()` (folder scan, not the Steam API) |
| Install folder (Steam) | `Brotato.exe`, `Brotato.pck` (281,847,328 B), `GodotWorkshopUtility.exe` (mod upload tool), `steam_api64.dll`, `steam_data.json`, `EmptySteamDepot`. Only `Brotato.pck` is needed |
| Executable path use | `OS.get_executable_path().get_base_dir()` in Mod Loader `path.gd` (15, 40), `setup_utils.gd`, and Brotato `utils.gd:832`. On Android it returns a placeholder (`OS_Android::ANDROID_EXEC_PATH`), so engine patch 0002 makes it return `<game dir>/Brotato.exe` |
