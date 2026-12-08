package in.digitalfoxstudio.maitri

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

private val Midnight = Color(0xFF102B52)
private val DeepBlue = Color(0xFF173D6B)
private val Gold = Color(0xFFD6AD55)
private val Cream = Color(0xFFFFF9EC)
private val Ink = Color(0xFF172B45)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaitriTheme {
                MaitriLogin(
                    onGoogleSignIn = { onResult -> signInWithGoogle(onResult) }
                )
            }
        }
    }

    private fun signInWithGoogle(onResult: (Result<String>) -> Unit) {
        val clientId = BuildConfig.GOOGLE_WEB_CLIENT_ID
        if (clientId.isBlank()) {
            onResult(Result.failure(IllegalStateException("Google OAuth is not configured yet. Add GOOGLE_WEB_CLIENT_ID to GitHub Actions secrets.")))
            return
        }
        lifecycleScope.launch {
            try {
                val option = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(false)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(option)
                    .build()
                val credential = CredentialManager.create(this@MainActivity)
                    .getCredential(this@MainActivity, request).credential
                if (credential !is androidx.credentials.CustomCredential ||
                    credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    throw IllegalStateException("Google did not return a valid ID token.")
                }
                val googleToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                val session = exchangeGoogleToken(googleToken)
                onResult(Result.success(session))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    private suspend fun exchangeGoogleToken(idToken: String): String = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("provider", "google")
            .put("id_token", idToken)
            .toString()
        val body = payload.toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("${BuildConfig.SUPABASE_URL}/auth/v1/token?grant_type=id_token")
            .addHeader("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()
        OkHttpClient().newCall(request).execute().use { response ->
            val responseText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(responseText).optString("msg") }.getOrDefault("")
                throw IOException(message.ifBlank { "Sign-in failed (HTTP ${response.code}). Check Google OAuth configuration." })
            }
            val json = JSONObject(responseText)
            json.optString("access_token").takeIf { it.isNotBlank() }
                ?: throw IOException("Authentication response did not include a session.")
        }
    }
}

@Composable
private fun MaitriTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Midnight,
            secondary = Gold,
            background = Cream,
            surface = Color.White,
            onPrimary = Color.White,
            onBackground = Ink
        ),
        content = content
    )
}

@Composable
private fun MaitriLogin(onGoogleSignIn: ((Result<String>) -> Unit) -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var signedIn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Midnight, DeepBlue, Color(0xFF244D78)))
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier.size(88.dp),
                shape = CircleShape,
                color = Gold.copy(alpha = 0.16f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Gold.copy(alpha = 0.7f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Spa, contentDescription = "Maitri symbol", tint = Gold, modifier = Modifier.size(48.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("मैत्री", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold)
            Text("MAITRI", color = Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 5.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "Connect through friendship, wisdom and compassion",
                color = Color.White.copy(alpha = 0.82f),
                textAlign = TextAlign.Center,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(30.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = Cream,
                shadowElevation = 12.dp
            ) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (signedIn) "Welcome to Maitri" else "Welcome",
                        color = Midnight,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (signedIn) "Your Google account is connected." else "Sign in securely with your Google account",
                        color = Ink.copy(alpha = 0.7f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(22.dp))
                    Button(
                        onClick = {
                            busy = true
                            message = null
                            onGoogleSignIn { result ->
                                busy = false
                                result.onSuccess {
                                    signedIn = true
                                    message = "Google authentication succeeded. Your session will be securely persisted in the next authentication milestone."
                                }.onFailure {
                                    message = it.message ?: "Unable to sign in. Please try again."
                                }
                            }
                        },
                        enabled = !busy && !signedIn,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Midnight)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Connecting…")
                        } else {
                            Text(if (signedIn) "Signed in" else "Continue with Google", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (message != null) {
                        Spacer(Modifier.height(14.dp))
                        Text(message!!, color = if (signedIn) Color(0xFF236342) else Color(0xFF9A3E32), fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = DeepBlue.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Secure sign-in • Your privacy matters", color = Ink.copy(alpha = 0.65f), fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Language, contentDescription = null, tint = Gold, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text("हिन्दी  •  English  •  Pāli", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp)
            }
        }
        Text(
            "A community rooted in compassion",
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp
        )
    }
}
