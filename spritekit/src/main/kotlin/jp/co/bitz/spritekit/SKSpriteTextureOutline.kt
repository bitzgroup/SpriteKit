package jp.co.bitz.spritekit

import kotlin.math.abs

/**
 * The outline of [sprite]'s texture as drawn, in the sprite's own coordinate space (its size and
 * [SKSpriteNode.anchorPoint] applied, not its position, rotation or scale), counterclockwise, or
 * `null` when it has no texture or too little of one to trace. Not part of Apple's SpriteKit, which
 * keeps this private. It exists so that
 * [bitzgroup/GKSKBridge](https://github.com/bitzgroup/GKSKBridge) can mirror Apple's
 * `SKNode.obstacles(fromSpriteTextures:accuracy:)`, which traces the texture the way a texture
 * physics body does.
 *
 * The outline is a texture body's ([SKPhysicsBody.texture], with its default alpha threshold):
 * the shape found first scanning the texture's rows from the bottom, holes filled, running through
 * the centers of its edge texels -- the largest loop, where the shape narrows to a texel or a
 * corner. It's then straightened so that it strays no more than [accuracy] points from the traced
 * one: the lower the accuracy, the more vertices, down to one per turn of the traced outline at
 * `0`, and never fewer than three.
 *
 * Like any node access, call it on the scene's render thread.
 *
 * @since 0.5.0
 */
public fun spriteTextureOutline(
    sprite: SKSpriteNode,
    accuracy: Float,
): List<Vector2>? {
    val texture = sprite.texture ?: return null
    return placedOutline(
        alphaMask(texture.fieldPixels(), DEFAULT_TEXTURE_BODY_ALPHA_THRESHOLD),
        sprite.size,
        sprite.anchorPoint,
        accuracy,
    )
}

/**
 * [mask]'s largest traced loop (see [textureOutline]) stretched over [size] with [anchor] at the
 * origin, straightened to within [accuracy] points and counterclockwise, or `null` if there's none.
 */
internal fun placedOutline(
    mask: SKTexelMask,
    size: Vector2,
    anchor: Vector2,
    accuracy: Float,
): List<Vector2>? {
    val loop = textureOutline(mask, tolerance = 0f).maxByOrNull { abs(area(it)) } ?: return null
    val points = loop.map { Vector2((it.x / mask.width - anchor.x) * size.x, (it.y / mask.height - anchor.y) * size.y) }
    val outline = straightened(points, maxOf(accuracy, 0f)).let { if (it.size < 3) triangleOf(it, points) else it }
    return if (area(outline) < 0f) outline.reversed() else outline
}

/**
 * [ends] -- an outline straightened down to two points -- with the point of [points] farthest
 * from the line between them inserted where it lies, so the outline still encloses an area.
 */
private fun triangleOf(
    ends: List<Vector2>,
    points: List<Vector2>,
): List<Vector2> {
    val (a, b) = ends
    val index = points.indices.maxBy { abs((b - a) cross (points[it] - a)) }
    val beforeB = points.indexOf(b).let { it < 0 || index < it }
    return if (beforeB) listOf(a, points[index], b) else listOf(a, b, points[index])
}
