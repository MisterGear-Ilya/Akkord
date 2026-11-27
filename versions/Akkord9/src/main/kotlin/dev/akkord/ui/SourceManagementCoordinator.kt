package dev.akkord.ui

import dev.akkord.data.Repository
import dev.akkord.data.sources.CustomApiConfig
import dev.akkord.data.sources.CustomApiSource
import dev.akkord.data.sources.SuwayomiClient
import dev.akkord.data.sources.SuwayomiExtensionInfo
import dev.akkord.data.sources.SuwayomiSourceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Управляет пользовательскими API и расширениями Suwayomi.
 * Диагностика подключения находится в ServiceDiagnosticsCoordinator,
 * но оба сценария используют общие потоки статуса и списка расширений.
 */
internal class SourceManagementCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
) {
    val suwayomiStatus = MutableStateFlow("Suwayomi не проверен")
    val suwayomiExtensions = MutableStateFlow<List<SuwayomiExtensionInfo>>(emptyList())
    val customApiTestStatus = MutableStateFlow<String?>(null)

    private fun friendly(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t::class.simpleName ?: "Неизвестная ошибка"

    fun saveCustomSource(config: CustomApiConfig) {
        val clean = config.copy(
            id = config.id.trim().ifBlank { java.util.UUID.randomUUID().toString() },
            name = config.name.trim(),
            endpointTemplate = config.endpointTemplate.trim(),
            headersText = config.headersText.trim(),
        )
        if (clean.name.isBlank() || clean.endpointTemplate.isBlank()) {
            notify("Укажи название источника и API endpoint")
            return
        }
        val updated = repo.settings.customSources.filterNot { it.id == clean.id } + clean
        repo.applySettings(repo.settings.copy(customSources = updated))
        notify("Источник «${clean.name}» сохранён в локальной базе")
    }

    fun deleteCustomSource(id: String) {
        val updated = repo.settings.customSources.filterNot { it.id == id }
        repo.applySettings(repo.settings.copy(customSources = updated))
        notify("Пользовательский источник удалён")
    }

    fun setCustomSourceEnabled(id: String, enabled: Boolean) {
        val updated = repo.settings.customSources.map { if (it.id == id) it.copy(enabled = enabled) else it }
        repo.applySettings(repo.settings.copy(customSources = updated))
    }

    fun testCustomApi(config: CustomApiConfig) {
        scope.launch {
            customApiTestStatus.value = "Проверяю API…"
            val result = withContext(Dispatchers.IO) {
                runCatching { CustomApiSource(config).search("Akkord", 0) }
            }
            customApiTestStatus.value = result.fold(
                { "API отвечает. Получено записей: ${it.size}" },
                { "Ошибка API: ${friendly(it)}" },
            )
        }
    }

    fun mergeSuwayomiSources(found: List<SuwayomiSourceInfo>): List<SuwayomiSourceInfo> =
        found.map { source ->
            source.copy(enabled = repo.settings.suwayomiSources.firstOrNull { it.id == source.id }?.enabled ?: true)
        }

    fun addKeiyoushiRepository() {
        scope.launch {
            suwayomiStatus.value = "Добавляю каталог Keiyoushi…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = SuwayomiClient(repo.settings.suwayomiUrl)
                    client.testConnection()
                    client.addKeiyoushiStore()
                    client.refreshExtensions()
                    Triple(mergeSuwayomiSources(client.sources()), client.extensions(), Unit)
                }
            }
            result.onSuccess { (sources, extensions, _) ->
                repo.applySettings(repo.settings.copy(suwayomiSources = sources))
                suwayomiExtensions.value = extensions
                suwayomiStatus.value = "Keiyoushi подключён. Каталог: ${extensions.size}; установлено: ${extensions.count { it.isInstalled }}"
                notify("Каталог Keiyoushi подключён. Устанавливай расширения прямо здесь.")
            }.onFailure {
                suwayomiStatus.value = "Ошибка: ${friendly(it)}"
                notify("Не удалось подключить Keiyoushi: ${friendly(it)}")
            }
        }
    }

    fun refreshSuwayomiSources() {
        scope.launch {
            suwayomiStatus.value = "Обновляю каталог расширений…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = SuwayomiClient(repo.settings.suwayomiUrl)
                    client.testConnection()
                    client.refreshExtensions()
                    Triple(mergeSuwayomiSources(client.sources()), client.extensions(), Unit)
                }
            }
            result.onSuccess { (sources, extensions, _) ->
                repo.applySettings(repo.settings.copy(suwayomiSources = sources))
                suwayomiExtensions.value = extensions
                suwayomiStatus.value = "Каталог обновлён: ${extensions.size} расширений; установлено источников: ${sources.size}"
                notify("Каталог Mihon обновлён: ${extensions.size} расширений")
            }.onFailure {
                suwayomiStatus.value = "Ошибка обновления: ${friendly(it)}"
            }
        }
    }

    fun setSuwayomiExtension(pkgName: String, action: String) {
        scope.launch {
            suwayomiStatus.value = when (action) {
                "install" -> "Устанавливаю расширение…"
                "uninstall" -> "Удаляю расширение…"
                else -> "Обновляю расширение…"
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = SuwayomiClient(repo.settings.suwayomiUrl)
                    client.updateExtension(pkgName, action)
                    client.refreshExtensions()
                    Triple(client.extensions(), mergeSuwayomiSources(client.sources()), Unit)
                }
            }
            result.onSuccess { (extensions, sources, _) ->
                suwayomiExtensions.value = extensions
                repo.applySettings(repo.settings.copy(suwayomiSources = sources))
                val extension = extensions.firstOrNull { it.pkgName == pkgName }
                suwayomiStatus.value = when {
                    extension?.isInstalled == true -> "Установлено: ${extension.name}"
                    action == "uninstall" -> "Удалено: ${extension?.name ?: pkgName}"
                    else -> "Операция выполнена"
                }
                notify(suwayomiStatus.value)
            }.onFailure {
                suwayomiStatus.value = "Ошибка расширения: ${friendly(it)}"
                notify(suwayomiStatus.value)
            }
        }
    }

    fun setSuwayomiSourceEnabled(id: String, enabled: Boolean) {
        val updated = repo.settings.suwayomiSources.map { source ->
            if (source.id == id) source.copy(enabled = enabled) else source
        }
        repo.applySettings(repo.settings.copy(suwayomiSources = updated))
    }
}
