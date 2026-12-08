import { motion } from "motion/react";
import { useEffect } from "react";
import { Link, Navigate, useLocation, useParams } from "react-router-dom";
import { ContentBrowser } from "../components/ContentBrowser";
import { CONTENT, type ContentKind } from "../lib/content";
import { cx } from "../lib/format";

const KINDS: ContentKind[] = ["mods", "resourcepacks", "shaderpacks"];
/** The tab that was open last, so the sidebar's Content returns to it. */
const TAB_KEY = "glint.content.tab";

function Tabs({ kind }: { kind: ContentKind }) {
  // The chosen instance rides along in the address, so it stays chosen across tabs.
  const { search } = useLocation();
  return (
    <nav aria-label="Content" className="flex items-center gap-1 rounded-md bg-surface p-1">
      {KINDS.map((item) => {
        const copy = CONTENT[item];
        const active = item === kind;
        return (
          <Link
            key={item}
            to={`${copy.route}${search}`}
            replace
            aria-current={active ? "page" : undefined}
            className={cx(
              "relative flex h-8 items-center gap-2 rounded-sm px-3 text-small font-medium transition-colors",
              active ? "text-on-accent" : "text-muted hover:text-text",
            )}
          >
            {active && (
              <motion.span
                layoutId="content-tab"
                className="absolute inset-0 rounded-sm bg-accent"
                transition={{ type: "spring", stiffness: 480, damping: 38 }}
              />
            )}
            <copy.icon size={15} className="relative" />
            <span className="relative">{copy.title}</span>
          </Link>
        );
      })}
    </nav>
  );
}

/** Mods, resource packs and shaders to install, one tab each. */
export function Content() {
  const { tab } = useParams();
  const kind = KINDS.find((item) => CONTENT[item].route === `/content/${tab}`);
  useEffect(() => {
    if (kind) localStorage.setItem(TAB_KEY, kind);
  }, [kind]);

  if (!kind) {
    const last = KINDS.find((item) => item === localStorage.getItem(TAB_KEY)) ?? "mods";
    return <Navigate to={CONTENT[last].route} replace />;
  }
  // Each kind starts fresh: its own search, categories and results.
  return <ContentBrowser key={kind} kind={kind} tabs={<Tabs kind={kind} />} />;
}
