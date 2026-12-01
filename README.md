# Bookshelf TV

A native, remote-first Android TV client for [Audiobookshelf](https://www.audiobookshelf.org/). Android TV / Google TV, Android 8.0 or newer. Uses your existing server, username, password, libraries, and listening history. Independent project; not affiliated with Audiobookshelf.

## Install

Build the debug APK below, then sideload `app/build/outputs/apk/debug/app-debug.apk` onto your TV:

```sh
adb connect YOUR_TV_ADDRESS
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Enable developer options and network/USB debugging on the TV first. Open **Bookshelf TV** from the TV launcher. Enter your server URL (including its reverse-proxy subpath, if any), username, and password. This is a native username/password client; browser-only OpenID/SSO sign-in is not supported. A server configured to allow only SSO must enable local authentication for this client.

Use HTTPS with a trusted certificate. Explicit HTTP addresses are supported for local networks but transmit credentials and audio unencrypted. Self-signed TLS certificates are not bypassed. Passwords are never saved; session tokens are encrypted using Android Keystore, excluded from backups, and refreshed when the server supports refresh tokens.

### Test on an Android TV emulator

1. Download the APK from [GitHub Releases](https://github.com/bouncingsoul182/bookshelfandroidtv/releases).
2. In [Android Studio](https://developer.android.com/studio), open **More Actions → Virtual Device Manager → Create device → TV**. Choose an Android TV or Google TV image (API 26 or later). Use `arm64-v8a` on an Apple silicon Mac or `x86_64` on an Intel Mac or PC. Start the virtual TV.
3. Drag the APK onto the emulator window to install it. Open **Bookshelf TV** from the emulator’s apps list. Use the emulator’s D-pad or the keyboard arrows and Enter.
4. Enter your usual Audiobookshelf URL for a remote server. If Audiobookshelf is running on the same computer and normally opens at `http://localhost:13378`, use `http://10.0.2.2:13378` in the emulator instead. Use your server’s actual port and include any reverse-proxy subpath.

## Use with a remote

- **D-pad / OK:** move focus and select; highlighted borders identify focus.
- **Back:** return to the previous page. Leaving the player keeps audio playing.
- **Home:** personalized shelves, including Continue Listening.
- **Library:** paginated books, sorting, and genre/narrator/tag/language filters.
- **Series:** open a series and browse its books in sequence order.
- **Authors / Collections / Search:** browse or find titles in the selected library.
- **Settings:** switch libraries, refresh, or sign out.
- **Now playing:** resume player controls. Use **Stop playback** to end playback.
- **Player:** cover artwork sets the backdrop. OK on the large center control plays or pauses; Up from it focuses the timeline, where Left / Right seek 30 seconds. The bottom row opens chapters, bookmarks, listening speed, and the sleep timer. Remote media keys still work.

Listening positions and completion status use Audiobookshelf's API. The app streams audio; it does not download books for offline playback. Network failures are visible and offer retry. Listening progress is journaled locally for synchronization when connectivity returns. Another client can update your position; reopening a book starts from the server's saved position.

## Build

Install JDK 17, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME`, or set `sdk.dir` in your untracked `local.properties` file.

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

The wrapper downloads Gradle 8.9. Android Studio can open the project directly. Debug builds are automatically signed for sideloading. For distribution, configure your own release signing key; do not distribute a debug build as a production store release.

## Verification

Unit tests cover authentication/URL edge cases and playback timeline mapping. Android instrumentation covers actual native TV UI against an accessible Audiobookshelf server. Run against a dedicated test server/account, not a personal listening history:

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.server=http://10.0.2.2:18378 \
  -Pandroid.testInstrumentationRunnerArguments.username=tvtest \
  -Pandroid.testInstrumentationRunnerArguments.password=YOUR_TEST_PASSWORD
```

The test library must contain a series with at least two playable audiobook titles. Android emulator `10.0.2.2` reaches the host; a physical TV needs a LAN address instead. Do not put production credentials in shell history or source files.

API behavior is based on the [upstream server](https://github.com/advplyr/audiobookshelf); the published [API reference](https://api.audiobookshelf.org/) is explicitly marked outdated upstream. A successful build and test-server run do not verify compatibility with every server version or a particular TV's firmware.
