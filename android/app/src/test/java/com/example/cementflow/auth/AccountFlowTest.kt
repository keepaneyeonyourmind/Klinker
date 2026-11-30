package com.example.cementflow.auth

import com.example.cementflow.orders.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountFlowTest {
    @Test fun restoreWaitsForPermissionAndValidatesStoredToken() = runBlocking {
        val store = MemoryStore("full")
        val api = FakeApi()
        val flow = AccountFlow(api, store, this, Dispatchers.Unconfined)
        flow.restore(false)
        finish(flow)
        assertEquals(AccountPage.Resume, flow.page)
        assertNull(api.profileToken)

        flow.restore(true)
        finish(flow)
        assertEquals("full", api.profileToken)
        assertTrue(flow.page is AccountPage.Active)
    }

    @Test fun offlineRestoreKeepsTokenUntilServerRejectsIt() = runBlocking {
        val store = MemoryStore("full")
        val api = FakeApi().apply { profileFailure = ApiException("Нет связи", uncertain = true) }
        val flow = AccountFlow(api, store, this, Dispatchers.Unconfined)
        flow.restore(true)
        finish(flow)
        assertEquals(AccountPage.Resume, flow.page)
        assertEquals("Нет связи", flow.error)
        assertEquals("full", store.token)
        assertEquals(0, store.clears)

        api.profileFailure = ApiException("Войдите в аккаунт", status = 401)
        flow.restore(true)
        finish(flow)
        assertEquals(AccountPage.SignIn, flow.page)
        assertNull(store.token)
        assertEquals(1, store.clears)
    }

    @Test fun logoutClearsLocalTokenEvenWhenServerCannotBeReached() = runBlocking {
        val store = MemoryStore("full")
        val api = FakeApi().apply {
            logoutFailure = ApiException("Нет связи", uncertain = true)
            onLogout = { assertNull(store.token) }
        }
        val flow = AccountFlow(api, store, this, Dispatchers.Unconfined)
        flow.restore(true)
        finish(flow)
        flow.logout(true)
        finish(flow)
        assertEquals("full", api.logoutToken)
        assertEquals(AccountPage.SignIn, flow.page)
        assertNull(store.token)
        assertTrue(flow.notice.orEmpty().contains("не подтвердил"))
    }

    @Test fun otpFailureKeepsChallengeAndRecoveryCodeExchangesItForFullToken() = runBlocking {
        val store = MemoryStore()
        val api = FakeApi().apply {
            nextStep = LoginStep.TOTP_REQUIRED
            verifyFailure = ApiException("Код не принят", status = 401)
        }
        val flow = AccountFlow(api, store, this, Dispatchers.Unconfined)
        flow.restore(true)
        finish(flow)
        flow.login("client@example.test", "password")
        finish(flow)
        assertEquals(AccountPage.Verify, flow.page)
        assertNull(store.token)
        flow.verify("123456")
        finish(flow)
        assertEquals(AccountPage.Verify, flow.page)
        assertEquals("Код не принят", flow.error)
        assertNull(store.token)

        api.verifyFailure = null
        val code = "Ab_cd-0123456789012345"
        assertTrue(validFactorCode(code, recovery = true))
        assertFalse(validFactorCode(code, recovery = false))
        flow.verify(code)
        finish(flow)
        assertEquals(code, api.verifiedCode)
        assertEquals("rotated", store.token)
        assertTrue(flow.page is AccountPage.Active)
    }

    @Test fun requiredSetupStoresFullTokenBeforeShowingProfileAndWaitsForAcknowledgement() = runBlocking {
        val store = MemoryStore()
        val api = FakeApi().apply {
            nextStep = LoginStep.TOTP_SETUP_REQUIRED
            response = Profile("Staff", "staff@example.test", UserRole.EMPLOYEE, true)
        }
        val flow = AccountFlow(api, store, this, Dispatchers.Unconfined)
        flow.restore(true)
        finish(flow)
        flow.login("staff@example.test", "password")
        finish(flow)
        assertEquals(AccountPage.SetupIntro, flow.page)
        assertNull(store.token)
        flow.setup()
        finish(flow)
        assertTrue(flow.page is AccountPage.Setup)
        flow.confirm("123456")
        finish(flow)
        assertEquals("rotated", store.token)
        assertEquals(api.recoveryCodes, (flow.page as AccountPage.Codes).values)
        assertNull(api.profileToken)
        flow.cancelChallenge(true)
        finish(flow)
        assertTrue(flow.page is AccountPage.Codes)

        api.profileFailure = ApiException("Нет связи", uncertain = true)
        flow.acknowledgeCodes(true)
        finish(flow)
        assertEquals(AccountPage.Resume, flow.page)
        assertEquals("rotated", store.token)
        api.profileFailure = null
        flow.restore(true)
        finish(flow)
        assertEquals(UserRole.EMPLOYEE, (flow.page as AccountPage.Active).session.profile.role)
    }

    @Test fun optionalCustomerEnrollmentReplacesRevokedTokenAndOrders401ClearsIt() = runBlocking {
        val store = MemoryStore()
        val api = FakeApi()
        val flow = AccountFlow(api, store, this, Dispatchers.Unconfined)
        flow.restore(true)
        finish(flow)
        flow.login("client@example.test", "password")
        finish(flow)
        assertEquals("issued", store.token)
        assertTrue(flow.page is AccountPage.Active)
        flow.setup()
        finish(flow)
        flow.confirm("123456")
        finish(flow)
        assertEquals("rotated", store.token)
        assertTrue(flow.page is AccountPage.Codes)
        flow.acknowledgeCodes(true)
        finish(flow)
        flow.unauthorized((flow.page as AccountPage.Active).session)
        finish(flow)
        assertNull(store.token)
        assertEquals(AccountPage.SignIn, flow.page)
    }

    private suspend fun finish(flow: AccountFlow) {
        while (flow.busy) kotlinx.coroutines.yield()
    }

    private class MemoryStore(var token: String? = null) : SessionStore {
        var clears = 0
        override fun read() = token
        override fun write(token: String) { this.token = token }
        override fun clear() { clears++; token = null }
    }

    private class FakeApi : AccountApi {
        var nextStep = LoginStep.AUTHENTICATED
        var profileToken: String? = null
        var profileFailure: ApiException? = null
        var logoutFailure: ApiException? = null
        var verifyFailure: ApiException? = null
        var verifiedCode: String? = null
        var logoutToken: String? = null
        var onLogout: () -> Unit = {}
        var response = Profile("Client", "client@example.test", UserRole.CUSTOMER, false)
        val recoveryCodes = listOf("test-recovery-code")

        override fun register(email: String, password: String, fullName: String) = Unit
        override fun login(email: String, password: String) = LoginTicket("issued", nextStep)
        override fun profile(token: String): Profile {
            profileToken = token
            profileFailure?.let { throw it }
            return response
        }
        override fun setup(token: String) = "otpauth://totp/Test?secret=TEST"
        override fun confirm(token: String, code: String) = Enrollment(LoginTicket("rotated", LoginStep.AUTHENTICATED), recoveryCodes)
        override fun verify(token: String, code: String): LoginTicket {
            verifiedCode = code
            verifyFailure?.let { throw it }
            return LoginTicket("rotated", LoginStep.AUTHENTICATED)
        }
        override fun logout(token: String) {
            logoutToken = token
            onLogout()
            logoutFailure?.let { throw it }
        }
    }
}
