package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs

/*
 * Joints are solved the way Box2D 2.3 solves them, which Apple's match (recorded on iOS/tvOS
 * simulators): each step, every joint pushes and turns its bodies at its anchors until their
 * relative velocity keeps the constraint, starting from the impulses of the step before; after the
 * bodies move, each joint nudges them back into place. Lengths are in points here, so masses and
 * inertias act on lever arms in points (`SKPhysicsBody.inverseInertiaInPoints`) and the tolerances
 * below are Box2D's in meters of 150 points.
 */

/**
 * How far past a limit, in points, a sliding joint may slide before being moved back: 0.675
 * points, or 0.0045 meters (recorded on iOS/tvOS simulators), where Box2D allows 0.005 meters.
 */
private const val LINEAR_SLOP = 0.675f

/** How far past a limit, in radians, a joint may turn before being turned back: Box2D's 2°. */
private const val ANGULAR_SLOP = (2.0 / 180.0 * PI).toFloat()

/** The most a joint moves its bodies back in one pass, in points: Box2D's 0.2 meters. */
private const val MAX_LINEAR_CORRECTION = 0.2f * POINTS_PER_METER

/** The most a joint turns its bodies back in one pass, in radians: Box2D's 8°. */
private const val MAX_ANGULAR_CORRECTION = (8.0 / 180.0 * PI).toFloat()

/** The most passes [solveJointPositions] makes over every joint after the bodies move, as Box2D's. */
private const val JOINT_POSITION_ITERATIONS = 3

/**
 * Nudges every joint's bodies back into place after they've moved: up to three passes, stopping
 * after the first pass that found every joint within its tolerances, as Box2D does.
 */
internal fun solveJointPositions(joints: List<SKJointSolver>) {
    repeat(JOINT_POSITION_ITERATIONS) {
        var settled = true
        for (joint in joints) settled = joint.solvePosition() && settled
        if (settled) return
    }
}

/** [nodeByBody]'s entries for [joint]'s two bodies, or `null` if either isn't part of a presented scene. */
@Suppress("ReturnCount")
private fun jointNodes(
    joint: SKPhysicsJoint,
    nodeByBody: Map<SKPhysicsBody, SKNode>,
): Pair<SKNode, SKNode>? {
    val nodeA = nodeByBody[joint.bodyA] ?: return null
    val nodeB = nodeByBody[joint.bodyB] ?: return null
    return nodeA to nodeB
}

/**
 * Fixes every joint's anchors on its bodies (and its other state measured from the bodies at that
 * moment: the relative rotation, a sliding joint's axis) the first time both bodies are found in
 * [scene] — when the joint is added to the world, or the first step after.
 */
internal fun bindJoints(
    joints: List<SKPhysicsJoint>,
    nodeByBody: Map<SKPhysicsBody, SKNode>,
    scene: SKScene,
) {
    for (joint in joints.filter { it.localAnchorA == null || it.localAnchorB == null }) {
        val (nodeA, nodeB) = jointNodes(joint, nodeByBody) ?: continue
        joint.localAnchorA = nodeA.convertFrom(joint.anchorPointA, scene)
        joint.localAnchorB = nodeB.convertFrom(joint.anchorPointB, scene)
        joint.referenceAngle = nodeB.zRotation - nodeA.zRotation
        if (joint is SKPhysicsJointSliding) {
            val axis = if (joint.axis.lengthSquared() > 0f) joint.axis.normalized() else Vector2(1f, 0f)
            joint.localAxisA = axis.rotated(-nodeA.zRotation)
        }
    }
}

/**
 * A solver for each of [joints] whose bodies are both in [scene], ready for a step of [dt]
 * seconds, each having already applied the impulses its joint ended the last step with.
 */
internal fun prepareJoints(
    joints: List<SKPhysicsJoint>,
    nodeByBody: Map<SKPhysicsBody, SKNode>,
    scene: SKScene,
    dt: Float,
): List<SKJointSolver> =
    joints.mapNotNull { joint ->
        val (nodeA, nodeB) = jointNodes(joint, nodeByBody) ?: return@mapNotNull null
        if (joint.localAnchorA == null || joint.localAnchorB == null) return@mapNotNull null
        val a = SKJointBody(nodeA, joint.bodyA, scene)
        val b = SKJointBody(nodeB, joint.bodyB, scene)
        when (joint) {
            is SKPhysicsJointPin -> SKPinSolver(joint, a, b, dt)
            is SKPhysicsJointFixed -> SKFixedSolver(joint, a, b)
            is SKPhysicsJointSliding -> SKSlidingSolver(joint, a, b)
            is SKPhysicsJointSpring -> SKSpringSolver(joint, a, b, dt)
            is SKPhysicsJointLimit -> SKLimitSolver(joint, a, b, dt)
        }.also { it.warmStart() }
    }

