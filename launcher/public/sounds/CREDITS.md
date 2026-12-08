# Sound credits

Every sound the launcher plays is in this folder. To use a different one, replace the
file with another of the same name and format; nothing else needs to change.

## Ambient music

| File | Title | Author | License | Source |
| --- | --- | --- | --- | --- |
| `ambient.ogg` | Heavenly Loop | isaiah658 | [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) (public domain, no attribution required) | https://opengameart.org/content/heavenly-loop |

Downloaded unchanged from OpenGameArt on 2026-11-15
(`https://opengameart.org/sites/default/files/Heavenly%20Loop_0.ogg`). The page listed
the license as CC0 on that date.

## Interface sounds

| File | Used for |
| --- | --- |
| `hover.wav` | Pointing at a control |
| `click.wav` | Clicking a button |
| `toggle_on.wav`, `toggle_off.wav` | Switches and checkboxes |
| `tab.wav` | Changing tab or section, next and previous |
| `open.wav`, `close.wav` | Buttons that open something (Open, Browse, New, Edit) and ones that put it away (Back, Cancel, Close, Done) |
| `select.wav` | Choosing one of several (radio buttons, list options) |
| `slide.wav` | A slider moving, higher the further along it is |
| `expand.wav`, `collapse.wav` | A section unfolding and folding away |
| `confirm.wav` | Save, Create, Install, Add, Apply and the like |
| `remove.wav` | Delete, Remove, Uninstall, Reset, Sign out |
| `launch.wav` | The Launch and Play buttons |
| `complete.wav` | An install finishing |
| `notify.wav` | A message |
| `error.wav` | An error |

These were made for Glint by `scripts/gen-sounds.mjs`, which builds each one from sine
tones. They are original to this project and copy no other launcher's sounds. Running
the script again writes them afresh, over any replacements.
