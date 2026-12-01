package jp.co.bitz.spritekit

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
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

/** The texture unit a mask is sampled from: the last one GLES 2.0 guarantees a fragment shader. */
private const val MASK_TEXTURE_UNIT = 7

private const val MASK_PASS_NONE = 0f
private const val MASK_PASS_THRESHOLD = 1f
private const val MASK_PASS_ALPHA = 2f

private const val FLOATS_PER_VERTEX = 8 // position(2) + texCoord(2) + color(4)
private const val BYTES_PER_FLOAT = 4
private const val VERTICES_PER_QUAD = 6

/**
 * Which linked GL program a run draws with, plus its attribute/uniform locations — the renderer's
 * own default or mask program (from [SKSceneRenderer.onSurfaceCreated]), or a custom [SKShader]'s
 * (lazily-compiled by [SKSceneRenderer.resolveProgram]). Locations vary per linked program even
 * when the attribute/uniform *names* are shared, so every run resolves and binds its own, rather
 * than assuming the default program's locations apply everywhere. A mask uniform a program doesn't
 * declare is `-1`.
 */
@Suppress("LongParameterList")
internal class SKProgramBinding(
    val program: Int,
    val positionAttrib: Int,
    val texCoordAttrib: Int,
    val colorAttrib: Int,
    val mvpUniform: Int,
    val textureUniform: Int,
    val maskUniform: Int,
    val maskSizeUniform: Int,
    val maskedUniform: Int,
    val maskPassUniform: Int,
)

/**
 * Where one [SKSceneRenderer] call draws: a framebuffer of [width]x[height] pixels (`0`, the view's
 * own), a `glViewport` of [viewportSize] at [viewportOffset] showing [projection], each vertex's
 * alpha scaled by [globalAlpha] and everything clipped to [outerClip]. Also tracks which
 * [SKRenderMask] each of the renderer's mask framebuffers holds while it draws.
 */
