package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Joints against Apple's, recorded on iOS/tvOS simulators (tic-tac-toe's
 * `SKPhysicsJointParityTests`): how they move their bodies, their limits, and their
 * `reactionForce`/`reactionTorque`.
 */
class SKPhysicsJointParityTest {
    private val scene = SKScene(Vector2(400f, 400f)).also { it.physicsWorld.gravity = Vector2.Zero }
    private val began = mutableListOf<String>()

    private fun near(
        expected: Float,
        actual: Float,
        tolerance: Float = 1e-3f,
        what: String = "",
    ) = assertTrue(abs(expected - actual) <= tolerance, "$what expected $expected, was $actual")

    private fun near(
        actual: Vector2,
        x: Float,
        y: Float,
        tolerance: Float = 1e-3f,
    ) {
        near(x, actual.x, tolerance, "x of $actual")
        near(y, actual.y, tolerance, "y of $actual")
    }

    private fun frame(seconds: Double) = (seconds * 1_000_000_000).toLong().nanoseconds

    private fun step(
        frames: Int = 1,
        interval: Duration = frame(1.0 / 60),
    ) = repeat(frames) { simulatePhysics(scene, interval) }

    private fun physicsStep(steps: Int = 1) = step(steps, frame(1.0 / 120))

    private fun node(
        body: SKPhysicsBody,
        x: Float,
        y: Float,
        dynamic: Boolean = true,
    ): SKNode =
        SKNode().also {
            it.position = Vector2(x, y)
            body.isDynamic = dynamic
            body.linearDamping = 0f
            body.angularDamping = 0f
            it.physicsBody = body
            scene.addChild(it)
        }

    private fun pivot() = node(SKPhysicsBody.circleOfRadius(5f), 200f, 300f, dynamic = false)

    /** A 100×10 box to the right of the pivot, its left end on it. */
    private fun beam() = node(SKPhysicsBody.rectangleOf(Vector2(100f, 10f)), 250f, 300f)

    private fun pin(
        a: SKNode,
        b: SKNode,
        anchor: Vector2 = Vector2(200f, 300f),
    ) = SKPhysicsJointPin(a.physicsBody!!, b.physicsBody!!, anchor).also { scene.physicsWorld.add(it) }

    private fun clear() {
        scene.removeAllChildren()
        scene.physicsWorld.removeAllJoints()
    }

    @Test
    fun `a pin lets a hanging box swing`() {
        scene.physicsWorld.gravity = Vector2(0f, -9.8f)
        val bob = beam()
        val joint = pin(pivot(), bob)
        step(5)
        near(bob.position, 249.8238f, 295.8059f)
        near(-0.08398f, bob.zRotation, 1e-4f)
        step(25)
        near(bob.position, 169.1684f, 260.6375f)
        near(-2.23525f, bob.zRotation, 1e-4f)
        near(-5.72598f, bob.physicsBody!!.angularVelocity)
        near(joint.reactionForce, 0.0036909f, 0.0061641f, 1e-7f)
        assertEquals(0f, joint.reactionTorque)
    }

    @Test
    fun `a pin between free bodies turns them`() {
        val a = node(SKPhysicsBody.circleOfRadius(10f), 100f, 200f)
        val b = node(SKPhysicsBody.circleOfRadius(10f), 140f, 200f)
        pin(a, b, Vector2(120f, 200f))
        b.physicsBody!!.velocity = Vector2(0f, 50f)
        step(30)
        near(a.position, 103.0012f, 201.9627f)
        near(b.position, 136.9990f, 223.0376f)
        near(0.55492f, a.zRotation, 1e-4f)
        near(0.55492f, b.zRotation, 1e-4f)
    }

