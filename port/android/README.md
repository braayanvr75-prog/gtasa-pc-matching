# GTA SA Port — native Android arm64

A native Android port of the PC **GTA San Andreas 1.0** decompilation
(`Yexclsv25/gtasa-pc-matching`). The APK contains **no game assets**: you
supply your own PC GTA San Andreas 1.0 folder, and the port runs that data on
arm64 Android.

This is the **1.0 release**: the game boots, renders, plays sound, accepts
touch and physical controllers, loads loose-file mods, and runs the story from
the first menu. It is also a hobby port with rough edges, and the next section
is deliberately blunt about that.

---

## A note on how this was built: it is vibecoded

**This port is vibecoded.** The Android layer, the launcher, the PlayStation
touch overlay, the build scripts, the modloader glue, and a large part of the
debugging were written with heavy AI assistance: describe the goal, generate
code, build it in CI, read the errors, iterate. It is not a hand-polished
commercial emulator, and it is not the work of a team of Android engine
programmers.

That means:

- some parts are held together by comments, logs, and stubbornness;
- a fix that works on one phone may not work on another;
- menus and overlays are functional rather than beautiful;
- there are known gaps, and probably unknown ones.

**Back up your saves. Do not treat this as a store-quality release.** There is
no warranty, no support contract, and no promise that a future build will keep
a save or a mod working. If that is not acceptable, use the original PC game
under a Windows emulator instead.

The honest goal of 1.0 is: **it runs, it is usable, and it is documented** —
including what does *not* work.

---

## Quick start

1. Install `GTA-SA-Port-1.0.1.apk` on an **arm64-v8a** phone running
   **Android 7.0 (API 24) or newer**.
2. Copy your own **PC GTA San Andreas 1.0** folder anywhere you like. The
   default is:

   ```
   /storage/emulated/0/GTA-SA/
   ```

   It must contain at least `models/`, `data/`, `audio/`, `anim/`, `text/` and
   `movies/`, with `models/gta3.img` and `data/gta.dat` present. If you put it
   somewhere else, use the launcher's **Choose folder** button (or **Find
   automatically**); you do not have to create a folder called `GTA-SA`.
3. Open **GTA SA Port**, grant **All files access** when asked, and tap
   **PLAY**.
4. The launcher writes its settings to the app's private files folder. Saves
   and `gta_sa.set` also live in the app's private files folder, not in the
   game folder, so reinstalling the APK over an older build keeps them.

The APK does not download anything and contains no Rockstar data. If the game
files are missing or incomplete, the launcher tells you before starting.

---

## What works in 1.0

- **Native arm64 game.** The PC decompilation is compiled for arm64 Android
  with the port's platform layer and an **OpenGL ES 2** renderer. There is no
  x86 emulation and no Windows compatibility layer.
- **The whole game loop.** Menus, loading, the story, vehicles, weapons,
  missions, cutscenes, saves and the map run from your own PC data.
- **Sound.** OpenAL Soft is built for arm64 and outputs through OpenSL ES.
  `libogg` and `libvorbis` are vendored, so cutscene speech, radio stations and
  other Ogg streams decode. If a device's audio output misbehaves, the
  launcher's **Sound** switch runs the audio engine on OpenAL's silent null
  backend instead of freezing the game.
- **PlayStation-style touch pad.** A virtual SDL game controller is attached at
  start, so the game runs in console/joypad mode even with no physical
  controller. The overlay draws the DualShock face diamond, shoulder bars,
  Start/Select and L3/R3. The left stick moves, the right stick turns the
  camera, and the face buttons use the console mapping.
- **Physical controllers.** A paired Bluetooth or USB controller is merged into
  the same pad 0, and the game's own Controller Setup menu works.
- **Modloader files.** `GTA-SA/modloader/` supports one folder per PC mod:
  loose `.dff`, `.txd`, `.col`, `.ifp`, `.rrr` and binary `.ipl` files are
  packed into `models/modloader.img` and read before `gta3.img`; other files
  the game opens by name (`.cfg`, `.dat`, `.ide`, sound banks, ...) are taken
  from the mod;
  flat data files (`gta.dat`, `handling.cfg`, `surface.dat`, ...) are merged
  line by line, so a mod can ship only the lines it changes; and an `.img` a
  mod ships is opened instead of the game's.
- **Launcher.** Resolution, fullscreen, OpenGL ES 2 driver, sound, on-screen
  controls, button size, opacity and look sensitivity are configurable.
- **Diagnostics.** `GTA-SA/port.log` mirrors stdout/stderr, and the launcher's
  **Copy log** button copies the end of it, so a freeze can be reported without
  adb.
