"""Build the self-contained ZIP that Neu extracts for first installs and updates."""
from datetime import datetime, timezone
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def plan(channel):
    version = ET.parse("pom.xml").findtext("{*}version")
    if not re.fullmatch(r"[1-9][0-9]{0,8}\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})", version or ""):
        sys.exit("Set a numeric MAJOR.MINOR.PATCH version in pom.xml before releasing.")
    build = datetime.now(timezone.utc).strftime("%Y%m%d%H%M%S")
    if channel == "stable":
        tag = f"v{version}"
        tags = subprocess.check_output(["git", "tag", "-l", "v*"], text=True).splitlines()
        for existing in tags:
            if re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", existing):
                if tuple(map(int, existing[1:].split("."))) >= tuple(map(int, version.split("."))):
                    sys.exit(f"Choose a newer version in pom.xml before publishing. Found {existing}.")
    elif channel == "nightly":
        tag = f"nightly-{build}"
    else:
        sys.exit(f"Unknown release channel {channel}")
    for key, value in dict(channel=channel, version=version, build=build, tag=tag).items():
        print(f"{key}={value}")


def mac_icon():
    icons = Path("target/Neu.iconset")
    icons.mkdir()
    for size in (16, 32, 128, 256, 512):
        for scale in (1, 2):
            pixels = str(size * scale)
            name = f"icon_{size}x{size}" + ("@2x" if scale == 2 else "") + ".png"
            subprocess.run(["sips", "-z", pixels, pixels, "res/icon.png", "--out", icons / name],
                           check=True, stdout=subprocess.DEVNULL)
    subprocess.run(["iconutil", "-c", "icns", icons], check=True)
    return "target/Neu.icns"


def package(target):
    host = {"Darwin": "macos", "Windows": "windows", "Linux": "linux"}[platform.system()]
    arch = {"arm64": "arm64", "aarch64": "arm64", "x86_64": "x64", "amd64": "x64"}[platform.machine().lower()]
    if target != f"{host}-{arch}":
        sys.exit(f"Cannot build {target} on {host}-{arch}")
    with ZipFile("target/neu.jar") as jar:
        metadata = dict(line.split("=", 1) for line in jar.read("version.properties").decode().splitlines() if line)
    version, build = metadata["version"], metadata["build"]
    if not re.fullmatch("[0-9]{14}", build) or not metadata["repository"] or metadata["channel"] not in ("stable", "nightly"):
        sys.exit("Expected a release build with GitHub repository, channel and timestamp")
    name = metadata["name"]
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9 _-]*", name):
        sys.exit("Use a portable application name in pom.xml")
    inputs = Path("target/desktop-input")
    inputs.mkdir()
    shutil.copy2("target/neu.jar", inputs)
    shutil.copytree("target/lib", inputs / "lib")
    output = Path("target/image")
    app = output / (name + ".app" if host == "macos" else name)
    args = ["jpackage", "--type", "app-image", "--name", name, "--app-version", version,
            "--main-jar", "neu.jar", "--main-class", "com.neoloom.main.Neu",
            "--input", inputs, "--dest", output]
    if host == "macos":
        args += ["--icon", mac_icon(), "--resource-dir", "res",
                 "--mac-package-identifier", metadata["packagePrefix"],
                 "--java-options", "--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED"]
    else:
        args += ["--icon", "res/icon.ico" if host == "windows" else "res/icon.png"]
    subprocess.run(args, check=True)
    # The updater extracts ordinary files only. Materialize jlink's license
    # symlinks before signing so first installs and updates have identical bytes.
    for path in app.rglob("*"):
        if path.is_symlink():
            source = path.resolve(strict=True)
            if not source.is_relative_to(app.resolve()) or not source.is_file():
                sys.exit(f"Unexpected link in runtime: {path}")
            path.unlink()
            shutil.copy2(source, path)
    if host == "macos":
        subprocess.run(["codesign", "--force", "--deep", "--sign", "-", app], check=True)
        subprocess.run(["codesign", "--verify", "--deep", "--strict", app], check=True)
    archive = Path("target/release") / f"Neu-{version}-{build}-{target}"
    archive.parent.mkdir()
    print(shutil.make_archive(str(archive.resolve()), "zip", output, app.name))


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("plan", "package"):
        sys.exit("Usage: release.py plan stable|nightly  or  release.py package <platform>")
    (plan if sys.argv[1] == "plan" else package)(sys.argv[2])