    @Test
    fun `reactionForce is the last step's impulse on bodyB`() {
        scene.physicsWorld.gravity = Vector2(0f, -9.8f)
        val anchor = pivot()
        val ball = node(SKPhysicsBody.circleOfRadius(10f), 200f, 250f)
        val joint = pin(anchor, ball)
        assertEquals(Vector2.Zero, joint.reactionForce)
        val weightPerStep = ball.physicsBody!!.mass * 9.8f / 120f
        step(10)
        near(joint.reactionForce, 0f, weightPerStep, 1e-7f)
        step(1, frame(1.0 / 20))
        near(joint.reactionForce, 0f, weightPerStep, 1e-7f)
        scene.physicsWorld.speed = 0.5f
        step(2)
        near(joint.reactionForce, 0f, weightPerStep, 1e-7f)

        scene.physicsWorld.remove(joint)
        val swapped = pin(ball, anchor)
        step(10)
        near(swapped.reactionForce, 0f, -weightPerStep, 1e-7f)
    }

    @Test
    fun `a fixed joint's reaction holds a beam`() {
        scene.physicsWorld.gravity = Vector2(0f, -9.8f)
        val bar = beam()
        val joint = SKPhysicsJointFixed(pivot().physicsBody!!, bar.physicsBody!!, Vector2(200f, 300f))
        scene.physicsWorld.add(joint)
        step(60)
        val weightPerStep = bar.physicsBody!!.mass * 9.8f / 120f
        near(bar.position, 250f, 300f)
        near(0f, bar.zRotation, 1e-6f)
        near(joint.reactionForce, 0f, weightPerStep, 1e-7f)
        near(weightPerStep * 50f / 150f, joint.reactionTorque, 1e-7f)
    }

    @Test
    fun `a fixed joint keeps the bodies' relative rotation`() {
        val a = node(SKPhysicsBody.circleOfRadius(10f), 100f, 200f)
        val b = node(SKPhysicsBody.rectangleOf(Vector2(40f, 10f)), 140f, 200f)
        b.zRotation = 0.4f
        scene.physicsWorld.add(SKPhysicsJointFixed(a.physicsBody!!, b.physicsBody!!, Vector2(120f, 200f)))
        b.physicsBody!!.velocity = Vector2(0f, 50f)
        step(30)
        near(a.position, 102.7082f, 203.3250f)
        near(b.position, 137.8731f, 222.3887f)
        near(0.49678f, a.zRotation, 1e-4f)
        near(0.89678f, b.zRotation, 1e-4f)
    }

    @Test
    fun `a pin's angle limits are measured from the rotation when added`() {
        scene.physicsWorld.gravity = Vector2(0f, -9.8f)
        val anchor = pivot().also { it.zRotation = 0.3f }
        val bob = beam()
        val joint = pin(anchor, bob)
        joint.shouldEnableLimits = true
        joint.lowerAngleLimit = -0.5f
        joint.upperAngleLimit = 0.5f
        step(30)
        near(-0.53022f, bob.zRotation, 1e-4f)
        near(bob.position, 243.1349f, 274.7140f)
        near(joint.reactionForce, 0f, 0.0036296f, 1e-7f)
        near(0.0010438f, joint.reactionTorque, 1e-6f)

        clear()
        val tilted = beam().also { it.zRotation = 0.2f }
        val later = pin(pivot(), tilted)
        later.shouldEnableLimits = true
        later.lowerAngleLimit = -0.5f
        later.upperAngleLimit = 0.5f
        step(60)
        near(0.2f - 0.53022f, tilted.zRotation, 1e-4f)
    }

    @Test
    fun `a pin past its limit is turned back to 2 degrees past it`() {
        val bob = beam()
        val joint = pin(pivot(), bob)
        joint.shouldEnableLimits = true
        joint.lowerAngleLimit = -0.2f
        joint.upperAngleLimit = 0.2f
        bob.physicsBody!!.angularVelocity = 10f
        bob.physicsBody!!.velocity = Vector2(0f, 500f)
        for (expected in listOf(0.08319f, 0.16616f, 0.24892f, 0.24078f, 0.23736f)) {
            physicsStep()
            near(expected, bob.zRotation, 1e-4f)
        }
        physicsStep(9)
        near(0.2f + (PI / 90).toFloat(), bob.zRotation, 1e-4f)
        near(0f, bob.physicsBody!!.angularVelocity)
    }

