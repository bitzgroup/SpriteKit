package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The field kinds beyond gravity, drag and velocity, and [SKPhysicsWorld.sampleFields], against
 * Apple's, recorded on iOS/tvOS simulators (tic-tac-toe's `SKFieldKindsParityTests`). Fields
 * work in meters (150 points): a force in newtons accelerates a body by force / mass.
 */
class SKFieldKindsTest {
    private val dt = 1f / 120f

    /** π r² square meters: the mass of a circle body of [radius] points. */
    private fun mass(radius: Float): Float = (PI * (radius / 150f) * (radius / 150f)).toFloat()

    /** The acceleration (points/s²) one step of [field] at (200, 200) gives a body at [at]. */
    private fun acceleration(
        field: SKFieldNode,
        at: Vector2 = Vector2(300f, 200f),
        radius: Float = 10f,
        charge: Float = 0f,
        velocity: Vector2 = Vector2.Zero,
    ): Vector2 {
        val scene = SKScene(Vector2(400f, 400f))
        if (field.parent == null) {
            field.position = Vector2(200f, 200f)
            scene.addChild(field)
        } else {
            scene.addChild(field.parent!!)
        }
        val body =
            SKPhysicsBody.circleOfRadius(radius).also {
                it.charge = charge
                it.velocity = velocity
            }
        val node = SKNode().also { it.position = at }
        node.physicsBody = body
        scene.addChild(node)
        applyFieldForces(scene, listOf(SKPhysicsEntry(node, body)), dt)
        return (body.velocity - velocity) * (1f / dt)
    }

    private fun weak(
        field: SKFieldNode,
        strength: Float = 0.001f,
    ): SKFieldNode = field.also { it.strength = strength }

    private fun assertVector(
        x: Float,
        y: Float,
        actual: Vector2,
        tolerance: Float = 1e-3f,
    ) {
        assertTrue(abs(actual.x - x) <= tolerance && abs(actual.y - y) <= tolerance, "expected ($x, $y), was $actual")
    }

    @Test
    fun `fields start with Apple's defaults`() {
        assertEquals(-1f, SKFieldNode.springField().falloff)
        assertEquals(1f, SKFieldNode.electricField().falloff)
        assertEquals(1f, SKFieldNode.magneticField().falloff)
        assertEquals(0f, SKFieldNode.vortexField().falloff)
        assertEquals(0f, SKFieldNode.customField { _, _, _, _, _ -> Vector2.Zero }.falloff)
        val noise = SKFieldNode.noiseField(smoothness = 0.3f, animationSpeed = 2f)
        assertEquals(0f, noise.falloff)
        assertEquals(0.3f, noise.smoothness)
        assertEquals(2f, noise.animationSpeed)
        val turbulence = SKFieldNode.turbulenceField(smoothness = 3f, animationSpeed = -2f)
        assertEquals(3f, turbulence.smoothness)
        assertEquals(-2f, turbulence.animationSpeed)
        assertEquals(0f, SKFieldNode.radialGravityField().smoothness)
        assertEquals(0f, SKFieldNode.radialGravityField().animationSpeed)
    }

    @Test
    fun `a spring pulls in proportion to distance`() {
        assertVector(-0.001f * (2f / 3) / mass(10f) * 150, 0f, acceleration(weak(SKFieldNode.springField())))
        assertVector(
            -0.001f * (2f / 3) / mass(20f) * 150,
            0f,
            acceleration(weak(SKFieldNode.springField()), radius = 20f),
        )
        assertVector(
            -0.001f / mass(10f) * 150,
            0f,
            acceleration(weak(SKFieldNode.springField()), at = Vector2(350f, 200f)),
        )
    }

    @Test
    fun `an electric field acts on charge`() {
        val near = 0.001f / (2f / 3) / mass(10f) * 150
        assertVector(near, 0f, acceleration(weak(SKFieldNode.electricField()), charge = 1f))
        assertVector(-near, 0f, acceleration(weak(SKFieldNode.electricField()), charge = -1f))
        assertVector(near / 2, 0f, acceleration(weak(SKFieldNode.electricField()), charge = 0.5f))
        assertVector(0f, 0f, acceleration(weak(SKFieldNode.electricField())), tolerance = 0f)
    }

    @Test
    fun `a magnetic field pushes a moving charge sideways, whatever its charge`() {
        val up = Vector2(0f, 150f)
        val expected = 0.001f / (2f / 3) / mass(10f) * 150
        for (charge in listOf(1f, -1f, 0.5f, 2f)) {
            assertVector(expected, 0f, acceleration(weak(SKFieldNode.magneticField()), charge = charge, velocity = up))
        }
        assertVector(
            2 * expected,
            0f,
            acceleration(weak(SKFieldNode.magneticField()), charge = 1f, velocity = Vector2(0f, 300f)),
        )
        assertVector(
            0f,
            -expected,
            acceleration(weak(SKFieldNode.magneticField()), charge = 1f, velocity = Vector2(150f, 0f)),
        )
        assertVector(0f, 0f, acceleration(weak(SKFieldNode.magneticField()), velocity = up), tolerance = 0f)
    }

