package jp.co.bitz.spritekit

import android.graphics.Path

/**
 * A shape's flattened contours plus their fill/stroke triangle lists, all concatenated into one
 * [allLocalVertices] (with [vertexAlphas], one alpha multiplier per vertex: `1` except across an
 * antialiased outline's fading fringe) and [fillRanges]/[strokeRanges] marking each contour's slice of it — so a
 * caller needing "every vertex this shape ever draws" (see [SKRenderCommandList.kt]'s
 * `worldVertices`, which converts them all into world space in one batch) doesn't need to flatten
 * a list-of-lists itself, and slicing out one contour's fill or stroke triangles back out
 * ([List.subList]) is a view, not a copy.
 *
 * Everything here is local-space and path-derived — it's *not* the per-vertex world-space
 * transform, which still has to run every frame since the node (or an ancestor) can move
 * independently of its own geometry; see [SKRenderCommandList.kt]'s `worldVertices`.
 */
@Suppress("LongParameterList")
internal class SKShapeTriangulationCache(
    val path: Path,
    val strokeStyle: SKStrokeStyle,
    val contours: List<SKFlattenedContour>,
    val allLocalVertices: List<Vector2>,
    val fillRanges: List<IntRange>,
    val strokeRanges: List<IntRange>,
    val vertexAlphas: List<Float>,
) {
    /**
     * The local-space bounding box of every fill vertex across all contours — the area
     * [SKShapeNode.fillTexture] is stretched across (see [fillTextureVertices]) — or `null` if the
     * shape has no fill geometry at all. Computed once per triangulation, not per frame.
     */
    val fillBounds: Rect? by lazy { fillBoundsOf(allLocalVertices, fillRanges) }

    /** The length of every contour together — [SKShapeNode.lineLength] — a stroke shader's `u_path_length`. */
    val pathLength: Float by lazy { contours.sumOf { contourLength(it).toDouble() }.toFloat() }

    /**
     * How far along the path, from its start, each stroke vertex in [allLocalVertices] is (`0` for
     * fill vertices) — a stroke shader's `v_path_distance`. Computed the first time a stroke shader
     * needs it.
     */
    val strokeDistances: FloatArray by lazy { strokeDistancesOf(contours, allLocalVertices, strokeRanges) }
}

/**
 * Every [SKShapeNode] property that shapes its stroke geometry — the part of the cache key besides
 * the [Path] instance itself — plus [antialiasPixelSize]: one screen pixel in the shape's local
 * units when [SKShapeNode.isAntialiased] (see [triangulateAntialiasedStroke]), `0` for a hard-edged
 * outline, and [glowWidth], [SKShapeNode.glowWidth] for an antialiased outline (a hard-edged one
 * draws no glow, as on Apple), else `0`. Changing any of them re-triangulates.
 */
internal data class SKStrokeStyle(
    val lineWidth: Float,
    val lineCap: LineCap,
    val lineJoin: LineJoin,
    val miterLimit: Float,
    val antialiasPixelSize: Float,
    val glowWidth: Float = 0f,
)

/** The bounding box of [vertices]' [fillRanges] slices, or `null` if every range is empty. */
internal fun fillBoundsOf(
    vertices: List<Vector2>,
    fillRanges: List<IntRange>,
): Rect? {
    val fillVertices = fillRanges.flatMap { range -> range.map { vertices[it] } }
    return if (fillVertices.isEmpty()) null else boundingRectOf(fillVertices)
}

/**
 * [node]'s triangulated geometry for [path], reusing [SKShapeNode.triangulationCache] when it was
 * computed from this exact [path] instance (mutating a `Path` in place and reusing it is not
 * supported — assign a new `Path` instead) and the same stroke style ([SKShapeNode.lineWidth],
 * [SKShapeNode.lineCap], [SKShapeNode.lineJoin], [SKShapeNode.miterLimit], and — when
 * [SKShapeNode.isAntialiased] — [SKShapeNode.glowWidth] and [pixelSize], one screen pixel in local
 * units; a caller that only needs the contours passes `null` to keep whatever the cache was built
 * with), and recomputing
 * (flatten, then ear-clip fill / ribbon stroke) otherwise.
 *
 * [SKRenderCommandList.kt]'s `addShapeCommands` calls this for every shape on every frame, so the
 * cache matters: [triangulateFill]'s ear-clipping is worst-case cubic in the contour's point
 * count, and a circle flattened at [flattenPath]'s default step produces on the order of a hundred
 * points for a typical on-screen radius — cheap once, ruinous at 60fps across a few dozen static
 * shapes. [SKLabelNode] caches its own (comparably expensive) glyph rendering the same way.
 */
