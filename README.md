# Topple

Domino runs on your own furniture, for PICO's mixed reality headsets.

Topple scans the room you're in, works out where the floor, the tables, the bed and the cabinets are, and lets you build a domino run across them. Pinch a spot, or pinch and drag to draw a line, and the dominoes stand up along it. Press Go and watch it fall. If the run reaches the little gold bell, you win.

There's a short video of it running in the PICO emulator: https://youtu.be/SlR8e7SEh_U

![A run coming off the window seat and down a chute](docs/chute.jpg)

## What's in it

- Building on real surfaces. Pinch to drop spots or pinch and drag to draw a curve on the floor, a table or the bed. Sharp corners get rounded so the chain survives them, and each domino is test-fitted against the room scan before it stands up, with a small level pad where the ground is a bit uneven.
- Challenges made from your room. The game picks a start and a bell on surfaces it recognised and checks that each one can really be done: along the floor, around something in the way, off the bed onto the floor, along a table top. Up to three stars each.
- Chutes. When your line drops off a table or a cabinet further than a domino can fall, a wooden chute appears at the edge and a ball carries the run down to the floor.
- Real furniture hides the pieces behind it, and every piece casts a soft shadow, so the run looks like it's really there.
- A first challenge that explains itself: it deals itself, a trail of dots shows the way and the panel tells you what to do next. The panel stays out of your way and follows you around the room.
- If you'd rather not share your room, say no and you get a felt-topped board to play on instead.

![The first challenge](docs/first-challenge.jpg)

## Trying it in the PICO emulator

1. Install the APK from the latest release: `pico-cli app install topple-1.0.apk` (or `adb install topple-1.0.apk`).
2. Start Topple from the app library and allow it to access spatial data when it asks.
3. The first challenge starts by itself. Look down at the floor in front of you, find the green spot and the gold bell, and pinch the floor right next to the bell. A line of dominoes stands up between them.
4. Press **Go**. When the bell rings you get your stars. **Next challenge** gives you a harder one.
5. **Free play** lets you build anything. Pinch spots or pinch and drag to draw, **Bell** to put the bell somewhere, **Undo** and **Clear** to take things back, and **Reset** to stand a fallen run up again.

In the emulator the mouse pointer is where you look and a left click is a pinch; click and drag to draw. Hold the right mouse button to look around, and use W, A, S, D, Q and E to move. Keep pressing Next challenge to get to the ones off the window seat and the cabinet behind the bed, which go down a chute. You may have to walk over to see them.

If you say no to room access, Topple sets out a board in front of you with challenges of its own, and the **My room** button asks again.

![Left: dominoes behind the bed drawn over it. Right: the mattress hides them](docs/hidden-behind-the-bed.jpg)

## Building

You need the PICO Spatial SDK toolchain: the PICO CLI with its emulator, an Android SDK with platform 35, and JDK 17 or newer (built with 21). PICO's setup guide covers all of it: https://picospaceprogram.com/setup/native-kotlin.md

```
./gradlew assembleDebug
pico-cli emulator start --avd <your emulator> --yes
pico-cli app install app/build/outputs/apk/debug/app-debug.apk
pico-cli app launch com.toppleroom.app
```

The game logic has unit tests that run on the JVM: `./gradlew testDebugUnitTest`.

`tools/` has the scripts used while making it. They drive the debug build in the emulator over adb (`tools/dev.sh`), play scripted runs and every challenge the room offers (`tools/scenarios.sh`), and press the panel's buttons with injected pinches from different places in the room (`tools/panel-check.sh`, `tools/intro-check.sh`). They expect `pico-cli` and `adb` on the PATH, or a file that puts them there in `TOPPLE_ENV`.

## How it's put together

- `core/` is plain Kotlin with no SDK types, so all of it is unit tested: laying dominoes out along a path, rounding corners, making challenges out of the room, the chutes, where the panel goes.
- `world/` is everything that talks to the SDK: the physics world, the room scan turned into colliders, the recognised surfaces, hiding pieces behind furniture, shadows, chutes and balls, sounds.
- `ui/` has the stage and the control panel.

The sounds are made from scratch by `tools/make-sounds.py`, so there's nothing to license.

![A line on the floor](docs/line.jpg)

## License

MIT, see [LICENSE](LICENSE).
