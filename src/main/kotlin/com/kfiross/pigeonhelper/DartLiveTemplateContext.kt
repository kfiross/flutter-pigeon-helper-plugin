package com.kfiross.pigeonhelper

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType

/**
 * Live-template context that matches any `.dart` file by extension, so the
 * Pigeon templates work even in IDEs without the Dart plugin (e.g. plain WebStorm).
 */
class DartLiveTemplateContext : TemplateContextType("Dart (Pigeon)") {
    override fun isInContext(templateActionContext: TemplateActionContext): Boolean {
        val file = templateActionContext.file
        val name = file.virtualFile?.name ?: file.originalFile.name
        return name.endsWith(".dart", ignoreCase = true)
    }
}
