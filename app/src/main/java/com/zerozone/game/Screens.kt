package com.zerozone.game

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

private const val HFOV_DEG = 62.0          // typical phone back-camera horizontal field of view
private const val WALK_LIMIT = 2.5f        // m/s: above this the weapon locks (about a jog)
private const val VEHICLE_LIMIT = 6f       // m/s: above this you are probably in a vehicle
private const val SEE_HEALTH_M = 60.0      // health bars of others show within this range on camera

private fun mmss(sec: Double): String {
    val s = max(0, sec.roundToInt())
    return (s / 60).toString() + ":" + (s % 60).toString().padStart(2, '0')
}

private fun healthColor(h: Double): Color = when {
    h > 50 -> Color(0xFF4CAF50)
    h > 25 -> Color(0xFFFFB300)
    else -> Color(0xFFE53935)
}

private fun lootColor(kind: String): Color = when (kind) {
    "smg", "rifle", "sniper" -> Color(0xFFFF9800)
    "bandage", "medkit" -> Color(0xFF66BB6A)
    "armor" -> Color(0xFF42A5F5)
    else -> Color(0xFFFFEE58)
}

private fun lootName(kind: String): String = when (kind) {
    "smg" -> "SMG"; "rifle" -> "Rifle"; "sniper" -> "Sniper"
    "bandage" -> "Bandage"; "medkit" -> "Medkit"; "armor" -> "Armor"; else -> "Ammo"
}

// ---------------------------------------------------------------- Home

@Composable
fun HomeScreen(vm: GameViewModel) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("zz", Context.MODE_PRIVATE) }
    var name by remember { mutableStateOf(prefs.getString("name", "") ?: "") }
    var code by remember { mutableStateOf("") }
    var safe by remember { mutableStateOf(false) }
    val ready = name.isNotBlank() && safe && !vm.busy

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("ZERO ZONE", fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text("Real-world battle royale. Point your phone, shoot, and survive the shrinking circle.")
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(16) }, label = { Text("Your name") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = safe, onCheckedChange = { safe = it })
            Text(
                "I am in a safe, open area away from roads, water and hazards, and I will keep looking up.",
                modifier = Modifier.weight(1f),
            )
        }
        Button(
            onClick = { prefs.edit().putString("name", name.trim()).apply(); vm.create(name.trim()) },
            enabled = ready, modifier = Modifier.fillMaxWidth(),
        ) { Text("Create match") }
        OutlinedTextField(
            value = code, onValueChange = { code = it.uppercase().filter { c -> c.isLetter() }.take(6) },
            label = { Text("Match code") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = { prefs.edit().putString("name", name.trim()).apply(); vm.join(name.trim(), code) },
            enabled = ready && code.length == 6, modifier = Modifier.fillMaxWidth(),
        ) { Text("Join match") }
    }
}

// ---------------------------------------------------------------- Lobby

@Composable
fun LobbyScreen(vm: GameViewModel) {
    val ctx = LocalContext.current
    val s = vm.state
    val code = vm.session?.code ?: ""
    val loc = vm.sensors?.location
    val isHost = s != null && s.match.hostId == s.me.id

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Match code")
        Text(code, fontSize = 48.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
        OutlinedButton(onClick = {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Join my Zero Zone match with code " + code)
            }
            ctx.startActivity(Intent.createChooser(i, "Share code"))
        }) { Text("Share code") }

        Text("Players (" + (s?.players?.size ?: 1) + ")", style = MaterialTheme.typography.titleMedium)
        s?.players?.forEach {
            Text("• " + it.name + if (it.id == s.match.hostId) " (host)" else "")
        }
        Text(
            if (loc == null) "Waiting for a GPS fix…" else "GPS accuracy: " + loc.accuracy.roundToInt() + " m",
            color = if (loc != null && loc.accuracy <= 20f) Color(0xFF66BB6A) else Color(0xFFFFB300),
        )

        if (isHost && s != null) {
            Text("Play area radius: " + vm.radius.roundToInt() + " m")
            Slider(value = vm.radius, onValueChange = { vm.radius = it }, valueRange = 100f..500f)
            Text("The circle is centred where you stand when you press Start. Everyone should gather inside it.")
            Button(
                onClick = { vm.start() },
                enabled = s.players.size >= s.match.minPlayers && loc != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (s.players.size >= s.match.minPlayers) "Start match" else "Need " + s.match.minPlayers + " players") }
        } else {
            Text("Waiting for the host to start…")
        }
        OutlinedButton(onClick = { vm.leave() }, modifier = Modifier.fillMaxWidth()) { Text("Leave") }
    }
}

