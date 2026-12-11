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
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.toppleroom.app.core.Vec3
import com.toppleroom.app.debug.DebugCommands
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
        val unregister =
            DebugCommands.register(context) { command, argument ->
                when (command) {
                    "go" -> world.go()
                    "reset" -> world.reset()
                    "undo" -> world.undo()
                    "clear" -> world.clear()
                    "demo" -> buildDemoLine(world)
                    "spot" -> parsePoint(argument)?.let { world.addWaypoint(it) }
                    "probe" ->
                        parsePoint(argument)?.let {
                            Log.i(TAG, "probe from $it: ${world.surfaceBelow(it.x, it.z, it.y)}")
                        }
                    else -> Log.w(TAG, "unknown debug command $command")
                }
            }
        onDispose {
            unregister()
            world.dispose()
        }
    }

    LaunchedEffect(Unit) { if (!roomAllowed) askForRoom.launch(SPATIAL_DATA) }

    // Keeps the panel in step with the world.
    LaunchedEffect(roomAllowed) {
        while (true) {
            delay(150)
            phase = world.phase
            canUndo = world.isBuilding && world.waypointCount > 0
            status = statusLine(world, roomAllowed)
        }
    }

    SpatialView(
        modifier =
            Modifier.pointerInput(Unit) {
                detectSpatialTapGesture(context, TargetEntity.any()) { tap ->
                    val content = contentHolder[0] ?: return@detectSpatialTapGesture
                    val target = tap.targetEntity?.getName().orEmpty()
                    if (!target.startsWith(RoomColliders.NAME_PREFIX)) return@detectSpatialTapGesture
                    // The pinch position arrives in view pixels; pieces live in metres in the
                    // stage's own space.
                    val point =
                        content.convertPosition(
                            Vector3(tap.position.x, tap.position.y, tap.position.z),
                            ViewCoordinateSpace.Local,
                            content.localSpatialCoordinateSpace,
                        )
                    Log.i(TAG, "pinch on room at $point (${tap.interactionKind})")
                    world.addWaypoint(point.toVec3())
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

private fun statusLine(world: ToppleWorld, roomAllowed: Boolean): String =
    when {
        !roomAllowed -> "Topple needs permission to see your room's surfaces."
        world.room.chunkCount == 0 -> "Looking at your room"
        else ->
            when (world.phase) {
                RunPhase.EMPTY ->
                    if (world.waypointCount == 0) "Look at a table or the floor and pinch to start a line."
                    else "Now pinch another spot. Dominoes will run up to it."
                RunPhase.READY ->
                    "${world.pieceCount} dominoes. Pinch to extend the line, or press Go."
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
