package jp.co.bitz.spritekit

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration

/**
 * A node in the scene graph — mirrors Apple's `SKNode`. Every node has a transform (position,
 * rotation, scale) relative to its parent, an optional list of children, and participates in
 * [SKView]'s per-frame update/render loop once it's part of a presented [SKScene]'s tree.
 *
 * All node state is confined to [SKView]'s render thread — see `docs/ARCHITECTURE.md`. Touches
 * are delivered like Apple's: [touchesBegan] and friends receive a `Set` of [SKTouch]es plus the
 * [SKEvent] they arrived in.
 */
public open class SKNode {
    /** Position relative to the parent's coordinate system. */
    public var position: Vector2 = Vector2.Zero
        set(value) {
            if (field != value) transformStamp++
            field = value
        }

    /** Front-to-back ordering within the parent; higher values draw on top of lower ones. */
    public var zPosition: Float = 0f

    /**
     * Rotation around the node's origin, in radians. Positive is counter-clockwise. An
     * [SKTransformNode] overrides it with the z angle of its 3D rotation; see there.
     */
    public open var zRotation: Float
        get() = rotation
        set(value) {
            rotation = value
        }

    /**
     * The 2D rotation this node's transform applies, which [zRotation] reads and writes on every
     * node but an [SKTransformNode]. Actions, constraints, physics and inverse kinematics turn
     * nodes through this, as Apple's do: on an [SKTransformNode], they turn it without changing
     * [zRotation].
     */
    internal var rotation: Float = 0f
        set(value) {
            if (field != value) transformStamp++
            field = value
        }

    /** Horizontal scale relative to the parent. */
    public var xScale: Float = 1f
        set(value) {
            if (field != value) transformStamp++
            field = value
        }

    /** Vertical scale relative to the parent. */
    public var yScale: Float = 1f
        set(value) {
            if (field != value) transformStamp++
            field = value
        }

    /** Sets both [xScale] and [yScale] to [scale] — mirrors Apple's `setScale(_:)`. */
    public fun setScale(scale: Float) {
        xScale = scale
        yScale = scale
    }

    /**
     * Bumped whenever [position]/[zRotation]/[xScale]/[yScale] actually changes value, or this
     * node is re-parented ([addChild]/[removeFromParent]) — i.e., whenever this node's *local*
     * transform, or its place in the tree, changes. Not [zPosition]: that only affects draw
     * order, not spatial position. See [worldTransformVersion], which combines this with the same
     * counter on every ancestor.
     */
    internal var transformStamp: Int = 0

    /**
     * The 3×3 matrix, rows first, that an [SKTransformNode] maps its children's 3D points through
     * before its scale, rotation and position apply; `null` on every other node. See
     * `SKNodeDepth.kt`.
     */
    internal open val depthMatrix: FloatArray? get() = null

    /** [worldTransformVersion] memoization state for this node — meaningless on its own, see there. */
    internal var lastLocalTransformStamp: Int = -1
    internal var lastParentTransformVersion: Long = -1L
    internal var cachedWorldTransformVersion: Long = 0L

    /** Opacity, from `0` (fully transparent) to `1` (fully opaque). Inherited by children. */
    public var alpha: Float = 1f

    /** When `true`, this node and its descendants are skipped when rendering. */
    public var isHidden: Boolean = false

    /**
     * When `true`, this node is skipped during action evaluation and physics simulation, but
     * still renders. Unlike [SKScene.isPaused] (inherited from here, now that [SKScene] is a
     * node), this only affects the individual node and its descendants, not the whole scene.
     */
    public var isPaused: Boolean = false

    /** An optional name used to find this node via [SKNode.childNode]/[SKNode.enumerateChildNodes]/[get]. */
    public var name: String? = null

    /** Arbitrary user data, `null` until the caller sets it — this library's `NSMutableDictionary` stand-in. */
    public var userData: MutableMap<String, Any?>? = null