    @Test
    fun `a vortex turns bodies around at strength over mass squared`() {
        fun expected(
            strength: Float,
            radius: Float,
        ) = strength / (mass(radius) * mass(radius)) * 150
        assertVector(0f, expected(0.001f, 20f), acceleration(weak(SKFieldNode.vortexField()), radius = 20f), 0.01f)
        assertVector(
            0f,
            expected(0.001f, 20f),
            acceleration(weak(SKFieldNode.vortexField()), radius = 20f, velocity = Vector2(150f, 0f)),
            0.01f,
        )
        assertVector(
            0f,
            -expected(0.001f, 20f),
            acceleration(weak(SKFieldNode.vortexField(), -0.001f), radius = 20f),
            0.01f,
        )
        assertVector(
            -expected(0.001f, 20f),
            0f,
            acceleration(weak(SKFieldNode.vortexField()), at = Vector2(200f, 300f), radius = 20f),
            0.01f,
        )
        val fallingOff = weak(SKFieldNode.vortexField()).also { it.falloff = 1f }
        assertVector(
            0f,
            3 * expected(0.001f, 20f),
            acceleration(fallingOff, at = Vector2(250f, 200f), radius = 20f),
            0.05f,
        )
        // |strength × mass| below 2⁻¹⁵ does nothing.
        assertVector(0f, 0f, acceleration(weak(SKFieldNode.vortexField(), 0.00054f), radius = 20f), 0f)
        assertVector(0f, 0f, acceleration(weak(SKFieldNode.vortexField(), 0.0021f), radius = 10f), 0f)
        assertTrue(acceleration(weak(SKFieldNode.vortexField()), radius = 15f).y > 100f)
        assertTrue(acceleration(weak(SKFieldNode.vortexField(), 0.003f), radius = 10f).y > 1000f)
    }

    @Test
    fun `noise is a force and turbulence an acceleration growing with the square of the speed`() {
        val light = acceleration(weak(SKFieldNode.noiseField(0.5f, 0f), 0.01f))
        val heavy = acceleration(weak(SKFieldNode.noiseField(0.5f, 0f), 0.01f), radius = 20f)
        assertTrue(hypot(light.x, light.y) > 1f, "$light")
        assertVector(light.x / 4, light.y / 4, heavy, 1e-3f)
        val moving = acceleration(weak(SKFieldNode.noiseField(0.5f, 0f), 0.01f), velocity = Vector2(0f, 150f))
        assertVector(light.x, light.y, moving, 1e-2f)

        fun turbulence(
            radius: Float = 10f,
            speed: Float,
        ) = acceleration(
            weak(SKFieldNode.turbulenceField(0.5f, 0f), 0.01f),
            radius = radius,
            velocity = Vector2(0f, speed),
        )
        assertVector(0f, 0f, turbulence(speed = 0f), 0f)
        val slow = turbulence(speed = 75f)
        val fast = turbulence(speed = 150f)
        assertVector(slow.x * 4, slow.y * 4, fast, 1e-2f)
        assertVector(fast.x, fast.y, turbulence(radius = 20f, speed = 150f), 1e-2f)
    }

    @Test
    fun `noise moves through time at its animation speed`() {
        val still = SKFieldPlacement(SKFieldNode.noiseField(0.5f, 0f), Vector2.Zero, 0f)
        val moving = SKFieldPlacement(SKFieldNode.noiseField(0.5f, 1f), Vector2.Zero, 0f)
        val subject = SKFieldSubject(Vector2(37f, -81f), Vector2.Zero)
        assertEquals(fieldForce(still, subject, 0.0), fieldForce(still, subject, 3.0))
        assertTrue(fieldForce(moving, subject, 0.0) != fieldForce(moving, subject, 0.5))
    }

    @Test
    fun `a linear field turns with the field node, its parents included`() {
        val turned = SKFieldNode.linearGravityField(Vector2(0.001f, 0f)).also { it.zRotation = (PI / 2).toFloat() }
        assertVector(0f, 0.15f, acceleration(turned, radius = 20f), 1e-5f)
        val inTurnedParent = SKFieldNode.linearGravityField(Vector2(0.001f, 0f))
        SKNode().also { it.zRotation = PI.toFloat() }.addChild(inTurnedParent)
        assertVector(-0.15f, 0f, acceleration(inTurnedParent, radius = 20f), 1e-5f)
        val vortex = weak(SKFieldNode.vortexField()).also { it.zRotation = (PI / 2).toFloat() }
        assertVector(0f, 0.001f / (mass(20f) * mass(20f)) * 150, acceleration(vortex, radius = 20f), 0.01f)
    }

    @Test
    fun `a custom field's evaluator gets the body turned by the field's rotation`() {
        val calls = mutableListOf<List<Any>>()
        val field =
            SKFieldNode.customField { position, velocity, mass, charge, time ->
                calls += listOf(position, velocity, mass, charge, time)
                Vector2(0.001f, 0f)
            }
        field.zRotation = (PI / 2).toFloat()
        field.xScale = 2f
        val result = acceleration(field, radius = 20f, charge = 0.5f, velocity = Vector2(0f, 150f))
        assertVector(0.001f / mass(20f) * 150, 0f, result, 1e-4f)
        val call = calls.single()
        assertVector(0f, 2f / 3, call[0] as Vector2, 1e-5f)
        assertVector(-1f, 0f, call[1] as Vector2, 1e-5f)
        assertEquals(mass(20f), call[2] as Float)
        assertEquals(0.5f, call[3])
    }

