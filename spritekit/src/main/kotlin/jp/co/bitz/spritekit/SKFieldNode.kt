package jp.co.bitz.spritekit

/**
 * A region of the scene that applies a force (or, for [velocityField], a direct velocity) to
 * every [SKPhysicsBody] within it whose [SKPhysicsBody.fieldBitMask] matches [categoryBitMask] —
 * mirrors Apple's `SKFieldNode`. Construct via [radialGravityField]/[linearGravityField]/
 * [dragField]/[velocityField], matching Apple's factory-method surface but as idiomatic Kotlin
 * companion functions (same pattern [SKPhysicsBody]'s shape factories already use), all
 * configuring instances of this one class rather than separate subclasses, matching Apple's own
 * shape here.
 *
 * Fields work in meters (150 points), as Apple's do: a field's force is in newtons, and a body
 * accelerates by it divided by its mass. Distances are measured from the field node, in meters,
 * never less than [minimumRadius]. A field node's scale, its parents' included, acts as on Apple:
 * it makes the field `√|xScale × yScale|` times stronger and divides the distances it measures.
 *
 * Every kind of Apple's is implemented. [noiseField] and [turbulenceField] use this port's own
 * noise, not Apple's. [region] limits a field to part of the scene, and [isExclusive] lets one field shut the
 * others out. See `docs/API_COMPATIBILITY.md`.
 */
