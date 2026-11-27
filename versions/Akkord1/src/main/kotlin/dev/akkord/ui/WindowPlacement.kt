package dev.akkord.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Положение окна в Compose dp. */
@Serializable
data class WindowPlacement(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val maximized: Boolean = false,
) {
    fun clampedTo(
        screen: Rectangle,
        minWidth: Int = 900,
        minHeight: Int = 600,
        margin: Int = 8,
    ): WindowPlacement {
        val maxWidth = (screen.width - margin * 2).coerceAtLeast(320)
        val maxHeight = (screen.height - margin * 2).coerceAtLeast(240)
        val safeWidth = width.coerceIn(minWidth.coerceAtMost(maxWidth), maxWidth)
        val safeHeight = height.coerceIn(minHeight.coerceAtMost(maxHeight), maxHeight)
        val minX = screen.x + margin
        val minY = screen.y + margin
        val maxX = screen.x + screen.width - safeWidth - margin
        val maxY = screen.y + screen.height - safeHeight - margin
        return copy(
            x = x.coerceIn(minX, maxX.coerceAtLeast(minX)),
            y = y.coerceIn(minY, maxY.coerceAtLeast(minY)),
            width = safeWidth,
            height = safeHeight,
        )
    }

    companion object {
        val Default = WindowPlacement(x = 0, y = 0, width = 1180, height = 780)
    }
}

/** Сохраняет положение окна и возвращает его на видимую область одного из мониторов. */
object WindowPlacementStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun defaultPath(): Path = Paths.get(System.getProperty("user.home"), ".akkord", "window.json")

    fun load(path: Path = defaultPath()): WindowPlacement? = runCatching {
        if (!Files.exists(path)) null
        else json.decodeFromString(WindowPlacement.serializer(), Files.readString(path, Charsets.UTF_8))
    }.getOrNull()

    fun save(placement: WindowPlacement, path: Path = defaultPath()) = runCatching {
        path.parent?.let { Files.createDirectories(it) }
        Files.writeString(path, json.encodeToString(WindowPlacement.serializer(), placement), Charsets.UTF_8)
    }

    fun initial(saved: WindowPlacement?, screens: List<Rectangle>): WindowPlacement {
        if (screens.isEmpty()) return saved ?: WindowPlacement.Default

        val preferred = saved ?: WindowPlacement.Default
        val centerX = preferred.x + preferred.width / 2
        val centerY = preferred.y + preferred.height / 2
        val screen = screens.firstOrNull { it.contains(centerX, centerY) }
            ?: screens.firstOrNull {
                it.intersects(Rectangle(preferred.x, preferred.y, preferred.width, preferred.height))
            }
            ?: screens.first()
        val clamped = preferred.clampedTo(screen)

        return if (saved == null) {
            clamped.copy(
                x = screen.x + (screen.width - clamped.width) / 2,
                y = screen.y + (screen.height - clamped.height) / 2,
            )
        } else {
            clamped
        }
    }

    /** Рабочие области мониторов в координатах AWT (user space). */
    fun availableScreens(): List<Rectangle> = runCatching {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val toolkit = Toolkit.getDefaultToolkit()
        val screens = environment.screenDevices.mapNotNull { device ->
            runCatching {
                val configuration = device.defaultConfiguration
                val bounds = Rectangle(configuration.bounds)
                val insets = runCatching { toolkit.getScreenInsets(configuration) }.getOrNull()
                if (insets == null) {
                    bounds
                } else {
                    Rectangle(
                        bounds.x + insets.left,
                        bounds.y + insets.top,
                        (bounds.width - insets.left - insets.right).coerceAtLeast(1),
                        (bounds.height - insets.top - insets.bottom).coerceAtLeast(1),
                    )
                }
            }.getOrNull()
        }

        screens.filter { it.width > 200 && it.height > 200 }
            .ifEmpty { listOf(Rectangle(0, 0, 1280, 800)) }
    }.getOrElse { listOf(Rectangle(0, 0, 1280, 800)) }

}
