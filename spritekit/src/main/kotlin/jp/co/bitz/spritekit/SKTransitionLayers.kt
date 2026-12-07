package jp.co.bitz.spritekit

import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Which part of its scene's image a transition layer draws: the whole of it, or one half, the door
 * effects' panels.
 */
internal enum class SKTransitionSplit {
    None,
    Left,
    Right,
    Bottom,
    Top,
}

/**
 * A projective map of the plane, as a 3×3 matrix: a point `(x, y)` goes to `(X / W, Y / W)`, where
 * `X = xx·x + xy·y + x0`, `Y = yx·x + yy·y + y0` and `W = wx·x + wy·y + w0`. Transitions place scene
 * images with it in the view's normalized coordinates (`-1..1` across, bottom to top), where it
 * covers a 3D turn seen in perspective as well as a move or scale. Not part of the public API.
 */
@Suppress("LongParameterList")
internal data class SKProjectiveTransform(
    val xx: Float = 1f,
    val xy: Float = 0f,
    val x0: Float = 0f,
    val yx: Float = 0f,
    val yy: Float = 1f,
    val y0: Float = 0f,
    val wx: Float = 0f,
    val wy: Float = 0f,
    val w0: Float = 1f,
) {
    fun apply(point: Vector2): Vector2 {
        val w = wx * point.x + wy * point.y + w0
        return Vector2((xx * point.x + xy * point.y + x0) / w, (yx * point.x + yy * point.y + y0) / w)
    }

    /**
     * This transform as a column-major 4×4 matrix for a vertex shader's `u_MVP`, taking a point
     * `(x, y, 0, 1)` straight to GL's clip space, its `W` the clip `w` so textures follow the
     * perspective.
     */
    fun toClipSpace(): FloatArray =
        floatArrayOf(
            xx, yx, 0f, wx,
            xy, yy, 0f, wy,
            0f, 0f, 0f, 0f,
            x0, y0, 0f, w0,
        )

    companion object {
        val Identity = SKProjectiveTransform()

        fun translation(offset: Vector2): SKProjectiveTransform = SKProjectiveTransform(x0 = offset.x, y0 = offset.y)

        fun scale(factor: Float): SKProjectiveTransform = SKProjectiveTransform(xx = factor, yy = factor)
    }
}

/**
 * One scene image drawn in a transition frame: the outgoing scene's, or the incoming one's when
 * [useToScene], as the view shows it, or the half of it [split] names, placed by [transform] in the
 * view's normalized coordinates, at [alpha] and with its colors scaled by [brightness].
 */
internal data class SKTransitionLayer(
    val useToScene: Boolean,
    val transform: SKProjectiveTransform = SKProjectiveTransform.Identity,
    val alpha: Float = 1f,
    val brightness: Float = 1f,
    val split: SKTransitionSplit = SKTransitionSplit.None,
)

/** A transition frame: the view cleared to [clearColor], then [layers] drawn back to front. */
internal data class SKTransitionFrame(
    val clearColor: Int,
    val layers: List<SKTransitionLayer>,
)

/** [direction] as a vector one view across in the view's normalized coordinates. */
internal fun directionVector(direction: SKTransitionDirection): Vector2 =
    when (direction) {
        SKTransitionDirection.Right -> Vector2(2f, 0f)
        SKTransitionDirection.Left -> Vector2(-2f, 0f)
        SKTransitionDirection.Up -> Vector2(0f, 2f)
        SKTransitionDirection.Down -> Vector2(0f, -2f)
    }

/**
 * Apple's transition timing, as recorded on iOS/tvOS simulators: `3t² − 2t³`. Every effect but
 * [SKTransitionKind.Doorway]'s doors runs on it.
 */
internal fun transitionEasing(t: Float): Float = t * t * (3f - 2f * t)

/**
 * The frame to draw for [transition] at [progress] (`0..1`, clamped) — pure math, with no OpenGL
 * calls, so it's unit-testable; `SKSceneRenderer.drawTransition` draws it. Every effect is as
 * recorded on iOS/tvOS simulators; see `docs/API_COMPATIBILITY.md`.
 */
