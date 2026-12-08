package jp.co.bitz.spritekit

import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.cos
import kotlin.math.sin

/**
 * A single rendered vertex: [position] already in the presenting [SKScene]'s (or, if one is set,
 * [SKScene.camera]'s) coordinate space, plus texture coordinates (`v` growing down the texture's
 * bitmap), an [alpha] multiplier on top of its command's color (below `1` only across an
 * antialiased [SKShapeNode] outline's fringe), and for an outline drawn by a stroke shader, how far
 * along its path it is ([pathDistance], the shader's `v_path_distance`).
 */
internal data class SKRenderVertex(
    val position: Vector2,
    val u: Float,
    val v: Float,
    val alpha: Float = 1f,
    val pathDistance: Float = 0f,
)

/** A vertex color multiplier, each channel normalized `0..1`. Not part of the public API. */
internal data class SKVertexColor(
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float,
)

/**
 * One draw command ready for [SKSceneRenderer]: a flat triangle list ([vertices].size is always a
 * multiple of 3) to draw with [texture] (`null` renders flat-colored, via the renderer's built-in
 * white fallback texture — used by untextured [SKSpriteNode]s, every [SKShapeNode] stroke, and
 * every [SKShapeNode] fill without an [SKShapeNode.fillTexture]), [blendMode], [shader] (`null`
 * draws with the renderer's default program; see `SKShader.kt`) with the node's [pathLength] (a
 * stroke shader's `u_path_length`) and [attributeValues], and — if this command's node is under an
 * [SKCropNode] — that node's [mask].
 * [masksByThreshold] says how the command covers a mask it's part of: wholly wherever its alpha
 * reaches [SK_MASK_THRESHOLD] (sprites and other textured quads) or by its alpha (shapes). A
 * command with a [group] draws that group's image as its texture instead of [texture]. A lit
 * sprite's command says how it's lit ([lit]). Not part of the public API.
 */
internal data class SKRenderCommand(
    val texture: SKTexture?,
    val blendMode: SKBlendMode,
    val vertices: List<SKRenderVertex>,
    val color: SKVertexColor,
    val mask: SKRenderMask? = null,
    val shader: SKShader? = null,
    val masksByThreshold: Boolean = true,
    val pathLength: Float = 0f,
    val attributeValues: Map<String, SKAttributeValue> = emptyMap(),
    val group: SKRenderGroup? = null,
    val lit: SKRenderLit? = null,
)

/** The alpha at which a sprite's pixel covers an [SKCropNode]'s mask, as on Apple (recorded on iOS/tvOS). */
internal const val SK_MASK_THRESHOLD = 0.05f

/**
 * An [SKCropNode]'s mask: the [commands] that draw its [SKCropNode.maskNode], in the same space as
 * the content they mask. Content under the crop node shows in proportion to the coverage they draw
 * (see [SKRenderCommand.masksByThreshold]), within [parent], an enclosing crop node's mask, if any;
 * [commands] are themselves masked by [parent]. Compared by identity. Not part of the public API.
 */
internal class SKRenderMask(
    val commands: List<SKRenderCommand>,
    val parent: SKRenderMask?,
)

/**
 * Flattens [scene]'s node tree into an ordered list of [SKRenderCommand]s, ready for
 * [SKSceneRenderer] to draw in order: sorted by each node's *effective* z-position — its own
 * [SKNode.zPosition] plus every ancestor's, accumulated down the tree (ties broken by
 * tree-traversal order) — matching Apple's documented rule that "the value \[of zPosition\] is
 * relative to the parent node" (a container's zPosition lifts its whole subtree above/below
 * sibling subtrees, even when the children themselves are left at the default `0`). See
 * `docs/ARCHITECTURE.md`.
 * [SKSpriteNode]/[SKLabelNode] each contribute one command (a textured quad); [SKShapeNode]
 * contributes up to two per contour (a fill — flat, or sampling [SKShapeNode.fillTexture] — then
 * an untextured stroke, in that order) — they all reduce to the same "flat triangle list,
 * texture, blend mode, vertex color" shape, so one renderer draws all three node types.
 *
 * Every position is expressed relative to [SKScene.camera] if one is set, or [scene] itself
 * otherwise — see `docs/ARCHITECTURE.md`. Descendants of an [SKCropNode] carry that
 * node's [SKRenderCommand.mask], and are drawn together where the crop node itself is in the
 * order — their z-positions only order them among themselves — as on Apple. So are those of an
 * [SKEffectNode] with [SKEffectNode.shouldEnableEffects] set, as one command drawing an
 * [SKRenderGroup] of theirs; and with [scene]'s own effects enabled, all its nodes are one such
 * command across its [SKScene.size], as on Apple (recorded on iOS/tvOS).
 *
 * Pure Kotlin, reusing [SKNode.convertTo] to correctly account for every
 * ancestor's position/rotation/scale — no OpenGL dependency, so this is unit-testable
 * independent of a live GL context, *except* when the scene contains an [SKLabelNode] with
 * non-empty [SKLabelNode.text] or an [SKShapeNode] with a non-null [SKShapeNode.path] — both
 * touch Android APIs ([renderLabelBitmap]'s `Paint`/`Canvas`, [flattenPath]'s `PathMeasure`) that
 * aren't safe to call from plain JVM unit tests; see `docs/ROADMAP.md`'s testing notes.
 *
 * [pixelSize] is one screen pixel in points (`1 / density`), which antialiased [SKShapeNode]
 * outlines size their fade by; `0` draws every outline hard-edged.
 *
 * With [lighting] ([sceneLighting]'s, into the space of the scene's camera, or else the scene's
 * own, which the commands are in), every sprite it lights carries its [SKRenderCommand.lit], and
 * every sprite casting a shadow is recorded in its [SKSceneLighting.casters].
 */
