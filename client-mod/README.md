# Glint Client (Fabric mod)

The in-game half of Glint: HUD overlays, a menu, and a drag-and-drop HUD editor.
Mod ID `glintclient`, for Minecraft 26.3 on Fabric.

## Status

Built: the feature and settings system, the menu (Right Shift, "Glint mods" on the title
screen and the pause menu, or the Glint button on the Options screen), which is a window
over the game with a sidebar of pages, a search box that reaches every setting, a
card per feature and a settings page per card; the HUD editor; five HUD elements (FPS,
Coordinates, Keystrokes, Potion status and Armor status); and Glint capes: the cape chosen on the launcher's Cosmetics page is
drawn on you and on every other Glint player in view, animated if the cape is.

A Glint cape is the game's own cape with another texture. "Wavy capes" (off by default,
your own setting, applied to every Glint cape you see) draws the capes of players in
view and within the wavy distance as cloth instead:

- `CapeSim` is a chain of ten segments, each with an angle away from the body and a
  sideways lean on a damped spring, softer toward the hem. It is fed the same trailing
  point the game uses for its own cape, plus how fast the body turns. Angles have a
  minimum, so the cape cannot enter the body, and nothing is pushed back out, so it
  doesn't jitter. One step per game tick; drawing blends the last two steps.
- `CapeMesh` draws the game's cape box bent along those rows as one sheet, with the
  same texture layout, through the game's custom-geometry hook (so Sodium and other
  renderers see ordinary vertices).
- Players out of view or beyond the distance are not simulated and keep the game's cape.
- Textures are downloaded and registered once per image; nothing is allocated per frame.

`CapeBenchmark` (part of the in-game test) measures frame time, time in Glint's cape
code and bytes allocated per frame, with 1 and 50 players, for no Glint cape, the stiff
cape and the wavy cape, and writes `cape-benchmark-<GLINT_BENCH_LABEL>.txt` to the run
directory. `GLINT_TEST_ONLY=capes` runs only the cape scenarios (`pvp` runs only the
crosshair, hit color, hitbox and nametag ones, `hitboxes` only the last two, `world`
only particles, time and weather, `blur` only motion blur). The launcher's preview
runs the same simulation (`launcher/src/lib/cloth.ts`); keep the two in step.

### Crosshair and hit color

Both are PvP features, off by default, and neither draws anything extra.

- **Crosshair** (`features/Crosshair`): a 15 by 15 drawing (`GridSetting`, edited with
  `ui/GridEditor`: draw, presets, copy and paste as a 41-character code, `GridCode`). It
  is baked into one 17 by 17 texture when the drawing or the outline switch changes and
  drawn as a single quad where `Hud.extractCrosshair` draws the game's sprite
  (`HudMixin`). Color with opacity, scale, outline, the game's inverting blend, another
  color, and optionally a second drawing with its own texture, while aiming at an
  entity or a player (the game's own `crosshairPickEntity`, so only within reach), and switches for third person, open screens, the spyglass and
  bows. The attack indicator is the game's.
- **Hit color** (`features/HitColor`): the game tints a hurt entity by pointing it at a
  solid red row of its 16 by 16 overlay texture. Glint writes its colors into rows 0
  (mobs) and 1 (players) of that texture, sixteen fade steps across, and points hurt
  entities there (`LivingEntityRendererMixin`; the row and step ride on the render
  state, `LivingEntityRenderStateMixin`). The texture is rewritten only when a setting
  changes. The game's own row 3 takes the mob color while the feature is on, for the
  ender dragon, which points at it directly, and gets its red back when it is off. The
  tint can last at most the game's half second: it follows the entity's hurt time.

### Hitboxes and nametags

- **Hitboxes** (`features/Hitboxes`, PvP): whether hitboxes show is the game's own
  switch, the one F3+B flips; Glint's key (a real key binding, unbound by default, also
  in Controls) flips the same one. While the feature is on, the game's drawing is
  skipped (`EntityHitboxDebugRendererMixin`) and Glint draws: at Fabric's
  `END_EXTRACTION` every entity in view and in range is written, relative to the
  camera, into arrays kept between frames, and at `COLLECT_SUBMITS` they go to the game
  as two pieces of custom geometry, all lines and all fills. No objects are made per
  entity (the game's gizmos make dozens per box). Seven kinds of entity
  (`Hitboxes.Kind`) each have show, color, line width and fill; there is a color for
  the entity aimed at, eye-height and look-direction lines, and a distance limit.
- **Nametags** (`features/Nametags`, Visual): the plate color and opacity, a text
  shadow and the scale are changed where the game builds a tag
  (`SubmitNodeCollectionMixin`). `EntityRendererMixin` leaves a name out beyond the max
  distance and fades it on the way, using the distance already in the render state.
  Which names show is otherwise the game's decision; the one addition is your own name
  in third person, by answering the "is this the camera's entity" test in
  `LivingEntityRenderer.shouldShowName` and nothing else.
- **Keybind profiles** (`profiles/KeybindProfiles`, the "Keybind profile" dropdown in
  Glint settings): switches to the keybinds of a settings profile saved in the Glint
  launcher, such as "PvP" or "Building", with no restart. The launcher keeps each
  profile as a JSON file in the `profiles` folder of the shared folder it names when it
  starts the game (`-Dglintclient.shared`); the mod lists the ones that hold keybinds.
  Picking one sets the game's bindings (`KeyMapping.setKey`, then `resetMapping`) and
  Glint's own key settings, which can have modifiers, and saves both. It is a copy:
  rebinding a key afterwards changes the game, not the profile. Profiles are made,
  updated and deleted in the launcher (`glint-core/src/profiles.rs`).
- **Glint badge** (`cosmetics/GlintBadge`, switched in Glint settings, on by default):
  a small sparkle in front of the name of anyone who plays with Glint, yours too in
  third person. It is one character of Glint's own font (`glintclient:badge`, an 8 by 8
  picture), put in front of the name in the render state (`EntityRendererMixin`), so
  it is drawn as part of the name with the game's look. Who uses Glint comes from the
  cape service: the mod says hello once a game session (signed in like a cape change),
  and the lookup of nearby players' capes also returns which of them use Glint. That
  lookup runs even with Glint capes switched off while badges are on. An offline
  account can't sign in, so others don't see its badge.

### Particles, time and weather

All three are Visual features, off by default, and change only what this client shows.

- **Particles** (`features/Particles`): everything is decided where the game makes a
  particle, `ParticleEngine.createParticle` (`ParticleEngineMixin`, a MixinExtras
  `@WrapMethod`): none if its kind is off or the ceiling is reached, otherwise the
  amount (0 to 5x, the fraction by chance), each made at its kind's scale. The kinds
  and their scales are a `KeyedSetting` (only entries that differ from the default are
  saved), read into two arrays indexed by the registry's number for the kind, so the
  look-up allocates nothing. The count for the ceiling is taken at the end of each
  particle tick. Crit and sharpness emitters are added after
  `MultiPlayerGameMode.attack`; the player's own potion particles are skipped in
  `LivingEntity.tickEffects` in first person; block breaking particles are skipped in
  `ClientLevel`.
- **Time** (`features/TimeChanger`): 26.3 keeps a clock per dimension. The count the
  server sets is left alone; `ClientClockInstanceMixin` changes what `totalTicks()`
  answers to the day the server is on plus the time of day Glint is showing: a fixed
  time, the real local time, or server time at another speed. Changes glide the short
  way round the day, per frame.
- **Weather** (`features/Weather`): `LevelMixin` changes what the client level answers
  for `getRainLevel` and `getThunderLevel`, which is what the sky, fog and falling rain
  are drawn from, but not inside `isRaining()` and `isThundering()`, which the game
  uses to decide things, so those keep the real weather. `ClientLevelMixin` decides
  what falls where (rain anywhere, snow anywhere) and leaves out rain sounds or splashes
  when sounds or visuals are off. A chosen storm flashes and rumbles on its own, since
  the server sends no lightning for it.

The menu rows these added: `ui/KeyedList` (search, all on/off, a line per entry with its
scale and switch) for `KeyedSetting`, and `ui/ActionRow` (buttons) for `ActionSetting`.

### Motion blur

`features/MotionBlur` (Visual, off by default) blurs by the camera's own movement, the
way the Natural Motion Blur mod's default does: each pixel is smeared along the line
from where that point of the world was on screen last frame to where it is now. Only
the frame being drawn is used. (Until 0.75.0 it mixed each frame with the one before,
which leaves a ghost of the old frame behind everything that moves.) Natural Motion
Blur is LGPL, so none of its code is here: the method is the same, the code is Glint's.

- **Where a point was** comes from one matrix, worked out each frame
  (`MotionBlur.reprojection`): this frame's clip space back to the world, moved by how
  far the camera went, into last frame's clip space. A second one leaves the movement
  out, which gives the camera's turning alone. The projection is the one the game hands
  its shaders, bobbing included (`GameRendererMixin` takes it as it goes by).
- **Two parts, at two points of the frame** (`LevelRendererMixin`). What moving through
  the world adds depends on depth, and is applied to the terrain alone, before entities
  are drawn: they move on their own, and the camera's movement says nothing about
  theirs. The turning moves the whole picture alike and is applied at the end of the
  world, before the hand. In third person or riding the camera follows something in the
  picture, so only the first is done, with the whole movement, and entities stay sharp.
- **The first point is inside the game's main pass**, which draws terrain, entities and
  everything see-through in one go, and a post effect can't run inside a pass. While
  motion blur is on, the pass is ended after the terrain and the rest is drawn in passes
  opened by the mixin onto the same picture and depth. Ending a pass twice is safe (the
  game still ends its own afterwards).
- **The effects** are `post_effect/motion_blur_world.json`, `_view.json` and
  `_pack.json`, all one shader (`shaders/post/motion_blur.fsh`), run by hand with
  `PostChain.process` rather than through the game's list. Their numbers are a uniform
  block rewritten each frame: the game makes a post effect's block once from its file and
  it can't be written to, so one that can is put in its place (`PostPassAccessor`).
  Post-effect shaders are not run through `#moj_import`, hence one file.
- **Strength** is how long the smear is: at 50% it covers what moved during one frame,
  at 100% twice that. Above the screen's refresh rate a frame is shown for less than a
  refresh, so the smear is lengthened to a refresh's worth (up to eight times), and the
  blur looks the same at 60 and at 300 frames a second. The refresh rate is asked from
  SDL once a second.
- **With an Iris shader pack** the pack hands over a finished frame with the hand in it.
  The depth is copied when only the terrain has been drawn (the pass is ended there all
  the same), and both parts run at the end: the first only where the depth is still
  what it was then, the second everywhere but on the hand (told by its depth, nearer
  than 0.44). Samples that land on something left alone are skipped, so its colors don't
  bleed into the smear around it. "Turn off with shader packs" (off by default) pauses
  it instead, asked through `IrisApi.isShaderPackInUse()` by reflection once a second,
  and the settings page then says so (`Feature.notice()`).
- Off, nothing is run or kept, and one boolean test a frame is left. If an effect fails
  to load or run it is logged once and left alone until the feature is switched off and
  on. With the Natural Motion Blur mod itself installed (it hooks the same points) the
  feature stands down and says so.
