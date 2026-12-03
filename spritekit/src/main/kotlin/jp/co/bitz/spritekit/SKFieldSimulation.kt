package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Floor for a field's effective distance in [falloffScale], avoiding a literal division by zero at
 * the field's own position when [SKFieldNode.minimumRadius] is `0`.
 */
private const val MINIMUM_FIELD_DISTANCE = 1e-6f

/** Below this `|strength × mass|` (2⁻¹⁵), a vortex field leaves a body alone, as Apple's does. */
private const val VORTEX_CUTOFF = 1f / 32768f

/** An enabled [SKFieldNode] and where it is in the scene: its position and its rotation. */
internal class SKFieldPlacement(
    val field: SKFieldNode,
    val position: Vector2,
    val rotation: Float,
)

/**
 * What a field acts on: a physics body, a particle (as a body of 1 kg with a charge of 1), or the
 * point [SKPhysicsWorld.sampleFields] samples. [position] is in scene points; [velocity] in
 * points per second.
 */
internal class SKFieldSubject(
    val position: Vector2,
    val velocity: Vector2,
    val mass: Float = 1f,
    val charge: Float = 1f,
)

/**
 * Every [SKFieldNode] in [node]'s subtree, skipping [SKNode.isPaused] subtrees -- the same scope
 * the physics body/joint collectors use.
 */
private fun collectFieldNodes(
    node: SKNode,
    out: MutableList<SKFieldNode> = mutableListOf(),
): List<SKFieldNode> {
    if (node.isPaused) return out
    if (node is SKFieldNode) out += node
    for (child in node.children) collectFieldNodes(child, out)
    return out
}

/**
 * Every enabled [SKFieldNode] in [scene] and where it is -- shared by [applyFieldForces],
 * [SKPhysicsWorld.sampleFields] and [SKEmitterNode]'s own particle forces.
 */
internal fun enabledFieldNodes(scene: SKScene): List<SKFieldPlacement> =
    collectFieldNodes(scene).filter { it.isEnabled }.map { field ->
        val origin = field.convertTo(Vector2.Zero, scene)
        val axis = field.convertTo(Vector2(1f, 0f), scene) - origin
        SKFieldPlacement(field, origin, atan2(axis.y, axis.x))
    }

internal fun fieldAffects(
    field: SKFieldNode,
    fieldBitMask: Int,
): Boolean = (field.categoryBitMask and fieldBitMask) != 0

/**
 * Applies every enabled [SKFieldNode] in [scene] to every matching body in [bodies]' velocity for
 * this step -- called once per substep, alongside gravity/force integration. Each force field
 * accelerates a body by its force divided by the body's mass; a [SKFieldKind.Velocity] field then
 * sets the velocity directly, since Apple documents that kind as setting velocity rather than
 * accelerating it.
 */
internal fun applyFieldForces(
    scene: SKScene,
    bodies: List<SKPhysicsEntry>,
    dt: Float,
) {
    val fields = enabledFieldNodes(scene)
    if (fields.isEmpty()) return

    val time = scene.physicsWorld.simulatedTime
    val (velocityFields, forceFields) = fields.partition { it.field.kind == SKFieldKind.Velocity }
    for (entry in bodies) {
        val body = entry.body
        if (!body.isDynamic || body.mass <= 0f) continue
        val subject = SKFieldSubject(entry.node.convertTo(Vector2.Zero, scene), body.velocity, body.mass, body.charge)
        for (placement in forceFields) {
            if (!fieldAffects(placement.field, body.fieldBitMask)) continue
            val force = fieldForce(placement, subject, time)
            body.velocity += force * (POINTS_PER_METER / body.mass * dt)
        }
        for (placement in velocityFields) {
            if (!fieldAffects(placement.field, body.fieldBitMask)) continue
            body.velocity = fieldOverrideVelocity(placement.field)
        }
    }
}

/**
 * The force, in newtons, [placement]'s field puts on [subject], as Apple's fields do (recorded on
 * iOS/tvOS simulators); [time] is how long the world has simulated. Velocity fields, which set a
 * velocity instead, put none.
 */
