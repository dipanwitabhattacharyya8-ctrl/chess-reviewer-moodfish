#!/usr/bin/env python3
"""Replay check: is the app still playing exactly like 1.3.0?

Compiles 1.3.0's code (from git) and the code in this folder's repo, runs both through the same games on a stand-in
phone with a virtual clock, and compares position, clocks, engine commands, overlay and game results tick by tick.
Needs no phone and downloads nothing: Python 3, a JDK 17+, git, and a Gradle 8.x folder with Kotlin 2 (its lib/ holds
the Kotlin compiler).

  python3 verification/replay/run_replay.py                    every drawn game, every switch
  python3 verification/replay/run_replay.py --what quick       about a minute
  python3 verification/replay/run_replay.py --recording DIR    a folder recorded on a phone (see README.md)
"""
import argparse, glob, os, re, shutil, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
APP = REPO / "overlay-reviewer/app/src"
PKG = "main/java/com/chess/overlay"
BASE_COMMIT = "722d203"  # 1.3.0
SKIP = {"MainActivity.kt", "NoticesActivity.kt", "OverlayTileService.kt", "AppExits.kt"}  # screens, and Android's word on how the app ended; standins/app has empty ones


def gradle_lib():
    pats = [os.environ.get("GRADLE_HOME", "") + "/lib", "/opt/gradle*/lib", "~/.gradle/wrapper/dists/gradle-8*/*/gradle-8*/lib",
            "/usr/share/gradle*/lib", str(REPO.parent) + "/.build-tools/gradle*/lib"]
    for p in pats:
        for d in sorted(glob.glob(os.path.expanduser(p)), reverse=True):
            if glob.glob(d + "/kotlin-compiler-embeddable-2*.jar"):
                return Path(d)
    sys.exit("No Gradle 8.x folder with a Kotlin 2 compiler found. Set GRADLE_HOME.")


def jars(lib, *names):
    out = []
    for n in names:
        hit = sorted(glob.glob(str(lib / (n + "-[0-9]*.jar"))))
        if not hit:
            sys.exit(f"{n} is missing in {lib}")
        out.append(hit[-1])
    return out


def run(cmd, what):
    r = subprocess.run([str(c) for c in cmd], capture_output=True, text=True)
    text = "\n".join(l for l in (r.stdout + r.stderr).splitlines() if not l.startswith("Picked up") and "warning:" not in l)
    if r.returncode:
        sys.exit(f"{what} failed:\n{text[-6000:]}")


def newest(paths):
    return max((p.stat().st_mtime for p in paths), default=0)


