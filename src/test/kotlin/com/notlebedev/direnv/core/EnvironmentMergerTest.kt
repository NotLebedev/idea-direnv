package com.notlebedev.direnv.core

import org.junit.Test
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnvironmentMergerTest {
    @Test
    fun `scrubbed env keeps allowlist and removes launch PATH additions`() {
        val diff = LaunchDiff(
            pristine = mapOf("PATH" to "/usr/bin:/bin"),
            launch = mapOf("PATH" to "/nix/store/foo/bin:/usr/bin:/bin"),
        )
        val base = mapOf(
            "PATH" to "/nix/store/foo/bin:/usr/bin:/bin",
            "HOME" to "/home/me",
            "SECRET" to "hide-me",
        )
        val scrubbed = EnvironmentMerger.scrubbedEnv(base, diff)
        assertEquals("/usr/bin:/bin", scrubbed["PATH"])
        assertEquals("/home/me", scrubbed["HOME"])
        assertNull(scrubbed["SECRET"])
    }

    @Test
    fun `builds snapshot and filters DIRENV variables`() {
        val export = """{"FOO":"bar","PATH":"/bin:/usr/bin","EMPTY":null,"DIRENV_DIR":"-x","NIX_DIRENV_DID_FALLBACK":"0"}"""
        val result = EnvironmentMerger.buildSnapshot(
            exportJson = export,
            envrcDir = Paths.get("/project"),
            previous = null,
            baseEnv = mapOf("PATH" to "/bin"),
            launchDiff = null,
        )
        val success = assertIs<SnapshotBuildResult.Success>(result)
        assertEquals(mapOf("FOO" to "bar", "PATH" to "/bin:/usr/bin"), success.snapshot.variables)
        assertTrue("EMPTY" in success.snapshot.removedKeys)
        assertTrue("DIRENV_DIR" !in success.snapshot.variables)
        assertEquals(listOf("/usr/bin"), success.report.pathAdded)
        assertEquals(listOf("FOO", "PATH"), success.report.variablesAdded)
        assertEquals(false, success.snapshot.variables.containsKey("NIX_DIRENV_DID_FALLBACK"))
    }

    @Test
    fun `reports diff against previous snapshot and removes dropped keys`() {
        val first = assertIs<SnapshotBuildResult.Success>(
            EnvironmentMerger.buildSnapshot(
                exportJson = """{"A":"1","B":"2"}""",
                envrcDir = Paths.get("/project"),
                previous = null,
                baseEnv = emptyMap(),
                launchDiff = null,
            ),
        ).snapshot
        val second = assertIs<SnapshotBuildResult.Success>(
            EnvironmentMerger.buildSnapshot(
                exportJson = """{"A":"changed","C":"new"}""",
                envrcDir = Paths.get("/project"),
                previous = first,
                baseEnv = emptyMap(),
                launchDiff = null,
            ),
        )
        assertEquals(listOf("C"), second.report.variablesAdded)
        assertEquals(listOf("A"), second.report.variablesChanged)
        assertEquals(listOf("B"), second.report.variablesRemoved)
        assertEquals(setOf("B"), second.snapshot.removedKeys)
        assertEquals(false, second.report.firstLoad)
    }

    @Test
    fun `launch restore handles variables dropped from overlay`() {
        val diff = LaunchDiff(
            pristine = mapOf("FOO" to "original", "GONE" to null),
            launch = mapOf("FOO" to "launched", "GONE" to "created"),
        )
        val result = assertIs<SnapshotBuildResult.Success>(
            EnvironmentMerger.buildSnapshot(
                exportJson = """{"DIRENV_DIFF":"ignored"}""",
                envrcDir = Paths.get("/project"),
                previous = null,
                baseEnv = mapOf("FOO" to "launched", "GONE" to "created"),
                launchDiff = diff,
            ),
        )
        assertEquals(mapOf("FOO" to "original"), result.snapshot.launchRestore)
        assertTrue("GONE" in result.snapshot.removedKeys)
    }

    @Test
    fun `nix-direnv fallback marker is a failure`() {
        val result = EnvironmentMerger.buildSnapshot(
            exportJson = """{"FOO":"old","NIX_DIRENV_DID_FALLBACK":"1"}""",
            envrcDir = Paths.get("/project"),
            previous = null,
            baseEnv = emptyMap(),
            launchDiff = null,
            stderrTail = "error: syntax error in flake.nix\nmore text",
        )
        val failure = assertIs<SnapshotBuildResult.Failure>(result)
        assertEquals("dev shell failed to evaluate: error: syntax error in flake.nix", failure.message)
    }

    @Test
    fun `invalid json and non-object are failures`() {
        val invalid = assertIs<SnapshotBuildResult.Failure>(
            EnvironmentMerger.buildSnapshot("not json", Paths.get("/project"), null, emptyMap(), null),
        )
        assertEquals("could not parse `direnv export json` output", invalid.message)
        val nonObject = assertIs<SnapshotBuildResult.Failure>(
            EnvironmentMerger.buildSnapshot("[]", Paths.get("/project"), null, emptyMap(), null),
        )
        assertEquals("`direnv export json` returned a non-object", nonObject.message)
    }

    @Test
    fun `apply covers subtree and explicit env wins`() {
        val snapshot = DirenvSnapshot(
            envrcDir = Paths.get("/project"),
            variables = mapOf("FOO" to "direnv", "PATH" to "/direnv/bin"),
            removedKeys = setOf("OLD"),
            launchRestore = mapOf("RESTORED" to "pristine"),
        )
        val base = mapOf("OLD" to "x", "KEEP" to "yes", "FOO" to "base")
        val applied = snapshot.apply(base, Paths.get("/project/sub"), mapOf("FOO" to "explicit"))
        assertEquals("explicit", applied["FOO"])
        assertEquals("/direnv/bin", applied["PATH"])
        assertEquals("pristine", applied["RESTORED"])
        assertEquals("yes", applied["KEEP"])
        assertNull(applied["OLD"])
        assertEquals(base, snapshot.apply(base, Paths.get("/project2"), emptyMap()))
    }

    @Test
    fun `stderr detail strips ansi and prefers errors`() {
        val detail = stderrDetail("\u001B[0mdirenv: loading\nwarning: ignored\nerror: broken thing\ncontext line\n")
        assertEquals("error: broken thing", detail)
    }
}
