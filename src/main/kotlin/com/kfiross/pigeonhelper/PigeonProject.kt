package com.kfiross.pigeonhelper

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile

/** Helpers for locating Flutter/Dart package files and naming Pigeon artifacts. */
object PigeonProject {

    const val PIGEON_IMPORT = "package:pigeon/pigeon.dart"
    private const val MAX_SCAN_BYTES = 512 * 1024
    private const val DEFAULT_ANDROID_PACKAGE = "com.example.app"

    fun isDartFile(file: VirtualFile?): Boolean =
        file != null && !file.isDirectory && file.extension.equals("dart", ignoreCase = true)

    /** True for `.dart` files that import `package:pigeon/pigeon.dart`. */
    fun isPigeonSchema(file: VirtualFile?): Boolean {
        if (!isDartFile(file) || file!!.length > MAX_SCAN_BYTES) return false
        val text: CharSequence = FileDocumentManager.getInstance().getCachedDocument(file)?.charsSequence
            ?: runCatching { VfsUtilCore.loadText(file) }.getOrNull()
            ?: return false
        return text.contains(PIGEON_IMPORT)
    }

    /** Walks up from [start] (file or folder) to the nearest folder containing `pubspec.yaml`. */
    fun findPackageRoot(start: VirtualFile): VirtualFile? {
        var dir: VirtualFile? = if (start.isDirectory) start else start.parent
        while (dir != null) {
            if (dir.findChild("pubspec.yaml") != null) return dir
            dir = dir.parent
        }
        return null
    }

    /** `name:` from pubspec.yaml, or null. */
    fun dartPackageName(root: VirtualFile): String? =
        readText(root.findChild("pubspec.yaml"))
            ?.let { Regex("""(?m)^name:\s*["']?([A-Za-z0-9_]+)""").find(it)?.groupValues?.get(1) }

    /** True when pubspec.yaml declares `flutter: plugin:` (a plugin package, not an app). */
    fun isPluginPackage(root: VirtualFile): Boolean {
        val pubspec = readText(root.findChild("pubspec.yaml")) ?: return false
        return Regex("""(?m)^\s{2,}plugin:\s*$""").containsMatchIn(pubspec) &&
            Regex("""(?m)^\s+platforms:\s*$""").containsMatchIn(pubspec)
    }

    /** What exists in a package, detected once and shown as defaults in the New Schema dialog. */
    data class Layout(
        val plugin: Boolean,
        val dartPackageName: String?,
        /** e.g. `android/app/src/main/kotlin`, or null when there is no android/ folder. */
        val androidSourceDir: String?,
        val androidPackage: String,
        /** Swift output folders, best first (iOS, then macOS for apps). */
        val swiftDirs: List<String>,
        val windowsDir: String?,
        val linuxDir: String?,
        /** `./` for apps, `example/` for plugins that have an example app. */
        val appDirectory: String,
        val hasJniDeps: Boolean,
        val hasFfiDeps: Boolean,
        /** Why JNI can't be used here, or null if it can. */
        val jniUnavailableReason: String?,
        /** Why FFI can't be used here, or null if it can. */
        val ffiUnavailableReason: String?,
    )

    enum class Starter(val label: String) {
        HOST("@HostApi (Dart calls native)"),
        FLUTTER("@FlutterApi (native calls Dart)"),
        BOTH("Both"),
        NONE("None");

        override fun toString() = label
    }

    /** What the user chose in the dialog. */
    data class SchemaOptions(
        val snake: String,
        val pascal: String,
        val starter: Starter = Starter.HOST,
        val android: Boolean,
        val kotlinPackage: String,
        val useJni: Boolean = false,
        val swift: Boolean,
        val useFfi: Boolean = false,
        val ffiModuleName: String = "Runner",
        val windows: Boolean,
        val linux: Boolean,
        val appDirectory: String,
    )

