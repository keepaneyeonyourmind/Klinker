package com.example.cementflow.auth

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.cementflow.CementControlShape
import com.example.cementflow.CementFieldShape

@Composable
internal fun AuthScreen(flow: AccountFlow, access: LocalNetworkAccess) {
    val page = flow.page
    var email by remember { mutableStateOf("") }
    val online = !flow.busy && access.allowed
    BackHandler(enabled = page != AccountPage.SignIn && page != AccountPage.Loading || flow.busy) {
        if (!flow.busy) when (page) {
            AccountPage.Register, AccountPage.Recover -> flow.showForm(AccountPage.SignIn)
            AccountPage.Verify, AccountPage.SetupIntro, is AccountPage.Setup -> flow.cancelChallenge(access.allowed)
            else -> Unit
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFFF5F3F2)), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.safeDrawingPadding().widthIn(max = 480.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Клинкер", Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("Заказы и доставка цемента", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (!access.allowed && needsNetwork(page)) NetworkPermissionPanel(access, !flow.busy)
            Surface(
                modifier = Modifier.fillMaxWidth(), color = Color.White,
                shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Color(0xFFE7E0DE)),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AuthFeedback(flow)
                    key(page) {
                        when (page) {
                            AccountPage.SignIn, AccountPage.Register -> CredentialsForm(
                                flow, page == AccountPage.Register, email, { email = it }, online,
                            )
                            AccountPage.Recover -> {
                                AuthHeading("Восстановление доступа", "Сброс пароля по почте на учебном сервере пока недоступен. Если вы не можете войти, обратитесь к оператору стенда.")
                                AuthSecondary("К форме входа", !flow.busy) { flow.showForm(AccountPage.SignIn) }
                            }
                            AccountPage.Loading, AccountPage.Resume -> {
                                AuthHeading("Проверка сеанса", "Для входа нужна связь с учебным сервером.")
                                if (!flow.busy) {
                                    AuthPrimary("Повторить проверку", access.allowed || page == AccountPage.Loading) {
                                        flow.restore(access.allowed)
                                    }
                                    if (page == AccountPage.Resume) AuthSecondary("Выйти из аккаунта", true) { flow.logout(access.allowed) }
                                }
                            }
                            AccountPage.Verify -> FactorForm(flow, access.allowed, setup = null)
                            AccountPage.SetupIntro -> {
                                AuthHeading("Настройте 2FA", "Для вашей роли двухфакторная защита обязательна. Подготовьте приложение-аутентификатор.")
                                AuthPrimary("Начать настройку", online, flow::setup)
                                AuthSecondary("Отменить вход", !flow.busy) { flow.cancelChallenge(access.allowed) }
                            }
                            is AccountPage.Setup -> FactorForm(flow, access.allowed, page)
                            is AccountPage.Codes -> {
                                AuthHeading("Резервные коды", "Сохраните коды в надёжном месте. Каждый код заменяет код из приложения один раз. Позже просмотреть этот список нельзя.")
                                SelectionContainer {
                                    Text(page.values.joinToString("\n"), fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.bodyLarge)
                                }
                                AuthPrimary("Коды сохранены", !flow.busy) { flow.acknowledgeCodes(access.allowed) }
                            }
                            is AccountPage.Active -> Unit
                        }
                    }
                }
            }
        }
    }
}

private fun needsNetwork(page: AccountPage) = page !is AccountPage.Codes && page != AccountPage.Recover

@Composable
private fun ColumnScope.CredentialsForm(
    flow: AccountFlow,
    register: Boolean,
    email: String,
    onEmail: (String) -> Unit,
    online: Boolean,
) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val editable = !flow.busy
    val ready = online && email.isNotBlank() && password.isNotEmpty() &&
        (!register || (name.isNotBlank() && password.toByteArray(Charsets.UTF_8).size in 12..72))
    fun submit() {
        if (!ready) return
        focus.clearFocus()
        if (register) flow.register(email, password, name) else flow.login(email, password)
        password = ""
        showPassword = false
    }
    AuthHeading(if (register) "Создать аккаунт" else "Вход в аккаунт",
        if (register) "Создайте аккаунт заказчика." else "Войдите, чтобы оформить заказ или проверить доставку.")
    if (register) AuthField(name, { name = it.take(100) }, "Имя", editable,
        KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next))
    AuthField(email, { onEmail(it.take(254)) }, "Электронная почта", editable,
        KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
    AuthField(password, { password = it }, "Пароль", editable,
        KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        supportingText = if (register) "От 12 до 72 байт; кириллица и эмодзи занимают больше одного байта." else null,
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        onDone = ::submit)
    TextButton(onClick = { showPassword = !showPassword }, enabled = editable) {
        Text(if (showPassword) "Скрыть пароль" else "Показать пароль")
    }
    AuthPrimary(if (register) "Зарегистрироваться" else "Войти", ready, ::submit)
    AuthSecondary(if (register) "У меня есть аккаунт" else "Создать аккаунт", editable) {
        flow.showForm(if (register) AccountPage.SignIn else AccountPage.Register)
    }
    if (!register) TextButton(onClick = { flow.showForm(AccountPage.Recover) }, enabled = editable) {
        Text("Не удаётся войти?")
    }
}

