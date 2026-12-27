# Changes

## [0.5.0](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/tag/v0.5.0) — 27 December 2026

- [Set up one rooftop at a time](README.md#first-time-setup). Verify an original Director movie, save a private copy and extract its images and sounds on desktop or Android. The four HD packs ship as recipes. The player builds the media locally.
- Choose HD textures, Smooth or Integer picture scaling and 48 kHz audio independently for each verified movie. Choose **Play Classic** to keep the original settings.
- Keep Android movie files and generated packs out of app backup and device transfer. Check packaged players for all four recipes and reject bundled game media before uploading CI builds.
- Soften palette dithering on the awning, building and sky in Drop 1’s HD mode while preserving sprites and the Classic picture.
- Change options without restarting a round. Use **F8** or **HD** on desktop, or **OPTS → HD** on Android.
- Load a [custom ZIP](docs/enhancements.md) for an exact movie edition. Export a complete sound ZIP from desktop, or use the Python catalog and pack commands to assemble your own replacements.

## [0.4.0](https://github.com/CodaLilitari/OpenWaterballoonDrop/releases/tag/v0.4.0) — 26 December 2026

- The project is now **OpenWaterballoonDrop**. Existing app IDs, library locations and high scores are unchanged. Android includes the credits and license text under **OPTS → Credits**.
- Play all four games on Android and desktop. The Windows x64 ZIP includes a private Java runtime. The Java ZIP works with a graphical Java 17+ installation.
- Pick games 1–4 by number or drag a movie onto the desktop player. Use a keyboard and mouse, switch to full screen and resume a paused round from the library.
- See each game's best score and last-played status on the Android and desktop launchers. Use the compact two-column layout on narrow phones.
- Stop instantly in the first game with Down, S or the Android Stop button. Play the original's PCM sound effects through Java Sound and the later games' MP3 effects through JLayer.
- Validate game imports before saving. Android asks before replacing a different copy and uses an atomic file write. The optional Preview APK can coexist with an earlier install.
- Reset the round clock and restore the level's starting score on retry. Stop drag movement at the pointer, show all ten scores and explain the fourth game's bonus threshold.
- Check all four campaigns, Director 5 frame changes, palette and audio, Android imports and desktop controls using synthetic fixtures. Report missing retail checks as skipped and rerun when a configured movie changes.

## 0.3.0 — 26 December 2026 · [Source](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/v0.3.0)

- Vespera added the original [1997 game](docs/first-game.md), a four-game Android library, Director 5 support and a manifest for each classic game.

## 0.2.1 — 24 December 2026 · [Source](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/v0.2.1)

- Android opened the three-game library at launch and added a dedicated **Games** button.

## 0.2.0 — 24 December 2026 · [Source](https://github.com/CodaLilitari/OpenWaterballoonDrop/tree/v0.2.0)

- Drops 2 and 4 joined Drop 3 on Android. Players could switch games, pause a round and adjust haptics.
