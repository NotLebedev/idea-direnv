package com.notlebedev.direnv.core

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
            val parsed = Json.parse(inflate(raw)) as? Map<*, *> ?: return null
            val pristine = parsed["p"] as? Map<*, *> ?: return null
            val launch = parsed["n"] as? Map<*, *> ?: return null
            LaunchDiff(
                pristine = pristine.entries.associate { it.key.toString() to it.value },
                launch = launch.entries.associate { it.key.toString() to it.value },
            )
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
            val parsed = Json.parse(inflate(raw)) as? List<*> ?: return null
            val result = ArrayList<WatchEntry>(parsed.size)
            for (item in parsed) {
                val map = item as? Map<*, *> ?: return null
                val path = map["path"] as? String
                if (path.isNullOrEmpty()) return null
                val modtime = map["modtime"] as? Number ?: return null
                val modtimeNumber = modtime.toDouble()
                if (!modtimeNumber.isFinite()) return null
                val exists = map["exists"] as? Boolean ?: return null
                result.add(WatchEntry(path, floor(modtimeNumber).toLong(), exists))
            }
            result
        } catch (_: Exception) {
            null
        }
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