    fun detectLayout(root: VirtualFile): Layout {
        val plugin = isPluginPackage(root)
        val name = dartPackageName(root)
        val pubspec = readText(root.findChild("pubspec.yaml")).orEmpty()
        fun hasDep(dep: String) = Regex("""(?m)^\s+$dep:""").containsMatchIn(pubspec)

        val androidModule = when {
            root.findChild("android")?.isDirectory != true -> null
            !plugin && root.findFileByRelativePath("android/app") != null -> "android/app"
            else -> "android"
        }
        val androidSourceDir = androidModule?.let { sourceDir(root, "$it/src/main") }
        val swiftDirs = swiftDirectories(root, plugin, name)
        val appDirectory = if (plugin && root.findChild("example") != null) "example/" else "./"
        val app = root.findFileByRelativePath(appDirectory.removeSuffix("/").removePrefix("./").ifEmpty { "." })
            ?: if (appDirectory == "./") root else null
        val appLabel = if (appDirectory == "./") "" else appDirectory

        // JNIgen compiles the Kotlin bridge with the app's Gradle wrapper, which Flutter only
        // creates after the first Android build.
        val jniReason = when {
            androidSourceDir == null -> "No android/ folder"
            plugin && app == null -> "No example/ app to compile against"
            app?.findFileByRelativePath("android/gradlew") == null &&
                app?.findFileByRelativePath("android/gradlew.bat") == null ->
                if (appLabel.isEmpty()) "Build the Android app once (flutter build apk) to create android/gradlew"
                else "Build the example app once (cd ${appLabel.removeSuffix("/")} && flutter build apk) to create ${appLabel}android/gradlew"
            else -> null
        }
        // FFIgen needs the compiled iOS/macOS app (the plugin's example/ app for plugins).
        val ffiReason = when {
            swiftDirs.isEmpty() -> "No ios/ or macos/ folder"
            plugin && app == null -> "No example/ app to compile against"
            app?.findChild("ios") == null && app?.findChild("macos") == null -> "No ios/ or macos/ app in $appDirectory"
            else -> null
        }

        return Layout(
            plugin = plugin,
            dartPackageName = name,
            androidSourceDir = androidSourceDir,
            androidPackage = androidModule?.let { androidPackage(root, it) } ?: DEFAULT_ANDROID_PACKAGE,
            swiftDirs = swiftDirs,
            windowsDir = root.findChild("windows")?.takeIf { it.isDirectory }?.let {
                if (!plugin && root.findFileByRelativePath("windows/runner") != null) "windows/runner" else "windows"
            },
            linuxDir = root.findChild("linux")?.takeIf { it.isDirectory }?.let {
                if (!plugin && root.findFileByRelativePath("linux/runner") != null) "linux/runner" else "linux"
            },
            appDirectory = appDirectory,
            hasJniDeps = hasDep("jni") && hasDep("jnigen"),
            hasFfiDeps = hasDep("ffi") && hasDep("objective_c") && hasDep("ffigen"),
            jniUnavailableReason = jniReason,
            ffiUnavailableReason = ffiReason,
        )
    }

    /** Builds the `PigeonOptions(...)` body lines (no indentation) for [o] on top of [layout]. */
    fun pigeonOptionLines(layout: Layout, o: SchemaOptions): List<String> {
        val lines = mutableListOf(
            "dartOut: 'lib/src/pigeon/${o.snake}.g.dart',",
            "dartOptions: DartOptions(),",
        )
        if (o.android) {
            val src = layout.androidSourceDir ?: (if (layout.plugin) "android" else "android/app") + "/src/main/kotlin"
            val jni = if (o.useJni) ", useJni: true" else ""
            lines += "kotlinOut: '$src/${o.kotlinPackage.replace('.', '/')}/${o.pascal}.g.kt',"
            lines += "kotlinOptions: KotlinOptions(package: '${o.kotlinPackage}'$jni),"
        }
        if (o.swift) {
            val dirs = layout.swiftDirs.ifEmpty { listOf(if (layout.plugin) "ios/Classes" else "ios/Runner") }
            val ffi = if (o.useFfi) "useFfi: true, ffiModuleName: '${o.ffiModuleName}'" else ""
            lines += "swiftOut: '${dirs.first()}/${o.pascal}.g.swift',"
            lines += "swiftOptions: SwiftOptions($ffi),"
            dirs.drop(1).forEach { other ->
                lines += "// Also add ${o.pascal}.g.swift to $other (Pigeon writes one Swift file for iOS and macOS)."
            }
        }
        if (o.windows) {
            val dir = layout.windowsDir ?: "windows/runner"
            lines += "cppHeaderOut: '$dir/${o.snake}.g.h',"
            lines += "cppSourceOut: '$dir/${o.snake}.g.cpp',"
            lines += "cppOptions: CppOptions(namespace: '${layout.dartPackageName ?: o.snake}'),"
        }
        if (o.linux) {
            val dir = layout.linuxDir ?: "linux/runner"
            lines += "gobjectHeaderOut: '$dir/${o.snake}.g.h',"
            lines += "gobjectSourceOut: '$dir/${o.snake}.g.cc',"
            lines += "gobjectOptions: GObjectOptions(),"
        }
        if (o.useJni || o.useFfi) lines += "appDirectory: '${o.appDirectory}',"
        layout.dartPackageName?.let { lines += "dartPackageName: '$it'," }
        return lines
    }