internal fun buildRenderCommands(
    scene: SKScene,
    pixelSize: Float = 0f,
    lighting: SKSceneLighting? = null,
): List<SKRenderCommand> =
    SKRenderCommandCollector(scene.camera ?: scene, pixelSize, lighting = lighting).collectRoot(scene)

/**
 * The [SKRenderCommand]s that draw [node] and its descendants on their own, in the space of
 * [node]'s parent (its own space if it has none), the space its
 * [SKNode.calculateAccumulatedFrame] is in — what [SKView.texture] renders. [node]'s own transform,
 * alpha and visibility apply; its ancestors' don't. A scene is lit by [lighting]
 * ([subtreeLighting]'s), as [buildRenderCommands] lights it.
 */
internal fun buildSubtreeRenderCommands(
    node: SKNode,
    pixelSize: Float = 0f,
    lighting: SKSceneLighting? = null,
): List<SKRenderCommand> {
    val commands = SKRenderCommandCollector(node.parent ?: node, pixelSize, lighting = lighting).collectRoot(node)
    if (node.parent != null) return commands
    // Without a parent, the walk drew in the node's own space; its frame applies its transform.
    val mapper = SKRenderCommandMapper(node::localToParent, base = null)
    lighting?.casters?.forEach { casters -> casters.replaceAll(mapper::map) }
    return mapper.map(commands)
}

/**
 * Moves commands into another space by [transform], each mask with them, and puts those drawn
 * without a mask under [base].
 */
private class SKRenderCommandMapper(
    private val transform: (Vector2) -> Vector2,
    private val base: SKRenderMask?,
) {
    private val masks = IdentityHashMap<SKRenderMask, SKRenderMask>()

    fun map(commands: List<SKRenderCommand>): List<SKRenderCommand> = commands.map(::map)

    fun map(command: SKRenderCommand): SKRenderCommand =
        command.copy(
            vertices = command.vertices.map { it.copy(position = transform(it.position)) },
            mask = map(command.mask),
            group = command.group?.let(::map),
        )

    /** A group's commands are drawn on their own, so they stay without a mask rather than taking [base]. */
    private fun map(group: SKRenderGroup): SKRenderGroup =
        SKRenderGroup(
            SKRenderCommandMapper(transform, base = null).map(group.commands),
            group.corners.map(transform),
            group.background,
        )

    private fun map(mask: SKRenderMask?): SKRenderMask? =
        if (mask == null) {
            base
        } else {
            masks.getOrPut(mask) { SKRenderMask(map(mask.commands), map(mask.parent)) }
        }
}

/**
 * Everything a leaf node needs to build its [SKRenderCommand]: where it's drawn relative to,
 * any inherited crop node's mask, and [zPosition] — this node's *effective* z-position (its own
 * [SKNode.zPosition] plus every ancestor's), used as the sort key instead of the node's own raw
 * value so a container's zPosition lifts its whole subtree, matching Apple.
 */
@Suppress("LongParameterList")
private class RenderContext(
    val referenceNode: SKNode,
    val mask: SKRenderMask?,
    val add: (SKRenderCommand, Float) -> Unit,
    val zPosition: Float,
    val worldVersion: Long,
    val referenceVersion: Long,
    val pixelSize: Float,
    val lighting: SKSceneLighting? = null,
)

/**
 * Walks a scene's tree (or one subtree), collecting [SKRenderCommand]s. Holds the mutable state the walk needs
 * (the output list, a tree-order counter). An [SKCropNode]'s children are collected by a collector
 * of their own, under the crop node's [mask], sharing [emittersBySpace].
 */
