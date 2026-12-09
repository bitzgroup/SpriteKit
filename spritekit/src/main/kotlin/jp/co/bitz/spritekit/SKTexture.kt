package jp.co.bitz.spritekit

import android.graphics.Bitmap
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * GPU-side state for a texture's underlying bitmap — one instance per distinct [Bitmap], shared
 * by an [SKTexture] and every sub-rect [SKTexture] carved from it (e.g. via [SKTextureAtlas]), so
 * they all reference the same uploaded GL texture. Not part of this library's public API — see
 * `docs/ARCHITECTURE.md`'s "GPU resource lifecycle and context loss" section.
 */
internal class SKTextureGpuState {
    var glTextureId: Int = 0
    var uploadedGeneration: Int = -1

    /** Bumped each time the bitmap's pixels change after creation ([SKMutableTexture]). */
    @Volatile var contentVersion: Int = 0
    var uploadedContentVersion: Int = -1

    /** The [contentVersion] the uploaded texture's mipmaps were generated from, or -1. */
    var mipmappedContentVersion: Int = -1

    /** The filters last set on the uploaded texture, or 0 for GL's defaults. */
    var minFilter: Int = 0
    var magFilter: Int = 0
}

/**
 * An image sampled by [SKSpriteNode] (and, in later phases, particles/tile maps) — mirrors
 * Apple's `SKTexture`.
 *
 * Wraps a [Bitmap] as this library's persistent CPU-side descriptor; the GPU-side texture handle
 * is uploaded lazily on first use and re-uploaded after `EGLContext` loss, tracked via
 * [SKResourceRegistry.generation] rather than the [SKReloadableResource] callback mechanism —
 * see `docs/ARCHITECTURE.md`.
 */