/** One of a joint's bodies, as its solver sees it. */
internal class SKJointBody(
    val node: SKNode,
    val body: SKPhysicsBody,
    private val scene: SKScene,
) {
    /** `1/mass`, or `0` for a body the joint can't move: not dynamic, or [SKPhysicsBody.pinned]. */
    val invMass: Float = if (body.pinned) 0f else body.inverseMass
    val invInertia: Float = body.inverseInertiaInPoints

    val center: Vector2 get() = body.worldCenterOfMass()
    val angle: Float get() = node.zRotation

    /** A point fixed on the body, given in the body's node's coordinates, as an arm from its center of mass. */
    fun arm(localPoint: Vector2): Vector2 = node.convertTo(localPoint, scene) - center

    /** The velocity of the point at [arm] from the center of mass. */
    fun velocityAt(arm: Vector2): Vector2 =
        body.velocity + Vector2(-body.angularVelocity * arm.y, body.angularVelocity * arm.x)

    /** Pushes the body by [impulse] at [arm] and turns it by a further [angularImpulse]. */
    fun push(
        impulse: Vector2,
        arm: Vector2,
        angularImpulse: Float = 0f,
    ) {
        body.velocity += impulse * invMass
        body.angularVelocity += ((arm cross impulse) + angularImpulse) * invInertia
    }

    /** Moves the body's center of mass by [impulse] × mass⁻¹ and turns it as [push] would. */
    fun nudge(
        impulse: Vector2,
        arm: Vector2,
        angularImpulse: Float = 0f,
    ) {
        moveBody(node, body, impulse * invMass, ((arm cross impulse) + angularImpulse) * invInertia)
    }
}

/** One joint's constraint for one step. */
internal sealed class SKJointSolver(
    val joint: SKPhysicsJoint,
    val a: SKJointBody,
    val b: SKJointBody,
) {
    /** Applies the impulses the joint ended the last step with. */
    abstract fun warmStart()

    /** One pass at the bodies' velocities. */
    abstract fun solveVelocity()

    /**
     * One pass at the bodies' positions, after they've moved. Whether the joint was already
     * within its tolerances before the pass.
     */
    abstract fun solvePosition(): Boolean

    /** This step's impulse on body B, in kg·pt/s, and angular impulse, in kg·pt²/s. */
    abstract fun reaction(): Pair<Vector2, Float>

    /** Stores [reaction] on the joint, in Apple's units: kg·m/s and kg·m²/s. */
    fun recordReaction() {
        val (force, torque) = reaction()
        joint.reactionForce = force * (1f / POINTS_PER_METER)
        joint.reactionTorque = torque / (POINTS_PER_METER * POINTS_PER_METER)
    }

    protected val massSum: Float get() = a.invMass + b.invMass

    /** The mass matrix of a point constraint at arms [rA]/[rB], with the relative rotation as a third row. */
    protected fun pointMatrix(
        rA: Vector2,
        rB: Vector2,
    ): SKMat33 {
        val iA = a.invInertia
        val iB = b.invInertia
        val xy = -rA.y * rA.x * iA - rB.y * rB.x * iB
        val xz = -rA.y * iA - rB.y * iB
        val yz = rA.x * iA + rB.x * iB
        return SKMat33(
            xx = massSum + rA.y * rA.y * iA + rB.y * rB.y * iB,
            xy = xy,
            xz = xz,
            yy = massSum + rA.x * rA.x * iA + rB.x * rB.x * iB,
            yz = yz,
            zz = iA + iB,
        )
    }

    /** Pushes A by −[impulse] and B by +[impulse] at their arms, turning them by ∓[angular] as well. */
    protected fun pushApart(
        impulse: Vector2,
        rA: Vector2,
        rB: Vector2,
        angular: Float = 0f,
    ) {
        a.push(-impulse, rA, -angular)
        b.push(impulse, rB, angular)
    }

    protected fun nudgeApart(
        impulse: Vector2,
        rA: Vector2,
        rB: Vector2,
        angular: Float = 0f,
    ) {
        a.nudge(-impulse, rA, -angular)
        b.nudge(impulse, rB, angular)
    }

    protected fun relativeVelocity(
        rA: Vector2,
        rB: Vector2,
    ): Vector2 = b.velocityAt(rB) - a.velocityAt(rA)

    protected val relativeAngularVelocity: Float get() = b.body.angularVelocity - a.body.angularVelocity

    protected val relativeAngle: Float get() = b.angle - a.angle - joint.referenceAngle
}

