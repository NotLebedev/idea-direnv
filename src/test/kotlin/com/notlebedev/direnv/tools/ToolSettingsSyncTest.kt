package com.notlebedev.direnv.tools

import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import java.nio.file.Files

class ToolSettingsSyncTest {
    private val javaMarkers = listOf("bin/java", "bin/java.exe")
    private val gradleMarkers = listOf("bin/gradle", "bin/gradle.bat", "bin/gradle.exe")
    private val mavenMarkers = listOf("bin/mvn", "bin/mvn.cmd", "bin/mvn.bat", "bin/mvn.exe")

    @Test
    fun `accepts a home containing a required marker`() {
        val root = Files.createTempDirectory("direnv-home-test")
        val java = root.resolve("jdk")
        java.resolve("bin").createDirectories()
        java.resolve("bin/java").createFile()

        assertEquals(java, ToolSettingsSync.validHome(java.toString(), javaMarkers))
    }

    @Test
    fun `accepts windows executables`() {
        val root = Files.createTempDirectory("direnv-home-test")
        val gradle = root.resolve("gradle")
        gradle.resolve("bin").createDirectories()
        gradle.resolve("bin/gradle.bat").writeText("@echo off")

        assertEquals(gradle, ToolSettingsSync.validHome(gradle.toString(), gradleMarkers))
        assertEquals(gradle, ToolSettingsSync.validHome("$gradle/../gradle", gradleMarkers))
    }

    @Test
    fun `rejects missing empty invalid and markerless homes`() {
        val root = Files.createTempDirectory("direnv-home-test")
        val withoutMarker = root.resolve("empty-home")
        withoutMarker.createDirectories()

        assertNull(ToolSettingsSync.validHome(null, mavenMarkers))
        assertNull(ToolSettingsSync.validHome("   ", mavenMarkers))
        assertNull(ToolSettingsSync.validHome(root.resolve("does-not-exist").toString(), mavenMarkers))
        assertNull(ToolSettingsSync.validHome(withoutMarker.toString(), mavenMarkers))
    }
}
