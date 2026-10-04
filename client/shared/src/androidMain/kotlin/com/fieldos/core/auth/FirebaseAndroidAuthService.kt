package com.fieldos.core.auth

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** Android adapter over the official Firebase Auth SDK (session persistence and token refresh handled by the SDK). */
class FirebaseAndroidAuthService(private val auth: FirebaseAuth) : AuthService {

    private val user = MutableStateFlow(auth.currentUser?.toAuthUser())
    override val currentUser: StateFlow<AuthUser?> = user.asStateFlow()

    init {
        auth.addAuthStateListener { user.value = it.currentUser?.toAuthUser() }
    }

    override suspend fun signIn(email: String, password: String): AuthUser = mapped {
        auth.signInWithEmailAndPassword(email.trim(), password).await().user!!.toAuthUser()
    }

    override suspend fun register(email: String, password: String): AuthUser = mapped {
        auth.createUserWithEmailAndPassword(email.trim(), password).await().user!!.toAuthUser()
    }

    override suspend fun sendPasswordReset(email: String) = mapped {
        auth.sendPasswordResetEmail(email.trim()).await()
        Unit
    }

    override suspend fun idToken(forceRefresh: Boolean): String? = mapped {
        auth.currentUser?.getIdToken(forceRefresh)?.await()?.token
    }

    override suspend fun signOut() = auth.signOut()

    private suspend fun <T> mapped(block: suspend () -> T): T =
        try {
            block()
        } catch (e: FirebaseAuthWeakPasswordException) {
            throw AuthException(AuthError.WeakPassword, cause = e)
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            throw AuthException(if (e.errorCode == "ERROR_INVALID_EMAIL") AuthError.InvalidEmail else AuthError.InvalidCredentials, cause = e)
        } catch (e: FirebaseAuthUserCollisionException) {
            throw AuthException(AuthError.EmailAlreadyInUse, cause = e)
        } catch (e: FirebaseAuthInvalidUserException) {
            throw AuthException(if (e.errorCode == "ERROR_USER_DISABLED") AuthError.UserDisabled else AuthError.InvalidCredentials, cause = e)
        } catch (e: FirebaseTooManyRequestsException) {
            throw AuthException(AuthError.TooManyRequests, cause = e)
        } catch (e: FirebaseNetworkException) {
            throw AuthException(AuthError.Network, cause = e)
        }

    private fun FirebaseUser.toAuthUser() = AuthUser(uid, email)
}
