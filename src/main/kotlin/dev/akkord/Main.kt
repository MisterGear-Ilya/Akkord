package dev.akkord

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement as ComposeWindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.akkord.ui.App
import dev.akkord.ui.AppViewModel
import dev.akkord.ui.WindowPlacement
import dev.akkord.ui.WindowPlacementStore
import java.awt.Component
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

fun main() = application {
    val vm = remember { AppViewModel() }
    val screens = remember { WindowPlacementStore.availableScreens() }
    val initial = remember {
        WindowPlacementStore.initial(
            saved = WindowPlacementStore.load(),
            screens = screens,
        )
    }
    val windowScreen = remember(screens, initial) {
        screens.firstOrNull {
            it.contains(initial.x + initial.width / 2, initial.y + initial.height / 2)
        } ?: screens.firstOrNull()
    }
    val minimumWindowSize = remember(windowScreen) {
        if (windowScreen == null) Dimension(900, 600)
        else Dimension(
            minOf(900, (windowScreen.width - 16).coerceAtLeast(1)),
            minOf(600, (windowScreen.height - 16).coerceAtLeast(1)),
        )
    }
    val windowState = rememberWindowState(
        position = WindowPosition.Absolute(initial.x.dp, initial.y.dp),
        size = DpSize(initial.width.dp, initial.height.dp),
        placement = if (initial.maximized) ComposeWindowPlacement.Maximized else ComposeWindowPlacement.Floating,
    )
    val lastFloatingPlacement = remember { mutableStateOf(initial.copy(maximized = false)) }
    val placementBeforeFullscreen = remember { mutableStateOf(ComposeWindowPlacement.Floating) }

    LaunchedEffect(windowState.position, windowState.size, windowState.placement) {
        val position = windowState.position
        if (windowState.placement == ComposeWindowPlacement.Floating && position is WindowPosition.Absolute) {
            val size = windowState.size
            lastFloatingPlacement.value = WindowPlacement(
                x = position.x.value.roundToInt(),
                y = position.y.value.roundToInt(),
                width = size.width.value.roundToInt(),
                height = size.height.value.roundToInt(),
            )
        }
    }

    fun persistWindow() {
        val position = windowState.position
        val size = windowState.size
        val fullscreen = windowState.placement == ComposeWindowPlacement.Fullscreen
        val maximized = windowState.placement == ComposeWindowPlacement.Maximized
        val savedPosition = when {
            fullscreen || maximized -> lastFloatingPlacement.value
            position is WindowPosition.Absolute -> WindowPlacement(
                x = position.x.value.roundToInt(),
                y = position.y.value.roundToInt(),
                width = size.width.value.roundToInt(),
                height = size.height.value.roundToInt(),
            )
            else -> lastFloatingPlacement.value
        }

        // Полноэкранный режим не запоминаем как постоянный: при следующем
        // запуске окно должно открыться в обычном виде.
        WindowPlacementStore.save(savedPosition.copy(maximized = maximized && !fullscreen))
    }

    fun toggleFullscreen() {
        if (windowState.placement == ComposeWindowPlacement.Fullscreen) {
            windowState.placement = placementBeforeFullscreen.value
        } else {
            placementBeforeFullscreen.value = windowState.placement
            windowState.placement = ComposeWindowPlacement.Fullscreen
        }
    }

    Window(
        onCloseRequest = {
            persistWindow()
            vm.close()
            exitApplication()
        },
        state = windowState,
        title = "Аккорд — читалка с музыкой",
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) {
                false
            } else {
                when (event.key) {
                    Key.F11 -> {
                        toggleFullscreen()
                        true
                    }
                    Key.Escape -> {
                        if (windowState.placement == ComposeWindowPlacement.Fullscreen) {
                            windowState.placement = placementBeforeFullscreen.value
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
        },
    ) {
        SideEffect {
            window.minimumSize = minimumWindowSize
        }
        DisposableEffect(window) {
            runCatching {
                ClassLoader.getSystemResourceAsStream("akkord-icon.png")?.use { stream ->
                    ImageIO.read(stream)?.let { image -> window.iconImage = image }
                }
            }
            // F11 должен работать даже когда фокус внутри текстового поля или
            // Compose-панель не получила key event. AWT-диспетчер ловит клавишу
            // раньше компонентов окна и не зависит от текущего фокуса.
            val dispatcher = java.awt.KeyEventDispatcher { event ->
                val source = event.component
                val ownedWindow = source?.let { component ->
                    SwingUtilities.getWindowAncestor(component as? Component ?: return@let null)
                }
                if (event.id == KeyEvent.KEY_PRESSED &&
                    event.keyCode == KeyEvent.VK_F11 &&
                    (ownedWindow === window || window.isFocused)
                ) {
                    toggleFullscreen()
                    true
                } else {
                    false
                }
            }
            KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
            onDispose {
                KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
            }
        }
        DisposableEffect(Unit) {
            onDispose { persistWindow() }
        }
        App(vm, onToggleFullscreen = ::toggleFullscreen)
    }
}
