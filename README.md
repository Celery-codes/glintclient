# Glint

![Glint: Minecraft launcher + client](branding/discord/glint-banner-1920x1080.png)

A Minecraft: Java Edition client for Windows: a desktop launcher and a Fabric client mod
that the launcher installs and keeps up to date.

**Current version: 0.76.0.** The mod is built for Minecraft 26.4, and 26.3 instances keep the 0.75.0 build; the launcher runs other
versions too, without the mod's features.

## Download

Get `Glint_<version>_x64-setup.exe` from the
[latest release](https://github.com/Celery-codes/glintclient/releases/latest). It
installs per user, with no admin prompt. The build is not code-signed, so Windows
SmartScreen shows "Windows protected your PC" the first time: **More info → Run anyway**.
Installed copies check for a newer release when they open and offer to install it.

The mod's jar (`glintclient-<version>.jar`) is attached to each release too, but there is
no need to download it: the launcher puts it into every instance that wants it.

## What is in this repository

| Folder | What it is |
|---|---|
| `launcher/` | Desktop launcher. Tauri 2 with a Rust backend and a React + TypeScript UI. |
| `launcher/crates/glint-core/` | All launcher logic (sign-in, metadata, install, Java, instances, launch, mods, cosmetics, friends). No UI dependency. |
| `launcher/src-tauri/` | The Tauri shell: thin commands over `glint-core`. |
| `client-mod/` | The Fabric mod, `glintclient`. Its [README](client-mod/README.md) describes every feature and how it is built. |
| `capes/` | The cape service (Vercel): the Glint cape catalog and who wears what. See its [README](capes/README.md). |
| `supabase/` | The friends, chat and sharing service (a Supabase project): migrations and functions. See its [README](supabase/README.md). |
| `branding/` | Logo and `tokens.json`, the colors shared by the launcher and the mod. |

## The launcher

- **Playing:** Microsoft sign-in with several accounts, automatic Java, installing and
  launching Minecraft with Fabric, and a live game log. Home shows your skin and one
  Launch button.
- **Instances:** a new instance starts from Glint's preset (Vanilla+ Performance, about
  80 mods), a modpack from Modrinth or CurseForge, an import, or from scratch. Import
  takes a `.mrpack` or CurseForge zip, a folder, or an instance found in Prism, MultiMC,
  the Modrinth App, the CurseForge app or the official launcher. Export writes a
  standard `.mrpack`. Fabric only: Forge, NeoForge and Quilt packs are refused.
- **Instance editor:** tabs for mods, resource packs, shaders, worlds, servers,
  screenshots and the log, an icon for each instance, and copying settings from another
  instance part by part.
- **Content:** one browser over Modrinth and CurseForge for mods, resource packs and
  shader packs: install with dependencies, enable and disable, update checks. A mod
  listed on both sites is installed once. A resource pack that is "on" is written into
  the game's `options.txt`, so it is active next launch.
- **Changing an instance's Minecraft version** moves its mods with it: each mod is
  switched to its build for that version, and the ones with no build are listed.
- **Profiles:** save an instance's settings (keybinds, video, Glint settings and so on)
  as a profile, apply it to other instances, export and import it. Keybind profiles can
  be switched in the game without a restart.
- **Cosmetics:** change your skin (upload, classic/slim, a library of saved skins) and
  Minecraft cape through Mojang's API, and wear a Glint cape that other Glint players
  see in the game: from the catalog or one of up to eight you upload and name, animated
  or not. How Glint capes look to you (stiff like the game's own, or wavy cloth with
  flow, wind and wave settings) is your own choice, and it and the cape you wear can be
  changed here or in the game's Glint menu; each shows the other's changes.
- **Friends:** add friends by Minecraft username, see whether they are in the launcher or
  in a game (and on which server, unless they hide it), and join their server from an
  instance of yours. Off until you turn it on. Your Minecraft account is proved to the
  service with Mojang's join check; no Microsoft or Minecraft token is sent to it.
- **Chat:** direct messages and group chats with friends, with history, unread counts,
  emoji, reactions and pasted or attached images (deleted after 30 days). Notices for
  messages, friend requests and friends coming online show in the launcher, as Windows
  notifications, or as a small toast in a running game; each kind can be switched off,
  and there is a do-not-disturb switch.
