package jp.co.bitz.spritekit

import android.graphics.PathMeasure
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Per-run state for a currently-executing [SKAction] (or a nested sub-action within a
 * sequence/group/repeat). Not part of the public API.
 */
internal class SKActionState(val action: SKAction) {
    var elapsed: Duration = Duration.ZERO
    var finished: Boolean = false
    private var captured = false
    private var capturedValue: Any? = null
    var childIndex: Int = 0
    var childState: SKActionState? = null
    var childStates: List<SKActionState>? = null
    var repeatCount: Int = 0

    /** How much of its eased progress a physics action has already applied. */
    var appliedProgress: Float = 0f

    /** Returns the value captured on the first call for this state; ignores [current] on later calls. */
    @Suppress("UNCHECKED_CAST")
    fun <T> captureOnce(current: () -> T): T {
        if (!captured) {
            capturedValue = current()
            captured = true
        }
        return capturedValue as T
    }
}

/** A currently-running action on a specific [SKNode] — pairs its [SKActionState] with an optional key/completion. */
internal class SKRunningAction(
    val key: String?,
    val state: SKActionState,
    val completion: (() -> Unit)?,
)

/**
 * Advances [state] (wrapping an [SKAction]) applied to [node] by [availableTime]. Returns `null`
 * if the action is still running (all of [availableTime] was needed), or the leftover time not
 * needed to finish it (`>= Duration.ZERO`) once it completes — consumed by whatever runs next in
 * an enclosing [SKAction.sequence], so a fast frame doesn't lose time between actions.
 *
 * Pure Kotlin — no OpenGL/Android dependency — so this entire per-frame action interpreter is
 * unit-testable independent of a live GL context.
 */
internal fun stepAction(
    state: SKActionState,
    node: SKNode,
    availableTime: Duration,
): Duration? {
    if (state.finished) return availableTime
    val scaledTime = availableTime * state.action.speed.toDouble()
    val leftover =
        when (val kind = state.action.kind) {
            is SKActionKind.Sequence -> stepSequence(state, kind, node, scaledTime)
            is SKActionKind.Group -> stepGroup(state, kind, node, scaledTime)
            is SKActionKind.Repeat -> stepRepeat(state, kind, node, scaledTime)
            else -> stepLeaf(state, node, scaledTime)
        }
    if (leftover != null) state.finished = true
    return leftover
}

private fun stepSequence(
    state: SKActionState,
    kind: SKActionKind.Sequence,
    node: SKNode,
    availableTime: Duration,
): Duration? {
    var remaining = availableTime
    while (state.childIndex < kind.actions.size) {
        val childState =
            state.childState ?: SKActionState(kind.actions[state.childIndex]).also { state.childState = it }
        val leftover = stepAction(childState, node, remaining) ?: return null
        remaining = leftover
        state.childIndex++
        state.childState = null
    }
    return remaining
}

private fun stepGroup(
    state: SKActionState,
    kind: SKActionKind.Group,
    node: SKNode,
    availableTime: Duration,
): Duration? {
    val childStates = state.childStates ?: kind.actions.map { SKActionState(it) }.also { state.childStates = it }
    var allFinished = true
    var leftover = availableTime
    for (childState in childStates) {
        if (childState.finished) continue
        val childLeftover = stepAction(childState, node, availableTime)
        if (childLeftover == null) allFinished = false else leftover = minOf(leftover, childLeftover)
    }
    // The group ends when its last child does, handing on the time that child didn't need, as
    // Apple's does (verified on iOS/tvOS simulators).
    return if (allFinished) leftover else null
}

