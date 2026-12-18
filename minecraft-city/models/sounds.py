#!/usr/bin/env python3
"""Realm City car sounds, made in code (no recordings): the engine at nine speeds, on and off the throttle, plus
starting, stopping, doors, the horn, tyre squeal, crashes and the lock chirp.

The engine is built the way a real one sounds: a four-cylinder four-stroke fires twice per turn of the crank, so at
R rpm there are R/30 exhaust pulses a second. Each pulse rings the exhaust pipe (a few damped resonances), the
cylinders are slightly uneven (that's the burble), the timing wobbles a little, and under load there is intake roar
and more bite. The plugin plays the band nearest the engine's rpm and pitches it the rest of the way, overlapping
short pieces so the sound never stops.

    python3 sounds.py OUT_DIR        writes OUT_DIR/<name>.ogg and prints the sounds.json entries
Needs numpy and ffmpeg (with libvorbis).
"""
import json, os, subprocess, sys, tempfile, wave
import numpy as np

SR = 22050
# Engine types. Each has its own harmonic pattern (which engine orders lead), exhaust and body resonances
# (centre Hz, width Hz, gain, extra gain under load), and the numbers the plugin drives with (idle and red line rpm,
# pull and top-speed multipliers). fire = firing order: cylinders x 1/2 for a four-stroke.
ENGINES = {
    "i4": dict(name="1.6 four-cylinder", fire=2, half=0.05, odd=0.22, hp=90, lp=2800, rush=1.0, clatter=0.0,
               env=[(150, 80, 0.45, 0), (380, 180, 1.0, 0), (900, 350, 0.40, 0.30), (2000, 800, 0.10, 0.25)],
               idle=850, redline=6000, pull=1.0, top=1.0),
    "i3": dict(name="1.0 three-cylinder", fire=1.5, half=0.07, odd=0.18, hp=110, lp=3200, rush=0.8, clatter=0.0,
               env=[(200, 100, 0.45, 0), (520, 220, 1.0, 0), (1250, 420, 0.45, 0.30), (2600, 900, 0.10, 0.25)],
               idle=900, redline=6300, pull=0.8, top=0.88),
    "v8": dict(name="5.0 V8", fire=4, half=0.11, odd=0.30, hp=50, lp=2400, rush=1.2, clatter=0.0,
               env=[(85, 45, 0.70, 0), (230, 110, 1.0, 0), (560, 240, 0.50, 0.30), (1500, 600, 0.08, 0.25)],
               idle=700, redline=6500, pull=1.35, top=1.15),
    "diesel": dict(name="2.0 diesel", fire=2, half=0.04, odd=0.20, hp=70, lp=2200, rush=0.7, clatter=0.35,
                   env=[(120, 70, 0.60, 0), (300, 150, 1.0, 0), (700, 300, 0.35, 0.20), (1800, 700, 0.08, 0.10)],
                   idle=750, redline=4500, pull=1.1, top=0.85),
    "flat6": dict(name="3.0 flat-six", fire=3, half=0.03, odd=0.18, hp=100, lp=3600, rush=1.0, clatter=0.0,
                  env=[(180, 90, 0.35, 0), (460, 200, 1.0, 0), (1150, 420, 0.60, 0.30), (2700, 900, 0.25, 0.35)],
                  idle=900, redline=7500, pull=1.25, top=1.2),
}
DEFAULT_ENGINE = "i4"


def engine_bands(kind):
    """Nine rpm bands from just under idle to the red line, evenly spaced in pitch."""
    e = ENGINES[kind]
    lo, hi = e["idle"] * 0.95, e["redline"]
    return [int(round(lo * (hi / lo) ** (i / 8) / 10) * 10) for i in range(9)]


ENGINE_BANDS = engine_bands("i4")
PIECE = 0.6    # seconds per engine piece (rounded to whole engine cycles)
FADE = 0.06    # fade in and out at each end; the plugin overlaps pieces by this much
rng = np.random.default_rng(7)


