package com.notlebedev.direnv.service

import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.notlebedev.direnv.core.CommandRunner
import com.notlebedev.direnv.core.DirenvLoadStatus
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.core.ExportResult
import com.notlebedev.direnv.core.LoadOutcome
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DirenvEnvironmentServiceTest : BasePlatformTestCase() {
    private fun writeEnvrc(): Path {
        val base = Path.of(project.basePath)
        Files.createDirectories(base)
        Files.writeString(base.resolve(".envrc"), "export FOO=bar\n")
        return base
    }

    fun testSuccessfulReloadUpdatesSnapshotAndStatus() {
        val base = writeEnvrc()
        val service = project.service<DirenvEnvironmentService>()
        val outcome = service.reloadBlocking(
            runner = CommandRunner { _, _, _, _ ->
                ExportResult(exitCode = 0, stdout = """{"FOO":"bar"}""")
            },
        )
        val success = assertIs<LoadOutcome.Success>(outcome)
        assertEquals("bar", success.snapshot.variables["FOO"])
        assertEquals("bar", service.snapshot?.variables?.get("FOO"))
        assertEquals(DirenvLoadStatus.LOADED, service.status)
        assertEquals(base, service.snapshot?.envrcDir)
    }

    fun testBlockedReloadKeepsPreviousSnapshot() {
        val base = writeEnvrc()
        val service = project.service<DirenvEnvironmentService>()
        val previous = DirenvSnapshot(base, mapOf("FOO" to "old"), emptySet())
        service.setSnapshotForTest(previous)

        val outcome = service.reloadBlocking(
            runner = CommandRunner { _, _, _, _ ->
                ExportResult(exitCode = 1, stderrTail = "direnv: error .envrc is blocked")
            },
        )
        val failure = assertIs<LoadOutcome.Failure>(outcome)
        assertEquals(DirenvLoadStatus.BLOCKED, failure.status)
        assertEquals(previous, service.snapshot)
        assertEquals(DirenvLoadStatus.BLOCKED, service.status)
        assertEquals(".envrc needs `direnv allow`", service.lastError)
    }

    fun testCancelledReloadRetainsPreviousSnapshotAndStatus() {
        val base = writeEnvrc()
        val service = project.service<DirenvEnvironmentService>()
        val previous = DirenvSnapshot(base, mapOf("FOO" to "old"), emptySet())
        service.setSnapshotForTest(previous)

        val started = CountDownLatch(1)
        val runner = CommandRunner { _, _, _, cancellation ->
            started.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!cancellation() && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }
            if (cancellation()) ExportResult(aborted = true) else ExportResult(exitCode = 0, stdout = "{}")
        }
        val result = AtomicReference<LoadOutcome>()
        val thread = Thread { result.set(service.reloadBlocking(runner = runner)) }
        thread.start()
        assertTrue(started.await(2, TimeUnit.SECONDS), "reload did not start")
        service.cancelActiveReload()
        thread.join(2000)

        assertIs<LoadOutcome.Cancelled>(result.get())
        assertEquals(previous, service.snapshot)
        assertEquals(DirenvLoadStatus.LOADED, service.status)
        assertEquals("", service.lastError)
    }

    fun testNewerReloadSupersedesActiveReload() {
        writeEnvrc()
        val service = project.service<DirenvEnvironmentService>()
        val firstStarted = CountDownLatch(1)
        val calls = AtomicInteger()
        val runner = CommandRunner { _, _, _, cancellation ->
            if (calls.incrementAndGet() == 1) {
                firstStarted.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!cancellation() && System.nanoTime() < deadline) {
                    Thread.sleep(5)
                }
                if (cancellation()) ExportResult(aborted = true) else ExportResult(exitCode = 0, stdout = """{"FOO":"first"}""")
            } else {
                ExportResult(exitCode = 0, stdout = """{"VALUE":"latest"}""")
            }
        }
        val firstResult = AtomicReference<LoadOutcome>()
        val firstThread = Thread { firstResult.set(service.reloadBlocking(runner = runner)) }
        firstThread.start()
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS), "first reload did not start")

        val second = service.reloadBlocking(runner = runner)
        assertIs<LoadOutcome.Success>(second)
        firstThread.join(2000)

        assertIs<LoadOutcome.Cancelled>(firstResult.get())
        assertEquals("latest", service.snapshot?.variables?.get("VALUE"))
        assertEquals(DirenvLoadStatus.LOADED, service.status)
        assertEquals(2, calls.get())
    }

    fun testStalenessDetectsChangedWatch() {
        val base = writeEnvrc()
        val service = project.service<DirenvEnvironmentService>()
        val watched = base.resolve("flake.nix")
        Files.writeString(watched, "{}\n")
        val modtime = Files.getLastModifiedTime(watched).toMillis() / 1000L
        val snapshot = DirenvSnapshot(
            envrcDir = base,
            variables = mapOf("FOO" to "bar"),
            removedKeys = emptySet(),
            watches = listOf(com.notlebedev.direnv.core.WatchEntry(watched.toString(), modtime, exists = true)),
        )
        service.setSnapshotForTest(snapshot)
        service.checkStaleness()
        assertEquals(DirenvLoadStatus.LOADED, service.status)

        Files.setLastModifiedTime(watched, java.nio.file.attribute.FileTime.fromMillis((modtime + 2) * 1000L))
        service.checkStaleness()
        assertEquals(DirenvLoadStatus.STALE, service.status)
    }
}