private fun stepRepeat(
    state: SKActionState,
    kind: SKActionKind.Repeat,
    node: SKNode,
    availableTime: Duration,
): Duration? {
    var remaining = availableTime
    var iterations = 0
    var stillRunning = false
    var active = true

    fun hasMoreIterations() = kind.count == null || state.repeatCount < kind.count
    while (active && hasMoreIterations() && iterations < MAX_REPEAT_ITERATIONS_PER_STEP) {
        iterations++
        val childState = state.childState ?: SKActionState(kind.action).also { state.childState = it }
        val leftover = stepAction(childState, node, remaining)
        if (leftover == null) {
            stillRunning = true
            active = false
        } else {
            remaining = leftover
            state.repeatCount++
            state.childState = null
            if (remaining <= Duration.ZERO) {
                // No time left this frame to start another iteration -- not finished unless that was the last one.
                stillRunning = hasMoreIterations()
                active = false
            }
        }
    }
    val finished = !stillRunning && kind.count != null && state.repeatCount >= kind.count
    return if (finished) remaining else null
}

// Early returns cover PlaySoundFileNamed's and Falloff's special (non-duration-based) paths and the
// zero-duration instant-effect case, ahead of the normal progress-based path below.
@Suppress("ReturnCount")
private fun stepLeaf(
    state: SKActionState,
    node: SKNode,
    availableTime: Duration,
): Duration? {
    val action = state.action
    val kind = action.kind
    if (kind is SKActionKind.PlaySoundFileNamed) return stepPlaySound(state, kind, availableTime)
    if (kind is SKActionKind.Falloff) return null // never finishes, as on Apple
    val duration =
        if (kind is SKActionKind.WaitRange) {
            state.captureOnce {
                randomWait(action.duration, kind.range)
            }
        } else {
            action.duration
        }
    if (duration <= Duration.ZERO) {
        applyLeafEffect(state, action.kind, node, progress = 1f, elapsed = Duration.ZERO)
        return availableTime
    }
    val requestedElapsed = state.elapsed + availableTime
    val finished = requestedElapsed >= duration
    val clampedElapsed = if (finished) duration else requestedElapsed
    val progress = (clampedElapsed / duration).toFloat()
    val curve = action.timingFunction ?: { t: Float -> action.timingMode.ease(t) }
    applyLeafEffect(state, action.kind, node, curve(progress), clampedElapsed)
    state.elapsed = clampedElapsed
    return if (finished) requestedElapsed - duration else null
}

/**
 * [SKActionKind.PlaySoundFileNamed] has no fixed [SKAction.duration] to drive progress from (its
 * real clip length isn't known ahead of time), so it bypasses [stepLeaf]'s normal duration-based
 * path entirely: starts the clip once (cached via [SKActionState.captureOnce]), finishes
 * immediately if [SKActionKind.PlaySoundFileNamed.waitForCompletion] is `false`, or keeps
 * returning `null` (still running) each frame until the clip actually stops playing.
 */
private fun stepPlaySound(
    state: SKActionState,
    kind: SKActionKind.PlaySoundFileNamed,
    availableTime: Duration,
): Duration? {
    val handle =
        state.captureOnce { audioPlaybackFactory.create(kind.path, releaseOnCompletion = true).also { it.play() } }
    if (!kind.waitForCompletion) return availableTime
    return if (handle.isPlaying) null else availableTime
}

@Suppress("CyclomaticComplexMethod") // one branch per SKActionKind case; splitting further would obscure, not clarify
private fun applyLeafEffect(
    state: SKActionState,
    kind: SKActionKind,
    node: SKNode,
    progress: Float,
    elapsed: Duration,
) {
    if (applyTransformEffect(state, kind, node, progress)) return
    if (applyPhysicsEffect(state, kind, node, progress)) return
    when (kind) {
        is SKActionKind.Follow -> applyFollow(state, kind, node, progress)
        is SKActionKind.FadeAlphaTo -> {
            val from = state.captureOnce { node.alpha }
            node.alpha = from + (kind.alpha - from) * progress
        }
        is SKActionKind.FadeAlphaBy -> {
            val from = state.captureOnce { node.alpha }
            node.alpha = from + kind.delta * progress
        }
        is SKActionKind.Colorize -> applyColorize(state, kind, node, progress)
        is SKActionKind.Hide -> node.isHidden = true
        is SKActionKind.Unhide -> node.isHidden = false
        is SKActionKind.RunBlock -> kind.block()
        is SKActionKind.RunOnChild -> node.childNode(kind.childName)?.run(kind.action)
        is SKActionKind.RemoveFromParent -> node.removeFromParent()
        is SKActionKind.Wait, is SKActionKind.WaitRange -> Unit
        is SKActionKind.Custom -> kind.block(node, elapsed)
        is SKActionKind.Animate -> applyAnimate(state, kind, node, elapsed)
        is SKActionKind.Warp -> applyWarp(state, kind, node, progress)
        is SKActionKind.AnimateWarps -> applyAnimateWarps(state, kind, node, progress)
        is SKActionKind.Play -> (node as? SKAudioNode)?.play()
        is SKActionKind.Pause -> (node as? SKAudioNode)?.pause()
        is SKActionKind.Stop -> (node as? SKAudioNode)?.stop()
        is SKActionKind.ChangeVolumeTo -> applyChangeVolume(state, kind, node, progress)
        is SKActionKind.ChangePlaybackRateTo -> applyChangePlaybackRate(state, kind, node, progress)
        // Handled specially by stepPlaySound (no fixed duration to drive progress from);
        // never reaches here.
        is SKActionKind.PlaySoundFileNamed -> Unit
        // Composite kinds are handled by stepAction's own dispatch, and transform kinds by
        // applyTransformEffect; neither reaches this `when`.
        else -> Unit
    }
}

