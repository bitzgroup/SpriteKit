package jp.co.bitz.spritekit

import android.graphics.Path
import kotlin.reflect.KMutableProperty1
import kotlin.time.Duration

/** What an [SKAction] actually does — its "body," evaluated by [stepAction]. Not part of the public API. */
internal sealed class SKActionKind {
    data class MoveTo(val position: Vector2) : SKActionKind()

    /** A `null` axis is left alone. */
    data class MoveToAxis(val x: Float?, val y: Float?) : SKActionKind()

    data class MoveBy(val delta: Vector2) : SKActionKind()

    data class ScaleTo(val xScale: Float, val yScale: Float) : SKActionKind()

    /** A `null` axis is left alone. */
    data class ScaleToAxis(val xScale: Float?, val yScale: Float?) : SKActionKind()

    data class ScaleToSize(val size: Vector2) : SKActionKind()

    /** Multiplicative factors. */
    data class ScaleBy(val dx: Float, val dy: Float) : SKActionKind()

    data class RotateTo(val angle: Float, val shortestUnitArc: Boolean) : SKActionKind()

    data class RotateBy(val delta: Float) : SKActionKind()

    /** Inverse kinematics toward [target] (in the root's topmost ancestor's space) or [targetNode]. */
    data class Reach(val target: Vector2?, val targetNode: SKNode?, val rootNode: SKNode) : SKActionKind()

    data class ResizeTo(val size: Vector2) : SKActionKind()

    /** A `null` dimension is left alone. */
    data class ResizeToAxis(val width: Float?, val height: Float?) : SKActionKind()

    data class ResizeBy(val delta: Vector2) : SKActionKind()

    /** With [normal], sets [SKSpriteNode.normalTexture] instead of [SKSpriteNode.texture]. */
    data class SetTexture(val texture: SKTexture, val resize: Boolean, val normal: Boolean = false) : SKActionKind()

    data class SpeedTo(val speed: Float) : SKActionKind()

    /** A multiplicative factor. */
    data class SpeedBy(val factor: Float) : SKActionKind()

    /**
     * [reversedDirection] tracks whether [SKActionKind.reversed] was applied — see that
     * function's `Follow` branch for why this is a flag rather than an actually-reversed [Path].
     */
    data class Follow(
        val path: Path,
        val asOffset: Boolean,
        val orientToPath: Boolean,
        val reversedDirection: Boolean = false,
    ) : SKActionKind()

    data class FadeAlphaTo(val alpha: Float) : SKActionKind()

    data class FadeAlphaBy(val delta: Float) : SKActionKind()

    data object Hide : SKActionKind()

    data object Unhide : SKActionKind()

    data class Colorize(val color: Int?, val colorBlendFactor: Float?) : SKActionKind()

    data object Wait : SKActionKind()

    /** A wait whose length is drawn afresh, within [range] around the action's duration, on every run. */
    data class WaitRange(val range: Duration) : SKActionKind()

    data class RunBlock(val block: () -> Unit) : SKActionKind()

    data class RunOnChild(val action: SKAction, val childName: String) : SKActionKind()

    data object RemoveFromParent : SKActionKind()

    data class Sequence(val actions: List<SKAction>) : SKActionKind()

    data class Group(val actions: List<SKAction>) : SKActionKind()

    data class Repeat(val action: SKAction, val count: Int?) : SKActionKind()

    data class Custom(val block: (SKNode, Duration) -> Unit) : SKActionKind()

    /** With [normal], steps [SKSpriteNode.normalTexture] instead of [SKSpriteNode.texture]. */
    data class Animate(
        val textures: List<SKTexture>,
        val timePerFrame: Duration,
        val resize: Boolean,
        val restore: Boolean,
        val normal: Boolean = false,
    ) : SKActionKind()

    /** Warps an [SKWarpable] node to [target]. */
    data class Warp(val target: SKWarpGeometryGrid) : SKActionKind()

    /** Warps an [SKWarpable] node through [warps], reaching each at its time in [times]. */
    data class AnimateWarps(
        val warps: List<SKWarpGeometryGrid>,
        val times: List<Duration>,
        val restore: Boolean,
    ) : SKActionKind()

    data object Play : SKActionKind()

    data object Pause : SKActionKind()

    data object Stop : SKActionKind()

    data class ChangeVolumeTo(val volume: Float) : SKActionKind()

    data class ChangePlaybackRateTo(val rate: Float) : SKActionKind()

