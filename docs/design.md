# Mewseum design

## Product direction

Mewseum is a small, personal home for cat photos and videos. The user asked for a cute, polished mobile app and supplied two visual references: warm orange, cream, and charcoal cartoon cats; and a pile of expressive chibi cats with strong dark outlines. The design centers on the user's memories, with a small amount of character artwork to give the app a recognizable personality.

The current direction uses a phone-width canvas, a two-column media gallery, bottom navigation, and sheets for focused tasks. On a larger screen the app retains its comfortable phone proportions. Viewing a memory, adding it to an album, and returning to the gallery should each take very few steps.

## UI skill and component installation

The project follows the user-requested [UI Libraries skill](https://github.com/vyas-devgna/ui-libraries-skill). BoardUI is the installed component system; its React Aria components provide the form and dialog behavior. The installation created source-owned components and the project-specific rules in [`AGENTS.md`](../AGENTS.md).

These are the commands used during development:

```sh
npx --yes boardui@0.5.12 init --yes
npx --yes boardui@0.5.12 add button icon-button input textarea modal search-field toast switch --yes
npx --yes boardui@0.5.12 add file-upload --yes
```

Use the installed components under `src/components/base/` through the `@/` import alias. Keep dialogs, inputs, switches, notifications, and buttons within this system. The gallery, album mosaics, and home composition are application-specific arrangements of those components.

The generated file-upload component was adapted to the actual asynchronous multiple-file import. Its demonstration progress behavior was removed; import feedback must reflect completed work and reported failures. Original media is handled by the application's storage code.

## Shape, color, and type

- **Color:** warm cream surfaces, rose primary actions, warm dark text, and restrained apricot or sage accents. Application components consume semantic BoardUI tokens. The mapping lives in [`src/index.css`](../src/index.css), including the dark appearance.
- **Shape:** rounded photo corners and soft sheet edges. Decorative framing is secondary to the image; avoid covering a cat's face with labels or controls.
- **Typography:** self-hosted DM Sans for controls and body copy, Nunito for rounded headings, and Caveat for occasional short handwritten accents. Their local imports are in [`src/main.tsx`](../src/main.tsx). Essential labels remain in the readable body face.
- **Hierarchy:** one clear primary action within each task. Keep dates, counts, and supporting copy quieter than media and album names.

The cream, rose, and rounded shapes establish warmth. The dark outlines and restrained spacing keep small icons and characters readable on a phone. The photographs and videos supply most of the visual variety.

## Artwork and motion

The supplied reference images informed the broad color, silhouette, and expression direction. They are not shipped as app artwork. New original artwork was generated with imagegen:

| Asset | Use |
| --- | --- |
| `public/art/cat-pile.webp` | Five original orange, cream, and charcoal cats with distinct expressions |
| `public/art/cat-pile-small.webp` | Smaller 640 × 320 version for a mobile header |
| `public/art/mimi.gif` | Mimi, the bow-wearing peach tabby, in a gentle idle blink |
| `public/art/mimi-still.png` | Static alternative to the animated mascot |
| `public/art/mimi-icon192.png` and `mimi-icon512.png` | Padded app-icon assets |

Mimi's production sheet contains nine consistently framed poses. FFmpeg sliced and encoded the generated frames into a real 256 × 256 GIF, with nine frames, a 3.28-second duration, and an infinite-loop extension. The GIF is approximately 237 KiB; the small cat-pile WebP is approximately 31 KiB. The frames and header share the same flat cartoon direction and rose bow detail.

When `prefers-reduced-motion: reduce` matches, use the still mascot and suppress decorative movement. Animation conveys no required information. Do not autoplay media in the gallery: a video should present a poster and an explicit play affordance, then use playback controls in the viewer. Preserve an understandable experience if animation or media playback is unavailable.

The fictional Biscuit and Miso sample photographs remain labeled as generated examples. They are separate from a user's imported memories. Earlier artwork and generation details are recorded in [`asset-provenance.md`](asset-provenance.md).

## Interaction rules

The main touch targets should be at least 44 × 44 CSS pixels. Album-picker rows and submit/cancel controls meet that minimum. BoardUI modals manage dialog semantics and focus; the mobile sheet styling adds safe-area spacing and a compact handle. The application uses `DirectionProvider` with the current locale, logical spacing, and visible keyboard focus styles.

Album actions use the word **memories** when the selection may contain both photos and videos. Internally, albums use `CollectionRecord`; this implementation name does not need to appear in the interface.

Adding to an existing album merges the selected IDs with its current membership and removes those IDs from exclusions. A smart album keeps its rules. A new album made through the picker is manual, containing only the selected memories. Picker counts for smart albums explicitly describe directly added members because the picker does not receive the full media list needed to evaluate its rules.

Busy states disable repeated submissions and dismissal while a change is being saved. Successful changes show concise feedback before navigation; failures keep the sheet open with an actionable message. Destructive operations explain whether they remove a grouping or the underlying media.

## Performance and review priorities

Serve the smaller header where its resolution is sufficient. Gallery cells should use image previews or video posters, reserve their display dimensions, and defer media that is outside the initial viewport. Avoid loading full originals just to populate an album chooser: it reads current album metadata only.

Review the smallest supported phone width, long album/cat names, empty states, large selections, touch and keyboard interaction, reduced motion, and an installed PWA with safe-area insets. Check that media remains the main content and that decorative artwork does not make ordinary actions harder to find.
