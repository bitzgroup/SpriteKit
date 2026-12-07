package jp.co.bitz.spritekit

/** The most lights that light a scene: Apple lights a sprite by at most eight. */
internal const val MAX_LIGHTS = 8

/**
 * One enabled [SKLightNode], as a frame draws it: where it is in the scene's coordinates
 * ([scenePosition]) and in those the frame's vertices are in ([referencePosition]), and its
 * properties.
 */
internal data class SKRenderLight(
    val scenePosition: Vector2,
    val referencePosition: Vector2,
    val categoryBitMask: Int,
    val color: Int,
    val ambientColor: Int,
    val shadowColor: Int,
    val falloff: Float,
)

/**
 * The lights lighting one frame of a scene, at most [MAX_LIGHTS], [height] above it (a quarter of
 * its smaller side), and [referenceToScene], which takes the frame's vertices into the scene's
 * coordinates, where lighting is worked out (recorded on iOS/tvOS simulators). Collecting the
 * frame's commands fills in [casters]. Compared by identity.
 */
internal class SKSceneLighting(
    val lights: List<SKRenderLight>,
    val height: Float,
    val referenceToScene: SKAffineTransform,
) {
    /** For each of [lights], the commands drawing the sprites that cast its shadows. */
    val casters: List<MutableList<SKRenderCommand>> = List(lights.size) { mutableListOf() }

    /** Whether any light has a sprite casting its shadows. */
    val hasShadows: Boolean get() = casters.any { it.isNotEmpty() }

    /** The lights lighting a sprite with [lightingBitMask], as a bit per index into [lights]. */
    fun lightsFor(lightingBitMask: Int): Int {
        var bits = 0
        for ((index, light) in lights.withIndex()) {
            if (light.categoryBitMask and lightingBitMask != 0) bits = bits or (1 shl index)
        }
        return bits
    }

    /** How [node] is lit, or `null` when no light lights it or it draws with its own shader. */
    fun litFor(node: SKSpriteNode): SKRenderLit? {
        val lights = lightsFor(node.lightingBitMask)
        if (node.shader != null || lights == 0) return null
        val lit = SKRenderLit(this, lights, node.normalTexture)
        return lit.normalTexture?.let {
            val (scale, offset) = normalTextureMapping(node.texture, it)
            lit.copy(normalScale = scale, normalOffset = offset)
        } ?: lit
    }

    /** Records [command], a sprite's, as casting the shadows of the lights [shadowCastBitMask] selects. */
    fun addCaster(
        command: SKRenderCommand,
        shadowCastBitMask: Int,
    ) {
        for ((index, light) in lights.withIndex()) {
            if (light.categoryBitMask and shadowCastBitMask != 0) casters[index] += command
        }
    }
}

/**
 * How a lit sprite's command is lit: by the lights of [lighting] whose bits [lights] sets (see
 * [SKSceneLighting.lightsFor]), facing the normals of [normalTexture] (the flat normal without
 * one), read at its texture coordinates scaled by [normalScale] and moved by [normalOffset] — both
 * in the renderer's texture coordinates, which grow up the image.
 */
internal data class SKRenderLit(
    val lighting: SKSceneLighting,
    val lights: Int,
    val normalTexture: SKTexture?,
    val normalScale: Vector2 = Vector2(1f, 1f),
    val normalOffset: Vector2 = Vector2.Zero,
)

/**
 * The lighting of a frame of [scene] whose vertices are in the coordinates [sceneToReference]
 * takes the scene's into: its first [MAX_LIGHTS] enabled [SKLightNode]s in tree order, or `null`
 * when it has none.
 */
internal fun sceneLighting(
    scene: SKScene,
    sceneToReference: SKAffineTransform,
): SKSceneLighting? {
    val nodes = mutableListOf<SKLightNode>()
    collectLights(scene, nodes)
    if (nodes.isEmpty()) return null
    val lights =
        nodes.map {
            val position = it.convertTo(Vector2.Zero, scene)
            SKRenderLight(
                scenePosition = position,
                referencePosition = sceneToReference.apply(position),
                categoryBitMask = it.categoryBitMask,
                color = it.lightColor,
                ambientColor = it.ambientColor,
                shadowColor = it.shadowColor,
                falloff = it.falloff,
            )
        }
    return SKSceneLighting(
        lights,
        height = minOf(scene.size.x, scene.size.y) / LIGHT_HEIGHT_DIVISOR,
        referenceToScene = sceneToReference.inverted(),
    )
}

/**
 * The lighting [SKView.texture] draws [scene] with when it renders the scene itself, in the space
 * [buildSubtreeRenderCommands] puts its commands in.
 */
internal fun subtreeLighting(scene: SKScene): SKSceneLighting? =
    sceneLighting(scene, affineTransformOf(scene::localToParent))

/** The affine transform that [map], itself affine, is: worked out from where it takes three points. */
internal fun affineTransformOf(map: (Vector2) -> Vector2): SKAffineTransform {
    val origin = map(Vector2.Zero)
    val xAxis = map(Vector2(1f, 0f)) - origin
    val yAxis = map(Vector2(0f, 1f)) - origin
    return SKAffineTransform(xAxis.x, yAxis.x, xAxis.y, yAxis.y, origin.x, origin.y)
}

/** This transform's inverse; a transform with no area maps everything to the origin. */
internal fun SKAffineTransform.inverted(): SKAffineTransform {
    val determinant = a * d - b * c
    if (determinant == 0f) return SKAffineTransform(0f, 0f, 0f, 0f, 0f, 0f)
    val ia = d / determinant
    val ib = -b / determinant
    val ic = -c / determinant
    val id = a / determinant
    return SKAffineTransform(ia, ib, ic, id, -(ia * tx + ib * ty), -(ic * tx + id * ty))
}

/** Adds [node]'s enabled lights, its own and its descendants', to [out], up to [MAX_LIGHTS]. */
private fun collectLights(
    node: SKNode,
    out: MutableList<SKLightNode>,
) {
    if (out.size >= MAX_LIGHTS) return
    if (node is SKLightNode && node.isEnabled) out += node
    for (child in node.children) collectLights(child, out)
}

/**
 * How [normalTexture] covers a sprite drawn with [texture]: the scale and offset taking
 * the sprite's texture coordinates to its normal texture's (see [SKRenderLit]). The normal texture
 * covers the sprite as its texture does — the whole of each texture's own
 * [SKTexture.textureRect], the unit square for an untextured sprite.
 */
internal fun normalTextureMapping(
    texture: SKTexture?,
    normalTexture: SKTexture,
): Pair<Vector2, Vector2> {
    val from = texture?.textureRect ?: FULL_UNIT_RECT
    val to = normalTexture.textureRect
    val scaleU = to.width / from.width
    val scaleV = to.height / from.height
    val offsetU = to.left - from.left * scaleU
    // `v` grows down the bitmap, while the renderer's coordinates are `1 − v`.
    val offsetV = to.top - from.top * scaleV
    return Vector2(scaleU, scaleV) to Vector2(offsetU, 1f - scaleV - offsetV)
}

private const val LIGHT_HEIGHT_DIVISOR = 4f
