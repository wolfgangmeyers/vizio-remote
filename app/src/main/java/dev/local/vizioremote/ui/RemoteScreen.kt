package dev.local.vizioremote.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun RemoteApp(vm: RemoteViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val scroll = rememberScrollState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(state.stage) { focus.clearFocus(); keyboard?.hide(); scroll.scrollTo(0) }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF69F0DB), onPrimary = Color(0xFF002D29),
        secondary = Color(0xFF98B9FF), background = Color(0xFF080E18),
        surface = Color(0xFF101C2B), surfaceVariant = Color(0xFF182A3C),
        onBackground = Color(0xFFE5EEF8), onSurface = Color(0xFFE5EEF8),
        onSurfaceVariant = Color(0xFFA7B9CC), outline = Color(0xFF365166),
        error = Color(0xFFFFB4AB)
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF132338), Color(0xFF080E18), Color(0xFF0B1821))))
                    .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                    .verticalScroll(scroll).padding(horizontal = 24.dp, vertical = if (landscape) 8.dp else if (state.stage == Stage.REMOTE) 16.dp else 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 16.dp)
            ) {
                Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                    Text("LOCAL / LINK", color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                        letterSpacing = 3.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Local Remote", style = if (landscape) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Light, letterSpacing = 1.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        Text(if (state.stage == Stage.REMOTE) state.endpoint else "Your TV. Your network.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace)
                    }
                }
                Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()
                    .border(1.dp, Color(0xFF294051), RoundedCornerShape(28.dp))
                    .background(Color(0xCC101C2B), RoundedCornerShape(28.dp))
                    .padding(if (landscape) 16.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(if (state.stage == Stage.REMOTE) 12.dp else 16.dp)) {
                    when (state.stage) {
                        Stage.SETUP -> {
                            Text("Connect your TV", style = MaterialTheme.typography.titleLarge)
                            Text("Turn on your SmartCast TV and connect this phone to the same local network.")
                            OutlinedButton(onClick = { if (state.scanning) vm.stopScan() else vm.scan() }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (state.scanning) "Stop finding TVs" else "Find TVs on Wi-Fi") }
                            state.scanMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            state.discovered.forEach { tv ->
                                OutlinedButton(onClick = { vm.selectTv(tv) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Column { Text(tv.name); Text("${tv.host}:${tv.port}", style = MaterialTheme.typography.bodySmall) } }
                            }
                            OutlinedTextField(value = state.host, onValueChange = vm::editHost, label = { Text("TV address") }, placeholder = { Text("192.168.1.20 or tv.local") }, singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                            OutlinedTextField(value = state.port, onValueChange = vm::editPort, label = { Text("HTTPS port") }, supportingText = { Text("Usually 7345. Older TVs may use 9000.") }, singleLine = true, enabled = !state.busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                            Button(onClick = vm::inspect, enabled = !state.busy && state.host.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Connect") }
                            Text("Unofficial remote for compatible Vizio SmartCast TVs. No cloud account required.", style = MaterialTheme.typography.bodySmall)
                        }
                        Stage.TRUST -> {
                            Text("Trust this TV?", style = MaterialTheme.typography.titleLarge)
                            Text(state.endpoint)
                            Text("Check this SHA-256 certificate fingerprint using a trusted source before continuing. First-use trust cannot detect an attacker on your local network.")
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(state.fingerprint, Modifier.padding(16.dp).semantics { contentDescription = "Certificate fingerprint ${state.fingerprint}" }, style = MaterialTheme.typography.bodyMedium)
                            }
                            Button(onClick = vm::trust, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Trust and pair") }
                            TextButton(onClick = vm::cancel, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
                        }
                        Stage.PIN -> {
                            Text("Enter the TV PIN", style = MaterialTheme.typography.titleLarge)
                            Text("Look for a pairing PIN on your TV. Keep any leading zeros.")
                            OutlinedTextField(value = state.pin, onValueChange = vm::editPin, label = { Text("TV PIN") }, singleLine = true, enabled = !state.busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                            Button(onClick = vm::submitPin, enabled = !state.busy && state.pin.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Pair TV") }
                            TextButton(onClick = vm::cancel, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel pairing") }
                        }
                        Stage.REMOTE -> {
                            if (!landscape) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("TV controls", style = MaterialTheme.typography.titleMedium)
                                    if (LocalConfiguration.current.fontScale < 1.3f) Text("NAV / 01", maxLines = 1, color = MaterialTheme.colorScheme.primary,
                                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                                }
                                HorizontalDivider(color = Color(0xFF294051))
                            }
                            if (landscape) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1.5f)) { Dpad(enabled = !state.busy && !state.needsRepair, onKey = vm::send, compact = true) }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { vm.send(NavigationKey.BACK) }, enabled = !state.busy && !state.needsRepair, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Back") }
                                        OutlinedButton(onClick = { vm.send(NavigationKey.MENU) }, enabled = !state.busy && !state.needsRepair, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Menu") }
                                    }
                                }
                            } else Dpad(enabled = !state.busy && !state.needsRepair, onKey = vm::send)
                            if (!landscape) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                OutlinedButton(onClick = { vm.send(NavigationKey.BACK) }, enabled = !state.busy && !state.needsRepair, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text("Back") }
                                OutlinedButton(onClick = { vm.send(NavigationKey.MENU) }, enabled = !state.busy && !state.needsRepair, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text("Menu") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(onClick = { vm.send(NavigationKey.VOLUME_DOWN) }, enabled = !state.busy && !state.needsRepair,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233B52), contentColor = Color(0xFFB9D6FF)),
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = "Volume down" }) { Text("Vol −") }
                                Button(onClick = { vm.send(NavigationKey.VOLUME_UP) }, enabled = !state.busy && !state.needsRepair,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233B52), contentColor = Color(0xFFB9D6FF)),
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = "Volume up" }) { Text("Vol +") }
                            }
                            TextButton(onClick = vm::forget, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Forget TV / Re-pair") }
                        }
                    }
                    if (state.busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                        CircularProgressIndicator(Modifier.size(24.dp)); Text("Working…")
                    }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
                    state.feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
        }
    }
}

