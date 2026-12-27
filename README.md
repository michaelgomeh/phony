# Phony

An Android phone and contacts app. Drag a person onto a circle to reach them: Phone, Speaker, WhatsApp (chat, voice, video), Messages, Email, Telegram, Signal, Maps or Calendar.

Tap a person to see your history with them: calls, texts, and the WhatsApp messages Phony has saved from notifications or that you imported from an exported chat. Phony has no internet permission.

<p>
  <img src="docs/drag.png" width="240" alt="Dragging a contact onto the Messages circle">
  <img src="docs/person.png" width="240" alt="A person's page with their history">
  <img src="docs/incoming.png" width="240" alt="An incoming call">
</p>

Built with Kotlin and Jetpack Compose, for Android 10 and later. The people in the pictures are made up.

Status: version 0.8, tested with automated tests and on an emulator. It is not on Google Play.

## Build
Needs JDK 17+, the Android SDK (platform 36, build tools 36) and `sdk.dir` in `local.properties`.

    gradle :app:testOwnDebugUnitTest     # logic tests and a picture of every screen in app/build/shots*
    gradle :app:assembleOwnRelease       # app/build/outputs/apk/own/release/app-own-release.apk
    gradle :app:testPlayDebugUnitTest --tests '*PlayTest'
    gradle :app:bundlePlayRelease        # app/build/outputs/bundle/playRelease/app-play-release.aab

There are two versions. `own` is the full app (`app.phony`). `play` is for Google Play (`app.phony.dialer`): it can't read texts or save chats from notifications, uses the call log only while it is the phone app, and has a privacy page and a way to delete the saved history. `BuildConfig.PLAY` marks the differences, and `app/src/play` holds its manifest and the privacy text, whose [PLACES] must be filled in before publishing. Neither version has the INTERNET permission. Keep it that way.

The signing keys are not in this repository. To sign a release build, put your own `phony.jks` (alias `phony`) and a `key.properties` with a `password=` line in `keystore/`, which Git ignores. Without them the release build is unsigned.

## Where things are
- Recents mixes calls with the latest message received from each person each day (`History.talks`): WhatsApp from notifications, and texts.
- `data/Repo.kt` loads contacts and recents, and gives each number one key in any format.
- `data/Snapshot.kt` keeps the contacts as they were last time, so opening doesn't wait for Android. `Repo` reads again only when Android says something changed.
- `data/Db.kt`, `data/History.kt` keep Phony's own copy of calls and WhatsApp messages and merge them with texts.
- `data/ChatListener.kt` saves messages from notifications. `data/Import.kt` reads WhatsApp's Export chat file.
- `data/Store.kt` writes contacts. Google's own sync on the phone uploads them.
- `data/Circles.kt` keeps which circles show and their order, `data/Shortcuts.kt` makes home screen icons, `data/Dupes.kt` finds contacts saved twice (merging links them and deletes nothing), `data/Stats.kt` adds up calls.
- `call/` is the phone app part: the service Android talks to, the call screen, the missed call notification (`Missed.kt`) and the strip after a call (`After.kt`).
- `ui/` has the screens. `ui/Theme.kt` holds the dark and light looks (calls are always dark). The app is a pop-up (`Popup.kt`) that closes when it is left; Android starts the services in `call/` and `ChatListener` by itself.

The font is Rubik, under the Open Font License (`Rubik-OFL.txt`).

## License

[MIT](LICENSE): use, fork and share it, as long as you keep the copyright notice crediting Michael Gomeh.

The Rubik font keeps its own license.
