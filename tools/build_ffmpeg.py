#!/usr/bin/env python3
"""Build the small ffmpeg subset upstream uses (briefing videos) for Android."""
import argparse, os, re, shutil, subprocess, sys, tarfile, urllib.request
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_native import BUILD, MIN_API, UPSTREAM, ndk_dir

ARCH = {"arm64-v8a": ("aarch64", "aarch64-linux-android"), "x86_64": ("x86_64", "x86_64-linux-android")}


def components():
    """Take the codec list straight from upstream's own recipe."""
    text = (UPSTREAM / "ThirdParty/custom/ffmpeg/conanfile.py").read_text(encoding="utf-8")
    found = re.findall(r"--enable-(?:decoder|demuxer|parser|protocol|bsf|muxer|encoder|filter)=[\w,]+", text)
    if not any("decoder" in f for f in found):
        sys.exit("build_ffmpeg: codec list not found in upstream's ffmpeg recipe")
    return sorted(set(found))


def download():
    ver = re.search(r'TDM_FFMPEG_VERSION "([^"]+)"', (BUILD / "tdm_versions.cmake").read_text())[1]
    tgz = BUILD / "ffmpeg" / f"ffmpeg-{ver}.tar.gz"
    if not tgz.exists():
        tgz.parent.mkdir(parents=True, exist_ok=True)
        part = tgz.with_suffix(".part")     # an interrupted download must not look like a complete one
        url = f"https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n{ver}.tar.gz"
        try:
            urllib.request.urlretrieve(url, part)
        except OSError as e:
            sys.exit(f"build_ffmpeg: cannot download {url}: {e}")
        part.replace(tgz)
    return tgz


def unpack(tgz, dest):
    tmp = dest / "tmp"
    with tarfile.open(tgz) as t:
        t.extractall(tmp, filter="data")
    next(tmp.iterdir()).rename(dest / "src")
    tmp.rmdir()


def tool(*names):
    for n in names:
        if p := shutil.which(n):
            return Path(p).as_posix()
    sys.exit(f"build_ffmpeg: none of {names} found in PATH")


def bash():
    if os.name != "nt":
        return tool("bash")
    for p in Path(shutil.which("git")).resolve().parents:     # the one of Git for Windows, never WSL's
        if (p / "bin/bash.exe").exists():
            return str(p / "bin/bash.exe")
    sys.exit("bash.exe not found next to git; install Git for Windows")


def build(abi):
    tgz, (arch, triple) = download(), ARCH[abi]
    out = BUILD / "ffmpeg" / abi
    stamp, wanted = out / "built.txt", "\n".join([tgz.name, str(MIN_API), ndk_dir().name, *components()])
    if stamp.exists() and stamp.read_text() == wanted:
        return
    stamp.unlink(missing_ok=True)       # an interruption must not leave a mix of two versions that looks complete
    obj = BUILD / "ffmpeg" / f"obj-{abi}"
    if obj.exists():        # left by an interrupted build or another version
        shutil.rmtree(obj)
    obj.mkdir(parents=True)
    unpack(tgz, obj)
    src = obj / "src"       # the one place configure accepts when the path to the project has a space
    llvm = next((ndk_dir() / "toolchains/llvm/prebuilt").iterdir()) / "bin"
    # through PATH, because configure cannot handle spaces in the names of the tools
    env = os.environ | {"PATH": str(llvm) + os.pathsep + os.environ["PATH"]}
    # the NDK's own make: other Windows builds confuse .S with .s
    make = next((ndk_dir() / "prebuilt").glob("*/bin/make*")).as_posix()
    args = ["src/configure", "--enable-cross-compile", "--target-os=android",
            f"--arch={arch}", f"--cc=clang --target={triple}{MIN_API}",
            "--ar=llvm-ar", "--nm=llvm-nm", "--ranlib=llvm-ranlib", "--strip=llvm-strip",
            "--host-cc=" + tool("gcc", "clang", "cc"), "--enable-static", "--disable-shared", "--enable-pic",
            "--disable-programs", "--disable-doc", "--disable-debug", "--disable-autodetect", "--disable-everything",
            "--disable-avdevice", "--disable-avfilter", "--disable-postproc", "--disable-network",
            "--enable-avcodec", "--enable-avformat", "--enable-swresample", "--enable-swscale", *components()]
    if arch == "x86_64":
        args.append("--disable-x86asm")     # emulator builds only
    quoted = " ".join("'" + a + "'" for a in args)
    subprocess.run([bash(), "-c", quoted], cwd=obj, env=env, check=True)
    if os.name == "nt":     # configure writes /d/dir paths, a native make needs D:/dir
        for f in (obj / "Makefile", obj / "ffbuild/config.mak"):
            f.write_text(re.sub(r"(?<![\w:/])/([a-zA-Z])/", lambda m: m[1].upper() + ":/", f.read_text(encoding="latin-1")), encoding="latin-1", newline="\n")
    subprocess.run([bash(), "-c", f"'{make}' -j{os.cpu_count() // 2 or 1}"], cwd=obj, env=env, check=True)
    # "make install" exceeds the Windows command line limit, so copy the results here
    for lib in ("libavutil", "libavcodec", "libavformat", "libswscale", "libswresample"):
        inc = out / "include" / lib
        inc.mkdir(parents=True, exist_ok=True)
        for h in [*(src / lib).glob("*.h"), *(obj / lib).glob("*.h")]:
            shutil.copyfile(h, inc / h.name)     # with a new date, so that code using it is recompiled
        (out / "lib").mkdir(exist_ok=True)
        shutil.copy2(obj / lib / f"{lib}.a", out / "lib" / f"{lib}.a")
    stamp.write_text(wanted)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--abi", choices=list(ARCH), default="arm64-v8a")
    a = ap.parse_args()
    build(a.abi)
