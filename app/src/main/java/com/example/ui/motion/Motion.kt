package com.example.ui.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/**
 * Centralized motion tokens and reduced-motion utilities for Obsidian Key.
 *
 * Calm, precise timing (120–250 ms) with smooth easing and zero bounce or overshoot.
 * When system animator duration scale is 0 ("Remove animations"), durations collapse to 0 ms.
 */
object Motion {
    const val PinDotMs = 120
    const val UnlockGlowMs = 140
    const val FastMs = 150
    const val LockFadeMs = 150
    const val StandardMs = 200
    const val UnlockEnterMs = 250
    const val ErrorFadeBackMs = 250
    const val ShakeTotalMs = 300

    const val ErrorFadeHoldMs = 1_500L
    const val CopyCheckHoldMs = 1_000L
    const val SaveCheckHoldMs = 220L

    val UnlockSlideOffsetDp: Dp = 16.dp
    const val ShakeAmplitudeDp: Float = 8f

    /** Smooth emphasized decelerate curve — crisp settle without bounce or overshoot. */
    val EmphasizedEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardEasing: Easing = FastOutSlowInEasing

    fun isReducedMotion(context: Context): Boolean {
        return runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }

    fun duration(ms: Int, reducedMotion: Boolean): Int = if (reducedMotion) 0 else ms

    fun <T> tweenSpec(
        durationMillis: Int,
        reducedMotion: Boolean,
        easing: Easing = EmphasizedEasing,
    ): TweenSpec<T> = tween(
        durationMillis = duration(durationMillis, reducedMotion),
        easing = easing,
    )
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { Motion.isReducedMotion(context) }
}

/**
 * Small, controlled horizontal shake (3 oscillations, ±8 dp over ~300 ms) for wrong password/PIN.
 * Purely graphical offset — never blocks input, and collapses to a no-op under reduced motion.
 */
fun Modifier.horizontalShake(
    triggerKey: Int,
    reducedMotion: Boolean,
): Modifier = composed {
    val offsetDp = remember { Animatable(0f) }
    val density = LocalDensity.current

    LaunchedEffect(triggerKey, reducedMotion) {
        if (triggerKey <= 0 || reducedMotion) {
            offsetDp.snapTo(0f)
            return@LaunchedEffect
        }
        val amp = Motion.ShakeAmplitudeDp
        offsetDp.snapTo(0f)
        offsetDp.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = Motion.ShakeTotalMs
                (-amp) at 45 using Motion.StandardEasing
                amp at 95 using Motion.StandardEasing
                (-amp) at 145 using Motion.StandardEasing
                amp at 195 using Motion.StandardEasing
                (-amp * 0.65f) at 245 using Motion.StandardEasing
                0f at Motion.ShakeTotalMs using Motion.EmphasizedEasing
            },
        )
    }

    this.graphicsLayer {
        translationX = with(density) { offsetDp.value.dp.toPx() }
    }
}

/**
 * Tracks a transient danger-red highlight that activates on [errorTrigger] and automatically
 * fades back to normal after [Motion.ErrorFadeHoldMs] (1.5 s) or immediately when [isErrorPresent] clears.
 */
@Composable
fun rememberTransientErrorHighlight(
    errorTrigger: Int,
    isErrorPresent: Boolean,
): Boolean {
    var active by remember { mutableStateOf(false) }

    LaunchedEffect(errorTrigger) {
        if (errorTrigger > 0) {
            active = true
            delay(Motion.ErrorFadeHoldMs)
            active = false
        }
    }

    LaunchedEffect(isErrorPresent) {
        if (!isErrorPresent) {
            active = false
        }
    }

    return active
}

/**
 * Reusable copy icon button that fires [HapticsHelper.contextClick] and crossfades the copy icon
 * to a teal check mark for ~1 s before crossfading back. Always stays tappable while animating.
 */
@Composable
fun CopyIconButton(
    contentDescription: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    idleTint: Color = VaultTheme.colors.textSecondary,
    testTagName: String? = null,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val reducedMotion = rememberReducedMotion()
    var copiedTick by remember { mutableIntStateOf(0) }
    var showCheck by remember { mutableStateOf(false) }

    LaunchedEffect(copiedTick) {
        if (copiedTick > 0) {
            showCheck = true
            delay(Motion.CopyCheckHoldMs)
            showCheck = false
        }
    }

    IconButton(
        onClick = {
            HapticsHelper.contextClick(view)
            copiedTick += 1
            onCopy()
        },
        modifier = modifier
            .minimumInteractiveComponentSize()
            .let { if (testTagName != null) it.testTag(testTagName) else it },
    ) {
        Crossfade(
            targetState = showCheck,
            animationSpec = Motion.tweenSpec(Motion.FastMs, reducedMotion, Motion.StandardEasing),
            label = "copy_icon_crossfade",
        ) { copied ->
            Icon(
                imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                contentDescription = contentDescription,
                tint = if (copied) colors.accent else idleTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
