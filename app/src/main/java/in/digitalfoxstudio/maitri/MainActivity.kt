package `in`.digitalfoxstudio.maitri

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
                MaitriLogin(
                    authenticate = { identifier, password, phone, createAccount, done ->
                        lifecycleScope.launch {
                            runCatching {
                                if (createAccount) auth.signUp(identifier, password, phone)
                                else auth.signIn(identifier, password, phone)
                            }.onSuccess { sessionStore.save(it); done(Result.success(it)) }
                                .onFailure { done(Result.failure(it)) }
                        }
                    },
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
private fun MaitriLogin(
    authenticate: (String, String, Boolean, Boolean, (Result<AuthSession>) -> Unit) -> Unit,
    signOut: () -> Unit,
    googleSignIn: (((Result<AuthSession>) -> Unit) -> Unit)
) {
    var usePhone by remember { mutableStateOf(false) }
    var createAccount by remember { mutableStateOf(false) }
    var identifier by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<AuthSession?>(null) }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Midnight, DeepBlue, Color(0xFF244D78)))
        )
    ) {
        Column(
            Modifier.fillMaxSize().align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 18.dp),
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
            Text("MAITRI", color = Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 5.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "Connect through friendship, wisdom and compassion",
                color = Color.White.copy(alpha = .82f), textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            Surface(
                Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp),
                color = Cream, shadowElevation = 12.dp
            ) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (session == null) {
                        Text(
                            if (createAccount) "Create your account" else "Welcome back",
                            color = Midnight, fontSize = 23.sp, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(7.dp))
                        Text(
                            "Choose Google for the quickest sign-in, or use email/mobile and password.",
                            color = Ink.copy(alpha = .72f), textAlign = TextAlign.Center, fontSize = 13.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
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
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(15.dp),
                            border = BorderStroke(1.dp, DeepBlue.copy(alpha = .35f))
                        ) {
                            Text("G", color = Color(0xFF4285F4), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Spacer(Modifier.width(10.dp))
                            Text("Continue with Google", color = Midnight, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            "OR CONTINUE WITH EMAIL OR MOBILE",
                            color = Ink.copy(alpha = .58f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { usePhone = false; identifier = ""; message = null },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (!usePhone) Gold.copy(alpha = .24f) else Cream
                                )
                            ) {
                                Icon(Icons.Default.Mail, null); Spacer(Modifier.width(5.dp)); Text("Email")
                            }
                            OutlinedButton(
                                onClick = { usePhone = true; identifier = ""; message = null },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (usePhone) Gold.copy(alpha = .24f) else Cream
                                )
                            ) {
                                Icon(Icons.Default.Phone, null); Spacer(Modifier.width(5.dp)); Text("Mobile")
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = identifier,
                            onValueChange = {
                                identifier = if (usePhone) it.filter { c -> c.isDigit() || c == '+' }.take(16) else it.trim()
                                message = null
                            },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                            label = { Text(if (usePhone) "Mobile number with country code" else "Email address") },
                            placeholder = { Text(if (usePhone) "+919876543210" else "name@example.com") },
                            leadingIcon = { Icon(if (usePhone) Icons.Default.Phone else Icons.Default.Mail, null) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (usePhone) KeyboardType.Phone else KeyboardType.Email
                            ),
                            shape = RoundedCornerShape(14.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = password, onValueChange = { password = it; message = null },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                            label = { Text("Password (minimum 8 characters)") },
                            leadingIcon = { Icon(Icons.Default.Lock, null) },
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            shape = RoundedCornerShape(14.dp)
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = showPassword, onCheckedChange = { showPassword = it })
                            Text("Show password", color = Ink.copy(alpha = .75f), fontSize = 13.sp)
                        }
                        if (createAccount) {
                            OutlinedTextField(
                                value = confirmPassword, onValueChange = { confirmPassword = it; message = null },
                                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                                label = { Text("Confirm password") },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                shape = RoundedCornerShape(14.dp)
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                if (createAccount && password != confirmPassword) {
                                    message = "Passwords do not match."
                                } else {
                                    busy = true
                                    message = null
                                    authenticate(identifier, password, usePhone, createAccount) { result ->
                                        busy = false
                                        result.onSuccess { session = it }
                                            .onFailure { message = it.message ?: "Could not authenticate. Please try again." }
                                    }
                                }
                            },
                            enabled = !busy && password.length >= 8 &&
                                (if (usePhone) identifier.matches(Regex("^\\+[1-9][0-9]{7,14}$"))
                                else identifier.contains("@") && identifier.substringAfter("@").contains(".")) &&
                                (!createAccount || confirmPassword.isNotEmpty()),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Midnight)
                        ) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                if (busy) "Please wait…" else if (createAccount) "Create account" else "Sign in",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        TextButton(
                            onClick = {
                                createAccount = !createAccount
                                confirmPassword = ""
                                message = null
                            },
                            enabled = !busy
                        ) {
                            Text(if (createAccount) "Already have an account? Sign in" else "New to Maitri? Create account")
                        }
                        message?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(it, color = Color(0xFF9A3E32), textAlign = TextAlign.Center, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "No OTP or SMS required.",
                            color = Ink.copy(alpha = .62f), fontSize = 11.sp, textAlign = TextAlign.Center
                        )
                    } else {
                        Text("Welcome to Maitri", color = Midnight, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("You are signed in.", color = Color(0xFF236342), fontWeight = FontWeight.SemiBold)
                        Text(session?.email.orEmpty(), color = Ink)
                        Spacer(Modifier.height(14.dp))
                        OutlinedButton(onClick = {
                            signOut()
                            session = null
                            identifier = ""
                            password = ""
                            confirmPassword = ""
                        }) { Text("Sign out") }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, null, tint = DeepBlue.copy(alpha = .7f), modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Secure password authentication", color = Ink.copy(alpha = .65f), fontSize = 11.sp)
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
    }
}
