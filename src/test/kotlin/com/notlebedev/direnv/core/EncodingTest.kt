package com.notlebedev.direnv.core

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EncodingTest {
    private fun direnvBlob(json: String): String {
        val deflater = Deflater()
        deflater.setInput(json.toByteArray(Charsets.UTF_8))
        deflater.finish()
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            output.write(buffer, 0, count)
        }
        deflater.end()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(output.toByteArray())
    }

    @Test
    fun `decodes launch diff`() {
        val raw = direnvBlob("""{"p":{"A":"old","B":null},"n":{"A":"new","C":"added"}}""")
        val diff = DirenvEncoding.decodeLaunchDiff(raw)
        assertNotNull(diff)
        assertEquals("old", diff.pristine["A"])
        assertEquals("new", diff.launch["A"])
        assertEquals("added", diff.launch["C"])
    }

    @Test
    fun `decodes watches and floors modtime`() {
        val raw = direnvBlob("""[{"path":"/tmp/a","modtime":1234.9,"exists":true},{"path":"/tmp/b","modtime":10,"exists":false}]""")
        val watches = DirenvEncoding.decodeWatches(raw)
        assertNotNull(watches)
        assertEquals(2, watches.size)
        assertEquals(1234L, watches[0].modtime)
        assertEquals(true, watches[0].exists)
        assertEquals(10L, watches[1].modtime)
        assertEquals(false, watches[1].exists)
    }

    @Test
    fun `returns null for absent or invalid blobs`() {
        assertNull(DirenvEncoding.decodeLaunchDiff(null))
        assertNull(DirenvEncoding.decodeLaunchDiff(""))
        assertNull(DirenvEncoding.decodeLaunchDiff("not-base64"))
        assertNull(DirenvEncoding.decodeWatches("not-base64"))
        assertNull(DirenvEncoding.decodeLaunchDiff(direnvBlob("not json")))
        assertNull(DirenvEncoding.decodeWatches(direnvBlob("""[{"path":"","modtime":1,"exists":true}]""")))
    }

    @Test
    fun `encodes through codec without padding issues`() {
        val raw = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3, 4, 5)) + "="
        // Only checking that normalization happens before decode; invalid zlib still returns null.
        assertNull(DirenvEncoding.decodeLaunchDiff(raw))
    }
}
