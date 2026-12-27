"""Distribution checks with public metadata and deliberately invalid synthetic archives."""

from io import BytesIO
import json
from pathlib import Path
import unittest
from zipfile import ZipFile

from tools.check_release import RECIPES, check_entries, check_recipes


ROOT = Path(__file__).resolve().parents[1]


def zip_bytes(entries):
    stream = BytesIO()
    with ZipFile(stream, "w") as archive:
        for path, content in entries.items():
            archive.writestr(path, content)
    return stream.getvalue()


class RecipeTest(unittest.TestCase):
    def test_recipe_inputs_and_filters_are_data_only(self):
        catalog = json.loads((ROOT / "data/known-files.json").read_text(encoding="utf-8"))
        folder = ROOT / "packs"
        self.assertEqual(RECIPES, {p.relative_to(folder).as_posix() for p in folder.rglob("*") if p.is_file()})
        for movie in catalog["supported_titles"]:
            game = movie["game_id"]
            lines = (folder / "hd" / (game + ".properties")).read_text(encoding="ascii").splitlines()
            fields = dict(line.split("=", 1) for line in lines)
            self.assertEqual(len(lines), len(fields), "Duplicate recipe key")
            for key in ("bitmap", "rte2", "gif", "sound"):
                self.assertRegex(fields.pop("count." + key), r"^[0-9]{1,4}$")
            if game == "wbd1":
                self.assertEqual(fields.pop("bitmap.dedither"), "254,255,256")
            self.assertEqual(fields, {
                "game": game, "version": "1", "movie.bytes": str(movie["size_bytes"]),
                "movie.sha256": movie["sha256"], "bitmap": "edge2x-both-inks", "rte2": "coverage2x",
                "gif": "edge2x", "sound": "sinc64-air-48000-s16",
            })

    def test_packaging_rejects_missing_or_stale_recipes(self):
        valid = {name: (ROOT / "packs" / name).read_bytes() for name in RECIPES}
        with ZipFile(BytesIO(zip_bytes(valid))) as archive:
            check_recipes(archive)
        for bad in ({}, {**valid, "hd/wbd3.properties": b"stale"}):
            with ZipFile(BytesIO(zip_bytes(bad))) as archive, self.assertRaises(ValueError):
                check_recipes(archive)

    def test_players_reject_packaged_media_even_inside_jars(self):
        for name, data in (
            ("game.dcr", b"example"), ("hd.zip", b"example"), ("originals.zip", b"example"),
            ("movie.sha256", b"marker"), ("42-opaque.png", b"example"), ("clip.wav", b"example"),
            ("opaque.dat", b"XFIR1234MDGF"), ("another.bin", b"RIFX0000FGDM"),
        ):
            packaged = zip_bytes({"app/core.jar": zip_bytes({name: data})})
            with self.subTest(name=name), ZipFile(BytesIO(packaged)) as archive, self.assertRaises(ValueError):
                check_entries(archive, "synthetic")
