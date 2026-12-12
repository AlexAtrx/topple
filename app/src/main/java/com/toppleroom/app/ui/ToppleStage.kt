package com.toppleroom.app.ui

import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.SpatialPointerInfo
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.toppleroom.app.core.BoardPlace
import com.toppleroom.app.core.Challenge
import com.toppleroom.app.core.Challenges
import com.toppleroom.app.core.Directions
import com.toppleroom.app.core.PanelParts
import com.toppleroom.app.core.PanelSize
import com.toppleroom.app.core.RoomSight
import com.toppleroom.app.core.RunPlan
import com.toppleroom.app.core.Slides
import com.toppleroom.app.core.Stars
import com.toppleroom.app.core.Vec3
import com.toppleroom.app.core.Viewpoint
import com.toppleroom.app.debug.DebugCommands
import com.toppleroom.app.debug.EmulatorTaps
import com.toppleroom.app.debug.FlatAreaFinder
import com.toppleroom.app.world.RoomColliders
import com.toppleroom.app.world.RunPhase
import com.toppleroom.app.world.ToppleWorld
import com.toppleroom.app.world.toVec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay

private const val TAG = "Topple.Stage"
private const val SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"
private const val PANEL_ID = "controls"
private const val PANEL_TAG = "Topple.Panel"

/**
 * Once the panel has said where to look, the challenge's start and bell must come this far
 * inside the view, as tangents, before it stops saying so: a little inside where it started.
 */
private const val LOOK_CLEARS_SIDEWAYS = 0.6f
private const val LOOK_CLEARS_UPWARD = 0.48f

/** How long after the room scan settles the first challenge waits for the surfaces to be recognised. */
private const val SURFACES_WAIT_MILLIS = 3000L

private const val NOTICE_MILLIS = 5000L

/** Debug commands that change what is built; any of them means the intro should deal nothing. */
private val CHANGING_COMMANDS = setOf("go", "reset", "undo", "clear", "demo", "spot", "curve", "bell", "challenge", "freeplay")

