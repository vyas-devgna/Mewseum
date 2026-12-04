# Android feature audit

This is the 0.3 baseline for the Android rebuild. “Works” means the feature exists and its core path has evidence from code, an automated check, or an on-device run. The decision column tracks the work still needed to meet the rebuild brief.

| Feature | State | Decision | Reason |
| --- | --- | --- | --- |
| Empty library and skippable setup | Works | Keep the empty start, replace the welcome form in P1 | Current setup does not add sample content. Give import, scan, and restore a direct route. |
| Photo Picker and copy into Mewseum | Works | Keep and verify EXIF, partial access, and large batches | Keeps originals independent of gallery permissions. Tests use small archives and generated fixtures. |
| Find cats on this phone | Half-built | Build the opt-in gallery scan in P1 | Detection runs after import. The app has no pre-import scan or review screen. |
| Camera capture | Works | Keep system camera, expose on import and in shortcuts | Current entry point is buried in the empty library. |
| Incoming Android Sharesheet | Works | Keep, add cat shortcuts in P4 | Accepts single and multiple media streams. There is no cat-specific destination. |
| Local storage and exact duplicates | Works | Keep and extend integrity testing | Imports stream unchanged bytes and deduplicate by SHA-256. |
| ZIP backup and PWA compatibility | Works | Keep v1; add round-trip and upgrade tests | A real photo and video round-tripped with matching bytes in the prior checkpoint. Keep metadata and old archive behavior. |
| Timeline and thumbnails | Half-built | Refine in P1 | Month groups and a density button exist. Add scale changes, sticky headers, a fast scroller, and bounded performance tests. |
| Batch selection, favorite, album, and export | Works | Keep and extend in P1 | Long press and individual toggles work. Drag selection and undo need work. |
| Photo viewer | Half-built | Prioritize in P1 | Full-screen paging, pinch zoom, double tap, filmstrip, and an Info sheet exist. Tiled decode, gesture handoff, shared transition, and TalkBack actions are absent. |
| Video viewer | Half-built | Complete viewer and editing in P1 and P3 | Media3 plays saved originals. Inline controls, looping policy, frame scrubber, trimming, and poster selection need work. |
| Photo details and metadata | Half-built | Consolidate into Info in P1 | Captions, tags, cats, and date display exist. Inline date editing, place and camera details, and selectable OCR need work. |
| Sharing | Works | Keep system sharing and add privacy options | Original sharing uses a temporary URI grant. Smaller copies with location stripped are missing. |
| Albums and rules | Works | Keep rules and use plain-language controls | Manual groups, auto-filling rules, and explicit membership overrides are present. |
| Collections | Half-built | Make the existing tab a browser in P1 | Albums and Recently Deleted are present. Place, things, sticker, screenshot, and protected collections are missing. |
| Recently Deleted | Works | Keep, add retention and verify restore | Soft delete, immediate undo, restore, and explicit removal exist. Verify 30-day expiration separately. |
| Cat profiles and cat groups | Half-built | Keep manual overrides and calibrate automated profiles in P2 | Confirmed suggestions persisted in the generated-cat fixture run. Current suggestions rely on detector crops and have no held-out precision result. |
| Local smart processing | Works | Keep on-device control and stage scheduling in P2 | Models run offline and the APK has no Internet permission. A single indexing job handles jobs with different urgency. |
| Search and Find similar | Half-built | Keep unified search and improve ranking in P2 | Captions, names, OCR, tags, and visual embeddings feed results. Date/place parsing, rank fusion, and evaluated relevance are absent. |
| Photo cleanup | Half-built | Add reviewable bursts, near-duplicates and quality suggestions | Exact hash matching exists. Similar-image search is not safe enough for cleanup. |
| Basic photo editor | Half-built | Replace with non-destructive recipes in P3 | Rotate, square crop, and brightness save only derivative copies. Originals remain intact. |
| Stickers | Half-built | Keep segmentation and finish the workflow in P3 | Three-button navigation save was repaired. The emulator saved a transparent PNG offline. Styles, preview refinement, and packs are missing. |
| Portrait blur and Enhance | Half-built | Keep model paths, evaluate and integrate in P3 | Both graph shapes were exercised on host fixtures. The UI, edge cases, and phone performance remain to be tested. |
| Collage | Works | Keep as an optional creation in For You | Multi-select of two to four photos creates a local collage. |
| Highlights | Half-built | Replace the gallery shortcut with real memory stories in P4 | Favorites and recent photos form a list. Story playback, richer curation, and video export are absent. |
| Home Mimi card | Unneeded | Remove during shell redesign | The nav pet already provides the interaction. Keep illustration for setup and empty states. |
| Floating navigation and Mimi | Half-built | Keep original art and expand in P1/P4 | Four animation sets and selected-tab following work. The new shell and full pet behavior need implementation. |
| Home-screen widgets | Half-built | Replace the two legacy providers with the Glance suite in P4 | Mimi and Favorite Photo register with Android. Actual launcher interactions and generated previews are unverified. |
| Launcher shortcuts | Works | Keep Add, evaluate recent cat shortcuts in P4 | Existing shortcuts cover Add and Favorites. |
| Settings and progress | Half-built | Promote Settings to a screen with grouped controls | Current sheets and counters expose implementation details. Backups must stay easy to find. |
| Theme and accessibility | Half-built | Establish shared tokens and screenshot baselines in P0 | A Compose theme exists. Add consistent Inter typography, scalable layouts, RTL, and high-contrast roles. Verify TalkBack and reduced motion on hardware. |
| APK and CI | Works | Keep ABI splits and extend CI gates | The prior Android workflow passed. Debug upgrades work over USB. Production signing still requires the owner's key. |