@Composable
private fun Dpad(enabled: Boolean, onKey: (NavigationKey) -> Unit, compact: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = if (compact) 0.dp else 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(listOf(null, NavigationKey.UP, null), listOf(NavigationKey.LEFT, NavigationKey.SELECT, NavigationKey.RIGHT), listOf(null, NavigationKey.DOWN, null)).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { key ->
                    if (key == null) Spacer(Modifier.weight(1f)) else {
                        val label = key.name.lowercase().replaceFirstChar { it.uppercase() }
                        val select = key == NavigationKey.SELECT
                        FilledTonalButton(
                            onClick = { onKey(key) }, enabled = enabled,
                            shape = if (select) CircleShape else RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (select) Color(0xFF69F0DB) else Color(0xFF1C3045),
                                contentColor = if (select) Color(0xFF002D29) else Color(0xFFD5E7F7)),
                            modifier = Modifier.weight(1f).heightIn(min = if (compact) 52.dp else 64.dp)
                                .border(1.dp, if (select) Color(0xFF9CFFEF) else Color(0xFF365166),
                                    if (select) CircleShape else RoundedCornerShape(18.dp))
                                .semantics { contentDescription = label },
                            contentPadding = PaddingValues(4.dp)
                        ) {
                            if (select) Text("OK", style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold, maxLines = 1)
                            else DirectionArrow(key)
                        }
                    }
                }
            }
        }
    }
}

/** Drawn vectors stay sharp at every density; the containing button supplies its spoken label. */
@Composable
private fun DirectionArrow(key: NavigationKey) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(28.dp)) {
        val rotation = when (key) {
            NavigationKey.RIGHT -> 90f
            NavigationKey.DOWN -> 180f
            NavigationKey.LEFT -> 270f
            else -> 0f
        }
        drawContext.transform.rotate(rotation, center)
        val top = Offset(size.width * .5f, size.height * .18f)
        val bottom = Offset(size.width * .5f, size.height * .82f)
        val left = Offset(size.width * .20f, size.height * .48f)
        val right = Offset(size.width * .80f, size.height * .48f)
        val stroke = 2.5.dp.toPx()
        drawLine(color, bottom, top, stroke, StrokeCap.Round)
        drawLine(color, left, top, stroke, StrokeCap.Round)
        drawLine(color, right, top, stroke, StrokeCap.Round)
    }
}
