package `in`.digitalfoxstudio.maitri

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.digitalfoxstudio.maitri.data.auth.AuthRepository
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import `in`.digitalfoxstudio.maitri.data.auth.SecureSessionStore
import `in`.digitalfoxstudio.maitri.data.home.DashboardRepository
import `in`.digitalfoxstudio.maitri.ui.dashboard.MaitriDashboard
import `in`.digitalfoxstudio.maitri.notifications.PushTokenRegistrar
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private val Midnight = Color(0xFF4923B8)
private val DeepBlue = Color(0xFF7929D2)
private val Gold = Color(0xFFF06AAE)
private val Cream = Color(0xFFF8F5FF)
private val Ink = Color(0xFF2D2148)

class MainActivity : ComponentActivity() {
    private val auth by lazy { AuthRepository(this) }
    private val sessionStore by lazy { SecureSessionStore(this) }
    private val sessionState = mutableStateOf<AuthSession?>(null)
    private var googleCallback: ((Result<AuthSession>) -> Unit)? = null
    private var sessionRefreshInFlight = false

    private fun refreshSavedSessionIfNeeded() {
        val saved = sessionState.value ?: return
        if (sessionRefreshInFlight) return
        sessionRefreshInFlight = true
        lifecycleScope.launch {
            runCatching { auth.refreshIfNeeded(saved) }
                .onSuccess { sessionStore.save(it); sessionState.value = it }
            sessionRefreshInFlight = false
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSavedSessionIfNeeded()
    }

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
            result.onSuccess {
                sessionStore.save(it)
                sessionState.value = it
                runCatching { PushTokenRegistrar.register(this@MainActivity, it) }
            }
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
        sessionState.value = sessionStore.load()
        sessionState.value?.let { saved -> lifecycleScope.launch { runCatching { PushTokenRegistrar.register(this@MainActivity, saved) } } }
        refreshSavedSessionIfNeeded()
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Midnight, secondary = Gold, background = Cream,
                    surface = Color.White, onPrimary = Color.White, onBackground = Ink
                )
            ) {
                var splashVisible by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    delay(3_000)
                    splashVisible = false
                }
                if (splashVisible) {
                    MaitriSplashScreen()
                } else {
                    val session = sessionState.value
                    if (session != null) {
                        MaitriDashboard(
                            session = session,
                            repository = remember { DashboardRepository() },
                            onLogout = {
                                val current = sessionState.value
                                lifecycleScope.launch {
                                    if (current != null) runCatching { auth.signOut(current) }
                                    sessionStore.clear()
                                    sessionState.value = null
                                }
                            }
                        )
                    } else {
                        MaitriGoogleLogin(
                            googleSignIn = { callback ->
                                googleCallback = callback
                                runCatching { auth.startGoogleSignIn(this@MainActivity) }
                                    .onFailure {
                                        googleCallback = null
                                        callback(Result.failure(it))
                                    }
                            }
                        )
                    }
                }
            }
        }
        handleGoogleCallback(intent)
    }
}

@Composable
private fun MaitriSplashScreen() {
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF4520B5), Color(0xFF7928D1), Color(0xFFEA69B5)))
        ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                modifier = Modifier.size(112.dp),
                shape = CircleShape,
                color = Gold.copy(alpha = .16f),
                border = BorderStroke(1.dp, Gold.copy(alpha = .8f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(painter = painterResource(id = R.drawable.launcher_lotus_foreground), contentDescription = "Maitri lotus logo", modifier = Modifier.padding(12.dp))
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("मैत्री", color = Color.White, fontSize = 42.sp, fontWeight = FontWeight.Bold)
            Text("MAITRI", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
            Spacer(Modifier.height(12.dp))
            Text("Connect • Share • Belong", color = Color.White.copy(alpha = .92f), fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(30.dp))
            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Gold, strokeWidth = 2.dp)
            Spacer(Modifier.height(18.dp))
            Text("Digital FOX Studio", color = Color.White.copy(alpha = .68f), fontSize = 11.sp)
        }
    }
}

@Composable
private fun MaitriGoogleLogin(
    googleSignIn: (((Result<AuthSession>) -> Unit) -> Unit)
) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFFF7F2FF), Color(0xFFFFF4FA)))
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
                color = Midnight.copy(alpha = .96f),
                border = BorderStroke(1.dp, Gold.copy(alpha = .85f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(painter = painterResource(id = R.drawable.launcher_lotus_foreground), contentDescription = "Maitri lotus logo", modifier = Modifier.padding(10.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("मैत्री", color = Midnight, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Text("MAITRI", color = DeepBlue, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 5.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                "Your social world in one place. Connect • Share • Belong.",
                color = Ink.copy(alpha = .78f), textAlign = TextAlign.Center,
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
                    Text("Welcome to Maitri", color = Midnight, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Sign in or create your account securely with your Google account.",
                        color = Ink.copy(alpha = .76f), textAlign = TextAlign.Center, fontSize = 14.sp
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = {
                            busy = true
                            message = null
                            googleSignIn { result ->
                                busy = false
                                result.onFailure { message = it.message ?: "Google sign-in failed. Please try again." }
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
                            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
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
                        Text(it, color = Color(0xFF9A3E32), textAlign = TextAlign.Center, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("One account. One simple sign-in.", color = Ink.copy(alpha = .62f), fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("हिन्दी  •  English  •  Pāli", color = Ink.copy(alpha = .86f), fontSize = 14.sp)
            Spacer(Modifier.height(36.dp))
            Text("A community rooted in compassion", color = Ink.copy(alpha = .68f), fontSize = 12.sp)
        }
    }
}
