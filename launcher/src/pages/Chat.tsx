import { save as saveFileDialog } from "@tauri-apps/plugin-dialog";
import {
  Boxes,
  Camera,
  ChevronUp,
  Copy,
  Download,
  ImagePlus,
  MessageCircle,
  Plus,
  SendHorizontal,
  Settings2,
  Share2,
  Shirt,
  SlidersHorizontal,
  Smile,
  SmilePlus,
  Users,
  X,
} from "lucide-react";
import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ClipboardEvent,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { useNavigate } from "react-router-dom";
import { EmojiPicker, noteEmojiUsed } from "../components/EmojiPicker";
import { ShareCard } from "../components/ShareCards";
import {
  ShareCapeDialog,
  ShareInstanceDialog,
  ShareScreenshotsDialog,
  ShareSettingsDialog,
} from "../components/ShareDialogs";
import { SkinHead } from "../components/SkinHead";
import { Button, Dialog, EmptyState, Input } from "../components/ui";
import {
  MAX_IMAGES,
  MAX_MESSAGE,
  chatTitle,
  dayLabel,
  dmPartner,
  expired,
  imageFiles,
  listTime,
  prepareImage,
  preview,
  sameDay,
  timeOf,
  type ChatImage,
  type ChatSummary,
  type Member,
  type Message,
  type PreparedImage,
  type Reaction,
} from "../lib/chat";
import { cx } from "../lib/format";
import { toAppError } from "../lib/ipc";
import { shareIpc } from "../lib/share";
import { useChat } from "../stores/chat";
import { useFriends } from "../stores/friends";
import { toast } from "../stores/toasts";

/** The reactions one click away; the rest are behind the picker. */
const QUICK = ["👍", "❤️", "😂", "😮"];
/** Messages from one person this close together share one name line. */
const RUN_MS = 5 * 60 * 1000;

function Face({ member, size }: { member: Pick<Member, "mc_uuid" | "username">; size: number }) {
  return (
    <span
      className="flex shrink-0 items-center justify-center overflow-hidden rounded-md bg-raised text-muted"
      style={{ width: size, height: size, fontSize: Math.round(size * 0.42) }}
    >
      <SkinHead uuid={member.mc_uuid} name={member.username} size={size} />
    </span>
  );
}

/** A chat's picture in the list: the friend's face, or a mark for a group. */
function ChatFace({ chat, me, size }: { chat: ChatSummary; me: string; size: number }) {
  const partner = dmPartner(chat, me);
  if (partner) return <Face member={partner} size={size} />;
  return (
    <span
      className="flex shrink-0 items-center justify-center rounded-md bg-accent/14 text-accent"
      style={{ width: size, height: size }}
    >
      <Users size={Math.round(size * 0.5)} />
    </span>
  );
}

function ChatRow({
  chat,
  me,
  active,
  onOpen,
}: {
  chat: ChatSummary;
  me: string;
  active: boolean;
  onOpen: () => void;
}) {
  const last = chat.last_message;
  const who =
    last && last.kind !== "system" && chat.kind === "group"
      ? last.sender === me
        ? "You: "
        : `${chat.members.find((m) => m.user_id === last.sender)?.username ?? "Someone"}: `
      : last && last.kind !== "system" && last.sender === me
        ? "You: "
        : "";
  return (
    <li>
      <button
        type="button"
        onClick={onOpen}
        aria-current={active || undefined}
        className={cx(
          "flex w-full items-center gap-3 rounded-md px-2.5 py-2 text-left transition-colors",
          active ? "bg-accent/12" : "hover:bg-raised",
        )}
      >
        <ChatFace chat={chat} me={me} size={36} />
        <span className="min-w-0 flex-1">
          <span className="flex items-baseline gap-2">
            <span className={cx("min-w-0 flex-1 truncate", chat.unread > 0 && "font-semibold")}>
              {chatTitle(chat, me)}
            </span>
            {last && (
              <span className="shrink-0 text-small text-faint">{listTime(last.created_at)}</span>
            )}
          </span>
          <span className="flex items-center gap-2">
            <span
              className={cx(
                "min-w-0 flex-1 truncate text-[13px]",
                chat.unread > 0 ? "text-text" : "text-muted",
              )}
            >
              {last ? who + preview(last) : "No messages yet"}
            </span>
            {chat.unread > 0 && (
              <span
                aria-label={`${chat.unread} unread`}
                className="flex h-[18px] min-w-[18px] shrink-0 items-center justify-center rounded-full bg-accent px-1 text-[11px] leading-none font-semibold text-on-accent"
              >
                {chat.unread > 99 ? "99+" : chat.unread}
              </span>
            )}
          </span>
        </span>
      </button>
    </li>
  );
}

