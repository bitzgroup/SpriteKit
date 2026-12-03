package jp.co.bitz.spritekit

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A texture whose pixels are rewritten in place — Apple's `SKMutableTexture`. It starts clear;
 * [modifyPixelData] hands over its pixels to change.
 *
 * Deviation: Apple's `SKMutableTexture(size:pixelFormat:)` takes a CoreVideo pixel format; this
 * library has only the default, premultiplied RGBA with eight bits a channel.
 */
public class SKMutableTexture(
    size: Vector2,
) : SKTexture(Bitmap.createBitmap(size.x.toInt(), size.y.toInt(), Bitmap.Config.ARGB_8888)) {
    /** The pixels as [modifyPixelData] hands them over, kept between calls. */
    private val pixelData: ByteBuffer =
        ByteBuffer.allocateDirect(bitmap.width * bitmap.height * BYTES_PER_PIXEL).order(ByteOrder.nativeOrder())

    /**
     * Calls [block] with this texture's pixels and their length in bytes, then draws whatever it
     * wrote — Apple's `modifyPixelData`. The pixels are laid out as for `SKTexture(data, size)`:
     * premultiplied RGBA, four bytes each, the bottom row first. They're the ones last written, so
     * a change can build on the previous one. As on Apple (verified on iOS/tvOS simulators), [block]
     * runs before this returns, on the calling thread.
     */
    public fun modifyPixelData(block: (pixelData: ByteBuffer, lengthInBytes: Int) -> Unit) {
        synchronized(gpuState) {
            pixelData.clear()
            block(pixelData, pixelData.capacity())
            pixelData.clear()
            writePixelData(pixelData, bitmap, flipped = false)
            gpuState.contentVersion++
        }
    }
}