/** The whole experience: the room-sized play space plus a floating control panel. */
@Composable
fun ToppleStage() {
    val context = LocalContext.current
    val world = remember { ToppleWorld() }
    // The stage's content object, kept so pinch positions can be converted into room coordinates.
    val contentHolder = remember { arrayOfNulls<SpatialViewContent>(1) }
    val headTracker = remember { HMDTrackingProvider() }
    val drawing = remember { DrawingGesture() }
    // Debug: while set, pinches on the room are ignored, so a scripted test can move the
    // emulator's gaze without drawing anything.
    val ignoreRoomPinches = remember { booleanArrayOf(false) }
    val panelParts = remember { PanelParts() }
    val placer = remember {
        PanelPlacer({ viewpoint(headTracker, world) }, RoomSight { from, to -> world.roomDistance(from, to) })
    }
    val lengths = LocalPhysicalLengthConverter.current
    val metresPerPixel = lengths.dpToLength(1.dp, LengthUnit.Meters) / LocalDensity.current.density
    // What the next pinch on the room puts down: the bell while this is set, dominoes otherwise.
    val placingBell = remember { mutableStateOf(false) }
    // The buttons that can be pressed right now, kept in step with the world a few times a second.
    var enabled by remember { mutableStateOf(emptySet<String>()) }
    val deck = remember { ChallengeDeck() }
    var inChallenge by remember { mutableStateOf(false) }
    // Something to tell the player once, shown in place of the usual line until the time given.
    val notice = remember { arrayOfNulls<String>(1) }
    val noticeUntil = remember { longArrayOf(0L) }
    val intro = remember { Intro() }

    // Whether the player lets Topple see their room: true or false once they have answered, null
    // while the question is open. Without the room, the game brings a board to play on.
    var roomAnswer by remember {
        mutableStateOf(
            if (ContextCompat.checkSelfPermission(context, SPATIAL_DATA) == PackageManager.PERMISSION_GRANTED) true
            else null
        )
    }
    val roomAllowed = roomAnswer == true
    val askForRoom =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Log.i(TAG, if (granted) "room allowed" else "room kept private")
            if (granted && roomAnswer == false) {
                // From the board to the room: start over there, with the first challenge again.
                world.reset()
                world.leaveChallenge()
                world.removeBoard()
                deck.reset()
                intro.reset()
            } else if (!granted && roomAnswer == false) {
                notice[0] = "Android will not ask again. To play in your room, allow Topple to use spatial data in Settings."
                noticeUntil[0] = System.currentTimeMillis() + 2 * NOTICE_MILLIS
            }
            roomAnswer = granted
        }

    // The one place a button's press is acted on, whether the pinch reached the button itself or
    // was caught by something real in front of the panel and matched to the button afterwards.
    val press: (String, Boolean) -> Unit = { button, throughSomething ->
        if (button in enabledButtons(world, roomAnswer == false)) {
            Log.i(PANEL_TAG, "button $button pressed" + if (throughSomething) " through something real" else "")
            intro.interrupted = true
            when (button) {
                PanelButtons.GO -> world.go()
                PanelButtons.RESET -> world.reset()
                PanelButtons.UNDO -> world.undo()
                PanelButtons.CLEAR -> world.clear()
                PanelButtons.BELL -> placingBell.value = !placingBell.value
                PanelButtons.CHALLENGE -> {
                    placingBell.value = false
                    val view = viewpoint(headTracker, world)
                    if (view == null || !deck.deal(world, view)) {
                        notice[0] = "No clear spot for a challenge from here. Step into the open and try again."
                        noticeUntil[0] = System.currentTimeMillis() + NOTICE_MILLIS
                    }
                }
                PanelButtons.FREE_PLAY -> world.leaveChallenge()
                PanelButtons.ROOM -> askForRoom.launch(SPATIAL_DATA)
            }
        }
    }
    var status by remember { mutableStateOf("") }
    // The stars of a finished challenge, or null when there is nothing to score.
    var stars by remember { mutableStateOf<Int?>(null) }
    // The button the player should press next, which pulses; null for none.
    var beckon by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        runCatching { headTracker.start() }.onFailure { Log.w(TAG, "head tracking unavailable", it) }
        world.onFrame = placer::onFrame
        val unregister =
            DebugCommands.register(context) { command, argument ->
                if (command in CHANGING_COMMANDS) intro.interrupted = true
                when (command) {
                    "go" -> world.go()
                    "reset" -> world.reset()
                    "undo" -> world.undo()
                    "clear" -> world.clear()
                    "demo" -> buildDemoLine(world)
                    "spot" -> parsePoint(argument)?.let { world.addWaypoint(it) }
                    "curve" -> parsePoints(argument)?.let { world.addStroke(it) }
                    "bell" -> parsePoint(argument)?.let { world.placeBell(it) }
                    "challenge" -> press(PanelButtons.CHALLENGE, false)
                    "freeplay" -> press(PanelButtons.FREE_PLAY, false)
                    // Every challenge this room offers from where the player is, without starting one.
                    "challenges" ->
                        viewpoint(headTracker, world)?.let { view ->
                            val made = deck.makeFor(world, view)
                            Log.i(TAG, "challenges: ${made.size} from ${world.levelSurfaces().size} level surfaces")
                            made.forEachIndexed { i, task ->
                                Log.i(TAG, "challenge option ${i + 1}: ${task.title}, start ${task.start}, bell ${task.bell}")
                            }
                        }
                    "probe" ->
                        parsePoint(argument)?.let {
                            Log.i(TAG, "probe from $it: ${world.surfaceBelow(it.x, it.z, it.y)}")
                        }
                    "head" -> Log.i(TAG, "head ${viewpoint(headTracker, world)}")
                    "status" -> Log.i(TAG, "status now: $status [beckoning ${beckon ?: "nothing"}]")
                    // "metres" holds the panel that far from the eyes, even behind a wall; with no
                    // argument it goes back to choosing its own distance.
                    "panel" ->
                        when (argument) {
                            // "off" hides it for pictures, "on" shows it again
                            "off", "on" -> placer.hide(argument == "off")
                            else -> placer.hold(argument?.toFloatOrNull())
                        }
                    "sight" -> Log.i(TAG, "sight: ${placer.describe()}")
                    "deaf" -> ignoreRoomPinches[0] = argument == "on"
                    // "on" or "off": real furniture hiding pieces, the room drawn as a tint, shadows
                    "occlude", "xray" -> world.look.set(command, argument == "on")
                    "shadows" -> world.showShadows(argument != "off")
                    // A flat spot the player is looking at that a pinch can reach, for scripted tests.
                    "look" -> Log.i(TAG, "look ${spotInView(viewpoint(headTracker, world), world, placer)}")
                    "aims" -> logAims(viewpoint(headTracker, world), placer, panelParts, argument == "mark", world)
                    // "x,y,z": where to aim an emulator tap so that the pinch lands on that point of the room
                    "aim" ->
                        parsePoint(argument)?.let { point ->
                            val aim = viewpoint(headTracker, world)?.let { EmulatorTaps.toward(point, it) }
                            Log.i(TAG, if (aim == null) "aim point behind" else "aim point ${aim.first} ${aim.second}")
                        }
                    // What the headset recognised in the room: every surface with its label and size.
                    "surfaces" ->
                        for (plane in world.surfaces.all.sortedBy { it.centre.y }) {
                            val xs = plane.outline.map { it.x }
                            val ys = plane.outline.map { it.y }
                            val zs = plane.outline.map { it.z }
                            val below = world.surfaceBelow(plane.centre.x, plane.centre.z, plane.centre.y + 0.1f)
                            Log.i(
                                TAG,
                                "surface ${plane.label} up=${plane.facesUp} centre=${plane.centre} " +
                                    "spans x ${xs.minOrNull()}..${xs.maxOrNull()} y ${ys.minOrNull()}..${ys.maxOrNull()} " +
                                    "z ${zs.minOrNull()}..${zs.maxOrNull()} corners=${plane.outline.size} " +
                                    "scanBelowCentre=${below?.point?.y} flat=${below?.normal?.y}",
                            )
                        }
                    "state" -> {
                        val mode = world.challenge?.let { "challenge ${it.title} to ${it.bell}" } ?: "free play"
                        Log.i(TAG, "state ${world.phase}, $mode: ${world.describeDisturbed()}")
                    }
                    "flat" -> Log.i(TAG, "flat ${FlatAreaFinder.largestSquare(world)}")
                    "fit" ->
                        // "x,yaw,z": how a domino facing `yaw` would sit at (x, z)
                        parsePoint(argument)?.let {
                            Log.i(TAG, "fit at (${it.x}, ${it.z}) yaw ${it.y}: " +
                                world.describeFit(it.x, it.z, it.y, 0.6f))
                        }
                    else -> Log.w(TAG, "unknown debug command $command")
                }
            }
        onDispose {
            world.onFrame = null
            unregister()
            runCatching { headTracker.stop() }
            world.dispose()
        }
    }

    LaunchedEffect(Unit) { if (roomAnswer == null) askForRoom.launch(SPATIAL_DATA) }

    // Keeps the panel in step with the world.
    LaunchedEffect(roomAllowed) {
        var seenRevision = -1
        var quietTicks = 0
        var announced = false
        var announcedAt = 0L
        var lookShown = false
        while (true) {
            delay(150)
            val view = viewpoint(headTracker, world)
            // Without the room, a board to play on, set out in front of the player once it is
            // known where they are.
            if (roomAnswer == false && !world.hasBoard && view != null) {
                world.placeBoard(BoardPlace.inFrontOf(view))
                Log.i(TAG, "board ready")
            }
            // Once when the room scan has stopped changing; scripted tests wait for this line.
            val revision = world.room.revision
            quietTicks = if (revision == seenRevision) quietTicks + 1 else 0
            seenRevision = revision
            val roomReady = !announced && roomAllowed && world.room.chunkCount > 0 && quietTicks >= 8
            if (roomReady) {
                announced = true
                announcedAt = System.currentTimeMillis()
            }
            // The first minute: as soon as there is ground to play on, the first challenge deals
            // itself, with a trail of dots showing where its dominoes go. In a room, once the
            // headset has also said which surface is the floor, or a few seconds after the scan
            // settled without it: challenges made before the bed or the table are known leave
            // them out.
            val surfacesKnown =
                world.surfaces.has("FLOOR") || System.currentTimeMillis() - announcedAt > SURFACES_WAIT_MILLIS
            val groundReady = (announced && surfacesKnown) || world.hasBoard
            if (groundReady && view != null && intro.wants(System.currentTimeMillis())) {
                if (deck.deal(world, view, guided = true)) {
                    intro.dealt = true
                    Log.i(TAG, "intro: challenge 1, ${world.challenge?.title}")
                }
            }
            if (roomReady) {
                // Where the headset says the floor is, and what the scan finds under the player:
                // far apart means the scan and the room do not line up.
                val recognised = world.surfaces.all.firstOrNull { it.label == "FLOOR" }?.centre?.y
                val scanned = view?.let { world.surfaceBelow(it.position.x, it.position.z, it.position.y) }?.point?.y
                Log.i(TAG, "room ready: ${world.room.chunkCount} chunks, floor recognised at $recognised, scanned at $scanned")
            }

            enabled = enabledButtons(world, roomAnswer == false, intro.waiting)
            inChallenge = world.challenge != null
            if (!world.canEdit) placingBell.value = false
            val coaching = intro.dealt && deck.number == 1 && world.challenge != null
            // Where to look for the challenge's start and bell when they are out of sight. Once
            // said, it stays until they are well inside the view, so it does not flicker at the edge.
            val task = world.challenge
            val look =
                if (task == null || view == null || world.phase != RunPhase.EMPTY) null
                else if (lookShown) Directions.toward(view, listOf(task.start, task.bell), LOOK_CLEARS_SIDEWAYS, LOOK_CLEARS_UPWARD)
                else Directions.toward(view, listOf(task.start, task.bell))
            lookShown = look != null
            val line =
                notice[0]?.takeIf { System.currentTimeMillis() < noticeUntil[0] }
                    ?: statusLine(world, roomAnswer, placingBell.value, deck.number, coaching, look, intro.waiting)
            if (line != status) Log.i(TAG, "status: $line")
            status = line
            stars = world.challengeStars()?.first?.takeIf { world.bellRangAfter != null }
            val next = beckoning(world)
            if (next != beckon) Log.i(TAG, "beckoning: ${next ?: "nothing"}")
            beckon = next
        }
    }

    SpatialView(
        modifier =
            Modifier.pointerInput(Unit) {
                detectSpatialPointerEvent(context, TargetEntity.any()) { events ->
                    val content = contentHolder[0]
                    val event = events.firstOrNull()
                    if (content != null && event != null && !ignoreRoomPinches[0]) {
                        onPointer(event, content, world, drawing, placer, panelParts, placingBell, press, { intro.interrupted = true }) {
                            viewpoint(headTracker, world)
                        }
                    }
                    false
                }
            },
        initial = { content, attachments ->
            contentHolder[0] = content
            attachments.entity(PANEL_ID)?.let { panel ->
                placer.mount(panel)
                content.addEntity(panel)
            }
            content.addEntity(world.root)
            world.attach(roomAllowed)
        },
        update = { content, _ ->
            contentHolder[0] = content
            world.attach(roomAllowed)
        },
        attachments = {
            AttachmentPanel(PANEL_ID) {
                ControlPanel(
                    status = status,
                    stars = stars,
                    enabled = enabled,
                    placingBell = placingBell.value,
                    inChallenge = inChallenge,
                    onBoard = roomAnswer == false,
                    beckon = beckon,
                    parts = panelParts,
                    onSized = { placer.size = PanelSize(it.width * metresPerPixel, it.height * metresPerPixel) },
                    onPinch = { held -> placer.pinch(held) },
                    onPress = { button -> press(button, false) },
                )
            }
        },
    )
}

