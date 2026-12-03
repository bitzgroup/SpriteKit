package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * A flat triangle list ([vertices], a multiple of 3) plus one alpha multiplier per vertex
 * ([alphas], the same size), which the renderer interpolates across each triangle.
 */
internal class SKStrokeMesh(
    val vertices: List<Vector2>,
    val alphas: List<Float>,
)

/**
 * How far inside an antialiased outline's edge its fade starts, in pixels. Apple fades an outline
 * linearly over 1.7 pixels across each edge, from fully opaque this far inside the edge to fully
 * transparent [ANTIALIAS_OUTER_PIXELS] outside it (verified on iOS/tvOS simulators).
 */
internal const val ANTIALIAS_INNER_PIXELS = 1.12f

/** How far outside an antialiased outline's edge its fade ends, in pixels. See [ANTIALIAS_INNER_PIXELS]. */
internal const val ANTIALIAS_OUTER_PIXELS = 0.58f

/**
 * The narrowest half-width, in pixels, an antialiased outline is drawn at. Apple draws thinner
 * outlines (under about two and a half pixels) fainter and wider than their width, about as much
 * ink as a 2.4-pixel line; this approximates that.
 */
internal const val ANTIALIAS_MIN_HALF_WIDTH_PIXELS = 1.2f

/**
 * [triangulateStroke]'s outline, antialiased the way Apple's `SKShapeNode` antialiases one: an
 * opaque core [ANTIALIAS_INNER_PIXELS] narrower than the outline on each side, wrapped in a
 * fringe whose vertex alphas fade from `1` at the core to `0` [ANTIALIAS_OUTER_PIXELS] plus
 * [glowWidth] outside the outline — along both sides, around the outer side of every join and
 * around round ends. Butt and square ends stop sharply: a butt end at the endpoint, a square one
 * at the core's own square end. [pixelSize] is one pixel in the shape's local units: Apple sizes
 * the fade in screen pixels at the node's own scale of `1`, so scaling the node scales the fade
 * with it; [glowWidth] is in local units already (verified on iOS/tvOS simulators).
 *
 * Where a fringe meets a turn, its clear edge is the fade's width beyond the core's corner along
 * the turn's bisector, as Apple's is — not as far as a miter would reach — so across a 90° turn
 * the fade is `√2` times steeper on the inner side, and reaches the fade's width past the
 * outer miter tip.
 */
@Suppress("LongParameterList")
internal fun triangulateAntialiasedStroke(
    contour: List<Vector2>,
    lineWidth: Float,
    closed: Boolean,
    lineCap: LineCap,
    lineJoin: LineJoin,
    miterLimit: Float,
    pixelSize: Float,
    glowWidth: Float = 0f,
): SKStrokeMesh {
    val points = dedupeConsecutivePoints(dedupeClosingPoint(contour))
    if (points.size < 2 || lineWidth <= 0f) return SKStrokeMesh(emptyList(), emptyList())

    val halfWidth = maxOf(lineWidth / 2f, ANTIALIAS_MIN_HALF_WIDTH_PIXELS * pixelSize)
    val inner = maxOf(halfWidth - ANTIALIAS_INNER_PIXELS * pixelSize, 0f)
    val outer = halfWidth + ANTIALIAS_OUTER_PIXELS * pixelSize + maxOf(glowWidth, 0f)
    val isClosed = closed && points.size > 2

    val mesh = StrokeMeshBuilder(inner, outer)
    mesh.addOpaque(triangulateStroke(points, inner * 2f, isClosed, lineCap, lineJoin, miterLimit))
    val count = points.size
    val joinVertices = if (isClosed) points.indices else 1 until count - 1
    // Each join's corner on the inner side of its turn, shared by the fringes of both segments.
    val innerCorners = arrayOfNulls<InnerCorner>(count)
    for (i in joinVertices) {
        innerCorners[i] = innerCorner(points[(i - 1 + count) % count], points[i], points[(i + 1) % count], inner, outer)
    }
    val segmentCount = if (isClosed) count else count - 1
    for (i in 0 until segmentCount) {
        val j = (i + 1) % count
        mesh.addSegmentFringes(points[i], points[j], innerCorners[i], innerCorners[j])
    }
    for (i in joinVertices) {
        val prev = points[(i - 1 + count) % count]
        val next = points[(i + 1) % count]
        mesh.addJoinFringe(prev, points[i], next, lineJoin, miterLimit)
    }
    if (!isClosed) {
        mesh.addCapFringe(points[0], points[0] - points[1], lineCap)
        mesh.addCapFringe(points.last(), points.last() - points[count - 2], lineCap)
    }
    return mesh.build()
}

