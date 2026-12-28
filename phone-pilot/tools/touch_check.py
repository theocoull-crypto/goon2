#!/usr/bin/env python3
"""Checks on a real screen that touches and typing end up where Claude aims them.

Plays Claude's part through the connector: it opens a test page on the phone, finds the pink dots in the screenshots,
touches them in every way the app knows, types into the page's fields, and compares what the page received with what was
asked for. Needs Pillow and numpy, an emulator or a phone that reaches this computer at --host, and the connector's key,
which the app shows under Settings, "Address and key". Tap Allow on the phone when it asks.

    adb forward tcp:8765 tcp:8765
    python3 tools/touch_check.py /tmp/touch http://127.0.0.1:8765/mcp the-connector-key
"""

import argparse
import base64
import http.server
import io
import json
import pathlib
import re
import sys
import threading
import time
import urllib.request

import numpy
from PIL import Image

TYPED = "Héllo “wörld” 👋 1+1=2"
LINES = "first line\nsecond line"

PAGE = """<!doctype html><meta name=viewport content="width=device-width,initial-scale=1,user-scalable=no">
<title>Touch test</title><style>
body{margin:0;font:16px sans-serif;background:#fff}
#pad{position:relative;height:62vh;background:#eef;touch-action:none;user-select:none;-webkit-user-select:none}
.dot{position:absolute;width:12px;height:12px;margin:-6px 0 0 -6px;border-radius:6px;background:#f0f}
#log{height:9vh;overflow:hidden;padding:4px 8px;font:12px monospace}
input,textarea{font-size:16px;width:90%;margin:4px 8px;box-sizing:border-box;display:block}
</style><div id=pad></div><input id=one enterkeyhint=search placeholder="One line"><input id=secret type=password placeholder=Password>
<textarea id=many rows=2 placeholder="Many lines"></textarea><div id=log></div><script>
const pad=document.getElementById('pad'),log=document.getElementById('log')
for(const x of [.08,.5,.92])for(const y of [.06,.35,.65,.94]){const d=document.createElement('div');d.className='dot'
d.style.left=x*100+'%';d.style.top=y*100+'%';pad.append(d)}
const send=o=>{log.textContent=JSON.stringify(o)+'\\n'+log.textContent.slice(0,300);fetch('/touches',{method:'POST',body:JSON.stringify(o)})}
const near=e=>{let b=null;for(const d of document.querySelectorAll('.dot')){const r=d.getBoundingClientRect(),
x=e.clientX-r.left-r.width/2,y=e.clientY-r.top-r.height/2,m=Math.hypot(x,y);if(!b||m<b.m)b={m,x,y}}
return{dx:+b.x.toFixed(1),dy:+b.y.toFixed(1)}}
let down=0
pad.addEventListener('pointerdown',e=>{down=e.timeStamp;send({what:'down',...near(e),ratio:devicePixelRatio})})
pad.addEventListener('pointerup',e=>send({what:'up',...near(e),ms:Math.round(e.timeStamp-down)}))
pad.addEventListener('pointercancel',e=>send({what:'cancel'}))
pad.addEventListener('dblclick',e=>send({what:'double',...near(e)}))
pad.addEventListener('contextmenu',e=>{e.preventDefault();send({what:'long press',...near(e)})})
for(const f of document.querySelectorAll('input,textarea')){
f.addEventListener('input',()=>send({what:'text',field:f.id,value:f.value}))
f.addEventListener('keydown',e=>send({what:'key',field:f.id,key:e.key,shift:e.shiftKey,ctrl:e.ctrlKey}))
f.addEventListener('focus',()=>send({what:'focus',field:f.id}))}
</script>"""


class TestPage(http.server.BaseHTTPRequestHandler):
    """Serves the page, and notes down what it reports."""

    events = []

    def reply(self, body, kind):
        self.send_response(200)
        self.send_header("content-type", kind)
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.reply(PAGE.encode(), "text/html; charset=utf-8")

    def do_POST(self):
        self.events.append(json.loads(self.rfile.read(int(self.headers["content-length"]))))
        self.reply(b"{}", "application/json")

    def log_message(self, *_):
        pass


class Phone:
    """The connector, as Claude sees it."""

    def __init__(self, url, key, folder):
        self.url, self.key, self.folder, self.count = url, key, folder, 0
        self.text, self.picture = "", None
        # This talks to the phone itself, so it must not go through a proxy.
        self.web = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def __call__(self, tool, **arguments):
        self.count += 1
        message = {"jsonrpc": "2.0", "id": self.count, "method": "tools/call", "params": {"name": tool, "arguments": arguments}}
        headers = {
            "Authorization": f"Bearer {self.key}",
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
        }
        began = time.time()
        with self.web.open(urllib.request.Request(self.url, json.dumps(message).encode(), headers), timeout=240) as answer:
            body = answer.read().decode()
            if "event-stream" in answer.headers["content-type"]:
                body = next(line[5:] for line in body.splitlines() if line.startswith("data:"))
        result = json.loads(body)["result"]
        self.text = "\n".join(part["text"] for part in result["content"] if part["type"] == "text")
        print(f"{tool} {json.dumps(arguments, ensure_ascii=False)[:90]}: {time.time() - began:.1f} s, {self.text[:80]!r}", flush=True)
        for part in result["content"]:
            if part["type"] == "image":
                data = base64.b64decode(part["data"])
                (self.folder / f"{self.count:02}.jpg").write_bytes(data)
                self.picture = Image.open(io.BytesIO(data)).convert("RGB")
        if result.get("isError"):
            sys.exit(f"The phone answered: {self.text}")
        return self.text


