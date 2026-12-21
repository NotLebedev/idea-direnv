package com.notlebedev.direnv.core

import org.junit.Test
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LoaderTest {
    private val dir = Paths.get("/project")

    @Test
    fun `runs direnv with scrubbed environment and returns snapshot`() {
        var seenEnv: Map<String, String>? = null
        var seenDir: java.nio.file.Path? = null
        var seenTimeout = 0L
        val outcome = DirenvLoader.load(
            envrcDir = dir,
            baseEnv = mapOf("PATH" to "/bin", "HOME" to "/home/me", "SECRET" to "hidden"),
            previous = null,
            timeoutMs = 1234,
            runner = CommandRunner { envDir, env, timeout, _ ->
                seenDir = envDir
                seenEnv = env
                seenTimeout = timeout
                ExportResult(exitCode = 0, stdout = """{"FOO":"bar"}""")
            },
        )
        val success = assertIs<LoadOutcome.Success>(outcome)
        assertEquals("bar", success.snapshot.variables["FOO"])
        assertEquals(dir, seenDir)
        assertEquals("/bin", seenEnv?.get("PATH"))
        assertEquals("/home/me", seenEnv?.get("HOME"))
        assertTrue(seenEnv?.containsKey("SECRET") == false)
        assertEquals(1234, seenTimeout)
    }

    @Test
    fun `reports blocked envrc`() {
        val outcome = DirenvLoader.load(
            envrcDir = dir,
            baseEnv = emptyMap(),
            previous = null,
            runner = CommandRunner { _, _, _, _ ->
                ExportResult(exitCode = 1, stderrTail = "direnv: error /project/.envrc is blocked. Run `direnv allow`")
            },
        )
        val failure = assertIs<LoadOutcome.Failure>(outcome)
        assertEquals(DirenvLoadStatus.BLOCKED, failure.status)
        assertEquals(".envrc needs `direnv allow`", failure.message)
    }

    @Test
    fun `reports error details, timeout, cancellation, not found and truncation`() {
        val error = assertIs<LoadOutcome.Failure>(
            DirenvLoader.load(
                dir, emptyMap(), null,
                runner = CommandRunner { _, _, _, _ ->
                    ExportResult(exitCode = 1, stderrTail = "\u001B[31merror: bad envrc\u001B[0m")
                },
            ),
        )
        assertEquals(DirenvLoadStatus.ERROR, error.status)
        assertEquals("error: bad envrc", error.message)

        val timeout = assertIs<LoadOutcome.Failure>(
            DirenvLoader.load(
                dir, emptyMap(), null, timeoutMs = 500,
                runner = CommandRunner { _, _, _, _ -> ExportResult(timedOut = true) },
            ),
        )
        assertEquals("direnv export timed out after 500 milliseconds", timeout.message)

        val aborted = assertIs<LoadOutcome.Failure>(
            DirenvLoader.load(
                dir, emptyMap(), null,
                runner = CommandRunner { _, _, _, _ -> ExportResult(aborted = true) },
            ),
        )
        assertEquals("direnv export was cancelled", aborted.message)

        val notFound = assertIs<LoadOutcome.Failure>(
            DirenvLoader.load(
                dir, emptyMap(), null,
                runner = CommandRunner { _, _, _, _ -> ExportResult(notFound = true) },
            ),
        )
        assertEquals("direnv not found in PATH", notFound.message)

        val truncated = assertIs<LoadOutcome.Failure>(
            DirenvLoader.load(
                dir, emptyMap(), null,
                runner = CommandRunner { _, _, _, _ -> ExportResult(truncated = true) },
            ),
        )
        assertEquals("`direnv export json` output exceeded 16 MiB", truncated.message)
    }

    @Test
    fun `reports unknown exit code without stderr`() {
        val failure = assertIs<LoadOutcome.Failure>(
            DirenvLoader.load(
                dir, emptyMap(), null,
                runner = CommandRunner { _, _, _, _ -> ExportResult(exitCode = 42) },
            ),
        )
        assertEquals("direnv exited with 42", failure.message)
    }
}