    @Test
    fun `frictionTorque is a motor turning at rotationSpeed`() {
        val bob = beam()
        val joint = pin(pivot(), bob)
        joint.rotationSpeed = 2f
        step(2)
        assertEquals(0f, bob.zRotation)
        joint.frictionTorque = 0.0001f
        for (stepCount in 1..3) {
            physicsStep()
            near(0.000126247f * stepCount, bob.physicsBody!!.angularVelocity, 1e-7f)
        }
        joint.frictionTorque = 10f
        step(30)
        near(2f, bob.physicsBody!!.angularVelocity)
        assertEquals(0f, joint.reactionTorque)

        clear()
        scene.physicsWorld.gravity = Vector2(0f, -9.8f)
        val swinging = beam()
        pin(pivot(), swinging).frictionTorque = 0.001f
        step(30)
        near(-2.22233f, swinging.zRotation, 1e-4f)
    }

    @Test
    fun `a sliding joint's axis turns with bodyA`() {
        val rail = node(SKPhysicsBody.circleOfRadius(5f), 200f, 200f)
        rail.physicsBody!!.mass = 1000f
        val cart = node(SKPhysicsBody.circleOfRadius(10f), 200f, 200f)
        scene.physicsWorld.add(
            SKPhysicsJointSliding(rail.physicsBody!!, cart.physicsBody!!, Vector2(200f, 200f), Vector2(1f, 0f)),
        )
        rail.physicsBody!!.angularVelocity = 1f
        cart.physicsBody!!.velocity = Vector2(30f, 0f)
        step(60)
        near(0.99953f, rail.zRotation, 1e-4f)
        near(0.99953f, cart.zRotation, 1e-4f)
        near(cart.position, 218.9809f, 229.5307f)
    }

    @Test
    fun `a sliding joint's limits are measured from where bodyB started`() {
        val rail = node(SKPhysicsBody.circleOfRadius(5f), 200f, 200f, dynamic = false)
        val cart = node(SKPhysicsBody.circleOfRadius(10f), 220f, 200f)
        val joint = SKPhysicsJointSliding(rail.physicsBody!!, cart.physicsBody!!, Vector2(200f, 200f), Vector2(1f, 0f))
        joint.shouldEnableLimits = true
        joint.lowerDistanceLimit = -30f
        joint.upperDistanceLimit = 50f
        scene.physicsWorld.add(joint)
        cart.physicsBody!!.velocity = Vector2(90f, 40f)
        step(10)
        near(cart.position, 235f, 200f)
        assertEquals(Vector2.Zero, joint.reactionForce)
        step(50)
        near(cart.position, 270.25f, 200f)
        near(0f, cart.physicsBody!!.velocity.x)
        cart.physicsBody!!.velocity = Vector2(-200f, 0f)
        step(60)
        near(cart.position, 189.325f, 200f)

        clear()
        val fastRail = node(SKPhysicsBody.circleOfRadius(5f), 200f, 200f, dynamic = false)
        val fastCart = node(SKPhysicsBody.circleOfRadius(10f), 200f, 200f)
        val fast =
            SKPhysicsJointSliding(fastRail.physicsBody!!, fastCart.physicsBody!!, Vector2(200f, 200f), Vector2(1f, 0f))
        fast.shouldEnableLimits = true
        fast.lowerDistanceLimit = -10f
        fast.upperDistanceLimit = 10f
        scene.physicsWorld.add(fast)
        fastCart.physicsBody!!.velocity = Vector2(560f, 0f)
        physicsStep(2)
        near(209.3333f, fastCart.position.x)
        physicsStep()
        near(210.675f, fastCart.position.x)
        near(560f, fastCart.physicsBody!!.velocity.x)
        physicsStep()
        near(210.675f, fastCart.position.x)
        near(0f, fastCart.physicsBody!!.velocity.x)
    }

