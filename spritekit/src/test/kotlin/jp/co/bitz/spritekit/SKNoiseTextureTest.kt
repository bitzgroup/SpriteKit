package jp.co.bitz.spritekit

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Noise textures against the structure of Apple's, recorded on iOS/tvOS simulators (tic-tac-toe's
 * `SKNoiseTextureParityTests`). The noise itself is this port's own.
 */
class SKNoiseTextureTest {
    private fun gray(
        smoothness: Float,
        size: Int,
    ): IntArray {
        val bytes = noiseTexturePixels(smoothness, size, size, SKNoiseKind.Grayscale)
        return IntArray(size * size) { bytes[it * 4].toInt() and 0xFF }
    }

    private fun deviation(values: IntArray): Double {
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    /** The correlation of each pixel with the one [lag] to its right. */
    private fun correlation(
        values: IntArray,
        size: Int,
        lag: Int,
    ): Double {
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        var covariance = 0.0
        var count = 0
        for (y in 0 until size) {
            for (x in 0 until size - lag) {
                covariance += (values[y * size + x] - mean) * (values[y * size + x + lag] - mean)
                count++
            }
        }
        return covariance / count / variance
    }

    @Test
    fun `the size is rounded to whole pixels`() {
        assertEquals(11 to 7, noiseTextureSize(Vector2(10.6f, 7.2f)))
        assertEquals(3 to 5, noiseTextureSize(Vector2(3f, 5f)))
    }

    @Test
    fun `the same arguments give the same pixels`() {
        for (kind in SKNoiseKind.entries) {
            assertContentEquals(noiseTexturePixels(0.5f, 64, 64, kind), noiseTexturePixels(0.5f, 64, 64, kind))
        }
    }

    @Test
    fun `grayscale noise is the same in every channel, others' colors are capped at alpha`() {
        val grayBytes = noiseTexturePixels(0.5f, 64, 64, SKNoiseKind.Grayscale)
        for (i in 0 until 64 * 64) {
            assertTrue((1..3).all { grayBytes[i * 4 + it] == grayBytes[i * 4] })
        }
        for (kind in listOf(SKNoiseKind.Color, SKNoiseKind.Vector)) {
            val bytes = noiseTexturePixels(0f, 64, 64, kind)
            val channel = { i: Int, c: Int -> bytes[i * 4 + c].toInt() and 0xFF }
            var capped = 0
            for (i in 0 until 64 * 64) {
                val largest = maxOf(channel(i, 0), channel(i, 1), channel(i, 2))
                assertTrue(channel(i, 3) >= largest)
                if (channel(i, 3) == largest) capped++
            }
            assertTrue(capped / 4096.0 in 0.6..0.95, "$kind: $capped")
            assertTrue((0 until 64 * 64).any { channel(it, 0) != channel(it, 1) }, "$kind isn't gray")
        }
    }

    @Test
    fun `values span 14 to 240`() {
        for (smoothness in listOf(-1f, 0f, 0.25f)) {
            val values = gray(smoothness, 128)
            assertEquals(14, values.min(), "smoothness $smoothness")
            assertEquals(240, values.max(), "smoothness $smoothness")
        }
        assertTrue(gray(0.5f, 128).all { it in 14..240 })
        assertTrue(gray(1.5f, 64).all { it in 14..240 })
    }

    @Test
    fun `smoothness sets how far apart pixels stay alike`() {
        assertTrue(abs(correlation(gray(-1f, 128), 128, 1)) < 0.1)
        val rough = gray(0f, 128)
        assertTrue(correlation(rough, 128, 1) in 0.3..0.7)
        assertTrue(correlation(rough, 128, 2) < 0.15)
        assertTrue(correlation(gray(0.25f, 128), 128, 1) in 0.85..0.97)
        assertTrue(correlation(gray(0.5f, 128), 128, 1) > 0.95)
        assertTrue(deviation(gray(1.5f, 64)) < 8, "nearly flat")
    }

    @Test
    fun `the features are sized in pixels, whatever the texture's size`() {
        val small = correlation(gray(0.25f, 64), 64, 4)
        val large = correlation(gray(0.25f, 256), 256, 4)
        assertTrue(abs(small - large) < 0.15, "$small vs $large")
    }

    @Test
    fun `vector noise grows smoother with its smoothness`() {
        fun redCorrelation(smoothness: Float): Double {
            val bytes = noiseTexturePixels(smoothness, 128, 128, SKNoiseKind.Vector)
            return correlation(IntArray(128 * 128) { bytes[it * 4].toInt() and 0xFF }, 128, 1)
        }
        assertTrue(redCorrelation(0f) < 0.7)
        assertTrue(redCorrelation(0.5f) > 0.95)
    }
}
