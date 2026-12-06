# Kazumi Spatial bridge

The Flutter module runs Kazumi's Dart code in the PICO host without a Flutter view. The host registers `SpatialCoreEvents` with its FlutterEngine's messenger before executing the default Dart entrypoint. The entrypoint initializes Kazumi's local storage, installs `SpatialCoreApi`, and sends `coreReady`. The storage initialization failure uses `coreReady(false, "storage_init_failed")`.

Once ready, Kotlin can call `SpatialCoreApi.getSubject` with a positive Bangumi subject ID. The Dart implementation calls the upstream `BangumiApi.getBangumiInfoByID` through the local Kazumi package. It reports `subject_unavailable` if the upstream method returns no metadata.

## Build and run the PICO probe

Build the release AAR for ARM64 with Flutter 3.50.1. The optional PICO host build needs Android SDK 36 and JDK 21. It uses Kotlin and the Compose compiler 2.4.20 to read the AAR's Kotlin metadata. The invocation-scoped Gradle property lets the pinned WebView plugin use its legacy ProGuard configuration with AGP 9.3. [Flutter Android AAR integration](https://docs.flutter.dev/add-to-app/android/project-setup)

```sh
cd spatial_bridge
flutter pub get --enforce-lockfile
GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.r8.proguardAndroidTxt.disallowed=false" \
  flutter build aar --no-debug --no-profile --target-platform android-arm64
cd ../pico
./gradlew -PkazumiSpatialBridge=true :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.kazumispatial.p66caffa2/.bridge.BridgeProbeActivity
adb logcat -s KazumiCoreBridge
```

The **Kazumi Spatial** launcher opens the Bangumi catalog. The ADB command above opens the bridge probe. Wait for the ready message, select **Look up Bangumi subject 253**, and confirm that the title is displayed. The log shows `coreReady` and `subjectReceived id=253`. The probe retains its engine lease across configuration changes. The catalog and probe share one engine, and the last lease releases it. The ordinary player build uses `./gradlew :app:assembleDebug`.

## Verify discovery, schedule, and collections

In the bridge-enabled catalog, load discovery and the weekly schedule from Bangumi. Open a title, change its collection status, and confirm that it appears in the local collection after reopening the app. Collection changes are stored on the device. The bridge uses read-only Bangumi requests for catalog data.

## Run the local playback fixture

From the repository root, start the fixture in a terminal. It binds to `127.0.0.1:8787`, prints a JSON array of two Kazumi rules and serves the project's synthetic playback samples.

```sh
python3 spatial_bridge/tool/watch_loopback_fixture.py
```

With the Space Pro connected and the bridge-enabled debug APK installed, forward the headset loopback port from a second terminal.

```sh
adb reverse tcp:8787 tcp:8787
```

1. Open the regular spatial launcher, search the Bangumi catalog for **星际牛仔**, and open the title. Select **EP 4** or **Find playback sources**. Use **Import a rule** and paste the printed JSON array. Choose **SpaceOS Loopback Fixture**, run the source search, and open its result.
2. Open **Direct MP4 fixture** and **Direct HLS fixture** in turn to check picture and audio. Then open the fourth episode row, **Episode 4 - Subtitle and source switch fixture**, to play the HLS master with subtitles.
3. Open **Subtitles** / **字幕** in the player. Select **English**, then **简体中文**, and check that the synthetic cue text changes language. Select **Off** to clear the subtitles or **Auto** to use automatic track selection.
4. Pause around three seconds and note the position. Open **Change source** / **切换片源**. The app opens the source picker in Shared Space. Choose **SpaceOS Loopback Alternate**, open its result, and choose the matching fourth episode row. The alternate playlist uses the same HLS footage. Check that it opens paused near the recorded position and clears the previous subtitles. For a different label, the picker offers an explicit keep-position toggle.

**WebView HLS fixture** is prepared for the separate HTML resolver check. Its page uses JavaScript to append a top-level video element with the local playlist as its source. The Pigeon request allows 30 seconds. The host WebView fallback runs only after the Dart bridge classifies the validated episode as HTML and allows up to 10 seconds to find a video.

