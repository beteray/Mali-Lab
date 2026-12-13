# SPDX-License-Identifier: GPL-3.0-or-later
"""Build the Android ARM64 kernel with the installed NDK on Windows."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import re
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("ndk", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    source = args.source.resolve()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    compiler = args.ndk.resolve() / "toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe"
    cmake = (source / "CMakeLists.txt").read_text(encoding="utf-8")
    match = re.search(r"add_executable\(ikernel\s+([^)]+)\)", cmake)
    files = match.group(1).split()
    target = "--target=aarch64-linux-android33"
    common = [str(compiler), target, "-O2", "-DNDEBUG"]

    def compile_source(name):
        src = source / name
        obj = output / (src.stem + ".o")
        command = common + ["-I", str(source / "kernel")]
        if src.suffix == ".cpp":
            command += [
                "-std=c++20", "-fno-exceptions", "-fno-rtti",
                "-fno-stack-protector", "-U_FORTIFY_SOURCE", "-D_FORTIFY_SOURCE=0",
            ]
        subprocess.run(command + ["-c", str(src), "-o", str(obj)], check=True)
        return str(obj)

    with ThreadPoolExecutor(max_workers=6) as pool:
        objects = list(pool.map(compile_source, files))
    subprocess.run(common + ["-static", *objects, "-o", str(output / "libikernel.so")], check=True)


if __name__ == "__main__":
    main()

