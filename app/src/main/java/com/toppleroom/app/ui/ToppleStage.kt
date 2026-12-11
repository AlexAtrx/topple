package com.toppleroom.app.ui

import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.SpatialPointerInfo
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.toppleroom.app.core.RunPlan
import com.toppleroom.app.core.Vec3
import com.toppleroom.app.debug.DebugCommands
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

/** The whole experience: the room-sized play space plus a floating control panel. */
@Composable
fun ToppleStage() {
    val context = LocalContext.current
    val world = remember { ToppleWorld() }
    // The stage's content object, kept so pinch positions can be converted into room coordinates.
    val contentHolder = remember { arrayOfNulls<SpatialViewContent>(1) }
    val headTracker = remember { HMDTrackingProvider() }
    val drawing = remember { DrawingGesture() }
    var phase by remember { mutableStateOf(RunPhase.EMPTY) }
    var canUndo by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Looking at your room") }
    var roomAllowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, SPATIAL_DATA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val askForRoom =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            roomAllowed = granted
        }

    DisposableEffect(Unit) {
        runCatching { headTracker.start() }.onFailure { Log.w(TAG, "head tracking unavailable", it) }
        val unregister =
            DebugCommands.register(context) { command, argument ->
                when (command) {
                    "go" -> world.go()
                    "reset" -> world.reset()
                    "undo" -> world.undo()
                    "clear" -> world.clear()
                    "demo" -> buildDemoLine(world)
                    "spot" -> parsePoint(argument)?.let { world.addWaypoint(it) }
                    "curve" -> parsePoints(argument)?.let { world.addStroke(it) }
                    "probe" ->
                        parsePoint(argument)?.let {
                            Log.i(TAG, "probe from $it: ${world.surfaceBelow(it.x, it.z, it.y)}")
                        }
                    "head" -> Log.i(TAG, "head at ${headPosition(headTracker, world)}")
                    "state" -> Log.i(TAG, "state ${world.phase}: ${world.describeDisturbed()}")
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
            unregister()
            runCatching { headTracker.stop() }
            world.dispose()
        }
    }

    LaunchedEffect(Unit) { if (!roomAllowed) askForRoom.launch(SPATIAL_DATA) }

    // Keeps the panel in step with the world.
    LaunchedEffect(roomAllowed) {
        var seenRevision = -1
        var quietTicks = 0
        var announced = false
        while (true) {
            delay(150)
            // Say once when the room scan has stopped changing; scripted tests wait for this line.
            val revision = world.room.revision
            quietTicks = if (revision == seenRevision) quietTicks + 1 else 0
            seenRevision = revision
            if (!announced && world.room.chunkCount > 0 && quietTicks >= 8) {
                announced = true
                Log.i(TAG, "room ready: ${world.room.chunkCount} chunks")
            }
            phase = world.phase
            canUndo = world.isBuilding && world.undoCount > 0
            status = statusLine(world, roomAllowed)
        }
    }

    SpatialView(
        modifier =
            Modifier.pointerInput(Unit) {
                detectSpatialPointerEvent(context, TargetEntity.any()) { events ->
                    val content = contentHolder[0]
                    val event = events.firstOrNull()
                    if (content != null && event != null) {
                        onPointer(event, content, world, drawing) { headPosition(headTracker, world) }
                    }
                    false
                }
            },
        initial = { content, attachments ->
            contentHolder[0] = content
            attachments.entity(PANEL_ID)?.apply {
                components.set(
                    TransformComponent(
                        Vector3(-0.95f, 1.35f, -1.25f),
                        EulerAngles(0f, 28f, 0f),
                        Vector3(1.1f, 1.1f, 1.1f),
                    )
                )
                content.addEntity(this)
            }
            content.addEntity(world.root)
            if (roomAllowed) world.attach()
        },
        update = { content, _ ->
            contentHolder[0] = content
            if (roomAllowed) world.attach()
        },
        attachments = {
            AttachmentPanel(PANEL_ID) {
                ControlPanel(
                    status = status,
                    canGo = phase == RunPhase.READY,
                    canReset = phase == RunPhase.RUNNING || phase == RunPhase.SETTLED,
                    canUndo = canUndo,
                    onGo = { world.go() },
                    onReset = { world.reset() },
                    onUndo = { world.undo() },
                    onClear = { world.clear() },
                )
            }
        },
    )
}

