package id.pantauanak.guard.data.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class AuthRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    val currentUser: FirebaseUser?
        get() = auth.currentUser

    fun observeAuthState(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser)
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    suspend fun loginParent(email: String, password: String): Result<FirebaseUser> {
        return runCatching {
            val result = auth.signInWithEmailAndPassword(email.trim(), password).await()
            result.user ?: error("Gagal memuat akun orang tua.")
        }
    }

    suspend fun registerParent(email: String, password: String): Result<FirebaseUser> {
        return runCatching {
            val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
            result.user ?: error("Gagal membuat akun orang tua.")
        }
    }

    suspend fun ensureChildDeviceAuth(): Result<FirebaseUser> {
        return runCatching {
            auth.currentUser ?: run {
                val result = auth.signInAnonymously().await()
                result.user ?: error("Gagal mengautentikasi perangkat anak.")
            }
        }
    }

    fun signOut() {
        auth.signOut()
    }
}