// ---------------------------------------------------------------- Game

@Composable
fun CameraPreview(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    AndroidView(modifier = modifier, factory = { c ->
        val view = PreviewView(c).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(view.surfaceProvider)
                provider.unbindAll()
                provider.bindToLifecycle(ctx as LifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            } catch (e: Exception) {
                // camera unavailable: the overlay still works over a black screen
            }
        }, ContextCompat.getMainExecutor(c))
        view
    })
}

@Composable
fun HealthBar(health: Double, armor: Double, modifier: Modifier = Modifier) {
    Box(modifier.background(Color(0x88000000))) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth((health / 100.0).toFloat().coerceIn(0f, 1f))
                .background(healthColor(health)),
        )
        if (armor > 0) {
            Box(
                Modifier.align(Alignment.BottomStart).height(2.dp)
                    .fillMaxWidth((armor / 60.0).toFloat().coerceIn(0f, 1f)).background(Color(0xFF42A5F5)),
            )
        }
    }
}

@Composable
fun CollectButton(label: String, onDone: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(96.dp).clip(CircleShape).background(Color(0xCC2E7D32))
            .pointerInput(label) {
                detectTapGestures(onPress = {
                    val job = scope.launch {
                        for (i in 1..40) {
                            delay(50)
                            progress = i / 40f
                        }
                        onDone()
                        progress = 0f
                    }
                    tryAwaitRelease()
                    job.cancel()
                    progress = 0f
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(88.dp), color = Color.White)
        Text("Hold\n" + label, color = Color.White, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
fun GameScreen(vm: GameViewModel) {
    val s = vm.state ?: return
    val hub = vm.sensors
    val loc = hub?.location
    val heading = (hub?.heading ?: 0f).toDouble()
    val me = s.me
    val zone = s.match.zone
    var showMap by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val speed = hub?.speed ?: 0f

    // Hit feedback
    LaunchedEffect(me.lastHitAt) {
        if (me.lastHitAt != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val hurt by produceState(false, me.lastHitAt) {
        value = me.lastHitAt != null && s.serverTime - me.lastHitAt < 1500
        delay(500)
        value = false
    }
    val flashing by produceState(false, vm.shotFlash) {
        value = vm.shotFlash != 0L
        delay(250)
        value = false
    }

    val others = s.players.filter { it.id != me.id && it.alive && it.lat != null && it.lng != null }
    var distToCenter = Double.NaN
    if (loc != null && zone != null) {
        distToCenter = Geo.distance(loc.latitude, loc.longitude, zone.circle.lat, zone.circle.lng)
    }
    val edge = if (distToCenter.isNaN() || zone == null) Double.NaN else zone.circle.r - distToCenter
    val outside = !edge.isNaN() && edge < 0
    val graceLeft = s.match.graceLeft
    val tooFast = speed > WALK_LIMIT
    val canShoot = me.alive && graceLeft <= 0 && !tooFast && (me.weapon == "pistol" || me.ammo > 0)

    val nearLoot = if (loc == null || zone == null) null else s.loot
        .filter { Geo.distance(loc.latitude, loc.longitude, it.lat, it.lng) <= 10.0 }
        .filter { Geo.distance(zone.circle.lat, zone.circle.lng, it.lat, it.lng) <= zone.circle.r }
        .minByOrNull { Geo.distance(loc.latitude, loc.longitude, it.lat, it.lng) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CameraPreview(Modifier.fillMaxSize())

        // Target markers placed by bearing
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = maxWidth.value
            val h = maxHeight.value
            val left = mutableListOf<String>()
            val right = mutableListOf<String>()
            if (loc != null) {
                for (p in others) {
                    val d = Geo.distance(loc.latitude, loc.longitude, p.lat!!, p.lng!!)
                    val rel = Geo.signedDiff(Geo.bearing(loc.latitude, loc.longitude, p.lat, p.lng), heading)
                    if (kotlin.math.abs(rel) <= HFOV_DEG / 2) {
                        val x = w / 2 + (tan(Math.toRadians(rel)) / tan(Math.toRadians(HFOV_DEG / 2))).toFloat() * (w / 2)
                        val size = (110 - d * 0.8).coerceIn(48.0, 110.0).toFloat()
                        Column(
                            Modifier.width(120.dp).offset(x = (x - 60).dp, y = (h * 0.40f).dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                p.name + " · " + d.roundToInt() + " m", color = Color.White, fontSize = 12.sp,
                                maxLines = 1, modifier = Modifier.background(Color(0x99000000)).padding(horizontal = 4.dp),
                            )
                            HealthBar(p.health, p.armor, Modifier.width(80.dp).height(6.dp))
                            Box(Modifier.padding(top = 4.dp).size((size / 3).dp).border(2.dp, Color(0xFFE53935), CircleShape))
                        }
                    } else {
                        val label = p.name + " " + d.roundToInt() + " m"
                        if (rel < 0) left.add("◄ " + label) else right.add(label + " ►")
                    }
                }
            }
            Column(Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) {
                left.forEach { Text(it, color = Color.White, fontSize = 12.sp, modifier = Modifier.background(Color(0x99000000))) }
            }
            Column(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp), horizontalAlignment = Alignment.End) {
                right.forEach { Text(it, color = Color.White, fontSize = 12.sp, modifier = Modifier.background(Color(0x99000000))) }
            }
        }

        // Crosshair
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height * 0.45f)
            val col = if (flashing && vm.shotHit) Color(0xFFE53935) else Color.White
            drawCircle(col, radius = 22f, center = c, style = Stroke(width = 3f))
            drawLine(col, Offset(c.x - 36, c.y), Offset(c.x - 10, c.y), strokeWidth = 3f)
            drawLine(col, Offset(c.x + 10, c.y), Offset(c.x + 36, c.y), strokeWidth = 3f)
            drawLine(col, Offset(c.x, c.y - 36), Offset(c.x, c.y - 10), strokeWidth = 3f)
            drawLine(col, Offset(c.x, c.y + 10), Offset(c.x, c.y + 36), strokeWidth = 3f)
        }

        if (hurt) Box(Modifier.fillMaxSize().border(BorderStroke(18.dp, Color(0x88E53935))))
        if (outside && me.alive) Box(Modifier.fillMaxSize().border(BorderStroke(10.dp, Color(0x88FF9800))))

        // HUD top-left: me and the roster
        Column(Modifier.align(Alignment.TopStart).padding(10.dp).width(150.dp)) {
            Text(
                "HP " + me.health.roundToInt() + (if (me.armor > 0) "  AR " + me.armor.roundToInt() else ""),
                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
            HealthBar(me.health, me.armor, Modifier.fillMaxWidth().height(10.dp))
            Text(
                lootName(me.weapon) + if (me.weapon == "pistol") "  ∞" else "  " + me.ammo,
                color = Color.White, fontSize = 13.sp,
            )
            Text("Alive: " + s.players.count { it.alive } + "   Kills: " + me.kills, color = Color.White, fontSize = 12.sp)
            s.players.filter { it.id != me.id && it.alive }.forEach { p ->
                Text(p.name + " " + p.health.roundToInt(), color = Color.White, fontSize = 11.sp, maxLines = 1)
                HealthBar(p.health, p.armor, Modifier.fillMaxWidth().height(4.dp))
            }
        }

        // Top-centre: zone info and warnings
        Column(Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 170.dp, end = 10.dp), horizontalAlignment = Alignment.End) {
            if (zone != null) {
                val phaseText = when (zone.phase) {
                    "hold" -> "Zone " + zone.stage + " shrinks in " + mmss(zone.phaseLeft)
                    "shrink" -> "Zone " + zone.stage + " shrinking " + mmss(zone.phaseLeft)
                    else -> "Final zone"
                }
                Text(phaseText, color = Color.White, fontSize = 13.sp, modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
                if (!edge.isNaN()) {
                    Text(
                        if (outside) "OUTSIDE ZONE " + (-edge).roundToInt() + " m · " + zone.dps.roundToInt() + " HP/s"
                        else edge.roundToInt().toString() + " m to edge",
                        color = if (outside || edge < 20) Color(0xFFFFB300) else Color.White, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.background(Color(0x99000000)).padding(4.dp),
                    )
                }
            }
            if (graceLeft > 0) {
                Text("Weapons unlock in " + mmss(graceLeft), color = Color(0xFFFFEE58), fontSize = 13.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
            }
            if (!me.alive) {
                Text("You are out. Spectating.", color = Color(0xFFE53935), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
            }
            if (speed > VEHICLE_LIMIT) {
                Text("You seem to be in a vehicle. Stop playing.", color = Color(0xFFE53935), fontSize = 13.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
            } else if (tooFast) {
                Text("Slow down to shoot", color = Color(0xFFFFB300), fontSize = 13.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
            }
            if (!vm.online) {
                Text("Reconnecting…", color = Color(0xFFFFB300), fontSize = 13.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
            }
            if (loc != null && loc.accuracy > 20f) {
                Text("GPS weak (" + loc.accuracy.roundToInt() + " m)", color = Color(0xFFFFB300), fontSize = 12.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(4.dp))
            }
        }

        // Bottom controls
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                OutlinedButton(onClick = { showMap = true }) { Text("Map") }
                OutlinedButton(onClick = { vm.leave() }) { Text("Quit") }
            }
            if (nearLoot != null && me.alive) {
                CollectButton(lootName(nearLoot.kind)) { vm.collect(nearLoot.id) }
            } else {
                Box(Modifier.size(1.dp))
            }
            Box(
                Modifier.size(96.dp).clip(CircleShape)
                    .background(if (canShoot) Color(0xDDE53935) else Color(0x66888888))
                    .clickable(enabled = canShoot) { vm.shoot() },
                contentAlignment = Alignment.Center,
            ) { Text("FIRE", color = Color.White, fontWeight = FontWeight.Bold) }
        }

        if (showMap) RadarView(s, hub, onClose = { showMap = false })
    }
}

// ---------------------------------------------------------------- Map

@Composable
fun RadarView(s: GameState, hub: SensorHub?, onClose: () -> Unit) {
    val zone = s.match.zone
    val loc = hub?.location
    val heading = (hub?.heading ?: 0f).toDouble()
    Box(Modifier.fillMaxSize().background(Color(0xF0101418))) {
        if (zone != null) {
            Canvas(Modifier.fillMaxSize()) {
                val c0 = zone.circle
                val range = max(max(c0.r, zone.next?.r ?: 0.0), 30.0)
                val scale = (kotlin.math.min(size.width, size.height) / 2 * 0.9) / range
                val cx = size.width / 2
                val cy = size.height / 2
                fun px(lat: Double, lng: Double): Offset {
                    val (e, n) = Geo.toMeters(c0.lat, c0.lng, lat, lng)
                    return Offset((cx + e * scale).toFloat(), (cy - n * scale).toFloat())
                }
                drawCircle(Color.White, radius = (c0.r * scale).toFloat(), center = Offset(cx, cy), style = Stroke(width = 4f))
                zone.next?.let { nx ->
                    val centre = px(nx.lat, nx.lng)
                    drawCircle(
                        Color(0xFF4DD0E1), radius = (nx.r * scale).toFloat(), center = centre,
                        style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 12f))),
                    )
                }
                // loot within 150 m of me
                if (loc != null) {
                    for (l in s.loot) {
                        if (Geo.distance(loc.latitude, loc.longitude, l.lat, l.lng) > 150.0) continue
                        val p = px(l.lat, l.lng)
                        drawCircle(lootColor(l.kind), radius = 8f, center = p)
                        if (l.supply) drawCircle(Color.White, radius = 13f, center = p, style = Stroke(width = 2f))
                    }
                }
                for (p in s.players) {
                    if (!p.alive || p.lat == null || p.lng == null || p.id == s.me.id) continue
                    drawCircle(healthColor(p.health), radius = 10f, center = px(p.lat, p.lng))
                }
                if (loc != null) {
                    val m = px(loc.latitude, loc.longitude)
                    drawCircle(Color(0xFF2196F3), radius = 11f, center = m)
                    val rad = Math.toRadians(heading)
                    drawLine(
                        Color(0xFF2196F3), m,
                        Offset((m.x + sin(rad) * 40).toFloat(), (m.y - cos(rad) * 40).toFloat()), strokeWidth = 4f,
                    )
                }
            }
        } else {
            Text("The map appears when the match starts.", color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        Column(Modifier.align(Alignment.TopStart).padding(16.dp)) {
            Text("White: zone  ·  Cyan dashed: next zone", color = Color.White, fontSize = 12.sp)
            Text("Blue: you  ·  Red/green dots: players by health", color = Color.White, fontSize = 12.sp)
            Text("Orange weapon · Green heal · Blue armor · Yellow ammo · Ring supply", color = Color.White, fontSize = 12.sp)
        }
        Button(onClick = onClose, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp)) { Text("Close map") }
    }
}

// ---------------------------------------------------------------- Result

@Composable
fun ResultScreen(vm: GameViewModel) {
    val s = vm.state
    val winner = s?.players?.firstOrNull { it.id == s.match.winnerId }
    val won = s != null && s.match.winnerId == s.me.id
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (won) "YOU WON" else "MATCH OVER", fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text("Winner: " + (winner?.name ?: "nobody"), modifier = Modifier.padding(top = 12.dp))
        if (s != null) Text("Your kills: " + s.me.kills)
        Button(onClick = { vm.leave() }, modifier = Modifier.padding(top = 24.dp)) { Text("Back to menu") }
    }
}
