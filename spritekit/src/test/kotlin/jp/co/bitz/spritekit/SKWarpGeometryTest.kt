package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [SKWarpGeometryGrid], warped nodes' frames and meshes, and the warp actions, against Apple's
 * behavior recorded by the sample app's `SKWarpGeometryParityTests` on iOS/tvOS simulators.
 */
class SKWarpGeometryTest {
    private fun assertClose(
        expected: Vector2,
        actual: Vector2,
    ) {
        assertTrue(
            abs(expected.x - actual.x) < 1e-4f && abs(expected.y - actual.y) < 1e-4f,
            "expected $expected, was $actual",
        )
    }

    /** A grid of [columns] × [rows] cells, its positions the defaults but for [dest] and [source]. */
    private fun grid(
        columns: Int = 1,
        rows: Int = 1,
        dest: Map<Int, Vector2> = emptyMap(),
        source: Map<Int, Vector2> = emptyMap(),
    ): SKWarpGeometryGrid {
        val base = SKWarpGeometryGrid(columns, rows)
        return SKWarpGeometryGrid(
            columns,
            rows,
            List(base.vertexCount) { source[it] ?: base.sourcePosition(it) },
            List(base.vertexCount) { dest[it] ?: base.destPosition(it) },
        )
    }

    private fun dests(grid: SKWarpGeometryGrid) = List(grid.vertexCount) { grid.destPosition(it) }

    private fun sources(grid: SKWarpGeometryGrid) = List(grid.vertexCount) { grid.sourcePosition(it) }

    @Test
    fun `a grid's vertices run row by row from the bottom left, evenly spaced`() {
        val grid = SKWarpGeometryGrid(2, 1)
        assertEquals(2, grid.numberOfColumns)
        assertEquals(1, grid.numberOfRows)
        assertEquals(6, grid.vertexCount)
        val expected =
            listOf(
                Vector2(0f, 0f),
                Vector2(0.5f, 0f),
                Vector2(1f, 0f),
                Vector2(0f, 1f),
                Vector2(0.5f, 1f),
                Vector2(1f, 1f),
            )
        assertEquals(expected, sources(grid))
        assertEquals(expected, dests(grid))
        assertEquals(4, SKWarpGeometryGrid().vertexCount)
    }

    @Test
    fun `replacing one set of positions keeps the other, and the counts must match`() {
        val grid = SKWarpGeometryGrid(2, 1)
        val moved = List(6) { Vector2(it.toFloat(), 9f) }
        assertEquals(moved, dests(grid.replacingByDestinationPositions(moved)))
        assertEquals(sources(grid), sources(grid.replacingByDestinationPositions(moved)))
        assertEquals(moved, sources(grid.replacingBySourcePositions(moved)))
        assertEquals(dests(grid), dests(grid.replacingBySourcePositions(moved)))
        assertFailsWith<IllegalArgumentException> { grid.replacingBySourcePositions(moved.take(4)) }
    }

    @Test
    fun `sprites and effect nodes start unwarped with two subdivision levels, and copies drop both`() {
        val sprite = SKSpriteNode(size = Vector2(10f, 10f))
        assertNull(sprite.warpGeometry)
        assertEquals(2, sprite.subdivisionLevels)
        assertNull(SKEffectNode().warpGeometry)
        assertEquals(2, SKEffectNode().subdivisionLevels)

        sprite.warpGeometry = grid(dest = mapOf(3 to Vector2(2f, 2f)))
        sprite.subdivisionLevels = 3
        val copy = sprite.copy()
        assertNull(copy.warpGeometry)
        assertEquals(2, copy.subdivisionLevels)
        val effect = SKEffectNode().apply { warpGeometry = grid() }
        assertNull(effect.copy().warpGeometry)
    }

