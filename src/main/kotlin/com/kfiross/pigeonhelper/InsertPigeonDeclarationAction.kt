package com.kfiross.pigeonhelper

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.InputValidator
import com.intellij.openapi.ui.Messages

/**
 * Code › Generate (Alt+Insert) entries, shown only in Pigeon schema files.
 * Each asks for a name, then for members (one per line), and inserts the declaration at the caret.
 */
abstract class InsertPigeonDeclarationAction(private val kind: Kind) : AnAction(), DumbAware {

    enum class Kind(
        val title: String,
        val defaultName: String,
        val membersPrompt: String,
        val membersExample: String,
    ) {
        DATA_CLASS(
            "Pigeon Data Class", "DeviceInfo",
            "Fields, one per line as \"Type name\" (append ? for nullable):",
            "String model\nint? sdkVersion\nbool isPhysicalDevice",
        ),
        HOST_API(
            "Pigeon @HostApi", "DeviceApi",
            "Methods implemented natively, one per line (prefix with @async for async):",
            "String getPlatformVersion()\n@async DeviceInfo getDeviceInfo()",
        ),
        FLUTTER_API(
            "Pigeon @FlutterApi", "DeviceEventsApi",
            "Methods implemented in Dart, one per line:",
            "void onBatteryChanged(int level)",
        ),
        ENUM(
            "Pigeon Enum", "Status",
            "Values, one per line:",
            "idle\nrunning\nfailed",
        ),
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabledAndVisible = e.project != null && editor != null &&
            PigeonProject.isDartFile(file) &&
            editor.document.charsSequence.contains(PigeonProject.PIGEON_IMPORT)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return

        val rawName = Messages.showInputDialog(
            project, "Name:", kind.title, Messages.getQuestionIcon(), kind.defaultName, NameValidator,
        )?.trim() ?: return
        val name = PigeonProject.toPascalCase(rawName)

        val members = Messages.showMultilineInputDialog(
            project, kind.membersPrompt, kind.title, kind.membersExample, Messages.getQuestionIcon(), null,
        ) ?: return
        val lines = members.lines().map { it.trim().removeSuffix(";").removeSuffix(",").trim() }.filter { it.isNotEmpty() }

        val code = render(kind, name, lines)

        WriteCommandAction.writeCommandAction(project).withName("Insert ${kind.title}").run<RuntimeException> {
            val document = editor.document
            val caret = editor.caretModel.offset
            val line = document.getLineNumber(caret)
            val lineStart = document.getLineStartOffset(line)
            val lineEnd = document.getLineEndOffset(line)
            val lineIsBlank = document.charsSequence.subSequence(lineStart, lineEnd).isBlank()

            val (offset: Int, text: String) = if (lineIsBlank) {
                document.deleteString(lineStart, lineEnd)
                lineStart to code
            } else {
                lineEnd to "\n\n$code"
            }
            document.insertString(offset, text)
            editor.caretModel.moveToOffset(offset + text.length)
            editor.scrollingModel.scrollToCaret(ScrollType.MAKE_VISIBLE)
        }
    }

    private object NameValidator : InputValidator {
        override fun checkInput(inputString: String?): Boolean =
            inputString != null && PigeonProject.IDENTIFIER.matches(inputString.trim())

        override fun canClose(inputString: String?): Boolean = checkInput(inputString)
    }

    companion object {
        fun render(kind: Kind, name: String, lines: List<String>): String = when (kind) {
            Kind.DATA_CLASS -> renderDataClass(name, lines)
            Kind.HOST_API -> renderApi("@HostApi()", name, lines)
            Kind.FLUTTER_API -> renderApi("@FlutterApi()", name, lines)
            Kind.ENUM -> renderEnum(name, lines)
        }

        private fun renderDataClass(name: String, lines: List<String>): String {
            // "String? name" → type "String?", field "name"
            val fields = lines.mapNotNull { line ->
                val idx = line.lastIndexOf(' ')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            if (fields.isEmpty()) return "class $name {\n}\n"
            val params = fields.joinToString(", ") { (type, field) ->
                if (type.endsWith("?")) "this.$field" else "required this.$field"
            }
            val body = fields.joinToString("\n") { (type, field) -> "  $type $field;" }
            return "class $name {\n  $name({$params});\n\n$body\n}\n"
        }

        private fun renderApi(annotation: String, name: String, lines: List<String>): String {
            val methods = lines.joinToString("\n\n") { line ->
                val method = if (line.endsWith(")")) "$line;" else line
                if (method.startsWith("@async")) {
                    "  @async\n  ${method.removePrefix("@async").trim()}"
                } else {
                    "  $method"
                }
            }
            return "$annotation\nabstract class $name {\n$methods\n}\n"
        }

        private fun renderEnum(name: String, lines: List<String>): String {
            val values = lines.map { PigeonProject.toSnakeCase(it).split('_').let { parts ->
                parts.first() + parts.drop(1).joinToString("") { p -> p.replaceFirstChar { c -> c.uppercaseChar() } }
            } }.filter { it.isNotEmpty() }
            return if (values.isEmpty()) "enum $name {\n}\n" else "enum $name {\n${values.joinToString(",\n") { "  $it" }},\n}\n"
        }
    }
}

class InsertPigeonDataClassAction : InsertPigeonDeclarationAction(Kind.DATA_CLASS)
class InsertPigeonHostApiAction : InsertPigeonDeclarationAction(Kind.HOST_API)
class InsertPigeonFlutterApiAction : InsertPigeonDeclarationAction(Kind.FLUTTER_API)
class InsertPigeonEnumAction : InsertPigeonDeclarationAction(Kind.ENUM)
