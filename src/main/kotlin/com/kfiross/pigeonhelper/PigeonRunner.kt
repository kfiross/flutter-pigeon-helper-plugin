package com.kfiross.pigeonhelper

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.EnvironmentUtil
import java.io.File

/** Runs `dart run pigeon --input <file>` in the background and reports the result. Call on the EDT. */
object PigeonRunner {

    private val LOG = Logger.getInstance(PigeonRunner::class.java)
    private const val NOTIFICATION_GROUP = "Pigeon Helper"
    private const val TIMEOUT_MS = 120_000
    private const val GRADLE_TIMEOUT_MS = 600_000
    private val USE_JNI = Regex("""\buseJni\s*:\s*true""")
    private val APP_DIRECTORY = Regex("""\bappDirectory\s*:\s*['"]([^'"]*)['"]""")

    fun run(project: Project, file: VirtualFile) {
        FileDocumentManager.getInstance().saveAllDocuments()

        // Pigeon must run from the Dart package root (folder with pubspec.yaml),
        // which is not always the IDE project root (monorepos, nested apps).
        val packageRoot = PigeonProject.findPackageRoot(file)
            ?: project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }
        if (packageRoot == null) {
            notify(project, "Pigeon generation failed", "Could not find a pubspec.yaml for ${escape(file.name)}.", NotificationType.ERROR)
            return
        }
        val relativeInput = VfsUtilCore.getRelativePath(file, packageRoot, '/') ?: file.path

        val schemaText = runCatching { VfsUtilCore.loadText(file) }.getOrDefault("")
        val useJni = USE_JNI.containsMatchIn(schemaText)
        val appDirectory = APP_DIRECTORY.find(schemaText)?.groupValues?.get(1)

        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Running Flutter Pigeon…", true) {
            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = true
                val root = File(packageRoot.path)
                val dart = DartSdkLocator.find(project, root)
                LOG.info("Pigeon: using dart at $dart (useJni=$useJni)")

                val pigeon = { GeneralCommandLine(dart, "run", "pigeon", "--input", relativeInput) }
                val result: StepResult = if (!useJni) {
                    indicator.text = "dart run pigeon --input $relativeInput"
                    StepResult("pigeon", execute(pigeon(), root, indicator, TIMEOUT_MS))
                } else {
                    runWithJni(root, appDirectory, pigeon, relativeInput, indicator)
                }