/** Box2D's revolute joint: a point constraint, angle limits and a friction motor. */
private class SKPinSolver(
    private val pin: SKPhysicsJointPin,
    a: SKJointBody,
    b: SKJointBody,
    dt: Float,
) : SKJointSolver(pin, a, b) {
    private val rA = a.arm(pin.localAnchorA!!)
    private val rB = b.arm(pin.localAnchorB!!)
    private val fixedRotation = a.invInertia + b.invInertia == 0f
    private val motorMass = if (fixedRotation) 0f else 1f / (a.invInertia + b.invInertia)
    private val matrix = pointMatrix(rA, rB)
    private val maxMotorImpulse = pin.frictionTorque * dt * POINTS_PER_METER * POINTS_PER_METER
    private val limited = pin.shouldEnableLimits && !fixedRotation

    init {
        if (fixedRotation) pin.accumulatedMotorImpulse = 0f
        pin.limitState = if (limited) angleLimitState() else SKJointLimitState.INACTIVE
        if (pin.limitState == SKJointLimitState.INACTIVE) pin.accumulatedAngularImpulse = 0f
    }

    private fun angleLimitState(): SKJointLimitState {
        val angle = relativeAngle
        val state =
            when {
                abs(pin.upperAngleLimit - pin.lowerAngleLimit) < 2f * ANGULAR_SLOP -> SKJointLimitState.EQUAL
                angle <= pin.lowerAngleLimit -> SKJointLimitState.AT_LOWER
                angle >= pin.upperAngleLimit -> SKJointLimitState.AT_UPPER
                else -> SKJointLimitState.INACTIVE
            }
        if (state != pin.limitState && state != SKJointLimitState.EQUAL) pin.accumulatedAngularImpulse = 0f
        return state
    }

    override fun warmStart() {
        pushApart(pin.accumulatedImpulse, rA, rB, pin.accumulatedMotorImpulse + pin.accumulatedAngularImpulse)
    }

    override fun solveVelocity() {
        if (!fixedRotation) solveMotor()
        if (limited && pin.limitState != SKJointLimitState.INACTIVE) solveLimitedPoint() else solvePoint()
    }

    private fun solveMotor() {
        val impulse = -motorMass * (relativeAngularVelocity - pin.rotationSpeed)
        val old = pin.accumulatedMotorImpulse
        pin.accumulatedMotorImpulse = (old + impulse).coerceIn(-maxMotorImpulse, maxMotorImpulse)
        pushApart(Vector2.Zero, rA, rB, pin.accumulatedMotorImpulse - old)
    }

    private fun solvePoint() {
        val impulse = matrix.solve22(-relativeVelocity(rA, rB))
        pin.accumulatedImpulse += impulse
        pushApart(impulse, rA, rB)
    }

    private fun solveLimitedPoint() {
        val pointVelocity = relativeVelocity(rA, rB)
        var impulse = matrix.solve33(-pointVelocity, -relativeAngularVelocity)
        val total = pin.accumulatedAngularImpulse + impulse.z
        val pastLower = pin.limitState == SKJointLimitState.AT_LOWER && total < 0f
        val pastUpper = pin.limitState == SKJointLimitState.AT_UPPER && total > 0f
        if (pastLower || pastUpper) {
            // The limit would have to pull: release it and hold only the point.
            val reduced = matrix.solve22(-pointVelocity + matrix.columnZ * pin.accumulatedAngularImpulse)
            impulse = SKVec3(reduced.x, reduced.y, -pin.accumulatedAngularImpulse)
        }
        pin.accumulatedImpulse += impulse.xy
        pin.accumulatedAngularImpulse += impulse.z
        pushApart(impulse.xy, rA, rB, impulse.z)
    }

    override fun solvePosition(): Boolean {
        var angularError = 0f
        if (limited && pin.limitState != SKJointLimitState.INACTIVE) {
            val angle = relativeAngle
            angularError =
                when (pin.limitState) {
                    SKJointLimitState.EQUAL -> abs(angle - pin.lowerAngleLimit)
                    SKJointLimitState.AT_LOWER -> pin.lowerAngleLimit - angle
                    else -> angle - pin.upperAngleLimit
                }
            val error =
                when (pin.limitState) {
                    SKJointLimitState.EQUAL ->
                        (angle - pin.lowerAngleLimit).coerceIn(-MAX_ANGULAR_CORRECTION, MAX_ANGULAR_CORRECTION)
                    SKJointLimitState.AT_LOWER ->
                        (angle - pin.lowerAngleLimit + ANGULAR_SLOP).coerceIn(-MAX_ANGULAR_CORRECTION, 0f)
                    else -> (angle - pin.upperAngleLimit - ANGULAR_SLOP).coerceIn(0f, MAX_ANGULAR_CORRECTION)
                }
            nudgeApart(Vector2.Zero, Vector2.Zero, Vector2.Zero, -motorMass * error)
        }
        val armA = a.arm(pin.localAnchorA!!)
        val armB = b.arm(pin.localAnchorB!!)
        val separation = (b.center + armB) - (a.center + armA)
        nudgeApart(pointMatrix(armA, armB).solve22(-separation), armA, armB)
        return separation.length() <= LINEAR_SLOP && angularError <= ANGULAR_SLOP
    }

    override fun reaction(): Pair<Vector2, Float> = pin.accumulatedImpulse to pin.accumulatedAngularImpulse
}

