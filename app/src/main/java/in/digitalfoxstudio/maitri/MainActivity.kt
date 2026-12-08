package \`in\`.digitalfoxstudio.maitri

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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import \`in\`.digitalfoxstudio.maitri.data.auth.AuthRepository
import \`in\`.digitalfoxstudio.maitri.data.auth.AuthSession
import \`in\`.digitalfoxstudio.maitri.data.auth.SecureSessionStore
import kotlinx.coroutines.launch

private val Midnight = Color(0xFF102B52)
private val DeepBlue = Color(0xFF173D6B)
private val Gold = Color(0xFFD6AD55)
private val Cream = Color(0xFFFFF9EC)
private val Ink = Color(0xFF172B45)

class MainActivity : ComponentActivity() {
    private val auth by lazy { AuthRepository() }
    private val sessionStore by lazy { SecureSessionStore(this) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Midnight, secondary = Gold, background = Cream, surface = Color.White, onPrimary = Color.White, onBackground = Ink)) {
                MaitriLogin(
                    sendOtp = { value, phone, done -> lifecycleScope.launch {
                        runCatching { auth.sendOtp(value, phone) }.onSuccess { done(Result.success(Unit)) }.onFailure { done(Result.failure(it)) }
                    } },
                    verifyOtp = { value, code, phone, done -> lifecycleScope.launch {
                        runCatching { val s = auth.verifyOtp(value, code, phone); sessionStore.save(s); s }
                            .onSuccess { done(Result.success(it)) }.onFailure { done(Result.failure(it)) }
                    } },
                    signOut = { lifecycleScope.launch { sessionStore.clear() } }
                )
            }
        }
    }
}

@Composable
private fun MaitriLogin(
    sendOtp: (String, Boolean, (Result<Unit>) -> Unit) -> Unit,
    verifyOtp: (String, String, Boolean, (Result<AuthSession>) -> Unit) -> Unit,
    signOut: () -> Unit
) {
    var phone by remember { mutableStateOf(false) }
    var identifier by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<AuthSession?>(null) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Midnight, DeepBlue, Color(0xFF244D78))))) {
        Column(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(Modifier.size(82.dp), shape = CircleShape, color = Gold.copy(alpha = .16f), border = BorderStroke(1.dp, Gold.copy(alpha = .7f))) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Spa, "Maitri", tint = Gold, modifier = Modifier.size(46.dp)) }
            }
            Spacer(Modifier.height(16.dp))
            Text("मैत्री", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold)
            Text("MAITRI", color = Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 5.sp)
            Spacer(Modifier.height(8.dp))
            Text("Connect through friendship, wisdom and compassion", color = Color.White.copy(alpha = .82f), textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), color = Cream, shadowElevation = 12.dp) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (session == null) {
                        Text(if (codeSent) "Verify your " + (if (phone) "mobile number" else "email") else "Welcome to Maitri", color = Midnight, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(if (codeSent) "Enter the 6-digit code sent to $identifier. No sign-in links." else "Create an account or sign in using email or mobile number.", color = Ink.copy(alpha = .72f), textAlign = TextAlign.Center, fontSize = 13.sp)
                        if (!codeSent) {
                            Spacer(Modifier.height(14.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { phone = false; identifier = ""; message = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(containerColor = if (!phone) Gold.copy(alpha = .22f) else Cream)) { Icon(Icons.Default.Mail, null); Spacer(Modifier.width(5.dp)); Text("Email") }
                                OutlinedButton(onClick = { phone = true; identifier = ""; message = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(containerColor = if (phone) Gold.copy(alpha = .22f) else Cream)) { Icon(Icons.Default.Phone, null); Spacer(Modifier.width(5.dp)); Text("Mobile") }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(value = identifier, onValueChange = { identifier = if (phone) it.filter { c -> c.isDigit() || c == '+' }.take(16) else it.trim(); message = null },
                            modifier = Modifier.fillMaxWidth(), enabled = !codeSent && !busy, singleLine = true,
                            label = { Text(if (phone) "Mobile number with country code" else "Email address") },
                            placeholder = { Text(if (phone) "+919876543210" else "name@example.com") },
                            leadingIcon = { Icon(if (phone) Icons.Default.Phone else Icons.Default.Mail, null) },
                            keyboardOptions = KeyboardOptions(keyboardType = if (phone) KeyboardType.Phone else KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                        if (codeSent) {
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(6); message = null },
                                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy, label = { Text("6-digit verification code") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), shape = RoundedCornerShape(14.dp))
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            busy = true
                            if (!codeSent) sendOtp(identifier, phone) { result ->
                                busy = false
                                result.onSuccess { codeSent = true; message = "Code requested. Check your email or SMS." }.onFailure { message = it.message ?: "Could not send code." }
                            } else verifyOtp(identifier, code, phone) { result ->
                                busy = false
                                result.onSuccess { session = it; message = null }.onFailure { message = it.message ?: "Incorrect or expired code." }
                            }
                        }, enabled = !busy && if (codeSent) code.length == 6 else if (phone) identifier.matches(Regex("^\\+[1-9][0-9]{7,14}$")) else identifier.contains("@") && identifier.substringAfter("@").contains("."),
                            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(15.dp), colors = ButtonDefaults.buttonColors(containerColor = Midnight)) {
                            if (busy) { CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                            Text(if (busy) "Please wait…" else if (codeSent) "Verify and continue" else "Send verification code", fontWeight = FontWeight.SemiBold)
                        }
                        if (codeSent && !busy) {
                            TextButton(onClick = { code = ""; sendOtp(identifier, phone) { result -> result.onSuccess { message = "A new code was requested." }.onFailure { message = it.message } } }) { Text("Resend code") }
                            TextButton(onClick = { codeSent = false; code = ""; identifier = ""; message = null }) { Text("Change email or mobile number") }
                        }
                        message?.let { Spacer(Modifier.height(6.dp)); Text(it, color = if (it.startsWith("Code requested") || it.startsWith("A new code")) Color(0xFF236342) else Color(0xFF9A3E32), textAlign = TextAlign.Center, fontSize = 12.sp) }
                    } else {
                        Text("Welcome to Maitri", color = Midnight, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text("Verification successful", color = Color(0xFF236342), fontWeight = FontWeight.SemiBold)
                        Text(session?.email.orEmpty(), color = Ink)
                        OutlinedButton(onClick = { signOut(); session = null; codeSent = false; code = ""; identifier = "" }) { Text("Sign out") }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Lock, null, tint = DeepBlue.copy(alpha = .7f), modifier = Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)); Text("Secure one-time-code verification", color = Ink.copy(alpha = .65f), fontSize = 11.sp) }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Language, null, tint = Gold, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(7.dp)); Text("हिन्दी  •  English  •  Pāli", color = Color.White.copy(alpha = .9f), fontSize = 13.sp) }
        }
        Text("A community rooted in compassion", Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp), color = Color.White.copy(alpha = .7f), fontSize = 12.sp)
    }
}
