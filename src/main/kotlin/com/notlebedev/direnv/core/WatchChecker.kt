package com.notlebedev.direnv.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class WatchState(
    val exists: Boolean,
    val modtimeSeconds: Long?,
)

fun interface WatchStatProvider {
    fun stat(path: Path): WatchState
}

object WatchChecker {
    val defaultStatProvider = WatchStatProvider { path ->
        try {
            if (!Files.exists(path)) {
                WatchState(exists = false, modtimeSeconds = null)
            } else {
                WatchState(
                    exists = true,
                    modtimeSeconds = Files.getLastModifiedTime(path).toMillis() / 1000L,
                )
            }
        } catch (_: Exception) {
            WatchState(exists = false, modtimeSeconds = null)
        }
    }

    fun changedWatches(
        snapshot: DirenvSnapshot,
        stat: WatchStatProvider = defaultStatProvider,
    ): List<WatchEntry> {
        val watches = snapshot.watches ?: return emptyList()
        return watches.filter { watch ->
            val current = try {
                stat.stat(Paths.get(watch.path))
            } catch (_: Exception) {
                WatchState(exists = false, modtimeSeconds = null)
            }
            when {
                current.exists != watch.exists -> true
                current.exists -> current.modtimeSeconds != watch.modtime
                else -> false
            }
        }
    }
}
