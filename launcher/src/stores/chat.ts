import type { RealtimeChannel } from "@supabase/supabase-js";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { create } from "zustand";
import {
  chatTitle,
  preview,
  type ChatImage,
  type ChatSummary,
  type Message,
  type PreparedImage,
  type Reaction,
} from "../lib/chat";
import { connected } from "../lib/friends";
import { shareIpc, shareLine, type ShareDraft } from "../lib/share";
import { notify } from "./notify";
import { toast } from "./toasts";

/** How many messages are fetched at a time. */
const PAGE = 50;
/** Signed links to images are asked for with this lifetime, and reused for most of it. */
const LINK_SECONDS = 3600;
const BUCKET = "chat-images";
const FILES = "chat-files";
const FILE_TYPES = { zip: "application/zip", json: "application/json", png: "image/png" } as const;

interface ChatStore {
  /** This account at the friends service, while connected. */
  me: string | null;
  chats: ChatSummary[];
  /** Whether the chat list has been fetched since connecting. */
  loaded: boolean;
  /** Oldest first, per chat, for the chats that have been opened. */
  messages: Record<string, Message[]>;
  /** Whether a chat has older messages than the ones held. */
  more: Record<string, boolean>;
  reactions: Record<string, Reaction[]>;
  /** The chat picked on the Chat page. */
  open: string | null;
  /** Whether the Chat page is the page showing. A picked chat is only being read then. */
  visible: boolean;

  /** The Chat page came on screen or left it. */
  setVisible: (visible: boolean) => void;
  start: (me: string) => void;
  stop: () => void;
  refresh: () => Promise<void>;
  /** Show a chat (or none), fetching its recent messages the first time. */
  show: (chat: string | null) => Promise<void>;
  loadEarlier: (chat: string) => Promise<void>;
  send: (chat: string, text: string, images: PreparedImage[]) => Promise<boolean>;
  /**
   * Send a share: upload the file the launcher prepared (named by `token`) and post the
   * card. The scratch file is discarded either way.
   */
  sendShare: (
    chat: string,
    share: ShareDraft,
    file: { token: string; sha256: string; extension: keyof typeof FILE_TYPES },
  ) => Promise<boolean>;
  /** A short-lived link to a share's file, or null if it is gone. */
  fileUrl: (path: string) => Promise<string | null>;
  react: (message: Message, emoji: string) => Promise<void>;
  openDm: (user: string) => Promise<string | null>;
  createGroup: (name: string, members: string[]) => Promise<string | null>;
  renameGroup: (chat: string, name: string) => Promise<boolean>;
  addMember: (chat: string, user: string) => Promise<boolean>;
  removeMember: (chat: string, user: string) => Promise<boolean>;
  leaveGroup: (chat: string) => Promise<boolean>;
  /** A link to an uploaded image, or null if the file is gone. */
  imageUrl: (image: ChatImage) => Promise<string | null>;
}

let channel: RealtimeChannel | null = null;
let refreshTimer: ReturnType<typeof setTimeout> | undefined;
/** Raised on every connect and disconnect, so answers for an old connection are dropped. */
let generation = 0;
const links = new Map<string, { url: string | null; until: number }>();

function message(error: unknown): string {
  if (error && typeof error === "object" && "message" in error) {
    const text = String((error as { message: unknown }).message);
    if (/failed to fetch|networkerror|load failed/i.test(text)) {
      return "Couldn't reach the friends service. Check your connection.";
    }
    return text;
  }
  return String(error);
}

async function rpc<T>(name: string, args?: Record<string, unknown>): Promise<T> {
  const { data, error } = await connected().rpc(name, args);
  if (error) throw error;
  return data as T;
}

function uuid(): string {
  return crypto.randomUUID();
}

