// Named for the subsystem (this library's Android-touching audio playback backend) rather than
// the single class below -- it also defines realAudioPlaybackFactory alongside it.
@file:Suppress("MatchingDeclarationName")

package jp.co.bitz.spritekit

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.SoundPool
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The real [SKAudioPlaybackHandle], backed by [MediaPlayer] — wired in as [audioPlaybackFactory]
 * by [SKView]. Touches real `MediaPlayer` calls throughout, so — like this library's other
 * platform-integration files — it isn't covered by unit tests; see `docs/ROADMAP.md`'s testing
 * notes.
 *
 * [clip] is resolved by [resolveAudioSource]: a plain file name plays the file of that name from
 * the host app's `assets/` folder (Apple's main-bundle lookup), anything else is handed to
 * `MediaPlayer` unchanged.
 *
 * Every operation is wrapped in [runCatching] and silently ignored on failure (a bad [clip],
 * calling a method after the player already released itself, ...) rather than throwing or
 * crashing the render thread — playback problems shouldn't take down the rest of the scene.
 */
internal class SKMediaPlayerHandle(
    context: Context,
    clip: String,
    releaseOnCompletion: Boolean,
) : SKAudioPlaybackHandle {
    private val player = MediaPlayer()

    init {
        runCatching {
            when (val source = resolveAudioSource(clip)) {
                is SKAudioSource.Asset -> setAssetDataSource(context, source.name)
                is SKAudioSource.Location -> player.setDataSource(source.location)
            }
            if (releaseOnCompletion) player.setOnCompletionListener { it.release() }
            player.prepare()
        }
    }

    // Uncompressed assets (aapt stores audio formats such as .mp3/.ogg/.wav/.m4a uncompressed by
    // default) are played straight out of the APK via a file descriptor. A compressed asset can't
    // be opened that way, so it's copied into the cache directory once and played from there.
    private fun setAssetDataSource(
        context: Context,
        name: String,
    ) {
        val direct =
            runCatching {
                context.assets.openFd(name).use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            }
        if (direct.isFailure) player.setDataSource(cachedAssetCopy(context, name).absolutePath)
    }

    override val isPlaying: Boolean get() = runCatching { player.isPlaying }.getOrDefault(false)

    override fun play() {
        runCatching { player.start() }
    }

    override fun pause() {
        runCatching { player.pause() }
    }

    override fun stop() {
        runCatching {
            player.pause()
            player.seekTo(0)
        }
    }

    override fun setVolume(volume: Float) {
        runCatching { player.setVolume(volume, volume) }
    }

    override fun setPlaybackRate(rate: Float) {
        // PlaybackParams.setSpeed requires API 23+; runCatching absorbs both that and any other
        // player-state issue uniformly, rather than checking Build.VERSION separately.
        runCatching { player.playbackParams = player.playbackParams.setSpeed(rate) }
    }

    override fun setLooping(looping: Boolean) {
        runCatching { player.isLooping = looping }
    }
}

private fun cachedAssetCopy(
    context: Context,
    name: String,
): File {
    val file = File(File(context.cacheDir, "spritekit-audio"), name)
    if (!file.exists()) {
        file.parentFile?.mkdirs()
        context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
    }
    return file
}

/** The [SKAudioPlaybackFactory] [SKView] installs as [audioPlaybackFactory] at construction. */
internal fun realAudioPlaybackFactory(context: Context): SKAudioPlaybackFactory =
    SKAudioPlaybackFactory { clip, releaseOnCompletion -> SKMediaPlayerHandle(context, clip, releaseOnCompletion) }

/** How many [SKAction.playSoundFileNamed] clips can sound at once before the oldest is cut off. */
private const val MAX_SOUND_EFFECT_STREAMS = 16

/**
 * Plays [SKAction.playSoundFileNamed] clips through one [SoundPool], which decodes each clip once
 * and then starts it with little delay, any number of times at once. A clip `SoundPool` can't load
 * (a URL, or one too long for it) plays through its own [MediaPlayer] instead. Like
 * [SKMediaPlayerHandle], untested by unit tests, and failures are ignored.
 */
