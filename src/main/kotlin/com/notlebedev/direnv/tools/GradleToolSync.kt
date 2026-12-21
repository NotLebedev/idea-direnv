package com.notlebedev.direnv.tools

import com.intellij.openapi.project.Project
import org.jetbrains.plugins.gradle.settings.DistributionType
import org.jetbrains.plugins.gradle.settings.GradleSettings
import java.nio.file.Path

internal object GradleToolSync {
    fun syncJvm(project: Project, sdkName: String) {
        val settings = GradleSettings.getInstance(project)
        val linked = settings.linkedProjectsSettings
        if (linked.isEmpty() || linked.all { it.gradleJvm == sdkName }) return
        settings.setLinkedProjectsSettings(
            linked.map { original ->
                if (original.gradleJvm == sdkName) original else original.clone().also { it.gradleJvm = sdkName }
            },
        )
    }

    fun syncHome(project: Project, home: Path) {
        val settings = GradleSettings.getInstance(project)
        val linked = settings.linkedProjectsSettings
        if (linked.isEmpty()) return
        val needsUpdate = linked.any {
            it.distributionType != DistributionType.LOCAL || !samePath(it.gradleHomePath, home)
        }
        if (!needsUpdate) return
        settings.setLinkedProjectsSettings(
            linked.map { original ->
                if (original.distributionType == DistributionType.LOCAL && samePath(original.gradleHomePath, home)) {
                    original
                } else {
                    original.clone().also {
                        it.distributionType = DistributionType.LOCAL
                        it.gradleHomePath = home
                    }
                }
            },
        )
    }

    private fun samePath(candidate: Path?, home: Path): Boolean =
        candidate != null && candidate.toAbsolutePath().normalize() == home
}