internal fun triangulatedShape(
    node: SKShapeNode,
    path: Path,
    pixelSize: Float? = null,
): SKShapeTriangulationCache {
    val cached = node.triangulationCache
    val antialiasPixelSize =
        when {
            !node.isAntialiased -> 0f
            pixelSize != null -> pixelSize
            else -> cached?.strokeStyle?.antialiasPixelSize ?: 0f
        }
    val glowWidth = if (node.isAntialiased) maxOf(node.glowWidth, 0f) else 0f
    val strokeStyle =
        SKStrokeStyle(node.lineWidth, node.lineCap, node.lineJoin, node.miterLimit, antialiasPixelSize, glowWidth)
    if (cached != null && cached.path === path && cached.strokeStyle == strokeStyle) return cached

    val contours = flattenPath(path)
    val allLocalVertices = mutableListOf<Vector2>()
    val vertexAlphas = mutableListOf<Float>()
    val fillRanges =
        contours.map {
            val triangles = triangulateFill(it.points)
            repeat(triangles.size) { vertexAlphas += 1f }
            appendRange(allLocalVertices, triangles)
        }
    val strokeRanges =
        contours.map {
            val mesh = strokeMesh(it, strokeStyle)
            vertexAlphas += mesh.alphas
            appendRange(allLocalVertices, mesh.vertices)
        }
    val fresh =
        SKShapeTriangulationCache(
            path = path,
            strokeStyle = strokeStyle,
            contours = contours,
            allLocalVertices = allLocalVertices,
            fillRanges = fillRanges,
            strokeRanges = strokeRanges,
            vertexAlphas = vertexAlphas,
        )
    node.triangulationCache = fresh
    return fresh
}

/** [contour]'s outline in [style]: antialiased when [SKStrokeStyle.antialiasPixelSize] is set. */
private fun strokeMesh(
    contour: SKFlattenedContour,
    style: SKStrokeStyle,
): SKStrokeMesh =
    if (style.antialiasPixelSize > 0f) {
        triangulateAntialiasedStroke(
            contour.points,
            style.lineWidth,
            contour.closed,
            style.lineCap,
            style.lineJoin,
            style.miterLimit,
            style.antialiasPixelSize,
            style.glowWidth,
        )
    } else {
        val triangles =
            triangulateStroke(
                contour.points,
                style.lineWidth,
                contour.closed,
                style.lineCap,
                style.lineJoin,
                style.miterLimit,
            )
        SKStrokeMesh(triangles, List(triangles.size) { 1f })
    }

/** Appends [vertices] to [target], returning the index range ([target] indices) it now occupies. */
private fun appendRange(
    target: MutableList<Vector2>,
    vertices: List<Vector2>,
): IntRange {
    val start = target.size
    target += vertices
    return start until target.size
}

/**
 * [strokeDistances][SKShapeTriangulationCache.strokeDistances]: each stroke triangle is measured
 * along the segment of its contour nearest its middle — so a triangle belongs to one segment, and a
 * closed contour's start runs from `0` on its first segment's side and up to its length on its last
 * one's — after the lengths of the contours before it.
 */
internal fun strokeDistancesOf(
    contours: List<SKFlattenedContour>,
    vertices: List<Vector2>,
    strokeRanges: List<IntRange>,
): FloatArray {
    val distances = FloatArray(vertices.size)
    var offset = 0f
    for ((index, contour) in contours.withIndex()) {
        val segments = segmentsOf(contour)
        if (segments.isNotEmpty()) measureTriangles(vertices, strokeRanges[index], segments, offset, distances)
        offset += contourLength(contour)
    }
    return distances
}

/** [contour]'s segments, in order, its closing one included when it's closed. */
private fun segmentsOf(contour: SKFlattenedContour): List<Pair<Vector2, Vector2>> {
    val points = dedupeConsecutivePoints(dedupeClosingPoint(contour.points))
    if (points.size < 2) return emptyList()
    val count = if (contour.closed && points.size > 2) points.size else points.size - 1
    return (0 until count).map { points[it] to points[(it + 1) % points.size] }
}

/**
 * Sets [distances] for the triangles of [vertices] in [range], each along its segment of
 * [segments] nearest its middle, plus [offset].
 */
private fun measureTriangles(
    vertices: List<Vector2>,
    range: IntRange,
    segments: List<Pair<Vector2, Vector2>>,
    offset: Float,
    distances: FloatArray,
) {
    val starts = segments.runningFold(0f) { length, (a, b) -> length + (b - a).length() }
    for (first in range step 3) {
        val triangle = first until minOf(first + 3, range.last + 1)
        val middle = triangle.fold(Vector2.Zero) { sum, vertex -> sum + vertices[vertex] } * (1f / triangle.count())
        val segment = segments.indices.minBy { gapSquared(middle, segments[it]) }
        val (a, b) = segments[segment]
        for (vertex in triangle) {
            distances[vertex] = offset + starts[segment] + fractionAlong(vertices[vertex], a, b) * (b - a).length()
        }
    }
}

/** Where along `a → b` the point of it nearest [point] is, as `0..1`. */
private fun fractionAlong(
    point: Vector2,
    a: Vector2,
    b: Vector2,
): Float {
    val direction = b - a
    val lengthSquared = direction dot direction
    return if (lengthSquared == 0f) 0f else (((point - a) dot direction) / lengthSquared).coerceIn(0f, 1f)
}

/** The squared distance from [point] to [segment]. */
private fun gapSquared(
    point: Vector2,
    segment: Pair<Vector2, Vector2>,
): Float {
    val (a, b) = segment
    val nearest = a + (b - a) * fractionAlong(point, a, b)
    return (point - nearest).lengthSquared()
}