private class SKRenderCommandCollector(
    private val referenceNode: SKNode,
    private val pixelSize: Float,
    private val mask: SKRenderMask? = null,
    /**
     * Every emitter in the scene with particles living in another node's space (its
     * [SKEmitterNode.targetNode]), keyed by that node: they're drawn with it, not with the emitter.
     */
    private val emittersBySpace: IdentityHashMap<SKNode, MutableList<SKEmitterNode>> = IdentityHashMap(),
    /** The scene's lighting, when its sprites are drawn lit. */
    private val lighting: SKSceneLighting? = null,
) {
    private val commands = mutableListOf<Pair<SKRenderCommand, Pair<Float, Int>>>()
    private var order = 0

    // Computed once up front (root to referenceNode), not during the main walk below, since
    // referenceNode (the scene, or its camera) isn't necessarily visited before the nodes being
    // converted into its space. Calling `worldTransformVersion` again for the same nodes when the
    // main walk does reach them is harmless -- see that function's KDoc.
    private val referenceVersion = referenceWorldVersion(referenceNode)

    /** [root]'s commands: [collect]'s, or with [SKScene] effects enabled, [collectSceneEffect]'s. */
    fun collectRoot(root: SKNode): List<SKRenderCommand> {
        val scene = (root as? SKScene)?.takeIf { it.shouldEnableEffects } ?: return collect(root)
        return listOfNotNull(collectSceneEffect(scene))
    }

    fun collect(root: SKNode): List<SKRenderCommand> {
        collectTargetedEmitters(root)
        visit(
            root,
            inheritedAlpha = 1f,
            inheritedHidden = false,
            inheritedZPosition = 0f,
            parentWorldVersion = 0L,
        )
        return sorted()
    }

    /**
     * The command drawing [scene] as one image, as Apple does with
     * [SKEffectNode.shouldEnableEffects] set (recorded on iOS/tvOS): like any effect node's (see
     * [visitEffect]), but across the scene's [SKScene.size] — its area around its anchor point —
     * and over its [SKScene.backgroundColor], which the image starts from too. `null` when there's
     * nothing to draw.
     */
    fun collectSceneEffect(scene: SKScene): SKRenderCommand? {
        collectTargetedEmitters(scene)
        val area = textureArea(scene)?.takeUnless { scene.isHidden || scene.alpha <= 0f } ?: return null
        val worldVersion = scene.worldTransformVersion(0L)
        emittersBySpace[scene]?.let { emitters ->
            val context =
                RenderContext(referenceNode, null, ::add, scene.zPosition, worldVersion, referenceVersion, pixelSize)
            emitters.forEach { addParticleCommands(it, scene, context, alpha = 1f) }
        }
        for (child in scene.children) visit(child, 1f, false, scene.zPosition, worldVersion)
        val group = SKRenderGroup(sorted(), scene.convertAllTo(corners(area), referenceNode), scene.backgroundColor)
        return effectCommand(scene, group, scene.alpha, mask = null)
    }

    private fun sorted(): List<SKRenderCommand> =
        commands.sortedWith(compareBy({ it.second.first }, { it.second.second })).map { it.first }

    private fun collectTargetedEmitters(node: SKNode) {
        if (node is SKEmitterNode) {
            for (space in node.particles.mapTo(Collections.newSetFromMap(IdentityHashMap())) { it.space }) {
                if (space !== node) emittersBySpace.getOrPut(space) { mutableListOf() } += node
            }
        }
        for (child in node.children) collectTargetedEmitters(child)
    }

    private fun add(
        command: SKRenderCommand,
        zPosition: Float,
    ) {
        commands += command to (zPosition to order)
    }

    private fun visit(
        node: SKNode,
        inheritedAlpha: Float,
        inheritedHidden: Boolean,
        inheritedZPosition: Float,
        parentWorldVersion: Long,
    ) {
        order++
        val hidden = inheritedHidden || node.isHidden
        val alpha = inheritedAlpha * node.alpha
        val zPosition = inheritedZPosition + node.zPosition
        val worldVersion = node.worldTransformVersion(parentWorldVersion)
        if (node is SKCropNode) {
            visitCrop(node, inheritedAlpha, hidden, zPosition, worldVersion)
            return
        }
        if (node is SKEffectNode && node.shouldEnableEffects && node !is SKScene) {
            visitEffect(node, alpha, hidden, zPosition, worldVersion)
            return
        }
        if (!hidden && alpha > 0f) {
            val context =
                RenderContext(
                    referenceNode,
                    mask,
                    ::add,
                    zPosition,
                    worldVersion,
                    referenceVersion,
                    pixelSize,
                    lighting,
                )
            addCommand(node, context, alpha)
            emittersBySpace[node]?.forEach { addParticleCommands(it, node, context, alpha) }
        }
        for (child in node.children) visit(child, alpha, hidden, zPosition, worldVersion)
    }

    /**
     * [node]'s children, collected under its mask and added together at [node]'s place in the
     * order. As on Apple (recorded on iOS/tvOS): without a [SKCropNode.maskNode] nothing is
     * cropped; a mask that draws nothing hides everything; and the crop node's own alpha doesn't
     * apply to its children, though `0` hides them.
     */
    private fun visitCrop(
        node: SKCropNode,
        inheritedAlpha: Float,
        hidden: Boolean,
        zPosition: Float,
        worldVersion: Long,
    ) {
        if (hidden || node.alpha <= 0f) return
        val maskNode = node.maskNode
        val cropMask =
            if (maskNode == null) {
                mask
            } else {
                SKRenderMask(maskCommands(node, maskNode).ifEmpty { return }, parent = mask)
            }
        val group = SKRenderCommandCollector(referenceNode, pixelSize, cropMask, emittersBySpace, lighting)
        for (child in node.children) group.visit(child, inheritedAlpha, false, zPosition, worldVersion)
        for (command in group.sorted()) add(command, zPosition)
    }

    /**
     * [node]'s children — and particles living in its space — collected as one [SKRenderGroup],
     * drawn by one command at [node]'s place in the order with [node]'s [alpha] (its ancestors'
     * included), [SKEffectNode.blendMode] and [SKEffectNode.shader], across its
     * [SKNode.calculateAccumulatedFrame]: hidden children's included, and nothing drawn when it has
     * no area, as on Apple (recorded on iOS/tvOS). The children are drawn with their own alphas
     * alone, and without any enclosing crop node's mask, which applies to the image instead.
     */
    private fun visitEffect(
        node: SKEffectNode,
        alpha: Float,
        hidden: Boolean,
        zPosition: Float,
        worldVersion: Long,
    ) {
        if (hidden || alpha <= 0f) return
        val frame = node.calculateAccumulatedFrame().takeIf { it.hasArea } ?: return
        val group = SKRenderCommandCollector(referenceNode, pixelSize, mask = null, emittersBySpace, lighting)
        emittersBySpace[node]?.let { emitters ->
            val context =
                RenderContext(referenceNode, null, group::add, zPosition, worldVersion, referenceVersion, pixelSize)
            emitters.forEach { addParticleCommands(it, node, context, alpha = 1f) }
        }
        for (child in node.children) group.visit(child, 1f, false, zPosition, worldVersion)
        val corners =
            node.parent?.convertAllTo(corners(frame), referenceNode)
                // A parentless node is the walk's own space: its frame is in its parent's.
                ?: corners(frame).map(node::parentToLocal)
        val warp =
            (node.warpGeometry as? SKWarpGeometryGrid)?.let { grid ->
                val sceneCorners = node.parent?.convertAllTo(corners(frame), sceneSpace(node)) ?: corners(frame)
                grid.vertices(corners, sceneCorners, FULL_UNIT_RECT, node.subdivisionLevels)
            }
        add(effectCommand(node, SKRenderGroup(group.sorted(), corners), alpha, mask, warp), zPosition)
    }

    /**
     * The commands drawing [maskNode] where [crop] uses it: placed by its own transform in
     * [crop]'s space, wherever (or whether) it's in the tree, with its own alpha and visibility but
     * not its ancestors' (recorded on iOS/tvOS); masked by [mask], any enclosing crop node's.
     */
    private fun maskCommands(
        crop: SKCropNode,
        maskNode: SKNode,
    ): List<SKRenderCommand> {
        // In the mask's parent's space, which its own transform maps it into; without a parent,
        // the walk draws in the mask's own space, so that transform is applied here instead.
        val local = SKRenderCommandCollector(maskNode.parent ?: maskNode, pixelSize)
        val toCrop: (Vector2) -> Vector2 = if (maskNode.parent == null) maskNode::localToParent else { point -> point }
        return SKRenderCommandMapper({ crop.convertTo(toCrop(it), referenceNode) }, base = mask)
            .map(local.collect(maskNode))
    }
}