/** A picture opened large: its link, and the name to save it under. */
interface Viewing {
  url: string;
  name: string;
}

/** One sent picture: fetched through a short-lived link, or marked expired. */
function Picture({
  image,
  gone,
  onView,
}: {
  image: ChatImage;
  gone: boolean;
  onView: (viewing: Viewing) => void;
}) {
  const [url, setUrl] = useState<string | null | undefined>(gone ? null : undefined);
  useEffect(() => {
    if (gone) return;
    let live = true;
    void useChat
      .getState()
      .imageUrl(image)
      .then((link) => live && setUrl(link));
    return () => {
      live = false;
    };
  }, [image, gone]);

  // The box is the picture's own shape, so the page doesn't jump as it loads.
  const scale = Math.min(1, 320 / image.width, 240 / image.height);
  const size = {
    width: Math.max(48, Math.round(image.width * scale)),
    height: Math.max(48, Math.round(image.height * scale)),
  };
  if (url === null) {
    return (
      <div
        style={size}
        className="flex min-w-28 items-center justify-center rounded-md border border-dashed border-border text-small text-faint"
      >
        Expired
      </div>
    );
  }
  return (
    <button
      type="button"
      style={size}
      onClick={() => url && onView({ url, name: image.name })}
      className="overflow-hidden rounded-md border border-border bg-raised"
      aria-label={`Open ${image.name}`}
    >
      {url && (
        <img
          src={url}
          alt={image.name}
          draggable={false}
          onError={() => setUrl(null)}
          className="h-full w-full object-cover"
        />
      )}
    </button>
  );
}

function Reactions({
  message,
  reactions,
  me,
  names,
}: {
  message: Message;
  reactions: Reaction[];
  me: string;
  names: Map<string, string>;
}) {
  const grouped = useMemo(() => {
    const byEmoji = new Map<string, string[]>();
    for (const r of reactions) byEmoji.set(r.emoji, [...(byEmoji.get(r.emoji) ?? []), r.user_id]);
    return [...byEmoji.entries()];
  }, [reactions]);
  if (grouped.length === 0) return null;
  return (
    <div className="mt-1 flex flex-wrap gap-1">
      {grouped.map(([emoji, users]) => {
        const mine = users.includes(me);
        return (
          <button
            key={emoji}
            type="button"
            title={users.map((u) => (u === me ? "You" : (names.get(u) ?? "Someone"))).join(", ")}
            onClick={() => void useChat.getState().react(message, emoji)}
            className={cx(
              "flex h-6 items-center gap-1 rounded-full border px-2 text-[13px] leading-none transition-colors",
              mine
                ? "border-accent bg-accent/14 text-text"
                : "border-border bg-raised text-muted hover:border-faint",
            )}
          >
            <span className="text-[14px]">{emoji}</span>
            {users.length}
          </button>
        );
      })}
    </div>
  );
}

/** Where to put the emoji picker for a message's react button, kept on screen. */
interface PickerAt {
  message: Message;
  left: number;
  top: number;
}

