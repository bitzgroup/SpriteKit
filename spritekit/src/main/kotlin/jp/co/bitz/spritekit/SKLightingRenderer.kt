package jp.co.bitz.spritekit

import android.opengl.GLES20

/** The vertex shader for lit sprites: the default one's outputs, plus each vertex's position. */
private const val LIT_VERTEX_SHADER_SOURCE = """
    uniform mat4 u_MVP;
    attribute vec2 a_Position;
    attribute vec2 a_TexCoord;
    attribute vec4 a_Color;
    varying vec2 v_TexCoord;
    varying vec4 v_Color;
    varying vec2 v_Position;
    void main() {
        gl_Position = u_MVP * vec4(a_Position, 0.0, 1.0);
        v_TexCoord = a_TexCoord;
        v_Color = a_Color;
        v_Position = a_Position;
    }
"""

/** How many steps, at most, a pixel's shadow test takes towards a light: one per occluder-map pixel up to this. */
private const val MAX_SHADOW_STEPS = 256

/**
 * The fragment shader for lit sprites — Apple's lighting model, recorded on iOS/tvOS simulators
 * (see [SKLightNode]). Positions are in the frame's reference space ([v_Position]), taken into
 * the scene's by `sk_ToScene`, where each light sits `sk_LightHeight` above the scene. A light's
 * `sk_LightPosition` is its scene position, then its reference one; `sk_LightColor` its color
 * times its alpha, then its falloff; `sk_LightAmbient` its ambient color, then `1` if it lights
 * this sprite plus `2` if anything casts its shadows, which are in the occluder maps' channels,
 * four lights to a map, reached by `sk_ToOccluder`. A pixel is in a light's shadow
 * when anything in that channel lies on the way from it to the light. Also applies an
 * [SKCropNode]'s mask, as the mask program does.
 */
