package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A node with fixed local content bounds, for exercising [SKNode.calculateAccumulatedFrame]/[SKNode.intersects]. */
private class FixedBoundsNode(private val bounds: Rect) : SKNode() {
    override val localBounds: Rect get() = bounds
}

private fun assertVector2Equals(
    expected: Vector2,
    actual: Vector2,
    tolerance: Float = 1e-4f,
) {
    assertTrue(kotlin.math.abs(expected.x - actual.x) < tolerance, "expected x=${expected.x}, was ${actual.x}")
    assertTrue(kotlin.math.abs(expected.y - actual.y) < tolerance, "expected y=${expected.y}, was ${actual.y}")
}

class SKNodeTest {
    @Test
    fun `setScale sets both xScale and yScale`() {
        val node = SKNode().apply { xScale = 2f }

        node.setScale(0f)

        assertEquals(0f, node.xScale)
        assertEquals(0f, node.yScale)
    }

    @Test
    fun `addChild sets parent and appends to children`() {
        val parent = SKNode()
        val child = SKNode()

        parent.addChild(child)

        assertEquals(parent, child.parent)
        assertEquals(listOf(child), parent.children)
    }

    @Test
    fun `addChild throws if the node already has a parent`() {
        val firstParent = SKNode()
        val secondParent = SKNode()
        val child = SKNode()
        firstParent.addChild(child)

        assertFailsWith<IllegalStateException> { secondParent.addChild(child) }
    }

    @Test
    fun `removeFromParent clears parent and removes from the old parent's children`() {
        val parent = SKNode()
        val child = SKNode()
        parent.addChild(child)

        child.removeFromParent()

        assertNull(child.parent)
        assertTrue(parent.children.isEmpty())
    }

    @Test
    fun `removeFromParent on a root node is a no-op`() {
        val node = SKNode()

        node.removeFromParent() // must not throw

        assertNull(node.parent)
    }

    @Test
    fun `removeAllChildren detaches every child`() {
        val parent = SKNode()
        val childA = SKNode()
        val childB = SKNode()
        parent.addChild(childA)
        parent.addChild(childB)

        parent.removeAllChildren()

        assertTrue(parent.children.isEmpty())
        assertNull(childA.parent)
        assertNull(childB.parent)
    }

    @Test
    fun `childNode finds the first direct child with a matching name`() {
        val parent = SKNode()
        val target = SKNode().apply { name = "target" }
        parent.addChild(SKNode().apply { name = "other" })
        parent.addChild(target)

        assertEquals(target, parent.childNode("target"))
        assertNull(parent.childNode("missing"))
    }

    @Test
    fun `childNode does not search grandchildren`() {
        val parent = SKNode()
        val child = SKNode()
        val grandchild = SKNode().apply { name = "target" }
        parent.addChild(child)
        child.addChild(grandchild)

        assertNull(parent.childNode("target"))
    }

    @Test
    fun `enumerateChildNodes calls action for every matching direct child`() {
        val parent = SKNode()
        repeat(3) { parent.addChild(SKNode().apply { name = "enemy" }) }
        parent.addChild(SKNode().apply { name = "player" })
        val matched = mutableListOf<SKNode>()

        parent.enumerateChildNodes("enemy") { matched += it }

        assertEquals(3, matched.size)
    }

    @Test
    fun `scene walks up to the nearest SKScene ancestor`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val layer = SKNode()
        val leaf = SKNode()
        scene.addChild(layer)
        layer.addChild(leaf)

