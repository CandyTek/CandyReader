"""Copy one rendered DOM saved by the debug browser into the ignored captures folder."""
import argparse
import re
import subprocess
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("device", help="adb device serial")
    parser.add_argument("capture", help="timestamp.html from the app's files/sniff directory")
    args = parser.parse_args()
    if not re.fullmatch(r"[0-9]+\.html", args.capture):
        parser.error("expected a capture name such as 1234567890123.html")

    command = ["adb", "-s", args.device, "exec-out", "run-as", "com.rc.novelreader",
               "cat", "files/sniff/" + args.capture]
    dump = subprocess.run(command, stdout=subprocess.PIPE, check=True).stdout
    header, _, body = dump.partition(b"\n")
    if not (header.startswith(b"<!--URL:") and header.rstrip().endswith(b"-->") and body.strip()):
        parser.exit(1, "The device did not return a browser DOM capture.\n")

    folder = Path(__file__).resolve().parents[1] / "captures" / "sniff"
    folder.mkdir(parents=True, exist_ok=True)
    target = folder / args.capture
    try:
        with target.open("xb") as output:
            output.write(dump)
    except FileExistsError:
        if target.read_bytes() != dump:
            parser.exit(1, f"A different capture already exists at {target}\n")
    print(target)


if __name__ == "__main__":
    main()