private val LIT_FRAGMENT_SHADER_SOURCE = """
    #ifdef GL_FRAGMENT_PRECISION_HIGH
    precision highp float;
    #else
    precision mediump float;
    #endif
    uniform sampler2D u_Texture;
    uniform sampler2D sk_NormalTexture;
    uniform sampler2D sk_Occluders0;
    uniform sampler2D sk_Occluders1;
    uniform sampler2D sk_Mask;
    uniform vec2 sk_MaskSize;
    uniform float sk_Masked;
    uniform float sk_HasNormalTexture;
    uniform vec4 sk_NormalTransform;
    uniform vec3 sk_ToSceneX;
    uniform vec3 sk_ToSceneY;
    uniform vec3 sk_ToOccluderX;
    uniform vec3 sk_ToOccluderY;
    uniform vec2 sk_OccluderSize;
    uniform float sk_LightHeight;
    uniform vec4 sk_LightPosition[$MAX_LIGHTS];
    uniform vec4 sk_LightColor[$MAX_LIGHTS];
    uniform vec4 sk_LightAmbient[$MAX_LIGHTS];
    uniform vec4 sk_ShadowColor[$MAX_LIGHTS];
    varying vec2 v_TexCoord;
    varying vec4 v_Color;
    varying vec2 v_Position;

    vec2 occluderPoint(vec2 position) {
        vec3 point = vec3(position, 1.0);
        return vec2(dot(point, sk_ToOccluderX), dot(point, sk_ToOccluderY));
    }

    float occluder(int light, vec2 uv) {
        int map = light / 4;
        vec4 channel = vec4(equal(vec4(float(light - map * 4)), vec4(0.0, 1.0, 2.0, 3.0)));
        vec4 texel = map == 0 ? texture2D(sk_Occluders0, uv) : texture2D(sk_Occluders1, uv);
        return dot(texel, channel);
    }

    bool shadowed(int light, vec2 from, vec2 to) {
        vec2 start = occluderPoint(from);
        vec2 end = occluderPoint(to);
        float steps = clamp(ceil(length((end - start) * sk_OccluderSize)), 1.0, $MAX_SHADOW_STEPS.0);
        for (int step = 0; step < $MAX_SHADOW_STEPS; step++) {
            if (float(step) >= steps) break;
            vec2 uv = mix(start, end, float(step) / steps);
            if (uv.x >= 0.0 && uv.x <= 1.0 && uv.y >= 0.0 && uv.y <= 1.0 && occluder(light, uv) > 0.5) return true;
        }
        return false;
    }

    void main() {
        vec4 base = texture2D(u_Texture, v_TexCoord) * v_Color;
        if (base.a <= 0.0) discard;
        // Without a normal texture, Apple's flat normal: (127, 127, 255) decoded.
        vec3 normal = vec3(127.0 / 255.0 * 2.0 - 1.0, 127.0 / 255.0 * 2.0 - 1.0, 1.0);
        if (sk_HasNormalTexture > 0.5) {
            normal = texture2D(sk_NormalTexture, v_TexCoord * sk_NormalTransform.xy + sk_NormalTransform.zw).rgb * 2.0 - 1.0;
        }
        normal = normalize(normal);
        vec3 point = vec3(v_Position, 1.0);
        vec2 scenePosition = vec2(dot(point, sk_ToSceneX), dot(point, sk_ToSceneY));
        vec3 light = vec3(0.0);
        float specular = 0.0;
        for (int i = 0; i < $MAX_LIGHTS; i++) {
            if (mod(sk_LightAmbient[i].w, 2.0) < 0.5) continue;
            vec3 toLight = vec3(sk_LightPosition[i].xy - scenePosition, sk_LightHeight);
            float distance = length(toLight);
            vec3 direction = toLight / distance;
            float facing = dot(normal, direction);
            vec3 reflected = 2.0 * facing * normal - direction;
            float falloff = sk_LightColor[i].w;
            float attenuation = falloff == 0.0 ? 1.0 : min(1.0, pow(2.0 * sk_LightHeight / (falloff * distance), 2.0));
            light += sk_LightColor[i].rgb * max(0.0, facing) * attenuation + sk_LightAmbient[i].rgb;
            specular += 0.255 * pow(max(0.0, reflected.z), 16.0) * attenuation;
        }
        vec3 color = clamp(base.rgb * light + specular, 0.0, 1.0);
        for (int i = 0; i < $MAX_LIGHTS; i++) {
            float flags = sk_LightAmbient[i].w;
            if (mod(flags, 2.0) < 0.5 || flags < 1.5) continue;
            if (shadowed(i, v_Position, sk_LightPosition[i].zw)) {
                color = mix(color, sk_ShadowColor[i].rgb * base.a, sk_ShadowColor[i].a);
            }
        }
        vec4 result = vec4(color, base.a);
        if (sk_Masked > 0.5) {
            float coverage = texture2D(sk_Mask, gl_FragCoord.xy / sk_MaskSize).a;
            if (coverage <= 0.0) discard;
            result *= coverage;
        }
        gl_FragColor = result;
    }
"""

/** Draws a caster's coverage into an occluder map's channel: wherever its alpha isn't `0`. */
private const val OCCLUDER_FRAGMENT_SHADER_SOURCE = """
    precision mediump float;
    uniform sampler2D u_Texture;
    varying vec2 v_TexCoord;
    varying vec4 v_Color;
    void main() {
        if (texture2D(u_Texture, v_TexCoord).a * v_Color.a <= 0.0) discard;
        gl_FragColor = vec4(1.0);
    }
"""

/** The texture unit a lit sprite's normal texture is sampled from. */
private const val NORMAL_TEXTURE_UNIT = 1

/** The texture units of the two occluder maps. */
private const val FIRST_OCCLUDER_TEXTURE_UNIT = 2

/** Channels in an occluder map: one light each. */
private const val LIGHTS_PER_OCCLUDER_MAP = 4

private const val FLOATS_PER_LIGHT = 4

/**
 * Lights [SKSpriteNode]s for [SKSceneRenderer]: compiles the lit program ([LIT_FRAGMENT_SHADER_SOURCE])
 * and, before a frame with shadows is drawn ([prepare]), draws each light's casters into the
 * occluder maps, framebuffers the size of the frame, so that [bind] can set a lit run's uniforms.
 * A device that can't compile the lit program draws lit sprites unlit ([litBinding] is `null`).
 */
