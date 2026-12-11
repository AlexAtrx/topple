package com.toppleroom.app.ui

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.toppleroom.app.core.PanelFrame
import com.toppleroom.app.core.Vec3

private const val TAG = "Topple.Panel"

/** How the control panel was last laid out: its size and where its parts are, in panel pixels. */
internal class PanelLayout {
    var size = IntSize.Zero

    /** The middle of each button, by its label, and of the title. */
    val parts = LinkedHashMap<String, Offset>()

    /** Where the panel pixel [at] is in the room when the panel floats as [frame]. */
    fun inRoom(frame: PanelFrame, at: Offset): Vec3 =
        frame.pointAt(at.x / size.width * 2f - 1f, 1f - at.y / size.height * 2f)
}

/**
 * The floating panel: what to do next, and the four buttons.
 *
 * @param canPlace true while the player may put pieces down.
 * @param placingBell true while the next pinch on the room stands the bell there.
 * @param layout filled in with where things ended up, for debugging and scripted tests.
 * @param onSized told the panel's size in pixels whenever it changes.
 * @param onPinch told true when a pinch lands on the panel and false when it is released.
 */
@Composable
internal fun ControlPanel(
    status: String,
    canGo: Boolean,
    canReset: Boolean,
    canUndo: Boolean,
    canPlace: Boolean,
    placingBell: Boolean,
    layout: PanelLayout,
    onSized: (IntSize) -> Unit,
    onPinch: (Boolean) -> Unit,
    onGo: () -> Unit,
    onReset: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onBellTool: (Boolean) -> Unit,
) {
    Column(
        modifier =
            Modifier.width(560.dp)
                .onGloballyPositioned {
                    if (it.size != layout.size) {
                        layout.size = it.size
                        onSized(it.size)
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    Log.i(TAG, "pinch on the panel at ${event.changes.firstOrNull()?.position}")
                                    onPinch(true)
                                }
                                PointerEventType.Release -> onPinch(false)
                            }
                        }
                    }
                }
                .background(Color(0xE6141A2E), RoundedCornerShape(28.dp))
                .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(Modifier.onGloballyPositioned { layout.parts["title"] = it.boundsInRoot().center }) {
            Text(text = "Topple", fontSize = 34.sp, color = Color.White)
        }
        Text(text = status, fontSize = 22.sp, color = Color(0xFFCBD5F5))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PanelButton("Go", canGo, layout, onGo)
            PanelButton("Reset", canReset, layout, onReset)
            PanelButton("Undo", canUndo, layout, onUndo)
            PanelButton("Clear", canUndo, layout, onClear)
        }
        // What the next pinch on the room puts down. Dominoes unless one of these is switched on.
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.onGloballyPositioned { layout.parts["Bell"] = it.boundsInRoot().center }) {
                Button(
                    onClick = {
                        Log.i(TAG, "button Bell pressed")
                        onBellTool(!placingBell)
                    },
                    enabled = canPlace,
                    // Lit up while the next pinch will stand the bell.
                    colors =
                        if (placingBell) ButtonDefaults.buttonColors(Color(0xFFFFC233), Color(0xFF1A1405))
                        else ButtonDefaults.buttonColors(),
                ) {
                    Text(if (placingBell) "Pinch a spot for the bell" else "Bell", fontSize = 24.sp)
                }
            }
        }
    }
}

@Composable
private fun PanelButton(label: String, enabled: Boolean, layout: PanelLayout, onClick: () -> Unit) {
    Box(Modifier.onGloballyPositioned { layout.parts[label] = it.boundsInRoot().center }) {
        Button(
            onClick = {
                // Scripted tests wait for this line to know that a pinch reached the button.
                Log.i(TAG, "button $label pressed")
                onClick()
            },
            enabled = enabled,
        ) {
            Text(label, fontSize = 24.sp)
        }
    }
}