    /** This node's rigid-body simulation, or `null` (the default) to opt out of physics entirely. */
    public var physicsBody: SKPhysicsBody? = null
        set(value) {
            if (field === value) return
            field?.let { old ->
                old.node = null
                old.contactedBodies = emptyList()
            }
            value?.node?.physicsBody = null // a body belongs to one node at a time
            value?.node = this
            value?.attachedScale = Vector2(xScale, yScale)
            field = value
        }

    /**
     * Whether this node can receive touches at all — only a node with this `true` is ever a
     * candidate during hit-testing (see `SKTouchDispatch.kt`). Defaults to `false`, except
     * [SKScene], which defaults it to `true`, matching Apple.
     */
    public var isUserInteractionEnabled: Boolean = false

    /**
     * How this node takes part in focus — Apple's `focusBehavior`; see [SKNodeFocusBehavior].
     * Defaults to [SKNodeFocusBehavior.None]. Arrow presses forwarded with
     * [SKView.forwardKeyEvent] move focus between the scene's focusable nodes.
     *
     * @since 0.5.0
     */
    public var focusBehavior: SKNodeFocusBehavior = SKNodeFocusBehavior.None

    /**
     * Whether this node can take focus — Apple's `canBecomeFocused`: `true` exactly when
     * [focusBehavior] is [SKNodeFocusBehavior.Focusable]. It can still be kept from focus by being
     * hidden, transparent, obscured or not [isUserInteractionEnabled].
     *
     * @since 0.5.0
     */
    public open val canBecomeFocused: Boolean get() = focusBehavior == SKNodeFocusBehavior.Focusable

    /**
     * Whether this node has focus in its scene — Apple's `isFocused`.
     *
     * @since 0.5.0
     */
    public val isFocused: Boolean get() = scene?.focusedNode === this

    /**
     * Where focus should go when it's given from this node — Apple's
     * `preferredFocusEnvironments`. Defaults to this node itself; a node that isn't focusable then
     * passes focus to its focusable descendant nearest the top left of the scene.
     *
     * @since 0.5.0
     */
    public open val preferredFocusEnvironments: List<SKNode> get() = listOf(this)

    /** This node's parent, or `null` if it's a root (or not yet attached to one). */
    public var parent: SKNode? = null
        private set

    private val mutableChildren = mutableListOf<SKNode>()

    /**
     * When this node was last added to a parent, as a count of additions across every node: a
     * field node joins its scene when the last link above it is made, which decides which of
     * several exclusive fields wins (see [SKFieldNode.isExclusive]).
     */
    internal var attachOrder: Long = 0L
        private set

    /** This node's direct children, in draw order (see [zPosition] for how they're actually sorted for rendering). */
    public val children: List<SKNode> get() = mutableChildren

    /** The nearest [SKScene] ancestor (including this node itself), or `null` if none is presented. */
    public val scene: SKScene?
        get() = generateSequence(this) { it.parent }.filterIsInstance<SKScene>().firstOrNull()

    /**
     * Adds [node] as a child of this node.
     *
     * @throws IllegalStateException if [node] already has a parent — matching Apple's
     *   `addChild(_:)` contract; call [removeFromParent] on it first.
     */
    public fun addChild(node: SKNode) {
        check(node.parent == null) { "node is already the child of another node" }
        node.parent = this
        node.transformStamp++
        node.attachOrder = nextAttachOrder.incrementAndGet()
        mutableChildren.add(node)
    }

    /**
     * Inserts [node] as a child at [index] in [children] — Apple's `insertChild(_:at:)`. [index]
     * may equal the number of children (appending).
     *
     * @throws IllegalStateException if [node] already has a parent, as for [addChild].
     * @throws IndexOutOfBoundsException if [index] is past the end — Apple raises too.
     */
    public fun insertChild(
        node: SKNode,
        index: Int,
    ) {
        if (index !in 0..mutableChildren.size) {
            throw IndexOutOfBoundsException("index $index is out of bounds for ${mutableChildren.size} children")
        }
        check(node.parent == null) { "node is already the child of another node" }
        node.parent = this
        node.transformStamp++
        node.attachOrder = nextAttachOrder.incrementAndGet()
        mutableChildren.add(index, node)
    }