def t(sec):
    return np.arange(int(sec * SR)) / SR


def damped(freq, decay, sec):
    x = t(sec)
    return np.sin(2 * np.pi * freq * x) * np.exp(-x / decay)


def band(sig, lo, hi):
    """Band-pass by masking the spectrum (soft edges)."""
    n = len(sig)
    f = np.fft.rfftfreq(n, 1 / SR)
    s = np.fft.rfft(sig)
    m = 1 / (1 + (lo / np.maximum(f, 1)) ** 4) * 1 / (1 + (f / hi) ** 4)
    return np.fft.irfft(s * m, n)


def noise(sec):
    return rng.standard_normal(int(sec * SR))


def norm(sig, peak=0.9):
    return sig / (np.max(np.abs(sig)) + 1e-9) * peak


def fades(sig, fin, fout):
    sig = sig.copy()
    a, b = int(fin * SR), int(fout * SR)
    if a:
        sig[:a] *= 0.5 - 0.5 * np.cos(np.linspace(0, np.pi, a))
    if b:
        sig[-b:] *= 0.5 + 0.5 * np.cos(np.linspace(0, np.pi, b))
    return sig


def _engine_env(f, load, e):
    """How loud each frequency comes out of the exhaust and body: a few broad resonances, more top end under load."""
    env = 0.04
    for fr, bw, g, gl in e["env"]:
        env = env + (g + gl * load) / (1 + ((f - fr) / bw) ** 2)
    hp = (f / e["hp"]) ** 4 / (1 + (f / e["hp"]) ** 4)  # little deep boom: it reads as rumble and buzz on speakers
    lp = 1 / (1 + (f / (e["lp"] + 1500 * load)) ** 4)
    return env * hp * lp


def _order_amp(h, e):
    """Strength of half-order h (h = 2 x engine order): the firing order and its multiples lead, other whole orders
    are quieter, half orders (the burble) quieter still; how much of each is what makes engines sound different."""
    hf = int(round(2 * e["fire"]))
    o = h / 2
    if h % hf == 0:
        return 1.0 / (h / hf) ** 0.85
    if h % 2 == 0:
        return e["odd"] / o ** 0.9
    return e["half"] / o ** 0.8


def _tone(phase, rpm, load, seed, e, hmax=160):
    """Harmonics of the engine. phase counts cycles of half the crank speed (one per two turns)."""
    r = np.random.default_rng(seed)
    out = np.zeros_like(phase)
    for h in range(1, hmax + 1):
        f = h * rpm / 120.0
        if np.min(f) > 5500:
            break
        amp = _order_amp(h, e) * _engine_env(f, load, e) * (f < 6000)
        out += amp * np.sin(2 * np.pi * h * phase + r.uniform(0, 2 * np.pi))
    return out