def compile_all(build, lib, base_ref=BASE_COMMIT):
    compiler = jars(lib, "kotlin-compiler-embeddable", "kotlin-stdlib", "kotlin-script-runtime", "kotlin-reflect",
                    "kotlinx-coroutines-core-jvm", "trove4j", "annotations", "kotlin-daemon-embeddable")
    libs = jars(lib, "kotlin-stdlib", "kotlinx-coroutines-core-jvm", "annotations")
    java_in = [p for d in (APP / "test/java/android", HERE / "standins") for p in d.rglob("*.java")]
    shell = HERE / "standins/app/com/chess/overlay/AppShell.kt"

    def fresh(out, sources):
        mark = out / ".done"
        return mark.exists() and mark.stat().st_mtime > newest(sources)

    def kotlin(out, sources, extra, roots):
        if fresh(out, sources):
            return
        shutil.rmtree(out, ignore_errors=True)
        out.mkdir(parents=True)
        run(["java", "-Xmx1500m", "-cp", os.pathsep.join(compiler), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect",
             "-nowarn", "-jvm-target", "17", "-cp", os.pathsep.join(map(str, libs + extra)), "-d", out, *sources], f"Compiling {out.name}")
        js = [p for p in roots if p.suffix == ".java"]
        if js:
            run(["javac", "-nowarn", "-d", out, "-cp", os.pathsep.join(map(str, libs + extra + [out])), *js], f"javac {out.name}")
        (out / ".done").write_text("")

    stand = build / "standins"
    if not fresh(stand, java_in):
        shutil.rmtree(stand, ignore_errors=True)
        stand.mkdir(parents=True)
        run(["javac", "-nowarn", "-Xlint:none", "-d", stand, *java_in], "Compiling the stand-in phone")
        (stand / ".done").write_text("")

    commit = subprocess.check_output(["git", "-C", str(REPO), "rev-parse", "--short", base_ref + "^{commit}"], text=True).strip()
    tag = "1.3.0" if base_ref == BASE_COMMIT else commit
    base_src = build / f"src-{tag}"
    if not base_src.exists():
        base_src.mkdir(parents=True)
        names = subprocess.check_output(["git", "-C", str(REPO), "ls-tree", "--name-only", f"{commit}:overlay-reviewer/app/src/{PKG}"], text=True).split()
        for n in names:
            (base_src / n).write_bytes(subprocess.check_output(["git", "-C", str(REPO), "show", f"{commit}:overlay-reviewer/app/src/{PKG}/{n}"]))
    pick = lambda d: [p for p in sorted(d.glob("*.kt")) if p.name not in SKIP] + [shell]
    harness = sorted((HERE / "src").glob("*"))
    with ThreadPoolExecutor(3) as ex:
        jobs = [ex.submit(kotlin, build / f"app-{tag}", pick(base_src), [stand], []),
                ex.submit(kotlin, build / "app-new", pick(APP / PKG), [stand], []),
                ex.submit(kotlin, build / "harness", harness, [stand], harness)]
        for j in jobs:
            j.result()
    return [build / "harness", stand] + libs, build / f"app-{tag}"


def maia_stub(build):
    """The stand-in AI chip library for the fix tests. Needs a C compiler and the JDK's JNI headers; without them those tests say so."""
    src = HERE / "native/maia_stub.c"
    out = build / "libmaia_stub.so"
    if out.exists() and out.stat().st_mtime > src.stat().st_mtime:
        return out
    java_home = Path(os.path.realpath(shutil.which("javac") or "")).parent.parent
    cc = shutil.which("gcc") or shutil.which("cc") or shutil.which("clang")
    if not cc or not (java_home / "include/jni.h").exists():
        print("No C compiler or JNI headers: the AI chip fix tests will not run.")
        return None
    run([cc, "-shared", "-fPIC", "-O1", "-o", out, f"-I{java_home}/include", f"-I{java_home}/include/linux", src], "Building the stand-in AI chip library")
    return out