    /** Removes this node from its parent. No-op if it has none. */
    public fun removeFromParent() {
        parent?.mutableChildren?.remove(this)
        parent = null
        transformStamp++
    }

    /** Removes all of this node's children (each child's [parent] becomes `null`). */
    public fun removeAllChildren() {
        mutableChildren.forEach { it.parent = null }
        mutableChildren.clear()
    }

    /**
     * The first node [name] finds, or `null` — Apple's `childNode(withName:)`, including its
     * search syntax (verified on iOS/tvOS simulators):
     *
     * - `"enemy"` — a direct child named `enemy`.
     * - `"//enemy"` — any node named `enemy` in this node's whole tree, searched from its root.
     * - `"/hud"` — a direct child of the tree's root.
     * - `"hud/score"`, `"hud//icon"` — step through children (`/`) or whole subtrees (`//`).
     * - `"enemy*"`, `"[ab]"`, `"*"` — wildcards and character sets; `*` also matches unnamed nodes.
     * - `"."`, `".."` — this node and its parent.
     *
     * Where several nodes match, the order is Apple's: each node's matching children come before
     * matches deeper down.
     *
     * @throws IllegalArgumentException if [name] is empty, as Apple raises for it.
     */
    public fun childNode(name: String): SKNode? = searchNodes(name).firstOrNull()

    /**
     * Calls [action] for every node [name] finds, in the order [childNode] describes — Apple's
     * `enumerateChildNodes(withName:using:)`.
     *
     * Deviation: there's no `stop` flag. To stop early, loop over [get] (`node["//enemy"]`)
     * and `break`.
     */
    public fun enumerateChildNodes(
        name: String,
        action: (SKNode) -> Unit,
    ) {
        searchNodes(name).forEach(action)
    }

    /**
     * Converts [point], expressed in this node's local coordinate space, into [node]'s local
     * coordinate space. Renamed from Apple's `convert(_:to:)` — Swift argument labels aren't
     * significant for Kotlin overload resolution, so `convert(point, to:)`/`convert(point,
     * from:)` would collide as plain Kotlin overloads (same rename pattern GameplayKit-for-Android
     * uses for `GKGraphNode.pathFrom`/`pathTo`; see `docs/API_COMPATIBILITY.md`).
     */
    public fun convertTo(
        point: Vector2,
        node: SKNode,
    ): Vector2 = node.pointFromRootSpace(pointToRootSpace(point))

    /** Converts [point], expressed in [node]'s local coordinate space, into this node's local coordinate space. */
    public fun convertFrom(
        point: Vector2,
        node: SKNode,
    ): Vector2 = pointFromRootSpace(node.pointToRootSpace(point))

    /**
     * The bounding box containing this node's own content (none, for a plain [SKNode] — see
     * [localBounds]) and all of its descendants', hidden ones included. Expressed in [parent]'s
     * coordinate system: this node's position, scale and rotation apply even when it has no parent.
     * As on Apple (verified on iOS/tvOS simulators), a frame without area — a node without content,
     * or a subtree of them — is left out, so a plain [SKNode]'s position isn't part of its
     * children's box; with nothing but such frames, it's a zero-size rect at this node's position.
     */
    public fun calculateAccumulatedFrame(): Rect {
        if (depthMatrix != null) return projectedAccumulatedFrame()
        var bounds = localBounds.takeIf { it.hasArea }
        for (child in mutableChildren) {
            val frame = child.calculateAccumulatedFrame().takeIf { it.hasArea } ?: continue
            bounds = bounds?.union(frame) ?: frame
        }
        return boundingRectOf(corners(bounds ?: localBounds).map(::localToParent))
    }

    /**
     * The bounding box of this node's own content (not its children's), in [parent]'s coordinate
     * system — Apple's `frame`. Accounts for this node's position, scale and rotation (a rotated
     * node's frame is the axis-aligned box around it). A plain [SKNode] has a zero-size frame at its
     * [position]. Its transform applies even without a parent, like [calculateAccumulatedFrame].
     */
    public val frame: Rect
        get() = boundingRectOf(corners(localBounds).map(::localToParent))

