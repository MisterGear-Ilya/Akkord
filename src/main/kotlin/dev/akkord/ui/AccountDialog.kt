package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.auth.Account
import dev.akkord.auth.AccountTier
import dev.akkord.auth.Privilege

/**
 * Вход в Akkord ID и список привилегий.
 *
 * Пароль используется только для запроса и не сохраняется. В локальном
 * демо-режиме доступны три тарифа, чтобы проверить серверные партитуры.
 */
@Composable
fun AccountDialog(
    vm: AppViewModel,
    onClose: () -> Unit,
) {
    val state by vm.repo.state.collectAsState()
    val busy by vm.accountBusy.collectAsState()
    val error by vm.accountError.collectAsState()
    val account = state.account

    Dialog(onDismissRequest = onClose) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 620.dp),
            color = Surface1,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 24.dp,
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("AKKORD ID", color = Accent, fontSize = 10.sp, letterSpacing = 1.2.sp)
                        Text(
                            if (account?.signedIn == true) "Профиль и привилегии" else "Вход в аккаунт",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                    }
                    TextButton(onClick = onClose) { Text("Закрыть") }
                }

                if (account?.signedIn == true) {
                    ProfileBody(account = account, onLogout = vm::logoutAccount, onClose = onClose)
                } else {
                    LoginBody(
                        busy = busy,
                        error = error,
                        accountServerUrl = state.settings.accountServerUrl,
                        onLogin = vm::loginAccount,
                        onGuest = onClose,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileBody(
    account: Account,
    onLogout: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(tierColor(account.activeTier)),
            contentAlignment = Alignment.Center,
        ) {
            Text(account.initials, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(account.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(account.email, color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Pill(account.activeTier.label.uppercase(), color = tierColor(account.activeTier))
                if (account.expired) Pill("ИСТЁК", color = Amber)
            }
        }
    }

    Text(
        "Привилегии аккаунта",
        color = TextDim,
        style = MaterialTheme.typography.labelMedium,
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Privilege.entries.forEach { privilege ->
            val enabled = account.has(privilege)
            Surface(
                color = if (enabled) Surface2 else Surface0,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, if (enabled) Accent.copy(alpha = 0.35f) else Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    AkkordIcon(
                        if (enabled) Glyph.CHECK else Glyph.CLOSE,
                        Modifier.size(12.dp),
                        if (enabled) Success else TextDim,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(privilege.title, color = if (enabled) TextMain else TextDim, style = MaterialTheme.typography.labelLarge)
                        Text(privilege.description, color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    Text(
        "Серверные партитуры включаются в Настройках → ИИ. Локальный анализ и Ollama работают без аккаунта.",
        color = TextDim,
        style = MaterialTheme.typography.labelSmall,
    )

    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onLogout) { Text("Выйти") }
        Spacer(Modifier.weight(1f))
        Button(onClick = onClose) { Text("Готово") }
    }
}

@Composable
private fun LoginBody(
    busy: Boolean,
    error: String?,
    accountServerUrl: String,
    onLogin: (String, String) -> Unit,
    onGuest: () -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Text(
        "Аккаунт открывает серверные партитуры, синхронизацию и приоритетный ИИ. " +
            "Читать и пользоваться локальным анализом можно без входа.",
        color = TextDim,
        style = MaterialTheme.typography.bodySmall,
    )

    OutlinedTextField(
        value = email,
        onValueChange = { email = it.trim() },
        label = { Text("Почта или логин") },
        placeholder = { Text("plus@akkord.local") },
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Пароль") },
        singleLine = true,
        enabled = !busy,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (!busy) onLogin(email, password) }),
        modifier = Modifier.fillMaxWidth(),
    )

    error?.takeIf { it.isNotBlank() }?.let {
        Surface(
            color = Amber.copy(alpha = 0.10f),
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, Amber.copy(alpha = 0.30f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(it, color = Amber, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
        }
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = { onLogin(email, password) },
            enabled = !busy && email.isNotBlank() && password.length >= 3,
            modifier = Modifier.testTag("account-login-submit"),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(7.dp))
            }
            Text(if (busy) "Вхожу…" else "Войти")
        }
        TextButton(onClick = onGuest, enabled = !busy) { Text("Продолжить как гость") }
    }

    Box(Modifier.fillMaxWidth().height(1.dp).background(Border))
    Text(
        if (accountServerUrl.isBlank()) {
            "Локальный демо-режим. Быстрый вход:"
        } else {
            "Сервер аккаунтов: $accountServerUrl"
        },
        color = TextDim,
        style = MaterialTheme.typography.labelSmall,
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            Triple("Free", "free@akkord.local", "free"),
            Triple("Plus", "plus@akkord.local", "plus"),
            Triple("Pro", "pro@akkord.local", "pro"),
        ).forEach { (label, demoEmail, demoPassword) ->
            OutlinedButton(
                onClick = {
                    email = demoEmail
                    password = demoPassword
                },
                enabled = !busy,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.testTag("account-demo-${label.lowercase()}"),
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    Text(
        "Пароль не сохраняется. В базе остаётся только токен и профиль.",
        color = TextDim,
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
private fun tierColor(tier: AccountTier): Color = when (tier) {
    AccountTier.GUEST -> TextDim
    AccountTier.FREE -> Accent2
    AccountTier.PLUS -> Accent
    AccountTier.PRO -> Amber
}
