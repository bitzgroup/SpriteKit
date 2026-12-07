package jp.co.bitz.spritekit

/**
 * Describes two [SKPhysicsBody]s touching — mirrors Apple's `SKPhysicsContact`. Delivered to
 * [SKPhysicsWorld.contactDelegate] by the physics simulation; never constructed directly.
 *
 * See `docs/API_COMPATIBILITY.md` for how [collisionImpulse] matches Apple's.
 */
public class SKPhysicsContact internal constructor(
    /** One of the two touching bodies. Order is arbitrary — not necessarily the order either was added to the world. */
    public val bodyA: SKPhysicsBody,
    /** The other touching body. */
    public val bodyB: SKPhysicsBody,
    /** Where [bodyA] and [bodyB] touch, in world space. */
    public val contactPoint: Vector2,
    /** The contact surface's normal at [contactPoint], in world space, pointing from [bodyA] towards [bodyB]. */
    public val contactNormal: Vector2,
    /**
     * How hard the bodies struck each other, as on Apple (recorded on iOS/tvOS simulators, since
     * 0.5.0): the impulse the collision pushed them apart with along [contactNormal] at their
     * first point of contact, in kilograms times points per second — a body's mass times the
     * change in its speed along the normal, at that point. Friction doesn't count. Bodies that
     * touch at two points, such as a box landing flat, share the push between them, so it's about
     * half the whole. `didEnd` reports the last impulse the bodies exchanged while touching. A
     * pair that doesn't collide reports `0`, where Apple's reports an unrelated number. See
     * `docs/API_COMPATIBILITY.md`.
     */
    public val collisionImpulse: Float,
)

/**
 * Receives contact notifications from an [SKPhysicsWorld] via [SKPhysicsWorld.contactDelegate] —
 * mirrors Apple's `SKPhysicsContactDelegate` protocol. Both methods default to a no-op, so a
 * conforming type only needs to override the one(s) it cares about (Apple's `@objc optional`
 * equivalent).
 *
 * A body pair is reported here only when at least one direction of their
 * [SKPhysicsBody.contactTestBitMask]/[SKPhysicsBody.categoryBitMask] test passes — independent of
 * [SKPhysicsBody.collisionBitMask], which governs physical collision *response* instead. See
 * `docs/API_COMPATIBILITY.md`.
 */
public interface SKPhysicsContactDelegate {
    /** Called the first frame two bodies satisfying the contact-test bitmask condition are found touching. */
    public fun didBegin(contact: SKPhysicsContact) {}

    /** Called the first frame after two previously-touching bodies stop touching (or one leaves the scene). */
    public fun didEnd(contact: SKPhysicsContact) {}
}