@Suppress("LongParameterList")
private class SKDrawTarget(
    val framebuffer: Int,
    val width: Int,
    val height: Int,
    val projection: SKSceneProjection,
    val viewportOffset: Vector2,
    val viewportSize: Vector2,
    val globalAlpha: Float = 1f,
    val outerClip: Rect? = null,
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
 * one per level of nesting, which the content samples pixel for pixel.
 *
 * Not part of the public API — an [SKView] implementation detail. Touches real
 * `GLES20`/`GLUtils`/`Matrix` calls throughout, so — unlike this file's siblings — it isn't
 * covered by unit tests; see `docs/ROADMAP.md`'s testing notes.
 */
internal class SKSceneRenderer {
    private lateinit var defaultBinding: SKProgramBinding
    private lateinit var maskBinding: SKProgramBinding
    private var whiteTextureId = 0

    /** The framebuffers masks are drawn into, by [maskSlot]. */
    private val maskFramebuffers = mutableListOf<SKOffscreenFramebuffer?>()
    private val mvpMatrix = FloatArray(16)
    private var vertexBuffer = allocateVertexBuffer(64)

    /** (Re)compiles the shader program and the fallback white texture. Call from `onSurfaceCreated`. */
    fun onSurfaceCreated() {
        defaultBinding = linkBinding(compileProgram(VERTEX_SHADER_SOURCE, FRAGMENT_SHADER_SOURCE))
        maskBinding = linkBinding(compileProgram(VERTEX_SHADER_SOURCE, MASK_FRAGMENT_SHADER_SOURCE))
        whiteTextureId = createWhiteTexture()
        // A new context: the old framebuffers went with the old one.
        maskFramebuffers.clear()
    }

    /**
     * Clears the frame to [clearColor], or else [SKScene.backgroundColor] (unless [clearFirst] is
     * `false`, for a layer drawn on top of one already on screen — see `SKTransitionLayers.kt`;
     * such a layer, when opaque, still fills its own viewport area, within [outerClip], with
     * [SKScene.backgroundColor]), then draws [scene]'s
     * content into a `glViewport` of [viewportSize] (defaulting to the full [viewWidth]x
     * [viewHeight]) at [viewportOffset], each vertex's alpha additionally scaled by [globalAlpha],
     * and — if set — every command clipped to [outerClip] (in the same space as the commands'
     * vertices). [allowsTransparency] keeps
     * the background's alpha (see [SKView.allowsTransparency]). [pixelSize] is passed to
     * [buildRenderCommands]. [showsPhysics] draws every physics body's outline on top, one view
     * pixel wide (see [physicsOutlineCommands]). Returns what the frame cost, for [SKView]'s
     * statistics overlay.
     */
    @Suppress("LongParameterList")
    fun draw(
        scene: SKScene,
        viewWidth: Int,
        viewHeight: Int,
        resourceRegistry: SKResourceRegistry,
        viewportOffset: Vector2 = Vector2.Zero,
        viewportSize: Vector2? = null,
        globalAlpha: Float = 1f,
        clearFirst: Boolean = true,
        clearColor: Int? = null,
        outerClip: Rect? = null,
        allowsTransparency: Boolean = false,
        pixelSize: Float = 0f,
        showsPhysics: Boolean = false,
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
        Matrix.orthoM(mvpMatrix, 0, projection.left, projection.right, projection.bottom, projection.top, -1f, 1f)

        val size = viewportSize ?: Vector2(viewWidth.toFloat(), viewHeight.toFloat())
        GLES20.glViewport(viewportOffset.x.toInt(), viewportOffset.y.toInt(), size.x.toInt(), size.y.toInt())

        if (clearFirst) {
            val clear = backgroundClearColor(clearColor ?: scene.backgroundColor, allowsTransparency)
            GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        } else if (globalAlpha >= 1f) {
            // An opaque layer drawn over another (a transition panel or sliding scene) covers its
            // own area with its scene's background, as Apple's transitions show the whole scene.
            val clear = backgroundClearColor(scene.backgroundColor, allowsTransparency)
            GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
            val area = outerClip ?: Rect(projection.left, projection.bottom, projection.right, projection.top)
            applyScissor(area, projection, viewportOffset, size)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }

        var commands = buildRenderCommands(scene, pixelSize)
        if (showsPhysics) {
            val unitsPerPixel = (projection.right - projection.left) / size.x
            commands = commands + physicsOutlineCommands(scene, scene.camera ?: scene, unitsPerPixel)
        }
        val target = SKDrawTarget(0, viewWidth, viewHeight, projection, viewportOffset, size, globalAlpha, outerClip)
        val statistics = drawCommands(commands, resourceRegistry, target, target.framebuffer)
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        return statistics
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
        val width = viewWidth.toFloat()
        val height = viewHeight.toFloat()
        Matrix.orthoM(mvpMatrix, 0, 0f, width, 0f, height, -1f, 1f)
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        val projection = SKSceneProjection(left = 0f, right = width, bottom = 0f, top = height)
        val target = SKDrawTarget(0, viewWidth, viewHeight, projection, Vector2.Zero, Vector2(width, height))
        drawCommands(commands, resourceRegistry, target, target.framebuffer)
    }

    /**
     * Draws [commands], whose vertices are in the same space as [area], into an offscreen
     * framebuffer of [pixelWidth]x[pixelHeight] covering [area], over [background] (a transparent
     * one when `null`), and reads it back as a premultiplied bitmap — [SKView.texture]. Leaves
     * the default framebuffer bound and the viewport covering the whole [viewWidth]x[viewHeight]
     * view.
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
    ): Bitmap {
        val framebuffer = SKOffscreenFramebuffer(pixelWidth, pixelHeight)
        try {
            framebuffer.bind()
            val clear = backgroundClearColor(background ?: Color.TRANSPARENT, allowsTransparency = true)
            GLES20.glClearColor(clear[0], clear[1], clear[2], clear[3])
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            // `top` is the rect's smaller y (see Rect): the bottom edge of the image.
            val projection = SKSceneProjection(area.left, area.right, area.top, area.bottom)
            Matrix.orthoM(mvpMatrix, 0, projection.left, projection.right, projection.bottom, projection.top, -1f, 1f)
            val size = Vector2(pixelWidth.toFloat(), pixelHeight.toFloat())
            val target =
                SKDrawTarget(framebuffer.framebuffer, pixelWidth, pixelHeight, projection, Vector2.Zero, size)
            drawCommands(commands, resourceRegistry, target, target.framebuffer)
            framebuffer.bind()
            return framebuffer.readBitmap()
        } finally {
            framebuffer.release()
            GLES20.glViewport(0, 0, viewWidth, viewHeight)
        }
    }

    /**
     * Draws [commands] into [destination] (a framebuffer in [target]'s size), as coverage when
     * [maskPass] — one of a mask's commands — or else as color. Each run under a mask first makes
     * sure that mask is drawn ([drawMask]).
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
            val mask = run.first().mask
            val maskTexture =
                mask?.let {
                    val framebuffer = drawMask(it, resourceRegistry, target)
                    target.bind(destination)
                    framebuffer.texture
                }
            GLES20.glEnable(GLES20.GL_BLEND)
            drawRun(run, resourceRegistry, target, maskTexture, maskPass)
            val quads = run.sumOf { it.vertices.size } / VERTICES_PER_QUAD
            statistics += SKRenderStatistics(drawCount = 1, quadCount = quads)
            index += run.size
        }
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        return statistics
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
        val framebuffer = maskFramebuffer(slot, target.width, target.height)
        if (target.masksInSlots.getOrNull(slot) === mask) return framebuffer
        target.bind(framebuffer.framebuffer)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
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

    /** The mask framebuffer for [slot], (re)created at [width]x[height] if it isn't that size. */
    private fun maskFramebuffer(
        slot: Int,
        width: Int,
        height: Int,
    ): SKOffscreenFramebuffer {
        while (maskFramebuffers.size <= slot) maskFramebuffers += null
        val existing = maskFramebuffers[slot]
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.release()
        return SKOffscreenFramebuffer(width, height).also { maskFramebuffers[slot] = it }
    }

    /**
     * Draws [run], multiplied by [maskTexture]'s coverage when it isn't `null`, and as coverage
     * itself when [maskPass].
     */
    private fun drawRun(
        run: List<SKRenderCommand>,
        resourceRegistry: SKResourceRegistry,
        target: SKDrawTarget,
        maskTexture: Int?,
        maskPass: Boolean,
    ) {
        val first = run.first()
        applyScissor(target.outerClip, target.projection, target.viewportOffset, target.viewportSize)
        if (maskPass) applyBlendMode(SKBlendMode.Alpha) else applyBlendMode(first.blendMode)

        val binding =
            when {
                maskPass -> maskBinding
                first.shader != null -> resolveProgram(first.shader, resourceRegistry, masked = maskTexture != null)
                maskTexture != null -> maskBinding
                else -> defaultBinding
            }
        GLES20.glUseProgram(binding.program)
        GLES20.glUniformMatrix4fv(binding.mvpUniform, 1, false, mvpMatrix, 0)
        GLES20.glEnableVertexAttribArray(binding.positionAttrib)
        GLES20.glEnableVertexAttribArray(binding.texCoordAttrib)
        GLES20.glEnableVertexAttribArray(binding.colorAttrib)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId(first.texture, resourceRegistry))
        GLES20.glUniform1i(binding.textureUniform, 0)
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

        val vertexCount = run.sumOf { it.vertices.size }
        val buffer = ensureCapacity(vertexCount)
        buffer.clear()
        for (command in run) appendCommand(buffer, command, target.globalAlpha)
        buffer.flip()

        val stride = FLOATS_PER_VERTEX * BYTES_PER_FLOAT
        buffer.position(0)
        GLES20.glVertexAttribPointer(binding.positionAttrib, 2, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(2)
        GLES20.glVertexAttribPointer(binding.texCoordAttrib, 2, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(4)
        GLES20.glVertexAttribPointer(binding.colorAttrib, 4, GLES20.GL_FLOAT, false, stride, buffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)

        GLES20.glDisableVertexAttribArray(binding.positionAttrib)
        GLES20.glDisableVertexAttribArray(binding.texCoordAttrib)
        GLES20.glDisableVertexAttribArray(binding.colorAttrib)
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
     * [SKShader.source] itself was edited in place since the last attempt, or — for a *previously
     * successful* compile — when [SKResourceRegistry.generation] has moved on since (an
     * `EGLContext` loss; a lost context can't be fixed by recompiling the same already-bad GLSL, so
     * a prior failure isn't retried just because the context was recreated). A failed
     * compile/link (invalid user-supplied GLSL) falls back to the renderer's own program rather
     * than crashing the render thread — see [SKShaderGpuState.compileFailed].
     */
    private fun resolveProgram(
        shader: SKShader,
        resourceRegistry: SKResourceRegistry,
        masked: Boolean,
    ): SKProgramBinding {
        val state = if (masked) shader.gpuState.masked else shader.gpuState
        val sourceChanged = state.compiledSource != shader.source
        val contextLost = state.binding != null && state.uploadedGeneration != resourceRegistry.generation
        if (sourceChanged || contextLost) {
            val source = if (masked) maskedSource(shader.source) else shader.source
            state.binding = runCatching { linkBinding(compileProgram(VERTEX_SHADER_SOURCE, source)) }.getOrNull()
            state.compiledSource = shader.source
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

    private fun textureId(
        texture: SKTexture?,
        resourceRegistry: SKResourceRegistry,
    ): Int {
        if (texture == null) return whiteTextureId
        val state = texture.gpuState
        val alreadyUploaded = state.glTextureId != 0 && state.uploadedGeneration == resourceRegistry.generation
        if (!alreadyUploaded) uploadTexture(texture, state, resourceRegistry)
        return state.glTextureId
    }

    private fun uploadTexture(
        texture: SKTexture,
        state: SKTextureGpuState,
        resourceRegistry: SKResourceRegistry,
    ) {
        // A name from an older context (any generation mismatch) is meaningless in this one, and
        // reusing it could alias a texture this context has since generated under the same name.
        if (state.glTextureId == 0 || state.uploadedGeneration != resourceRegistry.generation) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            state.glTextureId = ids[0]
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, state.glTextureId)
        val filter =
            if (texture.filteringMode == SKTextureFilteringMode.Nearest) GLES20.GL_NEAREST else GLES20.GL_LINEAR
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, texture.bitmap, 0)
        state.uploadedGeneration = resourceRegistry.generation
    }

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

    private fun ensureCapacity(vertexCount: Int): FloatBuffer {
        if (vertexBuffer.capacity() < vertexCount * FLOATS_PER_VERTEX) {
            vertexBuffer = allocateVertexBuffer(vertexCount)
        }
        return vertexBuffer
    }
}

/**
 * Groups the run of consecutive commands, starting at [startIndex], sharing a texture, blend
 * mode, mask, way of covering a mask, and [SKRenderCommand.shader] (by reference — a run draws
 * with exactly one linked GL program, so a shader change always starts a new run, same as a
 * texture change does).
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
            command.shader === first.shader
    var end = startIndex + 1
    while (end < commands.size && batchesWithFirst(commands[end])) {
        end++
    }
    return commands.subList(startIndex, end)
}

/**
 * Enables/configures (or disables) `GL_SCISSOR_TEST` for [clipRect] — in the same space as
 * render command vertices — mapped through [projection] into the `glViewport` at
 * [viewportOffset] of [viewportSize], in `glScissor`'s window-pixel, bottom-left-origin
 * coordinates (the scissor box, unlike the vertices, isn't moved by the viewport). `null`
 * disables scissoring. For transition panels.
 */
private fun applyScissor(
    clipRect: Rect?,
    projection: SKSceneProjection,
    viewportOffset: Vector2,
    viewportSize: Vector2,
) {
    if (clipRect == null) {
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        return
    }
    val scaleX = viewportSize.x / (projection.right - projection.left)
    val scaleY = viewportSize.y / (projection.top - projection.bottom)
    val x = viewportOffset.x + (clipRect.left - projection.left) * scaleX
    // clipRect.top is the smaller-y (this library's Rect is normalized left<=right/top<=bottom),
    // which in this y-up world is the visually *lower* edge -- matching glScissor's own
    // bottom-left-origin y parameter directly, with no flip needed.
    val y = viewportOffset.y + (clipRect.top - projection.bottom) * scaleY
    val width = (clipRect.right - clipRect.left) * scaleX
    val height = (clipRect.bottom - clipRect.top) * scaleY
    GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
    GLES20.glScissor(x.toInt(), y.toInt(), width.toInt().coerceAtLeast(0), height.toInt().coerceAtLeast(0))
}

private fun appendCommand(
    buffer: FloatBuffer,
    command: SKRenderCommand,
    globalAlpha: Float,
) {
    // Premultiplied, like the textures `GLUtils.texImage2D` uploads from Android's premultiplied
    // bitmaps, so `texture * color` is the premultiplied color every blend mode composites.
    for (vertex in command.vertices) {
        val alpha = command.color.a * vertex.alpha * globalAlpha
        buffer.put(vertex.position.x).put(vertex.position.y)
        buffer.put(vertex.u).put(vertex.v)
        buffer.put(command.color.r * alpha).put(command.color.g * alpha).put(command.color.b * alpha).put(alpha)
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

/** Looks up [program]'s attribute/uniform locations under the names both the default and every custom shader share. */
private fun linkBinding(program: Int): SKProgramBinding =
    SKProgramBinding(
        program = program,
        positionAttrib = GLES20.glGetAttribLocation(program, "a_Position"),
        texCoordAttrib = GLES20.glGetAttribLocation(program, "a_TexCoord"),
        colorAttrib = GLES20.glGetAttribLocation(program, "a_Color"),
        mvpUniform = GLES20.glGetUniformLocation(program, "u_MVP"),
        textureUniform = GLES20.glGetUniformLocation(program, "u_Texture"),
        maskUniform = GLES20.glGetUniformLocation(program, "sk_Mask"),
        maskSizeUniform = GLES20.glGetUniformLocation(program, "sk_MaskSize"),
        maskedUniform = GLES20.glGetUniformLocation(program, "sk_Masked"),
        maskPassUniform = GLES20.glGetUniformLocation(program, "sk_MaskPass"),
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

private fun allocateVertexBuffer(vertexCapacity: Int): FloatBuffer =
    ByteBuffer
        .allocateDirect(vertexCapacity * FLOATS_PER_VERTEX * BYTES_PER_FLOAT)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
