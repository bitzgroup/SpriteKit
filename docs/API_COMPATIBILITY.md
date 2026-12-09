# API Compatibility Notes

This library mirrors Apple's [SpriteKit](https://developer.apple.com/documentation/spritekit) API
and behavior, but is written in idiomatic Kotlin rather than a literal Obj-C/Swift-to-Kotlin
transliteration (see `docs/ROADMAP.md`'s "Design Principles" section). This document is a quick
reference, organized by subsystem, for developers who already know Apple's SpriteKit and want to
know exactly where — and why — this library's shape differs. It does not restate behavior that
matches Apple's docs; only intentional deviations, omissions, and additions are listed.

Per-subsystem sections below are filled in as each `docs/ROADMAP.md` phase lands. Two deviation
categories recur throughout and are called out once here rather than per item:

- **Contract-conformant, not bit-identical.** Several SpriteKit subsystems (physics, particle
  emission, noise-driven fields) are not documented by Apple beyond their observable contract.
  Where noted, this library implements a standard/reference algorithm that satisfies the same
  contract, but its output is not guaranteed to match Apple's internal implementation bit-for-bit —
  the same framing [GameplayKit for Android](https://github.com/bitzgroup/GameplayKit) uses for its
  own undocumented-internals cases (steering behaviors, noise, the Gaussian sampler).
- **No Foundation/Obj-C runtime equivalents.** Kotlin has no `NSPredicate`, `NSCopying`,
  `NSCoding`, or Core Graphics/Core Image types. Every place SpriteKit's API surface depends on one
  of these is called out below with its Kotlin/Android replacement.

## General conventions

- **Nullability** uses Kotlin's `?` type system throughout, not Optional-as-comment.
- **Durations.** Where SpriteKit's API takes an elapsed/relative time interval (e.g.
  `SKAction.wait(forDuration:)`), this library uses `kotlin.time.Duration` rather than a raw
  `Double` of seconds, to prevent unit-confusion bugs. This includes `SKScene.update`, which is
  shaped differently from Apple's — see "Scene graph" below.
- **No SIMD/Core Graphics vector or path types.** `CGPoint`/`CGVector`/`CGSize` map to plain
  Kotlin data classes or existing Android types where one already fits (e.g. `android.graphics.Path`
  for `SKShapeNode`'s `path`, rather than introducing a parallel path type).
- **No `NSPredicate`/`NSCopying`/`NSCoding` equivalents.** Anywhere SpriteKit's API would take one
  of these, this library takes a plain Kotlin lambda or Kotlin-native replacement instead — same
  approach as GameplayKit's `GKRule`/`GKGameModel.copy()`. The one exception is nodes: `SKNode`
  and every node class have an explicit `copy()` (see "Scene graph").
- **Property syntax over getter/setter methods**, named/default arguments, data/sealed classes, and
  extension functions are used where they fit naturally; class/member names still follow
  SpriteKit's naming (`SKNode`, `SKAction`, `SKPhysicsBody`, ...) for discoverability.
- **Threading.** SpriteKit assumes all scene-graph access happens on Apple's single main thread;
  this library confines the same access to a dedicated render thread it owns instead, with new
  (Apple has no equivalent) bridge utilities for coordinating with the UI thread. See
  `docs/ARCHITECTURE.md` for the full design — this is one of two subsystems (with `SKView`
  hosting, below) that isn't a reshaping of an existing Apple API, since there's nothing on Apple's
  side to mirror.
- **`SKView` has two forms: a `View` core and a `@Composable` wrapper.** Apple's `SKView` is a
  single `UIView`/`NSView` subclass. This library's `SKView` core (`:spritekit`) is a
  `GLSurfaceView` subclass usable directly in XML/View apps with zero third-party dependencies; a
  separate `:spritekit-compose` module wraps it in a `@Composable` (via `AndroidView`) as the
  documented, recommended way to use it, since Jetpack Compose — not the classic `View` system —
  is where Android's UI toolkit investment goes now. Compose and the `View` system are officially
  interoperable (`AndroidView`/`ComposeView`), so this is additive, not a fork of the API surface.
  See `docs/ARCHITECTURE.md`'s "Hosting: a View core, a Compose wrapper" section.

- **`SKView.allowsTransparency` puts the view above everything else in its window.** It's
  implemented (default `false`, as on Apple; also an `allowsTransparency` parameter on the Compose
  `SKView`), but a `GLSurfaceView`'s surface can only be composited entirely below its window (where
  nothing behind the view can show through) or entirely above it. Transparency needs the latter
  (`setZOrderOnTop`), so a transparent `SKView` is drawn over dialogs, popup menus and any other UI
  the app shows over it — on Apple, `SKView` is an ordinary layer and none of this applies. Use it only
  for a view nothing is shown on top of; to put a background behind a scene, draw it inside the scene.
  It must be set before the view is attached to a window. See `docs/PARITY_GAP_PLAN.md` section 2.9.

## Scene graph (`SKNode`, `SKScene`)

- **`SKNode.copy()` is an `open fun` each node class overrides**, returning its own type, rather
  than `NSCopying`. What it copies follows Apple's, as recorded on iOS/tvOS simulators: a deep copy
  of the subtree with no parent; a new physics body (same settings and velocity) and a new
  `userData` map holding the same values; constraints, textures and shaders shared; running
  actions copied under their keys, starting over; a copied scene's camera and a crop node's mask
  that is also a descendant pointing at their copies; a scene's delegate and contact delegate not
  copied. An emitter's copy starts with no particles; a tile map's keeps its tiles. Apple archives
  the node through `NSCoding`, which keeps a subclass's class but drops its own stored
  properties; here **a subclass of your own is copied as the nearest library class unless it
  overrides `copy()`**, which it does with `copyInto(MyNode())`, copying its own properties after —
  so, unlike on Apple, it can keep them. A subclass that overrides `copyState` should check the
  target's type, since a subclass of it that doesn't override `copy()` hands it a superclass instance.

- **`convertTo`/`convertFrom` instead of `convert(_:to:)`/`convert(_:from:)`.** Swift argument
  labels aren't significant for Kotlin overload resolution, so both would collide as a single
  `convert(point: Vector2, node: SKNode): Vector2` overload — the same problem, and the same
  rename pattern, as GameplayKit-for-Android's `GKGraphNode.pathFrom`/`pathTo` (renamed from
  `findPath(from:)`/`findPath(to:)`).
- **Node search (`childNode`, `enumerateChildNodes`, `node[name]`) uses Apple's full search
  syntax** (since 0.4.0; before that, only an exact name among direct children): `/` and `//`
  steps, a leading `/` or `//` to start at the tree's root, `*` and `[a-z]` patterns, `.` and
  `..`. Apple's undocumented details are matched as recorded on iOS/tvOS simulators: `//` lists
  each node's matching children before searching deeper; the root's own name is never matched;
  `*` matches unnamed nodes; an empty search string throws, as Apple raises. Apple's
  `subscript(_:)` is the `get` operator. `enumerateChildNodes` drops the
  `UnsafeMutablePointer<ObjCBool>` "stop" out-parameter (no Kotlin equivalent); the callback is a
  plain `(SKNode) -> Unit`, and a `for` loop over `node[name]` with `break` stops early.
- **`Vector2` stands in for `CGPoint`, `CGVector`, and `CGSize`** (position vs. velocity/force/
  gravity vs. size in Apple's API) — one Kotlin type covers every role, since the split is a Core
  Graphics/Objective-C legacy this port doesn't need. A size-valued `Vector2` (e.g.
  `SKScene.size`) also exposes `width`/`height`, so `size.width` reads exactly as on Apple.
- **`Rect` stands in for `CGRect`**, returned by `calculateAccumulatedFrame()` — a plain Kotlin
  value type, not `android.graphics.RectF` (see `docs/ROADMAP.md`'s
  "Phase 2 — Scene Graph Core" section for why). It's
  edge-based (`left`/`top`/`right`/`bottom`) rather than origin-plus-size, but exposes
  `width`/`height` so `frame.height` reads exactly as on Apple.
- **`frame` and `calculateAccumulatedFrame()` apply a node's own position, scale and rotation
  even when it has no parent**, as Apple's do (since 0.5.0, verified on iOS/tvOS simulators).
  Before that, a parentless node's frame was in its own local space.
- **`calculateAccumulatedFrame()` leaves out frames without an area**, as Apple's does (since
  0.5.0, recorded on iOS/tvOS simulators by the sample app's `SKEffectNodeParityTests`): a plain
  node's own position, and empty children's, aren't part of the box around its content; with no
  area anywhere it's a zero-size rect at the node's position. Hidden descendants count. Before
  that, a plain node's position was always part of its accumulated frame.
- **`SKView.texture(node)` and `texture(node, crop)`** are Apple's `texture(from:)` and
  `texture(from:crop:)` (since 0.5.0, recorded on iOS/tvOS simulators): the node and its
  descendants are drawn into an offscreen framebuffer covering its accumulated frame (or `crop`,
  in its parent's space), with its own transform and alpha but not its ancestors', and read back
  into a new texture. A scene covers its whole size over its background color; a hidden node
  gives a transparent texture; a node with nothing to cover gives `null`. Two differences:
  - The texture has one texel per unit of the node's parent's space, so its `size()` (its pixel
    size, as for any `SKTexture`) is the frame's size rounded up to whole units. Apple renders at
    the screen's scale and reports the frame's exact size.
  - It draws on the GPU, so it must be called on the render thread (scene code, or inside
    `runOnGLThread`); elsewhere it throws `IllegalStateException`. On Apple, scene code and UI
    code share the main thread.
- **`SKScene.scaleMode` `.aspectFit`/`.aspectFill` always center the scaled scene within the
  view, independent of `anchorPoint`** — `anchorPoint` only changes which local coordinate a node
  must use to sit at a given point of that (fixed, centered) rect, never where the rect itself
  renders. Verified against Apple's real `SKScene`/`SKView` on an iOS Simulator (default
  `anchorPoint` `(0, 0)`, `.aspectFit`, and swept against `(0.5, 0.5)`/`(1, 1)` too): the extra
  space `.aspectFit`/`.aspectFill` reveal or crop beyond `sceneSize` on the non-constraining axis
  always splits evenly, whichever `anchorPoint` is set. (Originally implemented as a plain
  `anchorPoint`-scaled offset into the letterboxed/cropped rect — correct for `.fill`/
  `.resizeFill`, where there's no such extra space, but wrong for `.aspectFit`/`.aspectFill`,
  which put *all* of it on the max-coordinate side for the default `anchorPoint (0, 0)`.
  `bitzgroup/tic-tac-toe`'s Android build visibly sat lower on screen than its iOS twin because of
  this — found comparing screenshots of the two apps, not from a written spec.)
- **`anchorPoint` is a no-op whenever `SKScene.camera` is set** — every render command and touch
  coordinate is already expressed relative to the camera (camera-relative `(0, 0)` *is* the
  camera's own position), so the projection is always centered on that reference point instead,
  regardless of `anchorPoint`. Verified against Apple's real `SKScene`/`SKCameraNode` on an iOS
  Simulator: a camera's position renders at the center of the view no matter what `anchorPoint` is
  set to (swept `(0, 0)`/`(0.5, 0.5)`/`(1, 1)`, pixel-identical each time) — unlike the no-camera
  case just above, where `anchorPoint` only relabels the still-centered rect's own coordinates,
  this makes it disappear from the equation entirely once a camera is active. `SKCameraNode
  .containsNode`'s viewport approximation follows the same rule. (Found building a downstream hex-
  grid wargame: with the default `anchorPoint (0, 0)` and a camera panned to frame the board, the
  board rendered pushed into one corner of the view instead of centered on the camera.)
- **`SKSceneScaleMode.ResizeFill` sizes the scene in density-independent pixels.** The presenting
  `SKView` keeps `SKScene.size` equal to its own size in dp — this library's stand-in for Apple's
  points, so one scene point covers about the same physical size on both platforms — and calls
  `didChangeSize(_:)` whenever it changes. As on Apple, the resize happens *after* `didMove(view)`,
  so `size` may still be the scene's initial size inside `didMove`. (Before 0.3.0, `.resizeFill` was
  rendered exactly like `.fill` — the declared size stretched to the view — and the scene was never
  resized.)
- **`didMove(view)`/`willMove(view)` instead of `didMove(to:)`/`willMove(from:)`** — Kotlin can't
  overload on argument labels alone, so each callback keeps its own name and a plain `view`
  parameter. Both run on the render thread, from `SKView.presentScene`.
- **`SKScene.sceneDidLoad()` runs on first presentation, not in the initializer.** Apple calls it
  once from inside the scene's initializer (verified on iOS/tvOS simulators: the size is already
  set, and presenting again or resizing never calls it again). A Kotlin superclass constructor
  can't safely call an override before the subclass's own properties are initialized, so here it
  runs once on the render thread, right before the first `didMove(view)` — a scene that's never
  presented never gets it. Presenting again or resizing doesn't call it again, as on Apple.
- **`SKScene.delegate` / `SKSceneDelegate`** match Apple's per-method replacement (verified on
  iOS/tvOS simulators): each frame step calls the delegate's method *instead of* the scene's own,
  and a step the delegate doesn't implement still reaches the scene's override. Apple's optional
  protocol methods become interface methods whose default bodies forward to the scene, so an
  override that calls `super` runs the scene's callback too. `update(deltaTime, scene)` passes the
  elapsed time like `SKScene.update` (see below). The delegate is held strongly, where Apple's is
  `weak`: the JVM collects reference cycles, and a weak reference would let an otherwise
  unreferenced `object :` delegate be collected and silently stop being called.
