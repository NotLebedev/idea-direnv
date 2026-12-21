package com.notlebedev.direnv.tools

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.settings.DirenvSettings
import java.nio.file.Files
import java.nio.file.Path

object ToolSettingsSync {
    private val LOG = Logger.getInstance(ToolSettingsSync::class.java)

    fun schedule(project: Project, snapshot: DirenvSnapshot) {
        if (!DirenvSettings.getInstance().syncToolSettings) return
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            try {
                WriteCommandAction.runWriteCommandAction(project) {
                    applyNow(project, snapshot.variables)
                }
            } catch (t: Throwable) {
                LOG.warn("Direnv tool settings sync failed", t)
            }
        }
    }

    internal fun applyNow(project: Project, env: Map<String, String>) {
        val javaHome = validHome(env["JAVA_HOME"], listOf("bin/java", "bin/java.exe"))
        val gradleHome = validHome(env["GRADLE_HOME"], listOf("bin/gradle", "bin/gradle.bat", "bin/gradle.exe"))
        val mavenHome = validHome(
            env["MAVEN_HOME"] ?: env["M2_HOME"],
            listOf("bin/mvn", "bin/mvn.cmd", "bin/mvn.bat", "bin/mvn.exe"),
        )

        var sdkName: String? = null
        if (javaHome != null) {
            sdkName = optional("java") { JavaToolSync.syncJdk(project, javaHome) }
        }
        if (sdkName != null) {
            optional("gradle-jvm") { GradleToolSync.syncJvm(project, sdkName) }
            optional("maven-jre") { MavenToolSync.syncJre(project, sdkName) }
        }
        if (gradleHome != null) {
            optional("gradle-home") { GradleToolSync.syncHome(project, gradleHome) }
        }
        if (mavenHome != null) {
            optional("maven-home") { MavenToolSync.syncHome(project, mavenHome) }
        }
    }

    internal fun validHome(rawValue: String?, markers: List<String>): Path? {
        val value = rawValue?.trim().orEmpty()
        if (value.isEmpty()) return null
        val home = runCatching { Path.of(value).toAbsolutePath().normalize() }.getOrNull() ?: return null
        if (!Files.isDirectory(home)) return null
        if (markers.none { Files.isRegularFile(home.resolve(it)) }) return null
        return home
    }

    private inline fun <T> optional(name: String, block: () -> T): T? {
        return try {
            block()
        } catch (e: LinkageError) {
            LOG.debug("Optional tool settings adapter '$name' is unavailable: ${e.message}")
            null
        } catch (e: Exception) {
            LOG.warn("Optional tool settings adapter '$name' failed", e)
            null
        }
    }
}