                ApplicationManager.getApplication().invokeLater({
                    // Pick up the generated .dart/.kt/.swift files.
                    VfsUtil.markDirtyAndRefresh(true, true, true, packageRoot)
                    report(project, relativeInput, result)
                }, project.disposed)
            }
        })
    }

    /**
     * `useJni: true` flow. JNIgen (run by Pigeon) reads *compiled* Kotlin classes, so the Kotlin
     * bridge Pigeon writes must be compiled before `*.g.jni.dart` can be produced:
     *   1. pigeon            → writes the Kotlin bridge (the JNI step may fail here — expected)
     *   2. gradlew compileReleaseKotlin in <appDirectory>/android
     *   3. pigeon again      → JNIgen succeeds and writes `*.g.jni.dart`
     */
    private fun runWithJni(
        root: File,
        appDirectory: String?,
        pigeon: () -> GeneralCommandLine,
        input: String,
        indicator: ProgressIndicator,
    ): StepResult {
        missingJniDependencies(root)?.let { return StepResult("setup", Result.failure(IllegalStateException(it))) }

        indicator.text = "1/3 · dart run pigeon --input $input"
        val first = execute(pigeon(), root, indicator, TIMEOUT_MS)
        // dart itself couldn't start, or the user cancelled: no point compiling.
        if (first.isFailure || indicator.isCanceled) return StepResult("pigeon", first)

        // appDirectory from the schema; otherwise this package, or example/ for a plugin.
        val appDir = appDirectory ?: when {
            File(root, "android/gradlew").isFile -> "."
            File(root, "example/android/gradlew").isFile -> "example"
            else -> "."
        }
        val androidDir = File(File(root, appDir), "android").normalize()
        val gradlew = File(androidDir, if (SystemInfo.isWindows) "gradlew.bat" else "gradlew")
        if (!gradlew.isFile) {
            return StepResult(
                "setup",
                Result.failure(IllegalStateException(
                    "useJni needs the Android app's Gradle wrapper, but ${gradlew.path} was not found. " +
                        "For a plugin, set appDirectory: 'example/' in PigeonOptions.",
                )),
            )
        }
        indicator.text = "2/3 · Compiling Kotlin (gradlew compileReleaseKotlin)"
        val gradleCmd = if (gradlew.canExecute() || SystemInfo.isWindows) {
            GeneralCommandLine(gradlew.absolutePath, "compileReleaseKotlin")
        } else {
            GeneralCommandLine("/bin/sh", gradlew.absolutePath, "compileReleaseKotlin")
        }
        if (EnvironmentUtil.getValue("JAVA_HOME").isNullOrBlank()) {
            // GUI-launched IDEs often have no JAVA_HOME; use the IDE's own JetBrains Runtime.
            gradleCmd.withEnvironment("JAVA_HOME", System.getProperty("java.home"))
        }
        val compiled = execute(gradleCmd, androidDir, indicator, GRADLE_TIMEOUT_MS)
        if (compiled.getOrNull()?.exitCode != 0 || indicator.isCanceled) return StepResult("gradle", compiled)

        indicator.text = "3/3 · dart run pigeon --input $input (JNIgen)"
        return StepResult("pigeon", execute(pigeon(), root, indicator, TIMEOUT_MS))
    }

    /** Pigeon's JNI mode needs `jni` and `jnigen` in pubspec.yaml; returns a message if missing. */
    private fun missingJniDependencies(root: File): String? {
        val pubspec = runCatching { File(root, "pubspec.yaml").readText() }.getOrDefault("")
        val missing = listOf("jni", "jnigen").filterNot { Regex("""(?m)^\s+$it:""").containsMatchIn(pubspec) }
        if (missing.isEmpty()) return null
        return "useJni: true needs ${missing.joinToString(" and ")} in pubspec.yaml. Run: " +
            (if ("jni" in missing) "flutter pub add jni; " else "") +
            (if ("jnigen" in missing) "flutter pub add dev:jnigen:1.0.0" else "")
    }

    private fun execute(cmd: GeneralCommandLine, workDir: File, indicator: ProgressIndicator, timeout: Int): Result<ProcessOutput> =
        try {
            cmd.withWorkDirectory(workDir)
                .withCharset(Charsets.UTF_8)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            Result.success(CapturingProcessHandler(cmd).runProcessWithProgressIndicator(indicator, timeout))
        } catch (ex: ExecutionException) {
            Result.failure(ex)
        }

    /** `dart pub add <deps>` in [root] (e.g. jni, dev:jnigen:1.0.0) in the background, then refresh. */
    fun addDependencies(project: Project, root: VirtualFile, deps: List<String>) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Adding Pigeon dependencies…", true) {
            override fun run(indicator: ProgressIndicator) {
                val dir = File(root.path)
                indicator.text = "dart pub add ${deps.joinToString(" ")}"
                val cmd = GeneralCommandLine(listOf(DartSdkLocator.find(project, dir), "pub", "add") + deps)
                val outcome = execute(cmd, dir, indicator, TIMEOUT_MS)
                ApplicationManager.getApplication().invokeLater({
                    VfsUtil.markDirtyAndRefresh(true, false, true, root)
                    val output = outcome.getOrNull()
                    if (output != null && output.exitCode == 0) {
                        notify(project, "Dependencies added", escape(deps.joinToString(", ")), NotificationType.INFORMATION)
                    } else {
                        val msg = outcome.exceptionOrNull()?.message
                            ?: output?.let { it.stderr.ifBlank { it.stdout } }.orEmpty()
                        notify(
                            project, "Could not add dependencies",
                            escape("dart pub add ${deps.joinToString(" ")}: " + StringUtil.shortenTextWithEllipsis(msg.trim(), 1200, 0)),
                            NotificationType.ERROR,
                        )
                    }
                }, project.disposed)
            }
        })
    }

    private class StepResult(val step: String, val outcome: Result<ProcessOutput>)

    private fun report(project: Project, input: String, result: StepResult) {
        val outcome = result.outcome
        val error = outcome.exceptionOrNull()
        if (error is IllegalStateException) {
            notify(project, "Pigeon setup needed", escape(error.message.orEmpty()), NotificationType.ERROR)
            return
        }
        if (error != null && result.step == "gradle") {
            notify(project, "Kotlin compile failed", "Could not run Gradle: ${escape(error.message.orEmpty())}", NotificationType.ERROR)
            return
        }
        if (error != null) {
            LOG.warn("Failed to start dart", error)
            notify(
                project, "Pigeon generation failed",
                "Could not run <code>dart</code>: ${escape(error.message.orEmpty())}<br/>" +
                    "Looked for: FVM (<code>.fvm/flutter_sdk</code>, <code>.fvmrc</code>), the IDE's Dart SDK " +
                    "(Settings › Languages &amp; Frameworks › Flutter/Dart), FLUTTER_ROOT and PATH.",
                NotificationType.ERROR,
            )
            return
        }
        val output = outcome.getOrThrow()
        when {
            output.isCancelled -> notify(project, "Pigeon generation cancelled", escape(input), NotificationType.WARNING)
            output.isTimeout -> notify(
                project, "Pigeon generation timed out",
                "No result after ${TIMEOUT_MS / 1000}s for ${escape(input)}.", NotificationType.ERROR,
            )
            output.exitCode == 0 -> notify(
                project, "Pigeon generated successfully",
                "Generated outputs from <code>${escape(input)}</code>", NotificationType.INFORMATION,
            )
            result.step == "gradle" -> {
                val raw = (output.stdout + "\n" + output.stderr).trim().ifBlank { "Exit code ${output.exitCode}" }
                LOG.info("gradle compileReleaseKotlin failed (exit ${output.exitCode}):\n$raw")
                notify(
                    project, "Kotlin compile failed (needed for useJni)",
                    // Gradle puts the useful part at the end.
                    escape(StringUtil.shortenTextWithEllipsis(raw, 1500, 1400)).replace("\n", "<br/>"),
                    NotificationType.ERROR,
                )
            }
            else -> {
                val raw = output.stderr.ifBlank { output.stdout }.ifBlank { "Exit code ${output.exitCode}" }
                LOG.info("pigeon failed (exit ${output.exitCode}):\nSTDOUT:\n${output.stdout}\nSTDERR:\n${output.stderr}")
                notify(
                    project, "Pigeon generation failed",
                    escape(StringUtil.shortenTextWithEllipsis(raw.trim(), 1500, 0)).replace("\n", "<br/>"),
                    NotificationType.ERROR,
                )
            }
        }
    }

    fun notify(project: Project, title: String, content: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(title, content, type)
            .notify(project)
    }

    private fun escape(text: String): String = StringUtil.escapeXmlEntities(text)
}