- **`SKScene.update(deltaTime: Duration)` instead of `update(_ currentTime: TimeInterval)`.**
  Apple passes an *absolute* timestamp and leaves every scene to subtract the previous frame's
  value itself; this library passes the time elapsed since the previous frame directly, as a
  `Duration`. Ported code that computes `currentTime - lastUpdateTime` drops that bookkeeping and
  uses `deltaTime` as is. The first frame after the GL surface is (re)created gets a zero
  `deltaTime`; deltas are not otherwise clamped.
- **`SKNode.isPaused`** behaves like Apple's: a paused node's whole subtree is skipped by action
  evaluation, constraint application, physics, particle emission, tile-map animation and audio
  stepping, and still renders. A paused `SKScene` additionally gets no `update`/`did…` callbacks.
- **`SKView.isPaused` and `SKView.scene`** match Apple's (behavior verified on an iOS simulator):
  setting `view.isPaused` sets the presented scene's `isPaused` to the same value, and while the
  view is paused nothing in the scene runs whatever the scene's own `isPaused` says.
  `presentScene(scene)` un-pauses both the incoming scene and the view itself, as Apple's does;
  `presentScene(scene, transition)` leaves a paused view paused, and pauses the scenes as the
  transition's `pausesIncomingScene`/`pausesOutgoingScene` say (see "Transitions" below).
  `SKView.onResume()` (the Android counterpart of returning to the foreground) un-pauses the scene
  even if the app had paused it through `scene.isPaused` — Apple's `SKView` does the same — but
  leaves a paused *view* paused. `scene` is `null` until the first `presentScene` has taken effect
  on the render thread.
- **`SKViewDelegate.shouldRenderAtTime(view, time)`** is Apple's `view(_:shouldRenderAtTime:)`,
  renamed since Swift argument labels don't name Kotlin functions. As recorded on iOS/tvOS
  simulators, it is asked once a frame before `update` (never while the view is paused), and
  `false` skips the frame's `update`, actions and physics, the next frame that runs catching up on
  the skipped time. `time` is seconds on a monotonic clock; Apple passes the same value its
  `update(_:)` gets, which this library's `update(deltaTime)` has no counterpart for.
  **`shouldCullNonVisibleNodes` and `isAsynchronous`** default to `true` as on Apple and are
  accepted with no effect: culling only saves drawing work (this renderer draws every node), and
  `isAsynchronous` concerns Core Animation, which Android doesn't have.
- **`SKView` debug overlays** (`showsFPS`, `showsNodeCount`, `showsDrawCount`, `showsQuadCount`,
  `showsPhysics`) follow Apple's look as recorded on iOS/tvOS simulators: one statistics line at the
  bottom right, 5 points in from the right and 2 up from the bottom, in white 10-point monospaced
  text (Android's monospace font standing in for Menlo) over black at 30% opacity; physics outlines
  are hard-edged 1-pixel lines in opaque (0.4, 0.8, 0.8) above the scene. Differences: Apple's box
  hugs the glyphs' ink vertically, this one spans the font's ascent and descent; `draws` and `quads`
  count this renderer's OpenGL draw calls and triangle pairs, which batch and tessellate differently
  from Apple's Metal renderer, so they can read differently for the same scene; the frame rate is
  measured over half-second windows. **`showsFields` is accepted but draws nothing**: Apple's field
  visualization draws broken on iOS/tvOS simulators (a few lines at the scene's origin, wherever
  the field is), so there was no behavior to record and mirror.
- **`SKView.preferredFramesPerSecond`** defaults to 60 and reads back whatever was set, as Apple's
  does. The view runs at a whole fraction of the display's refresh rate (60, 30, 20, 15, ... at
  60 Hz), the one nearest the requested rate, the higher on a tie; a negative rate or one at or
  above the display's runs every refresh, and 0 runs once a second. On iOS/tvOS simulators at 60 Hz
  that matches Apple's choice for every rate from 11 to 60 except two: Apple runs 24 and 45 at 30,
  where this library runs 24 at 20 and 45 at 60. Apple's rule isn't documented and no simple rule
  fits all fifty. The display rate is rounded to whole hertz first, so 59.94 Hz counts as 60. **On a
  90/120 Hz display the default caps the view at 60 frames a second** — as on Apple, but unlike
  before this property existed, when the view drew every refresh; set a higher value to keep that.
  Below the display's rate the view stops rendering continuously and draws on request from a
  `Choreographer` callback every few refreshes.

- **`SKNode.nodes(point)`/`atPoint(point)`** are Apple's `nodes(at:)`/`atPoint(_:)` with the
  argument label dropped, and are top-level extension functions rather than members (call sites
  read the same). `frame` and `contains(_:)` are members. Semantics match Apple's, probed on
  macOS: `contains` tests the accumulated frame with `CGRect`'s half-open edges, while
  `nodes`/`atPoint` test it with all four edges inclusive; hidden and `alpha == 0` subtrees are
  skipped; results are frontmost first; `atPoint` falls back to the receiver.
- **View ↔ scene conversion** — Apple's `SKScene.convertPoint(fromView:)`/`convertPoint(toView:)`
  and `SKView.convert(_:to:)`/`convert(_:from:)` — are `convertPointFromView`/`convertPointToView`
  and `SKView.convertTo`/`convertFrom` (Kotlin can't overload on argument labels). View
  coordinates are Android view **pixels**, origin top-left, y-down, where Apple's are UIKit points.
- **Child-list API** — `insertChild(node, index)`, `removeChildren(nodes)`,
  `inParentHierarchy(parent)` and `moveToParent(parent)` (Apple's `insertChild(_:at:)`,
  `removeChildren(in:)`, `inParentHierarchy(_:)`, `move(toParent:)`; `moveToParent` because Kotlin
  can't take the `toParent:` label) match Apple's, verified on iOS/tvOS simulators:
  `insertChild` throws `IndexOutOfBoundsException` past the end, as Apple raises; `removeChildren`
  ignores nodes that aren't children; `inParentHierarchy` is `false` for the node itself;
  `moveToParent` keeps only the **position** in place — `zRotation` and the scale keep their local
  values — and carries it through every ancestor's transform on both sides, each tree's topmost
  node's own included.
- **`SKNode.speed`** multiplies how fast a node's actions run and, as on Apple, is inherited: a
  node's actions run at the product of its own and every ancestor's speed. `0` stops them while
  leaving them attached. A negative speed stops them too.

## Textures & sprites (`SKTexture`, `SKTextureAtlas`, `SKSpriteNode`)

- **`SKTextureAtlas` packs at runtime** rather than through Apple's build-time
  (Xcode-integrated) atlas compiler — there is no equivalent Android build step to hook into. It
  uses a classic shelf/next-fit bin-packing algorithm (simple, not space-optimal), with a
  one-pixel border of repeated edge pixels around each image so a stretched texture keeps clean
  edges, as Apple's do; Apple's own packing algorithm isn't documented, so the layout (and so each
  texture's `textureRect`) differs. Three ways in:
  - `SKTextureAtlas(named = "Sprites")` reads the images in the host app's
    `assets/Sprites.atlas/` folder (`.png`, `.jpg`, `.jpeg`, `.webp`; the `.atlas` extension may
    be given or left out). As on Apple (verified on iOS/tvOS simulators), `textureNames` keep their
    extensions (`"hero.png"`), and `textureNamed` finds a texture with or without one. A missing
    folder gives an empty atlas with a logged warning. No `@2x`/`@3x` variants, no `.spriteatlas`
    asset-catalog folders, and no trimming of transparent edges: every image is packed at its
    pixel size.
  - `SKTextureAtlas(dictionary = …)` keys are kept as given. Values may be a `Bitmap`, a `File`, a
    `Uri` (opened through the `ContentResolver`) or a `String` path — Apple takes an image, a path
    or a URL; a relative path is read from `assets/` here. Any other value type throws
    `IllegalArgumentException`.
  - `SKTextureAtlas.pack(images)` packs `Bitmap`s, with no Apple counterpart.
- **`SKTextureAtlas.textureNamed` returns the 128×128 missing-image placeholder for an unknown
  name**, as Apple's does, with a logged warning; before 0.5.0 it returned `null`.
- **Preloading** (`SKTexture.preload`, `SKTexture.preload(textures)`, `SKTextureAtlas.preload`,
  `preloadTextureAtlases`, `preloadTextureAtlasesNamed`) calls back on a background thread, as
  Apple's does, so hop back to the thread you need (`SKView.runOnGLThread` for scene work). Images
  are decoded when a texture or atlas is created and uploaded to the GPU the first time they're
  drawn, so only `preloadTextureAtlasesNamed` does real work first: it loads the atlases on that
  background thread. As on Apple, a missing atlas comes back empty rather than as an error.
- **`SKTexture(imageNamed:)`/`SKSpriteNode(imageNamed:)` read the host app's `assets/` folder**,
  the same stand-in for Apple's main bundle the audio API uses (see "Audio"). The extension may be
  left out (`"hero"` tries `.png`, `.jpg`, `.jpeg`, `.webp`), and a missing image gives Apple's
  128×128 placeholder (a red cross) plus a logged warning. The application `Context` this needs
  is captured at start-up by `SKBundleInitializer`, a no-data `ContentProvider` merged in from
  this library's manifest — so, as on Apple, textures can be loaded before any view exists. No
  `@2x`/`@3x` variants or asset catalogs: the file is used at its pixel size.
- **`SKSpriteNode.centerRect` takes a `Rect`** in unit texture space with Apple's bottom-left
  origin (`top` holds the lower edge, as for every `Rect`). Verified on iOS/tvOS simulators: the
  border keeps its texture size on screen whether the sprite grows through `size` or through its
  scale. When a sprite is smaller than its two borders, they shrink in proportion.
- **`SKTexture(rect:in:)`** doesn't compose nested sub-rects — `rect` is always interpreted
  relative to the passed-in texture's *underlying bitmap*, even if that texture is itself already
  a sub-rect. `SKTextureAtlas` (this constructor's only real use case in this library) never
  chains sub-rects, so this doesn't come up in practice.
- **Textures from raw pixel data** (`SKTexture(data, size)`, `SKTexture(data, size, flipped)`,
  `SKMutableTexture`) take Apple's layout, recorded on iOS/tvOS simulators: four bytes a pixel,
  premultiplied red, green, blue and alpha, the first row the bottom one (the top one when
  `flipped`). The bytes are used as they are, so a color brighter than its alpha allows adds that
  much, as on Apple. Apple's `data` is a `ByteArray` here. As on Apple,
  `SKTexture(data, size, rowLength, alignment)` ignores `rowLength` and `alignment` and reads the
  rows tightly packed. `SKMutableTexture` starts clear; `modifyPixelData` calls its block with a
  `ByteBuffer` of the pixels as last written and their length, before returning and on the
  calling thread, and the texture is uploaded again the next time it's drawn. Its
  `pixelFormat` initializer is left out: only the default format exists here.
- **Noise textures** (`SKTexture(noiseWithSmoothness, size, grayscale)`,
  `SKTexture(vectorNoiseWithSmoothness, size)`, since 0.5.0) share the structure of Apple's,
  recorded on iOS/tvOS simulators, **but their noise is this port's own**, so the pixels differ
  from Apple's (which are the same every time, but undocumented). As on Apple: the size is rounded
  to whole pixels; the same arguments give the same pixels; values span `14..240`; a grayscale
  texture has the same value in every channel, alpha included, while color and vector noise have
  four independent channels with red, green and blue each capped at alpha; and the smoothness,
  not clamped, sets how large the features are in pixels whatever the texture's size — about two
  pixels across at `0`, growing about fiftyfold per unit, every pixel independent below about
  `-0.2`, a small texture nearly flat past `1`. Apple's vector noise shows no tie to the gradient
  of its grayscale noise, so this one is just another color noise.
- **`SKTexture.usesMipmaps`** draws a shrunk texture from mipmaps, averaging its texels, with
  `filteringMode` `Linear` only. On Apple's iOS/tvOS simulators it changes nothing visible; this
  library follows Apple's documentation. Under OpenGL ES 2.0 without `GL_OES_texture_npot`, a
  texture whose sides aren't powers of two has no mipmaps.
- **`filteringMode` and `usesMipmaps` apply whenever they change**, after the texture has been
  drawn too, as on Apple. (Before 0.5.0, a texture kept the filtering it was first drawn with.)
- **`SKTexture.size()`** is the underlying `Bitmap`'s pixel dimensions (scaled by `textureRect`
  for a sub-region), the same as Apple reports for a texture made from a `CGImage` — an Android
  `Bitmap` carries no separate point/pixel scale factor the way a `UIImage` does. As on Apple,
  `SKSpriteNode(texture:)` sizes itself to that at construction, `SKEmitterNode.particleSize`
  defaults to `(0, 0)` meaning "use the texture's size", and `SKAction.animate`'s `resize: true`
  follows each frame's texture size.
- **Every `SKBlendMode` composites as Apple's does** (since 0.5.0, recorded on iOS/tvOS
  simulators), `multiplyX2` and `multiplyAlpha` included. Like Apple, the renderer works in
  premultiplied color: a node's color is premultiplied by its alpha, as Android's bitmaps (and so
  its textures) already are, and each mode is one fixed blend of that color S over what's beneath
  it, D: `alpha` is S + D·(1 − Sa), `add` S + D, `subtract` D − S·Sa, `multiply` S·D, `multiplyX2`
  2·S·D, `screen` S + D·(1 − S), `replace` S and `multiplyAlpha` S·D + D·(1 − Sa). (Before 0.5.0,
  a texture's partially transparent pixels were multiplied by their alpha twice and drew too
  dark, `multiply`/`screen`/`replace`/`subtract` treated a translucent node's color differently
  from Apple, and `multiplyX2`/`multiplyAlpha` were missing.)
- **`SKSpriteNode.size` includes the node's scale, as Apple's does** (verified on iOS/tvOS
  simulators): it reads as the unscaled size times `|xScale|`/`|yScale|`, and assigning it stores
  the value divided by them (ignored on an axis whose scale is `0`). The constructor's `size` is
  the unscaled size. (Before 0.4.0, `size` ignored the scale.) `scale(to)` is Apple's
  `scale(to:)`.
- **`SKSpriteNode.colorBlendFactor` tints each pixel as Apple's does** (verified on iOS/tvOS
  simulators, partially transparent textures included): a texel's unpremultiplied color and alpha
  are multiplied by `mix(1, color, colorBlendFactor)`. Since that's the same for every pixel of a
  node, the renderer computes it once per node as a vertex color rather than in the fragment
  shader.

