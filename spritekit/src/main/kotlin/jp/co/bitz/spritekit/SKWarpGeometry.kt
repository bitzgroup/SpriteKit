package jp.co.bitz.spritekit

import kotlin.math.hypot

/**
 * How a warpable node's image is distorted when drawn — mirrors Apple's `SKWarpGeometry`, whose
 * only kind is [SKWarpGeometryGrid].
 *
 * @since 0.6.0
 */
public abstract class SKWarpGeometry internal constructor()

/**
 * A grid of [numberOfColumns] × [numberOfRows] cells that moves each vertex of a node's image from
 * its source position to its destination position — mirrors Apple's `SKWarpGeometryGrid`.
 *
 * Positions are in the unit square of the node's frame: `(0, 0)` its bottom-left corner, `(1, 1)`
 * its top-right, whatever its anchor point. Vertices run row by row from the bottom-left, so
 * there are `(numberOfColumns + 1) × (numberOfRows + 1)` of them; by default both positions of each
 * are evenly spaced over the unit square, which draws the node unchanged. A source position picks
 * the point of the image that the vertex shows; a destination position is where it's drawn.
 *
 * As on Apple (recorded on iOS/tvOS simulators), each cell is drawn as a mesh of
 * `2^k` × `2^k` smaller cells, interpolated bilinearly from the cell's corners, each split into two
 * triangles from its bottom-left corner to its top-right. `k` is the fewest halvings, at most the
 * node's [SKWarpable.subdivisionLevels], that bring the cell's bend under 1.5 points in the scene,
 * so a cell whose destination is a parallelogram is drawn as just two triangles.
 *
 * @since 0.6.0
 */