/**
 * The buttons that do something in the world's present state. Undo and Clear work in every
 * phase: after a run they also stand the line back up.
 */
private fun enabledButtons(world: ToppleWorld, onBoard: Boolean, introComing: Boolean = false): Set<String> = buildSet {
    if (onBoard) add(PanelButtons.ROOM)
    // For the moment before the first challenge deals itself, nothing else to press.
    if (introComing && world.challenge == null && world.phase == RunPhase.EMPTY) return@buildSet
    if (world.phase == RunPhase.READY) add(PanelButtons.GO)
    if (world.phase == RunPhase.RUNNING || world.phase == RunPhase.SETTLED) add(PanelButtons.RESET)
    if (world.undoCount > 0) {
        add(PanelButtons.UNDO)
        add(PanelButtons.CLEAR)
    }
    // In a challenge the bell is where the challenge put it.
    if (world.canEdit && world.challenge == null && world.hasGround) add(PanelButtons.BELL)
    if (world.canEdit && world.hasGround) add(PanelButtons.CHALLENGE)
    if (world.canEdit && world.challenge != null) add(PanelButtons.FREE_PLAY)
}

/**
 * The button the player should press next, to be lit up: Go once the line reaches the bell,
 * Next challenge once the bell has rung. Null when the next thing to do is not a button.
 */