## Shapes & labels (`SKShapeNode`, `SKLabelNode`)

- **`SKShapeNode.path`** is a plain `android.graphics.Path` — this library's `CGPath` stand-in,
  chosen because it already fits the role well (see the "reuse existing Android types" convention
  under "General conventions" above). Its points are interpreted directly as this node's local
  (y-up) coordinate space, the same as every other node's local geometry (e.g. `SKSpriteNode.size`)
  — no y-flip, since `Path` itself has no inherent "up" direction until something renders it, and
  this library never renders it via `Canvas`.
- **Fill triangulation** (`triangulateFill`) is classic ear-clipping: doesn't support holes, and
  stops early (returning whatever was triangulated so far) on self-intersecting input rather than
  producing garbage geometry. **Stroke triangulation** (`triangulateStroke`) builds a quad per
  segment plus join geometry at every corner (`lineJoin`: miter — falling back to bevel past
  `miterLimit`, as Core Graphics does — round, or bevel) and cap geometry at an open contour's ends
  (`lineCap`: butt, round, or square). Round caps/joins are polygonal (8 segments per half circle).
  Both are *contract-conformant, not bit-identical* with Apple's own (undocumented) shape
  rendering. (Joins were originally omitted, so polylines showed notches or gaps at their corners
  that Apple's default miter join doesn't have.)
- **`LineCap`/`LineJoin` stand in for `CGLineCap`/`CGLineJoin`** on `SKShapeNode.lineCap`/
  `lineJoin` — plain Kotlin enums rather than `android.graphics.Paint.Cap`/`Join`, for the same
  reason `Rect` stands in for `CGRect`: stroke geometry is built and unit-tested in pure Kotlin.
  Defaults match Apple's (`.butt`, `.miter`, `miterLimit` 10).
- **`SKShapeNode.circle(radius)`/`rect(size, cornerRadius)`/`ellipse(size)` instead of
  `SKShapeNode(circleOfRadius:)`/`SKShapeNode(rectOf:cornerRadius:)`/`SKShapeNode(ellipseOf:)`.**
  Companion factory functions rather than secondary constructors, since several Apple
  initializers differ only in argument label (`rectOf:` vs `ellipseOf:` both take one size), which
  Kotlin overload resolution can't tell apart. Each is centered on the node's origin, as on Apple.
  The rest of Apple's set follows the same pattern: `rect(rect, cornerRadius)` and `ellipseIn(rect)`
  (not centered), `path(path, centered)`, `points(points)` and `splinePoints(points)` (a `List`
  instead of a pointer and count). Their paths match Apple's element for element (verified on
  iOS/tvOS simulators), down to two quirks: `points` starts with a line from the first point to
  itself, and `splinePoints` — a Catmull-Rom spline drawn as cubic Béziers — starts with a
  zero-length curve from the first point to itself.
- **`SKShapeNode.glowWidth` glows the way Apple's does.** Recorded on iOS/tvOS simulators, Apple's
  glow is no blur: it is the antialiased outline's fade (see the next entry), still linear and in
  the stroke color, stretched `glowWidth` (in the node's own units, so it scales with the node)
  further out on each side — opaque 1.12 pixels inside the edge, clear 0.58 pixels plus
  `glowWidth` outside it. It covers the fill inside a closed outline, goes around round ends and
  the outer side of joins, and leaves butt and square ends sharp. Where the fade meets a turn,
  its clear edge is the fade's width past the core's corner along the bisector rather than a
  miter's reach, so inside a square's corners the fade is `√2` times steeper than outside, all
  along the edges. A hard-edged outline (`isAntialiased = false`) draws no glow, and its frame
  leaves it out; an antialiased outline's frame is widened by `glowWidth` on each side, as on
  Apple.
- **`SKShapeNode.isAntialiased` outlines are antialiased the way Apple's are** (since 0.5.0;
  before that every outline was drawn hard-edged). Recorded on iOS/tvOS simulators: each edge of
  an outline fades linearly over 1.7 screen pixels, from opaque 1.12 pixels inside the edge to
  clear 0.58 outside, around joins and round ends too (butt and square ends stop sharply); fills
  are never antialiased. The fade is built into the outline's geometry (a fringe with per-vertex
  alpha, no MSAA), sized in pixels at the
  node's own scale of `1` (one pixel being `1 / density` points, Apple's `1 / contentScaleFactor`)
  — so, as on Apple, scaling the node or the scene (its `scaleMode`) scales the fade with it, and a
  scene drawn smaller than its size draws nearly hard edges. Outlines thinner than about 2.4
  pixels are drawn fainter and that wide, approximating Apple's (whose thin-line profile differs
  by up to about 0.2 in alpha per pixel). A bevel join's fade is slightly steeper across the
  bevel than along the sides, and the fade inside a turn is steeper than outside it, as described
  for `glowWidth` above. `isAntialiased` also widens a drawn outline's frame by 0.85 points a
  side, as on Apple.
- **`SKShapeNode`'s frame includes a drawn outline**, as on Apple (since 0.5.0; before that it was
  the path's bounds only): when `lineWidth` is above `0` and `strokeColor` isn't fully
  transparent, the outline's segments and caps at `lineWidth` (plus, when antialiased,
  `2 × glowWidth` and the antialiasing padding) are added. Like Apple's, it leaves out sharp corners' miters. A round
  cap is counted as an exact half circle, where Apple's frame reaches about 13% further.
- **`SKShapeNode.lineWidth` defaults to `1`**, as on Apple (since 0.5.0; it was `0`, so an
  unstyled shape drew no outline). `blendMode` applies to both fill and outline, as on Apple.
- **`SKShapeNode.lineLength` is the path's real length.** Apple's iOS/tvOS simulators report `0`
  for every path, rendered or not, with or without a stroke shader; this library returns the
  documented value instead, measured on the flattened path.
- **`SKShapeNode.fillTexture`** is stretched across the bounding box of the shape's (flattened,
  triangulated) fill geometry and multiplied by `fillColor` — so, as on Apple, `fillColor` must be
  set to something visible (typically white) for the texture to show. Texture coordinates are
  derived per fill vertex from its position within that box, so the texture is clipped to the
  shape's own outline exactly where the fill triangulation is. **`strokeTexture` is not
  implemented** — the stroke is still a flat `strokeColor` ribbon.
- **`SKLabelNode`** renders glyphs via `android.graphics.Paint`/`Typeface` into a cached texture —
  there is no CoreText equivalent on Android.
- **`SKLabelNode.fontName` takes Apple-style names and maps them onto Android families.** A
  PostScript-style `-Style` suffix (`"Helvetica-Bold"`, `"HelveticaNeue-LightItalic"`,
  `"AvenirNext-SemiBold"`) is read as a weight and italic flag and applied to the family Android
  resolves via `Typeface.create`; Apple's monospaced families (`Menlo`, `Courier`, ...) map to
  `monospace`, and other Apple families Android doesn't ship fall back to the default sans-serif
  (Android's closest match for Helvetica). Android family names (`"sans-serif-medium"`) also work.
  Exact weights need API 28; below that, weights of 600 and up render bold. (Before 0.3.0 the whole
  name went to `Typeface.create(name, NORMAL)`, so `"Helvetica-Bold"` silently rendered regular.)
- **`SKLabelNode.attributedText` is a `CharSequence`, styled with Android spans** instead of an
  `NSAttributedString` and its attributes: `ForegroundColorSpan` for `.foregroundColor`,
  `AbsoluteSizeSpan` (its size read as points)/`RelativeSizeSpan`/`TypefaceSpan`/`StyleSpan` for
  `.font`, and so on. The label keeps an immutable snapshot (`SpannedString`), as Apple copies the
  string. Its behavior follows Apple's as recorded on iOS/tvOS simulators: while set, it alone is
  drawn and sized, ignoring `text`/`fontName`/`fontSize`/`fontColor` (even when empty); setting
  `text` doesn't clear it; unstyled text is 12-point Helvetica in black, an `NSAttributedString`'s
  defaults; `color`/`colorBlendFactor`, the multi-line settings and the alignment modes apply as
  they do to `text`. `SKLabelNode(attributedText)` leaves `text` empty, where Apple's is `nil`.
- **`SKLabelNode.blendMode` is accepted but has no effect**, as on Apple: recorded on iOS/tvOS
  simulators, a label alpha-blends whatever its `blendMode` (even when `colorBlendFactor` tints
  it). `color`/`colorBlendFactor` tint the text exactly as they tint a sprite's texture.
- **Multi-line labels (`numberOfLines`, `preferredMaxLayoutWidth`, `lineBreakMode`) are laid out
  by `android.text.StaticLayout`** (since 0.4.0; before that, labels were single-line only). The
  rules match Apple's, as recorded on iOS/tvOS simulators: `numberOfLines = 1` (the default)
  ignores the width and line-break mode; otherwise the block wraps, its frame is as wide as its
  widest line, and `.baseline` vertical alignment acts like `.bottom`. Line breaks and glyph
  metrics are Android's, so exact sizes differ. `lineBreakMode` takes `SKLineBreakMode`, a
  stand-in for `NSLineBreakMode`: character wrapping falls back to word wrapping, and head/middle
  truncation shows no ellipsis on a multi-line block (Android's layout only does those on a single
  line).

## Actions (`SKAction`)

- **`fadeAlphaTo`/`fadeAlphaBy` instead of an overloaded `fadeAlpha(to:duration:)`/
  `fadeAlpha(by:duration:)`.** Same Kotlin-overload-resolution collision (and the same rename
  pattern) as `SKNode.convertTo`/`convertFrom`.
- **`run(_:onChildWithName:)` uses the full search syntax** of `SKNode.childNode` (see "Scene
  graph" above) and runs on the first match only, as on Apple (since 0.4.0; before that, direct
  children only).
- **`SKActionTimingMode` uses Apple's curves** (since 0.5.0, recorded on iOS/tvOS simulators):
  `easeIn` is `2t² − t³`, `easeOut` its mirror `t + t² − t³`, and `easeInEaseOut` `3t² − 2t³`.
  Before that, `easeIn` was `t²` and `easeOut` `2t − t²`; `easeInEaseOut` already matched.
- **`wait(duration:withRange:)` draws a new length on every run** — each pass of a `repeat`, and
  each node it runs on — and its `duration` reads as the base duration, as on Apple (since 0.5.0,
  verified on iOS/tvOS simulators; before that, the length was drawn once, when the action was
  created, and `duration` reported it).
- **`reversed()` only reverses relative ("by") actions and composites (`sequence`/`group`/
  `repeat`) built from them.** Absolute ("to") actions — `moveTo`, `scaleTo`, `rotateTo`,
  `resizeTo`, `fadeAlphaTo`, `colorize` — return an unreversed copy of themselves, since the value
  they started from isn't known until run time. Actions with no natural inverse (`wait`, `run`,
  `removeFromParent`, `customAction`, `animate`) do the same.
- **Single-axis and Kotlin-named factories.** Apple's label-only overloads get distinct names:
  `changeMassTo`/`changeMassBy`, `changeChargeTo`/`changeChargeBy`, `strengthTo`/`strengthBy`,
  `falloffTo`/`falloffBy`,
  `moveToX`/`moveToY` (`moveTo(x:)`/`moveTo(y:)`), `scaleXTo`/`scaleYTo` (`scaleX(to:)`/
  `scaleY(to:)`), `scaleTo(size)` (`scale(to: CGSize)`, sprites only, as on Apple),
  `resizeToWidth`/`resizeToHeight` (`resize(toWidth:)`/`resize(toHeight:)`; the two-dimension form
  is the existing `resizeTo(size)`), `speedTo`/`speedBy` (`speed(to:)`/`speed(by:)`), and
  `setTexture(texture, resize)`.
- **Apple's arithmetic, verified on iOS/tvOS simulators.** `scaleBy` and `speedBy` multiply (their
  `reversed()` divides). `rotateTo` interpolates straight to the target by default and turns the
  short way only with `shortestUnitArc = true` — either way ending exactly on the target angle.
  (Before 0.4.0, `scaleBy` added and `rotateTo` always took the short way.)
