#!/usr/bin/env python3
"""Release a new version: raise version.txt, build the APK, put it and its page on greysource.eu/darkmod-android.

Installed apps read version.json there and offer the update in the game's menu. Older files are deleted from the server.
The FTP account is not in this repository: ../sync/ftp_credentials.json, or the file named in DARKMOD_FTP
({"host": ..., "user": ..., "password": ...}).
"""
import argparse, hashlib, json, os, re, shutil, ssl, subprocess, sys, time, urllib.error, urllib.request
from datetime import date
from ftplib import FTP_TLS, error_perm, error_temp
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from convert import ROOT, UPSTREAM

URL = "https://greysource.eu/darkmod-android/"
FTP_DIR = "/greysource.eu/wwwroot/darkmod-android"      # everything in it that is not part of the release gets deleted
FTP_NAME = "webio.pl"       # whose certificate the server shows: the hosting company's, not that of our domain
CREDENTIALS = Path(os.environ.get("DARKMOD_FTP", ROOT.parent / "sync/ftp_credentials.json"))
VERSION, SITE, OUT = ROOT / "version.txt", ROOT / "site", ROOT / "dist/site"
BUILT = ROOT / "app/app/build/outputs/apk/release"
LAST = ("index.html", "version.json")       # uploaded when the files they point to are already there


def release():
    """A new APK in dist/site/, with the note about it for installed apps."""
    old = VERSION.read_text()
    major, minor = map(int, old.split("."))
    version = f"{major}.{minor + 1}"
    there = published()
    if there and tuple(map(int, there["name"].split("."))) >= (major, minor + 1):
        sys.exit(f"version {there['name']} is already on the server, but version.txt here says {old.strip()}; pull the newest sources first")
    VERSION.write_text(version + "\n", newline="\n")
    try:
        subprocess.run([sys.executable, ROOT / "tools/build.py", "--abi", "arm64-v8a", "--abi", "x86_64"], check=True)
    except BaseException:
        VERSION.write_text(old, newline="\n")
        raise
    game = re.search(r'ENGINE_VERSION\s+"([^"]+)"', (UPSTREAM / "framework/Licensee.h").read_text(encoding="latin-1"))[1]
    shutil.rmtree(OUT, ignore_errors=True)
    OUT.mkdir(parents=True)
    apk = OUT / f"tdm-android-{version}.apk"
    shutil.copy2(BUILT / "app-release.apk", apk)
    about = json.loads((BUILT / "output-metadata.json").read_text())["elements"][0]
    note = dict(code=about["versionCode"], name=about["versionName"], engine=game, file=apk.name, size=apk.stat().st_size,
                sha256=hashlib.sha256(apk.read_bytes()).hexdigest(), date=date.today().isoformat())
    (OUT / "version.json").write_text(json.dumps(note, indent=2))


def page():
    note = json.loads((OUT / "version.json").read_text())
    for f in SITE.iterdir():
        shutil.copy2(f, OUT)
    words = dict(version=note["name"], game=note["engine"].replace("TDM", "The Dark Mod"), apk=note["file"], size=round(note["size"] / 1e6), date=note["date"])
    html = (SITE / "index.html").read_text(encoding="utf-8")
    html = re.sub(r"\{\{(\w+)\}\}", lambda m: str(words[m[1]]), html)
    (OUT / "index.html").write_text(html, encoding="utf-8", newline="\n")
    return note


def fetch(name, method="GET"):
    with urllib.request.urlopen(urllib.request.Request(f"{URL}{name}?{time.time()}", method=method), timeout=60) as r:
        return r.read() if method == "GET" else int(r.headers["Content-Length"])


def published():
    """What installed apps read now, None before the first release."""
    try: return json.loads(fetch("version.json"))
    except urllib.error.HTTPError as e:
        if e.code == 404: return None
        raise
    except ValueError: return None      # its upload was cut off


def upload(note):
    there = published()
    if there and there != note and there["code"] >= note["code"]:
        sys.exit(f"the server has another version {there['name']}, and dist/site here is {note['name']}; nothing was changed")
    c = json.loads(CREDENTIALS.read_text(encoding="utf-8"))
    with FTP_TLS(context=ssl.create_default_context(), timeout=300) as ftp:
        ftp.connect(c["host"])
        ftp.host = FTP_NAME         # checked before the password is sent
        ftp.login(c["user"], c["password"])
        ftp.prot_p()
        try: ftp.mkd(FTP_DIR)
        except error_perm: pass         # it is there
        ftp.cwd(FTP_DIR)
        if ftp.pwd().rstrip("/") != FTP_DIR: sys.exit(f"the server opened {ftp.pwd()} instead of {FTP_DIR}; nothing was changed")
        ftp.voidcmd("TYPE I")

        def there(name):
            try: return ftp.size(name)
            except (error_perm, error_temp): return None
        for f in sorted(OUT.iterdir(), key=lambda f: (f.name in LAST, f.name)):
            if f.name == LAST[0] and fetch(note["file"], "HEAD") != note["size"]: sys.exit("the APK on the server is not complete; the page still shows the previous version")
            if f.name == note["file"] and there(f.name) == note["size"]: continue       # only the page is new
            print(f"  -> {f.name} ({f.stat().st_size / 1e6:.2f} MB)", flush=True)
            with f.open("rb") as data: ftp.storbinary(f"STOR {f.name}", data, blocksize=1 << 18)
        if json.loads(fetch("version.json")) != note: sys.exit("version.json on the server is not the new one; old files were left alone")

        ours = {f.name for f in OUT.iterdir()} | {".", ".."}
        for name in ftp.nlst():
            name = name.rsplit("/", 1)[-1]
            if name in ours: continue
            try: ftp.delete(name)
            except error_perm as e: print(f"  could not delete {name}: {e}")
            else: print(f"  x  {name}")


def unpublished():
    """The GPL asks for the sources of what is given away, and the page points to GitHub."""
    git = lambda *a: subprocess.run(["git", "-C", ROOT, *a], capture_output=True, text=True).stdout.strip()
    return git("status", "--porcelain") or git("log", "--oneline", "@{upstream}..HEAD")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--page", action="store_true", help="only the page; the released APK and its version stay")
    a = ap.parse_args()
    if not CREDENTIALS.is_file(): sys.exit(f"no FTP account: {CREDENTIALS} not found")
    if not a.page: release()
    elif not (OUT / "version.json").is_file(): sys.exit("nothing released from this computer yet; run it without --page")
    upload(page())
    print(f"\nreleased: {URL}")
    if unpublished(): print("Now commit and push: the sources on GitHub are not yet those of this release.")
