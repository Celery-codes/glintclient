package dev.glintclient.cosmetics;

/**
 * A cape as a short chain of segments hanging from the shoulders. Each segment has an
 * angle away from the body and a sideways lean, and each is pulled toward where the
 * player's movement says it should be by a damped spring. Segments further down are
 * pulled more softly, so a change at the shoulders arrives at the hem a little later:
 * that lag is what reads as cloth.
 *
 * <p>Angles, not points: a segment's angle away from the body is never allowed below a
 * small minimum, so no part of the cape can pass through the back, and nothing has to
 * be pushed out again afterwards (which is what makes point-based cloth jitter).
 *
 * <p>One step per game tick, a few dozen multiplications; drawing blends the last two
 * steps. The launcher's preview runs the same maths ({@code launcher/src/lib/cloth.ts});
 * keep the two in step.
 *
 * <p>Cape space, in model pixels: x toward the player's right, y down the back, z away
 * from the back. Row 0 is the shoulder edge.
 */
public final class CapeSim {
	public static final int SEGMENTS = 10;
	/** The cape is 16 pixels long. */
	private static final float LENGTH = 16f / SEGMENTS;
	private static final float DEG = (float) (Math.PI / 180.0);
	/** How far a still cape hangs off the back, as the game's own does. */
	private static final float REST = 6f * DEG;
	/** No segment leans in closer than this, so the cape cannot enter the body. */
	private static final float MIN_PITCH = 2f * DEG;
	private static final float MAX_PITCH = 150f * DEG;
	private static final float MAX_SWAY = 35f * DEG;

	/** How the cape moves, each from 0 to 1. Set from the player's settings. */
	public static final class Feel {
		/** 0 is stiff and quick to settle, 1 is loose and slow. */
		public float flow = 0.6f;
		/** A breeze that lifts and stirs the cape even when standing still. */
		public float wind = 0.3f;
		/** Ripples that run down the cape, stronger the faster the player moves. */
		public float wave = 0.4f;
	}

	/** What the wearer did this tick. */
	public static final class Motion {
		/** How far the cape trails behind, as the game measures it: 0 standing, about 65 walking, 85 sprinting, up to 150. */
		public float lean;
		/** Lift from falling and from the bob of walking; negative when rising. */
		public float flap;
		/** How far the cape trails to the player's right (negative: left), about -40 to 40. */
		public float side;
		/** Degrees the body turned this tick; positive is clockwise seen from above. */
		public float turn;
		/** Blocks moved over the ground this tick. */
		public float speed;
		/** 0 in still air, 1 in a storm. */
		public float gust;
	}

	private final float[] pitch = new float[SEGMENTS];
	private final float[] pitchSpeed = new float[SEGMENTS];
	private final float[] sway = new float[SEGMENTS];
	private final float[] swaySpeed = new float[SEGMENTS];
	private float phase;
	private boolean settled;

	// Where each row is, this tick and last, and which way its surface faces.
	private final float[] x = new float[SEGMENTS + 1];
	private final float[] y = new float[SEGMENTS + 1];
	private final float[] z = new float[SEGMENTS + 1];
	private final float[] normalY = new float[SEGMENTS + 1];
	private final float[] normalZ = new float[SEGMENTS + 1];
	private final float[] lastX = new float[SEGMENTS + 1];
	private final float[] lastY = new float[SEGMENTS + 1];
	private final float[] lastZ = new float[SEGMENTS + 1];
	private final float[] lastNormalY = new float[SEGMENTS + 1];
	private final float[] lastNormalZ = new float[SEGMENTS + 1];

	public CapeSim() {
		reset();
	}

	/** Hang at rest. The next tick starts from where the movement says, without a swing. */
	public void reset() {
		for (int i = 0; i < SEGMENTS; i++) {
			pitch[i] = REST;
			pitchSpeed[i] = 0f;
			sway[i] = 0f;
			swaySpeed[i] = 0f;
		}
		settled = false;
		place();
		keep();
	}