private fun beckoning(world: ToppleWorld): String? =
    when {
        world.phase == RunPhase.READY && world.reachesBell -> PanelButtons.GO
        world.phase == RunPhase.SETTLED && world.challenge != null && world.bellRangAfter != null -> PanelButtons.CHALLENGE
        else -> null
    }

/**
 * The first minute of play. Once there is ground to play on, it deals the first challenge by
 * itself, once; as soon as the player does anything themselves, it deals nothing.
 */
private class Intro {
    /** True once the intro dealt the first challenge. */
    var dealt = false

    /** Set when the player, or a script, does something themselves. */
    var interrupted = false

    private var tries = 0
    private var lastTry = 0L

    /** True while the first challenge may still deal itself: the panel then says nothing else yet. */
    val waiting: Boolean
        get() = !dealt && !interrupted && tries < TRIES

    /** True when it is time to try dealing the first challenge: a few tries, a second apart. */
    fun wants(now: Long): Boolean {
        if (dealt || interrupted || tries >= TRIES || now - lastTry < RETRY_MILLIS) return false
        tries++
        lastTry = now
        return true
    }

    fun reset() {
        dealt = false
        interrupted = false
        tries = 0
        lastTry = 0L
    }

    private companion object {
        const val TRIES = 6
        const val RETRY_MILLIS = 1000L
    }
}

