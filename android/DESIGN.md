# Mewseum Android interface

Mewseum is a private museum for someone's own photos. The library opens in light mode and gives the photos the full width. Gallery controls use plain type and familiar Android actions. Rounded, frosted materials are reserved for floating navigation and transient controls. Mimi is the one decorative element that responds to touch.

| Surface | Compose foundation | Mewseum decisions |
| --- | --- | --- |
| Library | Lazy grid, segmented buttons, menu, native insets | Square photos, narrow seams, date headings, visible All and Favorites, and pinch between Days, Months, and Years |
| Add | Modal bottom sheet and Android pickers | A single entry point for photos, camera, scanning, and backup restore. Gallery permissions begin at the scan action. |
| Navigation | Selection semantics, native touch targets, Compose Canvas, Haze | The four library destinations share one glass surface. Search gets its own control. Mimi runs on the upper edge and keeps the place where she lands. |
| Viewer | Telephoto, Coil, Media3, Compose gestures | Local tiled viewing, gesture-driven controls, and native playback |
| Settings and feedback | Compose lists, switches, and snackbar | Edited preferences keep clear selected state. Delete offers a time-limited Undo and a dismiss action. |

## Applied design references

The five design-focused agent-skill repositories below ranked highest in the GitHub search on 4 December 2026. The stars are repository counts. Broad skill collections and link directories were outside that comparison. The entries link to the revisions read for this pass.

| Skill | GitHub stars | Applied |
| --- | ---: | --- |
| [UI/UX Pro Max](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill/tree/eceaaca451febd5d6928f7edde90809ad20d7831) | 158,282 | Clear hierarchy, named actions, touch targets, and accessible navigation |
| [Taste Skill](https://github.com/Leonxlnx/taste-skill/tree/952435f63acece7d2fcb4b4d3c1786c1c43603e0) | 125,241 | Photo-led library and one signature motion surface |
| [Impeccable](https://github.com/pbakaus/impeccable/tree/837f3a633eb52df8d0443b8b2cc67e06e8792a4d) | 121,622 | Native audit, design consistency, edge-to-edge checks, and large-text review |
| [Hallmark](https://github.com/Nutlope/hallmark/tree/04977e15f3dfd6ee4b74c887dac3eb52665d6c92) | 66,299 | Existing semantic tokens, a single primary action, restrained decoration, and visible controls |
| [Emil Kowalski's design engineering skills](https://github.com/emilkowalski/skills/tree/f2a50de0df80919bea4a498af1c7d2b38bce5ebf) | 62,532 | Direct tracking during a lift, interruptible chase velocity, settling on release, and motion only when needed |

The project also uses [Vyas's UI Libraries skill](https://github.com/vyas-devgna/ui-libraries-skill/tree/18ce28376e2340986e5df5e32781e2bd7c763597). Its component and motion guidance maps to one existing Compose toolkit per surface. Its React components apply to the web project. Mobbin was unavailable in this session.
