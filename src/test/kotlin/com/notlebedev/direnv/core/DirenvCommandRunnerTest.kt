package com.notlebedev.direnv.core

import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DirenvCommandRunnerTest {
    private fun tempDir(): Path = Files.createTempDirectory("direnv-cli").also {
        Runtime.getRuntime().addShutdownHook(Thread { deleteRecursively(it) })
    }

    private fun deleteRecursively(path: Path) {
        if (!Files.exists(path)) return
        Files.walk(path).sorted(Comparator.reverseOrder()).forEach { runCatching { Files.delete(it) } }
    }

    private fun fakeDirenv(dir: Path, script: String): Path {
        val bin = Files.createDirectories(dir.resolve("bin"))
        val exe = bin.resolve("direnv")
        Files.writeString(exe, script)
        Files.setPosixFilePermissions(exe, PosixFilePermissions.fromString("rwxr-xr-x"))
        return bin
    }

    @Test
    fun `captures stdout and exit code`() {
        val dir = tempDir()
        val bin = fakeDirenv(dir, "#!/bin/sh\nprintf '{\"FOO\":\"bar\"}'\n")
        val result = DirenvCommandRunner.run(dir, mapOf("PATH" to "$bin:/usr/bin:/bin"), 5_000) { false }
        assertEquals(0, result.exitCode)
        assertEquals("{\"FOO\":\"bar\"}", result.stdout)
        assertFalse(result.notFound)
    }

    @Test
    fun `cancels running process`() {
        val dir = tempDir()
        val bin = fakeDirenv(dir, "#!/bin/sh\nprintf 'starting\\n' >&2\nsleep 10\n")
        var cancelled = false
        val started = System.nanoTime()
        val result = DirenvCommandRunner.run(dir, mapOf("PATH" to "$bin:${System.getenv("PATH")}"), 30_000) {
            if (!cancelled && System.nanoTime() - started > 150_000_000L) cancelled = true
            cancelled
        }
        assertTrue(result.aborted)
        assertTrue(System.nanoTime() - started < 5_000_000_000L)
    }

    @Test
    fun `times out running process`() {
        val dir = tempDir()
        val bin = fakeDirenv(dir, "#!/bin/sh\nsleep 10\n")
        val result = DirenvCommandRunner.run(dir, mapOf("PATH" to "$bin:${System.getenv("PATH")}"), 150) { false }
        assertTrue(result.timedOut)
    }

    @Test
    fun `reports not found when direnv is absent`() {
        val dir = tempDir()
        val result = DirenvCommandRunner.run(dir, mapOf("PATH" to dir.resolve("empty").toString()), 5_000) { false }
        assertTrue(result.notFound)
    }
}
