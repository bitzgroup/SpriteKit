package jp.co.bitz.spritekit

// The 3D side of node transforms, which only an [SKTransformNode] brings in. As on Apple (verified
// on iOS/tvOS simulators), points in a transform node's subtree are carried in 3D, starting at
// `z = 0`: a transform node maps them through its [SKNode.depthMatrix], then its scale, rotation and
// position act on `x` and `y`; every other node moves `x` and `y` as usual and keeps `z`, and the
// topmost node's space drops it. Converting a point into such a subtree applies the inverse of that
// whole chain to `(x, y, 0)`. Trees without a transform node never come here, so their 2D
// arithmetic stays exactly as it is in `SKNode.kt`.

/** [point] at `z = 0` through [matrix] (3×3, rows first), with `z` dropped. */
internal fun projected(
    matrix: FloatArray,
    point: Vector2,
): Vector2 = Vector2(matrix[0] * point.x + matrix[1] * point.y, matrix[3] * point.x + matrix[4] * point.y)

/** This node's local-to-parent map in 3D: its [SKNode.depthMatrix], then scale, rotation, position. */
internal fun SKNode.localAffine(): SKAffine3 {
    val planar = transformStep().toAffine()
    val depth = depthMatrix ?: return planar
    return SKAffine3(depth, FloatArray(3)).then(planar)
}

/** Whether this node or an ancestor below the topmost one has a [SKNode.depthMatrix]. */
internal fun SKNode.hasDepthBelowRoot(): Boolean =
    generateSequence(this) { it.parent }.takeWhile { it.parent != null }.any { it.depthMatrix != null }

/**
 * [point] from this node's space into [node]'s, carried in 3D the whole way, or `null` when
 * neither chain has a transform node below its topmost ancestor. As on Apple (verified on iOS/tvOS
 * simulators), a point leaving one transform node's subtree for another's keeps its `z`.
 */
internal fun SKNode.depthConverted(
    point: Vector2,
    node: SKNode,
): Vector2? {
    if (!hasDepthBelowRoot() && !node.hasDepthBelowRoot()) return null
    return affineToRoot().then(node.affineToRoot().inverse()).apply(point)
}

/** Whether this node or any ancestor, the topmost one included, has a [SKNode.depthMatrix]. */
internal fun SKNode.hasDepthInChain(): Boolean = generateSequence(this) { it.parent }.any { it.depthMatrix != null }

/**
 * The map from this node's space to the space above its topmost ancestor, that ancestor's own
 * transform included, in 3D.
 */
internal fun SKNode.affineAboveRoot(): SKAffine3 =
    generateSequence(this) { it.parent }.fold(SKAffine3.Identity) { map, node -> map.then(node.localAffine()) }

/** The map from this node's space to its topmost ancestor's, in 3D. */
internal fun SKNode.affineToRoot(): SKAffine3 =
    generateSequence(this) { it.parent }
        .takeWhile { it.parent != null }
        .fold(SKAffine3.Identity) { map, node -> map.then(node.localAffine()) }

/**
 * An [SKTransformNode]'s accumulated frame: the bounding box, in its parent's space, of every
 * descendant's content as projected through the 3D chain. Like [SKNode.calculateAccumulatedFrame],
 * content without area is left out, and with none it's a zero-size rect at the node's position.
 */
internal fun SKNode.projectedAccumulatedFrame(): Rect {
    val points = mutableListOf<Vector2>()

    fun visit(
        node: SKNode,
        toParent: SKAffine3,
    ) {
        for (child in node.children) {
            val map = child.localAffine().then(toParent)
            val bounds = child.contentBounds
            if (bounds.hasArea) corners(bounds).mapTo(points, map::apply)
            visit(child, map)
        }
    }

    visit(this, localAffine())
    return if (points.isEmpty()) Rect(position.x, position.y, position.x, position.y) else boundingRectOf(points)
}