/**
 * Applies [kind] if it's one of the transform kinds (position, scale, rotation, size, texture,
 * speed), returning whether it was — split out of [applyLeafEffect] to keep each function short.
 */
@Suppress("CyclomaticComplexMethod") // one branch per transform SKActionKind
private fun applyTransformEffect(
    state: SKActionState,
    kind: SKActionKind,
    node: SKNode,
    progress: Float,
): Boolean {
    when (kind) {
        is SKActionKind.MoveTo -> {
            val from = state.captureOnce { node.position }
            node.position = from + (kind.position - from) * progress
        }
        is SKActionKind.MoveToAxis -> {
            val from = state.captureOnce { node.position }
            node.position =
                Vector2(
                    kind.x?.let { from.x + (it - from.x) * progress } ?: node.position.x,
                    kind.y?.let { from.y + (it - from.y) * progress } ?: node.position.y,
                )
        }
        is SKActionKind.MoveBy -> {
            val from = state.captureOnce { node.position }
            node.position = from + kind.delta * progress
        }
        is SKActionKind.ScaleTo -> {
            val from = state.captureOnce { Vector2(node.xScale, node.yScale) }
            node.xScale = from.x + (kind.xScale - from.x) * progress
            node.yScale = from.y + (kind.yScale - from.y) * progress
        }
        is SKActionKind.ScaleToAxis -> {
            val from = state.captureOnce { Vector2(node.xScale, node.yScale) }
            kind.xScale?.let { node.xScale = from.x + (it - from.x) * progress }
            kind.yScale?.let { node.yScale = from.y + (it - from.y) * progress }
        }
        is SKActionKind.ScaleToSize -> applyScaleToSize(state, kind, node, progress)
        is SKActionKind.ScaleBy -> {
            val from = state.captureOnce { Vector2(node.xScale, node.yScale) }
            node.xScale = from.x + (from.x * kind.dx - from.x) * progress
            node.yScale = from.y + (from.y * kind.dy - from.y) * progress
        }
        is SKActionKind.RotateTo -> {
            val from = state.captureOnce { node.zRotation }
            val delta = if (kind.shortestUnitArc) shortestAngleDelta(from, kind.angle) else kind.angle - from
            // Interpolated back from the target, so the rotation ends exactly on it, as Apple's does.
            node.zRotation = kind.angle - delta * (1f - progress)
        }
        is SKActionKind.Reach -> applyReach(state, kind, node, progress)
        is SKActionKind.RotateBy -> {
            val from = state.captureOnce { node.zRotation }
            node.zRotation = from + kind.delta * progress
        }
        is SKActionKind.ResizeTo -> applyResize(state, node, progress) { from -> kind.size - from }
        is SKActionKind.ResizeToAxis ->
            applyResize(state, node, progress) { from ->
                Vector2(kind.width?.let { it - from.x } ?: 0f, kind.height?.let { it - from.y } ?: 0f)
            }
        is SKActionKind.ResizeBy -> applyResize(state, node, progress) { kind.delta }
        is SKActionKind.SetTexture -> applySetTexture(kind, node)
        is SKActionKind.SpeedTo -> applySpeed(state, node, progress) { kind.speed }
        is SKActionKind.SpeedBy -> applySpeed(state, node, progress) { from -> from * kind.factor }
        else -> return false
    }
    return true
}

