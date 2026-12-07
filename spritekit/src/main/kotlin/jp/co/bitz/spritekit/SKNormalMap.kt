package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** The contrast [SKTexture.generatingNormalMap] without arguments acts like (recorded on iOS/tvOS simulators). */
internal const val DEFAULT_NORMAL_MAP_CONTRAST = 12f

/**
 * How many texels either side a smoothness of `1` or more blurs the luma over, which spreads a
 * slope over one more: four, as far as Apple's smoothing spreads it.
 */
private const val MAX_SMOOTHING_RADIUS = 3

private const val BYTE_MAX = 255f

/**
 * The opaque RGBA bytes, the top row first, of the normal map of a [width]×[height] texture whose
 * texel at column `x`, row `y` from the top has the luma `luma(x, y)` — what
 * [SKTexture.generatingNormalMap] makes.
 *
 * As on Apple without smoothing (recorded on iOS/tvOS simulators): each texel faces down the
 * luma's slope, its central difference (an edge texel standing in for its missing neighbor) times
 * [contrast], so the normal is `normalize(−dx, dy, 1)` with `y` up, stored as
 * `floor((n + 1) / 2 × 255)`. A [smoothness] above `0` first blurs the luma with a tent of up to
 * [MAX_SMOOTHING_RADIUS] texels either side, the full width from `1` on, so a slope spreads over up
 * to four texels either side, as far as Apple's smoothing spreads it; Apple's rule wasn't
 * recorded, so smoothed maps differ from Apple's.
 */
internal fun normalMapPixels(
    width: Int,
    height: Int,
    smoothness: Float,
    contrast: Float,
    luma: (Int, Int) -> Float,
): ByteArray {
    val radius = ceil(MAX_SMOOTHING_RADIUS * smoothness.coerceIn(0f, 1f)).toInt()
    val heights = smoothed(Array(height) { y -> FloatArray(width) { x -> luma(x, y) } }, radius)

    fun at(
        x: Int,
        y: Int,
    ) = heights[y.coerceIn(0, height - 1)][x.coerceIn(0, width - 1)]
    val bytes = ByteArray(width * height * BYTES_PER_PIXEL)
    for (y in 0 until height) {
        for (x in 0 until width) {
            val dx = (at(x + 1, y) - at(x - 1, y)) / 2f * contrast
            // Rows count down, so the slope down the texture is the normal's y, which points up.
            val dyDown = (at(x, y + 1) - at(x, y - 1)) / 2f * contrast
            val length = sqrt(dx * dx + dyDown * dyDown + 1f)
            val index = (y * width + x) * BYTES_PER_PIXEL
            bytes[index] = encodeNormal(-dx / length)
            bytes[index + 1] = encodeNormal(dyDown / length)
            bytes[index + 2] = encodeNormal(1f / length)
            bytes[index + 3] = BYTE_MAX.toInt().toByte()
        }
    }
    return bytes
}

/** A normal's component `n`, `-1..1`, as Apple stores it: `floor((n + 1) / 2 × 255)`. */
private fun encodeNormal(component: Float): Byte =
    floor((component + 1f) / 2f * BYTE_MAX).toInt().coerceIn(0, BYTE_MAX.toInt()).toByte()

/**
 * [rows] blurred by a tent [radius] texels either side, across and then down, each edge texel
 * standing in for those beyond it; [rows] itself when [radius] is `0`.
 */
private fun smoothed(
    rows: Array<FloatArray>,
    radius: Int,
): Array<FloatArray> {
    if (radius == 0) return rows
    val weights = FloatArray(2 * radius + 1) { (radius + 1 - abs(it - radius)).toFloat() }
    val total = weights.sum()
    val height = rows.size
    val width = rows[0].size
    val across =
        Array(height) { y ->
            FloatArray(width) { x ->
                weights.indices.sumOf { i ->
                    (weights[i] * rows[y][(x + i - radius).coerceIn(0, width - 1)]).toDouble()
                }.toFloat() / total
            }
        }
    return Array(height) { y ->
        FloatArray(width) { x ->
            weights.indices.sumOf { i ->
                (weights[i] * across[(y + i - radius).coerceIn(0, height - 1)][x]).toDouble()
            }.toFloat() / total
        }
    }
}
