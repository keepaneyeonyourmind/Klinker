package ru.cementflow.server.auth

import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import ru.cementflow.server.ErrorResponse

internal class RegisterRequest {
    var email: String? = null
    var password: String? = null
    var fullName: String? = null
}

internal class LoginRequest {
    var email: String? = null
    var password: String? = null
}

internal class FactorRequest { var code: String? = null }

internal class RoleRequest {
    var role: String? = null
    var workspace: String? = null
    var code: String? = null
}

@RestController
@RequestMapping("/api/auth")
internal class AuthController(private val auth: AuthService) {
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@RequestBody body: RegisterRequest): AccountProfile =
        auth.register(body.email, body.password, body.fullName)

    @PostMapping("/login")
    fun login(@RequestBody body: LoginRequest): SessionResponse = auth.login(body.email, body.password)

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) header: String?) =
        auth.logout(bearerToken(header))

    @PostMapping("/totp/setup")
    fun startSetup(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) header: String?): SetupResponse =
        auth.startSetup(bearerToken(header))

    @PostMapping("/totp/confirm")
    fun confirmSetup(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) header: String?,
        @RequestBody body: FactorRequest,
    ): ConfirmSetupResponse = auth.confirmSetup(bearerToken(header), body.code)

    @PostMapping("/totp/verify")
    fun verifyFactor(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) header: String?,
        @RequestBody body: FactorRequest,
    ): SessionResponse = auth.verifyFactor(bearerToken(header), body.code)

    @GetMapping("/profile")
    fun profile(@AuthenticationPrincipal account: SignedInAccount): AccountProfile = auth.profile(account)
}

@RestController
@RequestMapping("/api/admin")
internal class AccountAdminController(private val auth: AuthService) {
    @GetMapping("/accounts")
    fun accounts(@RequestParam("email", required = false) email: String?): List<AccountProfile> = auth.listAccounts(email)

    @PatchMapping("/accounts/{id}/role")
    fun changeRole(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) header: String?,
        @PathVariable("id") id: Long,
        @RequestBody body: RoleRequest,
    ): AccountProfile = auth.changeRole(bearerToken(header), id, body.role, body.workspace, body.code)

    @GetMapping("/audit")
    fun audit(): List<RoleEvent> = auth.roleEvents()
}

@RestControllerAdvice
internal class AuthErrors {
    @ExceptionHandler(AuthFailure::class)
    fun authError(failure: AuthFailure): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(failure.status).body(ErrorResponse(failure.message ?: "Ошибка входа"))
}
