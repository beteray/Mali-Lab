# SPDX-License-Identifier: GPL-3.0-or-later
"""Build the Android ARM64 display bridge and GPU host."""
import argparse
from pathlib import Path
import subprocess
import shutil


def run(*args):
    subprocess.run([str(x) for x in args], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", required=True, type=Path)
    parser.add_argument("--reims", required=True, type=Path)
    parser.add_argument("--renderer", required=True, type=Path)
    options = parser.parse_args()
    root = Path(__file__).resolve().parent
    destination = root / "build" / "native"
    destination.mkdir(parents=True, exist_ok=True)
    compiler = options.ndk.resolve() / "toolchains/llvm/prebuilt/windows-x86_64/bin"
    reims = options.reims.resolve()
    driver = destination / "libreims_vgpu.so"
    shutil.copy2(options.renderer.resolve(), driver)
    run(compiler / "clang.exe", "--target=aarch64-linux-android29", "-O2",
        "-Wall", "-Wextra", "-Werror", "-fPIC", "-shared", "-Wl,--no-undefined",
        root / "app/jni/display.c", "-o", destination / "libidroidpanel.so",
        "-landroid", "-lnativewindow", "-llog", "-ldl")
    run(compiler / "clang++.exe", "--target=aarch64-linux-android33", "-std=c++17",
        "-O2", "-Wall", "-Wextra", "-Werror", "-Wno-unused-parameter",
        "-I", reims / "crates/reims-vgpu-c/include",
        "-I", reims / "crates/reims-vgpu-graphics/include",
        "-I", reims / "guest/kext/src",
        "-I", root / "kernel", root / "gpu/host/gpu-host.cpp", "-L", destination,
        "-lreims_vgpu", "-lmediandk", "-lnativewindow", "-landroid", "-static-libstdc++",
        "-Wl,-rpath,$ORIGIN/../lib:$ORIGIN", "-o", destination / "libgpuhost.so")
    run(compiler / "clang.exe", "--target=aarch64-linux-android29", "-O2", "-Wall", "-Wextra", "-Werror",
        "-fPIE", "-pie", root / "tools/display-relay.c", "-o", destination / "libidroidrelay.so")
    for name in ("libidroidpanel.so", "libgpuhost.so", "libidroidrelay.so"):
        run(compiler / "llvm-strip.exe", "--strip-unneeded", destination / name)


if __name__ == "__main__":
    main()

