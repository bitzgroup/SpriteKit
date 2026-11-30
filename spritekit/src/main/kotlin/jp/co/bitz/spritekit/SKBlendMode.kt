package jp.co.bitz.spritekit

/**
 * How a node's pixels combine with what's already drawn, mirroring Apple's `SKBlendMode`. Every
 * mode composites the node's premultiplied color with what's beneath it exactly as Apple's does
 * (recorded on iOS/tvOS simulators); see `docs/API_COMPATIBILITY.md`.
 */
public enum class SKBlendMode {
    /** Standard alpha compositing (source-over). The default, matching Apple's. */
    Alpha,

    /** Adds the source color to the destination. */
    Add,

    /** Subtracts the source color, scaled by its alpha, from the destination. */
    Subtract,

    /** Multiplies the source and destination colors. */
    Multiply,

    /** Multiplies the source and destination colors, then doubles the result. */
    MultiplyX2,

    /** Inverse-multiplies: lightens the destination based on the source color. */
    Screen,

    /** Overwrites the destination with the source. */
    Replace,

    /**
     * Multiplies the destination by the source color where the source is opaque, leaving it
     * unchanged where the source is transparent.
     */
    MultiplyAlpha,
}
