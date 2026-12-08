package jp.co.bitz.spritekit

/**
 * A 3D vector — this library's stand-in for Apple's `vector_float3`, used by [SKTransformNode]'s
 * Euler angles and rotations.
 *
 * @since 0.6.0
 */
public data class Vector3(
    public val x: Float = 0f,
    public val y: Float = 0f,
    public val z: Float = 0f,
)

/**
 * A rotation quaternion — this library's stand-in for Apple's `simd_quatf`: [real] is its scalar
 * part, [imag] its vector part.
 *
 * @since 0.6.0
 */
public data class Quaternion(
    public val real: Float,
    public val imag: Vector3,
) {
    public companion object {
        /** The rotation by [angle] radians about [axis], a unit vector — `simd_quatf(angle:axis:)`. */
        public fun fromAngle(
            angle: Float,
            axis: Vector3,
        ): Quaternion {
            val s = kotlin.math.sin(angle / 2)
            return Quaternion(kotlin.math.cos(angle / 2), Vector3(axis.x * s, axis.y * s, axis.z * s))
        }
    }
}

/**
 * A 3×3 matrix stored as three columns, like Apple's `simd_float3x3`.
 *
 * @since 0.6.0
 */
public data class Matrix3x3(
    public val column0: Vector3,
    public val column1: Vector3,
    public val column2: Vector3,
) {
    /** The entry in [column] and [row], each from 0 to 2 — `matrix[column][row]` in Swift. */
    public operator fun get(
        column: Int,
        row: Int,
    ): Float {
        val c =
            when (column) {
                0 -> column0
                1 -> column1
                2 -> column2
                else -> throw IndexOutOfBoundsException("column $column")
            }
        return when (row) {
            0 -> c.x
            1 -> c.y
            2 -> c.z
            else -> throw IndexOutOfBoundsException("row $row")
        }
    }

    public companion object {
        /** The rotation matrix of [quaternion] — `simd_float3x3(_:)` on a quaternion. */
        public fun of(quaternion: Quaternion): Matrix3x3 = fromRows(rotationRowsOf(quaternion))

        /** The matrix whose rows, first to last, are the three entries of [rows] taken in threes. */
        internal fun fromRows(rows: FloatArray): Matrix3x3 =
            Matrix3x3(
                Vector3(rows[0], rows[3], rows[6]),
                Vector3(rows[1], rows[4], rows[7]),
                Vector3(rows[2], rows[5], rows[8]),
            )
    }

    /** This matrix's entries, rows first. */
    internal fun rows(): FloatArray = FloatArray(9) { get(it % 3, it / 3) }
}

/** The rotation matrix of [q], rows first. */
internal fun rotationRowsOf(q: Quaternion): FloatArray {
    val w = q.real
    val (x, y, z) = q.imag
    return floatArrayOf(
        1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y),
        2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x),
        2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y),
    )
}
