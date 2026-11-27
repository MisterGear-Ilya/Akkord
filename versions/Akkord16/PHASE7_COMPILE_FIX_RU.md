# Akkord 1.9.0 — исправление ошибок компиляции

Исправлены две ошибки Kotlin Compose, обнаруженные при запуске `compileKotlin`:

1. `BrowseScreen.kt`: `letterSpacing` ожидал `TextUnit`, но получал `Float`. Значение `1.1f` заменено на `1.1.sp`, добавлен импорт `androidx.compose.ui.unit.sp`.
2. `GlobalSearchScreen.kt`: добавлены недостающие импорты `androidx.compose.foundation.layout.aspectRatio` и `androidx.compose.ui.draw.clip`, используемые в карточке результата.

Проверка `compileKotlin` в среде подготовки архива не завершилась: Gradle Wrapper не смог скачать Gradle 8.12.1 из-за DNS-ошибки (`UnknownHostException: services.gradle.org`). Поэтому полный успешный прогон сборки не заявляется.
