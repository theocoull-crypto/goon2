#!/usr/bin/env python3
"""Synthesizes Evilify's catalogue of deeply bad songs into www/audio/*.mp3."""
import os, subprocess, tempfile, wave, functools
import numpy as np

SR = 22050
OUT = os.path.join(os.path.dirname(__file__), "..", "www", "audio")
rng = np.random.default_rng(666)

# ---------------------------------------------------------------- basics
def hz(m): return 440.0 * 2 ** ((m - 69) / 12)
NOTE = {n: i for i, n in enumerate("C C# D D# E F F# G G# A A# B".split())}
def m(name):  # "C4" -> midi
    return NOTE[name[:-1]] + 12 * (int(name[-1]) + 1)

class Track:
    def __init__(self, seconds):
        self.buf = np.zeros(int(SR * seconds) + SR * 4)
    def add(self, t, sig, gain=1.0):
        i = int(t * SR)
        if i < 0: sig, i = sig[-i:], 0
        n = min(len(sig), len(self.buf) - i)
        if n > 0: self.buf[i:i + n] += sig[:n] * gain
    def render(self, name, clip=1.0):
        x = self.buf
        nz = np.nonzero(np.abs(x) > 1e-4)[0]
        x = x[: nz[-1] + SR // 2] if len(nz) else x
        x = x / (np.max(np.abs(x)) + 1e-9) * 0.95
        if clip < 1.0: x = np.clip(x / clip, -1, 1) * 0.9  # cheap-speaker crunch
        pcm = (x * 32000).astype(np.int16)
        os.makedirs(OUT, exist_ok=True)
        with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as f: tmp = f.name
        with wave.open(tmp, "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(pcm.tobytes())
        dst = os.path.join(OUT, name + ".mp3")
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", tmp, "-ac", "1",
                        "-codec:a", "libmp3lame", "-b:a", "64k", dst], check=True)
        os.unlink(tmp)
        print(f"{name}: {len(x)/SR:.1f}s")

def tt(d): return np.arange(int(SR * d)) / SR
def env(n, a=0.01, r=0.08):
    e = np.ones(n); A = max(1, int(a * SR)); R = max(1, min(n - A, int(r * SR)))
    e[:A] = np.linspace(0, 1, A); e[-R:] *= np.linspace(1, 0, R); return e

# ---------------------------------------------------------------- instruments
def sine(f, d, a=0.01, r=0.1): x = np.sin(2*np.pi*f*tt(d)); return x*env(len(x), a, r)
def square(f, d, a=0.005, r=0.05): x = np.sign(np.sin(2*np.pi*f*tt(d)))*0.5; return x*env(len(x), a, r)
def saw(f, d, a=0.01, r=0.08): t = tt(d); x = 2*((f*t) % 1) - 1; return x*env(len(x), a, r)
def tri(f, d, a=0.01, r=0.08): t = tt(d); x = 2*np.abs(2*((f*t) % 1) - 1) - 1; return x*env(len(x), a, r)

def organ(f, d):  # the cheapest keyboard at the thrift store
    return (square(f, d) * .5 + square(f * 2.01, d) * .25 + sine(f * 0.5, d) * .4) * .6

def kazoo(f, d):
    t = tt(d); vib = 1 + 0.012 * np.sin(2*np.pi*5.5*t)
    ph = np.cumsum(f * vib / SR); x = 2*(ph % 1) - 1
    x = np.tanh(3 * x) + 0.15 * rng.standard_normal(len(t)) * (x > 0)
    return x * env(len(t), 0.03, 0.06) * 0.5

def recorder(f, d, squeak=False):
    t = tt(d); vib = 1 + 0.006 * np.sin(2*np.pi*4*t)
    ph = np.cumsum(f * vib / SR)
    x = np.sin(2*np.pi*ph) + 0.08*np.sin(4*np.pi*ph) + 0.06 * rng.standard_normal(len(t))
    if squeak:  # overblown shriek an octave and a bit up
        k = min(len(t), int(0.25 * SR)); x[:k] += 1.3 * np.sin(2*np.pi*np.cumsum(np.full(k, f*2.12)/SR))
    return x * env(len(t), 0.04, 0.05) * 0.5

