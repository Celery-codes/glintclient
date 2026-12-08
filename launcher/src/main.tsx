import React from "react";
import ReactDOM from "react-dom/client";
import { App } from "./app/App";
import "@fontsource-variable/archivo/wdth.css";
// The other faces Settings offers for headings and small text.
import "@fontsource-variable/bricolage-grotesque/index.css";
import "@fontsource-variable/fraunces/index.css";
import "@fontsource-variable/pixelify-sans/index.css";
import "./index.css";
import { applyAppearance, cachedAppearance } from "./lib/appearance";

// Before the first paint, so the window never opens in the wrong theme.
applyAppearance(cachedAppearance());

// The webview's "Back / Reload / Print" menu has no place in a desktop app. Text
// fields keep theirs for copy and paste, and development builds keep it for Inspect.
if (!import.meta.env.DEV) {
  window.addEventListener("contextmenu", (e) => {
    const target = e.target as HTMLElement;
    if (!target.closest("input, textarea, .selectable")) e.preventDefault();
  });
}

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
