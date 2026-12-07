package jp.co.bitz.spritekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * [SKRegion] and the field properties that use it ([SKFieldNode.region], [SKFieldNode.isExclusive]),
 * against Apple's, recorded on iOS/tvOS simulators (tic-tac-toe's `SKRegionParityTests`).
 */
class SKRegionTest {
    private fun SKRegion.containing(vararg points: Pair<Float, Float>): List<Boolean> =
        points.map { (x, y) -> contains(Vector2(x, y)) }

    /** A rectangle outline from (0, 0) to (100, 100), as [SKRegion] of a path keeps it. */
    private val square = listOf(Vector2(0f, 0f), Vector2(100f, 0f), Vector2(100f, 100f), Vector2(0f, 100f))

    private fun polygon(vararg outlines: List<Vector2>) = SKRegion(SKRegionShape.Polygons(outlines.toList()))

    private fun circle(
        radius: Float,
        center: Vector2 = Vector2.Zero,
    ): List<Vector2> =
        (0 until 64).map { i ->
            val angle = i * 2 * Math.PI / 64
            center + Vector2((radius * kotlin.math.cos(angle)).toFloat(), (radius * kotlin.math.sin(angle)).toFloat())
        }

    @Test
    fun `an empty region contains nothing and an infinite one everything`() {
        assertEquals(listOf(false, false), SKRegion().containing(0f to 0f, 1000f to 1000f))
        assertEquals(listOf(true, true), SKRegion.infinite().containing(0f to 0f, 1e6f to -1e6f))
    }

    @Test
    fun `a circle contains its edge, and a radius of zero or less contains everything`() {
        assertEquals(
            listOf(true, true, true, false, true, false, false),
            SKRegion(
                radius = 50f,
            ).containing(0f to 0f, 50f to 0f, 0f to -50f, 51f to 0f, 35.3f to 35.3f, 35.4f to 35.4f, 0f to 50.01f),
        )
        assertEquals(listOf(true, true), SKRegion(radius = 0f).containing(0f to 0f, 100f to 0f))
        assertEquals(listOf(true, true), SKRegion(radius = -50f).containing(0f to 0f, 1e6f to 0f))
        assertEquals(listOf(false, false), SKRegion(radius = -50f).inverse().containing(0f to 0f, 100f to 0f))
    }

    @Test
    fun `a rectangle is centered on the origin and leaves out its edges`() {
        val rectangle = SKRegion(size = Vector2(100f, 60f))
        assertEquals(
            listOf(true, true, true, false, false, false, false, false),
            rectangle.containing(
                0f to 0f,
                49.99f to 29.99f,
                -49f to -29f,
                50f to 0f,
                -50f to 0f,
                0f to 30f,
                0f to -30f,
                50f to 30f,
            ),
        )
        assertEquals(listOf(false), SKRegion(size = Vector2.Zero).containing(0f to 0f))
        assertEquals(listOf(false, false), SKRegion(size = Vector2(-100f, 60f)).containing(0f to 0f, 10f to 10f))
    }

    @Test
    fun `a path fills by the even-odd rule with its edges included`() {
        assertEquals(
            listOf(true, true, true, true, true, false, false),
            polygon(
                square,
            ).containing(50f to 50f, 0f to 0f, 100f to 100f, 100f to 50f, 0f to 50f, 100.01f to 50f, -0.01f to 50f),
        )
        // Two circles, the same way round: the inner one is a hole all the same.
        assertEquals(
            listOf(false, true, false),
            polygon(circle(100f), circle(50f)).containing(0f to 0f, 75f to 0f, 120f to 0f),
        )
        val star =
            (0 until 5).map { i ->
                val angle = i * 4 * Math.PI / 5 + Math.PI / 2
                Vector2((100 * kotlin.math.cos(angle)).toFloat(), (100 * kotlin.math.sin(angle)).toFloat())
            }
        assertEquals(listOf(false, true, false), polygon(star).containing(0f to 0f, 0f to 90f, 0f to -50f))
        // An open outline is taken as closed.
        val open = listOf(Vector2(0f, 0f), Vector2(100f, 0f), Vector2(100f, 100f))
        assertEquals(listOf(true, false), polygon(open).containing(90f to 10f, 10f to 90f))
        assertEquals(listOf(false), polygon().containing(0f to 0f))
    }

