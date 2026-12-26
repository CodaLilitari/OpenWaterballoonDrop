# Waterballoon Drop 1 · The 3D Joe Game

**Choose Drop 1 and import your copy of `3DJROOF.dcr`.** This 1997 Shockwave game starts on its title screen. Tap Play or press Space to start. Down or S stops horizontal movement. On Android the corresponding button reads **STOP**. Both edges of this roof are safe.

Vespera added support for this Director 5 movie to [v0.3.0](https://github.com/CodaLilitari/OpenWaterballoonDrop3/releases/tag/v0.3.0). The 0.4.0 source brings the same five levels to desktop. The [format notes](formats.md) describe the score, system palette and Macintosh sound effects. [Gameplay notes](mechanics.md) describe the targets and timing.

## Evidence

- A [3D Joe game page preserved on 13 February 1997](https://web.archive.org/web/19970213062139id_/http://www.3djoe.com/3DJGame.html) embeds `3DJROOF.dcr` at 384 × 264. That matches the dimensions of games 2 and 3.
- A [July 1997 description](https://web.archive.org/web/19970702144523id_/http://www.3djoe.com/content/game.html) calls it *The 3D Joe Game*. The [embedded page](https://web.archive.org/web/19970702144608id_/http://www.3djoe.com/content/3djoegame.html) also points to `3DJROOF.dcr`.
- The [Wayback CDX index](https://web.archive.org/cdx/search/cdx?url=www.3djoe.com/3DJROOF.dcr&output=json&fl=timestamp,original,mimetype,statuscode,digest,length) lists successful Director captures on 10 March 1997, 2 July 1997 and 22 April 1998. All three records have the same base32 SHA-1 digest, `LFJEJTNPVLNWTVD7ECOLLEMV5BY5OFMG`. CDX record lengths are not game file sizes.
- A [June 2000 description](https://www.worldvillage.com/water-balloon-drop/) reports four versions on the Water Balloon Drop site. The [Flashpoint title search](https://flashpointarchive.org/search/?query=waterballoon) checked in December 2026 included games 2, 3, 4 and 3D. It did not establish the first game's identity.

## Check your copy

Run `python3 tools/wbd3_dcr.py identify /path/to/3DJROOF.dcr` from the source tree. The [catalog](../data/known-files.json) records **295,977 bytes** and SHA-256 `5bef5b3781b51426643893e855e390bf49fd220a7300b986afa35d8438af2913`. A matching file returns `"verified_game": "wbd1"`. The historical digest is the base32 form of the SHA-1 in [the first game's manifest](https://github.com/CodaLilitari/OpenWaterballoonDrop3/blob/main/.recomp-4.json).

To exercise the original movie in the optional tests, set `WBD1_DCR` to its absolute path. Running without it still exercises generated Director 5 movie data, such as frame changes, PCM conversion and the rooftop controls. Game data stays outside the repository.
