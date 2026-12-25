package com.chess.overlay

import android.graphics.Bitmap
import android.media.Image
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer

/** One captured picture of the screen, for the length of one tick. */
interface ScreenFrame {
    val width: Int
    val height: Int
    /** `0xAARRGGBB`. */
    fun argb(x: Int, y: Int): Int
    /** A new bitmap of full-width rows. */
    fun cutRows(y: Int, rows: Int): Bitmap
    /** A new bitmap of the whole screen. */
    fun copy(): Bitmap
}

/** 1.3.0's way: the whole screen as a bitmap, and [pixels] as the board reader took them from it. */
class BitmapFrame(private val bitmap: Bitmap, private val pixels: () -> IntArray?) : ScreenFrame {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
    override fun argb(x: Int, y: Int): Int = pixels()?.get(y * bitmap.width + x) ?: bitmap.getPixel(x, y)
    override fun cutRows(y: Int, rows: Int): Bitmap = Bitmap.createBitmap(bitmap, 0, y, bitmap.width, rows)
    override fun copy(): Bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
}

/**
 * C2 and C3: the captured picture where the system wrote it. Only the pixels asked for are read. The image must stay open
 * while this is used.
 */
class DirectFrame private constructor(
    private val bytes: ByteBuffer,
    override val width: Int,
    override val height: Int,
    private val rowStride: Int,
    private val rowBuffer: RowBuffer
) : ScreenFrame {

    /** Kept between frames: rows without the padding some phones add at the end of each. */
    class RowBuffer {
        private var buf: ByteBuffer? = null
        fun of(size: Int): ByteBuffer {
            val b = buf?.takeIf { it.capacity() >= size } ?: ByteBuffer.allocateDirect(size).also { buf = it }
            b.clear()
            b.limit(size)
            return b
        }
    }

    companion object {
        /** Null when the picture isn't laid out as expected; the caller then does what 1.3.0 does. */
        fun of(image: Image, width: Int, height: Int, rowBuffer: RowBuffer): DirectFrame? {
            val plane = image.planes.firstOrNull() ?: return null
            val stride = plane.rowStride
            if (plane.pixelStride != 4 || stride % 4 != 0 || stride < width * 4) return null
            val buffer = plane.buffer.duplicate()
            buffer.clear()
            if (buffer.capacity() < stride.toLong() * (height - 1) + width * 4L) return null
            return DirectFrame(buffer, width, height, stride, rowBuffer)
        }
    }

    // Bytes are R, G, B, A, so a little-endian int is 0xAABBGGRR.
    private val ints: IntBuffer = bytes.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()

    /** Pixels in a row of memory, padding included. */
    val stride: Int = rowStride / 4

    /** True once a see-through pixel was read. A bitmap would change its colors, so the caller must use 1.3.0's way. */
    var sawTransparent = false
        private set

    /** The pixel [index] places into the picture, counting [stride] a row. */
    fun at(index: Int): Int {
        val v = ints.get(index)
        if (v ushr 24 != 0xFF) sawTransparent = true
        return (v and 0xFF00FF00.toInt()) or ((v and 0xFF) shl 16) or ((v ushr 16) and 0xFF)
    }

    override fun argb(x: Int, y: Int): Int = at(y * stride + x)

    override fun cutRows(y: Int, rows: Int): Bitmap {
        val out = Bitmap.createBitmap(width, rows, Bitmap.Config.ARGB_8888)
        val rowBytes = width * 4
        val src = bytes.duplicate()
        if (rowStride == rowBytes) {
            src.position(y * rowStride)
            src.limit((y + rows) * rowStride)
            out.copyPixelsFromBuffer(src)
            return out
        }
        val packed = rowBuffer.of(rowBytes * rows)
        for (r in y until y + rows) {
            src.limit(r * rowStride + rowBytes)
            src.position(r * rowStride)
            packed.put(src)
        }
        packed.flip()
        out.copyPixelsFromBuffer(packed)
        return out
    }

    override fun copy(): Bitmap = cutRows(0, height)

    /** The whole picture, written into [out] (a bitmap of the same size). */
    fun copyInto(out: Bitmap) {
        val rowBytes = width * 4
        val src = bytes.duplicate()
        if (rowStride == rowBytes) {
            src.position(0)
            src.limit(height * rowBytes)
            out.copyPixelsFromBuffer(src)
            return
        }
        val packed = rowBuffer.of(rowBytes * height)
        for (r in 0 until height) {
            src.limit(r * rowStride + rowBytes)
            src.position(r * rowStride)
            packed.put(src)
        }
        packed.flip()
        out.copyPixelsFromBuffer(packed)
    }
}
