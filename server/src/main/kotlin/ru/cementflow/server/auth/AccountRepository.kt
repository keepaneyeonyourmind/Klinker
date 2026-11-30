package ru.cementflow.server.auth

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

@Repository
internal class AccountRepository(private val jdbc: JdbcTemplate) {
    private val accountMapper = RowMapper { row, _ -> account(row) }
    private val sessionMapper = RowMapper { row, _ ->
        LoginSession(
            row.getLong("account_id"), row.getString("token_hash"),
            SessionState.valueOf(row.getString("state")), row.getTimestamp("password_verified_at").toInstant(),
            row.getInt("attempts"), row.getString("setup_secret"), row.instant("setup_expires_at"),
        )
    }

    fun register(email: String, name: String, passwordHash: String): Account? = jdbc.query(
        """INSERT INTO auth_accounts (email, full_name, password_hash) VALUES (?, ?, ?)
           ON CONFLICT (email) DO NOTHING RETURNING *""", accountMapper, email, name, passwordHash,
    ).firstOrNull()

    fun lockByEmail(email: String): Account? = jdbc.query(
        "SELECT * FROM auth_accounts WHERE email = ? FOR UPDATE", accountMapper, email,
    ).firstOrNull()

    fun findById(id: Long, lock: Boolean = false): Account? = jdbc.query(
        "SELECT * FROM auth_accounts WHERE id = ?" + if (lock) " FOR UPDATE" else "", accountMapper, id,
    ).firstOrNull()

    fun listAccounts(email: String?): List<AccountProfile> = jdbc.query(
        """SELECT * FROM auth_accounts WHERE (?::text IS NULL OR email = ?) ORDER BY id LIMIT 100""",
        accountMapper, email, email,
    ).map(Account::profile)

    fun recordLoginFailures(accountId: Long, failures: Int, lockedUntil: Instant?) {
        jdbc.update(
            "UPDATE auth_accounts SET login_failures = ?, login_locked_until = ? WHERE id = ?",
            failures, lockedUntil?.let(Timestamp::from), accountId,
        )
    }

    fun recordFactorFailures(accountId: Long, failures: Int, lockedUntil: Instant?) {
        jdbc.update(
            "UPDATE auth_accounts SET factor_failures = ?, factor_locked_until = ? WHERE id = ?",
            failures, lockedUntil?.let(Timestamp::from), accountId,
        )
    }

    fun insertSession(accountId: Long, hash: String, state: SessionState, verifiedAt: Instant, expiresAt: Instant) {
        jdbc.update(
            """INSERT INTO auth_sessions (token_hash, account_id, state, password_verified_at, expires_at)
               VALUES (?, ?, ?, ?, ?)""",
            hash, accountId, state.name, Timestamp.from(verifiedAt), Timestamp.from(expiresAt),
        )
    }

    fun session(hash: String, now: Instant): LoginSession? = jdbc.query(
        "SELECT * FROM auth_sessions WHERE token_hash = ? AND expires_at > ?",
        sessionMapper, hash, Timestamp.from(now),
    ).firstOrNull()

    fun authenticated(hash: String, now: Instant): SignedInAccount? = jdbc.query(
        """SELECT a.id, a.role, a.workspace_id FROM auth_sessions s JOIN auth_accounts a ON a.id = s.account_id
           WHERE s.token_hash = ? AND s.expires_at > ? AND s.state = 'AUTHENTICATED'
             AND (a.role = 'CUSTOMER' OR a.totp_secret IS NOT NULL)""",
        { row, _ ->
            SignedInAccount(row.getLong("id"), AccountRole.valueOf(row.getString("role")), row.getString("workspace_id"), hash)
        },
        hash, Timestamp.from(now),
    ).firstOrNull()

    fun deleteSession(hash: String) {
        jdbc.update("DELETE FROM auth_sessions WHERE token_hash = ?", hash)
    }

    fun deleteExpiredSessions(accountId: Long, now: Instant) {
        jdbc.update("DELETE FROM auth_sessions WHERE account_id = ? AND expires_at <= ?", accountId, Timestamp.from(now))
    }

    fun deleteAllSessions(accountId: Long) {
        jdbc.update("DELETE FROM auth_sessions WHERE account_id = ?", accountId)
    }

    fun setAttempts(hash: String, count: Int) {
        jdbc.update("UPDATE auth_sessions SET attempts = ? WHERE token_hash = ?", count, hash)
    }

    fun putSetup(hash: String, secret: String, expiresAt: Instant) {
        jdbc.update(
            "UPDATE auth_sessions SET setup_secret = ?, setup_expires_at = ? WHERE token_hash = ?",
            secret, Timestamp.from(expiresAt), hash,
        )
    }

    fun activateTotp(accountId: Long, secret: String, step: Long, recoveryHashes: List<String>) {
        jdbc.update("UPDATE auth_accounts SET totp_secret = ?, last_totp_step = ? WHERE id = ?", secret, step, accountId)
        jdbc.batchUpdate(
            "INSERT INTO auth_recovery_codes (account_id, code_hash) VALUES (?, ?)",
            recoveryHashes.map { arrayOf<Any>(accountId, it) },
        )
    }

    fun acceptTotpStep(accountId: Long, step: Long) {
        check(jdbc.update(
            "UPDATE auth_accounts SET last_totp_step = ? WHERE id = ? AND last_totp_step < ?", step, accountId, step,
        ) == 1)
    }

    fun consumeRecoveryCode(accountId: Long, hash: String): Boolean =
        jdbc.update("DELETE FROM auth_recovery_codes WHERE account_id = ? AND code_hash = ?", accountId, hash) == 1

    fun workspaceExists(id: String): Boolean =
        jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM auth_workspaces WHERE id = ?)", Boolean::class.javaObjectType, id) == true

    fun changeRole(actorId: Long, target: Account, role: AccountRole, workspace: String, now: Instant): AccountProfile {
        jdbc.update("UPDATE auth_accounts SET role = ?, workspace_id = ? WHERE id = ?", role.name, workspace, target.id)
        jdbc.update(
            """INSERT INTO auth_role_events
               (actor_id, account_id, old_role, new_role, old_workspace_id, new_workspace_id, occurred_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)""",
            actorId, target.id, target.role.name, role.name, target.workspace, workspace, Timestamp.from(now),
        )
        deleteAllSessions(target.id)
        return target.copy(role = role, workspace = workspace).profile()
    }

    fun roleEvents(): List<RoleEvent> = jdbc.query("SELECT * FROM auth_role_events ORDER BY id DESC LIMIT 100") { row, _ ->
        RoleEvent(
            row.getLong("actor_id"), row.getLong("account_id"),
            AccountRole.valueOf(row.getString("old_role")), AccountRole.valueOf(row.getString("new_role")),
            row.getString("old_workspace_id"), row.getString("new_workspace_id"), row.getTimestamp("occurred_at").toInstant(),
        )
    }

    private fun account(row: ResultSet) = Account(
        row.getLong("id"), row.getString("email"), row.getString("full_name"), row.getString("password_hash"),
        AccountRole.valueOf(row.getString("role")), row.getString("workspace_id"), row.getString("totp_secret"),
        row.getLong("last_totp_step"), row.getInt("login_failures"), row.instant("login_locked_until"),
        row.getInt("factor_failures"), row.instant("factor_locked_until"),
    )

    private fun ResultSet.instant(column: String): Instant? = getTimestamp(column)?.toInstant()
}