/**
 * The challenges made for the room, dealt one at a time. When they run out, new ones are made
 * from wherever the player is standing by then.
 */
private class ChallengeDeck {
    private var made: List<Challenge> = emptyList()
    private var next = 0

    /** How many challenges have been dealt: the number of the one being played. */
    var number = 0
        private set

    /**
     * Starts the next challenge.
     *
     * @param guided true to show where its dominoes go until the player has built some.
     * @return false when the room offers none from where the player is.
     */
    fun deal(world: ToppleWorld, view: Viewpoint, guided: Boolean = false): Boolean {
        if (next >= made.size) {
            made = makeFor(world, view)
            next = 0
        }
        while (next < made.size) {
            if (world.startChallenge(made[next++], guided)) {
                number++
                return true
            }
        }
        return false
    }

    /** The challenges for where the player is: on the board when there is one, in the room otherwise. */
    fun makeFor(world: ToppleWorld, view: Viewpoint): List<Challenge> {
        val board = world.boardSurface
        return if (board != null) Challenges.onBoard(board, view, world.probe())
        else Challenges.make(world.levelSurfaces(), view, world.probe())
    }

    /** Forgets the challenges made so far, for a fresh start somewhere else. */
    fun reset() {
        made = emptyList()
        next = 0
        number = 0
    }
}

/**
 * One pinch, from press to release. A pinch that stays put picks a spot; a pinch that is dragged
 * draws a curve.
 */
private class DrawingGesture {
    var start: Vec3? = null
        private set

    /** True when this pinch stands the bell where it began, false when it draws dominoes. */
    var forBell = false
        private set

    val points = ArrayList<Vec3>()
    private var length = 0f

    val isActive: Boolean
        get() = start != null

    /** True once the hand has travelled far enough that this is clearly a drawn curve, not a spot. */
    val isCurve: Boolean
        get() = points.size >= 3 && length >= CURVE_THRESHOLD

    fun begin(at: Vec3, forBell: Boolean = false) {
        start = at
        this.forBell = forBell
        points.clear()
        points.add(at)
        length = 0f
    }

    /** Adds [point] when it is far enough from the last one. @return true when it was added. */
    fun extend(point: Vec3): Boolean {
        val step = points.last().horizontalDistanceTo(point)
        // A jump this large in one frame is the line of sight slipping off an edge onto
        // something far behind it, not the hand moving.
        if (step < POINT_SPACING || step > MAX_JUMP) return false
        points.add(point)
        length += step
        return true
    }

    fun end() {
        start = null
        forBell = false
        points.clear()
        length = 0f
    }

    private companion object {
        const val POINT_SPACING = 0.025f
        const val CURVE_THRESHOLD = 0.08f
        const val MAX_JUMP = 0.6f
    }
}