- **Physics actions, as Apple's run (since 0.5.0, verified on iOS/tvOS simulators).**
  `applyForce`/`applyImpulse` (each also with a scene-coordinate point `at`), `applyTorque`, and
  `applyAngularImpulse` change the body's velocity as each frame's actions run, before physics:
  each frame applies the impulse (for a force or torque, its amount times the duration) times how
  far the action's eased progress moved that frame, so a `timingMode` shapes the push. An
  impulse action with no duration applies nothing, and a reversed one pushes the same way again,
  as Apple's do. `changeMassTo`/`changeMassBy` and `changeChargeTo`/`changeChargeBy` (Apple's
  `changeMass(to:/by:)`/`changeCharge(to:/by:)`) interpolate linearly, adding for "by"; changing
  the mass changes the density, as setting `mass` does. `strengthTo`/`strengthBy` animate an
  `SKFieldNode`'s strength, and `strengthBy` multiplies. Apple's `falloff(to:)`/`falloff(by:)`
  leave a field's falloff unchanged on every field kind and never finish — even with no duration
  or on a node that isn't a field, holding up any `sequence` or `group` they're in — so
  `falloffTo`/`falloffBy` do the same; set `falloff` directly instead. The
  reversed charge, mass and strength-to actions do nothing — Apple's mass ones trap, as do mass
  actions that take the mass to `0` or below. All of them are no-ops on a node without a physics
  body (or, for strength and falloff, on a node that isn't a field).
- **`SKAction.duration` is settable**, as on Apple: on a single action it changes how long the
  action runs; on a `sequence`/`group`/`repeat` it changes only the reported value, which Apple's
  does too.
- **A `group` hands on the time its last action didn't need**, so in a `sequence` the next action
  starts exactly where it would after a plain `wait` of the same length, as on Apple (since 0.5.0,
  verified on iOS/tvOS simulators; before that, a finished `group` handed on no time).
- **`resizeTo`/`resizeBy`/`animate` are no-ops on any node that isn't an `SKSpriteNode`**, and
  `colorize` on any node that isn't an `SKSpriteNode` or `SKLabelNode` (the node types with a
  mutable `size`/`texture`, or `color`/`colorBlendFactor`), same as their underlying properties.
- **`customAction`'s block receives raw elapsed time** (`0` to the action's duration), not eased
  by `timingMode`/`timingFunction` — matches Apple's own documented behavior.
- **`follow` only follows a path's first contour** (via `android.graphics.PathMeasure`); a
  multi-contour `Path` (more than one `moveTo`) has its later contours ignored. `reversed()`
  doesn't reverse the `Path` object itself (`android.graphics.Path` has no public API for that) —
  it flips an internal "traverse back to front" flag instead, which produces the same visible
  motion. Like `flattenPath`, it touches real `Path`/`PathMeasure` APIs and isn't unit-tested.
- **`SKAction.reach` solves as Apple's does** (recorded on iOS/tvOS simulators): when the action
  starts, the pose is solved once by cyclic coordinate descent. Each joint turns in turn, from
  the end node's parent up to the root node, to point the end node at the target. A turn under
  0.25° is skipped. Solving stops once the end node is within a point of the target, or when a
  whole pass turns nothing. Each rotation is kept within `-π..π` and the joint's
  `reachConstraints`. The joints then turn linearly to the solved pose. As in Apple's solver,
  bones are the children's positions with scale left out, and a target in line with a joint and
  the end node turns that joint nothing. The `velocity` forms work out their duration when the
  action is made, as Apple's do: the root node's chain of first children is solved, and the end
  node's path to that pose is measured as the chords between its places at 0, 1/8, …, 7/8 of the
  way, then divided by the velocity. Without children, it takes no time. A solve makes at most 100
  passes, a limit Apple's never showed. `reversed()` gives the same reach.

## Camera, effects, crop, constraints (`SKCameraNode`, `SKEffectNode`, `SKCropNode`, `SKConstraint`)

- **`SKEffectNode` draws its children as one image, as Apple's does** (since 0.5.0, recorded on
  iOS/tvOS simulators by the sample app's `SKEffectNodeParityTests`; before that it was a plain
  grouping node). With `shouldEnableEffects` set, the children are drawn into a transparent
  offscreen image covering the node's accumulated frame — blending among themselves there, sorted
  among themselves, and placed where the node is in the draw order — and that image is drawn with
  the node's alpha, `blendMode` and `shader`, under any enclosing crop node's mask. So a
  translucent effect node shows overlapping children as one layer. A node whose accumulated frame
  has no area draws nothing, even with a shader. With `shouldEnableEffects` cleared it's a plain
  node, its `blendMode` and `shader` unused. The image is drawn at the resolution the node is drawn
  at, up to the largest texture GL allows.
- **`SKScene` is an `SKEffectNode`**, as on Apple (since 0.5.0; before that it extended `SKNode`).
  Its `shouldEnableEffects` defaults to `false`. With it set, the scene is drawn the same way across
  its whole size, the image starting from its background color and drawn over that background, so
  the scene's alpha, `blendMode` and `shader` apply to everything in it at once; without it, the
  scene's alpha applies to each node on its own and never to the background.
- **`SKEffectNode.filter`** (Core Image) isn't implemented — no Android equivalent — and so
  `shouldCenterFilter`, which places a filter's input, is stored with no effect. **`shouldRasterize`
  is stored with no effect too**: Apple draws a rasterized node again whenever its children change
  (recorded on iOS/tvOS), and this library draws the image every frame.
- **`SKCropNode` masks per pixel, as Apple's does** (since 0.5.0, recorded on iOS/tvOS
  simulators). Its children show in proportion to what `maskNode` covers: a sprite (or other
  textured node) covers wholly wherever its alpha reaches 0.05, a shape by its alpha. The mask is
  placed by its own transform in the crop node's space, wherever it is in the tree, with its own
  alpha but not its ancestors'; a mask that's also a child is drawn as content too. Without a mask
  nothing is cropped; a hidden mask or one that draws nothing hides the children. The children
  draw together at the crop node's place in the draw order, blending with what's beneath them,
  and the crop node's own alpha doesn't apply to them (though `0` hides them). Before 0.5.0 the
  port clipped to the mask's bounding box, hid the children without a mask, and didn't draw a
  mask that was also a child.
  - A custom `SKShader` drawn under a crop node is compiled a second time with its `main` renamed
    and a new `main` applying the mask, so its source must not declare `sk_userMain`, `sk_Mask` or
    `sk_MaskSize`.
- **`SKCameraNode.containsNode`/`containedNodeSet`** approximate the camera's viewport as
  `SKScene.size` centered on the camera — they don't account for `SKScene.scaleMode`'s letterbox/crop
  adjustment against the presenting `SKView`'s actual aspect ratio, since a node has no way to
  know that from the scene-graph layer alone. `containedNodeSet` otherwise matches Apple's
  (verified on iOS/tvOS simulators): every descendant whose own `frame` overlaps the viewport,
  hidden ones included, but not content-less nodes, the scene, or the camera.
- **`SKRange.atLeast`/`atMost`** replace Apple's overloaded `SKRange(lowerLimit:)`/
  `SKRange(upperLimit:)` initializers — the same Kotlin-overload-resolution collision (and rename
  pattern) as `SKNode.convertTo`/`convertFrom`.
- **`SKConstraint` takes no `SKRegion`.** Every constraint Apple documents as taking one
  (`SKConstraint.positionX(_:y:)` and its siblings) actually takes an `SKRange`.
- **`SKConstraint.distance(_:to:in:)`/`orient(to:in:offset:)`** take the node as `node`, since
  `in` is a Kotlin keyword.
- **`SKConstraint.referenceNode`** matches Apple's (since 0.5.0; verified on iOS/tvOS simulators)
  for position and distance ranges: they're measured in its coordinates, including its scale and
  rotation, or the parent's when it's `nil`. A point target is in the parent's coordinates
  unless a node is given. Where Apple's rotation results with a reference node don't follow its
  coordinates, the port does: a `zRotation` range is measured relative to the reference node's
  rotation, and `orient` doesn't depend on the reference node at all. Apple also gives a NaN
  position when a distance constraint with a reference node puts the node exactly on its
  target; the port leaves the node there. See `PARITY_GAP_PLAN.md` C3.
- **`SKConstraint`'s built-in kinds are *contract-conformant, not bit-identical*** with Apple's
  own (undocumented) constraint-solving internals — in particular, `orient(to:offset:)`'s exact
  algorithm for resolving the allowed angular deviation from facing the target isn't documented by
  Apple beyond its observable effect.

## Physics (`SKPhysicsWorld`, `SKPhysicsBody`, `SKPhysicsJoint`, `SKFieldNode`)

- The physics engine is a self-contained, from-scratch 2D rigid-body implementation (no external
  physics library dependency), matching GameplayKit's zero-runtime-dependency convention.
  *Contract-conformant, not bit-identical* — Apple's own physics engine internals are not public.
- **Physics units match Apple's** (since 0.4.0, verified on iOS/tvOS simulators): `area`, `mass`
  and inertia measure lengths in meters of 150 points (a circle of radius 10 has an area of about
  `0.014` m²), and `gravity` is in meters per second squared (the default `-9.8` accelerates at
  `-1470` points/s²), while positions and velocities stay in points. An impulse changes the
  velocity by `impulse / mass` points per second, and a force accelerates at `force / mass` points
  per second squared, as on Apple. Before 0.4.0 lengths for mass were in points and gravity was
  applied as points/s², so mass was 22,500 times Apple's and bodies fell 150 times slower; host apps
  tuned to that need retuning.
- **Bodies turn as Apple's do** (since 0.5.0, verified on iOS/tvOS simulators):
  - A body turns about its **center of mass**, the shape's centroid. A node whose body's shape is
    off its origin (`circleOfRadius(r, center)`, an off-center rectangle or polygon) swings around
    that point, and `velocity` is the center of mass's.
  - `applyForce(force, at)` and `applyImpulse(impulse, at)` take the point in scene coordinates.
    A point off the center of mass turns the body by `(point − center of mass) × force` (or
    `× impulse`), with lengths in meters of 150 points, divided by the inertia.
  - `applyTorque` changes `angularVelocity` by `torque × dt / inertia`, and `applyAngularImpulse`
    by `impulse / inertia`, the inertia measured about the center of mass in kg·m². The public
    `inertia` (not part of Apple's API) is measured there too; before 0.5.0 it was measured about
    the node's origin, which differs only for an off-center shape.
- **The simulation runs in steps of 1/120 of a second** (since 0.5.0, verified on iOS/tvOS
  simulators), as Apple's does whatever the frame rate: each frame is split into the nearest whole
  number of such steps (two at 60 frames a second, six at 20, one at 90 or above), so a scene
  settles the same way at any frame rate. Forces and torques applied before a frame act through
  all of its steps, then clear. In each step a body moves at most 2 meters (300 points) and turns
  at most a quarter turn (π/2), so `velocity` reads 36,000 points a second and `angularVelocity`
  60π radians a second at most — Apple's (and Box2D's) limits. Before 0.5.0 a frame was one
  step, so a slow frame could let a falling body pass through a floor.
- **Restitution applies at any speed**, as on Apple (verified on iOS/tvOS simulators): a perfectly
  elastic ball bounces back at 50 points a second as at 400.
- **Mass/inertia formulas** are standard, well-known ones (a solid disk for circles, the classic
  polygon second-moment-of-area sum for convex polygons — hand-verified against the known
  `I = mass*(w²+h²)/12` square formula before implementation), not necessarily Apple's own
  (undocumented) computation.
- **Path-based bodies take an `android.graphics.Path`** (this library's `CGPath` stand-in, as for
  `SKShapeNode`): `polygonFrom(path)`, `edgeChainFrom(path)` and `edgeLoopFrom(path)` (since
  0.5.0). As on Apple (verified on iOS/tvOS simulators), each reads only the path's first subpath;
  a polygon closes back to its start, either winding works, and a concave outline keeps its full
  area and collides in its notches (the port splits it into a few convex pieces, as a compound
  body). A full circle's path makes an exact circle body, as on Apple. Other curves are flattened
  into straight edges to within a quarter point, where Apple's flattening is coarser on small
  curves (a 20×10 ellipse's polygon has 8 edges and 90% of the area), so curved bodies' areas
  differ slightly. The `polygonFrom(vertices)` overload, for a path of straight lines, also takes
  concave outlines since 0.5.0 (before, they were used as given, as if convex). The edge factories
  give static bodies, like `edgeFrom`/`edgeLoopFrom(rect)`.
- **`bodies(list)` combines bodies, as Apple's `init(bodies:)`** (since 0.5.0, verified on iOS/tvOS
  simulators): every part collides where it sits in its own body (gaps between them don't), the
  area is the parts' summed, and the compound turns about their shared center of mass. Its
  `density`, `restitution` and `friction` are the first body's — so its mass is that density times
  the whole area — and everything else starts at the defaults. A compound among the bodies adds
  its parts to collide with but no area. Two of Apple's results aren't mirrored: with an edge body
  first, Apple's density and mass come out NaN (the port uses the edge's density); with a compound
  first, Apple's density comes out 22,500 times too large (the port uses that compound's density).