- **Sharing:** send an instance, screenshots, one of your capes or Glint settings in a
  chat, as a card. An instance travels as its mod list (each mod downloaded from Modrinth
  at the other end and checked against its hash; mod files are never sent), with configs,
  packs and Glint settings only if chosen. Nothing is applied on arrival: the person
  receiving it sees what is inside first, a shared file holding a program is refused, an
  instance installs as a new one, and applied Glint settings can be undone. Shared files
  are deleted after 30 days.
- **Statistics:** a page of how much you play, when, and where: total playtime,
  sessions, streaks, playtime per day, by hour, weekday and month, session lengths, and
  time per instance, in singleplayer and on each server. Every game started from Glint
  is recorded in `stats/sessions.json` in the data folder; where you were comes from
  the game's own log. Nothing is sent anywhere.
- **Discord presence:** while Glint is open, Discord shows "In the launcher", or the
  Minecraft version and instance being played with the time so far. Never the server or
  world. It can be switched off in Settings.
- **Settings:** what the launcher does while you play (stay, hide, close), running in
  the background with a tray icon, dark or light theme, accent color, fonts, interface
  size, Home backgrounds and weather, ambient music and interface sounds. The game's
  Glint screens follow the same look.
- **Updates:** installed copies check GitHub Releases on start and offer to install a
  newer version. The Glint mod in each instance is kept current the same way, matched to
  the instance's Minecraft version.

## The client mod

Everything is a card in one in-game menu (Right Shift), with a search that reaches every
setting, a drag-and-drop HUD editor, four menu themes and a first-time setup. Each
feature can be switched off, and most are off until chosen.
[client-mod/README.md](client-mod/README.md) explains each one.

- **HUD:** FPS, coordinates (with saved places and copying), keystrokes, potion status,
  armor status, velocity, tab list, and a sprint and sneak line.
- **PvP:** a crosshair you draw yourself, hit color, styled hitboxes, a TNT timer.
- **Visual:** name tags, particles, time of day, weather, motion blur, fullbright, the
  enchantment glint's color and speed, block outline.
- **Quality of life:** zoom, chat tabs, shortcuts and copying, chat filters, highlights
  and timestamps, a volume for every sound, map previews, the Texture Builder for
  placing mixed blocks, notes with a calculator and material lists, and a set of
  measured performance tweaks.
- **Freecam and the autoclicker** are not fine on every server, so on a server each asks
  first (Allow, Not now, Never) and remembers the answer per server.
- **Cosmetics:** Glint capes on you and on other Glint players, stiff or as cloth, and a
  small badge on Glint players' name tags.
- **Screens:** Glint's own title screen with picture backgrounds, a screenshots gallery
  and an account panel, loading screens, pause menu, and restyled lists of worlds,
  servers and resource packs. The original main menu is one button away.
- **Other mods:** every installed mod gets a card, with its config screen when Mod Menu
  is present. Mods that need OneConfig for their settings run without it.

## Requirements

