package com.notlebedev.direnv.core

import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchCheckerTest {
    private fun snapshot(watches: List<WatchEntry>?): DirenvSnapshot = DirenvSnapshot(
        envrcDir = Paths.get("/project"),
        variables = emptyMap(),
        removedKeys = emptySet(),
        watches = watches,
    )

    @Test
    fun `reports unchanged and changed watches`() {
        val entry = WatchEntry(path = "/project/flake.nix", modtime = 100, exists = true)
        val snapshot = snapshot(listOf(entry))

        val unchanged = WatchChecker.changedWatches(snapshot) { WatchState(exists = true, modtimeSeconds = 100) }
        assertTrue(unchanged.isEmpty())

        val changed = WatchChecker.changedWatches(snapshot) { WatchState(exists = true, modtimeSeconds = 101) }
        assertEquals(listOf(entry), changed)
    }

    @Test
    fun `treats newly created and deleted watch targets as changes`() {
        val absent = WatchEntry(path = "/project/flake.lock", modtime = 0, exists = false)
        val present = WatchEntry(path = "/project/.envrc", modtime = 100, exists = true)
        val snapshot = snapshot(listOf(absent, present))
        val states = mapOf(
            "/project/flake.lock" to WatchState(exists = true, modtimeSeconds = 200),
            "/project/.envrc" to WatchState(exists = false, modtimeSeconds = null),
        )
        val changed = WatchChecker.changedWatches(snapshot) { WatchState(
            exists = states.getValue(it.toString()).exists,
            modtimeSeconds = states.getValue(it.toString()).modtimeSeconds,
        ) }
        assertEquals(listOf(absent, present), changed)
    }

    @Test
    fun `does nothing when watch list is unavailable or matches filesystem`() {
        assertTrue(WatchChecker.changedWatches(snapshot(null)) { error("must not stat") }.isEmpty())

        val file = Files.createTempFile("direnv-watch", ".nix")
        try {
            val modtime = Files.getLastModifiedTime(file).toMillis() / 1000L
            val snapshot = snapshot(listOf(WatchEntry(file.toString(), modtime, exists = true)))
            assertTrue(WatchChecker.changedWatches(snapshot).isEmpty())

            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis((modtime + 2) * 1000L))
            assertEquals(1, WatchChecker.changedWatches(snapshot).size)
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