public open class SKTexture internal constructor(
    internal val bitmap: Bitmap,
    /** This texture's region within [bitmap], normalized `0..1` on each axis — the full bitmap by default. */
    public val textureRect: Rect = Rect(0f, 0f, 1f, 1f),
    internal val gpuState: SKTextureGpuState = SKTextureGpuState(),
    /**
     * The exact pixel size of a region cut out by [SKTextureAtlas], which [textureRect] only
     * approximates in floats.
     */
    private val regionPixelSize: Vector2? = null,
) {
    /** Wraps [bitmap] as a full (`0..1`) texture. */
    public constructor(bitmap: Bitmap) : this(bitmap, Rect(0f, 0f, 1f, 1f), SKTextureGpuState())

    /**
     * Loads the image [imageNamed] from the host app's `assets/` folder — Android's stand-in for
     * the main bundle Apple's `SKTexture(imageNamed:)` reads from — at its pixel size. The name
     * may leave out the extension (`"hero"` finds `hero.png`, `.jpg`, `.jpeg` or `.webp`) and may
     * include a subfolder (`"sprites/hero"`).
     *
     * As on Apple, a missing image doesn't fail: it logs a warning and gives a 128×128
     * placeholder. Deviation: Apple's `@2x`/`@3x` variants and asset catalogs have no
     * counterpart; the file is used at its own pixel size. Each call decodes the file again —
     * share the texture to share the bitmap.
     */
    public constructor(imageNamed: String) : this(loadNamedImage(imageNamed))

    /**
     * A sub-region of [texture], expressed as [rect] — normalized `0..1` coordinates within
     * [texture]'s own underlying bitmap — mirrors Apple's `SKTexture(rect:in:)`. Shares
     * [texture]'s GPU state, so both reference the same uploaded GL texture (this is how
     * [SKTextureAtlas] regions avoid uploading the packed atlas bitmap once per region).
     *
     * Deviation: [rect] is always interpreted relative to [texture]'s underlying bitmap, even if
     * [texture] is itself already a sub-rect — this library doesn't compose nested sub-rects, an
     * edge case [SKTextureAtlas] (this constructor's only real use case) never hits.
     */
    public constructor(rect: Rect, texture: SKTexture) : this(texture.bitmap, rect, texture.gpuState)

    /**
     * A texture of [size] pixels from [data] — Apple's `SKTexture(data:size:)`: four bytes per
     * pixel, red, green, blue and alpha, premultiplied, the first row the bottom one. As on Apple,
     * the bytes are used as they are, so a color brighter than its alpha allows adds that much.
     */
    public constructor(data: ByteArray, size: Vector2) : this(data, size, flipped = false)

    /** As `SKTexture(data, size)`, but with the first row the top one when [flipped]. */
    public constructor(data: ByteArray, size: Vector2, flipped: Boolean) :
        this(bitmapFromPixelData(ByteBuffer.wrap(data), size.x.toInt(), size.y.toInt(), flipped))

    /**
     * A texture of noise [size] pixels across (rounded to whole pixels) — Apple's
     * `SKTexture(noiseWithSmoothness:size:grayscale:)`. [noiseWithSmoothness] sets how large its
     * features are, in pixels whatever the texture's size: about two pixels across at `0`, growing
     * about fiftyfold per unit, so that past `1` a small texture is nearly flat; at less than about
     * `-0.2` every pixel is independent. It isn't clamped. A [grayscale] texture has the same value
     * in every channel, alpha included; otherwise red, green, blue and alpha vary independently,
     * the colors each capped at alpha. Values span `14..240`, and the same arguments always give
     * the same pixels.
     *
     * Deviation: as on Apple in those respects (recorded on iOS/tvOS simulators), but the noise is
     * this port's own, so the pixels differ from Apple's.
     *
     * @since 0.5.0
     */
    public constructor(noiseWithSmoothness: Float, size: Vector2, grayscale: Boolean) :
        this(
            noiseBitmap(
                noiseWithSmoothness,
                size,
                if (grayscale) SKNoiseKind.Grayscale else SKNoiseKind.Color,
            ),
        )

    /**
     * A texture of vector noise [size] pixels across — Apple's
     * `SKTexture(vectorNoiseWithSmoothness:size:)`. Like a color noise texture
     * (`SKTexture(noiseWithSmoothness, size, grayscale = false)`), with its own noise: four
     * independent channels, the colors each capped at alpha. Apple's has the same structure
     * (recorded on iOS/tvOS simulators); the noise is this port's own.
     *
     * @since 0.5.0
     */
    public constructor(vectorNoiseWithSmoothness: Float, size: Vector2) :
        this(noiseBitmap(vectorNoiseWithSmoothness, size, SKNoiseKind.Vector))

    /**
     * As `SKTexture(data, size)` — Apple's `SKTexture(data:size:rowLength:alignment:)`. As on
     * Apple (verified on iOS/tvOS simulators), [rowLength] and [alignment] change nothing: the
     * rows are read as if tightly packed.
     */
    @Suppress("UnusedParameter", "UnusedPrivateProperty") // Apple ignores both; see the KDoc.
    public constructor(data: ByteArray, size: Vector2, rowLength: Int, alignment: Int) : this(data, size)

    /**
     * This texture's size — Apple's `size()`: its bitmap's pixel dimensions, scaled by
     * [textureRect] for a sub-region texture (the same thing Apple reports for a texture made from
     * a `CGImage`, whose size is likewise its pixel dimensions).
     */
    public fun size(): Vector2 =
        regionPixelSize ?: Vector2(
            bitmap.width * (textureRect.right - textureRect.left),
            bitmap.height * (textureRect.bottom - textureRect.top),
        )

    /** [fieldPixels]' pixels and the [SKTextureGpuState.contentVersion] they were read at. */
    @Volatile private var cachedFieldPixels: Pair<Int, SKTexturePixels>? = null

    /**
     * This texture's own pixels (its [textureRect]'s, for a sub-region), as a velocity field
     * reads them -- read once, and again after an [SKMutableTexture] changes them.
     */
    internal fun fieldPixels(): SKTexturePixels {
        val version = gpuState.contentVersion
        cachedFieldPixels?.let { (readAt, pixels) -> if (readAt == version) return pixels }
        val pixels = synchronized(gpuState) { readPixels() }
        cachedFieldPixels = version to pixels
        return pixels
    }

    private fun readPixels(): SKTexturePixels {
        val all = ByteBuffer.allocate(bitmap.rowBytes * bitmap.height)
        bitmap.copyPixelsToBuffer(all)
        val size = size()
        val width = maxOf(1, size.x.roundToInt())
        val height = maxOf(1, size.y.roundToInt())
        val left = (textureRect.left * bitmap.width).roundToInt()
        val top = (textureRect.top * bitmap.height).roundToInt()
        val bytes = ByteArray(width * height * BYTES_PER_PIXEL)
        for (row in 0 until height) {
            all.position((top + row) * bitmap.rowBytes + left * BYTES_PER_PIXEL)
            all.get(bytes, row * width * BYTES_PER_PIXEL, width * BYTES_PER_PIXEL)
        }
        return SKTexturePixels(width, height, bytes)
    }

    /**
     * A normal map of this texture, for an [SKSpriteNode.normalTexture] — Apple's
     * `generatingNormalMap()`. Acts like `generatingNormalMap(0f, 12f)`, as Apple's does (recorded
     * on iOS/tvOS simulators).
     *
     * @since 0.6.0
     */
    public fun generatingNormalMap(): SKTexture = generatingNormalMap(0f, DEFAULT_NORMAL_MAP_CONTRAST)

    /**
     * A normal map of this texture, the same size, for an [SKSpriteNode.normalTexture] — Apple's
     * `generatingNormalMap(withSmoothness:contrast:)`. It treats the texture's brightness (its
     * Rec. 601 luma) as height: each texel faces down the slope there, times [contrast]. As on
     * Apple (recorded on iOS/tvOS simulators) when [withSmoothness] is `0`; above that, the slopes
     * are first smoothed over up to four texels either side, the most from `1` on, as Apple's are,
     * but by this port's own rule, so the texels differ from Apple's.
     *
     * @since 0.6.0
     */
    public fun generatingNormalMap(
        withSmoothness: Float,
        contrast: Float,
    ): SKTexture {
        val pixels = fieldPixels()
        val bytes = normalMapPixels(pixels.width, pixels.height, withSmoothness, contrast, pixels::lumaAt)
        return SKTexture(bitmapFromPixelData(ByteBuffer.wrap(bytes), pixels.width, pixels.height, flipped = true))
    }

    /** How this texture is sampled when scaled. Defaults to [SKTextureFilteringMode.Linear]. */
    public var filteringMode: SKTextureFilteringMode = SKTextureFilteringMode.Linear

    /**
     * Whether this texture is drawn from mipmaps when shrunk, averaging its texels rather than
     * reading the few nearest each pixel's center — Apple's `usesMipmaps`. Defaults to `false`.
     * They're used with [SKTextureFilteringMode.Linear] only. Deviation: under OpenGL ES 2.0
     * without `GL_OES_texture_npot`, a texture whose sides aren't powers of two has none. On
     * Apple's iOS/tvOS simulators this changes nothing visible (the sample app's
     * `SKTextureMipmapParityUITests`); this library follows Apple's documentation.
     */
    public var usesMipmaps: Boolean = false

    /**
     * Calls [completionHandler] once this texture is ready to draw — Apple's `preload`. As on
     * Apple, it's called on a background thread. Deviation: the image is already decoded, and it
     * reaches the GPU on the render thread the first time it's drawn, so there's nothing left to
     * do first.
     */
    public fun preload(completionHandler: () -> Unit) {
        skPreload(completionHandler)
    }

    public companion object {
        /** Calls [completionHandler] once all of [textures] are ready, on a background thread — see [preload]. */
        @Suppress("UnusedParameter") // Every texture is ready once created; see [preload].
        public fun preload(
            textures: List<SKTexture>,
            completionHandler: () -> Unit,
        ) {
            skPreload(completionHandler)
        }
    }
}

