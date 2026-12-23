package ai.droidlm.auth

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Auth adapter for the local-only build. It deliberately never initializes Firebase
 * or performs sign-in, token refresh, account creation, or password-reset requests.
 */
class LocalOnlyAuthRepository : AuthRepository {
    private val _authState = MutableStateFlow(
        AuthState(
            configured = false,
            ready = true,
            loading = false,
            message = "Account sign-in is disabled in this local-only build."
        )
    )
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    override suspend fun signInWithGoogle(context: Context) = disabled()
    override suspend fun signInWithEmail(email: String, password: String) = disabled()
    override suspend fun createAccountWithEmail(email: String, password: String) = disabled()
    override suspend fun sendPasswordReset(email: String) = disabled()
    override suspend fun currentIdTokenResult(forceRefresh: Boolean): AuthTokenResult =
        AuthTokenResult.AuthNotConfigured
    override suspend fun reloadCurrentUser() = disabled()
    override fun signOut() = Unit

    private fun disabled() {
        _authState.value = _authState.value.copy(
            configured = false,
            ready = true,
            loading = false,
            message = "Account sign-in is disabled in this local-only build."
        )
    }
}