    /** Moves an [SKAudioNode]'s [property]; a `relative` value is added to the one it starts from. */
    data class AudioValue(val property: SKAudioValue, val value: Float, val relative: Boolean) :
        SKActionKind(),
        SKSelfReversingKind {
        /** The by form reversed to its negation; the to form unchanged, like the other to actions. */
        override fun reversedKind(): SKActionKind = if (relative) copy(value = 0f - value) else this
    }

    /**
     * Pushes a body by [impulse] at [at] (scene coordinates; `null` for its center of mass), spread
     * over the action as its eased progress advances. A force is passed as its impulse over the
     * action's duration.
     */
    data class ApplyImpulse(val impulse: Vector2, val at: Vector2?) : SKActionKind()

    /** A force, applied as its impulse over the action's duration, as [ApplyImpulse] applies its own. */
    data class ApplyForce(val force: Vector2, val at: Vector2?) : SKActionKind()

    data class ApplyAngularImpulse(val impulse: Float) : SKActionKind()

    data class ApplyTorque(val torque: Float) : SKActionKind()

    /** A `relative` value is added to the mass the action starts from. */
    data class ChangeMass(val value: Float, val relative: Boolean) : SKActionKind()

    /** A `relative` value is added to the charge the action starts from. */
    data class ChangeCharge(val value: Float, val relative: Boolean) : SKActionKind()

    data class StrengthTo(val strength: Float) : SKActionKind()

    /** A multiplicative factor. */
    data class StrengthBy(val factor: Float) :
        SKActionKind(),
        SKSelfReversingKind {
        override fun reversedKind(): SKActionKind = StrengthBy(1f / factor)
    }

    /** Apple's `falloff(to:)`/`falloff(by:)`, which leave a field's falloff as it is and never finish. */
    data object Falloff : SKActionKind()

    data class PlaySoundFileNamed(val path: String, val waitForCompletion: Boolean) : SKActionKind()
}

/**
 * Returns a new [SKActionKind] that undoes this one's effect, where meaningful. Absolute ("to")
 * actions aren't reversible in general — the value they started from isn't known until run
 * time — and are returned unchanged, along with actions with no natural inverse (`wait`,
 * `run`, `removeFromParent`, `customAction`, `animate`); see `docs/API_COMPATIBILITY.md`.
 */
internal fun SKActionKind.reversed(): SKActionKind =
    when (this) {
        // The multiplicative kinds (`ScaleBy`, `SpeedBy`) reverse to the reciprocal, as Apple's do.
        // `0f - x` rather than unary `-`/`* -1f`, so a zero component negates to `+0f`, not
        // `-0f` (IEEE 754: negating zero flips its sign bit; subtracting from zero doesn't) --
        // `-0f != 0f` under Kotlin's (and SKActionKind's data class) `equals`.
        is SKActionKind.MoveBy -> SKActionKind.MoveBy(-delta)
        is SKActionKind.ScaleBy -> SKActionKind.ScaleBy(1f / dx, 1f / dy)
        is SKActionKind.SpeedBy -> SKActionKind.SpeedBy(1f / factor)
        is SKActionKind.RotateBy -> SKActionKind.RotateBy(0f - delta)
        is SKActionKind.ResizeBy -> SKActionKind.ResizeBy(-delta)
        is SKActionKind.Follow -> copy(reversedDirection = !reversedDirection)
        is SKActionKind.FadeAlphaBy -> SKActionKind.FadeAlphaBy(0f - delta)
        is SKActionKind.Sequence -> SKActionKind.Sequence(actions.reversed().map { it.reversed() })
        is SKActionKind.Group -> SKActionKind.Group(actions.map { it.reversed() })
        is SKActionKind.Repeat -> SKActionKind.Repeat(action.reversed(), count)
        is SKSelfReversingKind -> reversedKind()
        // Apple's reversed charge and strength-to actions change nothing; its reversed mass actions
        // trap. Here all of them wait out their duration.
        is SKActionKind.ChangeMass, is SKActionKind.ChangeCharge, is SKActionKind.StrengthTo -> SKActionKind.Wait
        else -> this
    }

/** An [SKActionKind] that knows its own [reversed] form. */
internal interface SKSelfReversingKind {
    fun reversedKind(): SKActionKind
}

/** The [SKAudioNode] values [SKActionKind.AudioValue] moves. */
internal enum class SKAudioValue(
    val property: KMutableProperty1<SKAudioNode, Float>,
) {
    StereoPan(SKAudioNode::stereoPan),
    ReverbBlend(SKAudioNode::reverbBlend),
}
