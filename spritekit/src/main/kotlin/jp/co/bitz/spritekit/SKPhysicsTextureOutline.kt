package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The alpha above which a texel counts as part of a texture body's shape when no threshold is
 * given: Apple's undocumented default, recorded on iOS/tvOS simulators as between `12/255` and
 * `16/255`.
 */
internal const val DEFAULT_TEXTURE_BODY_ALPHA_THRESHOLD = 0.05f

/** How far, in texels, a traced outline may be straightened. */
private const val OUTLINE_TOLERANCE = 0.5f

/** The smallest area, in square texels, a traced outline needs to make a body. */
private const val MIN_OUTLINE_AREA = 1f

/** The eight neighbors of a texel, counterclockwise from east, rows counted upwards. */
private val NEIGHBORS = listOf(1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1, 0 to -1, 1 to -1)

/** A texture's texels as solid or not, [width] by [height], row `0` at the bottom. */
internal class SKTexelMask(
    val width: Int,
    val height: Int,
    private val solid: (column: Int, row: Int) -> Boolean,
) {
    operator fun get(
        column: Int,
        row: Int,
    ): Boolean = column in 0 until width && row in 0 until height && solid(column, row)
}

/**
 * The outline of the shape in [mask] a texture body takes, as Apple's does (recorded on iOS/tvOS
 * simulators): only the solid texels connected, edges or corners, to the first one found
 * scanning rows from the bottom, each left to right; holes in them filled. The outline runs
 * through the centers of the shape's edge texels, so it lies about half a texel inside the solid
 * ones, as Apple's does to within a fraction of a texel; it's then straightened to within
 * [tolerance] texels. Where the shape narrows to a single texel or a corner, the outline is
 * split there into several loops. Returns the loops in texel coordinates, counterclockwise or
 * not, or an empty list when the shape is too small to make a body -- under about 3 by 3 texels,
 * like Apple's.
 */
internal fun textureOutline(
    mask: SKTexelMask,
    tolerance: Float = OUTLINE_TOLERANCE,
): List<List<Vector2>> {
    val start = firstSolidTexel(mask) ?: return emptyList()
    val loops =
        splitAtRepeats(
            traceBoundary(mask, start),
        ).map { straightened(it, tolerance) }.filter { abs(area(it)) > 0f }
    return if (loops.sumOf { abs(area(it)).toDouble() } > MIN_OUTLINE_AREA) loops else emptyList()
}

private fun firstSolidTexel(mask: SKTexelMask): Pair<Int, Int>? {
    for (row in 0 until mask.height) {
        for (column in 0 until mask.width) if (mask[column, row]) return column to row
    }
    return null
}

/**
 * The texels around [start]'s shape's outer edge, in order (Moore-neighbor tracing, the shape on
 * the left), each as its center; a texel the edge passes more than once appears each time.
 */
private fun traceBoundary(
    mask: SKTexelMask,
    start: Pair<Int, Int>,
): List<Vector2> {
    val boundary = mutableListOf(center(start))
    var current = start
    // The start is the bottom row's leftmost texel, so tracing begins as if arriving heading east.
    var heading = 0
    var firstStep: Pair<Pair<Int, Int>, Int>? = null
    var step = nextStep(mask, current, heading)?.let { current to it }
    while (step != null && step != firstStep) {
        if (firstStep == null) firstStep = step
        val turn = step.second
        current = current.first + NEIGHBORS[turn].first to current.second + NEIGHBORS[turn].second
        heading = turn
        boundary += center(current)
        step = nextStep(mask, current, heading)?.let { current to it }
    }
    if (boundary.size > 1) boundary.removeAt(boundary.lastIndex)
    return boundary
}

/** The direction from [texel] to the next edge texel, having arrived [heading], or `null` if it stands alone. */
private fun nextStep(
    mask: SKTexelMask,
    texel: Pair<Int, Int>,
    heading: Int,
): Int? {
    val back = (heading + NEIGHBORS.size / 2) % NEIGHBORS.size
    return (1..NEIGHBORS.size)
        .map { (back + it) % NEIGHBORS.size }
        .firstOrNull { mask[texel.first + NEIGHBORS[it].first, texel.second + NEIGHBORS[it].second] }
}

private fun center(texel: Pair<Int, Int>) = Vector2(texel.first + 0.5f, texel.second + 0.5f)