    /** Full schema file text. */
    fun schemaContent(layout: Layout, o: SchemaOptions): String = buildString {
        val apiName = if (o.pascal.endsWith("Api")) o.pascal else "${o.pascal}Api"
        append("import 'package:pigeon/pigeon.dart';\n\n")
        append("@ConfigurePigeon(\n  PigeonOptions(\n")
        append(pigeonOptionLines(layout, o).joinToString("\n") { "    $it" })
        append("\n  ),\n)\n")
        if (o.starter == Starter.HOST || o.starter == Starter.BOTH) {
            append("\n@HostApi()\nabstract class $apiName {\n  String getPlatformVersion();\n}\n")
        }
        if (o.starter == Starter.FLUTTER || o.starter == Starter.BOTH) {
            val flutterName = "${o.pascal.removeSuffix("Api")}EventsApi"
            append("\n@FlutterApi()\nabstract class $flutterName {\n  void onEvent(String message);\n}\n")
        }
    }

    /**
     * Folders Swift output can go to, best first. Apps: ios/Runner, macos/Runner.
     * Plugins: shared darwin/ sources, Swift Package Manager layout, then classic Classes/.
     */
    private fun swiftDirectories(root: VirtualFile, plugin: Boolean, name: String?): List<String> {
        val candidates = if (plugin) {
            buildList {
                for (platform in listOf("darwin", "ios", "macos")) {
                    if (name != null) add("$platform/$name/Sources/$name")
                    add("$platform/Classes")
                }
            }
        } else {
            listOf("ios/Runner", "macos/Runner")
        }
        val existing = candidates.filter { root.findFileByRelativePath(it)?.isDirectory == true }
        // A plugin only needs one Swift location (shared darwin or iOS); apps may list iOS + macOS.
        return if (plugin) existing.take(1) else existing
    }

    /**
     * Android package for [module] (`android/app` or `android`): `namespace`, then `applicationId`
     * from build.gradle(.kts), then a plugin's `package:` in pubspec.yaml, then the manifest.
     */
    fun androidPackage(root: VirtualFile, module: String): String {
        val dir = root.findFileByRelativePath(module)
        val gradle = readText(dir?.findChild("build.gradle.kts")) ?: readText(dir?.findChild("build.gradle"))
        if (gradle != null) {
            for (key in listOf("namespace", "applicationId")) {
                Regex("""\b$key\s*=?\s*["']([A-Za-z0-9_.]+)["']""").find(gradle)?.let { return it.groupValues[1] }
            }
        }
        readText(root.findChild("pubspec.yaml"))
            ?.let { Regex("""(?m)^\s+package:\s*["']?([A-Za-z0-9_.]+)""").find(it) }
            ?.let { return it.groupValues[1] }
        readText(dir?.findFileByRelativePath("src/main/AndroidManifest.xml"))
            ?.let { Regex("""package\s*=\s*"([A-Za-z0-9_.]+)"""").find(it) }
            ?.let { return it.groupValues[1] }
        return DEFAULT_ANDROID_PACKAGE
    }

    /** `<main>/kotlin` if present, else `<main>/java` if present, else `<main>/kotlin`. */
    private fun sourceDir(root: VirtualFile, main: String): String = when {
        root.findFileByRelativePath("$main/kotlin") != null -> "$main/kotlin"
        root.findFileByRelativePath("$main/java") != null -> "$main/java"
        else -> "$main/kotlin"
    }

    /** "myApi", "MyApi", "my-api", "my api" → "my_api". */
    fun toSnakeCase(name: String): String =
        name.trim()
            .replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .lowercase()

    /** "my_api", "myApi" → "MyApi". */
    fun toPascalCase(name: String): String =
        toSnakeCase(name).split('_').filter { it.isNotEmpty() }
            .joinToString("") { part -> part.replaceFirstChar { it.uppercaseChar() } }

    val IDENTIFIER = Regex("[A-Za-z][A-Za-z0-9_\\- ]*")

    private fun readText(file: VirtualFile?): String? =
        file?.takeIf { !it.isDirectory }?.let { runCatching { VfsUtilCore.loadText(it) }.getOrNull() }
}
