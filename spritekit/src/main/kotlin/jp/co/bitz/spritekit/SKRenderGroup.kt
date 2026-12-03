package jp.co.bitz.spritekit

import kotlin.math.ceil
import kotlin.math.hypot

/**
 * What an [SKEffectNode] (an [SKScene] included) with [SKEffectNode.shouldEnableEffects] set draws
 * as one image: [commands], drawn into an image cleared to [background] (an [SKScene]'s) or else
 * transparent, whose `[bottomLeft, bottomRight, topRight, topLeft]` corners are [corners], in the
 * same space as [commands]' vertices. The command carrying it draws that image across the same
 * corners, its texture coordinates running `0..1`. Not part of the public API.
 */
internal class SKRenderGroup(
    val commands: List<SKRenderCommand>,
    val corners: List<Vector2>,
    val background: Int? = null,
) {
    /** The bottom edge, from the bottom-left corner to the bottom-right one. */
    val across: Vector2 get() = corners[1] - corners[0]

    /** The left edge, from the bottom-left corner to the top-left one. */
    val up: Vector2 get() = corners[3] - corners[0]

    /**
     * The image's size in pixels when drawn through [toPixels] (a draw target's mapping into its
     * pixels): its edges' lengths there, rounded up, from `1` to [maxSize].
     */
    fun imageSize(
        toPixels: SKAffineTransform,
        maxSize: Int,
    ): Pair<Int, Int> {
        fun pixels(edge: Vector2): Int {
            val length = toPixels.applyLinear(edge).let { hypot(it.x, it.y) }
            return ceil(length - SIZE_TOLERANCE).toInt().coerceIn(1, maxSize)
        }
        return pixels(across) to pixels(up)
    }

    /**
     * The mapping from [commands]' space into an image of [width]x[height] pixels: the bottom-left
     * corner to `(0, 0)`, the bottom-right one to `(width, 0)` and the top-left one to
     * `(0, height)`. `null` when the corners enclose no area.
     */
    fun toImage(
        width: Int,
        height: Int,
    ): SKAffineTransform? {
        val across = across
        val up = up
        val determinant = across.x * up.y - up.x * across.y
        if (determinant == 0f) return null
        val a = width * up.y / determinant
        val b = -width * up.x / determinant
        val c = -height * across.y / determinant
        val d = height * across.x / determinant
        val origin = corners[0]
        return SKAffineTransform(a, b, c, d, -(a * origin.x + b * origin.y), -(c * origin.x + d * origin.y))
    }

    private companion object {
        /** How far past a whole number an edge can be and still take that many pixels (float error). */
        const val SIZE_TOLERANCE = 1e-3f
    }
}

/**
 * A 2D affine transform: `x' = a·x + b·y + tx`, `y' = c·x + d·y + ty`. Not part of the public API.
 */
internal data class SKAffineTransform(
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float,
    val tx: Float,
    val ty: Float,
) {
    fun apply(point: Vector2): Vector2 = Vector2(a * point.x + b * point.y + tx, c * point.x + d * point.y + ty)

    /** [vector] transformed without the translation. */
    fun applyLinear(vector: Vector2): Vector2 = Vector2(a * vector.x + b * vector.y, c * vector.x + d * vector.y)

    /**
     * This transform, into pixels of a `glViewport` of [width]x[height], followed by that viewport's
     * mapping into GL's clip space: a column-major 4×4 matrix for a vertex shader's `u_MVP`.
     */
    fun toClipSpace(
        width: Float,
        height: Float,
    ): FloatArray {
        val scaleX = 2f / width
        val scaleY = 2f / height
        return floatArrayOf(
            a * scaleX, c * scaleY, 0f, 0f,
            b * scaleX, d * scaleY, 0f, 0f,
            0f, 0f, -1f, 0f,
            tx * scaleX - 1f, ty * scaleY - 1f, 0f, 1f,
        )
    }

    companion object {
        /**
         * The transform from a projection's space — [projection]'s rectangle — into the pixels of a
         * viewport of [width]x[height] showing it.
         */
        fun fromProjection(
            projection: SKSceneProjection,
            width: Float,
            height: Float,
        ): SKAffineTransform {
            val a = width / (projection.right - projection.left)
            val d = height / (projection.top - projection.bottom)
            return SKAffineTransform(a, 0f, 0f, d, -projection.left * a, -projection.bottom * d)
        }
    }
}
