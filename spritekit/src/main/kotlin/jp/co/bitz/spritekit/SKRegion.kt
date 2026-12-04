package jp.co.bitz.spritekit

import android.graphics.Path
import kotlin.math.abs

/**
 * An area of a node's coordinate space — mirrors Apple's `SKRegion`. A region is immutable: the
 * combining methods return new regions. [SKFieldNode.region] limits a field to one.
 *
 * Which points a region contains matches Apple's (recorded on iOS/tvOS simulators):
 *
 * - a circle ([SKRegion] of a radius) contains the points at most its radius from the origin, its
 *   edge included; a radius of `0` or less contains every point;
 * - a rectangle ([SKRegion] of a size) is centered on the origin and doesn't contain its edges; a
 *   width or height of `0` or less contains nothing;
 * - a path's region is the inside of its outline by the even-odd rule, its edges included, every
 *   subpath taken as closed.
 *
 * Apple's `path` property isn't provided: reading it crashes on the simulators, so what it returns
 * couldn't be recorded. Neither is `NSSecureCoding`. See `docs/API_COMPATIBILITY.md`.
 *
 * @since 0.5.0
 */
public class SKRegion internal constructor(
    internal val shape: SKRegionShape,
) {
    /** An empty region, containing no point — Apple's `init()`. */
    public constructor() : this(SKRegionShape.Empty)

    /** A circle of [radius] points around the origin; `0` or less makes it contain every point. */
    public constructor(radius: Float) : this(
        if (radius <= 0f) SKRegionShape.Infinite else SKRegionShape.Circle(radius),
    )

    /** A rectangle of [size] centered on the origin, without its edges. */
    public constructor(size: Vector2) : this(SKRegionShape.Rectangle(size.width / 2f, size.height / 2f))

    /**
     * The inside of [path] by the even-odd rule, its edges included. Curves are followed to within
     * a quarter of a point.
     */
    public constructor(path: Path) : this(SKRegionShape.Polygons(flattenPath(path).map { it.points }))

    /** Whether this region contains [point], in the coordinates the region is in. */
    public fun contains(point: Vector2): Boolean = shape.contains(point)

    /** A region containing exactly the points this one doesn't — Apple's `inverse()`. */
    public fun inverse(): SKRegion = SKRegion(SKRegionShape.Inverse(shape))

    /** A region containing the points either this one or [region] contains — Apple's `byUnion(with:)`. */
    public fun byUnion(region: SKRegion): SKRegion = SKRegion(SKRegionShape.Union(shape, region.shape))

    /**
     * A region containing this one's points that [region] doesn't contain — Apple's
     * `byDifference(from:)`, which, despite its label, takes [region] away from this one.
     */
    public fun byDifference(region: SKRegion): SKRegion = SKRegion(SKRegionShape.Difference(shape, region.shape))

    /** A region containing the points both this one and [region] contain — Apple's `byIntersection(with:)`. */
    public fun byIntersection(region: SKRegion): SKRegion = SKRegion(SKRegionShape.Intersection(shape, region.shape))

    public companion object {
        /** A region containing every point — Apple's `infinite()`. */
        public fun infinite(): SKRegion = SKRegion(SKRegionShape.Infinite)
    }
}

/** What an [SKRegion] is made of. */
internal sealed class SKRegionShape {
    abstract fun contains(point: Vector2): Boolean

    object Empty : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = false
    }

    object Infinite : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = true
    }

    class Circle(
        val radius: Float,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = point.lengthSquared() <= radius * radius
    }

    class Rectangle(
        val halfWidth: Float,
        val halfHeight: Float,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = abs(point.x) < halfWidth && abs(point.y) < halfHeight
    }

    /** Closed outlines, each a list of corners; filled by the even-odd rule, edges included. */
    class Polygons(
        val outlines: List<List<Vector2>>,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean {
            var inside = false
            for (outline in outlines) {
                for (i in outline.indices) {
                    val a = outline[i]
                    val b = outline[(i + 1) % outline.size]
                    if (onSegment(point, a, b)) return true
                    if ((a.y > point.y) != (b.y > point.y) &&
                        point.x < a.x + (point.y - a.y) / (b.y - a.y) * (b.x - a.x)
                    ) {
                        inside = !inside
                    }
                }
            }
            return inside
        }
    }

    class Inverse(
        val shape: SKRegionShape,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = !shape.contains(point)
    }

    class Union(
        val first: SKRegionShape,
        val second: SKRegionShape,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = first.contains(point) || second.contains(point)
    }

    class Difference(
        val first: SKRegionShape,
        val second: SKRegionShape,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = first.contains(point) && !second.contains(point)
    }

    class Intersection(
        val first: SKRegionShape,
        val second: SKRegionShape,
    ) : SKRegionShape() {
        override fun contains(point: Vector2): Boolean = first.contains(point) && second.contains(point)
    }
}

/** How close, in points, a point must be to an outline's edge to count as on it. */
private const val EDGE_TOLERANCE = 1e-3f

/** Whether [point] lies on the segment from [a] to [b], within [EDGE_TOLERANCE]. */
private fun onSegment(
    point: Vector2,
    a: Vector2,
    b: Vector2,
): Boolean {
    val edge = b - a
    val lengthSquared = edge.lengthSquared()
    val along = if (lengthSquared == 0f) 0f else ((point - a) dot edge) / lengthSquared
    val nearest = a + edge * along.coerceIn(0f, 1f)
    return (point - nearest).lengthSquared() <= EDGE_TOLERANCE * EDGE_TOLERANCE
}