/** Box2D's weld joint: a point constraint and a locked relative rotation. */
private class SKFixedSolver(
    private val fixed: SKPhysicsJointFixed,
    a: SKJointBody,
    b: SKJointBody,
) : SKJointSolver(fixed, a, b) {
    private val rA = a.arm(fixed.localAnchorA!!)
    private val rB = b.arm(fixed.localAnchorB!!)
    private val matrix = pointMatrix(rA, rB)

    override fun warmStart() {
        pushApart(fixed.accumulatedImpulse, rA, rB, fixed.accumulatedAngularImpulse)
    }

    override fun solveVelocity() {
        val impulse = matrix.solve33(-relativeVelocity(rA, rB), -relativeAngularVelocity)
        fixed.accumulatedImpulse += impulse.xy
        fixed.accumulatedAngularImpulse += impulse.z
        pushApart(impulse.xy, rA, rB, impulse.z)
    }

    override fun solvePosition(): Boolean {
        val armA = a.arm(fixed.localAnchorA!!)
        val armB = b.arm(fixed.localAnchorB!!)
        val separation = (b.center + armB) - (a.center + armA)
        val angle = relativeAngle
        val positionMatrix = pointMatrix(armA, armB)
        if (positionMatrix.zz > 0f) {
            val impulse = positionMatrix.solve33(-separation, -angle)
            nudgeApart(impulse.xy, armA, armB, impulse.z)
        } else {
            nudgeApart(positionMatrix.solve22(-separation), armA, armB)
        }
        return separation.length() <= LINEAR_SLOP && abs(angle) <= ANGULAR_SLOP
    }

    override fun reaction(): Pair<Vector2, Float> = fixed.accumulatedImpulse to fixed.accumulatedAngularImpulse
}

/**
 * Box2D's prismatic joint: no motion across the axis, no relative rotation, and limits along the
 * axis. [SKPhysicsJoint.accumulatedImpulse]'s `x` is the impulse across the axis.
 */
