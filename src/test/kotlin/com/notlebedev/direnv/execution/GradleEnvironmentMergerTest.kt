package com.notlebedev.direnv.execution

import com.notlebedev.direnv.core.DirenvSnapshot
import org.jetbrains.plugins.gradle.settings.GradleExecutionSettings
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GradleEnvironmentMergerTest {
    private val envrcDir = Paths.get("/work/project")
    private val snapshot = DirenvSnapshot(
        envrcDir = envrcDir,
        variables = mapOf("FROM_DIRENV" to "direnv", "PATH" to "/direnv/bin:/usr/bin", "EXPLICIT" to "from-direnv"),
        removedKeys = setOf("REMOVED_BY_DIRENV"),
        launchRestore = mapOf("RESTORED" to "original"),
    )

    @Test
    fun `merges direnv into parent environment and preserves explicit run config env`() {
        val settings = GradleExecutionSettings()
        settings.addEnvironmentVariable("EXPLICIT", "from-run-config")
        settings.addEnvironmentVariable("RUN_ONLY", "run")

        GradleEnvironmentMerger.apply(
            settings = settings,
            snapshot = snapshot,
            baseEnv = mapOf(
                "PATH" to "/usr/bin",
                "REMOVED_BY_DIRENV" to "stale",
                "RESTORED" to "changed-by-launch",
                "PARENT_ONLY" to "parent",
            ),
            workDir = Paths.get("/work/project/submodule"),
        )

        assertFalse(settings.isPassParentEnvs)
        assertEquals(
            mapOf(
                "PATH" to "/direnv/bin:/usr/bin",
                "RESTORED" to "original",
                "FROM_DIRENV" to "direnv",
                "EXPLICIT" to "from-run-config",
                "RUN_ONLY" to "run",
                "PARENT_ONLY" to "parent",
            ),
            settings.env,
        )
    }

    @Test
    fun `does not include parent environment when pass-parent-envs is disabled`() {
        val settings = GradleExecutionSettings()
        settings.passParentEnvs(false)
        settings.addEnvironmentVariable("RUN_ONLY", "run")

        GradleEnvironmentMerger.apply(
            settings = settings,
            snapshot = snapshot,
            baseEnv = mapOf("PARENT_ONLY" to "parent", "PATH" to "/usr/bin"),
            workDir = envrcDir,
        )

        assertEquals(
            mapOf(
                "RUN_ONLY" to "run",
                "RESTORED" to "original",
                "FROM_DIRENV" to "direnv",
                "PATH" to "/direnv/bin:/usr/bin",
                "EXPLICIT" to "from-direnv",
            ),
            settings.env,
        )
    }

    @Test
    fun `leaves settings untouched when work dir is outside snapshot`() {
        val settings = GradleExecutionSettings()
        settings.addEnvironmentVariable("RUN_ONLY", "run")

        GradleEnvironmentMerger.apply(
            settings = settings,
            snapshot = snapshot,
            baseEnv = mapOf("PATH" to "/usr/bin"),
            workDir = Paths.get("/work/other"),
        )

        assertTrue(settings.isPassParentEnvs)
        assertEquals(mapOf("RUN_ONLY" to "run"), settings.env)
    }
}
