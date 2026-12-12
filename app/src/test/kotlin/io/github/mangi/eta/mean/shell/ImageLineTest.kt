package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Paper
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageLineTest {
    @Test fun putPicturesOnTheirOwnLineWithoutSplittingAdjacentText() {
        assertEquals("![图片](mean://img)\n", imageLine(Paper(), "img"))
        val source = Paper(text = "海风", selection = 1)
        val result = source.insert(1, 1, imageLine(source, "img"), "attachment")
        assertEquals("海\n![图片](mean://img)\n风", result.text)
        assertEquals(result.text.indexOf('风'), result.selection)
        assertEquals("![图片](mean://img)\n", imageLine(Paper(text = "海\n", selection = 2), "img"))
    }
}
