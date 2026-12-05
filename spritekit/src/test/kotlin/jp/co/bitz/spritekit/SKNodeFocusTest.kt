package jp.co.bitz.spritekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun SKFocusUpdateContext.describe() = "${previouslyFocusedNode?.name}>${nextFocusedNode?.name}:$focusHeading"

class SKNodeFocusTest {
    /** Logs every focus update it is told about. */
    private open class LoggingNode(
        name: String,
        val log: MutableList<String>,
    ) : SKSpriteNode(size = Vector2(80f, 80f)) {
        var allows = true

        init {
            this.name = name
        }

        override fun shouldUpdateFocus(context: SKFocusUpdateContext): Boolean = allows

        override fun didUpdateFocus(context: SKFocusUpdateContext) {
            log += "$name:${context.describe()}"
        }
    }

    private class LoggingScene(
        val log: MutableList<String>,
    ) : SKScene(Vector2(400f, 400f)) {
        var allows = true

        override fun shouldUpdateFocus(context: SKFocusUpdateContext) = allows

        override fun didUpdateFocus(context: SKFocusUpdateContext) {
            log += "scene:${context.describe()}"
        }
    }

    private class Grid {
        val log = mutableListOf<String>()
        val scene = LoggingScene(log)
        val nodes =
            listOf(
                "A" to Vector2(100f, 300f),
                "B" to Vector2(300f, 300f),
                "C" to Vector2(100f, 100f),
                "D" to Vector2(300f, 100f),
            )
                .associate { (name, position) ->
                    name to
                        LoggingNode(name, log).also {
                            it.position = position
                            it.focusBehavior = SKNodeFocusBehavior.Focusable
                            it.isUserInteractionEnabled = true
                            scene.addChild(it)
                        }
                }

        fun cover(
            behavior: SKNodeFocusBehavior,
            zPosition: Float,
            size: Float = 120f,
            x: Float = 300f,
        ) = SKSpriteNode(size = Vector2(size, size)).also {
            it.name = "cover"
            it.position = Vector2(x, 100f)
            it.zPosition = zPosition
            it.focusBehavior = behavior
            it.isUserInteractionEnabled = true
            scene.addChild(it)
        }

        fun focused() = scene.focusedNode?.name
    }

    @Test
    fun `focus behavior defaults to none and only focusable nodes can become focused`() {
        val node = SKNode()
        assertEquals(SKNodeFocusBehavior.None, node.focusBehavior)
        assertEquals(SKNodeFocusBehavior.None, SKScene(Vector2(10f, 10f)).focusBehavior)
        assertFalse(node.canBecomeFocused)
        node.focusBehavior = SKNodeFocusBehavior.Occluding
        assertFalse(node.canBecomeFocused)
        assertEquals(SKNodeFocusBehavior.Occluding, node.copy().focusBehavior)
        node.focusBehavior = SKNodeFocusBehavior.Focusable
        assertTrue(node.canBecomeFocused)
        assertFalse(node.isFocused)
    }

    @Test
    fun `the first focus goes to the focusable node nearest the top left, telling it and its ancestors`() {
        val grid = Grid()
        grid.scene.updateFocus()
        assertEquals("A", grid.focused())
        assertTrue(grid.nodes.getValue("A").isFocused)
        assertEquals(listOf("A:null>A:None", "scene:null>A:None"), grid.log)
    }

    @Test
    fun `arrows move focus to the nearest node that way and stop at the edge`() {
        val grid = Grid()
        grid.scene.updateFocus()
        val path =
            listOf(
                SKFocusHeading.Right,
                SKFocusHeading.Right,
                SKFocusHeading.Down,
                SKFocusHeading.Left,
                SKFocusHeading.Up,
            ).map {
                grid.scene.moveFocus(it)
                grid.focused()
            }
        assertEquals(listOf("B", "B", "D", "C", "A"), path)
        assertTrue("A:A>B:Right" in grid.log && "B:A>B:Right" in grid.log && "scene:A>B:Right" in grid.log)
    }

    @Test
    fun `a node takes part only while interactive, visible and opaque`() {
        for (change in listOf<(SKNode) -> Unit>(
            { it.isUserInteractionEnabled = false },
            { it.isHidden = true },
            { it.alpha = 0f },
            { it.focusBehavior = SKNodeFocusBehavior.None },
            { it.focusBehavior = SKNodeFocusBehavior.Occluding },
        )) {
            val grid = Grid()
            change(grid.nodes.getValue("D"))
            assertEquals(setOf("A", "B", "C"), focusableNodes(grid.scene).keys.map { it.name }.toSet())
        }
        val grid = Grid()
        val parent = SKNode().also { grid.scene.addChild(it) }
        grid.nodes.getValue("D").also {
            it.removeFromParent()
            parent.addChild(it)
        }
        parent.isHidden = true
        assertEquals(setOf("A", "B", "C"), focusableNodes(grid.scene).keys.map { it.name }.toSet())
    }

