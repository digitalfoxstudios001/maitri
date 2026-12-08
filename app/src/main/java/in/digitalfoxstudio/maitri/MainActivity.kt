package `in`.digitalfoxstudio.maitri

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
    private val auth by lazy { AuthRepository() }
    private val sessionStore by lazy { SecureSessionStore(this) }
    private var callbackSession by mutableStateOf<AuthSession?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleAuthIntent(intent)
        setContent {
            MaitriTheme {
                LoginScreen(
                    initialSession = callbackSession,
                    sendLink = { email, done ->
                        lifecycleScope.launch {
                            runCatching { auth.sendEmailSignInLink(email) }
                                .onSuccess { done(Result.success(Unit)) }
                                .onFailure { done(Result.failure(it)) }
                        }
                    },
                    signOut = {
                        lifecycleScope.launch {
                            sessionStore.clear()
                            callbackSession = null
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    private fun handleAuthIntent(intent: Intent?) {
        val session = auth.sessionFromRedirect(intent?.data) ?: return
        lifecycleScope.launch {
            runCatching { sessionStore.save(session) }
                .onSuccess { callbackSession = session }
        }
    }
}

@Composable
private fun MaitriTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Midnight, secondary = Gold, background = Cream,
            surface = Color.White, onPrimary = Color.White, onBackground = Ink
        ), content = content
    )
}

@Composable
private fun LoginScreen(
    initialSession: AuthSession?,
    sendLink: (String, (Result<Unit>) -> Unit) -> Unit,
    signOut: () -> Unit
) {
    var email by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var signedIn by remember { mutableStateOf<AuthSession?>(initialSession) }

    LaunchedEffect(initialSession) {
        if (initialSession != null) {
            signedIn = initialSession
            sent = false
            notice = null
        }
    }

    Box(Modifier.fillMaxSize().background(
        Brush.verticalGradient(listOf(Midnight, DeepBlue, Color(0xFF244D78)))
    )) {
        Column(
            Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                Modifier.size(82.dp), shape = CircleShape,
                color = Gold.copy(alpha = .16f),
                border = BorderStroke(1.dp, Gold.copy(alpha = .7f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Spa, "Maitri", tint = Gold, modifier = Modifier.size(46.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("मैत्री", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold)
            Text("MAITRI", color = Gold, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 5.sp)
            Spacer(Modifier.height(8.dp))
            Text("Connect through friendship, wisdom and compassion",
                color = Color.White.copy(alpha = .82f), textAlign = TextAlign.Center, fontSize = 14.sp)
            Spacer(Modifier.height(26.dp))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp),
                color = Cream, shadowElevation = 12.dp) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (signedIn == null) {
                        Text(if (sent) "Check your email" else "Welcome to Maitri",
                            color = Midnight, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (sent) "We sent a secure sign-in link to $email. Open that email and tap “Sign in to Maitri”. This app will open automatically."
                            else "Sign in or create your account with your email address.",
                            color = Ink.copy(alpha = .72f), fontSize = 13.sp, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(
                            value = email, onValueChange = { email = it.trim(); notice = null },
                            modifier = Modifier.fillMaxWidth(), enabled = !sent && !busy,
                            singleLine = true, label = { Text("Email address") },
                            leadingIcon = { Icon(Icons.Default.Mail, null) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            shape = RoundedCornerShape(14.dp)
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                busy = true
                                notice = null
                                sendLink(email) { result ->
                                    busy = false
                                    result.onSuccess {
                                        sent = true
                                        notice = "Sign-in link sent. Check your inbox and spam folder."
                                    }.onFailure { notice = it.message ?: "Could not send sign-in link." }
                                }
                            },
                            enabled = !busy && if (sent) email.contains("@")
                                else email.contains("@") && email.substringAfter("@").contains("."),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Midnight)
                        ) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                when { busy -> "Sending link…"; sent -> "Resend sign-in link"; else -> "Email me a sign-in link" },
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (sent && !busy) {
                            TextButton(onClick = { sent = false; notice = null }) {
                                Text("Change email address")
                            }
                        }
                        notice?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, color = if (it.startsWith("Sign-in link sent"))
                                Color(0xFF236342) else Color(0xFF9A3E32),
                                fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    } else {
                        Text("Welcome to Maitri", color = Midnight, fontSize = 23.sp,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("Email verified successfully", color = Color(0xFF236342),
                            fontWeight = FontWeight.SemiBold)
                        if (signedIn?.email.orEmpty().isNotBlank()) {
                            Text(signedIn?.email.orEmpty(), color = Ink)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("Your Maitri sign-in is complete.", color = Ink.copy(alpha = .75f),
                            textAlign = TextAlign.Center, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = {
                            signOut()
                            signedIn = null
                            sent = false
                            email = ""
                        }) { Text("Sign out") }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, null, tint = DeepBlue.copy(alpha = .7f),
                            modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Secure email verification • Your privacy matters",
                            color = Ink.copy(alpha = .65f), fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Language, null, tint = Gold, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text("हिन्दी  •  English  •  Pāli", color = Color.White.copy(alpha = .9f), fontSize = 13.sp)
            }
        }
        Text("A community rooted in compassion",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp),
            color = Color.White.copy(alpha = .7f), fontSize = 12.sp)
    }
}