/** [path], a closed loop that may pass a point more than once, as loops that each pass it once. */
private fun splitAtRepeats(path: List<Vector2>): List<List<Vector2>> {
    val loops = mutableListOf<List<Vector2>>()
    val stack = mutableListOf<Vector2>()
    for (point in path) {
        val earlier = stack.indexOf(point)
        if (earlier >= 0) {
            loops += stack.subList(earlier, stack.size).toList()
            while (stack.size > earlier + 1) stack.removeAt(stack.lastIndex)
        } else {
            stack += point
        }
    }
    loops += stack
    return loops.filter { it.size >= 3 }
}

/** [loop] straightened (Douglas-Peucker, closed) to within [tolerance]. */
internal fun straightened(
    loop: List<Vector2>,
    tolerance: Float,
): List<Vector2> {
    // Split the loop at its two points farthest apart, then straighten each half.
    val first = 0
    val far = loop.indices.maxBy { (loop[it] - loop[first]).length() }
    val halves = listOf(loop.subList(first, far + 1), loop.subList(far, loop.size) + loop[first])
    return halves.flatMap { simplify(it, tolerance).dropLast(1) }
}

private fun simplify(
    points: List<Vector2>,
    tolerance: Float,
): List<Vector2> {
    if (points.size < 3) return points
    val a = points.first()
    val b = points.last()
    val (index, distance) =
        (1 until points.lastIndex).map { it to distanceToSegment(points[it], a, b) }.maxBy { it.second }
    return if (distance <= tolerance) {
        listOf(a, b)
    } else {
        val before = simplify(points.subList(0, index + 1), tolerance)
        before.dropLast(1) + simplify(points.subList(index, points.size), tolerance)
    }
}

private fun distanceToSegment(
    p: Vector2,
    a: Vector2,
    b: Vector2,
): Float {
    val ab = b - a
    val lengthSquared = ab.x * ab.x + ab.y * ab.y
    if (lengthSquared == 0f) return (p - a).length()
    val t = (((p - a).x * ab.x + (p - a).y * ab.y) / lengthSquared).coerceIn(0f, 1f)
    val closest = Vector2(a.x + ab.x * t, a.y + ab.y * t)
    val dx = p.x - closest.x
    val dy = p.y - closest.y
    return sqrt(dx * dx + dy * dy)
}

internal fun area(loop: List<Vector2>): Float =
    loop.indices.sumOf { (loop[it] cross loop[(it + 1) % loop.size]).toDouble() }.toFloat() / 2f

/**
 * The shape of a body traced from [texture]'s texels with an alpha above [alphaThreshold] (`0` to
 * `1`), scaled to [size] and centered on the node's origin, or `null` when there's too little to
 * trace; see [textureOutline].
 */
internal fun textureBodyShape(
    texture: SKTexture,
    alphaThreshold: Float,
    size: Vector2,
): SKPhysicsShape? {
    val mask = alphaMask(texture.fieldPixels(), alphaThreshold)
    return outlineShape(mask, size)
}

/** [pixels]' texels with an alpha above [alphaThreshold] (`0` to `1`), as a mask with row `0` at the bottom. */
internal fun alphaMask(
    pixels: SKTexturePixels,
    alphaThreshold: Float,
): SKTexelMask {
    val limit = alphaThreshold * BYTE_MAX
    return SKTexelMask(
        pixels.width,
        pixels.height,
    ) { column, row -> pixels.alphaAt(column, pixels.height - 1 - row) > limit }
}

/** The shape of a body traced from [mask] (see [textureOutline]), scaled to [size] and centered. */
internal fun outlineShape(
    mask: SKTexelMask,
    size: Vector2,
): SKPhysicsShape? {
    val loops = textureOutline(mask)
    if (loops.isEmpty()) return null
    val scaleX = size.x / mask.width
    val scaleY = size.y / mask.height
    val shapes =
        loops.map { loop ->
            polygonShape(loop.map { Vector2((it.x - mask.width / 2f) * scaleX, (it.y - mask.height / 2f) * scaleY) })
        }
    val parts = shapes.flatMap { (it as? SKPhysicsShape.Compound)?.parts ?: listOf(it) }
    return parts.singleOrNull() ?: SKPhysicsShape.Compound(parts)
}

private const val BYTE_MAX = 255f
