// Makes the mod's interface sounds from the launcher's: `node tools/make-sounds.mjs <ffmpeg>`.
//
// The launcher's generator (launcher/scripts/gen-sounds.mjs) writes the short sounds as
// WAV files, and the menu's loop on request. The game reads OGG Vorbis, so each one is
// converted here with ffmpeg (any build with libvorbis; the `ffmpeg-static` npm package
// has one). The title screen's track (music/ambient.ogg) is not made here: it is the
// launcher's own ambient.ogg.
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const ffmpeg = process.argv[2] ?? process.env.FFMPEG ?? "ffmpeg";
const here = dirname(fileURLToPath(import.meta.url));
const launcher = join(here, "..", "..", "launcher");
const out = join(here, "..", "src", "client", "resources", "assets", "glintclient", "sounds");

/** The short sounds the game uses. Each needs an entry in sounds.json and in UiSounds.Effect. */
const EFFECTS = [
  "hover", "click", "toggle_on", "toggle_off", "tab", "launch",
  "open", "close", "select", "slide", "expand", "collapse", "confirm", "remove",
];

const scratch = mkdtempSync(join(tmpdir(), "glint-sounds-"));
try {
  execFileSync(process.execPath, [join(launcher, "scripts", "gen-sounds.mjs"), scratch], { stdio: "inherit" });
  const convert = (from, to, quality) => {
    mkdirSync(dirname(to), { recursive: true });
    execFileSync(ffmpeg, ["-y", "-loglevel", "error", "-i", from, "-c:a", "libvorbis", "-q:a", quality, to]);
    console.log(to);
  };
  for (const name of EFFECTS) {
    convert(join(launcher, "public", "sounds", `${name}.wav`), join(out, "ui", `${name}.ogg`), "5");
  }
  convert(join(scratch, "menu.wav"), join(out, "music", "menu.ogg"), "4");
} finally {
  rmSync(scratch, { recursive: true, force: true });
}
