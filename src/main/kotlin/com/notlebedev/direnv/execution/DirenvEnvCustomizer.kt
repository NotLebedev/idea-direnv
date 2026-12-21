package com.notlebedev.direnv.execution

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CommandLineEnvCustomizer
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.notlebedev.direnv.service.DirenvEnvironmentService
import java.nio.file.Path
import java.nio.file.Paths

class DirenvEnvCustomizer : CommandLineEnvCustomizer {
    override fun customizeEnv(commandLine: GeneralCommandLine, environment: MutableMap<String, String>) {
        val workDir = commandLine.workingDirectory ?: commandLine.workDirectory?.toPath() ?: return
        val project = findProject(workDir) ?: return
        val service = project.service<DirenvEnvironmentService>()
        service.applyToEnvironment(
            environment = environment,
            workDir = workDir,
            explicitEnv = commandLine.environment.toMap(),
        )
    }

    private fun findProject(workDir: Path): Project? {
        val projects = ProjectManager.getInstanceIfCreated()?.openProjects ?: return null
        if (projects.isEmpty()) return null
        val normalizedWorkDir = workDir.toAbsolutePath().normalize()
        return projects
            .filter { project ->
                val basePath = project.basePath ?: return@filter false
                try {
                    normalizedWorkDir.startsWith(Paths.get(basePath).toAbsolutePath().normalize())
                } catch (_: Exception) {
                    false
                }
            }
            .maxByOrNull { it.basePath?.length ?: 0 }
            ?: projects.singleOrNull()
    }
}