    @Test
    fun `a node entirely covered by a participant in front of it can't take focus`() {
        for (cover in listOf(
            Cover(SKNodeFocusBehavior.Occluding, 1f, 120f, 300f, setOf("A", "B", "C")),
            Cover(SKNodeFocusBehavior.Focusable, 1f, 120f, 300f, setOf("A", "B", "C", "cover")),
            Cover(SKNodeFocusBehavior.Occluding, -1f, 120f, 300f, setOf("A", "B", "C", "D")),
            Cover(SKNodeFocusBehavior.Occluding, 1f, 80f, 340f, setOf("A", "B", "C", "D")),
            Cover(SKNodeFocusBehavior.None, 1f, 120f, 300f, setOf("A", "B", "C", "D")),
        )) {
            val grid = Grid()
            grid.cover(cover.behavior, cover.z, cover.size, cover.x)
            assertEquals(cover.expected, focusableNodes(grid.scene).keys.map { it.name }.toSet(), "$cover")
        }
    }

    private data class Cover(
        val behavior: SKNodeFocusBehavior,
        val z: Float,
        val size: Float,
        val x: Float,
        val expected: Set<String>,
    )

    @Test
    fun `any environment of either end can refuse a move`() {
        val grid = Grid()
        grid.scene.updateFocus()
        grid.scene.allows = false
        grid.scene.moveFocus(SKFocusHeading.Right)
        assertEquals("A", grid.focused())
        grid.scene.allows = true
        grid.nodes.getValue("B").allows = false
        grid.scene.moveFocus(SKFocusHeading.Right)
        assertEquals("A", grid.focused())
        grid.scene.moveFocus(SKFocusHeading.Down)
        assertEquals("C", grid.focused())
    }

    @Test
    fun `focus a node can no longer take goes back to the preferred node`() {
        val grid = Grid()
        grid.scene.updateFocus()
        grid.scene.moveFocus(SKFocusHeading.Right)
        grid.nodes.getValue("B").removeFromParent()
        assertFalse(grid.nodes.getValue("B").isFocused)
        grid.scene.updateFocus()
        assertEquals("A", grid.focused())
        grid.nodes.getValue("A").isHidden = true
        grid.scene.updateFocus()
        assertEquals("C", grid.focused())
        grid.nodes.values.forEach { it.isUserInteractionEnabled = false }
        grid.scene.updateFocus()
        assertNull(grid.scene.focusedNode)
    }

    @Test
    fun `preferred focus environments decide where focus goes`() {
        val grid = Grid()
        val group =
            object : SKNode() {
                override val preferredFocusEnvironments get() = listOf(grid.nodes.getValue("D"))
            }
        grid.scene.addChild(group)
        val scene =
            object : SKScene(Vector2(400f, 400f)) {
                override val preferredFocusEnvironments get() = listOf<SKNode>(group)
            }
        grid.nodes.values.forEach {
            it.removeFromParent()
            scene.addChild(it)
        }
        group.removeFromParent()
        scene.addChild(group)
        scene.updateFocus()
        assertEquals("D", scene.focusedNode?.name)
    }

    @Test
    fun `setNeedsFocusUpdate moves focus only from inside the asking node`() {
        val grid = Grid()
        val d = grid.nodes.getValue("D")
        grid.scene.updateFocus()
        d.setNeedsFocusUpdate()
        d.updateFocusIfNeeded()
        assertEquals("A", grid.focused())
        val scene =
            object : SKScene(Vector2(400f, 400f)) {
                var preferred: SKNode? = null
                override val preferredFocusEnvironments get() = listOfNotNull(preferred ?: this)
            }
        grid.nodes.values.forEach {
            it.removeFromParent()
            scene.addChild(it)
        }
        scene.updateFocus()
        assertEquals("A", scene.focusedNode?.name)
        scene.preferred = d
        scene.setNeedsFocusUpdate()
        assertEquals("A", scene.focusedNode?.name)
        scene.updateFocusIfNeeded()
        assertSame(d, scene.focusedNode)
    }
}
