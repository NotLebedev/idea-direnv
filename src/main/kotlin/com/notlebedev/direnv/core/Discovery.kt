package com.notlebedev.direnv.core

import java.nio.file.Files
import java.nio.file.Path

object Discovery {
    const val ENVRC = ".envrc"

    /**
     * Automatic discovery policy:
     * 1. Use `<projectBase>/.envrc` when it exists.
     * 2. Otherwise, only when [searchParents] is enabled, walk up the parent
     *    directories.
     *
     * Nested `.envrc` files inside the project are never discovered
     * automatically; they can only be chosen explicitly by the user.
     */
    fun findAutomatic(projectBase: Path, searchParents: Boolean): Path? {
        val base = projectBase.toAbsolutePath().normalize()
        if (Files.isRegularFile(base.resolve(ENVRC))) return base

        if (!searchParents) return null

        var dir = base.parent
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve(ENVRC))) return dir
            dir = dir.parent
        }
        return null
    }
}
