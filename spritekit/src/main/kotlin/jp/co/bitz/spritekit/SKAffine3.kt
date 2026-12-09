package jp.co.bitz.spritekit

/** An affine map of 3D points: [linear] (3×3, rows first), then [translation]. */
internal class SKAffine3(
    val linear: FloatArray,
    val translation: FloatArray,
) {
    /** [point] at `z = 0`, mapped, with `z` dropped. */
    fun apply(point: Vector2): Vector2 {
        val m = linear
        return Vector2(
            m[0] * point.x + m[1] * point.y + translation[0],
            m[3] * point.x + m[4] * point.y + translation[1],
        )
    }

    /** This map, then [outer]. */
    fun then(outer: SKAffine3): SKAffine3 {
        val a = outer.linear
        val b = linear
        val product =
            FloatArray(9) { i ->
                (0..2).sumOf {
                        k ->
                    (a[i / 3 * 3 + k] * b[k * 3 + i % 3]).toDouble()
                }.toFloat()
            }
        val moved =
            FloatArray(3) { i ->
                (0..2).sumOf {
                        k ->
                    (a[i * 3 + k] * translation[k]).toDouble()
                }.toFloat() + outer.translation[i]
            }
        return SKAffine3(product, moved)
    }

    /**
     * The inverse map. A matrix without an inverse, such as a transform node turned edge-on,
     * gives non-finite values, so a point converted through it matches nothing.
     */
    fun inverse(): SKAffine3 {
        val (a, b, c) = Triple(linear[0], linear[1], linear[2])
        val (d, e, f) = Triple(linear[3], linear[4], linear[5])
        val (g, h, i) = Triple(linear[6], linear[7], linear[8])
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val inverse =
            floatArrayOf(
                (e * i - f * h) / det, (c * h - b * i) / det, (b * f - c * e) / det,
                (f * g - d * i) / det, (a * i - c * g) / det, (c * d - a * f) / det,
                (d * h - e * g) / det, (b * g - a * h) / det, (a * e - b * d) / det,
            )
        val t = translation
        val moved =
            FloatArray(3) { r -> -(inverse[r * 3] * t[0] + inverse[r * 3 + 1] * t[1] + inverse[r * 3 + 2] * t[2]) }
        return SKAffine3(inverse, moved)
    }

    companion object {
        val Identity: SKAffine3 = SKAffine3(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), FloatArray(3))
    }
}
