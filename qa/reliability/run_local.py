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
# 판정형 시험만 모은다. ui/repro/ 의 출력용 재현 도구는 넣지 않는다(ui/repro/README.md).
CASES = {p.stem: p for folder in (HERE / "http", HERE / "ui", ROOT / "src/test/browser")
         for p in folder.glob("*.cjs") if p.stem != "lib"}
# 관찰값을 기록하는 도구. 오류가 날 때만 실패하므로 --all 판정에는 넣지 않고 따로 실행한다.
OBSERVE = {"real-flow"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", choices=sorted(CASES), nargs="*")
    parser.add_argument("--all", action="store_true", help="판정형 시험 전부(real-flow 제외)")
    parser.add_argument("--jar", type=Path)
    args = parser.parse_args()
    if args.all:
        args.cases = sorted(set(CASES) - OBSERVE)
    if not args.cases:
        parser.error("시험 이름을 주거나 --all 을 쓰세요: " + " ".join(sorted(CASES)))
    jars = [args.jar] if args.jar else [
        p for p in (ROOT / "build/libs").glob("*.jar") if not p.name.endswith("-plain.jar")
    ]
    if len(jars) != 1 or not jars[0].is_file():
        parser.error("Run bootJar or pass --jar PATH")
    output = ROOT / "build/qa-reliability"
    output.mkdir(exist_ok=True, parents=True)
    failed = []
    for name in args.cases:
        with tempfile.TemporaryDirectory(prefix="planpick-qa-") as temp:
            work = Path(temp)
            (work / "trips").mkdir()
            with server(jars[0].resolve(), work, work / "trips") as api:
                print("Running", name, flush=True)
                result = subprocess.run(["node", str(CASES[name])], cwd=output,
                                        env=dict(os.environ, PORT=str(urlsplit(api).port)))
                if result.returncode != 0:
                    failed.append(name)
    print("실패:", " ".join(failed) if failed else "없음", f"({len(args.cases) - len(failed)}/{len(args.cases)} 통과)")
    return int(bool(failed))


if __name__ == "__main__":
    sys.exit(main())
