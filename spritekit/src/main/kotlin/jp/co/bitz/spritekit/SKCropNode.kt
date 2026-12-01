package jp.co.bitz.spritekit

/**
 * A node whose children show only where [maskNode] covers — mirrors Apple's `SKCropNode`. The mask
 * is placed by its own transform in this node's space, wherever (or whether) it's in the tree, and
 * covers per pixel: a sprite or other textured node wholly wherever its alpha reaches 0.05, a shape
 * by its alpha, its own alpha included but not its ancestors'. A mask that's also a child (a common
 * way to keep it with its siblings) is drawn as content too, as on Apple.
 *
 * Without a [maskNode] nothing is cropped; a mask that's hidden or draws nothing hides the
 * children. The children draw together at this node's place in the draw order, blending with what's
 * beneath them, and this node's own alpha doesn't apply to them, though `0` hides them. Nested crop
 * nodes crop to every mask. Hit-testing ignores the crop. All as recorded on iOS/tvOS; see
 * `docs/API_COMPATIBILITY.md`.
 */
public open class SKCropNode(
    public var maskNode: SKNode? = null,
) : SKNode() {
    /** A copy whose [maskNode] is copied too — see [SKNode.copy]. */
    override fun copy(): SKCropNode = copyInto(SKCropNode())

    override fun copyState(target: SKNode) {
        super.copyState(target)
        if (target !is SKCropNode) return
        target.maskNode = maskNode?.copy()
    }
}