    @Test
    fun `a sprite's frame is the box around its destination positions`() {
        val sprite = SKSpriteNode(size = Vector2(10f, 10f))
        sprite.warpGeometry = grid(dest = mapOf(0 to Vector2(-1f, 0.25f), 3 to Vector2(1f, 3f)))
        assertEquals(Rect(-15f, -5f, 5f, 25f), sprite.frame)
        sprite.anchorPoint = Vector2.Zero
        assertEquals(Rect(-10f, 0f, 10f, 30f), sprite.frame)
        assertEquals(sprite.frame, sprite.calculateAccumulatedFrame())
        sprite.warpGeometry =
            grid(
                dest =
                    mapOf(
                        0 to Vector2(0.25f, 0.25f),
                        1 to Vector2(0.75f, 0.25f),
                        2 to Vector2(0.25f, 0.5f),
                        3 to Vector2(0.75f, 0.5f),
                    ),
            )
        assertEquals(Rect(2.5f, 2.5f, 7.5f, 5f), sprite.frame)
        sprite.warpGeometry = grid(source = mapOf(3 to Vector2(3f, 3f)))
        assertEquals(Rect(0f, 0f, 10f, 10f), sprite.frame)

        sprite.warpGeometry = grid(dest = mapOf(3 to Vector2(2f, 2f)))
        sprite.anchorPoint = Vector2(0.5f, 0.5f)
        assertTrue(sprite.contains(Vector2(14f, 14f)))
    }

    @Test
    fun `an effect node's frames ignore its warp`() {
        val effect = SKEffectNode()
        effect.addChild(SKSpriteNode(size = Vector2(10f, 10f)))
        effect.warpGeometry = grid(dest = mapOf(3 to Vector2(2f, 2f)))
        assertEquals(Rect(-5f, -5f, 5f, 5f), effect.calculateAccumulatedFrame())
    }

    // Meshes

    private fun scene() = SKScene(size = Vector2(200f, 200f))

    /**
     * The vertices drawing a [size] sprite scaled by [scale], its top-right corner pulled left by
     * [bend] points on screen.
     */
    private fun bentVertices(
        bend: Float,
        size: Float = 160f,
        scale: Float = 1f,
        levels: Int = 6,
    ): List<SKRenderVertex> {
        val scene = scene()
        val sprite =
            SKSpriteNode(size = Vector2(size, size)).apply {
                position = Vector2(100f, 100f)
                setScale(scale)
                warpGeometry = grid(dest = mapOf(3 to Vector2(1f - bend / (size * scale), 1f)))
                subdivisionLevels = levels
            }
        scene.addChild(sprite)
        return buildRenderCommands(scene).single().vertices
    }

    @Test
    fun `a cell is cut until it bends under one and a half points in the scene, at most subdivisionLevels times`() {
        // Two triangles per smaller cell, 4^cuts smaller cells.
        assertEquals(6, bentVertices(1.44f).size)
        assertEquals(6 * 4, bentVertices(1.54f).size)
        assertEquals(6 * 4, bentVertices(5.8f).size)
        assertEquals(6 * 16, bentVertices(6.4f).size)
        assertEquals(6 * 4, bentVertices(6.4f, levels = 1).size)
        assertEquals(6, bentVertices(80f, levels = 0).size)
        // After the node's scale.
        assertEquals(6, bentVertices(1.44f, size = 80f, scale = 2f).size)
        assertEquals(6 * 4, bentVertices(1.6f, size = 80f, scale = 2f).size)
    }