internal fun transitionFrame(
    transition: SKTransition,
    progress: Float,
): SKTransitionFrame {
    val t = progress.coerceIn(0f, 1f)
    val eased = transitionEasing(t)
    val motion = directionVector(transition.direction)
    return when (transition.kind) {
        SKTransitionKind.Fade -> fadeFrame(eased, transition.color)
        SKTransitionKind.CrossFade -> crossFadeFrame(eased)
        SKTransitionKind.MoveIn -> moveInFrame(motion, eased)
        SKTransitionKind.Push -> pushFrame(motion, eased)
        SKTransitionKind.Reveal -> revealFrame(motion, eased)
        SKTransitionKind.Doorway -> doorwayFrame(t, eased)
        SKTransitionKind.DoorsOpenHorizontal -> doorsFrame(Vector2(1f, 0f), opening = true, eased)
        SKTransitionKind.DoorsOpenVertical -> doorsFrame(Vector2(0f, 1f), opening = true, eased)
        SKTransitionKind.DoorsCloseHorizontal -> doorsFrame(Vector2(1f, 0f), opening = false, eased)
        SKTransitionKind.DoorsCloseVertical -> doorsFrame(Vector2(0f, 1f), opening = false, eased)
        SKTransitionKind.FlipHorizontal -> flipFrame(eased, horizontal = true)
        SKTransitionKind.FlipVertical -> flipFrame(eased, horizontal = false)
    }
}

/** The outgoing scene fades out to [color], then the incoming scene fades in from it. */
private fun fadeFrame(
    eased: Float,
    color: Int,
): SKTransitionFrame =
    SKTransitionFrame(
        color,
        listOf(
            if (eased < 0.5f) {
                SKTransitionLayer(useToScene = false, alpha = 1f - 2f * eased)
            } else {
                SKTransitionLayer(useToScene = true, alpha = 2f * eased - 1f)
            },
        ),
    )

/** The outgoing scene fades out over black as the incoming scene fades in over it. */
private fun crossFadeFrame(eased: Float): SKTransitionFrame =
    SKTransitionFrame(
        Color.BLACK,
        listOf(
            SKTransitionLayer(useToScene = false, alpha = 1f - eased),
            SKTransitionLayer(useToScene = true, alpha = eased),
        ),
    )

/** The incoming scene comes in from the [motion] side over the still outgoing scene. */
private fun moveInFrame(
    motion: Vector2,
    eased: Float,
): SKTransitionFrame =
    SKTransitionFrame(
        Color.BLACK,
        listOf(
            SKTransitionLayer(useToScene = false),
            SKTransitionLayer(useToScene = true, transform = SKProjectiveTransform.translation(motion * (1f - eased))),
        ),
    )

/** Both scenes move towards [motion], the incoming one a view behind the outgoing one. */
private fun pushFrame(
    motion: Vector2,
    eased: Float,
): SKTransitionFrame =
    SKTransitionFrame(
        Color.BLACK,
        listOf(
            SKTransitionLayer(useToScene = false, transform = SKProjectiveTransform.translation(motion * eased)),
            SKTransitionLayer(useToScene = true, transform = SKProjectiveTransform.translation(motion * (eased - 1f))),
        ),
    )

/** The outgoing scene moves away towards [motion], uncovering the still incoming scene. */
private fun revealFrame(
    motion: Vector2,
    eased: Float,
): SKTransitionFrame =
    SKTransitionFrame(
        Color.BLACK,
        listOf(
            SKTransitionLayer(useToScene = true),
            SKTransitionLayer(useToScene = false, transform = SKProjectiveTransform.translation(motion * eased)),
        ),
    )

/**
 * A door effect's two panels, each its scene's own half moved without scaling by [travel] (half the
 * view, sideways or up and down) times how open they are. Opening splits the outgoing scene over
 * the incoming one; closing slides the incoming scene's halves in over the outgoing one.
 */
private fun doorsFrame(
    travel: Vector2,
    opening: Boolean,
    eased: Float,
): SKTransitionFrame {
    val open = if (opening) eased else 1f - eased
    val horizontal = travel.x != 0f
    val panels = !opening // closing doors are the incoming scene
    return SKTransitionFrame(
        Color.BLACK,
        listOf(
            SKTransitionLayer(useToScene = opening),
            SKTransitionLayer(
                useToScene = panels,
                transform = SKProjectiveTransform.translation(travel * -open),
                split = if (horizontal) SKTransitionSplit.Left else SKTransitionSplit.Bottom,
            ),
            SKTransitionLayer(
                useToScene = panels,
                transform = SKProjectiveTransform.translation(travel * open),
                split = if (horizontal) SKTransitionSplit.Right else SKTransitionSplit.Top,
            ),
        ),
    )
}

