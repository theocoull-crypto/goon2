#!/usr/bin/env python3
"""A stand-in for the Claude API, to try the app on an emulator without an account or cost.

Build and install the "mock" version of the app, which talks to this server instead of Claude, and start a task in it:

    ./gradlew :app:installMock
    python3 tools/pretend_claude.py /tmp/pilot

You play Claude's part. For each request, turn-N.txt says what is new and the pictures are saved next to it. Answer by
writing reply-N.json, a list of what Claude does next, for example:

    [{"note": "Opening the clock"}, {"left_click": {"coordinate": [120, 300]}}, {"open_app": {"name": "Clock"}}]
    ["All done."]

The server turns away requests that break the API's documented rules, and lists every problem in problems.txt.
The page at /touch shows and records where touches land.
"""

import argparse
import base64
import itertools
import json
import pathlib
import struct
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOOLSET = "computer_toolset_20260801"
COMPUTER_TOOLS = {
    "screenshot", "zoom", "left_click", "right_click", "middle_click", "double_click", "triple_click",
    "left_click_drag", "mouse_move", "left_mouse_down", "left_mouse_up", "cursor_position", "scroll", "type", "key",
    "hold_key", "wait",
}
NOT_EXECUTED = "Not executed: an earlier computer action in this turn failed."
MAX_EDGE, MAX_TOKENS, PATCH = 2576, 4784, 28

TOUCH_PAGE = """<!doctype html><meta name=viewport content="width=device-width,initial-scale=1,user-scalable=no">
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


def jpeg_size(data):
    """Width and height from a JPEG file's header."""
    at = 2
    while at + 9 < len(data):
        marker, length = data[at + 1], struct.unpack(">H", data[at + 2:at + 4])[0]
        if 0xC0 <= marker <= 0xCF and marker not in (0xC4, 0xC8, 0xCC):
            height, width = struct.unpack(">HH", data[at + 5:at + 9])
            return width, height
        at += 2 + length
    raise ValueError("not a JPEG")


def without_nulls(value):
    if isinstance(value, dict):
        return {k: without_nulls(v) for k, v in value.items() if v is not None}
    return [without_nulls(v) for v in value] if isinstance(value, list) else value


def pictures_in(content):
    return [b for b in content if isinstance(b, dict) and b["type"] == "image"] if isinstance(content, list) else []


def text_in(content):
    if isinstance(content, str):
        return content
    return "\n".join(b["text"] for b in content or [] if b["type"] == "text")


