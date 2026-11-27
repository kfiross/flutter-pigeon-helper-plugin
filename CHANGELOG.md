# Changelog

All notable changes to **Flutter Pigeon Helper** are documented here.
Versions follow [Semantic Versioning](https://semver.org). The version is set
once in `gradle.properties` (`pluginVersion`); the section matching that
version is shown as the plugin's "What's New" in the IDE.

## [1.0.0] - 2026-11-24

### Added
- Live templates `pigeoncfg`, `pigeonfile`, `pigeonhost` and `pigeonflutter`, available only in `.dart` files.
- **Generate Pigeon Files** action in the editor and Project view context menus, and on `Ctrl+Alt+P`.
- Runs `dart run pigeon --input <file>` from the nearest `pubspec.yaml` folder in the background, refreshes generated files, and shows a success or error notification.
- Finds `dart` automatically: FVM (`.fvm/flutter_sdk`, `.fvmrc` / `.fvm/fvm_config.json` → `~/fvm/versions/<version>`, also from a parent folder), then the Dart SDK configured in the IDE by the Flutter/Dart plugins, then `FLUTTER_ROOT`, `PATH` and common install folders. Works on Windows too.
- **New › Pigeon Schema File** dialog: name, starter API (`@HostApi`, `@FlutterApi`, both or none), platform checkboxes pre-selected from the project's folders (platforms without a folder are unchecked and disabled), and **JNI** (Android) / **FFI** (iOS/macOS) native-interop checkboxes, disabled with the reason shown when they can't work in the project (platform missing, no example app, or Android not built yet so `android/gradlew` doesn't exist). A collapsed **Advanced** section holds the Kotlin package, Swift module name, `appDirectory`, and options to add `jni` + `jnigen 1.0.0` or `ffi` + `objective_c` + `ffigen 21.0.0` to `pubspec.yaml` automatically. The schema is created in `pigeons/` when run on the package root, with the Dart package name from `pubspec.yaml`.
- Platform detection for new schemas: writes outputs only for platforms whose folder exists — Android (Kotlin), iOS/macOS (Swift), Windows (C++), Linux (GObject) — using the app layout (`android/app`, `ios/Runner`, `windows/runner`, `linux/runner`) or the plugin layout (`android/`, shared `darwin/`, Swift Package Manager `Sources/<name>`, `Classes/`). The Android package comes from `namespace`/`applicationId`, the plugin's `package:` in `pubspec.yaml`, or the manifest; `kotlin/` vs `java/` source folders are respected.
- **Generate (Alt+Insert)** in schema files: Pigeon Data Class, `@HostApi`, `@FlutterApi` and Enum, each prompting for a name and members.
- `useJni: true` support: **Generate** checks that `jni` and `jnigen` are in `pubspec.yaml`, then runs Pigeon, compiles the Kotlin bridge (`gradlew compileReleaseKotlin` in `<appDirectory>/android`, or `example/android` for plugins), and runs Pigeon again so JNIgen can write the `*.g.jni.dart` bindings.
- Plugin icon (`META-INF/pluginIcon.svg` + `pluginIcon_dark.svg`), shown in Settings › Plugins and on JetBrains Marketplace.
- Banner on top of Pigeon schema files with a one-click **Generate Pigeon files** link and a link to the Pigeon docs.