- To check it: `GLINT_TEST_ONLY=blur gradlew runClientGameTest`, and against a shader
  pack `GLINT_TEST_ONLY=blur GLINT_TEST_SHADERPACK=<pack zip> gradlew runClientGameTest
  -Piris`. `-Piris` adds Iris to the test game, and the test puts the pack on through
  Iris (the run folder is emptied before each run). The test moves the camera on every
  frame: the blur is of the movement between two frames, and a camera turned once a
  tick stands still in most of them.

### Sprint and sneak

`features/SprintSneak` (QoL, off by default) is a HUD element, so its line is moved in
the HUD editor like the others.

- **Toggle or hold.** The game has the choice already (Controls), so the page shows
  the game's own two options and changes those. Sprinting and sneaking stay on the
  game's keys.
- **Switch keys.** Two key bindings of Glint's (unbound until chosen, on the page and
  in Controls), one for sprint and one for sneak: a press switches that key between
  toggle and hold while playing, and says which above the hotbar.
- None of those four settings is written to Glint's config: the game stores them.
  They are read back each tick while the feature is on, and when the menu opens.
- **The HUD line** says the most important of: flying with the boost, flying, sneak
  toggled or held, sprint toggled, held, or sprinting without the key. Each text can be
  changed; an empty one shows nothing. With nothing to say, nothing is drawn.
- **Keep after respawn.** What the game does with a toggled sprint depends on how you
  respawn: through the death screen it comes back when the screen closes, with the
  immediate-respawn game rule it is dropped. `SprintSneak.RespawnKeep` remembers the
  toggle from before the death and flips the key once the player is alive with no
  screen open, so it is always kept (on) or always dropped (off).
- **Creative flight boost.** `PlayerMixin` multiplies what `Player.getFlyingSpeed`
  returns (level flight) and `LocalPlayerMixin` what `LocalPlayer.aiStep` reads for
  rising and sinking, for the player at the keyboard only, while flying and sprinting
  in creative or spectator. Movement is the client's to decide there, but a server
  with its own checks can pull the player back.

`GLINT_TEST_ONLY=sprint` runs only this scenario in the in-game test.

### Chat tweaks

`features/ChatTweaks` (QoL, off by default) changes messages once, as they are added
to the chat: `ChatComponentMixin` wraps `ChatComponent.addMessage`, the one place
every message goes through. The game then stores and draws the result like any
message, so nothing runs per frame. In order:

- **Filters.** A message whose text matches any rule is not added. It is written to
  the log, marked as hidden.
- **Highlights.** The player's name and the chosen words are put in the highlight
  color, and a sound plays. The message is rebuilt from its styled pieces, so hover
  and click actions stay on their text. A name before the first `>` or `:` is the
  sender's and is left alone, so your own messages don't ping you.
- **Player names.** The sender's name gets a color of its own, apart from what they
  said: the word before the first `>` or `:`, nearest that sign first, that is a name
  in the tab list. Lines nobody in the tab list sent are left alone.
- **Timestamps.** The time in front, in one of four formats, in its own color.
- **Compact chat.** `ChatTweaks.Compactor` remembers the last fifty messages by their
  text as it arrived (before the time was added). A repeat takes the earlier copy out
  of the chat and is added with a counter, `(x3)`. "Only in a row" looks at the last
  message alone.
- **History.** The two places the game cuts the chat to 100 messages and lines read
  the setting instead (100 to 5000). "Keep chat after leaving" (on by default) stops
  the game emptying the chat, and what was typed, when a world or server is left
  (`HudMixin`, `Hud.onDisconnected`), so both are still there in the next one. The
  chat still starts empty when the game itself is restarted.

The filters and the words are each a `RulesSetting`: a list the player makes, each
rule with a kind (contains, starts with, regex) and a text, and optionally a second
text and a name. Every kind is compiled to a pattern once, when the rule is made; a regex that
doesn't compile matches nothing and is outlined in the menu. `ui/RuleList` is its row.

### Chat

`features/Chat` (QoL, off by default):

- **Tabs.** The tabs list is a `RulesSetting` with names: every rule has a tab name,
  and a tab shows the messages that match any rule carrying its name. All shows
  everything and is always there. The chat keeps every message either way; what a tab
  changes is the list of lines the game keeps for drawing, which is rebuilt when a tab
  is chosen and otherwise only grows by new messages the tab has
  (`ChatComponentMixin`: the game's own visible-message filter still applies, since the
  game uses it too). Matching is on the text as it arrived, which `ChatTweaks`
  remembers for messages it put a time or counter on. `ui/ChatTabs` adds the buttons to
  the game's chat screen each time it is laid out; they never take the keyboard.
- **Sending.** `ChatScreenMixin` changes what goes out, after the game has put the
  message as typed into its input history: text shortcuts are replaced (not inside
  commands), a command whose first word is an alias becomes the longer command, and a
  message sent from a tab gets that tab's "sent with" text in front (commands are sent
  as typed). The result is sent as a command if it now starts with a slash.
- **Look.** The background color and opacity replace the game's black where a chat
  line's backdrop is drawn, keeping each line's fade. Scale, width and the two heights
  are the game's own Chat Settings options, shown on the page and not stored twice.

- **Copying.** On the chat screen, pointing at a message shows two small buttons at
  its right end (`ui/ChatOverlay`, drawn after the screen and given its clicks first by
  `ChatScreenMixin`): copy the text, or copy the message as a picture. Right-click
  copies the text; Ctrl+click marks messages, and the buttons then take all the marked
  ones. Copied text can leave out old-style formatting codes. Where a message is on
  screen is asked of the chat itself (`ChatView`, which `ChatComponentMixin` adds to
  `ChatComponent`), from the numbers it draws with.
- **The picture** is the messages as they are on screen: the buttons and marks are
  left out for one frame, then that part of the window is read back with the game's
  own screenshot call. The game runs Java headless, so Java's clipboard cannot take
  pictures; on Windows `ImageClipboard` hands the system a bitmap through the JNA the
  game ships. Elsewhere, or if that fails, the picture is saved in the screenshots
  folder and a line in chat opens it.
- **Player heads** (off by default). When a message arrives, the words before its
  first `>` or `:` are looked up in the tab list, nearest the sign first; a match's
  face is drawn in front of the message's first line. The text moves ten pixels right
  to make room.
- **Motion.** A new message fades in while the lines slide up one line's height to
  make room (not while scrolled back), and the chat screen slides up a little as it
  opens. Both are worked out from the clock where the chat is drawn; switched off, or
  once settled, they cost a comparison a frame.

`GLINT_TEST_ONLY=chat` runs only the three chat scenarios in the in-game test.

### Performance

`features/Performance` (QoL, on by default) is one switch for the tweaks in
`perf/Tweaks`. They have no settings. Each does the same work as the game, less often:
it keeps an answer for as long as the answer cannot have changed (one game tick,
counted by `Tweaks.tick`) instead of working it out again every frame. None changes
what is drawn. They were found by profiling the game with Sodium, Lithium, FerriteCore,
ImmediatelyFast and Entity Culling loaded, so they are things those mods leave alone.

| Tweak | What it does | Hook |
|---|---|---|
| Particle light | A particle only moves on ticks, so the light at its block is looked up once a tick, not once a frame | `ParticleMixin`, `Particle.getLightCoords` |
| Particle collision | A particle whose path touches nothing but air skips the game's collision search (`Tweaks.onlyAir`; anything uncertain is left to the game) | `ParticleMixin`, `Particle.move` |
| Rain columns | For each column of rain or snow around the camera: the ground height, whether anything falls there and the light, once a tick while the camera stays in one block (`Tweaks.Rain`) | `WeatherEffectRendererMixin` |
| F3 screen | What each entry of the debug screen wrote is kept for the tick and written again from memory between ticks (`DebugLines`) | `DebugScreenOverlayMixin` |
| Text order | A plain string drawn on the HUD is put in display order (the right-to-left pass) once and remembered, the last thousand strings (`Tweaks.TextOrder`) | `GuiGraphicsExtractorMixin` |
| Text layout | Before text is drawn the game lays it out: each letter's shape and where it goes. A remembered string keeps its layout (`Tweaks.TextOrder.Remembered`) for as long as it is drawn in the same place, color and font, so a HUD line that hasn't changed is not laid out again. Left out: text built from components (chat, names, tooltips), any string with a formatting code (scrambled letters are picked afresh each time), the screens where Glint swaps the font, and everything laid out before the game last rebuilt its fonts (`FontManagerMixin`) | `GuiTextRenderStateMixin` |

**Measuring.** `PerfBenchmark` (`GLINT_TEST_ONLY=perf gradlew runClientGameTest`) has
six scenes in the flat test world (empty, 260 entities, 900 block entities, 440
campfires, a full HUD with F3 and chat open, a thunderstorm). For each tweak it draws
the scene with the tweak off and on in turn, five rounds (which goes first alternates),
and reports each side's median round: average frame time, the frame time one frame in
a hundred is slower than, and bytes the client thread allocates per frame
(`perf/FrameMeter`). `GLINT_PERF_SCENES`, `GLINT_PERF_TWEAKS` (`all` for every tweak
together, `none` for the scenes untouched), `GLINT_PERF_ROUNDS` and `GLINT_PERF_TICKS`
narrow or lengthen a run. A tweak is kept only if it is clearly outside the run-to-run
noise in its scene (about 5% in the empty scene, less in the busier ones).

Results on the development machine (i7-12700KF, Radeon RX 7800 XT, 854 by 480 window,
frame cap off), 2026-11-11:

Each tweak alone, in the scene it is for:

| Tweak | Scene | Frame ms off | on | Change | Slowest 1% off | on | Kept |
|---|---|---|---|---|---|---|---|
| Particle light | Particles | 1.926 | 1.390 | -27.8% | 8.041 | 7.657 | Yes |
| Particle collision | Particles | 1.918 | 1.830 | -4.6% | 8.035 | 5.099 | Yes |
| Rain columns | Rain | 0.476 | 0.391 | -18.0% | 1.220 | 1.141 | Yes |
| F3 screen | Text | 0.684 | 0.603 | -11.8% | 1.600 | 1.453 | Yes |
| Text order | Text | 0.668 | 0.620 | -7.3% | 1.582 | 1.485 | Yes |
| Text layout (2026-11-19; includes the remembered order it builds on) | Text | 0.637 | 0.538 | -15.5% | 1.498 | 1.392 | Yes |
| Block-entity light (a per-tick memo of the light at each block entity) | Block entities | 1.248 | 1.226 | -1.8% | 2.641 | 2.550 | No: inside the noise |

Every kept tweak together, against none:

| Scene | Frame ms off | on | Change | Slowest 1% off | on | Bytes a frame off | on |
|---|---|---|---|---|---|---|---|
| Empty | 0.255 | 0.243 | -4.8% | 0.835 | 0.786 | 45638 | 41680 |
| Entities | 1.095 | 1.092 | -0.2% | 2.318 | 2.301 | 629653 | 625695 |
| Block entities | 1.223 | 1.197 | -2.1% | 2.425 | 2.356 | 1218395 | 1214421 |
| Particles | 1.943 | 1.300 | -33.1% | 7.399 | 4.086 | 1379866 | 942758 |
| Text | 0.863 | 0.716 | -17.1% | 3.724 | 3.649 | 944096 | 777729 |
| Rain | 0.383 | 0.317 | -17.4% | 1.076 | 1.032 | 100008 | 67459 |

The empty, entity and block-entity scenes have nothing these tweaks act on beyond the
HUD's text; their changes are within the noise and show that nothing got slower.

