package jp.co.bitz.spritekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

/**
 * [SKPhysicsContact.collisionImpulse] against Apple's, recorded on iOS/tvOS simulators
 * (tic-tac-toe's `SKCollisionImpulseParityTests`): the normal impulse at the first contact point,
 * in kilograms times points per second.
 */
class SKCollisionImpulseTest {
    private class Recorder : SKPhysicsContactDelegate {
        val began = mutableListOf<SKPhysicsContact>()
        val ended = mutableListOf<SKPhysicsContact>()

        override fun didBegin(contact: SKPhysicsContact) {
            began += contact
        }

        override fun didEnd(contact: SKPhysicsContact) {
            ended += contact
        }
    }

    private val scene = SKScene(Vector2(400f, 400f)).also { it.physicsWorld.gravity = Vector2.Zero }
    private val recorder = Recorder().also { scene.physicsWorld.contactDelegate = it }

    private fun floor() {
        val edge =
            SKPhysicsBody.edgeFrom(
                Vector2(-1000f, 100f),
                Vector2(1000f, 100f),
            ).also { it.contactTestBitMask = -1 }
        scene.addChild(SKNode().also { it.physicsBody = edge })
    }

    private fun add(
        body: SKPhysicsBody,
        at: Vector2,
        velocity: Vector2,
        rotation: Float = 0f,
    ): SKPhysicsBody {
        body.linearDamping = 0f
        body.angularDamping = 0f
        body.affectedByGravity = false
        body.contactTestBitMask = -1
        scene.addChild(
            SKNode().also {
                it.position = at
                it.zRotation = rotation
                it.physicsBody = body
            },
        )
        body.velocity = velocity
        return body
    }

    private fun ball(
        at: Vector2 = Vector2(0f, 160f),
        velocity: Vector2 = Vector2(0f, -300f),
        radius: Float = 10f,
        restitution: Float = 0f,
        friction: Float = 0.2f,
    ) = add(
        SKPhysicsBody.circleOfRadius(radius).also {
            it.restitution = restitution
            it.friction = friction
        },
        at,
        velocity,
    )

    private fun run(seconds: Float = 0.6f) {
        repeat((seconds * 60).toInt()) { simulatePhysics(scene, (1000 / 60).milliseconds) }
    }

    private fun began(): Float = recorder.began.single().collisionImpulse

    /** A ball of 10 points weighs π / 225 kg. */
    private val ballMass = (Math.PI / 225).toFloat()

    @Test
    fun `a ball hitting a floor reports its mass times its change of speed`() {
        floor()
        ball()
        run()
        // From −300 to the floor's default restitution of 0.2: 60 points per second back up.
        assertEquals(ballMass * 360f, began(), 1e-3f)
    }

    @Test
    fun `the impulse grows with speed, restitution and mass`() {
        val cases =
            listOf(
                Triple(150f, 0f, 10f) to ballMass * 180f,
                Triple(600f, 0f, 10f) to ballMass * 720f,
                Triple(300f, 0.5f, 10f) to ballMass * 450f,
                Triple(300f, 0f, 20f) to ballMass * 4 * 360f,
            )
        for ((case, expected) in cases) {
            val (speed, restitution, radius) = case
            val test = SKCollisionImpulseTest()
            test.floor()
            test.ball(velocity = Vector2(0f, -speed), radius = radius, restitution = restitution)
            test.run()
            assertEquals(expected, test.began(), expected * 1e-3f, "$case")
        }
    }

    @Test
    fun `a bounce that leaves at once ends with the impulse it began with`() {
        floor()
        ball(restitution = 1f)
        run()
        assertEquals(ballMass * 600f, began(), 1e-3f)
        assertEquals(began(), recorder.ended.single().collisionImpulse)
    }

    @Test
    fun `friction doesn't count`() {
        floor()
        ball(velocity = Vector2(300f, -300f))
        run()
        assertEquals(ballMass * 360f, began(), 1e-3f)
    }

    @Test
    fun `two balls report the change of either one`() {
        ball(at = Vector2(0f, 200f), velocity = Vector2(300f, 0f))
        ball(at = Vector2(60f, 200f), velocity = Vector2.Zero)
        run()
        assertEquals(ballMass * 150f, began(), 1e-3f)
    }

    @Test
    fun `a box landing flat reports half its change, on a corner all of it`() {
        floor()
        val box =
            add(
                SKPhysicsBody.rectangleOf(Vector2(40f, 20f)).also { it.restitution = 0f },
                Vector2(0f, 160f),
                Vector2(0f, -300f),
            )
        run()
        assertEquals(box.mass * 360f / 2, began(), box.mass * 360f * 0.02f)

        val corner = SKCollisionImpulseTest()
        corner.floor()
        val tilted =
            corner.add(
                SKPhysicsBody.rectangleOf(Vector2(20f, 20f)).also { it.restitution = 0f },
                Vector2(0f, 170f),
                Vector2(0f, -300f),
                rotation = (Math.PI / 4).toFloat(),
            )
        corner.run()
        assertEquals(tilted.mass * 360f, corner.began(), tilted.mass * 360f * 1e-3f)
    }

    @Test
    fun `bodies that don't collide report no impulse`() {
        floor()
        ball().collisionBitMask = 0
        run()
        assertEquals(0f, began())
    }
}
