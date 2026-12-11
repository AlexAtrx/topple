package com.toppleroom.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.toppleroom.app.core.PanelParts

/** The buttons of the panel, by the label each one carries. */
internal object PanelButtons {
    const val GO = "Go"
    const val RESET = "Reset"
    const val UNDO = "Undo"
    const val CLEAR = "Clear"
    const val BELL = "Bell"

    /** The line of text above the buttons. Not a button: a safe place to rest a test's gaze. */
    const val STATUS = "status"

    val ALL = setOf(GO, RESET, UNDO, CLEAR, BELL)
}

/**
 * The bar at the top of the player's view: one or two lines saying what to do next, and the
 * buttons in a row.
 *
 * @param enabled the buttons that can be pressed right now.
 * @param placingBell true while the next pinch on the room stands the bell there.
 * @param parts filled in with where everything ended up, so that a pinch can be matched to a
 *   button from outside and scripted tests know where to aim.
 * @param onSized told the panel's size in pixels whenever it changes.
 * @param onPinch told true when a pinch lands on the panel and false when it is released.
 * @param onPress told the label of a button when it is pressed.
 */
@Composable
internal fun ControlPanel(
    status: String,
    enabled: Set<String>,
    placingBell: Boolean,
    parts: PanelParts,
    onSized: (IntSize) -> Unit,
    onPinch: (Boolean) -> Unit,
    onPress: (String) -> Unit,
) {
    Column(
        modifier =
            Modifier.width(640.dp)
                .onGloballyPositioned {
                    if (it.size.width.toFloat() != parts.width || it.size.height.toFloat() != parts.height) {
                        parts.resize(it.size.width.toFloat(), it.size.height.toFloat())
                        onSized(it.size)
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            when (awaitPointerEvent(PointerEventPass.Initial).type) {
                                PointerEventType.Press -> onPinch(true)
                                PointerEventType.Release -> onPinch(false)
                            }
                        }
                    }
                }
                .background(Color(0xE6141A2E), RoundedCornerShape(26.dp))
                .padding(horizontal = 26.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Always room for two lines, so the buttons do not jump when the text gets longer.
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 62.dp).recordedAs(parts, PanelButtons.STATUS),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(text = status, fontSize = 22.sp, color = Color(0xFFDCE4FA))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (label in listOf(PanelButtons.GO, PanelButtons.RESET, PanelButtons.UNDO, PanelButtons.CLEAR)) {
                Box(Modifier.recordedAs(parts, label)) {
                    Button(onClick = { onPress(label) }, enabled = label in enabled) {
                        Text(label, fontSize = 24.sp)
                    }
                }
            }
            Box(Modifier.recordedAs(parts, PanelButtons.BELL)) {
                Button(
                    onClick = { onPress(PanelButtons.BELL) },
                    enabled = PanelButtons.BELL in enabled,
                    // Lit up while the next pinch will stand the bell.
                    colors =
                        if (placingBell) ButtonDefaults.buttonColors(Color(0xFFFFC233), Color(0xFF1A1405))
                        else ButtonDefaults.buttonColors(),
                ) {
                    Text(PanelButtons.BELL, fontSize = 24.sp)
                }
            }
        }
    }
}

/** Records where this part of the panel ends up, under [name]. */
private fun Modifier.recordedAs(parts: PanelParts, name: String): Modifier = onGloballyPositioned {
    val box = it.boundsInRoot()
    parts.place(name, box.left, box.top, box.right, box.bottom)
}
