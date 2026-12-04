package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A field node's scale against Apple's, recorded on iOS/tvOS simulators (tic-tac-toe's
 * `SKFieldScaleParityTests`): `√|xScale × yScale|` times the strength, and distances divided by
 * the scale.
 */
class SKFieldScaleTest {
    private val dt = 1f / 120f
    private val root2 = sqrt(2f)

    /** This field with the scale [x], [y] and the rotation [rotation]. */
    private fun SKFieldNode.scaled(
        x: Float,
        y: Float,
        rotation: Float = 0f,
    ): SKFieldNode =
        also {
            it.xScale = x
            it.yScale = y
            it.zRotation = rotation
        }

    /** The acceleration (points/s²) one step of [field], at (200, 200), gives a body of radius 10 at [at]. */
    private fun acceleration(
        field: SKFieldNode,
        at: Vector2 = Vector2(260f, 200f),
        velocity: Vector2 = Vector2.Zero,
        charge: Float = 0f,
    ): Vector2 {
        val scene = SKScene(Vector2(400f, 400f))
        field.position = Vector2(200f, 200f)
        scene.addChild(field)
        return push(scene, at, velocity, charge)
    }

    private fun push(
        scene: SKScene,
        at: Vector2,
        velocity: Vector2 = Vector2.Zero,
        charge: Float = 0f,
    ): Vector2 {
        val body =
            SKPhysicsBody.circleOfRadius(10f).also {
                it.charge = charge
                it.velocity = velocity
            }
        val node = SKNode().also { it.position = at }
        node.physicsBody = body
        scene.addChild(node)
        applyFieldForces(scene, listOf(SKPhysicsEntry(node, body)), dt)
        return (body.velocity - velocity) * (1f / dt)
    }

    private fun radial(falloff: Float = 2f): SKFieldNode =
        SKFieldNode.radialGravityField().also {
            it.strength = 1f
            it.falloff = falloff
        }

    private fun assertVector(
        x: Float,
        y: Float,
        actual: Vector2,
        tolerance: Float = 0.01f,
    ) {
        assertTrue(abs(actual.x - x) <= tolerance && abs(actual.y - y) <= tolerance, "expected ($x, $y), was $actual")
    }

    @Test
    fun `a scaled radial field measures distance in its own units`() {
        assertVector(-937.5f, 0f, acceleration(radial()))
        assertVector(-7500f, 0f, acceleration(radial().scaled(2f, 2f)), 0.1f)
        assertVector(-117.1875f, 0f, acceleration(radial().scaled(0.5f, 0.5f)))
        assertVector(-3750f * root2, 0f, acceleration(radial().scaled(2f, 1f)), 0.1f)
        assertVector(-937.5f * root2, 0f, acceleration(radial().scaled(1f, 2f)), 0.1f)
        assertVector(937.5f, 0f, acceleration(radial().scaled(-1f, 1f)))
        assertVector(-150f, 0f, acceleration(radial(0f)))
        assertVector(-300f, 0f, acceleration(radial(0f).scaled(2f, 2f)))
    }

    @Test
    fun `a radial field's direction is the scaled offset, unturned`() {
        val at = Vector2(260f, 230f)
        assertVector(-134.1641f, -67.0821f, acceleration(radial(0f), at = at))
        assertVector(-150f, -150f, acceleration(radial(0f).scaled(2f, 1f), at = at))
        assertVector(-205.7983f, -51.4496f, acceleration(radial(0f).scaled(1f, 2f), at = at))
        assertVector(134.1641f, -67.0821f, acceleration(radial(0f).scaled(-1f, 1f), at = at))
        assertVector(-134.1641f, -67.0821f, acceleration(radial(0f).scaled(1f, 1f, (PI / 2).toFloat()), at = at))
        assertVector(-150f, -150f, acceleration(radial(0f).scaled(2f, 1f, 0.3f), at = at))
    }

    @Test
    fun `minimum radius applies to the scaled distance`() {
        fun field() = radial().also { it.minimumRadius = 100f }
        assertVector(-337.5f, 0f, acceleration(field()))
        assertVector(-675f, 0f, acceleration(field().scaled(2f, 2f)))
        assertVector(-117.1875f, 0f, acceleration(field().scaled(0.5f, 0.5f)))
    }

    @Test
    fun `a linear field is stronger but points the same way`() {
        fun linear(falloff: Float) =
            SKFieldNode.linearGravityField(Vector2(1f, 0f)).also {
                it.strength = 1f
                it.falloff = falloff
            }
        assertVector(150f * root2, 0f, acceleration(linear(0f).scaled(2f, 1f)))
        assertVector(150f * root2 * cos(0.3f), 150f * root2 * sin(0.3f), acceleration(linear(0f).scaled(2f, 1f, 0.3f)))
        assertVector(375f, 0f, acceleration(linear(1f)))
        assertVector(1500f, 0f, acceleration(linear(1f).scaled(2f, 2f)), 0.1f)
        assertVector(750f * root2, 0f, acceleration(linear(1f).scaled(2f, 1f)), 0.1f)
        assertVector(375f * root2, 0f, acceleration(linear(1f).scaled(1f, 2f)))
    }