/** How small the incoming scene starts out in [SKTransitionKind.Doorway], as recorded on iOS/tvOS simulators. */
private const val DOORWAY_INCOMING_START_SCALE = 0.42f

/** How far [SKTransitionKind.Doorway]'s doors swing by its end, linearly: 0.75π. */
private const val DOORWAY_DOOR_ANGLE = 0.75f * PI.toFloat()

/** How far in front of the view, in its normalized coordinates, [SKTransitionKind.Doorway]'s doors are seen from. */
private const val DOORWAY_EYE_DISTANCE = 4f

/** A doorway door's brightness: `min(1, AMBIENT + DIFFUSE · cos angle)`. */
private const val DOORWAY_AMBIENT = 0.67f
private const val DOORWAY_DIFFUSE = 0.59f

/**
 * [SKTransitionKind.Doorway]: over black, the incoming scene comes forward from
 * [DOORWAY_INCOMING_START_SCALE] of its size (as a perspective approach would, `1 / (1 +
 * distance)`, the distance eased), while the outgoing scene's halves swing away about the view's
 * outer edges like a pair of doors, seen in perspective, darkening as they turn.
 */
private fun doorwayFrame(
    t: Float,
    eased: Float,
): SKTransitionFrame {
    val distance = (1f / DOORWAY_INCOMING_START_SCALE - 1f) * (1f - eased)
    val angle = DOORWAY_DOOR_ANGLE * t
    val c = cos(angle)
    val s = sin(angle) / DOORWAY_EYE_DISTANCE
    val brightness = min(1f, DOORWAY_AMBIENT + DOORWAY_DIFFUSE * c)
    // A door point `d` from its hinge goes to `±(1 − d·cos)`, `d·sin` away from the eye.
    val left = SKProjectiveTransform(xx = c, x0 = c - 1f, wx = s, w0 = 1f + s)
    val right = SKProjectiveTransform(xx = c, x0 = 1f - c, wx = -s, w0 = 1f + s)
    return SKTransitionFrame(
        Color.BLACK,
        listOf(
            SKTransitionLayer(useToScene = true, transform = SKProjectiveTransform.scale(1f / (1f + distance))),
            SKTransitionLayer(useToScene = false, left, brightness = brightness, split = SKTransitionSplit.Left),
            SKTransitionLayer(useToScene = false, right, brightness = brightness, split = SKTransitionSplit.Right),
        ),
    )
}

/** How far in front of the view, in its normalized coordinates, a flip is seen from. */
private const val FLIP_EYE_DISTANCE = 3f

/** How far a flipping scene moves back, times the sine of its angle. */
private const val FLIP_PUSH_BACK = 0.8f

/**
 * A flip: the outgoing scene turns over by π · eased about the view's middle line — the horizontal
 * one for [horizontal], else the vertical one — moving back as it turns, seen in perspective, with
 * the incoming scene on its back.
 */
private fun flipFrame(
    eased: Float,
    horizontal: Boolean,
): SKTransitionFrame {
    val turned = PI.toFloat() * eased
    val back = turned >= PI.toFloat() / 2f
    val angle = if (back) turned - PI.toFloat() else turned
    val c = cos(angle)
    val s = sin(angle) / FLIP_EYE_DISTANCE
    val w0 = 1f + FLIP_PUSH_BACK * abs(sin(angle)) / FLIP_EYE_DISTANCE
    // Turning about the horizontal line, `y` goes to `y·cos`, `y·sin` towards the eye; about the
    // vertical one, `x` goes to `x·cos`, `x·sin` away from it.
    val transform =
        if (horizontal) {
            SKProjectiveTransform(yy = c, wy = -s, w0 = w0)
        } else {
            SKProjectiveTransform(xx = c, wx = s, w0 = w0)
        }
    return SKTransitionFrame(Color.BLACK, listOf(SKTransitionLayer(useToScene = back, transform = transform)))
}
