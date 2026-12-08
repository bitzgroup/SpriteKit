package jp.co.bitz.spritekit

/**
 * A node that draws its children together, as one image, before that image is drawn into the
 * scene — mirrors Apple's `SKEffectNode`, minus its Core Image `filter`, which has no Android
 * equivalent. [SKScene] is one too, as on Apple.
 *
 * As on Apple (recorded on iOS/tvOS simulators), with [shouldEnableEffects] set the children are
 * drawn into a transparent image covering this node's [calculateAccumulatedFrame], blending among
 * themselves there, and that image is drawn where the node is in the draw order — the children's
 * own z-positions only order them among themselves — with this node's [alpha], [blendMode] and
 * [shader]. So a translucent effect node shows its overlapping children as one layer, where a plain
 * node's alpha applies to each child on its own. A node with nothing to draw in an area-less frame
 * draws nothing, even with a shader. With [shouldEnableEffects] cleared it's a plain node: its
 * [blendMode] and [shader] don't apply. See `docs/API_COMPATIBILITY.md`.
 */
public open class SKEffectNode :
    SKNode(),
    SKWarpable {
    override fun copy(): SKEffectNode = copyInto(SKEffectNode())

    override fun copyState(target: SKNode) {
        super.copyState(target)
        if (target !is SKEffectNode) return
        target.shouldEnableEffects = shouldEnableEffects
        target.shouldRasterize = shouldRasterize
        target.shouldCenterFilter = shouldCenterFilter
        target.blendMode = blendMode
        target.shader = shader
        target.attributeValues = attributeValues.toMutableMap()
        // As on Apple (recorded on iOS/tvOS simulators), a copy has neither the warp nor its
        // subdivisionLevels.
    }

    /**
     * How the children's image is distorted, with [shouldEnableEffects] set — see
     * [SKWarpGeometryGrid]. Its unit square is the image's, [calculateAccumulatedFrame]; as on
     * Apple (recorded on iOS/tvOS simulators), neither that nor [frame] takes the warp in, and a
     * copy isn't warped.
     *
     * @since 0.6.0
     */
    override var warpGeometry: SKWarpGeometry? = null

    /** @since 0.6.0 */
    override var subdivisionLevels: Int = DEFAULT_SUBDIVISION_LEVELS

    /**
     * Whether the children are drawn as one image, with [blendMode] and [shader] applied to it —
     * see this class's KDoc. Defaults to `true`, but to `false` for an [SKScene], as on Apple.
     */
    public var shouldEnableEffects: Boolean = true

    /**
     * Apple's hint to keep the drawn image between frames. Stored for API parity: as Apple does when
     * the children change (recorded on iOS/tvOS), this library draws the image again every frame,
     * so it has no observable effect.
     */
    public var shouldRasterize: Boolean = false

    /** Stored for API parity: it positions a Core Image filter's input, and there's no `filter`. */
    public var shouldCenterFilter: Boolean = true

    /**
     * How the children's image combines with what's already drawn, with [shouldEnableEffects] set.
     * Defaults to [SKBlendMode.Alpha].
     */
    public var blendMode: SKBlendMode = SKBlendMode.Alpha

    /**
     * A custom fragment shader the children's image is drawn with, with [shouldEnableEffects] set —
     * `null` (the default) draws it as is. Its `u_texture` is the image, `v_tex_coord` runs `0..1`
     * across [calculateAccumulatedFrame] (an [SKScene]'s [SKScene.size]), and `v_color_mix` is white
     * at this node's alpha. See `SKShader.kt`.
     */
    public var shader: SKShader? = null

    /**
     * This node's values for its shader's [SKShader.attributes], by [SKAttribute.name] — Apple's
     * `attributeValues`.
     */
    public var attributeValues: MutableMap<String, SKAttributeValue> = mutableMapOf()

    /** Sets this node's [value] for the shader attribute named [forAttribute]. */
    public fun setValue(
        value: SKAttributeValue,
        forAttribute: String,
    ) {
        attributeValues[forAttribute] = value
    }

    /** This node's value for the shader attribute named [forAttributeNamed], or `null` if it has none. */
    public fun value(forAttributeNamed: String): SKAttributeValue? = attributeValues[forAttributeNamed]
}
