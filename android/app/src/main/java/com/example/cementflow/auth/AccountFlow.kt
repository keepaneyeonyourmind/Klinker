package com.example.cementflow.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.cementflow.orders.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface AccountPage {
    data object Loading : AccountPage
    data object SignIn : AccountPage
    data object Register : AccountPage
    data object Recover : AccountPage
    data object Resume : AccountPage
    data object Verify : AccountPage
    data object SetupIntro : AccountPage
    class Setup(val uri: String) : AccountPage
    class Codes(val values: List<String>) : AccountPage
    class Active(val session: AppSession) : AccountPage
}

internal class AccountFlow(
    private val api: AccountApi,
    private val store: SessionStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    var page by mutableStateOf<AccountPage>(AccountPage.Loading)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    private var token: String? = null
    private var ticket: LoginTicket? = null
    private var optionalSetup: AppSession? = null
    private var diskRead = false
    private var needsSave = false
    private var needsClear = false

    fun restore(canConnect: Boolean) {
        if (page != AccountPage.Loading && page != AccountPage.Resume) return
        run {
            if (!diskRead) {
                token = storage { store.read() }
                diskRead = true
            }
            if (needsClear) clearSession()
            if (token == null) page = AccountPage.SignIn
            else {
                page = AccountPage.Resume
                if (canConnect) openProfile()
            }
        }
    }

    fun showForm(form: AccountPage) {
        if (busy || page !in listOf(AccountPage.SignIn, AccountPage.Register, AccountPage.Recover)) return
        require(form == AccountPage.SignIn || form == AccountPage.Register || form == AccountPage.Recover)
        error = null
        notice = null
        page = form
    }

    fun register(email: String, password: String, name: String) = run {
        if (page != AccountPage.Register) return@run
        withContext(io) { api.register(email.trim(), password, name.trim()) }
        page = AccountPage.SignIn
        notice = "Аккаунт создан. Войдите с этой почтой."
    }

    fun login(email: String, password: String) = run {
        if (page != AccountPage.SignIn) return@run
        val next = withContext(io) { api.login(email.trim(), password) }
        when (next.step) {
            LoginStep.AUTHENTICATED -> {
                accept(next)
                openProfile()
            }
            LoginStep.TOTP_REQUIRED -> {
                ticket = next
                page = AccountPage.Verify
            }
            LoginStep.TOTP_SETUP_REQUIRED -> {
                ticket = next
                page = AccountPage.SetupIntro
            }
        }
    }

    fun verify(code: String) = run {
        val pending = ticket ?: return@run
        if (page != AccountPage.Verify) return@run
        val next = factorRequest { api.verify(pending.token, code) } ?: return@run
        accept(next)
        openProfile()
    }

    fun setup() = run {
        val current = page
        val active = (current as? AccountPage.Active)?.session
        val credential = when {
            current == AccountPage.SetupIntro -> ticket?.token
            active?.profile?.role == UserRole.CUSTOMER && !active.profile.totpEnabled -> active.token
            else -> null
        } ?: return@run
        val uri = try {
            withContext(io) { api.setup(credential) }
        } catch (e: ApiException) {
            if (e.status != 401) throw e
            if (active != null) endSession("Для настройки 2FA войдите заново.") else expireChallenge()
            return@run
        }
        optionalSetup = active
        page = AccountPage.Setup(uri)
    }

    fun confirm(code: String) = run {
        if (page !is AccountPage.Setup) return@run
        val credential = optionalSetup?.token ?: ticket?.token ?: return@run
        val enrollment = factorRequest { api.confirm(credential, code) } ?: return@run
        // Replace the revoked token immediately. Codes stay in the ViewModel, never in saved state/disk.
        accept(enrollment.ticket, AccountPage.Codes(enrollment.recoveryCodes))
    }

    fun acknowledgeCodes(canConnect: Boolean) = run {
        if (page !is AccountPage.Codes) return@run
        saveIfNeeded()
        page = AccountPage.Resume
        if (canConnect) openProfile()
    }

    fun cancelChallenge(canConnect: Boolean) = run {
        if (page != AccountPage.Verify && page != AccountPage.SetupIntro && page !is AccountPage.Setup) return@run
        val active = optionalSetup
        val abandoned = ticket
        optionalSetup = null
        ticket = null
        page = if (active == null) AccountPage.SignIn else AccountPage.Active(active)
        if (abandoned != null && canConnect) revoke(abandoned.token)
    }

    fun unauthorized(session: AppSession) = run {
        if ((page as? AccountPage.Active)?.session === session) endSession("Сеанс завершён. Войдите снова.")
    }

    fun logout(canConnect: Boolean) = run {
        // Clear even without permission/network; the remote logout is best effort.
        val old = token
        endSession("Вы вышли из аккаунта.")
        if (old != null && (!canConnect || !revoke(old))) {
            notice = "Вы вышли на этом устройстве. Сервер не подтвердил завершение сеанса."
        }
    }

    private suspend fun accept(next: LoginTicket, destination: AccountPage = AccountPage.Resume) {
        check(next.step == LoginStep.AUTHENTICATED)
        ticket = null
        optionalSetup = null
        token = next.token
        needsSave = true
        page = destination
        saveIfNeeded()
    }

    private suspend fun openProfile() {
        val credential = checkNotNull(token)
        saveIfNeeded()
        val profile = try {
            withContext(io) { api.profile(credential) }
        } catch (e: ApiException) {
            if (e.status != 401) throw e
            endSession("Сеанс завершён. Войдите снова.")
            return
        }
        page = AccountPage.Active(AppSession(credential, profile))
    }

    private suspend fun endSession(message: String) {
        page = AccountPage.Resume
        clearSession()
        page = AccountPage.SignIn
        notice = message
    }

    private suspend fun clearSession() {
        token = null
        ticket = null
        optionalSetup = null
        needsSave = false
        needsClear = true
        storage { store.clear() }
        needsClear = false
        diskRead = true
    }

    private suspend fun saveIfNeeded() {
        if (!needsSave) return
        val credential = checkNotNull(token)
        storage { store.write(credential) }
        needsSave = false
    }

    private suspend fun <T> factorRequest(block: () -> T): T? = try {
        withContext(io) { block() }
    } catch (e: ApiException) {
        // The API returns 401 for both a bad code and an invalid bearer token.
        if (e.status != 401 || e.message == "Код не принят") throw e
        if (optionalSetup != null) endSession("Для настройки 2FA войдите заново.") else expireChallenge()
        null
    }

    private fun expireChallenge() {
        ticket = null
        page = AccountPage.SignIn
        notice = "Время подтверждения истекло. Войдите снова."
    }

    private suspend fun revoke(credential: String) = try {
        withContext(io) { api.logout(credential) }
        true
    } catch (e: ApiException) {
        e.status == 401
    }

    private suspend fun <T> storage(block: () -> T): T = try {
        withContext(io) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw SessionStorageException(e)
    }

    private fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionStorageException) {
                error = "Не удалось обновить защищённое хранилище. Попробуйте ещё раз."
            } catch (e: ApiException) {
                error = e.message
            } catch (_: Exception) {
                error = "Не удалось обработать ответ сервера. Попробуйте ещё раз."
            } finally {
                busy = false
            }
        }
    }
}

private class SessionStorageException(cause: Throwable) : Exception(cause)
