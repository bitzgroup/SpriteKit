package jp.co.bitz.spritekit

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * How raw pixel data (`SKTexture(data, size)`, [SKMutableTexture]) is laid out, as recorded on
 * iOS/tvOS simulators (tic-tac-toe's `SKTextureDataParityTests`): the data's first row is the
 * texture's bottom one, or its top one when flipped.
 */
class SKTextureDataTest {
    private val red = byteArrayOf(-1, 0, 0, -1)
    private val green = byteArrayOf(0, -1, 0, -1)
    private val blue = byteArrayOf(0, 0, -1, -1)
    private val white = byteArrayOf(-1, -1, -1, -1)

    private fun ByteBuffer.bytes(): List<Byte> = ByteArray(remaining()).also { get(it) }.toList()

    @Test
    fun `the data's first row is the bottom one`() {
        val ordered = topRowFirst(ByteBuffer.wrap(red + green + blue + white), 2, 2, flipped = false)
        assertEquals((blue + white + red + green).toList(), ordered.bytes())
    }

    @Test
    fun `flipped data's first row is the top one`() {
        val ordered = topRowFirst(ByteBuffer.wrap(red + green + blue + white), 2, 2, flipped = true)
        assertEquals((red + green + blue + white).toList(), ordered.bytes())
    }

    @Test
    fun `pixels are read from the data's position on, and anything past them is left out`() {
        val data = ByteBuffer.wrap(byteArrayOf(9, 9, 9, 9) + red + green + blue + white + byteArrayOf(9, 9, 9, 9))
        data.position(4)
        assertEquals((green + red).toList(), topRowFirst(data, 1, 2, flipped = false).bytes())
    }

    @Test
    fun `isPowerOfTwo`() {
        assertTrue(listOf(1, 2, 64, 1024).all(::isPowerOfTwo))
        assertFalse(listOf(0, 3, 56, 192).any(::isPowerOfTwo))
    }
}