internal class SKSoundPoolPlayer(
    private val context: Context,
) : SKSoundEffectPlayer {
    private val pool: SoundPool =
        SoundPool
            .Builder()
            .setMaxStreams(MAX_SOUND_EFFECT_STREAMS)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            ).build()

    /** Each clip's sound ID in [pool], once loading has started; `null` for a clip it can't take. */
    private val sounds = ConcurrentHashMap<String, Int>()
    private val unloadable: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val loaded: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /** Plays asked for before their clip finished loading, by sound ID. */
    private val waiting = ConcurrentHashMap<Int, Int>()

    init {
        pool.setOnLoadCompleteListener { _, soundId, status ->
            val clip = sounds.entries.firstOrNull { it.value == soundId }?.key
            if (status == 0) {
                loaded += soundId
                repeat(waiting.remove(soundId) ?: 0) { pool.play(soundId, 1f, 1f, 1, 0, 1f) }
            } else if (clip != null) {
                sounds.remove(clip)
                unloadable += clip
                repeat(waiting.remove(soundId) ?: 0) { playThroughMediaPlayer(clip) }
            }
        }
    }

    override fun preload(clip: String) {
        soundId(clip)
    }

    override fun play(clip: String) {
        val soundId = soundId(clip) ?: return playThroughMediaPlayer(clip)
        if (soundId in loaded) {
            pool.play(soundId, 1f, 1f, 1, 0, 1f)
        } else {
            waiting.merge(soundId, 1, Int::plus)
        }
    }

    private fun soundId(clip: String): Int? =
        when {
            clip in unloadable -> null
            else -> sounds[clip] ?: startLoading(clip)
        }

    private fun startLoading(clip: String): Int? {
        val soundId = runCatching { load(clip) }.getOrNull()?.takeIf { it != 0 }
        if (soundId == null) unloadable += clip
        return soundId?.let { sounds.putIfAbsent(clip, it) ?: it }
    }

    private fun load(clip: String): Int? =
        when (val source = resolveAudioSource(clip)) {
            is SKAudioSource.Asset ->
                runCatching { context.assets.openFd(source.name).use { pool.load(it, 1) } }
                    .getOrElse { pool.load(cachedAssetCopy(context, source.name).absolutePath, 1) }
            is SKAudioSource.Location -> if (source.location.startsWith("/")) pool.load(source.location, 1) else null
        }

    private fun playThroughMediaPlayer(clip: String) {
        SKMediaPlayerHandle(context, clip, releaseOnCompletion = true).play()
    }
}

/** The [SKSoundEffectPlayer] made on first use from [SKBundle]'s application `Context`. */
internal object SKBundleSoundEffectPlayer : SKSoundEffectPlayer {
    @Volatile
    private var player: SKSoundPoolPlayer? = null

    private fun player(): SKSoundPoolPlayer? =
        player ?: SKBundle.context?.let { context ->
            synchronized(this) { player ?: SKSoundPoolPlayer(context).also { player = it } }
        }

    override fun preload(clip: String) {
        player()?.preload(clip)
    }

    override fun play(clip: String) {
        player()?.play(clip)
    }
}

/** Each clip's length, as [clipDuration] last read it. */
private val clipDurations = ConcurrentHashMap<String, Duration>()

/** The length of [clip], read from its file's metadata, or `null` if it can't be read. */
internal fun clipDuration(
    context: Context,
    clip: String,
): Duration? {
    clipDurations[clip]?.let { return it }
    val retriever = MediaMetadataRetriever()
    val millis =
        runCatching {
            when (val source = resolveAudioSource(clip)) {
                is SKAudioSource.Asset ->
                    runCatching {
                        context.assets.openFd(
                            source.name,
                        ).use { retriever.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                    }.getOrElse { retriever.setDataSource(cachedAssetCopy(context, source.name).absolutePath) }
                is SKAudioSource.Location ->
                    if (source.location.startsWith("/")) {
                        retriever.setDataSource(source.location)
                    } else {
                        retriever.setDataSource(source.location, emptyMap())
                    }
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }.getOrNull()
    runCatching { retriever.release() }
    return millis?.milliseconds?.also { clipDurations[clip] = it }
}
