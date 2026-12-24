#!/usr/bin/env python3
"""Convert every upstream shader to GLSL ES on the PC and validate the result.

Run after each upstream update: it finds shader problems in seconds, no phone needed.
"""
import argparse, itertools, os, re, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from convert import BUILD, ROOT, UPSTREAM

TOOL = ROOT / "build/host" / ("shaderconv_tool.exe" if os.name == "nt" else "shaderconv_tool")
STAGES = {".vs": "vert", ".fs": "frag", ".gs": "geom", ".vert.glsl": "vert", ".frag.glsl": "frag",
          ".fs.glsl": "frag", ".vs.glsl": "vert", ".gs.glsl": "geom", ".geom.glsl": "geom"}
MACROS = {"vert": "VERTEX_SHADER", "frag": "FRAGMENT_SHADER", "geom": "GEOMETRY_SHADER"}
# The engine compiles variants of some shaders. Switches not listed here are tried both off and set to 1.
VALUES = {"MIPMAP_MODE": ["0", "1"], "MIPMAP_FIRST": ["0", "1"], "MIPMAP_SKIP": ["0", "1", "2"]}
DEFINE = re.compile(r'^[^\n]*#pragma\s+tdm_define\s+"([^"]+)"[^\n]*', re.M)


def stage_of(name):
    return next((v for k, v in sorted(STAGES.items(), key=lambda kv: -len(kv[0])) if name.endswith(k)), None)


def resolve(glprogs, rel, seen):
    """Same #pragma handling as the engine's GLSLProgram.cpp."""
    text = (glprogs / rel).read_text(encoding="latin-1").replace("\r\n", "\n")

    def include(m):
        if m[1] in seen:
            return "// already included " + m[1]
        seen.append(m[1])
        return resolve(glprogs, m[1], seen)
    return re.sub(r'^[^\n]*#pragma\s+tdm_include\s+"([^"]+)"[^\n]*', include, text, flags=re.M)


def variants(glprogs, rel, stage):
    text = resolve(glprogs, rel, [rel])
    if not re.search(r"\bvoid\s+main\s*\(", text):
        return      # include-only file
    names = sorted(set(DEFINE.findall(text)) - set(MACROS.values()))
    for i, values in enumerate(itertools.product(*(VALUES.get(n, [None, "1"]) for n in names))):
        defs = {n: v for n, v in zip(names, values) if v is not None}
        label = " ".join([rel, *(f"{n}={v}" for n, v in defs.items())])
        defs[MACROS[stage]] = "1"
        yield rel, stage, i, label, DEFINE.sub(lambda m: f"#define {m[1]} {defs[m[1]]}" if m[1] in defs else "", text)


def convert(out, es, rel, stage, number, label, text):
    src = out / f"{rel.replace('/', '_')}.{number}.in"
    src.write_text(text, encoding="latin-1", newline="\n")
    r = subprocess.run([TOOL, stage, str(es), src, src.with_suffix(".es")], capture_output=True, text=True)
    return label, r.returncode, r.stdout.strip() or f"no message, exit code {r.returncode & 0xffffffff:#x} {r.stderr.strip()}"


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--glprogs", type=Path, default=UPSTREAM / "glprogs")
    ap.add_argument("--es", type=int, default=320)
    a = ap.parse_args()
    out = BUILD / "shader_test"
    out.mkdir(parents=True, exist_ok=True)
    jobs = [v for p in sorted(a.glprogs.rglob("*")) if p.is_file() and (s := stage_of(p.name))
            for v in variants(a.glprogs, p.relative_to(a.glprogs).as_posix(), s)]
    unknown = [p for p in a.glprogs.rglob("*") if p.is_file() and not stage_of(p.name) and re.search(r"\bvoid\s+main\s*\(", p.read_text(encoding="latin-1"))]
    if unknown:
        sys.exit("shaders of a kind the port does not know yet: " + ", ".join(p.name for p in unknown))
    with ThreadPoolExecutor(os.cpu_count() // 2 or 1) as ex:
        results = list(ex.map(lambda j: convert(out, a.es, *j), jobs))
    bad = [r for r in results if r[1]]
    if len(bad) > 1 and len(bad) == len(results):
        print("Nothing converts, so the problem is the tool on this PC and not the game's shaders:")
        bad = bad[:1]
    for label, _, log in bad:
        print(f"FAIL {label}\n     " + "\n     ".join(log.splitlines()[:4]))
    print(f"{sum(not r[1] for r in results)}/{len(results)} shaders converted and valid")
    sys.exit(bool(bad) or not results)
