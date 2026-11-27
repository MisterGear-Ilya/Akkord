# Akkord Phase 2 — границы координаторов

## Схема

```text
Compose Screens
      │
      ▼
 AppViewModel (compatibility facade)
      │
      ├── CatalogCoordinator
      │     ├── source catalog
      │     ├── global search
      │     ├── browse / filters
      │     └── pagination / source stats
      │
      ├── SourceManagementCoordinator
      │     ├── custom API configuration
      │     ├── API test
      │     └── Suwayomi / Keiyoushi extensions
      │
      ├── ServiceDiagnosticsCoordinator
      │     ├── network status
      │     ├── Ollama status / models
      │     └── Suwayomi / Com-X health
      │
      ├── MusicCoordinator
      │     ├── local track library
      │     ├── score assignment
      │     └── playback controls / preview
      │
      └── ReadingAssistantCoordinator
            ├── local chapter analysis
            ├── optional Ollama summary
            └── spoiler-limited context
```

## Правила взаимодействия

1. Compose UI наблюдает публичные `StateFlow` фасада и вызывает его команды.
2. `AppViewModel` сохраняет прежние сигнатуры, но передаёт профильную работу координаторам.
3. Координаторы получают `Repository`, общий `CoroutineScope` и минимальные callbacks/потоки, которые им нужны.
4. `ServiceDiagnosticsCoordinator` и `SourceManagementCoordinator` используют одни и те же Suwayomi status/extensions flows: диагностика и установка расширений не создают конкурирующие копии состояния.
5. `CatalogCoordinator` владеет задачами каталога/поиска; старый запрос отменяется при новой загрузке, а устаревший `finally` не меняет состояние актуального запроса.
6. `MusicCoordinator` отменяет прежнее сканирование библиотеки, чтобы устаревший результат не перезаписал более новый.
7. `ReadingAssistantCoordinator` использует request id: завершение отменённого анализа не сбрасывает индикатор новой операции. Сетевой запрос summary выполняется на IO dispatcher.
8. `ServiceDiagnosticsCoordinator` хранит и отменяет отдельные задачи проверок сервисов.
9. Координаторы пока лежат рядом с UI в одном модуле. Их перенос в `application/` — отдельный структурный шаг, не смешанный с поведенческим рефакторингом.

## Почему AppViewModel ещё не маленький

После извлечения каталог/поиск, музыка, помощник и сервисные сценарии ушли из фасада. Остаются reader lifecycle, открытие/загрузка глав, library, cross-source linking, tracking, navigation, settings, backup/import и некоторые desktop actions. Следующий крупный шаг — отдельный `ReaderCoordinator`, затем `LibraryTrackingCoordinator`.
