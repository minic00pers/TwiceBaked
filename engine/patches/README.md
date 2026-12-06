# Engine patches

Applied in name order by `build_godot_lib.sh` on top of `GODOT_REF`.

## Command line (no patch needed)

The 3.x branch already lets the Android host add arguments: `Godot.getCommandLine()`
appends `GodotHost.getCommandLine()`, which `GameActivity` overrides to pass
`--main-pack`, `--use_immersive` and `--twicebaked-game-dir=`.

## 0002-android-executable-path.patch

Brotato and its Mod Loader find their install folder with
`OS.get_executable_path().get_base_dir()`. On Android that returns the placeholder
`OS_Android::ANDROID_EXEC_PATH`, so the folder is meaningless.

Change in `platform/android/`:
- `java_godot_lib_jni.cpp` (`GodotLib_setup`): read a `--twicebaked-game-dir=<path>` argument
  from the command line and store it on `OS_Android`.
- `os_android.cpp` (`get_executable_path`): if set, return `<path>/Brotato.exe`;
  otherwise the current behaviour.

Don't change `_execpath` itself: Godot compares it with `ANDROID_EXEC_PATH` to handle
restarting the app.

## 0003-release-invalid-method-guard.patch

In release builds `Variant::call_ptr` skips its "method not found" check for built-in
types, so calling a method on `null` (or any method a built-in type lacks) dereferences
null and kills the process with SIGSEGV. Brotato is a release build, so a mod that
touches something the game removed crashes the whole game instead of failing that one
call. Example: ContentLoader 6.2.3 calls `ItemService.elites.append_array(...)`, and
Brotato 1.2 has no `ItemService.elites`.

Change in `core/variant_call.cpp`: keep the check in release builds. The call then fails
quietly, which is how a release GDScript call error behaves anyway.

## 0004-android-native-filesystem-access.patch

Godot's Android port reads absolute paths through `FileAccessFilesystemJAndroid`, which
makes one JNI call into Java (`FileAccessHandler`) per read. Loading Brotato's pck means
thousands of tiny reads, which took about 23 s on the AYN Thor. With plain POSIX I/O it
takes about 3 s.

Change in `platform/android/os_android.cpp`: register `FileAccessUnix` for
`ACCESS_FILESYSTEM`. TwiceBaked only reads its own app folders (internal and
`/sdcard/Android/data/<package>/`), which native code can open directly. Directory
listing still goes through `DirAccessJAndroid`.

## 0005-android-track-mouse-mode.patch

`OS_Android::set_mouse_mode` returned early unless a real mouse was the last pointer
used, so on a touch/gamepad handheld `Input.get_mouse_mode()` stayed `VISIBLE` forever.
Brotato hides the cursor when the gamepad is in use and checks for `MOUSE_MODE_HIDDEN`
to decide whether to move gamepad focus itself. Without it, combining weapons in the
shop deleted the focused weapon and focused nothing, so the gamepad stopped working
until the pause menu reset focus.

Change in `platform/android/os_android.cpp`: always record the mode; only the pointer
icon and capture calls still depend on a mouse being present.

## Possibly needed

- **Custom module stubs**: if Brotato's scripts reference classes from engine modules
  that aren't in stock Godot (e.g. GodotSteam registers the `Steam` singleton as a
  module on PC), we either provide the singleton via `godot-plugin/` (preferred, no
  engine change) or add an empty module here.
- **Storage path**: make `user://` resolve to the app's external files dir so players
  can reach saves over USB. Optional.
