package com.local.slidebox.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import com.local.slidebox.data.model.PhotoItem
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

private enum class SwipeCommit { Previous, Next, Delete }

@Composable
fun GesturePhotoCard(
    photo: PhotoItem?,
    previousPhoto: PhotoItem?,
    nextPhoto: PhotoItem?,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    onSwipeTopRight: () -> Unit,
    onTopRightCommitted: () -> Unit,
    modifier: Modifier = Modifier
) {
    var drag by remember(photo?.id) { mutableStateOf(Offset.Zero) }
    var commit by remember(photo?.id) { mutableStateOf<SwipeCommit?>(null) }
    var isAnimating by remember(photo?.id) { mutableStateOf(false) }
    val animatedOffset = remember(photo?.id) { Animatable(Offset.Zero, OffsetVectorConverter) }
    val animatedScale = remember(photo?.id) { Animatable(1f) }
    val scope = rememberCoroutineScope()

    val displayOffset = if (isAnimating) animatedOffset.value else drag
    val activeCommit = commit
    val isTopRightDrag = activeCommit == SwipeCommit.Delete || (displayOffset.x > 8f && displayOffset.y < -8f)
    val isHorizontalDrag = activeCommit == SwipeCommit.Previous ||
        activeCommit == SwipeCommit.Next ||
        (abs(displayOffset.x) > 8f && abs(displayOffset.x) > abs(displayOffset.y))
    val horizontalProgress = (abs(displayOffset.x) / 360f).coerceIn(0f, 1f)
    val topRightProgress = topRightProgress(displayOffset)
    val revealProgress = if (isTopRightDrag) topRightProgress else if (isHorizontalDrag) horizontalProgress else 0f
    val underlayPhoto = when {
        isTopRightDrag -> nextPhoto
        activeCommit == SwipeCommit.Previous -> previousPhoto
        activeCommit == SwipeCommit.Next -> nextPhoto
        isHorizontalDrag && displayOffset.x > 0f -> previousPhoto
        isHorizontalDrag && displayOffset.x < 0f -> nextPhoto
        else -> null
    }
    val showUnderlay = revealProgress > 0f && underlayPhoto != null
    val overlayAlpha = if (isTopRightDrag) {
        overlayAlphaForTopRight(topRightProgress)
    } else {
        (1f - horizontalProgress).coerceIn(0f, 1f)
    }
    val dragScale = if (isTopRightDrag) 1f - topRightProgress * 0.34f else 1f
    val displayScale = if (isAnimating) animatedScale.value else dragScale

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(photo?.id, widthPx, heightPx) {
                    detectDragGestures(
                        onDragStart = {
                            if (!isAnimating) {
                                drag = Offset.Zero
                                commit = null
                            }
                        },
                        onDragEnd = {
                            if (isAnimating) return@detectDragGestures
                            val horizontal = drag.x
                            val vertical = drag.y
                            val nextCommit = when {
                                horizontal > 150f && vertical < -150f -> SwipeCommit.Delete
                                abs(horizontal) > 140f && abs(horizontal) > abs(vertical) -> {
                                    val horizontalCommit = if (horizontal < 0) SwipeCommit.Next else SwipeCommit.Previous
                                    val hasTarget = if (horizontalCommit == SwipeCommit.Next) nextPhoto != null else previousPhoto != null
                                    if (hasTarget) horizontalCommit else null
                                }
                                else -> null
                            }
                            scope.launch {
                                if (nextCommit == null) {
                                    isAnimating = true
                                    animatedOffset.snapTo(drag)
                                    animatedScale.snapTo(dragScale)
                                    drag = Offset.Zero
                                    joinAll(
                                        launch {
                                            animatedOffset.animateTo(
                                                Offset.Zero,
                                                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                                            )
                                        },
                                        launch {
                                            animatedScale.animateTo(
                                                1f,
                                                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                                            )
                                        }
                                    )
                                    isAnimating = false
                                } else {
                                    commit = nextCommit
                                    isAnimating = true
                                    animatedOffset.snapTo(drag)
                                    animatedScale.snapTo(dragScale)
                                    val targetOffset = exitTarget(nextCommit, drag, widthPx, heightPx)
                                    val targetScale = if (nextCommit == SwipeCommit.Delete) 0.48f else 1f
                                    val duration = if (nextCommit == SwipeCommit.Delete) 260 else 220
                                    if (nextCommit == SwipeCommit.Delete) onTopRightCommitted()
                                    joinAll(
                                        launch {
                                            animatedOffset.animateTo(
                                                targetOffset,
                                                animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing)
                                            )
                                        },
                                        launch {
                                            animatedScale.animateTo(
                                                targetScale,
                                                animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing)
                                            )
                                        }
                                    )
                                    when (nextCommit) {
                                        SwipeCommit.Previous -> onSwipeLeft()
                                        SwipeCommit.Next -> onSwipeRight()
                                        SwipeCommit.Delete -> onSwipeTopRight()
                                    }
                                    // Keep the old photo off-screen until the state switches to the next item.
                                }
                            }
                        },
                        onDragCancel = {
                            if (isAnimating) return@detectDragGestures
                            scope.launch {
                                isAnimating = true
                                animatedOffset.snapTo(drag)
                                animatedScale.snapTo(dragScale)
                                drag = Offset.Zero
                                joinAll(
                                    launch {
                                        animatedOffset.animateTo(
                                            Offset.Zero,
                                            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                                        )
                                    },
                                    launch {
                                        animatedScale.animateTo(
                                            1f,
                                            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                                        )
                                    }
                                )
                                isAnimating = false
                            }
                        }
                    ) { change, dragAmount ->
                        if (!isAnimating) {
                            change.consume()
                            drag += dragAmount
                        }
                    }
                }
        ) {
            if (showUnderlay) {
                PhotoViewer(photo = underlayPhoto)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = overlayAlpha))
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = displayOffset.x
                        translationY = displayOffset.y
                        scaleX = displayScale
                        scaleY = displayScale
                        rotationZ = if (isTopRightDrag) displayOffset.x / 44f else displayOffset.x / 90f
                    }
            ) {
                PhotoViewer(photo = photo, drawBackground = false)
            }
        }
    }
}

private fun topRightProgress(drag: Offset): Float {
    if (drag.x <= 0f || drag.y >= 0f) return 0f
    val horizontal = (drag.x / 520f).coerceIn(0f, 1f)
    val vertical = (abs(drag.y) / 520f).coerceIn(0f, 1f)
    return min(1f, (horizontal + vertical) / 2f)
}

private fun overlayAlphaForTopRight(progress: Float): Float {
    val fadeProgress = ((progress - 0.80f) / 0.20f).coerceIn(0f, 1f)
    return 1f - fadeProgress
}

private fun exitTarget(commit: SwipeCommit, drag: Offset, widthPx: Float, heightPx: Float): Offset {
    return when (commit) {
        SwipeCommit.Previous -> Offset(widthPx * 1.18f, drag.y * 0.35f)
        SwipeCommit.Next -> Offset(-widthPx * 1.18f, drag.y * 0.35f)
        SwipeCommit.Delete -> Offset(widthPx * 0.72f, -heightPx * 0.58f)
    }
}

private val OffsetVectorConverter = TwoWayConverter<Offset, AnimationVector2D>(
    convertToVector = { offset -> AnimationVector2D(offset.x, offset.y) },
    convertFromVector = { vector -> Offset(vector.v1, vector.v2) }
)
