package jp.co.bitz.spritekit

import android.opengl.GLES20

/** The `glBlendEquation`/`glBlendFuncSeparate` arguments for one [SKBlendMode]. */
internal data class SKBlendFunctions(
    val equation: Int,
    val sourceRgb: Int,
    val destinationRgb: Int,
    val sourceAlpha: Int,
    val destinationAlpha: Int,
)

/**
 * How [mode] composites a premultiplied source color S over the premultiplied destination D, as
 * Apple's does (recorded on iOS/tvOS simulators):
 *
 * | Mode | Color | Alpha |
 * | --- | --- | --- |
 * | `Alpha` | S + D·(1 − Sa) | Sa + Da·(1 − Sa) |
 * | `Add` | S + D | Sa + Da |
 * | `Subtract` | D − S·Sa | Da |
 * | `Multiply` | S·D | Sa |
 * | `MultiplyX2` | 2·S·D | Sa |
 * | `Screen` | S + D·(1 − S) | Sa + Da·(1 − Sa) |
 * | `Replace` | S | Sa |
 * | `MultiplyAlpha` | S·D + D·(1 − Sa) | Sa + Da·(1 − Sa) |
 */
internal fun blendFunctions(mode: SKBlendMode): SKBlendFunctions =
    when (mode) {
        SKBlendMode.Alpha ->
            SKBlendFunctions(
                ADD,
                GLES20.GL_ONE,
                GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE,
                GLES20.GL_ONE_MINUS_SRC_ALPHA,
            )
        SKBlendMode.Add -> SKBlendFunctions(ADD, GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ONE)
        // Reverse subtraction: D·1 − S·Sa for the color, D·1 − S·0 for the alpha.
        SKBlendMode.Subtract ->
            SKBlendFunctions(
                GLES20.GL_FUNC_REVERSE_SUBTRACT,
                GLES20.GL_SRC_ALPHA,
                GLES20.GL_ONE,
                GLES20.GL_ZERO,
                GLES20.GL_ONE,
            )
        SKBlendMode.Multiply ->
            SKBlendFunctions(
                ADD,
                GLES20.GL_DST_COLOR,
                GLES20.GL_ZERO,
                GLES20.GL_ONE,
                GLES20.GL_ZERO,
            )
        SKBlendMode.MultiplyX2 ->
            SKBlendFunctions(ADD, GLES20.GL_DST_COLOR, GLES20.GL_SRC_COLOR, GLES20.GL_ONE, GLES20.GL_ZERO)
        SKBlendMode.Screen ->
            SKBlendFunctions(
                ADD,
                GLES20.GL_ONE,
                GLES20.GL_ONE_MINUS_SRC_COLOR,
                GLES20.GL_ONE,
                GLES20.GL_ONE_MINUS_SRC_ALPHA,
            )
        SKBlendMode.Replace -> SKBlendFunctions(ADD, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE, GLES20.GL_ZERO)
        SKBlendMode.MultiplyAlpha ->
            SKBlendFunctions(
                ADD,
                GLES20.GL_DST_COLOR,
                GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE,
                GLES20.GL_ONE_MINUS_SRC_ALPHA,
            )
    }

private const val ADD = GLES20.GL_FUNC_ADD
