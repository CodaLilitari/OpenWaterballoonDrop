"""Check the downloadable Android and desktop packages against this checkout."""

import argparse
from io import BytesIO
from pathlib import Path, PurePosixPath
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
NAME = "OpenWaterballoonDrop"
NOTICES = ("LICENSE", "LICENSE-ADDENDUM.md", "NOTICE")
THIRD_PARTY = ROOT / "android/desktop/src/dist/third-party"
EXCLUDED = {".dcr", ".dir", ".dxr", ".cct", ".cst", ".cxt", ".swf", ".jks", ".keystore", ".p12", ".pfx"}


def check_entries(archive, label):
    # Reading every member checks its CRC. Game data must also stay out of nested JARs.
    for item in archive.infolist():
        if item.is_dir():
            continue
        suffix = PurePosixPath(item.filename).suffix.lower()
        if suffix in EXCLUDED:
            raise ValueError(f"Unexpected file in {label}: {item.filename}")
        contents = archive.read(item)
        if suffix == ".jar":
            with ZipFile(BytesIO(contents)) as jar:
                check_entries(jar, item.filename)


def check_package(path):
    android = path.suffix == ".apk"
    windows = path.name == f"{NAME}-Windows.zip"
    with ZipFile(path) as archive:
        check_entries(archive, path.name)

        def compare(member, source):
            shipped, expected = archive.read(member), source.read_bytes()
            if source.suffix != ".png":
                shipped = shipped.replace(b"\r\n", b"\n")
                expected = expected.replace(b"\r\n", b"\n")
            if shipped != expected:
                raise ValueError(f"Stale {member} in {path.name}")

        if android:
            for item in NOTICES:
                compare("assets/legal/" + item, ROOT / item)
            for item in ("JetBrains.txt", "JLayer.txt", "LGPL-2.txt"):
                compare("assets/legal/" + item, THIRD_PARTY / item)
            required = ["AndroidManifest.xml", "classes.dex", "assets/legal/jlayer-1.0.1-sources.jar",
                        "javazoom/jl/decoder/sfd.ser"]
        else:
            prefix = NAME + ("/" if windows else "-desktop/")
            for item in (*NOTICES, "README.md", "CHANGELOG.md", "docs/desktop.png", "docs/android.png",
                         "docs/enhancements.md", "data/known-files.json"):
                compare(prefix + item, ROOT / item)
            compare(prefix + "PLAY.txt", ROOT / "android/desktop/src/dist/PLAY.txt")
            for screenshot in (ROOT / "docs/screenshots").glob("*.png"):
                compare(prefix + screenshot.relative_to(ROOT).as_posix(), screenshot)
            for item in ("JLayer.txt", "LGPL-2.txt", "JetBrains.txt"):
                compare(prefix + "third-party/" + item, THIRD_PARTY / item)
            lib = "app/" if windows else "lib/"
            required = [prefix + lib + jar for jar in ("desktop.jar", "core.jar", "jlayer-1.0.1.jar")]
            required += [prefix + "third-party/jlayer-1.0.1-sources.jar", prefix + "PLAY.txt"]
            if windows:
                required += [prefix + NAME + ".exe", prefix + "runtime/bin/server/jvm.dll",
                             prefix + "runtime/legal/java.base/LICENSE"]
            else:
                required += [prefix + "bin/" + NAME, prefix + "bin/" + NAME + ".bat"]
        for item in required:
            if not archive.getinfo(item).file_size:
                raise ValueError(f"Empty {item} in {path.name}")
    print("Verified", path.name)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    directory = parser.parse_args().directory
    packages = {path.name for path in directory.iterdir() if path.suffix in (".apk", ".zip")}
    expected = {f"{NAME}-{part}" for part in ("debug.apk", "preview.apk", "Windows.zip", "desktop.zip")}
    if packages not in (expected | {f"{NAME}-release.apk"}, expected | {f"{NAME}-release-unsigned.apk"}):
        parser.error(f"Expected two desktop ZIPs and three APKs, found {sorted(packages)}")
    for package in sorted(packages):
        check_package(directory / package)


if __name__ == "__main__":
    main()