private fun onPointer(
    event: SpatialPointerInfo,
    content: SpatialViewContent,
    world: ToppleWorld,
    drawing: DrawingGesture,
    placer: PanelPlacer,
    parts: PanelParts,
    placingBell: MutableState<Boolean>,
    press: (String, Boolean) -> Unit,
    building: () -> Unit,
    head: () -> Viewpoint?,
) {
    // The position arrives in view pixels; the room and the pieces live in metres in the stage's space.
    val raw = event.position3D
    val position =
        content
            .convertPosition(
                Vector3(raw.x, raw.y, raw.z),
                ViewCoordinateSpace.Local,
                content.localSpatialCoordinateSpace,
            )
            .toVec3()
    when {
        event.isDownEvent() -> {
            drawing.end()
            world.clearPreview()
            placer.pinch(true)
            val target = event.targetedEntity?.getName().orEmpty()
            if (!target.startsWith(RoomColliders.NAME_PREFIX)) return
            // A pinch lands on the first thing in its way. One that was on its way to the panel
            // and met a wall or a leaf first is not a request for a domino on that wall: it
            // presses the button it was aimed at.
            val eye = head()?.position
            val met = if (eye == null) null else placer.frame()?.crossing(eye, position)
            if (eye != null && met != null && (position - eye).length < met.distance - 0.01f) {
                val button = parts.buttonAt(met.u, met.v, PanelButtons.ALL)
                Log.i(TAG, "pinch for the panel landed on $target at $position, aimed at ${button ?: "no button"}")
                if (button != null) press(button, true)
                return
            }
            if (world.canEdit) {
                // At the moment of the pinch the position is the point on the surface being looked at.
                val surface = world.surfaceBelow(position.x, position.z, position.y + RunPlan.DROP_CLEARANCE)
                if (surface != null) {
                    building()
                    drawing.begin(surface.point, forBell = placingBell.value)
                }
            }
        }
        event.isUpEvent() -> {
            placer.pinch(false)
            val start = drawing.start
            if (start != null) {
                if (drawing.forBell) {
                    Log.i(TAG, "pinch for the bell at $start (${event.kind})")
                    if (world.placeBell(start)) placingBell.value = false
                } else if (drawing.isCurve) {
                    Log.i(TAG, "drew a curve of ${drawing.points.size} points (${event.kind})")
                    world.addStroke(drawing.points.toList())
                } else {
                    Log.i(TAG, "pinch on room at $start (${event.kind})")
                    world.addWaypoint(start)
                }
            }
            world.clearPreview()
            drawing.end()
        }
        event.pressed && drawing.isActive && !drawing.forBell -> {
            // While the pinch is held, the position is a point carried through the air by the
            // hand. The line follows the spot on the furniture that this point covers from where
            // the player is looking. Without a head position, fall back to the spot straight below.
            val eye = head()?.position
            val surface =
                if (eye != null) world.surfaceSeenThrough(eye, position)
                else world.surfaceBelow(position.x, position.z, position.y + RunPlan.DROP_CLEARANCE)
            if (surface != null && drawing.extend(surface.point)) world.previewPoint(surface.point)
        }
    }
}

/**
 * Where the player's head is and which way it faces, in the stage's space, or null when head
 * tracking has no usable data.
 */
private fun viewpoint(tracker: HMDTrackingProvider, world: ToppleWorld): Viewpoint? {
    val pose = runCatching { tracker.latestData?.hmdPose }.getOrNull() ?: return null
    if (!pose.rotation.isFinite() || abs(pose.rotation.length() - 1f) > 0.01f) return null
    // Until the first real reading arrives the tracker reports a head lying on the floor at the
    // origin, looking level. Placing the panel by that would put it under the floor.
    if (pose.position == Vector3.ZERO && pose.rotation == Quat.identity()) return null
    val position = world.root.convertPositionFrom(pose.position, null).toVec3()
    val rotation = world.root.convertRotationFrom(pose.rotation, null)
    fun turned(x: Float, y: Float, z: Float) =
        rotation.rotateVector(Vector3(x, y, z)).toVec3().normalized()
    return Viewpoint(position, turned(0f, 0f, -1f), turned(1f, 0f, 0f), turned(0f, 1f, 0f))
}

/**
 * Debug: a flat spot of the room near the middle of the player's view with nothing, the panel
 * included, in front of it. Null when they are not looking at anything flat.
 */
private fun spotInView(view: Viewpoint?, world: ToppleWorld, placer: PanelPlacer): Vec3? {
    if (view == null) return null
    val eye = view.position
    val panel = placer.frame()
    for ((right, up) in listOf(0f to 0f, 0f to -0.2f, 0.25f to -0.2f, -0.25f to -0.2f, 0f to -0.4f, 0.25f to 0f, -0.25f to 0f)) {
        val through = eye + view.forward + view.right * right + view.up * up
        val spot = world.surfaceSeenThrough(eye, through)?.point ?: continue
        val met = panel?.crossing(eye, spot, margin = 0.3f)
        if (met == null || met.distance > (spot - eye).length) return spot
    }
    return null
}

/**
 * Debug: logs where to aim an emulator tap to pinch each part of the panel, as `aim <name> <x>
 * <y>`. With [mark] it also puts a dot in the room on each part, to check by eye that the panel
 * is where the arithmetic says it is.
 */
private fun logAims(view: Viewpoint?, placer: PanelPlacer, parts: PanelParts, mark: Boolean, world: ToppleWorld) {
    val frame = placer.frame()
    if (view == null || frame == null || parts.width == 0f) {
        Log.w(TAG, "aims: head position or panel layout unknown")
        return
    }
    for (name in parts.names) {
        val (u, v) = parts.middleOf(name) ?: continue
        val point = frame.pointAt(u, v)
        val aim = EmulatorTaps.toward(point, view)
        Log.i(TAG, if (aim == null) "aim $name behind" else "aim $name ${aim.first} ${aim.second}")
        if (mark) world.previewPoint(point)
    }
    if (mark) for ((u, v) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) world.previewPoint(frame.pointAt(u, v))
}

