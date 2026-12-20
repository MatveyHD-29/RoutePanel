#!/usr/bin/env python3
"""Build a self-contained Windows RoutePanel with an optional first-run state."""

import argparse
import os
from pathlib import Path
import subprocess
import zipfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--arch", choices=("amd64", "arm64"), default="amd64")
    parser.add_argument("--go", default="go")
    parser.add_argument("--core", type=Path, required=True, help="directory with the official Windows sing-box binaries")
    parser.add_argument("--gpl", type=Path, required=True, help="path to the GPLv3 license text")
    parser.add_argument("--state", type=Path, help="private state.json to provision on a fresh install")
    parser.add_argument("--rule-cache", type=Path, help="optional preloaded rule-set cache")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    staging = root / "bundledata"
    staging.mkdir(mode=0o700, exist_ok=True)
    bundle = staging / "runtime.zip"
    descriptor = os.open(bundle, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    try:
        with os.fdopen(descriptor, "wb") as stream, zipfile.ZipFile(
            stream, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6
        ) as package:
            package.write(args.core / "sing-box.exe", "sing-box.exe")
            package.write(args.core / "libcronet.dll", "libcronet.dll")
            wintun = args.core / "wintun.dll"
            if wintun.is_file():
                package.write(wintun, "wintun.dll")
            package.write(args.core / "LICENSE", "sing-box-LICENSE.txt")
            package.write(args.gpl, "GPL-3.0.txt")
            package.writestr(
                "sing-box-SOURCE.txt",
                "sing-box 1.14.8 upstream binaries and corresponding source\n"
                "https://github.com/SagerNet/sing-box/releases/tag/v1.14.8\n"
                "https://github.com/SagerNet/sing-box/tree/v1.14.8\n",
            )
            if args.state:
                package.write(args.state, "state.json")
            if args.rule_cache:
                for entry in sorted(args.rule_cache.iterdir()):
                    if entry.is_file():
                        package.write(entry, "rule-cache/" + entry.name)
        output = args.output.resolve()
        output.parent.mkdir(parents=True, exist_ok=True)
        env = os.environ | {"GOOS": "windows", "GOARCH": args.arch, "CGO_ENABLED": "0"}
        temporary = output.with_name(output.name + ".tmp")
        try:
            subprocess.run(
                [args.go, "build", "-tags=standalone", "-trimpath", "-ldflags=-s -w -H=windowsgui", "-o", str(temporary), "."],
                cwd=root,
                env=env,
                check=True,
            )
            temporary.chmod(0o700)
            temporary.replace(output)
        finally:
            temporary.unlink(missing_ok=True)
    finally:
        bundle.unlink()


if __name__ == "__main__":
    main()