        assertEquals(scene, leaf.scene)
        assertEquals(scene, scene.scene) // a scene is its own nearest SKScene ancestor
        assertNull(SKNode().scene) // unattached node, no scene
    }

    @Test
    fun `convert translates a point through a chain of positioned parents`() {
        val root = SKNode().apply { position = Vector2(10f, 20f) }
        val child = SKNode().apply { position = Vector2(1f, 2f) }
        root.addChild(child)

        val worldPoint = child.convertTo(Vector2(5f, 5f), root)

        assertVector2Equals(Vector2(6f, 7f), worldPoint) // child's (5,5) is (1+5, 2+5) in root's space
    }

    @Test
    fun `convert to and from are inverses`() {
        val root = SKNode().apply { position = Vector2(3f, -4f) }
        val child =
            SKNode().apply {
                position = Vector2(2f, 2f)
                zRotation = (PI / 4).toFloat()
                xScale = 2f
                yScale = 0.5f
            }
        root.addChild(child)
        val original = Vector2(7f, -3f)

        val roundTripped = child.convertFrom(child.convertTo(original, root), root)

        assertVector2Equals(original, roundTripped)
    }

    @Test
    fun `convert accounts for rotation`() {
        val root = SKNode()
        val child = SKNode().apply { zRotation = (PI / 2).toFloat() } // 90 degrees counter-clockwise
        root.addChild(child)

        val worldPoint = child.convertTo(Vector2(1f, 0f), root)

        assertVector2Equals(Vector2(0f, 1f), worldPoint)
    }

    @Test
    fun `convert accounts for scale`() {
        val root = SKNode()
        val child =
            SKNode().apply {
                xScale = 2f
                yScale = 3f
            }
        root.addChild(child)

        val worldPoint = child.convertTo(Vector2(1f, 1f), root)

        assertVector2Equals(Vector2(2f, 3f), worldPoint)
    }

    @Test
    fun `convertAllTo matches mapping convertTo point-by-point, through a rotated scaled multi-level chain`() {
        val root = SKNode().apply { position = Vector2(3f, -4f) }
        val middle =
            SKNode().apply {
                position = Vector2(-2f, 5f)
                zRotation = (PI / 6).toFloat()
            }
        val leaf =
            SKNode().apply {
                position = Vector2(2f, 2f)
                zRotation = (PI / 4).toFloat()
                xScale = 2f
                yScale = 0.5f
            }
        root.addChild(middle)
        middle.addChild(leaf)
        val points = listOf(Vector2(7f, -3f), Vector2(0f, 0f), Vector2(-1.5f, 4f))

        val batched = leaf.convertAllTo(points, root)
        val mapped = points.map { leaf.convertTo(it, root) }

        assertEquals(mapped.size, batched.size)
        mapped.zip(batched).forEach { (expected, actual) -> assertVector2Equals(expected, actual) }
    }

    @Test
    fun `convertAllTo of an empty list is empty`() {
        val root = SKNode()
        val child = SKNode()
        root.addChild(child)

        assertTrue(child.convertAllTo(emptyList(), root).isEmpty())
    }

    @Test
    fun `worldTransformVersion is unchanged across calls when nothing moved`() {
        val root = SKNode()
        val child = SKNode().apply { position = Vector2(1f, 2f) }
        root.addChild(child)

        val rootVersion = root.worldTransformVersion(0L)
        val childVersion = child.worldTransformVersion(rootVersion)

        assertEquals(rootVersion, root.worldTransformVersion(0L))
        assertEquals(childVersion, child.worldTransformVersion(rootVersion))
    }

    @Test
    fun `worldTransformVersion changes when the node's own position changes`() {
        val node = SKNode().apply { position = Vector2(1f, 2f) }
        val before = node.worldTransformVersion(0L)

        node.position = Vector2(3f, 4f)

        assertTrue(before != node.worldTransformVersion(0L))
    }

    @Test
    fun `worldTransformVersion does not change when a property is set to its current value`() {
        val node = SKNode().apply { position = Vector2(1f, 2f) }
        val before = node.worldTransformVersion(0L)

        node.position = Vector2(1f, 2f) // same value -- not a real change

        assertEquals(before, node.worldTransformVersion(0L))
    }

    @Test
    fun `worldTransformVersion changes for zRotation, xScale, and yScale changes too`() {
        val rotated = SKNode()
        val beforeRotation = rotated.worldTransformVersion(0L)
        rotated.zRotation = (PI / 2).toFloat()
        assertTrue(beforeRotation != rotated.worldTransformVersion(0L))

        val scaledX = SKNode()
        val beforeXScale = scaledX.worldTransformVersion(0L)
        scaledX.xScale = 2f
        assertTrue(beforeXScale != scaledX.worldTransformVersion(0L))

        val scaledY = SKNode()
        val beforeYScale = scaledY.worldTransformVersion(0L)
        scaledY.yScale = 2f
        assertTrue(beforeYScale != scaledY.worldTransformVersion(0L))
    }

    @Test
    fun `worldTransformVersion changes for a child when only its parent moves`() {
        val root = SKNode()
        val child = SKNode()
        root.addChild(child)
        val rootVersionBefore = root.worldTransformVersion(0L)
        val childVersionBefore = child.worldTransformVersion(rootVersionBefore)

        root.position = Vector2(5f, 5f)

        val rootVersionAfter = root.worldTransformVersion(0L)
        assertTrue(rootVersionBefore != rootVersionAfter)
        assertTrue(childVersionBefore != child.worldTransformVersion(rootVersionAfter))
    }

    @Test
    fun `worldTransformVersion changes when a node is re-parented`() {
        val firstParent = SKNode()
        val secondParent = SKNode().apply { position = Vector2(9f, 9f) }
        val child = SKNode()
        firstParent.addChild(child)
        val before = child.worldTransformVersion(firstParent.worldTransformVersion(0L))

        child.removeFromParent()
        secondParent.addChild(child)

        assertTrue(before != child.worldTransformVersion(secondParent.worldTransformVersion(0L)))
    }

    @Test
    fun `calculateAccumulatedFrame for a leaf node with no content is a degenerate rect at its position`() {
        val node = SKNode().apply { position = Vector2(5f, 6f) }
        val parent = SKNode()
        parent.addChild(node)

        val frame = node.calculateAccumulatedFrame()

        assertEquals(Rect(5f, 6f, 5f, 6f), frame)
    }

    @Test
    fun `calculateAccumulatedFrame unions children's frames that have an area`() {
        // Apple: a plain node at the origin with a 20x20 sprite child at (100, 100) has the
        // accumulated frame (90, 90, 20, 20) — the node's own position isn't part of it.
        val parent = SKNode()
        parent.addChild(SKSpriteNode(size = Vector2(20f, 20f)).apply { position = Vector2(100f, 100f) })
        parent.addChild(SKNode().apply { position = Vector2(-10f, 0f) })

        assertEquals(Rect(90f, 90f, 110f, 110f), parent.calculateAccumulatedFrame())
    }

    @Test
    fun `calculateAccumulatedFrame without any area is a degenerate rect at the node's position`() {
        // Apple: a node at (3, 4) with empty children at (-10, 0) and (10, 5) has the frame (3, 4, 0, 0).
        val parent = SKNode().apply { position = Vector2(3f, 4f) }
        parent.addChild(SKNode().apply { position = Vector2(-10f, 0f) })
        parent.addChild(SKNode().apply { position = Vector2(10f, 5f) })

        assertEquals(Rect(3f, 4f, 3f, 4f), parent.calculateAccumulatedFrame())
    }

    @Test
    fun `calculateAccumulatedFrame passes through empty nodes and includes hidden ones`() {
        // Apple: (50, 50) > (10, 10) > a 4x4 sprite at (20, 20) has the frame (78, 78, 4, 4).
        val outer = SKNode().apply { position = Vector2(50f, 50f) }
        val inner = SKNode().apply { position = Vector2(10f, 10f) }
        outer.addChild(inner)
        inner.addChild(SKSpriteNode(size = Vector2(4f, 4f)).apply { position = Vector2(20f, 20f) })
        inner.isHidden = true

        assertEquals(Rect(78f, 78f, 82f, 82f), outer.calculateAccumulatedFrame())
    }

    @Test
    fun `calculateAccumulatedFrame and frame on a rootless node apply its own transform`() {
        // Apple: a parentless 40x20 node at (30, 40), rotated a quarter turn with xScale 1.5,
        // has the accumulated frame (20, 10, 20, 60).
        val node =
            FixedBoundsNode(Rect(-20f, -10f, 20f, 10f)).apply {
                position = Vector2(30f, 40f)
                zRotation = (PI / 2).toFloat()
                xScale = 1.5f
            }

        for (frame in listOf(node.calculateAccumulatedFrame(), node.frame)) {
            assertEquals(20f, frame.left, 1e-4f)
            assertEquals(10f, frame.top, 1e-4f)
            assertEquals(40f, frame.right, 1e-4f)
            assertEquals(70f, frame.bottom, 1e-4f)
        }
    }

    @Test
    fun `intersects is true for overlapping content and false for disjoint content`() {
        val parent = SKNode()
        val a = FixedBoundsNode(Rect(-1f, -1f, 1f, 1f)).apply { position = Vector2(0f, 0f) }
        val b = FixedBoundsNode(Rect(-1f, -1f, 1f, 1f)).apply { position = Vector2(1f, 0f) }
        val c = FixedBoundsNode(Rect(-1f, -1f, 1f, 1f)).apply { position = Vector2(10f, 10f) }
        parent.addChild(a)
        parent.addChild(b)
        parent.addChild(c)

        assertTrue(a.intersects(b))
        assertFalse(a.intersects(c))
    }
}
