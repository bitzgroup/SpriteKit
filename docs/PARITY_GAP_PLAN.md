# Apple Parity Gap Audit & Remediation Plan

Audit date: 2026-11-15, against `develop` at `3a6db0b` (0.2.0 plus the parity fixes merged since).

`docs/ROADMAP.md` (Phases 0–15) is complete, and `docs/API_COMPATIBILITY.md` records the
deviations that were decided on purpose while each phase landed. This document records what
neither of them covers: **Apple SpriteKit API that is simply absent from this port without ever
having been written down as a deviation.** These are the gaps a host app only discovers when a
line of its Apple code has nothing to be ported to.

The trigger was exactly such a discovery: while planning Android TV support for a host app,
`SKNode` turned out to have `touches*` but no `presses*`
(`pressesBegan(_:with:)` and siblings), which Apple's SpriteKit has on iOS/tvOS. Rather than
recording that one item, the whole public surface was audited.

## How the audit was done, and its limits

- Every public declaration under `spritekit/src/main` and `spritekit-compose/src/main` was listed
  and compared, class by class, with Apple's documented SpriteKit API.
- The comparison is **from the source and from Apple's documentation only**. Nothing here was
  re-verified against the real framework on a simulator, and no build or test was run as part of
  the audit. Before implementing an item, confirm the Apple behavior it mirrors on a real
  simulator/device first — the practice that already caught the `aspectFit` anchoring and
  `GKMonteCarloStrategist` assumptions.
- Items already listed in `docs/API_COMPATIBILITY.md` or ROADMAP's "Explicitly Out of Scope" are
  not repeated, except in section 5 where this audit recommends changing their status.
- Member-level completeness is high for the classes that exist; it is lower for rarely used
  corners (e.g. every `SKEmitterNode` property). Treat a missing mention as "not checked", not as
  "confirmed present".

Priorities:

| | Meaning |
| --- | --- |
| **P0** | Bug, or a gap that blocks a straightforward port of ordinary Apple code |
| **P1** | Commonly used API; small, pure-Kotlin, unit-testable to add |
| **P2** | Less commonly used API, or needs moderate design work |
| **P3** | Needs renderer infrastructure that does not exist yet (FBO, stencil, per-pixel passes) |

## 1. Bugs and stale documentation

| # | Item | Detail | Pri |
| --- | --- | --- | --- |
| ~~B1~~ | ~~Textures lost after GL context recreation~~ | **Fixed.** Cause: each `SKView`'s `SKResourceRegistry.generation` counted from 0, so a view recreated with its `Activity` reused the old view's generation numbers and textures kept from the old view (a retained scene, cached `SKTexture`s) looked already uploaded, drawing with texture names from a dead context. Generations are now unique process-wide, and a texture re-generates its GL name on any generation change. | P0 |
| ~~B2~~ | ~~`SKView.onResume()` force-unpauses the scene~~ | **Not a bug — matches Apple.** Verified on an iOS simulator: Apple's `SKView` also un-pauses a scene paused via `scene.isPaused` when the app returns to the foreground; only a paused *view* stays paused. `onResume` now leaves a paused view (V1) paused, and the behavior is documented. | P0 |
| ~~B3~~ | ~~`API_COMPATIBILITY.md` is stale on `SKNode.isPaused`~~ | **Done** — entry rewritten. | P1 |
| ~~B4~~ | ~~`SKScene.update` shape is undocumented and contradicts the docs~~ | **Done** — `update(deltaTime: Duration)` stays and is documented as a deviation; the contradicting "Durations" bullet is fixed. | P1 |
| B5 | `SKView` can deadlock when its surface is resized | **Open.** The UI thread and the render thread can end up waiting on each other inside `GLSurfaceView` itself, freezing the view (and the app) for good. Fixing it means replacing `GLSurfaceView`'s render thread and EGL management — see section 2.10. | P0 |

## 2. Missing API, by subsystem

### 2.1 Input

