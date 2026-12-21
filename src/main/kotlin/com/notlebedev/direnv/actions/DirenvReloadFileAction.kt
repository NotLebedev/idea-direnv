package com.notlebedev.direnv.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.notlebedev.direnv.service.DirenvEnvironmentService
import java.nio.file.Paths

class DirenvReloadFileAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        project.service<DirenvEnvironmentService>().selectEnvrcFile(Paths.get(file.path))
    }

    override fun update(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        val applicable = file?.name == ".envrc"
        e.presentation.isVisible = applicable
        e.presentation.isEnabled = applicable && e.project != null
    }
}
