package jp.co.bitz.spritekit

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.IdentityHashMap

private const val VERTEX_SHADER_SOURCE = """
    uniform mat4 u_MVP;
    attribute vec2 a_Position;
    attribute vec2 a_TexCoord;
    attribute vec4 a_Color;
    varying vec2 v_TexCoord;
    varying vec4 v_Color;
    void main() {
        gl_Position = u_MVP * vec4(a_Position, 0.0, 1.0);
        v_TexCoord = a_TexCoord;
        v_Color = a_Color;
    }
"""

private const val FRAGMENT_SHADER_SOURCE = """
    precision mediump float;
    uniform sampler2D u_Texture;
    varying vec2 v_TexCoord;
    varying vec4 v_Color;
    void main() {
        gl_FragColor = texture2D(u_Texture, v_TexCoord) * v_Color;
    }
"""

/**
 * The fragment shader for everything [SKCropNode] needs: drawing a mask's coverage (`sk_MaskPass`
 * `1`, by [SK_MASK_THRESHOLD]; `2`, by alpha) and multiplying a color or coverage by an enclosing
 * mask's (`sk_Masked`), sampled at the same framebuffer pixel. High precision where available, as
 * `gl_FragCoord` counts whole framebuffer pixels.
 */
private val MASK_FRAGMENT_SHADER_SOURCE = """
    #ifdef GL_FRAGMENT_PRECISION_HIGH
    precision highp float;
    #else
    precision mediump float;
    #endif
    uniform sampler2D u_Texture;
    uniform sampler2D sk_Mask;
    uniform vec2 sk_MaskSize;
    uniform float sk_Masked;
    uniform float sk_MaskPass;
    varying vec2 v_TexCoord;
    varying vec4 v_Color;
    void main() {
        vec4 color = texture2D(u_Texture, v_TexCoord) * v_Color;
        if (sk_MaskPass > 1.5) {
            color = vec4(color.a);
        } else if (sk_MaskPass > 0.5) {
            color = vec4(color.a >= $SK_MASK_THRESHOLD ? 1.0 : 0.0);
        }
        if (sk_Masked > 0.5) {
            float coverage = texture2D(sk_Mask, gl_FragCoord.xy / sk_MaskSize).a;
            if (coverage <= 0.0) discard;
            color *= coverage;
        }
        gl_FragColor = color;
    }
"""

/** Replaces a custom [SKShader]'s `main`, which [MASKED_MAIN_SOURCE] calls before applying a mask. */
private val USER_MAIN = Regex("""\bvoid\s+main\s*\(\s*(void)?\s*\)""")

/** Appended to a custom [SKShader]'s source, renamed by [USER_MAIN], to draw it under an [SKCropNode]. */
private const val MASKED_MAIN_SOURCE = """
    #ifdef GL_FRAGMENT_PRECISION_HIGH
    precision highp float;
    #endif
    uniform sampler2D sk_Mask;
    uniform vec2 sk_MaskSize;
    void main() {
        sk_userMain();
        float coverage = texture2D(sk_Mask, gl_FragCoord.xy / sk_MaskSize).a;
        if (coverage <= 0.0) discard;
        gl_FragColor *= coverage;
    }
"""

/** [source], a custom [SKShader]'s, drawing under an [SKCropNode]'s mask. */
private fun maskedSource(source: String): String = USER_MAIN.replace(source, "void sk_userMain()") + MASKED_MAIN_SOURCE

/**
 * The vertex shader a custom [SKShader] is drawn with: [VERTEX_SHADER_SOURCE]'s outputs, plus what
 * [SHADER_PRELUDE_SOURCE] reads under its own names and each of [attributes] under its name.
 */
private fun shaderVertexSource(attributes: List<SKAttribute>): String =
    buildString {
        appendLine(
            """
            uniform mat4 u_MVP;
            attribute vec2 a_Position;
            attribute vec2 a_TexCoord;
            attribute vec4 a_Color;
            attribute vec2 a_Path;
            varying vec2 v_TexCoord;
            varying vec4 v_Color;
            varying vec2 sk_TexCoord;
            varying vec4 sk_Color;
            varying vec2 sk_Path;
            """.trimIndent(),
        )
        for ((index, attribute) in attributes.withIndex()) {
            appendLine("attribute ${glslType(attribute.type)} sk_Attribute$index;")
            appendLine("varying ${glslType(attribute.type)} ${attribute.name};")
        }
        appendLine("void main() {")
        appendLine("    gl_Position = u_MVP * vec4(a_Position, 0.0, 1.0);")
        appendLine("    v_TexCoord = a_TexCoord;")
        appendLine("    v_Color = a_Color;")
        appendLine("    sk_TexCoord = a_TexCoord;")
        appendLine("    sk_Color = a_Color;")
        appendLine("    sk_Path = a_Path;")
        for ((index, attribute) in attributes.withIndex()) appendLine("    ${attribute.name} = sk_Attribute$index;")
        appendLine("}")
    }

/**
 * Put before a custom [SKShader]'s source: Apple's built-in symbols, under its names, plus a
 * default precision (high where available, as path distances run into the hundreds).
 */
private const val SHADER_PRELUDE_SOURCE = """
    #ifdef GL_FRAGMENT_PRECISION_HIGH
    precision highp float;
    #else
    precision mediump float;
    #endif
    uniform sampler2D sk_Texture;
    uniform float sk_Time;
    varying vec2 sk_TexCoord;
    varying vec4 sk_Color;
    varying vec2 sk_Path;
    #define u_texture sk_Texture
    #define u_time sk_Time
    #define v_tex_coord sk_TexCoord
    #define v_color_mix sk_Color
    #define v_path_distance sk_Path.x
    #define u_path_length sk_Path.y
    vec4 SKDefaultShading() {
        return texture2D(sk_Texture, sk_TexCoord) * sk_Color;
    }
"""