/**
 * The command drawing [group]'s image across its corners: white at [alpha] (a shader's
 * `v_color_mix`), with [node]'s [SKEffectNode.blendMode], [SKEffectNode.shader] and
 * [SKEffectNode.attributeValues], under [mask]. Its image is premultiplied, so it covers a mask
 * it's part of by its alpha.
 */
private fun effectCommand(
    node: SKEffectNode,
    group: SKRenderGroup,
    alpha: Float,
    mask: SKRenderMask?,
    warpedVertices: List<SKRenderVertex>? = null,
): SKRenderCommand =
    SKRenderCommand(
        texture = null,
        blendMode = node.blendMode,
        vertices = warpedVertices ?: quadVertices(group.corners, Rect(0f, 0f, 1f, 1f)),
        color = SKVertexColor(1f, 1f, 1f, alpha),
        mask = mask,
        shader = node.shader,
        masksByThreshold = false,
        attributeValues = node.attributeValues,
        group = group,
    )

/**
 * [referenceNode]'s own [SKNode.worldTransformVersion], walking from the topmost ancestor down to
 * [referenceNode] itself (the order [SKNode.worldTransformVersion] requires) — see
 * [SKRenderCommandCollector.referenceVersion].
 */
private fun referenceWorldVersion(referenceNode: SKNode): Long {
    val rootToReference = generateSequence(referenceNode) { it.parent }.toList().asReversed()
    var version = 0L
    for (node in rootToReference) version = node.worldTransformVersion(version)
    return version
}

