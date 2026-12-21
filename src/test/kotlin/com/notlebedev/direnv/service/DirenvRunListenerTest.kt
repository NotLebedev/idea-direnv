package com.notlebedev.direnv.service

import com.intellij.execution.ExecutionManager
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.notlebedev.direnv.core.DirenvLoadStatus
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.settings.DirenvSettings
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class DirenvRunListenerTest : BasePlatformTestCase() {
    private lateinit var originalExecutable: String

    override fun setUp() {
        super.setUp()
        originalExecutable = DirenvSettings.getInstance().direnvExecutable
    }

    override fun tearDown() {
        try {
            DirenvSettings.getInstance().direnvExecutable = originalExecutable
        } finally {
            super.tearDown()
        }
    }

    private fun basePath(): Path = Paths.get(project.basePath)

    private fun writeEnvrc() {
        val base = basePath()
        Files.createDirectories(base)
        Files.writeString(base.resolve(".envrc"), "export FOO=bar\n")
    }

    private fun fakeDirenv(body: String): Path {
        val base = basePath()
        Files.createDirectories(base)
        val script = base.resolve("fake-direnv.sh")
        Files.writeString(script, "#!/bin/sh\n$body\n")
        check(script.toFile().setExecutable(true))
        DirenvSettings.getInstance().direnvExecutable = script.toString()
        return script
    }

    fun testProcessStartScheduledRefreshesEnvironment() {
        writeEnvrc()
        fakeDirenv("""printf '%s' '{"FOO":"fresh"}'""")
        val service = project.service<DirenvEnvironmentService>()
        service.setSnapshotForTest(
            DirenvSnapshot(basePath(), mapOf("FOO" to "stale"), emptySet()),
        )

        project.messageBus.syncPublisher(ExecutionManager.EXECUTION_TOPIC)
            .processStartScheduled("Run", ExecutionEnvironment())

        assertEquals("fresh", service.snapshot?.variables?.get("FOO"))
        assertEquals(DirenvLoadStatus.LOADED, service.status)
    }

    fun testProcessStartScheduledFailureKeepsPreviousSnapshot() {
        writeEnvrc()
        fakeDirenv("""echo 'direnv: error .envrc is blocked' >&2; exit 1""")
        val service = project.service<DirenvEnvironmentService>()
        val previous = DirenvSnapshot(basePath(), mapOf("FOO" to "previous"), emptySet())
        service.setSnapshotForTest(previous)

        project.messageBus.syncPublisher(ExecutionManager.EXECUTION_TOPIC)
            .processStartScheduled("Run", ExecutionEnvironment())

        assertEquals(previous, service.snapshot)
        assertEquals(DirenvLoadStatus.BLOCKED, service.status)
        assertEquals(".envrc needs `direnv allow`", service.lastError)
    }

    fun testProcessStartScheduledWithoutEnvrcClearsEnvironment() {
        val base = basePath()
        Files.createDirectories(base)
        Files.deleteIfExists(base.resolve(".envrc"))
        val service = project.service<DirenvEnvironmentService>()
        service.setSnapshotForTest(
            DirenvSnapshot(basePath(), mapOf("FOO" to "stale"), emptySet()),
        )

        project.messageBus.syncPublisher(ExecutionManager.EXECUTION_TOPIC)
            .processStartScheduled("Run", ExecutionEnvironment())

        assertNull(service.snapshot)
        assertEquals(DirenvLoadStatus.DISABLED, service.status)
    }
}
