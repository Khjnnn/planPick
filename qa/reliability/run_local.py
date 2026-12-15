"""Run a selected QA diagnostic against a disposable local PlanPick server."""
import argparse
import os
import subprocess
import sys
import tempfile
from pathlib import Path
from urllib.parse import urlsplit

sys.dont_write_bytecode = True
from storage.check import ROOT, server

HERE = Path(__file__).resolve().parent
CASES = {p.stem: p for folder in ("http", "ui")
         for p in (HERE / folder).glob("*.cjs") if p.name != "lib"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", choices=sorted(CASES), nargs="+")
    parser.add_argument("--jar", type=Path)
    args = parser.parse_args()
    jars = [args.jar] if args.jar else [
        p for p in (ROOT / "build/libs").glob("*.jar") if not p.name.endswith("-plain.jar")
    ]
    if len(jars) != 1 or not jars[0].is_file():
        parser.error("Run bootJar or pass --jar PATH")
    output = ROOT / "build/qa-reliability"
    output.mkdir(exist_ok=True, parents=True)
    failed = False
    for name in args.cases:
        with tempfile.TemporaryDirectory(prefix="planpick-qa-") as temp:
            work = Path(temp)
            (work / "trips").mkdir()
            with server(jars[0].resolve(), work, work / "trips") as api:
                print("Running", name, flush=True)
                result = subprocess.run(["node", str(CASES[name])], cwd=output,
                                        env=dict(os.environ, PORT=str(urlsplit(api).port)))
                failed |= result.returncode != 0
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
