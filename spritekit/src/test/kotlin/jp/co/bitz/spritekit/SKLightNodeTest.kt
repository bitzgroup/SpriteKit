package jp.co.bitz.spritekit

import android.graphics.Color
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Which sprites [SKLightNode]s light and which cast their shadows, as the renderer is told, and
 * what [normalMapPixels] makes. The lighting itself is drawn on the GPU; Apple's behavior is
 * recorded by the sample app's `SKLightNodeParityTests` on iOS/tvOS simulators.
 */
class SKLightNodeTest {
    private fun assertClose(
        expected: Vector2,
        actual: Vector2,
    ) {
        assertTrue(
            abs(expected.x - actual.x) < 1e-4f && abs(expected.y - actual.y) < 1e-4f,
            "expected $expected, was $actual",
        )
    }

    private fun scene(): SKScene = SKScene(size = Vector2(200f, 100f))

    private fun lighting(scene: SKScene): SKSceneLighting? = sceneLighting(scene, affineTransformOf { it })

    private fun floor(lightingBitMask: Int = 1): SKSpriteNode =
        SKSpriteNode(size = Vector2(200f, 100f)).apply {
            position = Vector2(100f, 50f)
            this.lightingBitMask = lightingBitMask
        }

    @Test
    fun `a light and a sprite start with Apple's defaults`() {
        val light = SKLightNode()
        assertTrue(light.isEnabled)
        assertEquals(Color.WHITE, light.lightColor)
        assertEquals(Color.BLACK, light.ambientColor)
        assertEquals(0x80000000.toInt(), light.shadowColor)
        assertEquals(1f, light.falloff)
        assertEquals(1, light.categoryBitMask)

        val sprite = SKSpriteNode()
        assertEquals(0, sprite.lightingBitMask)
        assertEquals(0, sprite.shadowCastBitMask)
        assertEquals(0, sprite.shadowedBitMask)
        assertNull(sprite.normalTexture)
    }

    @Test
    fun `copies keep the lighting properties`() {
        val light =
            SKLightNode().apply {
                isEnabled = false
                lightColor = Color.RED
                ambientColor = Color.BLUE
                shadowColor = Color.GREEN
                falloff = 2f
                categoryBitMask = 6
            }
        val lightCopy = light.copy()
        assertFalse(lightCopy.isEnabled)
        assertEquals(Color.RED, lightCopy.lightColor)
        assertEquals(Color.BLUE, lightCopy.ambientColor)
        assertEquals(Color.GREEN, lightCopy.shadowColor)
        assertEquals(2f, lightCopy.falloff)
        assertEquals(6, lightCopy.categoryBitMask)

        val sprite =
            SKSpriteNode().apply {
                lightingBitMask = 1
                shadowCastBitMask = 2
                shadowedBitMask = 4
            }
        val spriteCopy = sprite.copy()
        assertEquals(1, spriteCopy.lightingBitMask)
        assertEquals(2, spriteCopy.shadowCastBitMask)
        assertEquals(4, spriteCopy.shadowedBitMask)
    }

    @Test
    fun `a scene without enabled lights has no lighting`() {
        val scene = scene()
        assertNull(lighting(scene))
        scene.addChild(SKLightNode().apply { isEnabled = false })
        assertNull(lighting(scene))
    }

    @Test
    fun `lights are found anywhere in the scene, in tree order, up to eight, in scene coordinates`() {
        val scene = scene()
        val parent =
            SKNode().apply {
                position = Vector2(50f, 50f)
                setScale(0.5f)
            }
        scene.addChild(parent)
        parent.addChild(SKLightNode().apply { position = Vector2(100f, 0f) })
        repeat(MAX_LIGHTS + 2) { scene.addChild(SKLightNode().apply { categoryBitMask = 1 shl it }) }

        val lighting = assertNotNull(lighting(scene))
        assertEquals(MAX_LIGHTS, lighting.lights.size)
        assertClose(Vector2(100f, 50f), lighting.lights[0].scenePosition)
        assertEquals(1, lighting.lights[1].categoryBitMask)
        // A quarter of the scene's smaller side.
        assertEquals(25f, lighting.height)
    }

