package jp.co.bitz.spritekit

/** The byte value of a texel channel that stands for no velocity. */
private const val TEXEL_ZERO = 127f

/** The largest value of a byte. */
private const val BYTE_MAX = 255f

/** Rec. 601's luma weights. */
private const val LUMA_RED = 0.299f
private const val LUMA_GREEN = 0.587f
private const val LUMA_BLUE = 0.114f

/**
 * A texture's pixels, [width] by [height], as the premultiplied RGBA bytes it holds, the top row
 * first -- what a texture-driven velocity field reads its velocities from, and a texture body its
 * shape.
 */
internal class SKTexturePixels(
    val width: Int,
    val height: Int,
    private val bytes: ByteArray,
) {
    init {
        require(bytes.size >= width * height * BYTES_PER_PIXEL) {
            "$width x $height pixels need more than ${bytes.size} bytes."
        }
    }

    /**
     * The Rec. 601 luma, `0..1`, of the texel at [column] and [rowFromTop], from its stored
     * (premultiplied) color bytes — what a normal map is made from.
     */
    fun lumaAt(
        column: Int,
        rowFromTop: Int,
    ): Float {
        val index = (rowFromTop * width + column) * BYTES_PER_PIXEL
        return (
            LUMA_RED * unsigned(bytes[index]) +
                LUMA_GREEN * unsigned(bytes[index + 1]) +
                LUMA_BLUE * unsigned(bytes[index + 2])
        ) / BYTE_MAX
    }

    /** The alpha byte, `0` to `255`, of the texel at [column] and [rowFromTop]. */
    fun alphaAt(
        column: Int,
        rowFromTop: Int,
    ): Int = unsigned(bytes[(rowFromTop * width + column) * BYTES_PER_PIXEL + 3])

    /**
     * The velocity, in meters per second, the texel at [column] and [rowFromTop] stands for, as
     * on Apple: its red and green bytes `c` are `(c − 127) / 127`, each times its alpha over 255.
     * Blue is ignored.
     */
    fun velocityAt(
        column: Int,
        rowFromTop: Int,
    ): Vector2 {
        val index = (rowFromTop * width + column) * BYTES_PER_PIXEL
        val alpha = unsigned(bytes[index + 3]) / BYTE_MAX
        return Vector2(texelChannel(bytes[index]) * alpha, texelChannel(bytes[index + 1]) * alpha)
    }

    /**
     * The velocity, in meters per second, a texture-driven velocity field gives a body moving at
     * [velocity] meters per second (already turned by the field's rotation), as Apple's does
     * (recorded on iOS/tvOS simulators): the texture is a table indexed by the velocity, column
     * `width / 2 + velocity.x × width` and row `height / 2 + velocity.y × height` from the top,
     * each truncated towards zero, `width / 2` and `height / 2` in whole pixels. A velocity that
     * reads outside the texture gives none.
     */
    fun lookUp(velocity: Vector2): Vector2 {
        val column = (width / 2 + velocity.x * width).toInt()
        val row = (height / 2 + velocity.y * height).toInt()
        return if (column in 0 until width && row in 0 until height) velocityAt(column, row) else Vector2.Zero
    }
}

private fun unsigned(byte: Byte): Int = byte.toInt() and 0xFF

private fun texelChannel(byte: Byte): Float = (unsigned(byte) - TEXEL_ZERO) / TEXEL_ZERO
