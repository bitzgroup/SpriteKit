package jp.co.bitz.spritekit

import android.graphics.Color

/**
 * A light that lights the scene's sprites and makes them cast shadows — mirrors Apple's
 * `SKLightNode`. It's never drawn itself. While [isEnabled], it lights every [SKSpriteNode] in its
 * scene whose [SKSpriteNode.lightingBitMask] shares a bit with its [categoryBitMask], and every
 * sprite whose [SKSpriteNode.shadowCastBitMask] shares one casts a shadow from it. A sprite no
 * light reaches draws as it would without lights.
 *
 * Lighting is worked out in the scene's coordinates, as on Apple (recorded on iOS/tvOS
 * simulators): each light sits a quarter of the scene's smaller side above it, and lights a pixel
 * of a sprite by
 *
 * - diffuse light, the sprite's color × [lightColor] (times its alpha) × `max(0, N·L)`, `N` being
 *   the sprite's surface normal (see [SKSpriteNode.normalTexture]) and `L` the unit vector to the
 *   light;
 * - ambient light, the sprite's color × [ambientColor], everywhere;
 * - a white highlight where the light is reflected straight up, whatever the light's and the
 *   sprite's colors.
 *
 * Diffuse light and the highlight fade with distance as [falloff] sets; the ambient light doesn't.
 * Where a light's shadow falls, everything lighting the pixel is mixed towards [shadowColor] by its
 * alpha. Lighting shows when a whole scene is drawn — by [SKView], or [SKView.texture] of the
 * scene — but not in [SKView.texture] of any other node, which draws its sprites unlit, as on
 * Apple.
 *
 * Deviation: at most eight enabled lights, the first in the scene's tree order, light a scene; a
 * sprite drawn with an [SKSpriteNode.shader] isn't lit. See `docs/API_COMPATIBILITY.md`.
 *
 * @since 0.6.0
 */
public class SKLightNode : SKNode() {
    /** Whether this light lights anything. Defaults to `true`. */
    public var isEnabled: Boolean = true

    /**
     * The color (ARGB) of the light this light casts, its alpha scaling it. Defaults to opaque
     * white.
     */
    public var lightColor: Int = Color.WHITE

    /**
     * The color (ARGB) of the ambient light this light adds to every sprite it lights, everywhere
     * and whatever its distance. Defaults to black, which adds none.
     */
    public var ambientColor: Int = Color.BLACK

    /**
     * The color (ARGB) a shadow from this light mixes what it falls on towards, by its alpha.
     * Defaults to black at half alpha, as on Apple.
     */
    public var shadowColor: Int = HALF_BLACK

    /**
     * How quickly this light fades with distance: from twice its height over the scene divided by
     * this value, the light falls off with the square of the distance. `0` doesn't fade it at all.
     * Defaults to `1`.
     */
    public var falloff: Float = 1f

    /**
     * Which [SKSpriteNode.lightingBitMask] and [SKSpriteNode.shadowCastBitMask] categories this
     * light belongs to. Defaults to `1`, as on Apple.
     */
    public var categoryBitMask: Int = 1

    override fun copy(): SKLightNode = copyInto(SKLightNode())

    override fun copyState(target: SKNode) {
        super.copyState(target)
        if (target !is SKLightNode) return
        target.isEnabled = isEnabled
        target.lightColor = lightColor
        target.ambientColor = ambientColor
        target.shadowColor = shadowColor
        target.falloff = falloff
        target.categoryBitMask = categoryBitMask
    }
}

/** [SKLightNode.shadowColor]'s default: black at an alpha of `128 / 255`. */
private const val HALF_BLACK = 0x80000000.toInt()
