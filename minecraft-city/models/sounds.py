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
ENGINE_BANDS = [800, 1100, 1500, 2000, 2600, 3300, 4100, 5000, 6000]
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


def _engine_env(f, load):
    """How loud each frequency comes out of the exhaust and body: a few broad resonances, more top end under load."""
    def peak(fr, bw, g):
        return g / (1 + ((f - fr) / bw) ** 2)
    env = (peak(150, 80, 0.45) + peak(380, 180, 1.0) + peak(900, 350, 0.40 + 0.30 * load)
           + peak(2000, 800, 0.10 + 0.25 * load) + 0.04)
    hp = (f / 90) ** 4 / (1 + (f / 90) ** 4)  # little below 90 Hz: deep boom reads as rumble and buzz on speakers
    lp = 1 / (1 + (f / (2800 + 1500 * load)) ** 4)
    return env * hp * lp


def _order_amp(h):
    """Strength of half-order h (h = 2 x engine order) for a smooth inline four: the firing order (2) and its
    multiples lead, other whole orders are quiet, half orders (the burble) are very quiet."""
    o = h / 2
    if h % 4 == 0:
        return 1.0 / (o / 2) ** 0.85
    if h % 2 == 0:
        return 0.22 / o ** 0.9
    return 0.05 / o ** 0.8


def _tone(phase, rpm, load, seed, hmax=160):
    """Harmonics of the engine. phase counts cycles of half the crank speed (one per two turns)."""
    r = np.random.default_rng(seed)
    out = np.zeros_like(phase)
    for h in range(1, hmax + 1):
        f = h * rpm / 120.0
        if np.min(f) > 5500:
            break
        amp = _order_amp(h) * _engine_env(f, load) * (f < 6000)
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


def _engine_mix(phase, rpm, load, seed, periodic):
    n = len(phase)
    r = np.random.default_rng(seed + 7)
    tone = _tone(phase, rpm, load, seed)
    tone /= np.sqrt(np.mean(tone ** 2)) + 1e-9
    rate = np.mean(rpm) / 6000
    # exhaust rush that breathes with each firing (gentle, so it never turns into separate puffs)
    fire = 1 + 0.35 * np.sin(2 * np.pi * 4 * phase)
    rush = _shaped_noise(n, 180, 1400 + 1200 * load, r, periodic) * fire
    rush /= np.sqrt(np.mean(rush ** 2)) + 1e-9
    mech = _shaped_noise(n, 2200, 6000, r, periodic)
    mech /= np.sqrt(np.mean(mech ** 2)) + 1e-9
    sig = tone + rush * (0.10 + 0.22 * load) * (0.5 + rate) + mech * 0.04 * (0.3 + rate)
    sig = np.tanh(sig / (np.max(np.abs(sig)) + 1e-9) * 1.3) / np.tanh(1.3)  # soft, warm limit
    # louder at higher revs and under load, so pitch-shifted pieces keep a natural loudness
    level = (0.45 + 0.4 * rate) * (0.75 + 0.25 * load)
    return sig / (np.max(np.abs(sig)) + 1e-9) * level


def engine(rpm_curve, load, sec, seed=1):
    """An engine whose rpm follows rpm_curve(time array), load 0..1 (0 = off the throttle). For start and stop."""
    x = np.arange(int(sec * SR)) / SR
    rpm = np.maximum(rpm_curve(x), 1.0)
    phase = np.cumsum(rpm / 120.0) / SR
    return _engine_mix(phase, rpm, load, seed, periodic=False)


def engine_piece(rpm, load, seed):
    """One engine piece at a steady rpm that loops seamlessly: its length holds a whole number of engine cycles,
    and its noise repeats over the same length, so back-to-back pieces join without a clash. Short fades let the
    plugin overlap them by FADE seconds."""
    half = rpm / 120.0
    cycles = max(1, int(PIECE * half + 0.5))  # the plugin works out the same length
    n = int(round(cycles / half * SR))
    phase = np.arange(n) * cycles / n  # exactly `cycles` cycles over n samples
    sig = _engine_mix(phase, np.full(n, cycles / n * SR * 120.0), load, seed, periodic=True)
    return fades(sig, FADE, FADE)


def throb(sig, rpm):
    """How much the loudness pulses at the firing rate (and half and double it), relative to the average loudness.
    High values sound like separate puffs; a running engine should be a steady hum."""
    env = np.abs(sig[len(sig) // 6: -len(sig) // 6])
    n = len(env)
    win = np.hanning(n)
    e = np.abs(np.fft.rfft(env * win)) / (np.sum(win) / 2)
    f = np.fft.rfftfreq(n, 1 / SR)
    return sum(e[np.argmin(np.abs(f - k * rpm / 30))] for k in (0.25, 0.5, 1, 2)) / np.mean(env)


def steady_piece(rpm, load, tries=12):
    """The engine piece whose (random) harmonic phases give the steadiest hum."""
    return min((engine_piece(rpm, load, 100 + k) for k in range(tries)), key=lambda p: throb(p, rpm))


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


def sounds():
    """name -> (signal, attenuation distance in blocks)."""
    s = {}
    for i, rpm in enumerate(ENGINE_BANDS):
        s[f"car.engine.on{i}"] = (steady_piece(rpm, 1.0), 40)
        s[f"car.engine.off{i}"] = (steady_piece(rpm, 0.15), 28)
    s.update({"car.start": (start(), 32), "car.stop": (stop(), 24), "car.door_open": (door_open(), 16),
              "car.door_close": (door_close(), 20), "car.horn": (horn(), 64), "car.skid": (skid(), 40),
              "car.crash": (crash(), 40), "car.lock": (lock(), 20)})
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
