package jp.co.bitz.spritekit

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class SKAudioNodeTest {
    /** A fake [SKAudioPlaybackHandle], so this whole suite runs without touching `android.media.MediaPlayer`. */
    private class FakeHandle(val path: String, val releaseOnCompletion: Boolean) : SKAudioPlaybackHandle {
        override var isPlaying: Boolean = false

        // Named recordedXxx, not volume/playbackRate/looping -- those names would generate a
        // synthetic setVolume/setPlaybackRate/setLooping accessor colliding with the interface
        // methods of the same JVM signature just below (a "platform declaration clash").
        var recordedVolume: Float = 1f
        var recordedPlaybackRate: Float = 1f
        var recordedLooping: Boolean = false
        var playCount: Int = 0
        var pauseCount: Int = 0
        var stopCount: Int = 0

        override fun play() {
            isPlaying = true
            playCount++
        }

        override fun pause() {
            isPlaying = false
            pauseCount++
        }

        override fun stop() {
            isPlaying = false
            stopCount++
        }

        override fun setVolume(volume: Float) {
            recordedVolume = volume
        }

        override fun setPlaybackRate(rate: Float) {
            recordedPlaybackRate = rate
        }

        override fun setLooping(looping: Boolean) {
            recordedLooping = looping
        }
    }

    private lateinit var handles: MutableList<FakeHandle>

    /** A scene whose audio engine runs, as a presented, unpaused scene's does. */
    private fun runningScene(size: Vector2): SKScene = SKScene(size = size).also { it.audioEngine.start() }

    @BeforeTest
    fun installFakeFactory() {
        handles = mutableListOf()
        audioPlaybackFactory =
            SKAudioPlaybackFactory { path, releaseOnCompletion ->
                FakeHandle(path, releaseOnCompletion).also { handles += it }
            }
    }

    @AfterTest
    fun restoreDefaultFactory() {
        // A harmless fake, not the error-throwing kind -- so leftover global state can't crash
        // some unrelated later test if this class's teardown order ever changes.
        audioPlaybackFactory =
            SKAudioPlaybackFactory {
                    path,
                    releaseOnCompletion,
                ->
                FakeHandle(path, releaseOnCompletion)
            }
    }

    @Test
    fun `play creates a handle on first use and starts it`() {
        val node = SKAudioNode("song.mp3")

        node.play()

        assertEquals(1, handles.size)
        assertEquals("song.mp3", handles.single().path)
        assertEquals(1, handles.single().playCount)
        assertTrue(node.isPlaying)
    }

    @Test
    fun `a persistent SKAudioNode's handle is created without releaseOnCompletion`() {
        val node = SKAudioNode("song.mp3")

        node.play()

        assertFalse(handles.single().releaseOnCompletion)
    }

    @Test
    fun `play reuses the same handle across multiple calls`() {
        val node = SKAudioNode("song.mp3")

        node.play()
        node.play()

        assertEquals(1, handles.size)
        assertEquals(2, handles.single().playCount)
    }

    @Test
    fun `pause and stop are no-ops before play is ever called`() {
        val node = SKAudioNode("song.mp3")

        node.pause()
        node.stop()

        assertTrue(handles.isEmpty())
    }

    @Test
    fun `pause and stop affect the existing handle once created`() {
        val node = SKAudioNode("song.mp3")
        node.play()

        node.pause()
        node.stop()

        assertEquals(1, handles.single().pauseCount)
        assertEquals(1, handles.single().stopCount)
        assertFalse(node.isPlaying)
    }

    @Test
    fun `volume and playbackRate default to 1 and are clamped when set`() {
        val node = SKAudioNode("song.mp3")

        assertEquals(1f, node.volume)
        assertEquals(1f, node.playbackRate)

        node.volume = 2f
        node.playbackRate = -1f

        assertEquals(1f, node.volume)
        assertEquals(0f, node.playbackRate)
    }

    @Test
    fun `setting volume and playbackRate before playing is applied once the handle is created`() {
        val node =
            SKAudioNode("song.mp3").apply {
                volume = 0.5f
                playbackRate = 2f
            }

        node.play()

        assertEquals(0.5f, handles.single().recordedVolume)
        assertEquals(2f, handles.single().recordedPlaybackRate)
    }

    @Test
    fun `setting volume after playing pushes it to the live handle immediately`() {
        val node = SKAudioNode("song.mp3")
        node.play()

        node.volume = 0.25f

        assertEquals(0.25f, handles.single().recordedVolume)
    }

    @Test
    fun `autoplayLooped is passed to the handle as looping`() {
        val node = SKAudioNode("song.mp3").apply { autoplayLooped = false }

        node.play()

        assertFalse(handles.single().recordedLooping)
    }

    @Test
    fun `isPlaying reflects the underlying handle`() {
        val node = SKAudioNode("song.mp3")
        assertFalse(node.isPlaying)

        node.play()
        assertTrue(node.isPlaying)

        node.pause()
        assertFalse(node.isPlaying)
    }

    @Test
    fun `stepAudioNodes auto-plays a node with autoplayLooped exactly once`() {
        val scene = runningScene(Vector2(100f, 100f))
        val node = SKAudioNode("song.mp3")
        scene.addChild(node)

        stepAudioNodes(scene)
        stepAudioNodes(scene)

        assertEquals(1, handles.single().playCount)
    }

    @Test
    fun `stepAudioNodes doesn't replay a node after it's been manually stopped`() {
        val scene = runningScene(Vector2(100f, 100f))
        val node = SKAudioNode("song.mp3")
        scene.addChild(node)
        stepAudioNodes(scene)
        node.stop()

        stepAudioNodes(scene)

        assertEquals(1, handles.single().playCount)
    }

    @Test
    fun `stepAudioNodes doesn't play a node with autoplayLooped set to false`() {
        val scene = runningScene(Vector2(100f, 100f))
        val node = SKAudioNode("song.mp3").apply { autoplayLooped = false }
        scene.addChild(node)

        stepAudioNodes(scene)

        assertTrue(handles.isEmpty())
    }

    @Test
    fun `stepAudioNodes skips a node under an isPaused ancestor`() {
        val scene = runningScene(Vector2(100f, 100f))
        val layer = SKNode().apply { isPaused = true }
        scene.addChild(layer)
        layer.addChild(SKAudioNode("song.mp3"))

        stepAudioNodes(scene)

        assertTrue(handles.isEmpty())
    }

    @Test
    fun `an SKAction play run on an SKAudioNode starts it`() {
        val node = SKAudioNode("song.mp3")
        val state = SKActionState(SKAction.play())

        stepAction(state, node, 1.seconds)

        assertEquals(1, handles.single().playCount)
    }

    @Test
    fun `SKAction play, pause, and stop are no-ops on a plain SKNode`() {
        val node = SKNode()

        stepAction(SKActionState(SKAction.play()), node, 1.seconds)
        stepAction(SKActionState(SKAction.pause()), node, 1.seconds)
        stepAction(SKActionState(SKAction.stop()), node, 1.seconds)

        assertTrue(handles.isEmpty())
    }

    @Test
    fun `SKAction changeVolume interpolates SKAudioNode volume over its duration`() {
        val node = SKAudioNode("song.mp3").apply { volume = 0f }
        val state = SKActionState(SKAction.changeVolume(to = 1f, duration = 2.seconds))

        stepAction(state, node, 1.seconds)

        assertEquals(0.5f, node.volume)
    }

    @Test
    fun `SKAction changePlaybackRate interpolates SKAudioNode playbackRate over its duration`() {
        val node = SKAudioNode("song.mp3").apply { playbackRate = 1f }
        val state = SKActionState(SKAction.changePlaybackRate(to = 2f, duration = 2.seconds))

        stepAction(state, node, 1.seconds)

        assertEquals(1.5f, node.playbackRate)
    }

    /** Records [SKAction.playSoundFileNamed]'s clips instead of playing them. */
    private class FakeSoundEffects : SKSoundEffectPlayer {
        val preloaded = mutableListOf<String>()
        val played = mutableListOf<String>()

        override fun preload(clip: String) {
            preloaded += clip
        }

        override fun play(clip: String) {
            played += clip
        }
    }

    private fun withSoundEffects(block: (FakeSoundEffects) -> Unit) {
        val effects = FakeSoundEffects()
        val previous = soundEffectPlayer
        val previousDuration = audioClipDuration
        soundEffectPlayer = effects
        audioClipDuration = { clip -> if (clip == "boom.mp3") 0.5.seconds else null }
        try {
            block(effects)
        } finally {
            soundEffectPlayer = previous
            audioClipDuration = previousDuration
        }
    }

    @Test
    fun `playSoundFileNamed lasts the clip when it waits, and nothing otherwise or without a clip`() =
        withSoundEffects { effects ->
            assertEquals(0.5.seconds, SKAction.playSoundFileNamed("boom.mp3", waitForCompletion = true).duration)
            assertEquals(Duration.ZERO, SKAction.playSoundFileNamed("boom.mp3", waitForCompletion = false).duration)
            assertEquals(Duration.ZERO, SKAction.playSoundFileNamed("missing.mp3", waitForCompletion = true).duration)
            assertEquals(listOf("boom.mp3", "boom.mp3", "missing.mp3"), effects.preloaded)
        }

    @Test
    fun `playSoundFileNamed plays its clip once and finishes after its duration`() =
        withSoundEffects { effects ->
            val node = SKNode()
            val state = SKActionState(SKAction.playSoundFileNamed("boom.mp3", waitForCompletion = true))

            assertEquals(null, stepAction(state, node, 0.3.seconds))
            assertEquals(0.1.seconds, stepAction(state, node, 0.3.seconds))
            assertEquals(listOf("boom.mp3"), effects.played)

            val instant = SKActionState(SKAction.playSoundFileNamed("boom.mp3", waitForCompletion = false))
            assertEquals(1.seconds, stepAction(instant, node, 1.seconds))
            assertEquals(listOf("boom.mp3", "boom.mp3"), effects.played)
        }

    // The scene's audio engine, as recorded on iOS/tvOS simulators (tic-tac-toe's
    // SKAudioEngineParityTests).

    @Test
    fun `a scene's engine starts stopped and scales its audio by the main mixer's volume`() {
        val scene = SKScene(size = Vector2(100f, 100f))
        assertFalse(scene.audioEngine.isRunning)
        assertEquals(1f, scene.audioEngine.mainMixerNode.outputVolume)
        scene.audioEngine.start()
        val audio = SKAudioNode("tone.caf").also { it.isPositional = false }
        scene.addChild(audio)
        stepAudioNodes(scene)

        scene.audioEngine.mainMixerNode.outputVolume = 0.25f
        stepAudioNodes(scene)
        assertEquals(0.25f, handles.single().recordedVolume)
        audio.volume = 0.5f
        assertEquals(0.125f, handles.single().recordedVolume)
        scene.audioEngine.mainMixerNode.outputVolume = 2f
        assertEquals(1f, scene.audioEngine.mainMixerNode.outputVolume)
    }

    @Test
    fun `pausing the engine silences its audio nodes and starting it resumes the ones that played`() {
        val scene = runningScene(Vector2(100f, 100f))
        val playing = SKAudioNode("a.caf")
        val stopped = SKAudioNode("b.caf").also { it.autoplayLooped = false }
        scene.addChild(playing)
        scene.addChild(stopped)
        stepAudioNodes(scene)
        stopped.play()
        stopped.stop()

        scene.audioEngine.pause()
        assertFalse(scene.audioEngine.isRunning)
        assertFalse(playing.isPlaying)
        scene.audioEngine.start()
        assertTrue(playing.isPlaying)
        assertFalse(stopped.isPlaying)
    }

    @Test
    fun `a node added while the engine is paused misses its autoplay`() {
        val scene = runningScene(Vector2(100f, 100f))
        scene.audioEngine.pause()
        val audio = SKAudioNode("tone.caf")
        scene.addChild(audio)
        stepAudioNodes(scene)
        scene.audioEngine.start()
        stepAudioNodes(scene)

        assertFalse(audio.isPlaying)
    }

    @Test
    fun `a node that leaves the scene stops, and plays again when it comes back`() {
        val scene = runningScene(Vector2(100f, 100f))
        val audio = SKAudioNode("tone.caf")
        scene.addChild(audio)
        stepAudioNodes(scene)
        assertTrue(audio.isPlaying)

        audio.removeFromParent()
        stepAudioNodes(scene)
        assertFalse(audio.isPlaying)
        assertEquals(1, handles.single().stopCount)

        scene.addChild(audio)
        stepAudioNodes(scene)
        assertTrue(audio.isPlaying)
    }

    @Test
    fun `a node moved straight to another scene plays there, and the old scene leaves it alone`() {
        val first = runningScene(Vector2(100f, 100f))
        val second = runningScene(Vector2(100f, 100f))
        val audio = SKAudioNode("tone.caf")
        first.addChild(audio)
        stepAudioNodes(first)

        audio.removeFromParent()
        second.addChild(audio)
        stepAudioNodes(second)
        assertTrue(audio.isPlaying)
        assertEquals(1, handles.single().stopCount)

        stepAudioNodes(first)
        first.audioEngine.pause()
        first.audioEngine.start()
        assertTrue(audio.isPlaying)
        assertEquals(1, handles.single().stopCount)
        second.audioEngine.pause()
        assertFalse(audio.isPlaying)
    }

    @Test
    fun `stereoPan and changeReverb move their values, clamped, and by actions add to them`() {
        val audio = SKAudioNode("tone.caf")
        assertEquals(0f, audio.stereoPan)
        assertEquals(0f, audio.reverbBlend)

        val pan = SKActionState(SKAction.stereoPanTo(-1f, 0.5.seconds))
        val reverb = SKActionState(SKAction.changeReverbTo(0.8f, 0.5.seconds))
        stepAction(pan, audio, 0.25.seconds)
        stepAction(reverb, audio, 0.25.seconds)
        assertEquals(-0.5f, audio.stereoPan, 1e-6f)
        assertEquals(0.4f, audio.reverbBlend, 1e-6f)
        stepAction(pan, audio, 0.25.seconds)
        stepAction(reverb, audio, 0.25.seconds)
        assertEquals(-1f, audio.stereoPan)
        assertEquals(0.8f, audio.reverbBlend, 1e-6f)

        stepAction(SKActionState(SKAction.stereoPanBy(0.5f, Duration.ZERO)), audio, Duration.ZERO)
        stepAction(SKActionState(SKAction.changeReverbBy(0.5f, Duration.ZERO)), audio, Duration.ZERO)
        assertEquals(-0.5f, audio.stereoPan, 1e-6f)
        assertEquals(1f, audio.reverbBlend)
        stepAction(SKActionState(SKAction.stereoPanBy(2f, Duration.ZERO)), audio, Duration.ZERO)
        stepAction(SKActionState(SKAction.changeReverbTo(-1f, Duration.ZERO)), audio, Duration.ZERO)
        assertEquals(1f, audio.stereoPan)
        assertEquals(0f, audio.reverbBlend)
        assertEquals(
            -0.5f,
            SKAction.stereoPanBy(0.5f, 1.seconds).reversed().let { (it.kind as SKActionKind.AudioValue).value },
        )
    }

    // Positional audio, as recorded on iOS/tvOS simulators (tic-tac-toe's
    // SKAudioPositionalParityTests): 60 / distance, the distance clamped to 60..400.

    private fun playingIn(
        scene: SKScene,
        at: Vector2,
        parent: SKNode = scene,
    ): SKAudioNode =
        SKAudioNode("tone.caf").also {
            it.position = at
            parent.addChild(it)
            stepAudioNodes(scene)
        }

    @Test
    fun `audioAttenuation is Apple's inverse-distance model`() {
        assertEquals(1f, audioAttenuation(0f))
        assertEquals(1f, audioAttenuation(60f))
        assertEquals(0.6f, audioAttenuation(100f), 1e-6f)
        assertEquals(0.2f, audioAttenuation(300f), 1e-6f)
        assertEquals(0.15f, audioAttenuation(400f), 1e-6f)
        assertEquals(0.15f, audioAttenuation(1000f), 1e-6f)
    }

    @Test
    fun `without a listener a sound fades with its distance from the scene's origin`() {
        val scene = runningScene(Vector2(400f, 400f))
        scene.anchorPoint = Vector2(0.5f, 0.5f)
        val audio = playingIn(scene, Vector2(300f, 0f))
        assertEquals(0.2f, handles.single().recordedVolume, 1e-6f)

        audio.position = Vector2(0f, 100f)
        stepAudioNodes(scene)
        assertEquals(0.6f, handles.single().recordedVolume, 1e-6f)
    }

    @Test
    fun `with a listener a sound fades with its distance from the listener in the scene`() {
        val scene = runningScene(Vector2(400f, 400f))
        val holder =
            SKNode().also {
                it.position = Vector2(100f, 0f)
                it.setScale(3f)
            }
        scene.addChild(holder)
        val listener = SKNode().also { it.position = Vector2(20f, 0f) } // (160, 0) in the scene
        holder.addChild(listener)
        scene.listener = listener
        listener.zRotation = 1f

        playingIn(scene, Vector2(460f, 0f))
        assertEquals(0.2f, handles.single().recordedVolume, 1e-6f)
    }

    @Test
    fun `a listener outside the scene is taken at its own position`() {
        val scene = runningScene(Vector2(400f, 400f))
        scene.listener = SKNode().also { it.position = Vector2(200f, 0f) }

        playingIn(scene, Vector2.Zero)
        assertEquals(0.3f, handles.single().recordedVolume, 1e-6f)
    }

    @Test
    fun `the node's position in the scene counts, and volume multiplies the fade`() {
        val scene = runningScene(Vector2(400f, 400f))
        val parent =
            SKNode().also {
                it.position = Vector2(50f, 0f)
                it.setScale(2f)
            }
        scene.addChild(parent)
        val audio = playingIn(scene, Vector2(50f, 0f), parent) // (150, 0) in the scene
        assertEquals(0.4f, handles.single().recordedVolume, 1e-6f)

        audio.volume = 0.5f
        assertEquals(0.2f, handles.single().recordedVolume, 1e-6f)
    }

    @Test
    fun `a node that isn't positional plays at its volume`() {
        val scene = runningScene(Vector2(400f, 400f))
        val audio =
            SKAudioNode("tone.caf").also {
                it.isPositional = false
                it.position = Vector2(300f, 0f)
            }
        scene.addChild(audio)
        stepAudioNodes(scene)
        assertEquals(1f, handles.single().recordedVolume)

        audio.isPositional = true
        stepAudioNodes(scene)
        assertEquals(0.2f, handles.single().recordedVolume, 1e-6f)
    }
}