public class SKWarpGeometryGrid(
    columns: Int,
    rows: Int,
    sourcePositions: List<Vector2>? = null,
    destinationPositions: List<Vector2>? = null,
) : SKWarpGeometry() {
    /** A grid of one cell that draws the node unchanged — Apple's `grid()`. */
    public constructor() : this(1, 1)

    /** How many cells across. */
    public val numberOfColumns: Int = columns

    /** How many cells up. */
    public val numberOfRows: Int = rows

    /** How many vertices: `(numberOfColumns + 1) × (numberOfRows + 1)`. */
    public val vertexCount: Int

    private val sources: List<Vector2>
    private val destinations: List<Vector2>

    init {
        require(columns >= 1 && rows >= 1) { "A warp grid needs at least one column and one row" }
        vertexCount = (columns + 1) * (rows + 1)
        val even =
            List(
                vertexCount,
            ) { Vector2((it % (columns + 1)).toFloat() / columns, (it / (columns + 1)).toFloat() / rows) }
        sources = sourcePositions?.toList() ?: even
        destinations = destinationPositions?.toList() ?: even
        require(sources.size == vertexCount && destinations.size == vertexCount) {
            "A $columns×$rows warp grid needs $vertexCount source and destination positions"
        }
    }

    /** The source position of the vertex at [index]. */
    public fun sourcePosition(index: Int): Vector2 = sources[index]

    /** The destination position of the vertex at [index]. */
    public fun destPosition(index: Int): Vector2 = destinations[index]

    /** This grid with [positions] as its source positions. */
    public fun replacingBySourcePositions(positions: List<Vector2>): SKWarpGeometryGrid =
        SKWarpGeometryGrid(numberOfColumns, numberOfRows, positions, destinations)

    /** This grid with [positions] as its destination positions. */
    public fun replacingByDestinationPositions(positions: List<Vector2>): SKWarpGeometryGrid =
        SKWarpGeometryGrid(numberOfColumns, numberOfRows, sources, positions)

    /** Whether this grid has as many columns and rows as [other]. */
    internal fun isShapedLike(other: SKWarpGeometryGrid): Boolean =
        numberOfColumns == other.numberOfColumns && numberOfRows == other.numberOfRows

    /** The grid [fraction] of the way from this one to [other], shaped like it. */
    internal fun interpolated(
        other: SKWarpGeometryGrid,
        fraction: Float,
    ): SKWarpGeometryGrid =
        SKWarpGeometryGrid(
            numberOfColumns,
            numberOfRows,
            sources.zip(other.sources) { from, to -> from + (to - from) * fraction },
            destinations.zip(other.destinations) { from, to -> from + (to - from) * fraction },
        )

    /** The smallest rectangle, in the unit square's coordinates, holding every destination position. */
    internal fun destinationBounds(): Rect =
        Rect(
            destinations.minOf { it.x },
            destinations.minOf { it.y },
            destinations.maxOf { it.x },
            destinations.maxOf { it.y },
        )

    /**
     * The triangles drawing this grid over the quad [corners] (`[bottomLeft, bottomRight,
     * topRight, topLeft]`, in the space the vertices are wanted in) whose texture coordinates are
     * [uv]; [sceneCorners] are the same corners in the scene, where a cell's bend is measured.
     */
    internal fun vertices(
        corners: List<Vector2>,
        sceneCorners: List<Vector2>,
        uv: Rect,
        subdivisionLevels: Int,
    ): List<SKRenderVertex> {
        val origin = corners[0]
        val across = corners[1] - corners[0]
        val up = corners[3] - corners[0]
        val sceneAcross = sceneCorners[1] - sceneCorners[0]
        val sceneUp = sceneCorners[3] - sceneCorners[0]
        val vertices = mutableListOf<SKRenderVertex>()
        for (row in 0 until numberOfRows) {
            for (column in 0 until numberOfColumns) {
                val cell = Cell(this, column, row)
                val twist = cell.twist()
                val bend = sceneAcross * twist.x + sceneUp * twist.y
                val cuts = cuts(hypot(bend.x, bend.y), subdivisionLevels)
                cell.addTriangles(1 shl cuts, vertices) { destination, source ->
                    SKRenderVertex(
                        origin + across * destination.x + up * destination.y,
                        uv.left + (uv.right - uv.left) * source.x,
                        uv.bottom + (uv.top - uv.bottom) * source.y,
                    )
                }
            }
        }
        return vertices
    }

    /** One cell's corners, as indices into the vertices: bottom-left, bottom-right, top-left, top-right. */
    private class Cell(
        val grid: SKWarpGeometryGrid,
        column: Int,
        row: Int,
    ) {
        private val bottomLeft = row * (grid.numberOfColumns + 1) + column
        private val corners =
            intArrayOf(
                bottomLeft,
                bottomLeft + 1,
                bottomLeft + grid.numberOfColumns + 1,
                bottomLeft + grid.numberOfColumns + 2,
            )

        /** How far the destination corners are from a parallelogram, in the unit square. */
        fun twist(): Vector2 {
            val d = grid.destinations
            return d[corners[0]] - d[corners[1]] - d[corners[2]] + d[corners[3]]
        }

        private fun lerp(
            positions: List<Vector2>,
            s: Float,
            t: Float,
        ): Vector2 {
            val bottom = positions[corners[0]] + (positions[corners[1]] - positions[corners[0]]) * s
            val top = positions[corners[2]] + (positions[corners[3]] - positions[corners[2]]) * s
            return bottom + (top - bottom) * t
        }

        /** Adds the triangles of this cell cut into [n] × [n] smaller cells, made by [vertex]. */
        fun addTriangles(
            n: Int,
            out: MutableList<SKRenderVertex>,
            vertex: (destination: Vector2, source: Vector2) -> SKRenderVertex,
        ) {
            fun at(
                k: Int,
                j: Int,
            ): SKRenderVertex {
                val s = k.toFloat() / n
                val t = j.toFloat() / n
                return vertex(lerp(grid.destinations, s, t), lerp(grid.sources, s, t))
            }
            for (j in 0 until n) {
                for (k in 0 until n) {
                    val bottomLeft = at(k, j)
                    val topRight = at(k + 1, j + 1)
                    // Split from the bottom-left corner to the top-right one.
                    out += listOf(bottomLeft, at(k + 1, j), topRight, bottomLeft, topRight, at(k, j + 1))
                }
            }
        }
    }

    private companion object {
        /** The bend, in scene points, under which a cell isn't cut any further. */
        const val FLATNESS = 1.5f

        /** Halving a cell quarters its bend. */
        const val BEND_PER_CUT = 4f

        fun cuts(
            bend: Float,
            subdivisionLevels: Int,
        ): Int {
            var remaining = bend
            var cuts = 0
            while (cuts < subdivisionLevels && remaining > FLATNESS) {
                cuts++
                remaining /= BEND_PER_CUT
            }
            return cuts
        }
    }
}

/**
 * A node whose image an [SKWarpGeometry] can distort — mirrors Apple's `SKWarpable`, which
 * [SKSpriteNode] and [SKEffectNode] adopt.
 *
 * @since 0.6.0
 */
public interface SKWarpable {
    /** How this node's image is distorted, or `null` (the default) for not at all. */
    public var warpGeometry: SKWarpGeometry?

    /**
     * The most times each cell of [warpGeometry] is halved to draw it smoothly: `2` by default, as on
     * Apple. See [SKWarpGeometryGrid].
     */
    public var subdivisionLevels: Int
}

/** The default [SKWarpable.subdivisionLevels], as on Apple (recorded on iOS/tvOS simulators). */
internal const val DEFAULT_SUBDIVISION_LEVELS = 2