/**
 * A join's corner on the inner side of its turn: where the opaque core's two edges meet ([core]),
 * and the fade's width past it along the bisector ([clear]); [side] points to that side.
 */
private class InnerCorner(
    val core: Vector2,
    val clear: Vector2,
    val side: Vector2,
)

/**
 * The inner corner of the turn at [curr], or `null` for a straight run, or a turn so sharp the
 * core's edges meet more than [INNER_CORNER_MAX_RATIO] half-widths away — there each segment's
 * fringe ends square at the joint instead.
 */
private fun innerCorner(
    prev: Vector2,
    curr: Vector2,
    next: Vector2,
    inner: Float,
    outer: Float,
): InnerCorner? {
    val incoming = curr - prev
    val outgoing = next - curr
    val turn = cross(incoming, outgoing)
    // Toward the inside of the turn: left for a counterclockwise turn.
    val side = if (turn > 0f) 1f else -1f
    val n1 = leftNormal(incoming) * side
    val n2 = leftNormal(outgoing) * side
    val bisector = (n1 + n2).normalized()
    val cosHalf = bisector dot n1
    if (turn == 0f || cosHalf <= 1f / INNER_CORNER_MAX_RATIO) return null
    val core = curr + bisector * (inner / cosHalf)
    return InnerCorner(core, core + bisector * (outer - inner), bisector)
}

/**
 * The sharpest inner corner, as the ratio of its miter length to the half-width, that the fringes
 * of both segments meet at; past it they end square at the joint.
 */
private const val INNER_CORNER_MAX_RATIO = 10f