- **Texture bodies** (`texture(texture, size)`, `texture(texture, alphaThreshold, size)`, since
  0.5.0) stand in for Apple's `init(texture:size:)`/`init(texture:alphaThreshold:size:)` and
  return `null` where Apple's return `nil`. Recorded on iOS/tvOS simulators: a texel counts when
  its alpha is strictly above the threshold (by default about `0.05`, between `12/255` and
  `16/255`); only the texels connected, by edges or corners, to the first one found scanning rows
  from the bottom make the shape, so another separate shape in the texture is left out; holes are
  filled; the outline lies about half a texel inside the solid texels; and a shape under about 3
  by 3 texels, or a line one texel thick, makes no body. **Apple's tracing is undocumented, so the
  outline is this port's own**: through the centers of the shape's edge texels, straightened to
  within half a texel, and split into loops where the shape narrows to a texel or a corner. Its
  edges fall within a texel of Apple's and its area within a few percent.
- **`usesPreciseCollisionDetection` is accepted with no effect**: there is no swept collision
  detection, so a body fast enough to cross another within one 1/120-second step can pass
  through it.
- **Collisions turn bodies** (since 0.5.0, verified on iOS/tvOS simulators): polygons, and a
  polygon against an edge, touch at up to two points clipped as Box2D clips them, and the
  sequential-impulse solver pushes at each point — restitution along the normal, Coulomb friction
  along the tangent — so a box landing on a corner turns flat and settles, and a ball sliding along
  the floor starts rolling. `SKPhysicsContact.contactPoint` is the average of a contact's points.
  Before 0.5.0 the solver was linear-only and a collision alone never turned a body. The solver
  itself is this library's own, so the motion matches Apple's closely but not exactly.
- **Broad phase is O(n²)** (every body pair's AABBs are tested each step) — not scoped to scale to
  very large body counts; a spatial partition (grid/quadtree) is a possible future optimization.
- **Bodies under scale match Apple's** (since 0.5.0; verified on iOS/tvOS simulators, for
  collisions, contacts, queries and `physicsBodyOutline`). A node's own scale counts only
  relative to its scale when the body was attached: a body put on a node already at scale 2
  keeps its given size, and scaling that node back to 1 halves it. This holds for a copied node
  and for a body moved to another node, each measured from the node it's attached to then. Its
  ancestors' scale always counts in full. A rectangle or polygon stretches along each axis; a
  circle stays a circle of radius `r·√((sx² + sy²)/2)` under a non-uniform scale `sx`, `sy`.
- **`SKPhysicsWorld` queries** follow Apple's observed behavior (verified on iOS/tvOS
  simulators): `body(at:)` tests exact shapes and never finds an edge body; `body(in:)` (renamed
  `body(rect)`, since `in` is a Kotlin keyword) tests bounding boxes widened by 15 points (Box2D's
  0.1 m margin), so it also finds an edge loop around the rect; ray casts report hits nearest
  first, skip a body the ray starts inside, hit an edge from either side, and give normals of
  length 150 rather than 1, as Apple's do. The `enumerateBodies` callbacks have no `stop` flag;
  the single-body forms cover the common early exit. Queries see bodies where their nodes are now;
  Apple's see a moved body where it was at the last simulation step.
- **`SKPhysicsBody.isResting`** behaves as Apple's does, not as its name suggests: the simulation
  never sets it, and setting it `true` zeroes the velocity but is cleared by the next step or the
  next velocity assignment.
- **`allContactedBodies()`** lists bodies touching as of the last step where either body collides
  with the other (one-sidedly is enough) or tests for contact with it. Bodies rest exactly on each
  other here, where Box2D keeps about 1.5 points of skin between a body and an edge, so a contact
  can begin a little later than on Apple.
- **`SKPhysicsContact.collisionImpulse`** (since 0.5.0) is Apple's number, recorded on iOS/tvOS
  simulators: the normal impulse the collision pushed the bodies apart with at their first point
  of contact, in kilograms times points per second (not newton-seconds) — a body's mass times the
  change in its speed along the normal, the bounce included. Friction doesn't count, and a box
  landing flat shares the push between its two corners, so it reports about half. `didEnd`
  reports the impulse of the last step the bodies touched in. Two deviations: Box2D's skin keeps
  Apple's bodies touching for a step after a slow bounce, so its `didEnd` then reports `0` where
  this port's repeats the bounce; and a pair that doesn't collide reports `0` here, where Apple's
  reports a number that grows with the square of the speed and matches nothing the bodies do.
- **Contact notification (`contactTestBitMask`) is decoupled from collision response
  (`collisionBitMask`)**, matching Apple's documented contract: a pair can report contact via
  `SKPhysicsContactDelegate` without ever physically colliding (a zero-`collisionBitMask` sensor
  body), and vice versa. Both are independent of the narrow phase itself, which runs once per
  candidate pair regardless of either bitmask.
- **`SKPhysicsJoint` subclasses are idiomatic Kotlin constructors** (`SKPhysicsJointPin(bodyA,
  bodyB, anchor)`, etc.), not Apple's `joint(withBodyA:bodyB:...)` class-method factories.
- **A joint's anchor points are fixed to its bodies when it's added to the world**, as on Apple,
  provided both bodies' nodes are already in the scene (since 0.4.0, through `SKPhysicsBody.node`).
  A joint added before that is bound on the first simulation step that finds both in the scene.
- **Joints move and turn their bodies as Apple's do** (since 0.5.0), recorded on iOS/tvOS
  simulators: they are solved as Box2D 2.3's are, so a box pinned at one end swings like a
  pendulum, a joint pulling a body off its center of mass turns it, `SKPhysicsJointFixed` welds,
  and `SKPhysicsJointSliding` keeps its bodies from turning relative to each other, its `axis`
  turning with `bodyA`. `SKPhysicsJointSpring` is Box2D's soft distance joint, oscillating at
  `frequency` hertz with `damping` as its damping ratio, whatever the bodies' masses;
  `SKPhysicsJointLimit` is its rope joint, whose `maxLength` starts as the anchors' distance when
  the joint is made. Two bodies a joint connects neither collide nor report contact.
- **Joint limits** (since 0.5.0) are measured from the bodies' placement when the joint is added:
  `SKPhysicsJointPin`'s `lowerAngleLimit`/`upperAngleLimit` from their relative rotation then, and
  `SKPhysicsJointSliding`'s `lowerDistanceLimit`/`upperDistanceLimit` from where `bodyB` was. A
  body is stopped the step after it passes a limit; one turned more than 2° or slid more than 0.675
  points past it (Box2D allows 0.005 meters, Apple 0.0045) is moved back to that, over a few steps
  for a pin. `SKPhysicsJointPin.frictionTorque` is the most torque, in newton-meters, a motor
  applies to turn the bodies relative to each other at `rotationSpeed` radians per second — so it
  slows a swing at the default speed of `0`.
- **`SKPhysicsJoint.reactionForce`/`reactionTorque`** (since 0.5.0) are the impulses the joint gave
  `bodyB` in the simulation's last 1/120-second step, in kilograms times meters per second and
  kilograms times square meters per second — not forces, despite their names: a pin holding up a
  weight of `m` kilograms reports `m × 9.8 / 120`. A pin's `reactionTorque` counts only its limits,
  not its `frictionTorque`; a spring's and a limit joint's are `0`.
- **`SKFieldNode` is one concrete class configured by factory functions**
  (`radialGravityField`, `linearGravityField`, `dragField`, `velocityField`, `springField`,
  `electricField`, `magneticField`, `vortexField`, `noiseField`, `turbulenceField`,
  `customField`), matching Apple's own shape here — unlike `SKPhysicsJoint`, which really is a
  family of separate subclasses. Apple's `velocityField(with:)` is `velocityField(texture)`. A
  custom field's evaluator is the `SKFieldForceEvaluator` function type, taking and
  returning 2D vectors where Apple's use `vector_float3`.
- **The field kinds beyond gravity, drag and velocity act as Apple's do** (since 0.5.0, recorded on
  iOS/tvOS simulators). Every field works in meters (150 points): its force is in newtons, a body
  accelerates by it divided by its mass, and `d` below is the distance from the field node in
  meters, never less than `minimumRadius`, raised to `falloff` where it divides.
  - `springField` pulls with `strength × d` newtons; its default `falloff` is −1.
  - `electricField` pushes a charge away with `strength × charge / d` newtons (default `falloff` 1).
  - `magneticField` pushes with `velocity × B` newtons, `B` being `strength / d` out of the screen
    (default `falloff` 1). As on Apple, the body's charge only switches it on: any nonzero charge,
    of either sign, feels the same force.
  - `vortexField` pushes counterclockwise at right angles to the line from the field with
    `strength / mass` newtons — so a body accelerates by `strength / mass²` — whatever its velocity,
    and not at all while `|strength × mass|` is below 2⁻¹⁵, as Apple's does.
  - `noiseField` is a force and `turbulenceField` an acceleration, whatever the mass, growing with
    the square of the speed (nothing on a body at rest), as Apple's are. **Their noise is this
    port's own**, a smooth gradient noise of about `-1..1` per component, finer for a lower
    `smoothness` and moving through time at `animationSpeed`, so the pushes at a given point differ
    from Apple's. `smoothness` and `animationSpeed` are stored as given, not clamped, as on Apple.
  - `customField`'s evaluator is given the body's position from the field node and its velocity in
    meters, both turned by the field node's rotation (not undone: a field turned a quarter turn
    counterclockwise sees a body to its right as above it), the position then divided by the field's
    scale, and the body's mass and charge. Its last argument, which Apple documents as the time step, is how long the
    world has simulated with bodies in it, as Apple's is. The force it returns is in newtons along
    the scene's axes.
  - A `linearGravityField`'s vector turns with the field node's rotation in the scene, its parents'
    included (since 0.5.0; before that it was used unturned).
  - **A field node's scale changes its field as on Apple's** (since 0.5.0, recorded on iOS/tvOS
    simulators; before that it was ignored). With `xScale`/`yScale` its own times its parents', a
    field is `√|xScale × yScale|` times stronger, and the offset it measures `d` and its direction
    from is the body's divided by the scale: along the scene's axes for radial, spring, electric,
    magnetic, vortex and drag fields, whatever the field's rotation; after turning it by the
    rotation for noise, turbulence and custom fields, which are sampled there. So a uniform scale
    of 2 makes a radial field eight times stronger at the same point and leaves a spring unchanged,
    and a mirrored field pulls a body the mirrored way. A linear field's vector isn't scaled, and
    a custom field's force isn't multiplied. `minimumRadius` is compared with the scaled distance.
  - `SKEmitterNode` particles feel each of these kinds as a body of 1 kg with a charge of 1 would;
    that hasn't been recorded on Apple.
- **`SKPhysicsWorld.sampleFields(at:)`** sums the forces, in newtons, of every enabled field with a
  nonzero `categoryBitMask` on a body of 1 kg with a charge of 1 at rest at a point in the scene, as
  Apple's does, so drag, velocity, magnetic and turbulence fields add nothing. It returns a 2D
  vector. Apple's measures every field from the scene's origin until the world has first stepped
  with a body in it (its fields only take their places then); this one always measures from where
  each field is.
- **`SKRegion`** (since 0.5.0) contains the same points as Apple's (recorded on iOS/tvOS
  simulators): a circle contains its edge, and a radius of `0` or less contains every point; a
  rectangle is centered on the origin and leaves out its edges; a path's region is the inside of
  its outline by the even-odd rule, edges included, every subpath taken as closed (curves are
  followed to within a quarter of a point). `SKRegion()` is empty. The combining methods drop
  Apple's argument labels — `byUnion(region)`, `byDifference(region)`, `byIntersection(region)` —
  and `byDifference` takes its argument away from the receiver, as Apple's does despite its
  `from:` label. Regions are immutable, so there's no `copy`. Apple's `path` property isn't
  provided: reading it crashes on the simulators, so what it returns couldn't be recorded.
- **`SKFieldNode.region`** (since 0.5.0) limits a field as Apple's does: a body (or particle)
  feels the field only while its position — its center, whatever its size — is in the region, in
  the field node's coordinates, its scale and rotation included. `null`, the default, acts
  everywhere.
- **`SKFieldNode.isExclusive`** (since 0.5.0) works as on Apple: a body an exclusive field acts on
  feels no other field. A field shuts the others out only where it acts — inside its region, on
  bodies its `categoryBitMask` matches, while enabled — whatever its `strength`, `0` included.
  When several exclusive fields act on a body, the one that joined the scene first wins: added
  earliest, by itself or with an ancestor, whatever its place among its siblings or its
  `zPosition`. `sampleFields(at:)` and particles follow the same rules; for particles that hasn't
  been recorded on Apple.
- **Gravity fields use Apple's units and falloff** (since 0.5.0, recorded on iOS/tvOS simulators):
  a `radialGravityField` or `linearGravityField` accelerates at `strength` meters per second
  squared (150 points/s², the same units as `SKPhysicsWorld.gravity`) divided by the distance from
  the field node in meters — never less than `minimumRadius`, which is in points — raised to
  `falloff`. A linear field's vector is used as given, not normalized. Defaults match Apple's:
  `falloff` is 2 for `radialGravityField` and 0 for the other kinds, and `minimumRadius` is
  `0.0045776367`. Before that, fields accelerated in points per second squared, every `falloff`
  started at 0, linear fields ignored it and normalized their vector, and `minimumRadius` started
  at 0. `SKEmitterNode` particles respond to fields through the same formula; that particles share
  it with physics bodies hasn't been recorded on Apple separately.
