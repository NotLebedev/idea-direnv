package com.notlebedev.direnv.service

import com.intellij.execution.ExecutionListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

/**
 * Refreshes the project's direnv environment before a Run/Debug configuration
 * starts, so launched processes see the current `.envrc` result.
 */
class DirenvRunListener(private val project: Project) : ExecutionListener {
    override fun processStartScheduled(executorId: String, environment: ExecutionEnvironment) {
        if (project.isDisposed) return
        project.service<DirenvEnvironmentService>().reloadBeforeRun()
    }
}
