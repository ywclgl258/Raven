package com.raven.app.core.media.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoMarginDetectorTest {
    @Test
    fun `detects asymmetric off-white margins to the content boundary`() {
        val image = syntheticPage(left = 11, top = 13, right = 17, bottom = 19, border = PAPER)

        val crop = AutoMarginDetector.detect(image)

        assertEquals(SourceCropBounds(11, 13, WIDTH - 28, HEIGHT - 32), crop.toSourceBounds(WIDTH, HEIGHT))
    }

    @Test
    fun `detects near-black margins on each side`() {
        val image = syntheticPage(left = 16, top = 24, right = 8, bottom = 0, border = NEAR_BLACK)

        val crop = AutoMarginDetector.detect(image)

        assertEquals(SourceCropBounds(16, 24, WIDTH - 24, HEIGHT - 24), crop.toSourceBounds(WIDTH, HEIGHT))
    }

    @Test
    fun `preserves colored frames`() {
        val image = syntheticPage(left = 16, top = 24, right = 8, bottom = 16, border = COLORED_EDGE)

        assertEquals(NormalizedCropRect.NONE, AutoMarginDetector.detect(image))
    }

    @Test
    fun `caps a broad margin at twenty-two percent of each axis`() {
        val image = syntheticPage(left = 52, top = 56, right = 52, bottom = 56, border = PAPER)

        val crop = AutoMarginDetector.detect(image)

        assertEquals(NormalizedCropRect(0.22f, 0.22f, 0.78f, 0.78f), crop)
        assertEquals(SourceCropBounds(44, 55, 112, 140), crop.toSourceBounds(WIDTH, HEIGHT))
    }

    private fun syntheticPage(left: Int, top: Int, right: Int, bottom: Int, border: Int): PagePixelLineReader {
        val pixels = IntArray(WIDTH * HEIGHT) { index ->
            val x = index % WIDTH
            val y = index / WIDTH
            if (x < left || x >= WIDTH - right || y < top || y >= HEIGHT - bottom) border else ARTWORK
        }
        return object : PagePixelLineReader {
            override val width = WIDTH
            override val height = HEIGHT

            override fun readLine(horizontal: Boolean, x: Int, y: Int, count: Int, dest: IntArray) {
                val stride = if (horizontal) 1 else width
                val start = y * width + x
                for (index in 0 until count) dest[index] = pixels[start + index * stride]
            }
        }
    }

    private companion object {
        const val WIDTH = 200
        const val HEIGHT = 250
        val PAPER = 0xfff4f1eb.toInt()
        val NEAR_BLACK = 0xff161719.toInt()
        val COLORED_EDGE = 0xff995f39.toInt()
        val ARTWORK = 0xff3d6488.toInt()
    }
}
