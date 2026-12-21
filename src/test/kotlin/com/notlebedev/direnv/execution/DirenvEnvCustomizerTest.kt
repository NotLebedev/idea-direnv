package com.notlebedev.direnv.execution

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.service.DirenvEnvironmentService
import java.nio.file.Paths

class DirenvEnvCustomizerTest : BasePlatformTestCase() {
    fun testEffectiveEnvironmentUsesCustomizerAndExplicitEnvWins() {
        val basePath = Paths.get(project.basePath)
        val service = project.service<DirenvEnvironmentService>()
        service.setSnapshotForTest(
            DirenvSnapshot(
                envrcDir = basePath,
                variables = mapOf("FOO" to "from-direnv", "DIRENV_VAR" to "yes", "PATH" to "/direnv/bin"),
                removedKeys = setOf("REMOVED"),
                launchRestore = mapOf("RESTORED" to "pristine"),
            ),
        )

        val commandLine = GeneralCommandLine("sh", "-c", "true")
            .withWorkDirectory(project.basePath)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
            .withEnvironment("FOO", "explicit")

        val environment = commandLine.effectiveEnvironment
        assertEquals("explicit", environment["FOO"])
        assertEquals("yes", environment["DIRENV_VAR"])
        assertEquals("/direnv/bin", environment["PATH"])
        assertEquals("pristine", environment["RESTORED"])
        assertNull(environment["REMOVED"])
    }

    fun testCustomizerLeavesEnvironmentOutsideSnapshotRoot() {
        val basePath = Paths.get(project.basePath)
        val service = project.service<DirenvEnvironmentService>()
        service.setSnapshotForTest(
            DirenvSnapshot(
                envrcDir = basePath.resolve("project"),
                variables = mapOf("FOO" to "from-direnv"),
                removedKeys = emptySet(),
            ),
        )
        val environment = mutableMapOf("KEEP" to "value")
        val commandLine = GeneralCommandLine("sh", "-c", "true")
            .withWorkingDirectory(basePath)
        DirenvEnvCustomizer().customizeEnv(commandLine, environment)
        assertEquals(mapOf("KEEP" to "value"), environment)
    }

    fun testServiceAutomaticallyFindsOnlyProjectRootEnvrc() {
        val basePath = Paths.get(project.basePath)
        java.nio.file.Files.createDirectories(basePath)
        java.nio.file.Files.writeString(basePath.resolve(".envrc"), "export FOO=bar\n")
        java.nio.file.Files.createDirectories(basePath.resolve("nested"))
        val service = project.service<DirenvEnvironmentService>()
        assertEquals(basePath, service.selectedEnvrcDir())
    }
}