private fun applyChangeVolume(
    state: SKActionState,
    kind: SKActionKind.ChangeVolumeTo,
    node: SKNode,
    progress: Float,
) {
    val audio = node as? SKAudioNode ?: return
    val from = state.captureOnce { audio.volume }
    audio.volume = from + (kind.volume - from) * progress
}

private fun applyChangePlaybackRate(
    state: SKActionState,
    kind: SKActionKind.ChangePlaybackRateTo,
    node: SKNode,
    progress: Float,
) {
    val audio = node as? SKAudioNode ?: return
    val from = state.captureOnce { audio.playbackRate }
    audio.playbackRate = from + (kind.rate - from) * progress
}

private fun applySpeed(
    state: SKActionState,
    node: SKNode,
    progress: Float,
    target: (from: Float) -> Float,
) {
    val from = state.captureOnce { node.speed }
    node.speed = from + (target(from) - from) * progress
}

private fun applyScaleToSize(
    state: SKActionState,
    kind: SKActionKind.ScaleToSize,
    node: SKNode,
    progress: Float,
) {
    val sprite = node as? SKSpriteNode ?: return
    val from = state.captureOnce { Vector2(sprite.xScale, sprite.yScale) }
    val target = sprite.scaleForSize(kind.size)
    sprite.xScale = from.x + (target.x - from.x) * progress
    sprite.yScale = from.y + (target.y - from.y) * progress
}

private fun applySetTexture(
    kind: SKActionKind.SetTexture,
    node: SKNode,
) {
    val sprite = node as? SKSpriteNode ?: return
    if (kind.normal) sprite.normalTexture = kind.texture else sprite.texture = kind.texture
    if (kind.resize) sprite.size = kind.texture.size()
}

private fun applyResize(
    state: SKActionState,
    node: SKNode,
    progress: Float,
    delta: (from: Vector2) -> Vector2,
) {
    val sprite = node as? SKSpriteNode ?: return
    val from = state.captureOnce { sprite.size }
    val d = delta(from)
    sprite.size = Vector2(from.x + d.x * progress, from.y + d.y * progress)
}

/** Per-run state captured once for [SKActionKind.Follow]: the path measured, its length, and where the node started. */
private class FollowSetup(
    val measure: PathMeasure,
    val length: Float,
    val startPosition: Vector2,
)

/**
 * Touches real `Path`/`PathMeasure` APIs, so — like [flattenPath] — it isn't covered by unit
 * tests; see `docs/ROADMAP.md`'s testing notes.
 */
private fun applyFollow(
    state: SKActionState,
    kind: SKActionKind.Follow,
    node: SKNode,
    progress: Float,
) {
    val setup =
        state.captureOnce {
            val measure = PathMeasure(kind.path, false)
            FollowSetup(measure, measure.length, node.position)
        }
    if (setup.length <= 0f) return

    val t = if (kind.reversedDirection) 1f - progress else progress
    val position = FloatArray(2)
    val tangent = FloatArray(2)
    setup.measure.getPosTan(t * setup.length, position, tangent)

    val point = Vector2(position[0], position[1])
    node.position = if (kind.asOffset) setup.startPosition + point else point

    if (kind.orientToPath) {
        val dx = if (kind.reversedDirection) -tangent[0] else tangent[0]
        val dy = if (kind.reversedDirection) -tangent[1] else tangent[1]
        if (dx != 0f || dy != 0f) node.zRotation = atan2(dy, dx)
    }
}

