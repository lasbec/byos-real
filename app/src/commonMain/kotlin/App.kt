package byosreal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val blue = Color(0xff284fdb)
internal val corners = RoundedCornerShape(20.dp)

@Composable
fun ByosApp(
    client: ByosClient,
    device: Device,
    initialAddress: String = "",
    foreground: Boolean = true,
    darkTheme: Boolean = isSystemInDarkTheme(),
    backHandler: @Composable (() -> Unit) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val model = remember(client, device) { Community(client, device, scope) }
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = Color(0xffb3c5ff),
            onPrimary = Color(0xff0a276e),
            primaryContainer = Color(0xff253c77),
            onPrimaryContainer = Color(0xffe0e7ff),
            background = Color(0xff111624),
            surface = Color(0xff111624),
            surfaceContainer = Color(0xff1a2235),
            surfaceVariant = Color(0xff27324a),
        )
    } else {
        lightColorScheme(
            primary = blue,
            primaryContainer = Color(0xffe2e9ff),
            onPrimaryContainer = Color(0xff15327e),
            background = Color(0xfffafbff),
            surface = Color(0xfffafbff),
            surfaceContainer = Color(0xffedf1fc),
            surfaceVariant = Color(0xffe2e8f5),
        )
    }
    MaterialTheme(colorScheme = colors) {
        Scaffold(
            bottomBar = {
                if (model.today != null && model.selected == null && model.draft == null) {
                    NavigationBar {
                        Tab.entries.forEach { tab ->
                            val icon = when (tab) {
                                Tab.Today -> Icons.Rounded.PhotoCamera
                                Tab.Friends -> Icons.Rounded.People
                                Tab.Memories -> Icons.Rounded.Collections
                                Tab.Profile -> Icons.Rounded.Person
                            }
                            NavigationBarItem(
                                selected = model.tab == tab,
                                onClick = { model.switchTo(tab) },
                                enabled = !model.busy,
                                icon = { Icon(icon, null) },
                                label = { Text(tab.name) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = colors.primary.copy(alpha = .14f),
                                    selectedIconColor = colors.primary,
                                ),
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Column(
                Modifier.padding(padding).fillMaxSize().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (model.busy && !model.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Spacer(Modifier.height(4.dp))
                if (model.refreshFailed) {
                    Surface(color = colors.secondaryContainer) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Refresh failed. Content may be out of date.",
                                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                            TextButton(model::refresh, enabled = !model.busy) { Text("Retry") }
                        }
                    }
                }
                model.message?.let {
                    Surface(color = colors.errorContainer) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(it, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                            IconButton({ model.message = null }) { Icon(Icons.Rounded.Close, "Dismiss") }
                        }
                    }
                }
                Box(Modifier.widthIn(max = 540.dp).fillMaxHeight()) {
                    val today = model.today
                    val saved = model.saved
                    if (saved != null) {
                        LaunchedEffect(saved) { model.resume() }
                        Column(Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()).padding(24.dp)) {
                            Text(saved.username, style = MaterialTheme.typography.headlineSmall)
                            Text(saved.address)
                            if (!model.busy) {
                                Button(model::resume) { Text("Reconnect") }
                                TextButton(model::signOut) { Text("Forget session") }
                            }
                        }
                    } else if (today == null) {
                        key(initialAddress) { SignIn(model, initialAddress) }
                    } else {
                        LaunchedEffect(foreground, model.server) {
                            if (foreground) {
                                model.refresh()
                                while (true) {
                                    delay(30_000)
                                    model.poll()
                                }
                            }
                        }
                        if (model.selected != null || model.draft != null) {
                            backHandler(model::back)
                        }
                        Home(model, today)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Landscape(modifier: Modifier) {
    Canvas(modifier.clip(corners)) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xff537cf2), Color(0xffa4c9ff), Color(0xffffd6a5))))
        drawCircle(Color(0xffffe8ad), h * .21f, Offset(w * .71f, h * .39f))
        val far = Path().apply {
            moveTo(0f, .58f * h)
            lineTo(.19f * w, .29f * h)
            lineTo(.52f * w, .72f * h)
            lineTo(.82f * w, .42f * h)
            lineTo(w, .59f * h)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(far, Color(0xff526bc4))
        drawRect(Color(0xff92bdff), Offset(0f, h * .72f), Size(w, h * .28f))
        val slope = Path().apply {
            moveTo(0f, h * .43f)
            lineTo(w * .62f, h)
            lineTo(0f, h)
            close()
            moveTo(w, h * .58f)
            lineTo(w * .55f, h)
            lineTo(w, h)
            close()
        }
        drawPath(slope, Color(0xff17367e))
        for (i in 0..3) {
            val x = (.60f + .022f * i) * w
            val y = (.76f + i * .05f) * h
            drawLine(Color(0xffffedbd), Offset(x, y), Offset(x + w * (.12f - i * .025f), y), 2.dp.toPx())
        }
    }
}

@Composable
private fun SignIn(model: Community, initialAddress: String) {
    var address by remember { mutableStateOf(initialAddress) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var invitation by remember { mutableStateOf("") }
    var profile by remember(address) { mutableStateOf(Profile("", "")) }
    var policy by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CameraAlt, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("ByosReal", fontSize = 23.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp)
        }
        Landscape(Modifier.fillMaxWidth().aspectRatio(2.15f))
        Text(if (policy == null) "Sign in" else "Create account", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(info.ifEmpty { "Use the server your community shared with you." })
        OutlinedTextField(
            address,
            { address = it.trim(); policy = null; invitation = ""; info = ""; password = "" },
            Modifier.fillMaxWidth(),
            label = { Text("Server URL or invitation link") },
            placeholder = { Text("https://photos.example.org") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
            enabled = !model.busy,
        )
        if (model.device.supportsScan) {
            TextButton(
                onClick = {
                    model.launch {
                        val scanned = model.device.scan() ?: return@launch
                        address = scanned
                        name = ""
                        password = ""
                        invitation = ""
                        policy = null
                        info = ""
                    }
                },
                enabled = !model.busy,
            ) {
                Icon(Icons.Rounded.QrCodeScanner, null)
                Spacer(Modifier.width(8.dp))
                Text("Scan server or invitation")
            }
        }
        if ("/join#" in address) {
            Button(
                onClick = {
                    model.launch {
                        val link = Invitation.parse(address)
                        val registration = model.client.serverInfo(link.server).registration
                        address = link.server
                        invitation = link.code
                        policy = registration
                        info = "Confirm the server above before sharing your photos."
                    }
                },
                enabled = !model.busy,
            ) { Text("Review invitation") }
            return@Column
        }
        if (policy == "closed") {
            Text("Ask your server administrator to create your account.")
        } else {
            val validName = usernamePattern.matches(name)
            val passwordBytes = password.encodeToByteArray().size
            val validPassword = if (policy == null) password.isNotEmpty() else passwordBytes in 12..72
            OutlinedTextField(name, { name = it.trim() }, Modifier.fillMaxWidth(),
                label = { Text("Username") }, singleLine = true, enabled = !model.busy,
                isError = name.isNotEmpty() && !validName)
            if (name.isNotEmpty() && !validName) {
                Text("Use up to 40 letters (A–Z), digits, underscores or hyphens.", color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(),
                label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true, enabled = !model.busy)
            if (policy == "invite") {
                OutlinedTextField(invitation, { invitation = it.trim() }, Modifier.fillMaxWidth(),
                    label = { Text("Invitation code") }, singleLine = true)
            }
            if (policy != null) {
                ProfileFields(profile) { profile = it }
                Text("Password · $passwordBytes bytes (12–72 required)",
                    style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = {
                    if (policy == null) {
                        model.signIn(address, name, password)
                    } else {
                        model.launch {
                            val result = model.client.register(
                                address, name, password, if (policy == "invite") invitation else "", profile,
                            )
                            info = if (result == RegistrationResult.CREATED) "Account created. Sign in to continue."
                                else "Request sent. Wait for approval before signing in."
                            policy = null
                            invitation = ""
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !model.busy && address.isNotBlank() && validName && validPassword &&
                    (policy != "invite" || invitation.isNotBlank()),
            ) { Text(if (policy == null) "Sign in" else "Register", fontWeight = FontWeight.Bold) }
        }
        TextButton(
            onClick = {
                if (policy != null) {
                    policy = null
                    info = ""
                } else {
                    model.launch { policy = model.client.serverInfo(address).registration }
                }
            },
            modifier = Modifier.align(Alignment.CenterHorizontally),
            enabled = !model.busy && address.isNotBlank(),
        ) { Text(if (policy == null) "Create an account" else "Back to sign in") }
    }
}