public class SKFieldNode private constructor(
    internal val kind: SKFieldKind,
    internal val evaluator: SKFieldForceEvaluator? = null,
) : SKNode() {
    /**
     * Scales this field's effect. Negative values reverse it (e.g. a repelling
     * [radialGravityField]). Defaults to `1`. For the gravity fields, `1` accelerates at one meter
     * per second squared — 150 points per second squared, the same units as
     * [SKPhysicsWorld.gravity] — before [falloff] applies. [velocityField] ignores it, as Apple's
     * does.
     */
    public var strength: Float = 1f

    /**
     * The exponent of how a field weakens with distance from this node: its strength is
     * divided by the distance in meters (150 points) raised to this power, so `0` keeps it constant
     * and `2` is inverse-square. [velocityField] and [customField] ignore it, and so do particles
     * under [dragField]. Defaults, as on Apple, to `2` for [radialGravityField], `-1` for
     * [springField] (so it pulls harder the farther away), `1` for [electricField] and
     * [magneticField], and `0` for the others.
     */
    public var falloff: Float = kind.defaultFalloff

    /**
     * How smooth [noiseField] and [turbulenceField] are, from `0` (rough) to `1` (smooth). Stored
     * as given, not clamped, as on Apple. Defaults to `0`.
     */
    public var smoothness: Float = 0f

    /**
     * How fast [noiseField] and [turbulenceField] change over time; `0` keeps them still. Defaults
     * to `0`.
     */
    public var animationSpeed: Float = 0f

    /**
     * The distance, in points, below which [falloff] stops strengthening the field further,
     * avoiding a singularity at the field's own position. Defaults to Apple's `0.0045776367`.
     */
    public var minimumRadius: Float = DEFAULT_MINIMUM_RADIUS

    /** Whether this field currently affects bodies at all. Defaults to `true`. */
    public var isEnabled: Boolean = true

    /**
     * The area, in this node's coordinates (its scale and rotation included), where this field
     * acts: a body or particle feels it only while its position is in the region. `null`, the
     * default, acts everywhere, as on Apple. See [SKRegion].
     *
     * @since 0.5.0
     */
    public var region: SKRegion? = null

    /**
     * When `true`, a body or particle this field acts on feels no other field, as on Apple
     * (recorded on iOS/tvOS simulators, since 0.5.0). The field shuts the others out only where
     * it acts — inside its [region], on bodies its [categoryBitMask] matches, and while it
     * [isEnabled] — whatever its [strength], `0` included. When several exclusive fields act on
     * the same body, only the one that joined the scene first does: added earliest, by itself or
     * with an ancestor, whatever its place among its siblings. Defaults to `false`.
     */
    public var isExclusive: Boolean = false

    /** Which [SKPhysicsBody.fieldBitMask] categories this field affects. Defaults to all bits set, matching Apple. */
    public var categoryBitMask: Int = -1

    /**
     * The acceleration [linearGravityField] applies (in meters per second squared, multiplied by
     * [strength] and *not* normalized, as on Apple — turned with this node's rotation in the
     * scene, its parents' included) or the velocity [velocityField] sets, in meters per second. A
     * velocity field made with a texture has `Float.MAX_VALUE` on both axes, as on Apple, which
     * sets no velocity of its own.
     * Unused by the other kinds.
     */
    public var direction: Vector2 = Vector2.Zero

    /** What [texture] was set to, whatever this field's kind. */
    internal var storedTexture: SKTexture? = null

    /**
     * The texture a velocity field reads its velocities from — see `velocityField(texture)`.
     * Setting one on any velocity field makes it read the texture instead of [direction]. As on
     * Apple (recorded on iOS/tvOS simulators), it reads back `null` on a velocity field, and a
     * copy of a velocity field doesn't keep it; on other kinds it's kept, and unused.
     *
     * @since 0.5.0
     */
    public var texture: SKTexture?
        get() = if (kind == SKFieldKind.Velocity) null else storedTexture
        set(value) {
            storedTexture = value
        }

    override fun copy(): SKFieldNode = copyInto(SKFieldNode(kind, evaluator))

    override fun copyState(target: SKNode) {
        super.copyState(target)
        if (target !is SKFieldNode) return
        target.strength = strength
        target.falloff = falloff
        target.minimumRadius = minimumRadius
        target.isEnabled = isEnabled
        target.isExclusive = isExclusive
        target.region = region
        target.categoryBitMask = categoryBitMask
        target.direction = direction
        if (kind != SKFieldKind.Velocity) target.storedTexture = storedTexture
        target.smoothness = smoothness
        target.animationSpeed = animationSpeed
    }

    public companion object {
        /** Apple's default [minimumRadius], in points. */
        private const val DEFAULT_MINIMUM_RADIUS = 0.0045776367f

        /** A field that accelerates bodies towards (or, with negative [strength], away from) this node's position. */
        public fun radialGravityField(): SKFieldNode = SKFieldNode(SKFieldKind.RadialGravity)

        /**
         * A field that accelerates every affected body by [direction] (meters per second squared),
         * scaled by [strength] — like a local, opt-in addition to [SKPhysicsWorld.gravity].
         */
        public fun linearGravityField(direction: Vector2): SKFieldNode =
            SKFieldNode(SKFieldKind.LinearGravity).apply { this.direction = direction }

        /**
         * A field that slows bodies like air or fluid resistance. On a physics body it pushes
         * against the velocity with a force of [strength] newtons per (meter per second) squared,
         * so a lighter or faster body slows more, as on Apple. Too strong a drag for the body's
         * mass and speed overshoots and drives it to the speed cap instead, as Apple's does.
         * Particles slow by `strength × velocity`. See `docs/API_COMPATIBILITY.md`.
         */
        public fun dragField(): SKFieldNode = SKFieldNode(SKFieldKind.Drag)

        /**
         * A field that sets every affected body's velocity to [vector], in meters per second
         * (150 points per second each), rather than applying a force. As on Apple, its
         * [strength], [falloff], rotation and scale change nothing.
         */
        public fun velocityField(vector: Vector2): SKFieldNode =
            SKFieldNode(SKFieldKind.Velocity).apply { direction = vector }

        /**
         * A velocity field that sets each affected body's velocity from [texture] — Apple's
         * `velocityField(with:)`, acting as Apple's does (recorded on iOS/tvOS simulators). The
         * texture is a table indexed by the body's own velocity, not its position: with that
         * velocity `v` in meters per second, turned by the field's rotation, the texel read is
         * column `width / 2 + v.x × width` and row `height / 2 + v.y × height` counted from the
         * top, each truncated towards zero (`width / 2` and `height / 2` in whole pixels). A
         * texel's red and green bytes `c` stand for `(c − 127) / 127` meters per second, times its
         * alpha over 255. The body's velocity is set to that times
         * `(strength × √|xScale × yScale| / d^falloff)²`, `d` measured as for the other fields;
         * a velocity that reads outside the texture stops the body. The velocity read is the
         * body's at the start of the step, and gravity isn't added to the one set.
         *
         * @since 0.5.0
         */
        public fun velocityField(texture: SKTexture): SKFieldNode =
            SKFieldNode(SKFieldKind.Velocity).apply {
                direction = TEXTURE_FIELD_DIRECTION
                storedTexture = texture
            }

        /** The [direction] of a velocity field made with a texture, as on Apple. */
        internal val TEXTURE_FIELD_DIRECTION = Vector2(Float.MAX_VALUE, Float.MAX_VALUE)

        /**
         * A field that pulls bodies towards this node like a spring: `strength × d` newtons at `d`
         * meters (with the default [falloff] of `-1`), so a lighter body swings faster.
         */
        public fun springField(): SKFieldNode = SKFieldNode(SKFieldKind.Spring)

        /**
         * A field that pushes charged bodies away from this node (and pulls oppositely charged
         * ones): `strength × charge / d` newtons with the default [falloff] of `1`. An uncharged
         * body feels nothing. See [SKPhysicsBody.charge].
         */
        public fun electricField(): SKFieldNode = SKFieldNode(SKFieldKind.Electric)

        /**
         * A field that pushes moving bodies sideways: `velocity × B` newtons, with velocity in
         * meters per second and `B` being `strength / d` (default [falloff] `1`) out of the screen,
         * so a body moving up is pushed right. As on Apple (recorded on iOS/tvOS simulators), the
         * body's charge only switches it on: any nonzero charge, of either sign, feels the same
         * force, and an uncharged body none.
         */
        public fun magneticField(): SKFieldNode = SKFieldNode(SKFieldKind.Magnetic)

        /**
         * A field that pushes bodies around this node, counterclockwise for a positive [strength],
         * at right angles to the line from it, whatever their velocity. As on Apple (recorded on
         * iOS/tvOS simulators), the push is `strength / mass` newtons — so a body accelerates by
         * `strength / mass²` — and nothing while `|strength × mass|` is below 2⁻¹⁵.
         */
        public fun vortexField(): SKFieldNode = SKFieldNode(SKFieldKind.Vortex)

        /**
         * A field that pushes bodies with a force that varies smoothly from place to place, by up
         * to about [strength] newtons, and changes over time at [animationSpeed]. The noise is
         * this port's own, not Apple's; see `docs/API_COMPATIBILITY.md`.
         */
        public fun noiseField(
            smoothness: Float,
            animationSpeed: Float,
        ): SKFieldNode =
            SKFieldNode(SKFieldKind.Noise).apply {
                this.smoothness = smoothness
                this.animationSpeed = animationSpeed
            }

        /**
         * A field like [noiseField] whose push is an acceleration growing with the square of a
         * body's speed, whatever its mass, as Apple's is; a body at rest feels nothing.
         */
        public fun turbulenceField(
            smoothness: Float,
            animationSpeed: Float,
        ): SKFieldNode =
            SKFieldNode(SKFieldKind.Turbulence).apply {
                this.smoothness = smoothness
                this.animationSpeed = animationSpeed
            }

        /**
         * A field whose force [evaluator] works out, in newtons along the scene's axes, for each
         * body it affects every physics step. See [SKFieldForceEvaluator] for what it's given.
         */
        public fun customField(evaluator: SKFieldForceEvaluator): SKFieldNode =
            SKFieldNode(SKFieldKind.Custom, evaluator)
    }
}