    @Test
    fun `a spring is a soft distance joint`() {
        val wall = node(SKPhysicsBody.circleOfRadius(5f), 200f, 300f, dynamic = false)
        val ball = node(SKPhysicsBody.circleOfRadius(10f), 200f, 200f)
        val spring =
            SKPhysicsJointSpring(wall.physicsBody!!, ball.physicsBody!!, Vector2(200f, 300f), Vector2(200f, 200f))
        spring.frequency = 2f
        spring.damping = 0f
        scene.physicsWorld.add(spring)
        ball.physicsBody!!.velocity = Vector2(0f, -100f)
        val heights = List(30) { step().let { ball.position.y } }
        for ((frame, expected) in listOf(
            0 to 198.369f,
            6 to 192.672f,
            14 to 199.923f,
            21 to 206.214f,
            29 to 200.131f,
        )) {
            near(expected, heights[frame], 2e-3f, "frame $frame")
        }
        near(spring.reactionForce, 0f, -1.6033e-5f, 1e-8f)
        assertEquals(0f, spring.reactionTorque)
    }

    @Test
    fun `a spring off center turns the body`() {
        val wall = node(SKPhysicsBody.circleOfRadius(5f), 200f, 300f, dynamic = false)
        val box = node(SKPhysicsBody.rectangleOf(Vector2(100f, 10f)), 250f, 200f)
        val spring =
            SKPhysicsJointSpring(wall.physicsBody!!, box.physicsBody!!, Vector2(200f, 300f), Vector2(290f, 200f))
        spring.frequency = 1f
        spring.damping = 0.1f
        scene.physicsWorld.add(spring)
        box.physicsBody!!.velocity = Vector2(0f, -100f)
        step(60)
        near(box.position, 227.1629f, 126.8437f)
        near(1.36766f, box.zRotation, 1e-4f)
    }

    @Test
    fun `a limit joint is a rope as long as the anchors are apart`() {
        scene.physicsWorld.gravity = Vector2(0f, -9.8f)
        val wall = node(SKPhysicsBody.circleOfRadius(5f), 200f, 300f, dynamic = false)
        val box = node(SKPhysicsBody.rectangleOf(Vector2(100f, 10f)), 250f, 250f)
        val limit = SKPhysicsJointLimit(wall.physicsBody!!, box.physicsBody!!, Vector2(200f, 300f), Vector2(290f, 250f))
        near(sqrt(90f * 90f + 50f * 50f), limit.maxLength)
        scene.physicsWorld.add(limit)
        step(20)
        near(box.position, 226.7797f, 181.9273f)
        near(0.84687f, box.zRotation, 1e-4f)
        near(limit.reactionForce, -0.0013049f, 0.0020150f, 1e-7f)
        step(40)
        near(box.position, 134.0987f, 188.4377f, 2e-3f)
        near(1.75790f, box.zRotation, 1e-4f)
        assertEquals(0f, limit.reactionTorque)
    }

    @Test
    fun `bodies a joint connects neither collide nor report contact`() {
        scene.physicsWorld.contactDelegate =
            object : SKPhysicsContactDelegate {
                override fun didBegin(contact: SKPhysicsContact) {
                    val names = listOfNotNull(contact.bodyA.node?.name, contact.bodyB.node?.name)
                    began += names.sorted().joinToString("-")
                }
            }
        for (kind in listOf("pin", "limit", "none")) {
            clear()
            began.clear()
            val a = node(SKPhysicsBody.circleOfRadius(10f), 200f, 200f)
            val b = node(SKPhysicsBody.circleOfRadius(10f), 210f, 200f)
            val c = node(SKPhysicsBody.circleOfRadius(10f), 192f, 200f)
            for ((name, node) in listOf("a" to a, "b" to b, "c" to c)) {
                node.name = name
                node.physicsBody!!.contactTestBitMask = -1
            }
            if (kind == "pin") pin(a, b, Vector2(205f, 200f))
            if (kind == "limit") {
                scene.physicsWorld.add(SKPhysicsJointLimit(a.physicsBody!!, b.physicsBody!!, a.position, b.position))
            }
            step(10)
            val expected = if (kind == "none") listOf("a-b", "a-c", "b-c") else listOf("a-c", "b-c")
            assertEquals(expected, began.sorted(), kind)
            if (kind == "pin") near(10f, b.position.x - a.position.x)
        }
    }
}
