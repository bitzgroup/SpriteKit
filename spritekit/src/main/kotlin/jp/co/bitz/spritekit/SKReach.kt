package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Limits on the rotation inverse kinematics may give a node — Apple's `SKReachConstraints`. A
 * joint's [SKNode.zRotation] is kept within [lowerAngleLimit]..[upperAngleLimit] (radians) while
 * [SKAction.reach] solves its pose.
 */
public class SKReachConstraints(
    public var lowerAngleLimit: Float,
    public var upperAngleLimit: Float,
)

/** A turn smaller than this (0.25°) is skipped, as Apple's solver skips it. */
private const val REACH_MIN_TURN: Float = (PI / 720).toFloat()

/** Solving stops as soon as the end node is this close to the target, in points, as Apple's does. */
private const val REACH_TOLERANCE: Float = 1f

/** The most passes over the joints a solve makes, if it neither reaches the target nor settles. */
private const val REACH_MAX_PASSES: Int = 100

/** How many steps of the way to the solved pose a velocity's path is measured over. */
private const val REACH_PATH_STEPS: Int = 8

/**
 * A chain of joints for inverse kinematics, root first, and the end node after the last: what
 * [solveReach] moves. As in Apple's solver, bones are the child nodes' positions turned by the
 * joints' rotations, with scale left out.
 */
internal class SKReachChain(
    /** The root joint's place, in its topmost ancestor's space. */
    val base: Vector2,
    /** The rotation the root joint's ancestors add. */
    val baseAngle: Float,
    /** Each joint's child's position: the next joint's, then the end node's. */
    val bones: List<Vector2>,
    val limits: List<SKReachConstraints?>,
) {
    /** Where the end node is with the joints at [rotations]. */
    fun end(rotations: FloatArray): Vector2 = jointPositions(rotations).last()

    /** Each joint's place, then the end node's. */
    fun jointPositions(rotations: FloatArray): List<Vector2> {
        val positions = ArrayList<Vector2>(bones.size + 1)
        var point = base
        var angle = baseAngle
        positions += point
        for (i in bones.indices) {
            angle += rotations[i]
            val bone = bones[i]
            val c = cos(angle)
            val s = sin(angle)
            point = Vector2(point.x + bone.x * c - bone.y * s, point.y + bone.x * s + bone.y * c)
            positions += point
        }
        return positions
    }
}

/**
 * The joint rotations that bring [chain]'s end node to [target], from [start] — Apple's solve,
 * recorded on iOS/tvOS simulators: cyclic coordinate descent, turning each joint in turn from
 * the last to the root to point the end node at the target. A turn under 0.25° is skipped, and
 * solving stops once the end node is within a point of the target or a whole pass turns
 * nothing. Each rotation is kept within `-π..π` and within its joint's limits. A target in line
 * with a joint and the end node turns that joint nothing, even when it's behind.
 */
internal fun solveReach(
    chain: SKReachChain,
    start: FloatArray,
    target: Vector2,
): FloatArray {
    val rotations = start.copyOf()
    var passes = 0
    var pass = ReachPass.Turned
    while (pass == ReachPass.Turned && passes < REACH_MAX_PASSES) {
        passes++
        pass = reachPass(chain, rotations, target)
    }
    return rotations
}

/** How a pass over the joints ended. */
private enum class ReachPass { Turned, Reached, TurnedNothing }

/** Turns each joint once, from the last to the root, stopping if the end node reaches [target]. */
private fun reachPass(
    chain: SKReachChain,
    rotations: FloatArray,
    target: Vector2,
): ReachPass {
    var result = ReachPass.TurnedNothing
    for (joint in rotations.indices.reversed()) {
        if (!turnJoint(chain, rotations, joint, target)) continue
        result = ReachPass.Turned
        val reached = chain.end(rotations)
        if (hypot(reached.x - target.x, reached.y - target.y) < REACH_TOLERANCE) return ReachPass.Reached
    }
    return result
}

/**
 * Turns [joint] in [rotations] to point [chain]'s end node at [target], within its limits.
 * Returns whether it turned.
 */
