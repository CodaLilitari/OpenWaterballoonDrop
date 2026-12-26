# Looking for the first Waterballoon Drop

**Status — candidate identified, title unconfirmed.** The launcher supports games 2, 3 and 4. It does not advertise a playable game 1.

## Evidence

- A [3D Joe game page preserved on 13 February 1997](https://web.archive.org/web/19970213062139id_/http://www.3djoe.com/3DJGame.html) embeds `3DJROOF.dcr` at 384 × 264. That matches the dimensions of games 2 and 3.
- A [July 1997 description](https://web.archive.org/web/19970702144523id_/http://www.3djoe.com/content/game.html) calls it *The 3D Joe Game*. The [embedded page](https://web.archive.org/web/19970702144608id_/http://www.3djoe.com/content/3djoegame.html) also points to `3DJROOF.dcr`.
- The [Wayback CDX index](https://web.archive.org/cdx/search/cdx?url=www.3djoe.com/3DJROOF.dcr&output=json&fl=timestamp,original,mimetype,statuscode,digest,length) lists successful Director captures on 10 March 1997, 2 July 1997 and 22 April 1998. All three records have the same base32 SHA-1 digest, `LFJEJTNPVLNWTVD7ECOLLEMV5BY5OFMG`. CDX record lengths are not game file sizes.
- A [June 2000 description](https://www.worldvillage.com/water-balloon-drop/) reports four versions on the Water Balloon Drop site. The [Flashpoint title search](https://flashpointarchive.org/search/?query=waterballoon) checked in December 2026 included games 2, 3, 4 and 3D. It did not establish the first game's identity.

## Local identification

`python3 tools/wbd3_dcr.py identify /path/to/movie.dcr` compares a local file with the [catalog](../data/known-files.json) without starting the game. A historical index match appears under `research_candidate`. The verified field is reserved for supported editions.

The date, rooftop filename and embed size make this a lead. They do not prove the formal title, Director version, cast format, activity database, or controls. Confirmation needs evidence tying this exact movie to the first game. A playable port also needs the original file available for compatibility and input testing. No game bytes are included here.
