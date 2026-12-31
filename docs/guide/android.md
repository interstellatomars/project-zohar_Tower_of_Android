# Android

Project Zohar runs on Android tablets with a 64-bit ARM processor and Vulkan 1.1, on Android 11 or newer. The port was made for the Lenovo Legion Tab Y700, and the program is the same as on the other systems: the launcher converts your own disc image on the tablet and starts the game from it.

[← Back to the index](../README.md)

## Installing and playing

1. Copy the package (`app-release.apk`) to the tablet and open it there, or install it from a computer with `adb install -r app-release.apk`. Android asks once to allow the installation of apps from that source.
2. Copy your disc image to the tablet's storage or to a memory card.
3. Open Project Zohar, select an episode and choose the disc image. The first time, the program asks for the permission "All files access": it reads a disc image as a file, which Android does not allow otherwise.
4. Convert it, and press Play. Converting needs several gigabytes of free storage. Leave the program in front while it converts: Android stops it in the background.

## Controls

A gamepad connected by Bluetooth or USB works as on the other systems. While none is connected, a game shows a gamepad on the screen. Its two keys at the top are ☰, which opens the settings over the game, and ▶▶, which is fast forward. The back button or gesture is Escape. A touch beside the controls acts as the mouse.

## Where the files are

The converted data, the saves, the settings and the mods are in `Android/data/org.projectzohar.android/files/`, which a computer sees over USB. **Removing the program removes this folder**, unless you tick the box that keeps its data. Export your saves in the launcher before you do.

## Differences from the other systems

- The game and the launcher are two activities, each with a process of its own. When the game ends, the launcher is back in front. In the background both stand still.
- The launcher does not draw its pictures of the games, which needs a run of the game without a window.
- RetroAchievements, the update check and the Flash player are not part of the package.
- The window always fills the screen, whatever the window mode.
- Per-pixel lighting, and the shadows and materials that need it, are not available on Adreno graphics (Qualcomm): the driver crashes on them. When the driver crashes on another effect, the program leaves that effect out from the next start on. Remove `driver-crashes.txt` in the folder above to try again.

## Building

`tools/build/build_android.sh` builds the package. It needs the Android SDK with platform 35, build tools 35 and an NDK (made with 28.2), a JDK 17 or newer, Gradle 8.13 or newer, and the tools that the [movie decoding library](building.md#the-movie-decoding-library) needs.

```sh
export ANDROID_HOME=/path/to/android-sdk
tools/build/build_android.sh
```

The package is then `android/app/build/outputs/apk/release/app-release.apk`. It is signed with the debug key of the machine that builds, and Android updates an installed program only with a package of the same key. To build on several machines, make a key and name it in `ZOHAR_KEYSTORE`, `ZOHAR_KEYSTORE_PASSWORD` and `ZOHAR_KEY_ALIAS`.

| Part | Where |
| --- | --- |
| The activities, the choosers and the gamepad on the screen | `android/app/src/main/java/` |
| The platform layer's side of them | `base/infra/platform/zp_android.cpp` |
| The surface that comes and goes with the program | `zp_android_surface_lock` and `zr_gpu_present` |

When no picture comes, the program makes a report by itself, and **Report a problem** in the launcher makes one at any time: the tablet, the log and where the program is. It goes to `Download/project-zohar-report.txt`, can be copied or shared, and is not sent anywhere.

To see the program's log, run `adb logcat -s SDL zohar`, or read `data/logs/` in the folder above.
