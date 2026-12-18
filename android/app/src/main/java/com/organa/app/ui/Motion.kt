package com.organa.app.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation

// ---------------------------------------------------------------- haptics
/** Short, meaningful taps on the hand: a tick for choices, a confirm for success, a double buzz for alarms. No permission needed. */
class Haptics(private val view: View) {
    private fun go(c: Int) { view.performHapticFeedback(c) }
    fun tick() = go(if (Build.VERSION.SDK_INT >= 27) HapticFeedbackConstants.KEYBOARD_PRESS else HapticFeedbackConstants.VIRTUAL_KEY)
    fun soft() = go(HapticFeedbackConstants.CLOCK_TICK)
    fun success() = go(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
    fun warn() = go(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
    fun heavy() = go(HapticFeedbackConstants.LONG_PRESS)
    fun segment() = go(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
}

@Composable
fun rememberHaptics(): Haptics { val v = LocalView.current; return remember(v) { Haptics(v) } }

// ---------------------------------------------------------------- motion (Material 3 Expressive springs)
/** Expressive spatial spring: a little overshoot, settles fast. */
fun <T> bouncy() = spring<T>(dampingRatio = 0.62f, stiffness = 380f)
fun <T> calm() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

/** Press feedback: the element sinks slightly under the finger and springs back, like a physical key. */
fun Modifier.pressScale(pressed: Float = 0.94f): Modifier = composed {
    var down by remember { mutableStateOf(false) }
    val sc by animateFloatAsState(if (down) pressed else 1f, bouncy(), label = "press")
    this.graphicsLayer { scaleX = sc; scaleY = sc }.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false); down = true
            waitForUpOrCancellation(); down = false
        }
    }
}

/** Items rise and fade in one after another when a screen opens. */
fun Modifier.enter(index: Int): Modifier = composed {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(40L * index.coerceAtMost(10)); p.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 260f)) }
    this.graphicsLayer { alpha = p.value.coerceIn(0f, 1f); translationY = (1 - p.value) * 46f; scaleX = 0.97f + 0.03f * p.value; scaleY = scaleX }
}
