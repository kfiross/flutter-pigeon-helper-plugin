# Flutter Pigeon Helper

IntelliJ Platform plugin for **Android Studio** and **WebStorm** (build 242+, i.e. 2024.2 and newer) that speeds up working with [Flutter Pigeon](https://pub.dev/packages/pigeon).

Current version: **1.0.0** · see [CHANGELOG.md](CHANGELOG.md)

## Features

### Create

- **New › Pigeon Schema File**: right-click a folder (or the project root) → **New → Pigeon Schema File**, then enter a name such as `device_info` and press Enter. This creates `pigeons/device_info.dart` with `@ConfigurePigeon` and a `DeviceInfoApi` `@HostApi`. The dialog also lets you pick the starter API, untick platforms, turn on **JNI** / **FFI** native interop, and (under **Advanced**) change the Kotlin package, Swift module, `appDirectory`, and have the required native-interop packages added to `pubspec.yaml`. Output paths are detected from the folders that exist:
  | Platform | App | Plugin package |
  |---|---|---|
  | Android (Kotlin) | `android/app/src/main/kotlin\|java/<package>/` | `android/src/main/kotlin\|java/<package>/` |
  | iOS / macOS (Swift) | `ios/Runner/` (macOS: comment to add the same file) | `darwin/<name>/Sources/<name>/`, `darwin/Classes/`, `ios/…` |
  | Windows (C++) | `windows/runner/` | `windows/` |
  | Linux (GObject) | `linux/runner/` | `linux/` |
  Platforms whose folder is missing are left out. The Android package comes from `namespace` / `applicationId`, the plugin's `package:` in `pubspec.yaml`, or `AndroidManifest.xml`.
- **Generate menu**: inside a schema file press <kbd>Alt</kbd>+<kbd>Insert</kbd> (<kbd>⌘</kbd>+<kbd>N</kbd> on macOS) and pick **Pigeon Data Class…**, **Pigeon @HostApi…**, **Pigeon @FlutterApi…** or **Pigeon Enum…**. Enter a name and members (one per line); the declaration is inserted at the caret.
  | You type | You get |
  |---|---|
  | `String model`<br>`int? sdkVersion` | `class DeviceInfo { DeviceInfo({required this.model, this.sdkVersion}); String model; int? sdkVersion; }` |
  | `@async DeviceInfo getDeviceInfo()` | `@async` + `DeviceInfo getDeviceInfo();` |
- **Schema banner**: every Pigeon schema file shows a bar at the top with **Generate Pigeon files** and **Pigeon docs**.
### Live templates

| Live template | Inserts |
|---|---|
| `pigeoncfg` | `@ConfigurePigeon(PigeonOptions(...))` |
| `pigeonfile` | Full schema file: import + config + `@HostApi` |
| `pigeonhost` | `@HostApi() abstract class …` |
| `pigeonflutter` | `@FlutterApi() abstract class …` |

Templates only appear in `.dart` files. Type the abbreviation and press <kbd>Tab</kbd>.

**Generate Pigeon Files**: right-click a `.dart` file (editor or Project view) or press <kbd>Ctrl</kbd>+<kbd>Alt</kbd>+<kbd>P</kbd>. The plugin saves all files, runs `dart run pigeon --input <file>` from the nearest `pubspec.yaml` folder in the background, refreshes the generated files, and shows a notification.

> **Native interop (`useJni: true`)**: Generate runs three steps automatically: Pigeon → `gradlew compileReleaseKotlin` → Pigeon again, because JNIgen needs the compiled Kotlin bridge to write `*.g.jni.dart`. It needs `jni` and `jnigen 1.0.0` in `pubspec.yaml`. The New Schema dialog can add them for you, or run `flutter pub add jni` and `flutter pub add dev:jnigen:1.0.0`. The Android app must have been built once so `android/gradlew` exists.

> Requires `pigeon` in your `dev_dependencies`. The Dart SDK is found automatically: FVM (`.fvm/flutter_sdk` or `.fvmrc`), then the Flutter/Dart SDK set in the IDE, then `FLUTTER_ROOT` / `PATH`.

## Build

Needs JDK 21. Gradle uses the one bundled with Android Studio, or downloads it automatically. The Gradle wrapper downloads Gradle 9.2.1 on first run.

```bash
./gradlew buildPlugin          # → build/distributions/pigeon-helper-plugin-1.0.0.zip
./gradlew runAndroidStudio     # your installed Android Studio, in a separate sandbox
./gradlew runIde               # a downloaded IntelliJ IDEA sandbox
./gradlew verifyPlugin         # check compatibility against real IDE versions
```

## Install

**Settings → Plugins → ⚙️ → Install Plugin from Disk…** → choose the ZIP → restart the IDE.


#### Flutter and the related logo are trademarks of Google LLC. This plugin is not endorsed by or affiliated with Google LLC
 