/**
 * What the panel says: what is going on and what to do next, in a line or two.
 *
 * @param roomAnswer whether the player lets the game see their room; null while not yet answered.
 * @param coaching true while the first challenge the intro dealt is being played: every step is
 *   spelt out.
 * @param look which way to look for the challenge's start and bell when they are out of sight.
 * @param introWaiting true while the first challenge may still deal itself.
 */
private fun statusLine(
    world: ToppleWorld,
    roomAnswer: Boolean?,
    placingBell: Boolean,
    challengeNumber: Int,
    coaching: Boolean,
    look: String?,
    introWaiting: Boolean,
): String {
    // Until the first challenge is there, only a welcome: no instructions for a moment's free play.
    val beforeTheIntro = introWaiting && world.challenge == null && world.phase == RunPhase.EMPTY
    when {
        roomAnswer == null -> return "Welcome to Topple! It builds domino runs on your own furniture, so it asks to see your room."
        roomAnswer && (world.room.chunkCount == 0 || beforeTheIntro) -> return "Welcome to Topple! Looking at your room..."
        !roomAnswer && (!world.hasBoard || beforeTheIntro) -> return "Welcome to Topple! Setting out a board to play on..."
    }
    if (placingBell) return "Pinch where the bell should stand."
    val pieces = world.pieceCount
    val task = world.challenge
    // What the bell stands on, in words: "the floor", "the board".
    val ground = task?.bellOn?.words ?: "the floor"
    return when (world.phase) {
        RunPhase.EMPTY ->
            when {
                task != null && look != null -> "$look to find the green spot and the gold bell."
                coaching -> "Pinch $ground right beside the gold bell. Dominoes will line up to it from the green spot."
                task != null -> "Challenge $challengeNumber: ${task.title}. ${tipFor(task)}"
                world.hasBell && world.waypointCount == 0 ->
                    "The bell is set. Pinch or draw a line of dominoes that ends next to it."
                world.waypointCount == 0 && world.hasBoard ->
                    "Your room stays private, so here is a board. Pinch it to pick a spot, or pinch and drag to draw."
                world.waypointCount == 0 ->
                    "Look at a table or the floor. Pinch to pick a spot, or pinch and drag to draw a line."
                else -> "Now pinch another spot, or pinch and drag to draw from here."
            }
        RunPhase.READY ->
            when {
                world.chuteRefused == Slides.Why.TOO_HIGH ->
                    "$pieces dominoes. The line drops off something too high even for a chute: keep to lower furniture."
                world.chuteRefused == Slides.Why.NO_ROOM ->
                    "$pieces dominoes. The line drops too far for dominoes, and there is no clear floor there for a chute."
                coaching && world.reachesBell -> "That reaches the bell. Now press Go and watch them fall."
                coaching -> "The line stops short of the bell. Pinch right beside it, or press Go to try."
                task != null && world.reachesBell ->
                    "$pieces dominoes, right up to the bell. Press Go, or make the run longer for more stars."
                task != null -> "$pieces dominoes. Keep going to the bell, or press Go."
                world.hasBell -> "$pieces dominoes${chuteWords(world)} and a bell. Keep drawing, or press Go."
                else -> "$pieces dominoes${chuteWords(world)}. Keep drawing to extend the line, or press Go."
            }
        RunPhase.RUNNING ->
            if (world.bellRangAfter != null) "The bell rang!" else "${world.fallenCount()} of $pieces down"
        RunPhase.SETTLED -> {
            val fallen = world.fallenCount()
            val rang = world.bellRangAfter
            when {
                rang != null && task != null -> {
                    // The stars themselves are drawn large beside this line.
                    val (stars, showy) = world.challengeStars() ?: (1 to 0)
                    val took = "${world.reachedCount()} dominoes in ${"%.1f".format(rang)} seconds"
                    when {
                        coaching && stars >= 2 -> "You did it: $took! Press Next challenge for a harder one."
                        stars == Stars.MOST -> "Challenge $challengeNumber done: $took. Press Next challenge."
                        stars == 2 -> "Challenge $challengeNumber done: $took. $showy or more for the third star."
                        else -> {
                            val left = world.untouchedCount()
                            "The bell rang, but " + (if (left == 1) "1 domino was" else "$left dominoes were") +
                                " left standing. Tidy the line for a second star."
                        }
                    }
                }
                rang != null ->
                    "The bell rang after ${"%.1f".format(rang)} seconds, $fallen dominoes in. Reset to run it again."
                coaching -> "The bell stayed silent. Undo, then pinch right beside the bell and press Go again."
                world.hasBell && fallen == pieces ->
                    "All $fallen fell, but nothing reached the bell. Keep building toward it."
                world.hasBell && world.stoppedAt != null ->
                    "$fallen of $pieces fell and the bell stayed silent. It stopped at the orange " +
                        "marker. Undo and draw a way around that spot."
                fallen == pieces -> "All $fallen fell. Reset to run it again."
                world.stoppedAt != null ->
                    "$fallen of $pieces fell. It stopped at the orange marker. " +
                        "Undo and draw a way around that spot."
                else -> "$fallen of $pieces fell. Reset to try again."
            }
        }
    }
}

