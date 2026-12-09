package jp.co.bitz.spritekit

/**
 * A scene's audio engine — the part of Apple's `SKScene.audioEngine` (an `AVAudioEngine`) that
 * apps reach for: its [mainMixerNode]'s volume, and pausing and starting it. Every [SKAudioNode]
 * in the scene plays through it.
 *
 * As on Apple (verified on iOS/tvOS simulators), each scene has its own engine, and the [SKView]
 * runs it only while the scene is presented and neither the view nor the scene is paused:
 * pausing either, or presenting another scene, stops it and silences the scene's audio nodes;
 * resuming starts it again, even after the app [pause]d it itself.
 * [SKAction.playSoundFileNamed] clips don't play through it.
 *
 * @since 0.6.0
 */
public class SKAudioEngine internal constructor(
    private val scene: SKScene,
) {
    /** The mix of everything the scene's audio nodes play — Apple's `mainMixerNode`. */
    public val mainMixerNode: SKAudioMixerNode = SKAudioMixerNode()

    /** Whether the engine is running, and so whether the scene's audio nodes can be heard. */
    public var isRunning: Boolean = false
        private set

    /** The audio nodes in [scene]'s tree as of the last [syncMembers]. */
    private var members: Set<SKAudioNode> = emptySet()

    /** Starts the engine, resuming every audio node that was playing when it stopped. */
    public fun start() {
        if (isRunning) return
        isRunning = true
        syncMembers()
        for (node in members) node.engineStarted(this)
    }

    /** Pauses the engine, silencing every audio node in the scene until it [start]s again. */
    public fun pause() {
        if (!isRunning) return
        isRunning = false
        syncMembers()
        for (node in members) node.engineStopped(this)
    }

    /**
     * Brings [members] up to date with [scene]'s tree: a node that left it stops, and one that
     * joined it while the engine runs starts playing if it [SKAudioNode.autoplayLooped], as on
     * Apple, where a node added while the engine is paused misses its autoplay.
     */
    internal fun syncMembers() {
        val current = audioNodesIn(scene)
        for (node in members - current) node.leftEngine(this)
        for (node in current - members) node.joinedEngine(this)
        members = current
    }
}

/**
 * The mix of a scene's audio — Apple's `AVAudioMixerNode`, as `SKScene.audioEngine.mainMixerNode`.
 *
 * @since 0.6.0
 */
public class SKAudioMixerNode internal constructor() {
    /**
     * The volume the whole mix plays at, `0` to `1` (the default). As on Apple (verified on
     * iOS/tvOS simulators), it scales every audio node's level in proportion.
     */
    public var outputVolume: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }
}

/** Every [SKAudioNode] in [node]'s subtree, paused subtrees included. */
private fun audioNodesIn(node: SKNode): Set<SKAudioNode> {
    val nodes = mutableSetOf<SKAudioNode>()

    fun visit(current: SKNode) {
        if (current is SKAudioNode) nodes += current
        current.children.forEach(::visit)
    }

    visit(node)
    return nodes
}