/** Accumulates an antialiased outline's triangles and their vertex alphas. */
private class StrokeMeshBuilder(
    private val inner: Float,
    private val outer: Float,
) {
    private val vertices = mutableListOf<Vector2>()
    private val alphas = mutableListOf<Float>()

    fun build(): SKStrokeMesh = SKStrokeMesh(vertices, alphas)

    fun addOpaque(triangles: List<Vector2>) {
        vertices += triangles
        repeat(triangles.size) { alphas += 1f }
    }

    /**
     * A quad fading from opaque along `innerStart → innerEnd` to transparent along
     * `outerStart → outerEnd`.
     */
    fun addBand(
        innerStart: Vector2,
        outerStart: Vector2,
        outerEnd: Vector2,
        innerEnd: Vector2,
    ) {
        vertices += listOf(innerStart, outerStart, outerEnd, innerStart, outerEnd, innerEnd)
        alphas += listOf(1f, 0f, 0f, 1f, 0f, 1f)
    }

    /**
     * The fringes along both sides of segment `from → to`, each ending at [fromCorner] or
     * [toCorner] where that is the inner corner of a turn on its side, else square at the end.
     */
    fun addSegmentFringes(
        from: Vector2,
        to: Vector2,
        fromCorner: InnerCorner?,
        toCorner: InnerCorner?,
    ) {
        val normal = leftNormal(to - from)
        for (side in listOf(normal, -normal)) {
            val start = fromCorner?.takeIf { it.side dot side > 0f }
            val end = toCorner?.takeIf { it.side dot side > 0f }
            addBand(
                start?.core ?: (from + side * inner),
                start?.clear ?: (from + side * outer),
                end?.clear ?: (to + side * outer),
                end?.core ?: (to + side * inner),
            )
        }
    }

    /** The fringe along the side of segment `from → to` that [normal] (a unit vector) points to. */
    fun addSideFringe(
        from: Vector2,
        to: Vector2,
        normal: Vector2,
    ) = addBand(from + normal * inner, from + normal * outer, to + normal * outer, to + normal * inner)

    /**
     * The fringe around the outer side of the turn at [curr], following the join's own shape: past
     * a miter's tip, it reaches the fade's width beyond the core's tip along the bisector.
     */
    fun addJoinFringe(
        prev: Vector2,
        curr: Vector2,
        next: Vector2,
        lineJoin: LineJoin,
        miterLimit: Float,
    ) {
        val incoming = curr - prev
        val outgoing = next - curr
        val turn = cross(incoming, outgoing)
        if (turn == 0f) return
        val side = if (turn > 0f) -1f else 1f
        val n1 = leftNormal(incoming) * side
        val n2 = leftNormal(outgoing) * side
        val bisector = (n1 + n2).normalized()
        val cosHalf = bisector dot n1
        val ratio = if (cosHalf > 0f) 1f / cosHalf else Float.POSITIVE_INFINITY
        when {
            lineJoin == LineJoin.Round -> addArcFringe(curr, arcDirections(n1, n2))
            lineJoin == LineJoin.Miter && ratio <= miterLimit -> {
                val tipInner = curr + bisector * (inner * ratio)
                val tipOuter = tipInner + bisector * (outer - inner)
                addBand(curr + n1 * inner, curr + n1 * outer, tipOuter, tipInner)
                addBand(tipInner, tipOuter, curr + n2 * outer, curr + n2 * inner)
            }
            else -> addBand(curr + n1 * inner, curr + n1 * outer, curr + n2 * outer, curr + n2 * inner)
        }
    }

    /**
     * The fringe around an open outline's [end], where [outward] points away from the line: around
     * a round end, and along the sides of a square one, whose end itself stays sharp as a butt
     * end's does.
     */
    fun addCapFringe(
        end: Vector2,
        outward: Vector2,
        lineCap: LineCap,
    ) {
        val direction = outward.normalized()
        if (direction == Vector2.Zero) return
        val normal = Vector2(-direction.y, direction.x)
        when (lineCap) {
            LineCap.Round -> addArcFringe(end, arcDirections(normal, -normal, through = direction))
            LineCap.Square -> {
                val coreEnd = end + direction * inner
                addSideFringe(end, coreEnd, normal)
                addSideFringe(coreEnd, end, -normal)
            }
            LineCap.Butt -> Unit
        }
    }

    /** An annulus from [inner] to [outer] around [center], through each of [directions] in turn. */
    private fun addArcFringe(
        center: Vector2,
        directions: List<Vector2>,
    ) {
        for (i in 0 until directions.size - 1) {
            val from = directions[i]
            val to = directions[i + 1]
            addBand(center + from * inner, center + from * outer, center + to * outer, center + to * inner)
        }
    }
}

/**
 * Unit vectors stepping around an arc from unit direction [from] to [to] — the shorter way round,
 * or (for a half circle, where both ways are equally short) the way passing [through] — at
 * [ROUND_SEGMENTS_PER_HALF_CIRCLE] steps per half circle, both ends included.
 */
internal fun arcDirections(
    from: Vector2,
    to: Vector2,
    through: Vector2? = null,
): List<Vector2> {
    val start = atan2(from.y, from.x)
    var sweep = atan2(to.y, to.x) - start
    if (through != null) {
        val ccw = if (sweep > 0f) sweep else sweep + 2f * PI.toFloat()
        val mid = start + ccw / 2f
        sweep = if (Vector2(cos(mid), sin(mid)) dot through >= 0f) ccw else ccw - 2f * PI.toFloat()
    } else {
        while (sweep > PI.toFloat()) sweep -= 2f * PI.toFloat()
        while (sweep < -PI.toFloat()) sweep += 2f * PI.toFloat()
    }
    val steps = maxOf(1, ceil(abs(sweep) / PI.toFloat() * ROUND_SEGMENTS_PER_HALF_CIRCLE).toInt())
    return (0..steps).map { step ->
        val angle = start + sweep * step / steps
        Vector2(cos(angle), sin(angle))
    }
}
