package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SKSpriteTextureOutlineTest {
    private fun mask(solid: (Int, Int) -> Boolean) = SKTexelMask(16, 16, solid)

    private val square = mask { x, y -> x in 4 until 12 && y in 4 until 12 }
    private val disc =
        mask { x, y ->
            val dx = x + 0.5 - 8
            val dy = y + 0.5 - 8
            dx * dx + dy * dy < 36
        }
    private val size = Vector2(16f, 16f)
    private val centered = Vector2(0.5f, 0.5f)

    private fun area(points: List<Vector2>) =
        points.indices.sumOf {
            (points[it] cross points[(it + 1) % points.size]).toDouble()
        } / 2

    @Test
    fun `a square's outline is its edge texels' centers, counterclockwise from the bottom left`() {
        val outline = assertNotNull(placedOutline(square, size, centered, 1f))
        assertEquals(
            listOf(Vector2(-3.5f, -3.5f), Vector2(3.5f, -3.5f), Vector2(3.5f, 3.5f), Vector2(-3.5f, 3.5f)),
            outline,
        )
    }

    @Test
    fun `the size stretches it and the anchor point moves it`() {
        val outline = assertNotNull(placedOutline(square, Vector2(32f, 64f), Vector2.Zero, 1f))
        assertEquals(listOf(Vector2(9f, 18f), Vector2(23f, 18f), Vector2(23f, 46f), Vector2(9f, 46f)), outline)
    }

    @Test
    fun `a lower accuracy keeps more vertices, each within it of the traced outline`() {
        val counts =
            listOf(0f, 0.5f, 1f, 2f, 100f).map { accuracy ->
                val outline = assertNotNull(placedOutline(disc, size, centered, accuracy))
                assertTrue(area(outline) > 0, "$accuracy: $outline")
                outline.size
            }
        assertEquals(counts.sortedDescending(), counts, "$counts")
        assertTrue(counts.first() > counts.last(), "$counts")
        // Every vertex stays on the traced outline, about half a texel inside the disc's radius of 6.
        for (vertex in assertNotNull(placedOutline(disc, size, centered, 0.5f))) {
            assertTrue(abs(hypot(vertex.x, vertex.y) - 5.5f) < 1f, "$vertex")
        }
    }

    @Test
    fun `nothing to trace gives no outline`() {
        assertNull(placedOutline(mask { _, _ -> false }, size, centered, 1f))
        assertNull(placedOutline(mask { x, y -> x == 8 && y == 8 }, size, centered, 1f))
    }

    @Test
    fun `of separate shapes, the one found first from the bottom is traced`() {
        val outline =
            assertNotNull(
                placedOutline(
                    mask {
                            x,
                            y,
                        ->
                        (x in 1 until 5 && y in 1 until 5) || (x in 9 until 15 && y in 9 until 15)
                    },
                    size,
                    centered,
                    0f,
                ),
            )
        assertTrue(outline.all { it.x < 0f && it.y < 0f }, "$outline")
    }
}
