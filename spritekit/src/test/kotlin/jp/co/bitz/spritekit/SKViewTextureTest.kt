package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What `SKView.texture` renders, short of the GPU: the area it covers ([textureArea]) and the
 * commands it draws ([buildSubtreeRenderCommands]). Apple's behavior is recorded by
 * tic-tac-toe's SKViewTextureParityTests.
 */
class SKViewTextureTest {
    /** A 40×20 node like the probes': a 20×20 square left of its origin and one right of it. */
    private fun twoTone(): SKSpriteNode =
        SKSpriteNode(size = Vector2(20f, 20f)).apply {
            anchorPoint = Vector2(1f, 0.5f)
            addChild(SKSpriteNode(size = Vector2(20f, 20f)).apply { anchorPoint = Vector2(0f, 0.5f) })
        }

    /** This rect rounded to whole units, to absorb float error. */
    private fun Rect.rounded(): Rect =
        Rect(
            left.roundToInt().toFloat(),
            top.roundToInt().toFloat(),
            right.roundToInt().toFloat(),
            bottom.roundToInt().toFloat(),
        )

    /** The command's bounding box, rounded. */
    private fun SKRenderCommand.bounds(): Rect =
        Rect(
            vertices.minOf { it.position.x },
            vertices.minOf { it.position.y },
            vertices.maxOf { it.position.x },
            vertices.maxOf { it.position.y },
        ).rounded()

    @Test
    fun `a node covers its accumulated frame in its parent's space`() {
        val scene = SKScene(size = Vector2(200f, 200f))
        val node = twoTone().apply { position = Vector2(100f, 100f) }
        scene.addChild(node)
        assertEquals(Rect(80f, 90f, 120f, 110f), textureArea(node))
    }

    @Test
    fun `a scene covers its whole size around its anchor point`() {
        val scene = SKScene(size = Vector2(200f, 100f)).apply { anchorPoint = Vector2(0.5f, 0.5f) }
        assertEquals(Rect(-100f, -50f, 100f, 50f), textureArea(scene))
    }

    @Test
    fun `a node with no content covers nothing`() {
        val scene = SKScene(size = Vector2(200f, 200f))
        val empty = SKNode()
        scene.addChild(empty)
        assertNull(textureArea(empty))
    }

    @Test
    fun `a subtree draws in its parent's space, ignoring ancestors' transforms and alpha`() {
        val scene = SKScene(size = Vector2(200f, 200f))
        val parent =
            SKNode().apply {
                position = Vector2(50f, 50f)
                setScale(3f)
                zRotation = 1f
                alpha = 0.5f
            }
        scene.addChild(parent)
        val node = twoTone().apply { position = Vector2(10f, 10f) }
        parent.addChild(node)

        val commands = buildSubtreeRenderCommands(node)

        assertEquals(listOf(Rect(-10f, 0f, 10f, 20f), Rect(10f, 0f, 30f, 20f)), commands.map { it.bounds() })
        assertTrue(commands.all { it.color.a == 1f })
    }

    @Test
    fun `a subtree keeps its own scale and alpha`() {
        val scene = SKScene(size = Vector2(200f, 200f))
        val node =
            twoTone().apply {
                xScale = 2f
                alpha = 0.5f
            }
        scene.addChild(node)

        val commands = buildSubtreeRenderCommands(node)

        assertEquals(listOf(Rect(-40f, -10f, 0f, 10f), Rect(0f, -10f, 40f, 10f)), commands.map { it.bounds() })
        assertTrue(commands.all { it.color.a == 0.5f })
    }

    @Test
    fun `a hidden subtree draws nothing`() {
        val scene = SKScene(size = Vector2(200f, 200f))
        val node = twoTone().apply { isHidden = true }
        scene.addChild(node)
        assertTrue(buildSubtreeRenderCommands(node).isEmpty())
    }

    @Test
    fun `a parentless node draws with its own transform, matching its frame`() {
        // Apple: rotated a quarter turn with xScale 1.5 at (30, 40), red ends up at the bottom.
        val node =
            twoTone().apply {
                position = Vector2(30f, 40f)
                zRotation = (PI / 2).toFloat()
                xScale = 1.5f
            }

        val commands = buildSubtreeRenderCommands(node)

        assertEquals(Rect(20f, 10f, 40f, 70f), textureArea(node)?.rounded())
        assertEquals(listOf(Rect(20f, 10f, 40f, 40f), Rect(20f, 40f, 40f, 70f)), commands.map { it.bounds() })
    }
}
