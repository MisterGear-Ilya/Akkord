# Akkord Phase 6 — Compile Fix

## Исправленные ошибки Kotlin

### 1. `App.kt`: nullable `NetworkState`

`ServiceDiagnosticsCoordinator` публикует `NetworkState?`, поэтому `when` в верхней панели должен обрабатывать отсутствие результата проверки сети.

Добавлена ветка:

```kotlin
null -> "Сеть не проверена"
```

### 2. `CommandPalette.kt`: неправильный импорт `Dialog`

Compose Desktop предоставляет `Dialog` в пакете `androidx.compose.ui.window`, а не `androidx.compose.material3`.

Исправлен импорт на:

```kotlin
import androidx.compose.ui.window.Dialog
```

Ошибка `@Composable invocations can only happen...` была каскадной из-за неразрешённого `Dialog`.

### 3. `CommandPalette.kt`: smart cast делегированного свойства

`playback.currentTitle` читается через делегированное Compose-состояние, поэтому компилятор не гарантирует smart cast между проверкой и использованием.

Значение вынесено в локальную переменную:

```kotlin
val currentTitle = playback.currentTitle
```

Проверка `currentTitle != null` и передача текста в `PaletteAction` теперь используют эту локальную переменную.

## Изменённые файлы

- `src/main/kotlin/dev/akkord/ui/App.kt`
- `src/main/kotlin/dev/akkord/ui/CommandPalette.kt`

Остальные функции и формат пользовательских данных не менялись.

## Проверка

Статически проверены изменённые ветки, импорты и использование `currentTitle`. Полный `gradlew.bat compileKotlin` необходимо выполнить в Windows-среде проекта с доступным Gradle 8.12.1 и зависимостями.
