"""E02 완전 오프라인 관측. 실행: bootJar 뒤 python qa/reliability/offline/check.py [--jar PATH] [--only offline|control].

서버 JVM과 브라우저를 모두 이 스크립트의 집계용 프록시로 보낸다. 프록시는 어떤 요청도 밖으로 전달하지 않고
첫 줄(CONNECT host:port 또는 GET http://...)만 기록한 뒤 403으로 끊는다. 그래서 '접속 실패'도 시도 1건으로 센다.
yt-dlp 대신 실행 기록만 남기는 대역 스크립트를 넣어 프로세스 실행 횟수도 센다.

- offline: -Dplanpick.offline=true. 가짜 지도·Claude 키를 넣어도 서버·브라우저 외부 시도와 yt-dlp 실행이 모두 0이어야 한다.
- control: 같은 조작을 오프라인 스위치 없이 한다. 시도가 1건 이상 잡혀야 이 관측 방법이 실제로 시도를 잡는다는 뜻이다.
실제 키는 쓰지 않으며 프록시가 아무것도 전달하지 않으므로 유료 호출도 일어나지 않는다.
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "storage"))
from check import api  # noqa: E402

ROOT = Path(__file__).resolve().parents[3]


class CountingProxy:
    def __init__(self):
        self.lines = []
        self.sock = socket.socket()
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen(64)
        self.port = self.sock.getsockname()[1]
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            try:
                conn, _ = self.sock.accept()
            except OSError:
                return
            threading.Thread(target=self.handle, args=(conn,), daemon=True).start()

    def handle(self, conn):
        with conn:
            conn.settimeout(3)
            data = b""
            try:
                while b"\r\n" not in data and len(data) < 8192:
                    chunk = conn.recv(1024)
                    if not chunk:
                        break
                    data += chunk
            except OSError:
                pass
            first = data.split(b"\r\n", 1)[0].decode("latin-1", "replace")
            parts = first.split(" ")
            target = parts[1] if len(parts) > 1 else "(빈 요청)"
            host = target.split(":")[0] if parts[0] == "CONNECT" else (urllib.parse.urlsplit(target).hostname or target)
            self.lines.append(host)
            try:
                conn.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            except OSError:
                pass

    def take(self):
        out, self.lines = self.lines, []
        return out


def start(jar, work, proxy, offline, ytdlp):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG", "TMPDIR") if k in os.environ}
    # 가짜 키다. 오프라인이 아니면 이 키로 외부 접속을 시도하므로 관측 방법을 검증할 수 있다.
    env.update(ANTHROPIC_API_KEY="offline-check-dummy", KAKAO_REST_API_KEY="dummy-rest",
               KAKAO_JS_KEY="dummy-js", GOOGLE_MAPS_JS_KEY="dummy-google-js", GOOGLE_MAPS_SERVER_KEY="dummy-google-server",
               HTTPS_PROXY=f"http://127.0.0.1:{proxy.port}", HTTP_PROXY=f"http://127.0.0.1:{proxy.port}")
    cmd = ["java", f"-Dplanpick.offline={'true' if offline else 'false'}", f"-Dplanpick.store.dir={work / 'trips'}",
           f"-Duser.home={work}", "-Dhttp.proxyHost=127.0.0.1", f"-Dhttp.proxyPort={proxy.port}",
           "-Dhttps.proxyHost=127.0.0.1", f"-Dhttps.proxyPort={proxy.port}", "-Dhttp.nonProxyHosts=localhost|127.0.0.1",
           "-jar", str(jar), "--server.address=127.0.0.1", f"--server.port={port}",
           f"--planpick.youtube.executable={ytdlp}"]
    proc = subprocess.Popen(cmd, cwd=work, env=env, stdout=open(work / "server.log", "w"), stderr=subprocess.STDOUT)
    base = f"http://127.0.0.1:{port}"
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline and proc.poll() is None:
        try:
            if api(base + "/api/", "status")[0] == 200:
                return proc, base
        except OSError:
            pass
        time.sleep(0.3)
    proc.kill()
    raise RuntimeError("서버가 시작되지 않았어요: " + (work / "server.log").read_text()[-800:])


def run(jar, offline):
    work = Path(tempfile.mkdtemp(prefix="e02-"))
    proxy = CountingProxy()
    ytlog = work / "yt-dlp-runs.log"
    ytdlp = work / "yt-dlp-stub.sh"
    ytdlp.write_text(f"#!/bin/sh\necho run >> '{ytlog}'\nexit 1\n")
    ytdlp.chmod(0o755)
    proc, base = start(jar, work, proxy, offline, ytdlp)
    result = {"mode": "offline" if offline else "control"}
    try:
        result["startup"] = proxy.take()
        status, config = api(base + "/api/", "maps/config")
        result["mapsConfigOffline"] = config.get("offline")
        calls = [
            "geo/search?" + urllib.parse.urlencode({"q": "해운대 해수욕장", "country": "KR", "kind": "place"}),
            "geo/search?" + urllib.parse.urlencode({"q": "博多駅", "country": "JP", "kind": "place"}),
            "geo/search?" + urllib.parse.urlencode({"q": "후쿠오카", "country": "JP", "kind": "city"}),
            "geo/nearby?lat=35.1587&lon=129.1604&country=KR",
        ]
        result["geo"] = []
        for call in calls:
            code, body = api(base + "/api/", call)
            result["geo"].append({"call": call.split("?")[0], "status": code,
                                  "message": body.get("error") if isinstance(body, dict) else f"{len(body)} rows"})
        result["serverHttp"] = proxy.take()
        env = dict(os.environ, PORT=base.rsplit(":", 1)[1], PROXY_PORT=str(proxy.port))
        browser = subprocess.run(["node", str(ROOT / "qa/reliability/offline/browser.cjs")], cwd=ROOT, env=env,
                                 capture_output=True, text=True, timeout=240)
        try:
            result["browser"] = json.loads(browser.stdout.strip().splitlines()[-1])
        except (json.JSONDecodeError, IndexError):
            result["browser"] = {"error": (browser.stdout + browser.stderr)[-1500:]}
        time.sleep(1)
        result["duringBrowser"] = proxy.take()
        result["ytDlpRuns"] = len(ytlog.read_text().splitlines()) if ytlog.exists() else 0
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill()
        proxy.sock.close()
        shutil.rmtree(work, ignore_errors=True)
    attempts = result["startup"] + result["serverHttp"] + result["duringBrowser"]
    result["proxyAttempts"] = len(attempts)
    result["proxyHosts"] = sorted(set(attempts))
    result["browserExternal"] = len(result["browser"].get("external", []))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", default=str(ROOT / "build/libs/planpick-0.4.1.jar"))
    parser.add_argument("--only", choices=["offline", "control"])
    args = parser.parse_args()
    failed = False
    for offline in (True, False):
        mode = "offline" if offline else "control"
        if args.only and args.only != mode:
            continue
        r = run(Path(args.jar).resolve(), offline)
        print(json.dumps(r, ensure_ascii=False, indent=1))
        total = r["proxyAttempts"] + r["browserExternal"] + r["ytDlpRuns"]
        err = r["browser"].get("error", "")
        if "Cannot find module 'playwright'" in err or "Executable doesn't exist" in err:
            # 제품 결함이 아니라 실행 환경 문제다. 통과로도 실패로도 세지 않는다.
            print(f"ENV {mode}: Playwright 또는 Chrome을 찾지 못했어요. NODE_PATH와 CHROME_PATH를 확인해 주세요"
                  "(qa/reliability/README.md 브라우저 절).")
            sys.exit(2)
        if "error" in r["browser"]:
            failed = True
            print(f"FAIL {mode}: 브라우저 조작이 끝나지 않았어요")
        elif offline and (total or r["mapsConfigOffline"] is not True):
            failed = True
            print(f"FAIL offline: 외부 시도 {r['proxyAttempts']}건(서버), {r['browserExternal']}건(브라우저), yt-dlp {r['ytDlpRuns']}회")
        elif not offline and (r["proxyAttempts"] == 0 or r["browserExternal"] == 0 or r["ytDlpRuns"] == 0):
            failed = True
            print("FAIL control: 오프라인이 아닌데 시도가 잡히지 않아 관측 방법을 믿을 수 없어요")
        else:
            print(f"PASS {mode}: 서버 시도 {r['proxyAttempts']}건, 브라우저 외부 요청 {r['browserExternal']}건, yt-dlp {r['ytDlpRuns']}회")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
