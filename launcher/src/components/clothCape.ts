// The wavy cape on the 3D figure: the game's cape box bent along a CapeSim's rows into
// one connected sheet, with the same texture layout, as the Glint mod draws it in the
// game (client-mod, cosmetics/CapeMesh.java). Replaces skinview3d's one-piece cape
// while wavy capes are on.
import { BufferAttribute, BufferGeometry, DoubleSide, Group, Mesh, MeshStandardMaterial } from "three";
import type { PlayerObject } from "skinview3d";
import { CapeSim, DEFAULT_FEEL, SEGMENTS, type Feel, type Motion } from "../lib/cloth";

const TICK_SECONDS = 1 / 20;
const ROWS = SEGMENTS + 1;
const HALF_WIDTH = 5;
const THICKNESS = 1;
/** Four faces per segment, plus the shoulder edge and the hem. */
const QUADS = SEGMENTS * 4 + 2;

// The cape box's faces in a 64x32 texture; see CapeMesh.java.
const U_SIDE_A = 0 / 64;
const U_OUTER_A = 1 / 64;
const U_OUTER_B = 11 / 64;
const U_SIDE_B = 12 / 64;
const U_INNER_B = 22 / 64;
const U_BOTTOM_B = 21 / 64;
const V_EDGE_TOP = 0 / 32;
const V_FACE_TOP = 1 / 32;
const V_FACE_HEIGHT = 16 / 32;

// A row's four corners: the inner and outer face, at the player's left and right edge.
const INNER_L = 0;
const INNER_R = 1;
const OUTER_L = 2;
const OUTER_R = 3;

/** Every quad's corners as [corner, row, u, v], in the order the mod draws them. */
function layout(): [number, number, number, number][][] {
  const quads: [number, number, number, number][][] = [];
  for (let i = 0; i < SEGMENTS; i++) {
    const j = i + 1;
    const v0 = V_FACE_TOP + (V_FACE_HEIGHT * i) / SEGMENTS;
    const v1 = V_FACE_TOP + (V_FACE_HEIGHT * j) / SEGMENTS;
    quads.push(
      [[OUTER_R, i, U_OUTER_B, v0], [OUTER_L, i, U_OUTER_A, v0], [OUTER_L, j, U_OUTER_A, v1], [OUTER_R, j, U_OUTER_B, v1]],
      [[INNER_L, i, U_INNER_B, v0], [INNER_R, i, U_SIDE_B, v0], [INNER_R, j, U_SIDE_B, v1], [INNER_L, j, U_INNER_B, v1]],
      [[OUTER_L, i, U_OUTER_A, v0], [INNER_L, i, U_SIDE_A, v0], [INNER_L, j, U_SIDE_A, v1], [OUTER_L, j, U_OUTER_A, v1]],
      [[INNER_R, i, U_SIDE_B, v0], [OUTER_R, i, U_OUTER_B, v0], [OUTER_R, j, U_OUTER_B, v1], [INNER_R, j, U_SIDE_B, v1]],
    );
  }
  quads.push(
    [[INNER_R, 0, U_OUTER_B, V_EDGE_TOP], [INNER_L, 0, U_OUTER_A, V_EDGE_TOP], [OUTER_L, 0, U_OUTER_A, V_FACE_TOP], [OUTER_R, 0, U_OUTER_B, V_FACE_TOP]],
    [[OUTER_R, SEGMENTS, U_BOTTOM_B, V_FACE_TOP], [OUTER_L, SEGMENTS, U_OUTER_B, V_FACE_TOP], [INNER_L, SEGMENTS, U_OUTER_B, V_EDGE_TOP], [INNER_R, SEGMENTS, U_BOTTOM_B, V_EDGE_TOP]],
  );
  return quads;
}

export class ClothCape {
  readonly group: any;
  private readonly geometry: any;
  private readonly material: any;
  private readonly positions = new Float32Array(QUADS * 4 * 3);
  private readonly quads = layout();
  /** Each row's corners this frame, as x, y, z per corner. */
  private readonly corners = new Float32Array(ROWS * 4 * 3);
  private readonly sim = new CapeSim();
  private readonly motion: Motion = { lean: 0, flap: 0, side: 0, turn: 0, speed: 0, gust: 1 };
  private feel: Feel = DEFAULT_FEEL;
  private pending = 0;
  private lastYaw = 0;

