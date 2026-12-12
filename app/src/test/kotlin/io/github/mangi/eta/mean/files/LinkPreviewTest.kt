package io.github.mangi.eta.mean.files

import io.github.mangi.eta.mean.engine.LinkPreview
import io.github.mangi.eta.mean.engine.linkAddress
import io.github.mangi.eta.mean.engine.previewAddressAllowed
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class LinkPreviewTest {
    @Test fun cleanMarkdownAndExcludeCredentials() {
        assertNull(linkAddress("https://me:secret@example.org/a"))
        assertNull(linkAddress("file:///document"))
        assertEquals("example.org", linkAddress("example.org")?.host)
        val preview = LinkPreview("https://example.org/(1)", "[目录]\n第二章")
        assertEquals("[目录 第二章](https://example.org/%281%29)", preview.markdown)
    }
    @Test fun blockLoopbackAndPrivateNetworks() {
        for (bytes in listOf(byteArrayOf(127,0,0,1), byteArrayOf(10,0,0,2), byteArrayOf(100,64,0,1))) {
            assertFalse(previewAddressAllowed(InetAddress.getByAddress(bytes)))
        }
    }
    @Test fun ocrSelectionNeverSendsAnImage() {
        val photo = Attachment("i", "article", "i.jpg", selected = true)
        assertEquals(listOf("i"), listOf(photo).visionIds("article"))
        assertTrue(listOf(photo.copy(ocrOnly = true), photo.copy(selected = false), photo.copy(paperId = "other")).visionIds("article").isEmpty())
    }
}
