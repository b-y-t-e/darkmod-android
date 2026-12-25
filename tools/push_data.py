#!/usr/bin/env python3
"""Copy an installed The Dark Mod to a phone over USB (faster than in-app copying).

Needs adb from the Android SDK Platform Tools and USB debugging on the phone.
Run it again after an interruption: it goes on with what is missing.
"""
import argparse, re, subprocess, sys, zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_native import adb_path

PKG = "io.github.tdmandroid"
DEST = f"/sdcard/Android/data/{PKG}/files/darkmod"
SKIP = {".exe", ".log", ".cmd", ".zip", ".cfg"}     # PC settings do not suit a phone

ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
ap.add_argument("game", type=Path, help="folder with tdm_base01.pk4")
ap.add_argument("-s", "--serial", help="device, when several are connected")
a = ap.parse_args()
if not (a.game / "tdm_base01.pk4").exists():
    sys.exit(f"{a.game} has no tdm_base01.pk4")
adb = [adb_path(), *(["-s", a.serial] if a.serial else [])]


def run(*cmd):
    r = subprocess.run([*adb, *cmd], capture_output=True, text=True, errors="replace")
    if r.returncode:
        sys.exit(f"adb {cmd[0]} failed: {(r.stderr or r.stdout).strip()}")
    return r.stdout


def shell(cmd):
    return run("shell", cmd)


def official():
    """Packages of the official installation, from the list its installer leaves; empty if there is none."""
    try:
        with zipfile.ZipFile(a.game / "manifest.iniz") as z:
            return set(re.findall(r"^\[File ([^|\]]+\.pk4)\|\|", z.read("data.ini").decode("utf-8", "replace"), re.M))
    except (OSError, KeyError, zipfile.BadZipFile):
        return set()


def personal(rel):
    """What was played or downloaded on the phone stays, whatever the PC has."""
    return "/savegames/" in rel or rel in ("fms/missions.tdminfo", "currentfm.txt") or bool(packages) and rel.startswith("fms/") and rel not in packages


def push(f):
    rel = f.relative_to(a.game).as_posix()
    st = f.stat()
    size, date = have.get(rel, (None, 0))
    if size is not None and (personal(rel) or (size == st.st_size and abs(date - st.st_mtime) < 3)):
        return 0
    # under another name first, so that a file cut off by an interruption is not taken for the player's own
    run("push", str(f), f"{DEST}/{rel}.part")
    shell(f"mv '{DEST}/{rel}.part' '{DEST}/{rel}'")
    return st.st_size


files = [f for f in a.game.rglob("*") if f.is_file() and f.suffix.lower() not in SKIP]
if "package:" not in shell(f"pm list packages {PKG}"):
    sys.exit("install the APK on the phone first")
# the app creates its own folder, so that Android gives it the right owner
shell(f"am start -n {PKG}/.MainActivity; sleep 2; am force-stop {PKG}")
dirs = sorted({f.parent.relative_to(a.game).as_posix() for f in files})
shell("mkdir -p " + " ".join(f"'{DEST}/{d}'" for d in dirs))
packages = official()
have = {}
for line in shell(f"cd {DEST} && find . \\( -name '*.part' -o -name '__download*' -o -name '__repacked__*' -o -name '__reduced__*' \\) -delete; find . -type f -exec stat -c '%s %Y %n' {{}} +").splitlines():
    size, date, name = line.split(" ", 2)
    have[name[2:]] = int(size), int(date)
top = {f.name for f in files if f.parent == a.game}
stale = [n for n in have if n.startswith("tdm_") and n.endswith(".pk4") and n not in top]
# until .copying is gone the app does not start the game; packages a newer version dropped would override its files
shell(f"cd {DEST} && echo usb > .copying && rm -f engine_version.txt " + " ".join(f"'{n}'" for n in stale))
with ThreadPoolExecutor(3) as ex:
    done = sum(ex.map(push, sorted(files, key=lambda f: -f.stat().st_size)))
shell(f"rm -f {DEST}/.copying")
print(f"{len(files)} files in place, {done >> 20} MB copied to {DEST}")