    @Test
    fun `a cell is split from its bottom-left corner to its top-right, mapping destinations to sources`() {
        val scene = scene()
        val sprite =
            SKSpriteNode(size = Vector2(100f, 100f)).apply {
                anchorPoint = Vector2.Zero
                warpGeometry = grid(dest = mapOf(3 to Vector2(0.5f, 1f)), source = mapOf(3 to Vector2(0.5f, 0.5f)))
                subdivisionLevels = 0
            }
        scene.addChild(sprite)
        val vertices = buildRenderCommands(scene).single().vertices
        assertEquals(
            listOf(Vector2(0f, 0f), Vector2(100f, 0f), Vector2(50f, 100f)),
            vertices.take(3).map { it.position },
        )
        assertEquals(
            listOf(Vector2(0f, 0f), Vector2(50f, 100f), Vector2(0f, 100f)),
            vertices.drop(3).map { it.position },
        )
        // The renderer's texture coordinates run up from the bottom of the unit rect as 1 − v.
        val topRight = vertices[2]
        assertClose(Vector2(0.5f, 0.5f), Vector2(topRight.u, 1f - topRight.v))
    }

    @Test
    fun `a bent cell's mesh is interpolated bilinearly`() {
        val vertices = bentVertices(80f, levels = 1)
        // The middle of the cut cell: halfway along each side, the top edge being half as long.
        assertTrue(
            vertices.any {
                abs(it.position.x - 80f) < 1e-3f && abs(it.position.y - 100f) < 1e-3f && abs(it.u - 0.5f) < 1e-4f
            },
        )
        assertTrue(vertices.any { abs(it.position.x - 60f) < 1e-3f && abs(it.position.y - 180f) < 1e-3f })
    }

    @Test
    fun `an effect node warps its image across its children's frame`() {
        val scene = scene()
        val effect =
            SKEffectNode().apply {
                position = Vector2(30f, 0f)
                warpGeometry = grid(dest = mapOf(3 to Vector2(0.5f, 1f)))
                subdivisionLevels = 0
            }
        effect.addChild(SKSpriteNode(size = Vector2(80f, 80f)).apply { position = Vector2(70f, 100f) })
        scene.addChild(effect)
        val command = buildRenderCommands(scene).single()
        assertEquals(
            listOf(Vector2(60f, 60f), Vector2(140f, 60f), Vector2(100f, 140f)),
            command.vertices.take(3).map {
                it.position
            },
        )

        effect.shouldEnableEffects = false
        assertEquals(6, buildRenderCommands(scene).single().vertices.size)
    }

    // Actions

    private fun warped(start: SKWarpGeometry?) = SKSpriteNode(size = Vector2(10f, 10f)).apply { warpGeometry = start }

    private fun SKSpriteNode.grid() = warpGeometry as SKWarpGeometryGrid

    @Test
    fun `warp moves both sets of positions in a straight line from the node's own grid`() {
        val start = grid(dest = mapOf(3 to Vector2(0.9f, 0.9f)))
        val target = grid(dest = mapOf(3 to Vector2(0.5f, 0.25f)), source = mapOf(3 to Vector2(0.5f, 0.5f)))
        val node = warped(start)
        val state = SKActionState(SKAction.warp(target, 1.seconds))
        stepAction(state, node, 250.milliseconds)
        assertClose(Vector2(0.8f, 0.7375f), node.grid().destPosition(3))
        assertClose(Vector2(0.875f, 0.875f), node.grid().sourcePosition(3))
        // A grid set while it runs is overwritten.
        node.warpGeometry = grid(dest = mapOf(3 to Vector2(0f, 0f)))
        stepAction(state, node, 250.milliseconds)
        assertClose(Vector2(0.7f, 0.575f), node.grid().destPosition(3))
        stepAction(state, node, 1.seconds)
        assertSame(target, node.warpGeometry)
        // The target is left as it was.
        assertClose(Vector2(0.5f, 0.25f), target.destPosition(3))
    }

    @Test
    fun `warp jumps to its target from no grid or a differently shaped one, and reverses to itself`() {
        val target = grid(dest = mapOf(3 to Vector2(0.5f, 0.25f)))
        for (start in listOf(null, SKWarpGeometryGrid(2, 2))) {
            val node = warped(start)
            stepAction(SKActionState(SKAction.warp(target, 1.seconds)), node, 100.milliseconds)
            assertSame(target, node.warpGeometry)
        }
        val reversed = SKAction.warp(target, 1.seconds).reversed()
        val node = warped(SKWarpGeometryGrid())
        stepAction(SKActionState(reversed), node, 500.milliseconds)
        assertClose(Vector2(0.75f, 0.625f), node.grid().destPosition(3))
    }