- **`dragField` slows physics bodies as Apple's does** (since 0.5.0, recorded on iOS/tvOS
  simulators): a force of `strength` newtons per (meter per second) squared against the body's
  velocity, so it grows with the square of the speed and slows a lighter body more, weakened by
  `falloff` like the gravity fields. It's integrated explicitly each 1/120-second substep, so too
  strong a drag for the body's mass and speed overshoots, reversing the body faster each substep
  until it reaches the 36000 points/s speed cap, just as Apple's does (a radius-2 body at 300
  points/s already does from a strength of about 0.07). Before that, the drag was a plain
  `−strength × velocity` acceleration that ignored mass and `falloff`. `SKEmitterNode` particles,
  which have no mass, still slow by `strength × velocity`; Apple's drag on particles hasn't been
  recorded.
- **`spriteTextureOutline(sprite, accuracy)` (since 0.5.0) is an addition with no Apple
  counterpart either.** Apple traces a sprite's texture privately for GameplayKit's
  `SKNode.obstacles(fromSpriteTextures:accuracy:)`, through a texture physics body; this function
  returns that outline so [bitzgroup/GKSKBridge](https://github.com/bitzgroup/GKSKBridge) can
  mirror the API. It's the texture body's traced outline (default alpha threshold, the shape found
  first from the bottom, holes filled; its largest loop where the shape is pinched), stretched over
  the sprite's `size` with its `anchorPoint` at the origin, counterclockwise, straightened to
  within `accuracy` points and never below three vertices. Apple's obstacles can't be recorded:
  on the iOS/tvOS 27.2 simulators, `obstacles(fromSpriteTextures:accuracy:)` crashes for any
  sprite with a texture, its internal texture body failing to build, so this follows Apple's
  documentation ("lower values result in more vertices").
- **`physicsBodyOutline(node)` is an addition with no Apple counterpart.** Apple keeps physics-body
  shapes private and reads them only for GameplayKit's `SKNode.obstacles(fromNodePhysicsBodies:)`.
  This top-level function returns the same outline in scene space, so
  [bitzgroup/GKSKBridge](https://github.com/bitzgroup/GKSKBridge) can mirror that API: a polygon's
  vertices counterclockwise from the first one given, a circle as an octagon at scene-space angles,
  an edge chain as given (a loop repeats its first vertex), a one-part `bodies` as that part, and
  `null` for a single edge, several parts or a concave polygon (recorded on iOS/tvOS simulators).
  It uses the node's current transform (with its own scale counted as for collisions, see above),
  while Apple's obstacles use the one its physics engine
  last synced, which lags behind a node moved after its body joined the scene until the next
  frame. Recording it also showed that a clockwise polygon outline keeps its first vertex when
  reversed, which this port now does too.
- **`velocityField` directly overrides a body's velocity** each step (matching Apple's documented
  "applies a velocity, not an acceleration" behavior) rather than integrating a force, and is
  applied after every force-based field for that step, so it wins whenever both affect the same
  body in the same frame. The velocity is its vector in meters per second, 150 points per second
  each, whatever its `strength`, `falloff`, rotation or scale, as Apple's is (since 0.5.0, recorded
  on iOS/tvOS simulators; before that it was the vector times `strength`, in points per second).
  Particles take the same velocity.
- **`velocityField(texture)`** (since 0.5.0) acts as Apple's `velocityField(with:)` does (recorded
  on iOS/tvOS simulators), which isn't what Apple's documentation suggests: the texture is a
  lookup table indexed by the body's own velocity, not a map of the scene. With the body's
  velocity `v` at the start of the step, in meters per second and turned by the field's rotation,
  the texel read is column `width / 2 + v.x × width` and row `height / 2 + v.y × height` counted
  from the top, each truncated towards zero (`width / 2` and `height / 2` in whole pixels); a
  sub-texture reads only its own pixels. A texel's red and green bytes `c` stand for
  `(c − 127) / 127` meters per second, times its alpha over 255, and blue is ignored. The body's
  velocity is set to that times `(strength × √|xScale × yScale| / d^falloff)²`, `d` measured as
  for the other fields, so strength, scale and falloff all count squared, and gravity isn't added
  to it. A velocity that reads outside the texture stops the body, so a body the field sends
  faster than the texture reaches is stopped on the next step. As on Apple, `texture` reads back
  `null` on a velocity field, setting it on a vector velocity field makes the field read the
  texture, a texture field whose texture is taken away (or a copy of one) sets no velocity, and
  its `direction` is `Float.MAX_VALUE` on both axes. Particles read the texture the same way;
  that hasn't been recorded on Apple.

## Particles (`SKEmitterNode`, `SKKeyframeSequence`)

- **`SKEmitterNode`** supports programmatic configuration only — Apple's `.sks` particle-editor
  archive format has no Android equivalent parser to build against.
- **`SKEmitterNode` follows what Apple's draws, as recorded on iOS/tvOS simulators** (the sample
  app's `SKEmitterParityTests`, which render one particle and read its pixels back):
  - Defaults: `emissionAngle` is `π/2`, `particleLifetime` `0` (a particle with no lifetime is
    never drawn) and `particleColor` transparent white.
  - `particleColorBlendFactor` mixes both color *and* opacity from opaque white toward
    `particleColor`'s; `particleColorSequence` replaces only the color, so the blend factor still
    decides how much of it shows.
  - `particleAlphaSequence`, `particleScaleSequence` and `particleColorBlendFactorSequence` replace
    their value, range and speed, sampled at the fraction of a particle's lifetime it has lived
    (keyframe times past `1` are never reached). Apple has no public rotation or speed sequence.
  - `targetNode`: particles are born where the emitter is, then live in the target's coordinates —
    they stay put when the emitter moves and move with the target, are drawn with the target's
    transform and opacity (not the emitter's, whose `alpha`/`isHidden` no longer apply to them),
    and take their emission angle, speed, accelerations and size in the target's coordinates,
    ignoring the emitter's rotation and scale. Removing the emitter removes its particles. Apple
    holds the target weakly; this library holds it strongly.
  - A newer particle is always drawn on top of an older one: `particleRenderOrder` is accepted
    but changes nothing, as on Apple. `particleZPosition` orders particles against other nodes;
    `particleZPositionSpeed` is accepted but changes nothing, as on Apple.
  - `particleAction` is accepted but runs on no particle: on simulators Apple's leaves every
    particle as it was (moves, scales, fades and colorizes alike).
- **`SKKeyframeSequence` is generic and is given an `SKKeyframeInterpolator` for its value type**
  when it's created, rather than Apple's untyped (`[Any]`) version, which interpolates whatever
  numbers (`NSNumber`) and colors (`SKColor`) it holds and samples anything else as `nil`.
  `SKKeyframeInterpolator.FloatValues` and `ColorValues` (ARGB `Int`s, this library's color type)
  cover those two; a color whose spline overshoots is clamped to `0..1` per channel, which Apple's
  extended-range colors don't need. Otherwise it behaves as recorded on iOS/tvOS simulators (the
  sample app's `SKKeyframeSequenceParityTests`): `Linear`/`Clamp` by default; `Step` holds the
  latest keyframe reached; `Spline` is a cubic Hermite curve, flat at the end keyframes, whose
  other tangents weight the change on each side by the opposite side's time gap; `Loop` wraps the
  time by the last keyframe's time; times are never sorted, sampling limits the time to the *last*
  keyframe's time, and equal times sample as the later keyframe. Apple's `for:` argument labels
  are `index` parameters (`for` is a Kotlin keyword), and `count()` stays a function.
- **Particles respond to `SKFieldNode`s via `SKEmitterNode.fieldBitMask`**, reusing the physics
  field-force formulas, each particle counted as a body of 1 kg with a charge of 1 (except drag,
  which slows particles by `strength × velocity`). Defaults to `0` (unaffected by any field),
  matching Apple.
- **Particle rendering reuses the existing `SKRenderCommandList.kt` pipeline** — each living
  particle contributes its own quad command (the same "flat triangle list, texture, blend mode,
  vertex color" shape `SKSpriteNode`/`SKLabelNode`/`SKShapeNode` already produce), so
  `SKSceneRenderer` itself needed no changes to support particles.

## Tile maps (`SKTileSet`, `SKTileGroup`, `SKTileGroupRule`, `SKTileDefinition`, `SKTileMapNode`)

- **Configured programmatically only** — no `.sks` tile-set archive format to parse, and no
  bundled/built-in tile sets (Apple ships several) to draw from.
- **`SKTileSetType` covers `Grid`/`HexagonalPointy`/`HexagonalFlat` — Apple's `.isometric` case
  isn't implemented.** No isometric layout math exists in this port; `SKTileSet.type` can't be set
  to it because the enum has no such case. `SKTileSet.type` defaults to `Grid`, matching this
  port's original (and, before this, only) behavior.
- **The two hexagonal layouts use fixed "offset coordinate" conventions**, not Apple's (largely
  undocumented) internal scheme: `HexagonalPointy` is "odd-r" (odd-numbered rows shifted right by
  half a tile width; rows spaced 3/4 of a tile height apart), `HexagonalFlat` is "odd-q" (odd-
  numbered columns shifted down by half a tile height; columns spaced 3/4 of a tile width apart).
  `centerOfTile`/`tileColumnIndex`/`tileRowIndex` and `mapSize` (which feeds
  `calculateAccumulatedFrame`) all follow this same convention consistently, but Apple's own exact
  formulas for these aren't public, so this is *contract-conformant, not bit-identical*. (Recorded
  on iOS/tvOS simulators, Apple's hexagonal `mapSize` doesn't describe a box around the cells at
  all — a 1 × 1 map can report a negative width or height.) For `Grid`, `mapSize` matches Apple:
  `numberOfColumns` × `numberOfRows` tiles, not including the node's scale.
- **`SKTileMapNode.color`/`colorBlendFactor` are stored but not drawn**, as on Apple: pixel probes on
  iOS/tvOS simulators show Apple's tile maps ignore them at any blend factor. `blendMode` is drawn.
  The defaults are Apple's: white, `0`, `SKBlendMode.Alpha`.
- **`enableAutomapping` defaults to `true`**, as on Apple. `fill(with)` (and the `fillWith`
  constructor parameter, Apple's `init(tileSet:columns:rows:tileSize:fillWith:)`) never automaps:
  every cell gets a definition of the group's first rule, whatever `enableAutomapping` says
  (verified on iOS/tvOS simulators).
- **`SKTileGroup.empty()` is a new rule-less group each call**, and placing it (or any group with no
  rules) clears the cells, so `tileGroup` reads back `null` there — as on Apple.
- **`SKTileDefinition.placementWeight`** (default `1`) chooses among a rule's definitions in
  proportion to the weights, for `setTileGroup`, automapping and `fill` alike; a weight of `0` is
  never placed while another is positive, and when every weight is `0` each definition is equally
  likely — Apple's behavior, recorded on iOS/tvOS simulators.
- **`SKTileDefinition.textures` may be empty**, unlike Apple (which always requires at least one)
  — an empty-textures definition renders flat-colored, this port's usual "no texture" convention
  (matching untextured `SKSpriteNode`/`SKEmitterNode` particles). Chosen deliberately so
  `SKTileMapNode`'s grid/automapping logic stays fully unit-testable without ever constructing a
  real `SKTexture` (which wraps an `android.graphics.Bitmap`, unsafe to construct in a plain JVM
  test).
- **`SKTileAdjacencyMask` is a plain `Int`-bitmask `object`** (`SKTileAdjacencyMask.UP`, `.ALL`,
  etc.), matching this library's existing `categoryBitMask`-style bitmask convention, rather than
  a dedicated option-set type. It's shared across all three `SKTileSetType`s rather than each
  getting its own narrower mask type: a hexagonal tile group's rules simply never see 2 of the 8
  bits set (`UP`/`DOWN` for `HexagonalPointy`, `LEFT`/`RIGHT` for `HexagonalFlat`), since a hex
  cell only has 6 neighbors.
- **A new `SKTileMapNode` is named `"Default Tile Map"`**, as Apple's is (verified on iOS/tvOS
  simulators).
- **`SKTileMapNode.numberOfColumns`/`numberOfRows` are fixed at construction** — Apple allows
  resizing a live map (preserving existing tiles); this port doesn't.
- **Automapping picks rules differently from Apple's.** This port scores each candidate
  `SKTileGroupRule` by how many adjacency bits it shares with the tile's actual same-group neighbor
  configuration (8 neighbors for `Grid`, 6 for the hexagonal types). An exact match always wins,
  and otherwise the closest by Hamming distance. Apple's automapping works more like a paint brush
  (verified on iOS/tvOS simulators, recorded in the tic-tac-toe sample's `SpriteKitParity`
  probes):
  - With a rule for every mask, a tile takes the rule for its four edge neighbors. Diagonal
    neighbors never count.
  - With an Xcode adjacency group's 13 rules (center, eight edges, four inner corners), placing one
    tile also paints its eight neighbors with the edge rules around it.
  - Placing the group on a cell that already holds it changes nothing, so a block placed tile by
    tile comes out uneven.
  - A tile no rule fits keeps its group but gets no definition.

  Apple doesn't document this matching, and its results depend on the order tiles are placed in,
  so this port keeps its own matching.
  For the hexagonal types, which of the 8 `SKTileAdjacencyMask` bits corresponds to which actual
  neighbor cell depends on the tile's own row (`HexagonalPointy`) or column (`HexagonalFlat`)
  parity, since adjacent rows/columns are offset from each other by half a tile.
- **Placement/rotation/flip variants of `SKTileDefinition`** aren't implemented — every tile
  renders axis-aligned, unrotated.
- **Tile map rendering reuses the existing `SKRenderCommandList.kt` pipeline** — each non-empty
  cell contributes its own quad command (the same shape `SKSpriteNode`/`SKEmitterNode` particles
  already produce), sized by that cell's own `SKTileDefinition.size` (which need not match the
  map's `tileSize`) rather than a fixed per-map size, so `SKSceneRenderer` itself needed no
  changes. Every tile in one map shares that map node's own `zPosition` — a tile map is one flat
  layer, unlike particles' per-particle z-position.

## Input (`SKNode` touch dispatch)

- **`SKTouch`/`SKEvent` stand in for `UITouch`/`UIEvent`.** `touchesBegan(touches: Set<SKTouch>,
  event: SKEvent?)` and its siblings match Apple's `touchesBegan(_:with:)` shape: touches sharing a
  phase and target node arrive together in one call, each `SKTouch` persists for its finger's whole
  lifetime (so identity/`Set` membership is stable across callbacks, like `UITouch`), and its
  position is queried with `location(node)`/`previousLocation(node)` — Apple's
  `location(in:)`/`previousLocation(in:)`, renamed only because `in` is a Kotlin keyword. A
  pointer Android reports as moved without actually moving is left out of `touchesMoved`, like a
  stationary `UITouch`. Only `SKEvent.allTouches` is mirrored from `UIEvent`. There is no
  `.stationary` phase.
- **`SKTouch.tapCount` follows Apple's observed rules** (verified on an iOS simulator): quick taps
  close together count up, a pause or a tap far away starts over, each finger of a multi-finger tap
  counts on its own, and a touch that was dragged away or held too long ends with 0. The time and
  distance limits are Android's `ViewConfiguration` values (double-tap timeout and slop, touch
  slop, long-press timeout), since Apple doesn't document its own. `timestamp` is seconds on the
  uptime clock, as Apple's is, taken from the `MotionEvent`. `force` and `maximumPossibleForce` are
  always 0 — what Apple reports without force-sensing hardware (the simulator, every iPhone without
  3D Touch); Android's touch pressure is a different measure and isn't passed through.
