package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Texture bodies, against what Apple's do with the same 64-texel textures at 128 points
 * (tic-tac-toe's `SKPhysicsTextureBodyParityTests`): which texels make the shape, and where its
 * outline lies, to within a texel.
 */
class SKPhysicsTextureBodyTest {
    private fun mask(solid: (Int, Int) -> Boolean) = SKTexelMask(64, 64, solid)

    private fun disc(radiusSquared: Double): (Int, Int) -> Boolean =
        { x, y ->
            val dx = x + 0.5 - 32
            val dy = y + 0.5 - 32
            dx * dx + dy * dy < radiusSquared
        }

    private val square = mask { x, y -> x in 16 until 48 && y in 16 until 48 }

    /** A scene holding a body of [shape] at (200, 200), for point queries. */
    private class Probe(
        shape: SKPhysicsShape,
    ) {
        val body = SKPhysicsBody(shape)
        val scene =
            SKScene(Vector2(400f, 400f)).also { scene ->
                scene.addChild(SKNode().also { it.position = Vector2(200f, 200f) }.also { it.physicsBody = body })
            }

        fun contains(
            x: Float,
            y: Float,
        ) = scene.physicsWorld.body(Vector2(200f + x, 200f + y)) === body

        /** Where the body starts, scanning from [x0] in steps of [dx] along y = [y]. */
        fun edge(
            x0: Float,
            dx: Float,
            y: Float = 0f,
        ): Float {
            var x = x0
            while (!contains(x, y) && abs(x) < 80f) x += dx
            return x
        }
    }

    private fun probe(mask: SKTexelMask) = Probe(assertNotNull(outlineShape(mask, Vector2(128f, 128f))))

    private fun assertNear(
        expected: Double,
        actual: Float,
        tolerance: Double,
        message: String,
    ) = assertTrue(abs(expected - actual) <= tolerance, "$message: $actual, Apple's $expected")

    @Test
    fun `the outline lies within a texel of Apple's`() {
        val square = probe(square)
        // Apple's edges: left between -31.5 and -31.25, right between 30.25 and 30.5.
        assertNear(-31.4, square.edge(-40f, 0.25f), 1.0, "left")
        assertNear(30.4, square.edge(40f, -0.25f), 1.0, "right")
        assertNear(0.1708, square.body.area, 0.1708 * 0.05, "area")
        assertNear(0.3074, probe(mask(disc(576.0))).body.area, 0.3074 * 0.05, "disc area")
        val full = probe(mask { _, _ -> true })
        assertNear(-63.4, full.edge(-70f, 0.25f), 1.0, "full left")
        assertNear(0.7055, full.body.area, 0.7055 * 0.05, "full area")
    }

    @Test
    fun `a concave shape keeps its notch and holes are filled`() {
        val l = probe(mask { x, y -> (x in 8 until 56 && y in 8 until 24) || (x in 8 until 24 && y in 8 until 56) })
        assertTrue(l.contains(-40f, -40f) && l.contains(40f, -40f) && l.contains(-40f, 40f))
        assertTrue(!l.contains(0f, 0f) && !l.contains(40f, 40f))
        val ring = probe(mask { x, y -> disc(784.0)(x, y) && !disc(196.0)(x, y) })
        assertTrue(ring.contains(0f, 0f))
        assertNear(0.4238, ring.body.area, 0.4238 * 0.05, "ring area")
    }

    @Test
    fun `only the shape found first scanning rows from the bottom makes the body`() {
        fun only(
            mask: SKTexelMask,
            inside: Pair<Float, Float>,
            outside: Pair<Float, Float>,
        ) {
            val probe = probe(mask)
            assertTrue(probe.contains(inside.first, inside.second), "inside $inside")
            assertTrue(!probe.contains(outside.first, outside.second), "outside $outside")
        }
        // A small blob bottom left wins over a big one top right.
        only(
            mask {
                    x,
                    y,
                ->
                (x in 4 until 12 && y in 4 until 12) || (x in 30 until 60 && y in 30 until 60)
            },
            -48f to -48f,
            30f to 30f,
        )
        // Bottom right wins over top left.
        only(
            mask {
                    x,
                    y,
                ->
                (x in 4 until 20 && y in 44 until 60) || (x in 44 until 60 && y in 4 until 20)
            },
            40f to -40f,
            -40f to 40f,
        )
        // The one reaching lower wins, though it's on the right.
        only(
            mask {
                    x,
                    y,
                ->
                (x in 4 until 20 && y in 24 until 40) || (x in 44 until 60 && y in 20 until 36)
            },
            40f to -10f,
            -40f to 0f,
        )
    }

    @Test
    fun `shapes touching at a corner make one body`() {
        val probe =
            probe(
                mask {
                        x,
                        y,
                    ->
                    (x in 16 until 32 && y in 16 until 32) || (x in 32 until 48 && y in 32 until 48)
                },
            )
        assertTrue(probe.contains(-16f, -16f) && probe.contains(16f, 16f))
        assertNear(0.0852, probe.body.area, 0.0852 * 0.08, "area")
    }

    @Test
    fun `too small a shape makes no body`() {
        for (n in 1..2) assertNull(
            outlineShape(
                mask {
                        x,
                        y,
                    ->
                    x in 30 until 30 + n && y in 30 until 30 + n
                },
                Vector2(128f, 128f),
            ),
        )
        assertNull(outlineShape(mask { x, y -> y == 32 && x in 8 until 56 }, Vector2(128f, 128f)))
        assertNull(outlineShape(mask { _, _ -> false }, Vector2(128f, 128f)))
        assertNotNull(outlineShape(mask { x, y -> x in 30 until 34 && y in 30 until 34 }, Vector2(128f, 128f)))
    }

    @Test
    fun `the size stretches the outline`() {
        val narrow = Probe(assertNotNull(outlineShape(square, Vector2(64f, 128f))))
        // Apple's: right edge between 15.25 and 15.5, top between 30.25 and 30.5.
        assertNear(15.4, narrow.edge(20f, -0.25f), 0.5, "right")
        assertTrue(narrow.contains(0f, 30f) && !narrow.contains(0f, 33f))
        assertNear(0.0854, narrow.body.area, 0.0854 * 0.05, "area")
    }

    @Test
    fun `a texel counts when its alpha is above the threshold`() {
        // Alpha 4 × column over rows 8 to 55, read top row first as the texture holds them.
        val bytes = ByteArray(64 * 64 * 4)
        for (rowFromTop in 0 until 64) {
            for (column in 0 until 64) {
                if (63 - rowFromTop in 8 until 56) bytes[(rowFromTop * 64 + column) * 4 + 3] = (column * 4).toByte()
            }
        }
        val pixels = SKTexturePixels(64, 64, bytes)
        // Apple's left edges, where the first column above the threshold starts.
        for ((threshold, appleLeft) in listOf(
            0f to -61.5,
            0.05f to -55.5,
            0.25f to -31.25,
            0.5f to 0.5,
            0.75f to 32.5,
        )) {
            val probe = Probe(assertNotNull(outlineShape(alphaMask(pixels, threshold), Vector2(128f, 128f))))
            assertNear(appleLeft, probe.edge(-70f, 0.25f), 1.0, "threshold $threshold")
        }
        assertNull(outlineShape(alphaMask(pixels, 1f), Vector2(128f, 128f)))
        assertEquals(0.05f, DEFAULT_TEXTURE_BODY_ALPHA_THRESHOLD)
    }

    @Test
    fun `a texture body is dynamic with the default density`() {
        val body = SKPhysicsBody(assertNotNull(outlineShape(square, Vector2(128f, 128f))))
        assertTrue(body.isDynamic)
        assertNear(body.area.toDouble(), body.mass, 1e-4, "mass")
    }
}