/** A `#version` directive, which has to stay first when [SHADER_PRELUDE_SOURCE] is put before a source. */
private val VERSION_DIRECTIVE = Regex("""^\s*#version[^\n]*\n""")

/**
 * The fragment shader a custom [SKShader] is drawn with: its source, after [SHADER_PRELUDE_SOURCE]
 * and a declaration of each of its uniforms and attributes the source doesn't declare itself —
 * Apple declares them for it.
 */
private fun shaderFragmentSource(shader: SKShader): String {
    val version = VERSION_DIRECTIVE.find(shader.source)?.value.orEmpty()
    val source = shader.source.removePrefix(version)
    return buildString {
        append(version)
        append(SHADER_PRELUDE_SOURCE)
        for ((name, type) in shaderDeclarations(shader)) {
            val qualifier = if (shader.attributes.any { it.name == name }) "varying" else "uniform"
            if (!Regex("""\b$qualifier\s+(\w+\s+)*$name\b""").containsMatchIn(source)) {
                appendLine("$qualifier $type $name;")
            }
        }
        append(source)
    }
}

/**
 * Each of [shader]'s uniforms and attributes, by name, with its GLSL type — what its program is
 * compiled for, besides its source.
 */
internal fun shaderDeclarations(shader: SKShader): List<Pair<String, String>> =
    shader.uniforms.map { it.name to glslType(it.value) } + shader.attributes.map { it.name to glslType(it.type) }

private fun glslType(value: SKUniformValue): String =
    when (value) {
        is SKUniformValue.FloatValue -> "float"
        is SKUniformValue.Vector2Value -> "vec2"
        is SKUniformValue.TextureValue -> "sampler2D"
    }

private fun glslType(type: SKAttributeType): String =
    when (type) {
        SKAttributeType.Float -> "float"
        SKAttributeType.VectorFloat2 -> "vec2"
    }

/** The texture unit a mask is sampled from: the last one GLES 2.0 guarantees a fragment shader. */
private const val MASK_TEXTURE_UNIT = 7

private const val MASK_PASS_NONE = 0f
private const val MASK_PASS_THRESHOLD = 1f
private const val MASK_PASS_ALPHA = 2f

private const val FLOATS_PER_VERTEX = 10 // position(2) + texCoord(2) + color(4) + path(2)
private const val BYTES_PER_FLOAT = 4
private const val VERTICES_PER_QUAD = 6

/**
 * Which linked GL program a run draws with, plus its attribute/uniform locations — the renderer's
 * own default or mask program (from [SKSceneRenderer.onSurfaceCreated]), or a custom [SKShader]'s
 * (lazily-compiled by [SKSceneRenderer.resolveProgram]). Locations vary per linked program even
 * when the attribute/uniform *names* are shared, so every run resolves and binds its own, rather
 * than assuming the default program's locations apply everywhere. A mask uniform a program doesn't
 * declare is `-1`, and so is an attribute: a custom shader's [attributes] follow the vertex's own
 * floats, one location each.
 */
@Suppress("LongParameterList")
internal class SKProgramBinding(
    val program: Int,
    val positionAttrib: Int,
    val texCoordAttrib: Int,
    val colorAttrib: Int,
    val pathAttrib: Int,
    val mvpUniform: Int,
    val textureUniform: Int,
    val builtInTextureUniform: Int,
    val timeUniform: Int,
    val maskUniform: Int,
    val maskSizeUniform: Int,
    val maskedUniform: Int,
    val maskPassUniform: Int,
    val attributes: List<SKAttribute> = emptyList(),
    val attributeLocations: IntArray = IntArray(0),
) {
    /** How many floats each vertex has: the base ones, then every attribute's. */
    val floatsPerVertex: Int = FLOATS_PER_VERTEX + attributes.sumOf { it.type.componentCount }
}

/**
 * Where one [SKSceneRenderer] call draws: a framebuffer of [width]x[height] pixels (`0`, the view's
 * own), a `glViewport` of [viewportSize] at [viewportOffset], into whose pixels [toPixels] maps the
 * commands' vertices, each vertex's alpha scaled by [globalAlpha]; [mvp] takes the vertices on to
 * GL's clip space. [depth] counts the [SKRenderGroup]s it's drawn inside: each depth has mask
 * framebuffers of its own, so a group's crop nodes leave those of the target drawing it alone.
 * Also tracks which [SKRenderMask] each of them holds while it draws.
 */
@Suppress("LongParameterList")
private class SKDrawTarget(
    val framebuffer: Int,
    val width: Int,
    val height: Int,
    val toPixels: SKAffineTransform,
    val viewportOffset: Vector2,
    val viewportSize: Vector2,
    val globalAlpha: Float = 1f,
    val depth: Int = 0,
    val mvp: FloatArray = toPixels.toClipSpace(viewportSize.x, viewportSize.y),
) {
    val masksInSlots = mutableListOf<SKRenderMask?>()
    val slots = IdentityHashMap<SKRenderMask, Int>()

    fun bind(framebuffer: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
        GLES20.glViewport(
            viewportOffset.x.toInt(),
            viewportOffset.y.toInt(),
            viewportSize.x.toInt(),
            viewportSize.y.toInt(),
        )
    }
}

/**
 * The OpenGL ES 2.0 scene renderer: compiles the default shader program, uploads/re-uploads
 * [SKTexture]s on demand (see [SKResourceRegistry.generation]), and draws the [SKRenderCommand]
 * list [buildRenderCommands] produces — [SKSpriteNode]s, [SKLabelNode]s, and [SKShapeNode]
 * fills/strokes alike, since they all reduce to the same "flat triangle list, texture, blend
 * mode, vertex color" shape — batched into as few `glDrawArrays` calls as practical by runs of
 * consecutive commands sharing a texture and [SKBlendMode].
 *
 * Content under an [SKCropNode] is drawn with its mask's coverage multiplied in: the mask's
 * commands are first drawn, as coverage, into a framebuffer the size of the one being drawn into,
 * one per level of nesting, which the content samples pixel for pixel. A command drawing an
 * [SKRenderGroup] (an [SKEffectNode]'s children) first draws the group into a framebuffer of its
 * own, at the resolution it's drawn at, and then draws that as its texture.
 *
 * Not part of the public API — an [SKView] implementation detail. Touches real
 * `GLES20`/`GLUtils`/`Matrix` calls throughout, so — unlike this file's siblings — it isn't
 * covered by unit tests; see `docs/ROADMAP.md`'s testing notes.
 */
