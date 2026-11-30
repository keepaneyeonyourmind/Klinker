package com.example.cementflow.auth

import com.example.cementflow.orders.DemoApi
import org.json.JSONObject

internal enum class LoginStep { AUTHENTICATED, TOTP_REQUIRED, TOTP_SETUP_REQUIRED }
internal enum class UserRole(val label: String) { CUSTOMER("Заказчик"), EMPLOYEE("Сотрудник"), ADMIN("Администратор") }

internal class LoginTicket(val token: String, val step: LoginStep)
internal data class Profile(val fullName: String, val email: String, val role: UserRole, val totpEnabled: Boolean)
internal class AppSession(val token: String, val profile: Profile)
internal class Enrollment(val ticket: LoginTicket, val recoveryCodes: List<String>)

internal interface AccountApi {
    fun register(email: String, password: String, fullName: String)
    fun login(email: String, password: String): LoginTicket
    fun profile(token: String): Profile
    fun setup(token: String): String
    fun confirm(token: String, code: String): Enrollment
    fun verify(token: String, code: String): LoginTicket
    fun logout(token: String)
}

internal class AuthApi : AccountApi {
    override fun register(email: String, password: String, fullName: String) {
        DemoApi().request("POST", "/api/auth/register", credentials(email, password).put("fullName", fullName))
    }

    override fun login(email: String, password: String): LoginTicket =
        JSONObject(DemoApi().request("POST", "/api/auth/login", credentials(email, password))).ticket()

    override fun profile(token: String): Profile = JSONObject(DemoApi(token = token).request("GET", "/api/auth/profile")).let {
        Profile(it.getString("fullName"), it.getString("email"), UserRole.valueOf(it.getString("role")), it.getBoolean("totpEnabled"))
    }

    override fun setup(token: String): String = JSONObject(DemoApi(token = token).request("POST", "/api/auth/totp/setup"))
        .getString("uri")

    override fun confirm(token: String, code: String): Enrollment =
        JSONObject(DemoApi(token = token).request("POST", "/api/auth/totp/confirm", factor(code))).let {
            val recovery = it.getJSONArray("recoveryCodes")
            Enrollment(it.getJSONObject("session").ticket(), List(recovery.length(), recovery::getString))
        }

    override fun verify(token: String, code: String): LoginTicket =
        JSONObject(DemoApi(token = token).request("POST", "/api/auth/totp/verify", factor(code))).ticket()

    override fun logout(token: String) {
        DemoApi(token = token).request("POST", "/api/auth/logout")
    }

    private fun credentials(email: String, password: String) = JSONObject().put("email", email).put("password", password)
    private fun factor(code: String) = JSONObject().put("code", code.trim())
    private fun JSONObject.ticket() = LoginTicket(getString("token"), LoginStep.valueOf(getString("step")))
}
