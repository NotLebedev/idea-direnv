package com.notlebedev.direnv.tools

import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.JavaSdk
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.roots.ProjectRootManager
import java.nio.file.Path

internal object JavaToolSync {
    fun syncJdk(project: Project, home: Path): String {
        val table = ProjectJdkTable.getInstance()
        val sdkType = JavaSdk.getInstance()
        val existing = table.getSdksOfType(sdkType).firstOrNull { samePath(it.homePath, home) }
        val sdk = existing ?: createJdk(table, sdkType, home)
        val roots = ProjectRootManager.getInstance(project)
        if (roots.projectSdk != sdk) {
            roots.projectSdk = sdk
        }
        return sdk.name
    }

    private fun createJdk(table: ProjectJdkTable, sdkType: JavaSdk, home: Path) = run {
        val baseName = "direnv ${home.fileName ?: "JDK"}"
        var name = baseName
        var suffix = 2
        while (table.findJdk(name) != null) {
            name = "$baseName (${suffix++})"
        }
        sdkType.createJdk(name, home.toString()).also { table.addJdk(it) }
    }

    private fun samePath(path: String?, home: Path): Boolean {
        if (path == null) return false
        val normalized = runCatching { Path.of(path).toAbsolutePath().normalize() }.getOrNull() ?: return false
        return normalized == home
    }
}