    @Test
    fun `regions combine, and byDifference takes its argument away`() {
        val a = SKRegion(radius = 50f)
        val b = SKRegion(size = Vector2(200f, 20f))
        val points = arrayOf(0f to 0f, 0f to 30f, 80f to 0f, 120f to 0f, 0f to 60f, 50f to 0f)
        assertEquals(listOf(false, false, true, true, true, false), a.inverse().containing(*points))
        assertEquals(listOf(true, true, true, false, false, true), a.byUnion(b).containing(*points))
        assertEquals(listOf(false, true, false, false, false, false), a.byDifference(b).containing(*points))
        assertEquals(listOf(true, false, false, false, false, true), a.byIntersection(b).containing(*points))
        assertEquals(listOf(true, true, false, false, false, true), a.inverse().inverse().containing(*points))
        assertEquals(List(6) { false }, SKRegion.infinite().inverse().containing(*points))
        assertEquals(List(6) { false }, a.byDifference(SKRegion.infinite()).containing(*points))
        assertEquals(
            listOf(false, false, true, true, true, false),
            SKRegion.infinite().byDifference(a).containing(*points),
        )
        assertEquals(listOf(true, false, true, true, true, true), a.inverse().byUnion(b).containing(*points))
        assertEquals(listOf(false, false, true, false, false, false), a.inverse().byIntersection(b).containing(*points))
    }

    private fun linear(
        x: Float,
        y: Float,
        at: Vector2 = Vector2(200f, 200f),
        region: SKRegion? = null,
        exclusive: Boolean = false,
    ) = SKFieldNode.linearGravityField(Vector2(x, y)).also {
        it.position = at
        it.region = region
        it.isExclusive = exclusive
    }

    private val dt = 1f / 120f

    /**
     * The acceleration (points/s²) a body at [at] with [fieldBitMask] gets in one step from the
     * fields of [scene], which [fields] are added to first, in order.
     */
    private fun acceleration(
        vararg fields: SKFieldNode,
        at: Vector2 = Vector2(220f, 200f),
        fieldBitMask: Int = -1,
        scene: SKScene = SKScene(Vector2(400f, 400f)),
    ): Vector2 {
        fields.filter { it.parent == null }.forEach(scene::addChild)
        val body = SKPhysicsBody.circleOfRadius(10f).also { it.fieldBitMask = fieldBitMask }
        val node = SKNode().also { it.position = at }
        node.physicsBody = body
        scene.addChild(node)
        applyFieldForces(scene, listOf(SKPhysicsEntry(node, body)), dt)
        return body.velocity * (1f / dt)
    }

    private fun assertAcceleration(
        x: Float,
        y: Float,
        actual: Vector2,
    ) {
        assertEquals(x, actual.x, 0.01f, "$actual")
        assertEquals(y, actual.y, 0.01f, "$actual")
    }

    @Test
    fun `a field acts only where its region takes in the body's position`() {
        assertEquals(null, SKFieldNode.radialGravityField().region)
        for ((x, inside) in listOf(230f to true, 249f to true, 251f to false, 300f to false)) {
            assertAcceleration(
                if (inside) 150f else 0f,
                0f,
                acceleration(linear(1f, 0f, region = SKRegion(radius = 50f)), at = Vector2(x, 200f)),
            )
        }
        assertAcceleration(
            0f,
            0f,
            acceleration(linear(1f, 0f, region = SKRegion(radius = 50f).inverse()), at = Vector2(230f, 200f)),
        )
        assertAcceleration(
            150f,
            0f,
            acceleration(linear(1f, 0f, region = SKRegion(radius = 50f).inverse()), at = Vector2(300f, 200f)),
        )
        val offCenter = SKRegion(SKRegionShape.Polygons(listOf(square)))
        assertAcceleration(150f, 0f, acceleration(linear(1f, 0f, region = offCenter), at = Vector2(250f, 250f)))
        assertAcceleration(0f, 0f, acceleration(linear(1f, 0f, region = offCenter), at = Vector2(150f, 150f)))
    }

    @Test
    fun `a region is in the field node's coordinates`() {
        val turned = {
            linear(1f, 0f, region = SKRegion(size = Vector2(100f, 20f))).also { it.zRotation = (Math.PI / 2).toFloat() }
        }
        assertAcceleration(0f, 150f, acceleration(turned(), at = Vector2(200f, 240f)))
        assertAcceleration(0f, 0f, acceleration(turned(), at = Vector2(240f, 200f)))
        val scaled = { linear(1f, 0f, region = SKRegion(radius = 50f)).also { it.setScale(2f) } }
        assertEquals(0f, acceleration(scaled(), at = Vector2(310f, 200f)).x)
        assertEquals(true, acceleration(scaled(), at = Vector2(280f, 200f)).x > 0f)
    }