private fun addCommand(
    node: SKNode,
    context: RenderContext,
    alpha: Float,
) {
    when (node) {
        is SKSpriteNode -> addSpriteCommand(node, context, alpha)
        is SKLabelNode -> addLabelCommand(node, context, alpha)
        is SKShapeNode -> addShapeCommands(node, context, alpha)
        is SKEmitterNode -> addParticleCommands(node, node, context, alpha)
        is SKTileMapNode -> addTileMapCommands(node, context, alpha)
        else -> Unit
    }
}

private fun addSpriteCommand(
    node: SKSpriteNode,
    context: RenderContext,
    alpha: Float,
) {
    val texture = node.texture
    val uv = texture?.textureRect ?: Rect(0f, 0f, 1f, 1f)
    val warp = node.warpGeometry as? SKWarpGeometryGrid
    val vertices =
        if (warp != null) {
            val corners = node.localQuadCorners()
            warp.vertices(
                node.convertAllTo(corners, context.referenceNode),
                node.convertAllTo(corners, sceneSpace(node)),
                uv,
                node.subdivisionLevels,
            )
        } else if (texture == null || node.centerRect == FULL_UNIT_RECT) {
            quadVertices(node.convertAllTo(node.localQuadCorners(), context.referenceNode), uv)
        } else {
            node.nineSlices(
                texture,
            ).flatMap { quadVertices(node.convertAllTo(it.corners, context.referenceNode), it.uv) }
        }
    val command =
        SKRenderCommand(
            texture = texture,
            blendMode = node.blendMode,
            vertices = vertices,
            // Apple draws an untextured sprite in its color whatever colorBlendFactor is
            color =
                tintedVertexColor(
                    node.color,
                    if (texture == null) 1f else node.colorBlendFactor,
                    alpha,
                    tintsAlpha = true,
                ),
            mask = context.mask,
            shader = node.shader,
            attributeValues = node.attributeValues,
        )
    val lighting = context.lighting
    if (lighting == null) {
        context.add(command, context.zPosition)
        return
    }
    // A caster hides what's behind it wherever it's drawn at all, whatever crops it.
    if (node.shadowCastBitMask != 0) {
        lighting.addCaster(command.copy(mask = null, shader = null), node.shadowCastBitMask)
    }
    context.add(command.copy(lit = lighting.litFor(node)), context.zPosition)
}

private fun addLabelCommand(
    node: SKLabelNode,
    context: RenderContext,
    alpha: Float,
) {
    val (texture, metrics) = node.renderedLabel() ?: return
    val corners =
        node.convertAllTo(
            labelQuadCorners(metrics, node.horizontalAlignmentMode, node.verticalAlignmentMode),
            context.referenceNode,
        )
    context.add(
        SKRenderCommand(
            texture = texture,
            // Apple draws a label with alpha blending whatever its blendMode is (verified on iOS/tvOS)
            blendMode = SKBlendMode.Alpha,
            vertices = quadVertices(corners, texture.textureRect),
            // fontColor is already baked into the rendered texture; color tints it like a sprite's
            color = tintedVertexColor(node.color, node.colorBlendFactor, alpha, tintsAlpha = true),
            mask = context.mask,
        ),
        context.zPosition,
    )
}

