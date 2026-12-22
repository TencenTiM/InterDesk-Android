package com.interdesk.android.viewer.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Tactile spring press scale feedback for 120Hz displays. */
@Composable
fun Modifier.bouncyPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.96f
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pressScale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Smooth native horizontal push/pop transition for detail and sub-pages. */
fun pushPopTransition(isForward: Boolean): ContentTransform = if (isForward) {
    (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { (it * 0.28f).toInt() } +
        fadeIn(tween(220))) togetherWith
        (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -(it * 0.14f).toInt() } +
            fadeOut(tween(180)))
} else {
    (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -(it * 0.18f).toInt() } +
        fadeIn(tween(220))) togetherWith
        (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { (it * 0.28f).toInt() } +
            fadeOut(tween(180)))
}

/** Airy directional cross-fade transition for bottom navigation tabs. */
fun tabSwitchTransition(direction: Int): ContentTransform =
    (slideInHorizontally(tween(210, easing = FastOutSlowInEasing)) { direction * (it * 0.05f).toInt() } +
        fadeIn(tween(190))) togetherWith
        (slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -direction * (it * 0.04f).toInt() } +
            fadeOut(tween(140)))

/** Smooth zoom-fade transition when entering or leaving full-screen remote desktop. */
fun remoteSessionTransition(entering: Boolean): ContentTransform = if (entering) {
    (fadeIn(tween(240)) + scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.96f)) togetherWith
        fadeOut(tween(180))
} else {
    fadeIn(tween(220)) togetherWith
        (fadeOut(tween(200)) + scaleOut(tween(220, easing = FastOutSlowInEasing), targetScale = 0.96f))
}
