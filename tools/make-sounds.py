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


def write(name, samples, push=1.0):
    """Writes mono 16-bit samples at nearly full scale.

    push above 1 squeezes the loud parts first, so the sound as a whole comes out louder than
    its highest peak alone would allow.
    """
    peak = max(abs(s) for s in samples) or 1.0
    shaped = [math.tanh(s / peak * push) for s in samples]
    peak = max(abs(s) for s in shaped) or 1.0
    path = os.path.join(OUT, name)
    with wave.open(path, "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(RATE)
        out.writeframes(b"".join(struct.pack("<h", int(s / peak * 0.97 * 32767)) for s in shaped))
    loudness = math.sqrt(sum((s / peak) ** 2 for s in shaped) / len(shaped))
    print(f"{name}: {len(samples) / RATE:.2f} s, average level {20 * math.log10(loudness):.1f} dB")


def bell(pitch=1568.0, seconds=1.8):
    """A small struck bell: a few partials that are not whole multiples, the high ones dying first."""
    partials = [  # (multiple of the pitch, loudness, seconds to fade to about a third)
        (0.5, 0.35, 0.60),  # a hum an octave down gives it body
        (1.0, 1.0, 0.60),
        (1.004, 0.5, 0.55),  # slightly off, so the note shimmers
        (2.76, 0.45, 0.30),
        (5.40, 0.22, 0.15),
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


def clack(seed, pitch=1.0, seconds=0.14):
    """One domino hitting another: a burst of noise ringing briefly in a small hard block.

    The first version was all over in a hundredth of a second and was hard to hear. This one
    rings a little longer and has more of the middle pitches the ear is most sensitive to.
    """
    noise = random.Random(seed)
    rings = [  # (pitch, loudness, seconds to fade to about a third)
        (1250 * pitch, 0.9, 0.028),
        (2300 * pitch, 1.0, 0.020),
        (3700 * pitch, 0.7, 0.013),
        (5600 * pitch, 0.35, 0.008),
        (430 * pitch, 0.6, 0.032),
    ]
    samples = []
    for i in range(int(seconds * RATE)):
        t = i / RATE
        value = sum(a * math.exp(-t / fade) * math.sin(2 * math.pi * f * t) for f, a, fade in rings)
        value += 1.0 * noise.uniform(-1, 1) * math.exp(-t / 0.004)
        value *= min(1.0, t / 0.0005)
        samples.append(value)
    return samples


def fanfare(seconds=1.6):
    """Four rising notes with a bell-like ring, for a challenge done: a chord climbing to its octave."""
    notes = [(784.0, 0.00), (988.0, 0.12), (1175.0, 0.24), (1568.0, 0.38)]  # G5 B5 D6 G6
    samples = []
    for i in range(int(seconds * RATE)):
        t = i / RATE
        value = 0.0
        for pitch, begins in notes:
            since = t - begins
            if since < 0:
                continue
            loud = math.exp(-since / 0.45) * min(1.0, since / 0.004)
            value += loud * (math.sin(2 * math.pi * pitch * since) + 0.35 * math.sin(2 * math.pi * pitch * 2.0 * since) + 0.15 * math.sin(2 * math.pi * pitch * 3.01 * since))
        samples.append(value)
    return samples


def roll(seconds=2.0):
    """A wooden ball rolling down a wooden chute, made to loop without a seam.

    A low rumble (noise through two gentle low-pass filters), the hollow note of the board
    under it, and a soft tick as the ball turns over the grain. Every repeating part fits a
    whole number of times into the loop, and the noise is taken from the middle of a longer run
    and cross-faded at the join.
    """
    noise = random.Random(11)
    count = int(seconds * RATE)
    raw = [noise.uniform(-1, 1) for _ in range(3 * count)]
    smooth = 0.0
    smoother = 0.0
    filtered = []
    for x in raw:
        smooth += 0.06 * (x - smooth)  # about 450 Hz
        smoother += 0.06 * (smooth - smoother)
        filtered.append(smoother)
    middle = filtered[count:2 * count]
    fade = int(0.05 * RATE)
    for i in range(fade):  # cross-fade the end into what came before the start
        w = i / fade
        middle[i] = middle[i] * w + filtered[count - fade + i] * (1 - w)
    samples = []
    for i in range(count):
        t = i / RATE
        body = 0.35 * math.sin(2 * math.pi * 150 * t) + 0.2 * math.sin(2 * math.pi * 300 * t + 0.7)
        turn = 0.75 + 0.25 * math.sin(2 * math.pi * 9 * t)  # the grain going by, 18 times a loop
        samples.append((14 * middle[i] + 0.25 * body) * turn)
    return samples


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    write("bell.wav", bell(), push=1.6)
    write("win.wav", fanfare(), push=1.4)
    for n, pitch in enumerate((0.92, 1.0, 1.09), start=1):
        write(f"clack{n}.wav", clack(seed=n, pitch=pitch), push=2.5)
    write("roll.wav", roll(), push=1.5)