- **No game assets in the APK.** The APK is the engine and the Android shell
  only.

---

## Controls

The default pad mapping is the game's console mapping. The overlay shows
PlayStation symbols; the game's own Controller Setup menu can rebind them.

| Pad control | On foot | In a vehicle |
|---|---|---|
| Left stick | Move (analog walk to sprint) | Steer |
| Right stick | Turn the camera | Turn the camera |
| Cross | Fire | Accelerate |
| Square | Sprint | Brake / reverse |
| Triangle | Jump | Handbrake |
| Circle | Enter / exit a vehicle | Exit the vehicle |
| L1 | Answer phone / alternate fire | Alternate fire |
| R1 | Aim / lock target | Handbrake |
| L2 | Cycle weapon left | Look left |
| R2 | Cycle weapon right | Look right |
| L3 | Duck | Horn |
| R3 | Look behind | — |
| Select | Change camera | Change camera |
| Start | Pause | Pause |

In the PC front-end the overlay sends the arrow keys, Enter and Escape that the
menus already understand. The right stick is hidden there because the
front-end does not use it.

The touch layout can be resized and faded in the launcher. A real controller
still works alongside the touch pad.

---

## Mods

### What modloader supports

Put PC mods in `GTA-SA/modloader/`, one folder per mod, laid out as PC
modloader expects:

```
GTA-SA/modloader/My car mod/infernus.dff
GTA-SA/modloader/My car mod/infernus.txd
GTA-SA/modloader/Handling/data/handling.cfg
```

On start the port scans the folder before the game opens anything:

- every loose `.dff`, `.txd`, `.col`, `.ifp`, `.rrr` and binary `.ipl` is
  packed into `models/modloader.img`, which the streaming code reads
  **before** `gta3.img`, so a model or texture with the same name wins. A
  text `.ipl` is not packed (the game would read it as a binary map); it is
  opened by name like other data files;
- the flat data files — `gta.dat`, `default.dat`, `handling.cfg`,
  `pedstats.dat`, `surface.dat`, `surfinfo.dat`, `surfaud.dat` — are
  **merged line by line** into the game's own file, the way PC modloader's
  `std.data` does. A mod can ship only the lines it changes: one `INFERNUS`
  line in `handling.cfg`, one `IMG` line in `gta.dat`, one surface. The merged
  copies go in `models/modloader_data/`, and the game is handed those
  instead. Files with multi-line or sectioned entries (`weapon.dat`,
  `melee.dat`, `carmods.dat`, `object.dat`, `fistfite.dat`) are replaced
  whole, not merged;
- any other file the game opens by name (`.cfg`, `.dat`, `.ide`, `.ipl`, sound
  banks, ...) is opened from the mod instead, whether the mod mirrors the
  game's folders or only contains the file name;
