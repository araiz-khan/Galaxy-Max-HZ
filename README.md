# HertzDeck

Refresh rate, battery and screen-off controls for Samsung Galaxy phones and tablets.

HertzDeck is an independent app inspired by Galaxy MaxHz by tribalfs. It contains none of that app's code,
artwork or text, and is not affiliated with it. No accounts, licence checks, ads or internet access.

## Install

HertzDeck targets Android 5.1 (API 22) on purpose: newer targets are not allowed to write the refresh rate
settings. Android 14 and newer therefore refuse a normal install, so use a computer:

    adb install --bypass-low-target-sdk-block app-release.apk
    adb shell pm grant app.hertzdeck android.permission.WRITE_SECURE_SETTINGS

Then open HertzDeck > Permissions and finish the list. Use **Settings > Undo all changes** before uninstalling.

## Features and what they need

| Feature | Needs |
| --- | --- |
| Rate limits per power state and screen, per-app rates, typing limit, lowest rate when screen is off, thermal guard | Change system settings, accessibility service |
| Standard / Adaptive / High mode, keep mode in power saving, CPU limit | WRITE_SECURE_SETTINGS |
| Adaptive mod (idle drop, brightness threshold, pause in games and video) | As above |
| Remove the 60 Hz power saving cap | Root and LSPosed (module included) |
| Refresh rate monitor (status bar, on screen) | Accessibility service |
| Power saving and auto-sync off with the screen, location mode | WRITE_SECURE_SETTINGS |
| Quick doze | WRITE_SECURE_SETTINGS; Shizuku or root on Android 11 to 13 |
| Doze exemptions, doze log, game FPS limit | Shizuku or root |
| Auto Sensors Off | Android 10 to 12L |
| Charge limit, pass-through, heat pause, schedules | WRITE_SECURE_SETTINGS; root for limits below 80% |
| Resolution, animation speed, resizable apps, extra brightness | WRITE_SECURE_SETTINGS |
| Network speed indicator | Nothing |
| Seven quick settings tiles, app shortcuts, Tasker plug-in, backup and restore | Nothing extra |

## Build

    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

Needs JDK 17 or newer and Android SDK 35. Release builds are signed with the key in a private
`../HertzDeck-signing` folder (or `$HERTZDECK_SIGNING`), and with your debug key if that is missing. `core/Policy.kt` holds the decision rules, `core/Engine.kt` applies them, `service/HertzService.kt`
watches the device, and `actions/Actions.kt` is the single list behind tiles, shortcuts and Tasker.

## Status

Version 1.0.0. All 23 automated tests pass on simulated Android. **It has not been tested on a real phone yet.**
The least certain parts are the charge limit, pass-through charging, the CPU limit value and the 60 Hz cap removal.

## How this was made: prompts and output

HertzDeck was written with Claude Code. These are the prompts, in order and as typed, with a summary of each result.

### 1. Build the app

> @"galaxy_max_hz_v9.2.apk" reverse engineer this open-source software and copy all of its features and recreate this app

> https://github.com/tribalfs/GalaxyMaxHzPub
> this was where i downloaded

Output:

- Galaxy MaxHz turned out not to be open source: its public repository has no app source code and no licence.
- HertzDeck was therefore written from scratch. The feature list came from the public README and wiki, and from
  the APK's manifest, on-screen text and system setting names. Its code was not decompiled or copied.
- Left out: updater, translations, custom resolutions, activation and donations.

Build and test results:

    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

    AppTest      tests=5   failures=0  errors=0
    PolicyTest   tests=18  failures=0  errors=0
    BUILD SUCCESSFUL in 59s

### 2. Test on a phone

> check on my phone over wireless adb

> Computer is connected

> Check again

Output: not done. The cloud session could not reach the phone, and no computer was shared with it:

    {"folders":[],"cannot_be_used":[]}

These are the commands to run the check by hand:

    adb pair PHONE_IP:PAIRING_PORT
    adb connect PHONE_IP:CONNECT_PORT
    adb install --bypass-low-target-sdk-block HertzDeck-1.0.0.apk
    adb shell pm grant app.hertzdeck android.permission.WRITE_SECURE_SETTINGS
    adb shell "settings get secure refresh_rate_mode; settings get system peak_refresh_rate; settings get system min_refresh_rate"
    adb logcat -d -s HertzDeck AndroidRuntime

With High mode on, the settings command should print `2`, then the phone's top rate twice, such as `120.0`.

### 3. Get the APK

> give me apk

Output: `HertzDeck-1.0.0.apk`, about 1.3 MB.

### 4. Publish

> push the source code to github with all commands i gave to you and output in readme

Output: this section and this repository.