def _shaped_noise(n, lo, hi, r, periodic):
    """Band noise; periodic=True makes it loop seamlessly over its own length."""
    if periodic:
        spec = (r.standard_normal(n // 2 + 1) + 1j * r.standard_normal(n // 2 + 1))
        f = np.fft.rfftfreq(n, 1 / SR)
        m = 1 / (1 + (lo / np.maximum(f, 1)) ** 4) / (1 + (f / hi) ** 4)
        return norm(np.fft.irfft(spec * m, n), 1.0) * 0.3
    return band(r.standard_normal(n), lo, hi) / 3


def _rms(x):
    return x / (np.sqrt(np.mean(x ** 2)) + 1e-9)


def _engine_mix(phase, rpm, load, seed, periodic, e):
    n = len(phase)
    r = np.random.default_rng(seed + 7)
    hf = 2 * e["fire"]
    tone = _rms(_tone(phase, rpm, load, seed, e))
    rate = np.mean(rpm) / e["redline"]
    # exhaust rush that breathes with each firing (gentle, so it never turns into separate puffs)
    fire = 1 + 0.35 * np.sin(2 * np.pi * hf * phase)
    rush = _rms(_shaped_noise(n, 180, 1400 + 1200 * load, r, periodic) * fire)
    mech = _rms(_shaped_noise(n, 2200, 6000, r, periodic))
    sig = tone + rush * (0.10 + 0.22 * load) * (0.5 + rate) * e["rush"] + mech * 0.04 * (0.3 + rate)
    if e["clatter"]:  # diesel knock: a short high tick at every firing
        frac = np.mod(phase * hf, 1.0)
        tick = np.exp(-frac / 0.07)
        sig = sig + _rms(_shaped_noise(n, 1500, 5000, r, periodic) * tick) * e["clatter"] * (1.2 - 0.5 * rate)
    sig = np.tanh(sig / (np.max(np.abs(sig)) + 1e-9) * 1.3) / np.tanh(1.3)  # soft, warm limit
    # louder at higher revs and under load, so pitch-shifted pieces keep a natural loudness
    level = (0.45 + 0.4 * rate) * (0.75 + 0.25 * load)
    return sig / (np.max(np.abs(sig)) + 1e-9) * level


def engine(rpm_curve, load, sec, seed=1, kind=DEFAULT_ENGINE):
    """An engine whose rpm follows rpm_curve(time array), load 0..1 (0 = off the throttle). For start and stop."""
    x = np.arange(int(sec * SR)) / SR
    rpm = np.maximum(rpm_curve(x), 1.0)
    phase = np.cumsum(rpm / 120.0) / SR
    return _engine_mix(phase, rpm, load, seed, False, ENGINES[kind])


def piece_cycles(rpm):
    """Whole engine cycles (two crank turns each) in one piece at this rpm."""
    return max(1, int(PIECE * rpm / 120.0 + 0.5))


def piece_seconds(rpm):
    return int(round(piece_cycles(rpm) / (rpm / 120.0) * SR)) / SR


def engine_piece(rpm, load, seed, kind=DEFAULT_ENGINE):
    """One engine piece at a steady rpm that loops seamlessly: its length holds a whole number of engine cycles,
    and its noise repeats over the same length, so back-to-back pieces join without a clash. Short fades let the
    plugin overlap them by FADE seconds."""
    cycles = piece_cycles(rpm)
    n = int(round(piece_seconds(rpm) * SR))
    phase = np.arange(n) * cycles / n  # exactly `cycles` cycles over n samples
    sig = _engine_mix(phase, np.full(n, cycles / n * SR * 120.0), load, seed, True, ENGINES[kind])
    return fades(sig, FADE, FADE)


def throb(sig, rpm, fire=2):
    """How much the loudness pulses at the firing rate (and a quarter, half and double it), relative to the average
    loudness. High values sound like separate puffs; a running engine should be a steady hum."""
    env = np.abs(sig[len(sig) // 6: -len(sig) // 6])
    n = len(env)
    win = np.hanning(n)
    e = np.abs(np.fft.rfft(env * win)) / (np.sum(win) / 2)
    f = np.fft.rfftfreq(n, 1 / SR)
    return sum(e[np.argmin(np.abs(f - k * fire * rpm / 60))] for k in (0.25, 0.5, 1, 2)) / np.mean(env)


def steady_piece(rpm, load, kind=DEFAULT_ENGINE, tries=8):
    """The engine piece whose (random) harmonic phases give the steadiest hum."""
    fire = ENGINES[kind]["fire"]
    return min((engine_piece(rpm, load, 100 + k, kind) for k in range(tries)), key=lambda p: throb(p, rpm, fire))


def engine_catalog():
    """What the plugin needs to know about each engine: names, how it drives, its bands and piece lengths."""
    out = {}
    for kind, e in ENGINES.items():
        bands = engine_bands(kind)
        out[kind] = {"name": e["name"], "idle": e["idle"], "redline": e["redline"], "pull": e["pull"], "top": e["top"],
                     "bands": bands, "pieces": [piece_seconds(b) for b in bands]}
    return out


def start():
    crank = t(0.75)
    # starter motor whine and the engine being turned over (about 220 rpm, a puff each compression)
    motor = np.sin(2 * np.pi * (310 + 30 * crank) * crank) * 0.12 + band(noise(0.75), 800, 3000) * 0.04
    comp = np.zeros_like(crank)
    for k in range(5):
        j = int(k / 7.3 * SR)
        d = damped(65, 0.035, 0.12)
        comp[j:j + len(d)] += d[: len(comp) - j] * 0.5
    cranking = (motor + comp) * np.minimum(1, crank / 0.05)
    # catches: revs flare to 1600 then settle to idle
    catch = engine(lambda x: 800 + 800 * np.exp(-((x - 0.25) / 0.18) ** 2) * (x > 0.05) + 600 * np.exp(-x / 0.08), 0.6, 1.1, 3)
    catch = fades(catch, 0.03, 0.25)
    out = np.zeros(int(1.75 * SR))
    out[: len(cranking)] += cranking * 0.8
    j = int(0.65 * SR)
    out[j:j + len(catch)] += catch[: len(out) - j]
    return norm(out)


def stop():
    sig = engine(lambda x: np.maximum(800 * (1 - x / 0.55), 120), 0.1, 0.7, 5)
    sig *= np.clip(1 - t(0.7) / 0.7, 0, 1) ** 1.5
    shudder = damped(45, 0.08, 0.7) * 0.4
    j = int(0.5 * SR)
    sig[j:] += shudder[: len(sig) - j]
    return norm(fades(sig, 0.01, 0.1), 0.8)


def click(sec=0.01, lo=1500, hi=7000):
    return band(noise(sec), lo, hi) * np.exp(-t(sec) / 0.0015)


def door_open():
    out = np.zeros(int(0.35 * SR))
    c = click(0.02)
    out[: len(c)] += c * 0.8
    thump = damped(110, 0.03, 0.15) * 0.4 + band(noise(0.15), 150, 900) * np.exp(-t(0.15) / 0.02) * 0.2
    j = int(0.03 * SR)
    out[j:j + len(thump)] += thump
    creak = np.sin(2 * np.pi * (520 + 80 * np.sin(2 * np.pi * 9 * t(0.2))) * t(0.2)) * 0.05 * np.exp(-t(0.2) / 0.1)
    j = int(0.1 * SR)
    out[j:j + len(creak)] += creak
    return norm(out, 0.8)


def door_close():
    n = 0.5
    body = damped(62, 0.07, n) * 1.0 + damped(140, 0.03, n) * 0.6 + damped(330, 0.012, n) * 0.3
    hit = band(noise(n), 100, 2500) * np.exp(-t(n) / 0.012) * 0.6
    out = body + hit
    c = click(0.02, 2000, 8000)
    j = int(0.008 * SR)
    out[j:j + len(c)] += c * 0.5
    rattle = band(noise(n), 1500, 5000) * np.exp(-t(n) / 0.05) * 0.06
    return norm(out + rattle)


def horn():
    x = t(0.55)
    sig = np.zeros_like(x)
    for f in (415, 495):  # two notes a third apart, like most car horns
        ph = 2 * np.pi * f * x
        sig += np.tanh(3 * np.sin(ph))  # a buzzy, nearly square tone
    sig = band(sig, 300, 3500)
    return norm(fades(sig, 0.01, 0.04), 0.85)


def skid():
    x = t(0.9)
    wob = 1 + 0.06 * np.sin(2 * np.pi * 7 * x) + 0.03 * np.sin(2 * np.pi * 13 * x)
    tone = np.sin(2 * np.pi * np.cumsum(1250 * wob) / SR) * 0.4
    sig = tone * (0.6 + 0.4 * band(noise(0.9), 1, 30) / 3) + band(noise(0.9), 900, 2600) * 0.35
    return norm(fades(sig, 0.05, 0.3), 0.75)


def crash():
    n = 1.0
    sig = band(noise(n), 80, 6000) * np.exp(-t(n) / 0.08)
    for f, d, a in ((173, 0.25, 0.4), (411, 0.18, 0.3), (697, 0.12, 0.25), (1290, 0.08, 0.2), (2210, 0.05, 0.15)):
        sig += damped(f, d, n) * a  # bent metal rings at uneven pitches
    for k in range(6):  # bits falling off
        j = int((0.15 + rng.random() * 0.6) * SR)
        c = click(0.03, 1500, 7000) * (0.4 * rng.random())
        sig[j:j + len(c)] += c[: len(sig) - j]
    return norm(sig)


def lock():
    out = np.zeros(int(0.45 * SR))
    for k in range(2):
        b = np.sin(2 * np.pi * 2900 * t(0.06)) * 0.5
        j = int(k * 0.12 * SR)
        out[j:j + len(b)] += fades(b, 0.005, 0.01)
    th = damped(150, 0.02, 0.1) * 0.6
    j = int(0.3 * SR)
    out[j:j + len(th)] += th
    return norm(out, 0.7)


# ------------------------------------------------------------------------------------------------ police

def shot(crack_ms, thump_hz, tail, bright):
    """A gunshot: a sharp crack, a low thump and the echo off the buildings."""
    n = tail + 0.1
    crack = band(noise(n), 900, 9000) * np.exp(-t(n) / (crack_ms / 1000)) * bright
    thump = damped(thump_hz, 0.05, n) * 0.9 + damped(thump_hz * 2.3, 0.02, n) * 0.4
    echo = band(noise(n), 200, 3000) * np.exp(-t(n) / (tail / 3)) * 0.25
    d = int(0.06 * SR)
    echo[:d] *= np.linspace(0, 1, d)
    return norm(crack + thump + echo, 0.95)


def taser():
    x = t(0.7)
    buzz = np.sign(np.sin(2 * np.pi * 80 * x)) * 0.3 + np.sin(2 * np.pi * 160 * x) * 0.2
    crackle = band(noise(0.7), 2000, 8000) * (rng.random(len(x)) < 0.02) * 3
    sig = (buzz + crackle) * (0.7 + 0.3 * np.sin(2 * np.pi * 11 * x))
    c = click(0.02, 1500, 7000)
    sig[: len(c)] += c * 1.5
    return norm(fades(sig, 0.005, 0.08), 0.8)


def reload():
    out = np.zeros(int(0.7 * SR))
    for at, lo, hi, a in ((0.0, 1200, 6000, 0.6), (0.05, 300, 2500, 0.4), (0.38, 1500, 7000, 0.8), (0.42, 250, 2000, 0.5), (0.58, 2000, 8000, 0.7)):
        c = band(noise(0.04), lo, hi) * np.exp(-t(0.04) / 0.006) * a
        j = int(at * SR)
        out[j:j + len(c)] += c
    return norm(out, 0.8)


def empty():
    c = band(noise(0.05), 1500, 7000) * np.exp(-t(0.05) / 0.004)
    return norm(c + damped(1900, 0.01, 0.05) * 0.2, 0.6)


def cuffs():
    out = np.zeros(int(0.6 * SR))
    for k in range(7):
        c = band(noise(0.02), 2500, 9000) * np.exp(-t(0.02) / 0.002) * (0.5 + 0.1 * k)
        j = int((0.02 + k * 0.035) * SR)
        out[j:j + len(c)] += c
    m = damped(2400, 0.06, 0.3) * 0.15
    j = int(0.27 * SR)
    out[j:j + len(m)] += m
    return norm(out, 0.7)


def siren(freq_curve, sec):
    """A siren tone following freq_curve(x) (Hz over time): a bright square-ish wave through a horn speaker."""
    x = t(sec)
    f = freq_curve(x)
    ph = 2 * np.pi * np.cumsum(f) / SR
    sig = np.tanh(2.5 * np.sin(ph)) * 0.6 + np.sin(2 * ph) * 0.15
    return norm(band(sig, 350, 4000), 0.8)


def tyre():
    n = 0.6
    pop = band(noise(n), 200, 6000) * np.exp(-t(n) / 0.02)
    hiss = band(noise(n), 2000, 9000) * np.exp(-t(n) / 0.25) * 0.3
    return norm(pop + damped(90, 0.06, n) * 0.6 + hiss, 0.9)


def bus_door(closing):
    # Pneumatic valve, air venting, then a rubber stop or the heavier latch.
    x = t(.76)
    hiss = band(noise(.76), 1400 if closing else 2200, 6900)
    vent = np.exp(-x / (.32 if closing else .19))
    out = fades(norm(hiss, .65) * vent, .015, .12)
    out += .19 * damped(205, .035, .76)
    j = int((.51 if closing else .4) * SR)
    out[j:] += (.53 if closing else .23) * damped(88, .05, .4)[:len(out)-j]
    out[j:j+int(.08*SR)] += .14 * damped(350, .02, .08)
    return fades(out, .003, .025)


def stop_chime():
    out = np.zeros(int(1.04 * SR))
    for at, note in ((0, 659), (.21, 880)):
        tone = damped(note, .19, .8) + .14 * damped(note*2, .09, .8)
        j = int(at * SR)
        out[j:j+len(tone)] += fades(tone, .009, .08)
    return norm(out, .44)


def cue(notes, decay, peak):
    """A rounded attack and a faster fading octave above each bell tone."""
    length = int(decay*5*SR)
    out = np.zeros(int(notes[-1][0]*SR) + length)
    for at, hz in notes:
        j = int(at*SR)
        x = np.arange(length)/SR
        phase = 2*np.pi*hz*x
        sig = np.sin(phase)*np.exp(-x/decay) + .18*np.sin(2*phase)*np.exp(-3*x/decay)
        out[j:j+length] += fades(sig, .012, .045)
    return norm(out, peak), 8


def ticket_printer():
    """Two short roller feeds and a spring-loaded cutter."""
    out = np.zeros(int(.72*SR))
    for at, duration, speed in ((0, .24, 86), (.29, .19, 102)):
        x = t(duration)
        phase = 2*np.pi*speed*(x - .008*(1-np.exp(-x/.008)))
        rasp = norm(band(noise(duration), 1400, 6200)) * (.55 + .45*np.cos(phase))
        motor = .12*np.sin(phase*4) + .05*np.sin(phase*8)
        j = int(at*SR)
        out[j:j+len(x)] += fades(rasp + motor, .012, .022)
    cut = band(noise(.16), 850, 6800)*np.exp(-t(.16)/.017)
    out[-len(cut):] += fades(norm(cut) + .48*damped(215, .029, .16), .002, .03)
    return norm(out, .58)


def sounds():
    """name -> (signal, attenuation distance in blocks)."""
    s = {}
    for kind in ENGINES:
        for i, rpm in enumerate(engine_bands(kind)):
            s[f"car.engine.{kind}.on{i}"] = (steady_piece(rpm, 1.0, kind), 40)
            s[f"car.engine.{kind}.off{i}"] = (steady_piece(rpm, 0.15, kind), 28)
    s.update({"car.start": (start(), 32), "car.stop": (stop(), 24), "car.door_open": (door_open(), 16),
              "car.door_close": (door_close(), 20), "car.horn": (horn(), 64), "car.skid": (skid(), 40),
              "car.crash": (crash(), 40), "car.lock": (lock(), 20)})
    # the wail rises and falls once in 2 s, the yelp eight times as fast, the two-tone swaps every half second:
    # each piece is one whole cycle, so the plugin can play them back to back
    s.update({"gun.pistol": (shot(6, 140, 0.6, 1.0), 96), "gun.carbine": (shot(4, 110, 0.9, 1.3), 128),
              "gun.taser": (taser(), 16), "gun.reload": (reload(), 12), "gun.empty": (empty(), 10),
              "police.cuffs": (cuffs(), 12), "car.tyre": (tyre(), 48),
              "siren.wail": (siren(lambda x: 650 + 650 * (0.5 - 0.5 * np.cos(2 * np.pi * x / 2.0)), 2.0), 96),
              "siren.yelp": (siren(lambda x: 700 + 700 * (0.5 - 0.5 * np.cos(2 * np.pi * x / 0.25)), 1.0), 96),
              "siren.hilo": (siren(lambda x: np.where((x % 1.0) < 0.5, 960.0, 770.0), 1.0), 96)})
    bell = damped(1047, .21, .94) + .37*damped(2681, .10, .94) + .14*damped(3910, .045, .94)
    s.update({"bus.door_open": (bus_door(False), 16), "bus.door_close": (bus_door(True), 16),
              "bus.bell": (fades(norm(bell, .62), .003, .08), 12), "bus.next_stop": (stop_chime(), 12)})
    s.update({"autopilot.on": cue([(0, 494), (.12, 740)], .13, .43),
              "autopilot.off": cue([(0, 988), (.14, 622), (.29, 622)], .066, .57),
              "autopilot.arrive": cue([(0, 740), (.14, 988), (.35, 1175)], .21, .42),
              "gps.turn": cue([(0, 831)], .085, .25)})
    s["police.ticket"] = (ticket_printer(), 8)
    s["insurance.claim"] = cue([(0, 523.25), (.09, 659.25), (.22, 1046.5)], .102, .42)
    # Two pulls of cloth, a spring injector, a low double pulse and a rising recovery chord.
    x = t(.55)
    rub = band(noise(.55), 780, 5700) * (.7 + .3*np.cos(2*np.pi*42*x))
    s["medical.bandage"] = (norm(rub*(np.exp(-((x-.12)/.065)**2) + .7*np.exp(-((x-.38)/.085)**2)), .43), 8)
    hiss = fades(band(noise(.3), 2400, 7500), .025, .18)
    s["medical.inject"] = (norm(hiss + damped(1380, .011, .3) + .6*damped(415, .027, .3), .5), 8)
    beat = fades(damped(78, .079, .44) + .45*damped(148, .04, .44), .012, .06)
    delay = int(.21*SR)
    s["medical.down"] = (norm(np.pad(beat, (0, delay)) + .66*np.pad(beat, (delay, 0)), .8), 12)
    s["medical.revive"] = cue([(0, 392), (.14, 587.33), (.27, 783.99), (.28, 987.77)], .135, .44)
    return s


def write(out_dir):
    """Writes the .ogg files, returns the sounds.json content for namespace realmcity."""
    os.makedirs(out_dir, exist_ok=True)
    entries = {}
    with tempfile.TemporaryDirectory() as tmp:
        for name, (sig, dist) in sounds().items():
            fname = name.replace(".", "_")
            wav = os.path.join(tmp, fname + ".wav")
            with wave.open(wav, "wb") as w:
                w.setnchannels(1)
                w.setsampwidth(2)
                w.setframerate(SR)
                w.writeframes((np.clip(sig, -1, 1) * 32000).astype("<i2").tobytes())
            ogg = os.path.join(out_dir, fname + ".ogg")
            subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", wav, "-c:a", "libvorbis", "-q:a", "4",
                            "-ac", "1", ogg], check=True)
            entries[name] = {"subtitle": "subtitles.realmcity." + name,
                             "sounds": [{"name": f"realmcity:car/{fname}", "attenuation_distance": dist}]}
    return entries


if __name__ == "__main__":
    print(json.dumps(write(sys.argv[1]), indent=1))
