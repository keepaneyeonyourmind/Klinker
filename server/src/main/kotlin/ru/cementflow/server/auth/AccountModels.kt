package ru.cementflow.server.auth

import org.springframework.http.HttpStatus
import java.time.Instant

enum class AccountRole { CUSTOMER, EMPLOYEE, ADMIN }

class SignedInAccount internal constructor(
    val id: Long,
    val role: AccountRole,
    val workspace: String,
    internal val sessionHash: String,
)

internal enum class SessionState { AUTHENTICATED, TOTP_REQUIRED, TOTP_SETUP_REQUIRED }

internal data class Account(
    val id: Long,
    val email: String,
    val fullName: String,
    val passwordHash: String,
    val role: AccountRole,
    val workspace: String,
    val totpSecret: String?,
    val lastTotpStep: Long,
    val loginFailures: Int,
    val loginLockedUntil: Instant?,
    val factorFailures: Int,
    val factorLockedUntil: Instant?,
) {
    fun profile() = AccountProfile(id, email, fullName, role, workspace, totpSecret != null)
}

internal data class AccountProfile(
    val id: Long,
    val email: String,
    val fullName: String,
    val role: AccountRole,
    val workspace: String,
    val totpEnabled: Boolean,
)

internal data class LoginSession(
    val accountId: Long,
    val tokenHash: String,
    val state: SessionState,
    val passwordVerifiedAt: Instant,
    val attempts: Int,
    val setupSecret: String?,
    val setupExpiresAt: Instant?,
)

internal data class SessionResponse(
    val token: String,
    val step: SessionState,
    val expiresAt: Instant,
)

internal data class SetupResponse(val uri: String)
internal data class ConfirmSetupResponse(val session: SessionResponse, val recoveryCodes: List<String>)

internal data class RoleEvent(
    val actorId: Long,
    val accountId: Long,
    val oldRole: AccountRole,
    val newRole: AccountRole,
    val oldWorkspace: String,
    val newWorkspace: String,
    val occurredAt: Instant,
)

internal class AuthFailure(val status: HttpStatus, message: String) : RuntimeException(message)

internal fun loginRejected(): Nothing = throw AuthFailure(HttpStatus.UNAUTHORIZED, "Неверные данные для входа")
internal fun sessionRejected(): Nothing = throw AuthFailure(HttpStatus.UNAUTHORIZED, "Войдите в аккаунт")
internal fun codeRejected(): Nothing = throw AuthFailure(HttpStatus.UNAUTHORIZED, "Код не принят")
internal fun accessRejected(): Nothing = throw AuthFailure(HttpStatus.FORBIDDEN, "Недостаточно прав")

private val bearer = Regex("(?i:Bearer) ([A-Za-z0-9_-]{43})")
internal fun bearerToken(header: String?): String? = header?.let { bearer.matchEntire(it)?.groupValues?.get(1) }