    @Test
    fun `an exclusive field shuts out the others where it acts`() {
        val excluding = { linear(1f, 0f, region = SKRegion(radius = 100f), exclusive = true) }
        assertAcceleration(150f, 0f, acceleration(excluding(), linear(0f, 1f)))
        assertAcceleration(0f, 150f, acceleration(excluding(), linear(0f, 1f), at = Vector2(350f, 200f)))
        assertAcceleration(150f, 0f, acceleration(linear(1f, 0f, exclusive = true), linear(0f, 1f)))
        val masked = linear(1f, 0f, exclusive = true).also { it.categoryBitMask = 2 }
        assertAcceleration(0f, 150f, acceleration(masked, linear(0f, 1f), fieldBitMask = 1))
        val disabled = linear(1f, 0f, exclusive = true).also { it.isEnabled = false }
        assertAcceleration(0f, 150f, acceleration(disabled, linear(0f, 1f)))
        val still = linear(1f, 0f, exclusive = true).also { it.strength = 0f }
        assertAcceleration(0f, 0f, acceleration(still, linear(0f, 1f)))
        val far = linear(1f, 0f, at = Vector2(300f, 200f), region = SKRegion(radius = 30f), exclusive = true)
        assertAcceleration(0f, 150f, acceleration(far, linear(0f, 1f)))
        val drag = SKFieldNode.dragField().also { it.isExclusive = true }
        assertAcceleration(0f, 0f, acceleration(drag, linear(0f, 1f)))
    }

    @Test
    fun `of several exclusive fields, the one that joined the scene first acts`() {
        assertAcceleration(
            150f,
            0f,
            acceleration(linear(1f, 0f, exclusive = true), linear(0f, 1f, exclusive = true), linear(-3f, 0f)),
        )
        assertAcceleration(0f, 150f, acceleration(linear(0f, 1f, exclusive = true), linear(1f, 0f, exclusive = true)))

        val scene = SKScene(Vector2(400f, 400f))
        val holder = SKNode().also(scene::addChild)
        val y = linear(0f, 1f, exclusive = true).also(scene::addChild)
        val x = linear(1f, 0f, exclusive = true).also(holder::addChild)
        assertAcceleration(0f, 150f, acceleration(x, y, scene = scene))

        val inserted = SKScene(Vector2(400f, 400f))
        val d = linear(0f, 1f, exclusive = true).also(inserted::addChild)
        val c = linear(1f, 0f, exclusive = true).also { inserted.insertChild(it, 0) }
        assertAcceleration(0f, 150f, acceleration(c, d, scene = inserted))

        val readded = SKScene(Vector2(400f, 400f))
        val a = linear(1f, 0f, exclusive = true).also(readded::addChild)
        val b = linear(0f, 1f, exclusive = true).also(readded::addChild)
        a.removeFromParent()
        readded.addChild(a)
        assertAcceleration(0f, 150f, acceleration(a, b, scene = readded))

        // A subtree built first joins the scene when it's added.
        val built = SKScene(Vector2(400f, 400f))
        val subtree = SKNode()
        val inside = linear(1f, 0f, exclusive = true).also(subtree::addChild)
        val outside = linear(0f, 1f, exclusive = true).also(built::addChild)
        built.addChild(subtree)
        assertAcceleration(0f, 150f, acceleration(inside, outside, scene = built))
    }

    @Test
    fun `sampleFields honors regions and exclusive fields`() {
        val scene = SKScene(Vector2(400f, 400f))
        scene.addChild(linear(1f, 0f, region = SKRegion(radius = 50f)))
        val sample = { x: Float -> scene.physicsWorld.sampleFields(Vector2(x, 200f)) }
        assertAcceleration(1f, 0f, sample(210f))
        assertAcceleration(0f, 0f, sample(260f))
        scene.addChild(linear(0f, 1f, at = Vector2(220f, 200f), region = SKRegion(radius = 20f), exclusive = true))
        assertAcceleration(0f, 1f, sample(210f))
        assertAcceleration(0f, 1f, sample(230f))
        assertAcceleration(1f, 0f, sample(245f))
        assertAcceleration(0f, 0f, sample(300f))
    }

    @Test
    fun `particles feel a field only inside its region`() {
        for ((at, expected) in listOf(Vector2(0f, 0f) to -3000f, Vector2(80f, 0f) to 0f)) {
            val scene = SKScene(size = Vector2(100f, 100f))
            scene.addChild(
                linear(0f, -1f, at = Vector2.Zero, region = SKRegion(radius = 50f)).also { it.strength = 20f },
            )
            val emitter =
                SKEmitterNode().apply {
                    particleBirthRate = 1f
                    numParticlesToEmit = 1
                    particleLifetime = 100f
                    fieldBitMask = -1
                    position = at
                }
            scene.addChild(emitter)
            stepEmitters(scene, 1.seconds)
            stepEmitters(scene, 1.seconds)
            assertEquals(expected, emitter.particles.single().velocity.y)
        }
    }
}
