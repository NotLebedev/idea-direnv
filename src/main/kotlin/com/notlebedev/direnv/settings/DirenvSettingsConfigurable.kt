package com.notlebedev.direnv.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.notlebedev.direnv.service.DirenvEnvironmentService
import com.notlebedev.direnv.tools.ToolSettingsSync
import javax.swing.JComponent

class DirenvSettingsConfigurable : Configurable {
    private var searchParentsBox: JBCheckBox? = null
    private var syncToolSettingsBox: JBCheckBox? = null
    private var executableField: JBTextField? = null

    override fun getDisplayName(): String = "Direnv"

    override fun createComponent(): JComponent {
        val searchParents = JBCheckBox("Search parent directories for .envrc").apply {
            toolTipText = "When no .envrc exists in the project root, walk up parent directories."
        }
        val syncToolSettings = JBCheckBox("Sync IDE and tool settings from direnv").apply {
            toolTipText = "Apply JAVA_HOME, GRADLE_HOME, and MAVEN_HOME to IDE SDK and build-tool settings."
        }
        val executable = JBTextField().apply {
            emptyText.text = "direnv"
            toolTipText = "Path to the direnv executable. Leave empty to use direnv from PATH."
        }
        searchParentsBox = searchParents
        syncToolSettingsBox = syncToolSettings
        executableField = executable
        return FormBuilder.createFormBuilder()
            .addComponent(searchParents)
            .addVerticalGap(8)
            .addComponent(syncToolSettings)
            .addVerticalGap(8)
            .addLabeledComponent("direnv executable:", executable)
            .panel
    }

    override fun isModified(): Boolean {
        val settings = DirenvSettings.getInstance()
        return searchParentsBox?.isSelected != settings.searchParents ||
            syncToolSettingsBox?.isSelected != settings.syncToolSettings ||
            (executableField?.text?.trim().orEmpty() != settings.direnvExecutable.trim())
    }

    override fun apply() {
        val settings = DirenvSettings.getInstance()
        val oldSearchParents = settings.searchParents
        val oldSync = settings.syncToolSettings
        val oldExecutable = settings.direnvExecutable
        val newSearchParents = searchParentsBox?.isSelected ?: oldSearchParents
        val newSync = syncToolSettingsBox?.isSelected ?: oldSync
        val newExecutable = executableField?.text?.trim().orEmpty()

        settings.searchParents = newSearchParents
        settings.syncToolSettings = newSync
        settings.direnvExecutable = newExecutable

        val projects = ProjectManager.getInstance().openProjects.filterNot { it.isDisposed }
        if (oldSearchParents != newSearchParents || oldExecutable != newExecutable) {
            for (project in projects) {
                project.service<DirenvEnvironmentService>().refreshAsync()
            }
        } else if (newSync && !oldSync) {
            for (project in projects) {
                val service = project.service<DirenvEnvironmentService>()
                service.snapshot?.let { ToolSettingsSync.schedule(project, it) }
            }
        }
    }

    override fun reset() {
        val settings = DirenvSettings.getInstance()
        searchParentsBox?.isSelected = settings.searchParents
        syncToolSettingsBox?.isSelected = settings.syncToolSettings
        executableField?.text = settings.direnvExecutable
    }
}
