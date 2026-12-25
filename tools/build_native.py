#!/usr/bin/env python3
"""Convert upstream and compile the engine for the given Android ABIs."""
import argparse, os, re, shutil, subprocess, sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from convert import BUILD, ROOT, TRIAL, UPSTREAM
MIN_API = 26


def sdk_dirs():
    all_ = (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
            Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk", Path.home() / "Android/Sdk", Path.home() / "Library/Android/sdk")
    return [Path(c) for c in all_ if c]


def ndks(sdk):
    """Complete NDKs, oldest first; an interrupted installation leaves an empty folder."""
    key = lambda p: [int(x) for x in re.findall(r"\d+", p.parents[2].name)]
    return [p.parents[2] for p in sorted((sdk / "ndk").glob("*/build/cmake/android.toolchain.cmake"), key=key)]


def sdk_dir():
    for c in sdk_dirs():
        if ndks(c):
            return c
    sys.exit("Android SDK with an NDK not found; set ANDROID_HOME")


def adb_path():
    found = shutil.which("adb") or next((str(p) for d in sdk_dirs() for p in (d / "platform-tools").glob("adb*") if p.stem == "adb"), None)
    return found or sys.exit("adb not found: get the SDK Platform Tools from "
                             "https://developer.android.com/tools/releases/platform-tools and add their folder to PATH")


def ndk_dir():
    return ndks(sdk_dir())[-1]


def run(*cmd, **kw):
    print("+", *cmd, flush=True)
    subprocess.run([str(c) for c in cmd], check=True, **kw)


def configure(out, deps, wanted, *args, **kw):
    """Run CMake, from scratch when what it remembers is for another compiler, library versions or place."""
    stamp, wanted = out / "configured_for.txt", f"{out}\n{wanted}"
    fresh = ["--fresh"] if not stamp.exists() or stamp.read_text(encoding="utf-8") != wanted else []
    stamp.unlink(missing_ok=True)       # stays away if configuring fails
    for sub in deps.glob("*-subbuild"):     # --fresh does not reach these
        cache = sub / "CMakeCache.txt"
        if cache.exists() and f"={sub.as_posix()}\n" not in cache.read_text(encoding="utf-8", errors="replace"):
            shutil.rmtree(sub)
    run("cmake", *fresh, "-B", out, "-G", "Ninja", "-Wno-dev", *args, **kw)
    stamp.write_text(wanted, encoding="utf-8")


def build(abi, build_type, target=None, keep_going=False, jobs=None):
    ndk, out = ndk_dir(), BUILD / abi
    port = ROOT / "port"
    fwd = lambda p: Path(p).as_posix()
    configure(out, BUILD / "deps" / abi, f"{ndk}\n{(BUILD / 'tdm_versions.cmake').read_text()}", "-S", BUILD / "src",
        f"-DCMAKE_TOOLCHAIN_FILE={fwd(ndk / 'build/cmake/android.toolchain.cmake')}",
        f"-DANDROID_ABI={abi}", f"-DANDROID_PLATFORM=android-{MIN_API}", "-DANDROID_STL=c++_static",
        f"-DCMAKE_BUILD_TYPE={build_type}",
        f"-DCMAKE_PROJECT_TheDarkMod_INCLUDE={fwd(port / 'cmake/inject.cmake')}",
        f"-DTDM_VERSIONS_FILE={fwd(BUILD / 'tdm_versions.cmake')}",
        f"-DTDM_FFMPEG_DIR={fwd(BUILD / 'ffmpeg' / abi)}",
        f"-DFETCHCONTENT_BASE_DIR={fwd(BUILD / 'deps' / abi)}",
        "-DTDM_THIRDPARTY_ARTEFACTS=OFF", "-DCOPY_EXE=OFF", "-DENABLE_TRACY=OFF")
    run("cmake", "--build", out, "--target", *([target] if target else ["TheDarkMod", "gamefiles"]), *(["-j", jobs] if jobs else []), *(["--", "-k", "0"] if keep_going else []))
    if target or TRIAL:
        return
    strip = next((ndk / "toolchains/llvm/prebuilt").glob("*/bin/llvm-strip*"))
    dst = ROOT / "app/app/src/main/jniLibs" / abi
    dst.mkdir(parents=True, exist_ok=True)
    for lib in ("libthedarkmod.so", "libgamefiles.so"):
        run(strip, "--strip-unneeded", "-o", dst / lib, out / lib)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--abi", action="append", choices=["arm64-v8a", "x86_64"])
    ap.add_argument("--debug", action="store_true")
    ap.add_argument("--target")
    ap.add_argument("-j", "--jobs", type=int)
    ap.add_argument("-k", "--keep-going", action="store_true")
    ap.add_argument("--no-convert", action="store_true")
    a = ap.parse_args()
    if not a.no_convert:
        run(sys.executable, ROOT / "tools/convert.py")
    for abi in a.abi or ["arm64-v8a"]:
        build(abi, "Debug" if a.debug else "Release", a.target, a.keep_going, a.jobs)
