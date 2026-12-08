package dev.glintclient.features;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.ResourceHandle;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.mixin.PostChainAccessor;
import dev.glintclient.mixin.PostPassAccessor;
import dev.glintclient.ui.Icon;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDL_DisplayMode;
import org.lwjgl.system.MemoryStack;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Motion blur from the camera's own movement, the way the Natural Motion Blur mod's
 * default does it: every pixel is smeared along the line from where that point of the
 * world was on screen last frame to where it is now. Only the frame being drawn is
 * used, so nothing from earlier frames is left trailing behind.
 *
 * <p>The smear has two parts, drawn at two points of the frame ({@code LevelRendererMixin}):
 * <ul>
 * <li>what moving through the world adds, which depends on how far away things are, is
 * applied to the terrain alone, before entities are drawn. Mobs and players move on
 * their own, and smearing them by the camera's movement would be wrong;</li>
 * <li>the camera's turning, which moves the whole picture alike, is applied at the end
 * of the world, before the hand is drawn.</li>
 * </ul>
 * In third person or riding, the camera follows something that is in the picture, so
 * only the first is done, with the whole movement, and entities stay sharp.
 *
 * <p>An Iris shader pack draws the world its own way and hands over a finished frame,
 * hand included. Then both parts are applied at the end: the first only where the depth
 * is still what it was when the terrain alone had been drawn (kept in a target of its
 * own for the purpose), the second everywhere but on the hand, told by how near it is.
 *
 * <p>The smear covers the movement of one frame. Above the screen's refresh rate a
 * frame is on screen for less than one refresh, so it is lengthened to cover what moves
 * during a refresh: the blur looks the same at 60 and at 300 frames a second.
 *
 * <p>Each part is one of the game's post effects ({@code post_effect/motion_blur_*.json}),
 * run by hand at its point of the frame, with a block of uniforms rewritten each frame.
 * While the feature is off nothing is run or kept, and one boolean test a frame is left.
 */
public final class MotionBlur extends Feature {
	public static final Identifier WORLD_EFFECT = GlintClient.id("motion_blur_world");
	public static final Identifier VIEW_EFFECT = GlintClient.id("motion_blur_view");
	/** With a shader pack: the first part, done at the end of the frame. */
	public static final Identifier PACK_EFFECT = GlintClient.id("motion_blur_pack");
	/** The target {@link #PACK_EFFECT} reads the terrain's depth from. */
	private static final Identifier BEFORE_ENTITIES = GlintClient.id("before_entities");
	private static final Set<Identifier> PACK_TARGETS = Set.of(PostChain.MAIN_TARGET_ID, BEFORE_ENTITIES);
	/** The uniform block of {@code shaders/post/motion_blur.fsh}: two matrices and a vector. */
	private static final String BLOCK = "MotionBlur";
	private static final int BLOCK_BYTES = 2 * 64 + 16;

	/** The strength setting at which the smear covers exactly the movement of one frame. */
	private static final float FULL_FRAME_STRENGTH = 0.5f;
	/** How far above the refresh rate the smear keeps being lengthened for. */
	private static final float MOST_SCALING = 8f;
	/** Samples along a smear as long as the screen, before the refresh rate scaling. */
	private static final float SAMPLES = 100f;
	private static final float MOST_SAMPLES = 240f;
	/** A frame that took this long is a hitch or a pause, not movement. */
	private static final float LONGEST_FRAME = 0.25f;
	/** No depth is nearer than this: every pixel is blurred. */
	private static final float NO_HAND = 2f;
	/**
	 * With a shader pack the hand is already in the picture when the world is finished,
	 * drawn very close to the camera: pixels nearer than this are it.
	 */
	private static final float SHADER_PACK_HAND = 0.44f;
	private static final int ALL = 0;
	private static final int MOVING = 1;
	private static final int TURNING = 2;
	/**
	 * Added to a part when the frame already has things in it that are left alone (with a
	 * shader pack): their colors are kept out of the smear around them.
	 */
	private static final int CAREFUL = 4;
	private static final int SHADER_CHECK_TICKS = 20;

	private static MotionBlur instance;

	private final FloatSetting strength;
	private final BoolSetting pauseForShaders;

	private float plainStrength = 0.5f;
	private boolean pausing;
	private boolean shaderPack;
	private int ticksToCheck;
	private int refreshRate = 60;
	/** Iris's "is a shader pack in use" call, found once; null if Iris isn't installed or has changed. */
	private Object iris;
	private Method irisInUse;
	private boolean irisLooked;
	/** Natural Motion Blur itself is installed: it hooks the same points, so this stands down. */
	private final boolean otherMod = FabricLoader.getInstance().isModLoaded("naturalmotionblur");

