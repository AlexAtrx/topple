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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.toppleroom.app.core.Vec3
import com.toppleroom.app.debug.DebugCommands
import com.toppleroom.app.world.RunPhase
import com.toppleroom.app.world.ToppleWorld
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.delay

private const val TAG = "Topple.Stage"
private const val SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"
private const val PANEL_ID = "controls"

/** The whole experience: the room-sized play space plus a floating control panel. */
@Composable
fun ToppleStage() {
    val context = LocalContext.current
    val world = remember { ToppleWorld() }
    var phase by remember { mutableStateOf(RunPhase.EMPTY) }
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
            DebugCommands.register(context) { command, _ ->
                when (command) {
                    "go" -> world.go()
                    "reset" -> world.reset()
                    "demo" -> buildDemoLine(world)
                    else -> Log.w(TAG, "unknown debug command $command")
                }
            }
        onDispose {
            unregister()
            world.dispose()
        }
    }

    LaunchedEffect(Unit) { if (!roomAllowed) askForRoom.launch(SPATIAL_DATA) }

    // Wait until the room scan stops changing, then stand up a first line so there is something to play with.
    LaunchedEffect(roomAllowed) {
        var seenRevision = -1
        var quietTicks = 0
        while (true) {
            delay(250)
            if (!roomAllowed) {
                status = "Topple needs permission to see your room's surfaces"
                continue
            }
            val revision = world.room.revision
            if (revision == seenRevision) quietTicks++ else quietTicks = 0
            seenRevision = revision
            if (world.phase == RunPhase.EMPTY && world.room.chunkCount > 0 && quietTicks >= 6) {
                buildDemoLine(world)
                quietTicks = 0
            }
            phase = world.phase
            status =
                when (world.phase) {
                    RunPhase.EMPTY ->
                        if (world.room.chunkCount == 0) "Looking at your room"
                        else "Finding a flat surface"
                    RunPhase.READY -> "${world.pieceCount} dominoes standing. Press Go."
                    RunPhase.RUNNING -> "${world.fallenCount()} of ${world.pieceCount} down"
                    RunPhase.SETTLED -> "${world.fallenCount()} of ${world.pieceCount} fell"
                }
        }
    }

    SpatialView(
        initial = { content, attachments ->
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
        update = { _, _ -> if (roomAllowed) world.attach() },
        attachments = {
            AttachmentPanel(PANEL_ID) {
                ControlPanel(
                    status = status,
                    canGo = phase == RunPhase.READY,
                    canReset = phase == RunPhase.RUNNING || phase == RunPhase.SETTLED,
                    onGo = { world.go() },
                    onReset = { world.reset() },
                )
            }
        },
    )
}

@Composable
private fun ControlPanel(
    status: String,
    canGo: Boolean,
    canReset: Boolean,
    onGo: () -> Unit,
    onReset: () -> Unit,
) {
    Column(
        modifier =
            Modifier.width(520.dp)
                .background(Color(0xE6141A2E), RoundedCornerShape(28.dp))
                .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(text = "Topple", fontSize = 34.sp, color = Color.White)
        Text(text = status, fontSize = 22.sp, color = Color(0xFFCBD5F5))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = onGo, enabled = canGo) { Text("Go", fontSize = 24.sp) }
            Button(onClick = onReset, enabled = canReset) { Text("Reset", fontSize = 24.sp) }
        }
    }
}

/**
 * Stands a gently curving line on the widest flat surface in front of the user.
 *
 * Temporary: this is the stand-in for hand placement while the core loop is being proven.
 */
private fun buildDemoLine(world: ToppleWorld) {
    val row = widestFlatRow(world)
    if (row == null) {
        Log.w(TAG, "no flat surface found in front of the user")
        return
    }
    val (z, xStart, xEnd) = row
    val steps = 40
    val waypoints =
        (0..steps).map { i ->
            val t = i.toFloat() / steps
            Vec3(xStart + (xEnd - xStart) * t, 0f, z + 0.07f * sin(2.0 * PI * t).toFloat())
        }
    val placed = world.buildDominoLine(waypoints)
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

@Suppress("unused") private fun unusedMathAnchor() = sqrt(1f) // keeps kotlin.math imports stable while iterating
