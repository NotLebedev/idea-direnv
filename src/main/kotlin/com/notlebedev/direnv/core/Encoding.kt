package com.notlebedev.direnv.core

import com.fasterxml.jackson.databind.JsonNode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.InflaterInputStream
import kotlin.math.floor

object DirenvEncoding {
    /** `DIRENV_DIFF` is urlsafe-base64 of zlib-deflated `{p: pristine, n: new}` JSON. */
    fun decodeLaunchDiff(raw: String?): LaunchDiff? {
        if (raw.isNullOrEmpty()) return null
        return try {
            val root = Json.parse(inflate(raw))
            if (!root.isObject) return null
            val pristine = readLaunchMap(root.get("p")) ?: return null
            val launch = readLaunchMap(root.get("n")) ?: return null
            LaunchDiff(pristine = pristine, launch = launch)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * `DIRENV_WATCHES` is urlsafe-base64 of zlib-deflated JSON with the files
     * direnv used for staleness checks: `{path, modtime (whole seconds), exists}`.
     */
    fun decodeWatches(raw: String?): List<WatchEntry>? {
        if (raw.isNullOrEmpty()) return null
        return try {
            val root = Json.parse(inflate(raw))
            if (!root.isArray) return null
            val result = ArrayList<WatchEntry>(root.size())
            for (item in root) {
                if (!item.isObject) return null
                val pathNode = item.get("path")
                if (pathNode == null || !pathNode.isTextual) return null
                val path = pathNode.textValue()
                if (path.isEmpty()) return null

                val modtimeNode = item.get("modtime")
                if (modtimeNode == null || !modtimeNode.isNumber) return null
                val modtime = modtimeNode.doubleValue()
                if (!modtime.isFinite()) return null

                val existsNode = item.get("exists")
                if (existsNode == null || !existsNode.isBoolean) return null

                result.add(WatchEntry(path, floor(modtime).toLong(), existsNode.booleanValue()))
            }
            result
        } catch (_: Exception) {
            null
        }
    }

    private fun readLaunchMap(node: JsonNode?): Map<String, Any?>? {
        if (node == null || !node.isObject) return null
        val result = LinkedHashMap<String, Any?>()
        for ((key, value) in node.properties()) {
            result[key] = when {
                value.isNull -> null
                value.isTextual -> value.textValue()
                value.isBoolean -> value.booleanValue()
                value.isIntegralNumber -> value.longValue()
                value.isFloatingPointNumber -> value.doubleValue()
                else -> null
            }
        }
        return result
    }

    private fun inflate(raw: String): String {
        val normalized = raw.replace('-', '+').replace('_', '/')
        val bytes = Base64.getDecoder().decode(normalized)
        InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
            return output.toString(Charsets.UTF_8)
        }
    }
}