    @Test
    fun `warp follows its timing mode`() {
        val action =
            SKAction.warp(grid(dest = mapOf(3 to Vector2(0.5f, 0.25f))), 1.seconds).apply {
                timingMode = SKActionTimingMode.EaseIn
            }
        val node = warped(SKWarpGeometryGrid())
        stepAction(SKActionState(action), node, 500.milliseconds)
        assertTrue(node.grid().destPosition(3).x > 0.8f)
    }

    private val keyframes =
        listOf(
            grid(dest = mapOf(3 to Vector2(0.5f, 1f))),
            grid(dest = mapOf(3 to Vector2(1f, 0.5f))),
            grid(dest = mapOf(3 to Vector2(0.25f, 0.25f))),
        )

    @Test
    fun `animate moves from the node's grid through each warp by its time, lasting until the last`() {
        val action = SKAction.animate(keyframes, listOf(250.milliseconds, 500.milliseconds, 1.seconds))
        assertEquals(1.seconds, action.duration)
        val node = warped(grid(dest = mapOf(3 to Vector2(0.9f, 0.9f))))
        val state = SKActionState(action)
        stepAction(state, node, 100.milliseconds)
        assertClose(Vector2(0.74f, 0.94f), node.grid().destPosition(3))
        stepAction(state, node, 200.milliseconds)
        assertClose(Vector2(0.6f, 0.9f), node.grid().destPosition(3))
        stepAction(state, node, 300.milliseconds)
        assertClose(Vector2(0.85f, 0.45f), node.grid().destPosition(3))
        stepAction(state, node, 1.seconds)
        assertSame(keyframes[2], node.warpGeometry)

        assertEquals(
            500.milliseconds,
            SKAction.animate(keyframes.take(2), listOf(1.5.seconds, 500.milliseconds)).duration,
        )
    }

    @Test
    fun `animate holds its first warp from no grid or a differently shaped one`() {
        for (start in listOf(null, SKWarpGeometryGrid(2, 2))) {
            val node = warped(start)
            val state = SKActionState(SKAction.animate(keyframes.take(2), listOf(250.milliseconds, 500.milliseconds)))
            stepAction(state, node, 100.milliseconds)
            assertClose(Vector2(0.5f, 1f), node.grid().destPosition(3))
            stepAction(state, node, 250.milliseconds)
            assertClose(Vector2(0.7f, 0.8f), node.grid().destPosition(3))
        }
    }

    @Test
    fun `animate puts the node's own warp back only when asked`() {
        val start = grid(dest = mapOf(3 to Vector2(0.9f, 0.9f)))
        val times = listOf(100.milliseconds, 200.milliseconds)
        for (restore in listOf(true, false)) {
            val node = warped(start)
            stepAction(SKActionState(SKAction.animate(keyframes.take(2), times, restore)), node, 1.seconds)
            assertSame(if (restore) start else keyframes[1], node.warpGeometry)
        }
        val bare = warped(null)
        stepAction(SKActionState(SKAction.animate(keyframes.take(2), times, restore = true)), bare, 1.seconds)
        assertNull(bare.warpGeometry)
    }

    @Test
    fun `animate needs one time per warp, and warps of one shape`() {
        assertFailsWith<IllegalArgumentException> { SKAction.animate(emptyList(), emptyList()) }
        assertFailsWith<IllegalArgumentException> { SKAction.animate(keyframes.take(1), listOf(1.seconds, 2.seconds)) }
        assertFailsWith<IllegalArgumentException> {
            SKAction.animate(listOf(SKWarpGeometryGrid(), SKWarpGeometryGrid(3, 3)), listOf(1.seconds, 2.seconds))
        }
    }
}