private class SKSlidingSolver(
    private val sliding: SKPhysicsJointSliding,
    a: SKJointBody,
    b: SKJointBody,
) : SKJointSolver(sliding, a, b) {
    private val frame = SlidingFrame()
    private val matrix = frame.matrix()

    /** The axis and the lever arms along and across it, measured from the bodies' current positions. */
    private inner class SlidingFrame {
        val rA = a.arm(sliding.localAnchorA!!)
        val rB = b.arm(sliding.localAnchorB!!)
        val d = (b.center + rB) - (a.center + rA)
        val axis = sliding.localAxisA!!.rotated(a.angle)
        val perpendicular = Vector2(-axis.y, axis.x)
        val a1 = (d + rA) cross axis
        val a2 = rB cross axis
        val s1 = (d + rA) cross perpendicular
        val s2 = rB cross perpendicular
        val translation = d dot axis

        fun matrix(): SKMat33 {
            val iA = a.invInertia
            val iB = b.invInertia
            val k12 = iA * s1 + iB * s2
            val k13 = iA * s1 * a1 + iB * s2 * a2
            val k22 = (iA + iB).takeIf { it != 0f } ?: 1f
            val k23 = iA * a1 + iB * a2
            return SKMat33(
                xx = massSum + iA * s1 * s1 + iB * s2 * s2,
                xy = k12,
                xz = k13,
                yy = k22,
                yz = k23,
                zz = massSum + iA * a1 * a1 + iB * a2 * a2,
            )
        }

        /** Pushes the bodies apart by [across] across the axis, [angular] turning, and [along] it. */
        fun impulse(
            across: Float,
            angular: Float,
            along: Float,
        ): Triple<Vector2, Float, Float> =
            Triple(
                perpendicular * across + axis * along,
                across * s1 + angular + along * a1,
                across * s2 + angular + along * a2,
            )
    }

    init {
        sliding.limitState = if (sliding.shouldEnableLimits) distanceLimitState() else SKJointLimitState.INACTIVE
        if (sliding.limitState == SKJointLimitState.INACTIVE) sliding.accumulatedAxialImpulse = 0f
    }

    private fun distanceLimitState(): SKJointLimitState {
        val state =
            when {
                limitsMeet() -> SKJointLimitState.EQUAL
                frame.translation <= sliding.lowerDistanceLimit -> SKJointLimitState.AT_LOWER
                frame.translation >= sliding.upperDistanceLimit -> SKJointLimitState.AT_UPPER
                else -> SKJointLimitState.INACTIVE
            }
        if (state != sliding.limitState && state != SKJointLimitState.EQUAL) sliding.accumulatedAxialImpulse = 0f
        return state
    }

    private fun apply(
        across: Float,
        angular: Float,
        along: Float,
    ) {
        val (linear, angularA, angularB) = frame.impulse(across, angular, along)
        a.body.velocity -= linear * a.invMass
        a.body.angularVelocity -= angularA * a.invInertia
        b.body.velocity += linear * b.invMass
        b.body.angularVelocity += angularB * b.invInertia
    }

    override fun warmStart() {
        apply(sliding.accumulatedImpulse.x, sliding.accumulatedAngularImpulse, sliding.accumulatedAxialImpulse)
    }

    override fun solveVelocity() {
        val relative = b.body.velocity - a.body.velocity
        val wA = a.body.angularVelocity
        val wB = b.body.angularVelocity
        val acrossSpeed = (frame.perpendicular dot relative) + frame.s2 * wB - frame.s1 * wA
        val turnSpeed = wB - wA
        if (sliding.shouldEnableLimits && sliding.limitState != SKJointLimitState.INACTIVE) {
            val alongSpeed = (frame.axis dot relative) + frame.a2 * wB - frame.a1 * wA
            val before =
                SKVec3(sliding.accumulatedImpulse.x, sliding.accumulatedAngularImpulse, sliding.accumulatedAxialImpulse)
            val solved = matrix.solve33(Vector2(-acrossSpeed, -turnSpeed), -alongSpeed)
            var along = before.z + solved.z
            if (sliding.limitState == SKJointLimitState.AT_LOWER) along = maxOf(along, 0f)
            if (sliding.limitState == SKJointLimitState.AT_UPPER) along = minOf(along, 0f)
            val held = Vector2(-acrossSpeed, -turnSpeed) - matrix.columnZ * (along - before.z)
            val rest = matrix.solve22(held) + before.xy
            sliding.accumulatedImpulse = Vector2(rest.x, 0f)
            sliding.accumulatedAngularImpulse = rest.y
            sliding.accumulatedAxialImpulse = along
            apply(rest.x - before.x, rest.y - before.y, along - before.z)
        } else {
            val solved = matrix.solve22(Vector2(-acrossSpeed, -turnSpeed))
            sliding.accumulatedImpulse += Vector2(solved.x, 0f)
            sliding.accumulatedAngularImpulse += solved.y
            apply(solved.x, solved.y, 0f)
        }
    }

    override fun solvePosition(): Boolean {
        val current = SlidingFrame()
        val across = current.perpendicular dot current.d
        val angle = relativeAngle
        val limitError = if (sliding.shouldEnableLimits) limitError(current.translation) else null
        val positionMatrix = current.matrix()
        val impulse =
            if (limitError != null) {
                positionMatrix.solve33(Vector2(-across, -angle), -limitError)
            } else {
                val solved = positionMatrix.solve22(Vector2(-across, -angle))
                SKVec3(solved.x, solved.y, 0f)
            }
        val (linear, angularA, angularB) = current.impulse(impulse.x, impulse.y, impulse.z)
        moveBody(a.node, a.body, -linear * a.invMass, -angularA * a.invInertia)
        moveBody(b.node, b.body, linear * b.invMass, angularB * b.invInertia)
        val pastLimit =
            if (!sliding.shouldEnableLimits) {
                0f
            } else {
                maxOf(
                    sliding.lowerDistanceLimit - current.translation,
                    current.translation - sliding.upperDistanceLimit,
                )
            }
        return maxOf(abs(across), pastLimit) <= LINEAR_SLOP && abs(angle) <= ANGULAR_SLOP
    }

    /** Whether the limits are too close together to tell apart. */
    private fun limitsMeet(): Boolean = abs(sliding.upperDistanceLimit - sliding.lowerDistanceLimit) < 2f * LINEAR_SLOP

    /** How far past a limit [translation] is, beyond the slop allowed, or `null` within the limits. */
    private fun limitError(translation: Float): Float? =
        when {
            limitsMeet() ->
                (translation - sliding.lowerDistanceLimit).coerceIn(-MAX_LINEAR_CORRECTION, MAX_LINEAR_CORRECTION)
            translation <= sliding.lowerDistanceLimit ->
                (translation - sliding.lowerDistanceLimit + LINEAR_SLOP).coerceIn(-MAX_LINEAR_CORRECTION, 0f)
            translation >= sliding.upperDistanceLimit ->
                (translation - sliding.upperDistanceLimit - LINEAR_SLOP).coerceIn(0f, MAX_LINEAR_CORRECTION)
            else -> null
        }

    override fun reaction(): Pair<Vector2, Float> =
        (frame.perpendicular * sliding.accumulatedImpulse.x + frame.axis * sliding.accumulatedAxialImpulse) to
            sliding.accumulatedAngularImpulse
}

