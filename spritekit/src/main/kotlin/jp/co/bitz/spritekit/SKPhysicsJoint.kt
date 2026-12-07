package jp.co.bitz.spritekit

/**
 * A constraint between two [SKPhysicsBody]s, active once added to an [SKPhysicsWorld] via
 * [SKPhysicsWorld.add] — mirrors Apple's `SKPhysicsJoint` family. Construct one of the concrete
 * subclasses directly (idiomatic Kotlin constructors, rather than Apple's
 * `joint(withBodyA:bodyB:...)` class-method factories).
 *
 * Joints push and turn their bodies as Apple's do (recorded on iOS/tvOS simulators): each holds
 * its anchor points on the bodies, so a joint pulling a body off its center of mass turns it, and
 * a pin lets a hanging body swing like a pendulum.
 */
public sealed class SKPhysicsJoint {
    public abstract val bodyA: SKPhysicsBody
    public abstract val bodyB: SKPhysicsBody

    /**
     * The impulse this joint gave [bodyB] in the simulation's last step, in kilograms times meters
     * per second (newton-seconds), in scene coordinates — Apple's `reactionForce`. [bodyA] got the
     * opposite. The simulation steps 1/120 of a second at a time, so a pin holding up a weight of
     * `m` kilograms in gravity `g` reports `m × g / 120`. Zero until the joint has been simulated.
     */
    public var reactionForce: Vector2 = Vector2.Zero
        internal set

    /**
     * The angular impulse this joint gave [bodyB] in the simulation's last step, in kilograms
     * times square meters per second — Apple's `reactionTorque`. Only what holds the bodies'
     * relative rotation counts: a fixed joint's, a sliding joint's and a pin's angle limits, but
     * not a pin's `frictionTorque`. Zero for spring and limit joints.
     */
    public var reactionTorque: Float = 0f
        internal set

    /** [bodyA]'s/[bodyB]'s world-space binding point(s), as given to this joint's constructor. */
    internal abstract val anchorPointA: Vector2
    internal abstract val anchorPointB: Vector2

    /**
     * [anchorPointA]/[anchorPointB], re-expressed in each body's own local space — fixed when the
     * joint is added to the world (or, for bodies not yet in a scene then, the first time the
     * simulation finds both in one).
     */
    internal var localAnchorA: Vector2? = null
    internal var localAnchorB: Vector2? = null

    /** `bodyB`'s rotation minus `bodyA`'s when the anchors were fixed: the relative angle measured from. */
    internal var referenceAngle: Float = 0f

    /** The joint's impulses, kept from one step to the next to start the next step's solve from. */
    internal var accumulatedImpulse: Vector2 = Vector2.Zero
    internal var accumulatedAngularImpulse: Float = 0f
    internal var accumulatedAxialImpulse: Float = 0f
    internal var accumulatedMotorImpulse: Float = 0f

    /** Which limit, if any, the joint rested against at the start of the last step. */
    internal var limitState: SKJointLimitState = SKJointLimitState.INACTIVE
}

/** Where a joint with limits is against them. */
internal enum class SKJointLimitState { INACTIVE, AT_LOWER, AT_UPPER, EQUAL }

/**
 * Pins [bodyA] and [bodyB] together at a common world-space [anchor] point, letting them rotate
 * about it — mirrors Apple's `SKPhysicsJointPin`.
 *
 * With [shouldEnableLimits], `bodyB`'s rotation relative to `bodyA` stays between
 * [lowerAngleLimit] and [upperAngleLimit] radians, measured from their relative rotation when the
 * joint was added: a swinging body stops at a limit, up to 2° past it, as on Apple. [frictionTorque]
 * (newton-meters) is the most torque the pin applies to keep the bodies turning relative to each
 * other at [rotationSpeed] radians per second, so with the default speed of `0` it's friction that
 * slows the swing; a torque of `0` leaves the pin free.
 */