function MessageRow({
  message,
  sender,
  startsRun,
  reactions,
  me,
  names,
  onView,
  onPickReaction,
}: {
  message: Message;
  sender: Member | null;
  startsRun: boolean;
  reactions: Reaction[];
  me: string;
  names: Map<string, string>;
  onView: (viewing: Viewing) => void;
  onPickReaction: (at: PickerAt) => void;
}) {
  if (message.kind === "system") {
    return <div className="py-1.5 text-center text-small text-faint">{message.body}</div>;
  }
  const gone = expired(message);
  return (
    <div className={cx("group relative flex gap-3 rounded-md px-2 hover:bg-surface", startsRun ? "mt-3 pt-1" : "pt-0.5", "pb-0.5")}>
      <div className="w-9 shrink-0">
        {startsRun ? (
          <Face member={sender ?? { mc_uuid: "", username: "?" }} size={36} />
        ) : (
          <span className="hidden pt-1 text-right text-[10px] leading-4 text-faint group-hover:block">
            {timeOf(message.created_at).replace(/\s?[AP]M$/i, "")}
          </span>
        )}
      </div>
      <div className="min-w-0 flex-1">
        {startsRun && (
          <div className="flex items-baseline gap-2">
            <span className="truncate font-semibold">{sender?.username ?? "Former member"}</span>
            <span className="shrink-0 text-small text-faint">{timeOf(message.created_at)}</span>
          </div>
        )}
        {message.kind === "share" && message.share ? (
          <ShareCard message={message} mine={message.sender === me} />
        ) : (
          message.body && (
            <p className="selectable break-words whitespace-pre-wrap">{message.body}</p>
          )
        )}
        {message.attachments.length > 0 && (
          <div className="mt-1 flex flex-wrap gap-1.5">
            {message.attachments.map((image) => (
              <Picture key={image.path} image={image} gone={gone} onView={onView} />
            ))}
          </div>
        )}
        <Reactions message={message} reactions={reactions} me={me} names={names} />
      </div>
      <div className="absolute -top-3 right-2 hidden items-center rounded-md border border-border bg-raised p-0.5 group-hover:flex">
        {QUICK.map((emoji) => (
          <button
            key={emoji}
            type="button"
            aria-label={`React with ${emoji}`}
            onClick={() => {
              noteEmojiUsed(emoji);
              void useChat.getState().react(message, emoji);
            }}
            className="flex h-7 w-7 items-center justify-center rounded-sm text-[15px] leading-none hover:bg-border"
          >
            {emoji}
          </button>
        ))}
        <button
          type="button"
          aria-label="More reactions"
          onClick={(e) => {
            const box = e.currentTarget.getBoundingClientRect();
            onPickReaction({
              message,
              // The picker is 292 by 320; keep all of it inside the window.
              left: Math.max(76, Math.min(box.right - 292, window.innerWidth - 300)),
              top: Math.max(8, Math.min(box.bottom + 4, window.innerHeight - 328)),
            });
          }}
          className="flex h-7 w-7 items-center justify-center rounded-sm text-muted hover:bg-border hover:text-text"
        >
          <SmilePlus size={15} />
        </button>
      </div>
    </div>
  );
}