export const useChat = create<ChatStore>((set, get) => {
  function refreshSoon() {
    clearTimeout(refreshTimer);
    refreshTimer = setTimeout(() => void get().refresh(), 200);
  }

  /** Add messages to a chat's list, keeping it in order with no repeats. */
  function merge(chat: string, incoming: Message[]) {
    const held = get().messages[chat];
    if (!held) return;
    const byId = new Map(held.map((m) => [m.id, m]));
    for (const m of incoming) byId.set(m.id, m);
    const merged = [...byId.values()].sort((a, b) => a.created_at.localeCompare(b.created_at));
    set({ messages: { ...get().messages, [chat]: merged } });
  }

  async function loadReactions(ids: string[]) {
    if (ids.length === 0) return;
    const { data, error } = await connected()
      .from("reactions")
      .select("message_id, user_id, emoji")
      .in("message_id", ids);
    if (error) return;
    const next = { ...get().reactions };
    for (const id of ids) next[id] = [];
    for (const row of (data ?? []) as Reaction[]) next[row.message_id].push(row);
    set({ reactions: next });
  }

  async function fetchPage(chat: string, before?: string): Promise<Message[]> {
    let query = connected()
      .from("messages")
      .select("id, chat_id, sender, kind, body, attachments, share, created_at")
      .eq("chat_id", chat)
      .order("created_at", { ascending: false })
      .limit(PAGE);
    if (before) query = query.lt("created_at", before);
    const { data, error } = await query;
    if (error) throw error;
    return ((data ?? []) as Message[]).reverse();
  }

  /** Whether the player is looking at this chat right now. */
  async function watching(chat: string): Promise<boolean> {
    if (!get().visible || get().open !== chat) return false;
    try {
      const window = getCurrentWindow();
      const [focused, visible] = await Promise.all([window.isFocused(), window.isVisible()]);
      return focused && visible;
    } catch {
      return document.hasFocus();
    }
  }

  async function markRead(chat: string) {
    set({
      chats: get().chats.map((c) => (c.chat_id === chat ? { ...c, unread: 0 } : c)),
    });
    await rpc("mark_read", { chat }).catch(() => {});
  }

  async function onMessage(incoming: Message) {
    const me = get().me;
    merge(incoming.chat_id, [incoming]);
    // The list's order, last line and unread count all follow from a new message, and a
    // system line may mean the members changed.
    refreshSoon();
    if (incoming.sender === me) return;
    if (await watching(incoming.chat_id)) {
      void markRead(incoming.chat_id);
      return;
    }
    if (incoming.kind === "system" || !incoming.sender) return;

    // The chat may be new to this window (a first message, a new group).
    let chat = get().chats.find((c) => c.chat_id === incoming.chat_id);
    if (!chat) {
      await get().refresh();
      chat = get().chats.find((c) => c.chat_id === incoming.chat_id);
    }
    if (!chat || !me) return;
    const from =
      chat.members.find((m) => m.user_id === incoming.sender)?.username ?? "Someone";
    const title = chat.kind === "group" ? `${from} in ${chatTitle(chat, me)}` : from;
    void notify("message", title, preview(incoming), () => {
      void get().show(incoming.chat_id);
      location.hash = "#/chat";
    });
  }

  function onReaction(event: "INSERT" | "DELETE", row: Reaction) {
    const held = get().reactions[row.message_id];
    if (!held) return;
    const without = held.filter((r) => !(r.user_id === row.user_id && r.emoji === row.emoji));
    set({
      reactions: {
        ...get().reactions,
        [row.message_id]: event === "INSERT" ? [...without, row] : without,
      },
    });
  }

  /** Run a change, report what goes wrong, and bring the list up to date. */
  async function act<T>(work: () => Promise<T>): Promise<T | null> {
    try {
      const result = await work();
      await get().refresh();
      return result;
    } catch (error) {
      toast.error(message(error));
      return null;
    }
  }

  return {
    me: null,
    chats: [],
    loaded: false,
    messages: {},
    more: {},
    reactions: {},
    open: null,
    visible: false,

    setVisible: (visible) => {
      set({ visible });
      const open = get().open;
      // Coming back to the page reads whatever arrived in the picked chat meanwhile.
      if (visible && open && get().me) void markRead(open);
    },

    start: (me) => {
      generation++;
      set({ me, chats: [], loaded: false, messages: {}, more: {}, reactions: {} });
      channel = connected()
        .channel("chat")
        .on(
          "postgres_changes",
          { event: "INSERT", schema: "public", table: "messages" },
          (change) => void onMessage(change.new as Message),
        )
        .on(
          "postgres_changes",
          { event: "INSERT", schema: "public", table: "reactions" },
          (change) => onReaction("INSERT", change.new as Reaction),
        )
        .on(
          "postgres_changes",
          { event: "DELETE", schema: "public", table: "reactions" },
          (change) => onReaction("DELETE", change.old as Reaction),
        )
        .subscribe((status) => {
          if (status !== "SUBSCRIBED") return;
          // Whatever was sent while the connection was down never arrived: catch up.
          refreshSoon();
          const open = get().open;
          if (open && get().messages[open]) {
            void fetchPage(open)
              .then((page) => merge(open, page))
              .catch(() => {});
          }
        });
    },

    stop: () => {
      generation++;
      clearTimeout(refreshTimer);
      if (channel) {
        void connected().removeChannel(channel);
        channel = null;
      }
      links.clear();
      set({ me: null, chats: [], loaded: false, messages: {}, more: {}, reactions: {}, open: null });
    },

    refresh: async () => {
      if (!get().me) return;
      const mine = generation;
      try {
        const chats = await rpc<ChatSummary[]>("chat_list");
        if (mine !== generation) return;
        const open = get().open;
        const reading = get().visible ? open : null;
        set({
          // What is on screen is read, whatever the service counted a moment ago.
          chats: (chats ?? []).map((c) => (c.chat_id === reading ? { ...c, unread: 0 } : c)),
          loaded: true,
        });
        // Left, removed, or the other person blocked: nothing to show any more.
        if (open && !chats?.some((c) => c.chat_id === open)) set({ open: null });
      } catch {
        // Keep what we have; the next message or reconnect tries again.
      }
    },

    show: async (chat) => {
      set({ open: chat });
      if (!chat) return;
      if (!get().messages[chat]) {
        const mine = generation;
        try {
          const page = await fetchPage(chat);
          if (mine !== generation) return;
          set({
            messages: { ...get().messages, [chat]: page },
            more: { ...get().more, [chat]: page.length === PAGE },
          });
          void loadReactions(page.map((m) => m.id));
        } catch (error) {
          toast.error(message(error));
          return;
        }
      }
      if (get().visible) void markRead(chat);
    },

    loadEarlier: async (chat) => {
      const held = get().messages[chat];
      if (!held?.length || !get().more[chat]) return;
      try {
        const page = await fetchPage(chat, held[0].created_at);
        set({ more: { ...get().more, [chat]: page.length === PAGE } });
        merge(chat, page);
        void loadReactions(page.map((m) => m.id));
      } catch (error) {
        toast.error(message(error));
      }
    },

    send: async (chat, text, images) => {
      const me = get().me;
      if (!me) return false;
      try {
        const uploaded: ChatImage[] = [];
        for (const image of images) {
          const path = `${chat}/${me}/${uuid()}.${image.extension}`;
          const { error } = await connected()
            .storage.from(BUCKET)
            .upload(path, image.blob, { contentType: image.mime, upsert: false });
          if (error) throw error;
          uploaded.push({
            path,
            name: image.name.slice(0, 120),
            size: image.blob.size,
            mime: image.mime,
            width: image.width,
            height: image.height,
          });
        }
        const sent = await rpc<Message>("send_message", {
          chat,
          text_body: text,
          images: uploaded,
        });
        merge(chat, [sent]);
        set({ reactions: { ...get().reactions, [sent.id]: [] } });
        refreshSoon();
        return true;
      } catch (error) {
        toast.error(message(error));
        return false;
      }
    },

    sendShare: async (chat, share, file) => {
      const me = get().me;
      if (!me) return false;
      try {
        const bytes = await shareIpc.read(file.token);
        const path = `${chat}/${me}/${uuid()}.${file.extension}`;
        const type = FILE_TYPES[file.extension];
        const { error } = await connected()
          .storage.from(FILES)
          .upload(path, new Blob([bytes], { type }), { contentType: type, upsert: false });
        if (error) throw error;
        const sent = await rpc<Message>("send_message", {
          chat,
          text_body: shareLine(share),
          images: [],
          shared: { ...share, file: { path, size: bytes.byteLength, sha256: file.sha256 } },
        });
        merge(chat, [sent]);
        set({ reactions: { ...get().reactions, [sent.id]: [] } });
        refreshSoon();
        return true;
      } catch (error) {
        toast.error(message(error));
        return false;
      } finally {
        void shareIpc.discard(file.token);
      }
    },

    fileUrl: async (path) => {
      const { data, error } = await connected().storage.from(FILES).createSignedUrl(path, 600);
      return error ? null : data.signedUrl;
    },

    react: async (target, emoji) => {
      const me = get().me;
      if (!me) return;
      // Shown at once; the service's own word arrives a moment later and agrees.
      const held = get().reactions[target.id] ?? [];
      const mine = held.some((r) => r.user_id === me && r.emoji === emoji);
      onReaction(mine ? "DELETE" : "INSERT", { message_id: target.id, user_id: me, emoji });
      try {
        await rpc("toggle_reaction", { message: target.id, reaction: emoji });
      } catch (error) {
        set({ reactions: { ...get().reactions, [target.id]: held } });
        toast.error(message(error));
      }
    },

    openDm: (user) => act(() => rpc<string>("open_dm", { other: user })),

    createGroup: (name, members) =>
      act(() => rpc<string>("create_group", { group_name: name, members })),

    renameGroup: async (chat, name) =>
      (await act(() => rpc("rename_group", { chat, new_name: name }).then(() => true))) ?? false,

    addMember: async (chat, user) =>
      (await act(() => rpc("add_group_member", { chat, other: user }).then(() => true))) ?? false,

    removeMember: async (chat, user) =>
      (await act(() => rpc("remove_group_member", { chat, other: user }).then(() => true))) ??
      false,

    leaveGroup: async (chat) =>
      (await act(() => rpc("leave_group", { chat }).then(() => true))) ?? false,

    imageUrl: async (image) => {
      const now = Date.now();
      const held = links.get(image.path);
      if (held && held.until > now) return held.url;
      const { data, error } = await connected()
        .storage.from(BUCKET)
        .createSignedUrl(image.path, LINK_SECONDS);
      // A file that is gone stays gone; other failures are worth another try soon.
      const gone = Boolean(error) && /not.?found|does not exist/i.test(String(error?.message));
      const url = error ? null : data.signedUrl;
      links.set(image.path, {
        url,
        until: now + (url ? (LINK_SECONDS - 300) * 1000 : gone ? 3600_000 : 10_000),
      });
      return url;
    },
  };
});

/** Unread messages across every chat, for the sidebar. */
export const unreadTotal = (state: ChatStore) =>
  state.chats.reduce((sum, chat) => sum + chat.unread, 0);
