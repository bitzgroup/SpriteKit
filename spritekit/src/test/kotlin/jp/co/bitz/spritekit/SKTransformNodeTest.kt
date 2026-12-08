package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * [SKTransformNode]'s rotation, projection, frames, conversions and hit testing, against Apple's
 * behavior recorded by the sample app's `SKTransformNodeParityTests` on iOS/tvOS simulators.
 */
class SKTransformNodeTest {
    private val third = (PI / 3).toFloat()
    private val sixth = (PI / 6).toFloat()

    private fun assertClose(
        expected: Float,
        actual: Float,
        message: String = "",
    ) {
        assertTrue(abs(expected - actual) < 1e-3f, "$message expected $expected, was $actual")
    }

    private fun assertClose(
        expected: Vector2,
        actual: Vector2,
    ) {
        assertTrue(
            abs(expected.x - actual.x) < 1e-3f && abs(expected.y - actual.y) < 1e-3f,
            "expected $expected, was $actual",
        )
    }

    private fun assertClose(
        expected: Vector3,
        actual: Vector3,
    ) {
        assertTrue(
            listOf(expected.x - actual.x, expected.y - actual.y, expected.z - actual.z).all { abs(it) < 1e-5f },
            "expected $expected, was $actual",
        )
    }

    /** `Rz(z) · Ry(y) · Rx(x)`, rows first. */
    private fun rotation(
        x: Double,
        y: Double,
        z: Double,
    ): List<List<Double>> {
        val (cx, sx) = cos(x) to sin(x)
        val (cy, sy) = cos(y) to sin(y)
        val (cz, sz) = cos(z) to sin(z)
        return listOf(
            listOf(cy * cz, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx),
            listOf(cy * sz, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx),
            listOf(-sy, cy * sx, cy * cx),
        )
    }

    private fun assertMatrix(
        expected: List<List<Double>>,
        actual: Matrix3x3,
    ) {
        for (row in 0..2) for (column in 0..2) assertClose(
            expected[row][column].toFloat(),
            actual[column, row],
            "[$row][$column]",
        )
    }

    private val scene = SKScene(size = Vector2(200f, 200f))

    /** A transform node at the scene's center holding a 160×160 sprite at [offset]. */
    private fun place(
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
        offset: Vector2 = Vector2.Zero,
    ): Pair<SKTransformNode, SKSpriteNode> {
        scene.removeAllChildren()
        val node = SKTransformNode()
        node.position = Vector2(100f, 100f)
        node.xRotation = x
        node.yRotation = y
        node.zRotation = z
        val sprite = SKSpriteNode(size = Vector2(160f, 160f))
        sprite.position = offset
        node.addChild(sprite)
        scene.addChild(node)
        return node to sprite
    }

    /** An outer transform node turned by [outer] holding an inner one turned by [inner], with [between] in between. */
    private fun nest(
        outer: Vector3,
        inner: Vector3,
        between: SKNode? = null,
    ): Triple<SKTransformNode, SKTransformNode, SKSpriteNode> {
        scene.removeAllChildren()
        val outerNode = SKTransformNode()
        outerNode.position = Vector2(100f, 100f)
        outerNode.setEulerAngles(outer)
        val innerNode = SKTransformNode()
        innerNode.setEulerAngles(inner)
        val sprite = SKSpriteNode(size = Vector2(160f, 160f))
        innerNode.addChild(sprite)
        if (between != null) {
            between.addChild(innerNode)
            outerNode.addChild(between)
        } else {
            outerNode.addChild(innerNode)
        }
        scene.addChild(outerNode)
        return Triple(outerNode, innerNode, sprite)
    }

    private fun spriteCorners(): List<Vector2> =
        buildRenderCommands(
            scene,
        ).single().vertices.map { it.position }.distinct()