With text layout added (2026-11-19), every tweak together in the Text scene: 0.641 ms
off, 0.484 on (-24.5%), the slowest frame in a hundred 1.450 to 1.138, bytes a frame
861391 to 627775. In the empty scene, 0.214 to 0.209.

Looked at and left alone: idle block-entity ticks and the ambient random block probe
were under 1% of a frame in the profile; entity shadows (5% of the entity scene),
nametag and sign text (7 to 15%) and making entity render states (18%) depend on
values that change every frame, or would mean rebuilding parts of the renderer.

`GLINT_TEST_ONLY=tweaks` runs the checks that the tweaks give the game's own answers:
the air test against the game's collision search for twenty thousand random boxes
around awkward blocks, remembered text against text ordered afresh, and that a kept
text layout is handed out only for the same string, place, color and font, never for a
string with a formatting code and never after the game has rebuilt its fonts.

### What Glint itself costs

`OverheadBenchmark` (`GLINT_TEST_ONLY=overhead gradlew runClientGameTest`) measures the
mod as a whole rather than one tweak: the same scene with every feature off (OFF), with
a player's own set (MINE, a `glintclient.json` given in `GLINT_OVERHEAD_CONFIG`) and
with every feature on (ALL), in turn for five rounds, with the performance mods loaded.
Three scenes: SINGLE (a small farm), CROWD (80 armored players with Glint capes, a
sidebar, a boss bar, chat twice a second, all made on the client) and MENU (no screen,
the game's Options, Glint's menu). `GLINT_OVERHEAD_EACH=1` measures one feature at a
time against none (`GLINT_OVERHEAD_ONLY=control,armor,...` picks them; `control` is
nothing against nothing, which is the noise, and should go first because the first
thing measured reads high). `GLINT_OVERHEAD_WINDOW=1920x1080` sets the window's size.
`gradlew runClientGameTest -Pjfr=<file.jfr>` records a Java Flight Recorder profile of
any run; the render thread is the one named `main`.

The pass of 2026-11-19 (v0.65.0), median frame time in milliseconds on the development
machine, 854 by 480, MINE being 26 features:

| Scene | Case | Before | After |
|---|---|---|---|
| Singleplayer | every feature off | 0.420 | 0.400 |
| Singleplayer | the player's 26 | 0.538 | 0.452 |
| Singleplayer | every feature on | 0.639 | 0.596 |
| Crowd | every feature off | 2.092 | 2.014 |
| Crowd | the player's 26 | 2.308 | 2.232 |
| Crowd | every feature on | 2.502 | 2.390 |
| Menu | no screen | 0.480 | 0.459 |
| Menu | the game's Options | 0.574 | 0.565 |
| Menu | Glint's menu | 1.164 | 0.621 |

In singleplayer the player's set cost 0.118 ms a frame over nothing before and 0.052
after. The crowd's runs differ from each other by up to 0.08 ms, more than the change
there, so the crowd rows show only that nothing got slower; in the profile Glint's
share of the render thread in the crowd went from 4.8% to 2.9%. The slowest frame in a
hundred with Glint's menu open went from 2.27 to 1.26 ms.

What changed:

- **The menu's rounded shapes are one thing to draw each** (`ui/RoundRect`): four corner
  pictures and three or four rectangles used to be queued separately, and the game does
  its bookkeeping per thing. The corner picture carries one extra solid row, which the
  straight parts are painted from, so a whole shape comes from one picture. `Smooth.draw`
  asks for a plain picture over the area and `GuiGraphicsExtractorMixin` swaps it for
  the shape as it is queued.
- **The area a thing covers is worked out without making objects**
  (`ScreenRectangleMixin`), for every rectangle, line of text and item on screen.
- **The enchant glint no longer repaints itself every second.** It compared the list of
  resource packs it had kept (a list) with the game's (a set), which are never equal, so
  once a second it read the glint patterns from disk and repainted and uploaded all ten
  textures. It now keeps what the game gives it.
- **A glint render type keeps its restyled copies on itself** (`RenderTypeMixin`)
  instead of in a look-up table, which was the largest single cost in a crowd of
  enchanted armor.
- **The Armor HUD works out each item's model once a tick**, not once a frame
  (`ArmorHud.drawKept`). The model object is new each time: the game's tracks what it
  was made from in a list it only adds to, and one used twice looks like a different
  item every tick (found the hard way: frames went from 0.5 to 13 ms).
- **Text layout** is kept, as above.
- **Hooks that run whether or not their feature is on cost nothing when it is off.**
  The rain and thunder level, the clock, precipitation, the hurt overlay and the glint
  texture look-up changed the answer by stepping in at the start of the game's method,
  which makes a small object on every call; they now change the answer on its way out
  (`@ModifyReturnValue`). A Glint player's name with its badge is kept rather than put
  together every frame, and the Coordinates HUD keeps the dimension's name.
- **A wavy cape more than 12 blocks away is drawn from every other row** of its
  simulation (88 corners instead of 168). Wavy capes are off by default and were off in
  the set measured, so this is not in the numbers above.

Looked at and left alone:

- **Motion blur** as it was until 0.75.0 (mixing in the last frame) cost 0.03 ms a
  frame at 1920 by 1080. The blur that replaced it samples along each pixel's movement
  and has not been measured: nothing while the camera is still, more the faster it moves.
- **The enchant glint's scroll matrix** is a new one on every draw. Refilling one would
  save the object, but the game keeps the last matrix it was handed to tell whether
  anything changed, so the glint would stop moving.
- **Glint capes in a crowd** cost about 0.1 ms with 80 wearers in view. That is the
  game drawing 80 capes that would otherwise not be there; Glint's part is a look-up
  per player.
- **Everything else** (crosshair, hitboxes, nametags, chat, sprint, freecam, the
  autoclicker, zoom, fullbright, the tab list, block outline, the TNT timer and the
  rest) measured inside the noise, about 0.03 ms.

### Restricted features: freecam and the autoclicker

Everything else in Glint is fine on any server. Freecam and the autoclicker are not,
so they go through `permit/ServerPermissions`:

- **Always allowed** in singleplayer, in a world opened to LAN and in a LAN game.
- **On a server**, the first press of the feature's key puts the question
  (`ui/PermissionScreen`): Allow, Not now (also Escape; asked again after the server
  is left and joined again) or Never. A server is known by the address connected
  with, lower case and without the usual port; Realms is one entry.
- **The answers** are two lists on Glint's Settings page, "Allowed on these servers"
  and "Never on these servers" (`RulesSetting`s on `GlintSettings`), which can be
  added to and removed from by hand. A server in both counts as Never.
- **Not allowed**, the key does nothing; the feature's page says "Not allowed on this
  server." and its card "Not allowed here" (`Feature.notice()` and `cardNote()`).

`features/Freecam` (QoL, off by default, a HUD element for its indicator):

- **The camera.** `CameraMixin` moves the camera to the free position after the game
  has placed it at the player, and marks it detached, which is what makes the game
  draw the player ("Show my player"). The position moves on game ticks and is blended
  between them; speed eases toward what the keys ask (`Freecam.velocity`).
- **Steering.** `KeyboardInputMixin` takes the movement keys for the camera and gives
  the player none, so they stand still. `MouseHandlerMixin` turns the camera instead
  of the player and makes the scroll wheel change the fly speed.
- **Nothing the player could do gets through.** `MinecraftMixin` stops attacking,
  breaking, using and picking where the game would do them, uses up presses of the
  drop, swap-hands and slot keys, and makes the crosshair point at nothing.
  `GameRendererMixin` leaves the hand out.
- **What still happens.** The player is still simulated with no input, so falling
  and being knocked back go on and are sent as usual; otherwise the game and the
  server would disagree about where the player is.
- **Blocks** are flown through, or stop the camera (a small box moved with the game's
  own collision).
- **It stops** on the key, when hurt (unless switched off), on death, in another
  dimension, on disconnect, when the feature is switched off, and if the server is
  taken off the allowed list.

`features/AutoClicker` (QoL, off by default, a HUD element for its indicator):

- **A click** is one press of the game's own attack or use binding, counted the way
  the game counts a real press (one more on the binding's click count). The game acts on it on its next
  tick exactly as it does for the button: reach, the attack cooldown, block placing
  and breaking rules are all the game's. Nothing goes through the operating system's
  mouse, and the timing is even on purpose: it is not made to look like a person.
- **Pace** (`AutoClicker.Schedule`): 1 to 20 clicks a second, or one click every 0.5
  to 60 seconds. The game reads input once a tick, so twenty a second is the most
  there can be. The first click comes at once.
- **Cooldown mode** (on by default, left clicks): a click that falls due while the
  attack meter is not full is held until it is, and never becomes two.
- **Activation**: while its key is held, toggled by its key, or always on. The key is
  a Glint binding (unbound until chosen) and can be a mouse button. Always on has no
  key, so on a server not decided on yet it puts the permission question once.
- **Pauses** while any screen is open, while the window is not being played in, in
  freecam, when dead, and while the main hand does not hold what "Only while holding"
  asks for (anything, a sword, an axe, a tool, a block, food).
- **Exceptions** ("Never while holding"): a list of items it never clicks with in the
  main hand, each by name (Diamond Pickaxe) or id (diamond_pickaxe; another mod's item
  needs its whole id). "Add the held item" lists what is in hand. Capitals don't
  matter and the whole name has to match (`AutoClicker.excepted`).
- **Stop by itself**: after 1 to 120 minutes of clicking it stops until the key is let
  go or pressed again.
- **Fast clicks**: two more keys, "Fast left click key" and "Fast right click key",
  each turn a mode on and off (a line over the hotbar says which). While fast left is
  on, holding the attack button clicks at the chosen speed; fast right does the same
  for the use button. The player's own press already clicked once, so the first extra
  click waits one gap. Same speed, cooldown, item and pause rules, and the same
  permission question on a server, as the main key.
- **Sticky click**: one key for either button. Press it, then click left or right once
  (a real click, seen in `MouseHandlerMixin`), and that button keeps clicking with
  nothing held. The same button again, or the key again, stops it; the other button
  switches to it. A sticky key on a mouse button (Alt + Right Click) arms it without
  that click also picking the button.
- **Its own clicks reach only the attack or use binding** (`KeyMappingAccessor`), not
  every binding on that mouse button as `KeyMapping.click` would. Otherwise a Glint key
  bound to Alt + Right Click saw each automatic right click as a press of itself and
  switched fast clicking straight back off.

`GLINT_TEST_ONLY=freecam` and `=clicker` run their scenarios; `ServerPermissions.pretendServer` stands
in for a server address there, since the test has no server to join.

### Coordinates and potion status

**Coordinates** (QoL, on by default) shows the position on one line or stacked, each of
X, Y and Z switchable, with 0 to 3 decimal places; the way faced in eight directions as a
letter (N, NE) or a word (North, Northeast); and, in the Overworld or the Nether, the
matching position in the other (divided or multiplied by 8). "Show biome" (off by
default) adds a line naming the biome stood in, by the game's own name for it, looked
up again only when the player steps into another block. Values, labels, the
direction and the other dimension's line each have a color.

- **Copying.** A key (unbound by default, Controls > Glint > Copy coordinates) or a left
  click on the HUD while chat or an inventory is open puts the position on the clipboard
  and says so above the hotbar. The copy format is a line of text in which `{x}`, `{y}`,
  `{z}`, `{dim}` and `{facing}` are filled in, so `/tp {x} {y} {z}` works.
- **Saved coordinates.** "Save here" on the card's page keeps the block the player is in
  under a name, with its dimension and the world or server it is in (the world's name
  in singleplayer, the address on a server). The list puts the current world's places
  first; each can be renamed, copied (in the copy format) and deleted. They are kept in
  `glintclient.json` with the other settings, at most 200.

A HUD element takes a click through `HudElement.click`: `HudManager.click` is asked
first for every left click on the chat screen and on container screens (Fabric's
`ScreenMouseEvents.allowMouseClick`), and a click an element uses does not reach the
screen. `Coords` holds the arithmetic and wording, free of game classes.

**Potion status** (HUD, off by default) lists the effects on the player: icon, name,
level and time left, each switchable, in a column or a row, sorted by time left, name
or type (beneficial first). An effect with less than a chosen time left blinks, changes
color, or both. Two switches hide the game's own displays: the icons in the corner of
the HUD (`Hud.extractEffects`, on by default once the card is on) and the list beside
the inventory (`EffectsInInventory.extractRenderState`). Effects the server marks as
having no icon are left out, as the game leaves them out. The texts are rebuilt once a
tick at most, and a time only when its second changes. In the HUD editor, with no
effects on the player, three sample effects stand in.

Its **Style** is a list (above) or **icons with timers**, in the manner of the Status
Effect Timer mod: the game's own effect frame and icon, the time left across the bottom
of each as one short word (45, then 3m, then 2h) and the level in the top right corner
from II up. Layout, sorting, the warning and the colors apply to both styles; the name
and icon switches are the list's.

**Armor status** (PvP and HUD, off by default) shows the helmet, chestplate, leggings,
boots, main hand and offhand. Each of the six has its own switch and its own way of
showing durability: the uses left, a percentage, a bar under the item, or nothing. The
durability is colored from green through yellow to red as it drops (or one chosen
color), and under a chosen percentage it blinks in the warning color. Things that stack
show how many are in the whole inventory on the item's corner, and a bow or crossbow
shows the arrows. Vertical or horizontal; in the vertical layout the text goes on the
side away from the screen's edge unless a side is chosen. Empty slots are hidden unless
asked for. Size is the HUD editor's, like every element.

- **Start from** decides which end the items gather at when only some are shown.
  Automatic takes only the room it needs, so the HUD grows away from wherever it is
  anchored. Left (or top) and right (or bottom) keep the room for all six, which is
  the box the HUD editor shows, and gather the items at that end of it, so the first
  thing put on appears there and nothing already shown moves.

- **In the HUD editor** all six are drawn, with sample items where nothing is worn, and
  a click on one of the selected element's items switches it off (an empty box with its
  letter) or back on. The first click on an element only selects it, and a drag still
  moves it. This is `HudElement.editClick`, with `editHint` for the line the editor
  shows under the selected element; any element can use them.