def dots(picture):
    """Centres of the pink dots in a screenshot, from top to bottom."""
    pixels = numpy.asarray(picture).astype(int)
    pink = (pixels[..., 0] > 190) & (pixels[..., 1] < 110) & (pixels[..., 2] > 190)
    left, found = {tuple(p) for p in numpy.argwhere(pink)}, []
    while left:
        group, todo = [], [left.pop()]
        while todo:
            y, x = todo.pop()
            group.append((x, y))
            for near in ((y + 1, x), (y - 1, x), (y, x + 1), (y, x - 1)):
                if near in left:
                    left.remove(near)
                    todo.append(near)
        if len(group) > 20:
            xs, ys = zip(*group)
            found.append([round((min(xs) + max(xs)) / 2), round((min(ys) + max(ys)) / 2)])
    return sorted(found, key=lambda d: (d[1], d[0]))


def field(listed, name):
    """Where a field is, from the list of what is on the screen."""
    found = re.search(rf'"{name}".*? at \((\d+), (\d+)\)', listed)
    return [int(v) for v in found.groups()] if found else sys.exit(f"The field “{name}” is missing from the list:\n{listed}")


def play(phone, page):
    phone("open_link", url=page)
    for _ in range(20):
        if len(found := dots(phone.picture)) == 12:
            break
        phone("screenshot", wait_seconds=2)
    else:
        sys.exit("The test page never appeared.")
    # A page that is still busy loading loses the first touches.
    phone("screenshot", wait_seconds=5)
    if "[On-screen keyboard is open]" in phone("read_screen"):
        phone("phone_button", button="back")
        phone("screenshot", wait_seconds=5)
        found = dots(phone.picture)
    for dot in found:
        phone("tap", coordinate=dot)
    phone("tap", coordinate=found[4], double=True)
    phone("long_press", coordinate=found[7])
    phone("swipe", **{"from": found[3], "to": found[8]})
    phone("long_press", coordinate=found[1], drag_to=found[10])
    phone("type_text", text=TYPED, coordinate=field(phone("read_screen"), "One line"))
    phone("type_text", text="abc", replace=True)
    phone("press_key", key="BackSpace")
    phone("press_key", key="Return")
    phone("type_text", text=LINES, coordinate=field(phone("read_screen"), "Many lines"))
    phone("finish", message="The touch check is finished.")


def report(events):
    def distance(e): return (e["dx"] ** 2 + e["dy"] ** 2) ** .5
    downs = [e for e in events if e["what"] == "down"]
    ups = [e for e in events if e["what"] == "up"]
    texts = [(e["field"], e["value"]) for e in events if e["what"] == "text"]
    off = [distance(e) for e in downs[:12]]
    checks = {
        "12 taps arrived": len(off) == 12,
        f"taps land within 3 dp of the dot (furthest {max(off, default=0):.1f})": bool(off) and max(off) <= 3,
        "taps are short": all(e["ms"] < 300 for e in ups[:12]),
        "a double tap is seen as one": any(e["what"] == "double" for e in events),
        "a long press is seen as one": any(e["what"] == "long press" for e in events),
        # Android guesses a few milliseconds ahead where a moving finger will be, so a swipe ends a little too far.
        "a swipe ends within 8 dp of its dot": any(distance(e) <= 8 and 250 < e["ms"] < 850 for e in ups[14:]),
        "a held drag drops within 3 dp of its dot": any(distance(e) <= 3 and e["ms"] > 1000 for e in ups[14:]),
        "text arrives unchanged": ("one", TYPED) in texts,
        "replacing text and backspace work": ("one", "ab") in texts,
        "line breaks arrive": ("many", LINES) in texts,
        "Return reaches the page": any(e["what"] == "key" and e["field"] == "one" and e["key"] == "Enter" for e in events),
    }
    for name, ok in checks.items():
        print("ok  " if ok else "FAIL", name)
    return all(checks.values())


def main():
    options = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    options.add_argument("folder", type=pathlib.Path, help="where the screenshots go")
    options.add_argument("connector", help="the connector's address, with /mcp at the end")
    options.add_argument("key", help="the connector's key")
    options.add_argument("--host", default="10.0.2.2", help="this computer, as the phone sees it")
    options.add_argument("--port", type=int, default=8787)
    chosen = options.parse_args()
    chosen.folder.mkdir(parents=True, exist_ok=True)
    server = http.server.ThreadingHTTPServer(("0.0.0.0", chosen.port), TestPage)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    # A new address each time, so that the browser loads the page again and its fields are empty.
    play(Phone(chosen.connector, chosen.key, chosen.folder), f"http://{chosen.host}:{chosen.port}/touch?{int(time.time())}")
    time.sleep(1)
    (chosen.folder / "touches.json").write_text(json.dumps(TestPage.events, ensure_ascii=False, indent=1))
    return 0 if report(TestPage.events) else 1


if __name__ == "__main__":
    sys.exit(main())