def pluck(f, d, damp=0.996):  # Karplus-Strong twang
    n = int(SR * d); p = max(2, int(SR / f))
    buf = rng.uniform(-1, 1, p); out = np.zeros(n)
    for i in range(n):
        out[i] = buf[i % p]
        buf[i % p] = damp * 0.5 * (buf[i % p] + buf[(i + 1) % p])
    return out * 0.6

def bass(f, d): return tri(f, d, 0.005, 0.05) * 0.8

def kick(d=0.25):
    t = tt(d); f = 120 * np.exp(-t * 18) + 40
    return np.sin(2*np.pi*np.cumsum(f)/SR) * np.exp(-t * 9)
def snare(d=0.18): t = tt(d); return (rng.standard_normal(len(t))*0.7 + np.sin(2*np.pi*190*t)*0.4) * np.exp(-t*22)
def gated_snare(): t = tt(0.32); return rng.standard_normal(len(t)) * (t < 0.28) * 0.9
def hat(d=0.05): t = tt(d); return np.diff(rng.standard_normal(len(t)+1)) * np.exp(-t*80) * 0.3
def cowbell(d=0.3): t = tt(d); return (square(587, d) + square(845, d)) * np.exp(-t*12) * 0.5
def clap():
    s = snare(0.12) * 0.6; off = int(0.011 * SR); x = np.zeros(len(s) + 2 * off)
    for i in range(3): x[i * off:i * off + len(s)] += s
    return x
def airhorn(d=1.2):
    t = tt(d); x = sum(saw(f, d) for f in (466, 470, 699, 703)) / 3
    return np.tanh(2*x) * env(len(t), 0.01, 0.2) * (0.6 + 0.4*(t > 0.15))
def beep(d=0.25): return square(1000, d, 0.001, 0.005) * 0.6
def applause(d=3.0):
    t = tt(d); x = np.zeros(len(t))
    for _ in range(int(d * 40)):
        c = clap(); i = rng.integers(0, max(1, len(t) - len(c))); x[i:i+len(c)] += c * rng.uniform(.2, .6)
    return x * env(len(t), 0.3, 1.2)

def chord(inst, notes, d, detune=0.0):
    return sum(inst(hz(n + rng.uniform(-detune, detune)), d) for n in notes) / len(notes)

# ---------------------------------------------------------------- the "singer"
@functools.lru_cache(maxsize=None)
def speak(text, voice="en-us", speed=150, mono=True):
    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as f: tmp = f.name
    ssml = f'<speak><prosody range="x-low">{text}</prosody></speak>' if mono else text
    args = ["espeak-ng", "-v", voice, "-s", str(speed), "-w", tmp] + (["-m"] if mono else []) + [ssml]
    subprocess.run(args, check=True)
    with wave.open(tmp) as w:
        x = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(float) / 32768
        sr = w.getframerate()
    os.unlink(tmp)
    if sr != SR: x = np.interp(np.arange(0, len(x), sr / SR), np.arange(len(x)), x)
    nz = np.nonzero(np.abs(x) > 0.01)[0]
    return x[nz[0]:nz[-1]] if len(nz) else x

