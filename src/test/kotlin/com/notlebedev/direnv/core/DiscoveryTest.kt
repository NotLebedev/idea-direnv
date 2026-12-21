package com.notlebedev.direnv.core

import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DiscoveryTest {
    private fun project(): java.nio.file.Path = Files.createTempDirectory("direnv-discovery").also {
        Runtime.getRuntime().addShutdownHook(Thread { deleteRecursively(it) })
    }

    private fun deleteRecursively(path: java.nio.file.Path) {
        if (!Files.exists(path)) return
        Files.walk(path).sorted(Comparator.reverseOrder()).forEach { runCatching { Files.delete(it) } }
    }

    private fun touchEnvrc(dir: java.nio.file.Path) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve(".envrc"), "export FOO=bar\n")
    }

    @Test
    fun `finds envrc in project root only`() {
        val root = project()
        touchEnvrc(root)
        assertEquals(root, Discovery.findAutomatic(root, searchParents = false))
        assertEquals(root, Discovery.findAutomatic(root, searchParents = true))
    }

    @Test
    fun `does not find nested envrc automatically`() {
        val root = project()
        touchEnvrc(root.resolve("subproject"))
        assertNull(Discovery.findAutomatic(root, searchParents = false))
        assertNull(Discovery.findAutomatic(root, searchParents = true))
    }

    @Test
    fun `finds parent envrc only when parent search is enabled`() {
        val parent = project()
        val root = Files.createDirectories(parent.resolve("work/project"))
        touchEnvrc(parent)
        assertNull(Discovery.findAutomatic(root, searchParents = false))
        assertEquals(parent, Discovery.findAutomatic(root, searchParents = true))
    }

    @Test
    fun `root envrc wins over parent envrc`() {
        val parent = project()
        val root = Files.createDirectories(parent.resolve("project"))
        touchEnvrc(parent)
        touchEnvrc(root)
        assertEquals(root, Discovery.findAutomatic(root, searchParents = true))
    }

    @Test
    fun `uses nearest parent envrc`() {
        val outer = project()
        val middle = Files.createDirectories(outer.resolve("middle"))
        val root = Files.createDirectories(middle.resolve("project"))
        touchEnvrc(outer)
        touchEnvrc(middle)
        assertEquals(middle, Discovery.findAutomatic(root, searchParents = true))
    }
}