    /**
     * Whether [point], in [parent]'s coordinate system, lies inside this node's
     * [calculateAccumulatedFrame] — Apple's `contains(_:)`. Like `CGRect.contains`, the left/bottom
     * edges are inside and the right/top edges aren't, so a zero-size frame contains nothing.
     */
    public fun contains(point: Vector2): Boolean {
        val bounds = calculateAccumulatedFrame()
        return point.x >= bounds.left && point.x < bounds.right && point.y >= bounds.top && point.y < bounds.bottom
    }

    /** Whether this node's and [other]'s [calculateAccumulatedFrame]s overlap. */
    public fun intersects(other: SKNode): Boolean {
        val otherReferenceSpace = other.parent ?: other
        val otherCorners = corners(other.calculateAccumulatedFrame())
        val otherCornersInMySpace = otherCorners.map { convertFrom(it, otherReferenceSpace) }
        return calculateAccumulatedFrame().intersects(boundingRectOf(otherCornersInMySpace))
    }

    /**
     * How fast this node's actions run: `2` runs them twice as fast, `0` stops them (they stay
     * attached, as [hasActions] reports). Like Apple's `speed`, it applies to the whole subtree —
     * a node's actions run at the product of its own and every ancestor's speed (verified on
     * iOS/tvOS simulators). A negative speed stops actions too; Apple's doesn't run them backwards
     * either.
     */
    public var speed: Float = 1f

    private val runningActions = mutableListOf<SKRunningAction>()

    /** Runs [action] on this node. */
    public fun run(action: SKAction) {
        runningActions += SKRunningAction(null, SKActionState(action), null)
    }

    /** Runs [action] on this node, calling [completion] once it finishes. */
    public fun run(
        action: SKAction,
        completion: () -> Unit,
    ) {
        runningActions += SKRunningAction(null, SKActionState(action), completion)
    }

    /**
     * Runs [action] on this node, identified by [withKey] — replaces any other action already
     * running under that key.
     */
    public fun run(
        action: SKAction,
        withKey: String,
    ) {
        removeAction(withKey)
        runningActions += SKRunningAction(withKey, SKActionState(action), null)
    }

    /**
     * A copy of this node and everything below it, detached from any parent — Apple's `copy()`, the
     * way to stamp out a configured prototype. As on Apple (verified on iOS/tvOS simulators):
     * - every property is copied, and every child is copied the same way, all the way down;
     * - the [physicsBody] is a new body with the same settings and velocity, attached to the copy;
     * - [userData] is a new map holding the same values;
     * - running actions are copied under their keys but start over, from the copy's current state;
     * - [constraints], textures and shaders are shared, not copied;
     * - references within the copied subtree point at the copies: a copied scene's
     *   [SKScene.camera] is the copy of its camera node, a crop node's mask that is also one of its
     *   descendants is that descendant's copy.
     *
     * Each node class overrides this to return its own type. **A subclass of your own** isn't
     * copied as itself unless it overrides this too (Apple keeps the class, but still drops the
     * subclass's own stored properties). Override it with [copyInto], passing a new instance, and
     * copy your own properties after it:
     *
     * ```
     * override fun copy(): Enemy = copyInto(Enemy()).also { it.hitPoints = hitPoints }
     * ```
     */
    public open fun copy(): SKNode = copyInto(SKNode())

    /**
     * Copies this node's state into [target] — a new instance of this node's own class, from a
     * [copy] override — then copies this node's children into it, and returns [target]. See [copy].
     */
    protected fun <T : SKNode> copyInto(target: T): T {
        copyState(target)
        for (child in mutableChildren) target.addChild(child.copy())
        linkCopiedReferences(this, target)
        return target
    }

