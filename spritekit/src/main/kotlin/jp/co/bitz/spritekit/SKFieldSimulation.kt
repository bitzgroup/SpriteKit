package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Floor for a field's effective distance in [falloffScale], avoiding a literal division by zero at
 * the field's own position when [SKFieldNode.minimumRadius] is `0`.
 */
private const val MINIMUM_FIELD_DISTANCE = 1e-6f

/** Below this `|strength × mass|` (2⁻¹⁵), a vortex field leaves a body alone, as Apple's does. */
private const val VORTEX_CUTOFF = 1f / 32768f

/**
 * An enabled [SKFieldNode] and where it is in [scene]: its position, its rotation and its
 * [scale] (its own `xScale`/`yScale` times its parents'). Without a [scene], its region is taken
 * as unturned and unscaled around [position].
 */
internal class SKFieldPlacement(
    val field: SKFieldNode,
    val position: Vector2,
    val rotation: Float,
    val scene: SKNode? = null,
    val scale: Vector2 = Vector2(1f, 1f),
) {
    /** How much the field's [scale] multiplies its strength: `√|xScale × yScale|`, as on Apple. */
    val strengthScale: Float get() = sqrt(abs(scale.x * scale.y))

    /**
     * [offset], in scene axes, divided by the field's [scale] along each axis -- `0` along an axis
     * scaled to nothing, where the field is too ([strengthScale] is `0`).
     */
    fun unscaled(offset: Vector2): Vector2 =
        Vector2(if (scale.x == 0f) 0f else offset.x / scale.x, if (scale.y == 0f) 0f else offset.y / scale.y)

    /** Whether [point], in the scene, is in the field's [SKFieldNode.region]. */
    fun covers(point: Vector2): Boolean {
        val region = field.region ?: return true
        val local = if (scene == null) point - position else field.convertFrom(point, scene)
        return region.contains(local)
    }
}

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
 * Every enabled [SKFieldNode] in [scene] and where it is, in the order they joined the scene --
 * shared by [applyFieldForces], [SKPhysicsWorld.sampleFields] and [SKEmitterNode]'s own particle
 * forces.
 */
internal fun enabledFieldNodes(scene: SKScene): List<SKFieldPlacement> =
    collectFieldNodes(scene).filter { it.isEnabled }.sortedBy { joinOrder(it, scene) }.map { field ->
        val origin = field.convertTo(Vector2.Zero, scene)
        val axis = field.convertTo(Vector2(1f, 0f), scene) - origin
        SKFieldPlacement(field, origin, atan2(axis.y, axis.x), scene, accumulatedScale(field, scene))
    }

/** [node]'s `xScale`/`yScale` times every ancestor's below [scene]. */
private fun accumulatedScale(
    node: SKNode,
    scene: SKScene,
): Vector2 =
    generateSequence(node) { it.parent }
        .takeWhile { it !== scene }
        .fold(Vector2(1f, 1f)) { scale, ancestor -> Vector2(scale.x * ancestor.xScale, scale.y * ancestor.yScale) }

/**
 * When [node] joined [scene]: the latest [SKNode.attachOrder] on its way up, since the last link
 * made is the one that brought it in.
 */
private fun joinOrder(
    node: SKNode,
    scene: SKScene,
): Long = generateSequence(node) { it.parent }.takeWhile { it !== scene }.maxOf { it.attachOrder }

internal fun fieldAffects(
    field: SKFieldNode,
    fieldBitMask: Int,
): Boolean = (field.categoryBitMask and fieldBitMask) != 0

/**
 * The fields of [fields] that act on something at [position] in the scene with [fieldBitMask]:
 * the ones whose category and region take it in, or, if any of those is exclusive, only the first
 * such exclusive one, as on Apple.
 */
internal fun fieldsActingAt(
    fields: List<SKFieldPlacement>,
    position: Vector2,
    fieldBitMask: Int,
): List<SKFieldPlacement> {
    val acting = fields.filter { fieldAffects(it.field, fieldBitMask) && it.covers(position) }
    val exclusive = acting.firstOrNull { it.field.isExclusive } ?: return acting
    return listOf(exclusive)
}

/**
 * Applies every enabled [SKFieldNode] in [scene] to every matching body in [bodies]' velocity for
 * this step -- called once per substep, after gravity/force integration. Each force field
 * accelerates a body by its force divided by the body's mass; a [SKFieldKind.Velocity] field then
 * sets the velocity directly, since Apple documents that kind as setting velocity rather than
 * accelerating it. A texture-driven one reads the body's [stepStartVelocity], its velocity before
 * gravity, as Apple's does.
 */
