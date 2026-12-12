package com.toppleroom.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonColors
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.toppleroom.app.core.PanelParts
import com.toppleroom.app.core.Stars

/** The buttons of the panel, by the label each one carries. */
internal object PanelButtons {
    const val GO = "Go"
    const val RESET = "Reset"
    const val UNDO = "Undo"
    const val CLEAR = "Clear"
    const val BELL = "Bell"
    const val CHALLENGE = "Challenge"
    const val FREE_PLAY = "Free play"

    /** Asks again to see the room, while the game's own board stands in for it. */
    const val ROOM = "My room"

    /** The line of text above the buttons. Not a button: a safe place to rest a test's gaze. */
    const val STATUS = "status"

    val ALL = setOf(GO, RESET, UNDO, CLEAR, BELL, CHALLENGE, FREE_PLAY, ROOM)
}

/**
 * The bar at the top of the player's view: one or two lines saying what to do next, and the
 * buttons in a row.
 *
 * @param stars how many stars a finished challenge earned, drawn large beside the text; null
 *   when there is nothing to score.
 * @param enabled the buttons that can be pressed right now.
 * @param placingBell true while the next pinch on the room stands the bell there.
 * @param onBoard true while the game's own board stands in for the room: offers to use the room.
 * @param beckon the button the player should press next, which slowly pulses; null for none.
 * @param inChallenge true while a challenge is being played, which changes what the second row
 *   offers.
 * @param parts filled in with where everything ended up, so that a pinch can be matched to a
 *   button from outside and scripted tests know where to aim.
 * @param onSized told the panel's size in pixels whenever it changes.
 * @param onPinch told true when a pinch lands on the panel and false when it is released.
 * @param onPress told the label of a button when it is pressed.
 */
@Composable
internal fun ControlPanel(
    status: String,
    stars: Int?,
    enabled: Set<String>,
    placingBell: Boolean,
    inChallenge: Boolean,
    onBoard: Boolean,
    beckon: String?,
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (stars != null) {
                    // The score of a finished challenge, large enough to read from across the room.
                    Row {
                        Text(text = "★".repeat(stars), fontSize = 40.sp, color = Color(0xFFFFC233))
                        Text(text = "★".repeat(Stars.MOST - stars), fontSize = 40.sp, color = Color(0xFF465072))
                    }
                }
                Text(text = status, fontSize = 22.sp, color = Color(0xFFDCE4FA))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (label in listOf(PanelButtons.GO, PanelButtons.RESET, PanelButtons.UNDO, PanelButtons.CLEAR)) {
                PanelButton(label, label, label in enabled, parts, onPress, colors = colorsFor(label, beckon))
            }
            // At the end of the shorter row: the second one is full while a challenge is played.
            if (onBoard) {
                PanelButton(PanelButtons.ROOM, PanelButtons.ROOM, PanelButtons.ROOM in enabled, parts, onPress)
            }
        }
        // What to build toward: a bell of the player's own, or a challenge set by the room.
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            PanelButton(
                PanelButtons.BELL,
                PanelButtons.BELL,
                PanelButtons.BELL in enabled,
                parts,
                onPress,
                // Lit up while the next pinch will stand the bell.
                colors =
                    if (placingBell) ButtonDefaults.buttonColors(Color(0xFFFFC233), Color(0xFF1A1405))
                    else ButtonDefaults.buttonColors(),
            )
            PanelButton(
                PanelButtons.CHALLENGE,
                if (inChallenge) "Next challenge" else PanelButtons.CHALLENGE,
                PanelButtons.CHALLENGE in enabled,
                parts,
                onPress,
                colors = colorsFor(PanelButtons.CHALLENGE, beckon),
            )
            if (inChallenge) {
                PanelButton(PanelButtons.FREE_PLAY, PanelButtons.FREE_PLAY, PanelButtons.FREE_PLAY in enabled, parts, onPress)
            }
        }
    }
}

/** The usual colours, or a slow golden pulse for the button the player should press next. */
@Composable
private fun colorsFor(name: String, beckon: String?): ButtonColors {
    if (name != beckon) return ButtonDefaults.buttonColors()
    val glow by
        rememberInfiniteTransition(label = "beckon")
            .animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(durationMillis = 650), RepeatMode.Reverse),
                label = "glow",
            )
    return ButtonDefaults.buttonColors(lerp(Color(0xFFFFB300), Color(0xFFFFE6A0), glow), Color(0xFF1A1405))
}

/** One button. [name] is what it is called in code and tests; [label] is what it says. */
@Composable
private fun PanelButton(
    name: String,
    label: String,
    enabled: Boolean,
    parts: PanelParts,
    onPress: (String) -> Unit,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
) {
    Box(Modifier.recordedAs(parts, name)) {
        Button(onClick = { onPress(name) }, enabled = enabled, colors = colors) {
            Text(label, fontSize = 24.sp)
        }
    }
}

/** Records where this part of the panel ends up, under [name]. */
private fun Modifier.recordedAs(parts: PanelParts, name: String): Modifier = onGloballyPositioned {
    val box = it.boundsInRoot()
    parts.place(name, box.left, box.top, box.right, box.bottom)
}
