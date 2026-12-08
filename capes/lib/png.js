// Just enough PNG reading to accept a cape texture: the signature and the size.

const SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
export const MAX_CAPE_BYTES = 512 * 1024;
export const MAX_FRAMES = 64;

/** Width and height, or null if the bytes aren't a PNG. */
export function pngSize(bytes) {
  if (!Buffer.isBuffer(bytes) || bytes.length < 24) return null;
  if (!bytes.subarray(0, 8).equals(SIGNATURE) || bytes.toString("latin1", 12, 16) !== "IHDR") return null;
  return { width: bytes.readUInt32BE(16), height: bytes.readUInt32BE(20) };
}

/**
 * Check a cape texture: a 64x32 cape at some whole scale, stacked vertically for
 * animation frames. Returns `{ frames }`, or a string saying what is wrong.
 */
export function checkCape(bytes) {
  if (!Buffer.isBuffer(bytes) || bytes.length === 0) return "No image was sent.";
  if (bytes.length > MAX_CAPE_BYTES) return `The image is bigger than ${MAX_CAPE_BYTES / 1024} KB.`;
  const size = pngSize(bytes);
  if (!size) return "That file isn't a PNG image.";
  const { width, height } = size;
  if (width < 64 || width > 2048 || width % 64 !== 0) {
    return `A cape is 64 pixels wide (or 128, 256, ... for higher detail); this one is ${width}.`;
  }
  const frameHeight = width / 2;
  if (height % frameHeight !== 0) {
    return `Each frame has to be ${width}x${frameHeight}; the image's height (${height}) isn't a multiple of that.`;
  }
  const frames = height / frameHeight;
  if (frames > MAX_FRAMES) return `At most ${MAX_FRAMES} frames; this image has ${frames}.`;
  return { frames };
}
