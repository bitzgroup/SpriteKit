package jp.co.bitz.spritekit

import kotlin.math.pow
import kotlin.math.roundToInt

/** log₂ of a noise texture's cell size, in pixels, at a smoothness of `0` … */
private const val CELL_SIZE_EXPONENT_AT_ZERO = 1.1f

/** … and how much it grows per unit of smoothness. */
private const val CELL_SIZE_EXPONENT_PER_SMOOTHNESS = 5.6f

/** How much the gradient noise is amplified before it's clamped to `-1..1`. */
private const val NOISE_TEXTURE_GAIN = 2f

/** The byte a noise texture's value of `0` maps to … */
private const val NOISE_MIDDLE = 127f

/** … and how far `±1` takes it either way: Apple's noise textures span `14..240`. */
private const val NOISE_SPAN = 113f

/** How far apart, along the noise's third axis, each channel's noise is read. */
private const val CHANNEL_SPACING = 17.37f

/** A noise texture's channels — see [noiseTexturePixels]. */
internal enum class SKNoiseKind(val firstChannel: Int) {
    Grayscale(0),
    Color(1),
    Vector(5),
}

/** A noise texture's size, in whole pixels, as Apple rounds it, never less than one. */
internal fun noiseTextureSize(size: Vector2): Pair<Int, Int> =
    size.x.roundToInt().coerceAtLeast(1) to size.y.roundToInt().coerceAtLeast(1)

/**
 * The premultiplied RGBA bytes, the top row first, of a [width]×[height] noise texture, built to
 * share the structure Apple's noise textures have (recorded on iOS/tvOS simulators) but this
 * port's own noise. Each channel is gradient noise whose cells are `2^(1.1 + 5.6 × smoothness)`
 * pixels across, whatever the texture's size, amplified and clamped to `14..240`; below a cell of
 * one pixel, every pixel is independent. A [SKNoiseKind.Grayscale] texture has the same value in
 * every channel, alpha included; the others have four independent channels, red, green and blue
 * each capped at alpha. The same arguments always give the same pixels.
 */
internal fun noiseTexturePixels(
    smoothness: Float,
    width: Int,
    height: Int,
    kind: SKNoiseKind,
): ByteArray {
    val cell = 2f.pow(CELL_SIZE_EXPONENT_AT_ZERO + CELL_SIZE_EXPONENT_PER_SMOOTHNESS * smoothness)
    val bytes = ByteArray(width * height * BYTES_PER_PIXEL)
    for (y in 0 until height) {
        for (x in 0 until width) {
            noisePixel(cell, x, y, kind).copyInto(bytes, (y * width + x) * BYTES_PER_PIXEL)
        }
    }
    return bytes
}

/** The RGBA bytes of pixel ([x], [y]) of a [kind] noise texture of [cell]-pixel noise. */
private fun noisePixel(
    cell: Float,
    x: Int,
    y: Int,
    kind: SKNoiseKind,
): ByteArray {
    if (kind == SKNoiseKind.Grayscale) {
        val value = noiseByte(cell, x, y, kind.firstChannel).toByte()
        return ByteArray(BYTES_PER_PIXEL) { value }
    }
    val alpha = noiseByte(cell, x, y, kind.firstChannel + 3)
    val rgb = IntArray(3) { minOf(noiseByte(cell, x, y, kind.firstChannel + it), alpha) }
    return byteArrayOf(rgb[0].toByte(), rgb[1].toByte(), rgb[2].toByte(), alpha.toByte())
}

/** One channel's byte at pixel ([x], [y]) for noise of [cell] pixels. */
private fun noiseByte(
    cell: Float,
    x: Int,
    y: Int,
    channel: Int,
): Int {
    val noise =
        if (cell < 1f) {
            pixelNoise(x, y, channel)
        } else {
            NOISE_TEXTURE_GAIN * gradientNoise((x + 0.5f) / cell, (y + 0.5f) / cell, channel * CHANNEL_SPACING + 0.5f)
        }
    return (NOISE_MIDDLE + NOISE_SPAN * noise.coerceIn(-1f, 1f)).roundToInt()
}

/** A value spread evenly over `-1..1`, the same every time for the same pixel and channel. */
@Suppress("MagicNumber")
private fun pixelNoise(
    x: Int,
    y: Int,
    channel: Int,
): Float {
    var h = x * 374761393 + y * 668265263 + channel * 1274126177
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h and 0xFFFF) / 32767.5f - 1f
}
