@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarvis.assistant

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Cyan = Color(0xFF29D3F5)
private val Ink = Color(0xFF020A12)
private val Panel = Color(0xFF06141F)
private val Mono = FontFamily.Monospace

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Cyan,
            onPrimary = Color.Black,
            background = Ink,
            surface = Panel,
            onSurface = Color.White,
            onBackground = Color.White
        ),
        content = content
    )
}

@Composable
fun JarvisScreen(vm: JarvisViewModel) {
    val ctx = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.onCoreTap() else vm.banner = "Microphone permission was denied. You can still type to JARVIS."
    }

    fun tapCore() {
        val has = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (has || vm.coreState != CoreState.IDLE) vm.onCoreTap() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun sendTyped() {
        if (input.isNotBlank()) {
            vm.sendText(input)
            input = ""
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            vm.refreshStatus()
            delay(5000)
        }
    }
    LaunchedEffect(vm.messages.size) {
        if (vm.messages.isNotEmpty()) listState.animateScrollToItem(vm.messages.lastIndex)
    }
    LaunchedEffect(vm.needsKey) {
        if (vm.needsKey) showSettings = true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF04202F), Ink)))
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("JARVIS", color = Cyan, fontFamily = Mono, fontSize = 22.sp, letterSpacing = 6.sp)
                    Text("PERSONAL INTELLIGENCE SYSTEM", color = Cyan.copy(alpha = 0.55f), fontFamily = Mono, fontSize = 9.sp, letterSpacing = 2.sp)
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Cyan)
                }
            }

            StatusPanel(vm.status)

            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                AiCore(
                    vm.coreState, vm.level,
                    Modifier
                        .size(190.dp)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { tapCore() }
                )
                val label = when (vm.coreState) {
                    CoreState.IDLE -> "STANDBY  -  TAP THE CORE TO SPEAK"
                    CoreState.LISTENING -> "LISTENING"
                    CoreState.THINKING -> "PROCESSING"
                    CoreState.SPEAKING -> "SPEAKING  -  TAP TO INTERRUPT"
                }
                Text(label, color = Cyan, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 2.sp)
                VoiceBars(vm.coreState, vm.level, Modifier.fillMaxWidth().height(30.dp))
                if (vm.partial.isNotBlank()) {
                    Text(vm.partial, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, maxLines = 2)
                }
            }

            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(vm.messages.size) { Bubble(vm.messages[it]) }
            }

            vm.banner?.let { text ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFFFB74D).copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                        .clickable { vm.banner = null }
                        .padding(10.dp)
                ) {
                    Text(text, color = Color(0xFFFFCC80), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("OK", color = Cyan, fontFamily = Mono, fontSize = 12.sp)
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Type a command", color = Color.White.copy(alpha = 0.4f)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendTyped() }),
                    colors = fieldColors()
                )
                IconButton(onClick = { sendTyped() }) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Cyan)
                }
                val busy = vm.coreState == CoreState.SPEAKING || vm.coreState == CoreState.THINKING
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(if (vm.coreState == CoreState.LISTENING) Color(0xFF00E5FF) else Cyan)
                        .clickable { tapCore() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (busy) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = if (busy) "Stop" else "Speak",
                        tint = Color.Black
                    )
                }
            }
        }
    }

    if (showSettings) SettingsDialog(vm) { showSettings = false }

    vm.pendingConfirm?.let { c ->
        AlertDialog(
            onDismissRequest = { vm.answerConfirm(false) },
            containerColor = Panel,
            titleContentColor = Cyan,
            textContentColor = Color.White,
            title = { Text("JARVIS needs your approval") },
            text = { Text(c.prompt) },
            confirmButton = { TextButton(onClick = { vm.answerConfirm(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { vm.answerConfirm(false) }) { Text("Deny") } }
        )
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Cyan,
    unfocusedBorderColor = Cyan.copy(alpha = 0.35f),
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    cursorColor = Cyan,
    focusedLabelColor = Cyan,
    unfocusedLabelColor = Color.White.copy(alpha = 0.6f)
)

@Composable
private fun Bubble(m: Msg) {
    val mine = m.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (mine) Color(0xFF0B2A3D) else Panel,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, Cyan.copy(alpha = if (mine) 0.6f else 0.25f)),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Text(m.text, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(10.dp))
        }
    }
}

