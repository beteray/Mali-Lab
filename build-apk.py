# SPDX-License-Identifier: GPL-3.0-or-later
"""Repackage the verified official iDroid v0.4 with the Mali Lab code and renderer."""
import argparse
from pathlib import Path
import subprocess
from zipfile import ZipFile, ZIP_DEFLATED


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", required=True, type=Path)
    parser.add_argument("--jdk", required=True, type=Path)
    parser.add_argument("--base", required=True, type=Path)
    parser.add_argument("--rust", required=True, type=Path)
    parser.add_argument("--keystore", required=True, type=Path)
    parser.add_argument("--native-display", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parent
    work = root / "build" / "apk"
    work.mkdir(parents=True, exist_ok=True)
    bt = args.sdk.resolve() / "android-16"
    android = args.sdk.resolve() / "android-36" / "android.jar"
    jdk = args.jdk.resolve() / "bin"
    app = root / "app"
    gen, classes, dex = [work / name for name in ("generated", "classes", "dex")]
    for directory in (gen, classes, dex):
        directory.mkdir(exist_ok=True)
    res, ui, unsigned, aligned = [work / name for name in ("resources.zip", "ui.apk", "unsigned.apk", "aligned.apk")]
    run(bt / "aapt2.exe", "compile", "--dir", app / "res", "-o", res)
    run(bt / "aapt2.exe", "link", "--debug-mode", "-o", ui, "-I", android, "--manifest",
        app / "AndroidManifest.xml", "--java", gen, "--rename-manifest-package", "dev.malilab.panel",
        "--version-code", "6", "--version-name", "0.4-mali-lab.2", res)
    java_files = sorted(app.joinpath("src").rglob("*.java")) + sorted(gen.rglob("*.java"))
    run(jdk / "javac.exe", "--release", "8", "-encoding", "UTF-8", "-Xlint:-options",
        "-cp", android, "-d", classes, *java_files)
    archive = work / "classes.jar"
    run(jdk / "jar.exe", "--create", "--file", archive, "-C", classes, ".")
    run(jdk / "java.exe", "-cp", bt / "lib/d8.jar", "com.android.tools.r8.D8", "--lib", android,
        "--min-api", "26", "--output", dex, archive)

    native = {"libgpuhost.so", "libidroidpanel.so", "libidroidrelay.so"}
    renderer = {"libreims_vgpu.so", "libreims_vgpu_compile.so"}
    with ZipFile(unsigned, "w", ZIP_DEFLATED) as out, ZipFile(ui) as ui_zip, ZipFile(args.base) as base_zip:
        for info in ui_zip.infolist():
            out.writestr(info, ui_zip.read(info))
        for info in base_zip.infolist():
            name = Path(info.filename).name
            if info.filename.startswith("lib/arm64-v8a/") and name in native:
                out.write(args.native_display / name, info.filename)
            elif info.filename.startswith("lib/arm64-v8a/") and name in renderer:
                out.write(args.rust / name, info.filename)
            elif info.filename.startswith(("lib/", "assets/")):
                out.writestr(info, base_zip.read(info))
        out.write(dex / "classes.dex", "classes.dex")
    run(bt / "zipalign.exe", "-P", "16", "-f", "4", unsigned, aligned)
    run(jdk / "java.exe", "-jar", bt / "lib/apksigner.jar", "sign", "--ks", args.keystore,
        "--ks-key-alias", "mali-lab", "--ks-pass", "pass:android", "--key-pass", "pass:android",
        "--v4-signing-enabled", "false", "--out", args.out.resolve(), aligned)


if __name__ == "__main__":
    main()