  constructor(private readonly player: PlayerObject) {
    this.material = new MeshStandardMaterial({ side: DoubleSide, transparent: true, alphaTest: 1e-5 });
    this.geometry = new BufferGeometry();
    const uvs = new Float32Array(QUADS * 4 * 2);
    const index: number[] = [];
    this.quads.forEach((quad, q) => {
      quad.forEach(([, , u, v], c) => {
        uvs[(q * 4 + c) * 2] = u;
        // three.js measures v from the bottom of the texture.
        uvs[(q * 4 + c) * 2 + 1] = 1 - v;
      });
      index.push(q * 4, q * 4 + 1, q * 4 + 2, q * 4, q * 4 + 2, q * 4 + 3);
    });
    this.geometry.setAttribute("position", new BufferAttribute(this.positions, 3));
    this.geometry.setAttribute("uv", new BufferAttribute(uvs, 2));
    this.geometry.setIndex(index);

    this.group = new Group();
    this.group.name = "glint-cloth-cape";
    // Hung where skinview3d hangs its own cape and turned the same way: in here x is
    // the player's right, y is up and z points away from the back.
    this.group.position.set(0, 8, -2);
    this.group.rotation.y = Math.PI;
    const mesh = new Mesh(this.geometry, this.material);
    // The sheet moves every frame; its bounds aren't worth recomputing for culling.
    mesh.frustumCulled = false;
    this.group.add(mesh);
    this.group.visible = false;
    (player as any).add(this.group);
  }

  /** How the cape moves: the same three settings as in the game. */
  setFeel(feel: Feel): void {
    this.feel = feel;
  }

  /** Called every frame. Shows the cloth and hides the stiff cape while `active`. */
  update(delta: number, active: boolean, hasCape: boolean): void {
    const cape = (this.player as any).cape;
    const visible = active && hasCape;
    if (visible && !this.group.visible) {
      this.sim.reset();
      this.lastYaw = (this.player as any).rotation.y;
    }
    this.group.visible = visible;
    cape.visible = hasCape && !active;
    if (!visible) return;
    // The texture is whatever skinview3d last loaded; it changes as frames play.
    if (this.material.map !== cape.map) {
      this.material.map = cape.map;
      this.material.needsUpdate = true;
    }
    // A long gap (the window was hidden) is not worth catching up on.
    this.pending = Math.min(this.pending + delta, TICK_SECONDS * 5);
    while (this.pending >= TICK_SECONDS) {
      this.pending -= TICK_SECONDS;
      // The figure stands in a steady wind and turns to watch the pointer; the turn
      // swings the cape as it would in the game. Seen from above the figure's angle
      // grows anticlockwise, the game's clockwise.
      const yaw = (this.player as any).rotation.y;
      this.motion.turn = (-(yaw - this.lastYaw) * 180) / Math.PI;
      this.lastYaw = yaw;
      this.sim.tick(this.motion, this.feel);
    }
    this.shape(this.pending / TICK_SECONDS);
  }

  /** Move the sheet's corners to where the rows are now. */
  private shape(alpha: number): void {
    const corners = this.corners;
    for (let i = 0; i < ROWS; i++) {
      const x = this.sim.x(i, alpha);
      const y = -this.sim.y(i, alpha);
      const z = this.sim.z(i, alpha);
      const outY = y - this.sim.normalY(i, alpha) * THICKNESS;
      const outZ = z + this.sim.normalZ(i, alpha) * THICKNESS;
      const at = i * 12;
      corners.set([x - HALF_WIDTH, y, z], at + INNER_L * 3);
      corners.set([x + HALF_WIDTH, y, z], at + INNER_R * 3);
      corners.set([x - HALF_WIDTH, outY, outZ], at + OUTER_L * 3);
      corners.set([x + HALF_WIDTH, outY, outZ], at + OUTER_R * 3);
    }
    let out = 0;
    for (const quad of this.quads) {
      for (const [corner, rowIndex] of quad) {
        const from = rowIndex * 12 + corner * 3;
        this.positions[out++] = corners[from];
        this.positions[out++] = corners[from + 1];
        this.positions[out++] = corners[from + 2];
      }
    }
    this.geometry.attributes.position.needsUpdate = true;
    this.geometry.computeVertexNormals();
  }

  dispose(): void {
    (this.player as any).remove(this.group);
    this.geometry.dispose();
    this.material.dispose();
  }
}
