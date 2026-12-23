@file:Suppress("DEPRECATION")

package app.velotube.player.core.auth

import android.accounts.Account
import android.content.Context
import android.content.Intent
import app.velotube.player.core.model.GoogleAccountState
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class ConsentRequiredException(val consentIntent: Intent) :
    Exception("Izin akses YouTube diperlukan")

class GoogleYouTubeAuthManager(context: Context) {

    private val appContext = context.applicationContext

    private val signInOptions: GoogleSignInOptions by lazy {
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
            .requestScopes(Scope(YOUTUBE_FULL_SCOPE))
            .build()
    }

    private val signInClient: GoogleSignInClient by lazy {
        GoogleSignIn.getClient(appContext, signInOptions)
    }

    private val basicSignInOptions: GoogleSignInOptions by lazy {
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
            .build()
    }

    private val basicSignInClient: GoogleSignInClient by lazy {
        GoogleSignIn.getClient(appContext, basicSignInOptions)
    }

    @Volatile
    private var cachedToken: String? = null

    @Volatile
    private var cachedTokenExpiryMs: Long = 0L

    fun currentAccount(): GoogleAccountState? {
        return GoogleSignIn.getLastSignedInAccount(appContext)?.toAccountState()
    }

    fun buildSignInIntent(): Intent = signInClient.signInIntent

    fun buildBasicSignInIntent(): Intent = basicSignInClient.signInIntent

    fun handleSignInResult(data: Intent?): Result<GoogleAccountState> {
        return runCatching {
            val task = GoogleSignIn.getSignedInAccountFromIntent(data)
            val account = task.getResult(ApiException::class.java)
            cachedToken = null
            cachedTokenExpiryMs = 0L
            account.toAccountState()
        }
    }

    suspend fun acquireYouTubeAccessToken(forceRefresh: Boolean = false): String? =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (!forceRefresh && !cachedToken.isNullOrBlank() && now < cachedTokenExpiryMs) {
                return@withContext cachedToken
            }

            val lastSignedIn = GoogleSignIn.getLastSignedInAccount(appContext) ?: return@withContext null
            val account: Account = lastSignedIn.account
                ?: lastSignedIn.email?.let { Account(it, "com.google") }
                ?: return@withContext null

            if (forceRefresh && !cachedToken.isNullOrBlank()) {
                runCatching { GoogleAuthUtil.clearToken(appContext, cachedToken!!) }
                cachedToken = null
                cachedTokenExpiryMs = 0L
            }

            try {
                val token = GoogleAuthUtil.getToken(
                    appContext,
                    account,
                    "oauth2:$YOUTUBE_FULL_SCOPE",
                )
                cachedToken = token
                cachedTokenExpiryMs = now + 45L * 60L * 1000L
                token
            } catch (recoverable: UserRecoverableAuthException) {
                val intent = recoverable.intent
                if (intent != null) {
                    throw ConsentRequiredException(intent)
                }
                throw recoverable
            }
        }

    fun invalidateToken() {
        val old = cachedToken
        cachedToken = null
        cachedTokenExpiryMs = 0L
        if (!old.isNullOrBlank()) {
            runCatching { GoogleAuthUtil.clearToken(appContext, old) }
        }
    }

    suspend fun signOut() {
        invalidateToken()
        suspendCancellableCoroutine<Unit> { cont ->
            signInClient.signOut().addOnCompleteListener {
                basicSignInClient.signOut().addOnCompleteListener {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    private fun GoogleSignInAccount.toAccountState(): GoogleAccountState {
        return GoogleAccountState(
            email = email.orEmpty(),
            displayName = displayName?.takeIf { it.isNotBlank() }
                ?: email?.substringBefore('@')
                ?: "Akun Google",
            photoUrl = photoUrl?.toString(),
        )
    }

    companion object {
        const val YOUTUBE_FULL_SCOPE = "https://www.googleapis.com/auth/youtube.force-ssl"

        fun shouldFallbackToBasicSignIn(err: Throwable): Boolean {
            return err is ApiException && (err.statusCode == 10 || err.statusCode == 12500)
        }

        fun isUserCancelled(err: Throwable): Boolean {
            if (err is ApiException && err.statusCode == 12501) return true
            val msg = err.message.orEmpty()
            return msg.contains("12501") || msg.contains("cancel", ignoreCase = true)
        }

        fun formatSignInError(err: Throwable): String {
            return if (err is ApiException) {
                when (err.statusCode) {
                    10 -> "Konfigurasi OAuth / SHA-1 belum cocok (kode 10)."
                    7 -> "Koneksi internet bermasalah (kode 7)."
                    12500 -> "Google Sign-In gagal memverifikasi akun (kode 12500)."
                    12501 -> "Login Google dibatalkan."
                    else -> "Login Google gagal (kode ${err.statusCode})."
                }
            } else {
                err.message ?: "Login Google gagal."
            }
        }
    }
}