internal class SKSceneRenderer {
    private lateinit var defaultBinding: SKProgramBinding
    private lateinit var maskBinding: SKProgramBinding
    private var whiteTextureId = 0
    private val lightingRenderer = SKLightingRenderer()

    /** The framebuffers masks are drawn into, by [SKDrawTarget.depth], then [maskSlot]. */
    private val maskFramebuffers = mutableListOf<MutableList<SKOffscreenFramebuffer?>>()

    /** Framebuffers [SKRenderGroup]s were drawn into, kept for the next group of the same size. */
    private val idleGroupFramebuffers = ArrayDeque<SKOffscreenFramebuffer>()

    /** The images of a transition's outgoing and incoming scenes, while one is drawn. */
    private val transitionImages = arrayOfNulls<SKOffscreenFramebuffer>(2)

    /** Whether GL mipmaps textures of any size, not only those with power-of-two sides. */
    private var mipmapsAnySize = false

    /** The largest texture side GL allows, which bounds a group's image. */
    private var maxTextureSize = 0
    private var vertexBuffer = allocateVertexBuffer(64 * FLOATS_PER_VERTEX)

    /** When this renderer started, which a shader's `u_time` counts seconds from. */
    private val startNanos = System.nanoTime()

    /** (Re)compiles the shader program and the fallback white texture. Call from `onSurfaceCreated`. */
    fun onSurfaceCreated() {
        defaultBinding = linkBinding(compileProgram(VERTEX_SHADER_SOURCE, FRAGMENT_SHADER_SOURCE))
        maskBinding = linkBinding(compileProgram(VERTEX_SHADER_SOURCE, MASK_FRAGMENT_SHADER_SOURCE))
        whiteTextureId = createWhiteTexture()
        lightingRenderer.onSurfaceCreated { vertex, fragment -> linkBinding(compileProgram(vertex, fragment)) }
        // A new context: the old framebuffers went with the old one.
        maskFramebuffers.clear()
        idleGroupFramebuffers.clear()
        transitionImages.fill(null)
        maxTextureSize = IntArray(1).also { GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
        val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
        val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
        mipmapsAnySize = !version.startsWith("OpenGL ES 2.") || "GL_OES_texture_npot" in extensions
    }

    /**
     * Clears [framebuffer] (the view's own when `null`), [viewWidth]x[viewHeight] pixels, to
     * [SKScene.backgroundColor] and draws [scene]'s content into it. [allowsTransparency] keeps the
     * background's alpha (see [SKView.allowsTransparency]). [pixelSize] is passed to
     * [buildRenderCommands]. [showsPhysics] draws every physics body's outline on top, one view
     * pixel wide (see [physicsOutlineCommands]). The scene's [SKLightNode]s light it. Returns
     * what the frame cost, for [SKView]'s statistics overlay. Leaves [framebuffer] bound.
     */
    @Suppress("LongParameterList")
    fun draw(
        scene: SKScene,
        viewWidth: Int,
        viewHeight: Int,
        resourceRegistry: SKResourceRegistry,
        allowsTransparency: Boolean = false,
        pixelSize: Float = 0f,
        showsPhysics: Boolean = false,
        framebuffer: SKOffscreenFramebuffer? = null,
    ): SKRenderStatistics {
        val projection =
            computeSceneProjection(
                scene.size,
                scene.anchorPoint,
                scene.scaleMode,
                viewWidth,
                viewHeight,
                hasCamera = scene.camera != null,
            )
        val size = Vector2(viewWidth.toFloat(), viewHeight.toFloat())
        val toPixels = SKAffineTransform.fromProjection(projection, size.x, size.y)
        val target = SKDrawTarget(framebuffer?.framebuffer ?: 0, viewWidth, viewHeight, toPixels, Vector2.Zero, size)
        val reference = scene.camera ?: scene
        val lighting = sceneLighting(scene, affineTransformOf { scene.convertTo(it, reference) })
        var commands = buildRenderCommands(scene, pixelSize, lighting)
        if (showsPhysics) {
            val unitsPerPixel = (projection.right - projection.left) / size.x
            commands = commands + physicsOutlineCommands(scene, reference, unitsPerPixel)
        }
        prepareLighting(lighting, target, resourceRegistry)

        target.bind(target.framebuffer)
        val clear = backgroundClearColor(scene.backgroundColor, allowsTransparency)
        GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        return drawCommands(commands, resourceRegistry, target, target.framebuffer).also { lightingRenderer.finish() }
    }

    /**
     * Gets [lighting], that of the frame about to be drawn into [target], ready to light its
     * sprites: draws its casters into the occluder maps, in [target]'s pixels.
     */
    private fun prepareLighting(
        lighting: SKSceneLighting?,
        target: SKDrawTarget,
        resourceRegistry: SKResourceRegistry,
    ) {
        lightingRenderer.prepare(lighting, target.width, target.height, target.toPixels) { casters, binding ->
            GLES20.glUseProgram(binding.program)
            GLES20.glUniformMatrix4fv(
                binding.mvpUniform,
                1,
                false,
                target.toPixels.toClipSpace(target.width.toFloat(), target.height.toFloat()),
                0,
            )
            var index = 0
            while (index < casters.size) {
                val run = takeRun(casters, index)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId(run.first().texture, resourceRegistry))
                GLES20.glUniform1i(binding.textureUniform, 0)
                val locations = uploadVertices(run, binding, globalAlpha = 1f)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, run.sumOf { it.vertices.size })
                for (location in locations) GLES20.glDisableVertexAttribArray(location)
                index += run.size
            }
        }
    }

    /**
     * Draws [frame], a transition's, between [outgoing] and [incoming] over the whole
     * [viewWidth]x[viewHeight] view: each scene it shows is first drawn, as [draw] would draw it,
     * into a framebuffer the size of the view, and then that image is drawn as each of its layers
     * places it. The other arguments are [draw]'s.
     */
    @Suppress("LongParameterList")
    fun drawTransition(
        frame: SKTransitionFrame,
        outgoing: SKScene,
        incoming: SKScene,
        viewWidth: Int,
        viewHeight: Int,
        resourceRegistry: SKResourceRegistry,
        allowsTransparency: Boolean = false,
        pixelSize: Float = 0f,
        showsPhysics: Boolean = false,
    ): SKRenderStatistics {
        var statistics = SKRenderStatistics.Zero
        val images = mutableMapOf<Boolean, SKOffscreenFramebuffer>()
        for (useToScene in frame.layers.map { it.useToScene }.distinct()) {
            val image = transitionImage(if (useToScene) 1 else 0, viewWidth, viewHeight)
            val scene = if (useToScene) incoming else outgoing
            statistics +=
                draw(scene, viewWidth, viewHeight, resourceRegistry, allowsTransparency, pixelSize, showsPhysics, image)
            images[useToScene] = image
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        val clear = backgroundClearColor(frame.clearColor, allowsTransparency)
        GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_BLEND)
        val size = Vector2(viewWidth.toFloat(), viewHeight.toFloat())
        val identity = SKAffineTransform(1f, 0f, 0f, 1f, 0f, 0f)
        for (layer in frame.layers) {
            val target =
                SKDrawTarget(
                    0,
                    viewWidth,
                    viewHeight,
                    identity,
                    Vector2.Zero,
                    size,
                    mvp = layer.transform.toClipSpace(),
                )
            val image = images.getValue(layer.useToScene).texture
            drawRun(listOf(transitionLayerCommand(layer)), resourceRegistry, target, null, false, image)
            statistics += SKRenderStatistics(drawCount = 1, quadCount = 1)
        }
        return statistics
    }

    /**
     * Transition image [index] (`0` for the outgoing scene, `1` for the incoming one), (re)created
     * at [width]x[height] if it isn't that size.
     */
    private fun transitionImage(
        index: Int,
        width: Int,
        height: Int,
    ): SKOffscreenFramebuffer {
        val existing = transitionImages[index]
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.release()
        return SKOffscreenFramebuffer(width, height).also { transitionImages[index] = it }
    }

    /** Releases the transition images, once a transition has finished. */
    fun releaseTransitionImages() {
        for (index in transitionImages.indices) {
            transitionImages[index]?.release()
            transitionImages[index] = null
        }
    }

    /**
     * Draws [commands], whose vertices are in view pixels (origin bottom-left, y up), over the
     * whole view: [SKView]'s statistics overlay.
     */
    fun drawOverlay(
        commands: List<SKRenderCommand>,
        viewWidth: Int,
        viewHeight: Int,
        resourceRegistry: SKResourceRegistry,
    ) {
        val size = Vector2(viewWidth.toFloat(), viewHeight.toFloat())
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        val toPixels = SKAffineTransform(1f, 0f, 0f, 1f, 0f, 0f)
        val target = SKDrawTarget(0, viewWidth, viewHeight, toPixels, Vector2.Zero, size)
        drawCommands(commands, resourceRegistry, target, target.framebuffer)
    }

    /**
     * Draws [commands], whose vertices are in the same space as [area], into an offscreen
     * framebuffer of [pixelWidth]x[pixelHeight] covering [area], over [background] (a transparent
     * one when `null`), lit by [lighting], and reads it back as a premultiplied bitmap —
     * [SKView.texture]. Leaves the default framebuffer bound and the viewport covering the whole
     * [viewWidth]x[viewHeight] view.
     */
    @Suppress("LongParameterList")
    fun drawToBitmap(
        commands: List<SKRenderCommand>,
        area: Rect,
        pixelWidth: Int,
        pixelHeight: Int,
        background: Int?,
        resourceRegistry: SKResourceRegistry,
        viewWidth: Int,
        viewHeight: Int,
        lighting: SKSceneLighting? = null,
    ): Bitmap {
        val framebuffer = SKOffscreenFramebuffer(pixelWidth, pixelHeight)
        try {
            // `top` is the rect's smaller y (see Rect): the bottom edge of the image.
            val projection = SKSceneProjection(area.left, area.right, area.top, area.bottom)
            val size = Vector2(pixelWidth.toFloat(), pixelHeight.toFloat())
            val toPixels = SKAffineTransform.fromProjection(projection, size.x, size.y)
            val target = SKDrawTarget(framebuffer.framebuffer, pixelWidth, pixelHeight, toPixels, Vector2.Zero, size)
            prepareLighting(lighting, target, resourceRegistry)
            framebuffer.bind()
            val clear = backgroundClearColor(background ?: Color.TRANSPARENT, allowsTransparency = true)
            GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            drawCommands(commands, resourceRegistry, target, target.framebuffer)
            framebuffer.bind()
            return framebuffer.readBitmap()
        } finally {
            lightingRenderer.finish()
            framebuffer.release()
            GLES20.glViewport(0, 0, viewWidth, viewHeight)
        }
    }

    /**
     * Draws [commands] into [destination] (a framebuffer in [target]'s size), as coverage when
     * [maskPass] — one of a mask's commands — or else as color. Each run under a mask first makes
     * sure that mask is drawn ([drawMask]), and a command drawing a group first draws the group
     * ([drawGroup]).
     */
    private fun drawCommands(
        commands: List<SKRenderCommand>,
        resourceRegistry: SKResourceRegistry,
        target: SKDrawTarget,
        destination: Int,
        maskPass: Boolean = false,
    ): SKRenderStatistics {
        if (commands.isEmpty()) return SKRenderStatistics.Zero
        var statistics = SKRenderStatistics.Zero
        var index = 0
        while (index < commands.size) {
            val run = takeRun(commands, index)
            val image =
                run.first().group?.let {
                    val (framebuffer, groupStatistics) = drawGroup(it, resourceRegistry, target) ?: return@let null
                    statistics += groupStatistics
                    target.bind(destination)
                    framebuffer
                }
            val mask = run.first().mask
            val maskTexture =
                mask?.let {
                    val framebuffer = drawMask(it, resourceRegistry, target)
                    target.bind(destination)
                    framebuffer.texture
                }
            GLES20.glEnable(GLES20.GL_BLEND)
            if (run.first().group == null || image != null) {
                drawRun(run, resourceRegistry, target, maskTexture, maskPass, image?.texture)
                val quads = run.sumOf { it.vertices.size } / VERTICES_PER_QUAD
                statistics += SKRenderStatistics(drawCount = 1, quadCount = quads)
            }
            image?.let(idleGroupFramebuffers::addLast)
            index += run.size
        }
        return statistics
    }

    /**
     * Draws [group] into a framebuffer as large as its image is drawn into [outer] (see
     * [SKRenderGroup.imageSize]), cleared to its background, and returns it — to put back in
     * [idleGroupFramebuffers] once drawn — with what drawing it cost; `null` when its corners have
     * no area. Leaves a framebuffer other than [outer]'s bound.
     */
    private fun drawGroup(
        group: SKRenderGroup,
        resourceRegistry: SKResourceRegistry,
        outer: SKDrawTarget,
    ): Pair<SKOffscreenFramebuffer, SKRenderStatistics>? {
        val (width, height) = group.imageSize(outer.toPixels, maxTextureSize)
        val toImage = group.toImage(width, height) ?: return null
        val framebuffer = groupFramebuffer(width, height)
        framebuffer.bind()
        val clear = backgroundClearColor(group.background ?: Color.TRANSPARENT, allowsTransparency = true)
        GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val size = Vector2(width.toFloat(), height.toFloat())
        val target =
            SKDrawTarget(framebuffer.framebuffer, width, height, toImage, Vector2.Zero, size, depth = outer.depth + 1)
        return framebuffer to drawCommands(group.commands, resourceRegistry, target, target.framebuffer)
    }

    /**
     * An idle group framebuffer of [width]x[height], or else a new one, first releasing the oldest
     * idle ones while [MAX_IDLE_GROUP_FRAMEBUFFERS] are kept.
     */
    private fun groupFramebuffer(
        width: Int,
        height: Int,
    ): SKOffscreenFramebuffer {
        val index = idleGroupFramebuffers.indexOfFirst { it.width == width && it.height == height }
        if (index >= 0) return idleGroupFramebuffers.removeAt(index)
        while (idleGroupFramebuffers.size >= MAX_IDLE_GROUP_FRAMEBUFFERS) idleGroupFramebuffers.removeFirst().release()
        return SKOffscreenFramebuffer(width, height)
    }

    /**
     * The framebuffer holding [mask]'s coverage, drawn into it unless it already is. Each mask has
     * a slot ([maskSlot]) above those of every mask its own commands are drawn under, so drawing
     * it never overwrites a mask it needs.
     */
    private fun drawMask(
        mask: SKRenderMask,
        resourceRegistry: SKResourceRegistry,
        target: SKDrawTarget,
    ): SKOffscreenFramebuffer {
        val slot = maskSlot(mask, target)
        val framebuffer = maskFramebuffer(target.depth, slot, target.width, target.height)
        if (target.masksInSlots.getOrNull(slot) === mask) return framebuffer
        target.bind(framebuffer.framebuffer)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        drawCommands(mask.commands, resourceRegistry, target, framebuffer.framebuffer, maskPass = true)
        while (target.masksInSlots.size <= slot) target.masksInSlots += null
        target.masksInSlots[slot] = mask
        return framebuffer
    }

    /** [mask]'s slot: one above the highest of the masks its commands are drawn under, or `0`. */
    private fun maskSlot(
        mask: SKRenderMask,
        target: SKDrawTarget,
    ): Int =
        target.slots.getOrPut(mask) {
            val inner = mask.commands.mapNotNullTo(mutableSetOf()) { it.mask } + listOfNotNull(mask.parent)
            (inner.maxOfOrNull { maskSlot(it, target) } ?: -1) + 1
        }

    /**
     * The mask framebuffer for [slot] at [depth], (re)created at [width]x[height] if it isn't that
     * size.
     */
    private fun maskFramebuffer(
        depth: Int,
        slot: Int,
        width: Int,
        height: Int,
    ): SKOffscreenFramebuffer {
        while (maskFramebuffers.size <= depth) maskFramebuffers += mutableListOf<SKOffscreenFramebuffer?>()
        val framebuffers = maskFramebuffers[depth]
        while (framebuffers.size <= slot) framebuffers += null
        val existing = framebuffers[slot]
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.release()
        return SKOffscreenFramebuffer(width, height).also { framebuffers[slot] = it }
    }

    /**
     * Draws [run], multiplied by [maskTexture]'s coverage when it isn't `null`, and as coverage
     * itself when [maskPass]; with [image], a group's, as its texture.
     */
    @Suppress("LongParameterList")
    private fun drawRun(
        run: List<SKRenderCommand>,
        resourceRegistry: SKResourceRegistry,
        target: SKDrawTarget,
        maskTexture: Int?,
        maskPass: Boolean,
        image: Int? = null,
    ) {
        val first = run.first()
        if (maskPass) applyBlendMode(SKBlendMode.Alpha) else applyBlendMode(first.blendMode)

        val binding = programFor(first, resourceRegistry, maskTexture != null, maskPass)
        GLES20.glUseProgram(binding.program)
        GLES20.glUniformMatrix4fv(binding.mvpUniform, 1, false, target.mvp, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, image ?: textureId(first.texture, resourceRegistry))
        GLES20.glUniform1i(binding.textureUniform, 0)
        if (binding.builtInTextureUniform >= 0) GLES20.glUniform1i(binding.builtInTextureUniform, 0)
        if (binding.timeUniform >= 0) {
            GLES20.glUniform1f(binding.timeUniform, (System.nanoTime() - startNanos) / NANOS_PER_SECOND)
        }
        bindCustomUniforms(if (maskPass) null else first.shader, binding.program, resourceRegistry)
        bindMask(
            binding,
            maskTexture,
            target,
            if (!maskPass) {
                MASK_PASS_NONE
            } else if (first.masksByThreshold) {
                MASK_PASS_THRESHOLD
            } else {
                MASK_PASS_ALPHA
            },
        )
        if (binding === lightingRenderer.litBinding && first.lit != null) {
            lightingRenderer.bind(first.lit, { textureId(it, resourceRegistry) }, whiteTextureId)
        }

        val vertexCount = run.sumOf { it.vertices.size }
        val locations = uploadVertices(run, binding, target.globalAlpha)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
        for (location in locations) GLES20.glDisableVertexAttribArray(location)
    }

    /**
     * The program [command]'s run draws with: as coverage with [maskPass]; else its shader's, the
     * lit program when it's lit, or the default one — each applying a mask when [masked].
     */
    private fun programFor(
        command: SKRenderCommand,
        resourceRegistry: SKResourceRegistry,
        masked: Boolean,
        maskPass: Boolean,
    ): SKProgramBinding {
        val litBinding = lightingRenderer.litBinding.takeIf { lightingRenderer.canLight(command.lit) }
        return when {
            maskPass -> maskBinding
            command.shader != null -> resolveProgram(command.shader, resourceRegistry, masked)
            litBinding != null -> litBinding
            masked -> maskBinding
            else -> defaultBinding
        }
    }

    /**
     * Fills the vertex buffer with [run]'s vertices and points [binding]'s attributes into it,
     * returning the attribute locations it enabled.
     */
    private fun uploadVertices(
        run: List<SKRenderCommand>,
        binding: SKProgramBinding,
        globalAlpha: Float,
    ): List<Int> {
        val buffer = ensureCapacity(run.sumOf { it.vertices.size } * binding.floatsPerVertex)
        buffer.clear()
        for (command in run) appendCommand(buffer, command, globalAlpha, binding.attributes)
        buffer.flip()

        val pointers =
            mutableListOf(
                binding.positionAttrib to 2,
                binding.texCoordAttrib to 2,
                binding.colorAttrib to 4,
                binding.pathAttrib to 2,
            )
        for ((index, attribute) in binding.attributes.withIndex()) {
            pointers += binding.attributeLocations[index] to attribute.type.componentCount
        }
        val stride = binding.floatsPerVertex * BYTES_PER_FLOAT
        var offset = 0
        val enabled = mutableListOf<Int>()
        for ((location, size) in pointers) {
            if (location >= 0) {
                buffer.position(offset)
                GLES20.glEnableVertexAttribArray(location)
                GLES20.glVertexAttribPointer(location, size, GLES20.GL_FLOAT, false, stride, buffer)
                enabled += location
            }
            offset += size
        }
        return enabled
    }

    /**
     * Sets [binding]'s mask uniforms: [maskTexture] (the white texture when `null`, so no mask
     * framebuffer being drawn into is ever bound), [target]'s size, and [maskPass].
     */
    private fun bindMask(
        binding: SKProgramBinding,
        maskTexture: Int?,
        target: SKDrawTarget,
        maskPass: Float,
    ) {
        if (binding.maskUniform < 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + MASK_TEXTURE_UNIT)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexture ?: whiteTextureId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(binding.maskUniform, MASK_TEXTURE_UNIT)
        if (binding.maskSizeUniform >= 0) {
            GLES20.glUniform2f(
                binding.maskSizeUniform,
                target.width.toFloat(),
                target.height.toFloat(),
            )
        }
        if (binding.maskedUniform >= 0) GLES20.glUniform1f(binding.maskedUniform, if (maskTexture != null) 1f else 0f)
        if (binding.maskPassUniform >= 0) GLES20.glUniform1f(binding.maskPassUniform, maskPass)
    }

    /**
     * The [SKProgramBinding] to draw a run of commands sharing [shader] with: [shader]'s own
     * program, or with [masked] its variant applying a mask ([MASKED_MAIN_SOURCE]). Recompiled when
     * [SKShader.source], or the names or types of its uniforms or attributes, changed since the
     * last attempt, or — for a *previously successful* compile — when
     * [SKResourceRegistry.generation] has moved on since (an `EGLContext` loss; a lost context
     * can't be fixed by recompiling the same already-bad GLSL, so a prior failure isn't retried
     * just because the context was recreated). A failed
     * compile/link (invalid user-supplied GLSL) falls back to the renderer's own program rather
     * than crashing the render thread — see [SKShaderGpuState.compileFailed].
     */
    private fun resolveProgram(
        shader: SKShader,
        resourceRegistry: SKResourceRegistry,
        masked: Boolean,
    ): SKProgramBinding {
        val state = if (masked) shader.gpuState.masked else shader.gpuState
        val declarations = shaderDeclarations(shader)
        val sourceChanged = state.compiledSource != shader.source || state.compiledDeclarations != declarations
        val contextLost = state.binding != null && state.uploadedGeneration != resourceRegistry.generation
        if (sourceChanged || contextLost) {
            val fragment = shaderFragmentSource(shader).let { if (masked) maskedSource(it) else it }
            val vertex = shaderVertexSource(shader.attributes)
            val declared = shader.attributes.toList()
            state.binding =
                runCatching { linkBinding(compileProgram(vertex, fragment), declared) }.getOrNull()
            state.compiledSource = shader.source
            state.compiledDeclarations = declarations
            state.uploadedGeneration = resourceRegistry.generation
            state.compileFailed = state.binding == null
        }
        return state.binding ?: if (masked) maskBinding else defaultBinding
    }

    /**
     * Binds every [SKUniform] in [shader]'s [SKShader.uniforms] into [program] under its own
     * [SKUniform.name] — a no-op for any name [program] doesn't actually declare (a negative
     * `glGetUniformLocation` result is silently skipped, same as an unused attribute would be). A
     * [SKUniformValue.TextureValue] claims its own texture unit above `u_Texture`'s reserved unit
     * `0`; the active unit is restored to `0` afterward so later draws aren't affected.
     */
    private fun bindCustomUniforms(
        shader: SKShader?,
        program: Int,
        resourceRegistry: SKResourceRegistry,
    ) {
        if (shader == null) return
        var nextTextureUnit = 1
        for (uniform in shader.uniforms) {
            val location = GLES20.glGetUniformLocation(program, uniform.name)
            if (location < 0) continue
            when (val value = uniform.value) {
                is SKUniformValue.FloatValue -> GLES20.glUniform1f(location, value.value)
                is SKUniformValue.Vector2Value -> GLES20.glUniform2f(location, value.value.x, value.value.y)
                is SKUniformValue.TextureValue -> {
                    val unit = nextTextureUnit++
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId(value.value, resourceRegistry))
                    GLES20.glUniform1i(location, unit)
                }
            }
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    /**
     * [texture]'s GL texture, uploaded (again, if its pixels changed or the context was lost) and
     * set up to sample as [texture] says. Leaves it bound.
     */
    private fun textureId(
        texture: SKTexture?,
        resourceRegistry: SKResourceRegistry,
    ): Int {
        if (texture == null) return whiteTextureId
        val state = texture.gpuState
        synchronized(state) {
            // A name from an older context (any generation mismatch) is meaningless in this one,
            // and reusing it could alias a texture this context has since generated under the
            // same name.
            if (state.glTextureId == 0 || state.uploadedGeneration != resourceRegistry.generation) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                state.glTextureId = ids[0]
                state.uploadedGeneration = resourceRegistry.generation
                state.uploadedContentVersion = -1
                state.minFilter = 0
                state.magFilter = 0
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, state.glTextureId)
            if (state.uploadedContentVersion != state.contentVersion) uploadPixels(texture.bitmap, state)
            applySampling(texture, state)
        }
        return state.glTextureId
    }

    private fun uploadPixels(
        bitmap: Bitmap,
        state: SKTextureGpuState,
    ) {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        // Bottom row first, so texture coordinates grow up the image, as Apple's do — what a
        // shader's `v_tex_coord` (and a texture it samples by its own coordinates) expects.
        val flipped =
            Bitmap.createBitmap(
                bitmap,
                0,
                0,
                bitmap.width,
                bitmap.height,
                android.graphics.Matrix().apply { preScale(1f, -1f) },
                false,
            )
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, flipped, 0)
        if (flipped !== bitmap) flipped.recycle()
        state.uploadedContentVersion = state.contentVersion
        state.mipmappedContentVersion = -1
    }

    /** Sets the bound texture's filters from [texture]'s, generating its mipmaps if it needs them. */
    private fun applySampling(
        texture: SKTexture,
        state: SKTextureGpuState,
    ) {
        val linear = texture.filteringMode == SKTextureFilteringMode.Linear
        val mipmapped = linear && texture.usesMipmaps && canMipmap(texture.bitmap)
        if (mipmapped && state.mipmappedContentVersion != state.uploadedContentVersion) {
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            state.mipmappedContentVersion = state.uploadedContentVersion
        }
        val minFilter =
            when {
                mipmapped -> GLES20.GL_LINEAR_MIPMAP_LINEAR
                linear -> GLES20.GL_LINEAR
                else -> GLES20.GL_NEAREST
            }
        val magFilter = if (linear) GLES20.GL_LINEAR else GLES20.GL_NEAREST
        if (state.minFilter != minFilter) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, minFilter)
            state.minFilter = minFilter
        }
        if (state.magFilter != magFilter) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, magFilter)
            state.magFilter = magFilter
        }
    }

    /** OpenGL ES 2.0 mipmaps only textures whose sides are powers of two, unless it has the extension. */
    private fun canMipmap(bitmap: Bitmap): Boolean =
        mipmapsAnySize || (isPowerOfTwo(bitmap.width) && isPowerOfTwo(bitmap.height))

    private fun createWhiteTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        val pixel =
            ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).apply {
                put(byteArrayOf(-1, -1, -1, -1)) // opaque white (0xFF per channel, as a signed byte)
                position(0)
            }
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            1,
            1,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            pixel,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        return ids[0]
    }

    private fun ensureCapacity(floatCount: Int): FloatBuffer {
        if (vertexBuffer.capacity() < floatCount) vertexBuffer = allocateVertexBuffer(floatCount)
        return vertexBuffer
    }
}