    @Test
    fun `a transform node starts unrotated`() {
        val node = SKTransformNode()
        assertEquals(0f, node.xRotation)
        assertEquals(0f, node.yRotation)
        assertEquals(0f, node.zRotation)
        assertEquals(Vector3(0f, 0f, 0f), node.eulerAngles())
        assertMatrix(rotation(0.0, 0.0, 0.0), node.rotationMatrix())
        assertEquals(Quaternion(1f, Vector3(0f, 0f, 0f)), node.quaternion())
    }

    @Test
    fun `its rotation is about z, then y, then x`() {
        val node = SKTransformNode()
        node.xRotation = 0.3f
        node.yRotation = 0.5f
        node.zRotation = 0.7f
        assertMatrix(rotation(0.3, 0.5, 0.7), node.rotationMatrix())
        assertClose(Vector3(0.3f, 0.5f, 0.7f), node.eulerAngles())
        val q = node.quaternion()
        assertClose(0.91262716f, q.real)
        assertClose(Vector3(0.052132424f, 0.27944392f, 0.29377717f), q.imag)
    }

    @Test
    fun `setting Euler angles sets the three rotations`() {
        val node = SKTransformNode()
        node.setEulerAngles(Vector3(0.3f, 0.5f, 0.7f))
        assertEquals(0.3f, node.xRotation)
        assertEquals(0.5f, node.yRotation)
        assertEquals(0.7f, node.zRotation)
        node.zRotation = 0.1f
        assertClose(Vector3(0.3f, 0.5f, 0.1f), node.eulerAngles())
    }

    @Test
    fun `a quaternion or matrix sets the rotation but not the three angles`() {
        val node = SKTransformNode()
        node.setQuaternion(Quaternion.fromAngle(0.5f, Vector3(0f, 1f, 0f)))
        assertEquals(0f, node.yRotation)
        assertMatrix(rotation(0.0, 0.5, 0.0), node.rotationMatrix())
        assertClose(Vector3(0f, 0.5f, 0f), node.eulerAngles())

        node.xRotation = 0.3f
        assertClose(Vector3(0.3f, 0f, 0f), node.eulerAngles())

        node.setRotationMatrix(Matrix3x3.of(Quaternion.fromAngle(0.5f, Vector3(0f, 0f, 1f))))
        assertEquals(0f, node.zRotation)
        assertEquals(0.3f, node.xRotation)
        assertClose(Vector3(0f, 0f, 0.5f), node.eulerAngles())
        assertClose(cos(0.25f), node.quaternion().real)
        assertClose(sin(0.25f), node.quaternion().imag.z)
    }

    @Test
    fun `Euler angles are read back with the y angle within a quarter turn`() {
        val node = SKTransformNode()
        node.setEulerAngles(Vector3(0.3f, 2f, 0.2f))
        val pi = PI.toFloat()
        assertClose(Vector3(0.3f - pi, pi - 2f, 0.2f - pi), node.eulerAngles())
    }

    @Test
    fun `a copy keeps only its z rotation`() {
        val node = SKTransformNode()
        node.setEulerAngles(Vector3(0.3f, 0.5f, 0.7f))
        node.rotation = 1f
        val copy = node.copy()
        assertEquals(0f, copy.xRotation)
        assertEquals(0f, copy.yRotation)
        assertEquals(0.7f, copy.zRotation)
        assertEquals(0f, copy.rotation)
    }

    @Test
    fun `a y rotation narrows children without perspective`() {
        place(y = third)
        val corners = spriteCorners()
        assertEquals(setOf(60f, 140f), corners.map { (it.x * 1000).toInt() / 1000f }.toSet())
        assertEquals(setOf(20f, 180f), corners.map { it.y }.toSet())
    }

    @Test
    fun `a z rotation alone turns children clockwise`() {
        val (_, sprite) = place(z = (PI / 2).toFloat())
        assertClose(Vector2(100f, 20f), scene.convertFrom(Vector2(80f, 0f), sprite))
    }

    @Test
    fun `its scale applies after the rotation`() {
        val (node, _) = place(x = third, z = (PI / 2).toFloat())
        node.xScale = 0.5f
        val frame = node.calculateAccumulatedFrame()
        assertClose(Vector2(60f, 60f), Vector2(frame.left, frame.top))
        assertClose(Vector2(140f, 140f), Vector2(frame.right, frame.bottom))
    }

