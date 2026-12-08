import type { Share } from "./share";

// Chat's shapes and pure helpers: what the service sends, how a picture is made safe to
// send, and how times and previews read.

export interface Member {
  user_id: string;
  mc_uuid: string;
  username: string;
}

/** A picture sent in a message. The file is deleted 30 days after it was sent. */
export interface ChatImage {
  path: string;
  name: string;
  size: number;
  mime: string;
  width: number;
  height: number;
}

export interface Message {
  id: string;
  chat_id: string;
  /** Null for a line from the service (someone joined, the group was renamed). */
  sender: string | null;
  /** A "share" carries a card (`share`); its body is a line for launchers too old to draw it. */
  kind: "text" | "system" | "share";
  body: string;
  attachments: ChatImage[];
  share?: Share | null;
  created_at: string;
}

export interface Reaction {
  message_id: string;
  user_id: string;
  emoji: string;
}

/** A row of `chat_list()`. */
export interface ChatSummary {
  chat_id: string;
  kind: "dm" | "group";
  name: string | null;
  owner: string | null;
  last_message_at: string;
  unread: number;
  last_message: {
    sender: string | null;
    kind: "text" | "system" | "share";
    body: string;
    images: number;
    created_at: string;
  } | null;
  members: Member[];
}

/** Uploads are deleted this long after they were sent. */
export const IMAGE_LIFETIME_MS = 30 * 24 * 60 * 60 * 1000;
/** The service refuses anything larger. */
export const MAX_IMAGE_BYTES = 8 * 1024 * 1024;
export const MAX_IMAGES = 10;
export const MAX_MESSAGE = 4000;
/** Longer sides are scaled down to this before sending. */
const MAX_SIDE = 4096;

const EXTENSIONS: Record<string, string> = {
  "image/png": "png",
  "image/jpeg": "jpg",
  "image/webp": "webp",
  "image/gif": "gif",
};

export function expired(message: Pick<Message, "created_at">, now = Date.now()): boolean {
  return now - Date.parse(message.created_at) > IMAGE_LIFETIME_MS;
}

/** What a chat is called by whoever is looking at it. */
export function chatTitle(chat: ChatSummary, me: string): string {
  if (chat.kind === "group") return chat.name ?? "Group";
  return chat.members.find((m) => m.user_id !== me)?.username ?? "Unknown player";
}

/** The other person in a direct chat. */
export function dmPartner(chat: ChatSummary, me: string): Member | null {
  return chat.kind === "dm" ? (chat.members.find((m) => m.user_id !== me) ?? null) : null;
}

/** One line standing for a message, in the chat list and in notices. */
export function preview(
  message: { kind: string; body: string; images?: number; attachments?: unknown[] },
): string {
  const images = message.images ?? message.attachments?.length ?? 0;
  const text = message.body.replace(/\s+/g, " ").trim();
  if (text) return text;
  if (images > 1) return `${images} images`;
  if (images === 1) return "An image";
  return "";
}

const TIME = new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit" });
const DAY = new Intl.DateTimeFormat(undefined, { weekday: "long", month: "long", day: "numeric" });
const DAY_WITH_YEAR = new Intl.DateTimeFormat(undefined, {
  month: "long",
  day: "numeric",
  year: "numeric",
});
const SHORT_DAY = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric" });

const startOfDay = (date: Date) =>
  new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();

/** How many calendar days ago `date` was. */
function daysAgo(date: Date, now: Date): number {
  return Math.round((startOfDay(now) - startOfDay(date)) / 86_400_000);
}

export function timeOf(iso: string): string {
  return TIME.format(new Date(iso));
}

/** The heading over a day's messages. */
export function dayLabel(iso: string, now = new Date()): string {
  const date = new Date(iso);
  const ago = daysAgo(date, now);
  if (ago === 0) return "Today";
  if (ago === 1) return "Yesterday";
  return date.getFullYear() === now.getFullYear() ? DAY.format(date) : DAY_WITH_YEAR.format(date);
}

