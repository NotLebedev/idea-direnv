package com.notlebedev.direnv.startup

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.notlebedev.direnv.service.DirenvEnvironmentService

class DirenvProjectActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        project.service<DirenvEnvironmentService>().refreshAsync()
    }
}