/** The anchors' arms and the unit direction from A's anchor to B's, with the distance between them. */
private class SKAnchorLine(
    a: SKJointBody,
    b: SKJointBody,
    joint: SKPhysicsJoint,
) {
    val rA = a.arm(joint.localAnchorA!!)
    val rB = b.arm(joint.localAnchorB!!)
    private val separation = (b.center + rB) - (a.center + rA)
    val length = separation.length()
    val direction = if (length > LINEAR_SLOP) separation * (1f / length) else Vector2.Zero

    /** `1 / (the change of the anchors' relative speed along [direction] per unit of impulse)`, or `0`. */
    fun mass(
        a: SKJointBody,
        b: SKJointBody,
    ): Float {
        val armA = rA cross direction
        val armB = rB cross direction
        val inverse = a.invMass + a.invInertia * armA * armA + b.invMass + b.invInertia * armB * armB
        return if (inverse != 0f) 1f / inverse else 0f
    }
}

/** Box2D's distance joint, made soft by the spring's frequency and damping ratio. */
private class SKSpringSolver(
    private val spring: SKPhysicsJointSpring,
    a: SKJointBody,
    b: SKJointBody,
    dt: Float,
) : SKJointSolver(spring, a, b) {
    private val line = SKAnchorLine(a, b, spring)
    private val gamma: Float
    private val bias: Float
    private val mass: Float

    init {
        val rigidMass = line.mass(a, b)
        if (spring.frequency > 0f) {
            val omega = 2f * PI.toFloat() * spring.frequency
            val damping = 2f * rigidMass * spring.damping * omega
            val stiffness = rigidMass * omega * omega
            val softness = dt * (damping + dt * stiffness)
            gamma = if (softness != 0f) 1f / softness else 0f
            bias = (line.length - spring.restLength) * dt * stiffness * gamma
            val inverse = (if (rigidMass != 0f) 1f / rigidMass else 0f) + gamma
            mass = if (inverse != 0f) 1f / inverse else 0f
        } else {
            gamma = 0f
            bias = 0f
            mass = rigidMass
        }
    }

    override fun warmStart() {
        pushApart(line.direction * spring.accumulatedAxialImpulse, line.rA, line.rB)
    }

    override fun solveVelocity() {
        val speed = line.direction dot relativeVelocity(line.rA, line.rB)
        val impulse = -mass * (speed + bias + gamma * spring.accumulatedAxialImpulse)
        spring.accumulatedAxialImpulse += impulse
        pushApart(line.direction * impulse, line.rA, line.rB)
    }

    override fun solvePosition(): Boolean {
        if (spring.frequency > 0f) return true
        val current = SKAnchorLine(a, b, spring)
        val stretch = current.length - spring.restLength
        val error = stretch.coerceIn(-MAX_LINEAR_CORRECTION, MAX_LINEAR_CORRECTION)
        nudgeApart(current.direction * (-mass * error), current.rA, current.rB)
        return abs(stretch) < LINEAR_SLOP
    }

    override fun reaction(): Pair<Vector2, Float> = line.direction * spring.accumulatedAxialImpulse to 0f
}