private fun turnJoint(
    chain: SKReachChain,
    rotations: FloatArray,
    joint: Int,
    target: Vector2,
): Boolean {
    val positions = chain.jointPositions(rotations)
    val pivot = positions[joint]
    val toEnd = positions.last() - pivot
    val toTarget = target - pivot
    val cross = toEnd.x * toTarget.y - toEnd.y * toTarget.x
    val turn = if (cross == 0f) 0f else atan2(cross, toEnd.x * toTarget.x + toEnd.y * toTarget.y)
    if (abs(turn) < REACH_MIN_TURN) return false
    val limits = chain.limits[joint]
    var rotation = normalizedAngle(rotations[joint] + turn)
    if (limits != null) rotation = rotation.coerceIn(limits.lowerAngleLimit, limits.upperAngleLimit)
    val turned = rotation != rotations[joint]
    rotations[joint] = rotation
    return turned
}

/**
 * How far [chain]'s end node travels from [start] to [solved] with its joints turning linearly,
 * measured as Apple measures it for a velocity: the chords between its places at 0, 1/8, …, 7/8
 * of the way (so the last eighth is left out).
 */
internal fun reachPathLength(
    chain: SKReachChain,
    start: FloatArray,
    solved: FloatArray,
): Float {
    fun at(step: Int): Vector2 {
        val t = step.toFloat() / REACH_PATH_STEPS
        return chain.end(FloatArray(start.size) { start[it] + (solved[it] - start[it]) * t })
    }
    var length = 0f
    var previous = at(0)
    for (step in 1 until REACH_PATH_STEPS) {
        val next = at(step)
        length += hypot(next.x - previous.x, next.y - previous.y)
        previous = next
    }
    return length
}

/** [angle] in `-π..π`. */
private fun normalizedAngle(angle: Float): Float {
    val twoPi = (2 * PI).toFloat()
    var result = angle % twoPi
    if (result > PI) result -= twoPi
    if (result < -PI) result += twoPi
    return result
}

/**
 * The joints [end] turns to reach, root first: from its parent up to [root]. Empty if [root]
 * isn't one of its ancestors.
 */
internal fun reachJoints(
    end: SKNode,
    root: SKNode,
): List<SKNode> {
    val joints = ArrayList<SKNode>()
    var node = end.parent
    while (node != null) {
        joints += node
        if (node === root) return joints.reversed()
        node = node.parent
    }
    return emptyList()
}

/** [joints] (root first) and their end node as an [SKReachChain]. */
internal fun reachChain(
    joints: List<SKNode>,
    end: SKNode,
): SKReachChain {
    val root = joints.first()
    var baseAngle = 0f
    var ancestor = root.parent
    while (ancestor?.parent != null) {
        baseAngle += ancestor.zRotation
        ancestor = ancestor.parent
    }
    val base = root.parent?.pointToRootSpace(root.position) ?: root.position
    val bones = joints.drop(1).map { it.position } + end.position
    return SKReachChain(base, baseAngle, bones, joints.map { it.reachConstraints })
}

/** Where [node] is in its topmost ancestor's space — a reach target's place. */
internal fun reachTargetPosition(node: SKNode): Vector2 = node.parent?.pointToRootSpace(node.position) ?: node.position

/**
 * How long Apple's `reach(to:rootNode:velocity:)` takes, worked out when the action is made: the
 * root's chain of first children is solved toward [target], and the end node's path
 * ([reachPathLength]) is divided by [velocity]. A root without children takes no time.
 */
internal fun reachDurationSeconds(
    target: Vector2,
    root: SKNode,
    velocity: Float,
): Double {
    var end: SKNode = root
    while (end.children.isNotEmpty()) end = end.children.first()
    if (end === root || velocity <= 0f) return 0.0
    val joints = reachJoints(end, root)
    val chain = reachChain(joints, end)
    val start = FloatArray(joints.size) { joints[it].zRotation }
    val solved = solveReach(chain, start, target)
    return (reachPathLength(chain, start, solved) / velocity).toDouble()
}
