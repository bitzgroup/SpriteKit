package jp.co.bitz.spritekit

import kotlin.math.abs

/**
 * How a node takes part in focus — Apple's `SKNodeFocusBehavior`. As recorded on iOS/tvOS
 * simulators, a node takes part (with [Occluding] or [Focusable]) only while its
 * [SKNode.isUserInteractionEnabled] is set and neither it nor an ancestor is hidden or has an
 * [SKNode.alpha] of `0`.
 *
 * @since 0.5.0
 */
public enum class SKNodeFocusBehavior {
    /** Not focusable, and no effect on other nodes' focus. The default. */
    None,

    /** Not focusable, but focusable nodes it visually obscures can't be focused either. */
    Occluding,

    /** Focusable, and focusable nodes it visually obscures can't be focused. */
    Focusable,
}

/**
 * The direction a focus update moves in — the four directions of Apple's `UIFocusHeading`, or
 * [None] for an update that isn't a move (the first focus, a reset, or [SKNode.setNeedsFocusUpdate]).
 *
 * @since 0.5.0
 */
public enum class SKFocusHeading {
    None,
    Up,
    Down,
    Left,
    Right,
}

/**
 * One focus update, as [SKNode.shouldUpdateFocus] and [SKNode.didUpdateFocus] see it — Apple's
 * `UIFocusUpdateContext`, with nodes for its focus items.
 *
 * @since 0.5.0
 */
public data class SKFocusUpdateContext(
    /** The node that had focus, or `null` if none did. */
    public val previouslyFocusedNode: SKNode?,
    /** The node that gets focus, or `null` if none will. */
    public val nextFocusedNode: SKNode?,
    /** The direction focus moves in. */
    public val focusHeading: SKFocusHeading,
)

/**
 * Asks for focus to be updated from this node's [SKNode.preferredFocusEnvironments] — Apple's
 * `setNeedsFocusUpdate()`. As on Apple, the request is honored only while nothing in the scene has
 * focus or the focused node is this node or one of its descendants; it's applied on the next
 * frame, or at once by [updateFocusIfNeeded].
 *
 * @since 0.5.0
 */
public fun SKNode.setNeedsFocusUpdate() {
    val scene = scene ?: return
    val focused = scene.focusedNode
    if (focused == null || focused.isDescendantOrSelf(this)) scene.focusUpdateRequest = this
}

/**
 * Applies a focus update [setNeedsFocusUpdate] asked for, if there is one — Apple's
 * `updateFocusIfNeeded()`.
 *
 * @since 0.5.0
 */
public fun SKNode.updateFocusIfNeeded() {
    scene?.updateFocus()
}

private fun SKNode.isDescendantOrSelf(ancestor: SKNode): Boolean =
    generateSequence(this) {
        it.parent
    }.any { it === ancestor }

/** A node taking part in focus: its frame in scene space and its place in draw order. */
private class SKFocusCandidate(
    val node: SKNode,
    val frame: Rect,
    val zPosition: Float,
    val order: Int,
)

/** Every node of [scene] taking part in focus, frontmost first (draw order, as `nodes(point)` sorts). */
private fun focusParticipants(scene: SKScene): List<SKFocusCandidate> {
    val found = mutableListOf<SKFocusCandidate>()
    var order = 0

    fun visit(
        node: SKNode,
        inheritedZPosition: Float,
    ) {
        for (child in node.children) {
            order++
            if (child.isHidden || child.alpha <= 0f) continue
            val zPosition = inheritedZPosition + child.zPosition
            if (child.focusBehavior != SKNodeFocusBehavior.None && child.isUserInteractionEnabled) {
                val frame = child.frameInScene(scene)
                if (frame.hasArea) found += SKFocusCandidate(child, frame, zPosition, order)
            }
            visit(child, zPosition)
        }
    }

    visit(scene, 0f)
    return found.sortedWith(compareByDescending<SKFocusCandidate> { it.zPosition }.thenByDescending { it.order })
}