`GLINT_TEST_ONLY=huds` runs their scenarios (screenshots 200 to 214).

### Zoom and fullbright

**Zoom** (QoL, off by default; the key is C, the one Glint key bound from the start).
Hold the key or, in toggle mode, press it once to zoom and again to stop.

- The field of view is divided by the zoom level (4x by default) where the game works
  it out, `Camera.calculateFov`. The hand has its own fixed field of view there, so it
  does not grow.
- **The scroll wheel** zooms in and out while zoomed, by half as much again a notch (a
  setting) between two limits, 1x to 50x unless changed, instead of changing the hotbar
  slot. Each zoom starts at the zoom level again unless
  "Remember the scrolled level" is on.
- **The animation** is Zoomify's by default, reproduced from how that mod behaves with
  its default settings (its code is LGPL and none of it is here). The key's part runs
  on a clock, a second in and half a second out, and it is the field of view, not the
  magnification, that follows an exponential ease out: at 4x half of the narrowing is
  done after a tenth of a second and the rest is a long settle. Coming out runs the
  mirror curve backwards, which is again a fast start and a soft landing; turning
  round part-way moves the clock to where the other curve has the same value. The
  wheel's zoom is separate, followed 37% of the remaining way every twentieth of a
  second, and letting go drops it so the way out starts from the zoom on screen.
  `Zoom.zoomify` is all of it.
- **The other animations** (linear, ease out, ease in and out) glide over a chosen time,
  worked out on the ratio so half-way from 1x to 4x is 2x, or are instant.
- **The mouse** slows by as much as the view is zoomed (what reaches `LocalPlayer.turn`
  is divided by the zoom), so the view turns as far on screen as before.
- **While zoomed**, each a switch: the game's cinematic camera, no hand, the spyglass's
  overlay (first person only, as the game draws it), and no view bobbing (on by default).

**Fullbright** (Visual, off by default) changes what goes into the game's light texture
(`LightmapRenderStateExtractor.extract`), in one of two ways:

- **Night vision**: the texture is drawn as it is with the night vision effect at full
  strength. The player does not have the effect, so there is no icon, no entry in a
  potion HUD and no flicker as it runs out.
- **Gamma**: the brightness the texture is drawn with is set past the game's limit of 1,
  to a chosen level (10 by default). It multiplies what light there is, so a dimension
  with no ambient light at all stays black where nothing is lit; night vision mode does
  not have that limit.

The darkness effect still darkens in both. Two keys, unbound by default: one switches
fullbright on and off, the other switches mode (and switches it on if it was off); both
work with the card off. A "performance" mode with a fixed light texture was left out:
the game redraws its 16 by 16 light texture once a tick, not once a frame, so there was
nothing to save. Shader packs do their own lighting and may ignore the light texture.

`GLINT_TEST_ONLY=view` runs their scenario (screenshots 220 to 226): the field of view
while zooming, and how bright a screenshot at midnight is in each fullbright mode.

### Sound controller

**Sound controller** (QoL, off by default) gives every sound its own volume, from 0 to
200%, and a mute, on top of the game's category sliders.

- **The list** on the card's page has every sound the game has loaded (well over a thousand,
  mods' and resource packs' included) under headings that open and close. A sound has no
  volume category of its own in the game (the same sound can be played in several), so
  the headings are the first part of the sound's id: Ambient, Block, Entity, Item,
  Music and so on, and a mod's name for a mod's sounds. Only the lines in view are drawn.
- **Search** matches a sound's name or its id (`block.stone.break`) and shows what
  matches with every heading open. Pointing at a sound shows its id. "Changed only"
  leaves the sounds that are set.
- **Each sound**: drag the bar (right-click for 100%), M to mute, > to play it once at
  the volume set, x to put it back. "Reset all" puts every sound back.
- **Presets**: type a name and "Save preset" (or Enter) to keep the sounds as they are;
  Load sets every sound as the preset has it, and the ones it doesn't mention go back to
  normal. Up to 24, kept in `glintclient.json` with the sounds that differ from normal.

How it is applied: `SoundEngineMixin` multiplies the volume the game works out, both as
a sound starts (`SoundEngine.play`, where a volume of nothing means the sound is not
played at all, so a muted sound costs nothing) and wherever it is worked out again for a
sound already playing, so a change is heard at once. The game holds a sound's own
volume to 1 before the category volume; Glint's multiplier comes after that. A volume
above 1 needs the audio source's own ceiling raised (`AL_MAX_GAIN`, in `ChannelMixin`),
which the audio system here accepts: the in-game test asks it what the source's volume
is after a sound at 200% and gets 2.0 back. How loud that then is depends on the audio
device; something already at full scale can clip.

`GLINT_TEST_ONLY=sounds` runs its scenario (screenshots 230 to 233).

### Velocity and the TNT timer

**Velocity** (HUD, off by default) shows how fast the player is moving, in blocks a
second or kilometres an hour: across the ground, up and down (below zero while
falling), and both together, each with its own switch.

