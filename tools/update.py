#!/usr/bin/env python3
"""Move upstream/ to a newer version of The Dark Mod and build it.

Without arguments it takes the newest release branch and asks before moving to
a new release. When something no longer fits, it names the problem and returns
upstream/ to the version that worked.
"""
import argparse, os, re, signal, subprocess, sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build
from convert import ROOT, check_patches

UP = ROOT / "upstream"


def git(*args):
    r = subprocess.run(["git", "-C", str(UP), *args], capture_output=True, text=True)
    if r.returncode:
        sys.exit(f"git {args[0]} failed:\n{r.stderr.strip()}")
    return r.stdout.strip()


def newest_release():
    refs = re.findall(r"refs/heads/(release_?(\d)\.?(\d\d))$", git("ls-remote", "--heads", "origin"), re.M)
    if not refs:
        sys.exit("no release branches found upstream; choose a branch with --ref")
    return max(refs, key=lambda r: int(r[1] + r[2]))[0]


def engine_version():
    text = (UP / "framework/Licensee.h").read_text(encoding="latin-1")
    return re.search(r'ENGINE_VERSION\s+"TDM ([^"/]+)', text)[1]


def confirm(ref, old_version):
    """Release branches appear when beta tests start, weeks before players get the matching game files."""
    new_number, old_number = (int(re.sub(r"\D", "", v)) for v in (ref, old_version))
    if new_number == old_number:
        return
    if new_number < old_number:
        sys.exit(f"upstream/ is at {old_version}, newer than the last release branch {ref}. To go back: python tools/update.py --ref {ref}")
    changed = git("log", "-1", "--format=%cs", "FETCH_HEAD")
    print(f"\n{ref} is a new release branch, last changed on {changed}. It may still be a beta: check on "
          "https://www.thedarkmod.com that this version is out, because the game files must match.")
    if not sys.stdin.isatty():
        sys.exit(f"To build it, run: python tools/update.py --ref {ref}")
    try:
        answer = input("Build it now? [y/N] ")
    except EOFError:        # Windows takes even an empty input for a terminal
        answer = ""
    if answer.strip().lower() not in ("y", "yes", "t", "tak"):
        sys.exit("nothing changed")


def restore(old):
    signal.signal(signal.SIGINT, signal.SIG_IGN)    # an impatient second Ctrl+C must not leave the new version here
    git("checkout", "--force", "--detach", old)     # also undoes a checkout that was interrupted half way
    git("clean", "-fd")
    build.UNFINISHED.unlink(missing_ok=True)
    print(f"\nupstream/ is at {old[:7]} again. To see the new version of a file: git -C upstream show FETCH_HEAD:<file>")
    r = subprocess.run([sys.executable, str(ROOT / "tools/convert.py")], capture_output=True)
    if r.returncode:
        print("port/rules now fit only the new version; repeat the update with the same --ref to build it.")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--ref", help="branch, e.g. trunk (development version) or release214")
    ap.add_argument("--abi", action="append", choices=list(build.build_ffmpeg.ARCH))
    ap.add_argument("--check", action="store_true", help="only check the rules and shaders, build nothing, keep the current version")
    a = ap.parse_args()
    if os.environ.get("TDM_UPSTREAM") or os.environ.get("TDM_BUILD"):
        sys.exit("unset TDM_UPSTREAM and TDM_BUILD first; they redirect the tools to other folders")
    if not (UP / ".git").exists():
        sys.exit("upstream/ is empty; run first: git submodule update --init")
    if build.UNFINISHED.exists():
        versions = build.UNFINISHED.read_text().split()
        if git("rev-parse", "HEAD") in versions:
            print("The previous update was interrupted.")
            restore(versions[0])
        build.UNFINISHED.unlink(missing_ok=True)
    if git("status", "--porcelain"):
        sys.exit("upstream/ has local changes; it must stay untouched, changes belong in port/rules")
    ref, old = a.ref or newest_release(), git("rev-parse", "HEAD")
    shallow = git("rev-parse", "--is-shallow-repository") == "true"
    git("fetch", *(["--depth", "1"] if shallow else []), "origin", ref)
    new = git("rev-parse", "FETCH_HEAD")
    print(f"{ref}: {old[:7]} -> {new[:7]}" + (" (already current)" if old == new else ""), flush=True)
    if not a.ref and not a.check:
        confirm(ref, engine_version())
    keep = old == new
    build.UNFINISHED.parent.mkdir(exist_ok=True)
    if not keep:
        build.UNFINISHED.write_text(f"{old} {new}")
    try:
        git("checkout", "--detach", new)
        build.prepare()
        if a.check:
            print(f"\n{ref} fits: all rules match and all shaders convert.")
        else:
            build.build(a.abi or ["arm64-v8a"])
            keep = True
            build.UNFINISHED.unlink(missing_ok=True)
            print("The game files on the phone must be of the same version as the engine.\n"
                  "To keep this version in the project's history: git add upstream port, then commit.")
        check_patches(UP, ROOT / "port/rules/reviewed_patches.txt")     # said before, but far above by now
    except subprocess.CalledProcessError as e:
        print(f"\n{ref} does not work yet, see the messages above ({' '.join(map(str, e.cmd[:3]))}).", file=sys.stderr)
        sys.exit(1)
    finally:
        if not keep:
            restore(old)
