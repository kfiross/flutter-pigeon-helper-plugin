package com.kfiross.pigeonhelper

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.dsl.builder.COLUMNS_MEDIUM
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import com.intellij.ui.dsl.builder.toNullableProperty
import com.intellij.ui.layout.and
import com.intellij.ui.layout.or
import javax.swing.JComponent

/**
 * Options for New › Pigeon Schema File. Defaults come from [detected] (detected folders, package,
 * existing dependencies); the user can switch platforms and native interop (JNI / FFI) on or off.
 */
class NewPigeonSchemaDialog(
    project: Project,
    private val detected: PigeonProject.Layout,
    private val location: String,
    /** Returns a message if a schema with this snake_case name would clash with existing files. */
    private val nameConflict: (String) -> String? = { null },
) : DialogWrapper(project) {

    // Start with a name that doesn't clash: messages, messages_2, messages_3, …
    var name = generateSequence(1) { it + 1 }
        .map { if (it == 1) "messages" else "messages_$it" }
        .first { nameConflict(it) == null }
    var starter = PigeonProject.Starter.HOST
    private val hasAndroid = detected.androidSourceDir != null
    private val hasSwift = detected.swiftDirs.isNotEmpty()
    private val hasWindows = detected.windowsDir != null
    private val hasLinux = detected.linuxDir != null

    private val canJni = detected.jniUnavailableReason == null
    private val canFfi = detected.ffiUnavailableReason == null

    var android = hasAndroid
    var kotlinPackage = detected.androidPackage
    var useJni = false
    var addJniDeps = !detected.hasJniDeps
    var swift = hasSwift
    var useFfi = false
    var ffiModuleName = "Runner"
    var addFfiDeps = !detected.hasFfiDeps
    var windows = hasWindows
    var linux = hasLinux
    var appDirectory = detected.appDirectory

    private lateinit var dialogPanel: DialogPanel

    init {
        title = "New Pigeon Schema File"
        setOKButtonText("Create")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val jniReason = detected.jniUnavailableReason
        val ffiReason = detected.ffiUnavailableReason
        lateinit var androidCb: Cell<JBCheckBox>
        lateinit var jniCb: Cell<JBCheckBox>
        lateinit var swiftCb: Cell<JBCheckBox>
        lateinit var ffiCb: Cell<JBCheckBox>

        dialogPanel = panel {
            row("Name:") {
                textField().bindText(::name).columns(COLUMNS_MEDIUM).focused()
                    .comment("Created in $location")
                    .validationOnInput { nameError(it.text)?.let { msg -> error(msg) } }
                    .validationOnApply { nameError(it.text)?.let { msg -> error(msg) } }
            }
            row("Starter API:") {
                comboBox(PigeonProject.Starter.values().toList()).bindItem(::starter.toNullableProperty())
            }
            row("Platforms:") {
                // Platforms without a folder in this project are unchecked and disabled.
                androidCb = checkBox("Android").bindSelected(::android).enabled(hasAndroid)
                swiftCb = checkBox("iOS / macOS").bindSelected(::swift).enabled(hasSwift)
                checkBox("Windows").bindSelected(::windows).enabled(hasWindows)
                checkBox("Linux").bindSelected(::linux).enabled(hasLinux)
            }.rowComment(platformsComment())
            row("Native interop:") {
                // Disabled (and unchecked) when it can't work in this project; otherwise follows its platform.
                jniCb = checkBox("JNI (Android)").bindSelected(::useJni)
                    .applyToComponent { toolTipText = jniReason }
                    .let { if (canJni) it.enabledIf(androidCb.selected) else it.enabled(false) }
                ffiCb = checkBox("FFI (iOS / macOS)").bindSelected(::useFfi)
                    .applyToComponent { toolTipText = ffiReason }
                    .let { if (canFfi) it.enabledIf(swiftCb.selected) else it.enabled(false) }
            }.rowComment(interopComment())

            collapsibleGroup("Advanced") {
                row("Kotlin package:") {
                    textField().bindText(::kotlinPackage).columns(COLUMNS_MEDIUM)
                        .comment(detected.androidSourceDir ?: "No android/ folder found")
                        .validationOnApply {
                            if (!android || PACKAGE.matches(it.text.trim())) null
                            else error("Use a package like com.example.app")
                        }
                }.enabledIf(androidCb.selected)
                row("Swift module:") {
                    textField().bindText(::ffiModuleName).columns(COLUMNS_MEDIUM)
                        .comment("Must match your app's Swift module name")
                }.enabledIf(swiftCb.selected and ffiCb.selected)
                row("App directory:") {
                    textField().bindText(::appDirectory).columns(COLUMNS_MEDIUM)
                        .comment("Compiled app used by JNIgen / FFIgen: ./ for apps, example/ for plugins")
                }.enabledIf((androidCb.selected and jniCb.selected) or (swiftCb.selected and ffiCb.selected))
                if (!detected.hasJniDeps) {
                    row { checkBox("Add jni and jnigen 1.0.0 to pubspec.yaml").bindSelected(::addJniDeps) }
                        .enabledIf(androidCb.selected and jniCb.selected)
                }
                if (!detected.hasFfiDeps) {
                    row { checkBox("Add ffi, objective_c and ffigen 21.0.0 to pubspec.yaml").bindSelected(::addFfiDeps) }
                        .enabledIf(swiftCb.selected and ffiCb.selected)
                }
            }.apply { expanded = false } // hidden until the user clicks "Advanced"
        }
        return dialogPanel
    }

    /** Invalid name, or a clash with an existing schema / generated file. */
    private fun nameError(text: String): String? {
        if (!PigeonProject.IDENTIFIER.matches(text.trim())) return "Use letters, digits and underscores"
        return nameConflict(snakeName(text))
    }

    private fun snakeName(text: String) = PigeonProject.toSnakeCase(text).removeSuffix("_api").ifEmpty { "messages" }

    private fun platformsComment(): String {
        val missing = buildList {
            if (!hasAndroid) add("android/")
            if (!hasSwift) add("ios/ or macos/")
            if (!hasWindows) add("windows/")
            if (!hasLinux) add("linux/")
        }
        return if (missing.isEmpty()) "All platform folders found in your project"
        else "Not in this project: ${missing.joinToString(", ")}"
    }

    private fun interopComment(): String {
        val reasons = listOfNotNull(
            detected.jniUnavailableReason?.let { "JNI: $it" },
            detected.ffiUnavailableReason?.let { "FFI: $it" },
        )
        val base = "Preview feature. Leave off for regular platform channels."
        return if (reasons.isEmpty()) base else "$base<br/>${reasons.joinToString("<br/>")}"
    }

    override fun doValidateAll(): List<ValidationInfo> = dialogPanel.validateAll()

    override fun doOKAction() {
        dialogPanel.apply()
        super.doOKAction()
    }

    fun toOptions(): PigeonProject.SchemaOptions {
        val snake = snakeName(name)
        return PigeonProject.SchemaOptions(
            snake = snake,
            pascal = PigeonProject.toPascalCase(snake),
            starter = starter,
            android = hasAndroid && android,
            kotlinPackage = kotlinPackage.trim(),
            useJni = canJni && hasAndroid && android && useJni,
            swift = hasSwift && swift,
            useFfi = canFfi && hasSwift && swift && useFfi,
            ffiModuleName = ffiModuleName.trim().ifEmpty { "Runner" },
            windows = hasWindows && windows,
            linux = hasLinux && linux,
            appDirectory = appDirectory.trim().ifEmpty { "./" },
        )
    }

    /** `dart pub add` arguments for the native-interop dependencies the user asked to add. */
    fun dependenciesToAdd(): List<String> = buildList {
        if (canJni && android && useJni && addJniDeps && !detected.hasJniDeps) addAll(listOf("jni", "dev:jnigen:1.0.0"))
        if (canFfi && swift && useFfi && addFfiDeps && !detected.hasFfiDeps) addAll(listOf("ffi", "objective_c", "dev:ffigen:21.0.0"))
    }

    private companion object {
        val PACKAGE = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    }
}