- **Hit-testing uses each candidate node's own `localBounds`** (axis-aligned, un-rotated
  bounding-box containment in that node's local space) rather than Apple's (undocumented, possibly
  per-node-type/shape-aware) precise hit-testing — e.g. `SKShapeNode`'s actual path isn't tested,
  just its bounds.
- **The scene receives every touch no descendant takes, anywhere in its view** — it isn't
  bounds-tested, matching Apple, where the scene is the last responder for its whole `SKView`.
  (Before 0.3.0 it was bounds-tested like any other node, so touches on the parts of the view showing
  content outside the scene's `(0, 0)..size` rect — routine once an `SKCameraNode` pans or the
  content is centered on the origin — were silently dropped, and a scene-level tap handler simply
  never fired there.)
- **`SKCropNode` cropping isn't considered during hit-testing**, as on Apple (verified on iOS/tvOS
  simulators): a touch can still reach a node where an ancestor crop node hides it.
- **A touch is hit-tested once, on `touchesBegan`**, then delivered to that same node for
  `touchesMoved`/`touchesEnded`/`touchesCancelled` regardless of where the pointer travels
  afterward (tracked per pointer ID), matching Apple's documented tracking behavior — not
  re-hit-tested every frame.
- **No responder-chain bubbling**: a node with `isUserInteractionEnabled == false` is never a hit
  candidate and never receives touches at all — no walking up to find an enabled ancestor.

## Input (focus)