/**
 * Groups the run of consecutive commands, starting at [startIndex], sharing a texture, blend
 * mode, mask, way of covering a mask, and [SKRenderCommand.shader] (by reference — a run draws
 * with exactly one linked GL program, so a shader change always starts a new run, same as a
 * texture change does). A command drawing a group is a run of its own.
 */
private fun takeRun(
    commands: List<SKRenderCommand>,
    startIndex: Int,
): List<SKRenderCommand> {
    val first = commands[startIndex]

    fun batchesWithFirst(command: SKRenderCommand) =
        command.texture === first.texture &&
            command.blendMode == first.blendMode &&
            command.mask === first.mask &&
            command.masksByThreshold == first.masksByThreshold &&
            command.shader === first.shader &&
            command.lit == first.lit &&
            command.group == null &&
            first.group == null
    var end = startIndex + 1
    while (end < commands.size && batchesWithFirst(commands[end])) {
        end++
    }
    return commands.subList(startIndex, end)
}

/**
 * The quad [layer] draws: its part of the view, in the view's normalized coordinates (`-1..1`),
 * showing the same part of its scene's image, in white at its brightness and alpha.
 */
internal fun transitionLayerCommand(layer: SKTransitionLayer): SKRenderCommand {
    val (left, right) =
        when (layer.split) {
            SKTransitionSplit.Left -> -1f to 0f
            SKTransitionSplit.Right -> 0f to 1f
            else -> -1f to 1f
        }
    val (bottom, top) =
        when (layer.split) {
            SKTransitionSplit.Bottom -> -1f to 0f
            SKTransitionSplit.Top -> 0f to 1f
            else -> -1f to 1f
        }

    // The image's texture runs bottom to top, so `v`, which the renderer flips, runs top to bottom.
    fun vertex(
        x: Float,
        y: Float,
    ) = SKRenderVertex(Vector2(x, y), (x + 1f) / 2f, (1f - y) / 2f)
    val corners = listOf(vertex(left, bottom), vertex(right, bottom), vertex(right, top), vertex(left, top))
    val brightness = layer.brightness
    return SKRenderCommand(
        texture = null,
        blendMode = SKBlendMode.Alpha,
        vertices = listOf(corners[0], corners[1], corners[2], corners[0], corners[2], corners[3]),
        color = SKVertexColor(brightness, brightness, brightness, layer.alpha),
    )
}

