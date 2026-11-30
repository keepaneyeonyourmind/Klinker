package ru.cementflow.server.auth

import org.springframework.http.HttpStatus
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import ru.cementflow.server.BadRequest
import ru.cementflow.server.Conflict
import ru.cementflow.server.NotFound
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale

@Service
internal class AuthService(
    private val accounts: AccountRepository,
    private val crypto: AccountCrypto,
    private val passwords: PasswordEncoder,
    private val clock: Clock,
) {
    private val missingAccountHash = passwordDigest(crypto.randomToken(24))

    fun register(email: String?, password: String?, fullName: String?): AccountProfile {
        val address = normalizedEmail(email) ?: throw BadRequest("Введите корректный адрес почты")
        val secret = validPassword(password) ?: throw BadRequest("Пароль должен содержать от 12 до 72 байт")
        val name = fullName?.trim()?.takeIf { it.length in 1..100 } ?: throw BadRequest("Введите имя до 100 символов")
        return accounts.register(address, name, passwordDigest(secret))?.profile()
            ?: throw Conflict("Аккаунт с этой почтой уже есть")
    }

    @Transactional(noRollbackFor = [AuthFailure::class])
    fun login(email: String?, password: String?): SessionResponse {
        val now = clock.instant()
        val address = normalizedEmail(email) ?: loginRejected()
        val secret = validPassword(password) ?: loginRejected()
        val account = accounts.lockByEmail(address)
        val matches = passwords.matches(secret, account?.passwordHash ?: missingAccountHash)
        if (account == null || account.loginLockedUntil?.isAfter(now) == true) loginRejected()
        if (!matches) {
            val attempts = account.loginFailures + 1
            if (attempts >= MAX_ATTEMPTS) accounts.recordLoginFailures(account.id, 0, now.plus(LOCKOUT))
            else accounts.recordLoginFailures(account.id, attempts, null)
            loginRejected()
        }
        if (account.loginFailures > 0 || account.loginLockedUntil != null) {
            accounts.recordLoginFailures(account.id, 0, null)
        }
        accounts.deleteExpiredSessions(account.id, now)
        val step = when {
            account.totpSecret != null -> SessionState.TOTP_REQUIRED
            account.role != AccountRole.CUSTOMER -> SessionState.TOTP_SETUP_REQUIRED
            else -> SessionState.AUTHENTICATED
        }
        return issue(account.id, step, now, now)
    }

    @Transactional
    fun startSetup(token: String?): SetupResponse {
        val now = clock.instant()
        val (account, session) = lockSession(token, now)
        allowSetup(account, session, now)
        val secret = if (session.setupSecret != null && session.setupExpiresAt?.isAfter(now) == true) {
            crypto.open(account.id, session.setupSecret)
        } else {
            Totp.generateSecret().also {
                accounts.putSetup(session.tokenHash, crypto.seal(account.id, it), now.plus(CHALLENGE_LIFETIME))
            }
        }
        return SetupResponse(Totp.setupUri(account.email, secret))
    }

    @Transactional(noRollbackFor = [AuthFailure::class])
    fun confirmSetup(token: String?, code: String?): ConfirmSetupResponse {
        val now = clock.instant()
        val (account, session) = lockSession(token, now)
        allowSetup(account, session, now)
        val sealed = session.setupSecret?.takeIf { session.setupExpiresAt?.isAfter(now) == true }
            ?: throw Conflict("Сначала начните настройку 2FA")
        checkFactorLock(account, now)
        val step = Totp.matchingStep(crypto.open(account.id, sealed), code.orEmpty(), now, -1)
            ?: factorRejected(account, session, now)
        val recoveryCodes = List(8) { crypto.randomToken(16) }
        accounts.activateTotp(account.id, sealed, step, recoveryCodes.map(::credentialHash))
        clearFactorFailures(account)
        accounts.deleteAllSessions(account.id)
        return ConfirmSetupResponse(
            issue(account.id, SessionState.AUTHENTICATED, session.passwordVerifiedAt, now), recoveryCodes,
        )
    }

    @Transactional(noRollbackFor = [AuthFailure::class])
    fun verifyFactor(token: String?, code: String?): SessionResponse {
        val now = clock.instant()
        val (account, session) = lockSession(token, now)
        if (session.state != SessionState.TOTP_REQUIRED || account.totpSecret == null) accessRejected()
        checkFactorLock(account, now)
        val value = code.orEmpty()
        if (RECOVERY.matches(value)) {
            if (!accounts.consumeRecoveryCode(account.id, credentialHash(value))) factorRejected(account, session, now)
        } else {
            acceptTotp(account, value, session, now)
        }
        clearFactorFailures(account)
        accounts.deleteSession(session.tokenHash)
        return issue(account.id, SessionState.AUTHENTICATED, session.passwordVerifiedAt, now)
    }

    fun authenticated(token: String?): SignedInAccount? =
        token?.let { accounts.authenticated(credentialHash(it), clock.instant()) }

    fun profile(principal: SignedInAccount): AccountProfile =
        accounts.findById(principal.id)?.profile() ?: sessionRejected()

    @Transactional
    fun logout(token: String?) {
        val (_, session) = lockSession(token, clock.instant())
        accounts.deleteSession(session.tokenHash)
    }

    fun listAccounts(email: String?): List<AccountProfile> =
        accounts.listAccounts(email?.let { normalizedEmail(it) ?: throw BadRequest("Введите корректный адрес почты") })

    fun roleEvents(): List<RoleEvent> = accounts.roleEvents()

    @Transactional(noRollbackFor = [AuthFailure::class])
    fun changeRole(token: String?, targetId: Long, requestedRole: String?, requestedWorkspace: String?, code: String?): AccountProfile {
        val now = clock.instant()
        val (actor, session) = lockSession(token, now)
        if (actor.role != AccountRole.ADMIN || session.state != SessionState.AUTHENTICATED || actor.totpSecret == null) accessRejected()
        if (actor.id == targetId) accessRejected()
        val role = when (requestedRole) {
            "CUSTOMER" -> AccountRole.CUSTOMER
            "EMPLOYEE" -> AccountRole.EMPLOYEE
            else -> throw BadRequest("Допустимые роли — CUSTOMER и EMPLOYEE")
        }
        val workspace = when (role) {
            AccountRole.EMPLOYEE -> requestedWorkspace?.takeIf { WORKSPACE.matches(it) && accounts.workspaceExists(it) }
                ?: throw BadRequest("Выберите существующую рабочую область")
            else -> "demo"
        }
        val candidate = accounts.findById(targetId) ?: throw NotFound("Аккаунт не найден")
        if (candidate.role == AccountRole.ADMIN) accessRejected()
        val target = accounts.findById(targetId, lock = true) ?: throw NotFound("Аккаунт не найден")
        if (target.role == AccountRole.ADMIN) accessRejected()
        if (target.role == role && target.workspace == workspace) throw Conflict("Права уже действуют")
        checkFactorLock(actor, now)
        acceptTotp(actor, code.orEmpty(), null, now)
        clearFactorFailures(actor)
        return accounts.changeRole(actor.id, target, role, workspace, now)
    }

    private fun allowSetup(account: Account, session: LoginSession, now: Instant) {
        val eligible = session.state == SessionState.TOTP_SETUP_REQUIRED ||
            (account.role == AccountRole.CUSTOMER && session.state == SessionState.AUTHENTICATED)
        if (!eligible || account.totpSecret != null) accessRejected()
        if (!session.passwordVerifiedAt.plus(CHALLENGE_LIFETIME).isAfter(now)) sessionRejected()
    }

    private fun lockSession(token: String?, now: Instant): Pair<Account, LoginSession> {
        val hash = token?.let(::credentialHash) ?: sessionRejected()
        val accountId = accounts.session(hash, now)?.accountId ?: sessionRejected()
        val account = accounts.findById(accountId, lock = true) ?: sessionRejected()
        return account to (accounts.session(hash, now) ?: sessionRejected())
    }

    private fun issue(accountId: Long, state: SessionState, passwordVerifiedAt: Instant, now: Instant): SessionResponse {
        val token = crypto.randomToken(32)
        val expiresAt = now.plus(if (state == SessionState.AUTHENTICATED) SESSION_LIFETIME else CHALLENGE_LIFETIME)
        accounts.insertSession(accountId, credentialHash(token), state, passwordVerifiedAt, expiresAt)
        return SessionResponse(token, state, expiresAt)
    }

    private fun acceptTotp(account: Account, code: String, session: LoginSession?, now: Instant) {
        val sealed = account.totpSecret ?: accessRejected()
        val step = Totp.matchingStep(crypto.open(account.id, sealed), code, now, account.lastTotpStep)
            ?: factorRejected(account, session, now)
        accounts.acceptTotpStep(account.id, step)
    }

    private fun checkFactorLock(account: Account, now: Instant) {
        if (account.factorLockedUntil?.isAfter(now) == true) codeRejected()
    }

    private fun factorRejected(account: Account, session: LoginSession?, now: Instant): Nothing {
        val attempts = account.factorFailures + 1
        if (attempts >= MAX_ATTEMPTS) accounts.recordFactorFailures(account.id, 0, now.plus(LOCKOUT))
        else accounts.recordFactorFailures(account.id, attempts, null)
        if (session != null && session.state != SessionState.AUTHENTICATED) {
            if (session.attempts + 1 >= MAX_ATTEMPTS) accounts.deleteSession(session.tokenHash)
            else accounts.setAttempts(session.tokenHash, session.attempts + 1)
        }
        codeRejected()
    }

    private fun clearFactorFailures(account: Account) {
        if (account.factorFailures > 0 || account.factorLockedUntil != null) {
            accounts.recordFactorFailures(account.id, 0, null)
        }
    }

    private fun validPassword(password: String?): String? =
        password?.takeIf { it.length in 1..72 && it.toByteArray(Charsets.UTF_8).size in 12..72 }

    private fun passwordDigest(password: String): String = checkNotNull(passwords.encode(password))

    private fun normalizedEmail(email: String?): String? = email?.trim()?.lowercase(Locale.ROOT)
        ?.takeIf { it.length <= 254 && EMAIL.matches(it) }

    private companion object {
        val EMAIL = Regex("[a-z0-9.!#\\$%&'*+/=?^_{}|%-]+@[a-z0-9-]+(?:\\.[a-z0-9-]+)+")
        val RECOVERY = Regex("[A-Za-z0-9_-]{22}")
        val WORKSPACE = Regex("[a-z0-9-]{1,40}")
        val SESSION_LIFETIME: Duration = Duration.ofHours(8)
        val CHALLENGE_LIFETIME: Duration = Duration.ofMinutes(10)
        val LOCKOUT: Duration = Duration.ofMinutes(5)
        const val MAX_ATTEMPTS = 5
    }
}