internal fun applyFieldForces(
    scene: SKScene,
    bodies: List<SKPhysicsEntry>,
    dt: Float,
    stepStartVelocity: (SKPhysicsBody) -> Vector2 = { it.velocity },
) {
    val fields = enabledFieldNodes(scene)
    if (fields.isEmpty()) return

    val time = scene.physicsWorld.simulatedTime
    for (entry in bodies) {
        val body = entry.body
        if (!body.isDynamic || body.mass <= 0f) continue
        val subject = SKFieldSubject(entry.node.convertTo(Vector2.Zero, scene), body.velocity, body.mass, body.charge)
        val (velocityFields, forceFields) =
            fieldsActingAt(
                fields,
                subject.position,
                body.fieldBitMask,
            ).partition { it.field.kind == SKFieldKind.Velocity }
        for (placement in forceFields) {
            val force = fieldForce(placement, subject, time)
            body.velocity += force * (POINTS_PER_METER / body.mass * dt)
        }
        for (placement in velocityFields) {
            val start = SKFieldSubject(subject.position, stepStartVelocity(body))
            fieldOverrideVelocity(placement, start)?.let { body.velocity = it }
        }
    }
}

/**
 * The force, in newtons, [placement]'s field puts on [subject], as Apple's fields do (recorded on
 * iOS/tvOS simulators); [time] is how long the world has simulated. Velocity fields, which set a
 * velocity instead, put none.
 *
 * The field's scale makes it `√|xScale × yScale|` times stronger, and the distance and direction
 * it acts on are [subject]'s offset divided by the scale: along the scene's axes for the kinds
 * that act along that offset, after turning it by the field's rotation for noise, turbulence and
 * custom fields. A custom field's own force isn't scaled.
 */
internal fun fieldForce(
    placement: SKFieldPlacement,
    subject: SKFieldSubject,
    time: Double,
): Vector2 {
    val field = placement.field
    val sceneOffset = (subject.position - placement.position) * (1f / POINTS_PER_METER)
    val offset = placement.unscaled(sceneOffset)
    val turnedOffset = placement.unscaled(sceneOffset.rotated(placement.rotation))
    val distance = offset.length()
    val away = if (distance == 0f) Vector2.Zero else offset * (1f / distance)
    val velocity = subject.velocity * (1f / POINTS_PER_METER)
    val strength =
        field.strength * placement.strengthScale * falloffScale(field, distance * POINTS_PER_METER)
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
        SKFieldKind.Noise -> fieldNoise(field, turnedOffset, time) * strength
        SKFieldKind.Turbulence ->
            fieldNoise(field, turnedOffset, time) * (strength * velocity.lengthSquared() * subject.mass)
        SKFieldKind.Custom -> customForce(placement, turnedOffset, velocity, subject, time)
    }
}

/**
 * A custom field's force: its evaluator's answer for [subject], given its [offset] from the field
 * (already turned and unscaled) and [velocity] in meters, turned by the field's rotation, as
 * Apple's are.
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
        offset,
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

/**
 * The velocity, in points per second, a [SKFieldKind.Velocity] field sets [subject] to, or `null`
 * if it sets none, as Apple's does (recorded on iOS/tvOS simulators). Without a texture, it's the
 * field's [SKFieldNode.direction] in meters per second, whatever the field's strength, falloff,
 * rotation or scale -- none for a field made with a texture since taken away. With one, see
 * [SKFieldNode.velocityField]'s texture variant.
 */
internal fun fieldOverrideVelocity(
    placement: SKFieldPlacement,
    subject: SKFieldSubject,
): Vector2? {
    val field = placement.field
    val texture =
        field.storedTexture
            ?: return field.direction.takeIf { it != SKFieldNode.TEXTURE_FIELD_DIRECTION }?.times(POINTS_PER_METER)
    return textureFieldVelocity(placement, subject, texture.fieldPixels())
}

/**
 * The velocity, in points per second, [placement]'s field sets [subject] to from [pixels], its
 * texture's -- see [SKFieldNode.velocityField]'s texture variant.
 */
internal fun textureFieldVelocity(
    placement: SKFieldPlacement,
    subject: SKFieldSubject,
    pixels: SKTexturePixels,
): Vector2 {
    val field = placement.field
    val turned = (subject.velocity * (1f / POINTS_PER_METER)).rotated(placement.rotation)
    val offset = placement.unscaled((subject.position - placement.position) * (1f / POINTS_PER_METER))
    val gain = field.strength * placement.strengthScale * falloffScale(field, offset.length() * POINTS_PER_METER)
    return pixels.lookUp(turned) * (POINTS_PER_METER * gain * gain)
}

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

/** This vector turned counterclockwise by [angle] radians. */
internal fun Vector2.rotated(angle: Float): Vector2 {
    if (angle == 0f) return this
    val c = cos(angle)
    val s = sin(angle)
    return Vector2(x * c - y * s, x * s + y * c)
}
