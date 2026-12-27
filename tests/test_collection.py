"""Keep the tracker entries, game catalog, screenshots and downloads in sync."""

import base64
import json
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]
PROJECT = "OpenWaterballoonDrop"
URL = f"https://github.com/CodaLilitari/{PROJECT}"


class CollectionTest(unittest.TestCase):
    def test_manifest_identities_match_the_catalog(self):
        catalog = json.loads((ROOT / "data/known-files.json").read_text(encoding="utf-8"))
        games = {entry["game_id"]: entry for entry in catalog["supported_titles"]}
        # Drop 3 was listed first. Keep the original slots stable across releases.
        slots = {".recomp.json": 3, ".recomp-2.json": 2, ".recomp-3.json": 4, ".recomp-4.json": 1}
        self.assertEqual(set(slots), {p.name for p in ROOT.glob(".recomp*.json")})
        for filename, number in slots.items():
            with self.subTest(filename=filename):
                game = games[f"wbd{number}"]
                row = json.loads((ROOT / filename).read_text(encoding="utf-8"))
                self.assertEqual(row["game"], game["title"])
                self.assertEqual(row["project"], PROJECT)
                self.assertEqual(row["type"], "port")
                self.assertEqual(row["system"], "Macromedia Shockwave")
                self.assertEqual(set(row["targets"]), {"Android", "Windows", "Linux", "macOS"})
                self.assertEqual(row["original"]["sha1"], base64.b32decode(game["sha1_base32_wayback"]).hex())
                self.assertIn(game["filename"], row["notes"])
                for link in row["links"]:
                    self.assertTrue(link["url"].startswith(URL + "/"))

    def test_readme_gallery_matches_the_shipped_screenshots(self):
        text = (ROOT / "README.md").read_text(encoding="utf-8")
        images = re.findall(r"!\[([^\]]*)\]\((docs/screenshots/[^)]+)\)", text)
        self.assertTrue(images, "README screenshot gallery is missing")
        files = (ROOT / "docs/screenshots").glob("*.png")
        self.assertEqual({path for _, path in images}, {p.relative_to(ROOT).as_posix() for p in files})
        for alt, path in images:
            with self.subTest(image=path):
                self.assertTrue(alt.strip(), "Describe the screen for readers using assistive technology")
                self.assertTrue((ROOT / path).read_bytes().startswith(b"\x89PNG\r\n\x1a\n"))

    def test_player_downloads_match_android_version_and_release_notes(self):
        build = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
        version = re.search(r'versionName = "([^"]+)"', build).group(1)
        notes = ROOT / ".github/releases" / f"v{version}.md"
        for path in (ROOT / "README.md", notes):
            with self.subTest(path=path.name):
                text = path.read_text(encoding="utf-8")
                base = f"{URL}/releases/download/v{version}/"
                for suffix in ("Windows.zip", "desktop.zip", "debug.apk", "preview.apk"):
                    self.assertIn(f"({base}{PROJECT}-{suffix})", text)
                self.assertIn(f"({base}SHA256SUMS.txt)", text)
                for shot in ("desktop", "android"):
                    self.assertIn(f"docs/{shot}.png", text)
                    self.assertTrue((ROOT / f"docs/{shot}.png").is_file())

    def test_packaging_and_all_four_tracker_rows_follow_the_release(self):
        build = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
        version = re.search(r'versionName = "([^"]+)"', build).group(1)
        windows = (ROOT / "tools/package-windows.ps1").read_text(encoding="utf-8")
        self.assertIn(f"'--app-version', '{version}'", windows)
        tag = f"v{version}"
        changelog = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
        self.assertIn(f"## [{version}]({URL}/releases/tag/{tag})", changelog)
        for path in ROOT.glob(".recomp*.json"):
            with self.subTest(manifest=path.name):
                row = json.loads(path.read_text(encoding="utf-8"))
                self.assertEqual(row["status"], "released")
                links = {link["url"] for link in row["links"]}
                self.assertIn(f"{URL}/releases/tag/{tag}", links)
                self.assertIn(f"{URL}/blob/{tag}/docs/enhancements.md", links)
                self.assertNotIn("version", row)  # The board reads the release tag itself.
                self.assertLessEqual(len(row["notes"]), 600)
