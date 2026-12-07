package jp.co.bitz.spritekit

import kotlin.math.floor

/** Noise cells per meter for a [SKFieldNode.smoothness] of `0` (rough) … */
private const val ROUGH_CELLS_PER_METER = 4f

/** … and of `1` (smooth). */
private const val SMOOTH_CELLS_PER_METER = 0.5f

/** How far apart, in noise cells, the two components' noise is read, so they vary independently. */
private const val SECOND_COMPONENT_OFFSET = 57.31f

/**
 * The noise [SKFieldNode.noiseField] and [SKFieldNode.turbulenceField] push with at [offset]
 * meters from the field node after [time] seconds: each component a smooth gradient noise, about
 * `-1..1`, finer for a lower [SKFieldNode.smoothness] and moving through time at
 * [SKFieldNode.animationSpeed]. This port's own noise: Apple's isn't documented.
 */
internal fun fieldNoise(
    field: SKFieldNode,
    offset: Vector2,
    time: Double,
): Vector2 {
    val smoothness = field.smoothness.coerceIn(0f, 1f)
    val cellsPerMeter = ROUGH_CELLS_PER_METER + (SMOOTH_CELLS_PER_METER - ROUGH_CELLS_PER_METER) * smoothness
    val x = offset.x * cellsPerMeter
    val y = offset.y * cellsPerMeter
    val t = (time * field.animationSpeed).toFloat()
    return Vector2(
        gradientNoise(x, y, t),
        gradientNoise(x + SECOND_COMPONENT_OFFSET, y - SECOND_COMPONENT_OFFSET, t + SECOND_COMPONENT_OFFSET),
    )
}

/** Perlin's improved gradient noise in three dimensions, about `-1..1`. */
internal fun gradientNoise(
    x: Float,
    y: Float,
    z: Float,
): Float {
    val x0 = floor(x).toInt()
    val y0 = floor(y).toInt()
    val z0 = floor(z).toInt()
    val fx = x - x0
    val fy = y - y0
    val fz = z - z0
    val u = fade(fx)
    val v = fade(fy)
    val w = fade(fz)

    fun corner(
        dx: Int,
        dy: Int,
        dz: Int,
    ): Float = grad(hash(x0 + dx, y0 + dy, z0 + dz), fx - dx, fy - dy, fz - dz)
    val x00 = lerp(corner(0, 0, 0), corner(1, 0, 0), u)
    val x10 = lerp(corner(0, 1, 0), corner(1, 1, 0), u)
    val x01 = lerp(corner(0, 0, 1), corner(1, 0, 1), u)
    val x11 = lerp(corner(0, 1, 1), corner(1, 1, 1), u)
    return lerp(lerp(x00, x10, v), lerp(x01, x11, v), w)
}

private fun fade(t: Float): Float = t * t * t * (t * (t * 6 - 15) + 10)

private fun lerp(
    a: Float,
    b: Float,
    t: Float,
): Float = a + (b - a) * t

/** A well-mixed hash of a lattice point. */
@Suppress("MagicNumber")
private fun hash(
    x: Int,
    y: Int,
    z: Int,
): Int {
    var h = x * 374761393 + y * 668265263 + z * 1274126177
    h = (h xor (h ushr 13)) * 1274126177
    return h xor (h ushr 16)
}

/** The dot product of one of Perlin's 12 edge gradients, picked by [hash], with (x, y, z). */
@Suppress("MagicNumber")
private fun grad(
    hash: Int,
    x: Float,
    y: Float,
    z: Float,
): Float {
    val h = hash and 15
    val u = if (h < 8) x else y
    val v =
        when {
            h < 4 -> y
            h == 12 || h == 14 -> x
            else -> z
        }
    return (if (h and 1 == 0) u else -u) + (if (h and 2 == 0) v else -v)
}