The host can serve and inspect both source pages, the MP4, the HLS master and segments, and both WebVTT renditions. Verify rule import, playback, subtitle controls, and source switching on the headset.

For the 60-minute playback checks, run `python3 spatial_bridge/tool/watch_loopback_fixture.py --performance` with FFmpeg installed. The main rule adds 61-minute MP4 and HLS episodes remuxed from the bundled 1080p24 H.264/AAC sample, leaving one minute for startup before a steady run. With `--performance-minutes 65`, each sample leaves another four minutes for setup. The HLS playlist uses continuous timestamps. The loopback fixture supports controlled playback over ADB reverse. Measure LAN first-frame latency separately on the PRD's controlled network.

Use `--display-formats` to add FFmpeg-generated 4:3 square-pixel, 9:16 portrait and 4:3 anamorphic episodes. The square-pixel 4:3 clip has two tagged AAC tracks with different tones. These clips exercise screen layout, pixel aspect, and the player’s audio track selector. Both options can be used in the same run.

Use `--network-cases` to add **SpaceOS Playback Header Fixture**. Its MP4 and HLS require the rule's `User-Agent` and `Referer`, including every HLS segment request. They use synthetic values and serve only the existing fixtures.

For LAN first-frame measurement, use `--bind`, `--port`, `--https-origin`, `--tls-cert`, and `--tls-key` with a certificate already trusted by the test device. Use the device-reachable HTTPS origin and add `--performance` for the two 1080p samples. The default 127.0.0.1 server remains available for ADB reverse checks.

When finished, stop the fixture server and remove the port mapping.

```sh
adb reverse --remove tcp:8787
```

