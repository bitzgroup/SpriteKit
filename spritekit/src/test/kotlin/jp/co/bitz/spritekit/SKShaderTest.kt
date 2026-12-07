package jp.co.bitz.spritekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class SKShaderTest {
    @Test
    fun `uniformNamed returns null when no uniform has been added`() {
        val shader = SKShader(source = "void main() {}")

        assertNull(shader.uniformNamed("u_Missing"))
    }

    @Test
    fun `uniformNamed finds a uniform passed to the constructor`() {
        val uniform = SKUniform("u_Intensity", 0.5f)
        val shader = SKShader(source = "void main() {}", uniforms = mutableListOf(uniform))

        assertSame(uniform, shader.uniformNamed("u_Intensity"))
    }

    @Test
    fun `addUniform appends a new uniform`() {
        val shader = SKShader(source = "void main() {}")

        shader.addUniform(SKUniform("u_Intensity", 1f))

        assertEquals(1, shader.uniforms.size)
        assertEquals("u_Intensity", shader.uniforms.single().name)
    }

    @Test
    fun `addUniform replaces an existing uniform with the same name`() {
        val shader = SKShader(source = "void main() {}")
        shader.addUniform(SKUniform("u_Intensity", 1f))

        shader.addUniform(SKUniform("u_Intensity", 0.25f))

        assertEquals(1, shader.uniforms.size)
        assertEquals(SKUniformValue.FloatValue(0.25f), shader.uniforms.single().value)
    }

    @Test
    fun `grayscale defaults to full intensity and exposes it as a named uniform`() {
        val shader = SKShader.grayscale()

        val uniform = shader.uniformNamed("u_Intensity")
        assertEquals(SKUniformValue.FloatValue(1f), uniform?.value)
        assertTrue(shader.source.contains("u_Intensity"))
    }

    @Test
    fun `grayscale honors a custom intensity`() {
        val shader = SKShader.grayscale(intensity = 0.3f)

        assertEquals(SKUniformValue.FloatValue(0.3f), shader.uniformNamed("u_Intensity")?.value)
    }

    @Test
    fun `SKUniform's float constructor wraps its value in a FloatValue`() {
        val uniform = SKUniform("u_Intensity", 0.75f)

        assertEquals(SKUniformValue.FloatValue(0.75f), uniform.value)
    }

    @Test
    fun `SKUniform's vectorFloat2 constructor wraps its value in a Vector2Value`() {
        val uniform = SKUniform("u_Resolution", Vector2(1920f, 1080f))

        assertEquals(SKUniformValue.Vector2Value(Vector2(1920f, 1080f)), uniform.value)
    }

    // SKUniform's `texture` constructor (SKUniformValue.TextureValue) is intentionally not
    // exercised here: it needs a real SKTexture, which needs a real android.graphics.Bitmap --
    // not constructible from a plain JVM unit test with no Robolectric/mocking dependency, same
    // reason no other test in this suite ever constructs an SKTexture. Its shape mirrors the
    // float/vectorFloat2 constructors above closely enough that this is a low-risk gap.

    @Test
    fun `an attribute value reads as a float or a vector`() {
        assertEquals(0.25f, SKAttributeValue(0.25f).floatValue)
        assertEquals(Vector2(0.25f, 0f), SKAttributeValue(0.25f).vectorFloat2Value)
        assertEquals(Vector2(1f, 2f), SKAttributeValue(Vector2(1f, 2f)).vectorFloat2Value)
    }

    @Test
    fun `a sprite draws with its shader and its own attribute values`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val shader = SKShader("void main() { gl_FragColor = vec4(a_level); }")
        shader.attributes += SKAttribute("a_level", SKAttributeType.Float)
        val sprites = List(2) { SKSpriteNode(size = Vector2(4f, 4f)).apply { this.shader = shader } }
        sprites.forEach(scene::addChild)
        sprites[0].setValue(SKAttributeValue(0.5f), forAttribute = "a_level")

        val commands = buildRenderCommands(scene)

        assertSame(shader, commands[0].shader)
        assertEquals(0.5f, commands[0].attributeValues["a_level"]?.floatValue)
        assertNull(commands[1].attributeValues["a_level"])
        assertEquals(0.5f, sprites[0].value(forAttributeNamed = "a_level")?.floatValue)
        assertNull(sprites[1].value(forAttributeNamed = "a_level"))
    }

    @Test
    fun `copying a node copies its attribute values and shares its shaders`() {
        val shader = SKShader("void main() {}")
        val sprite = SKSpriteNode().apply { this.shader = shader }
        sprite.setValue(SKAttributeValue(1f), forAttribute = "a_level")
        val shape =
            SKShapeNode().apply {
                fillShader = shader
                strokeShader = shader
            }
        val emitter = SKEmitterNode().apply { this.shader = shader }

        val spriteCopy = sprite.copy()
        spriteCopy.setValue(SKAttributeValue(2f), forAttribute = "a_level")

        assertSame(shader, spriteCopy.shader)
        assertEquals(1f, sprite.value(forAttributeNamed = "a_level")?.floatValue)
        assertSame(shader, shape.copy().fillShader)
        assertSame(shader, shape.copy().strokeShader)
        assertSame(shader, emitter.copy().shader)
    }

    @Test
    fun `every particle draws with its emitter's shader`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val shader = SKShader("void main() { gl_FragColor = SKDefaultShading(); }")
        val emitter =
            SKEmitterNode().apply {
                particleBirthRate = 10f
                particleLifetime = 10f
                particleSize = Vector2(4f, 4f)
                this.shader = shader
            }
        scene.addChild(emitter)
        stepEmitters(scene, 1.seconds)

        val commands = buildRenderCommands(scene)

        assertEquals(10, commands.size)
        assertTrue(commands.all { it.shader === shader })
    }

    @Test
    fun `a stroke triangle is measured along its contour's segment nearest it, after the contours before it`() {
        val square = listOf(Vector2(0f, 0f), Vector2(10f, 0f), Vector2(10f, 10f), Vector2(0f, 10f))
        val line = listOf(Vector2(0f, 20f), Vector2(5f, 20f))
        val vertices =
            listOf(
                // Along the first segment, from the start
                Vector2(0f, -1f),
                Vector2(0f, 1f),
                Vector2(10f, -1f),
                // Along the closing segment, back to the start: the contour's whole length there
                Vector2(-1f, 10f),
                Vector2(-1f, 0f),
                Vector2(1f, 0f),
                // The second contour
                Vector2(0f, 19f),
                Vector2(0f, 21f),
                Vector2(5f, 19f),
            )

        val distances =
            strokeDistancesOf(
                listOf(SKFlattenedContour(square, closed = true), SKFlattenedContour(line, closed = false)),
                vertices,
                listOf(0..5, 6..8),
            )

        assertEquals(listOf(0f, 0f, 10f, 30f, 40f, 40f, 40f, 40f, 45f), distances.toList())
    }
}