    /**
     * Copies this class's own properties (not children) into [target]; each node class overrides
     * it, calling `super` first. [target] is normally an instance of the same class, but can be of
     * a superclass when a subclass didn't override [copy], so check its type before casting.
     */
    protected open fun copyState(target: SKNode) {
        target.position = position
        target.zPosition = zPosition
        target.zRotation = zRotation
        target.xScale = xScale
        target.yScale = yScale
        target.alpha = alpha
        target.isHidden = isHidden
        target.isPaused = isPaused
        target.speed = speed
        target.name = name
        target.isUserInteractionEnabled = isUserInteractionEnabled
        target.focusBehavior = focusBehavior
        target.userData = userData?.toMutableMap()
        target.physicsBody = physicsBody?.copyBody()
        target.constraints = constraints?.toList()
        target.reachConstraints = reachConstraints
        runningActions.mapTo(
            target.runningActions,
        ) { SKRunningAction(it.key, SKActionState(it.state.action), it.completion) }
    }

    /** The action currently running under [forKey], or `null` if none is. */
    public fun action(forKey: String): SKAction? = runningActions.firstOrNull { it.key == forKey }?.state?.action

    /** Stops and removes the action running under [forKey]. No-op if none is. */
    public fun removeAction(forKey: String) {
        runningActions.removeAll { it.key == forKey }
    }

    /** Stops and removes every action running on this node. */
    public fun removeAllActions() {
        runningActions.clear()
    }

    /** Whether this node has any actions currently running. */
    public fun hasActions(): Boolean = runningActions.isNotEmpty()

    /**
     * Advances this node's own running actions by [deltaTime], then recurses into its children —
     * called once per frame by [SKScene]'s presenting [SKView]. A [isPaused] node (and its whole
     * subtree) is skipped entirely, matching Apple's documented per-node pause semantics, and so is
     * one whose [speed] isn't positive; otherwise [deltaTime] is scaled by [speed] for this node
     * and everything below it.
     */
    internal fun stepActions(parentDeltaTime: Duration) {
        if (isPaused || speed <= 0f) return
        val deltaTime = if (speed == 1f) parentDeltaTime else parentDeltaTime * speed.toDouble()
        if (runningActions.isNotEmpty()) {
            val finished = mutableListOf<SKRunningAction>()
            for (running in runningActions.toList()) { // snapshot: a running action's own effects may mutate this list
                if (stepAction(running.state, this, deltaTime) != null) finished += running
            }
            runningActions.removeAll(finished)
            finished.forEach { it.completion?.invoke() }
        }
        for (child in children.toList()) { // snapshot: an action's effects may mutate the child list
            child.stepActions(deltaTime)
        }
    }

    /**
     * Restrictions on this node's position/rotation, applied once per frame after physics
     * simulation. `null` by default.
     */
    public var constraints: List<SKConstraint>? = null

    /**
     * Limits on the rotation [SKAction.reach] may give this node as a joint — Apple's
     * `reachConstraints`. `null` (the default) leaves it free.
     */
    public var reachConstraints: SKReachConstraints? = null

    /**
     * Applies this node's own [constraints] (in order), then recurses into its children — called
     * once per frame by [SKScene]'s presenting [SKView], after physics. Skipped (along with the
     * whole subtree) for an [isPaused] node, the same as [stepActions].
     */
    internal fun applyConstraints() {
        if (isPaused) return
        constraints?.forEach { applyConstraint(this, it) }
        for (child in children.toList()) child.applyConstraints()
    }

    /**
     * This node's own local-space content bounds, before considering its transform or children —
     * a zero-size rect at the local origin for a plain [SKNode] (no visual content). Subclasses
     * with visual content (e.g. a future `SKSpriteNode`) override this.
     */
    protected open val localBounds: Rect get() = Rect.Zero

    /** [localBounds], for code outside the node classes. */
    internal val contentBounds: Rect get() = localBounds

    /**
     * Whether [pointInLocalSpace] (already in this node's own local space) falls within
     * [localBounds] — used by touch hit-testing.
     */
    internal fun containsLocalPoint(pointInLocalSpace: Vector2): Boolean {
        val bounds = localBounds
        return pointInLocalSpace.x in bounds.left..bounds.right && pointInLocalSpace.y in bounds.top..bounds.bottom
    }

