package jp.co.bitz.spritekit

import kotlin.time.Duration

// How SKAction.warp and SKAction.animate(warps, times) move an SKWarpable node's grid.

/** The grid [warpable] has, if it's shaped like [like]. */
private fun SKWarpable.gridShapedLike(like: SKWarpGeometryGrid): SKWarpGeometryGrid? =
    (warpGeometry as? SKWarpGeometryGrid)?.takeIf { it.isShapedLike(like) }

internal fun applyWarp(
    state: SKActionState,
    kind: SKActionKind.Warp,
    node: SKNode,
    progress: Float,
) {
    val warpable = node as? SKWarpable ?: return
    val from = state.captureOnce { warpable.gridShapedLike(kind.target) }
    warpable.warpGeometry =
        if (from == null || progress >= 1f) kind.target else from.interpolated(kind.target, progress)
}

internal fun applyAnimateWarps(
    state: SKActionState,
    kind: SKActionKind.AnimateWarps,
    node: SKNode,
    progress: Float,
) {
    val warpable = node as? SKWarpable ?: return
    val original = state.captureOnce { warpable.warpGeometry }
    if (progress >= 1f) {
        warpable.warpGeometry = if (kind.restore) original else kind.warps.last()
        return
    }
    val start = (original as? SKWarpGeometryGrid)?.takeIf { it.isShapedLike(kind.warps[0]) } ?: kind.warps[0]
    warpable.warpGeometry = warpKeyframe(start, kind.warps, kind.times, kind.times.last() * progress.toDouble())
}

/**
 * Where a warp animation from [start] through [warps], reaching each at its time in [times], is at
 * [time]: in a straight line from the previous warp (or [start]) to the next.
 */
internal fun warpKeyframe(
    start: SKWarpGeometryGrid,
    warps: List<SKWarpGeometryGrid>,
    times: List<Duration>,
    time: Duration,
): SKWarpGeometryGrid {
    var from = start
    var fromTime = Duration.ZERO
    for ((warp, warpTime) in warps.zip(times)) {
        if (time < warpTime) {
            return if (warpTime > fromTime) {
                from.interpolated(
                    warp,
                    ((time - fromTime) / (warpTime - fromTime)).toFloat(),
                )
            } else {
                from
            }
        }
        from = warp
        fromTime = warpTime
    }
    return from
}