    @Test
    fun `a custom field's evaluator gets how long the world has simulated`() {
        val scene = SKScene(Vector2(400f, 400f))
        val times = mutableListOf<Double>()
        scene.addChild(SKFieldNode.customField { _, _, _, _, time -> Vector2.Zero.also { times += time } })
        scene.addChild(SKNode().also { it.physicsBody = SKPhysicsBody.circleOfRadius(1f) })
        simulatePhysics(scene, (1.0 / 30).seconds)
        assertEquals(listOf(0.0, 1.0 / 120, 2.0 / 120, 3.0 / 120), times.map { Math.round(it * 120) / 120.0 })
        assertEquals(1.0 / 30, scene.physicsWorld.simulatedTime, 1e-6)
    }

    private fun sceneWith(vararg fields: SKFieldNode): SKScene =
        SKScene(
            Vector2(400f, 400f),
        ).also { scene -> fields.forEach(scene::addChild) }

    @Test
    fun `sampleFields sums the forces on a one-kilogram unit charge at rest`() {
        val at200 = { field: SKFieldNode -> field.also { it.position = Vector2(200f, 200f) } }
        // 3 by 4 meters away: a pull of 1/25 N.
        assertVector(
            -0.6f / 25,
            -0.8f / 25,
            sceneWith(at200(SKFieldNode.radialGravityField())).physicsWorld.sampleFields(Vector2(650f, 800f)),
            1e-6f,
        )
        assertVector(
            1f,
            2f,
            sceneWith(SKFieldNode.linearGravityField(Vector2(1f, 2f))).physicsWorld.sampleFields(Vector2(17f, -40f)),
        )
        assertVector(
            -2f,
            0f,
            sceneWith(at200(SKFieldNode.springField())).physicsWorld.sampleFields(Vector2(500f, 200f)),
        )
        assertVector(
            0f,
            0.5f,
            sceneWith(at200(SKFieldNode.electricField())).physicsWorld.sampleFields(Vector2(200f, 500f)),
        )
        assertVector(0f, 1f, sceneWith(at200(SKFieldNode.vortexField())).physicsWorld.sampleFields(Vector2(500f, 200f)))
        val resting =
            sceneWith(
                SKFieldNode.dragField(),
                SKFieldNode.velocityField(Vector2(3f, 4f)),
                SKFieldNode.magneticField(),
                SKFieldNode.turbulenceField(0.5f, 1f),
            )
        assertEquals(Vector2.Zero, resting.physicsWorld.sampleFields(Vector2(320f, 70f)))
        val two =
            sceneWith(SKFieldNode.linearGravityField(Vector2(1f, 0f)), SKFieldNode.linearGravityField(Vector2(0f, 3f)))
        assertVector(1f, 3f, two.physicsWorld.sampleFields(Vector2.Zero))
        val off = SKFieldNode.linearGravityField(Vector2(1f, 0f)).also { it.isEnabled = false }
        val masked = SKFieldNode.linearGravityField(Vector2(0f, 1f)).also { it.categoryBitMask = 0 }
        assertEquals(Vector2.Zero, sceneWith(off, masked).physicsWorld.sampleFields(Vector2.Zero))
    }

    @Test
    fun `sampleFields calls a custom field's evaluator for a one-kilogram unit charge`() {
        val calls = mutableListOf<List<Any>>()
        val field =
            SKFieldNode.customField { position, velocity, mass, charge, _ ->
                calls += listOf(position, velocity, mass, charge)
                Vector2(7f, 8f)
            }
        field.position = Vector2(200f, 200f)
        assertEquals(Vector2(7f, 8f), sceneWith(field).physicsWorld.sampleFields(Vector2(500f, 50f)))
        val call = calls.single()
        assertVector(2f, -1f, call[0] as Vector2, 1e-5f)
        assertEquals(Vector2.Zero, call[1])
        assertEquals(1f, call[2])
        assertEquals(1f, call[3])
    }

    @Test
    fun `particles feel the new kinds as a one-kilogram unit charge`() {
        val placement = SKFieldPlacement(SKFieldNode.springField(), Vector2.Zero, 0f)
        assertVector(-300f, 0f, particleFieldAcceleration(placement, Vector2(300f, 0f), Vector2.Zero, 0.0))
    }

    @Test
    fun `copy keeps the noise settings and the evaluator`() {
        val noise = SKFieldNode.noiseField(0.25f, 3f).copy()
        assertEquals(0.25f, noise.smoothness)
        assertEquals(3f, noise.animationSpeed)
        val custom = SKFieldNode.customField { _, _, _, _, _ -> Vector2(1f, 2f) }.copy()
        assertEquals(Vector2(1f, 2f), custom.evaluator!!(Vector2.Zero, Vector2.Zero, 1f, 1f, 0.0))
    }
}