    @Test
    fun `lighting maps a camera's space back into the scene's`() {
        val scene = scene()
        val camera =
            SKCameraNode().apply {
                position = Vector2(100f, 50f)
                setScale(2f)
            }
        scene.addChild(camera)
        scene.camera = camera
        scene.addChild(SKLightNode().apply { position = Vector2(120f, 50f) })

        val lighting = assertNotNull(sceneLighting(scene, affineTransformOf { scene.convertTo(it, camera) }))
        assertClose(Vector2(10f, 0f), lighting.lights.single().referencePosition)
        assertClose(Vector2(120f, 50f), lighting.referenceToScene.apply(Vector2(10f, 0f)))
    }

    @Test
    fun `a sprite is lit by the enabled lights its lighting bit mask selects`() {
        val scene = scene()
        scene.addChild(SKLightNode().apply { categoryBitMask = 1 })
        scene.addChild(SKLightNode().apply { categoryBitMask = 2 })
        scene.addChild(SKLightNode().apply { categoryBitMask = 4 })
        val lighting = assertNotNull(lighting(scene))

        assertEquals(0b101, lighting.lightsFor(5))
        assertEquals(0, lighting.lightsFor(8))
        assertNull(lighting.litFor(floor(lightingBitMask = 0)))
        assertEquals(0b011, assertNotNull(lighting.litFor(floor(lightingBitMask = 3))).lights)
    }

    @Test
    fun `only commands built with lighting carry it, and a sprite with a shader isn't lit`() {
        val scene = scene()
        scene.addChild(SKLightNode())
        val lit = floor()
        val shaded = floor().apply { shader = SKShader.grayscale() }
        val unlit = floor(lightingBitMask = 0)
        scene.addChild(lit)
        scene.addChild(shaded)
        scene.addChild(unlit)

        assertTrue(buildRenderCommands(scene).all { it.lit == null })
        val lighting = assertNotNull(lighting(scene))
        val commands = buildRenderCommands(scene, lighting = lighting)
        assertSame(lighting, assertNotNull(commands[0].lit).lighting)
        assertNull(commands[0].lit?.normalTexture)
        assertNull(commands[1].lit)
        assertNull(commands[2].lit)
    }

    @Test
    fun `a visible caster is recorded for the lights its shadow cast bit mask selects`() {
        val scene = scene()
        scene.addChild(SKLightNode().apply { categoryBitMask = 1 })
        scene.addChild(SKLightNode().apply { categoryBitMask = 2 })
        val caster = SKSpriteNode(size = Vector2(20f, 20f)).apply { shadowCastBitMask = 2 }
        val faint =
            SKSpriteNode(size = Vector2(20f, 20f)).apply {
                shadowCastBitMask = 3
                alpha = 0.1f
            }
        val hidden =
            SKSpriteNode(size = Vector2(20f, 20f)).apply {
                shadowCastBitMask = 3
                isHidden = true
            }
        val clear =
            SKSpriteNode(size = Vector2(20f, 20f)).apply {
                shadowCastBitMask = 3
                alpha = 0f
            }
        listOf(caster, faint, hidden, clear).forEach(scene::addChild)
        val lighting = assertNotNull(lighting(scene))
        buildRenderCommands(scene, lighting = lighting)

        assertEquals(1, lighting.casters[0].size)
        assertEquals(2, lighting.casters[1].size)
        assertTrue(lighting.hasShadows)
    }

    @Test
    fun `a cropped caster casts its whole shadow`() {
        val scene = scene()
        scene.addChild(SKLightNode())
        val crop = SKCropNode().apply { maskNode = SKSpriteNode(size = Vector2(5f, 5f)) }
        crop.addChild(SKSpriteNode(size = Vector2(20f, 20f)).apply { shadowCastBitMask = 1 })
        scene.addChild(crop)
        val lighting = assertNotNull(lighting(scene))
        val commands = buildRenderCommands(scene, lighting = lighting)

        assertNotNull(commands.single().mask)
        assertNull(lighting.casters[0].single().mask)
    }