internal fun fieldForce(
    placement: SKFieldPlacement,
    subject: SKFieldSubject,
    time: Double,
): Vector2 {
    val field = placement.field
    val offset = (subject.position - placement.position) * (1f / POINTS_PER_METER)
    val distance = offset.length()
    val away = if (distance == 0f) Vector2.Zero else offset * (1f / distance)
    val velocity = subject.velocity * (1f / POINTS_PER_METER)
    val strength = field.strength * falloffScale(field, distance * POINTS_PER_METER)
    return when (field.kind) {
        SKFieldKind.RadialGravity -> away * (-strength * subject.mass)
        SKFieldKind.LinearGravity -> field.direction.rotated(placement.rotation) * (strength * subject.mass)
        SKFieldKind.Drag -> velocity * (-strength * velocity.length())
        SKFieldKind.Velocity -> Vector2.Zero
        SKFieldKind.Spring -> away * -strength
        SKFieldKind.Electric -> away * (strength * subject.charge)
        SKFieldKind.Magnetic ->
            if (subject.charge == 0f) Vector2.Zero else Vector2(velocity.y, -velocity.x) * strength
        SKFieldKind.Vortex -> vortexForce(field, away, strength, subject.mass)
        SKFieldKind.Noise -> fieldNoise(field, offset, time) * strength
        SKFieldKind.Turbulence ->
            fieldNoise(field, offset, time) * (strength * velocity.lengthSquared() * subject.mass)
        SKFieldKind.Custom -> customForce(placement, offset, velocity, subject, time)
    }
}

/**
 * A custom field's force: its evaluator's answer for [subject], given its [offset] from the field
 * and [velocity] in meters, both turned by the field's rotation, as Apple's are.
 */
private fun customForce(
    placement: SKFieldPlacement,
    offset: Vector2,
    velocity: Vector2,
    subject: SKFieldSubject,
    time: Double,
): Vector2 {
    val evaluator = placement.field.evaluator ?: return Vector2.Zero
    return evaluator(
        offset.rotated(placement.rotation),
        velocity.rotated(placement.rotation),
        subject.mass,
        subject.charge,
        time,
    )
}

/**
 * A vortex's push on a body of [mass] in the direction [away] from the field: `strength / mass`
 * newtons counterclockwise, or nothing while `|strength × mass|` is under [VORTEX_CUTOFF].
 */
private fun vortexForce(
    field: SKFieldNode,
    away: Vector2,
    strength: Float,
    mass: Float,
): Vector2 =
    if (abs(field.strength * mass) < VORTEX_CUTOFF) {
        Vector2.Zero
    } else {
        Vector2(-away.y, away.x) * (strength / mass)
    }

/**
 * The acceleration, in points per second squared, [placement]'s field gives a particle at
 * [worldPosition] moving at [velocity] -- as it would a body of 1 kg with a charge of 1, except
 * for drag, which slows particles by `strength × velocity`. Zero for a [SKFieldKind.Velocity]
 * field, which overrides velocity directly instead -- see [fieldOverrideVelocity].
 */
internal fun particleFieldAcceleration(
    placement: SKFieldPlacement,
    worldPosition: Vector2,
    velocity: Vector2,
    time: Double,
): Vector2 =
    if (placement.field.kind == SKFieldKind.Drag) {
        velocity * -placement.field.strength
    } else {
        fieldForce(placement, SKFieldSubject(worldPosition, velocity), time) * POINTS_PER_METER
    }

/** The velocity a [SKFieldKind.Velocity] field drives an affected body/particle directly towards. */
internal fun fieldOverrideVelocity(field: SKFieldNode): Vector2 = field.direction * field.strength

/**
 * How much [field]'s [SKFieldNode.falloff] weakens it at [distance] points from the field node, as
 * Apple's SpriteKit does (recorded on iOS/tvOS simulators): the distance — never less than
 * [SKFieldNode.minimumRadius] — is measured in meters of [POINTS_PER_METER] points and raised to
 * the `falloff` power, so a field has its full strength one meter (150 points) away. Custom fields
 * ignore it.
 */
private fun falloffScale(
    field: SKFieldNode,
    distance: Float,
): Float {
    if (field.falloff == 0f || field.kind == SKFieldKind.Custom) return 1f
    val meters = maxOf(distance, field.minimumRadius, MINIMUM_FIELD_DISTANCE) / POINTS_PER_METER
    return 1f / meters.pow(field.falloff)
}

private fun Vector2.rotated(angle: Float): Vector2 {
    if (angle == 0f) return this
    val c = cos(angle)
    val s = sin(angle)
    return Vector2(x * c - y * s, x * s + y * c)
}
