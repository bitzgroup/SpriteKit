package jp.co.bitz.spritekit

/**
 * The type of an [SKAttribute] — mirrors Apple's `SKAttributeType`, limited to the types this
 * library has value types for (no SIMD types; see `docs/API_COMPATIBILITY.md`).
 */
public enum class SKAttributeType(
    internal val componentCount: Int,
) {
    Float(1),
    VectorFloat2(2),
}

/**
 * A per-node input to an [SKShader], declared in [SKShader.attributes] — mirrors Apple's
 * `SKAttribute`. Each node drawn with the shader gives it its own value, with
 * `setValue(_, forAttribute = name)` ([SKSpriteNode.setValue], [SKShapeNode.setValue]), so nodes
 * sharing one shader (and batched into one draw) can still differ. The shader's source reads it
 * under [name] directly, as a `float` or `vec2`, without declaring it.
 */
public class SKAttribute(
    public val name: String,
    public val type: SKAttributeType,
)

/**
 * A node's value for one [SKAttribute] — mirrors Apple's `SKAttributeValue`. An attribute a node
 * has no value for reads as zero.
 */
public class SKAttributeValue private constructor(
    internal val components: FloatArray,
) {
    public constructor(float: Float) : this(floatArrayOf(float))

    public constructor(vectorFloat2: Vector2) : this(floatArrayOf(vectorFloat2.x, vectorFloat2.y))

    /** The value as a `float`: its first component. */
    public val floatValue: Float get() = components[0]

    /** The value as a `vector_float2`; a `float` value's second component is `0`. */
    public val vectorFloat2Value: Vector2 get() = Vector2(components[0], components.getOrElse(1) { 0f })
}
