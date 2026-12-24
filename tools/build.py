#!/usr/bin/env python3
"""Build the APK from the current upstream/ sources: convert, test shaders, compile, package into dist/."""
import argparse, os, re, shutil, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_ffmpeg, build_native
from build_native import configure, run, sdk_dir
from convert import ROOT, TRIAL, UPSTREAM


UNFINISHED = ROOT / "build/update_from.txt"     # made by update.py while upstream/ is at a version not known to work yet


def jdk():
    """Gradle 8.14 runs on Java 17 to 24; the java in PATH may be another version."""
    homes = [os.environ.get("JAVA_HOME")]
    for base in ("Android/openjdk", "Java", "Eclipse Adoptium", "Microsoft"):
        homes += sorted((Path(os.environ.get("ProgramFiles", "/usr/lib")) / base).glob("jdk*"), reverse=True)
    homes += [Path(os.environ.get("ProgramFiles", "/opt")) / "Android/Android Studio/jbr", *Path("/usr/lib/jvm").glob("*")]
    for h in homes:
        rel = Path(h or "-", "release")
        found = rel.is_file() and re.search(r'JAVA_VERSION="(\d+)', rel.read_text())
        if found and 17 <= int(found[1]) <= 24 and any(Path(h, "bin").glob("javac*")):
            return str(h)
    sys.exit("JDK 17-24 not found; set JAVA_HOME")


def host_tool():
    out = ROOT / "build/host"
    cxx = os.environ.get("CXX") or shutil.which("g++") or shutil.which("clang++") or sys.exit("no C++ compiler for this PC: install g++ or clang++")
    configure(out, out / "_deps", cxx, "-S", ROOT / "port/shaderconv", f"-DCMAKE_CXX_COMPILER={Path(cxx).as_posix()}",
              "-DCMAKE_BUILD_TYPE=Release", stdout=subprocess.DEVNULL)
    run("cmake", "--build", out)


def prepare():
    """The quick part, enough to tell whether a new upstream version still fits."""
    # stop now rather than after the long compile
    if os.name == "nt" and not str(ROOT).isascii():
        sys.exit(f"{ROOT}: compilers on Windows fail when the path has letters like ą or ł; move the project, for example to C:\\darkmod")
    for t in ("git", "cmake", "ninja"):
        shutil.which(t) or sys.exit(f"{t} not found in PATH")
    jdk(), build_native.ndk_dir(), build_ffmpeg.bash()
    run(sys.executable, ROOT / "tools/convert.py")
    host_tool()
    for es in (320, 310):       # newest phones and the oldest supported level
        run(sys.executable, ROOT / "tools/test_shaders.py", "--es", es)


def package(abis):
    libs = ROOT / "app/app/src/main/jniLibs"
    for d in libs.iterdir():    # generated folder: leave no engine from an earlier build
        if d.name not in abis:
            shutil.rmtree(d)
    env = os.environ | {"JAVA_HOME": jdk(), "ANDROID_HOME": str(sdk_dir())}
    gradlew = [ROOT / "app/gradlew.bat"] if os.name == "nt" else ["sh", ROOT / "app/gradlew"]
    run(*gradlew, "-q", "-p", ROOT / "app", "assembleRelease", env=env)
    version = re.search(r'ENGINE_VERSION\s+"TDM ([^"/]+)', (UPSTREAM / "framework/Licensee.h").read_text(encoding="latin-1"))[1]
    apk = ROOT / "dist" / f"tdm-android-{version}.apk"
    apk.parent.mkdir(exist_ok=True)
    shutil.copy2(ROOT / "app/app/build/outputs/apk/release/app-release.apk", apk)
    print(f"\nready: {apk}")


def build(abis):
    build_ffmpeg.download()
    with ThreadPoolExecutor() as ex:        # its configure script is slow and single-threaded
        list(ex.map(build_ffmpeg.build, abis))
    for abi in abis:
        build_native.build(abi, "Release")
    if not TRIAL:
        package(abis)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--abi", action="append", choices=list(build_ffmpeg.ARCH), help="default: arm64-v8a (phones); x86_64 is for emulators")
    a = ap.parse_args()
    if UNFINISHED.exists():
        sys.exit("The last update was interrupted. Run python tools/update.py --check first; it returns upstream/ to the version that worked.")
    try:
        prepare()
        build(a.abi or ["arm64-v8a"])
    except subprocess.CalledProcessError as e:
        sys.exit(f"\nbuild stopped at: {Path(str(e.cmd[0])).name} {' '.join(map(str, e.cmd[1:3]))}")
