package app.phony.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Phony over whatever is on the screen. It slides up, and slides away again once [open] is false, then calls [onGone]. */
@Composable
fun Popup(open: Boolean, onOutside: () -> Unit, onGone: () -> Unit, content: @Composable () -> Unit) {
    val up = remember { Animatable(0f) }
    LaunchedEffect(open) {
        if (open) up.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) else { up.animateTo(0f, tween(180)); onGone() }
    }
    val outside by rememberUpdatedState(onOutside)
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = .6f * up.value) }) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { outside() } }.semantics { contentDescription = "Close Phony"; onClick { outside(); true } })
        val gap = if (maxHeight < 500.dp) 8.dp else 44.dp
        Box(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = gap).fillMaxSize()
                .graphicsLayer { translationY = (1 - up.value) * size.height }
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(C.ground)
                // Touches on empty places stay in here.
                .pointerInput(Unit) { detectTapGestures { } },
        ) { content() }
    }
}

/** Shows the screen on top. A new one comes in from the right, and going back takes it away again. */
@Composable
fun <S : Any> Pages(top: S, depth: Int, content: @Composable (S) -> Unit) {
    var before by remember { mutableIntStateOf(depth) }
    val deeper = depth >= before
    SideEffect { before = depth }
    AnimatedContent(top, Modifier.fillMaxSize(), transitionSpec = {
        val way = if (deeper) 1 else -1
        (slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 8 * way } + fadeIn(tween(160)))
            .togetherWith(slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 8 * way } + fadeOut(tween(160))).apply { targetContentZIndex = depth.toFloat() }
    }, label = "pages", contentKey = { System.identityHashCode(it) }) { content(it) }
}
