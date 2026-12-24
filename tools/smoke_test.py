#!/usr/bin/env python3
"""Start a mission on a connected device or emulator, play a few seconds, fail on crashes and GL errors."""
import argparse, re, subprocess, sys, time
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_native import ROOT, adb_path

PKG = "io.github.tdmandroid"
DATA = f"/sdcard/Android/data/{PKG}/files/darkmod"
ap = argparse.ArgumentParser(description=__doc__)
ap.add_argument("-s", "--serial")
ap.add_argument("--mission", default="training_mission", help="folder in fms/")
ap.add_argument("--map", help="map name, when it differs from the mission name")
ap.add_argument("--set", action="append", default=[], metavar="CVAR=VALUE", help="extra engine setting")
ap.add_argument("--background", action="store_true", help="also send the app to the background and back")
ap.add_argument("--saveload", action="store_true", help="also quick save and quick load")
ap.add_argument("--name", default="smoke", help="prefix for screenshots in build/shots")
a = ap.parse_args()
adb = [adb_path(), *(["-s", a.serial] if a.serial else [])]
shots = ROOT / "build/shots"
shots.mkdir(parents=True, exist_ok=True)


def sh(cmd):
    return subprocess.run([*adb, "shell", cmd], capture_output=True, text=True, errors="replace").stdout


def log():
    return subprocess.run([*adb, "logcat", "-d", "-v", "raw", "-s", "tdm", "tdm-gl", "tdm-window", "AndroidRuntime", "DEBUG"],
                          capture_output=True, text=True, errors="replace").stdout


def pid():
    return sh(f"pidof {PKG}").strip()


def shot(name):
    data = subprocess.run([*adb, "exec-out", "screencap", "-p"], capture_output=True).stdout
    (shots / f"{a.name}_{name}.png").write_bytes(data)


def wait_for(text, seconds, since=0):
    end = time.time() + seconds
    while time.time() < end:
        if text in log()[since:]:
            return True
        if not pid():
            break
        time.sleep(1)
    return False


def finish(problem=None):
    text = log()
    (shots / f"{a.name}.log").write_text(text, encoding="utf-8")
    bad = sorted(set(re.findall(r".*(?:GL_CheckErrors|GL_INVALID|shader conversion failed|Fatal signal|FATAL|ERROR:).*", text)))
    for b in bad[:15]:
        print("  ", b.strip()[:180])
    print("FAIL: " + problem if problem else "FAIL: errors in log" if bad else "OK")
    sys.exit(bool(problem or bad))


w, h = sorted(map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]), reverse=True)
at = lambda x, y: f"{int(x * w)} {int(y * h)}"
# same layout as TouchOverlay.java: dp from the right/bottom edge, negative from the left/top
scale = min(int(re.findall(r"\d+", sh("wm density"))[-1]) / 160, h / 360, w / 640)
button = lambda right, bottom: tap((-right * scale if right < 0 else w - right * scale) / w, (-bottom * scale if bottom < 0 else h - bottom * scale) / h)
tap = lambda x, y: sh(f"input swipe {at(x, y)} {at(x, y)} 200")
sh(f"am force-stop {PKG}")
subprocess.run([*adb, "logcat", "-c"])
sets = " ".join(f"+set {s.replace('=', ' ', 1)}" for s in a.set)
start = time.time()
sh(f"echo '+set r_ignoreGLErrors 0 +set com_showFPS 1 {sets} +set fs_currentfm {a.mission} +map {a.map or a.mission}' > {DATA}/launch_args.txt; am start -n {PKG}/.MainActivity")
time.sleep(3)
if not wait_for("Switching to EFX", 90) and not wait_for("Initial counts", 5):
    finish("mission did not load")
print(f"mission loaded in {time.time() - start:.0f} s")
time.sleep(4)
button(70, 150)                         # ATTACK starts the mission
time.sleep(4)
sh(f"input swipe {at(.2, .75)} {at(.2, .6)} 1500")     # walk
sh(f"input swipe {at(.5, .45)} {at(.62, .47)} 400")    # look
shot("play")
if a.saveload:
    n = len(log())
    button(-110, -25)                   # SAVE
    time.sleep(4)
    button(-160, -25)                   # LOAD
    if not wait_for("Initial counts", 60, n):
        finish("quick load did not finish")
    time.sleep(6)
    shot("loaded")
if a.background:
    sh("input keyevent KEYCODE_HOME")
    time.sleep(3)
    sh(f"am start -n {PKG}/.MainActivity")
    time.sleep(5)
    shot("resumed")
finish(None if pid() else "the game is not running any more")