/** A noise texture's bitmap — see `SKTexture(noiseWithSmoothness, size, grayscale)`. */
private fun noiseBitmap(
    smoothness: Float,
    size: Vector2,
    kind: SKNoiseKind,
): Bitmap {
    val (width, height) = noiseTextureSize(size)
    val pixels = noiseTexturePixels(smoothness, width, height, kind)
    return bitmapFromPixelData(ByteBuffer.wrap(pixels), width, height, flipped = true)
}

/**
 * A bitmap of [width]x[height] pixels from [data]'s premultiplied RGBA bytes, which list the
 * bottom row first (the top row first when [flipped]), as Apple's raw pixel data does.
 */
internal fun bitmapFromPixelData(
    data: ByteBuffer,
    width: Int,
    height: Int,
    flipped: Boolean,
): Bitmap {
    require(width > 0 && height > 0) { "A texture needs a size of at least one pixel: $width x $height." }
    val rowBytes = width * BYTES_PER_PIXEL
    require(data.remaining() >= rowBytes * height) {
        "$width x $height pixels need ${rowBytes * height} bytes, not ${data.remaining()}."
    }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    writePixelData(data, bitmap, flipped)
    return bitmap
}

/** Copies [data] (laid out as for [bitmapFromPixelData]) into [bitmap], premultiplied bytes as they are. */
internal fun writePixelData(
    data: ByteBuffer,
    bitmap: Bitmap,
    flipped: Boolean,
) {
    bitmap.copyPixelsFromBuffer(topRowFirst(data, bitmap.width, bitmap.height, flipped))
}

/**
 * [data]'s first [width]x[height] pixels, from its position on, reordered top row first, the
 * order a bitmap lists them in. [data] lists the bottom row first, or the top one when [flipped].
 */
internal fun topRowFirst(
    data: ByteBuffer,
    width: Int,
    height: Int,
    flipped: Boolean,
): ByteBuffer {
    val rowBytes = width * BYTES_PER_PIXEL
    val start = data.position()
    val ordered = ByteBuffer.allocate(rowBytes * height)
    for (row in 0 until height) {
        val source = if (flipped) row else height - 1 - row
        for (i in 0 until rowBytes) ordered.put(data.get(start + source * rowBytes + i))
    }
    ordered.rewind()
    return ordered
}

internal const val BYTES_PER_PIXEL: Int = 4