@Composable
private fun StatusPanel(s: DeviceStatus) {
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, Cyan.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Stat("BATTERY", if (s.battery >= 0) "${s.battery}%${if (s.charging) " +" else ""}" else "n/a")
        Stat("RAM USED", "${s.ramUsedPct}%")
        Stat("FREE SPACE", "%.0f GB".format(s.storageFreeGb))
        Stat("NETWORK", s.network)
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 9.sp, color = Cyan.copy(alpha = 0.6f), letterSpacing = 1.5.sp, fontFamily = Mono)
        Text(value, fontSize = 14.sp, color = Color.White, fontFamily = Mono)
    }
}

@Composable
private fun AiCore(state: CoreState, level: Float, modifier: Modifier = Modifier) {
    val inf = rememberInfiniteTransition(label = "core")
    val spin by inf.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(20000, easing = LinearEasing)), label = "spin"
    )
    val spin2 by inf.animateFloat(
        initialValue = 360f, targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing)), label = "spin2"
    )
    val pulse by inf.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse"
    )
    val tint = when (state) {
        CoreState.IDLE -> Color(0xFF29B6F6)
        CoreState.LISTENING -> Color(0xFF00E5FF)
        CoreState.THINKING -> Color(0xFF82B1FF)
        CoreState.SPEAKING -> Color(0xFF18FFFF)
    }
    val target = when (state) {
        CoreState.LISTENING -> level
        CoreState.SPEAKING -> 0.45f + 0.35f * pulse
        CoreState.THINKING -> 0.2f + 0.3f * pulse
        CoreState.IDLE -> 0.05f + 0.1f * pulse
    }
    val drive by animateFloatAsState(targetValue = target, animationSpec = tween(120), label = "drive")

    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(listOf(tint.copy(alpha = 0.18f + 0.4f * drive), Color.Transparent), center = c, radius = r),
            radius = r
        )
        rotate(spin, c) {
            for (i in 0 until 72) {
                val a = Math.toRadians(i * 5.0)
                val long = i % 6 == 0
                val r1 = r * 0.97f
                val r2 = r * (if (long) 0.89f else 0.93f)
                drawLine(
                    tint.copy(alpha = if (long) 0.9f else 0.4f),
                    Offset(c.x + (r1 * cos(a)).toFloat(), c.y + (r1 * sin(a)).toFloat()),
                    Offset(c.x + (r2 * cos(a)).toFloat(), c.y + (r2 * sin(a)).toFloat()),
                    strokeWidth = if (long) 2.dp.toPx() else 1.dp.toPx()
                )
            }
        }
        rotate(spin2, c) {
            val rr = r * 0.78f
            for (k in 0 until 3) {
                drawArc(
                    tint.copy(alpha = 0.85f), startAngle = k * 120f, sweepAngle = 70f, useCenter = false,
                    topLeft = Offset(c.x - rr, c.y - rr), size = Size(rr * 2, rr * 2),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        drawCircle(tint.copy(alpha = 0.5f), radius = r * 0.64f, style = Stroke(width = 1.5.dp.toPx()))
        rotate(-spin * 1.5f, c) {
            val rr = r * 0.54f
            for (k in 0 until 4) {
                drawArc(
                    tint.copy(alpha = 0.6f), startAngle = k * 90f, sweepAngle = 40f, useCenter = false,
                    topLeft = Offset(c.x - rr, c.y - rr), size = Size(rr * 2, rr * 2),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        drawCircle(tint.copy(alpha = 0.25f + 0.35f * drive), radius = r * (0.30f + 0.12f * drive))
        drawCircle(Color.White.copy(alpha = 0.9f), radius = r * (0.10f + 0.05f * drive))
    }
}

@Composable
private fun VoiceBars(state: CoreState, level: Float, modifier: Modifier = Modifier) {
    val n = 28
    val inf = rememberInfiniteTransition(label = "bars")
    val t by inf.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "t"
    )
    val buffer = remember { FloatArray(n) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(level, state) {
        if (state == CoreState.LISTENING) {
            System.arraycopy(buffer, 1, buffer, 0, n - 1)
            buffer[n - 1] = level
            tick++
        }
    }
    Canvas(modifier) {
        tick // read so the bars redraw when the buffer changes
        val step = size.width / n
        for (i in 0 until n) {
            val v = when (state) {
                CoreState.LISTENING -> buffer[i]
                CoreState.SPEAKING -> (0.5f + 0.5f * sin((t * 2.0 * PI + i * 0.5).toFloat())) * 0.7f
                CoreState.THINKING -> (0.5f + 0.5f * sin((t * 2.0 * PI - i * 0.3).toFloat())) * 0.25f
                CoreState.IDLE -> 0.03f
            }
            val h = (3.dp.toPx() + v * size.height).coerceAtMost(size.height)
            val x = i * step + step / 2
            drawLine(
                Cyan.copy(alpha = 0.8f),
                Offset(x, size.height / 2 - h / 2), Offset(x, size.height / 2 + h / 2),
                strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun SettingsDialog(vm: JarvisViewModel, onClose: () -> Unit) {
    val s = vm.store
    var key by remember { mutableStateOf(s.apiKey) }
    var model by remember { mutableStateOf(s.model) }
    var address by remember { mutableStateOf(s.address) }
    var lang by remember { mutableStateOf(s.language) }
    var continuous by remember { mutableStateOf(s.continuous) }
    var speak by remember { mutableStateOf(s.speak) }
    var web by remember { mutableStateOf(s.webSearch) }
    val memories = remember { vm.memoryItems().toMutableStateList() }

    AlertDialog(
        onDismissRequest = { if (!vm.needsKey) onClose() },
        containerColor = Panel,
        titleContentColor = Cyan,
        textContentColor = Color.White,
        title = { Text("JARVIS SETTINGS", fontFamily = Mono, letterSpacing = 2.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, label = { Text("Anthropic API key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = fieldColors(), modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Stored encrypted on this phone and sent only to api.anthropic.com. Get a key at console.anthropic.com.",
                    fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f)
                )
                OutlinedTextField(
                    value = model, onValueChange = { model = it }, label = { Text("Model") },
                    singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = address, onValueChange = { address = it }, label = { Text("Address me as") },
                    singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth()
                )
                Text("Listening language", fontSize = 12.sp, color = Cyan)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = lang == "en-IN", onClick = { lang = "en-IN" }, label = { Text("English") })
                    FilterChip(selected = lang == "hi-IN", onClick = { lang = "hi-IN" }, label = { Text("Hindi / Hinglish") })
                }
                SwitchRow("Continuous conversation", continuous) { continuous = it }
                SwitchRow("Speak replies aloud", speak) { speak = it }
                SwitchRow("Allow web search", web) { web = it }

                Text("Saved memory", fontSize = 12.sp, color = Cyan)
                if (memories.isEmpty()) {
                    Text("Nothing saved. JARVIS only saves facts after you tap Allow.", fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f))
                }
                memories.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            vm.forgetMemory(item)
                            memories.remove(item)
                        }) { Icon(Icons.Default.Delete, contentDescription = "Forget", tint = Color(0xFFFF8A80)) }
                    }
                }
                TextButton(onClick = { vm.clearHistory() }) { Text("Clear conversation history") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.saveSettings(key, model, address, lang, continuous, speak, web)
                onClose()
            }) { Text("Save") }
        },
        dismissButton = {
            if (!vm.needsKey) TextButton(onClick = onClose) { Text("Cancel") }
        }
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
