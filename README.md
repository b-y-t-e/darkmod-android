# The Dark Mod for Android

*[Polski](README.pl.md)*

**[Download the app](https://greysource.eu/darkmod-android/)**

An unofficial Android port of [The Dark Mod](https://www.thedarkmod.com), the free stealth game inspired by the Thief series.
It is not made or endorsed by The Dark Mod Team. It is free, with no ads and no payments.

| | |
|---|---|
| ![Main menu](docs/home.jpg) | ![Playing with touch controls](site/game.jpg) |
| ![Missions](docs/missions.jpg) | ![The bag](docs/bag.jpg) |

- the original engine (`stgatilov/darkmod_src`, version 2.14), running on OpenGL ES
- touch controls that show only what makes sense at the moment, and full gamepad support
- a menu made for a phone screen, with the mission downloader
- the game files are not included: the app downloads them from The Dark Mod's own servers, or copies them from a PC installation

## How the port works

The repository has no modified copy of the engine. It has a **converter** and an **Android layer**, so a new version of the game
can be put underneath with one command.

```
upstream/         the game's sources (git submodule), never edited
port/rules/       the converter's rules: what has to change in the sources, and why
port/src/         the Android layer: window and input (instead of GLFW), OpenGL to OpenGL ES, texture decoding, the phone menu
port/shaderconv/  translates the game's shaders to GLSL ES while the game runs
port/gamefiles/   downloads the game files with the code of the official installer (a separate library)
port/cmake/       third-party libraries, in the versions that upstream itself names
app/              the app: touch controls, keyboard, gamepad, menu, downloading and copying the game files
design/           mock-ups of the controls and the menu (HTML)
site/             the download page
tools/            scripts
version.txt       the app's version, raised by tools/deploy.py
```

## Installing on a phone

You need a 64-bit phone with Android 8 or newer, OpenGL ES 3.1 and about 6 GB of free space.

1. Install the APK from [greysource.eu/darkmod-android](https://greysource.eu/darkmod-android/), or your own (`dist/tdm-android-2.14.apk`, see "Building").
2. Start the app and choose "Download game". It downloads about 5 GB from The Dark Mod's servers, the same ones that the official installer uses.
   You can stop and finish later: complete packages are kept. The screen with the progress has to stay open, because Android suspends apps in the background.
3. Loading a mission for the first time takes longer.

To check the game files and download damaged ones again, hold the app's icon and choose "Game files". Saves, settings and missions downloaded on the phone are kept.
To back up your saves: `adb pull /sdcard/Android/data/io.github.tdmandroid/files/darkmod/fms`.

If you already have the game on a PC **in the same version** (2.14), you can copy it instead of downloading:
   - over USB with debugging turned on: `python tools/push_data.py D:\Games\TheDarkMod`
     (needs Python and `adb` from the [SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools))
   - or copy the game's folder to the phone, for example to `Download/TheDarkMod`, start the app and choose that folder
     (this needs twice the space while copying; the folder can be deleted afterwards).

When a new version of the app is out, a golden "New version" frame appears in the menu. Choosing it downloads the update and opens Android's installer.
Saves, missions, settings and game files are kept. The app asks about a new version when it starts, and all it sends is an ordinary request for the file `version.json`.

The initial quality settings are lowered (60% resolution, textures up to 512). Change them in Settings → Picture.

The language of the app and the game is chosen in one place: Settings → Game → Language. At first it is the phone's language.
The app's own menu is in English and Polish; the game itself has 17 languages.

## Controls

The "Controls" card in the game shows everything for touch and gamepad, and has settings for size, a left-handed layout and look speed.
Open it with the button on the pause screen or from the settings.

**Touch.** The left part of the screen moves you: near the centre you creep, further out you walk, outside the circle you run. The rest of the screen looks around,
and tapping a highlighted object uses it. Buttons appear only when they make sense, and say what they will do ("Open", "Knock out", "Climb up").
Tap the weapon button to draw or put away the weapon, hold it for the weapon wheel. The belt at the bottom has four pinned items and the bag;
tap an item to use it (potions have to be held), drag it from the bag to the belt to pin it. While the wheel or the bag is open, time runs ten times slower.
The "back" gesture pauses the game.

**Gamepad.** Gamepads with the Xbox layout work at once, and the on-screen buttons disappear until the next touch. On the "Controls" card
opened with the gamepad you can change what each button does, and the settings can bring back the original gamepad layout of the game.
In the menu the D-pad moves between items and changes values, A chooses or opens a list of options, B goes back, LB and RB switch tabs, and X deletes a save.
The briefing, the shop and the credits are still the game's own screens.

A keyboard works too, with the game's default keys (an item selected with keys is not shown on the screen; the bag is more convenient).
A mouse works like a finger and does not turn the view unless a button is held.
Switching to another app pauses the game. Save before a longer break: Android may close the app in the background.

## Updating to a new version of the game

```
python tools/update.py            # the newest release (asks before moving to a new one)
python tools/update.py --check    # only checks whether the new version fits
python tools/update.py --ref trunk
```

The script fetches the sources, applies the rules, checks all shaders on the PC, compiles, and puts the APK in `dist/`.
The branch of a new release already exists during its beta tests, so check on thedarkmod.com whether that version is available to players.
If the game's authors change code that a rule is about, the converter stops and gives the rule's name and reason,
and `upstream/` goes back to the working version. Correct the rules in `port/rules/` and run the command again.
Larger changes in the game (a new library, new OpenGL functions) may also need work in `port/cmake/` or `port/src/`.
After a successful update, record the new version: `git add upstream port`, then `git commit`.
Without that, `git submodule update` goes back to the previous one.
The new APK needs the game files of the new version. The app asks for them itself and downloads only what has changed. Downloaded missions, settings and saves are kept,
but the game can load a save from an older version only from the start of the mission, so it is best to finish a mission first.

## Building

You need Python 3.12+, CMake 3.25+, Ninja, Git, gcc or clang for the PC (on Windows MinGW-w64 gcc), JDK 17–24, the Android SDK (platform 36) with NDK 26 or newer,
and about 5 GB of free space. On Linux you may need `python3` instead of `python`.
On Windows the path to the project must have only ASCII characters.

```
git submodule update --init
python tools/build.py                                     # phones (arm64)
python tools/build.py --abi arm64-v8a --abi x86_64        # also the emulator
python tools/smoke_test.py --saveload --background        # a test on a connected device
```

The APK is signed with the local debug key. An APK built on another computer has another key and cannot update an app that is already installed.

For graphics problems on a particular phone: `adb shell setprop debug.tdm.gl 1`, start the game and look at `adb logcat -s tdm-gl`.

Releasing a new version (`tools/deploy.py`) is described in the [Polish README](README.pl.md#wydanie-nowej-wersji).

## Licences

- **Engine and this port:** [GPL v3](LICENSE). The engine also has additional terms of id Software, see [`upstream/LICENSE.txt`](https://github.com/stgatilov/darkmod_src/blob/trunk/LICENSE.txt).
  Whoever shares the APK also has to share these sources.
- **Game files:** not part of this repository. They belong to The Dark Mod Team and are under [CC BY-NC-SA 3.0](https://creativecommons.org/licenses/by-nc-sa/3.0/); missions belong to their authors.
- **Pictures from the game:** the button and menu images (`app/app/src/main/res/drawable-nodpi/`), the screenshots (`docs/`) and the images in `site/` are made from the game's
  models and textures, so CC BY-NC-SA 3.0 applies to them too: the authors are The Dark Mod Team, and commercial use is not allowed.
- **Alegreya Sans font:** SIL Open Font License, see `app/app/src/main/assets/AlegreyaSans-OFL.txt`.

The Dark Mod is the work of [The Dark Mod Team](https://www.thedarkmod.com). Thank you for this game!