public class SKPhysicsJointPin(
    override val bodyA: SKPhysicsBody,
    override val bodyB: SKPhysicsBody,
    public val anchor: Vector2,
) : SKPhysicsJoint() {
    public var shouldEnableLimits: Boolean = false
    public var lowerAngleLimit: Float = 0f
    public var upperAngleLimit: Float = 0f
    public var frictionTorque: Float = 0f
    public var rotationSpeed: Float = 0f

    override val anchorPointA: Vector2 get() = anchor
    override val anchorPointB: Vector2 get() = anchor
}

/**
 * Welds [bodyA] and [bodyB] rigidly together at a common world-space [anchor] point — mirrors
 * Apple's `SKPhysicsJointFixed`. The two keep the offset and relative rotation they had when the
 * joint was added.
 */
public class SKPhysicsJointFixed(
    override val bodyA: SKPhysicsBody,
    override val bodyB: SKPhysicsBody,
    public val anchor: Vector2,
) : SKPhysicsJoint() {
    override val anchorPointA: Vector2 get() = anchor
    override val anchorPointB: Vector2 get() = anchor
}

/**
 * A damped spring pulling [anchorA] (on [bodyA]) and [anchorB] (on [bodyB]) towards the distance
 * between them at construction — mirrors Apple's `SKPhysicsJointSpring`. The spring oscillates at
 * [frequency] (in hertz) with [damping] as its damping ratio (`0` undamped, `1` critically
 * damped), whatever the bodies' masses — Box2D's soft distance joint, which Apple's matches
 * (recorded on iOS/tvOS simulators).
 */
public class SKPhysicsJointSpring(
    override val bodyA: SKPhysicsBody,
    override val bodyB: SKPhysicsBody,
    public val anchorA: Vector2,
    public val anchorB: Vector2,
) : SKPhysicsJoint() {
    public var frequency: Float = 1f
    public var damping: Float = 0.3f

    internal val restLength: Float = (anchorB - anchorA).length()

    override val anchorPointA: Vector2 get() = anchorA
    override val anchorPointB: Vector2 get() = anchorB
}

/**
 * Lets [bodyA] and [bodyB] slide relative to each other only along [axis], without turning
 * relative to each other — mirrors Apple's `SKPhysicsJointSliding`. [axis] is a direction in scene
 * coordinates when the joint is added, and turns with `bodyA` from then on. With
 * [shouldEnableLimits], how far `bodyB` slides along the axis stays between [lowerDistanceLimit]
 * and [upperDistanceLimit] points, measured from where it was when the joint was added: a sliding
 * body stops at a limit, up to 0.675 points past it, as on Apple.
 */
public class SKPhysicsJointSliding(
    override val bodyA: SKPhysicsBody,
    override val bodyB: SKPhysicsBody,
    public val anchor: Vector2,
    public val axis: Vector2,
) : SKPhysicsJoint() {
    public var shouldEnableLimits: Boolean = false
    public var lowerDistanceLimit: Float = 0f
    public var upperDistanceLimit: Float = 0f

    /** [axis], normalized, in `bodyA`'s own coordinates — fixed with the anchors. */
    internal var localAxisA: Vector2? = null

    override val anchorPointA: Vector2 get() = anchor
    override val anchorPointB: Vector2 get() = anchor
}

/**
 * A maximum-distance constraint (like a taut rope) between [anchorA] (on [bodyA]) and [anchorB]
 * (on [bodyB]) — mirrors Apple's `SKPhysicsJointLimit`. [maxLength] defaults to the distance
 * between the two anchors, as on Apple.
 */
public class SKPhysicsJointLimit(
    override val bodyA: SKPhysicsBody,
    override val bodyB: SKPhysicsBody,
    public val anchorA: Vector2,
    public val anchorB: Vector2,
) : SKPhysicsJoint() {
    public var maxLength: Float = (anchorB - anchorA).length()

    override val anchorPointA: Vector2 get() = anchorA
    override val anchorPointB: Vector2 get() = anchorB
}
