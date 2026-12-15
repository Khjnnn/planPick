"""Run after bootJar with Python 3.10+. All credentials, bookings and images are test data."""
import argparse
import json
import sys
import tempfile
import threading
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "storage"))
from check import HTTP, api, ok, server  # noqa: E402


class Sink(BaseHTTPRequestHandler):
    def do_POST(self):
        self.server.calls += 1
        self.send_response(403)
        self.end_headers()

    def log_message(self, *args):
        pass


def image_status(base):
    data = (b'--qa\r\nContent-Disposition: form-data; name="file"; filename="day.png"\r\n'
            b'Content-Type: image/png\r\n\r\n\x89PNG\r\n\x1a\n\r\n--qa--\r\n')
    request = urllib.request.Request(base + "bookings/preview", data=data,
                                     headers={"Content-Type": "multipart/form-data; boundary=qa"})
    try:
        response = HTTP.open(request, timeout=5)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        return response.status


def probe(jar, mode, sink):
    sink.calls = 0
    with tempfile.TemporaryDirectory(prefix="claude-probe-") as tmp:
        work = Path(tmp)
        with server(jar, work, work / "trips", claude_probe=(mode, sink.server_port)) as base:
            enabled = ok(base, "status")["claude"]
            offline = ok(base, "maps/config")["offline"]
            booking = dict(city="부산", arrival="2027-01-04T09:00", departure="2027-01-04T19:30",
                           arrivalMode="TRAIN", departureMode="TRAIN", lodgingName="시험 숙소", lat=35.16, lon=129.16)
            trip = "trips/" + ok(base, "trips/booked", booking)["id"]
            post = ok(base, trip + "/sources", {"pastedText": "📍파랑후미카페\n추천 메뉴: 차"})
            result = dict(mode=mode, offline=offline, claude=enabled, extractor=post["sources"][-1]["extractor"])
            if mode == "control":
                passed = enabled and not offline and sink.calls > 0
            else:
                ok(base, trip + "/places/busan-haeundae", {})
                result.update(plan=ok(base, trip + "/plan", {})["plan"]["engine"],
                              explicitClaude=api(base, trip + "/plan?engine=claude", {})[0],
                              facts=api(base, trip + "/fact-check", {})[0],
                              booking=image_status(base))
                passed = (offline and not enabled and sink.calls == 0 and result["extractor"] == "dictionary"
                          and result["plan"] == "baseline" and result["explicitClaude"] == 409
                          and result["facts"] == 200 and result["booking"] == 409)
        print(json.dumps(dict(**result, localClaudeRequests=sink.calls, passed=passed)), flush=True)
        return passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, default=ROOT / "build/libs/planpick-0.4.1.jar")
    jar = parser.parse_args().jar.resolve(strict=True)
    with ThreadingHTTPServer(("127.0.0.1", 0), Sink) as sink:
        threading.Thread(target=sink.serve_forever, daemon=True).start()
        try:
            results = [probe(jar, mode, sink) for mode in ("env", "jvm", "control")]
        finally:
            sink.shutdown()
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
