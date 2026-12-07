package jp.co.bitz.spritekit

import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class SKTransitionLayersTest {
    private fun assertEquals(
        expected: Float,
        actual: Float,
        absoluteTolerance: Float = 1e-4f,
    ) {
        assertTrue(abs(expected - actual) <= absoluteTolerance, "expected $expected, was $actual")
    }

    // Component-wise, tolerance-based: Vector2's data-class equality tells -0f from 0f.
    private fun assertEquals(
        expected: Vector2,
        actual: Vector2,
        absoluteTolerance: Float = 1e-4f,
    ) {
        assertEquals(expected.x, actual.x, absoluteTolerance)
        assertEquals(expected.y, actual.y, absoluteTolerance)
    }

    private fun ease(t: Float) = t * t * (3f - 2f * t)

    private fun SKTransitionLayer.place(
        x: Float,
        y: Float,
    ) = transform.apply(Vector2(x, y))

    @Test
    fun `transitions ease in and out`() {
        assertEquals(0f, transitionEasing(0f))
        assertEquals(0.5f, transitionEasing(0.5f))
        assertEquals(0.216f, transitionEasing(0.3f))
        assertEquals(1f, transitionEasing(1f))
    }

    @Test
    fun `a projective transform divides by its w, which it passes on as the clip w`() {
        val transform = SKProjectiveTransform(xx = 2f, x0 = 1f, yy = 3f, wx = 1f, w0 = 2f)
        assertEquals(Vector2(5f / 4f, 6f / 4f), transform.apply(Vector2(2f, 2f)))
        val m = transform.toClipSpace()
        // Column-major: clip = m · (x, y, 0, 1).
        val x = 2f
        val y = 2f
        val clip = FloatArray(4) { row -> m[row] * x + m[4 + row] * y + m[12 + row] }
        assertEquals(5f, clip[0])
        assertEquals(6f, clip[1])
        assertEquals(4f, clip[3])
    }

    @Test
    fun `directionVector points one view across in normalized coordinates`() {
        assertEquals(Vector2(2f, 0f), directionVector(SKTransitionDirection.Right))
        assertEquals(Vector2(-2f, 0f), directionVector(SKTransitionDirection.Left))
        assertEquals(Vector2(0f, 2f), directionVector(SKTransitionDirection.Up))
        assertEquals(Vector2(0f, -2f), directionVector(SKTransitionDirection.Down))
    }

    @Test
    fun `fade eases the outgoing scene out to its color and the incoming one in from it`() {
        val transition = SKTransition.fade(1.seconds, color = Color.WHITE)
        val early = transitionFrame(transition, 0.25f)
        assertEquals(Color.WHITE, early.clearColor)
        assertFalse(early.layers.single().useToScene)
        assertEquals(1f - 2f * ease(0.25f), early.layers.single().alpha)
        val late = transitionFrame(transition, 0.75f).layers.single()
        assertTrue(late.useToScene)
        assertEquals(2f * ease(0.75f) - 1f, late.alpha)
        assertTrue(transitionFrame(transition, 0.51f).layers.single().useToScene)
        assertEquals(Color.BLACK, transitionFrame(SKTransition.fade(1.seconds), 0.5f).clearColor)
    }

    @Test
    fun `crossFade fades the outgoing scene out over black as the incoming one fades in over it`() {
        val frame = transitionFrame(SKTransition.crossFade(1.seconds), 0.3f)
        assertEquals(Color.BLACK, frame.clearColor)
        val (outgoing, incoming) = frame.layers
        assertFalse(outgoing.useToScene)
        assertEquals(1f - 0.216f, outgoing.alpha)
        assertTrue(incoming.useToScene)
        assertEquals(0.216f, incoming.alpha)
    }

    @Test
    fun `moveIn brings the incoming scene in from the direction's side over the still outgoing one`() {
        val transition = SKTransition.moveIn(SKTransitionDirection.Right, 1.seconds)
        val (outgoing, incoming) = transitionFrame(transition, 0.3f).layers
        assertEquals(Vector2(-1f, -1f), outgoing.place(-1f, -1f))
        // From the right, moving left.
        assertEquals(Vector2(-1f + 2f * (1f - 0.216f), 0f), incoming.place(-1f, 0f))
        assertEquals(Vector2(-1f, 0f), transitionFrame(transition, 1f).layers[1].place(-1f, 0f))
    }

    @Test
    fun `push moves both scenes towards the direction, a view apart`() {
        val transition = SKTransition.push(SKTransitionDirection.Up, 1.seconds)
        val (outgoing, incoming) = transitionFrame(transition, 0.3f).layers
        assertEquals(Vector2(0f, 2f * 0.216f), outgoing.place(0f, 0f))
        assertEquals(Vector2(0f, 2f * 0.216f - 2f), incoming.place(0f, 0f))
    }

    @Test
    fun `reveal moves the outgoing scene away over the still incoming one`() {
        val (incoming, outgoing) =
            transitionFrame(
                SKTransition.reveal(SKTransitionDirection.Left, 1.seconds),
                0.3f,
            ).layers
        assertTrue(incoming.useToScene)
        assertEquals(Vector2(0f, 0f), incoming.place(0f, 0f))
        assertFalse(outgoing.useToScene)
        assertEquals(Vector2(-2f * 0.216f, 0f), outgoing.place(0f, 0f))
    }

    @Test
    fun `doorsOpenHorizontal slides the outgoing scene's halves out to the sides`() {
        val frame = transitionFrame(SKTransition.doorsOpenHorizontal(1.seconds), 0.3f)
        val (incoming, left, right) = frame.layers
        assertTrue(incoming.useToScene)
        assertEquals(SKTransitionSplit.Left, left.split)
        assertEquals(Vector2(-0.216f, 0f), left.place(0f, 0f))
        assertEquals(SKTransitionSplit.Right, right.split)
        assertEquals(Vector2(0.216f, 0f), right.place(0f, 0f))
    }

    @Test
    fun `doorsOpenVertical splits across the middle and opens up and down`() {
        val (_, bottom, top) = transitionFrame(SKTransition.doorsOpenVertical(1.seconds), 0.5f).layers
        assertEquals(SKTransitionSplit.Bottom, bottom.split)
        assertEquals(Vector2(0f, -0.5f), bottom.place(0f, 0f))
        assertEquals(SKTransitionSplit.Top, top.split)
        assertEquals(Vector2(0f, 0.5f), top.place(0f, 0f))
    }

    @Test
    fun `closing doors slide the incoming scene's halves in over the outgoing scene`() {
        val (outgoing, left, right) = transitionFrame(SKTransition.doorsCloseHorizontal(1.seconds), 0.3f).layers
        assertFalse(outgoing.useToScene)
        assertTrue(left.useToScene && right.useToScene)
        assertEquals(Vector2(-0.784f, 0f), left.place(0f, 0f))
        assertEquals(Vector2(0.784f, 0f), right.place(0f, 0f))
        val closed = transitionFrame(SKTransition.doorsCloseVertical(1.seconds), 1f).layers
        assertEquals(Vector2(0f, 0f), closed[1].place(0f, 0f))
    }

    @Test
    fun `doorway brings the incoming scene forward from 0_42 of its size over black`() {
        val transition = SKTransition.doorway(1.seconds)
        assertEquals(Color.BLACK, transitionFrame(transition, 0f).clearColor)
        assertEquals(Vector2(0.42f, 0.42f), transitionFrame(transition, 0f).layers[0].place(1f, 1f))
        val middle = 1f / (1f + (1f / 0.42f - 1f) * 0.5f)
        assertEquals(Vector2(middle, middle), transitionFrame(transition, 0.5f).layers[0].place(1f, 1f))
        assertEquals(Vector2(1f, 1f), transitionFrame(transition, 1f).layers[0].place(1f, 1f))
    }

    @Test
    fun `doorway swings the outgoing scene's halves away about the outer edges in perspective`() {
        val t = 0.5f
        val (_, left, right) = transitionFrame(SKTransition.doorway(1.seconds), t).layers
        val angle = 0.75f * PI.toFloat() * t
        // The hinges stay put; the inner edges, half the view from them, turn away and shrink.
        assertEquals(Vector2(-1f, 1f), left.place(-1f, 1f))
        val inner = 4f / (4f + sin(angle))
        assertEquals(Vector2((cos(angle) - 1f) * inner, inner), left.place(0f, 1f))
        assertEquals(Vector2(1f, -1f), right.place(1f, -1f))
        assertEquals(Vector2((1f - cos(angle)) * inner, -inner), right.place(0f, -1f))
        val brightness = min(1f, 0.67f + 0.59f * cos(angle))
        assertEquals(brightness, left.brightness)
        assertEquals(brightness, right.brightness)
        assertEquals(1f, transitionFrame(SKTransition.doorway(1.seconds), 0.2f).layers[1].brightness)
    }

    @Test
    fun `flipHorizontal turns the outgoing scene over about the middle line, the incoming one on its back`() {
        val transition = SKTransition.flipHorizontal(1.seconds)
        val t = 0.3f
        val angle = PI.toFloat() * ease(t)
        val layer = transitionFrame(transition, t).layers.single()
        assertFalse(layer.useToScene)
        // The bottom edge turns away, moved back by 0.8 sin, seen from 3 in front.
        val far = 3f / (3f + sin(angle) + 0.8f * sin(angle))
        assertEquals(Vector2(far, -cos(angle) * far), layer.place(1f, -1f))
        val near = 3f / (3f - sin(angle) + 0.8f * sin(angle))
        assertEquals(Vector2(near, cos(angle) * near), layer.place(1f, 1f))

        val back = transitionFrame(transition, 0.7f).layers.single()
        assertTrue(back.useToScene)
        // The incoming scene's top edge is the far one now.
        assertTrue(back.place(1f, 1f).x < back.place(1f, -1f).x)
        assertEquals(Vector2(1f, 1f), transitionFrame(transition, 1f).layers.single().place(1f, 1f))
    }

    @Test
    fun `flipVertical turns about the vertical middle line, the right edge going away first`() {
        val layer = transitionFrame(SKTransition.flipVertical(1.seconds), 0.3f).layers.single()
        val right = layer.place(1f, 1f)
        val left = layer.place(-1f, 1f)
        assertTrue(right.y < left.y)
        assertTrue(right.x < -left.x)
    }

    @Test
    fun `progress is clamped to 0 to 1`() {
        val transition = SKTransition.crossFade(1.seconds)
        assertEquals(1f, transitionFrame(transition, -1f).layers[0].alpha)
        assertEquals(1f, transitionFrame(transition, 2f).layers[1].alpha)
    }

    @Test
    fun `a layer's quad covers its part of the view, showing that part of its image`() {
        val command =
            transitionLayerCommand(SKTransitionLayer(useToScene = false, split = SKTransitionSplit.Right, alpha = 0.5f))
        assertEquals(6, command.vertices.size)
        val bottomRight = command.vertices[1]
        assertEquals(Vector2(1f, -1f), bottomRight.position)
        assertEquals(1f, bottomRight.u)
        assertEquals(1f, bottomRight.v)
        val topLeft = command.vertices[5]
        assertEquals(Vector2(0f, 1f), topLeft.position)
        assertEquals(0.5f, topLeft.u)
        assertEquals(0f, topLeft.v)
        assertEquals(SKVertexColor(1f, 1f, 1f, 0.5f), command.color)
    }
}
