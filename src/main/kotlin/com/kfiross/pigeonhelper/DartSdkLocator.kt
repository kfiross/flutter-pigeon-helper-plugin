package com.kfiross.pigeonhelper

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VfsUtilCore
import java.io.File

/**
 * Finds the `dart` executable to run Pigeon with, in this order:
 *  1. FVM for this package: `.fvm/flutter_sdk` (symlink made by `fvm use`), then the version pinned in
 *     `.fvmrc` / `.fvm/fvm_config.json` under `$FVM_CACHE_PATH` or `~/fvm/versions` — searched from the
 *     package root upwards, so a monorepo-level FVM config works too.
 *  2. The Dart SDK configured in the IDE (set by the Flutter/Dart plugins: the "Dart SDK" library).
 *  3. `$FLUTTER_ROOT/bin`, then `PATH`.
 *  4. Common install folders (`~/fvm/default`, `~/flutter`, `~/development/flutter`, Homebrew).
 * Falls back to plain "dart" so the OS error is shown to the user.
 */
object DartSdkLocator {

    private const val DART_SDK_LIBRARY = "Dart SDK"
    private val FVM_VERSION = Regex(""""(?:flutter|flutterSdkVersion)"\s*:\s*"([^"]+)"""")

    fun find(project: Project, packageRoot: File): String =
        fromFvm(packageRoot)
            ?: fromIdeDartSdk(project)
            ?: System.getenv("FLUTTER_ROOT")?.takeIf { it.isNotBlank() }?.let { dartInFlutter(File(it)) }
            ?: fromPath()
            ?: commonLocations()
            ?: "dart"

    // 1. FVM ------------------------------------------------------------------------------------

    private fun fromFvm(packageRoot: File): String? {
        var dir: File? = packageRoot
        while (dir != null) {
            dartInFlutter(File(dir, ".fvm/flutter_sdk"))?.let { return it }
            fvmPinnedVersion(dir)?.let { version ->
                fvmCacheDirs().forEach { cache -> dartInFlutter(File(cache, version))?.let { return it } }
            }
            dir = dir.parentFile
        }
        return null
    }

    private fun fvmPinnedVersion(dir: File): String? =
        listOf(File(dir, ".fvmrc"), File(dir, ".fvm/fvm_config.json"))
            .firstOrNull { it.isFile }
            ?.let { runCatching { it.readText() }.getOrNull() }
            ?.let { FVM_VERSION.find(it)?.groupValues?.get(1) }

    private fun fvmCacheDirs(): List<File> {
        val home = System.getProperty("user.home")
        return listOfNotNull(
            System.getenv("FVM_CACHE_PATH")?.takeIf { it.isNotBlank() }?.let { File(it, "versions") },
            System.getenv("FVM_HOME")?.takeIf { it.isNotBlank() }?.let { File(it, "versions") },
            File(home, "fvm/versions"),
            File(home, ".fvm/versions"),
        )
    }

    // 2. IDE-configured Dart SDK (Flutter / Dart plugins) ---------------------------------------

    private fun fromIdeDartSdk(project: Project): String? = runCatching {
        ReadAction.compute<String?, RuntimeException> {
            val registrar = LibraryTablesRegistrar.getInstance()
            val library = registrar.getLibraryTable(project).getLibraryByName(DART_SDK_LIBRARY)
                ?: registrar.libraryTable.getLibraryByName(DART_SDK_LIBRARY)
                ?: return@compute null
            library.getUrls(OrderRootType.CLASSES).firstNotNullOfOrNull { url ->
                // e.g. file:///Users/me/fvm/versions/3.24.0/bin/cache/dart-sdk/lib/core
                val path = VfsUtilCore.urlToPath(url)
                val idx = path.indexOf("/dart-sdk/")
                val sdkHome = if (idx >= 0) path.substring(0, idx + "/dart-sdk".length) else null
                sdkHome?.let { dartInBin(File(it, "bin")) }
            }
        }
    }.getOrNull()

    // 3–4. Environment and common folders -------------------------------------------------------

    private fun fromPath(): String? =
        if (SystemInfo.isWindows) {
            PathEnvironmentVariableUtil.findExecutableInWindowsPath("dart").takeIf { it != "dart" }
        } else {
            PathEnvironmentVariableUtil.findInPath("dart")?.absolutePath
        }

    private fun commonLocations(): String? {
        val home = System.getProperty("user.home")
        return listOf("fvm/default", "flutter", "development/flutter", "dev/flutter", "sdk/flutter")
            .firstNotNullOfOrNull { dartInFlutter(File(home, it)) }
            ?: listOf("/opt/homebrew/bin", "/usr/local/bin").firstNotNullOfOrNull { dartInBin(File(it)) }
    }

    // Helpers -----------------------------------------------------------------------------------

    /** `dart` inside a Flutter SDK folder (its `bin/dart` wrapper, else the bundled Dart SDK). */
    private fun dartInFlutter(flutterHome: File): String? =
        dartInBin(File(flutterHome, "bin")) ?: dartInBin(File(flutterHome, "bin/cache/dart-sdk/bin"))

    private fun dartInBin(bin: File): String? {
        val names = if (SystemInfo.isWindows) listOf("dart.bat", "dart.exe") else listOf("dart")
        return names.map { File(bin, it) }.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }
}