private fun addShapeCommands(
    node: SKShapeNode,
    context: RenderContext,
    alpha: Float,
) {
    val path = node.path ?: return
    val fillAlpha = alphaOf(node.fillColor) * alpha
    val strokeAlpha = alphaOf(node.strokeColor) * alpha
    if (fillAlpha <= 0f && (strokeAlpha <= 0f || node.lineWidth <= 0f)) return

    // Flattening + triangulating a curved path (an ear-clip over the ~100+ points a typical
    // circle flattens to) is expensive enough that redoing it unconditionally every frame is the
    // difference between a static board of a few dozen shapes rendering fine and it pegging the
    // render thread -- see `triangulatedShape`'s KDoc. The per-vertex world-space transform below
    // is cached the same way (`worldVertices`): most shapes on a mostly-static scene haven't
    // actually moved on any given frame, and `SKNode.worldTransformVersion` tells us so without
    // redoing the conversion to find out.
    val shape = triangulatedShape(node, path, context.pixelSize)
    val worldVertices = worldVertices(node, shape, context)
    for (index in shape.fillRanges.indices) {
        if (fillAlpha > 0f) {
            val range = shape.fillRanges[index]
            if (!range.isEmpty()) {
                val vertices = fillVertices(node, shape, worldVertices.slice(range), range)
                context.add(
                    shapeCommand(node, vertices, node.fillColor, fillAlpha, context.mask, node.fillTexture)
                        .copy(shader = node.fillShader),
                    context.zPosition,
                )
            }
        }
        if (strokeAlpha > 0f && node.lineWidth > 0f) {
            val range = shape.strokeRanges[index]
            if (!range.isEmpty()) {
                context.add(
                    strokeCommand(node, shape, worldVertices.slice(range), range, strokeAlpha, context.mask),
                    context.zPosition,
                )
            }
        }
    }
}

/**
 * [SKShapeNode.worldVerticesCache]'s contents: [vertices] is [triangulationCache]'s
 * [SKShapeTriangulationCache.allLocalVertices] already converted into [referenceNode]'s space, as
 * of [worldVersion] (the owning node's [SKNode.worldTransformVersion] at the time) and
 * [referenceVersion] ([referenceNode]'s own, since it can itself move — e.g. a panning camera).
 */
internal class SKShapeWorldVerticesCache(
    val triangulationCache: SKShapeTriangulationCache,
    val referenceNode: SKNode,
    val referenceVersion: Long,
    val worldVersion: Long,
    val vertices: List<SKRenderVertex>,
)

/**
 * [shape]'s [SKShapeTriangulationCache.allLocalVertices] converted into [RenderContext.referenceNode]'s
 * space, reusing [SKShapeNode.worldVerticesCache] when neither [node]'s effective world transform
 * ([SKNode.worldTransformVersion]) nor [RenderContext.referenceNode]'s own has changed since it
 * was computed, and [shape] itself is still the node's current triangulation. Recomputes (one
 * batched [SKNode.convertAllTo] call, wrapping each result as an [SKRenderVertex]) otherwise.
 */
private fun worldVertices(
    node: SKShapeNode,
    shape: SKShapeTriangulationCache,
    context: RenderContext,
): List<SKRenderVertex> {
    val cached = node.worldVerticesCache
    if (cached != null && cached.isFresh(shape, context)) return cached.vertices

    val fresh =
        node.convertAllTo(shape.allLocalVertices, context.referenceNode).mapIndexed { index, position ->
            SKRenderVertex(position, 0f, 0f, shape.vertexAlphas[index])
        }
    node.worldVerticesCache =
        SKShapeWorldVerticesCache(shape, context.referenceNode, context.referenceVersion, context.worldVersion, fresh)
    return fresh
}

/** Whether this cache is still valid for [shape] and [context] -- see [worldVertices]. */
private fun SKShapeWorldVerticesCache.isFresh(
    shape: SKShapeTriangulationCache,
    context: RenderContext,
): Boolean =
    triangulationCache === shape &&
        referenceNode === context.referenceNode &&
        referenceVersion == context.referenceVersion &&
        worldVersion == context.worldVersion

/** [range]'s slice of this list — a view ([List.subList]), not a copy. */
private fun <T> List<T>.slice(range: IntRange): List<T> = subList(range.first, range.last + 1)

/**
 * One contour's outline, [vertices] ([range] of [shape]'s), drawn with [SKShapeNode.strokeShader]
 * when set — each vertex then carrying how far along the path it is.
 */
@Suppress("LongParameterList")
private fun strokeCommand(
    node: SKShapeNode,
    shape: SKShapeTriangulationCache,
    vertices: List<SKRenderVertex>,
    range: IntRange,
    alpha: Float,
    mask: SKRenderMask?,
): SKRenderCommand {
    val command = shapeCommand(node, vertices, node.strokeColor, alpha, mask)
    val shader = node.strokeShader ?: return command
    val distances = shape.strokeDistances
    return command.copy(
        vertices = vertices.mapIndexed { index, vertex -> vertex.copy(pathDistance = distances[range.first + index]) },
        shader = shader,
        pathLength = shape.pathLength,
    )
}

