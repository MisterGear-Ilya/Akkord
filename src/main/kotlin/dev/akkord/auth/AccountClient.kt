package dev.akkord.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/**
 * Вход в Akkord ID.
 *
 * Пока сервер аккаунтов не подключён, работает локальный демо-режим:
 * `free@akkord.local / free`, `plus@akkord.local / plus`,
 * `pro@akkord.local / pro`. Пароль нигде не сохраняется — только токен.
 *
 * Если указан адрес сервера, Akkord делает POST `{server}/login` и ждёт
 * `{ "token": "...", "account": { ... } }`.
 */
object AccountClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .build()

    @Serializable
    private data class LoginRequest(
        val email: String,
        val password: String,
    )

    @Serializable
    private data class RemoteAccount(
        val id: String = "",
        val email: String = "",
        val name: String = "",
        val displayName: String = "",
        val tier: String = "FREE",
        val expiresAt: Long = 0L,
        val privileges: List<String> = emptyList(),
    )

    suspend fun login(
        serverUrl: String,
        email: String,
        password: String,
    ): Account = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        require(cleanEmail.contains('@')) { "Введите почту или логин вида name@akkord.local" }
        require(password.length >= 3) { "Пароль должен быть не короче 3 символов" }

        if (serverUrl.isBlank() || serverUrl.startsWith("local", ignoreCase = true)) {
            return@withContext demoLogin(cleanEmail, password)
        }

        val body = buildJsonObject {
            put("email", cleanEmail)
            put("password", password)
        }.toString()
        val request = HttpRequest.newBuilder(URI.create(serverUrl.trimEnd('/') + "/login"))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            throw IllegalArgumentException(
                "Сервер входа ответил HTTP ${response.statusCode()}: ${response.body().take(240)}",
            )
        }

        val root = runCatching { json.parseToJsonElement(response.body()).jsonObject }
            .getOrElse { throw IllegalArgumentException("Сервер входа вернул не JSON") }
        val accountJson = root["account"]?.jsonObject ?: root
        val remote = runCatching {
            json.decodeFromJsonElement(RemoteAccount.serializer(), accountJson)
        }.getOrElse { throw IllegalArgumentException("В ответе сервера нет данных аккаунта") }
        val token = root["token"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: accountJson["token"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalArgumentException("Сервер входа не вернул токен")

        Account(
            id = remote.id.ifBlank { "server-${cleanEmail.hashCode()}" },
            email = remote.email.ifBlank { cleanEmail },
            displayName = remote.displayName.ifBlank { remote.name },
            tier = parseTier(remote.tier),
            token = token,
            expiresAt = if (remote.expiresAt in 1L..9_999_999_999L) {
                remote.expiresAt * 1000L
            } else {
                remote.expiresAt
            },
            privileges = remote.privileges.mapNotNull(::parsePrivilege).toSet(),
        )
    }

    fun demoAccounts(): List<Pair<String, AccountTier>> = listOf(
        "free@akkord.local" to AccountTier.FREE,
        "plus@akkord.local" to AccountTier.PLUS,
        "pro@akkord.local" to AccountTier.PRO,
    )

    private fun demoLogin(email: String, password: String): Account {
        val expected = when (email) {
            "free@akkord.local" -> "free" to AccountTier.FREE
            "plus@akkord.local" -> "plus" to AccountTier.PLUS
            "pro@akkord.local" -> "pro" to AccountTier.PRO
            "demo@akkord.local" -> "demo" to AccountTier.PLUS
            else -> throw IllegalArgumentException(
                "Локальный демо-вход знает только free@akkord.local, plus@akkord.local и pro@akkord.local. " +
                    "Укажи сервер аккаунтов, чтобы входить по своей почте.",
            )
        }
        require(password == expected.first) { "Неверный пароль для ${email}" }
        val tier = expected.second
        return Account(
            id = "local-${email.hashCode()}",
            email = email,
            displayName = when (tier) {
                AccountTier.FREE -> "Читатель"
                AccountTier.PLUS -> "Читатель Plus"
                AccountTier.PRO -> "Читатель Pro"
                AccountTier.GUEST -> "Гость"
            },
            tier = tier,
            token = "local-${UUID.randomUUID()}",
            expiresAt = System.currentTimeMillis() + 365L * 24 * 60 * 60 * 1000,
        )
    }

    private fun parseTier(value: String): AccountTier =
        AccountTier.entries.firstOrNull {
            it.name.equals(value.trim(), ignoreCase = true) || it.label.equals(value.trim(), ignoreCase = true)
        } ?: AccountTier.FREE

    private fun parsePrivilege(value: String): Privilege? =
        Privilege.entries.firstOrNull {
            it.name.equals(value.trim(), ignoreCase = true) || it.title.equals(value.trim(), ignoreCase = true)
        }
}