    @Test
    fun `a uniformly scaled spring is unchanged`() {
        val one = acceleration(SKFieldNode.springField())
        assertVector(one.x, one.y, acceleration(SKFieldNode.springField().scaled(2f, 2f)), 0.1f)
        assertVector(one.x, one.y, acceleration(SKFieldNode.springField().scaled(0.5f, 0.5f)), 0.1f)
        assertVector(one.x / root2, 0f, acceleration(SKFieldNode.springField().scaled(2f, 1f)), 0.1f)
        assertVector(one.x * root2, 0f, acceleration(SKFieldNode.springField().scaled(1f, 2f)), 0.1f)
    }

    @Test
    fun `the other force fields scale the same way`() {
        val electric = acceleration(SKFieldNode.electricField(), charge = 1f)
        assertVector(electric.x * 4f, 0f, acceleration(SKFieldNode.electricField().scaled(2f, 2f), charge = 1f), 1f)
        assertVector(-electric.x, 0f, acceleration(SKFieldNode.electricField().scaled(-1f, 1f), charge = 1f), 0.1f)
        val up = Vector2(0f, 100f)
        val magnetic = acceleration(SKFieldNode.magneticField(), velocity = up, charge = 1f)
        assertVector(
            magnetic.x * 2f * root2,
            0f,
            acceleration(SKFieldNode.magneticField().scaled(2f, 1f), velocity = up, charge = 1f),
            1f,
        )
        assertVector(
            magnetic.x,
            0f,
            acceleration(SKFieldNode.magneticField().scaled(-1f, 1f), velocity = up, charge = 1f),
            0.1f,
        )

        fun vortex() = SKFieldNode.vortexField().also { it.strength = 0.01f }
        val at = Vector2(260f, 230f)
        val turning = acceleration(vortex(), at = at)
        assertEquals(-2f, turning.y / turning.x, 1e-4f)
        val wide = acceleration(vortex().scaled(2f, 1f), at = at)
        assertEquals(-1f, wide.y / wide.x, 1e-4f)
        assertEquals(hypot(turning.x, turning.y) * root2, hypot(wide.x, wide.y), 0.5f)
        assertVector(turning.x, -turning.y, acceleration(vortex().scaled(-1f, 1f), at = at), 0.1f)

        fun drag() =
            SKFieldNode.dragField().also {
                it.strength = 0.01f
                it.falloff = 1f
            }
        val right = Vector2(100f, 0f)
        val dragged = acceleration(drag(), velocity = right)
        assertVector(dragged.x * 4f, 0f, acceleration(drag().scaled(2f, 2f), velocity = right))
        assertVector(dragged.x * 2f * root2, 0f, acceleration(drag().scaled(2f, 1f), velocity = right))
    }

    @Test
    fun `a noise field is sampled in its own coordinates`() {
        fun noise() = SKFieldNode.noiseField(0.5f, 0f).also { it.strength = 1f }
        val local = acceleration(noise(), at = Vector2(245f, 215f))
        assertVector(local.x * 2f, local.y * 2f, acceleration(noise().scaled(2f, 2f), at = Vector2(290f, 230f)), 0.1f)
        val turnedLocal = acceleration(noise(), at = Vector2(185f, 260f))
        val turned = acceleration(noise().scaled(2f, 1f, (PI / 2).toFloat()), at = Vector2(260f, 230f))
        assertVector(turnedLocal.x * root2, turnedLocal.y * root2, turned, 0.1f)
    }

    @Test
    fun `a custom field gets the offset in its own units`() {
        val positions = mutableListOf<Vector2>()

        fun custom() =
            SKFieldNode.customField { position, _, _, _, _ ->
                positions += position
                Vector2(0.001f, 0f)
            }
        val one = acceleration(custom(), at = Vector2(260f, 230f))
        positions.clear()
        val wide = acceleration(custom().scaled(2f, 1f, 0.3f), at = Vector2(260f, 230f))
        assertVector(one.x, one.y, wide, 1e-3f)
        assertEquals((0.4f * cos(0.3f) - 0.2f * sin(0.3f)) / 2f, positions[0].x, 1e-5f)
        assertEquals(0.4f * sin(0.3f) + 0.2f * cos(0.3f), positions[0].y, 1e-5f)
    }

    @Test
    fun `parents' scales count`() {
        val scene = SKScene(Vector2(400f, 400f))
        val holder =
            SKNode().also {
                it.xScale = 2f
                it.position = Vector2(200f, 200f)
            }
        scene.addChild(holder)
        holder.addChild(radial().also { it.yScale = 2f })
        assertEquals(-7500f, push(scene, Vector2(260f, 200f)).x, 0.1f)
    }

    @Test
    fun `a velocity field ignores its scale and strength`() {
        val configurations: List<(SKFieldNode) -> Unit> =
            listOf(
                {},
                { it.setScale(2f) },
                { it.xScale = -1f },
                { it.zRotation = (PI / 2).toFloat() },
                { it.strength = 0f },
                { it.strength = 5f },
                { it.strength = -1f },
                { it.falloff = 2f },
            )
        for (configure in configurations) {
            val scene = SKScene(Vector2(400f, 400f))
            val field = SKFieldNode.velocityField(Vector2(3f, 1f)).also { it.position = Vector2(200f, 200f) }
            configure(field)
            scene.addChild(field)
            val body = SKPhysicsBody.circleOfRadius(10f).also { it.velocity = Vector2(0f, 20f) }
            val node = SKNode().also { it.position = Vector2(260f, 200f) }
            node.physicsBody = body
            scene.addChild(node)
            applyFieldForces(scene, listOf(SKPhysicsEntry(node, body)), dt)
            assertVector(450f, 150f, body.velocity, 1e-3f)
        }
    }
}