internal class SKLightingRenderer {
    /** The lit program, or `null` when it failed to compile. */
    var litBinding: SKProgramBinding? = null
        private set
    private var occluderBinding: SKProgramBinding? = null
    private val uniforms = mutableMapOf<String, Int>()
    private val occluderMaps = arrayOfNulls<SKOffscreenFramebuffer>(2)

    /** The frame being drawn's lighting, while [prepare] has set it up. */
    private var lighting: SKSceneLighting? = null

    /** Whether [prepare] drew the frame's casters into the occluder maps. */
    private var hasOccluders = false
    private var toOccluder = FloatArray(OCCLUDER_TRANSFORM_FLOATS)
    private var occluderSize = Vector2.Zero

    /** Compiles the programs again and forgets the old context's framebuffers. Call from `onSurfaceCreated`. */
    fun onSurfaceCreated(link: (String, String) -> SKProgramBinding) {
        litBinding = runCatching { link(LIT_VERTEX_SHADER_SOURCE, LIT_FRAGMENT_SHADER_SOURCE) }.getOrNull()
        occluderBinding = runCatching { link(LIT_VERTEX_SHADER_SOURCE, OCCLUDER_FRAGMENT_SHADER_SOURCE) }.getOrNull()
        uniforms.clear()
        occluderMaps.fill(null)
        lighting = null
    }

    /**
     * Sets up [lighting] for a frame drawn through [toPixels] into a framebuffer of
     * [width]x[height]: when any light has casters, draws them into the occluder maps, one
     * channel per light, with [drawCasters] (which draws commands with a program into a target).
     * Leaves an occluder map bound when it draws them.
     */
    fun prepare(
        lighting: SKSceneLighting?,
        width: Int,
        height: Int,
        toPixels: SKAffineTransform,
        drawCasters: (List<SKRenderCommand>, SKProgramBinding) -> Unit,
    ) {
        this.lighting = lighting
        hasOccluders = false
        if (lighting == null || !lighting.hasShadows) return
        val binding = occluderBinding ?: return
        occluderSize = Vector2(width.toFloat(), height.toFloat())
        toOccluder =
            floatArrayOf(
                toPixels.a / width, toPixels.b / width, toPixels.tx / width,
                toPixels.c / height, toPixels.d / height, toPixels.ty / height,
            )
        GLES20.glDisable(GLES20.GL_BLEND)
        for (map in 0 until (lighting.lights.size + LIGHTS_PER_OCCLUDER_MAP - 1) / LIGHTS_PER_OCCLUDER_MAP) {
            occluderMap(map, width, height).bind()
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            for (channel in 0 until LIGHTS_PER_OCCLUDER_MAP) {
                val casters = lighting.casters.getOrNull(map * LIGHTS_PER_OCCLUDER_MAP + channel)
                if (casters.isNullOrEmpty()) continue
                GLES20.glColorMask(channel == 0, channel == 1, channel == 2, channel == 3)
                drawCasters(casters, binding)
            }
        }
        GLES20.glColorMask(true, true, true, true)
        GLES20.glEnable(GLES20.GL_BLEND)
        hasOccluders = true
    }

    /** Forgets the frame's lighting, once it's drawn. */
    fun finish() {
        lighting = null
        hasOccluders = false
    }

    /** Whether [lit] can be drawn lit in the frame being drawn. */
    fun canLight(lit: SKRenderLit?): Boolean = lit != null && litBinding != null && lit.lighting === lighting