def unit(build, lib, cp):
    out = build / "unit"
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    junit = jars(lib, "junit", "hamcrest-core")
    src = sorted((APP / "test/java/com").rglob("*.kt"))
    path = os.pathsep.join(map(str, [build / "app-new", *cp, *junit]))
    run(["java", "-cp", str(lib / "*"), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-nowarn", "-jvm-target", "17",
         "-cp", path, "-d", out, *src], "Compiling the unit tests")
    names = [str(p.relative_to(out))[:-6].replace("/", ".") for p in sorted(out.rglob("*Test.class"))]
    sys.exit(subprocess.run(["java", "-Xmx2g", "-Djava.awt.headless=true", "-cp", f"{out}{os.pathsep}{path}", "org.junit.runner.JUnitCore", *names]).returncode)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--what", default="all", choices=["all", "quick", "named", "phones", "random", "fixes"])
    ap.add_argument("--base", default=BASE_COMMIT, help="git commit to compare with (default: 1.3.0); for one fix, the commit before it")
    ap.add_argument("--show-fixed", action="store_true", help="also print the differences a fix makes on purpose")
    ap.add_argument("--sets", help="comma list of switch sets, e.g. off,all (default: every set)")
    ap.add_argument("--only", help="run only games whose name contains this")
    ap.add_argument("--recording", help="a folder recorded on a phone")
    ap.add_argument("--self-test", action="store_true", help="record a drawn game with the app's recorder, then play the recording back")
    ap.add_argument("--unit", action="store_true", help="run the app's unit tests without Gradle")
    ap.add_argument("--jobs", type=int, default=max(1, min(4, (os.cpu_count() or 2) - 1)))
    a = ap.parse_args()
    build = HERE / "build"
    lib = gradle_lib()
    cp, base_classes = compile_all(build, lib, a.base)
    if a.unit:
        unit(build, lib, cp)
    base = ["java", "-Xmx2500m", "-Djava.awt.headless=true", "-cp", os.pathsep.join(map(str, cp)), "replay.Main", "--base", base_classes,
            "--new", build / "app-new", "--work", build / "work", "--assets", APP / "main/assets"]
    for k in ("sets", "only", "recording"):
        if getattr(a, k):
            base += [f"--{k}", str(Path(a.recording).resolve()) if k == "recording" else getattr(a, k)]
    if a.show_fixed:
        base += ["--show-fixed", "1"]
    if a.what == "fixes":
        stub = maia_stub(build)
        if stub:
            base += ["--maia-stub", stub]
    if a.self_test:
        out = subprocess.run([str(c) for c in base + ["--what", "all", "--only", a.only or "xiaomi-17", "--record", "1"]], capture_output=True, text=True).stdout
        rec = re.search(r"RECORDED (.*)", out)
        if not rec:
            sys.exit("The recorder wrote nothing:\n" + out)
        size = sum(f.stat().st_size for f in Path(rec[1]).iterdir())
        print(f"Recorded {rec[1]}: {size / 1e6:.1f} MB")
        a.recording = shutil.copytree(rec[1], build / "work/self-test", dirs_exist_ok=True)
        base = [x for x in base if x not in ("--only", a.only)] + ["--recording", a.recording]
    # Every game leaves its app's blocked threads behind, with their pictures. So a Java process plays a few games only.
    n = 1 if a.recording else {"all": 28, "random": 20, "quick": 8, "named": 5, "phones": 5, "fixes": 4}[a.what]

    def part(i):
        p = subprocess.run([str(c) for c in base + ["--what", a.what, "--part", f"{i}/{n}"]], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        if not a.recording:
            print("".join(l + "\n" for l in p.stdout.splitlines() if not re.match(r"Picked up|TOTAL |(FIX)?CASES ", l)), end="", flush=True)
        return p

    with ThreadPoolExecutor(1 if a.recording else a.jobs) as ex:
        procs = list(ex.map(part, range(n)))
    outs = [p.stdout for p in procs]
    totals, cases, bad, fixed = {}, 0, 0, 0
    for o in outs:
        for l in o.splitlines():
            if l.startswith("Picked up"):
                continue
            m = re.match(r"TOTAL (\S+) (.*)", l)
            c = re.match(r"(?:FIX)?CASES (\d+) BAD (\d+)(?: FIXED (\d+))?", l)
            if m:
                t = totals.setdefault(m[1], {})
                for k, v in (x.split("=") for x in m[2].split()):
                    t[k] = t.get(k, 0) + int(v)
            elif re.match(r"CASES", l) is None and a.recording:
                print(l)
            elif c:
                cases += int(c[1]); bad += int(c[2]); fixed += int(c[3] or 0)
    if a.recording:
        print("\nPASS" if procs[0].returncode == 0 else "\nFAIL")
        sys.exit(procs[0].returncode)
    print()
    for k, t in totals.items():
        print(f"{k:8} " + "  ".join(f"{a}={b}" for a, b in t.items()))
    crashed = [i for i, p in enumerate(procs) if p.returncode not in (0, 1) or not re.search(r"(^|\n)(FIX)?CASES ", p.stdout)]
    ok = bad == 0 and not crashed and cases > 0
    if a.what == "fixes":
        print(f"\n{'PASS' if ok else 'FAIL'}: {cases} fix tests, {bad} bad" + (f", but parts {crashed} of {n} crashed" if crashed else ""))
    else:
        print(f"\n{'PASS' if ok else 'FAIL'}: {cases} games, {bad} differences no fix explains, {fixed} games changed on purpose by a fix"
              + (f", but parts {crashed} of {n} crashed" if crashed else ""))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