- Windows 10 or 11 (the code is written to be portable; only Windows is tested)
- [Rust](https://rustup.rs) (stable, MSVC toolchain) and the Visual Studio C++ build tools
- Node.js 22 or newer
- For the mod: a JDK 25 (see `client-mod/README.md`)

## Running it

```sh
cd launcher
npm install
npm run tauri dev      # run the launcher
npm run tauri build    # build the installer
cargo test -p glint-core
cargo test -p glint-core --test live_mods -- --ignored   # checks against the real Modrinth API
```

`glint-core` also has a headless end-to-end check that installs and starts the game
without the UI:

```sh
cargo run -p glint-core --example smoke -- <some-empty-folder>
```

## Signing in

Minecraft sign-in needs an Azure app registration, and Mojang has to approve it.

1. In the [Azure portal](https://portal.azure.com), go to **App registrations → New
   registration**. Choose **Personal Microsoft accounts only** and leave the redirect URI
   empty.
2. Under **Authentication**, set **Allow public client flows** to **Yes**.
3. Copy the **Application (client) ID** into the launcher's Settings page, or set
   `GLINT_AZURE_CLIENT_ID`.
4. Submit the client ID to Mojang at <https://aka.ms/mce-reviewappid>. Until it's approved,
   sign-in fails at the final step with a message saying so.

No client secret is involved. Refresh tokens are stored in the operating system's
credential store, not in a file.

Development builds have a **Play offline** button on each instance, for testing the launch
pipeline without an approved app. It is compiled out of release builds.

## Configuration

Settings live in `%APPDATA%\dev.glintclient.launcher\config.json`, edited through the
Settings page. These values can also come from the environment, which takes precedence:

| Variable | Purpose |
|---|---|
| `GLINT_AZURE_CLIENT_ID` | Azure application (client) ID |
| `GLINT_CURSEFORGE_API_KEY` | CurseForge API key for the mod browser. Without one, the browser shows Modrinth only. |
| `GLINT_DISCORD_CLIENT_ID` | Discord application ID for the presence. Environment or build time only; without one there is no presence. The application's name is what Discord shows after "Playing", and its art asset named `glint` is the picture. |
| `GLINT_SUPABASE_URL`, `GLINT_SUPABASE_ANON_KEY` | The friends service: a Supabase project URL and its publishable (anon) key. Environment or build time only; without both there is no Friends page. Not secrets. The service role key never goes in the launcher. See `supabase/README.md`. |

Setting any of these at build time bakes it into the binary as the default, which is
how a public build ships them. Nothing is hardcoded in the source.

## Building a release for other people

The goal is an installer that works with no setup: sign-in and CurseForge just work.

1. **Get a CurseForge API key** (once). Sign in at
   <https://console.curseforge.com> with a CurseForge/Overwolf account, accept the
   third-party API terms, and open **API Keys** in the left menu. Copy the key shown
   there. (If the console asks you to create a studio first, any name is fine.)
2. **Make an update signing key** (once):

   ```powershell
   cd launcher
   npm run tauri signer generate -- -w $env:USERPROFILE\.tauri\glint.key
   ```

   Put the contents of the `.pub` file in `src-tauri/tauri.conf.json` under
   `plugins.updater.pubkey`. Back up the private key: installed copies only accept
   releases signed with it, so losing it strands them on their current version.
3. **Put the keys in `launcher/.env.release`.** Copy `launcher/.env.example` to
   `launcher/.env.release` and fill in `GLINT_CURSEFORGE_API_KEY`, `GLINT_AZURE_CLIENT_ID`
   and the path to the signing key. The file is git-ignored; never commit it.
4. **Build and publish:**

   ```powershell
   cd launcher
   .\scripts\build-release.ps1 -Publish -Notes "What changed"
   ```

   This runs `npm run tauri build` with those variables set (Rust compiles the `GLINT_*`
   values in with `option_env!`), builds the mod's jar, writes `latest.json` for the updater, and creates the
   GitHub release with all three files. Without `-Publish` it only builds; the installer is
   `launcher\target\release\bundle\nsis\Glint_<version>_x64-setup.exe`. The
   first build downloads NSIS; expect several minutes for the release compile.
5. **Hand out the `-setup.exe`** (or the release page). It installs per user (no admin
   prompt), adds a Start menu entry, and fetches WebView2 if a machine somehow lacks it.
   The build is not code-signed, so Windows SmartScreen shows "Windows protected your PC"
   the first time; **More info → Run anyway** gets past it. A signing certificate (for
   example Azure Trusted Signing) removes that warning and is the one thing worth adding
   later.

**Shipping an update** is step 4 again after bumping `version` in
`launcher/package.json`, `launcher/src-tauri/tauri.conf.json`,
`launcher/src-tauri/Cargo.toml` and `launcher/crates/glint-core/Cargo.toml`. The script
gives the mod the same version. Installed copies check
<https://github.com/Celery-codes/glintclient/releases/latest/download/latest.json> when
they open and ask whether to install the new version.

The release build has no **Play offline** button and refuses offline launches; sign-in
needs the Azure app to be approved by Mojang first (see Signing in).

## Theme

`branding/tokens.json` is the single source for colors and radii. To change the accent,
edit `color.accent` there; the launcher regenerates its CSS variables on the next
`dev` or `build`.