	/** Advance one game tick. */
	public void tick(Motion motion, Feel feel) {
		keep();
		// Loose cloth: a weaker pull and less friction. Both stay well inside what keeps
		// a spring stepped once per tick from running away.
		float pull = 0.5f - 0.36f * feel.flow;
		float keepSpeed = 0.62f + 0.22f * feel.flow;
		float pace = Math.min(motion.speed / 0.28f, 1.5f);
		phase += 0.3f + 0.5f * pace;
		if (phase > 1000f) {
			phase -= 1000f;
		}

		float turnLift = Math.min(Math.abs(motion.turn) * 0.01f, 0.3f);
		float lift = Math.max(0f, REST + (motion.lean * 0.5f + motion.flap) * DEG + turnLift);
		float breeze = feel.wind * (0.05f + 0.07f * motion.gust);
		float ripple = feel.wave * (0.02f + 0.1f * pace) + breeze * 0.5f;
		float swing = motion.side * 0.8f * DEG - clamp(motion.turn * 0.02f, -0.5f, 0.5f);

		for (int i = 0; i < SEGMENTS; i++) {
			// 0 at the shoulders, 1 at the hem.
			float reach = (i + 0.5f) / SEGMENTS;
			float softness = 1f - 0.5f * reach;
			float wantPitch = lift * (0.55f + 0.9f * reach)
					+ breeze * reach * (1f + 0.6f * sin(phase * 0.21f + i * 0.4f))
					+ ripple * reach * sin(phase - i * 0.7f);
			float wantSway = swing * reach + breeze * 0.8f * reach * sin(phase * 0.13f + 1.7f + i * 0.3f);
			if (!settled) {
				pitch[i] = wantPitch;
				sway[i] = wantSway;
			} else {
				pitchSpeed[i] = (pitchSpeed[i] + (wantPitch - pitch[i]) * pull * softness) * keepSpeed;
				pitch[i] += pitchSpeed[i];
				swaySpeed[i] = (swaySpeed[i] + (wantSway - sway[i]) * pull * softness) * keepSpeed;
				sway[i] += swaySpeed[i];
			}
			// At a limit the segment stops there; it doesn't bounce.
			if (pitch[i] < MIN_PITCH) {
				pitch[i] = MIN_PITCH;
				pitchSpeed[i] = Math.max(0f, pitchSpeed[i]);
			} else if (pitch[i] > MAX_PITCH) {
				pitch[i] = MAX_PITCH;
				pitchSpeed[i] = Math.min(0f, pitchSpeed[i]);
			}
			if (sway[i] < -MAX_SWAY || sway[i] > MAX_SWAY) {
				sway[i] = clamp(sway[i], -MAX_SWAY, MAX_SWAY);
				swaySpeed[i] = 0f;
			}
		}
		if (!settled) {
			settled = true;
			place();
			keep();
		} else {
			place();
		}
	}

	/** Remember this tick's rows as last tick's. */
	private void keep() {
		System.arraycopy(x, 0, lastX, 0, x.length);
		System.arraycopy(y, 0, lastY, 0, y.length);
		System.arraycopy(z, 0, lastZ, 0, z.length);
		System.arraycopy(normalY, 0, lastNormalY, 0, normalY.length);
		System.arraycopy(normalZ, 0, lastNormalZ, 0, normalZ.length);
	}

	/** Lay the rows out from the angles: each segment continues from the one above. */
	private void place() {
		x[0] = 0f;
		y[0] = 0f;
		z[0] = 0f;
		float aboveY = 0f;
		float aboveZ = 0f;
		for (int i = 0; i < SEGMENTS; i++) {
			float sinPitch = sin(pitch[i]);
			float cosPitch = cos(pitch[i]);
			float along = cos(sway[i]) * LENGTH;
			x[i + 1] = x[i] + sin(sway[i]) * LENGTH;
			y[i + 1] = y[i] + cosPitch * along;
			z[i + 1] = z[i] + sinPitch * along;
			// The surface faces straight out from the segment. A row sits between two
			// segments and takes the average, so the cape is lit as one curved sheet.
			float outY = -sinPitch;
			float outZ = cosPitch;
			normalY[i] = i == 0 ? outY : (aboveY + outY) * 0.5f;
			normalZ[i] = i == 0 ? outZ : (aboveZ + outZ) * 0.5f;
			aboveY = outY;
			aboveZ = outZ;
		}
		normalY[SEGMENTS] = aboveY;
		normalZ[SEGMENTS] = aboveZ;
	}

	/** Row {@code i}'s sideways offset, {@code alpha} of the way from last tick to this one. */
	public float x(int i, float alpha) {
		return lastX[i] + (x[i] - lastX[i]) * alpha;
	}

	/** How far down the back row {@code i} is. */
	public float y(int i, float alpha) {
		return lastY[i] + (y[i] - lastY[i]) * alpha;
	}

	/** How far off the back row {@code i} is; never negative. */
	public float z(int i, float alpha) {
		return lastZ[i] + (z[i] - lastZ[i]) * alpha;
	}

	public float normalY(int i, float alpha) {
		return lastNormalY[i] + (normalY[i] - lastNormalY[i]) * alpha;
	}

	public float normalZ(int i, float alpha) {
		return lastNormalZ[i] + (normalZ[i] - lastNormalZ[i]) * alpha;
	}

	/** How fast the cape is still moving, for tests: the largest angle change per tick. */
	public float restlessness() {
		float most = 0f;
		for (int i = 0; i < SEGMENTS; i++) {
			most = Math.max(most, Math.max(Math.abs(pitchSpeed[i]), Math.abs(swaySpeed[i])));
		}
		return most;
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : Math.min(value, max);
	}

	// Plain maths rather than the game's sine table, so this class runs anywhere; it is
	// 40 calls a tick per cape, not per frame.
	private static float sin(float radians) {
		return (float) Math.sin(radians);
	}

	private static float cos(float radians) {
		return (float) Math.cos(radians);
	}
}