	// The frame being drawn. Render thread.
	private final Matrix4f projection = new Matrix4f();
	private boolean haveProjection;
	private final Matrix4f view = new Matrix4f();
	private final Matrix4f lastProjection = new Matrix4f();
	private final Matrix4f lastView = new Matrix4f();
	private double lastX, lastY, lastZ;
	private boolean haveLast;
	private long lastFrame;
	private final Matrix4f reproject = new Matrix4f();
	private final Matrix4f reprojectTurn = new Matrix4f();
	private float smear;
	private float samples;
	/** Whether there is anything to blur this frame, and what with. */
	private boolean active;
	private boolean followingSomething;
	private GraphicsResourceAllocator allocator;
	private final Block worldBlock = new Block("world");
	private final Block viewBlock = new Block("view");
	private final Block packBlock = new Block("pack");
	/** With a shader pack: the depth of the terrain alone, and whether this frame's is in it. */
	private TextureTarget beforeEntities;
	private boolean haveBeforeEntities;
	private boolean terrainDepthFailed;
	private boolean broken;
	private boolean ran;

	public MotionBlur() {
		super("motion-blur", "Motion blur", "The picture smears along the camera's movement, the way a camera sees it. The hand and HUD stay sharp.",
				Category.VISUAL, false);
		strength = setting(new FloatSetting("strength", "Strength", "At 50% the blur covers exactly what moved during one frame.", 50f, 10f, 100f, 5f, "%"));
		pauseForShaders = setting(new BoolSetting("pause-for-shaders", "Turn off with shader packs",
				"Pause while an Iris shader pack is on. Useful if the pack has motion blur of its own.", false));
		instance = this;
		readSettings();
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static MotionBlur get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.BLUR;
	}

	@Override
	public String notice() {
		if (otherMod) {
			return "The Natural Motion Blur mod is installed and does this itself, so Glint's motion blur stays out of its way.";
		}
		return shaderPack && pausing
				? "A shader pack is on, so motion blur is paused. It comes back when the pack is off, or turn off the setting below."
				: null;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		// Switching it off and on again is the way to have a failed effect tried again.
		broken = false;
	}

	private void readSettings() {
		plainStrength = strength.get() / 100f;
		pausing = pauseForShaders.get();
	}

	@Override
	public void tick(Minecraft minecraft) {
		if (--ticksToCheck <= 0) {
			ticksToCheck = SHADER_CHECK_TICKS;
			shaderPack = shaderPackInUse();
			if (isEnabled()) {
				refreshRate = screenRefreshRate(minecraft);
			}
		}
	}