- an `.img` a mod ships is opened instead of the game's, including a whole
  replacement `gta3.img` (PC modloader's `std.img` behaviour);
- `modloader.ini` in the `modloader` folder is read for load **priority** and
  to **disable** a mod without deleting it (PC modloader's format);
- the archive is cached and only rewritten when a mod file changes, and the
  launcher shows how many files it found.

This works for mods that replace files: cars, skins, weapons, textures,
handling and other data lines, new `ide`/`ipl` map entries with their files.
When two mods replace the same file or line, the one later in priority order
(and then in folder-name order) wins. Archives (`.zip`, `.rar`, `.7z`) must be
extracted first. Restart the game after adding or changing mods.

### modloader.ini

PC modloader writes `modloader.ini` in the `modloader` folder. The port reads
the two sections that decide what loads:

```ini
[Profiles.Default.Priority]
My car mod = 50

[Profiles.Default.IgnoreMods]
Broken map = 1
```

A higher priority loads later, so it wins when two mods replace the same file
or line. `IgnoreMods` skips a mod without deleting it. A mod is named by its
folder, or by its file name (without the extension) for a file at the
`modloader` root. The older top-level `[Priority]` and `[IgnoreMods]` sections
are accepted too. The launcher log says how many mods were disabled.

Structured data files (`ide`, `ipl`, `timecyc.dat`, `water.dat`, `plants.dat`,
`popcycle.dat`, `fonts.dat`) are still replaced whole, not merged: their
syntax is not line-independent, and mods ship them complete.

A mod that ships a whole replacement `gta3.img` is now used as-is. That is a
second full archive, so only use one whose contents you trust; a partial or
broken `gta3.img` breaks streaming.

### Why `.asi` and CLEO plugins do not run

This is the big limitation, and 1.0 does not hide it.

An `.asi` file is a **compiled 32-bit x86 Windows DLL**. A CLEO `.cs` file is
bytecode for the Windows CLEO interpreter. They expect:

- a 32-bit x86 Windows process;
- `gta_sa.exe` mapped at its original addresses;
- Win32 APIs such as `VirtualProtect`, `CreateFile` and `ReadProcessMemory`;
- hardcoded hooks into the PC game's functions and memory layout.

This port is a **different arm64 binary** built from decompiled source. Its
functions are at different addresses, it has no Windows API, and Android
cannot load x86 PE code. Even an x86 emulator would not help, because the mod
would hook addresses that do not exist in this binary.

The Vorbis fix in build 8 worked because `libogg`/`libvorbis` are portable C
source. There is no equivalent source for a binary `.asi` mod, so there is no
"decoder" to vendor for it.

**What can be done instead:** send the mod's `.asi` file, name or link. If it is
open-source, or its behaviour is simple enough to describe, the feature can be
rebuilt natively for arm64. That is per-mod work, not a generic ASI loader.
CLEO scripts have the same problem.

---

## Launcher settings

| Setting | What it does |
|---|---|
| Game folder | Where the PC game files live. Default `/storage/emulated/0/GTA-SA`; **Choose folder** browses to any other folder, **Find automatically** looks for `models/gta3.img` in the usual places. |
| Resolution | Native or a standard PC/phone size. Native is the default. |
| Fullscreen | Hide the system bars and use the whole display. |
| Driver | OpenGL ES 2 (system driver). Vulkan is not compiled in. |
| Sound | On: OpenAL/OpenSL ES output. Off: silent null backend, for devices whose audio output freezes. |
| On-screen controls | Show or hide the touch pad. |
| Button size | 70% to 140%. |
| Opacity | 20% to 100%. |
| Look sensitivity | 30% to 250%. |

The launcher also shows the installed version, the mod file count, the game
file check, and the **Copy log** action.

---

## Saves, settings and logs

- **Saves and `gta_sa.set`** are in the app's private files folder, so they
  survive an APK update and are not mixed into the game folder.
- **`launcher.conf`** is in the app's private files folder.
- **`port.log`** is in the game folder (`GTA-SA/port.log`) and mirrors the
  game's stdout/stderr. **Copy log** copies the last part of it.

If the game freezes, the log is the first thing to send. It records the port
version, the audio choice, whether the touch pad attached, and the game's own
errors.

---

## Performance and compatibility

- **arm64-v8a only.** There is no armeabi-v7a or x86 build.
- **Android 7.0+ (API 24), target API 34.**
- **OpenGL ES 2** is required. The renderer uses the phone's system GL driver;
  there is no Vulkan path in 1.0.
- Performance depends on the phone, the resolution and the driver. Lower the
  resolution or turn off fullscreen if the game struggles.
- The port is single-player. There is no SAMP, MTA or online multiplayer.
- A phone with limited RAM may be killed by Android while the game is loading;
  close other apps before playing.

---

## Known limitations

- **No `.asi` or CLEO support.** See above. This is an architecture limit, not
  a missing checkbox.
- **A mod's own `.img` is used as-is.** A replacement `gta3.img` must be a
  complete, valid archive; a partial or broken one breaks streaming.
- **No Vulkan renderer.**
- **No online multiplayer.**
- **Some PC mods still break.** A mod that depends on an `.asi`, a CLEO
  script, a custom executable hook, or an unsupported data format will not
  work even if its files are copied.
- **Touch layout is tuned for landscape phones.** It adapts to the screen, but
  very small or unusual displays may feel cramped.
- **The port is vibecoded.** Expect rough edges and back up your saves.

---

## Release history

### 1.0.2 — the modloader port, stage 1

- **Data-file merging.** `gta.dat`, `default.dat`, `handling.cfg`,
  `pedstats.dat`, `surface.dat`, `surfinfo.dat` and `surfaud.dat` are merged
  line by line into the game's own file, as PC modloader's `std.data` does. A
  mod can ship only the lines it changes; the merged copy is written to
  `models/modloader_data/` and handed to the game. Files with multi-line or
  sectioned entries (`weapon.dat`, `melee.dat`, `carmods.dat`, `object.dat`,
  `fistfite.dat`) are replaced whole, not merged.
- **Mod `.img` archives.** An `.img` a mod ships is opened instead of the
  game's, including a whole replacement `gta3.img`, which is PC modloader's
  `std.img` behaviour. The CD stream asks the modloader first.
- **Root-layout data files.** A mod that puts `handling.cfg` at its own root
  (instead of `data/handling.cfg`) is merged as the game's data file.
- **`modloader.ini` priority and disable list**, in PC modloader's format:
  `[Profiles.Default.Priority]` decides load order and
  `[Profiles.Default.IgnoreMods]` skips a mod without deleting it.
- **Merging is logged.** `port.log` now says how many data files were merged,
  and a failed merge says which file and why.
- Version `1.0.2` (versionCode 14). Everything from 1.0.1 — folder picker,
  PlayStation pad, sound, icon — is unchanged.

Still not in this stage: CLEO `.cs`, ASI plugins, FXT, named profiles, hot
reload, and the structured mergers for
`ide`/`ipl`/`timecyc`/`water`/`plants`/`popcycle`.

### 1.0.1 — the game files can live anywhere

- **A folder picker in the launcher.** People were stuck on "make a folder
  called GTA-SA". **Choose folder** opens an in-app browser: Up, New folder,
  a list of subfolders, and a line that says whether the current folder has
  `models/gta3.img` and `data/gta.dat`. **Use this folder** points the port at
  it. The typed path field still works.
- **Automatic detection.** On start, if the saved folder is wrong, the launcher
  looks in the usual places — `GTA-SA`, `GTA San Andreas`, `Download/...`,
  `Documents/...` and one level inside them — and pre-fills the field when it
  finds the game files. There is also a **Find automatically** button.
- **A clearer "game files needed" dialog.** It explains that the files can be
  anywhere and offers **Choose folder** directly.
- Version `1.0.1` (versionCode 13). The PlayStation pad, sound, modloader and
  icon from 1.0 are unchanged.

### 1.0 — the release build

- **PlayStation-style overlay.** The face buttons are an even diamond with the
  real symbols and colours: Triangle green on top, Circle red on the right,
  Cross blue at the bottom, Square pink on the left. L1/L2 and R1/R2 are
  shoulder bars at the top corners, Select and Start sit in the middle, and
  L3/R3 are next to the sticks. The right stick is drawn where a DualShock's
  is and returns to its centre when released; it is hidden in the PC
  front-end.
- **Vehicle camera fixed.** The old overlay released L2/R2 by sending axis
  value `0`, which is the middle of an SDL trigger's travel. The game read the
  middle as a press, and both triggers held at once mean "look behind" in a
  vehicle: the camera jumped to the front of the car and pointed back at CJ.
  Releases now send `-32768`, the true end of the travel, so the camera stays
  behind the car.
- **1.0 packaging.** Version `1.0` (versionCode 12), a public GitHub release,
  and this README.
- **A launcher icon.** The APK no longer installs with Android's default icon:
  `icon/ic_launcher.png` is drawn into the legacy, round and adaptive icon
  resources by `tools/make-icon.py`, and the manifest points at them. Replace
  that one file and re-run the script to use your own art.

### 0.9-build9 — the PlayStation pad

- First PlayStation layout: symbols, colours, shoulders, Start/Select, L3/R3.
- The trigger-release camera fix above was introduced here.
- The unused right stick is hidden in the front-end.

### 0.8-build8 — sound that works

- **Real Vorbis.** `libogg` and `libvorbis` are vendored for arm64, so radio
  stations and cutscene speech decode instead of failing to open. The airport
  cutscene freeze was a missing decoder: the cutscene track manager waited
  forever for a stream that could never open.
- **Audio waits have a ceiling.** Cutscene and stream preload loops give up
  after five seconds instead of hanging the game.
- **A log in the game folder.** `GTA-SA/port.log` mirrors stdout/stderr, and
  the launcher's **Copy log** action copies it.

### 0.7-build7 — always a controller, and sound

- **The phone is a console.** A virtual SDL game controller ("Phone Controls")
  is attached at start even with no physical controller, and the overlay feeds
  it. The game runs in joypad mode from the first menu.
- **Right-stick camera.** The left stick moves, the right stick turns the
  camera, and the face buttons use the console mapping.
- **Sound.** OpenAL Soft on OpenSL ES replaces the null-audio stub.
- **Modloader.** The loose-file and IMG behaviour from build 6 remains.

### 0.6-build6 — your own mods, and no walking on your own

- **No ghost walking.** Directions count from where the thumb actually lands,
  with a dead zone and hysteresis. A new touch, a lost pointer, a pause, a
  focus loss or a hidden window releases every button and centres every stick.
- **No accelerometer-as-pad.** SDL's Android accelerometer joystick is off, and
  SDL's touch-to-mouse events are off, so a tilted phone or a synthetic pointer
  cannot move CJ or turn the camera.
- **Modloader support.** Loose models and textures are packed into
  `models/modloader.img`; data files are diverted by the platform's file
  hooks. `.asi` and CLEO plugins are skipped, with a count in the log and the
  launcher.

### 0.5-build5 — the camera and a pad that follows the game

- **No camera shake.** The game centres the mouse every frame; on Android SDL
  has no driver-side warp, and the absolute motion event was being read as a
  delta. `PortWindowWarpMouse` is a no-op on Android now.
- **Buttons do not turn the camera.** Fire and aim send relative motion with no
  movement instead of their screen position.
- **Look sensitivity.** Finger pixels are scaled to the mouse counts the camera
  expects; the launcher slider goes from 30% to 250%.
- **The pad follows the game.** In a vehicle the labels and mappings change to
  brake, accelerate, horn and look; in a menu the mouse-side controls are off.

### 0.4-build4 — launcher and touch controls

- The launcher shows the game folder, resolution, fullscreen, graphics driver
  and touch settings, checks the player's files and storage access, and starts
  the game with **PLAY**.
- Settings go to `launcher.conf`; `main.c` reads them before `gtasa_main()`.
- The resolution list is built from the display's modes and standard PC sizes;
  native is the default.
- `TouchControlsView` is added over SDL's surface: a left stick, a look area,
  and buttons for fire, aim, jump, sprint, enter/exit, select, camera, weapon
  change and pause.

### 0.3-build3 — the game

- The decompiled game links and runs on Android with the port's platform layer
  and an OpenGL ES 2 renderer.
- The game-folder gate checks `models/gta3.img` and `data/gta.dat`.
- No game assets are packaged in the APK.

### 0.2-build2 — SDL2 Android backend

- SDL2 is built from source for Android; the activity uses `SDLActivity`, an
  OpenGL ES 2 context, and touch input.

### 0.1-build1 — the pipeline

- NativeActivity with a raw EGL window, the first APK pipeline, and the
  `ANativeActivity_onCreate` export fix.

---

## Building from source

The Android build is CI-driven. Locally you need JDK 17, Android SDK 34,
build-tools 34.0.0, NDK 26.1.10909125, CMake 3.22.1 and Gradle 8.7.

```sh
export ANDROID_SDK_ROOT=/path/to/android-sdk
export ANDROID_NDK_HOME=$ANDROID_SDK_ROOT/ndk/26.1.10909125
cd port/android
sh tools/fetch-sdl2.sh
sh tools/fetch-rw36.sh
sh tools/fetch-eax.sh
sh tools/fetch-openal.sh
gradle assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

The CI workflow is `.github/workflows/android.yml`. It builds the arm64 APK,
checks that `libSDL2.so` is packaged and that `SDL_main`/`gtasa_main` are
exported, and uploads the artifact.

### Signing

`keystore/debug.keystore` is a fixed sideloading key (alias `gtasa`, password
`gtasaport`). CI signs every APK with it, so a new build installs over the
previous one. It is **not** a store key. Android refuses an update signed with
a different key.

---

## Credits and legal

- The game code comes from the PC **GTA San Andreas 1.0 matching
  decompilation** project. This port only adds the Android platform layer,
  renderer glue, launcher, touch overlay and build system.
- **SDL2**, **OpenAL Soft**, **libogg** and **libvorbis** are used under their
  own licences.
- **You must own a copy of PC GTA San Andreas 1.0.** The APK contains no game
  assets, models, audio, text or maps.
- This project is not affiliated with Rockstar Games or Take-Two Interactive.
  GTA, Grand Theft Auto and San Andreas are trademarks of their owners.
- The port is provided as-is, with no warranty. Use it at your own risk.

---

## Reporting bugs

1. Reproduce the problem and note the build shown in the launcher
   (`Build 1.0 (12)` for this release).
2. Open the launcher and tap **Copy log**.
3. Send the log with a short description: phone model, Android version, what
   you were doing, and whether a mod was installed.

The log usually says whether the touch pad attached, which audio backend was
chosen, and what the game was doing when it stopped. Without it, a freeze is
very hard to diagnose.

---

## The short version

**GTA SA Port 1.0** is a vibecoded, native arm64 Android port of the PC GTA San
Andreas 1.0 decompilation. It runs the game, plays sound, supports a
PlayStation-style touch pad and physical controllers, and loads loose-file
mods. It does **not** run `.asi` or CLEO plugins, and it is not a commercial
product. Back up your saves, read the limitations, and have fun.
yes