private fun applyColorize(
    state: SKActionState,
    kind: SKActionKind.Colorize,
    node: SKNode,
    progress: Float,
) {
    val from =
        state.captureOnce {
            when (node) {
                is SKSpriteNode -> node.color to node.colorBlendFactor
                is SKLabelNode -> node.color to node.colorBlendFactor
                else -> null
            }
        } ?: return
    val (fromColor, fromBlend) = from
    val color = lerpColor(fromColor, kind.color ?: fromColor, progress)
    val targetBlend = kind.colorBlendFactor ?: fromBlend
    val blend = fromBlend + (targetBlend - fromBlend) * progress
    when (node) {
        is SKSpriteNode -> {
            node.color = color
            node.colorBlendFactor = blend
        }
        is SKLabelNode -> {
            node.color = color
            node.colorBlendFactor = blend
        }
    }
}

private fun applyAnimate(
    state: SKActionState,
    kind: SKActionKind.Animate,
    node: SKNode,
    elapsed: Duration,
) {
    val sprite = node as? SKSpriteNode ?: return
    if (kind.textures.isEmpty()) return
    val originalTexture = state.captureOnce { if (kind.normal) sprite.normalTexture else sprite.texture }
    val texture =
        if (kind.restore && elapsed >= kind.timePerFrame * kind.textures.size) {
            originalTexture
        } else {
            kind.textures[animationFrameIndex(elapsed, kind.timePerFrame, kind.textures.size)]
        }
    if (kind.normal) sprite.normalTexture = texture else sprite.texture = texture
    if (kind.resize && texture != null) sprite.size = texture.size()
}

/**
 * Which index into a list of [textureCount] textures should be showing at [elapsed], holding
 * each for [timePerFrame]. A standalone pure function (rather than inlined into [applyAnimate])
 * so this math is unit-testable without needing a real [SKTexture]/`Bitmap`.
 */
internal fun animationFrameIndex(
    elapsed: Duration,
    timePerFrame: Duration,
    textureCount: Int,
): Int = (elapsed / timePerFrame).toInt().coerceIn(0, textureCount - 1)

/**
 * The signed angular distance (radians) from [from] to [to] by the shorter of the two possible
 * paths around the circle, for [SKActionKind.RotateTo]. A standalone function so this math is
 * directly unit-testable.
 */
internal fun shortestAngleDelta(
    from: Float,
    to: Float,
): Float {
    val twoPi = (2.0 * PI).toFloat()
    var delta = (to - from) % twoPi
    if (delta > PI) delta -= twoPi
    if (delta < -PI) delta += twoPi
    return delta
}

private const val MAX_REPEAT_ITERATIONS_PER_STEP = 10_000

/** A duration drawn evenly from `[duration - range/2, duration + range/2]`, never below zero. */
private fun randomWait(
    duration: Duration,
    range: Duration,
): Duration {
    val halfRangeNanos = range.inWholeNanoseconds / 2
    val jitterNanos = if (halfRangeNanos > 0) Random.nextLong(-halfRangeNanos, halfRangeNanos + 1) else 0L
    return (duration.inWholeNanoseconds + jitterNanos).coerceAtLeast(0L).nanoseconds
}

/** The joints a reach turns, and the rotations it turns them from and to. */
private class SKReachPlan(
    val joints: List<SKNode>,
    val from: FloatArray,
    val to: FloatArray,
)

/** Solves the pose once, when the action starts, then turns each joint linearly toward it. */
private fun applyReach(
    state: SKActionState,
    kind: SKActionKind.Reach,
    node: SKNode,
    progress: Float,
) {
    val plan =
        state.captureOnce {
            val joints = reachJoints(node, kind.rootNode)
            val from = FloatArray(joints.size) { joints[it].zRotation }
            if (joints.isEmpty()) {
                SKReachPlan(joints, from, from)
            } else {
                val target = kind.targetNode?.let(::reachTargetPosition) ?: kind.target ?: Vector2.Zero
                SKReachPlan(joints, from, solveReach(reachChain(joints, node), from, target))
            }
        }
    for (i in plan.joints.indices) {
        plan.joints[i].zRotation =
            if (progress >= 1f) plan.to[i] else plan.from[i] + (plan.to[i] - plan.from[i]) * progress
    }
}
