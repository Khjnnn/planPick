"""Run after bootJar: python qa/reliability/storage/check.py [--jar PATH]. Python 3.10+, JDK 21."""
import argparse
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from contextlib import contextmanager

ROOT = Path(__file__).resolve().parents[3]
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def api(base, path, body=None, method=None):
    payload = body if body is None or isinstance(body, bytes) else json.dumps(body).encode()
    request = urllib.request.Request(base + path, data=payload, method=method,
                                     headers={"Content-Type": "application/json"})
    try:
        response = HTTP.open(request, timeout=5)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        raw = response.read()
        return response.status, json.loads(raw) if raw else {}


def ok(base, path, body=None):
    status, result = api(base, path, body)
    if status != 200:
        raise RuntimeError("Unexpected HTTP status")
    return result


@contextmanager
def server(jar, work, data, *, claude_probe=None):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    base = f"http://127.0.0.1:{port}/api/"
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "SYSTEMROOT", "WINDIR",
                                      "TEMP", "TMP", "TMPDIR", "LANG") if k in os.environ}
    mode = "jvm"
    if claude_probe:
        mode, port_sink = claude_probe
        env.update(ANTHROPIC_BASE_URL=f"http://127.0.0.1:{port_sink}", ANTHROPIC_API_KEY="probe-dummy",
                   FACT_CHECK_WEB_SEARCH="true")
        if mode == "env":
            env["PLANPICK_OFFLINE"] = "true"
    offline = ["-Dplanpick.offline=true"] if mode == "jvm" else []
    cmd = ["java", *offline, f"-Dplanpick.store.dir={data}",
           f"-Duser.home={work}", "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=1",
           "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1", "-jar", str(jar),
           "--server.address=127.0.0.1", f"--server.port={port}",
           "--planpick.places.source=sample", "--planpick.weather.enabled=false",
           f"--PHOTON_BASE_URL=http://127.0.0.1:{port}/unused"]
    proc = subprocess.Popen(cmd, cwd=work, env=env, stdout=subprocess.DEVNULL,
                            stderr=subprocess.STDOUT, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    try:
        deadline = time.monotonic() + 40
        while proc.poll() is None and time.monotonic() < deadline:
            try:
                if ok(base, "status").get("saved") and proc.poll() is None:
                    break
            except OSError:
                pass
            time.sleep(0.2)
        else:
            raise RuntimeError("Server did not start with storage enabled")
        yield base
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=8)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


def found(base, trip):
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        results = list(ok(base, trip + "/locations").values())
        if len(results) == 1 and results[0]["status"] == "FOUND":
            return any(abs(p["lat"] - 48.853) < 0.00001 and abs(p["lon"] - 2.349) < 0.00001
                       for p in results[0]["matches"])
        time.sleep(0.25)
    return False


def run(jar, work):
    failures = []

    def check(label, success):
        print("PASS" if success else "FAIL", label, flush=True)
        if not success:
            failures.append(label)

    data = work / "trips"
    data.mkdir()
    booking = dict(city="부산", arrival="2027-01-04T09:00", departure="2027-01-06T19:30",
                   arrivalMode="TRAIN", departureMode="TRAIN", lodgingName="샘플숙소",
                   lat=35.16, lon=129.16)
    retry = dict(booking, requestId=str(uuid.uuid4()))
    with server(jar, work, data) as base:
        original = ok(base, "trips/booked", retry)
        check("same request before restart", ok(base, "trips/booked", retry)["id"] == original["id"])
        snapshot = ok(base, "trips/" + original["id"] + "/backup.json")
        imported = ok(base, "trips/import", snapshot)
        check("valid backup imported independently", imported["id"] != original["id"]
              and imported["constraints"] == original["constraints"])
        saved_file = data / (original["id"] + ".json")
        saved_file.rename(work / "moved.bak")
        status, result = api(base, "trips/" + original["id"] + "/save", {})
        check("explicit save recreates missing file", status == 200 and saved_file.is_file()
              and result["storage"]["state"] == "SAVED")
        if saved_file.is_file():
            before_change = saved_file.read_bytes()
            external = before_change + b"\n "
            saved_file.write_bytes(external)
            status, result = api(base, "trips/" + original["id"] + "/save", {})
            check("external change not overwritten", status == 503 and result.get("code") == "SAVE_FAILED"
                  and saved_file.read_bytes() == external)
            saved_file.write_bytes(before_change)
        for tail in (b"garbage", b"{", b"{}", b"null", b"\n[]", b"\n0"):
            before = len(ok(base, "trips"))
            status, _ = api(base, "trips/import", json.dumps(snapshot).encode() + tail)
            check("reject trailing backup data " + repr(tail), status == 400 and len(ok(base, "trips")) == before)
        for name, change in [("missing confirmed run", dict(status="CONFIRMED", confirmedRun=None)),
                             ("unknown version", dict(version=928))]:
            before = len(ok(base, "trips"))
            status, _ = api(base, "trips/import", dict(snapshot, **change))
            check("reject backup: " + name, status == 400 and len(ok(base, "trips")) == before)

        paris = dict(booking, city="파리", lat=48.85, lon=2.35,
                     destination=dict(countryCode="FR", timezone="Europe/Paris", lat=48.85, lon=2.35))
        loc = "trips/" + ok(base, "trips/booked", paris)["id"]
        ok(base, loc + "/sources", {"pastedText": "📍테스트카페\nhttps://www.google.com/maps/place/TestCafe/data=!3d48.853!4d2.349\n추천 메뉴: 커피"})
        # Poll like the UI. A full GET of this trip may itself trigger a save and mask the bug.
        check("inline map pin before restart", found(base, loc))

        edit = "trips/" + ok(base, "trips/booked", booking)["id"]
        # Only the private temporary store is affected. Block automatic backup creation.
        backups = data / "backups"
        saved = work / "original-backups"
        if backups.is_dir():
            backups.rename(saved)
        backups.touch(exist_ok=False)
        try:
            status, response = api(base, edit + "/reservations", dict(booking, arrival="2027-01-04T10:15"), "PUT")
        finally:
            backups.unlink()
            if saved.exists():
                saved.rename(backups)
        check("failed write reported to client", status >= 400 and bool(response.get("error")))

    with server(jar, work, data) as base:
        check("reservation rollback after restart", ok(base, edit)["constraints"]["arrival"].startswith(booking["arrival"]))
        check("completed location survives restart", found(base, loc))
        status, lookup = api(base, "trips/created/" + retry["requestId"])
        check("request lookup after restart", status == 200 and lookup.get("id") == original["id"])
        before = len(ok(base, "trips"))
        same = ok(base, "trips/booked", retry)["id"] == original["id"]
        check("no duplicate after restart", same and len(ok(base, "trips")) == before)
    return int(bool(failures))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path)
    jar = parser.parse_args().jar
    if jar is None:
        jars = [p for p in (ROOT / "build/libs").glob("*.jar") if not p.name.endswith("-plain.jar")]
        if len(jars) != 1:
            parser.error("Run bootJar first or specify one PlanPick executable with --jar")
        jar = jars[0]
    if not jar.is_file():
        parser.error("JAR not found")
    with tempfile.TemporaryDirectory(prefix="planpick-qa-") as folder:
        return run(jar.resolve(), Path(folder).resolve())


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as error:
        print("FAIL test setup or API response:", type(error).__name__, file=sys.stderr)
        sys.exit(2)