/**
 * One of [node]'s fill or stroke commands, drawn with its [SKShapeNode.blendMode] and
 * [SKShapeNode.attributeValues]. A shape covers a
 * mask by its alpha, as on Apple (recorded on iOS/tvOS).
 */
@Suppress("LongParameterList")
private fun shapeCommand(
    node: SKShapeNode,
    vertices: List<SKRenderVertex>,
    colorInt: Int,
    alpha: Float,
    mask: SKRenderMask?,
    texture: SKTexture? = null,
): SKRenderCommand =
    SKRenderCommand(
        texture = texture,
        blendMode = node.blendMode,
        vertices = vertices,
        color = SKVertexColor(redOf(colorInt), greenOf(colorInt), blueOf(colorInt), alpha),
        mask = mask,
        masksByThreshold = false,
        attributeValues = node.attributeValues,
    )

/**
 * One [SKRenderCommand] per one of [emitter]'s living particles in [space] — the emitter itself,
 * or the node its particles target (see [SKEmitterNode.targetNode]), drawn with that node's
 * transform, [alpha] and effective z-position ([RenderContext.zPosition], plus each particle's
 * own). Each particle is its own small textured quad whose scale, rotation, opacity and color come
 * from its age — sampled from the emitter's keyframe sequences, where set, at the fraction of its
 * lifetime it has lived — reusing the same [quadVertices] shape [addSpriteCommand] does.
 */
private fun addParticleCommands(
    emitter: SKEmitterNode,
    space: SKNode,
    context: RenderContext,
    alpha: Float,
) {
    val texture = emitter.particleTexture
    val uv = texture?.textureRect ?: Rect(0f, 0f, 1f, 1f)
    val halfSize = emitter.effectiveParticleSize() * 0.5f
    for (particle in emitter.particles) {
        if (particle.space !== space) continue
        val life = (particle.age / particle.lifetime).coerceIn(0f, 1f)
        val scale = emitter.particleScaleSequence?.sample(life) ?: particle.scale()
        val rotation = particle.initialRotation + particle.rotationSpeed * particle.age
        val particleAlpha = (emitter.particleAlphaSequence?.sample(life) ?: particle.alpha()).coerceIn(0f, 1f)
        val colorBlendFactor =
            (emitter.particleColorBlendFactorSequence?.sample(life) ?: particle.colorBlendFactor()).coerceIn(0f, 1f)
        val colorInt = emitter.particleColorSequence?.sample(life) ?: emitter.particleColor

        val localCorners = rotatedQuadCorners(halfSize * scale, rotation).map { it + particle.position }
        val corners = space.convertAllTo(localCorners, context.referenceNode)
        context.add(
            SKRenderCommand(
                texture = texture,
                blendMode = emitter.particleBlendMode,
                vertices = quadVertices(corners, uv),
                color = tintedVertexColor(colorInt, colorBlendFactor, alpha * particleAlpha, tintsAlpha = true),
                mask = context.mask,
                shader = emitter.shader,
            ),
            context.zPosition + particle.zPosition,
        )
    }
}

/**
 * One [SKRenderCommand] per non-empty cell in [node]'s grid -- an axis-aligned quad sized by that
 * cell's [SKTileDefinition.size] (not necessarily [SKTileMapNode.tileSize]) and centered on
 * [SKTileMapNode.centerOfTile], sampling whichever animation frame [SKTileMapNode.elapsedTime]
 * currently lands on. Every tile in a map shares [node]'s own effective z-position
 * ([RenderContext.zPosition]) -- a tile map renders as one flat layer, unlike per-particle
 * z-position.
 */
private fun addTileMapCommands(
    node: SKTileMapNode,
    context: RenderContext,
    alpha: Float,
) {
    for (row in 0 until node.numberOfRows) {
        for (column in 0 until node.numberOfColumns) {
            addTileCommand(node, column, row, context, alpha)
        }
    }
}

