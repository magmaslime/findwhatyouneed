#!/usr/bin/env python3
"""
Synthesizes every sound effect in the app from scratch (no recorded audio),
then encodes them to Ogg Vorbis in app/src/main/res/raw/.

usage: make_sounds.py [OUT_DIR]     (needs numpy, scipy and ffmpeg)
"""
import os
import subprocess
import sys
import tempfile
import wave

import numpy as np
from scipy.signal import butter, lfilter, sosfilt

SR = 44100
rng = np.random.default_rng(7)


# ---------------------------------------------------------------- building blocks

def secs(d):
    return np.arange(int(SR * d)) / SR


def silence(d):
    return np.zeros(int(SR * d))


def noise(d):
    return rng.uniform(-1.0, 1.0, int(SR * d))


def env(n, attack=0.004, release=0.02):
    e = np.ones(n)
    a = min(n // 2, max(1, int(SR * attack)))
    r = min(n // 2, max(1, int(SR * release)))
    e[:a] *= np.linspace(0, 1, a)
    e[-r:] *= np.linspace(1, 0, r)
    return e


def decay(d, tau, attack=0.002):
    t = secs(d)
    return np.exp(-t / tau) * env(len(t), attack, 0.005)


def lowpass(x, fc, order=2):
    return sosfilt(butter(order, fc, "low", fs=SR, output="sos"), x)


def highpass(x, fc, order=2):
    return sosfilt(butter(order, fc, "high", fs=SR, output="sos"), x)


def bandpass(x, lo, hi, order=2):
    return sosfilt(butter(order, [lo, hi], "band", fs=SR, output="sos"), x)


def sweep_lowpass(x, cutoffs):
    """One-pole low-pass whose cutoff changes every sample (for wah and swoosh)."""
    a = 1.0 - np.exp(-2 * np.pi * np.asarray(cutoffs) / SR)
    y = np.empty_like(x)
    acc = 0.0
    for i in range(len(x)):
        acc += a[i] * (x[i] - acc)
        y[i] = acc
    return y


def osc(freqs, harmonics=((1, 1.0),)):
    """Oscillator following a per-sample frequency curve, with chosen harmonics."""
    phase = 2 * np.pi * np.cumsum(freqs) / SR
    out = np.zeros(len(freqs))
    for k, amp in harmonics:
        out += amp * np.sin(k * phase)
    return out


def mix(length, *parts):
    """parts: (start_seconds, signal, gain)"""
    out = np.zeros(int(SR * length))
    for start, sig, gain in parts:
        s = int(SR * start)
        e = min(len(out), s + len(sig))
        out[s:e] += gain * sig[: e - s]
    return out


def echo(x, delays_gains):
    out = x.copy()
    for d, g in delays_gains:
        s = int(SR * d)
        out[s:] += g * x[: len(x) - s]
    return out


BRASS = tuple((k, 1.0 / k) for k in range(1, 13))


# ---------------------------------------------------------------- the sounds

def lock_ping():
    """Sonar ping when the needle lines up with where you face."""
    d = 0.7
    t = secs(d)
    tone = np.sin(2 * np.pi * 1400 * t) + 0.3 * np.sin(2 * np.pi * 2800 * t) + 0.08 * np.sin(2 * np.pi * 4200 * t)
    ping = tone * decay(d, 0.09)
    return echo(ping, [(0.12, 0.35), (0.24, 0.13)])


def fanfare():
    """Treasure found: brassy arpeggio up to a held chord, plus coin sparkles."""
    notes = [(392.0, 0.11), (523.25, 0.11), (659.25, 0.11), (783.99, 0.85)]
    parts = []
    start = 0.0
    for f, d in notes:
        t = secs(d)
        vib = 1 + (0.006 * np.sin(2 * np.pi * 5.5 * t) if d > 0.5 else 0)
        sig = lowpass(osc(np.full(len(t), f) * vib, BRASS), 3200)
        parts.append((start, sig * env(len(t), 0.012, 0.08 if d > 0.5 else 0.02), 0.5))
        start += d
    chord_start = start - notes[-1][1]
    for f in (523.25, 659.25):
        t = secs(0.85)
        parts.append((chord_start, lowpass(osc(np.full(len(t), f), BRASS), 2500) * env(len(t), 0.02, 0.08), 0.25))
    for _ in range(14):
        f = rng.uniform(2600, 5200)
        t = secs(0.09)
        blip = np.sin(2 * np.pi * f * t) * decay(0.09, 0.022)
        parts.append((rng.uniform(chord_start, chord_start + 0.75), blip, 0.12))
    return mix(1.35, *parts)


def ratchet_spin():
    """Needle spinning: ratchet clicks slowing down, over a soft whoosh."""
    d = 1.0
    parts = []
    t = 0.0
    gap = 0.016
    while t < 0.9:
        snap = highpass(noise(0.004), 2500) * decay(0.004, 0.0012)
        ring = 0.6 * np.sin(2 * np.pi * 3300 * secs(0.006)) * decay(0.006, 0.0015)
        click = mix(0.006, (0.0, snap, 1.0), (0.0, ring, 1.0))
        parts.append((t, click, 0.9 - 0.6 * t))
        t += gap
        gap *= 1.07
    whoosh = lowpass(noise(d), 900) * np.sin(np.pi * secs(d) / d) ** 2
    parts.append((0.0, whoosh, 0.25))
    return mix(d, *parts)


def swoosh():
    """Reveal: a quick swoosh."""
    d = 0.38
    t = secs(d)
    shape = np.sin(np.pi * t / d) ** 2
    cut = 300 + 3200 * np.sin(np.pi * t / d) ** 1.5
    airy = sweep_lowpass(sweep_lowpass(highpass(noise(d), 250), cut), cut)
    return airy * shape


def bottle_pop():
    """Beer: cap pops off, then fizz."""
    pt = secs(0.05)
    pop = osc(np.linspace(900, 170, len(pt))) * decay(0.05, 0.016)
    click = highpass(noise(0.004), 3000) * decay(0.004, 0.001)
    fd = 1.0
    crackle = (rng.random(int(SR * fd)) < 0.012) * rng.uniform(0.4, 1.0, int(SR * fd))
    crackle = lowpass(crackle, 6000)
    fizz = highpass(noise(fd), 3500) * 0.35 + highpass(crackle, 2000) * 2.5
    fizz *= np.exp(-secs(fd) / 0.38) * env(len(fizz), 0.03, 0.1)
    return mix(1.1, (0.0, click, 0.6), (0.0, pop, 1.0), (0.03, fizz, 0.55))


def lighter():
    """Ciggies: flint wheel scrape, spark, then the flame catches."""
    sd = 0.09
    rough = np.abs(lowpass(noise(sd), 180)) * 4
    scrape = bandpass(noise(sd), 2000, 7000) * rough * env(int(SR * sd), 0.005, 0.02)
    spark = highpass(noise(0.003), 4000) * decay(0.003, 0.0008)
    fd = 0.75
    flutter = 1 + 0.25 * lowpass(noise(fd), 12) * 8
    flame = lowpass(noise(fd), 700) * flutter * env(int(SR * fd), 0.05, 0.25)
    return mix(0.95, (0.0, scrape, 0.8), (0.09, spark, 0.9), (0.1, flame, 1.6))


def both():
    a = bottle_pop()
    b = lighter()
    return mix(1.6, (0.0, a, 0.9), (0.55, b, 0.9))


def tick_tock():
    """Next spot: wooden tick-tock."""
    def knock(f):
        d = 0.06
        t = secs(d)
        body = (np.sin(2 * np.pi * f * t) + 0.4 * np.sin(2 * np.pi * 2.3 * f * t)) * decay(d, 0.012)
        click = highpass(noise(0.003), 3000) * 0.5
        return mix(d, (0.0, body, 1.0), (0.0, click, 1.0))
    return mix(0.25, (0.0, knock(850), 0.9), (0.1, knock(620), 0.9))


def chime():
    """Target found: two bell notes going up."""
    def bell(f, d=0.9):
        t = secs(d)
        partials = [(1.0, 1.0, 0.35), (2.76, 0.4, 0.12), (5.4, 0.2, 0.05)]
        return sum(a * np.sin(2 * np.pi * f * r * t) * np.exp(-t / tau) for r, a, tau in partials) * env(len(t), 0.002, 0.02)
    return mix(1.0, (0.0, bell(1318.5), 0.6), (0.1, bell(1760.0), 0.6))


def sad_trombone():
    """Nothing nearby: wah wah wah wahhh."""
    notes = [(233.08, 0.36), (220.0, 0.36), (207.65, 0.36), (196.0, 1.25)]
    freqs = []
    cut = []
    gain = []
    for i, (f, d) in enumerate(notes):
        n = int(SR * d)
        t = secs(d)
        last = i == len(notes) - 1
        vib = 1 + (0.02 * np.sin(2 * np.pi * 5.0 * t) * np.clip((t - 0.25) / 0.3, 0, 1) if last else 0)
        freqs.append(np.full(n, f) * vib)
        # wah: the mute opens then closes on every note
        open_shape = np.sin(np.pi * np.clip(t / (0.55 if last else d), 0, 1)) ** 0.8
        cut.append(180 + 1300 * open_shape)
        g = env(n, 0.03, 0.06 if not last else 0.35)
        gain.append(g)
    f = np.concatenate(freqs)
    raw = osc(f, BRASS)
    c = np.concatenate(cut)
    return sweep_lowpass(sweep_lowpass(raw, c), c) * np.concatenate(gain)


def glug():
    """Drunk mode on: glug glug glug."""
    parts = []
    t = 0.0
    for i in range(5):
        d = rng.uniform(0.07, 0.11)
        f0 = rng.uniform(170, 260)
        n = int(SR * d)
        f = f0 * (1 + 0.9 * np.linspace(0, 1, n) ** 1.5)
        bubble = osc(f, ((1, 1.0), (2, 0.15))) * decay(d, d / 3, 0.004)
        parts.append((t, lowpass(bubble, 1500), 1.0 - 0.1 * i))
        t += rng.uniform(0.13, 0.2)
    return mix(t + 0.15, *parts)


def detector_beep():
    """Metal-detector beep that speeds up as you get close."""
    d = 0.07
    t = secs(d)
    tone = np.sin(2 * np.pi * 1750 * t) + 0.18 * np.sin(2 * np.pi * 5250 * t)
    return tone * env(len(t), 0.004, 0.02)


def ratchet_click():
    """Spin the bottle: one click each time the needle passes a mark."""
    snap = highpass(noise(0.004), 2200) * decay(0.004, 0.0012)
    ring = 0.7 * np.sin(2 * np.pi * 2600 * secs(0.012)) * decay(0.012, 0.003)
    return mix(0.014, (0.0, snap, 1.0), (0.0, ring, 1.0))


def charge_bugle():
    """Last call: the old cavalry 'charge!' bugle call."""
    notes = [(392.0, 0.13), (523.25, 0.13), (659.25, 0.13), (783.99, 0.32), (659.25, 0.13), (783.99, 0.75)]
    parts = []
    start = 0.0
    for f, d in notes:
        t = secs(d)
        vib = 1 + (0.008 * np.sin(2 * np.pi * 6 * t) if d > 0.5 else 0)
        sig = lowpass(osc(np.full(len(t), f) * vib, BRASS), 3500)
        parts.append((start, sig * env(len(t), 0.01, 0.05 if d < 0.5 else 0.12), 0.6))
        start += d + 0.015
    return mix(start + 0.05, *parts)


def ship_horn():
    """Home: a low ship's horn."""
    d = 1.4
    t = secs(d)
    wobble = 1 + 0.003 * np.sin(2 * np.pi * 3 * t)
    low = osc(np.full(len(t), 98.0) * wobble, BRASS)
    third = osc(np.full(len(t), 123.5) * wobble, BRASS)
    horn = lowpass(low + 0.7 * third, 900, order=4)
    return horn * env(len(t), 0.12, 0.35)


SOUNDS = {
    "sfx_click": ratchet_click,
    "sfx_lastcall": charge_bugle,
    "sfx_horn": ship_horn,
    "sfx_lock": lock_ping,
    "sfx_fanfare": fanfare,
    "sfx_spin": ratchet_spin,
    "sfx_reveal": swoosh,
    "sfx_beer": bottle_pop,
    "sfx_ciggies": lighter,
    "sfx_both": both,
    "sfx_tick": tick_tock,
    "sfx_chime": chime,
    "sfx_trombone": sad_trombone,
    "sfx_glug": glug,
    "sfx_beep": detector_beep,
}


def write_wav(path, x, peak=0.89):
    x = np.asarray(x, dtype=float)
    x = x - np.mean(x)
    x = x / (np.max(np.abs(x)) + 1e-9) * peak
    pcm = (x * 32767).astype("<i2")
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())


def main():
    out_dir = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/res/raw"
    os.makedirs(out_dir, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        for name, make in SOUNDS.items():
            wav = os.path.join(tmp, name + ".wav")
            write_wav(wav, make())
            ogg = os.path.join(out_dir, name + ".ogg")
            subprocess.run(
                ["ffmpeg", "-y", "-loglevel", "error", "-i", wav, "-c:a", "libvorbis", "-q:a", "5", ogg],
                check=True,
            )
            print(f"{name}: {os.path.getsize(ogg) // 1024} KB")


if __name__ == "__main__":
    main()