/** ", a chute" when the line goes down one, for the count of what was built. */
private fun chuteWords(world: ToppleWorld): String =
    when (world.chuteCount) {
        0 -> ""
        1 -> ", a chute"
        else -> ", ${world.chuteCount} chutes"
    }

/** A hint for how [task] is done, to follow its title. */
private fun tipFor(task: Challenge): String =
    when {
        task.chute > 0f -> "Draw over the edge to the bell. A chute will take the ball down."
        task.dropsDown -> "Draw over the edge to the bell."
        task.via.isNotEmpty() -> "Something is in the way: go round it."
        else -> "Pinch or draw from the green spot to the bell."
    }

/** Parses "x,y,z" in metres, as sent by the debug `spot` command. */
private fun parsePoint(text: String?): Vec3? {
    val parts = text?.split(',')?.mapNotNull { it.trim().toFloatOrNull() } ?: return null
    return if (parts.size == 3) Vec3(parts[0], parts[1], parts[2]) else null
}

/** Parses "x,y,z;x,y,z;..." as sent by the debug `curve` command. */
private fun parsePoints(text: String?): List<Vec3>? {
    val points = text?.split(';')?.mapNotNull { parsePoint(it) } ?: return null
    return points.takeIf { it.size >= 2 }
}

/** Debug helper: a gently curving line on the widest flat stretch in front of the user. */
private fun buildDemoLine(world: ToppleWorld) {
    val row = widestFlatRow(world)
    if (row == null) {
        Log.w(TAG, "no flat surface found in front of the user")
        return
    }
    val (z, xStart, xEnd) = row
    val height = world.surfaceBelow(xStart, z)?.point?.y ?: 0f
    val steps = 40
    val waypoints =
        (0..steps).map { i ->
            val t = i.toFloat() / steps
            Vec3(xStart + (xEnd - xStart) * t, height, z + 0.07f * sin(2.0 * PI * t).toFloat())
        }
    val placed = world.setWaypoints(waypoints)
    Log.i(TAG, "demo line at z=$z from x=$xStart to x=$xEnd placed $placed dominoes")
}

/**
 * Scans a few rows across the space in front of the user and returns (z, xStart, xEnd) of the
 * longest stretch that is flat and level, or null when there is none of useful length.
 */
private fun widestFlatRow(world: ToppleWorld): Triple<Float, Float, Float>? {
    var best: Triple<Float, Float, Float>? = null
    var bestLength = 0.6f // ignore anything shorter than this
    val step = 0.05f
    var z = -0.8f
    while (z >= -2.0f) {
        var runStart = Float.NaN
        var runHeight = 0f
        var x = -1.6f
        fun closeRun(endX: Float) {
            if (!runStart.isNaN()) {
                val length = endX - runStart
                if (length > bestLength) {
                    bestLength = length
                    // Stay clear of the edges, and leave room for the sideways wiggle of the line.
                    best = Triple(z, runStart + 0.1f, endX - 0.1f)
                }
            }
            runStart = Float.NaN
        }
        while (x <= 1.6f) {
            val flatHere =
                listOf(-0.09f, 0f, 0.09f).all { dz ->
                    val hit = world.surfaceBelow(x, z + dz)
                    hit != null && hit.normal.y > 0.97f && hit.point.y < 1.3f &&
                        (runStart.isNaN() || abs(hit.point.y - runHeight) < 0.008f)
                }
            if (flatHere) {
                if (runStart.isNaN()) {
                    runStart = x
                    runHeight = world.surfaceBelow(x, z)?.point?.y ?: 0f
                }
            } else {
                closeRun(x - step)
            }
            x += step
        }
        closeRun(1.6f)
        z -= 0.1f
    }
    return best
}