private fun SKNode.frameInScene(scene: SKScene): Rect {
    val parent = parent ?: return frame
    val frame = frame
    val corners =
        listOf(
            Vector2(frame.left, frame.top),
            Vector2(frame.right, frame.top),
            Vector2(frame.left, frame.bottom),
            Vector2(frame.right, frame.bottom),
        ).map { parent.convertTo(it, scene) }
    return Rect(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
}

private fun Rect.covers(other: Rect): Boolean =
    left <= other.left && right >= other.right && top <= other.top && bottom >= other.bottom

/**
 * The nodes of [scene] that can take focus now: [SKNodeFocusBehavior.Focusable] participants that
 * no participant in front of them covers entirely.
 */
internal fun focusableNodes(scene: SKScene): Map<SKNode, Rect> {
    val participants = focusParticipants(scene)
    val focusable = linkedMapOf<SKNode, Rect>()
    participants.forEachIndexed { index, candidate ->
        if (candidate.node.focusBehavior != SKNodeFocusBehavior.Focusable) return@forEachIndexed
        val obscured = (0 until index).any { participants[it].frame.covers(candidate.frame) }
        if (!obscured) focusable[candidate.node] = candidate.frame
    }
    return focusable
}

/**
 * The node [environment]'s [SKNode.preferredFocusEnvironments] lead to, as Apple's focus engine
 * resolves them: the first preferred node that can take focus; a preferred node that can't is
 * searched in turn, and where a node prefers itself without being focusable, its focusable
 * descendant nearest the top left is taken.
 */
private fun preferredFocus(
    environment: SKNode,
    focusable: Map<SKNode, Rect>,
    visited: MutableSet<SKNode> = mutableSetOf(),
): SKNode? {
    if (!visited.add(environment)) return null
    return environment.preferredFocusEnvironments.firstNotNullOfOrNull { preferred ->
        when {
            preferred in focusable -> preferred
            preferred === environment -> topLeftDescendant(environment, focusable)
            else -> preferredFocus(preferred, focusable, visited)
        }
    }
}

/** [environment]'s focusable descendant nearest the top left of the scene. */
private fun topLeftDescendant(
    environment: SKNode,
    focusable: Map<SKNode, Rect>,
): SKNode? =
    focusable.entries
        .filter { it.key !== environment && it.key.isDescendantOrSelf(environment) }
        .minWithOrNull(compareByDescending<Map.Entry<SKNode, Rect>> { it.value.bottom }.thenBy { it.value.left })
        ?.key

/**
 * The nearest focusable node from [from] in [heading], or `null` if there's none that way: of the
 * nodes whose center lies past [from]'s edge in [heading], the one with the smallest gap along
 * [heading] plus [PERPENDICULAR_WEIGHT] times its center's offset across it.
 */
private fun nextFocus(
    from: Rect,
    heading: SKFocusHeading,
    focusable: Map<SKNode, Rect>,
): SKNode? =
    focusable.entries
        .mapNotNull { (node, frame) -> focusDistance(from, frame, heading)?.let { node to it } }
        .minByOrNull { it.second }
        ?.first

/** How far [to] lies from [from] in [heading] (see [nextFocus]), or `null` if it isn't that way. */
private fun focusDistance(
    from: Rect,
    to: Rect,
    heading: SKFocusHeading,
): Float? {
    val fromX = (from.left + from.right) / 2
    val fromY = (from.top + from.bottom) / 2
    val toX = (to.left + to.right) / 2
    val toY = (to.top + to.bottom) / 2
    val (gap, offset) =
        when (heading) {
            SKFocusHeading.Up -> if (toY > from.bottom) to.top - from.bottom to toX - fromX else null
            SKFocusHeading.Down -> if (toY < from.top) from.top - to.bottom to toX - fromX else null
            SKFocusHeading.Right -> if (toX > from.right) to.left - from.right to toY - fromY else null
            SKFocusHeading.Left -> if (toX < from.left) from.left - to.right to toY - fromY else null
            SKFocusHeading.None -> null
        } ?: return null
    return maxOf(gap, 0f) + PERPENDICULAR_WEIGHT * abs(offset)
}

/** How much more a step across the heading counts than one along it, when picking the next node. */
private const val PERPENDICULAR_WEIGHT = 2f

/**
 * Brings this scene's focus up to date: drops focus from a node that can no longer take it, gives
 * focus to the preferred node when nothing has it, and applies a [setNeedsFocusUpdate] request.
 */
internal fun SKScene.updateFocus() {
    val focusable = focusableNodes(this)
    val request = focusUpdateRequest
    focusUpdateRequest = null
    val focused = focusedNode
    when {
        focused == null || focused !in focusable ->
            changeFocus(
                focused,
                preferredFocus(this, focusable),
                SKFocusHeading.None,
            )
        request != null && focused.isDescendantOrSelf(request) -> {
            val next = preferredFocus(request, focusable)
            if (next != null && next !== focused) changeFocus(focused, next, SKFocusHeading.None, asks = true)
        }
    }
}

/** Moves focus from the focused node to the nearest focusable node in [heading], if there is one. */
internal fun SKScene.moveFocus(heading: SKFocusHeading) {
    updateFocus()
    val focused = focusedNode
    val focusable = focusableNodes(this)
    val from = focused?.let { focusable[it] }
    val next = from?.let { nextFocus(it, heading, focusable - focused) }
    if (next != null) changeFocus(focused, next, heading, asks = true)
}

/**
 * Hands focus from [previous] to [next]: when [asks], only if every environment containing either
 * agrees ([SKNode.shouldUpdateFocus]); then tells each of them ([SKNode.didUpdateFocus]).
 */
private fun SKScene.changeFocus(
    previous: SKNode?,
    next: SKNode?,
    heading: SKFocusHeading,
    asks: Boolean = false,
) {
    if (previous === next) return
    val context = SKFocusUpdateContext(previous, next, heading)
    val environments =
        (listOfNotNull(previous, next).flatMap { node -> generateSequence(node) { it.parent }.toList() })
            .distinct()
            .filter { it.scene === this }
    if (asks && environments.any { !it.shouldUpdateFocus(context) }) return
    focusedNode = next
    environments.forEach { it.didUpdateFocus(context) }
}

/** The heading an arrow press moves focus in, or `null` for other presses. */
internal fun SKPressType.focusHeading(): SKFocusHeading? =
    when (this) {
        SKPressType.UpArrow -> SKFocusHeading.Up
        SKPressType.DownArrow -> SKFocusHeading.Down
        SKPressType.LeftArrow -> SKFocusHeading.Left
        SKPressType.RightArrow -> SKFocusHeading.Right
        else -> null
    }