/** Box2D's rope joint: the anchors may come closer than the joint's maximum length, never farther. */
private class SKLimitSolver(
    private val limit: SKPhysicsJointLimit,
    a: SKJointBody,
    b: SKJointBody,
    dt: Float,
) : SKJointSolver(limit, a, b) {
    private val line = SKAnchorLine(a, b, limit)
    private val mass = line.mass(a, b)
    private val inverseDt = 1f / dt

    init {
        if (line.direction == Vector2.Zero) limit.accumulatedAxialImpulse = 0f
    }

    override fun warmStart() {
        pushApart(line.direction * limit.accumulatedAxialImpulse, line.rA, line.rB)
    }

    override fun solveVelocity() {
        val slack = line.length - limit.maxLength
        var speed = line.direction dot relativeVelocity(line.rA, line.rB)
        // While slack, the anchors may close the gap this step but no more.
        if (slack < 0f) speed += inverseDt * slack
        val old = limit.accumulatedAxialImpulse
        limit.accumulatedAxialImpulse = minOf(0f, old - mass * speed)
        pushApart(line.direction * (limit.accumulatedAxialImpulse - old), line.rA, line.rB)
    }

    override fun solvePosition(): Boolean {
        val current = SKAnchorLine(a, b, limit)
        val stretch = current.length - limit.maxLength
        nudgeApart(current.direction * (-mass * stretch.coerceIn(0f, MAX_LINEAR_CORRECTION)), current.rA, current.rB)
        return stretch < LINEAR_SLOP
    }

    override fun reaction(): Pair<Vector2, Float> = line.direction * limit.accumulatedAxialImpulse to 0f
}

/** A vector of a point constraint's two impulses and a third, angular or along an axis. */
internal data class SKVec3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    val xy: Vector2 get() = Vector2(x, y)
}

/** A symmetric 3×3 matrix, by its upper triangle. */
internal class SKMat33(
    val xx: Float,
    val xy: Float,
    val xz: Float,
    val yy: Float,
    val yz: Float,
    val zz: Float,
) {
    private val yx: Float get() = xy
    private val zx: Float get() = xz
    private val zy: Float get() = yz

    /** The first two rows' third column. */
    val columnZ: Vector2 get() = Vector2(xz, yz)

    /** Solves `this × v = (b, c)` by Cramer's rule, or gives zero for a singular matrix. */
    fun solve33(
        b: Vector2,
        c: Float,
    ): SKVec3 {
        val ex = SKVec3(xx, yx, zx)
        val ey = SKVec3(xy, yy, zy)
        val ez = SKVec3(xz, yz, zz)
        val rhs = SKVec3(b.x, b.y, c)
        val det = triple(ex, ey, ez)
        if (det == 0f) return SKVec3(0f, 0f, 0f)
        val inv = 1f / det
        return SKVec3(inv * triple(rhs, ey, ez), inv * triple(ex, rhs, ez), inv * triple(ex, ey, rhs))
    }

    /** Solves the upper-left 2×2 block `× v = b`, or gives zero for a singular block. */
    fun solve22(b: Vector2): Vector2 {
        val det = xx * yy - xy * yx
        if (det == 0f) return Vector2.Zero
        val inv = 1f / det
        return Vector2(inv * (yy * b.x - xy * b.y), inv * (xx * b.y - yx * b.x))
    }
}

/** `u · (v × w)`: the determinant of the matrix with columns [u], [v], [w]. */
private fun triple(
    u: SKVec3,
    v: SKVec3,
    w: SKVec3,
): Float = u.x * (v.y * w.z - v.z * w.y) + u.y * (v.z * w.x - v.x * w.z) + u.z * (v.x * w.y - v.y * w.x)
