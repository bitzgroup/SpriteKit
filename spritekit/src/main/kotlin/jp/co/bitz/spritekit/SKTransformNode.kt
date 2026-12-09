package jp.co.bitz.spritekit

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A node that turns its children in 3D and draws them flattened onto the scene — Apple's
 * `SKTransformNode`. Its rotation is `Rz(z) · Ry(y) · Rx(x)` from [xRotation], [yRotation] and
 * [zRotation], or one set directly with [setQuaternion]/[setRotationMatrix].
 *
 * Matching Apple (recorded on iOS/tvOS simulators, the tic-tac-toe sample's
 * `SKTransformNodeParityTests`):
 *
 * - Children are projected orthographically, through the transpose of the rotation: a child's
 *   point `p` lands at `(Rᵀ · (p.x, p.y, 0)).xy`, then this node's scale, rotation and position
 *   apply. So [zRotation] alone turns children clockwise, a face turned away is drawn mirrored, and
 *   [zPosition] only orders drawing; it isn't depth.
 * - Nested transform nodes compose in 3D: points in the subtree keep their depth until the scene.
 *   The matrix they go through is Apple's, which differs from the transpose of the rotation in one
 *   entry (row 0, column 2: `2w(x − y)` from the rotation's quaternion instead of `2(xz − wy)`), so
 *   some nested rotations stretch their children as Apple's do.
 * - [zRotation] is the z angle of the 3D rotation. The rotate actions, constraints and physics turn
 *   a second, ordinary 2D rotation, applied after the projection, without changing [zRotation].
 * - [frame] stays unprojected (a zero-size rect at [position]); [calculateAccumulatedFrame] bounds
 *   the projected children. Converting a point out of the subtree projects it; converting one in
 *   applies the inverse of the 3D chain to `(x, y, 0)`, which undoes a z rotation exactly but isn't
 *   the inverse of converting out otherwise. [nodes] and [atPoint] look into the subtree only where
 *   this node's accumulated frame contains the point.
 * - A copy keeps only [zRotation].
 *
 * @since 0.6.0
 */
public open class SKTransformNode : SKNode() {
    /** The three angles, x, y, z, as last set. */
    private val angles = FloatArray(3)

    /** The rotation, rows first. */
    private var matrix = rotationRows(0f, 0f, 0f)

    private var depth = depthOf(matrix)

    /** The rotation about the x axis, in radians. */
    public var xRotation: Float
        get() = angles[0]
        set(value) {
            angles[0] = value
            rotateFromAngles()
        }

    /** The rotation about the y axis, in radians. */
    public var yRotation: Float
        get() = angles[1]
        set(value) {
            angles[1] = value
            rotateFromAngles()
        }

    /** The rotation about the z axis, in radians: the 3D rotation's, not the 2D one actions turn. */
    override var zRotation: Float
        get() = angles[2]
        set(value) {
            angles[2] = value
            rotateFromAngles()
        }

    override val depthMatrix: FloatArray get() = depth

    /** The rotation's Euler angles, read back from it with the y angle within a quarter turn. */
    public fun eulerAngles(): Vector3 {
        val m = matrix
        return Vector3(atan2(m[7], m[8]), asin((-m[6]).coerceIn(-1f, 1f)), atan2(m[3], m[0]))
    }

    /** Sets [xRotation], [yRotation] and [zRotation] together. */
    public fun setEulerAngles(angles: Vector3) {
        this.angles[0] = angles.x
        this.angles[1] = angles.y
        this.angles[2] = angles.z
        rotateFromAngles()
    }

    /** The rotation as a matrix. */
    public fun rotationMatrix(): Matrix3x3 = Matrix3x3.fromRows(matrix)

    /** Sets the rotation, leaving [xRotation], [yRotation] and [zRotation] as they are. */
    public fun setRotationMatrix(rotationMatrix: Matrix3x3) {
        rotate(rotationMatrix.rows())
    }

    /** The rotation as a quaternion. */
    public fun quaternion(): Quaternion = quaternionOf(matrix)

    /** Sets the rotation, leaving [xRotation], [yRotation] and [zRotation] as they are. */
    public fun setQuaternion(quaternion: Quaternion) {
        rotate(rotationRowsOf(quaternion))
    }

    override fun copy(): SKTransformNode = copyInto(SKTransformNode())

    private fun rotateFromAngles() {
        rotate(rotationRows(angles[0], angles[1], angles[2]))
    }

    private fun rotate(rows: FloatArray) {
        matrix = rows
        depth = depthOf(rows)
        transformStamp++
    }

    private companion object {
        /** `Rz(z) · Ry(y) · Rx(x)`, rows first. */
        fun rotationRows(
            x: Float,
            y: Float,
            z: Float,
        ): FloatArray {
            val (cx, sx) = cos(x) to sin(x)
            val (cy, sy) = cos(y) to sin(y)
            val (cz, sz) = cos(z) to sin(z)
            return floatArrayOf(
                cy * cz, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx,
                cy * sz, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx,
                -sy, cy * sx, cy * cx,
            )
        }

        /** The transpose of [rows], with Apple's entry in row 0, column 2. */
        fun depthOf(rows: FloatArray): FloatArray {
            val transpose = FloatArray(9) { rows[it % 3 * 3 + it / 3] }
            val q = quaternionOf(rows)
            transpose[2] = 2 * q.real * (q.imag.x - q.imag.y)
            return transpose
        }

        /** The quaternion of the rotation [m], rows first. */
        @Suppress("MagicNumber")
        fun quaternionOf(m: FloatArray): Quaternion {
            val trace = m[0] + m[4] + m[8]
            return when {
                trace > 0 -> {
                    val s = sqrt(trace + 1) * 2
                    Quaternion(s / 4, Vector3((m[7] - m[5]) / s, (m[2] - m[6]) / s, (m[3] - m[1]) / s))
                }
                m[0] > m[4] && m[0] > m[8] -> {
                    val s = sqrt(1 + m[0] - m[4] - m[8]) * 2
                    Quaternion((m[7] - m[5]) / s, Vector3(s / 4, (m[1] + m[3]) / s, (m[2] + m[6]) / s))
                }
                m[4] > m[8] -> {
                    val s = sqrt(1 + m[4] - m[0] - m[8]) * 2
                    Quaternion((m[2] - m[6]) / s, Vector3((m[1] + m[3]) / s, s / 4, (m[5] + m[7]) / s))
                }
                else -> {
                    val s = sqrt(1 + m[8] - m[0] - m[4]) * 2
                    Quaternion((m[3] - m[1]) / s, Vector3((m[2] + m[6]) / s, (m[5] + m[7]) / s, s / 4))
                }
            }
        }
    }
}
