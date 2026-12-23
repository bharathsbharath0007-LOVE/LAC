package com.example.auth

import com.example.firebase.MitrFirebase
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.Flow

/**
 * Clean repository abstraction over Firebase Auth state so Activities and Composables
 * never call `MitrFirebase.auth()` directly.
 */
object AuthSessionRepository {
    val currentUser: FirebaseUser?
        get() = runCatching { MitrFirebase.auth().currentUser }.getOrNull()

    fun observeAuthState(): Flow<FirebaseUser?> = MitrFirebase.authStateFlow()
}