| # | Missing | Notes | Pri |
| --- | --- | --- | --- |
| ~~I1~~ | ~~`SKNode.pressesBegan/Changed/Ended/Cancelled(_:with:)` and `UIPress`/`UIPressesEvent` stand-ins~~ | **Done**, per the design verified on a tvOS simulator (recorded in the sample app's `SpriteKitParity` probes): Apple's SpriteKit never delivers presses to a scene by itself, so `SKView.forwardKeyEvent(KeyEvent)` is the host's forwarding hook — the counterpart of a tvOS view controller forwarding its `presses*` — delivering `SKPress`es (Apple-shaped `type`/`phase`) to the presented scene on the render thread. One `began` and one `ended` per press, also when held (auto-repeats consumed, not delivered); a cancelled key-up is `pressesCancelled`; whether Back (`Menu`) is forwarded is the host's decision. `SKNode`'s `TooManyFunctions` budget was raised to 34 for the four overridable callbacks. | P0 |
| ~~I2~~ | ~~`SKNode.focusBehavior` (`SKNodeFocusBehavior`)~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKNodeFocusParityTests`/`SKNodeFocusParityUITests`): Apple's default, `canBecomeFocused`, `copy()`, and which nodes take part (focusable or occluding, interactive, visible, not transparent) are mirrored. Apple's tvOS 27.2 simulator reports every node "not visible onscreen", so the remote never moves focus between nodes; the port follows Apple's documentation instead, with its own nearest-node pick for arrow presses forwarded by `SKView.forwardKeyEvent`, an occlusion test (covered entirely by a participant in front), preferred-environment resolution and `shouldUpdateFocus`/`didUpdateFocus`. | P3 |
| ~~I3~~ | ~~`SKNode.atPoint(_:)`, `nodes(at:)`, `contains(_:)`, `frame`~~ | **Done**, with Apple's semantics probed on macOS (accumulated-frame test with closed edges, hidden/`alpha == 0` subtrees skipped, frontmost first, falls back to `self`). `nodes`/`atPoint` are extensions for the `TooManyFunctions` budget. | P0 |
| ~~I4~~ | ~~`SKScene.convertPoint(fromView:)` / `convertPoint(toView:)`, `SKView.convert(_:to:)` / `convert(_:from:)`~~ | **Done** as `convertPointFromView`/`convertPointToView` and `SKView.convertTo`/`convertFrom`, sharing the touch-dispatch projection math. | P1 |
| ~~I5~~ | ~~`SKTouch.tapCount`, `timestamp`, `force`~~ | **Done**, verified on an iOS simulator: quick nearby taps count up per finger, and a drag or long press ends with `tapCount` 0. Android's tap limits stand in for Apple's undocumented ones; `force` is 0, as on Apple without force-sensing hardware. | P2 |

### 2.2 Scene and view lifecycle

| # | Missing | Notes | Pri |
| --- | --- | --- | --- |
| ~~S1~~ | ~~`SKScene.sceneDidLoad()`~~ | **Done**, verified on iOS/tvOS simulators: Apple runs it once, inside the initializer (size already set), never again on presenting or resizing. A Kotlin superclass constructor can't safely call an override, so it runs once right before the first `didMove` instead (recorded deviation). | P2 |
| ~~S2~~ | ~~`SKSceneDelegate` (`SKScene.delegate`)~~ | **Done**, verified on iOS/tvOS simulators: the delegate replaces the scene's own callbacks *per method* (one it doesn't implement still reaches the scene), in the scene's order. The interface's default methods forward to the scene to get the same effect; held strongly (Apple: `weak`). | P2 |
| ~~V1~~ | ~~`SKView.isPaused`, `SKView.scene` (public getter)~~ | **Done**, with Apple's semantics verified on an iOS simulator: setting the view's `isPaused` sets the scene's too; a paused view runs nothing whatever the scene says; `presentScene` un-pauses the incoming scene, and (without a transition) the view too. These Apple behaviors are recorded as tests in the sample app's `SpriteKitParityTests` target. | P0 |
| ~~V2~~ | ~~`SKView.ignoresSiblingOrder`~~ | **Done.** The renderer already drew Apple's default (`false`) order — effective `zPosition`, then tree order — verified by pixel probes on iOS/tvOS simulators. `true` only allows any order for equal-`zPosition` nodes, so the flag is accepted and tree order kept. | P1 |
| ~~V3~~ | ~~`SKView.preferredFramesPerSecond`~~ | **Done**, verified on iOS/tvOS simulators: the view runs at the whole fraction of the display rate nearest the requested one (all of 11–60 match Apple's but 24 and 45, recorded), 0 runs once a second. The default 60 now caps 90/120 Hz displays, as on Apple. | P2 |
| ~~V4~~ | ~~`SKView.showsFPS`, `showsNodeCount`, `showsDrawCount`, `showsQuadCount`, `showsPhysics`, `showsFields`~~ | **Done**, recorded on iOS/tvOS simulators: the statistics share one line at the bottom right (`nodes:7 draws:3 quads:334  58.9 fps`, 10-point monospaced white text over 30% black); the node count includes the scene and hidden/plain nodes; physics outlines are 1-pixel opaque (0.4, 0.8, 0.8) lines above the content. Draw/quad counts are this renderer's own. `showsFields` is accepted but draws nothing: Apple draws it broken on simulators, so there was nothing to record. | P2 |
| ~~V5~~ | ~~`shouldCullNonVisibleNodes`, `isAsynchronous`, `SKViewDelegate.view(_:shouldRenderAtTime:)`~~ | **Done**, verified on iOS/tvOS simulators: the delegate is asked once a frame before `update` (not while the view is paused); `false` skips the frame, and the next frame that runs catches up on the skipped time. `shouldCullNonVisibleNodes`/`isAsynchronous` default to `true` and are accepted with no effect. (`allowsTransparency` is implemented, with an Android limitation — see section 2.9.) | P2 |
| ~~V6~~ | ~~`SKView.texture(from:)`, `texture(from:crop:)`~~ | **Done** on R1's offscreen framebuffer, recorded on iOS/tvOS simulators (the sample app's `SKViewTextureParityTests`): the texture covers the node's accumulated frame, or a crop rect in its parent's space, with the node's own transform and alpha but not its ancestors'; a scene covers its size over its background. Recording it also showed that a parentless node's frame applies its own transform, which the port's didn't; fixed. The port renders one texel per unit and only on the render thread. | P3 |

### 2.3 Scene graph (`SKNode`)

| # | Missing | Notes | Pri |
| --- | --- | --- | --- |
| ~~N1~~ | ~~`insertChild(_:at:)`, `removeChildren(in:)`, `move(toParent:)`, `inParentHierarchy(_:)`~~ | **Done**, verified on iOS/tvOS simulators. Apple's `move(toParent:)` keeps only the *position* in place — rotation and scale keep their local values — so that is what `moveToParent` does. | P1 |
| ~~N2~~ | ~~`SKNode.speed`~~ | **Done**, verified on iOS/tvOS simulators (inherited multiplicatively; `0` stops actions without removing them). | P1 |
| ~~N3~~ | ~~`childNode(withName:)` search syntax (`//`, `/`, `..`, `*`, `[a-z]`), `subscript(_:)`~~ | **Done**, including Apple's result order (`//` lists a node's children before searching deeper), verified on iOS/tvOS simulators. `subscript` is the `get` operator. | P1 |
| ~~N4~~ | ~~`copy()`~~ | **Done** as an `open fun copy()` per node class (no general `NSCopying`), verified on iOS/tvOS simulators: a deep copy, detached; a new physics body and `userData` map, shared constraints and textures; running actions start over; references within the copy (a scene's camera, a crop node's mask) point at the copies. A subclass of your own overrides `copy()` via `copyInto` to keep its class. | P2 |
| ~~N5~~ | ~~`SKReachConstraints`, `SKNode.reachConstraints`, `SKAction.reach(to:…)`~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKReachParityTests`, stepping frames through an `SKRenderer`): the pose is solved once when the action starts, by cyclic coordinate descent from the end node's parent to the root node. It skips turns under 0.25° and stops within a point of the target or when a pass turns nothing, keeping each rotation within `-π..π` and the joint's limits; the joints then turn linearly to it. Bones ignore scale. A velocity's duration is set when the action is made, from the root's chain of first children: the end node's path measured over the first seven eighths of the way. The port reproduces all 32 recorded poses. | P3 |

### 2.4 Sprites, textures, shapes, labels

| # | Missing | Notes | Pri |
| --- | --- | --- | --- |
| ~~T1~~ | ~~`SKTexture(imageNamed:)`, `SKSpriteNode(imageNamed:)`~~ | **Done**, from `assets/`; a missing image gives Apple's 128×128 placeholder. The `Context` is captured at start-up by a manifest-merged `ContentProvider`, so textures load before any view exists. Drawable resources aren't searched. | P1 |
| ~~T2~~ | ~~`SKTextureAtlas(named:)`, `SKTextureAtlas(dictionary:)`, `preload` / `SKTexture.preload`~~ | **Done**, verified on iOS/tvOS simulators: `named` packs an `assets/<name>.atlas/` folder at runtime; names keep their extensions and are found with or without one; an unknown name gives the 128×128 placeholder and a missing atlas is empty; preloads call back on a background thread. Recording it also fixed packed textures bleeding into each other when stretched: each image now gets a one-pixel border of its own edge pixels. `textureNamed` no longer returns `null`. | P2 |
| T3 | ~~`SKTexture.usesMipmaps`, `SKTexture(data:size:)`, `SKMutableTexture`~~, ~~`SKTexture.generatingNormalMap`~~, ~~noise-texture initializers~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKTextureDataParityTests`): raw pixel data is premultiplied RGBA used as it is, its first row the bottom one (the top one when `flipped`), and `rowLength`/`alignment` are ignored; a mutable texture starts clear, and `modifyPixelData` runs its block before returning with the pixels as last written. Recording it also showed that changing `filteringMode` after a texture has been drawn applies, which the port's didn't; fixed. `usesMipmaps` changed nothing visible on the simulators (`SKTextureMipmapParityUITests`), so the port follows Apple's documentation. **Noise textures done**, recorded on iOS/tvOS simulators (the sample app's `SKNoiseTextureParityTests`): Apple's are the same every time but undocumented, so the port's share their structure with its own noise — sizes rounded to whole pixels, values spanning `14..240`, grayscale in every channel alpha included, color and vector noise as four independent channels with the colors capped at alpha, and features sized in pixels by the smoothness (about two pixels at `0`, growing about fiftyfold per unit, unclamped). **Normal maps done** with `SKLightNode` (the sample app's `SKLightNodeParityTests`): the luma's central difference times the contrast without smoothing, a contrast of `12` by default; smoothed maps spread as far as Apple's, by this port's own rule. | P3 |
| ~~T4~~ | ~~`SKSpriteNode.centerRect`~~ | **Done**, verified by pixel probes on iOS/tvOS simulators: the border keeps its texture size on screen through `size` or scale. | P1 |
| ~~T5~~ | ~~`SKSpriteNode.scale(to:)`~~ | **Done** as `scale(to)`. Recording it showed Apple's `SKSpriteNode.size` *includes* the scale, which this library's didn't — fixed along with it. | P1 |
| ~~H1~~ | ~~Remaining `SKShapeNode` convenience initializers: `init(rect:)` / `init(rect:cornerRadius:)` (an arbitrary, non-centered rect), `init(ellipseIn:)`, `init(path:centered:)`, `init(points:count:)`, `init(splinePoints:count:)`~~ | **Done** as companion factories, matching Apple's paths element for element (verified on iOS/tvOS simulators). | P1 |
| ~~H2~~ | ~~`SKShapeNode.isAntialiased`, `blendMode`, `lineLength`~~ | **Done**, recorded on iOS/tvOS simulators. `blendMode` applies to fill and outline. `isAntialiased` widens a drawn outline's frame as Apple's does (and, since H3, antialiases it). Apple reports `lineLength` as `0` on simulators; this returns the real length. Recording it also fixed two gaps: `lineWidth` defaulted to `0` instead of Apple's `1`, and the frame left out the outline. | P2 |
| ~~H3~~ | ~~Antialiased `SKShapeNode` outlines~~ | **Done**, recorded on iOS/tvOS simulators: each outline edge fades linearly over 1.7 screen pixels (1.12 inside, 0.58 outside), scaling with the node and the scene; fills stay hard-edged. Built as a per-vertex-alpha fringe on the stroke geometry, no MSAA. | P2 |
| ~~L1~~ | ~~`SKLabelNode.color`/`colorBlendFactor`, `blendMode`~~ | **Done**, verified by pixel probes on iOS/tvOS simulators: `color` tints the text exactly as a sprite's tints its texture, and `colorize` animates it. Apple ignores a label's `blendMode` (it always alpha-blends), so this library keeps it for API parity only. Recording it also fixed two sprite bugs: an untextured sprite drew white unless `colorBlendFactor` was raised, and `color`'s alpha was ignored. | P2 |
| ~~L2~~ | ~~`SKLabelNode.numberOfLines`, `preferredMaxLayoutWidth`, `lineBreakMode`~~ | **Done** with `StaticLayout`, following Apple's layout rules as recorded on iOS/tvOS simulators (one line ignores the width; a multi-line block aligns `.baseline` like `.bottom`). | P1 |
| ~~L3~~ | ~~`SKLabelNode.attributedText`~~ | **Done**, as a `CharSequence` styled with Android spans, verified on iOS/tvOS simulators: while set it alone is drawn and sized (`text` and the font properties are ignored, setting `text` doesn't clear it); unstyled text is 12-point Helvetica in black; `color` still tints; line and alignment settings apply. | P2 |

### 2.5 Actions

Missing `SKAction` factories (everything else in Apple's list is present):

| # | Missing | Pri |
| --- | --- | --- |
| ~~A1~~ | ~~`moveTo(x:duration:)`, `moveTo(y:duration:)`, `scaleX(to:duration:)`, `scaleY(to:duration:)`, `scale(to: CGSize, duration:)`, `resize(toWidth:duration:)`, `resize(toHeight:duration:)`, `resize(toWidth:height:duration:)`~~ — **Done** (`moveToX`/`moveToY`, `scaleXTo`/`scaleYTo`, `scaleTo(size)`, `resizeToWidth`/`resizeToHeight`). | P1 |
| ~~A2~~ | ~~`rotate(toAngle:duration:shortestUnitArc:)`~~ — **Done**, verified: the default interpolates straight to the target; both end exactly on it. Found along the way: `scaleBy` was additive, Apple's multiplies — fixed. | P1 |
| ~~A3~~ | ~~`setTexture(_:)`, `setTexture(_:resize:)`~~ — **Done**. | P1 |
| ~~A4~~ | ~~`speed(to:duration:)`, `speed(by:duration:)` (depends on N2)~~ — **Done** as `speedTo`/`speedBy`; `speedBy` multiplies, as Apple's does. | P1 |
| ~~A5~~ | ~~`run(_:onChildWithName:)` with the full name-search syntax~~ — **Done** with N3; runs on the first match only, as on Apple. | P2 |
| ~~A6~~ | ~~`applyForce`/`applyTorque`/`applyImpulse`/`applyAngularImpulse` actions, `changeCharge`, `changeMass`, `strength(to:/by:)`, `falloff(to:/by:)`~~ — **Done**, verified on iOS/tvOS simulators: force and impulse actions change the velocity as actions run, following the eased progress; a reversed one pushes the same way; `strength(by:)` multiplies; Apple's `falloff` actions change nothing and never finish, and the port's do the same. Adds a stored `SKPhysicsBody.charge`. | P2 |
| ~~A7~~ | ~~`wait(forDuration:withRange:)` re-randomizing per run, `group` leftover time (both recorded deviations)~~ — **Done**, verified on iOS/tvOS simulators: a ranged wait draws a new length on every run (each pass of a `repeat`, each node) and reports its base `duration`; a `group` hands on the time its last action didn't need, so the next action in a `sequence` starts exactly where it would after a plain wait. | P2 |
| ~~A8~~ | ~~`SKAction.duration` as a public, settable property (verify current visibility)~~ — **Done** — settable; on a composite it changes only the reported value, as on Apple. | P1 |
| A9 | ~~`stereoPan`~~, `changeObstruction`, `changeOcclusion`, ~~`changeReverb`~~, ~~`warp(to:)`~~, ~~`animate(withNormalTextures:)`, `setNormalTexture`~~, `SKAction(named:)` | Out of scope with their subsystems; the normal-texture actions done with `SKLightNode`, the warp actions with `SKWarpGeometry`, `stereoPan`/`changeReverb` with `SKScene.audioEngine` (moving their values, inaudible as on Apple) |
| ~~A10~~ | ~~Apple's timing curves (`easeIn`/`easeOut`/`easeInEaseOut`)~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKActionTimingCurveParityTests`): `easeIn` is `2t² − t³`, `easeOut` its mirror `t + t² − t³`, `easeInEaseOut` `3t² − 2t³` (already matched). | P2 |

### 2.6 Physics

| # | Missing | Notes | Pri |
| --- | --- | --- | --- |
| ~~P1~~ | ~~`SKPhysicsWorld.body(at:)`, `body(in:)`, `body(alongRayStart:end:)`, `enumerateBodies(at:/in:/alongRayStart:end:)`~~ | **Done**, verified on iOS/tvOS simulators, including Apple's padded bounding boxes for `body(in:)` and length-150 ray normals. Recording them found that the port's physics units were not Apple's — mass in points² and gravity in points/s² — fixed along with them. | P1 |
| ~~P2~~ | ~~`SKPhysicsBody.node`, `isResting`, `area`, `joints`, `allContactedBodies()`~~ | **Done**, verified on iOS/tvOS simulators; joint anchors are now fixed when a joint is added. | P1 |
| ~~P3~~ | ~~`applyForce(_:at:)`, `applyImpulse(_:at:)`, torque from off-centre contacts~~ | **Done**, verified on iOS/tvOS simulators: an off-center force or impulse turns the body by `r × F` with lengths in meters; bodies turn about their center of mass (an off-center shape swings its node around it); contacts touch at up to two clipped points and push at each, so a box landing on a corner turns flat and a sliding ball starts rolling. Recording it showed Apple simulates in steps of 1/120 of a second whatever the frame rate, moving at most 300 points and turning at most π/2 a step; the port now does too, so scenes settle the same way at any frame rate. (Joints turn their bodies too since P5.) | P2 |
| ~~P4~~ | ~~`SKPhysicsBody(bodies:)`, `init(edgeChainFrom:)`, `init(edgeLoopFrom: path)`, `init(polygonFrom: path)`~~ | **Done**, verified on iOS/tvOS simulators: a compound collides with every part, sums their areas and takes the first body's density, restitution and friction; path bodies read only the first subpath; polygons may be concave; a full circle's path makes a circle body. Apple flattens other curves more coarsely than the port. | P2 |
| ~~P5~~ | ~~`SKPhysicsBody.charge`~~ (acted on since the electric and magnetic fields), ~~`SKPhysicsWorld.sampleFields(at:)`~~, ~~`SKRegion`~~, ~~remaining field kinds~~, ~~`SKPhysicsContact.collisionImpulse`~~, ~~joint limits/reaction forces~~, ~~texture-driven velocity field~~ | Already recorded; grouped here as one physics-completeness work item. **Field kinds and `sampleFields` done**, recorded on iOS/tvOS simulators (the sample app's `SKFieldKindsParityTests`): spring, electric, magnetic, vortex, noise, turbulence and custom fields, in newtons on a body's mass, with Apple's default falloffs (spring −1, electric and magnetic 1), its magnetic field switched on by any nonzero charge, its vortex accelerating at `strength / mass²` and cut off below `|strength × mass|` of 2⁻¹⁵, and its custom field's evaluator given the body turned by the field's rotation and the world's running time. Linear fields now turn with the field node. Noise and turbulence use this port's own noise. `sampleFields` sums the forces on a 1 kg unit charge at rest. **The texture-driven velocity field done** (`velocityField(texture)`), recorded on iOS/tvOS simulators (the sample app's `SKTextureVelocityFieldParityTests`): the texture is a lookup table indexed by the body's own velocity at the start of the step, turned by the field's rotation — column `width / 2 + v.x × width`, row `height / 2 + v.y × height` from the top, in meters per second, truncated towards zero — and a velocity outside it stops the body. A texel's red and green bytes `c` are `(c − 127) / 127` m/s times alpha over 255, and the velocity set is that times `(strength × √\|xScale × yScale\| / d^falloff)²`, with no gravity added. `texture` reads back `null` on velocity fields, and a copy of a texture field sets no velocity, as on Apple. **`SKRegion` done**, with `SKFieldNode.region` and `isExclusive`, recorded on iOS/tvOS simulators (the sample app's `SKRegionParityTests`): circles contain their edge and contain everything at a radius of 0 or less, rectangles leave out their edges, paths fill by the even-odd rule; a field acts on a body whose center is in its region, in the field node's coordinates; an exclusive field shuts out every other field where it acts, and of several, the one that joined the scene first wins. Apple's `SKRegion.path` crashes when read, so it isn't provided. **`collisionImpulse` done**, recorded on iOS/tvOS simulators (the sample app's `SKCollisionImpulseParityTests`): the normal impulse at the first contact point, in kilograms times points per second, so a ball reports its mass times its change of speed and a box landing flat about half of it; friction doesn't count. A pair that doesn't collide reports `0`, where Apple's reports an unrelated number. **Joint limits and reaction forces done**, recorded on iOS/tvOS simulators (the sample app's `SKPhysicsJointParityTests`), with joints that turn their bodies: they are solved as Box2D 2.3's are, so a pinned box swings like a pendulum, a fixed joint welds and a sliding joint's axis turns with `bodyA`, and bodies a joint connects neither collide nor report contact. A pin's angle limits and a sliding joint's distance limits are measured from the bodies' placement when the joint is added; a body is stopped the step after it passes one and moved back to 2° or 0.675 points past it. A pin's `frictionTorque` is a motor's torque in newton-meters, driving at the new `rotationSpeed`. `reactionForce`/`reactionTorque` are the impulses the joint gave `bodyB` in the last 1/120-second step, in kilograms times meters (or square meters) per second; a pin's torque counts only its limits. The port reproduces Apple's recorded motion to within a thousandth of a point. | P3 |
| ~~P6~~ | ~~`SKFieldNode` default `falloff` per field kind~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKFieldParityTests`): `radialGravityField` starts with a falloff of 2 and the other implemented kinds with 0; every field's `minimumRadius` starts at `0.0045776367` points. Recording it also showed the gravity fields' units: a field accelerates at `strength` m/s² (150 points/s²) divided by the distance in meters, never less than `minimumRadius`, raised to `falloff` — for linear fields too, whose vector isn't normalized. The port had used points rather than meters, ignored falloff on linear fields and normalized their vector; fixed. | P2 |
| ~~P7~~ | ~~`dragField()` response~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKFieldParityTests`): Apple's drag is a force of `strength` newtons per (meter per second) squared against the whole velocity, divided by the body's mass and weakened by `falloff`, integrated explicitly every 1/120 s. That explains both the non-linear slowing and the jump to the speed cap: a strong enough drag overshoots and reverses the body faster each substep. The port now does the same for physics bodies; particles keep a plain `−strength × velocity`. | P3 |
| ~~P8~~ | ~~Physics bodies under scale~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKPhysicsScaleParityTests`): collisions, contacts and queries agree with the outline. A body follows only the changes to its node's own scale since it was attached (to that node, including a copy or a node it was moved to), its ancestors' scale in full, and a circle under a non-uniform scale gets the radius `r·√((sx² + sy²)/2)`. The port now does the same. | P3 |
| ~~P9~~ | ~~Field nodes under scale~~ | **Done**, recorded on iOS/tvOS simulators (the sample app's `SKFieldScaleParityTests`): with its parents' scales included, a field is `√\|xScale × yScale\|` times stronger, and measures the distance and direction it acts along on the body's offset divided by its scale — along the scene's axes for radial, spring, electric, magnetic, vortex and drag fields, after turning it by the field's rotation for noise, turbulence and custom fields. A linear field's vector isn't scaled, a custom field's force isn't multiplied, and a spring under a uniform scale is unchanged. Recording it also showed that a velocity field sets its vector in meters per second whatever its strength, falloff, rotation or scale, where the port had used the vector times `strength` in points per second, and that noise fields are sampled with the field's rotation; both fixed. | P3 |
| ~~P10~~ | ~~`SKPhysicsBody(texture:size:)`, `init(texture:alphaThreshold:size:)`~~ | **Done** as `SKPhysicsBody.texture(...)` factories returning `null` where Apple returns `nil`, recorded on iOS/tvOS simulators (the sample app's `SKPhysicsTextureBodyParityTests`): the strict alpha threshold and its default of about `0.05`, the one 8-connected shape found first from the bottom, filled holes, an outline about half a texel inside, and no body for tiny shapes. Apple's tracing is undocumented, so the outline is the port's own, within a texel of Apple's. Unblocks GKSKBridge's `obstacles(fromSpriteTextures:accuracy:)`, which reads the outline through `spriteTextureOutline(sprite, accuracy)`, an addition like `physicsBodyOutline`. | P2 |

### 2.7 Camera, constraints, particles, tile maps, transitions, audio

| # | Missing | Pri |
| --- | --- | --- |
| ~~C1~~ | ~~`SKCameraNode.containedNodeSet()`~~ — **Done**, verified on iOS/tvOS simulators. | P1 |
| ~~C2~~ | ~~`SKConstraint.referenceNode`; the point-based overloads `distance(_:to: CGPoint)`, `distance(_:to:in:)`, `orient(to: CGPoint, …)`, `orient(to:in:offset:)`~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKConstraintParityTests`): position and distance ranges are measured in the reference node's coordinates (the parent's by default), and a point target is in the parent's coordinates unless another node is given (`in` is renamed `node`, a Kotlin keyword). | P2 |
| ~~C3~~ | ~~`zRotation`/`orient` with a rotated `referenceNode`; distance with a `referenceNode` on its target~~ | **Recorded as a deviation.** On iOS/tvOS simulators (the sample app's `SKConstraintParityTests`), Apple's `zRotation` constraint with a reference node can move a node that's already within range: rotated 0.25 relative to the reference, inside a 0.2–0.3 range, it ends at the lower limit when its parent is rotated further than the reference. `orient` with a reference node rotated further than the parent settles at the offset's upper limit instead of the nearer one, and a distance constraint with a reference node gives a NaN position once the node sits on its target. None of this follows Apple's documented meaning of `referenceNode`, so the port keeps measuring `zRotation` relative to the reference node's rotation, ignores the reference node for `orient` and leaves a node on its target where it is. | P3 |
| ~~E1~~ | ~~`SKEmitterNode.particleAction`, `particleRenderOrder`; `targetNode` and the scale/alpha/rotation sequences (recorded)~~ — **Done**, recorded on iOS/tvOS simulators by pixel probes (the sample app's `SKEmitterParityTests`): `targetNode` keeps particles in the target's coordinates — motion and size ignore the emitter's rotation and scale, opacity is the target's; the alpha/scale/blend-factor sequences replace their value, range and speed, sampled by the fraction of a particle's lifetime (Apple has no public rotation sequence). Apple draws the newest particle on top in every `particleRenderOrder`, ignores `particleZPositionSpeed` and runs `particleAction` on no particle, so the port accepts those with no effect. Recording it also fixed four gaps: `emissionAngle` defaulted to `0` instead of `π/2`, `particleLifetime` to `1` instead of `0`, `particleColor` to opaque instead of transparent white, and the blend factor didn't mix the color's alpha. `SKEmitterNode.shader` landed with R4. | P2 |
| ~~E2~~ | ~~`SKKeyframeSequence.interpolationMode`, `repeatMode`, mutation (`addKeyframeValue`, `setKeyframeValue`, …)~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKKeyframeSequenceParityTests`): `spline` is a cubic Hermite curve, flat at the end keyframes, with each other tangent weighting the change on either side by the opposite side's time gap; `loop` wraps by the last keyframe's time; times are never sorted. A sequence is now given an `SKKeyframeInterpolator` when it's created (a spline mixes up to four keyframes, which the old two-value `interpolate` lambda couldn't express), so `sample(time)` takes only the time, as on Apple. | P2 |
| ~~M1~~ | ~~`SKTileMapNode.fill(with:)`, `mapSize`, `color`/`colorBlendFactor`/`blendMode`; `SKTileGroup.empty()`, `SKTileGroup(tileDefinition:)`; `SKTileDefinition.placementWeight`~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKTileMapParityTests`): `fill` never automaps and uses the first rule; Apple stores a tile map's `color`/`colorBlendFactor` but never draws them, while `blendMode` is drawn; placing `empty()` clears a cell; weights pick proportionally, evenly when all are `0`. Recording it also found that Apple's `enableAutomapping` defaults to `true` (here it was `false`) — fixed. | P2 |
| ~~M2~~ | ~~Automapping's rule choice~~ | **Recorded as a deviation.** On iOS/tvOS simulators Apple's automapping is a brush, not a per-tile match. With a rule for every mask, a tile takes the rule for its four edge neighbors and diagonals never count. With an Xcode adjacency group's 13 rules, placing one tile also paints its eight neighbors with the edge rules, and placing the group where it already shows changes nothing, so a block placed tile by tile comes out uneven. A tile no rule fits keeps its group but gets no definition. The port keeps its closest-mask matching over all eight neighbors. | P3 |
| ~~X1~~ | ~~`SKTransition.doorsOpenHorizontal/Vertical`, `doorsCloseHorizontal/Vertical`, `doorway` true geometry; `pausesIncomingScene`, `pausesOutgoingScene`~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKTransitionParityUITests`, reading screenshots part-way through): doors are scene halves moved by half the view, eased `3t² − 2t³`; `doorway`'s incoming scene comes forward from 0.42 of its size (its doors' perspective swing stays a 2D slide, X2); both pause flags default to `true`, pause their scene until the end, then un-pause it. Recording it also fixed two rendering bugs: transition clips ignored the viewport offset (so `doorway`'s panels never opened on screen), and layers drawn over another didn't paint their scene's background, so the scene beneath showed through. | P2 |
| ~~X2~~ | ~~`doorway` perspective, flip 3D, other transitions' timing~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKTransitionParityUITests`, reading screenshots of a view paused part-way through): every effect is timed by `3t² − 2t³` but `doorway`'s doors, which swing away linearly by 0.75π in perspective and darken; the flips turn the scene over in perspective, moving it back as they turn; `crossFade` fades the outgoing scene out over black as the incoming one fades in; `fade` goes through its color, which the port had ignored; `moveIn` comes in from the side its direction names, where the port had it the other way round. Transitions now composite scene images (R1). Recording it also showed that a paused view holds its transition, where the port's kept running; fixed. | P3 |
| ~~U1~~ | ~~`SKAudioNode.isPositional`, `SKScene.listener`~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKAudioPositionalParityTests`, measuring the scene's audio engine output): a sound fades with its distance from the listener's position in the scene (its own position if it isn't in the scene; the scene's origin without one) by Apple's inverse-distance model, `60 / d` with `d` clamped to 60–400 points, whatever the scene's anchor point; there's no panning and the listener's rotation changes nothing. `isPositional = false` changed nothing on the simulators; the port plays such a node unfaded, as Apple documents. | P3 |

### 2.8 Whole classes that are absent and unrecorded

| Class | Recommendation |
| --- | --- |
| ~~`SKSceneDelegate`~~, ~~`SKViewDelegate`~~ | ~~Add (S2)~~ done; ~~add `SKViewDelegate` (V5)~~ done |
| ~~`SKReachConstraints`~~ | ~~P3 (N5)~~ done |
| ~~`SKMutableTexture`~~ | ~~P3 (T3)~~ done |
| `SK3DNode`, `SKRenderer` | Record as out of scope (SceneKit / Metal) |
| ~~`SKTransformNode`~~ | Recorded as out of scope, then done: 3D rotation of a subtree, projected orthographically, recorded on iOS/tvOS simulators (the sample app's `SKTransformNodeParityTests`) — see `API_COMPATIBILITY.md`'s "3D transforms" |
| ~~`SKRegion`~~ (landed with P5), ~~`SKAttribute`/`SKAttributeValue`~~ (landed with R4), `SKVideoNode`, `SKReferenceNode` | Already recorded as out of scope |
| ~~`SKWarpGeometry`~~ | Recorded as out of scope, then done: grids on sprites and effect nodes and the warp actions, recorded on iOS/tvOS simulators (the sample app's `SKWarpGeometryParityTests`) — see `API_COMPATIBILITY.md`'s "Warping" |
| ~~`SKLightNode`~~ | Recorded as out of scope, then done: lighting, normal maps and shadows, recorded on iOS/tvOS simulators (the sample app's `SKLightNodeParityTests`) — see `API_COMPATIBILITY.md`'s "Lighting" |

### 2.9 Finding: `allowsTransparency` vs. the `GLSurfaceView` core (2026-11-15)

A host app tried to show a background drawn by its own UI (a Compose composable behind the
`SKView`) through a transparent scene, the way Apple's `SpriteView(scene:options: [.allowsTransparency])`
lets SwiftUI content show through. A prototype added `SKView.allowsTransparency` (an RGBA EGL
config, a premultiplied clear color, `PixelFormat.TRANSLUCENT`). It was **not merged**, because:

- A `GLSurfaceView` renders into its own surface, which the system composites either entirely
  **below** its window (the default: the window punches a hole where the view is, so anything the
  app draws behind the view is erased, and a transparent frame shows black) or entirely **above**
  it (`setZOrderOnTop(true)`, needed for the content behind to show through).
- Above the window, it covers everything else the app draws over it: on a phone emulator, a
  Material `AlertDialog` showed the board through it and a `DropdownMenu` didn't appear at all.
  Returning from the home screen also left textures black (compare B1). There is no z-order that
  is both "above what's behind the view" and "below what's in front of it".
- On Apple, `SKView` is an ordinary layer in Core Animation's tree, so the OS composites it in
  order with the views around it, transparency included. Android's equivalent path is a
  `TextureView` (rendered as part of the window), which would mean owning the render thread and
  EGL lifecycle instead of relying on `GLSurfaceView`'s.

**Decision (the maintainers, 2026-11-15): keep `GLSurfaceView`.** Its render-thread/EGL lifecycle
and its fit with the rest of the Android stack are worth more than lifting this limitation. Hosts
that need a background behind the board should draw it **inside the scene** (e.g. a full-scene
sprite below the content) — no transparency needed. Revisit only if a `TextureView` core is wanted
for other reasons (e.g. drawing app UI over the scene in the same window).

**Follow-up (same day):** API parity stays a goal, so `SKView.allowsTransparency` (and the matching
`allowsTransparency` parameter of the Compose `SKView`) was implemented anyway, default `false` as on
Apple, with the limitation above stated in its KDoc and in `API_COMPATIBILITY.md`. It works for a
view nothing is ever shown on top of. The `SKBlendMode.Alpha` blend now also accumulates the frame's
alpha in premultiplied form (`glBlendFuncSeparate`), which is required for correct translucency and
changes nothing visible on an opaque view.

### 2.10 Finding: `SKView` deadlocks on surface resize (2026-12-09)

A host app reported that toggling the system dark theme left its game screen black or gray and
unresponsive until the app was force-quit. A thread dump taken in the hung state showed two
threads each waiting for the other to finish:

- **UI thread:** in `GLSurfaceView.surfaceChanged`, inside `GLThread.onWindowResize`, waiting with
  no time limit for the render thread to finish drawing one frame at the new size.
- **Render thread:** in `eglSwapBuffers`, inside `BLASTBufferQueue::onFrameAvailable`, waiting for
  a sync that the UI thread has to complete.

Two things in that host app made it more likely, neither of them wrong in itself:

- When the `Activity` is recreated (as a theme change does), the new `SKView` is resized three to
  four times in quick succession (827 → 834 → 970 → 904 px) as the window insets
  (`WindowInsets.safeDrawing`) the surrounding UI pads around settle.
- The scene regenerates large procedural textures on the render thread at every size change, so
  each resize keeps the render thread busy longer, widening the window for the deadlock.

The wait that never ends is in AOSP's `GLSurfaceView`, not in this library: `SKView`'s own
`onSurfaceChanged` only updates the viewport and the scene size. `GLSurfaceView`'s render thread
(`GLThread`) is private, so a subclass such as `SKView` has no way to change how
`surfaceChanged` waits for it.

**Options considered:**

- **(a) Copy AOSP's `GLSurfaceView` into this library and give the resize wait a time limit.**
  Smallest change, but a time limit only bounds the stall: every resize can still block the UI
  thread for up to the limit, and several resizes in a row add up toward an ANR. It also brings
  about 2,000 lines of Apache 2.0 code (with its license notices) into this MIT-licensed library,
  and leaves it tracking AOSP's changes to that file.
- **(b) Own the render thread and the EGL lifecycle in `SKView`.** The UI thread only hands the new
  size to the render thread and returns, never waiting for a frame; a redraw request is answered
  asynchronously (`SurfaceHolder.Callback2.surfaceRedrawNeededAsync`). This removes the cycle
  rather than bounding it. It also means `SKView` must handle EGL context loss, pause/resume,
  surface destruction and re-creation, the `runOnGLThread` queue, and frame pacing itself — all of
  which `GLSurfaceView` provides today — and `SKView` would no longer be a `GLSurfaceView`
  subclass, which host apps can see.

**Recommendation: (b).** Owning the render thread is also what section 2.9 found a `TextureView`
core would need, so it reopens that decision: once `SKView` owns its render thread, a
`TextureView`-backed view becomes possible, lifting the `allowsTransparency` limitation. The
choice between (a) and (b), and so whether to revisit section 2.9's decision to keep
`GLSurfaceView`, is the maintainers' to make.

Until a fix lands, a host app can make the deadlock less likely (though not impossible) by not
regenerating expensive resources on the render thread at every size change — for example, only
once the size has settled.

## 3. Renderer infrastructure that gates the P3 items

Several recorded deviations share two missing renderer capabilities. Building them once unblocks
the whole group, so they are tracked as infrastructure rather than per-API work.

| # | Capability | Unblocks |
| --- | --- | --- |
| ~~R1~~ | ~~Offscreen framebuffer (render a subtree to a texture)~~ — **Done.** **The framebuffer and subtree rendering exist** (`SKOffscreenFramebuffer`, used by `SKView.texture`), and **effect nodes draw through them**: recorded on iOS/tvOS simulators (the sample app's `SKEffectNodeParityTests`), an `SKEffectNode` with `shouldEnableEffects` draws its children as one image across its accumulated frame with its alpha, `blendMode` and `shader`, and `SKScene` is now one, its image starting from its background. Recording it also showed that `shouldRasterize` has no visible effect (Apple redraws on any change) and that `calculateAccumulatedFrame` leaves out frames without an area; fixed. Transitions composite images of their scenes too (X2). `SKShapeNode.glowWidth` turned out to need none: recorded on iOS/tvOS simulators (the sample app's `SKShapeNodeStyleParityTests`), Apple's glow is no blur but the antialiased outline's fade stretched `glowWidth` further out, so it is drawn in the outline's own mesh. Recording it also showed that butt and square ends stop sharply rather than fading, and that the fade inside a turn ends the fade's width past the core's corner along the bisector; fixed. | ~~`SKView.texture(from:)`~~, ~~true transition compositing (cross-fade of two live scenes, real flips/doors)~~, ~~`SKEffectNode.shouldRasterize`, a shader pass on `SKEffectNode`/`SKScene` (`SKScene.shader`)~~, ~~`SKShapeNode.glowWidth`~~ |
| ~~R2~~ | ~~Stencil or alpha-mask clipping~~ — **Done** as an alpha mask, recorded on iOS/tvOS simulators (the sample app's `SKCropNodeParityTests`): the mask is drawn as coverage into an offscreen framebuffer (a sprite wholly where its alpha reaches 0.05, a shape by its alpha), which the crop node's children are multiplied by per pixel. Recording it also showed that a crop node without a mask crops nothing, a mask that's also a child is drawn as content too, the children draw at the crop node's place in the order, and the crop node's own alpha doesn't apply to them; all fixed. | ~~`SKCropNode` per-pixel masking~~ |
| ~~R3~~ | ~~Per-pixel colorize in the default fragment shader~~ — **Done** without one, recorded on iOS/tvOS simulators (the sample app's `SKSpriteBlendParityTests`): Apple composites premultiplied colors, each blend mode one fixed blend, and its tint is the same multiply for every pixel, so a per-node vertex color gives it exactly. Moving the renderer to premultiplied color fixed partially transparent texels drawing too dark and four modes' handling of a translucent node, and added `multiplyX2`/`multiplyAlpha`. | ~~Exact `colorBlendFactor` on partially transparent textures, `SKBlendMode.multiplyX2`/`multiplyAlpha`~~ |
| ~~R4~~ | ~~Shader on more node types + Apple's built-in symbols (`u_time`, `v_tex_coord`, `u_texture`, `SKDefaultShading()`)~~ — **Done**, recorded on iOS/tvOS simulators (the sample app's `SKShaderParityTests`): a custom shader's source is put after declarations of Apple's built-in symbols (`u_texture`, `v_tex_coord`, `v_color_mix`, `u_time`, `u_path_length`, `v_path_distance`, `SKDefaultShading()`) and of its uniforms and attributes, so Apple's source compiles unchanged. Textures are uploaded bottom row first, so `v_tex_coord` (and a texture sampled by its own coordinates) has Apple's orientation; a stroke's path distance is measured per triangle along its contour. Recording it also showed that Apple's shaders needn't declare their uniforms, and that `SKScene.shader` applies only with `shouldEnableEffects` set, to the whole scene: landed with R1's effect nodes. | ~~`SKShapeNode.fillShader`/`strokeShader`, `SKEmitterNode.shader`, `SKAttribute`, ported shader source working unchanged~~; `SKScene.shader` landed with R1 |

## 4. Proposed work order

Each step is one `feature/*` branch and PR against `develop`, with the matching
`API_COMPATIBILITY.md` update in the same PR.

1. **Docs and bugs first** — B3, B4 (documentation), then B1 (investigate and fix), B2 + V1.
2. **Input parity** — I1 (`presses*`), I3 (point queries), I4 (coordinate conversion).
3. ~~**Lifecycle** — S1 (`sceneDidLoad`), S2.~~ Done.
4. ~~**Everyday API, batch 1** — H1 (shape initializers), N1, N2, A1–A4, A8, T5, C1.~~ Done,
   plus two Apple-parity fixes it surfaced: `SKSpriteNode.size` includes the scale, and
   `scaleBy` multiplies.
5. ~~**Everyday API, batch 2** — T1 (named textures), T4 (`centerRect`), L2, N3 + A5, V2.~~
   Done.
6. ~~**Physics queries** — P1, P2.~~ Done, plus the physics-units fix it surfaced.
7. **Second tier** — the P2 rows above, driven by what host apps actually hit.
8. **Renderer infrastructure** — R1–R4, then the P3 rows they unblock.
9. **`SKView` render thread** — B5: once the maintainers choose between section 2.10's options,
   fix the resize deadlock; with option (b), revisit section 2.9 in the same work.

Steps 1–2 are what a host app adding Android TV support touches; steps 3–6 are what any
ordinary SpriteKit port will reach for next.

## 5. Suggested changes to recorded scope decisions

- ~~`SKAction.run(_:onChildWithName:)` is implemented but still listed under ROADMAP's "Explicitly
  Out of Scope"; remove it from that list.~~ Done.
- ~~`SKNode.copy()`: revisit the blanket "no `NSCopying`" rule for nodes specifically (N4).~~ Done:
  nodes have `copy()`; the general rule stays.
- ~~Add `SKTransformNode`, `SK3DNode`, `SKRenderer`, `SKMutableTexture`, `SKReachConstraints` to
  `API_COMPATIBILITY.md`'s "Not implemented" list so that their absence is at least recorded.~~
  Done.

## 6. Keeping this from recurring

The gaps above accumulated because phases were scoped by *class* ("`SKShapeNode` done") while
parity was only ever checked for the members a host app happened to use.

- When a phase or PR declares a class done, diff its public members against Apple's documentation
  page for that class and record every omission in `API_COMPATIBILITY.md`, even trivial ones.
- When a host app finds a gap, check the sibling members of the same class in the same PR.
- Update this file as items land (strike the row, link the PR); delete it once sections 1–2 are
  empty and everything left lives in `API_COMPATIBILITY.md`.
