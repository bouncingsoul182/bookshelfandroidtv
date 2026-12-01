# Bookshelf TV

Listen to your [Audiobookshelf](https://www.audiobookshelf.org/) library on Android TV or Google TV. Browse your books and series with the remote, pick up where you left off, and use chapters, bookmarks, playback speed, and a sleep timer.

[**Download the APK from the latest release**](https://github.com/bouncingsoul182/bookshelfandroidtv/releases/latest)

**You’ll need:** Android TV or Google TV running Android 8.0 or later, and a username and password for an existing Audiobookshelf server. Bookshelf TV is an independent app and does not host audiobooks.

## Install on your TV

1. Open the [latest release](https://github.com/bouncingsoul182/bookshelfandroidtv/releases/latest). Under **Assets**, download the `.apk` file, not the source code archives. No build or Android Studio required.
2. Transfer the APK to your TV with a USB drive or a file-transfer app. Open it on the TV with an app that can install APKs. If Android asks, allow that app to **Install unknown apps**. You can turn that permission off again after installation.
3. Open **Bookshelf TV** from your TV’s apps list. Enter your full Audiobookshelf URL (including any path, such as `https://books.example.com/audiobookshelf`), then sign in with your Audiobookshelf username and password.

**Updating from the GitHub v1.0.0 preview?** Uninstall it before installing v1.1.0. The APKs use different signing keys, so Android won’t install the new one over the old one. You’ll need to sign in again; listening progress already synced to your server is kept.

<details>
<summary>Install with ADB instead</summary>

Install [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools), then enable developer options and network or wireless debugging on the TV. If the TV shows a pairing code, run `adb pair TV_IP:PAIRING_PORT` and enter that code. Use the connection port, which may be different from the pairing port, below.

```sh
adb connect TV_IP:PORT
adb install -r "PATH_TO_DOWNLOADED_APK"
```

</details>

## Sign-in and streaming

- **Sign-in:** Use an Audiobookshelf username and password. Browser-based single sign-on (SSO) isn’t supported; a server that only allows SSO must also enable local authentication.
- **Connection:** Use HTTPS with a trusted certificate. For a server on your home network, use its LAN address rather than `localhost`; plain HTTP sends your credentials and audio unencrypted.
- **Listening:** Progress and completion sync with Audiobookshelf. Books are streamed, so offline downloads aren’t available.

## Test on an Android TV emulator

1. Download the APK from [GitHub Releases](https://github.com/bouncingsoul182/bookshelfandroidtv/releases).
2. In [Android Studio](https://developer.android.com/studio), open **More Actions → Virtual Device Manager → Create device → TV**. Choose an Android TV or Google TV image (API 26 or later). Use `arm64-v8a` on an Apple silicon Mac or `x86_64` on an Intel Mac or PC. Start the virtual TV.
3. Drag the APK onto the emulator window to install it. Open **Bookshelf TV** from the emulator’s apps list. Use the emulator’s D-pad or the keyboard arrows and Enter.
4. Enter your usual Audiobookshelf URL for a remote server. If Audiobookshelf is running on the same computer and normally opens at `http://localhost:13378`, use `http://10.0.2.2:13378` in the emulator instead. Use your server’s actual port and include any reverse-proxy subpath.

## Use with a remote

- **D-pad / OK:** move focus and select; highlighted borders identify focus.
- **Back:** return to the previous page. Leaving the player keeps audio playing.
- **Home and Library:** Continue listening, browse or filter your library, or find a book by series, author, collection, or search.
- **Now Playing:** Press OK on Play/Pause. Press Up to focus the timeline, then Left or Right to jump 30 seconds. Chapters, bookmarks, listening speed, and the sleep timer are in the bottom row. Use **Stop playback** when you want audio to end.

Need help? [Open a GitHub issue](https://github.com/bouncingsoul182/bookshelfandroidtv/issues) with your TV model, Android version, and a description of what happened. Don’t post credentials or tokens.

## For developers

### Build from source

Install JDK 17, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME`, or set `sdk.dir` in your untracked `local.properties` file.

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

The wrapper downloads Gradle 8.9. Android Studio can open the project directly. Debug builds are automatically signed for sideloading. For distribution, configure your own release signing key; do not distribute a debug build as a production store release.

### Run checks

Unit tests cover authentication/URL edge cases and playback timeline mapping. Android instrumentation covers actual native TV UI against an accessible Audiobookshelf server. Run against a dedicated test server/account, not a personal listening history:

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.server=http://10.0.2.2:18378 \
  -Pandroid.testInstrumentationRunnerArguments.username=tvtest \
  -Pandroid.testInstrumentationRunnerArguments.password=YOUR_TEST_PASSWORD
```

The test library must contain a series with at least two playable audiobook titles. Android emulator `10.0.2.2` reaches the host; a physical TV needs a LAN address instead. Do not put production credentials in shell history or source files.

API behavior is based on the [upstream server](https://github.com/advplyr/audiobookshelf); the published [API reference](https://api.audiobookshelf.org/) is explicitly marked outdated upstream. A successful build and test-server run do not verify compatibility with every server version or a particular TV's firmware.