/** When a chat last had a message, short enough for the list. */
export function listTime(iso: string, now = new Date()): string {
  const date = new Date(iso);
  const ago = daysAgo(date, now);
  if (ago === 0) return TIME.format(date);
  if (ago === 1) return "Yesterday";
  return SHORT_DAY.format(date);
}

export function sameDay(a: string, b: string): boolean {
  return startOfDay(new Date(a)) === startOfDay(new Date(b));
}

/** A picture ready to upload: checked, and stripped of everything but its pixels. */
export interface PreparedImage {
  blob: Blob;
  name: string;
  mime: string;
  extension: string;
  width: number;
  height: number;
  /** For showing it before it is sent. */
  preview: string;
}

function encode(canvas: HTMLCanvasElement, mime: string, quality?: number): Promise<Blob | null> {
  return new Promise((resolve) => canvas.toBlob(resolve, mime, quality));
}

/** The first bytes of a GIF file. */
async function looksLikeGif(file: Blob): Promise<boolean> {
  const head = new Uint8Array(await file.slice(0, 6).arrayBuffer());
  const magic = String.fromCharCode(...head);
  return magic === "GIF87a" || magic === "GIF89a";
}

/**
 * Check that `file` really is a picture and make the copy that is sent.
 *
 * The browser decodes it (anything that is not an image fails here, whatever its name
 * says) and the pixels are drawn again into a new PNG or JPEG. Nothing else in the
 * file travels: no location or camera details, no data tucked in after the image.
 * Animated GIFs are the exception, since redrawing would freeze them: those are sent
 * as they are, once decoded successfully and confirmed to be GIF files.
 */
export async function prepareImage(file: File): Promise<PreparedImage> {
  const name = file.name || "image";
  if (!(file.type in EXTENSIONS)) {
    throw new Error(`${name} isn't a PNG, JPEG, WebP or GIF image.`);
  }
  let bitmap: ImageBitmap;
  try {
    bitmap = await createImageBitmap(file);
  } catch {
    throw new Error(`${name} isn't an image Glint can read.`);
  }
  try {
    if (file.type === "image/gif") {
      if (!(await looksLikeGif(file))) throw new Error(`${name} isn't a GIF image.`);
      if (file.size > MAX_IMAGE_BYTES) throw new Error(`${name} is larger than 8 MB.`);
      return {
        blob: file.slice(0, file.size, "image/gif"),
        name,
        mime: "image/gif",
        extension: "gif",
        width: bitmap.width,
        height: bitmap.height,
        preview: URL.createObjectURL(file),
      };
    }

    const scale = Math.min(1, MAX_SIDE / Math.max(bitmap.width, bitmap.height));
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(1, Math.round(bitmap.width * scale));
    canvas.height = Math.max(1, Math.round(bitmap.height * scale));
    const context = canvas.getContext("2d");
    if (!context) throw new Error("Couldn't prepare the image.");
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height);

    // Photos stay JPEG; everything else becomes PNG, which keeps sharp edges and
    // see-through parts. A PNG too big to send is tried again as a JPEG.
    let mime = file.type === "image/jpeg" ? "image/jpeg" : "image/png";
    let blob = await encode(canvas, mime, 0.9);
    if (blob && blob.size > MAX_IMAGE_BYTES && mime === "image/png") {
      mime = "image/jpeg";
      blob = await encode(canvas, mime, 0.88);
    }
    if (!blob) throw new Error("Couldn't prepare the image.");
    if (blob.size > MAX_IMAGE_BYTES) throw new Error(`${name} is larger than 8 MB.`);
    return {
      blob,
      name,
      mime,
      extension: EXTENSIONS[mime],
      width: canvas.width,
      height: canvas.height,
      preview: URL.createObjectURL(blob),
    };
  } finally {
    bitmap.close();
  }
}

/** The image files among what was pasted or dropped. */
export function imageFiles(items: DataTransferItemList | null | undefined): File[] {
  const files: File[] = [];
  for (const item of Array.from(items ?? [])) {
    if (item.kind === "file" && item.type.startsWith("image/")) {
      const file = item.getAsFile();
      if (file) files.push(file);
    }
  }
  return files;
}
