"""Build updates.json from the final signed APKs, without publishing anything."""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path


def sdk_tool(name):
    tool = shutil.which(name)
    if tool:
        return tool
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    if not sdk:
        properties = Path(__file__).resolve().parents[1] / "local.properties"
        if properties.is_file():
            for line in properties.read_text(encoding="utf-8").splitlines():
                if line.startswith("sdk.dir="):
                    sdk = line.partition("=")[2].replace("\\:", ":").replace("\\\\", "\\")
    if sdk:
        extension = (".bat" if name == "apksigner" else ".exe") if os.name == "nt" else ""
        tools = sorted((Path(sdk) / "build-tools").glob("*/" + name + extension), reverse=True)
        if tools:
            return str(tools[0])
    raise ValueError(f"Missing Android build tool {name}")


def output(*args):
    return subprocess.check_output(args, encoding="utf-8", errors="replace")


def inspect(apk, version):
    # Only pass generated file names to the SDK tool, which is a batch file on Windows.
    if not re.fullmatch(r"candyreader(?:_[a-z0-9]+)*\.apk", apk.name):
        raise ValueError(f"Unexpected APK name {apk.name}")
    aapt = sdk_tool("aapt")
    info = output(aapt, "dump", "badging", str(apk))
    match = re.search(r"package: name='com\.rc\.novelreader' versionCode='(\d+)' versionName='([^']+)'", info)
    if not match or match[2] != version or "application-debuggable" in info:
        raise ValueError(f"Check package, version and release build of {apk.name}")
    xml = output(aapt, "dump", "xmltree", str(apk), "AndroidManifest.xml")
    meta = dict(re.findall(r'="com\.rc\.updater\.(edition|abi)"[^\n]*\n\s*A: android:value[^=]*="([a-z0-9_]+)"', xml))
    edition, arch = meta.get("edition"), meta.get("abi")
    if not edition or not arch:
        raise ValueError(f"Missing update identity in {apk.name}")
    name = "candyreader" + ("" if edition == "lite" else "_" + edition)
    if arch != "universal":
        name += "_" + arch
        abi = {"arm64": "arm64-v8a", "arm32": "armeabi-v7a", "x86": "x86", "x86_64": "x86_64"}.get(arch)
        if not abi or ("native-code:" in info and f"native-code: '{abi}'" not in info.splitlines()):
            raise ValueError(f"Native libraries do not match {arch} in {apk.name}")
    if name + ".apk" != apk.name:
        raise ValueError(f"Expected {name}.apk, got {apk.name}")
    sig = output(sdk_tool("apksigner"), "verify", "--print-certs", str(apk))
    certs = sorted(re.findall(r"certificate SHA-256 digest: ([a-f0-9]+)", sig))
    if not certs:
        raise ValueError(f"Missing signing certificate in {apk.name}")
    return match[1], certs


def generate(tag, files, notes):
    if not re.fullmatch(r"v?[0-9]{1,9}(?:\.[0-9]{1,9}){1,3}(?:-(alpha|beta|rc)(?:[.-]?[0-9]{1,9})?)?", tag):
        raise ValueError("Expected a version like v1.0.1 or v1.1.0-beta.2")
    if not files or len({file.name for file in files}) != len(files):
        raise ValueError("Supply at least one APK, with distinct file names")
    identity = None
    assets = []
    for file in files:
        checked = inspect(file, tag.lstrip("v"))
        if identity and identity != checked:
            raise ValueError("All editions must share the same versionCode and signing certificate")
        identity = checked
        digest = hashlib.sha256()
        with file.open("rb") as stream:
            for chunk in iter(lambda: stream.read(65536), b""):
                digest.update(chunk)
        url = f"https://github.com/CandyTek/CandyReader/releases/download/{tag}/{file.name}"
        assets.append(dict(name=file.name, browser_download_url=url, size=file.stat().st_size,
                           digest="sha256:" + digest.hexdigest(), state="uploaded"))
    return dict(tag_name=tag, prerelease="-" in tag, body=notes, assets=assets)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("apks", type=Path, nargs="+")
    parser.add_argument("--notes", type=Path, help="UTF-8 release notes")
    parser.add_argument("--output", type=Path, default=Path("updates.json"))
    args = parser.parse_args()
    try:
        notes = args.notes.read_text(encoding="utf-8") if args.notes else ""
        index = generate(args.tag, args.apks, notes)
        if args.output.suffix != ".json":
            raise ValueError("Output must be a JSON file")
        args.output.write_text(json.dumps(index, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"Validated {len(index['assets'])} APK(s) and wrote {args.output}")
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