The debug APK's Android network policy allows cleartext only for the exact `127.0.0.1` address. The release Android policy denies cleartext. The fixture serves only the project's synthetic media. [Android network security configuration](https://developer.android.com/privacy-and-security/security-config)

## Verify rules and playback preferences

In the bridge-enabled app, import the fixture rule, disable it and reopen playback sources to check that it stays disabled. Enable it to use the fixture again, then remove it and check that it leaves the rule list.

Change private mode, resume playback and automatic next episode in player settings. Reopen the app to check the saved values. Playback and persistence on Space Pro require device validation.

## Back up playback rules

Open **Settings** and select **Export rules**. Choose where to save `kazumi-rules.json` in the Android document picker. The backup includes the upstream settings for all installed rules, including any request headers you entered. Keep the JSON private if those headers contain credentials.

Select **Import rule file** and open the saved file to merge its rules into the current installation. An existing rule retains its local enabled state. A rule added from a backup starts enabled. The paste action remains available for individual rules and smaller batches.

The backup is a compact Kazumi JSON array. The file budget is 128 records, 135,168 UTF-16 code units per record, 17,301,633 code units overall, and 51,904,899 UTF-8 bytes. Paste accepts up to 131,072 code units. Export checks the same limits and validates each rule for reimport before producing the backup.

On a PICO device, use the local playback fixture to verify export, picker cancellation, and import. Disable one rule before exporting, remove it, then restore the backup and check that the newly added rule is enabled and works in source search. [Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)

## Verify WebDAV history with the local fixture

The standard bridge build uses HTTPS for WebDAV. Build the synthetic loopback edition from `spatial_bridge/` with the commands below. The Dart flag adds HTTP support for the exact `127.0.0.1` host. The Gradle flag selects the separate fixture AAR and builds a debug APK with its own app ID and history store.

```sh
GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.r8.proguardAndroidTxt.disallowed=false" \
  flutter build aar --no-debug --no-profile --target-platform android-arm64 \
  --output-dir build/webdav-fixture --dart-define=KAZUMI_WEBDAV_LOOPBACK_FIXTURE=true
cd ../pico
./gradlew -PkazumiSpatialBridge=true -PkazumiWebDavFixture=true :app:assembleDebug
```

Run `dart tool/webdav_loopback_fixture.dart` from `spatial_bridge/` and reverse port 8788 on the selected PICO device. The server runs entirely in memory and holds its state until stopped. The fixture APK uses the app ID `com.example.kazumispatial.p66caffa2.webdavfixture` and can be installed alongside the standard APK.

```sh
adb reverse tcp:8788 tcp:8788
```

Open **Settings → WebDAV** and enter `http://127.0.0.1:8788/dav/`, username `fixture`, and password `local-only`. Choose **Test connection**, then **Save server**. Create a viewing record with the playback fixture, then select **Sync viewing history**. To check import on a second test installation, connect it to the same running server, enter the same settings, sync, and open **Watch history**. The app uses Kazumi's existing WebDAV history directories and snapshot format. The playback source rule must also be installed on the second device to resume an imported record.

When finished, stop the fixture and remove the reverse mapping with `adb reverse --remove tcp:8788`.

## Configure DanDanPlay for an authorized deployment

The bridge uses Kazumi's signed DanDanPlay client. For a deployment authorized by DanDanPlay, place the issued AppId and signing AppSecret in a private JSON build input under the keys `DANDANAPI_APPID` and `DANDANAPI_KEY`. Keep that file outside the checkout. Set `KAZUMI_DANMAKU_DEFINES_FILE` to its path, build the AAR from `spatial_bridge/`, then assemble the opt-in PICO host as above. [DanDanPlay Open API](https://doc.dandanplay.com/open/)

```sh
GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.r8.proguardAndroidTxt.disallowed=false" \
  flutter build aar --no-debug --no-profile --target-platform android-arm64 \
  --dart-define-from-file "$KAZUMI_DANMAKU_DEFINES_FILE"
```

Flutter includes these build-time values in its AOT output. Distribute a credential-bearing APK only within the scope of the issued credentials. The fixture APK is built without credentials and can exercise playback and local progress. A live DanDanPlay lookup needs an authorized build and a matched episode.

## Inspect and export playback diagnostics

From Settings, open **Diagnostics and About** to inspect the build, device model, Android version, and recent typed playback events. **Clear diagnostics** resets the in-memory events. The About section identifies the upstream license and the metadata and comment providers.

With a headset, play a clip and open diagnostics to inspect its output and first-frame events. Choose **Export diagnostic report** and select a local document destination in the Android picker. Check the saved text for those same fields and events. Canceling the picker returns to the report preview. [Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files#create-file)

## Test manual WebDAV history sync

In the bridge-enabled app, open WebDAV from Settings and enter an authorized HTTPS server address and account. **Test connection** checks the entered server without saving the fields. **Save** stores the configuration locally. An unedited password stays saved when the address and account are unchanged.

Choose **Sync viewing history** to merge history through Kazumi's WebDAV sync format. For device validation, play part of a clip before syncing, then verify that its progress is available on the other installation after it syncs with the same server.

The standard bridge build requires HTTPS for WebDAV. For an owned local fixture, build a separate debug APK that accepts HTTP at `127.0.0.1`.

```sh
cd spatial_bridge
GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.r8.proguardAndroidTxt.disallowed=false" \
  flutter build aar --no-debug --no-profile --target-platform android-arm64 \
  --output-dir=build/webdav-fixture --dart-define=KAZUMI_WEBDAV_LOOPBACK_FIXTURE=true
cd ../pico
./gradlew -PkazumiSpatialBridge=true -PkazumiWebDavFixture=true :app:assembleDebug
```

The fixture APK uses the separate application ID `com.example.kazumispatial.p66caffa2.webdavfixture` and its own app storage. From `spatial_bridge/`, run `dart tool/webdav_loopback_fixture.dart`. On the connected test device, use `adb reverse tcp:8788 tcp:8788`. Open the fixture app's WebDAV settings and enter `http://127.0.0.1:8788/dav/` with the synthetic account `fixture` and password `local-only`. Stop the fixture and remove the port mapping when finished.

## Regenerate the Pigeon bindings

Run these commands from `spatial_bridge/` after changing the schema.

```sh
flutter pub get --enforce-lockfile
dart run pigeon --input pigeons/spatial_bridge_api.dart
perl -pi -e 's/[ \t]+$//' lib/src/spatial_bridge_api.g.dart \
  generated/kotlin/com/example/kazumispatial/bridge/SpatialBridgeApi.g.kt
flutter test
```
