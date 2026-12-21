package com.notlebedev.direnv.execution

import com.intellij.openapi.components.service
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.service.DirenvEnvironmentService
import org.jetbrains.plugins.gradle.service.execution.GradleExecutionContext
import org.jetbrains.plugins.gradle.service.project.GradleExecutionHelperExtension
import org.jetbrains.plugins.gradle.settings.GradleExecutionSettings
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Gradle's launch path builds its own command line and does not go through
 * [DirenvEnvCustomizer]. Extend the per-execution Gradle settings instead:
 * [GradleExecutionHelper] uses a copy of them for every invocation, so we can
 * safely replace the environment with the fully merged one.
 */
class GradleEnvironmentExtension : GradleExecutionHelperExtension {
    override fun configureSettings(settings: GradleExecutionSettings, context: GradleExecutionContext) {
        val project = context.project ?: return
        if (project.isDisposed) return
        val service = project.service<DirenvEnvironmentService>()
        val snapshot = service.snapshot ?: return
        val workDir = workDir(context.projectPath, service) ?: return
        GradleEnvironmentMerger.apply(settings, snapshot, service.baseEnv(), workDir)
    }

    private fun workDir(projectPath: String, service: DirenvEnvironmentService): Path? {
        if (projectPath.isNotBlank()) {
            try {
                return Paths.get(projectPath).toAbsolutePath().normalize()
            } catch (_: Exception) {
                // Fall back to the IDE project base path below.
            }
        }
        return service.projectBasePath()
    }
}

internal object GradleEnvironmentMerger {
    fun apply(
        settings: GradleExecutionSettings,
        snapshot: DirenvSnapshot,
        baseEnv: Map<String, String>,
        workDir: Path,
    ) {
        if (!snapshot.covers(workDir)) return
        val explicit = LinkedHashMap(settings.env)
        val base = if (settings.isPassParentEnvs) baseEnv else emptyMap()
        val merged = snapshot.apply(base, workDir, explicit)
        settings.withEnvironmentVariables(merged)
        settings.passParentEnvs(false)
    }
}