@Composable
private fun FactorForm(flow: AccountFlow, canConnect: Boolean, setup: AccountPage.Setup?) {
    var code by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val ready = canConnect && !flow.busy && validFactorCode(code, recovery)
    fun submit() {
        if (!ready) return
        focus.clearFocus()
        if (setup == null) flow.verify(code.trim()) else flow.confirm(code)
        code = ""
    }
    if (setup != null) {
        AuthHeading("Подключение 2FA", "Добавьте ключ в приложение-аутентификатор, затем введите полученный шестизначный код.")
        Text("Ключ настройки", style = MaterialTheme.typography.labelLarge)
        SelectionContainer {
            Text(Uri.parse(setup.uri).getQueryParameter("secret").orEmpty(), fontFamily = FontFamily.Monospace)
        }
    } else {
        AuthHeading("Подтвердите вход", if (recovery) "Введите один из сохранённых резервных кодов." else "Введите шестизначный код из приложения-аутентификатора.")
    }
    AuthField(code, { code = if (recovery) it.take(32) else it.filter { digit -> digit in '0'..'9' }.take(6) },
        if (recovery) "Резервный код" else "Код из приложения", !flow.busy,
        KeyboardOptions(keyboardType = if (recovery) KeyboardType.Password else KeyboardType.NumberPassword,
            imeAction = ImeAction.Done),
        visualTransformation = PasswordVisualTransformation(), onDone = ::submit)
    AuthPrimary(if (setup == null) "Подтвердить вход" else "Включить 2FA", ready, ::submit)
    if (setup == null) AuthSecondary(if (recovery) "Использовать код из приложения" else "Использовать резервный код", !flow.busy) {
        recovery = !recovery
        code = ""
    }
    AuthSecondary("Отмена", !flow.busy) { flow.cancelChallenge(canConnect) }
}

internal fun validFactorCode(code: String, recovery: Boolean): Boolean =
    if (recovery) Regex("[A-Za-z0-9_-]{22}").matches(code.trim()) else code.length == 6 && code.all { it in '0'..'9' }

@Composable
internal fun AuthFeedback(flow: AccountFlow) {
    if (flow.busy) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("Обработка запроса…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    flow.error?.let { Feedback(it, true) }
    flow.notice?.let { Feedback(it, false) }
}

@Composable
private fun Feedback(message: String, error: Boolean) {
    Surface(
        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(message, Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun NetworkPermissionPanel(access: LocalNetworkAccess, enabled: Boolean = true) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Нужен доступ к локальной сети", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text("Разрешите подключение к учебному серверу. Если запрос не появляется, откройте разрешения приложения в настройках.",
                style = MaterialTheme.typography.bodyMedium)
            AuthPrimary("Разрешить доступ", enabled, access.request)
            AuthSecondary("Открыть настройки", enabled, access.openSettings)
        }
    }
}

@Composable
private fun AuthHeading(title: String, detail: String) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun AuthField(
    value: String, onChange: (String) -> Unit, label: String, enabled: Boolean,
    keyboardOptions: KeyboardOptions, supportingText: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None, onDone: (() -> Unit)? = null,
) {
    OutlinedTextField(value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) },
        enabled = enabled, singleLine = true, shape = CementFieldShape,
        supportingText = supportingText?.let { { Text(it) } }, visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = KeyboardActions(onDone = onDone?.let { { it() } }))
}

@Composable
internal fun AuthPrimary(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled, shape = CementControlShape) { Text(label) }
}

@Composable
internal fun AuthSecondary(label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled, shape = CementControlShape) { Text(label) }
}
