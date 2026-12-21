package com.notlebedev.direnv.tools

import com.intellij.openapi.project.Project
import org.jetbrains.idea.maven.execution.MavenRunner
import org.jetbrains.idea.maven.project.MavenProjectsManager
import java.nio.file.Path

internal object MavenToolSync {
    fun syncJre(project: Project, sdkName: String) {
        val runner = MavenRunner.getInstanceIfCreated(project) ?: return
        if (runner.settings.jreName != sdkName) {
            runner.settings.setJreName(sdkName)
        }
    }

    fun syncHome(project: Project, home: Path) {
        val manager = MavenProjectsManager.getInstanceIfCreated(project) ?: return
        val generalSettings = manager.generalSettings
        val next = org.jetbrains.idea.maven.project.resolveMavenHomeType(home.toString())
        if (generalSettings.mavenHomeType != next) {
            generalSettings.setMavenHomeType(next)
        }
    }
}
