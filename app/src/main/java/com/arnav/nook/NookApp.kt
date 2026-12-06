package com.arnav.nook

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.arnav.nook.chat.ChatScreen
import com.arnav.nook.chat.SearchScreen
import com.arnav.nook.chat.StarredScreen
import com.arnav.nook.data.db.PeerEntity
import com.arnav.nook.pairing.IntroScreen
import com.arnav.nook.pairing.PairingScreen
import com.arnav.nook.settings.MyCodeScreen
import com.arnav.nook.settings.SettingsScreen
import kotlinx.coroutines.flow.map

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

    val state = loaded
    if (state == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    // 0 = welcome, 1 = pairing, 2 = paired. Cross-fade between them.
    val stage = when {
        state.peer != null -> 2
        !introSeen -> 0
        else -> 1
    }
    Crossfade(targetState = stage, animationSpec = tween(350), label = "stage") { st ->
        when (st) {
            0 -> IntroScreen(onDone = { container.settings.setIntroSeen(true) })
            1 -> PairingScreen(onPaired = { container.startRelayIfPaired(context) })
            else -> state.peer?.let { Paired(it) } ?: Box(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Paired(peer: PeerEntity) {
    var screen by rememberSaveable { mutableStateOf(Screen.Chat) }
    var jumpTo by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = screen != Screen.Chat) { screen = Screen.Chat }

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
            )
            Screen.MyCode -> MyCodeScreen(onBack = { screen = Screen.Chat })
            Screen.Search -> SearchScreen(peerName = peer.name, onBack = { screen = Screen.Chat }, onOpen = openInChat)
            Screen.Starred -> StarredScreen(peerName = peer.name, onBack = { screen = Screen.Chat }, onOpen = openInChat)
        }
    }
}
