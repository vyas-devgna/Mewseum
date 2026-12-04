# Mewseum artwork

Created on 4 December 2026 for this project with the built-in imagegen tool. These are original AI-generated demonstration assets, not photographs supplied by a user or records of real pets. The orange-and-white cat is the fictional sample cat **Biscuit**; the brown-grey tabby is **Miso**.

Keep the sample collection labelled in the application. Do not count these images as imported user originals, use them as evidence of the identity model's accuracy, or silently include them in a personal archive export.

## Files

| File | Dimensions | Purpose |
| --- | --- | --- |
| `public/art/hero.webp` | 1440 × 960 | Sleeping Biscuit editorial hero |
| `public/art/biscuit-1.webp` | 512 × 512 | Window portrait |
| `public/art/biscuit-2.webp` | 512 × 512 | Loaf on a cream quilt |
| `public/art/biscuit-3.webp` | 512 × 512 | Playing with a red knitted toy |
| `public/art/miso-1.webp` | 512 × 512 | Tabby portrait on a sage cushion |
| `public/art/miso-2.webp` | 512 × 512 | Sleeping in a woven basket |
| `public/art/miso-3.webp` | 512 × 512 | Sitting in a cardboard box |
| `public/art/curator.gif` | 256 × 256 | Looping slow-blink curator, 9 frames, 3.04 seconds |
| `public/art/curator-still.png` | 256 × 256 | Static alternative for reduced motion |
| `public/art/icon-192.png` | 192 × 192 | Installable PWA icon |
| `public/art/icon-512.png` | 512 × 512 | Installable PWA icon |
| `public/art/favicon.png` | 48 × 48 | Browser favicon |

The GIF is approximately 264 KiB and loops indefinitely. Use the static image when `prefers-reduced-motion: reduce` matches; the animation communicates no essential state. The oat-cream background is intentional. Never stretch the source photographs; use suitable object-fit cropping in thumbnails and preserve the full image in the viewer.

## Generation briefs

### Hero

An original photorealistic editorial photograph of an orange-and-white domestic shorthair asleep on a chunky oat-cream knit sofa. Soft morning window light, visible ears and one naturally resting white paw, realistic fur and anatomy. Cat toward the right with calm space to the left, warm neutral interior and distant sage cushion, no text or logo.

### Six sample photographs

A precise three-column, two-row contact sheet with no margins or gutters. Biscuit's identity uses the hero as reference. Top row: Biscuit's window portrait, loaf on cream quilt, and playing with a terracotta-red knitted mouse. Bottom row: a consistent green-eyed tabby Miso on a sage cushion, asleep in a woven basket, and sitting in a cardboard box. All cells use natural editorial home photography and warm daylight.

### Curator sprite sheet

Eight equal cells in four columns and two rows. A small espresso monoline loaf-cat drawing centered at the same scale in every cell on oat cream. Triangular ears, tucked paws, curled tail. A slow blink progresses through the cells and returns to its starting expression. No labels, scenery, shadows, or additional objects.

## Encoding and assembly

`scripts/make-assets.mjs` uses FFmpeg only to slice the generated sheets, resize/encode delivery assets, and assemble the GIF. It does not procedurally draw replacement artwork. The input photographs were 1536 × 1024; the curator sheet was 1774 × 887 and is normalized to even cell boundaries before slicing.

Run with source files from imagegen:

```sh
node scripts/make-assets.mjs hero-source.png photo-sheet-3x2.png curator-sheet-4x2.png
```

Source generation is stochastic; the prompts document intent rather than guarantee byte-identical regeneration. FFprobe verified the dimensions, animation duration, and frame count of the delivered assets.
