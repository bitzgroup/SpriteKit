package jp.co.bitz.spritekit

import android.opengl.GLES20
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Evaluates [blendFunctions] the way GL does and checks the result against Apple's pixels
 * (tic-tac-toe's SKSpriteBlendParityTests): a sprite of premultiplied color (128, 64, 32, 128)
 * over a background of (128, 64, 191, 255) or, half transparent, (64, 32, 96, 128).
 */
class SKBlendFunctionsTest {
    private val source = floatArrayOf(128f, 64f, 32f, 128f).map { it / 255f }
    private val opaque = floatArrayOf(127.5f, 63.75f, 191.25f, 255f).map { it / 255f }
    private val halfTransparent = floatArrayOf(63.75f, 31.875f, 95.625f, 127.5f).map { it / 255f }

    private fun factor(
        factor: Int,
        s: List<Float>,
        d: List<Float>,
        channel: Int,
    ): Float =
        when (factor) {
            GLES20.GL_ZERO -> 0f
            GLES20.GL_ONE -> 1f
            GLES20.GL_SRC_COLOR -> s[channel]
            GLES20.GL_ONE_MINUS_SRC_COLOR -> 1f - s[channel]
            GLES20.GL_DST_COLOR -> d[channel]
            GLES20.GL_SRC_ALPHA -> s[3]
            GLES20.GL_ONE_MINUS_SRC_ALPHA -> 1f - s[3]
            else -> error("unexpected factor $factor")
        }

    /** GL's blend of [s] over [d] under [mode], as 0–255 channels. */
    private fun blend(
        mode: SKBlendMode,
        s: List<Float>,
        d: List<Float>,
    ): List<Float> {
        val f = blendFunctions(mode)
        return (0..3).map { channel ->
            val (sourceFactor, destinationFactor) =
                if (channel == 3) f.sourceAlpha to f.destinationAlpha else f.sourceRgb to f.destinationRgb
            val weightedSource = s[channel] * factor(sourceFactor, s, d, channel)
            val weightedDestination = d[channel] * factor(destinationFactor, s, d, channel)
            val value =
                when (f.equation) {
                    GLES20.GL_FUNC_ADD -> weightedSource + weightedDestination
                    GLES20.GL_FUNC_REVERSE_SUBTRACT -> weightedDestination - weightedSource
                    else -> error("unexpected equation ${f.equation}")
                }
            value.coerceIn(0f, 1f) * 255f
        }
    }

    private fun assertBlend(
        mode: SKBlendMode,
        destination: List<Float>,
        vararg apple: Int,
    ) {
        val actual = blend(mode, source, destination)
        for (channel in 0..3) {
            assertEquals("$mode channel $channel: $actual", apple[channel].toFloat(), actual[channel], 1.5f)
        }
    }

    @Test
    fun `each blend mode matches Apple over an opaque background`() {
        assertBlend(SKBlendMode.Alpha, opaque, 191, 95, 127, 255)
        assertBlend(SKBlendMode.Add, opaque, 255, 127, 223, 255)
        assertBlend(SKBlendMode.Subtract, opaque, 63, 31, 175, 255)
        assertBlend(SKBlendMode.Multiply, opaque, 64, 16, 24, 128)
        assertBlend(SKBlendMode.MultiplyX2, opaque, 127, 32, 48, 128)
        assertBlend(SKBlendMode.Screen, opaque, 191, 111, 199, 255)
        assertBlend(SKBlendMode.Replace, opaque, 128, 64, 32, 128)
        assertBlend(SKBlendMode.MultiplyAlpha, opaque, 127, 47, 119, 255)
    }

    @Test
    fun `each blend mode matches Apple over a half-transparent background`() {
        assertBlend(SKBlendMode.Alpha, halfTransparent, 159, 79, 79, 191)
        assertBlend(SKBlendMode.Add, halfTransparent, 191, 95, 127, 255)
        assertBlend(SKBlendMode.Subtract, halfTransparent, 0, 0, 79, 127)
        assertBlend(SKBlendMode.Multiply, halfTransparent, 32, 8, 12, 128)
        assertBlend(SKBlendMode.MultiplyX2, halfTransparent, 63, 16, 24, 128)
        assertBlend(SKBlendMode.Screen, halfTransparent, 159, 87, 115, 191)
        assertBlend(SKBlendMode.Replace, halfTransparent, 128, 64, 32, 128)
        assertBlend(SKBlendMode.MultiplyAlpha, halfTransparent, 63, 23, 59, 191)
    }
}
