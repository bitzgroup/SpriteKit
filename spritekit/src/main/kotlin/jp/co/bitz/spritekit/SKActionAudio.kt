package jp.co.bitz.spritekit

import kotlin.time.Duration

// Apple's audio-node actions that only move a value nothing hears, kept out of SKAction's
// companion to hold it under this codebase's TooManyFunctions budget. Called the same way, as
// SKAction.stereoPanTo(...).

/**
 * Moves [SKAudioNode.stereoPan] to [to] (clamped to `-1..1`) over [duration] — Apple's
 * `stereoPan(to:duration:)`. As on Apple, it changes nothing that's heard. No-op on other nodes.
 *
 * @since 0.6.0
 */
public fun SKAction.Companion.stereoPanTo(
    to: Float,
    duration: Duration,
): SKAction = SKAction(duration, SKActionKind.AudioValue(SKAudioValue.StereoPan, to, relative = false))

/**
 * Moves [SKAudioNode.stereoPan] by [by] over [duration] — Apple's `stereoPan(by:duration:)`.
 *
 * @since 0.6.0
 */
public fun SKAction.Companion.stereoPanBy(
    by: Float,
    duration: Duration,
): SKAction = SKAction(duration, SKActionKind.AudioValue(SKAudioValue.StereoPan, by, relative = true))

/**
 * Moves [SKAudioNode.reverbBlend] to [to] (clamped to `0..1`) over [duration] — Apple's
 * `changeReverb(to:duration:)`. As on Apple, it changes nothing that's heard. No-op on other nodes.
 *
 * @since 0.6.0
 */
public fun SKAction.Companion.changeReverbTo(
    to: Float,
    duration: Duration,
): SKAction = SKAction(duration, SKActionKind.AudioValue(SKAudioValue.ReverbBlend, to, relative = false))

/**
 * Moves [SKAudioNode.reverbBlend] by [by] over [duration] — Apple's `changeReverb(by:duration:)`.
 *
 * @since 0.6.0
 */
public fun SKAction.Companion.changeReverbBy(
    by: Float,
    duration: Duration,
): SKAction = SKAction(duration, SKActionKind.AudioValue(SKAudioValue.ReverbBlend, by, relative = true))
