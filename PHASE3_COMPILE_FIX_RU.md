# Исправление компиляции Phase 3

## Ошибка

При выполнении `compileKotlin` компилятор сообщал `Unresolved reference: sourceEnabled` в:

- `LibraryTrackingCoordinator.kt` — строки 60, 211 и 332;
- `ReaderCoordinator.kt` — строки 149, 194, 277 и 406.

## Причина

`sourceEnabled` — extension-функция `Settings`, объявленная в пакете `dev.akkord.data` в `Store.kt`:

```kotlin
fun Settings.sourceEnabled(sourceId: String): Boolean
```

После выноса сценариев Reader и Library из `AppViewModel` в отдельные координаторы в этих двух файлах не были добавлены импорты extension-функции. В `AppViewModel` и `CatalogCoordinator` импорт уже присутствовал.

## Исправление

В оба файла добавлен импорт:

```kotlin
import dev.akkord.data.sourceEnabled
```

Сами вызовы `repo.settings.sourceEnabled(...)` оставлены без изменений. Логика включения/отключения источников не менялась.

## Проверки

- Проверено, что extension-функция объявлена в `dev.akkord.data`.
- Проверено, что оба файла с вызовами импортируют `dev.akkord.data.sourceEnabled`.
- Проверено, что все семь ранее указанных мест используют этот импорт.
- Полная Gradle-компиляция в текущей среде не запускалась: Gradle 8.12.1 отсутствует в локальном wrapper cache, а загрузка дистрибутива ранее завершалась ошибкой доступа к `services.gradle.org`.

Сообщение `To honour the JVM settings ... a single-use Daemon process will be forked` само по себе не является ошибкой компиляции. Оно означает, что Gradle запускает одноразовый daemon из-за заданных JVM-параметров.