@functools.lru_cache(maxsize=None)
def f0(text, voice, speed):
    x = speak(text, voice, speed); frame = 1024; ests = []
    for i in range(0, len(x) - frame, frame // 2):
        s = x[i:i+frame]
        if np.sqrt(np.mean(s**2)) < 0.05: continue
        c = np.correlate(s, s, "full")[frame:]
        lo, hi = SR // 500, SR // 60
        k = lo + np.argmax(c[lo:hi])
        if c[k] > 0.3 * c[0] if c[0] > 0 else False: ests.append(SR / k)
    return float(np.median(ests)) if ests else 110.0

def resample(x, ratio):
    if abs(ratio - 1) < 1e-3: return x
    return np.interp(np.arange(0, len(x) - 1, ratio), np.arange(len(x)), x)

def sing(text, note, voice="en-us", speed=150, wobble=0.0):
    """Pitch-shift a spoken word onto `note` (midi). Duration changes too. That's the charm."""
    x = speak(text, voice, speed)
    target = hz(note - 12 + rng.uniform(-wobble, wobble))  # an octave down keeps words intelligible
    return resample(x, target / f0(text, voice, speed)) * 1.4

def say(text, voice="en-us", speed=150, pitch_ratio=1.0):
    return resample(speak(text, voice, speed, mono=False), pitch_ratio) * 1.3

def sing_line(tr, t0, words, notes, beat, voice="en-us", speed=150, gain=1.0, wobble=0.0, lag=0.0):
    t = t0
    for w, (n, beats) in zip(words, notes):
        if w: tr.add(t + rng.uniform(0, lag), sing(w, n, voice, speed, wobble), gain)
        t += beats * beat
    return t

def drums(tr, t0, bars, beat, pattern="rock", sloppy=0.0, gain=0.6):
    for b in range(bars):
        for q in range(8):
            t = t0 + (b * 8 + q) * beat / 2 + rng.uniform(-sloppy, sloppy)
            if pattern == "rock":
                if q in (0, 4, 5): tr.add(t, kick(), gain)
                if q in (2, 6): tr.add(t, snare(), gain * .8)
            elif pattern == "ballad":
                if q == 0: tr.add(t, kick(), gain)
                if q == 4: tr.add(t, gated_snare(), gain * .7)
            elif pattern == "edm":
                if q % 2 == 0: tr.add(t, kick(), gain)
                if q in (2, 6): tr.add(t, clap(), gain * .7)
            tr.add(t, hat(), gain * .5)

def chords_loop(tr, t0, prog, bars_each, beat, inst=organ, gain=0.35, detune=0.0, bass_gain=0.5):
    t = t0
    for root, notes in prog:
        d = bars_each * 4 * beat
        tr.add(t, chord(inst, notes, d, detune), gain)
        for k in range(bars_each * 2):
            tr.add(t + k * 2 * beat, bass(hz(root), 2 * beat * .9), bass_gain)
        t += d
    return t

# ================================================================== SONGS
def oh_my_god():
    """The flagship. The entire song is one sentence."""
    bpm = 96; B = 60 / bpm
    tr = Track(110)
    words = ["oh", "my", "god", "I", "can't", "believe", "this"]
    mel_a = [(m("E4"), 1), (m("E4"), 1), (m("G4"), 2), (m("G4"), .5), (m("A4"), .5), (m("G4"), 1), (m("E4"), 2)]
    mel_b = [(m("C5"), 1), (m("B4"), 1), (m("A4"), 2), (m("G4"), .5), (m("E4"), .5), (m("D4"), 1), (m("C4"), 2)]
    prog = [(m("C2"), [m("C4"), m("E4"), m("G4")]), (m("G2"), [m("B3"), m("D4"), m("G4")]),
            (m("A2"), [m("A3"), m("C4"), m("E4")]), (m("F2"), [m("A3"), m("C4"), m("F4")])]
    t = 0.0
    # intro: just the organ, already slightly out of tune
    tr.add(t, say("this song is called. oh my god. I can't believe this.", "en-us+Demonic", 140), 0.9)
    t = chords_loop(tr, t + 0.5, prog, 1, B, detune=0.25)
    # verse 1
    drums(tr, t, 8, B, "rock", sloppy=0.02)
    chords_loop(tr, t, prog * 2, 1, B, detune=0.25)
    for k in range(4):
        sing_line(tr, t + k * 8 * B, words, mel_a if k % 2 == 0 else mel_b, B, wobble=0.35)
    t += 32 * B
    # verse 2: a whisper, for no reason
    drums(tr, t, 4, B, "rock", sloppy=0.04, gain=.4)
    chords_loop(tr, t, prog, 1, B, detune=0.4)
    for k in range(2):
        tr.add(t + k * 8 * B, say("oh my god. I can't believe this.", "en-us+whisper", 120), 1.3)
        tr.add(t + k * 8 * B + 4 * B, say("i genuinely cannot believe this", "en-us+whisper", 170), 1.1)
    t += 16 * B
    # bridge: the realisation
    tr.add(t, chord(organ, [m("F3"), m("A3"), m("C4")], 8 * B, 0.5), .3)
    for i, w in enumerate(["oh", "my", "god"]):
        tr.add(t + i * 2.4 * B, sing(w, m("C4") - i * 2, "en-us", 70), 1.0)
    tr.add(t + 8 * B, say("wait.", "en-us", 120), 1.0)
    tr.add(t + 9.5 * B, say("I actually can't believe this", "en-us+croak", 140), 1.0)
    t += 12 * B
    # TRUCK DRIVER KEY CHANGE (+3, all three singers, none in tune)
    tr.add(t - 0.3, airhorn(0.6), .5)
    prog_up = [(r + 3, [n + 3 for n in ns]) for r, ns in prog]
    drums(tr, t, 8, B, "rock", sloppy=0.02, gain=.75)
    chords_loop(tr, t, prog_up * 2, 1, B, detune=0.3)
    for k in range(4):
        mel = mel_a if k % 2 == 0 else mel_b
        up = [(n + 3, b) for n, b in mel]
        sing_line(tr, t + k * 8 * B, words, up, B, "en-us", wobble=0.6, lag=0.05)
        sing_line(tr, t + k * 8 * B, words, [(n + 7, b) for n, b in up], B, "en-us+f2", gain=.7, wobble=0.8, lag=0.08)
        sing_line(tr, t + k * 8 * B, words, [(n - 12, b) for n, b in up], B, "en-us+Demonic", gain=.8, wobble=0.5, lag=0.1)
    t += 32 * B
    # big finish... then not
    tr.add(t, chord(organ, [m("D#4"), m("G4"), m("A#4"), m("D#5")], 6 * B, 0.7), .5)
    tr.add(t, kick(), 1); tr.add(t, snare(), 1)
    tr.add(t + 2 * B, sing("believe", m("D#5"), "en-us", 60), 1.2)
    t += 8 * B
    tr.add(t, say("I can't believe this.", "en-us", 110, 0.75), 1.1)
    tr.add(t + 2.4, airhorn(1.5), .8)
    tr.render("oh_my_god", clip=0.85)

def toaster():
    """Country heartbreak. 3/4 time. A toaster."""
    bpm = 84; B = 60 / bpm
    tr = Track(80)
    prog = [m("G2"), m("C3"), m("D3"), m("G2")]
    lines = [
        (["my", "toaster", "left", "me", "on", "a", "tuesday", "night"], m("D4")),
        (["she", "took", "the", "bread", "and", "she", "took", "the", "light"], m("B3")),
        (["now", "I", "eat", "my", "bread", "both", "cold", "and", "raw"], m("D4")),
        (["worst", "breakfast", "that", "I", "ever", "saw"], m("G3")),
        (["she", "said", "you", "never", "clean", "my", "crumb", "tray", "out"], m("D4")),
        (["I", "said", "baby", "what", "is", "that", "about"], m("B3")),
        (["now", "she's", "with", "a", "waffle", "iron", "named", "steve"], m("E4")),
        (["and", "I", "just", "sit", "here", "and", "grieve"], m("G3")),
    ]
    scale = [m(n) for n in ("G3", "A3", "B3", "D4", "E4", "G4")]
    t = 0.0
    for bar in range(len(lines) * 2 + 4):
        root = prog[bar % 4]
        tr.add(t + bar * 3 * B, pluck(hz(root), B * 1.2), .8)
        for k in (1, 2):
            for n in (root + 12, root + 16, root + 19):
                tr.add(t + (bar * 3 + k) * B + rng.uniform(0, .02), pluck(hz(n), B), .25)
    t += 4 * 3 * B
    for i, (words, base) in enumerate(lines):
        notes = []
        for j, w in enumerate(words):
            n = base if j < 2 else scale[(scale.index(min(scale, key=lambda s: abs(s - base))) + rng.integers(-1, 2)) % len(scale)]
            notes.append((n, 6 / len(words)))
        sing_line(tr, t, words, notes, B, "en-us+m3", 130, wobble=0.4)
        if i == 3:  # harmonica (kazoo) solo, a semitone flat
            for k, n in enumerate([m("D5"), m("B4"), m("A4"), m("G4"), m("A4"), m("B4"), m("G4")]):
                tr.add(t + 6 * B + k * B * 0.85, kazoo(hz(n - 0.6), B * .8), .5)
        t += 6 * B
    tr.add(t + B, say("she didn't even leave a note. just crumbs.", "en-us+m3", 120), 1)
    tr.add(t + 4 * B, pluck(hz(m("G2")), 3), 1)
    tr.render("toaster")

def recorder_concert():
    """Third grade, live from the cafeteria. Original melody, wrong notes included free."""
    bpm = 100; B = 60 / bpm
    tr = Track(70)
    tr.add(0, say("okay everyone. mister dobbins class is going to play their song now.", "en-us+f3", 150), 1)
    tr.add(4.2, say("this one is called. the bus is late.", "en-us+f3", 150), 1)
    tune = ["E5", "G5", "A5", "G5", "E5", "D5", "C5", "D5", "E5", "E5", "D5", "C5", "D5", "G4", "C5", "C5"]
    durs = [1, 1, 2, 1, 1, 2, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2]
    t = 7.5
    for rep in range(3):
        for n, d in zip(tune, durs):
            players = 6
            for p in range(players):
                wrong = rng.random() < 0.12
                note = m(n) + (rng.choice([-2, -1, 1, 3]) if wrong else 0) + rng.uniform(-.3, .3)
                late = rng.uniform(0, .12) + (0.3 if rng.random() < .05 else 0)
                tr.add(t + late, recorder(hz(note), d * B * .9, squeak=rng.random() < .04), .35)
            t += d * B * (1 + rep * 0.04)  # gradually losing the plot
        if rep == 1:
            tr.add(t, say("ahem", "en-us", 120, 1.6), .7)
            tr.add(t + .8, recorder(hz(m("B5")), 1.2, squeak=True), .5)  # one kid keeps going
            t += 2.4
    tr.add(t + .5, say("is it over", "en-us+f4", 160, 1.4), 1)
    tr.add(t + 1.8, applause(4), .6)
    tr.add(t + 3.5, say("we are going to play it again", "en-us+f3", 150), 1)
    tr.add(t + 5.5, recorder(hz(m("E5") + .5), 1.5, squeak=True), .6)
    tr.render("recorder")

def microwave():
    """EDM. The drop is a microwave. You knew this."""
    bpm = 128; B = 60 / bpm
    tr = Track(70)
    tr.add(0, say("yo. is it done yet.", "en-us+Storm", 160), 1)
    t = 2.0
    bassline = ["A1", "A1", "C2", "D2", "A1", "A1", "G1", "E1"]
    for bar in range(8):
        drums(tr, t + bar * 4 * B, 1, B, "edm", gain=.5 if bar < 4 else .7)
        for k in range(8):
            tr.add(t + (bar * 8 + k) * B / 2, saw(hz(m(bassline[k])), B / 2 * .8) * .4, .7)
        if bar % 2 == 1: tr.add(t + bar * 4 * B + 3 * B, beep(.15), .6)
    t += 32 * B
    # build-up
    for i in range(32):
        tr.add(t + i * B / 4 * (1 - i / 80), snare(.1), .3 + i / 50)
    tr.add(t, say("the food is getting hotter", "en-us+Storm", 150), .9)
    tr.add(t + 4 * B, say("the food is getting hotter", "en-us+Storm", 190, 1.2), .9)
    tr.add(t + 6 * B, say("hotter hotter hotter", "en-us+Storm", 230, 1.5), .9)
    t += 8 * B
    # THE DROP
    tr.add(t, say("drop", "en-us+Demonic", 100, .6), 1.2)
    t += 1.3
    for k in range(3): tr.add(t + k * .45, beep(.3), 1)
    t += 2.2
    tr.add(t, say("it is still cold in the middle", "en-us", 150), 1)
    t += 2.8
    for bar in range(8):
        drums(tr, t + bar * 4 * B, 1, B, "edm", gain=.8)
        for k in range(8):
            tr.add(t + (bar * 8 + k) * B / 2, beep(B / 2 * .6) * (1 if k % 2 == 0 else .5), .5)
            tr.add(t + (bar * 8 + k) * B / 2, saw(hz(m(bassline[k])), B / 2 * .8) * .4, .7)
        if bar in (3, 7): tr.add(t + bar * 4 * B + 2 * B, say("thirty more seconds", "en-us+Storm", 200), .8)
    t += 32 * B
    tr.add(t, say("ow. hot. ow.", "en-us", 160), 1)
    tr.render("microwave", clip=0.8)

def lego():
    """An 80s power ballad about a toy brick."""
    bpm = 70; B = 60 / bpm
    tr = Track(95)
    prog = [(m("D2"), [m("D4"), m("F#4"), m("A4")]), (m("B1"), [m("B3"), m("D4"), m("F#4")]),
            (m("G2"), [m("G3"), m("B3"), m("D4")]), (m("A2"), [m("A3"), m("C#4"), m("E4")])]
    synth = lambda f, d: (saw(f, d, .3, .5) + saw(f * 1.006, d, .3, .5)) * .5
    t = 0.0
    chords_loop(tr, t, prog, 1, B, inst=synth, gain=.4)
    t += 16 * B
    verse = [
        (["I", "was", "walking", "in", "the", "dark", "tonight"], ["F#4", "F#4", "A4", "A4", "B4", "A4", "F#4"]),
        (["barefoot", "and", "feeling", "all", "right"], ["E4", "E4", "F#4", "E4", "D4"]),
        (["then", "my", "foot", "found", "something", "small"], ["F#4", "A4", "D5", "C#5", "B4", "A4"]),
        (["and", "now", "I", "cannot", "walk", "at", "all"], ["A4", "B4", "A4", "F#4", "E4", "E4", "D4"]),
    ]
    drums(tr, t, 8, B, "ballad", gain=.7)
    chords_loop(tr, t, prog * 2, 1, B, inst=synth, gain=.4)
    for i, (words, notes) in enumerate(verse * 2):
        sing_line(tr, t + i * 4 * B, words, [(m(n), 3.5 / len(words)) for n in notes], B, "en-us+m1", 110, wobble=.3)
    t += 32 * B
    # chorus: just screaming
    drums(tr, t, 4, B, "ballad", gain=.9)
    chords_loop(tr, t, prog, 1, B, inst=synth, gain=.5)
    for k in range(4):
        tr.add(t + k * 4 * B, sing("aaaaaaaaah", m("A4") + k * 2, "en-us+m1", 60, .4), 1.2)
        tr.add(t + k * 4 * B + 2.5 * B, sing("lego", m("D5"), "en-us+f2", 100, .6), .9)
    t += 16 * B
    # guitar solo (it's a kazoo through a distortion pedal)
    drums(tr, t, 4, B, "ballad", gain=.8)
    chords_loop(tr, t, prog, 1, B, inst=synth, gain=.35)
    solo = ["D5", "F#5", "A5", "B5", "A5", "F#5", "E5", "D5", "C#5", "E5", "A5", "G#5", "A5", "B5", "D6", "C#6"]
    for k, n in enumerate(solo):
        tr.add(t + k * B, np.tanh(5 * kazoo(hz(m(n) + rng.uniform(-.5, .5)), B)) * .5, .6)
    t += 16 * B
    tr.add(t, say("why do they make the corners so pointy", "en-us+m1", 130), 1.1)
    tr.add(t + 3.5, sing("whyyyy", m("A5"), "en-us+m1", 50, .5), 1.1)
    tr.add(t + 3.5, chord(synth, [m("D4"), m("F#4"), m("A4"), m("D5")], 5), .5)
    tr.render("lego")

def aux():
    """A child has the aux cord. The beat drifts out of time with itself."""
    bpm = 88; B = 60 / bpm
    tr = Track(70)
    tr.add(0, say("mom said it is my turn on the aux", "en-us+f4", 170, 1.35), 1)
    t = 2.6
    for bar in range(16):
        drift = bar * 0.013  # the hi-hat is on a different song by the end
        for q in range(8):
            tq = t + (bar * 8 + q) * B / 2
            if q in (0, 3, 5): tr.add(tq, kick(), .8)
            if q in (2, 6): tr.add(tq, snare(), .6)
            tr.add(tq + drift, hat(), .4)
            if q == 7 and bar % 4 == 3: tr.add(tq, cowbell(), .5)
    bars = [
        "yo yo yo it is my turn",
        "mom said so so you gotta learn",
        "this beat is fire like actually",
        "please do not skip this it is my song",
        "I got a bike and it is blue",
        "my dog is named chicken that is true",
        "I can do a cartwheel kinda",
        "can we get chicken nuggets for dinner",
        "skrrt skrrt",
        "that was the car noise",
    ]
    for i, line in enumerate(bars):
        tr.add(t + i * 4 * B + rng.uniform(0, .3), say(line, "en-us+f4", 180, 1.35), 1.1)
    tr.add(t + 2 * 4 * B + 2.2, airhorn(.5), .4)
    tr.add(t + 6 * 4 * B + 2.2, airhorn(.5), .4)
    t += 16 * 4 * B
    tr.add(t, say("mom he skipped it", "en-us+f4", 170, 1.35), 1)
    tr.render("aux")

def wifi():
    """Lounge jazz. Grandma reads the wifi password."""
    bpm = 72; B = 60 / bpm
    tr = Track(80)
    prog = [(m("D2"), [m("C4"), m("F4"), m("A4"), m("E5")]), (m("G2"), [m("B3"), m("F4"), m("A4"), m("E5")]),
            (m("C2"), [m("B3"), m("E4"), m("G4"), m("D5")]), (m("A1"), [m("C#4"), m("G4"), m("B4"), m("E5")])]
    ep = lambda f, d: (sine(f, d, .005, .6) + .3 * sine(f * 2, d, .005, .3)) * np.exp(-tt(d) * 1.2)
    t = 0.0
    lines = [
        "okay sweetie, the password.",
        "it's on the back of the box.",
        "capital B.",
        "no wait. lowercase.",
        "it's a b like boy. or is that a d.",
        "seven. seven. four. or is that a one.",
        "hold on I need my other glasses.",
        "okay. capital everything.",
        "did that work?",
        "well try turning it off and on.",
        "not the computer. the house.",
        "I love you. call your mother.",
    ]
    end = len(lines) * 4 * B + 8 * B
    for k in range(int(end / (16 * B)) + 1):
        chords_loop(tr, k * 16 * B, prog, 1, B, inst=ep, gain=.5, bass_gain=.35)
        for b in range(16):
            tr.add(k * 16 * B + b * B, hat(.12) * .6, .5)
    for i, line in enumerate(lines):
        tr.add(4 * B + i * 4 * B, say(line, "en-us+grandma", 125), 1.2)
    tr.render("wifi")

def jingle():
    """The Evilify Premium jingle. Also used as an ad."""
    bpm = 132; B = 60 / bpm
    tr = Track(20)
    mel = [("ev", "C5", 1), ("il", "E5", 1), ("i", "G5", 1), ("fy", "C6", 2),
           ("pre", "A5", 1), ("mi", "G5", 1), ("um", "E5", 2)]
    t = 0.2
    tr.add(0, cowbell(), .6)
    chords_loop(tr, t, [(m("C3"), [m("C4"), m("E4"), m("G4")]), (m("F2"), [m("F4"), m("A4"), m("C5")])], 1, B, gain=.4)
    sing_line(tr, t, [w for w, _, _ in mel], [(m(n), d) for _, n, d in mel], B, "en-us+f2", 160, gain=1.1)
    tr.add(t + 8 * B, say("only costs your soul!", "en-us+announcer", 170), 1)
    tr.add(t + 8 * B + 2.0, say("skip unlimited ads! just kidding. you can't.", "en-us+announcer", 180), 1)
    tr.add(t + 8 * B + 5.0, say("evilify premium. terms and conditions are cursed.", "en-us+Demonic", 200), 1)
    tr.render("jingle")

def ads():
    lines = {
        "ad_silence": "this silence is brought to you by evilify premium. upgrade now for one soul per month. first month, also one soul.",
        "ad_pigeon": "did you know, every time you skip a song, a pigeon somewhere gets slightly confused. keep listening. think of the pigeons.",
        "ad_toomany": "you have listened to too many songs. that is enough songs. here is an advertisement about songs.",
        "ad_bread": "tired of your toaster leaving you? try evilify bread. it is just bread. we are not sure why we made it.",
    }
    for name, text in lines.items():
        tr = Track(14)
        tr.add(0, cowbell(), .5)
        tr.add(.4, say(text, "en-us+announcer", 165), 1)
        tr.add(.4, sine(hz(m("C3")), 1, .5, .5) * .1)
        tr.render(name)

if __name__ == "__main__":
    for fn in (oh_my_god, toaster, recorder_concert, microwave, lego, aux, wifi, jingle, ads):
        fn()