    /**
     * Called when one or more new [touches] begin on this node — Apple's
     * `touchesBegan(_:with:)`. Only ever delivered to a node with [isUserInteractionEnabled] set;
     * [touches] holds just the touches that began on this node in this delivery, while
     * [event]'s [SKEvent.allTouches] holds every touch on the screen. A no-op unless overridden.
     */
    public open fun touchesBegan(
        touches: Set<SKTouch>,
        event: SKEvent?,
    ) {}

    /**
     * Called as already-began [touches] move — Apple's `touchesMoved(_:with:)`. Delivered to the
     * same node [touchesBegan] was, regardless of where the touches move to. A no-op unless
     * overridden.
     */
    public open fun touchesMoved(
        touches: Set<SKTouch>,
        event: SKEvent?,
    ) {}

    /**
     * Called when [touches] this node received [touchesBegan] for lift — Apple's
     * `touchesEnded(_:with:)`. A no-op unless overridden.
     */
    public open fun touchesEnded(
        touches: Set<SKTouch>,
        event: SKEvent?,
    ) {}

    /**
     * Called when [touches] this node received [touchesBegan] for are cancelled by the system
     * instead of lifting normally — Apple's `touchesCancelled(_:with:)`. A no-op unless
     * overridden.
     */
    public open fun touchesCancelled(
        touches: Set<SKTouch>,
        event: SKEvent?,
    ) {}

    /**
     * Asked before focus moves from or to this node or one of its descendants — Apple's
     * `shouldUpdateFocus(in:)`. Every node containing either end of the move is asked, the scene
     * included; if any returns `false`, focus stays. Not asked when focus is lost because the
     * focused node can no longer take it. `true` unless overridden.
     *
     * @since 0.5.0
     */
    public open fun shouldUpdateFocus(context: SKFocusUpdateContext): Boolean = true

    /**
     * Called after focus moved from or to this node or one of its descendants — Apple's
     * `didUpdateFocus(in:with:)`, without its animation coordinator. Called on the render thread.
     * A no-op unless overridden.
     *
     * @since 0.5.0
     */
    public open fun didUpdateFocus(context: SKFocusUpdateContext) {}

    /**
     * Called when one or more physical buttons ([presses]) go down — Apple's
     * `pressesBegan(_:with:)`. Like Apple's SpriteKit (verified on a tvOS simulator), nothing is
     * delivered automatically: the host forwards key events with [SKView.forwardKeyEvent], which
     * calls this on the presented scene, the way a tvOS view controller forwards its own `presses*`
     * to its scene. A held button produces one call here and one [pressesEnded], no repeats. A
     * no-op unless overridden.
     */
    public open fun pressesBegan(
        presses: Set<SKPress>,
        event: SKPressesEvent?,
    ) {}

    /**
     * Called when a held press changes — Apple's `pressesChanged(_:with:)`. Kept for shape parity:
     * the buttons [SKPressType] covers are digital, so [SKView.forwardKeyEvent] never calls it. A
     * no-op unless overridden.
     */
    public open fun pressesChanged(
        presses: Set<SKPress>,
        event: SKPressesEvent?,
    ) {}

    /**
     * Called when [presses] delivered to [pressesBegan] are released — Apple's
     * `pressesEnded(_:with:)`. A no-op unless overridden.
     */
    public open fun pressesEnded(
        presses: Set<SKPress>,
        event: SKPressesEvent?,
    ) {}

    /**
     * Called when [presses] delivered to [pressesBegan] are cancelled by the system instead of
     * being released (Android's `KeyEvent.isCanceled`) — Apple's `pressesCancelled(_:with:)`. A
     * no-op unless overridden.
     */
    public open fun pressesCancelled(
        presses: Set<SKPress>,
        event: SKPressesEvent?,
    ) {}

    /**
     * Transforms [point] from this node's local space into its parent's space, applying
     * position/rotation/scale.
     */
    internal fun localToParent(point: Vector2): Vector2 {
        val local = depthMatrix?.let { projected(it, point) } ?: point
        val scaledX = local.x * xScale
        val scaledY = local.y * yScale
        val cos = cos(rotation)
        val sin = sin(rotation)
        return Vector2(
            x = position.x + (scaledX * cos - scaledY * sin),
            y = position.y + (scaledX * sin + scaledY * cos),
        )
    }

