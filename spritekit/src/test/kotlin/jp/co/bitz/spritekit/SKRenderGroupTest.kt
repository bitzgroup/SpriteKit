package jp.co.bitz.spritekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SKRenderGroupTest {
    private fun assertNear(
        expected: Vector2,
        actual: Vector2,
    ) {
        assertEquals(expected.x, actual.x, 1e-3f)
        assertEquals(expected.y, actual.y, 1e-3f)
    }

    private val square =
        SKRenderGroup(
            commands = emptyList(),
            corners = listOf(Vector2(70f, 70f), Vector2(150f, 70f), Vector2(150f, 150f), Vector2(70f, 150f)),
        )

    @Test
    fun `the image is as large as the group is drawn`() {
        val threePixelsAPoint = SKAffineTransform(3f, 0f, 0f, 3f, 0f, 0f)

        assertEquals(240 to 240, square.imageSize(threePixelsAPoint, maxSize = 4096))
        assertEquals(100 to 100, square.imageSize(threePixelsAPoint, maxSize = 100))
    }

    @Test
    fun `a rotated group's image follows its edges`() {
        val rotated =
            SKRenderGroup(
                commands = emptyList(),
                corners = listOf(Vector2(0f, 0f), Vector2(0f, 30f), Vector2(-40f, 30f), Vector2(-40f, 0f)),
            )

        assertEquals(30 to 40, rotated.imageSize(SKAffineTransform(1f, 0f, 0f, 1f, 0f, 0f), maxSize = 4096))
        val toImage = rotated.toImage(30, 40)!!
        assertNear(Vector2(0f, 0f), toImage.apply(Vector2(0f, 0f)))
        assertNear(Vector2(30f, 0f), toImage.apply(Vector2(0f, 30f)))
        assertNear(Vector2(0f, 40f), toImage.apply(Vector2(-40f, 0f)))
        assertNear(Vector2(30f, 40f), toImage.apply(Vector2(-40f, 30f)))
    }

    @Test
    fun `the group's corners map to the image's`() {
        val toImage = square.toImage(240, 240)!!

        assertNear(Vector2(0f, 0f), toImage.apply(Vector2(70f, 70f)))
        assertNear(Vector2(240f, 0f), toImage.apply(Vector2(150f, 70f)))
        assertNear(Vector2(240f, 240f), toImage.apply(Vector2(150f, 150f)))
        assertNear(Vector2(120f, 120f), toImage.apply(Vector2(110f, 110f)))
    }

    @Test
    fun `corners without an area have no image`() {
        val flat = SKRenderGroup(emptyList(), listOf(Vector2.Zero, Vector2(10f, 0f), Vector2(10f, 0f), Vector2.Zero))

        assertNull(flat.toImage(10, 1))
    }

    @Test
    fun `a projection maps its rectangle onto the viewport and clip space`() {
        val toPixels =
            SKAffineTransform.fromProjection(SKSceneProjection(-100f, 100f, -50f, 50f), width = 400f, height = 200f)

        assertNear(Vector2(0f, 0f), toPixels.apply(Vector2(-100f, -50f)))
        assertNear(Vector2(400f, 200f), toPixels.apply(Vector2(100f, 50f)))
        val clip = toPixels.toClipSpace(400f, 200f)
        // Column-major: x' = m0·x + m4·y + m12, y' = m1·x + m5·y + m13.
        assertEquals(-1f, clip[0] * -100f + clip[4] * -50f + clip[12], 1e-5f)
        assertEquals(1f, clip[1] * 100f + clip[5] * 50f + clip[13], 1e-5f)
    }
}
