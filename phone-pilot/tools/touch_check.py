#!/usr/bin/env python3
"""Checks on a real screen that touches and typing end up where Claude aims them.

Runs the stand-in server and plays Claude's part by itself: it opens the page at /touch, finds the pink dots in the
screenshots, touches them in every way the app knows, types into the page's fields, and compares what the page received
with what was asked for. Start any task in the "mock" version of the app after starting this. Needs Pillow and numpy.

    python3 tools/touch_check.py /tmp/touch
"""

import json
import pathlib
import re
import sys
import threading
import time

import numpy
from PIL import Image

from pretend_claude import serve, text_in

# A new address each time, so that the browser loads the page again and its fields are empty.
PAGE = f"http://10.0.2.2:8787/touch?{int(time.time())}"
TYPED = "Héllo “wörld” 👋 1+1=2"
LINES = "first line\nsecond line"


def dots(picture):
    """Centres of the pink dots in a screenshot, from top to bottom."""
    pixels = numpy.asarray(Image.open(picture).convert("RGB")).astype(int)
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


class Checker:
    def __init__(self, folder):
        self.folder, self.done, self.plan, self.waits = folder, threading.Event(), None, 0

    def __call__(self, _turn, new, shots):
        if self.plan is None:
            self.plan = self.steps()
            new = shots = None
            return next(self.plan)
        return self.plan.send((new, shots))

    def steps(self):
        new, shots = yield [{"note": "Opening the test page"}, {"open_link": {"url": PAGE}}]
        while len(found := dots(shots[-1]) if shots else []) != 12:
            self.waits += 1
            if self.waits > 20:
                yield self.finish("The test page never appeared.")
            new, shots = yield [{"wait": {"duration": 2}}]
        # A page that is still busy loading loses the first touches.
        new, _ = yield [{"wait": {"duration": 5}}, {"read_screen": {}}]
        if "[On-screen keyboard is open]" in text_in(new[-1]["content"][-1]["content"]):
            _, shots = yield [{"phone_button": {"button": "back"}}, {"wait": {"duration": 5}}]
            found = dots(shots[-1])
        for i in range(0, 12, 4):
            yield [{"note": f"Tapping dots {i + 1} to {i + 4}"}] + [{"left_click": {"coordinate": d}} for d in found[i:i + 4]]
        yield [{"double_click": {"coordinate": found[4]}}, {"long_press": {"coordinate": found[7]}}]
        yield [{"left_click_drag": {"start_coordinate": found[3], "coordinate": found[8]}}]
        new, _ = yield [{"long_press": {"coordinate": found[1], "drag_to": found[10]}}, {"read_screen": {}}]
        listed = text_in(new[-1]["content"][-1]["content"])
        (self.folder / "screen.txt").write_text(listed)
        fields = {name: [int(x), int(y)] for name, x, y in re.findall(r'field "(One line|Many lines)".*? at \((\d+), (\d+)\)', listed)}
        if len(fields) != 2:
            yield self.finish("The fields are missing from the list of what is on the screen.")
        yield [{"left_click": {"coordinate": fields["One line"]}}, {"type": {"text": TYPED}}]
        yield [{"key": {"text": "ctrl+a"}}, {"type": {"text": "abc"}}, {"key": {"text": "BackSpace"}}, {"key": {"text": "Return"}}]
        new, _ = yield [{"read_screen": {}}]
        listed = text_in(new[-1]["content"][-1]["content"])
        fields |= {"Many lines": [int(v) for v in m.groups()] for m in [re.search(r'"Many lines".*? at \((\d+), (\d+)\)', listed)] if m}
        yield [{"left_click": {"coordinate": fields["Many lines"]}}, {"type": {"text": LINES}}]
        yield self.finish("The touch check is finished.")

    def finish(self, text):
        self.done.set()
        return [text]


def report(folder):
    events = [json.loads(line) for line in (folder / "touches.jsonl").read_text().splitlines()]
    downs = [e for e in events if e["what"] == "down"]
    ups = [e for e in events if e["what"] == "up"]
    texts = [(e["field"], e["value"]) for e in events if e["what"] == "text"]
    def distance(e): return (e["dx"] ** 2 + e["dy"] ** 2) ** .5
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
        "select all, type and backspace work": ("one", "ab") in texts,
        "line breaks arrive": ("many", LINES) in texts,
        "Return reaches the page": any(e["what"] == "key" and e["field"] == "one" and e["key"] == "Enter" for e in events),
    }
    for name, ok in checks.items():
        print("ok  " if ok else "FAIL", name)
    return all(checks.values())


def main():
    folder = pathlib.Path(sys.argv[1])
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "problems.txt").unlink(missing_ok=True)
    (folder / "touches.jsonl").write_text("")
    checker = Checker(folder)
    server = serve(folder, checker, 8787)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    print("Ready. Start any task in the app.", flush=True)
    if not checker.done.wait(float(sys.argv[2]) if len(sys.argv) > 2 else 600):
        print("Gave up waiting.")
    problems = server.conversation.problems
    print("ok   every request follows the API's rules" if not problems else "\n".join(problems))
    return 0 if report(folder) and not problems and checker.done.is_set() else 1


if __name__ == "__main__":
    sys.exit(main())