private fun addTileCommand(
    node: SKTileMapNode,
    column: Int,
    row: Int,
    context: RenderContext,
    alpha: Float,
) {
    val definition = node.tileDefinition(column, row) ?: return
    val center = node.centerOfTile(column, row)
    val halfSize = definition.size * 0.5f
    val localCorners =
        listOf(
            Vector2(center.x - halfSize.x, center.y - halfSize.y),
            Vector2(center.x + halfSize.x, center.y - halfSize.y),
            Vector2(center.x + halfSize.x, center.y + halfSize.y),
            Vector2(center.x - halfSize.x, center.y + halfSize.y),
        )
    val corners = node.convertAllTo(localCorners, context.referenceNode)
    val texture = definition.textureAt(node.elapsedTime)
    val uv = texture?.textureRect ?: Rect(0f, 0f, 1f, 1f)
    context.add(
        SKRenderCommand(
            texture = texture,
            blendMode = node.blendMode,
            vertices = quadVertices(corners, uv),
            // Apple doesn't draw a tile map's color at any colorBlendFactor (verified on iOS/tvOS).
            color = SKVertexColor(1f, 1f, 1f, alpha),
            mask = context.mask,
        ),
        context.zPosition,
    )
}

/**
 * A quad's `[bottomLeft, bottomRight, topRight, topLeft]` corners, [halfSize] out from the origin
 * and rotated by [rotation] radians.
 */
private fun rotatedQuadCorners(
    halfSize: Vector2,
    rotation: Float,
): List<Vector2> {
    val cos = cos(rotation)
    val sin = sin(rotation)

    fun rotate(local: Vector2) = Vector2(local.x * cos - local.y * sin, local.x * sin + local.y * cos)
    return listOf(
        rotate(Vector2(-halfSize.x, -halfSize.y)),
        rotate(Vector2(halfSize.x, -halfSize.y)),
        rotate(Vector2(halfSize.x, halfSize.y)),
        rotate(Vector2(-halfSize.x, halfSize.y)),
    )
}

/**
 * The node whose space is the scene's, where a warp's bend is measured: [node]'s scene, or the root
 * of its tree outside one.
 */
private fun sceneSpace(node: SKNode): SKNode = node.scene ?: generateSequence(node) { it.parent }.last()

/**
 * Builds the 6-vertex (2 triangle) list for a quad from its `[bottomLeft, bottomRight, topRight,
 * topLeft]` corners and a UV rect.
 */
private fun quadVertices(
    corners: List<Vector2>,
    uv: Rect,
): List<SKRenderVertex> {
    val bottomLeft = corners[0]
    val bottomRight = corners[1]
    val topRight = corners[2]
    val topLeft = corners[3]
    return listOf(
        SKRenderVertex(bottomLeft, uv.left, uv.bottom),
        SKRenderVertex(bottomRight, uv.right, uv.bottom),
        SKRenderVertex(topRight, uv.right, uv.top),
        SKRenderVertex(bottomLeft, uv.left, uv.bottom),
        SKRenderVertex(topRight, uv.right, uv.top),
        SKRenderVertex(topLeft, uv.left, uv.top),
    )
}

/**
 * The vertex color for a sprite or label whose own [colorInt] (ARGB) is mixed in by
 * [colorBlendFactor] (clamped to `0..1`: `0` = the texture's colors show through unmodified,
 * `1` = multiplied by [colorInt]) and scaled by the node's accumulated [alpha]. With [tintsAlpha],
 * [colorInt]'s own alpha is mixed in the same way, as Apple does for sprites and labels (verified
 * on iOS/tvOS simulators). Computed on the CPU per node (these are per-node scalars, not
 * textures) so the fragment shader stays a simple `sample * vertexColor` — see
 * `docs/ARCHITECTURE.md`.
 */
internal fun tintedVertexColor(
    colorInt: Int,
    colorBlendFactor: Float,
    alpha: Float,
    tintsAlpha: Boolean = false,
): SKVertexColor {
    val blend = colorBlendFactor.coerceIn(0f, 1f)
    val r = 1f + (redOf(colorInt) - 1f) * blend
    val g = 1f + (greenOf(colorInt) - 1f) * blend
    val b = 1f + (blueOf(colorInt) - 1f) * blend
    val tint = if (tintsAlpha) 1f + (alphaOf(colorInt) - 1f) * blend else 1f
    return SKVertexColor(r, g, b, alpha * tint)
}

/**
 * The area [SKView.texture] renders for [node] without a crop, in [node]'s parent's space: an
 * [SKScene]'s whole [SKScene.size] around its [SKScene.anchorPoint], any other node's
 * [SKNode.calculateAccumulatedFrame]. `null` when that has no area.
 */
internal fun textureArea(node: SKNode): Rect? {
    val area =
        if (node is SKScene) {
            val left = -node.anchorPoint.x * node.size.x
            val bottom = -node.anchorPoint.y * node.size.y
            Rect(left, bottom, left + node.size.x, bottom + node.size.y)
        } else {
            node.calculateAccumulatedFrame()
        }
    return area.takeIf { it.hasArea }
}
