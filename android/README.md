# Ancient for Android

The same app as `ios/`, in Kotlin and Jetpack Compose. It talks only to the Ancient backend.

- `core/`: pure Kotlin port of AncientCore (timeline format, playback, formatting). It must match
  `server/internal/replay/timeline.go` and `ios/Packages/AncientCore`. Unit tests: `app/src/test`.
- `data/`: API client (OkHttp + kotlinx.serialization), settings, game constants, saved replays, voice lines.
- `ui/`: the screens. `viewer/`: the 2D replay viewer, drawn on a Compose `Canvas` with the same
  camera model as the iOS `ReplayScene` (world units, markers in dp at any zoom).

## Build (no Android Studio needed)

Java and the Android SDK run in Docker. Build the image once from the Dockerfile in this folder:

```
docker build -t ancient-android-build android/docker
docker run --rm -v "<repo>/android:/w" -v ancient-gradle:/root/.gradle -w /w ancient-android-build \
  ./gradlew --no-daemon testDebugUnitTest assembleRelease
```

The APK is `app/build/outputs/apk/release/app-release.apk`. CI builds it too (`.github/workflows/android.yml`,
artifact `Ancient-apk`).

## Signing

Release builds use `ancient-release.jks` and `keystore.properties` in this folder. Both are gitignored.
**Back them up.** Android only installs an update over an app signed with the same key; with a new key
you must uninstall first and lose saved replays. Without `keystore.properties` the build falls back to
the debug key.

Set `TIMELINE_FILE=/path/to/timeline.json` (uncompressed) to run the real-timeline test.