/**
 * Appends [command]'s vertices to [buffer]: position, texture coordinates (`v` flipped to grow up
 * the image, as textures are uploaded), color, path distance and length, then the command's value
 * for each of [attributes] (zeros where it has none).
 */
private fun appendCommand(
    buffer: FloatBuffer,
    command: SKRenderCommand,
    globalAlpha: Float,
    attributes: List<SKAttribute>,
) {
    val values = attributes.map { command.attributeValues[it.name]?.components }
    // Premultiplied, like the textures `GLUtils.texImage2D` uploads from Android's premultiplied
    // bitmaps, so `texture * color` is the premultiplied color every blend mode composites.
    for (vertex in command.vertices) {
        val alpha = command.color.a * vertex.alpha * globalAlpha
        buffer.put(vertex.position.x).put(vertex.position.y)
        buffer.put(vertex.u).put(1f - vertex.v)
        buffer.put(command.color.r * alpha).put(command.color.g * alpha).put(command.color.b * alpha).put(alpha)
        buffer.put(vertex.pathDistance).put(command.pathLength)
        for ((index, attribute) in attributes.withIndex()) {
            val components = values[index]
            for (component in 0 until attribute.type.componentCount) {
                buffer.put(components?.getOrNull(component) ?: 0f)
            }
        }
    }
}

