package com.kfiross.pigeonhelper

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotificationProvider
import java.util.function.Function
import javax.swing.JComponent

/** Banner above Pigeon schema files with one-click Generate and a docs link. */
class PigeonSchemaNotificationProvider : EditorNotificationProvider, DumbAware {

    override fun collectNotificationData(
        project: Project,
        file: VirtualFile,
    ): Function<in FileEditor, out JComponent?>? {
        if (!PigeonProject.isPigeonSchema(file)) return null
        return Function { editor ->
            EditorNotificationPanel(editor, EditorNotificationPanel.Status.Info).apply {
                text = "Pigeon schema file"
                createActionLabel("Generate Pigeon files (Ctrl+Alt+P)") { PigeonRunner.run(project, file) }
                createActionLabel("Pigeon docs") { BrowserUtil.browse("https://pub.dev/packages/pigeon") }
            }
        }
    }
}