function Composer({ chat, title }: { chat: string; title: string }) {
  const [text, setText] = useState("");
  const [images, setImages] = useState<PreparedImage[]>([]);
  const [sending, setSending] = useState(false);
  const [picking, setPicking] = useState(false);
  const [menu, setMenu] = useState(false);
  const [sharing, setSharing] = useState<"instance" | "screenshots" | "cape" | "settings" | null>(
    null,
  );
  const shareMenu = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!menu) return;
    const close = (e: MouseEvent) => {
      if (!shareMenu.current?.contains(e.target as Node)) setMenu(false);
    };
    window.addEventListener("mousedown", close);
    return () => window.removeEventListener("mousedown", close);
  }, [menu]);
  const box = useRef<HTMLTextAreaElement>(null);
  const filePicker = useRef<HTMLInputElement>(null);

  // A draft belongs to the chat it was typed in.
  useEffect(() => {
    setText("");
    setImages((held) => {
      held.forEach((image) => URL.revokeObjectURL(image.preview));
      return [];
    });
    box.current?.focus();
  }, [chat]);

  // The box grows with what is typed, up to a few lines.
  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 132)}px`;
  }, [text]);

  const add = async (files: File[]) => {
    for (const file of files) {
      try {
        const prepared = await prepareImage(file);
        setImages((held) => {
          if (held.length >= MAX_IMAGES) {
            URL.revokeObjectURL(prepared.preview);
            toast.info(`Up to ${MAX_IMAGES} images in one message.`);
            return held;
          }
          return [...held, prepared];
        });
      } catch (error) {
        toast.error(error instanceof Error ? error.message : String(error));
      }
    }
  };

  const send = async () => {
    const body = text.trim();
    if (sending || (!body && images.length === 0)) return;
    setSending(true);
    const sent = await useChat.getState().send(chat, body, images);
    setSending(false);
    if (sent) {
      images.forEach((image) => URL.revokeObjectURL(image.preview));
      setText("");
      setImages([]);
    }
    box.current?.focus();
  };

  const onKey = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
      e.preventDefault();
      void send();
    }
  };

  const onPaste = (e: ClipboardEvent<HTMLTextAreaElement>) => {
    const files = imageFiles(e.clipboardData?.items);
    if (files.length === 0) return;
    e.preventDefault();
    void add(files);
  };

  const insert = (emoji: string) => {
    const el = box.current;
    const at = el ? [el.selectionStart, el.selectionEnd] : [text.length, text.length];
    const next = text.slice(0, at[0]) + emoji + text.slice(at[1]);
    setText(next.slice(0, MAX_MESSAGE));
    requestAnimationFrame(() => {
      el?.focus();
      el?.setSelectionRange(at[0] + emoji.length, at[0] + emoji.length);
    });
  };

  return (
    <div
      className="shrink-0 px-5 pb-5"
      onDragOver={(e) => e.preventDefault()}
      onDrop={(e) => {
        e.preventDefault();
        void add(imageFiles(e.dataTransfer.items));
      }}
    >
      <div className="relative rounded-lg border border-border bg-surface focus-within:border-accent">
        {images.length > 0 && (
          <div className="flex flex-wrap gap-2 px-3 pt-3">
            {images.map((image, index) => (
              <div key={image.preview} className="relative">
                <img
                  src={image.preview}
                  alt={image.name}
                  className="h-16 w-16 rounded-md border border-border object-cover"
                />
                <button
                  type="button"
                  aria-label={`Remove ${image.name}`}
                  onClick={() => {
                    URL.revokeObjectURL(image.preview);
                    setImages(images.filter((_, i) => i !== index));
                  }}
                  className="absolute -top-1.5 -right-1.5 flex h-5 w-5 items-center justify-center rounded-full border border-border bg-raised text-muted hover:text-text"
                >
                  <X size={12} />
                </button>
              </div>
            ))}
          </div>
        )}
        <div className="flex items-end gap-1 p-1.5">
          <Button
            variant="ghost"
            aria-label="Attach images"
            icon={<ImagePlus size={18} />}
            onClick={() => filePicker.current?.click()}
          />
          <div ref={shareMenu} className="relative">
            <Button
              variant="ghost"
              aria-label="Share"
              aria-expanded={menu}
              icon={<Share2 size={18} />}
              onClick={() => setMenu(!menu)}
            />
            {menu && (
              <div className="absolute bottom-full left-0 z-20 mb-2 w-52 rounded-md border border-border bg-raised p-1.5">
                {(
                  [
                    ["instance", "An instance", Boxes],
                    ["screenshots", "Screenshots", Camera],
                    ["cape", "A cape", Shirt],
                    ["settings", "Glint settings", SlidersHorizontal],
                  ] as const
                ).map(([kind, label, Icon]) => (
                  <button
                    key={kind}
                    type="button"
                    onClick={() => {
                      setMenu(false);
                      setSharing(kind);
                    }}
                    className="flex h-9 w-full items-center gap-2 rounded-sm px-2 text-left hover:bg-border"
                  >
                    <Icon size={15} className="w-4 shrink-0 text-muted" />
                    {label}
                  </button>
                ))}
              </div>
            )}
          </div>
          <input
            ref={filePicker}
            type="file"
            accept="image/png,image/jpeg,image/webp,image/gif"
            multiple
            hidden
            onChange={(e) => {
              void add(Array.from(e.target.files ?? []));
              e.target.value = "";
            }}
          />
          <textarea
            ref={box}
            rows={1}
            value={text}
            maxLength={MAX_MESSAGE}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={onKey}
            onPaste={onPaste}
            placeholder={`Message ${title}`}
            aria-label={`Message ${title}`}
            className="min-h-9 min-w-0 flex-1 resize-none bg-transparent px-1.5 py-2 leading-5 text-text placeholder:text-faint focus:outline-none"
          />
          <Button
            variant="ghost"
            aria-label="Emoji"
            icon={<Smile size={18} />}
            onClick={() => setPicking(!picking)}
          />
          <Button
            variant="primary"
            aria-label="Send"
            disabled={sending || (!text.trim() && images.length === 0)}
            icon={<SendHorizontal size={17} />}
            onClick={() => void send()}
          />
        </div>
        {sharing === "instance" && (
          <ShareInstanceDialog chat={chat} onClose={() => setSharing(null)} />
        )}
        {sharing === "cape" && <ShareCapeDialog chat={chat} onClose={() => setSharing(null)} />}
        {sharing === "settings" && (
          <ShareSettingsDialog chat={chat} onClose={() => setSharing(null)} />
        )}
        {sharing === "screenshots" && (
          <ShareScreenshotsDialog
            room={MAX_IMAGES - images.length}
            onPick={(files) => void add(files)}
            onClose={() => setSharing(null)}
          />
        )}
        {picking && (
          <EmojiPicker
            className="absolute right-0 bottom-full mb-2"
            onPick={insert}
            onClose={() => setPicking(false)}
          />
        )}
      </div>
    </div>
  );
}

function Conversation({ chat, me }: { chat: ChatSummary; me: string }) {
  const messages = useChat((s) => s.messages[chat.chat_id]);
  const more = useChat((s) => s.more[chat.chat_id] ?? false);
  const reactions = useChat((s) => s.reactions);
  const [viewing, setViewing] = useState<Viewing | null>(null);
  const [pickerAt, setPickerAt] = useState<PickerAt | null>(null);
  const [managing, setManaging] = useState(false);
  const [loadingEarlier, setLoadingEarlier] = useState(false);
  const scroller = useRef<HTMLDivElement>(null);
  /** Whether the view was at the newest message before the last change. */
  const atBottom = useRef(true);
  /** The list's height before older messages were added above. */
  const heightBefore = useRef<number | null>(null);

  const members = useMemo(() => new Map(chat.members.map((m) => [m.user_id, m])), [chat.members]);
  const names = useMemo(
    () => new Map(chat.members.map((m) => [m.user_id, m.username])),
    [chat.members],
  );
  const title = chatTitle(chat, me);

  useLayoutEffect(() => {
    atBottom.current = true;
  }, [chat.chat_id]);

  useLayoutEffect(() => {
    const el = scroller.current;
    if (!el) return;
    if (heightBefore.current !== null) {
      // Older messages arrived above: stay on the message that was at the top.
      el.scrollTop += el.scrollHeight - heightBefore.current;
      heightBefore.current = null;
    } else if (atBottom.current) {
      el.scrollTop = el.scrollHeight;
    }
  }, [messages, chat.chat_id]);

  const earlier = async () => {
    if (loadingEarlier) return;
    setLoadingEarlier(true);
    heightBefore.current = scroller.current?.scrollHeight ?? null;
    await useChat.getState().loadEarlier(chat.chat_id);
    setLoadingEarlier(false);
  };

  useEffect(() => {
    if (!viewing) return;
    const close = (e: globalThis.KeyboardEvent) => e.key === "Escape" && setViewing(null);
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [viewing]);

  let rows: ReactNode[] = [];
  if (messages) {
    let previous: Message | null = null;
    for (const message of messages) {
      const newDay = !previous || !sameDay(previous.created_at, message.created_at);
      if (newDay) {
        rows.push(
          <div key={`day-${message.id}`} className="my-3 flex items-center gap-3 px-2">
            <span className="h-px flex-1 bg-border" />
            <span className="text-small text-faint">{dayLabel(message.created_at)}</span>
            <span className="h-px flex-1 bg-border" />
          </div>,
        );
      }
      const startsRun =
        newDay ||
        !previous ||
        previous.kind === "system" ||
        previous.sender !== message.sender ||
        Date.parse(message.created_at) - Date.parse(previous.created_at) > RUN_MS;
      rows.push(
        <MessageRow
          key={message.id}
          message={message}
          sender={message.sender ? (members.get(message.sender) ?? null) : null}
          startsRun={startsRun}
          reactions={reactions[message.id] ?? []}
          me={me}
          names={names}
          onView={setViewing}
          onPickReaction={setPickerAt}
        />,
      );
      previous = message;
    }
  } else {
    rows = [];
  }

  return (
    <div className="flex h-full min-w-0 flex-1 flex-col">
      <header className="flex h-16 shrink-0 items-center gap-3 border-b border-border px-5">
        <ChatFace chat={chat} me={me} size={32} />
        <div className="min-w-0 flex-1">
          <h2 className="font-display truncate text-[16px]">{title}</h2>
          {chat.kind === "group" && (
            <div className="truncate text-small text-muted">
              {chat.members.length} members
            </div>
          )}
        </div>
        {chat.kind === "group" && (
          <Button
            variant="ghost"
            aria-label="Group settings"
            icon={<Settings2 size={17} />}
            onClick={() => setManaging(true)}
          />
        )}
      </header>

      <div
        ref={scroller}
        onScroll={(e) => {
          const el = e.currentTarget;
          atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 60;
        }}
        className="min-h-0 flex-1 overflow-y-auto px-3 py-3"
      >
        {more && (
          <div className="flex justify-center pb-2">
            <Button
              size="sm"
              variant="ghost"
              disabled={loadingEarlier}
              icon={<ChevronUp size={15} />}
              onClick={() => void earlier()}
            >
              Earlier messages
            </Button>
          </div>
        )}
        {messages && messages.length === 0 && (
          <p className="pt-10 text-center text-muted">
            Nothing here yet. Say hello to {title}.
          </p>
        )}
        {rows}
      </div>

      <Composer chat={chat.chat_id} title={title} />

      {pickerAt && (
        <div className="fixed z-40" style={{ left: pickerAt.left, top: pickerAt.top }}>
          <EmojiPicker
            onPick={(emoji) => {
              void useChat.getState().react(pickerAt.message, emoji);
              setPickerAt(null);
            }}
            onClose={() => setPickerAt(null)}
          />
        </div>
      )}
      {viewing && (
        <div
          role="dialog"
          aria-label="Image"
          className="dialog-backdrop fixed inset-0 z-40 flex items-center justify-center bg-black/80 p-10"
          onClick={() => setViewing(null)}
        >
          <img src={viewing.url} alt={viewing.name} className="max-h-full max-w-full rounded-md" />
          <div
            className="absolute top-12 right-6 flex gap-2"
            onClick={(e) => e.stopPropagation()}
          >
            <Button
              variant="secondary"
              icon={<Copy size={16} />}
              onClick={() =>
                void shareIpc
                  .copyImage(viewing.url)
                  .then(() => toast.success("Copied the picture."))
                  .catch((error) => toast.error(toAppError(error).message))
              }
            >
              Copy
            </Button>
            <Button
              variant="secondary"
              icon={<Download size={16} />}
              onClick={() =>
                void saveFileDialog({ defaultPath: viewing.name.replace(/[\\/:*?"<>|]/g, "_") })
                  .then((dest) => (dest ? shareIpc.saveImage(viewing.url, dest) : null))
                  .then((saved) => saved && toast.success(`Saved to ${saved}`))
                  .catch((error) => toast.error(toAppError(error).message))
              }
            >
              Save
            </Button>
            <Button
              variant="secondary"
              aria-label="Close"
              icon={<X size={17} />}
              onClick={() => setViewing(null)}
            />
          </div>
        </div>
      )}
      {managing && <GroupDialog chat={chat} me={me} onClose={() => setManaging(false)} />}
    </div>
  );
}

function GroupDialog({
  chat,
  me,
  onClose,
}: {
  chat: ChatSummary;
  me: string;
  onClose: () => void;
}) {
  const friends = useFriends((s) => s.people).filter((p) => p.relation === "friend");
  const [name, setName] = useState(chat.name ?? "");
  const [adding, setAdding] = useState("");
  const [leaving, setLeaving] = useState(false);
  const [busy, setBusy] = useState(false);
  const { renameGroup, addMember, removeMember, leaveGroup } = useChat.getState();
  const owner = chat.owner === me;
  const addable = friends.filter((f) => !chat.members.some((m) => m.user_id === f.user_id));
  const run = (work: Promise<unknown>) => {
    setBusy(true);
    void work.finally(() => setBusy(false));
  };

  return (
    <Dialog title="Group settings" onClose={onClose} width="max-w-lg">
      <div className="flex flex-col gap-5 pb-2">
        <form
          className="flex items-end gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            if (name.trim() && name.trim() !== chat.name) run(renameGroup(chat.chat_id, name));
          }}
        >
          <label className="flex min-w-0 flex-1 flex-col gap-1.5">
            <span className="text-small text-muted">Name</span>
            <Input value={name} maxLength={60} onChange={(e) => setName(e.target.value)} />
          </label>
          <Button
            variant="primary"
            type="submit"
            disabled={busy || !name.trim() || name.trim() === chat.name}
          >
            Rename
          </Button>
        </form>

        <div className="flex flex-col gap-2">
          <h3 className="font-medium">
            Members <span className="text-faint">{chat.members.length}</span>
          </h3>
          <ul className="flex max-h-52 flex-col gap-1.5 overflow-y-auto">
            {chat.members.map((member) => (
              <li key={member.user_id} className="flex items-center gap-3">
                <Face member={member} size={28} />
                <span className="min-w-0 flex-1 truncate">
                  {member.username}
                  {member.user_id === me && <span className="text-faint"> (you)</span>}
                </span>
                {member.user_id === chat.owner && (
                  <span className="text-small text-muted">Owner</span>
                )}
                {owner && member.user_id !== me && (
                  <Button
                    size="sm"
                    disabled={busy}
                    onClick={() => run(removeMember(chat.chat_id, member.user_id))}
                  >
                    Remove
                  </Button>
                )}
              </li>
            ))}
          </ul>
          {addable.length > 0 && chat.members.length < 20 && (
            <div className="flex items-center gap-2 pt-1">
              <select
                value={adding}
                onChange={(e) => setAdding(e.target.value)}
                aria-label="Friend to add"
                className="h-9 min-w-0 flex-1 rounded-md border border-border bg-bg px-3 text-text focus:border-accent focus:outline-none"
              >
                <option value="">Add a friend…</option>
                {addable.map((friend) => (
                  <option key={friend.user_id} value={friend.user_id}>
                    {friend.username}
                  </option>
                ))}
              </select>
              <Button
                disabled={busy || !adding}
                icon={<Plus size={16} />}
                onClick={() => {
                  run(addMember(chat.chat_id, adding));
                  setAdding("");
                }}
              >
                Add
              </Button>
            </div>
          )}
        </div>

        <div className="flex items-start justify-between gap-6 border-t border-border pt-4">
          <div className="flex min-w-0 flex-col gap-1">
            <span className="font-medium">Leave group</span>
            <span className="text-small text-muted">
              {leaving
                ? "You'll need a member to add you back. Leave?"
                : "You stop getting its messages. The group carries on without you."}
            </span>
          </div>
          {leaving ? (
            <div className="flex shrink-0 gap-2">
              <Button onClick={() => setLeaving(false)}>Stay</Button>
              <Button
                variant="danger"
                disabled={busy}
                onClick={() => run(leaveGroup(chat.chat_id).then((left) => left && onClose()))}
              >
                Leave
              </Button>
            </div>
          ) : (
            <Button variant="danger" onClick={() => setLeaving(true)}>
              Leave
            </Button>
          )}
        </div>
      </div>
    </Dialog>
  );
}

/** Start a chat: one friend for a direct chat, or a name and several for a group. */
function NewChatDialog({ onClose }: { onClose: () => void }) {
  const friends = useFriends((s) => s.people)
    .filter((p) => p.relation === "friend")
    .sort((a, b) => a.username.localeCompare(b.username));
  const [group, setGroup] = useState(false);
  const [name, setName] = useState("");
  const [picked, setPicked] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const { openDm, createGroup, show } = useChat.getState();

  const open = async (work: Promise<string | null>) => {
    setBusy(true);
    const chat = await work;
    setBusy(false);
    if (chat) {
      void show(chat);
      onClose();
    }
  };

  return (
    <Dialog
      title={group ? "New group" : "New chat"}
      onClose={onClose}
      onBack={group ? () => setGroup(false) : undefined}
      footer={
        group ? (
          <Button
            variant="primary"
            disabled={busy || !name.trim() || picked.length === 0}
            onClick={() => void open(createGroup(name, picked))}
          >
            Create group
          </Button>
        ) : (
          <Button icon={<Users size={16} />} disabled={friends.length === 0} onClick={() => setGroup(true)}>
            New group
          </Button>
        )
      }
      footerNote={group ? `${picked.length} picked` : undefined}
    >
      {friends.length === 0 ? (
        <p className="text-muted">Add a friend on the Friends page first.</p>
      ) : (
        <div className="flex flex-col gap-3">
          {group && (
            <Input
              autoFocus
              value={name}
              maxLength={60}
              placeholder="Group name"
              aria-label="Group name"
              onChange={(e) => setName(e.target.value)}
            />
          )}
          <ul className="flex max-h-72 flex-col gap-1 overflow-y-auto">
            {friends.map((friend) => {
              const on = picked.includes(friend.user_id);
              return (
                <li key={friend.user_id}>
                  <button
                    type="button"
                    disabled={busy}
                    aria-pressed={group ? on : undefined}
                    onClick={() =>
                      group
                        ? setPicked((held) =>
                            held.includes(friend.user_id)
                              ? held.filter((id) => id !== friend.user_id)
                              : [...held, friend.user_id],
                          )
                        : void open(openDm(friend.user_id))
                    }
                    className={cx(
                      "flex w-full items-center gap-3 rounded-md border px-2.5 py-2 text-left transition-colors",
                      on ? "border-accent bg-accent/12" : "border-transparent hover:bg-raised",
                    )}
                  >
                    <Face member={friend} size={28} />
                    <span className="min-w-0 flex-1 truncate">{friend.username}</span>
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      )}
    </Dialog>
  );
}

export function Chat() {
  const phase = useFriends((s) => s.phase);
  const me = useChat((s) => s.me);
  const chats = useChat((s) => s.chats);
  const loaded = useChat((s) => s.loaded);
  const open = useChat((s) => s.open);
  const [creating, setCreating] = useState(false);
  const navigate = useNavigate();

  // Only while this page is showing does the picked chat count as being read.
  useEffect(() => {
    useChat.getState().setVisible(true);
    return () => useChat.getState().setVisible(false);
  }, []);

  if (phase !== "on" || !me) {
    return (
      <EmptyState
        icon={<MessageCircle size={40} />}
        title="Chat with friends"
        action={
          <Button variant="primary" onClick={() => navigate("/friends")}>
            Go to Friends
          </Button>
        }
      >
        Chat is part of friends. Turn friends on first.
      </EmptyState>
    );
  }

  const current = chats.find((c) => c.chat_id === open) ?? null;

  return (
    <div className="flex h-full">
      <aside className="flex w-72 shrink-0 flex-col border-r border-border">
        <header className="flex h-16 shrink-0 items-center justify-between px-5">
          <h1 className="font-display text-[22px]">Chat</h1>
          <Button
            variant="ghost"
            aria-label="New chat"
            icon={<Plus size={18} />}
            onClick={() => setCreating(true)}
          />
        </header>
        <ul className="flex min-h-0 flex-1 flex-col gap-0.5 overflow-y-auto px-2.5 pb-4">
          {chats.map((chat) => (
            <ChatRow
              key={chat.chat_id}
              chat={chat}
              me={me}
              active={chat.chat_id === open}
              onOpen={() => void useChat.getState().show(chat.chat_id)}
            />
          ))}
          {loaded && chats.length === 0 && (
            <li className="px-2.5 pt-2 text-[13px] text-muted">
              No chats yet. Press + to message a friend.
            </li>
          )}
        </ul>
      </aside>

      {current ? (
        <Conversation key={current.chat_id} chat={current} me={me} />
      ) : (
        <div className="min-w-0 flex-1">
          <EmptyState icon={<MessageCircle size={40} />} title="Pick a chat">
            Choose one on the left, or press + to start a new one.
          </EmptyState>
        </div>
      )}

      {creating && <NewChatDialog onClose={() => setCreating(false)} />}
    </div>
  );
}
