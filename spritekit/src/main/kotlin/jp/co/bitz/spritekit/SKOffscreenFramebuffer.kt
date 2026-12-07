package jp.co.bitz.spritekit

import android.graphics.Bitmap
import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A GL framebuffer of [width]x[height] pixels backed by an RGBA texture, for drawing off screen.
 * Create, [bind], draw, then [release] on the render thread; [readBitmap] copies what was drawn
 * into a [Bitmap].
 */
internal class SKOffscreenFramebuffer(
    val width: Int,
    val height: Int,
) {
    /** The GL framebuffer's name. */
    val framebuffer: Int

    /** The GL name of the texture it draws into. */
    val texture: Int

    init {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            width,
            height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenFramebuffers(1, ids, 0)
        framebuffer = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texture,
            0,
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        check(status == GLES20.GL_FRAMEBUFFER_COMPLETE) {
            release()
            "Offscreen framebuffer of ${width}x$height is incomplete (status 0x${status.toString(16)})"
        }
    }

    /** Makes this the framebuffer GL draws into, over its whole area. */
    fun bind() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
        GLES20.glViewport(0, 0, width, height)
    }

    /** What was drawn, as a premultiplied [Bitmap] (GL's bottom row becomes the bitmap's last). */
    fun readBitmap(): Bitmap {
        val rowBytes = width * BYTES_PER_PIXEL
        val pixels = ByteBuffer.allocateDirect(rowBytes * height).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        val flipped = ByteBuffer.allocateDirect(rowBytes * height)
        val row = ByteArray(rowBytes)
        for (y in height - 1 downTo 0) {
            pixels.position(y * rowBytes)
            pixels.get(row)
            flipped.put(row)
        }
        flipped.rewind()
        // ARGB_8888 stores each pixel as premultiplied R, G, B, A bytes: glReadPixels' layout.
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(flipped) }
    }

    /** Deletes the framebuffer and its texture, and binds the default framebuffer again. */
    fun release() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    private companion object {
        const val BYTES_PER_PIXEL = 4
    }
}