/**
 * Works out a [SKFieldNode.customField]'s force, in newtons along the scene's axes — Apple's
 * `SKFieldForceEvaluator`. It's given, as Apple's is (recorded on iOS/tvOS simulators):
 * - `position`: the body's position from the field node, in meters, turned by the field node's
 *   rotation in the scene (not undone: a field turned a quarter turn counterclockwise sees a body
 *   to its right as above it), with its scale left out;
 * - `velocity`: the body's velocity in meters per second, turned the same way;
 * - `mass` and `charge`: the body's;
 * - `time`: how long the world has simulated with bodies in it, in seconds. Apple documents this
 *   as the time step, but passes the running time.
 */
public typealias SKFieldForceEvaluator = (
    position: Vector2,
    velocity: Vector2,
    mass: Float,
    charge: Float,
    time: Double,
) -> Vector2

/** Which built-in behavior an [SKFieldNode] instance was configured with — not part of the public API. */
internal enum class SKFieldKind(
    val defaultFalloff: Float = 0f,
) {
    RadialGravity(defaultFalloff = 2f),
    LinearGravity,
    Drag,
    Velocity,
    Spring(defaultFalloff = -1f),
    Electric(defaultFalloff = 1f),
    Magnetic(defaultFalloff = 1f),
    Vortex,
    Noise,
    Turbulence,
    Custom,
}
