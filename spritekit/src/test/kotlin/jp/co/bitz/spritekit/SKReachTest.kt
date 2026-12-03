package jp.co.bitz.spritekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [SKAction.reach] and [SKReachConstraints] against Apple's, recorded on iOS/tvOS simulators
 * (tic-tac-toe's `SKReachParityTests`).
 */
class SKReachTest {
    private class Case(
        val count: Int,
        val target: Vector2,
        val rotations: List<Float>,
    )

    /** Apple's solved rotations, root first, for chains of 100-point bones from the scene's origin. */
    private val solved =
        listOf(
            Case(1, Vector2(0.0f, 100.0f), listOf(1.5707964f)),
            Case(1, Vector2(50.0f, 50.0f), listOf(0.7853981f)),
            Case(1, Vector2(100.0f, 100.0f), listOf(0.7853981f)),
            Case(1, Vector2(150.0f, 150.0f), listOf(0.7853982f)),
            Case(1, Vector2(200.0f, 50.0f), listOf(0.2449790f)),
            Case(1, Vector2(-50.0f, 120.0f), listOf(1.9655875f)),
            Case(1, Vector2(10.0f, -170.0f), listOf(-1.5120406f)),
            Case(1, Vector2(250.0f, 100.0f), listOf(0.3805064f)),
            Case(2, Vector2(0.0f, 100.0f), listOf(0.5154198f, 2.0984814f)),
            Case(2, Vector2(50.0f, 50.0f), listOf(-0.4201956f, 2.4111934f)),
            Case(2, Vector2(100.0f, 100.0f), listOf(0.0000000f, 1.5707964f)),
            Case(2, Vector2(150.0f, 150.0f), listOf(0.7094407f, 0.1433614f)),
            Case(2, Vector2(200.0f, 50.0f), listOf(0.1230578f, 0.2351938f)),
            Case(2, Vector2(-50.0f, 120.0f), listOf(1.0926698f, 1.7345965f)),
            Case(2, Vector2(10.0f, -170.0f), listOf(-0.9462986f, -1.1237693f)),
            Case(2, Vector2(250.0f, 100.0f), listOf(0.3624856f, 0.0286473f)),
            Case(3, Vector2(0.0f, 100.0f), listOf(1.1412688f, 0.4386119f, 2.7129486f)),
            Case(3, Vector2(50.0f, 50.0f), listOf(0.5290064f, 1.2357334f, 2.7794466f)),
            Case(3, Vector2(100.0f, 100.0f), listOf(0.1183150f, 0.3227043f, 2.2312119f)),
            Case(3, Vector2(150.0f, 150.0f), listOf(0.1167266f, 0.3547394f, 1.4963254f)),
            Case(3, Vector2(200.0f, 50.0f), listOf(-0.0354581f, -0.4315352f, 1.9289502f)),
            Case(3, Vector2(-50.0f, 120.0f), listOf(1.8917071f, -1.0773787f, 2.8276372f)),
            Case(3, Vector2(10.0f, -170.0f), listOf(-0.6668763f, -0.5947108f, -1.7505484f)),
            Case(3, Vector2(250.0f, 100.0f), listOf(0.0129918f, 0.0951276f, 0.9404597f)),
            Case(4, Vector2(0.0f, 100.0f), listOf(0.6732568f, 2.0630229f, 1.9163816f, 3.0023849f)),
            Case(4, Vector2(50.0f, 50.0f), listOf(-0.1520000f, 2.2796924f, 1.3477432f, 2.9441972f)),
            Case(4, Vector2(100.0f, 100.0f), listOf(0.1424063f, 1.1222160f, 0.7779322f, 2.8311949f)),
            Case(4, Vector2(150.0f, 150.0f), listOf(0.1280295f, 0.4477645f, 0.2713662f, 2.2155974f)),
            Case(4, Vector2(200.0f, 50.0f), listOf(0.0000000f, 0.0329179f, 0.2032074f, 2.6670213f)),
            Case(4, Vector2(-50.0f, 120.0f), listOf(1.1418110f, 1.7068105f, 2.0234227f, 3.1088676f)),
            Case(4, Vector2(10.0f, -170.0f), listOf(-0.7794275f, -1.5051889f, -0.5541201f, 2.8957818f)),
            Case(4, Vector2(250.0f, 100.0f), listOf(0.0045017f, 0.0189239f, 0.0899271f, 1.9787458f)),
        )

    /** A root at the scene's origin and [count] nodes after it along +x, 100 apart; the last is the end. */
    private fun chain(
        count: Int,
        scene: SKScene = SKScene(Vector2(400f, 400f)),
    ): List<SKNode> {
        val nodes = mutableListOf(SKNode())
        scene.addChild(nodes[0])
        repeat(count) {
            val node = SKNode().also { it.position = Vector2(100f, 0f) }
            nodes.last().addChild(node)
            nodes += node
        }
        return nodes
    }

    private fun run(
        action: SKAction,
        node: SKNode,
        time: Duration,
    ) {
        stepAction(SKActionState(action), node, time)
    }

    private fun assertRotations(
        expected: List<Float>,
        nodes: List<SKNode>,
        tolerance: Float = 1e-3f,
        message: String = "",
    ) {
        assertEquals(expected.size, nodes.size)
        for ((e, node) in expected.zip(nodes)) {
            assertEquals(e, node.zRotation, tolerance, "$message ${nodes.map { it.zRotation }}")
        }
    }

    @Test
    fun `the solved pose matches Apple's cyclic coordinate descent`() {
        for (case in solved) {
            val nodes = chain(case.count)
            run(SKAction.reach(case.target, nodes[0], Duration.ZERO), nodes.last(), 1.milliseconds)
            assertRotations(case.rotations + 0f, nodes, message = "${case.count} joints to ${case.target}")
        }
    }

    @Test
    fun `the joints turn linearly to the pose solved when the action starts`() {
        val nodes = chain(3)
        val target = SKNode().also { it.position = Vector2(150f, 150f) }
        nodes[0].scene!!.addChild(target)
        val state = SKActionState(SKAction.reach(target, nodes[0], 1.seconds))
        stepAction(state, nodes.last(), 0.25.seconds)
        val final = listOf(0.1167266f, 0.3547394f, 1.4963254f, 0f)
        assertRotations(final.map { it * 0.25f }, nodes)
        target.position = Vector2(0f, 250f)
        stepAction(state, nodes.last(), 1.seconds)
        assertRotations(final, nodes)
    }

    @Test
    fun `only the joints up to the root node turn`() {
        var nodes = chain(3)
        run(SKAction.reach(Vector2(150f, 150f), nodes[1], Duration.ZERO), nodes[3], 1.milliseconds)
        assertRotations(listOf(0f, 0.5823528f, 1.3333442f, 0f), nodes)

        nodes = chain(3)
        run(SKAction.reach(Vector2(150f, 150f), nodes[0], Duration.ZERO), nodes[2], 1.milliseconds)
        assertRotations(listOf(0.7094407f, 0.1433614f, 0f, 0f), nodes)

        nodes = chain(3)
        run(SKAction.reach(Vector2(150f, 150f), nodes[3], Duration.ZERO), nodes[3], 1.milliseconds)
        assertRotations(listOf(0f, 0f, 0f, 0f), nodes)
    }

    @Test
    fun `a target in line with the chain turns nothing`() {
        for (target in listOf(Vector2(600f, 0f), Vector2(100f, 0f), Vector2.Zero, Vector2(-100f, 0f))) {
            val nodes = chain(3)
            run(SKAction.reach(target, nodes[0], Duration.ZERO), nodes.last(), 1.milliseconds)
            assertRotations(listOf(0f, 0f, 0f, 0f), nodes, message = "$target")
        }
    }

    @Test
    fun `reach constraints limit each joint, the root node's included`() {
        val nodes = chain(3)
        val limits = SKReachConstraints(lowerAngleLimit = -0.3f, upperAngleLimit = 0.3f)
        nodes.dropLast(1).forEach { it.reachConstraints = limits }
        run(SKAction.reach(Vector2(0f, 300f), nodes[0], Duration.ZERO), nodes.last(), 1.milliseconds)
        assertRotations(listOf(0.3f, 0.3f, 0.3f, 0f), nodes)
    }

    @Test
    fun `the solve starts from the current pose and ignores scale`() {
        val nodes = chain(3)
        nodes[1].zRotation = 0.5f
        nodes[0].position = Vector2(20f, 10f)
        nodes[2].xScale = 2f
        run(SKAction.reach(Vector2(150f, 150f), nodes[0], Duration.ZERO), nodes.last(), 1.milliseconds)
        assertRotations(listOf(0.01676f, 0.55002f, 1.58072f, 0f), nodes)
    }

    @Test
    fun `a velocity's duration is set when the action is made`() {
        val expected =
            listOf(
                Triple(1, Vector2(0f, 100f), 1.3722400665283203),
                Triple(1, Vector2(150f, 150f), 0.6869475245475769),
                Triple(2, Vector2(0f, 100f), 2.5386343002319336),
                Triple(2, Vector2(150f, 150f), 1.3655222654342651),
                Triple(3, Vector2(0f, 100f), 4.68862771987915),
                Triple(3, Vector2(150f, 150f), 2.113356113433838),
                Triple(3, Vector2(300f, 10f), 0.08720995485782623),
                Triple(3, Vector2(50f, 0f), 0.0),
            )
        for ((count, target, seconds) in expected) {
            val nodes = chain(count)
            val action = SKAction.reach(target, nodes[0], velocity = 100f)
            assertEquals(seconds, action.duration.inWholeNanoseconds / 1e9, 2e-4, "$count joints to $target")
        }
        assertEquals(Duration.ZERO, SKAction.reach(Vector2(150f, 150f), SKNode(), velocity = 100f).duration)
    }

    @Test
    fun `copy keeps reach constraints`() {
        val node = SKNode().also { it.reachConstraints = SKReachConstraints(-1f, 1f) }
        assertEquals(node.reachConstraints, node.copy().reachConstraints)
    }
}