private fun applyBlendMode(blendMode: SKBlendMode) {
    val functions = blendFunctions(blendMode)
    GLES20.glBlendEquation(functions.equation)
    GLES20.glBlendFuncSeparate(
        functions.sourceRgb,
        functions.destinationRgb,
        functions.sourceAlpha,
        functions.destinationAlpha,
    )
}

/**
 * Looks up [program]'s attribute/uniform locations under the names both the default and every
 * custom shader share, plus each of a custom shader's [attributes] ([shaderVertexSource]).
 */
private fun linkBinding(
    program: Int,
    attributes: List<SKAttribute> = emptyList(),
): SKProgramBinding =
    SKProgramBinding(
        program = program,
        positionAttrib = GLES20.glGetAttribLocation(program, "a_Position"),
        texCoordAttrib = GLES20.glGetAttribLocation(program, "a_TexCoord"),
        colorAttrib = GLES20.glGetAttribLocation(program, "a_Color"),
        pathAttrib = GLES20.glGetAttribLocation(program, "a_Path"),
        mvpUniform = GLES20.glGetUniformLocation(program, "u_MVP"),
        textureUniform = GLES20.glGetUniformLocation(program, "u_Texture"),
        builtInTextureUniform = GLES20.glGetUniformLocation(program, "sk_Texture"),
        timeUniform = GLES20.glGetUniformLocation(program, "sk_Time"),
        maskUniform = GLES20.glGetUniformLocation(program, "sk_Mask"),
        maskSizeUniform = GLES20.glGetUniformLocation(program, "sk_MaskSize"),
        maskedUniform = GLES20.glGetUniformLocation(program, "sk_Masked"),
        maskPassUniform = GLES20.glGetUniformLocation(program, "sk_MaskPass"),
        attributes = attributes,
        attributeLocations = IntArray(attributes.size) { GLES20.glGetAttribLocation(program, "sk_Attribute$it") },
    )