    /**
     * Sets the lit program's uniforms for a run of commands lit as [lit], binding its normal
     * texture with [textureId] and [blank] (a texture never sampled) in place of a missing one or
     * of occluder maps the frame doesn't have. Leaves texture unit `0` active.
     */
    fun bind(
        lit: SKRenderLit,
        textureId: (SKTexture) -> Int,
        blank: Int,
    ) {
        val binding = litBinding ?: return
        val program = binding.program
        val lighting = lit.lighting
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + NORMAL_TEXTURE_UNIT)
        val normal = lit.normalTexture
        if (normal == null) GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blank) else textureId(normal)
        GLES20.glUniform1i(location(program, "sk_NormalTexture"), NORMAL_TEXTURE_UNIT)
        GLES20.glUniform1f(location(program, "sk_HasNormalTexture"), if (normal == null) 0f else 1f)
        GLES20.glUniform4f(
            location(program, "sk_NormalTransform"),
            lit.normalScale.x,
            lit.normalScale.y,
            lit.normalOffset.x,
            lit.normalOffset.y,
        )
        for (map in occluderMaps.indices) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + FIRST_OCCLUDER_TEXTURE_UNIT + map)
            val texture = occluderMaps[map]?.texture?.takeIf { hasOccluders } ?: blank
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glUniform1i(location(program, "sk_Occluders$map"), FIRST_OCCLUDER_TEXTURE_UNIT + map)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val toScene = lighting.referenceToScene
        GLES20.glUniform3f(location(program, "sk_ToSceneX"), toScene.a, toScene.b, toScene.tx)
        GLES20.glUniform3f(location(program, "sk_ToSceneY"), toScene.c, toScene.d, toScene.ty)
        GLES20.glUniform3f(location(program, "sk_ToOccluderX"), toOccluder[0], toOccluder[1], toOccluder[2])
        GLES20.glUniform3f(location(program, "sk_ToOccluderY"), toOccluder[3], toOccluder[4], toOccluder[5])
        GLES20.glUniform2f(location(program, "sk_OccluderSize"), occluderSize.x, occluderSize.y)
        GLES20.glUniform1f(location(program, "sk_LightHeight"), lighting.height)
        bindLights(program, lit)
    }

    /**
     * Sets the per-light uniform arrays for [lit]: every light's values, which of them light it,
     * and which have shadows.
     */
    private fun bindLights(
        program: Int,
        lit: SKRenderLit,
    ) {
        val lights = lit.lighting.lights
        val position = FloatArray(MAX_LIGHTS * FLOATS_PER_LIGHT)
        val color = FloatArray(MAX_LIGHTS * FLOATS_PER_LIGHT)
        val ambient = FloatArray(MAX_LIGHTS * FLOATS_PER_LIGHT)
        val shadow = FloatArray(MAX_LIGHTS * FLOATS_PER_LIGHT)
        for ((index, light) in lights.withIndex()) {
            val at = index * FLOATS_PER_LIGHT
            floatArrayOf(
                light.scenePosition.x,
                light.scenePosition.y,
                light.referencePosition.x,
                light.referencePosition.y,
            ).copyInto(position, at)
            val alpha = alphaOf(light.color)
            floatArrayOf(
                redOf(light.color) * alpha,
                greenOf(light.color) * alpha,
                blueOf(light.color) * alpha,
                light.falloff,
            )
                .copyInto(color, at)
            val lightsSprite = if (lit.lights and (1 shl index) != 0) 1f else 0f
            val castsShadows = if (hasOccluders && lit.lighting.casters[index].isNotEmpty()) 2f else 0f
            floatArrayOf(
                redOf(light.ambientColor),
                greenOf(light.ambientColor),
                blueOf(light.ambientColor),
                lightsSprite + castsShadows,
            ).copyInto(ambient, at)
            floatArrayOf(
                redOf(light.shadowColor),
                greenOf(light.shadowColor),
                blueOf(light.shadowColor),
                alphaOf(light.shadowColor),
            ).copyInto(shadow, at)
        }
        GLES20.glUniform4fv(location(program, "sk_LightPosition"), MAX_LIGHTS, position, 0)
        GLES20.glUniform4fv(location(program, "sk_LightColor"), MAX_LIGHTS, color, 0)
        GLES20.glUniform4fv(location(program, "sk_LightAmbient"), MAX_LIGHTS, ambient, 0)
        GLES20.glUniform4fv(location(program, "sk_ShadowColor"), MAX_LIGHTS, shadow, 0)
    }

    private fun location(
        program: Int,
        name: String,
    ): Int = uniforms.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }

    /** Occluder map [index], (re)created at [width]x[height] if it isn't that size. */
    private fun occluderMap(
        index: Int,
        width: Int,
        height: Int,
    ): SKOffscreenFramebuffer {
        val existing = occluderMaps[index]
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.release()
        return SKOffscreenFramebuffer(width, height).also { occluderMaps[index] = it }
    }

    private companion object {
        const val OCCLUDER_TRANSFORM_FLOATS = 6
    }
}