    /**
     * Transforms [point] from this node's parent's space into this node's local space; the
     * inverse of [localToParent].
     */
    internal fun parentToLocal(point: Vector2): Vector2 {
        if (depthMatrix != null) return localAffine().inverse().apply(point)
        val translated = Vector2(point.x - position.x, point.y - position.y)
        val cos = cos(rotation)
        val sin = sin(rotation)
        return Vector2(
            x = (translated.x * cos + translated.y * sin) / xScale,
            y = (-translated.x * sin + translated.y * cos) / yScale,
        )
    }

    /** Walks up from this node to its topmost ancestor, transforming [point] into that ancestor's local space. */
    internal fun pointToRootSpace(point: Vector2): Vector2 {
        if (hasDepthBelowRoot()) return affineToRoot().apply(point)
        var result = point
        var node: SKNode = this
        while (true) {
            val nodeParent = node.parent ?: return result
            result = node.localToParent(result)
            node = nodeParent
        }
    }

    /**
     * The inverse of [pointToRootSpace]: [point] is in this node's topmost ancestor's space;
     * returns it in this node's space.
     */
    private fun pointFromRootSpace(point: Vector2): Vector2 {
        if (hasDepthBelowRoot()) return affineToRoot().inverse().apply(point)
        val ancestors = generateSequence(this) { it.parent }.takeWhile { it.parent != null }.toList()
        return ancestors.foldRight(point) { node, acc -> node.parentToLocal(acc) }
    }
}

/**
 * Batch form of [SKNode.convertTo]: converts every point in [points] (expressed in this node's
 * local coordinate space) into [node]'s local coordinate space, mathematically identical to
 * calling `points.map { convertTo(it, node) }` -- but each ancestor's
 * `cos(rotation)`/`sin(rotation)` (the expensive part of the private `localToParent`/
 * `parentToLocal` [SKNode.convertTo] itself uses) is computed once per ancestor instead of once
 * per point. A single [SKShapeNode] with a curved [SKShapeNode.path] can easily carry a few
 * hundred triangulated vertices, and re-deriving the same trig for every one of them, every
 * frame, is the difference between a static scene of a few dozen such shapes rendering fine and
 * it saturating the render thread — see `SKRenderCommandList.kt`'s render-command builders, all
 * of which batch through this instead of mapping [SKNode.convertTo] point-by-point.
 *
 * A top-level extension (rather than an [SKNode] member) purely to keep that class's own member
 * count under this codebase's `TooManyFunctions` budget — it's semantically part of [SKNode]'s
 * public-facing coordinate-conversion surface, just [internal].
 */
internal fun SKNode.convertAllTo(
    points: List<Vector2>,
    node: SKNode,
): List<Vector2> {
    if (hasDepthBelowRoot() || node.hasDepthBelowRoot()) {
        val toRoot = affineToRoot()
        val fromRoot = node.affineToRoot().inverse()
        return points.map { fromRoot.apply(toRoot.apply(it)) }
    }
    val toRoot = transformStepsToRoot()
    val fromRoot = node.transformStepsToRoot()
    return points.map { point ->
        var result = point
        for (step in toRoot) result = step.toParent(result)
        for (i in fromRoot.indices.reversed()) result = fromRoot[i].toLocal(result)
        result
    }
}

/**
 * A process-wide source of unique values for [worldTransformVersion] — bumped every time some
 * node's effective world transform is found to have changed since it was last asked about.
 * Render-thread-confined, like all [SKNode] state (see `docs/ARCHITECTURE.md`), so plain
 * unsynchronized mutable state is fine here, matching [SKNode.transformStamp] and friends.
 */
internal var nextWorldTransformVersion: Long = 1L