private fun compileProgram(
    vertexSource: String,
    fragmentSource: String,
): Int {
    val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
    val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
    val program = GLES20.glCreateProgram()
    GLES20.glAttachShader(program, vertexShader)
    GLES20.glAttachShader(program, fragmentShader)
    GLES20.glLinkProgram(program)
    val status = IntArray(1)
    GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
    check(status[0] != 0) { "Shader program link failed: ${GLES20.glGetProgramInfoLog(program)}" }
    return program
}

private fun compileShader(
    type: Int,
    source: String,
): Int {
    val shader = GLES20.glCreateShader(type)
    GLES20.glShaderSource(shader, source)
    GLES20.glCompileShader(shader)
    val status = IntArray(1)
    GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
    check(status[0] != 0) { "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}" }
    return shader
}

private const val NANOS_PER_SECOND = 1_000_000_000f

/** How many idle group framebuffers [SKSceneRenderer] keeps for later groups. */
private const val MAX_IDLE_GROUP_FRAMEBUFFERS = 4

private fun allocateVertexBuffer(floatCapacity: Int): FloatBuffer =
    ByteBuffer
        .allocateDirect(floatCapacity * BYTES_PER_FLOAT)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

internal fun isPowerOfTwo(value: Int): Boolean = value > 0 && value and (value - 1) == 0