class Conversation:
    """Follows one conversation and checks every request against the API's rules."""

    def __init__(self, folder, brain):
        self.folder, self.brain = folder, brain
        self.turn, self.ids = 0, itertools.count(1)
        self.asked, self.remembered, self.fixed, self.problems = [], [], None, []

    def problem(self, text):
        line = f"request {self.turn}: {text}"
        self.problems.append(line)
        with open(self.folder / "problems.txt", "a") as out:
            out.write(line + "\n")
        print("PROBLEM", line, flush=True)

    def check(self, request, headers):
        betas = {b.strip() for b in (headers.get("anthropic-beta") or "").split(",")}
        messages = request["messages"]
        if not headers.get("anthropic-version"):
            self.problem("no anthropic-version header")
        for name in ("tool_choice", "temperature", "top_p", "top_k"):
            if name in request:
                self.problem(f"has {name}")
        if "fallbacks" in request and "server-side-fallback-2026-07-01" not in betas:
            self.problem("fallbacks without its beta header")
        display = (request.get("thinking") or {}).get("display")
        if display == "updates" and "thinking-display-updates-2026-08-18" not in betas:
            self.problem("progress updates without their beta header")

        tools = request["tools"]
        toolsets = [t for t in tools if t.get("type") == TOOLSET]
        if len(toolsets) != 1 or set(toolsets[0]) - {"type", "configs", "cache_control"}:
            self.problem(f"bad toolset {toolsets}")
        if any(t.get("name") == "computer" for t in tools):
            self.problem("a tool named computer next to the toolset")
        off = {name for name, how in (toolsets[0].get("configs") or {}).items() if how.get("enabled") is False}
        if off - COMPUTER_TOOLS:
            self.problem(f"unknown computer tools {off - COMPUTER_TOOLS}")

        if messages[0]["role"] != "user" or messages[-1]["role"] != "user":
            self.problem("the conversation must start and end with the user")
        fixed = without_nulls([request["system"], tools])
        if self.remembered and fixed != self.fixed:
            self.problem("the system prompt or tools changed")
        self.fixed = fixed
        if without_nulls(messages[: len(self.remembered)]) != self.remembered:
            # When the user stops a task while Claude is still answering, the app never gets to see that answer.
            self.remembered = self.asked
            if without_nulls(messages[: len(self.asked)]) != self.asked:
                self.problem("earlier messages changed")
        for message, answer in zip(messages, messages[1:]):
            if message["role"] == "assistant":
                self.check_results(message, answer)
        for picture in self.pictures(messages):
            width, height = jpeg_size(picture)
            if max(width, height) > MAX_EDGE or -(-width // PATCH) * -(-height // PATCH) > MAX_TOKENS:
                self.problem(f"a picture of {width}x{height} is too large")

    def check_results(self, message, answer):
        calls = [b for b in message["content"] if b["type"] == "tool_use"]
        results = [b for b in answer["content"] if isinstance(b, dict) and b["type"] == "tool_result"]
        if [c["id"] for c in calls] != [r["tool_use_id"] for r in results]:
            return self.problem("the actions and their results don't match up")
        failed_before = False
        for call, result in zip(calls, results):
            failed, count = bool(result.get("is_error")), len(pictures_in(result.get("content")))
            if call.get("toolset_name") != result.get("toolset_name"):
                self.problem(f"the result of {call['name']} has the wrong toolset")
            if failed and count:
                self.problem(f"the failed result of {call['name']} has a picture")
            if call["name"] in ("screenshot", "zoom") and not failed and count != 1:
                self.problem(f"the result of {call['name']} has {count} pictures")
            if failed_before and text_in(result["content"]) != NOT_EXECUTED:
                self.problem(f"{call['name']} was carried out after an earlier action failed")
            failed_before = failed_before or failed

    @staticmethod
    def pictures(messages):
        for message in messages:
            content = message["content"] if isinstance(message["content"], list) else []
            for block in content:
                for picture in pictures_in([block]) + pictures_in(block.get("content")):
                    yield base64.b64decode(picture["source"]["data"])

    def answer(self, request, headers, size):
        if len(request["messages"]) == 1:
            self.asked = self.remembered = []
        self.turn += 1
        self.check(request, headers)
        new = request["messages"][len(self.remembered):]
        shots = []
        for i, picture in enumerate(self.pictures(new), 1):
            shots.append(self.folder / f"turn-{self.turn}-{i}.jpg")
            shots[-1].write_bytes(picture)
        lines = [f"{time.strftime('%H:%M:%S')} request {self.turn}: {request['model']}, {len(request['messages'])} messages, {size / 1e6:.2f} MB"]
        for message in new:
            for block in message["content"]:
                if block["type"] == "text":
                    lines.append(f"TEXT {block['text']}")
                elif block["type"] == "tool_result":
                    state = "FAILED" if block.get("is_error") else "OK"
                    count = len(pictures_in(block.get("content")))
                    lines.append(f"{state} {text_in(block.get('content'))}" + (f" [{count} picture]" if count else ""))
        lines += [f"PICTURE {s.name} {'x'.join(map(str, jpeg_size(s.read_bytes())))} {s.stat().st_size // 1000} kB" for s in shots]
        notes = self.folder / f"turn-{self.turn}.txt"
        notes.with_suffix(".part").write_text("\n".join(lines) + "\n")
        notes.with_suffix(".part").rename(notes)
        print("\n".join(lines), flush=True)

        content = [self.block(b) for b in self.brain(self.turn, new, shots)]
        self.asked = without_nulls(request["messages"])
        self.remembered = self.asked + without_nulls([{"role": "assistant", "content": content}])
        calls = any(b["type"] == "tool_use" for b in content)
        return {
            "id": f"msg_{next(self.ids)}", "type": "message", "role": "assistant", "model": request["model"],
            "content": content, "stop_reason": "tool_use" if calls else "end_turn", "stop_sequence": None,
            "stop_details": None,
            "usage": {"input_tokens": 200, "output_tokens": 150, "cache_creation_input_tokens": 2500,
                      "cache_read_input_tokens": 3000 * self.turn},
        }

    def block(self, short):
        if isinstance(short, str):
            return {"type": "text", "text": short}
        (name, value), = short.items()
        if name == "note":
            return {"type": "thinking", "thinking": value, "signature": f"signature-{next(self.ids)}"}
        call = {"type": "tool_use", "id": f"toolu_{next(self.ids)}", "name": name, "input": value}
        return call | {"toolset_name": "computer"} if name in COMPUTER_TOOLS else call


def played_by_hand(folder):
    """Waits for the person at the keyboard to write the next reply."""
    def brain(turn, _new, _shots):
        reply = folder / f"reply-{turn}.json"
        while True:
            if reply.exists():
                try:
                    return json.loads(reply.read_text())
                except ValueError:
                    pass  # Still being written.
            time.sleep(0.2)
    return brain


def serve(folder, brain, port):
    conversation, lock = Conversation(folder, brain), threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *_):
            pass

        def reply(self, status, body, kind="application/json"):
            data = body.encode() if isinstance(body, str) else json.dumps(body).encode()
            self.send_response(status)
            self.send_header("content-type", kind)
            self.send_header("content-length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def refuse(self, status, kind, message):
            self.reply(status, {"type": "error", "error": {"type": kind, "message": message}})

        def allowed(self):
            key = self.headers.get("x-api-key") or (self.headers.get("authorization") or "").removeprefix("Bearer ")
            if key.startswith("test"):
                return True
            self.refuse(401, "authentication_error", "invalid credentials")
            return False

        def do_GET(self):
            if self.path.partition("?")[0] == "/touch":
                self.reply(200, TOUCH_PAGE, "text/html")
            elif self.path.startswith("/v1/models/") and self.allowed():
                name = self.path.split("?")[0].rsplit("/", 1)[1]
                self.reply(200, {"type": "model", "id": name, "display_name": name, "created_at": "2026-01-01T00:00:00Z"})
            elif not self.path.startswith("/v1/models/"):
                self.refuse(404, "not_found_error", self.path)

        def do_POST(self):
            body = self.rfile.read(int(self.headers["content-length"]))
            if self.path == "/touches":
                with open(folder / "touches.jsonl", "a") as out:
                    out.write(body.decode() + "\n")
                return self.reply(200, {})
            if not self.path.startswith("/v1/messages"):
                return self.refuse(404, "not_found_error", self.path)
            if not self.allowed():
                return None
            before = len(conversation.problems)
            with lock:
                answer = conversation.answer(json.loads(body), self.headers, len(body))
            if len(conversation.problems) > before:
                return self.refuse(400, "invalid_request_error", "; ".join(conversation.problems[before:]))
            try:
                return self.reply(200, answer)
            except (BrokenPipeError, ConnectionResetError):
                print(f"The app hung up during request {conversation.turn}.", flush=True)
                return None

    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    server.conversation = conversation
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", type=pathlib.Path, help="where pictures, requests and replies go")
    parser.add_argument("--port", type=int, default=8787)
    options = parser.parse_args()
    options.folder.mkdir(parents=True, exist_ok=True)
    print(f"Waiting for the app on port {options.port}. The API key is anything that starts with \"test\".", flush=True)
    serve(options.folder, played_by_hand(options.folder), options.port).serve_forever()


if __name__ == "__main__":
    sys.exit(main())
