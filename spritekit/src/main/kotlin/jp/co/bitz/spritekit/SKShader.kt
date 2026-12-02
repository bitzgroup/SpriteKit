package jp.co.bitz.spritekit

/**
 * GPU-side compiled-program state for a custom [SKShader] — one instance per [SKShader], the same
 * persistent-descriptor/lazily-(re)created-GPU-handle split [SKTextureGpuState] uses. Not part of
 * this library's public API — see `docs/ARCHITECTURE.md`'s "GPU resource lifecycle and context
 * loss" section.
 *
 * [compiledSource] additionally tracks *which* [SKShader.source] string was last compiled into
 * [binding] — [SKShader.source] is a mutable `var`, and this lets the renderer recompile on an
 * in-place edit, not just after `EGLContext` loss. [masked] is the same for the variant the
 * renderer draws under an [SKCropNode].
 */
internal class SKShaderGpuState {
    var binding: SKProgramBinding? = null
    var uploadedGeneration: Int = -1
    var compiledSource: String? = null
    var compiledDeclarations: List<Pair<String, String>>? = null

    /**
     * `true` once [compiledSource] has been attempted and failed to compile/link (bad GLSL) —
     * the renderer falls back to its own default program rather than crashing on invalid
     * user-supplied shader source, and won't keep retrying every frame until [SKShader.source] is
     * actually edited again.
     */
    var compileFailed: Boolean = false

    val masked: SKShaderGpuState by lazy { SKShaderGpuState() }
}

/**
 * A custom GLSL ES fragment shader — mirrors Apple's `SKShader`. Set it on [SKSpriteNode.shader],
 * [SKShapeNode.fillShader]/[SKShapeNode.strokeShader] or [SKEmitterNode.shader].
 *
 * [source] is a fragment shader's `void main()` writing `gl_FragColor`, written as for Apple: it can
 * use Apple's built-in symbols without declaring them, as recorded on iOS/tvOS simulators:
 * ```glsl
 * uniform sampler2D u_texture;  // the node's texture (opaque white if it has none), premultiplied
 * varying vec2 v_tex_coord;     // where in it, growing right and up from its bottom left
 * varying vec4 v_color_mix;     // the node's color, blend factor and alpha, premultiplied
 * uniform float u_time;         // seconds, counting up while the view draws
 * uniform float u_path_length;  // a stroke shader's path length (0 for a fill)
 * varying float v_path_distance; // how far along that path the pixel is, from its start
 * vec4 SKDefaultShading();      // the color the node would draw without a shader
 * ```
 * The color written is drawn as is — premultiplied, and not multiplied by the node's alpha again.
 * A sprite's `v_tex_coord` is in its whole texture's space even for a sub-texture; a fill's spans
 * its bounding box. Each of [uniforms] is bound under its own [SKUniform.name], and each of
 * [attributes] reads, under its name, the drawing node's value for it; as on Apple, the source
 * needn't declare either (a declaration of its own is kept). Source written for this
 * library's own names instead (declaring `varying vec2 v_TexCoord`, `varying vec4 v_Color` and
 * `uniform sampler2D u_Texture`, the same values) works too.
 *
 * The built-in symbols are macros for names starting with `sk_`, which a source can't use itself.
 * A shader that fails to compile draws the node as if it had none, as on Apple.
 */
public class SKShader(
    public var source: String,
    public var uniforms: MutableList<SKUniform> = mutableListOf(),
    public var attributes: MutableList<SKAttribute> = mutableListOf(),
) {
    internal val gpuState = SKShaderGpuState()

    /** The uniform named [name] currently in [uniforms], or `null` if none has been added. */
    public fun uniformNamed(name: String): SKUniform? = uniforms.firstOrNull { it.name == name }

    /** Adds [uniform] to [uniforms], replacing any existing uniform with the same [SKUniform.name]. */
    public fun addUniform(uniform: SKUniform) {
        uniforms.removeAll { it.name == uniform.name }
        uniforms += uniform
    }

    public companion object {
        /**
         * A built-in example shader demonstrating the [SKShader] extension point:
         * blends each pixel between its own color and its
         * grayscale luminance (standard NTSC luma weights), by [intensity] — `0` leaves the
         * texture untouched, `1` is fully grayscale. [intensity] is exposed as a live-adjustable
         * `"u_Intensity"` [SKUniform] on the returned shader (`shader.uniformNamed("u_Intensity")`).
         */
        public fun grayscale(intensity: Float = 1f): SKShader =
            SKShader(
                source = GRAYSCALE_FRAGMENT_SOURCE,
                uniforms = mutableListOf(SKUniform("u_Intensity", intensity)),
            )
    }
}

private const val GRAYSCALE_FRAGMENT_SOURCE = """
    uniform float u_Intensity;
    void main() {
        vec4 texColor = SKDefaultShading();
        float luma = dot(texColor.rgb, vec3(0.299, 0.587, 0.114));
        gl_FragColor = vec4(mix(texColor.rgb, vec3(luma), u_Intensity), texColor.a);
    }
"""