- Speed is how far the player moved in the last game tick, so it is right on foot,
  flying, gliding, and in a boat, a minecart or on a mount (the player's position is
  the vehicle's). A move of more than eight blocks in a tick is a teleport and counts
  as nothing.
- **Smoothing** is the time constant of an exponential average over ticks; 0 shows each
  tick as it is.
- **Peak** is the fastest since it was last reset, by the button on the page or a key
  (unbound by default). The peak and the **graph** (the last 2 to 30 seconds, drawn
  from columns worked out once a tick) are of one chosen speed.
- **Target speed**: the entity under the crosshair within a chosen distance (64 blocks
  by default, with its own ray, since the game's own target only reaches a few blocks,
  and not through blocks) gets a line with its name and total speed, from how its
  position changes on this client. Other entities are moved toward where the server
  says they are over a few ticks, so their speed is right on average and a little
  uneven tick to tick; smoothing evens it out.
- `Speed` holds the arithmetic and wording, free of game classes. A line's text is
  rebuilt only when the number it shows changes.

**TNT timer** (PvP, off by default) puts a countdown above primed TNT. The TNT in the
world is found once a tick; a frame only places the countdowns of the ones in view
(`END_EXTRACTION`, then `COLLECT_SUBMITS` through the game's own text submission, so it
is drawn like a name tag). Each text is made the first time its value is shown and
kept, so a frame builds no strings.

- **Look**: text size, the color with a full fuse and the color at the end (it goes
  round the color wheel between them, so green to red passes yellow), a background
  plate with its color, a shadow, showing through blocks, and a max distance.
- **Time**: seconds, milliseconds or ticks, 0 to 3 decimals, rounded up so it reads
  nothing only at nothing. **Game ticks** reads the fuse the server sends, so it
  matches the server and stalls when the server lags. **System clock** counts down from
  the fuse the TNT had when it first appeared (or when its fuse was last set longer),
  so it is smooth and can reach nothing before a lagging server's explosion.
- **HUD list**: the nearest fuses to running out within the max distance, each with how
  far away it is. It is the card's HUD element, placed in the HUD editor.
- **Warning sound**: a tick for the soonest fuse within a chosen distance, from a second
  apart down to every other tick, rising in pitch.
- **Blast radius**: a ring level with the TNT, or three rings as a sphere. The server
  does not send a TNT's explosion power, so the radius is a setting: 8 blocks, as far
  as ordinary TNT can hurt.
- Primed TNT only: a TNT minecart has no fuse to read until it is lit.

`GLINT_TEST_ONLY=motion` runs their scenario (screenshots 250 to 255).

### Map previews

**Map previews** (QoL, off by default) shows what is on a filled map without holding it.

- **In the tooltip.** `ItemStackMixin` gives a filled map a tooltip picture where the
  game has none (`ItemStack.getTooltipImage`), and Fabric's
  `ClientTooltipComponentCallback` turns it into the drawn part, so it shows in every
  inventory and container, other mods' included. The size is a setting (32 to 256).
- **Map info** under the picture: the map's number, its scale and whether it is locked.
  The game's own tooltip already says some of that, depending on the map and on advanced
  tooltips (F3+H), so only what it leaves out is added and each fact is there once.
- **Always show** draws the map in its slot in place of the item
  (`AbstractContainerScreenMixin`, around the one call that draws a slot's item, so the
  count still goes on top), and the same on the HUD's hotbar and off-hand slot
  (`HudMixin`, in `extractSlot`).
- **While holding a map**, a small picture on the HUD: the card's HUD element, placed
  and sized in the HUD editor.
- **Markers** (players, banners, a treasure map's cross) can be left out. The game's map
  drawing for screens skips markers that item frames don't show, players among them;
  the previews' own copies are all marked to show.
- **Nothing is drawn twice.** The picture is the game's own texture for the map
  (`MapTextureManager`), which it uploads only when the map changes. Glint keeps the
  marker list and the info text per map and refreshes them once a tick at most.
- **A map the client was never sent.** A server sends a map's picture once the player
  carries it, so a map in a chest that was never carried has none: the tooltip says so.
  In singleplayer the map is read from the world instead, on the server's thread, and
  handed to the client as the server would (asked again every two seconds at most).

`GLINT_TEST_ONLY=maps` runs its scenario (screenshots 260 to 264).

### Texture Builder

**Texture Builder** (QoL, off by default) places from several hotbar slots at once, for
walls and paths of mixed blocks. With the card on, a key (unbound by default) or the
button on its page turns building on and off; it starts off each time the game does and
goes off when a world is left. A line on the HUD says "Texture Builder: ON (Random)",
placed in the HUD editor.

- **What it does** is select a hotbar slot, the moment before the game handles a use
  click on a block (`MinecraftMixin`, at the head of `Minecraft.startUseItem`). The game
  then places from that slot as it would after a press of its number key, and sends the
  slot change and the placement the ordinary way, in that order. Nothing else is sent,
  so it is the same in survival, creative and on a server. The slot stays selected.
- **When it acts**: only while the slot in hand is in the pool and holds a block. A
  tool, food, or a slot kept out of the pool is left to the player.
- **Random**: a slot for every block, each as often as its weight (0 to 100).
  **Cycle**: the pool's slots in order. **Gradient**: from the pool's first slot to its
  last over a chosen number of blocks, choosing between two neighboring slots by chance
  so one texture thins out into the next; at the end it stays, starts over or goes
  back. Cycle and gradient move on only when a block really went down (the game said
  the click did something, and outside creative the stack is one smaller).
- **The pool** (`PoolSetting`, drawn by `ui/PoolRow`): a switch and a weight for each of
  the nine slots, with what each holds right now beside it. Slots that are empty or
  hold something that isn't a block are passed over.
- **Presets**: "Save preset" keeps the switches and weights under a name ("Stone wall",
  "Path"); Load brings them back. Up to 24, kept in `glintclient.json`.
- **Refill** (its own switch, off by default): when the last block of a slot is placed,
  the same block is moved up from the inventory with the click a number key makes over
  an inventory slot. That is an inventory click with no screen open, which a strict
  server may object to. Creative never runs out, so there is nothing to refill there.
- **In the inventory**: while the card is on, a button in the corner of the inventory
  screen (survival and creative) opens the Texture Builder's page.
- `TexturePool` holds the picking, free of game classes.

`GLINT_TEST_ONLY=builder` runs its scenario (screenshots 270 to 272), placing real blocks.

### Enchant glint

**Enchant glint** (Visual, off by default) gives the enchantment glint a color (one
color, a rainbow, or the texture's own), a speed, an intensity and a scale, set apart
for five kinds of item: weapons, tools, armor (held and worn), books, and everything
else. Each kind is Custom, left as the game's own, or has no glint at all.

With a kind's speed at 0 the pattern holds still, and three more rows appear for it:
where it stops across and down (added to the scroll in the texture matrix), and a
preview, which is a real item of that kind drawn by the game at three times its size
(`ItemPreviewSetting`, `Rows.ItemPreview`). **In inventories, the hotbar and the armor
HUD** chooses the glint of items shown in slots (inventory and container screens, the
cursor, the HUD's hotbar, the Armor status HUD) and nowhere else: the same as
everywhere, the game's regular glint, or none. `AbstractContainerScreenMixin`
(`extractSlots`, `extractCarriedItem`), `HudMixin` (`extractSlot`) and `ArmorHud` mark
the time those are drawn, and an item resolved for the GUI in that time is either told
it has no foil or given no kind, which leaves it to the game's own render type. **Where
the color lies on worn armor** (Armor section) chooses the pattern worn armor is
painted from: the wide bands the game uses on items (the default, and the whole of
what the Classic Glint resource pack changes on 26.3; with Color from set to The
texture's own colors the result is the pack's), or the game's thin lines. A color too
bright for the texture is brought down as a whole, never one part at a time, so a high
Intensity spreads the full color over more of the pattern without shifting its hue.

The menu opens from its key, from a Glint button in the corner of the Options screen,
and from the same button in the corner of the pause menu. Opened from a screen that
pauses the game it keeps the game paused (`MenuScreen.isPauseScreen` follows its
parent); opened in play it does not pause.

**Pins.** Every card has a pin beside its settings button (P with the keyboard). What
is pinned is listed in the sidebar's Pinned section and gets a button of its own on
the pause menu, under the Glint button, that opens its settings page directly (up to
eight). Pins are saved with Glint's settings as `pinned`: `card:<feature id>` or
`mod:<mod id>`, in the order pinned.

**How 26.3 draws the glint.** There is no separate glint pass for items any more: the
item's own shader samples a second texture, `GlintSampler`, at `TextureMat * UV`, and
adds its square to the item. Which texture and which matrix come from the render type
(`RenderTypes.itemCutoutGlint(atlas)` and its relatives). Worn armor, shields and
tridents have glint render types of their own, picked on the spot.

**What Glint changes.** Nothing is drawn by Glint and no shader is touched. For each
kind it makes a copy of the game's glint render type, the first time it is needed
(`EnchantGlint.derive`, through three accessor mixins): the same pipeline and the same
everything, except

- the glint texture is one of Glint's ten (a kind's, for items and for worn armor),
  with the color and intensity painted into its pixels. The shader adds the square of
  the texture, so a pixel holds the square root of what should be added. A setting
  change repaints the kind's two textures; a rainbow repaints them once a tick, and
  only while something of that kind is being drawn;
- the texture matrix is the game's own (same tilt, same periods), with the speed
  multiplied and the scale divided.

**Which kind.** The stack is known where the game asks whether an item glints
(`CuboidItemModelWrapper.update` and `SpecialModelWrapper.update`, `ItemModelWrapperMixin`):
"no glint" answers no there, and the kind is put on the layer the item is drawn in
(`LayerRenderStateMixin`). From there it travels two ways:

- an item's baked quads are queued and their render type is chosen later, so the queued
  record carries the kind (`ItemSubmitMixin`, set in `SubmitNodeCollectionMixin`, read in
  `ItemFeatureRendererMixin` where `itemGlintRenderType()` is asked for);
- shields, tridents and worn armor choose their render type at once, so while a layer
  submits itself, or `EquipmentLayerRenderer` asks for armor's, the kind is the "current"
  one and `RenderTypesMixin` hands the copy out. A thrown trident is a weapon
  (`ThrownTridentRendererMixin`). With no kind known the game's own type comes back.

Weapons are swords, spears, bows, crossbows, tridents, maces and shields; tools are
pickaxes, axes, shovels, hoes, shears, fishing rods, flint and steel and brushes; armor is
anything worn on the body; books are the four kinds of book.

**The pattern** is the game's own glint texture read from the built-in pack, so a
resource pack's glint does not change Glint's look unless "Use the resource pack's glint
texture" is on, which reads the pattern through the resource packs instead. "One color"
and "Rainbow" take only the pattern's brightness; "The texture's own colors" keeps its
colors, so with the pack's texture on it is the pack's glint at Glint's speed and scale.

**Resource packs.** A pack's models, 3D ones and ones chosen by an item's components
(the game's own replacement for CIT) included, are drawn through the same item path
with the same render types, so they get the glint of their item's kind. Tested with
"3D Tools by Mickey Joe". Packs in the old OptiFine CIT format need a mod to load at
all; none was tried.

**Shader packs (Iris).** The copies use the game's own pipelines, which is what Iris
maps to a pack's programs, so a pack draws them as it draws the game's glint, and the
texture matrix reaches it. The texture does not: Iris's program asks the texture
manager for the game's glint texture by name each time it is bound, whatever the render
type holds. So while one of Glint's copies is being drawn (`PreparedRenderTypeMixin`
knows it by its name), that question is answered with the kind's texture
(`TextureManagerMixin`). The game itself never asks at that moment. Tested with Iris
1.11.7 and Complementary Reimagined r5.9.3 and MakeUp-UltraFast 9.6, alone and with the
3D pack. How a color then looks is the pack's business: Complementary shows a custom
color more weakly on the 3D sword than the game does.

**Worn armor is faint.** The game's glint texture for worn armor is about a third as
bright as the one for items, and the shader squares it, so the game's own glint on
armor is about a tenth as strong. Glint keeps that at 100%. Intensity goes to 1000% so
a color can be made to show on armor; on light armor (diamond) a red or yellow glint
still shows little, because it is added to a surface that is already bright.

If the game's render types are not as expected (another mod's changes, say), copying
is given up for the session, the glint is left as the game draws it, the log says why
and the card's page says so.

`GLINT_TEST_ONLY=glint` runs its scenario (screenshots 280 to 291): every kind in the
hand, a shield, a trident, worn armor, the inventory, and the color measured on screen.
`GLINT_TEST_SHADERPACK=<zip>` (with `-Piris`) and `GLINT_TEST_RESOURCEPACK=<zip>` run it
on a shader pack and a resource pack; `GLINT_TEST_LABEL` names the screenshots.

### Block outline

`features/BlockOutline`, off by default, in Visual. The outline of the block looked at
in any color and thickness (1 to 10 px), a see-through fill over the block's faces, and
a rainbow that runs both through the hues at their own opacity.

- **Hook.** Fabric's `LevelRenderEvents.BEFORE_BLOCK_OUTLINE`. With the card on, Glint
  returns false (the game skips its own outline) and submits the same shape itself:
  `submitShapeOutline` for the lines, in the render type the game would have used, and
  `submitCustomGeometry` with `RenderTypes.debugQuads()` for the fill. It follows the
  block's real shape (stairs, fences, a torch), not a cube.
- **Fill.** Each box of the shape, drawn 0.002 outside the block so it doesn't flicker
  against the faces.
- **Not done.** Showing through walls, and a separate look for the high contrast
  outline option: with the card on, that option's second outline isn't drawn.
- **Test.** `GLINT_TEST_ONLY=outline`: looks at a stair, checks the game's outline is
  left alone while off and Glint's is drawn while on, and that nothing is drawn looking
  at the sky; screenshots 260 to 262.

### Notes and calculator

**Notes** (QoL, off by default) opens over the game with a key (unbound by default) or
the Open button on its page: `ui/NotesScreen`, a screen that never pauses, with a light
veil and no blur, so the game goes on in view behind it. Escape closes it; it opens
again on the tab and note it was left on.

- **Typing** goes into the game's own text boxes (`EditBox`), so the caret, selection,
  copy and paste and the keyboard's text input work as they do in chat. Tabs, buttons
  and checkboxes are drawn by the screen; each puts its rectangle on a list as it is
  drawn, and a click is looked up in that list (`NotesScreen.locate` is the same list,
  for the in-game test).
- **Notes** (`notes/NoteBook`): any number, each with a name and lines. A line is plain
  text or a checklist item: click a line's dash to give it a box, click the box to tick
  it, right-click to make it plain again. Enter starts the next line (a checklist item
  after a checklist item), Backspace in an empty line removes it, the arrows move
  between lines. A note belongs everywhere or to the world or server it was made
  "This world's" in (the world's name in singleplayer, the address on a server, as
  saved coordinates do); a world's notes are only listed there.
- **Pinned notes** are drawn on the HUD, one under another: the card's HUD element,
  placed in the HUD editor. A pinned note shows its name, how many of its boxes are
  ticked (2/5), and its lines up to a chosen number; ticked items can be left out.
- **The file.** Notes are kept in `config/glintclient-notes.json`, apart from the
  settings: they are not settings and can get long. It is written when the overlay
  closes and with the periodic save, through a temporary file. A file that can't be
  read is left alone and changes go to a `.new` file beside it.
- **Calculator** (`notes/Calc`): `+ - * / % ^`, brackets, sqrt, abs, floor, ceil, round,
  min, max and pi. A number can end in `k` (a thousand), `s` (a stack of 64), `sb` (a
  shulker box, 1728) or `dc` (a double chest, 3456), so `3sb + 12s` is 5952. The answer
  shows as it is typed; Copy copies it, Enter keeps the line in a list of the last
  eight, and a click on a kept line brings it back. A mistake is named ("Can't divide
  by zero", "Missing )"), never guessed at.
- **Converter** (`notes/Stacks`): a number of items (or a calculation that comes to one)
  as stacks, as shulker boxes and as double chests, for stacks of 64, 16 or 1, and how
  many slots it fills: 5000 is 78 stacks + 8, 2 shulker boxes + 24 stacks + 8, or
  1 double chest + 24 stacks + 8. A click on a line copies it.

- **Materials** (`notes/MaterialBook`): lists of items with how many are needed. Type an
  item's name (or its id, with spaces for underscores, so "iron block" finds Block of
  Iron) and pick from the items it matches, with an amount that can be a calculation
  (`2s`). The list shows five at a time and the mouse wheel goes through the rest (the
  Crafting tab's list too); Enter takes the one at the top. Each line shows how many are carried, how many are needed (a box to type
  over) and how many are left to get, or Done. What is carried is the main inventory,
  hotbar, armor and off hand, counted again only when the inventory changes
  (`NoteItems.have`, by `Inventory.getTimesChanged`). The same item added again adds
  to what it needs. A list belongs everywhere or to one world, like a note, and is kept
  in the same file under `materials`.
- **Pinned materials** are part of the same HUD block as pinned notes: the list's name
  and how many of its items are done (1/2), then each item with what is left to get in
  front of it, ticked once enough is carried. It follows the inventory with the overlay
  closed. "Leave out ticked items" leaves the done ones out.
- **Litematica** (`notes/Litematica`): a material list as Litematica writes it, the text
  table or the CSV, brought in three ways: pasted from the clipboard ("Paste list"),
  picked from the lists in `config/litematica` ("Litematica", files named
  `material_list*`, newest first), or dropped on the window. The amount taken is the
  Total column. Those files name items as the game shows them, not by id, so each name
  is looked up among the items' names in the game's language; a name no item has is
  kept on the list by name, marked "Not an item", and said in the message. It is not
  matched to something close. A list is brought into the open list if that is empty,
  and otherwise becomes a list of its own.
- **Crafting** (`notes/Breakdown`): pick an item and a number, and get the raw materials
  for it, by crafting recipes all the way down, with a button that puts them on a
  materials list. What a craft leaves over (four planks from a log when two were
  needed) is used before more is crafted, and what is left at the end is listed. An
  item is raw when it has no crafting recipe, or when it is the unit something is packed
  from: nine ingots come out of an iron block, so a block is nine ingots and an ingot is
  raw. Of several recipes the one named after the item is taken first. An ingredient
  that takes any of several items (any planks) counts as the first of them. Smelting
  and other stations are not followed: what they make is raw here.
- **Which recipes.** The client is not sent the game's recipes any more, only what the
  recipe book shows. In singleplayer the world's own recipes are read (the tab says
  "Using this world's N crafting recipes"). On a server only the recipes the recipe
  book has unlocked are known, and the tab says so; an item with none is listed as it
  is, with "No crafting recipe ... is known here", never guessed at (`NoteItems.recipes`,
  from `RecipeDisplay`s either way).

