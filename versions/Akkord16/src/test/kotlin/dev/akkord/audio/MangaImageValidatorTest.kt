package dev.akkord.audio

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MangaImageValidatorTest {
    @Test
    fun validatesImageAndAlwaysNormalizesItToJpeg() {
        val source = png(320, 640)
        val checked = MangaImageValidator.prepare(source, 7)

        assertEquals(source.size, checked.sourceBytes)
        assertEquals(320, checked.width)
        assertEquals(640, checked.height)
        assertTrue(checked.jpegBytesCount <= MangaImageValidator.MAX_JPEG_BYTES)
        assertTrue(checked.jpegBytes.size >= 3)
        assertEquals(0xFF, checked.jpegBytes[0].toInt() and 0xFF)
        assertEquals(0xD8, checked.jpegBytes[1].toInt() and 0xFF)
        assertTrue(checked.sha256.length == 64)
    }

    @Test
    fun rejectsHtmlErrorInsteadOfSendingItToVision() {
        val error = assertFailsWith<IllegalArgumentException> {
            MangaImageValidator.prepare("<html>403 Forbidden</html>".toByteArray(), 12)
        }
        assertTrue(error.message.orEmpty().contains("не изображение"))
        assertTrue(error.message.orEmpty().contains("12"))
    }

    @Test
    fun rejectsTinyPlaceholderImage() {
        val error = assertFailsWith<IllegalArgumentException> {
            MangaImageValidator.prepare(png(40, 40), 3)
        }
        assertTrue(error.message.orEmpty().contains("слишком маленькое"))
    }


    @Test
    fun rejectsImageWithSuspiciousAspectRatio() {
        val error = assertFailsWith<IllegalArgumentException> {
            MangaImageValidator.prepare(png(10_000, 64), 8)
        }
        assertTrue(error.message.orEmpty().contains("пропорции"))
    }

    @Test
    fun rejectsBrokenImageDataEvenWhenHeaderLooksLikePng() {
        val broken = ByteArray(300).also {
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                .copyInto(it)
        }
        assertFails {
            MangaImageValidator.prepare(broken, 4)
        }
    }

    private fun png(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val red = (x * 255 / width) and 0xFF
                val green = (y * 255 / height) and 0xFF
                val blue = ((x * 31 + y * 17) % 256) and 0xFF
                image.setRGB(x, y, (red shl 16) or (green shl 8) or blue)
            }
        }
        return ByteArrayOutputStream().use { output ->
            ImageIO.write(image, "png", output)
            output.toByteArray()
        }
    }
}
