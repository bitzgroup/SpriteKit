package jp.co.bitz.spritekit

import kotlin.math.hypot

/**
 * Every [SKAudioNode] in [node]'s subtree, skipping [SKNode.isPaused] subtrees -- the same scope
 * every other per-frame collector in this library uses.
 */
private fun collectAudioNodes(
    node: SKNode,
    out: MutableList<SKAudioNode> = mutableListOf(),
): List<SKAudioNode> {
    if (node.isPaused) return out
    if (node is SKAudioNode) out += node
    for (child in node.children) collectAudioNodes(child, out)
    return out
}

/** Within this distance from the listener, in points, a sound plays at full volume (Apple's reference distance). */
internal const val AUDIO_REFERENCE_DISTANCE: Float = 60f

/** Beyond this distance, in points, a sound fades no further (Apple's maximum distance). */
internal const val AUDIO_MAXIMUM_DISTANCE: Float = 400f

/**
 * How much a positional sound [distance] points from the listener fades — Apple's inverse-distance
 * model, recorded on iOS/tvOS simulators: `60 / distance`, with the distance clamped to `60..400`.
 */
internal fun audioAttenuation(distance: Float): Float =
    AUDIO_REFERENCE_DISTANCE / distance.coerceIn(AUDIO_REFERENCE_DISTANCE, AUDIO_MAXIMUM_DISTANCE)

/** Where [node] is in its topmost ancestor's space: its own position if it has no parent. */
private fun positionInRootSpace(node: SKNode): Vector2 = node.parent?.pointToRootSpace(node.position) ?: node.position

/**
 * Fades every [SKAudioNode] in [scene] by its distance from [SKScene.listener] (see
 * [audioAttenuation]) and by its scene's main mixer volume, then gives each one whose
 * [SKAudioNode.autoplayLooped] is `true` its autoplay -- called once per frame by [SKView],
 * alongside `stepTileMaps`. A node gets one autoplay each time it joins the scene, as on Apple
 * (verified on iOS/tvOS simulators), not a continuous re-trigger if later paused/stopped; one
 * that joins while the scene's engine is paused misses it.
 */
internal fun stepAudioNodes(scene: SKScene) {
    val engine = scene.audioEngine
    engine.syncMembers()
    val listener = scene.listener?.let(::positionInRootSpace) ?: Vector2.Zero
    for (audioNode in collectAudioNodes(scene)) {
        audioNode.mixerVolume = engine.mainMixerNode.outputVolume
        audioNode.attenuation =
            if (audioNode.isPositional) {
                val position = positionInRootSpace(audioNode)
                audioAttenuation(hypot(position.x - listener.x, position.y - listener.y))
            } else {
                1f
            }
        if (audioNode.autoplayLooped && !audioNode.hasAutoStarted) {
            audioNode.hasAutoStarted = true
            if (engine.isRunning) audioNode.play()
        }
    }
}