/**
 * A version number for this node's effective world transform — its own position/zRotation/scale
 * plus every ancestor's, the same chain [convertAllTo] itself walks — given [parentVersion] (this
 * same function's result for [SKNode.parent], or `0L` for a root). Two calls return the same
 * value exactly when nothing in the chain moved in between, so callers can cache expensive
 * per-vertex work keyed on it instead of redoing that work every single frame regardless — see
 * [SKShapeNode]'s `worldVerticesCache` in `SKRenderCommandList.kt`, the first consumer.
 *
 * Must be called top-down, once per frame per node on the path being rendered — matching how
 * `SKRenderCommandList.kt`'s `SKRenderCommandCollector` already walks the tree to accumulate
 * alpha/hidden/zPosition/clip. Calling it more than once per frame for the same node with the
 * same [parentVersion] (e.g. once to resolve a render command's own reference node, then again
 * when the main walk reaches that same node) is harmless — it just returns the memoized value
 * again, since nothing changed in between.
 */
internal fun SKNode.worldTransformVersion(parentVersion: Long): Long {
    if (transformStamp == lastLocalTransformStamp && parentVersion == lastParentTransformVersion) {
        return cachedWorldTransformVersion
    }
    lastLocalTransformStamp = transformStamp
    lastParentTransformVersion = parentVersion
    cachedWorldTransformVersion = nextWorldTransformVersion++
    return cachedWorldTransformVersion
}

/** This node's own local-to-parent inputs, with the trig already evaluated — see [convertAllTo]. */
private fun SKNode.transformStep(): SKNodeTransformStep =
    SKNodeTransformStep(position, cos(rotation), sin(rotation), xScale, yScale)

/**
 * This node's chain of [transformStep]s up to (not including) its topmost ancestor, in the same
 * order [SKNode.convertTo] (via its private `pointToRootSpace`) walks them — the precomputed form
 * [convertAllTo] applies to many points instead of recomputing per point.
 */
private fun SKNode.transformStepsToRoot(): List<SKNodeTransformStep> {
    val steps = mutableListOf<SKNodeTransformStep>()
    var node: SKNode = this
    while (true) {
        val nodeParent = node.parent ?: return steps
        steps += node.transformStep()
        node = nodeParent
    }
}

/**
 * One ancestor's local-to-parent/parent-to-local inputs, captured with `cos`/`sin(rotation)`
 * already evaluated — see [convertAllTo].
 */
private class SKNodeTransformStep(
    val position: Vector2,
    val cos: Float,
    val sin: Float,
    val xScale: Float,
    val yScale: Float,
) {
    /** Equivalent to the owning node's [SKNode.localToParent], reusing the already-evaluated trig. */
    fun toParent(point: Vector2): Vector2 {
        val scaledX = point.x * xScale
        val scaledY = point.y * yScale
        return Vector2(
            x = position.x + (scaledX * cos - scaledY * sin),
            y = position.y + (scaledX * sin + scaledY * cos),
        )
    }

    /** Equivalent to the owning node's [SKNode.parentToLocal], reusing the already-evaluated trig. */
    fun toLocal(point: Vector2): Vector2 {
        val translated = Vector2(point.x - position.x, point.y - position.y)
        return Vector2(
            x = (translated.x * cos + translated.y * sin) / xScale,
            y = (-translated.x * sin + translated.y * cos) / yScale,
        )
    }
}

/** [rect]'s four corners in `[left,top / right,top / right,bottom / left,bottom]` order. Shared with [SKCameraNode]. */
internal fun corners(rect: Rect): List<Vector2> =
    listOf(
        Vector2(rect.left, rect.top),
        Vector2(rect.right, rect.top),
        Vector2(rect.right, rect.bottom),
        Vector2(rect.left, rect.bottom),
    )

/** The smallest axis-aligned [Rect] containing every point in [points]. Shared with [SKCameraNode]. */
internal fun boundingRectOf(points: List<Vector2>): Rect {
    val xs = points.map { it.x }
    val ys = points.map { it.y }
    return Rect(xs.min(), ys.min(), xs.max(), ys.max())
}

/** The count of [SKNode.addChild]/[SKNode.insertChild] calls behind [SKNode.attachOrder]. */
private val nextAttachOrder = AtomicLong()
