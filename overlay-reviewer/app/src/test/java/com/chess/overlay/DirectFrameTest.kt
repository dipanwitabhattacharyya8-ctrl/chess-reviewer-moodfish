package com.chess.overlay

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.Image
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/** C2 and C3: the captured picture read in place must give, bit for bit, what 1.3.0 gets from its copy. */
class DirectFrameTest {
    private class Captured(private val buf: ByteBuffer, private val w: Int, private val h: Int, private val stride: Int, private val pixel: Int = 4) : Image() {
        override fun getPlanes(): Array<Plane> = arrayOf(object : Plane() {
            override fun getRowStride() = stride
            override fun getPixelStride() = pixel
            override fun getBuffer() = buf
        })
        override fun getWidth() = w
        override fun getHeight() = h
        override fun getTimestamp() = 0L
        override fun close() {}
    }

    private fun capture(b: Bitmap, padding: Int, lastRowPadded: Boolean = true): Captured {
        val stride = (b.width + padding) * 4
        val buf = ByteBuffer.allocateDirect(stride * (b.height - 1) + if (lastRowPadded) stride else b.width * 4)
        val ints = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        for (i in 0 until ints.capacity()) ints.put(i, 0x7F123456) // rubbish in the padding
        val px = b.raw()
        for (y in 0 until b.height) for (x in 0 until b.width) ints.put(y * stride / 4 + x, Bitmap.swap(px[y * b.width + x]))
        return Captured(buf, b.width, b.height, stride)
    }

    private fun direct(b: Bitmap, padding: Int, lastRowPadded: Boolean = true) =
        DirectFrame.of(capture(b, padding, lastRowPadded), b.width, b.height, DirectFrame.RowBuffer())!!

    private fun crc(d: DetectedBoard?) = d?.let { ReplayRecorder.boardCrc(it) }

    @Test fun boardsAreBitForBitTheSame() {
        val r = Random(7)
        var found = 0
        for ((w, h, dpi) in listOf(Triple(1440, 3168, 560), Triple(1220, 2656, 520), Triple(544, 1200, 200))) {
            Context.phone = Context.Phone().apply { res = Resources(w, h, dpi) }
            repeat(12) { n ->
                val pieces = String(CharArray(64) { if (r.nextInt(3) == 0) "PNBRQKpnbrqk"[r.nextInt(12)] else '.' })
                val b = DrawnBoard.draw(pieces, w, h)
                val noise = b.raw() // speckle, so that reading a neighbour instead would show
                repeat(w * h / 50) { val i = r.nextInt(noise.size); noise[i] = noise[i] xor (r.nextInt(8) shl 8 * r.nextInt(3)) }
                val top = (h * 0.33).toInt()
                val bubble = if (n % 3 == 0) Rect(w / 2, top + w / 2, w / 2 + w / 5, top + w / 2 + w / 5) else null
                val arrow = if (n % 2 == 0) OverlayArrowMask(w * 0.3f, top + w * 0.8f, w * 0.7f, top + w * 0.2f, w / 100f, w / 30f, w / 50f) else null
                val old = BoardVisionEngine().detectBoard(b, bubble, arrow)
                if (old != null) found++
                for (padding in listOf(0, 16, 61)) {
                    val f = direct(b, padding)
                    assertEquals("$w pieces $pieces padding $padding", crc(old), crc(BoardVisionEngine().detectBoard(f, bubble, arrow)))
                    assertFalse(f.sawTransparent)
                }
            }
        }
        assertTrue("only $found boards were found", found >= 30)
    }

    @Test fun boardsWithSideMarginsAreTheSame() {
        val w = 800
        val h = 1700
        var found = 0
        for ((left, size) in listOf(20 to 720, 40 to 720, 60 to 640, 8 to 760)) {
            val board = DrawnBoard.draw("rnbqkbnrpppppppp................................PPPPPPPPRNBQKBNR", size, h)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            java.util.Arrays.fill(b.raw(), 0xFF302E2B.toInt())
            for (y in 0 until h) System.arraycopy(board.raw(), y * size, b.raw(), y * w + left, size)
            val old = BoardVisionEngine().detectBoard(b, null)
            if (old != null) found++
            for (padding in listOf(0, 32)) assertEquals(crc(old), crc(BoardVisionEngine().detectBoard(direct(b, padding), null)))
        }
        assertTrue("only $found boards were found", found >= 3)
    }

    @Test fun clockStripsAndWholeScreenAreTheSame() {
        val r = Random(3)
        val b = Bitmap.createBitmap(400, 900, Bitmap.Config.ARGB_8888)
        for (i in b.raw().indices) b.raw()[i] = r.nextInt() or 0xFF000000.toInt()
        for (bounds in listOf(Rect(0, 250, 400, 650), Rect(0, 30, 400, 430), Rect(10, 490, 390, 870), Rect(0, 0, 400, 400), Rect(0, 500, 400, 900))) {
            val bubble = Rect(300, 640, 380, 700)
            val old = ClockReader.cutStrips(BitmapFrame(b) { null }, bounds, bubble)
            for (padding in listOf(0, 13)) for (last in listOf(true, false)) {
                val f = direct(b, padding, last)
                val new = ClockReader.cutStrips(f, bounds, bubble)
                for ((x, y) in listOf(old.topStrip to new.topStrip, old.botStrip to new.botStrip)) {
                    assertEquals(x == null, y == null)
                    if (x != null) {
                        assertEquals(x.height, y!!.height)
                        assertArrayEquals(x.raw(), y.raw())
                    }
                }
                assertEquals(listOf(old.topRange, old.botRange, old.topBubbleLocal, old.botBubbleLocal), listOf(new.topRange, new.botRange, new.topBubbleLocal, new.botBubbleLocal))
                assertArrayEquals(b.raw(), f.copy().raw())
                val reused = Bitmap.createBitmap(400, 900, Bitmap.Config.ARGB_8888)
                f.copyInto(reused)
                f.copyInto(reused) // the bitmap and the row buffer are used again and again
                assertArrayEquals(b.raw(), reused.raw())
                assertEquals(b.getPixel(399, 899), f.argb(399, 899))
            }
        }
    }

    @Test fun seeThroughPixelsAreReported() {
        val b = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        java.util.Arrays.fill(b.raw(), 0xFF102030.toInt())
        b.setPixel(5, 6, 0xFE102030.toInt())
        val f = direct(b, 0)
        f.argb(4, 6)
        assertFalse(f.sawTransparent)
        f.argb(5, 6)
        assertTrue(f.sawTransparent)
    }

    @Test fun otherLayoutsUseTheOldWay() {
        fun of(size: Int, stride: Int, pixel: Int) = DirectFrame.of(Captured(ByteBuffer.allocateDirect(size), 100, 50, stride, pixel), 100, 50, DirectFrame.RowBuffer())
        assertNotNull(of(400 * 50, 400, 4))
        assertNull(of(400 * 50, 400, 3))
        assertNull(of(402 * 50, 402, 4))
        assertNull(of(400 * 50, 396, 4))
        assertNull(of(400 * 50 - 4, 400, 4))
    }
}