    @Test
    fun `rotate actions turn a hidden rotation after the projection`() {
        val (node, sprite) = place()
        stepAction(SKActionState(SKAction.rotateTo((PI / 2).toFloat(), Duration.ZERO)), node, Duration.ZERO)
        assertEquals(0f, node.zRotation)
        assertEquals(Vector3(0f, 0f, 0f), node.eulerAngles())

        node.yRotation = third
        assertClose(Vector2(100f, 140f), scene.convertFrom(Vector2(80f, 0f), sprite))

        node.zRotation = 0.5f
        val q = rotation(0.0, PI / 3, 0.5)
        assertClose(
            Vector2((100 - 80 * q[0][1]).toFloat(), (100 + 80 * q[0][0]).toFloat()),
            scene.convertFrom(Vector2(80f, 0f), sprite),
        )

        val copy = node.copy()
        scene.addChild(copy)
        val r = rotation(0.0, 0.0, 0.5)
        assertClose(
            Vector2((100 + 80 * r[0][0]).toFloat(), (100 + 80 * r[0][1]).toFloat()),
            scene.convertFrom(Vector2(80f, 0f), copy.children[0]),
        )
    }

    @Test
    fun `nested transform nodes compose in three dimensions`() {
        nest(Vector3(0f, sixth, 0f), Vector3(0f, sixth, 0f))
        assertEquals(setOf(60f, 140f), spriteCorners().map { (it.x * 1000 + 0.5f).toInt() / 1000f }.toSet())
    }

    @Test
    fun `nested rotations show Apple's matrix entry`() {
        val (_, _, sprite) = nest(Vector3(0.5f, 0f, 0f), Vector3(0f, 0.7f, 0f))
        assertClose(
            Vector2(100 + 80 * (cos(0.7f) + sin(0.7f) * sin(0.5f)), 100 + 80 * sin(0.7f) * sin(0.5f)),
            scene.convertFrom(Vector2(80f, 0f), sprite),
        )
    }

    @Test
    fun `nodes between transform nodes keep depth`() {
        val turned = SKNode()
        turned.position = Vector2(20f, 0f)
        turned.zRotation = (PI / 2).toFloat()
        val (_, _, sprite) = nest(Vector3(0f, sixth, 0f), Vector3(0f, sixth, 0f), turned)
        // (80, 0) → inner (80 cos 30°, 0, 80 sin 30°) → turned a quarter and moved by (20, 0), its
        // depth kept → outer, which mixes that depth back in.
        val (c, s) = cos(sixth) to sin(sixth)
        assertClose(Vector2(100 + 20 * c - 80 * s * s, 100 + 80 * c), scene.convertFrom(Vector2(80f, 0f), sprite))

        val scaled = SKNode()
        scaled.xScale = 0.5f
        val (_, _, inScaled) = nest(Vector3(0f, sixth, 0f), Vector3(0f, sixth, 0f), scaled)
        assertClose(110f, scene.convertFrom(Vector2(80f, 0f), inScaled).x)
    }

    @Test
    fun `frames stay unprojected but the accumulated frame bounds the projection`() {
        val (node, sprite) = place(y = third)
        assertEquals(Rect(100f, 100f, 100f, 100f), node.frame)
        assertEquals(Rect(-80f, -80f, 80f, 80f), sprite.frame)
        val accumulated = node.calculateAccumulatedFrame()
        assertClose(Vector2(60f, 20f), Vector2(accumulated.left, accumulated.top))
        assertClose(Vector2(140f, 180f), Vector2(accumulated.right, accumulated.bottom))

        val (turned, _) = place(z = (PI / 4).toFloat())
        val box = turned.calculateAccumulatedFrame()
        assertClose(160 * sqrt(2f), box.right - box.left)
    }