- **`focusBehavior` (`SKNodeFocusBehavior`, since 0.5.0) mirrors Apple's, but focus moves follow
  Apple's documentation, not its simulator.** Recorded on iOS/tvOS simulators (the sample app's
  `SKNodeFocusParityTests`/`SKNodeFocusParityUITests`): the default is `None`; only `Focusable`
  makes `canBecomeFocused` `true`, whether or not the node is interactive; `copy()` keeps it; and
  the nodes a scene offers the focus system are its `Focusable` and `Occluding` ones that are
  `isUserInteractionEnabled` and neither hidden nor at an `alpha` of `0` (an ancestor included).
  Here those same rules decide which nodes take part. On the tvOS 27.2 simulator, though, Apple's
  focus engine reports every node "not visible onscreen", so the remote never moves focus between
  nodes; this library implements what Apple documents instead:
  - Each frame, focus a node can no longer take (removed, hidden, made non-interactive, covered)
    is dropped, and when nothing has focus it goes to the scene's preferred node:
    `preferredFocusEnvironments` (each node's defaults to itself) is followed as Apple's focus
    engine does, and a node that prefers itself without being focusable passes focus to its
    focusable descendant nearest the top left.
  - Arrow presses forwarded with `SKView.forwardKeyEvent` move focus, then are delivered as
    presses as before. The next node is this library's own pick: of the focusable nodes whose
    center lies past the focused node's frame in that direction, the one with the smallest gap
    plus twice its center's offset across the direction. At the edge, focus stays.
  - A node is "visually obscured" when a participant drawn in front of it (draw order as
    `nodes(point)` sorts it) covers its whole frame, in scene space. A node with an empty
    `frame` (a plain `SKNode`) never takes focus, and whether a node is on screen isn't checked.
  - `shouldUpdateFocus(context)` is asked of every node containing either end of a move (the
    scene included), and any can refuse; `didUpdateFocus(context)` then tells them all, without
    Apple's animation coordinator. A focus reset isn't asked about.
  - `SKFocusUpdateContext` carries nodes (`previouslyFocusedNode`/`nextFocusedNode`) and an
    `SKFocusHeading` (the four directions, or `None`); the scene's `focusedNode` stands in for
    `UIFocusSystem.focusedItem`. `setNeedsFocusUpdate()`/`updateFocusIfNeeded()` are
    extensions; as on Apple, a request is honored only while nothing has focus or the focused node
    is inside the asking node.
  - Focus updates run on the render thread, with Android's own `View` focus untouched: the
    `SKView` remains one view to the rest of the app.

## Input (`presses*` — remote and game-controller buttons)

- **`SKPress`/`SKPressesEvent` stand in for `UIPress`/`UIPressesEvent`.** `pressesBegan(presses:
  Set<SKPress>, event: SKPressesEvent?)` and its siblings match Apple's `pressesBegan(_:with:)`
  shape; each `SKPress` persists from key-down to key-up and carries Apple's `type`
  (`SKPressType`: `UpArrow`/`DownArrow`/`LeftArrow`/`RightArrow`/`Select`/`Menu`/`PlayPause`) and
  `phase`. Only `SKPressesEvent.allPresses` is mirrored; `UIPress`'s `force`/`key`/`timestamp`
  aren't, and `SKPress.keyCode` (the Android key code) is an addition.
- **Delivery is forwarded by the host, matching Apple.** Apple's SpriteKit never delivers presses to
  a scene by itself — not even with the `SKView` as first responder (verified on a tvOS simulator,
  recorded in the sample app's `SpriteKitParity` probes); a tvOS game overrides `presses*` on its
  view controller and forwards them. Here the host `Activity` calls
  `SKView.forwardKeyEvent(event)` from `onKeyDown`/`onKeyUp`, which delivers to the presented
  scene on the render thread. Nodes below the scene only see presses the scene passes on itself —
  there is no responder chain, and a focused node gets no presses either, as recorded on Apple
  (see "Focus" below).
- **Key mapping** (`skPressTypeForKeyCode`): D-pad arrows → arrows; D-pad center, Enter, numpad
  Enter and gamepad A → `Select`; Back and Escape → `Menu`; media play/pause → `PlayPause`. Other
  keys aren't forwarded (`forwardKeyEvent` returns `false`).
- **A held button is one `began` and one `ended`**, as on tvOS: Android's auto-repeat key-downs are
  consumed but not delivered. A key-up the system cancels (`KeyEvent.isCanceled`) is delivered as
  `pressesCancelled`. `pressesChanged` exists for shape parity but is never called — every mapped
  button is digital.
- **Back (`Menu`) is the host's call.** Forwarding it consumes it, so the system won't leave the
  screen — like a tvOS app whose view controller handles Menu instead of calling `super`. Because
  delivery is asynchronous (render thread), `forwardKeyEvent` can't report whether the scene
  handled it; the host decides up front whether to forward Back.

## Transitions (`SKTransition`)

- **Every transition matches Apple's** (recorded on iOS/tvOS simulators by the sample app's
  `SKTransitionParityUITests`, reading screenshots part-way through). Each scene is drawn, as the
  view shows it, into an image of its own, and the frame composites those images, so a fading
  scene fades as one picture. All but `doorway`'s doors are timed by `3t² − 2t³`
  (`easeInEaseOut`):
  - `crossFade` fades the outgoing scene out over black as the incoming scene fades in over it.
    `fade` fades the outgoing scene out to the transition's color by halfway, then the incoming
    scene in from it.
  - `moveIn` brings the incoming scene in from the side `direction` names (`.right` comes in from
    the right edge, moving left) over the still outgoing scene; `push` moves both scenes towards
    `direction`, a view apart; `reveal` moves the outgoing scene away towards `direction` over the
    still incoming one.
  - The `doorsOpen`/`doorsClose` effects split a scene into halves moved without scaling by half
    the view: opening doors split the outgoing scene over the incoming one, closing doors slide the
    incoming scene's halves in over the outgoing one.
  - `doorway` brings the incoming scene forward over black from about 0.42 of its size (`1 / (1 +
    distance)`, the distance eased), while the outgoing scene's halves swing away about the view's
    outer edges by `0.75π · t` (linear), in perspective, darkening to `min(1, 0.67 + 0.59 cos
    angle)` of their colors.
  - The flips turn the outgoing scene over by `π` times the eased progress about the view's middle
    line, moving it back by `0.8 sin angle` as it turns, in perspective, with the incoming scene on
    its back.
  The perspective is in the view's normalized coordinates (`-1…1` across, whatever its aspect),
  seen from 3 in front for the flips and 4 for `doorway`'s doors: fits to the recorded frames, the
  edges within 0.03 of Apple's, not Apple's exact formulas.
- **Pausing the view holds a transition where it is** until the view is un-paused, as on Apple.
- **`pausesIncomingScene` and `pausesOutgoingScene` default to `true` and behave as Apple's**
  (recorded on iOS/tvOS simulators): a scene they pause reads `isPaused == true` and gets no
  `update`/actions/physics until the transition ends, when both scenes are un-paused; a scene they
  don't pause keeps running, the outgoing one until the transition ends. One difference: Apple runs
  the incoming scene's `update` once before pausing it, and this port doesn't.
## Audio (`SKAudioNode`, audio `SKAction`s)

- **The host app's `assets/` folder stands in for Apple's main bundle.** `SKAudioNode(fileNamed:)`
  and `SKAction.playSoundFileNamed(_:waitForCompletion:)` resolve a plain file name (`"tap.mp3"`)
  — or a path relative to `assets/` (`"sounds/tap.mp3"`) — exactly as Apple resolves one against
  the app bundle, so the same string works on both platforms. An absolute file path or a URL
  (Apple's `SKAudioNode(url:)` case) is used as-is. Uncompressed assets (aapt's default for audio
  formats) play straight from the APK; a compressed one is copied into `cacheDir` once first.
  `SKAudioNode` has no public `path` property, matching Apple.
- **One `MediaPlayer` per `SKAudioNode`, one shared `SoundPool` for
  `SKAction.playSoundFileNamed`.** A persistent player per node matches Apple's own 1:1
  node-to-player model; the short fire-and-forget clips go through a `SoundPool`, which decodes
  each clip once (as soon as the action is made) and then starts it with little delay, any number
  at once. A clip `SoundPool` can't load (a URL, or one too long for it) plays through its own
  `MediaPlayer` instead.
- **`SKScene.audioEngine` is Apple's, recorded on iOS/tvOS simulators**, without `AVAudioEngine`
  behind it: each scene has its own `SKAudioEngine`, with an `isRunning`, `start()`/`pause()`, and
  a `mainMixerNode` whose `outputVolume` (clamped to `0…1`) scales every `SKAudioNode` in the
  scene linearly. The `SKView` runs a scene's engine only while it presents the scene and neither
  the view nor the scene is paused — so pausing either, presenting another scene, or the app going
  to the background silences the scene's audio nodes, and they resume as they were when it runs
  again (also undoing the app's own `pause()`). An `SKAudioNode` taken out of the scene stops, and
  plays again (`autoplayLooped`) when added back; one added while the engine is paused misses its
  autoplay, as on Apple. Only `mainMixerNode.outputVolume` is mirrored, not the rest of
  `AVAudioEngine`'s graph. `playSoundFileNamed` clips don't go through the engine, as on Apple.
- **`SKAudioNode.stereoPan`/`reverbBlend` and the `stereoPanTo`/`stereoPanBy`/`changeReverbTo`/
  `changeReverbBy` actions move their values, clamped to `-1…1` and `0…1`, but change nothing
  heard** — as on Apple (recorded on iOS/tvOS simulators), whose audio nodes play through a 3D
  environment mixer that ignores `pan` and has its reverb off. They're extension functions on
  `SKAction.Companion`, called the same way as the other actions.
- **Positional audio** (`SKAudioNode.isPositional`, `SKScene.listener`) is Apple's, recorded on
  iOS/tvOS simulators: an `SKAudioNode`'s sound fades with its distance from the listener's
  position in the scene — or from the listener's own position if it isn't in the scene, or from
  the scene's origin without a listener — by Apple's inverse-distance model, `60 / distance`
  with the distance clamped to 60–400 points, times the node's `volume`. As on Apple, the scene's
  `anchorPoint` and the listener's rotation change nothing, and there's no panning between the
  left and right channels. Deviation: on Apple's simulators `isPositional = false` changes
  nothing; here such a node plays unfaded, as Apple documents. The fade is updated once a frame.
- **`SKAction.playSoundFileNamed`'s `duration` is Apple's** (recorded on iOS/tvOS simulators):
  with `waitForCompletion = true` it's the clip's length, read from the file's metadata as soon as
  the action is made, and the action finishes after it like any other duration-driven action (so
  it waits longer while its node or view is paused); otherwise, or for a clip that can't be read,
  it's `0`.
- **Playback failures are silently absorbed**, not surfaced as errors — every `MediaPlayer` call
  (`setDataSource`, `prepare`, `start`, ...) is wrapped in a catch-and-ignore, so a bad path or a
  player in the wrong state can't crash the render thread; there's no delegate/callback equivalent
  of Apple's own (rare) audio error reporting.

## Shaders (`SKShader`, `SKUniform`, `SKAttribute`)

- **Apple's shader source works unchanged** (recorded on iOS/tvOS simulators by the sample app's
  `SKShaderParityTests`): a `void main()` writing `gl_FragColor`, using Apple's built-in symbols
  without declaring them — `u_texture`, `v_tex_coord`, `v_color_mix`, `u_time`, `u_path_length`,
  `v_path_distance` and `SKDefaultShading()` — and its `SKUniform`s and `SKAttribute`s, which it
  needn't declare either. As on Apple:
  - the color written is drawn as is: premultiplied, and not multiplied by the node's alpha again;
  - `u_texture` and `v_color_mix` are premultiplied, and `SKDefaultShading()` is the color the node
    would draw without a shader;
  - `v_tex_coord` grows right and up from the texture's bottom left, in a sprite's whole texture
    even for a sub-texture, across a fill's bounding box, and across each particle;
  - a stroke's `u_path_length` is the path's length and `v_path_distance` how far along it a pixel
    is, from the path's start; a fill's `u_path_length` is `0`;
  - a shader that fails to compile draws the node as if it had none.

  To give a texture a shader samples by its own coordinates Apple's orientation, every texture is
  uploaded bottom row first; before 0.5.0, `v_TexCoord` grew down the image.
- **Shaders can be set on `SKSpriteNode.shader`, `SKShapeNode.fillShader`/`strokeShader`,
  `SKEmitterNode.shader` and `SKEffectNode.shader`** — an `SKScene`'s too. An effect node's shader
  draws its children's image (see `SKEffectNode` above), only with `shouldEnableEffects` set, as on
  Apple: `u_texture` is the image, `v_tex_coord` runs across the node's accumulated frame (a
  scene's size), and `v_color_mix` is white at the node's alpha.
- **`u_time` counts seconds from when the view's renderer started**, while it draws.
- **The built-in symbols are macros for names starting with `sk_`** (`sk_Texture`, `sk_TexCoord`,
  `sk_Color`, `sk_Path`, `sk_Time`, `sk_AttributeN`), which a shader's source can't declare itself.
  Source written for this library's own names — declaring `varying vec2 v_TexCoord`,
  `varying vec4 v_Color` and `uniform sampler2D u_Texture`, the same values — also works.
- **`SKUniform` is a Kotlin sealed-value shape** (`SKUniformValue.FloatValue`/`Vector2Value`/
  `TextureValue`, set via `SKUniform.value`) rather than Apple's one-class-many-typed-properties
  shape — matches this library's existing `SKActionKind`/`SKConstraintKind` convention. Only
  `float`/`vector_float2`/`texture` uniform types are ported; `vector_float3`/`vector_float4`/
  matrix types aren't — no SIMD types in this library (see "General conventions" above).
- **`SKAttribute` takes `SKAttributeType.Float` or `VectorFloat2`**, for the same reason, and the
  half-float types aren't ported. A node's values are set with `setValue(_, forAttribute)` on
  `SKSpriteNode`, `SKShapeNode` and `SKEffectNode`, as on Apple. An attribute a node has no value for reads as `0`
  (Apple's reads whatever it last held). OpenGL ES 2.0 guarantees 8 vertex attributes, of which
  the renderer uses 4, so a shader can count on 4 `SKAttribute`s.
- **A failed compile is silent** — there's no delegate/callback equivalent of Apple's own shader
  compile-error log (matching this library's audio-playback-failure convention, see "Audio"
  above), and it isn't retried every frame until the shader's source, or its uniforms' or
  attributes' names or types, change.

## Lighting (`SKLightNode`, normal maps)

- **Sprites are lit and shadowed as on Apple** (recorded on iOS/tvOS simulators by the sample
  app's `SKLightNodeParityTests`, whose model the renderer's lit shader follows to within a step
  or two of 255). Apple documents none of it:
  - each light sits a quarter of the scene's smaller side above the scene, and lighting is worked
    out in the scene's coordinates, whatever the sprite's or a parent's scale;
  - a light adds diffuse light, the sprite's color × `lightColor` (times its alpha) ×
    `max(0, N·L)`; ambient light, the sprite's color × `ambientColor`, everywhere; and a white
    highlight, `0.255 × max(0, R·V)^16`, whatever the light's and the sprite's colors;
  - `falloff` fades the diffuse light and the highlight by `min(1, (2h / (falloff × r))²)`, `h`
    being the light's height and `r` its distance; `0` doesn't fade them;
  - a sprite without a `normalTexture` is lit as by a flat one of `(127, 127, 255)`, not exactly
    straight out of the screen;
  - a sprite no enabled light reaches through its `lightingBitMask` draws unlit, not dark;
  - lighting shows when a scene is drawn, by `SKView` or by `SKView.texture` of the scene, but
    `SKView.texture` of any other node draws its sprites unlit;
  - a caster's shadow is hard-edged, follows its texture's alpha wherever that isn't `0`, and is
    as dark at any node alpha above `0`; a hidden caster, or one at an alpha of `0`, casts none;
  - a pixel in a light's shadow has all the light on it, every light's, mixed towards that light's
    `shadowColor` by its alpha;
  - a shadow falls when the caster's `shadowCastBitMask` shares a bit with the light's
    `categoryBitMask`. The receiving sprite's `shadowedBitMask` changes nothing, even at `0`.
- **At most eight enabled lights light a scene**: the first eight in its tree order. Apple lights
  each sprite by up to eight.
- **A sprite drawn with an `SKShader` isn't lit**, and neither are labels, shapes, particles or
  tile maps; Apple lights sprites only, too.
- **Shadows are found by stepping from each pixel towards the light** across a map of the
  casters, as large as the frame, up to 256 steps; a caster outside the frame casts no shadow
  into it, and a caster thinner than a step can be missed.
- **`SKTexture.generatingNormalMap(withSmoothness, contrast)`** treats the texture's Rec. 601
  luma as height, as Apple's does (recorded on iOS/tvOS simulators): without smoothing, each
  texel faces down the luma's central difference times the contrast, stored as
  `floor((n + 1) / 2 × 255)`. `generatingNormalMap()` acts like a contrast of `12` without
  smoothing. Above a smoothness of `0`, this port blurs the luma first so that a slope spreads
  over up to four texels either side, as far as Apple's does; Apple's rule wasn't recorded, so
  the texels differ.
- **`SKAction.animate(withNormalTextures:timePerFrame:resize:restore:)` is
  `SKAction.animateWithNormalTextures`**: Kotlin can't tell it from `animate` by its argument
  labels. `setNormalTexture(_:resize:)` keeps its name.

## Warping (`SKWarpGeometryGrid`, `SKWarpable`)

- **Sprites and effect nodes are warped as on Apple** (recorded on iOS/tvOS simulators by the
  sample app's `SKWarpGeometryParityTests`, whose pixel model the renderer's mesh follows). Apple
  documents little of it:
  - positions are in the unit square of the node's frame (an effect node's: its children's
    accumulated frame), `(0, 0)` its bottom-left corner, whatever its anchor point; vertices run
    row by row from the bottom-left;
  - each cell is cut into `2^k` × `2^k` smaller cells, interpolated bilinearly from its own
    corners only, each drawn as two triangles split from its bottom-left corner to its top-right;
  - `k` is the fewest halvings, at most `subdivisionLevels` (`2` by default), that bring the
    cell's bend under 1.5 scene points: the length of its destination corners' twist,
    `bottomLeft − bottomRight − topLeft + topRight`, after the node's scale, quartered by each
    halving. A cell whose destination is a parallelogram isn't cut at all, so its source positions
    are spread across its two triangles, not bilinearly;
  - a warped sprite's `frame`, and so hit-testing, is the box around its destination positions; an
    effect node's frames leave its warp out; an effect node warps only with `shouldEnableEffects`;
  - a copy of a warped node has neither the warp nor its `subdivisionLevels`.
- **`SKWarpGeometryGrid`'s positions are `Vector2`s**, Apple's `vector_float2`; its
  `init(columns:rows:sourcePositions:destinationPositions:)` takes lists, either of which can be
  left out for the evenly spaced default. A list of the wrong length throws
  `IllegalArgumentException`. `SKWarpGeometry` has no other kind, as on Apple.
- **A warped sprite ignores its `centerRect`.** Apple's handling of the two together wasn't
  recorded.
- **The warp actions move the grid as on Apple** (recorded on iOS/tvOS simulators): `warp(to:)` in
  a straight line from the node's grid as it starts, jumping to the target from no grid or a
  differently shaped one; `animate(withWarps:times:restore:)` from the node's grid (or else holding
  the first warp) through each warp by its time, lasting until the last time; both reverse to
  themselves. They're `SKAction.warp(warp, duration)` and `SKAction.animate(warps, times,
  restore)`, non-null: the only failures Apple reports for them, empty or mismatched lists and
  differently shaped warps, it raises, and `animate` throws `IllegalArgumentException` for them.
- **A warp action calls its completion however it's run.** Apple's doesn't call the completion of
  `run(_:completion:)` when it's run on its own (only inside a group or a sequence), though it
  finishes.

## 3D transforms (`SKTransformNode`)

- **A transform node turns its children in 3D as on Apple** (recorded on iOS/tvOS simulators by the
  sample app's `SKTransformNodeParityTests`, whose model the conversions and the renderer follow).
  Apple documents little of it:
  - the rotation is `Rz(z) · Ry(y) · Rx(x)` from `xRotation`, `yRotation` and `zRotation` (or
    `setEulerAngles`); `setQuaternion`/`setRotationMatrix` set it without changing the three
    angles, and `eulerAngles()` is read back from it, the y angle within a quarter turn;
  - children are projected orthographically, through the transpose of the rotation, then the
    node's scale, rotation and position apply: `zRotation` alone turns children clockwise, a face
    turned away is drawn mirrored, and `zPosition` only orders drawing;
  - nested transform nodes compose in 3D: points in the subtree keep their depth, through any
    nodes in between, until the scene. The matrix differs from the transpose of the rotation in
    row 0, column 2, which Apple computes from the rotation's quaternion `(w, x, y, z)` as
    `2w(x − y)` instead of `2(xz − wy)`; it's reproduced, so nested rotations, and points converted
    into the subtree, come out as Apple's do;
  - `zRotation` is the 3D rotation's z angle. The rotate actions, constraints, physics and inverse
    kinematics turn a second, ordinary 2D rotation, applied after the projection, without
    changing `zRotation`; a copy keeps `zRotation` alone;
  - `frame` stays unprojected (a zero-size rect at its position) and `calculateAccumulatedFrame()`
    bounds the projected children;
  - converting a point into the subtree applies the inverse of its 3D chain to `(x, y, 0)`, which
    undoes a z rotation exactly but isn't the inverse of converting out otherwise. A point going
    from one transform node's subtree into another's keeps its `z` in between, and
    `moveToParent` carries a position the same way. `nodes(at:)` and
    `atPoint(_:)` look into the subtree only where the transform node's accumulated frame contains
    the point, then test each node there with the point converted in.
- **Apple's SIMD types are small Kotlin types:** `Vector3` for `vector_float3`, `Quaternion`
  (`real`, `imag`) for `simd_quatf`, with `Quaternion.fromAngle(angle, axis)` for
  `simd_quatf(angle:axis:)`, and `Matrix3x3` (three columns, `matrix[column, row]`) for
  `simd_float3x3`, with `Matrix3x3.of(quaternion)` for `simd_float3x3(_:)`.

## Not implemented

- **`SKEffectNode.filter`** — Core Image, no Android equivalent.
- **`SKVideoNode`** — no video-texture bridge in this library.
- **`SKReferenceNode`** file-based scene loading — no equivalent to Apple's `.sks` scene archive
  serialization format.
- **`SK3DNode`** — SceneKit content inside a scene; there is no SceneKit on Android.
- **`SKRenderer`** — rendering a scene into a caller-supplied Metal command buffer; this library
  draws only through `SKView`.
