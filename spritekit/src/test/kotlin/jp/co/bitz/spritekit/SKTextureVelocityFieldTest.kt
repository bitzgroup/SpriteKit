package jp.co.bitz.spritekit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The texture-driven velocity field against Apple's, recorded on iOS/tvOS simulators
 * (tic-tac-toe's `SKTextureVelocityFieldParityTests`): the texture is a table indexed by the
 * body's velocity.
 */
class SKTextureVelocityFieldTest {
    /** [width]×[height] pixels, each [color] (premultiplied RGBA bytes). */
    private fun solid(
        vararg color: Int,
        width: Int = 1,
        height: Int = 1,
    ): SKTexturePixels = SKTexturePixels(width, height, ByteArray(width * height * 4) { color[it % 4].toByte() })

    /** 256×256: red is the column, green the row from the bottom. */
    private val gradient =
        SKTexturePixels(
            256,
            256,
            ByteArray(256 * 256 * 4) { i ->
                val pixel = i / 4
                val column = pixel % 256
                val rowFromTop = pixel / 256
                when (i % 4) {
                    0 -> column
                    1 -> 255 - rowFromTop
                    2 -> 128
                    else -> 255
                }.toByte()
            },
        )

    /** A velocity field at (200, 200) with [configure] applied. */
    private fun placement(configure: SKFieldNode.() -> Unit = {}): SKFieldPlacement {
        val field = SKFieldNode.velocityField(Vector2(1f, 0f)).apply(configure)
        return SKFieldPlacement(
            field,
            Vector2(200f, 200f),
            field.zRotation,
            scale = Vector2(field.xScale, field.yScale),
        )
    }

    /** The velocity [pixels] set on a body at [at] moving at [from]. */
    private fun velocity(
        pixels: SKTexturePixels,
        placement: SKFieldPlacement = placement(),
        at: Vector2 = Vector2(350f, 200f),
        from: Vector2 = Vector2.Zero,
    ): Vector2 = textureFieldVelocity(placement, SKFieldSubject(at, from), pixels)

    /** The gradient's column and row from the bottom that set [v]. */
    private fun texel(v: Vector2): Pair<Int, Int> =
        (v.x * 127f / 150f + 127f).roundToInt() to (v.y * 127f / 150f + 127f).roundToInt()

    private fun mps(
        c: Float,
        alpha: Float = 255f,
    ): Float = (c - 127f) / 127f * 150f * alpha / 255f

    private fun assertVector(
        x: Float,
        y: Float,
        actual: Vector2,
        tolerance: Float = 0.01f,
    ) {
        assertTrue(abs(actual.x - x) <= tolerance && abs(actual.y - y) <= tolerance, "expected ($x, $y), was $actual")
    }

    @Test
    fun `a texel sets the velocity`() {
        assertVector(mps(255f), mps(128f), velocity(solid(255, 128, 0, 255), from = Vector2(0f, 20f)))
        assertVector(-150f, 0f, velocity(solid(0, 127, 255, 255)))
        assertVector(mps(192f), mps(64f), velocity(solid(192, 64, 128, 255)))
        assertVector(mps(64f, 128f), mps(64f, 128f), velocity(solid(64, 64, 64, 128)))
        assertVector(0f, 0f, velocity(solid(0, 0, 0, 0)))
    }

    @Test
    fun `strength and scale count squared`() {
        val t = solid(255, 128, 128, 255)
        assertVector(mps(255f) * 4f, mps(128f) * 4f, velocity(t, placement { strength = 2f }))
        assertVector(mps(255f) / 4f, mps(128f) / 4f, velocity(t, placement { strength = 0.5f }))
        assertVector(mps(255f), mps(128f), velocity(t, placement { strength = -1f }))
        assertVector(0f, 0f, velocity(t, placement { strength = 0f }))
        assertVector(mps(255f) * 2f, mps(128f) * 2f, velocity(t, placement { xScale = 2f }))
        assertVector(
            mps(255f) * 16f,
            mps(128f) * 16f,
            velocity(
                t,
                placement {
                    strength = 2f
                    setScale(2f)
                },
            ),
            0.1f,
        )
    }

    @Test
    fun `falloff counts squared`() {
        val t = solid(255, 128, 128, 255)
        val at = Vector2(260f, 200f)
        assertVector(mps(255f) * 6.25f, mps(128f) * 6.25f, velocity(t, placement { falloff = 1f }, at), 0.05f)
        val scaled =
            placement {
                falloff = 1f
                setScale(2f)
            }
        assertVector(mps(255f) * 100f, mps(128f) * 100f, velocity(t, scaled, at), 0.5f)
        val near =
            placement {
                falloff = 1f
                minimumRadius = 75f
                setScale(2f)
            }
        assertVector(mps(255f) * 16f, mps(128f) * 16f, velocity(t, near, at), 0.1f)
    }

    @Test
    fun `the body's velocity picks the texel`() {
        assertEquals(128 to 127, texel(velocity(gradient)))
        assertEquals(128 to 127, texel(velocity(gradient, at = Vector2(10f, 390f))))
        assertEquals(129 to 127, texel(velocity(gradient, from = Vector2(1f, 0f))))
        assertEquals(139 to 127, texel(velocity(gradient, from = Vector2(7f, 0f))))
        assertEquals(162 to 127, texel(velocity(gradient, from = Vector2(20f, 0f))))
        assertEquals(128 to 93, texel(velocity(gradient, from = Vector2(0f, 20f))))
        assertEquals(128 to 162, texel(velocity(gradient, from = Vector2(0f, -20f))))
        assertEquals(179 to 59, texel(velocity(gradient, from = Vector2(30f, 40f))))
        val scaled = velocity(gradient, placement { setScale(2f) }, from = Vector2(20f, 0f))
        assertEquals(162 to 127, texel(scaled * 0.25f), "the scale doesn't move the texel")
    }

    @Test
    fun `the field's rotation turns the velocity`() {
        val quarter = placement { zRotation = (PI / 2).toFloat() }
        assertEquals(93 to 127, texel(velocity(gradient, quarter, from = Vector2(0f, 20f))))
        assertEquals(117 to 95, texel(velocity(gradient, placement { zRotation = 0.3f }, from = Vector2(0f, 20f))))
        assertVector(mps(255f), mps(128f), velocity(solid(255, 128, 128, 255), quarter))
    }

    @Test
    fun `a velocity outside the texture stops the body`() {
        val edges =
            mapOf(
                1 to listOf(-150f to false, -149.5f to true, 149.5f to true, 150f to false),
                2 to listOf(-150f to false, -149.5f to true, 74.5f to true, 75f to false),
                3 to listOf(-100f to false, -99.5f to true, 99.5f to true, 100f to false),
                4 to listOf(-112.5f to false, -112f to true, 74.5f to true, 75f to false),
            )
        for ((n, cases) in edges) {
            val t = solid(255, 255, 128, 255, width = n, height = n)
            for ((speed, acts) in cases) {
                assertEquals(acts, velocity(t, from = Vector2(speed, 0f)).x != 0f, "$n px, dx $speed")
                assertEquals(acts, velocity(t, from = Vector2(0f, speed)).x != 0f, "$n px, dy $speed")
            }
        }
        assertVector(-150f, 0f, velocity(gradient, from = Vector2(-75.5f, 0f)))
        assertVector(0f, 0f, velocity(gradient, from = Vector2(-76f, 0f)))
    }

    @Test
    fun `the texture property reads back as on Apple`() {
        val radial = SKFieldNode.radialGravityField()
        assertNull(radial.texture)
        val field = SKFieldNode.velocityField(Vector2(1f, 0f))
        assertNull(field.texture)
        assertEquals(SKFieldNode.TEXTURE_FIELD_DIRECTION, Vector2(Float.MAX_VALUE, Float.MAX_VALUE))
        val subject = SKFieldSubject(Vector2(260f, 200f), Vector2(0f, 10f))
        val placement = SKFieldPlacement(field, Vector2(200f, 200f), 0f)
        assertVector(150f, 0f, fieldOverrideVelocity(placement, subject)!!)
        field.direction = SKFieldNode.TEXTURE_FIELD_DIRECTION
        assertNull(fieldOverrideVelocity(placement, subject), "a texture field without its texture sets nothing")
    }
}