	/** Whether an Iris shader pack is drawing the game. Asked through reflection: Iris may not be there. */
	private boolean shaderPackInUse() {
		if (!irisLooked) {
			irisLooked = true;
			if (FabricLoader.getInstance().isModLoaded("iris")) {
				try {
					Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
					iris = api.getMethod("getInstance").invoke(null);
					irisInUse = api.getMethod("isShaderPackInUse");
				} catch (ReflectiveOperationException | LinkageError e) {
					GlintClient.LOG.warn("Couldn't ask Iris about shader packs; motion blur will not pause for them: {}", e.toString());
					irisInUse = null;
				}
			}
		}
		if (irisInUse == null) {
			return false;
		}
		try {
			return (Boolean) irisInUse.invoke(iris);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	/** The refresh rate of the screen the game's window is on. 60 if it can't be told. */
	private int screenRefreshRate(Minecraft minecraft) {
		try {
			int display = SDLVideo.SDL_GetDisplayForWindow(minecraft.getWindow().handle());
			if (display == 0) {
				display = SDLVideo.SDL_GetPrimaryDisplay();
			}
			SDL_DisplayMode mode = display == 0 ? null : SDLVideo.SDL_GetCurrentDisplayMode(display);
			int rate = mode == null ? 0 : Math.round(mode.refresh_rate());
			return rate > 0 ? rate : 60;
		} catch (RuntimeException | LinkageError e) {
			return refreshRate;
		}
	}

	/**
	 * How long the smear is, as a multiple of what moved during the frame, for a
	 * strength (0 to 1) and the time the frame took. Half strength is one frame's
	 * movement. A frame shorter than a refresh of the screen is lengthened to a
	 * refresh's worth, so the blur doesn't thin out as the frame rate climbs.
	 */
	public static float smear(float strength, float frameSeconds, int refreshRate) {
		return strength / FULL_FRAME_STRENGTH * framesPerRefresh(frameSeconds, refreshRate);
	}

	/** How many frames are drawn for each refresh of the screen: at least one, and capped. */
	public static float framesPerRefresh(float frameSeconds, int refreshRate) {
		if (frameSeconds <= 0f || refreshRate <= 0) {
			return 1f;
		}
		return Math.clamp(1f / (frameSeconds * refreshRate), 1f, MOST_SCALING);
	}

	/**
	 * The matrix that takes a point of this frame, in clip space, to where it was in
	 * last frame's. {@code dx, dy, dz} is how far the camera moved since.
	 */
	public static Matrix4f reprojection(Matrix4f out, Matrix4fc projection, Matrix4fc view, Matrix4fc lastProjection, Matrix4fc lastView,
			float dx, float dy, float dz) {
		Matrix4f toWorld = new Matrix4f(projection).invert();
		toWorld.mulLocal(new Matrix4f(view).invert());
		// Positions are relative to the camera, so its movement is added to get them relative to where it was.
		return out.set(lastProjection).mul(lastView).translate(dx, dy, dz).mul(toWorld);
	}

	/** From {@code GameRenderer.renderLevel}: the projection the world is about to be drawn with. */
	public void worldProjection(Matrix4fc matrix) {
		if (isEnabled()) {
			projection.set(matrix);
			haveProjection = true;
		}
	}

	/** The start of the world's frame: work out the movement since the last one. Render thread. */
	public void startFrame(GraphicsResourceAllocator frameAllocator, CameraRenderState camera) {
		active = false;
		ran = false;
		haveBeforeEntities = false;
		if (!isEnabled()) {
			haveLast = false;
			broken = false;
			terrainDepthFailed = false;
			dropBeforeEntities();
			return;
		}
		if (!irisLooked) {
			// The first frame after being switched on, before the first tick has asked.
			shaderPack = shaderPackInUse();
		}
		if (otherMod || broken || shaderPack && pausing || camera.isPanoramicMode) {
			haveLast = false;
			return;
		}
		view.set(camera.viewRotationMatrix);
		if (!haveProjection) {
			projection.set(camera.projectionMatrix);
		}
		haveProjection = false;
		long now = System.nanoTime();
		float seconds = (now - lastFrame) / 1.0e9f;
		lastFrame = now;
		double x = camera.pos.x(), y = camera.pos.y(), z = camera.pos.z();

		if (haveLast && seconds > 0f && seconds < LONGEST_FRAME) {
			reprojection(reproject, projection, view, lastProjection, lastView, (float) (x - lastX), (float) (y - lastY), (float) (z - lastZ));
			reprojection(reprojectTurn, projection, view, lastProjection, lastView, 0f, 0f, 0f);
			float scaling = framesPerRefresh(seconds, refreshRate);
			smear = smear(plainStrength, seconds, refreshRate);
			samples = Math.min(MOST_SAMPLES, SAMPLES * scaling);
			Minecraft minecraft = Minecraft.getInstance();
			followingSomething = !minecraft.options.getCameraType().isFirstPerson()
					|| minecraft.player != null && minecraft.player.isPassenger();
			allocator = frameAllocator;
			active = true;
		}
		lastProjection.set(projection);
		lastView.set(view);
		lastX = x;
		lastY = y;
		lastZ = z;
		haveLast = true;
	}

	/** Whether the terrain should be finished on its own this frame, for {@link #afterTerrain}. */
	public boolean wantsTerrainAlone() {
		return active;
	}

	/** The terrain is drawn and nothing else is yet. */
	public void afterTerrain(RenderTarget main) {
		if (!shaderPack) {
			dropBeforeEntities();
			run(WORLD_EFFECT, worldBlock, main, followingSomething ? ALL : MOVING, NO_HAND, false);
			return;
		}
		// The pack's picture isn't there yet. Keep the depth, to tell terrain from the rest later.
		if (terrainDepthFailed) {
			return;
		}
		try {
			if (main.getDepthTexture() == null) {
				return;
			}
			if (beforeEntities == null || beforeEntities.width != main.width || beforeEntities.height != main.height) {
				dropBeforeEntities();
				beforeEntities = new TextureTarget("Glint / terrain depth for motion blur", main.width, main.height,
						GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
			}
			beforeEntities.copyDepthFrom(main);
			haveBeforeEntities = true;
		} catch (RuntimeException e) {
			GlintClient.LOG.warn("Motion blur couldn't keep the terrain's depth, so with this shader pack only turning is blurred: {}", e.toString());
			dropBeforeEntities();
			// Not again every frame: it would only fail the same way.
			terrainDepthFailed = true;
		}
	}

	private void dropBeforeEntities() {
		if (beforeEntities != null) {
			beforeEntities.destroyBuffers();
			beforeEntities = null;
		}
		haveBeforeEntities = false;
	}

	/** The world is drawn; in the game's own renderer the hand is not yet. */
	public void endFrame() {
		if (!active) {
			return;
		}
		RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		if (shaderPack) {
			if (haveBeforeEntities && beforeEntities.width == main.width && beforeEntities.height == main.height) {
				run(PACK_EFFECT, packBlock, main, CAREFUL + (followingSomething ? ALL : MOVING), NO_HAND, true);
			}
			if (!followingSomething) {
				run(VIEW_EFFECT, viewBlock, main, CAREFUL + TURNING, SHADER_PACK_HAND, false);
			}
		} else if (!followingSomething) {
			run(VIEW_EFFECT, viewBlock, main, TURNING, NO_HAND, false);
		}
		active = false;
		allocator = null;
	}

	private void run(Identifier effect, Block block, RenderTarget main, int part, float handDepth, boolean withTerrainDepth) {
		if (!active || broken || allocator == null) {
			return;
		}
		try {
			PostChain chain = Minecraft.getInstance().getShaderManager().getPostChain(effect,
					withTerrainDepth ? PACK_TARGETS : LevelTargetBundle.MAIN_TARGETS);
			if (chain == null) {
				throw new IllegalStateException("the effect didn't load");
			}
			List<PostPass> passes = ((PostChainAccessor) chain).glintclient$passes();
			Map<String, GpuBuffer> uniforms = ((PostPassAccessor) passes.getFirst()).glintclient$customUniforms();
			GpuBuffer buffer = block.in(chain, uniforms);
			try (MemoryStack stack = MemoryStack.stackPush()) {
				ByteBuffer data = Std140Builder.onStack(stack, BLOCK_BYTES)
						.putMat4f(reproject)
						.putMat4f(reprojectTurn)
						.putVec4(smear, samples, part, handDepth)
						.get();
				RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(), data);
			}
			if (withTerrainDepth) {
				processWithTerrainDepth(chain, main);
			} else {
				chain.process(main, allocator);
			}
			ran = true;
		} catch (RuntimeException e) {
			// Once, not sixty times a second. Switching the feature off and on tries again.
			broken = true;
			GlintClient.LOG.warn("Motion blur couldn't run and is off until it is switched on again: {}", e.toString());
		}
	}

	/** As {@code PostChain.process}, with the kept terrain depth as a second target the effect can read. */
	private void processWithTerrainDepth(PostChain chain, RenderTarget main) {
		FrameGraphBuilder frame = new FrameGraphBuilder();
		Map<Identifier, ResourceHandle<RenderTarget>> targets = new HashMap<>();
		targets.put(PostChain.MAIN_TARGET_ID, frame.importExternal("main", main));
		targets.put(BEFORE_ENTITIES, frame.importExternal("glintclient:before_entities", beforeEntities));
		chain.addToFrame(frame, main.width, main.height, new PostChain.TargetBundle() {
			@Override
			public void replace(Identifier id, ResourceHandle<RenderTarget> handle) {
				if (targets.replace(id, handle) == null) {
					throw new IllegalArgumentException("No target with id " + id);
				}
			}

			@Override
			public ResourceHandle<RenderTarget> get(Identifier id) {
				return targets.get(id);
			}
		});
		frame.execute(allocator);
	}

	/**
	 * The uniform block of one of the effects. The game makes each effect's block
	 * once, from the numbers in its file, and it can't be written to; this puts one that
	 * can in its place, again whenever the game has loaded the effect anew.
	 */
	private static final class Block {
		private final String name;
		private PostChain owner;
		private GpuBuffer buffer;

		Block(String name) {
			this.name = name;
		}

		GpuBuffer in(PostChain chain, Map<String, GpuBuffer> uniforms) {
			if (chain != owner || buffer == null || buffer.isClosed()) {
				// A reloaded effect closed the last one along with everything else it held.
				owner = chain;
				buffer = RenderSystem.getDevice().createBuffer(() -> "glintclient:motion blur " + name,
						GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, BLOCK_BYTES);
			}
			GpuBuffer old = uniforms.put(BLOCK, buffer);
			if (old != null && old != buffer && !old.isClosed()) {
				old.close();
			}
			return buffer;
		}
	}

	/** Whether the blur was drawn in the frame last started. For the in-game test. */
	public boolean ranThisFrame() {
		return ran;
	}

	/** Whether an Iris shader pack is drawing the game, as last asked. */
	public boolean shaderPackOn() {
		return shaderPack;
	}

	/** Whether a shader pack has paused the effect. */
	public boolean pausedForShaders() {
		return shaderPack && pausing;
	}
}
