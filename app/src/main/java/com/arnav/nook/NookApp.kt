package com.arnav.nook

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.arnav.nook.chat.ChatScreen
import com.arnav.nook.chat.SearchScreen
import com.arnav.nook.chat.StarredScreen
import com.arnav.nook.data.db.PeerEntity
import com.arnav.nook.pairing.IntroScreen
import com.arnav.nook.pairing.PairingScreen
import com.arnav.nook.settings.MyCodeScreen
import com.arnav.nook.settings.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlin.coroutines.cancellation.CancellationException

private enum class Screen { Chat, Settings, MyCode, Search, Starred }

/** Wraps the peer so "still loading" (null) differs from "not paired" (Loaded(null)). */
private class Loaded(val peer: PeerEntity?)

private fun Screen.depth() = when (this) {
    Screen.Chat -> 0
    Screen.Settings, Screen.Search, Screen.Starred -> 1
    Screen.MyCode -> 2
}

@Composable
fun NookApp() {
    val context = LocalContext.current
    val container = context.appContainer
    val loaded by remember { container.chat.peer.map { Loaded(it) } }.collectAsState(initial = null)
    val introSeen by container.settings.introSeen.collectAsState()
    val repairing by container.repairing.collectAsState()

    val state = loaded
    if (state == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    // 0 = welcome, 1 = pairing, 2 = paired. Cross-fade between them.
    val stage = when {
        state.peer != null && !repairing -> 2
        !introSeen -> 0
        else -> 1
    }
    Crossfade(targetState = stage, animationSpec = tween(350), label = "stage") { st ->
        when (st) {
            0 -> IntroScreen(onDone = { container.settings.setIntroSeen(true) })
            1 -> PairingScreen(
                onPaired = {
                    if (container.repairing.value) {
                        // New topics and keys: restart the receiver so it listens on the new inbox.
                        com.arnav.nook.transport.RelayService.stop(context)
                        container.repairing.value = false
                    }
                    container.startRelayIfPaired(context)
                },
                onCancel = if (repairing) ({ container.repairing.value = false }) else null,
            )
            else -> state.peer?.let { Paired(it) } ?: Box(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Paired(peer: PeerEntity) {
    var screen by rememberSaveable { mutableStateOf(Screen.Chat) }
    var jumpTo by rememberSaveable { mutableStateOf<String?>(null) }

    // Predictive back: while you swipe back, the screen shrinks a little to preview going to the chat.
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = screen != Screen.Chat) { events ->
        try {
            events.collect { backProgress = it.progress }
            screen = Screen.Chat
        } catch (e: CancellationException) {
            backProgress = 0f
            throw e
        }
    }
    // Keep the shrink while the old screen slides away, then reset.
    LaunchedEffect(screen) {
        if (screen == Screen.Chat && backProgress > 0f) {
            delay(400)
            backProgress = 0f
        }
    }

    val openInChat: (String) -> Unit = { id ->
        jumpTo = id
        screen = Screen.Chat
    }

    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            val forward = targetState.depth() > initialState.depth()
            val dir = if (forward) 1 else -1
            (slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { w -> dir * w / 3 } + fadeIn(tween(260)))
                .togetherWith(
                    slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { w -> -dir * w / 6 } + fadeOut(tween(200))
                )
                .using(SizeTransform(clip = false))
        },
        label = "screen",
    ) { target ->
        val backPreview = if (target != Screen.Chat) {
            Modifier.graphicsLayer {
                val p = backProgress
                val s = 1f - 0.08f * p
                scaleX = s
                scaleY = s
                translationX = 24.dp.toPx() * p
                shape = RoundedCornerShape((28 * p).dp)
                clip = p > 0f
            }
        } else {
            Modifier
        }
        Box(backPreview) {
        when (target) {
            Screen.Chat -> ChatScreen(
                peer = peer,
                jumpTo = jumpTo,
                onJumpHandled = { jumpTo = null },
                onOpenSettings = { screen = Screen.Settings },
                onShowMyCode = { screen = Screen.MyCode },
                onSearch = { screen = Screen.Search },
                onStarred = { screen = Screen.Starred },
            )
            Screen.Settings -> SettingsScreen(
                peer = peer,
                onBack = { screen = Screen.Chat },
                onShowMyCode = { screen = Screen.MyCode },
                onSearch = { screen = Screen.Search },
            )
            Screen.MyCode -> MyCodeScreen(onBack = { screen = Screen.Chat })
            Screen.Search -> SearchScreen(peerName = peer.name, onBack = { screen = Screen.Chat }, onOpen = openInChat)
            Screen.Starred -> StarredScreen(peerName = peer.name, onBack = { screen = Screen.Chat }, onOpen = openInChat)
        }
        }
    }
}