    @Test
    fun `a scene's own texture is lit in its parent's space`() {
        val scene = scene().apply { position = Vector2(10f, 0f) }
        scene.addChild(SKLightNode().apply { position = Vector2(20f, 30f) })
        val lighting = assertNotNull(subtreeLighting(scene))
        assertClose(Vector2(30f, 30f), lighting.lights.single().referencePosition)
        assertClose(Vector2(20f, 30f), lighting.referenceToScene.apply(Vector2(30f, 30f)))
    }

    @Test
    fun `an inverted transform undoes it`() {
        val transform = SKAffineTransform(2f, 1f, -1f, 3f, 5f, -7f)
        val point = Vector2(3f, 4f)
        assertClose(point, transform.inverted().apply(transform.apply(point)))
    }

    // generatingNormalMap: Apple's texels, recorded on iOS/tvOS simulators.

    private fun texel(
        bytes: ByteArray,
        width: Int,
        x: Int,
        y: Int,
    ): List<Int> = (0 until 4).map { bytes[(y * width + x) * 4 + it].toInt() and 0xFF }

    @Test
    fun `a flat texture makes Apple's flat normal`() {
        val bytes = normalMapPixels(4, 4, smoothness = 0f, contrast = 1f) { _, _ -> 0.5f }
        assertEquals(listOf(127, 127, 255, 255), texel(bytes, 4, 1, 1))
    }

    @Test
    fun `a normal faces down the luma slope times the contrast`() {
        // A bright column at x = 8: the slope beside it is a half, so the normal is
        // normalize(∓0.5, 0, 1).
        val bytes = normalMapPixels(16, 4, smoothness = 0f, contrast = 1f) { x, _ -> if (x == 8) 1f else 0f }
        assertEquals(listOf(70, 127, 241, 255), texel(bytes, 16, 7, 2))
        assertEquals(listOf(184, 127, 241, 255), texel(bytes, 16, 9, 2))
        assertEquals(listOf(127, 127, 255, 255), texel(bytes, 16, 8, 2))
        // A slope down the rows faces the normal up, green.
        val rows = normalMapPixels(4, 16, smoothness = 0f, contrast = 2f) { _, y -> if (y == 8) 1f else 0f }
        assertEquals(listOf(127, 217, 217, 255), texel(rows, 4, 1, 7))
    }

    @Test
    fun `an edge texel stands in for its missing neighbor`() {
        val bytes = normalMapPixels(4, 1, smoothness = 0f, contrast = 1f) { x, _ -> x / 3f }
        // At x = 0 the slope is (l(1) − l(0)) / 2.
        val n = 1f / 6f
        val length = kotlin.math.sqrt(n * n + 1f)
        assertEquals(kotlin.math.floor((-n / length + 1f) / 2f * 255f).toInt(), texel(bytes, 4, 0, 0)[0])
    }

    @Test
    fun `smoothing spreads a slope over up to four texels either side`() {
        val impulse = { x: Int, _: Int -> if (x == 8) 1f else 0f }
        val flat = listOf(127, 127, 255, 255)
        val smoothed = normalMapPixels(16, 4, smoothness = 1f, contrast = 1f, luma = impulse)
        assertTrue(((4..7) + (9..12)).all { texel(smoothed, 16, it, 2) != flat })
        assertEquals(flat, texel(smoothed, 16, 3, 2))
        assertEquals(flat, texel(smoothed, 16, 13, 2))
        assertEquals(
            (0 until 16).map { texel(smoothed, 16, it, 2) },
            (0 until 16).map { texel(normalMapPixels(16, 4, 3f, 1f, impulse), 16, it, 2) },
        )
    }
}
