package com.example.cementflow.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.cementflow.CementTab
import com.example.cementflow.GlassPanel
import com.example.cementflow.GlassScreen
import com.example.cementflow.ScreenHeading

@Composable
internal fun ProfileScreen(
    session: AppSession,
    flow: AccountFlow,
    access: LocalNetworkAccess,
    onTabSelected: (CementTab) -> Unit,
) {
    val profile = session.profile
    BackHandler(enabled = flow.busy) { }
    GlassScreen(CementTab.PROFILE, onTabSelected, navigationEnabled = !flow.busy) {
        ScreenHeading("Профиль")
        if (!access.allowed) NetworkPermissionPanel(access, !flow.busy)
        AuthFeedback(flow)
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(profile.fullName, style = MaterialTheme.typography.titleLarge)
                Text(profile.email)
                Text(profile.role.label)
                Text(if (profile.totpEnabled) "Двухфакторная защита включена" else "Двухфакторная защита не подключена")
                if (!profile.totpEnabled && profile.role == UserRole.CUSTOMER) {
                    Text("Подключение по желанию, в течение 10 минут после входа.")
                    AuthPrimary("Настроить 2FA", access.allowed && !flow.busy, flow::setup)
                }
                AuthSecondary("Выйти", !flow.busy) { flow.logout(access.allowed) }
            }
        }
    }
}