/**
 * One pinch, from press to release. A pinch that stays put picks a spot; a pinch that is dragged
 * draws a curve.
 */
private class DrawingGesture {
    var start: Vec3? = null
        private set

    val points = ArrayList<Vec3>()
    private var length = 0f

    val isActive: Boolean
        get() = start != null

    /** True once the hand has travelled far enough that this is clearly a drawn curve, not a spot. */
    val isCurve: Boolean
        get() = points.size >= 3 && length >= CURVE_THRESHOLD

    fun begin(at: Vec3) {
        start = at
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
    head: () -> Vec3?,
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
            val onRoom = event.targetedEntity?.getName().orEmpty().startsWith(RoomColliders.NAME_PREFIX)
            if (onRoom && world.isBuilding) {
                // At the moment of the pinch the position is the point on the surface being looked at.
                val surface = world.surfaceBelow(position.x, position.z, position.y + RunPlan.DROP_CLEARANCE)
                if (surface != null) drawing.begin(surface.point)
            }
        }
        event.isUpEvent() -> {
            val start = drawing.start
            if (start != null) {
                if (drawing.isCurve) {
                    val pts = drawing.points
                    Log.i(
                        TAG,
                        "drew a curve of ${pts.size} points (${event.kind}) from ${pts.first()} " +
                            "via ${pts[pts.size / 2]} to ${pts.last()}; eye ${head()}",
                    )
                    world.addStroke(drawing.points.toList())
                } else {
                    Log.i(TAG, "pinch on room at $start (${event.kind})")
                    world.addWaypoint(start)
                }
            }
            world.clearPreview()
            drawing.end()
        }
        event.pressed && drawing.isActive -> {
            // While the pinch is held, the position is a point carried through the air by the
            // hand. The line follows the spot on the furniture that this point covers from where
            // the player is looking. Without a head position, fall back to the spot straight below.
            val eye = head()
            val surface =
                if (eye != null) world.surfaceSeenThrough(eye, position)
                else world.surfaceBelow(position.x, position.z, position.y + RunPlan.DROP_CLEARANCE)
            if (surface != null && drawing.extend(surface.point)) world.previewPoint(surface.point)
        }
    }
}

/** Where the player's head is, in the stage's space, or null when head tracking has no data. */
private fun headPosition(tracker: HMDTrackingProvider, world: ToppleWorld): Vec3? =
    runCatching { tracker.latestData?.hmdPose?.position }
        .getOrNull()
        ?.let { world.root.convertPositionFrom(it, null).toVec3() }

private fun statusLine(world: ToppleWorld, roomAllowed: Boolean): String =
    when {
        !roomAllowed -> "Topple needs permission to see your room's surfaces."
        world.room.chunkCount == 0 -> "Looking at your room"
        else ->
            when (world.phase) {
                RunPhase.EMPTY ->
                    if (world.waypointCount == 0) {
                        "Look at a table or the floor. Pinch to pick a spot, or pinch and drag to draw a line."
                    } else {
                        "Now pinch another spot, or pinch and drag to draw from here."
                    }
                RunPhase.READY ->
                    "${world.pieceCount} dominoes. Keep drawing to extend the line, or press Go."
                RunPhase.RUNNING -> "${world.fallenCount()} of ${world.pieceCount} down"
                RunPhase.SETTLED -> {
                    val fallen = world.fallenCount()
                    if (fallen == world.pieceCount) "All $fallen fell. Reset to run it again."
                    else "$fallen of ${world.pieceCount} fell. Reset and close the gap."
                }
            }
    }

@Composable
private fun ControlPanel(
    status: String,
    canGo: Boolean,
    canReset: Boolean,
    canUndo: Boolean,
    onGo: () -> Unit,
    onReset: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
) {
    Column(
        modifier =
            Modifier.width(560.dp)
                .background(Color(0xE6141A2E), RoundedCornerShape(28.dp))
                .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(text = "Topple", fontSize = 34.sp, color = Color.White)
        Text(text = status, fontSize = 22.sp, color = Color(0xFFCBD5F5))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = onGo, enabled = canGo) { Text("Go", fontSize = 24.sp) }
            Button(onClick = onReset, enabled = canReset) { Text("Reset", fontSize = 24.sp) }
            Button(onClick = onUndo, enabled = canUndo) { Text("Undo", fontSize = 24.sp) }
            Button(onClick = onClear, enabled = canUndo) { Text("Clear", fontSize = 24.sp) }
        }
    }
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
