#!/usr/bin/env python3
"""makes the game's sounds from scratch, so there is nothing to license.

usage: tools/make-sounds.py     (writes app/src/main/assets/audio/*.wav)
"""
import math
import os
import random
import struct
import wave

RATE = 48000
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "audio")


def write(name, samples):
    """Writes mono 16-bit samples, scaled so the loudest one sits a little below full scale."""
    peak = max(abs(s) for s in samples) or 1.0
    path = os.path.join(OUT, name)
    with wave.open(path, "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(RATE)
        out.writeframes(b"".join(struct.pack("<h", int(s / peak * 0.8 * 32767)) for s in samples))
    print(f"{name}: {len(samples) / RATE:.2f} s")


def bell(pitch=1568.0, seconds=1.8):
    """A small struck bell: a few partials that are not whole multiples, the high ones dying first."""
    partials = [  # (multiple of the pitch, loudness, seconds to fade to about a third)
        (1.0, 1.0, 0.55),
        (1.004, 0.5, 0.50),  # slightly off, so the note shimmers
        (2.76, 0.45, 0.28),
        (5.40, 0.22, 0.14),
        (8.93, 0.10, 0.07),
    ]
    noise = random.Random(7)
    samples = []
    for i in range(int(seconds * RATE)):
        t = i / RATE
        value = sum(a * math.exp(-t / fade) * math.sin(2 * math.pi * pitch * m * t) for m, a, fade in partials)
        value += 0.6 * noise.uniform(-1, 1) * math.exp(-t / 0.002)  # the knock of the strike
        value *= min(1.0, t / 0.001)  # no click at the very start
        samples.append(value)
    return samples


def clack(seed, pitch=1.0, seconds=0.07):
    """One domino hitting another: a burst of noise ringing briefly in a small hard block."""
    noise = random.Random(seed)
    rings = [(2300 * pitch, 1.0, 0.010), (3700 * pitch, 0.7, 0.007), (5600 * pitch, 0.4, 0.005), (420 * pitch, 0.5, 0.016)]
    samples = []
    for i in range(int(seconds * RATE)):
        t = i / RATE
        value = sum(a * math.exp(-t / fade) * math.sin(2 * math.pi * f * t) for f, a, fade in rings)
        value += 0.9 * noise.uniform(-1, 1) * math.exp(-t / 0.0025)
        value *= min(1.0, t / 0.0005)
        samples.append(value)
    return samples


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    write("bell.wav", bell())
    for n, pitch in enumerate((0.92, 1.0, 1.09), start=1):
        write(f"clack{n}.wav", clack(seed=n, pitch=pitch))
