package `in`.digitalfoxstudio.maitri

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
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
import `in`.digitalfoxstudio.maitri.data.auth.AuthRepository
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import `in`.digitalfoxstudio.maitri.data.auth.SecureSessionStore
import kotlinx.coroutines.launch

private val Midnight = Color(0xFF102B52)
private val DeepBlue = Color(0xFF173D6B)
private val Gold = Color(0xFFD6AD55)
private val Cream = Color(0xFFFFF9EC)
private val Ink = Color(0xFF172B45)

class MainActivity : ComponentActivity() {
    private val auth by lazy { AuthRepository(this) }
    private val sessionStore by lazy { SecureSessionStore(this) }
    private var googleCallback: ((Result<AuthSession>) -> Unit)? = null

    private fun handleGoogleCallback(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "in.digitalfoxstudio.maitri" || uri.host != "login-callback") return
        val code = uri.getQueryParameter("code")
        val error = uri.getQueryParameter("error_description") ?: uri.getQueryParameter("error")
        lifecycleScope.launch {
            val result = runCatching {
                if (!error.isNullOrBlank()) throw IllegalStateException(error)
                if (code.isNullOrBlank()) throw IllegalStateException("Google did not return an authorization code.")
                auth.exchangeGoogleCode(code)
            }
            result.onSuccess { sessionStore.save(it) }
            googleCallback?.invoke(result)
            googleCallback = null
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleGoogleCallback(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Midnight, secondary = Gold, background = Cream,
                    surface = Color.White, onPrimary = Color.White, onBackground = Ink
                )
            ) {
                MaitriGoogleLogin(
                    signOut = { lifecycleScope.launch { sessionStore.clear() } },
                    googleSignIn = { callback ->
                        googleCallback = callback
                        runCatching { auth.startGoogleSignIn(this@MainActivity) }
                            .onFailure { googleCallback = null; callback(Result.failure(it)) }
                    }
                )
            }
        }
        handleGoogleCallback(intent)
    }
}

@Composable
private fun MaitriGoogleLogin(
    signOut: () -> Unit,
    googleSignIn: (((Result<AuthSession>) -> Unit) -> Unit)
) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<AuthSession?>(null) }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Midnight, DeepBlue, Color(0xFF244D78)))
        )
    ) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                Modifier.size(94.dp), shape = CircleShape,
                color = Gold.copy(alpha = .16f),
                border = BorderStroke(1.dp, Gold.copy(alpha = .7f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Spa, "Maitri", tint = Gold, modifier = Modifier.size(54.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("मैत्री", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Text("MAITRI", color = Gold, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 5.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                "Connect through friendship, wisdom and compassion",
                color = Color.White.copy(alpha = .86f), textAlign = TextAlign.Center,
                fontSize = 15.sp
            )
            Spacer(Modifier.height(34.dp))
            Surface(
                Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                color = Cream, shadowElevation = 14.dp
            ) {
                Column(
                    Modifier.padding(horizontal = 24.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (session == null) {
                        Text(
                            "Welcome to Maitri",
                            color = Midnight, fontSize = 24.sp, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Sign in or create your account securely with your Google account.",
                            color = Ink.copy(alpha = .76f), textAlign = TextAlign.Center,
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(24.dp))
                        Button(
                            onClick = {
                                busy = true
                                message = null
                                googleSignIn { result ->
                                    busy = false
                                    result.onSuccess { session = it }
                                        .onFailure { message = it.message ?: "Google sign-in failed. Please try again." }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Midnight,
                                disabledContainerColor = Midnight.copy(alpha = .65f)
                            )
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(12.dp))
                                Text("Connecting to Google…", fontWeight = FontWeight.SemiBold)
                            } else {
                                Text("G", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                                Spacer(Modifier.width(12.dp))
                                Text("Continue with Google", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            }
                        }
                        message?.let {
                            Spacer(Modifier.height(14.dp))
                            Text(
                                it, color = Color(0xFF9A3E32),
                                textAlign = TextAlign.Center, fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "One account. One simple sign-in.",
                            color = Ink.copy(alpha = .62f), fontSize = 12.sp
                        )
                    } else {
                        Text(
                            "Welcome to Maitri",
                            color = Midnight, fontSize = 24.sp, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "You are signed in with Google.",
                            color = Color(0xFF236342), fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            session?.email.orEmpty(),
                            color = Ink, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(22.dp))
                        OutlinedButton(
                            onClick = {
                                signOut()
                                session = null
                                message = null
                            },
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Sign out") }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Language, null, tint = Gold, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("हिन्दी  •  English  •  Pāli", color = Color.White.copy(alpha = .92f), fontSize = 14.sp)
            }
            Spacer(Modifier.height(36.dp))
            Text(
                "A community rooted in compassion",
                color = Color.White.copy(alpha = .72f), fontSize = 12.sp
            )
        }
    }
}