    @Test
    fun `points converted into the subtree go through the inverse of its matrix`() {
        val (_, turned) = place(z = 0.5f)
        assertClose(Vector2(40f, 10f), turned.convertFrom(scene.convertFrom(Vector2(40f, 10f), turned), scene))

        val (_, sprite) = place(y = third)
        assertClose(140f, scene.convertFrom(Vector2(80f, 0f), sprite).x)
        assertClose(20f, sprite.convertFrom(Vector2(140f, 100f), scene).x)

        val (_, tilted) = place(x = 0.4f)
        assertClose(
            Vector2(-40 * sin(0.4f) * sin(0.4f), 40 * cos(0.4f)),
            tilted.convertFrom(Vector2(100f, 140f), scene),
        )
    }

    @Test
    fun `hit testing follows the projection`() {
        place(y = third)
        assertIs<SKSpriteNode>(scene.atPoint(Vector2(139f, 100f)))
        assertTrue(scene.nodes(Vector2(141f, 100f)).isEmpty())

        place(z = (PI / 4).toFloat())
        assertIs<SKSpriteNode>(scene.atPoint(Vector2(170f, 100f)))
        assertIs<SKTransformNode>(scene.atPoint(Vector2(180f, 180f)))
    }

    /**
     * Moving a node carries its position in 3D through nested transform nodes, as converting it
     * does, and a point leaving one transform node's subtree for another's keeps its `z`. The
     * expected positions are Apple's (recorded on iOS/tvOS simulators).
     */
    @Test
    fun movingANodeCarriesItsPositionLikeConverting() {
        fun tree(): List<SKNode> {
            val scene = SKScene(Vector2(200f, 200f))
            val outer = SKTransformNode()
            outer.position = Vector2(100f, 100f)
            outer.xRotation = (PI / 3).toFloat()
            val between = SKNode()
            between.position = Vector2(10f, 5f)
            between.xScale = 0.5f
            val inner = SKTransformNode()
            inner.position = Vector2(20f, 0f)
            inner.yRotation = (PI / 4).toFloat()
            inner.zRotation = 0.3f
            scene.addChild(outer)
            outer.addChild(between)
            between.addChild(inner)
            return listOf(scene, outer, between, inner)
        }

        fun moved(
            from: (List<SKNode>) -> SKNode,
            to: (List<SKNode>) -> SKNode,
            position: Vector2,
        ): Vector2 {
            val nodes = tree()
            val other = SKTransformNode()
            other.position = Vector2(50f, 60f)
            other.xRotation = 0.5f
            other.yRotation = 0.4f
            nodes[0].addChild(other)
            val all = nodes + other
            val node = SKNode()
            node.position = position
            from(all).addChild(node)
            node.moveToParent(to(all))
            return node.position
        }

        assertClose(Vector2(153.39253f, 128.79059f), moved({ it[3] }, { it[0] }, Vector2(30f, 20f)))
        assertClose(Vector2(4.5567f, 6.6433f), moved({ it[0] }, { it[3] }, Vector2(130f, 120f)))
        assertClose(Vector2(113.6097f, 60.8377f), moved({ it[3] }, { it[4] }, Vector2(30f, 20f)))
        assertClose(Vector2(125f, 112.5f), moved({ it[2] }, { it[0] }, Vector2(30f, 20f)))
        assertClose(Vector2(15f, 10f), moved({ it[0] }, { it[1] }, Vector2(130f, 120f)))

        val nodes = tree()
        val other = SKTransformNode()
        other.position = Vector2(50f, 60f)
        other.xRotation = 0.5f
        other.yRotation = 0.4f
        nodes[0].addChild(other)
        assertClose(Vector2(113.6097f, 60.8377f), nodes[3].convertTo(Vector2(30f, 20f), other))
        assertClose(Vector2(113.6097f, 60.8377f), other.convertFrom(Vector2(30f, 20f), nodes[3]))
        assertClose(Vector2(113.6097f, 60.8377f), nodes[3].convertAllTo(listOf(Vector2(30f, 20f)), other).single())
    }
}
