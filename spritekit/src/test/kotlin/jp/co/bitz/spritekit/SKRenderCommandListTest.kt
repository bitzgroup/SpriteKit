package jp.co.bitz.spritekit

import android.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class SKRenderCommandListTest {
    @Test
    fun `an untextured sprite produces a command with a null texture and its world-space quad`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val sprite = SKSpriteNode(size = Vector2(4f, 2f)).apply { position = Vector2(10f, 20f) }
        scene.addChild(sprite)

        val commands = buildRenderCommands(scene)

        assertEquals(1, commands.size)
        val command = commands.single()
        assertNull(command.texture)
        assertEquals(
            listOf(
                Vector2(8f, 19f),
                Vector2(12f, 19f),
                Vector2(12f, 21f),
                Vector2(8f, 19f),
                Vector2(12f, 21f),
                Vector2(8f, 21f),
            ),
            command.vertices.map { it.position },
        )
    }

    @Test
    fun `a sprite with no shader produces a command with a null shader`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKSpriteNode(size = Vector2(4f, 2f)))

        assertNull(buildRenderCommands(scene).single().shader)
    }

    @Test
    fun `a sprite's shader carries through to its render command`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val shader = SKShader.grayscale()
        scene.addChild(SKSpriteNode(size = Vector2(4f, 2f)).apply { this.shader = shader })

        assertSame(shader, buildRenderCommands(scene).single().shader)
    }

    @Test
    fun `a hidden sprite is excluded`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKSpriteNode(size = Vector2(4f, 2f)).apply { isHidden = true })

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `a sprite under a hidden ancestor is excluded`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val layer = SKNode().apply { isHidden = true }
        scene.addChild(layer)
        layer.addChild(SKSpriteNode(size = Vector2(4f, 2f)))

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `a fully transparent sprite is excluded`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKSpriteNode(size = Vector2(4f, 2f)).apply { alpha = 0f })

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `alpha accumulates multiplicatively down the tree`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val layer = SKNode().apply { alpha = 0.5f }
        scene.addChild(layer)
        layer.addChild(SKSpriteNode(size = Vector2(4f, 2f)).apply { alpha = 0.5f })

        val command = buildRenderCommands(scene).single()

        assertEquals(0.25f, command.color.a)
    }

    @Test
    fun `an untextured sprite draws in its color whatever its colorBlendFactor`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKSpriteNode(size = Vector2(4f, 2f), color = 0x8000FF00.toInt()).apply { colorBlendFactor = 0f })

        val color = buildRenderCommands(scene).single().color

        assertEquals(SKVertexColor(0f, 1f, 0f, 128f / 255f), color)
    }

    @Test
    fun `a colorBlendFactor of zero leaves the tint at white`() {
        assertEquals(SKVertexColor(1f, 1f, 1f, 1f), tintedVertexColor(0x8000FF00.toInt(), 0f, 1f, tintsAlpha = true))
    }

    @Test
    fun `a colorBlendFactor of one multiplies by the color, its alpha included`() {
        assertEquals(
            SKVertexColor(0f, 1f, 0f, 0.25f),
            tintedVertexColor(0x8000FF00.toInt(), 1f, 0.5f, tintsAlpha = true).let { it.copy(a = round2(it.a)) },
        )
    }

    @Test
    fun `a colorBlendFactor in between mixes the color in, as Apple does`() {
        // Apple: white text, color (1, 0, 0, 0.5), factor 0.5 -> premultiplied (191, 95, 95, 191)
        val tint = tintedVertexColor(0x80FF0000.toInt(), 0.5f, 1f, tintsAlpha = true)

        assertEquals(1f, tint.r)
        assertEquals(0.5f, tint.g)
        assertEquals(0.5f, tint.b)
        assertEquals(0.75f, round2(tint.a))
    }

    @Test
    fun `a colorBlendFactor outside zero to one is clamped`() {
        assertEquals(tintedVertexColor(0xFFFF0000.toInt(), 1f, 1f), tintedVertexColor(0xFFFF0000.toInt(), 2f, 1f))
        assertEquals(SKVertexColor(1f, 1f, 1f, 1f), tintedVertexColor(0xFFFF0000.toInt(), -1f, 1f))
    }

    @Test
    fun `without tintsAlpha the color's alpha is ignored, as for particles`() {
        assertEquals(1f, tintedVertexColor(0x00FF0000, 1f, 1f).a)
    }

    private fun round2(value: Float): Float = kotlin.math.round(value * 100f) / 100f

    @Test
    fun `commands are sorted by zPosition ascending`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val front =
            SKSpriteNode(size = Vector2(1f, 1f), color = 0xFFFF0000.toInt()).apply {
                zPosition = 10f
                colorBlendFactor = 1f
            }
        val back =
            SKSpriteNode(size = Vector2(1f, 1f), color = 0xFF0000FF.toInt()).apply {
                zPosition = -10f
                colorBlendFactor = 1f
            }
        scene.addChild(front) // added first, but its higher zPosition should still sort it last
        scene.addChild(back)

        val commands = buildRenderCommands(scene)

        assertEquals(2, commands.size)
        assertEquals(1f, commands[0].color.b) // back (blue, zPosition -10) drawn first
        assertEquals(1f, commands[1].color.r) // front (red, zPosition 10) drawn last
    }

    @Test
    fun `a container's zPosition lifts its subtree above a sibling even when children default to zero`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val backLayer = SKNode()
        val frontLayer = SKNode().apply { zPosition = 1f }
        scene.addChild(backLayer)
        scene.addChild(frontLayer)

        // Neither child sets its own zPosition -- only the containers do, matching Apple's
        // documented "zPosition is relative to the parent" rule.
        val back = SKSpriteNode(size = Vector2(1f, 1f), color = 0xFF0000FF.toInt()).apply { colorBlendFactor = 1f }
        val front = SKSpriteNode(size = Vector2(1f, 1f), color = 0xFFFF0000.toInt()).apply { colorBlendFactor = 1f }
        backLayer.addChild(back)
        frontLayer.addChild(front)

        val commands = buildRenderCommands(scene)

        assertEquals(2, commands.size)
        assertEquals(1f, commands[0].color.b) // back layer's sprite drawn first
        assertEquals(1f, commands[1].color.r) // front layer's sprite drawn last
    }

    @Test
    fun `zPosition ties are broken by tree traversal order`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val first = SKSpriteNode(size = Vector2(1f, 1f), color = 0xFFFF0000.toInt()).apply { colorBlendFactor = 1f }
        val second = SKSpriteNode(size = Vector2(1f, 1f), color = 0xFF0000FF.toInt()).apply { colorBlendFactor = 1f }
        scene.addChild(first) // added first -> earlier tree order
        scene.addChild(second)

        val commands = buildRenderCommands(scene)

        assertEquals(1f, commands[0].color.r) // red sprite (first) drawn before blue (second)
        assertEquals(1f, commands[1].color.b)
    }

    // Apple, verified on iOS/tvOS simulators (tic-tac-toe's SKRenderPixelParityTests): with
    // ignoresSiblingOrder false, a child at its parent's zPosition draws over it, and a child with
    // a negative zPosition draws under it.
    @Test
    fun `a child at its parent's zPosition draws after it and a negative zPosition puts it before`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val parent = SKSpriteNode(size = Vector2(2f, 2f), color = 0xFFFF0000.toInt()).apply { colorBlendFactor = 1f }
        val child = SKSpriteNode(size = Vector2(1f, 1f), color = 0xFF0000FF.toInt()).apply { colorBlendFactor = 1f }
        parent.addChild(child)
        scene.addChild(parent)

        assertEquals(1f, buildRenderCommands(scene)[0].color.r)
        child.zPosition = -1f
        assertEquals(1f, buildRenderCommands(scene)[0].color.b)
    }

    @Test
    fun `non-sprite nodes produce no command but their sprite descendants still appear`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val layer = SKNode()
        scene.addChild(layer)
        layer.addChild(SKSpriteNode(size = Vector2(1f, 1f)))

        assertEquals(1, buildRenderCommands(scene).size)
    }

    @Test
    fun `an empty-text label produces no command`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKLabelNode(text = ""))

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `a shape node with no path produces no command`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKShapeNode())

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `positions are relative to the scene's camera when one is set`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val camera = SKCameraNode().apply { position = Vector2(100f, 100f) }
        scene.addChild(camera)
        scene.camera = camera
        val sprite =
            SKSpriteNode(
                size = Vector2(4f, 2f),
            ).apply { position = Vector2(100f, 100f) } // coincides with the camera

        scene.addChild(sprite)
        val command = buildRenderCommands(scene).single()

        assertEquals(
            listOf(
                Vector2(-2f, -1f),
                Vector2(2f, -1f),
                Vector2(2f, 1f),
                Vector2(-2f, -1f),
                Vector2(2f, 1f),
                Vector2(-2f, 1f),
            ),
            command.vertices.map { it.position },
        )
    }

    private fun red(size: Float = 60f) = SKSpriteNode(color = Color.RED, size = Vector2(size, size))

    private fun positions(command: SKRenderCommand) = command.vertices.map { it.position }.toSet()

    @Test
    fun `a crop node without a maskNode crops nothing`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val crop = SKCropNode()
        scene.addChild(crop)
        crop.addChild(SKSpriteNode(size = Vector2(4f, 2f)))

        assertNull(buildRenderCommands(scene).single().mask)
    }

    @Test
    fun `a crop node's children are masked by its maskNode placed in the crop node's space`() {
        val scene = SKScene(size = Vector2(200f, 200f))
        val crop = SKCropNode().apply { position = Vector2(100f, 100f) }
        scene.addChild(crop)
        // Parented elsewhere, the mask is still placed by its own position in the crop node's space.
        val elsewhere = SKNode().apply { position = Vector2(50f, 50f) }
        scene.addChild(elsewhere)
        val mask = SKSpriteNode(size = Vector2(10f, 10f)).apply { position = Vector2(5f, 0f) }
        elsewhere.addChild(mask)
        crop.maskNode = mask
        crop.addChild(red())

        val commands = buildRenderCommands(scene)
        val content = commands.single { it.color.r == 1f && it.color.g == 0f }
        val maskCommand = content.mask!!.commands.single()
        assertEquals(
            setOf(Vector2(100f, 95f), Vector2(110f, 95f), Vector2(110f, 105f), Vector2(100f, 105f)),
            positions(maskCommand),
        )
        assertTrue(maskCommand.masksByThreshold)
        assertNull(content.mask!!.parent)
        // ...and drawn where it is, too.
        assertTrue(commands.any { it.mask == null && Vector2(60f, 55f) in positions(it) })
    }

    @Test
    fun `a maskNode that's also a child is drawn as content too`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val crop = SKCropNode()
        scene.addChild(crop)
        val mask = SKSpriteNode(size = Vector2(10f, 10f))
        crop.maskNode = mask
        crop.addChild(mask)

        val command = buildRenderCommands(scene).single()
        assertEquals(positions(command), positions(command.mask!!.commands.single()))
    }

    @Test
    fun `the mask's own alpha and visibility apply but not its parent's`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val crop = SKCropNode()
        scene.addChild(crop)
        val holder = SKNode().apply { alpha = 0.5f }
        scene.addChild(holder)
        val mask = SKSpriteNode(size = Vector2(10f, 10f)).apply { alpha = 0.25f }
        holder.addChild(mask)
        crop.maskNode = mask
        crop.addChild(red())

        assertEquals(0.25f, buildRenderCommands(scene).single { it.mask != null }.mask!!.commands.single().color.a)

        mask.isHidden = true
        assertTrue(buildRenderCommands(scene).none { it.mask != null || it.color.r == 1f && it.color.g == 0f })
    }

    @Test
    fun `a mask that draws nothing hides the crop node's children`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val crop = SKCropNode().apply { maskNode = SKNode() }
        scene.addChild(crop)
        crop.addChild(red())

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `nested crop nodes' masks are drawn within the enclosing mask`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val outer = SKCropNode().apply { maskNode = SKSpriteNode(size = Vector2(20f, 20f)) }
        scene.addChild(outer)
        val inner = SKCropNode().apply { maskNode = SKSpriteNode(size = Vector2(6f, 6f)) }
        outer.addChild(inner)
        inner.addChild(red(1f))

        val innerMask = buildRenderCommands(scene).single().mask!!
        val outerMask = innerMask.parent!!
        assertNull(outerMask.parent)
        assertSame(outerMask, innerMask.commands.single().mask)
        assertNull(outerMask.commands.single().mask)
    }

    @Test
    fun `a crop node's children are drawn at its place in the order`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val crop = SKCropNode().apply { maskNode = SKSpriteNode(size = Vector2(40f, 40f)) }
        scene.addChild(crop)
        crop.addChild(red().apply { zPosition = 10f })
        crop.addChild(SKSpriteNode(color = Color.BLUE, size = Vector2(4f, 4f)).apply { zPosition = 1f })
        scene.addChild(SKSpriteNode(color = Color.GREEN, size = Vector2(20f, 20f)).apply { zPosition = 5f })

        // The green sibling (z 5) draws over the crop node's red child (z 10); inside the crop
        // node, z still orders its children.
        assertEquals(
            listOf(Color.BLUE, Color.RED, Color.GREEN).map { Triple(redOf(it), greenOf(it), blueOf(it)) },
            buildRenderCommands(scene).map { Triple(it.color.r, it.color.g, it.color.b) },
        )
    }

    @Test
    fun `a crop node's own alpha doesn't apply to its children unless it's zero`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val parent = SKNode().apply { alpha = 0.5f }
        scene.addChild(parent)
        val crop = SKCropNode().apply { alpha = 0.5f }
        parent.addChild(crop)
        crop.addChild(red())

        assertEquals(0.5f, buildRenderCommands(scene).single().color.a)

        crop.alpha = 0f
        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `an emitter node produces one untextured render command per living particle`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val emitter =
            SKEmitterNode().apply {
                particleBirthRate = 3f
                numParticlesToEmit = 3
                particleLifetime = 10f
            }
        scene.addChild(emitter)
        stepEmitters(scene, 1.seconds)

        val commands = buildRenderCommands(scene)

        assertEquals(3, commands.size)
        assertTrue(commands.all { it.texture == null })
    }

    @Test
    fun `an emitter with no particles produces no commands`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        scene.addChild(SKEmitterNode())

        assertTrue(buildRenderCommands(scene).isEmpty())
    }

    @Test
    fun `a particle's quad is centered on the emitter position plus the particle's own offset`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val emitter =
            SKEmitterNode().apply {
                position = Vector2(10f, 20f)
                particleSize = Vector2(4f, 4f)
                particleBirthRate = 1f
                numParticlesToEmit = 1
                particleLifetime = 10f
            }
        scene.addChild(emitter)
        stepEmitters(scene, 1.seconds) // spawns one particle at the emitter's local origin

        val command = buildRenderCommands(scene).single()

        // An unrotated 4x4 quad centered on the emitter's (10, 20) position.
        assertEquals(
            setOf(Vector2(8f, 18f), Vector2(12f, 18f), Vector2(12f, 22f), Vector2(8f, 22f)),
            command.vertices.map { it.position }.toSet(),
        )
    }

    @Test
    fun `a tile map produces one untextured command per non-empty cell`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val group = SKTileGroup(SKTileDefinition(size = Vector2(10f, 10f)))
        val tileSet = SKTileSet(listOf(group))
        val tileMap = SKTileMapNode(tileSet, numberOfColumns = 2, numberOfRows = 1, tileSize = Vector2(10f, 10f))
        tileMap.setTileGroup(group, 0, 0) // only one of the two cells is filled
        scene.addChild(tileMap)

        val commands = buildRenderCommands(scene)

        assertEquals(1, commands.size)
        assertNull(commands.single().texture)
    }

    @Test
    fun `a tile map draws with its blend mode and ignores its color`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val group = SKTileGroup(SKTileDefinition(size = Vector2(10f, 10f)))
        val tileMap =
            SKTileMapNode(SKTileSet(listOf(group)), numberOfColumns = 1, numberOfRows = 1, tileSize = Vector2(10f, 10f))
                .apply {
                    fill(group)
                    color = android.graphics.Color.RED
                    colorBlendFactor = 1f
                    blendMode = SKBlendMode.Add
                }
        scene.addChild(tileMap)

        val command = buildRenderCommands(scene).single()

        assertEquals(SKBlendMode.Add, command.blendMode)
        assertEquals(SKVertexColor(1f, 1f, 1f, 1f), command.color)
    }

    @Test
    fun `a tile's quad is centered on centerOfTile, sized by its definition rather than the map's tileSize`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        val group = SKTileGroup(SKTileDefinition(size = Vector2(4f, 4f)))
        val tileSet = SKTileSet(listOf(group))
        val tileMap =
            SKTileMapNode(tileSet, numberOfColumns = 1, numberOfRows = 1, tileSize = Vector2(10f, 10f)).apply {
                position = Vector2(10f, 20f)
            }
        tileMap.setTileGroup(group, 0, 0)
        scene.addChild(tileMap)

        val command = buildRenderCommands(scene).single()

        // A 4x4 quad (the definition's own size) centered on the map's single-cell center,
        // which coincides with the map's own (10, 20) position for a 1x1 map.
        assertEquals(
            setOf(Vector2(8f, 18f), Vector2(12f, 18f), Vector2(12f, 22f), Vector2(8f, 22f)),
            command.vertices.map { it.position }.toSet(),
        )
    }
}
