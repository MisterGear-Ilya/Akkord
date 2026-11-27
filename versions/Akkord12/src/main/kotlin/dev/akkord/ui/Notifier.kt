package dev.akkord.ui

import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage

/**
 * Системные уведомления о новых главах. Если трей недоступен (Linux без
 * поддержки, среда без дисплея), тихо ничего не делает: приложение уже
 * показывает сообщение внутри окна.
 */
object Notifier {

    @Volatile
    private var trayIcon: TrayIcon? = null

    fun show(title: String, body: String) {
        runCatching {
            if (!SystemTray.isSupported()) return
            val icon = trayIcon ?: run {
                val image = iconImage()
                val created = TrayIcon(image, "Akkord").apply {
                    isImageAutoSize = true
                    setToolTip("Akkord")
                }
                runCatching { SystemTray.getSystemTray().add(created) }
                trayIcon = created
                created
            }
            icon.displayMessage(title, body, TrayIcon.MessageType.INFO)
        }
    }

    private fun iconImage(): BufferedImage {
        val size = 32
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = Color(0xFF7C5CFF.toInt())
            g.fillRoundRect(0, 0, size, size, 10, 10)
            g.color = Color(0xFF101321.toInt())
            g.font = g.font.deriveFont(20f)
            g.drawString("A", 9, 23)
        } finally {
            g.dispose()
        }
        return image
    }
}
