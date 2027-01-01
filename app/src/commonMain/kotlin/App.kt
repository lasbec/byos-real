package byosreal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val corners = RoundedCornerShape(20.dp)

internal val screenEdge = 20.dp
internal val sectionGap = 14.dp
internal val controlGap = 8.dp

@Composable
fun ByosApp(
    client: ByosClient,
    device: Device,
    initialAddress: String = "",
    foreground: Boolean = true,
    darkTheme: Boolean = true,
    brand: Brand? = null,
    onAddressHandled: () -> Unit = {},
    backHandler: @Composable (() -> Unit) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val model = remember(client, device) { Community(client, device, scope) }
    val colors = brandColors(darkTheme)
    CompositionLocalProvider(localBrand provides brand) {
        MaterialTheme(colorScheme = colors, typography = brandTypography(brand)) {
            AppContent(model, initialAddress, onAddressHandled, foreground, backHandler)
        }
    }
}

@Composable
private fun AppContent(
    model: Community,
    initialAddress: String,
    onAddressHandled: () -> Unit,
    foreground: Boolean,
    backHandler: @Composable (() -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Scaffold(
        bottomBar = {
            if (model.today != null && model.selected == null && model.draft == null) {
                NavigationBar(
                    modifier = Modifier.windowInsetsPadding(NavigationBarDefaults.windowInsets).height(64.dp),
                    windowInsets = WindowInsets(0),
                ) {
                    Tab.entries.forEach { tab ->
                        if (tab == Tab.Invite && !model.canInvite) return@forEach
                        val icon = when (tab) {
                            Tab.Today -> Icons.Rounded.PhotoCamera
                            Tab.Friends -> Icons.Rounded.People
                            Tab.Invite -> Icons.Rounded.PersonAdd
                            Tab.Memories -> Icons.Rounded.Collections
                            Tab.Profile -> Icons.Rounded.Person
                        }
                        NavigationBarItem(
                            selected = model.tab == tab,
                            modifier = Modifier.semantics {
                                if (tab == Tab.Friends && model.incomingRequests > 0) {
                                    stateDescription = "Incoming requests: ${model.incomingRequests}"
                                }
                            },
                            onClick = { model.switchTo(tab) },
                            enabled = !model.busy,
                            icon = {
                                if (tab == Tab.Friends && model.incomingRequests > 0) {
                                    BadgedBox(badge = { Badge { Text(model.incomingRequests.toString()) } }) {
                                        Icon(icon, null)
                                    }
                                } else Icon(icon, null)
                            },
                            label = { Text(tab.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
            model.device.appUpdates?.let { UpdateBanner(model, it, foreground) }
            if (model.busy && !model.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Spacer(Modifier.height(4.dp))
            if (model.refreshFailed) {
                Surface(color = colors.secondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(start = screenEdge), verticalAlignment = Alignment.CenterVertically) {
                        Text("Refresh failed. Content may be out of date.",
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        TextButton(model::refresh, enabled = !model.busy) { Text("Retry") }
                    }
                }
            }
            model.message?.let {
                Surface(color = colors.errorContainer) {
                    Row(Modifier.fillMaxWidth().padding(start = screenEdge), verticalAlignment = Alignment.CenterVertically) {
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
                    Column(Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()).padding(screenEdge)) {
                        Text(saved.username, style = MaterialTheme.typography.headlineSmall)
                        Text(saved.address)
                        if (!model.busy) {
                            Button(model::resume) { Text("Reconnect") }
                            TextButton(model::signOut) { Text("Forget session") }
                            VersionFooter(model)
                        }
                    }
                } else if (today == null) {
                    SignIn(model, initialAddress, onAddressHandled, foreground)
                } else {
                    LaunchedEffect(foreground, model.server) {
                        if (foreground) {
                            snapshotFlow { model.busy }.first { !it }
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

@Composable
internal fun Landscape(modifier: Modifier) {
    Canvas(modifier.clip(corners)) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xfff28e42), Color(0xffffedd7), Color(0xffffb63e))))
        drawCircle(Color(0xffffb63e), h * .21f, Offset(w * .71f, h * .39f))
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
        drawPath(far, Color(0xff923515))
        drawRect(Color(0xfff28e42), Offset(0f, h * .72f), Size(w, h * .28f))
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
        drawPath(slope, Color(0xff2b201c))
        for (i in 0..3) {
            val x = (.60f + .022f * i) * w
            val y = (.76f + i * .05f) * h
            drawLine(Color(0xffffb63e), Offset(x, y), Offset(x + w * (.12f - i * .025f), y), 2.dp.toPx())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignIn(model: Community, initialAddress: String, onAddressHandled: () -> Unit, foreground: Boolean) {
    val address = model.selectedAddress
    var name by remember { mutableStateOf("") }
    val passwordField = remember { TextFieldState() }
    var invitation by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var policy by remember { mutableStateOf<String?>(null) }
    var profile by remember(address, creating) { mutableStateOf(Profile("", "")) }
    var info by remember { mutableStateOf("") }

    fun enterAddress(input: String) {
        val value = input.trim()
        val link = if ("/join#" in value) runCatching { Invitation.parse(value) }.getOrNull() else null
        model.selectedAddress = link?.server ?: value
        invitation = link?.code.orEmpty()
        creating = link != null
        policy = null
        name = ""
        passwordField.clearText()
        info = ""
        model.message = null
    }

    LaunchedEffect(initialAddress) {
        if (initialAddress.isNotEmpty()) {
            snapshotFlow { model.busy }.first { !it }
            enterAddress(initialAddress)
            onAddressHandled()
        }
    }

    LaunchedEffect(address, creating, foreground) {
        if (foreground && !creating && address.isNotBlank()) {
            delay(500)
            if (!model.busy) model.checkServerVersion()
        }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(screenEdge),
        verticalArrangement = Arrangement.spacedBy(sectionGap),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally)) { Logo() }
        Text(if (creating) "Create account" else "Sign in", style = MaterialTheme.typography.headlineLarge)
        if (creating) {
            TextButton({ enterAddress(address) }, enabled = !model.busy) { Text("Already registered? Log in") }
            Text("Confirm the server before creating your account.")
            Text(address, fontWeight = FontWeight.Bold)
            if (policy == null) {
                var retry by remember { mutableIntStateOf(0) }
                var failed by remember(address, retry) { mutableStateOf(false) }
                LaunchedEffect(address, retry) {
                    model.message = null
                    try {
                        policy = model.client.serverInfo(address).registration
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failed = true
                        model.failed(error)
                    }
                }
                if (failed) Button({ retry++ }) { Text("Retry") }
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                VersionFooter(model)
                return@Column
            }
        } else {
            Text(info.ifEmpty { "Use the server your community shared with you." })
            OutlinedTextField(
                address,
                ::enterAddress,
                Modifier.fillMaxWidth(),
                label = { Text("Server URL or invitation link") },
                placeholder = { Text("https://photos.example.org") },
                trailingIcon = {
                    model.device.loginHistory?.let { history ->
                        PreviousServers(history, enabled = !model.busy) { login ->
                            enterAddress(login.address)
                            name = login.username
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
                enabled = !model.busy,
            )
            if (model.device.supportsScan) {
                TextButton(
                    onClick = { model.launch { model.device.scan()?.let(::enterAddress) } },
                    enabled = !model.busy,
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan server or invitation")
                }
            }
            if ("/join#" in address) {
                Text("Check your invitation link.", color = MaterialTheme.colorScheme.error)
                VersionFooter(model)
                return@Column
            }
        }
        if (policy == "closed") {
            Text("Ask your server administrator to create your account.")
        } else {
            val validName = usernamePattern.matches(name)
            val password = passwordField.text.toString()
            val confirmation = remember(address, creating) { TextFieldState() }
            val mismatch = policy != null && password != confirmation.text.toString()
            val passwordBytes = password.encodeToByteArray().size
            val validPassword = if (policy == null) password.isNotEmpty() else passwordBytes in 12..72
            OutlinedTextField(name, { name = it.trim() }, Modifier.fillMaxWidth(),
                label = { Text("Username") }, singleLine = true, enabled = !model.busy,
                isError = name.isNotEmpty() && !validName)
            if (name.isNotEmpty() && !validName) {
                Text("Use up to 40 letters (A–Z), digits, underscores or hyphens.", color = MaterialTheme.colorScheme.error)
            }
            OutlinedSecureTextField(
                passwordField, Modifier.fillMaxWidth(), enabled = !model.busy,
                label = { Text("Password") }, textObfuscationMode = TextObfuscationMode.RevealLastTyped,
            )
            if (policy != null) {
                var focused by remember(confirmation) { mutableStateOf(false) }
                var checked by remember(confirmation) { mutableStateOf(false) }
                OutlinedSecureTextField(
                    confirmation,
                    Modifier.fillMaxWidth().onFocusChanged {
                        if (focused && !it.isFocused) checked = true
                        focused = it.isFocused
                    },
                    enabled = !model.busy,
                    label = { Text("Confirm password") },
                    textObfuscationMode = TextObfuscationMode.RevealLastTyped,
                    isError = checked && mismatch,
                )
                if (checked && mismatch) {
                    Text("Passwords do not match.", color = MaterialTheme.colorScheme.error)
                }
            }
            if (policy == "invite") {
                OutlinedTextField(invitation, { invitation = it.trim() }, Modifier.fillMaxWidth(),
                    label = { Text("Invitation code") }, singleLine = true, enabled = !model.busy)
            }
            if (policy != null) {
                Text("Password · $passwordBytes bytes (12–72 required)",
                    style = MaterialTheme.typography.bodySmall)
                LocalityChoice(profile) { profile = it }
                var advanced by remember(address) { mutableStateOf(false) }
                TextButton({ advanced = !advanced }, enabled = !model.busy) {
                    Text("Advanced settings")
                    Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                }
                if (advanced) OptionalProfileFields(profile) { profile = it }
            }
            Button(
                onClick = {
                    if (policy == null) {
                        model.signIn(address, name, password)
                    } else {
                        model.register(
                            address, name, password, if (policy == "invite") invitation else "", profile,
                        ) { result ->
                            info = if (result == RegistrationResult.CREATED) "Account created. Sign in to continue."
                                else "Request sent. Wait for approval before signing in."
                            creating = false
                            policy = null
                            invitation = ""
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !model.busy && address.isNotBlank() && validName && validPassword && !mismatch &&
                    (policy == null || profile.shareLocality != null) && (policy != "invite" || invitation.isNotBlank()),
            ) { Text(if (policy == null) "Sign in" else "Register", fontWeight = FontWeight.Bold) }
        }
        if (!creating) {
            TextButton(
                onClick = { creating = true },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                enabled = !model.busy && address.isNotBlank(),
            ) { Text("Create an account") }
        }
        VersionFooter(model)
    }
}