`GLINT_TEST_ONLY=notes` runs their scenarios (screenshots 300 to 304 and 310 to 318).

Not built yet: CPS and ping HUDs; low
fire. owo-config mods aren't
read natively (owo-lib has no build for Minecraft 26.3 to work against); they open
their own screen.

### The Cosmetics page, and what it shares with the launcher

The menu's Cosmetics page (`ui/CapesPage`) has what the player wears, which stays at
the top; the capes to wear (the catalog's and
the player's own uploads, which are added, renamed and deleted in the launcher); the
wavy switch and sliders with a reset; and the switch for other players' capes. The
launcher's Cosmetics page has the same choices, and a change in either shows in the
other:

- **The cape worn** is the player's record with the cape service. The mod changes it
  as the launcher does: Mojang's server-join handshake with an id the service issued,
  then a service token (`CapeService.equip`). The cape goes on at once and comes off
  again, with the reason shown, if the service refuses. While the page is open the
  record is read again every ten seconds; the launcher looks every fifteen seconds
  and whenever its window comes to the front.
- **How capes look** (wavy, flow, wind, wave intensity, wavy distance, other players'
  capes) is one file, `shared/capes.json` in the launcher's data folder, which the
  launcher names when it starts the game (`-Dglintclient.shared`). Each side looks at
  it about twice a second and writes it whole when its own settings change
  (`CapeSettingsFile` here, `LocalSettings` in the launcher's `capes.rs`). What the
  file holds wins over the mod's own config when the game starts, so the settings are
  the same in every instance. Started outside the launcher there is no such file and
  the settings are only the mod's own.

## Building

Needs a JDK 25 installed somewhere Gradle can find it; any Java 17+ can start the build.

```sh
./gradlew build                 # compiles, runs unit tests, writes build/libs/glintclient-<version>.jar
./gradlew runClientGameTest     # starts the real game, clicks through the menu and HUD editor, saves screenshots
./gradlew runClient             # a development client to play in
./gradlew installToInstance -Pinstance=<id>   # copy the jar into a Glint launcher instance (Windows)
```

The in-game test runs with Sodium, Lithium, FerriteCore, ImmediatelyFast and Entity
Culling loaded, so a conflict with any of them fails the test. Its screenshots are in
`build/run/clientGameTest/screenshots`.

## Adding a feature

1. Extend `Feature`, or `TextHudElement` / `HudElement` for something drawn on the HUD.
2. Declare its settings as fields with `setting(new BoolSetting(...))` and friends:
   `BoolSetting` (switch), `FloatSetting` (slider), `ChoiceSetting` (dropdown of an
   enum), `ListSetting` (dropdown of names), `TextSetting` (typed text or number),
   `ColorSetting` (color picker), `KeySetting` (key binding), `GridSetting` (a small
   pixel drawing with presets), `KeyedSetting` (a switch and scale for each of a long
   list), `RulesSetting` (a list of matching rules the player makes) and `ActionSetting`
   (buttons that fill in other settings). Call `group("Name")`
   before a run of settings to put them under a heading. A heading is a section: a click
   on its name folds it away or opens it (the arrow after the name points up while open,
   down while folded), and which are folded is kept in Glint's own settings
   (`GlintSettings.folded()`). `setting.shownWhen(...)` lists a setting only while
   something holds.
3. Give it a category (which sidebar section lists it) and, if you like, an `icon()`.
4. Register it in `GlintClient.registerFeatures()`.

The menu card, settings page, search results and config file entry all come from that
declaration. Settings are saved to `config/glintclient.json`.

HUD elements are drawn every frame. Keep `update()` cheap: compare against the last
value and only build a new string when it changes. `FpsHud` and `CoordinatesHud` show
the pattern.

## The menu

`ui/MenuScreen` owns the frame and the input; what fills the main area is a `Page` of
`Widget`s (`Card`, the setting rows in `Rows`, the smaller pieces in `Parts`), all drawn
through `Canvas`. A new kind of setting needs one new row class in `Rows`.

- **Scale.** The menu draws in its own pixels, sized by `MenuScale`: it follows the GUI
  scale where its layout fits, and otherwise picks the nearest whole number of screen
  pixels that does, so it is never tiny and never off screen.
- **Animation.** Every animated value eases by elapsed time (`Canvas.approach`) inside
  the draw call. There are no timers or tick handlers, so nothing runs when the menu is
  closed. Settings > Animations turns them off.
- **Key bindings.** Click a binding's box, then press a key or a mouse button, holding
  Ctrl, Shift or Alt for a combination ("Alt + Left Button"). A modifier pressed and let
  go by itself is bound on its own (Right Shift opens the menu). Escape unbinds it
  ("Not Bound"); clicking somewhere else leaves it as it was. A combination is stored as
  `alt+key.mouse.left`; the game's own binding gets only the key, which Controls shows,
  and `KeySetting.pressed`/`held` add the modifiers. A plain key works whatever else is
  held, so a key pressed while sprinting with Ctrl still counts. Either Ctrl, Shift or
  Alt counts.
- **No cut-off text.** Names, descriptions, card text, page headers, search results and
  info rows wrap onto more lines (`Canvas.wrap`) and the row or card grows; the cards of
  one grid row take the tallest one's height. An open dropdown is as wide as its longest
  option, growing left from its box and staying inside the menu. A closed choice box and
  a text field still shorten what they show.
- **Keyboard.** Type to search (Enter opens the best match). Tab or the arrow keys move
  a selection; Enter or Space use it; Left and Right change sliders and choices. Escape
  goes back one step: settings page, then search text, then the menu.
- **HUD editor.** Part of the same screen (`ui/HudEditor`): the menu steps aside, and
  Escape comes back. Drag to move, drag a corner or scroll to resize, right-click to
  reset. A dragged element snaps to the screen's edges and center and to other elements,
  with a guide line running to whatever it lined up with; Shift places freely. Tab picks
  an element, the arrows nudge it, plus and minus resize it, Delete resets it.
- **Icons.** `ui/Icon` holds them as 12 by 12 text drawings, made into one texture the
  first time the menu opens.
- **Tests.** The in-game test asks the menu where things are (`MenuScreen.locate`) and
  clicks there, at GUI scales 1 to 4. HUD elements are `hud:<id>`, their corners
  `hud:<id>#corner0` to `corner3`.

### A window over the game

The menu is not a screen of its own to look at: whatever it was opened from (the title
screen, the pause menu, the game) goes on being drawn behind it, the way the game draws
its own overlays (`MenuScreen.extractBackground` draws the parent with the cursor
nowhere, then a light dim). `MenuScale.popout` picks how many screen pixels a menu
pixel is so the window is about two thirds of the game's window whatever the GUI scale;
only in a small window does it take up more. It grows the last few percent as it
opens, and a click beside it closes it.

The sidebar has two groups that fold (kept in `GlintSettings.folded` as `nav/mods` and
`nav/personalization`), and Edit HUD and Settings at the bottom:

- **Mods & Options.** *Mods*: Glint's features, under a row of filters (All, HUD, PvP,
  QoL, Visual; `Parts.Chips`, the page's fixed header). *Pinned*. *Other mods*.
  *Profiles*: the launcher's keybind profiles, each with a button that switches to it.
- **Personalization.** *Theme*: the menu's look, an accent for the game alone, and the
  title screen's pictures. *Cosmetics*: capes, and a button to the skins screen.
  *Preferences*: the menu key, animations, sounds, and which of the game's screens are
  Glint's.

Theme, Preferences and Profiles are made of `GlintSettings`' own settings, by the
heading each is declared under (`MenuScreen.HOMES`); the Settings entry lists the
headings that are left. A search hit on one of those settings goes to its page.

In the test, sidebar entries are `nav:mods`, `nav:theme` and so on, the groups
`group:mods` and `group:personalization`, a filter `chip:hud`, a profile
`profile:<id>#use`, a look `looks#glass`.

### Menu theme: dark, light, glass, Minecraft

Theme > Menu theme (`GlintSettings.menuTheme`, a `Theme.Look`). Dark is the launcher's
navy; Light is the same layout on white; Glass is see-through, with the game blurred
behind it (the game's own menu blur, so its strength is the game's accessibility
setting); Minecraft is the game's grey, its font and stepped corners. `Theme`'s color
fields are the dark ones everywhere except while the menu draws: `MenuScreen` calls
`Theme.enter(look)` before drawing and `Theme.leave()` after, so the HUD and the
screens drawn over a picture never change color. The accent is fitted to each look's
background (`LauncherAppearance.accent`: lightened on dark, darkened on light).

"Own accent color in game" gives the game an accent that is not the launcher's
(`LauncherAppearance.ownAccent`); switched off, the game follows the launcher again.

The first three looks are smooth: rounded shapes with soft edges, a smooth typeface
and smooth icons. Everything goes through `Canvas`, which asks `ui/Smooth`, so no
widget knows which it is in.

- **Icons.** In the smooth looks the icons are the launcher's (Lucide, ISC license in
  `assets/glintclient/ui/icons-license.txt`), not the 12 by 12 drawings. `tools/make-icons.mjs`
  flattens each one into plain pen strokes on Lucide's 24 by 24 grid
  (`assets/glintclient/ui/icons.txt`; the table of which Glint icon is which Lucide icon
  is at the top of the script, and an icon Lucide lacks is drawn there by hand). The
  mod holds no SVG reader: `IconAtlas.smooth(side)` inks each pixel by how far its
  middle is from the nearest stroke, for exactly the screen pixels the icon covers, so
  an icon is as clean at one scale as at another. An icon with no line in the file
  falls back to its 12 by 12 drawing. The Minecraft look keeps the 12 by 12 drawings.

- **Shapes.** The game draws rectangles and pictures, nothing curved. A rounded corner
  is a small picture of a circle with a soft edge, made for the exact number of screen
  pixels the corner covers and drawn one to one (`Smooth.corner`), white and tinted
  when drawn. `Canvas.pixels` is how many screen pixels one canvas unit is; the menu
  sets it from its own scale and the GUI scale. A stepped radius of 1 becomes 3 units,
  2 becomes 5; switches are pills.
- **Text.** Inter Medium for ordinary text, or Figtree Medium by the Font setting on the
  Theme page (`GlintSettings.menuFont`, a `Theme.Typeface`; its files are
  `font/figtree_text_N.json` and `figtree_bold_N.json`, and a new face is two TTF files,
  a line in `tools/make-fonts.py` and an entry in the enum), and Archivo Expanded Bold, the launcher's
  heading face (width 125, weight 700), for headings, Glint's name, and the buttons of
  the title screen and pause menu (`Canvas.wideText`, `Canvas.heading`). Both are
  TrueType providers with the game's font behind them for letters Archivo lacks; OFL
  license beside them. The game draws text from pictures of the letters and samples
  them unsmoothed, so a letter is only clean when its picture was made for exactly the
  screen pixels it covers: a picture made at 4x and shown at 2x or 3x loses rows and
  looks grainy. So there is one font per scale, `font/text_N.json`, `wide_N.json` and
  `head_N.json` for N = 1 to 8 screen pixels per unit (written by `tools/make-fonts.py`,
  which also makes the Expanded Bold file from the variable font), and whoever draws
  asks for the one that matches: `Smooth.font(minecraft, pixels)`. The menu asks with
  its own scale, the title screen and the restyled screens with the GUI scale. Text
  must not be drawn under a scaled pose: use a font of the right size instead
  (`head` is 14 tall). `Smooth.font` is a `Font` that answers "the default font" with
  Archivo, and the menu puts it in the screen's own `font` field (`ScreenAccessor`), so
  every width and every draw in the menu uses it without saying so. Changing the style
  lays the menu out again on the next frame.
- **Bold, and thin lines.** Two things the game does that only show with a smooth font
  and screen-pixel drawing. It has no bold letters and draws each one twice a whole GUI
  pixel apart, which leaves a gap between the copies of Archivo's thinner strokes:
  `FontBoldMixin` draws the second copy about two fifths of a unit over in Glint's fonts
  (`Smooth.boldOffset`). And it works out the area each drawn thing covers by rounding
  the corner down and the size up, so something thinner than a GUI pixel (an outline in
  the menu when the menu's scale is below the GUI scale, as at 2560 by 1440 with GUI
  scale 4) can be taken not to touch what is under it and be drawn behind it:
  `ScreenRectangleMixin` makes that area the whole pixels the thing touches.
  `GLINT_TEST_ONLY=big` photographs the menu at that size.
- **Buttons on the restyled screens.** Their names are in the wide face when every name
  on the screen fits its button in it, and otherwise all in bold at the ordinary width
  (`font/bold_N.json`; the multiplayer screen, for "Direct Connection"), so a row is
  never in two faces. A button that is not one of the game's own classes, or has no
  words (another mod's icon button on the resource packs screen), is left as it is
  (`ScreenSkin.drawsItself`). While the player has the original main menu up, the
  screens it leads to are the game's own as well.
- **Glint's name.** `Smooth.wordmark` draws "Glint" from the letters' outlines
  (`assets/glintclient/ui/wordmark.txt`, also from `tools/make-fonts.py`) for the exact
  pixels it covers: on the title screen, and on the startup screen, where no font is
  loaded yet.
- **Not yet smooth.** The HUD, the notes overlay and the chat tabs use the game's font
  as before.

### Sounds

`ui/UiSounds`. The launcher's short sounds (`assets/glintclient/sounds/ui`, declared in
`sounds.json`) in Glint's menu and screens: pointing at something, a click, a switch
going on or off, changing page, going into a world, and one each for what a click
does: opening (the menu, a settings page, a list of choices), closing or going back,
choosing one of several, a slider's notches (higher the further along), a section
folding and unfolding, saving or adding, and deleting or resetting. A control says what
its click is with `UiSounds.next`, `toggled`, `folded` or `labelled`, and the screen
then calls `UiSounds.click`; with Glint's sounds off that is the game's own click. A
button with words on it (`Parts.Buttons`, `ActionRow`, `TitleButton` and so the game's
buttons on the restyled screens) is sorted by `UiSounds.forLabel`: by the game's own
name for it where it has one (`selectWorld.delete`, so every language works), and by
the words. Preferences has the switch and a volume.

Two tracks, both driven once a tick by `UiSounds.tick`: the launcher's quiet track
before a world is entered, and a held chord (`music/menu.ogg`) for as long as Glint's
menu is open, during which the title's track waits silent. Each fades in and out and
has its own switch and volume. They play as interface sounds (the game's Master and UI
sliders), not as the game's music: a player with the Music slider at nothing, which is
common, heard no title track when it was the game's menu music. `MinecraftMixin`
answers `getSituationalMusic` with nothing in place of `Musics.MENU` while Glint's
track is on, so the two never play together. The engine only sets a playing sound's
loudness when asked, so a fade ends each step with `refreshCategoryVolume(UI)`; that
also works while the game is paused, when ticking sounds are not ticked. Music in a
world is the game's. `tools/make-sounds.mjs` makes the OGG files from the launcher's
generator. Sources and licenses: `assets/glintclient/sounds/credits.md`.

### The pause menu and the lists of worlds, servers and resource packs

`ui/title/ScreenSkin`. None of the four is replaced: the game's screen stays and does
everything it did, and Glint changes what is seen. Each of the game's buttons is hidden
and a `TitleButton` put in its place that presses it, so what a button does, when it is
greyed out and whatever another mod added all still hold. The background is Glint's
(the title screen's picture before a world, the blurred game in one), lists sit on a
panel with a rounded highlight (`AbstractSelectionListMixin`), search boxes are rounded,
and the game's own text on the three list screens is drawn in Glint's typeface
(`FontMixin`: asked for its default font there, the game is handed Glint's).

The pause menu is also laid out afresh: a column on the left as on the title screen,
"Glint mods" in it, the game's small square buttons in a row beneath, and a button for
each pinned feature or mod at the top right. Opening Glint's menu from it leaves the
pause menu in view behind the window.

Preferences > Screens > "Pause menu layout" chooses how it is laid out
(`GlintSettings.pauseLayout`):

- **Left** is the column at the side.
- **Centered** (`ScreenSkin.pauseMiddle`) is one column in the middle under Glint's
  logo: back to the game, Glint mods, options, leaving, each with its icon beside its
  name. The game's other buttons (Advancements, Statistics, Open to LAN and whatever
  else it has) are small quiet buttons in the bottom right corner, and its square ones
  a row at the top right over the pins.
- **Compact** (`ScreenSkin.pauseCompact`) is four small buttons in the middle and
  nothing else: back to the game, options beside Glint mods, leaving. The dim behind
  is lighter.

"Pause menu button size" is Small, Medium or Large on every layout. "Leave button under
the cursor" (Centered and Compact, on by default) places the button that leaves the
world exactly at the middle of the window. The game puts the cursor there when the menu
opens (`MouseHandler.releaseMouse`), so Escape and one click leaves, at any GUI scale;
the in-game test checks scales 2, 3 and 4. Nothing slides in there, so the button is
under the cursor from the first frame. Off, the stack is centered as a whole. On Left
and Centered four switches take things away: the logo, the icons, the lesser buttons
and the pins. "Behind the pause menu" is blur and dim, dim only, or nothing. A stack's
names are all in one face: the wide one if every name fits, bold at the ordinary width
if any does not (`ScreenSkin.oneFace`). `GLINT_TEST_ONLY=pause` runs the restyled
screens alone, with pictures of every layout, three of them in a 2560 by 1440 window.

Each has a switch under Preferences > Screens; off, the screen is the game's own.

### The launcher's look

The launcher writes what is chosen in its Appearance tab to `shared/appearance.json`
(`Appearance::share` in `glint-core/src/config.rs`), on start and on every change.
`theme/LauncherAppearance` reads it when the game starts and looks again once a second,
so a change in the launcher recolors a running game.

- **Accent.** Applied to `Theme.ACCENT`, `ACCENT_HOVER` and `ON_ACCENT`, which the menu
  reads every frame. A color too dark to read on the menu's background is lightened to
  4.5:1, as the launcher does for its dark theme.
- **Not recolored.** A feature's default colors are taken from the theme when the game
  starts, and a color already saved in an instance's config stays as saved.
- **The rest** (theme, the launcher's Home background, weather) is kept in
  `LauncherAppearance.current()` but not used in the game: the title screen has pictures
  of its own. The menu itself stays dark.
- Started without the launcher there is no shared folder, and the colors are those of
  `branding/tokens.json`.

### The title screen

`ui/title/GlintTitle`, on by default (Settings > Screens > Glint title screen). A
picture of the game filling the screen, Glint's mark and a column of buttons on the
left, shortcuts top right, the versions bottom left, and the player on the right.

- **Not a screen of its own.** The game's `TitleScreen` stays; `TitleScreenMixin` hands
  its drawing to `GlintTitle.draw`. On the first frame after the screen is built (mods
  add their buttons after it is built) everything the game and other mods put there is
  hidden, and Glint's `TitleButton`s are added. Singleplayer, Multiplayer, Quit and the
  settings shortcut press the game's hidden buttons, so the game's own logic (a banned
  account, demo mode) still applies.
- **Buttons.** Left: Singleplayer, Multiplayer, Glint mods, Original main menu, Quit
  Game. Top right: the music's speaker, Screenshots, the game's Options, Resource packs,
  and the account (face and name). Bottom right, when there is more than one picture:
  the next background.
- **The speaker** mutes the title screen's music with a click (`titleMuted`, also a
  switch under Preferences > Sounds) and the mouse wheel over it changes the track's
  volume, five percent a notch, never to nothing. Muted, Glint's track waits silent and
  the game's own menu music is held back too (`UiSounds.holdsMenuMusic`), so the button
  also works with Glint's track switched off.
- **Original main menu** shows the game's screen as it was, with Realms, Language,
  Accessibility and any button another mod added, plus one "Glint menu" button to come
  back. It lasts until then or until the game closes; the setting is the permanent
  switch.
- **Backgrounds** (`Backgrounds`). One picture comes with Glint
  (`textures/title/default.png`, taken in game with the tool below). The player's own
  are PNG files in `shared/backgrounds`, added in the launcher (Settings, Appearance,
  which converts and scales them; `glint-core/src/backgrounds.rs`), and the choice is
  the file name in `selected.txt` there, which both sides read and write. The picture
  covers the screen whatever its shape, is sampled smoothly (`SmoothTexture`), and
  slides a little against the cursor.
- **The player** is the game's `PlayerSkinWidget`. The body is turned a little toward
  the buttons; the head (the `head` part of its two models, through
  `PlayerSkinWidgetAccessor`) follows the cursor. The figure is drawn facing out of the
  screen, so a turn toward the right of the screen is a negative `yRot`. With the
  cursor (or the keyboard) on the player a rim in the accent color is drawn around
  them (`Silhouette`) and a click opens the cosmetics screen. The rim follows the
  figure's real shape: the figure is drawn once more into a picture of its own
  (a picture-in-picture renderer registered with Fabric), flat and unlit, with a copy
  of the skin that is white wherever the skin is opaque, and that picture is placed
  twelve times around the figure before the figure itself is drawn. (The game's
  outline render type can't be used for this: models drawn with it are set aside for
  the glowing-entity pass, which a picture-in-picture never runs.)
- **Frame rate.** The game holds menus outside a world to 60 frames a second, which
  makes anything following the cursor trail it on a faster display.
  `FramerateLimitTrackerMixin` lifts that while Glint's title screen, menu, cosmetics
  screen or screenshots are showing; the player's own frame rate setting applies
  instead. (Drawing the screen takes about a
  tenth of a millisecond; the test logs it.)
- **Panels.** `ScreenshotsScreen`: this instance's screenshots a page at a time, each
  shrunk off the game's thread; click for the full picture, arrows to step, Copy,
  Delete (asks once more), Open folder.
- **Cosmetics** (`CosmeticsScreen`, from a click on the player or the account button).
  Two tabs. *Skins*: the skins saved in the Glint launcher, read from its own folder
  (`meta/skin-library` beside the shared folder; `library.json` plus one PNG per skin,
  named by the PNG's SHA-1), each drawn flat from its front. A click sends the skin to
  Minecraft's profile service (`cosmetics/SkinApi`, the same calls the launcher makes,
  with the access token the game was started with) and, once accepted, shows it on the
  title screen and on the player's own figure in a world straight away
  (`cosmetics/Skins`: the picture just uploaded is drawn in place of the one the game
  looked up at start; other players see it when they next load the skin). A PNG
  dropped on the window is added to the library, slim arms noticed from the skin's
  empty arm column. *Capes*: Glint's (the catalog and the player's uploads, worn
  through the cape service exactly as on the menu's Capes page) and the account's
  Minecraft capes. An account that isn't really signed in gets Minecraft's refusal in
  words.
- **Left out.** The splash text and the Realms notification icons (both are on the
  original menu).
- **Test.** `titleScreen()`, `cosmetics()` and `panels()` run at the start of every
  in-game run; `GLINT_TEST_ONLY=title` runs only them. `cosmetics()` stands a small
  web server in for Minecraft's profile service and checks what the game sends it.
- **Taking the built-in picture.** `GLINT_TEST_ONLY=capture` with `-Piris` and
  `GLINT_TEST_SHADERPACK` (see `BackgroundCapture`): makes a world from a seed, goes to
  a biome, stands on high ground at a chosen time and photographs several directions
  at 1920 by 1080. The current one is seed `glint`, the nearest meadow, time 11700,
  facing 135, with Complementary Reimagined.

### Loading screens

`ui/title/GlintLoading`, on by default (Settings > Screens > Glint loading screens).

- **Starting the game, and resource reloads.** The game's `LoadingOverlay` keeps
  deciding when it shows, how it fades and when it is done; `LoadingOverlayMixin` swaps
  the three things it draws: the background color (the theme's), the logo (Glint's mark
  with "GLINT" under it) and the progress bar (slim, in the accent). No font or texture
  is loaded when it first shows, so all of it is filled rectangles, the letters
  included (5 by 7 drawings in `GlintLoading`). The launcher's accent applies: the mod
  has read it by then.
- **Loading a world, connecting, saving.** `LevelLoadingScreen`, `GenericMessageScreen`,
  `ConnectScreen` and `ProgressScreen` keep their own words, progress and buttons; their
  background is Glint's plain one with the mark in the corner
  (`LevelLoadingScreenMixin`, `ScreenBackgroundMixin`). With Settings > Screens > Title
  background on loading screens, it is the title screen's picture, dimmed.
- **Not restyled.** The Cancel button while connecting, and the game's own progress
  display while a world loads, are the game's.
- **Test.** `loadingScreens()` at the start of every in-game run.

### First-time setup

A new instance opens on Glint's setup in place of the title screen (`ui/SetupScreen`): a
screen of its own over the title screen's picture, in slides.

- **Welcome.** Quick setup, Full setup or Skip setup, and the switch for whether new
  instances get the setup at all.
- **Quick setup.** One slide: pick a way of playing (PvP, Survival, Building, A bit of
  everything) and Glint turns on the mods listed for it in `setup/SetupPlan.Playstyle`.
  Nothing is turned off, so a preset's own choices stay; picking another way first puts
  the mods back as the setup found them.
- **Full setup.** A list of every mod with a switch, grouped HUD, PvP, Quality of life
  and Visual, then one slide for each mod that is on and has settings: a preview on one
  side and its few most useful settings on the other (`SetupPlan.keySettings`), with
  the rest behind "All settings".
- **Previews** (`ui/SetupPreview`). A HUD element and the crosshair are drawn live over
  a picture of the game. A mod that only shows in a world has photographs, the game
  without it on the left and with it on the right, and the line between follows the
  cursor; where a setting changes the look (the kind of weather, fullbright's mode, the
  time of day) the photograph follows the setting. Anything else shows its icon.
- **Photographs.** `assets/glintclient/textures/setup/<feature id>/off.jpg` and `on.jpg`
  or `<setting value>.jpg`, 960 by 540 JPEGs read with ImageIO (the game only reads
  PNG, which would be several times the size). They are taken by
  `GLINT_TEST_ONLY=setup-capture gradlew runClientGameTest` (`SetupCapture`), which
  writes them to `build/setup-capture` to be looked at and copied in.
- **The last slide** names the menu key and offers the HUD editor (`MenuScreen.arrangeHud`).
- **Which instances.** One whose `glintclient.json` has never held Glint's own settings.
  A config from before the setup existed counts as done; so does one copied from another
  instance. A preset's starting config doesn't, so a preset instance gets the setup with
  the preset's choices already switched on.
- **Ending it.** Finish and Skip setup both mark the instance done (`setup_done` in the
  config). Escape does not close it: Skip setup is on every slide.
- **Opting out.** "Show this in every new instance" on the first slide, "Set up new
  instances" in Glint's settings and the switch in the launcher's Settings are one
  answer for every instance, kept in `shared/setup.json` (`setup/NewInstanceSetup`, the
  launcher's `glint-core/src/setup.rs`). With it off, a new instance is marked done
  without being asked.
- **Again.** Settings > First-time setup > Run setup.
- **Test.** `SetupScenario` at the start of every in-game run; `GLINT_TEST_ONLY=setup`
  runs it alone, and `GLINT_SETUP_WINDOW=1920x1080` in a window of that size.

## Other mods

Every mod Fabric Loader has loaded gets a card (`mods/InstalledMods`), in All and in
Other mods, with its icon, version and description. Libraries (Fabric API and its
modules, mods bundled inside another mod's jar, anything carrying Mod Menu's `library`
badge) are hidden until "Show libraries" is pressed. The list is made the first time the
menu opens and kept; icons are read from the jars one per frame, as their cards are drawn.

Config screens come from Mod Menu's API: the `modmenu` entrypoint each mod declares.
`mods/ModMenuBridge` is the only class that names Mod Menu's types and is loaded only
when Mod Menu is installed, so Glint runs without it; it reads the same entrypoints Mod
Menu does and changes nothing, so the two sit side by side. A card says "Own screen" when
the mod has one (the cog opens it, and closing it returns to Glint's menu) and "No
settings" when it doesn't. Without Mod Menu no config screens can be found; the menu says
so, and the launcher offers to add Mod Menu on an instance's Mods tab.

### Settings drawn by Glint

For mods built on a config library Glint understands, the options are read out and shown
as ordinary Glint rows on the mod's page, so they look like Glint's own and search finds
them. The card says "Glint settings". `mods/SettingsReader` tries, in order:

| Library | How it is read | Needs Mod Menu |
|---|---|---|
| MidnightLib (`MidnightReader`) | The library's own list of a mod's `@Entry` fields | No |
| YACL (`YaclReader`) | The category, group and option tree of the mod's config screen, which is public API | Yes |
| Cloth Config (`ClothReader`) | The entries of the mod's config screen. Cloth can't be set from outside, so a few well-known entry types are reached into by reflection | Yes |

Switches, sliders, enum and list choices, colors, text and typed numbers are shown.
Anything else (key bindings, lists, buttons, a mod's custom widgets) is left out, and the
page then says so and offers the mod's own screen; nothing is guessed at. A reader that
throws is logged and the mod keeps its own screen. Each reader names its library's
classes and is only loaded when that library is installed.

A change is written into the mod at once. The library saves its file when the page is
left, not on every click. Options are read again each time the page opens, so they
show what the mod holds now. The in-game test declares a YACL and a Cloth Config screen
of its own and drives both, plus MidnightLib's own config, through Glint's menu.

## Layout

| Package | What it holds |
|---|---|
| `config` | Setting types and the JSON config file |
| `feature` | `Feature`, categories, the registry |
| `hud` | HUD elements, anchored positions, placement and snapping maths |
| `features` | The features themselves |
| `ui` | The menu and its components, the HUD editor, icons, search |
| `mods` | The installed mods list, their icons, the bridge to Mod Menu's config-screen API, and the readers for YACL, Cloth Config and MidnightLib |
| `theme` | Colors, read from the shared `branding/tokens.json` |
| `cosmetics` | Glint capes: the cape service client, per-frame textures, the wavy cape (`CapeSim`, `CapeMesh`), the render hooks' logic, and `CapeProfiler` for the benchmark |
| `mixin` | `AvatarRendererMixin` swaps the cape texture after the game builds a player's render state; `CapeLayerMixin` draws the wavy cape in place of the game's cape model |

The performance mods are listed as recommended in `fabric.mod.json`, not bundled: Sodium's
and Entity Culling's licenses don't allow redistribution. The launcher installs them.
