@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.byso.musicproducer.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.mix.BAND
import com.byso.musicproducer.mix.Cover
import com.byso.musicproducer.mix.Layer
import com.byso.musicproducer.mix.MixExport
import com.byso.musicproducer.mix.MixStore
import com.byso.musicproducer.mix.MusicUi
import com.byso.musicproducer.mix.Role
import com.byso.musicproducer.mix.Scene
import com.byso.musicproducer.split.ModelStore
import com.byso.musicproducer.split.SplitService
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.Ai
import com.byso.musicproducer.taste.Keys
import com.byso.musicproducer.taste.Problem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** The whole app: the video on top, everything that shapes its music underneath, play and save along the bottom. */
@Composable
fun MusicScreen() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var ui by remember { mutableStateOf<MusicUi?>(null) }
    LaunchedEffect(Unit) { val p = withContext(Dispatchers.IO) { MusicUi.open() }; ui = MusicUi(ctx.applicationContext, scope, p) }
    DisposableEffect(Unit) { onDispose { ui?.close() } }
    LifecycleStartEffect(Unit) { onStopOrDispose { ui?.player?.pause() } }
    val u = ui
    LaunchedEffect(u) { val p = u?.player ?: return@LaunchedEffect; while (true) { delay(if (p.playing) 33 else 100); u.playing = p.playing; if (p.playing) u.frame = p.frame } }
    Box(Modifier.fillMaxSize().background(M.Bg).windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
        if (u == null) Small("Opening...", Modifier.padding(40.dp)) else Box(Modifier.widthIn(max = 720.dp)) { Page(u) }
    }
}

/** Which song the file picker is for. */
private enum class Adding { LIKED, TUNE }

@Composable
private fun Page(u: MusicUi) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val p = u.p
    val songs by Library.songs.collectAsStateWithLifecycle(); val job by SplitService.job.collectAsStateWithLifecycle(); val failed by SplitService.error.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(Adding.LIKED) }; var download by remember { mutableStateOf(false) }; var allowed by remember { mutableStateOf(ModelStore.ready(ctx)) }
    var pickTune by remember { mutableStateOf(false) }; var saving by remember { mutableStateOf(false) }; var drawing by remember { mutableStateOf(false) }; var bring by remember { mutableIntStateOf(0) }
    LaunchedEffect(songs) { u.learn(songs) }

    // Songs are split one after another by themselves: the tune first and in full, the others only as far as is useful.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var was by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(job, songs.map { it.id to it.splitMs }, p.tune, p.likes, p.reference, p.keep, allowed, failed) {
        val done = was; if (done != null && job == null) { u.renewed(done); was = null }
        if (job != null) { was = job!!.songId; return@LaunchedEffect }
        if (failed != null) return@LaunchedEffect
        val t = songs.firstOrNull { it.id == p.tune }?.takeIf { p.keep && (!it.isSplit || it.isPartial) }; val next = t ?: (listOfNotNull(p.reference) + p.likes).firstNotNullOfOrNull { id -> songs.firstOrNull { it.id == id && !it.isSplit } } ?: return@LaunchedEffect
        if (!allowed) { download = true; return@LaunchedEffect }
        SplitService.start(ctx, next.id, if (next === t) 0 else 120)
    }
    if (download) AlertDialog({ download = false }, title = { Text("Download the splitter?") }, text = { Text("To take instruments out of a song, the app needs a one-time 57 MB download. After that it works offline. Use Wi-Fi if you can.") },
        confirmButton = { TextButton({ download = false; allowed = true; if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Download") } },
        dismissButton = { TextButton({ download = false }) { Text("Not now") } })

    fun take(l: List<Uri>) { if (l.isEmpty()) return; val to = adding
        scope.launch { for (x in l) try { val s = withContext(Dispatchers.IO) { Library.add(x) }; if (to == Adding.TUNE) u.tune(s.id) else u.like(s.id) } catch (e: Exception) { Diag.problem("Adding a song", e); u.problem = Problem.of(e).let { it.what + "\n" + it.fix } } } }
    val music = arrayOf("audio/*", "application/ogg", "video/*")
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { take(it) }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { take(listOfNotNull(it)) }
    val film = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) u.video(it) }
    val addVideo = { if (u.busy == null) runCatching { film.launch(arrayOf("video/*")) }.onFailure { toast(ctx, "This phone has no file picker") }; Unit }

    val scroll = rememberScrollState(); var partsAt by remember { mutableIntStateOf(0) }
    LaunchedEffect(bring) { if (bring > 0) { delay(120); scroll.animateScrollTo(partsAt) } }
    LaunchedEffect(p.made, u.takes) { if (p.made) bring++ }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 14.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Music for my video", 21, modifier = Modifier.weight(1f), lines = 1)
                if (u.canUndo && u.busy == null) Knob("Undo", { u.undo() }, icon = Ic.Undo, text = "Undo", height = 42.dp)
            }
            Picture(u, addVideo)
            if (p.scene != null) Graph(u, drawing) { drawing = false }
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            u.problem?.let { t -> Card { Label("Something went wrong", color = M.Red); Small(t); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Knob("OK", { u.problem = null }, text = "OK"); Copy() } } }
            failed?.let { t -> Card { Label("Splitting stopped", color = M.Red); Small(t); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Knob("Try splitting again", { SplitService.clearError() }, text = "Try again", active = M.Blue); Copy() } } }
            if (p.scene != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!drawing) Knob("Change highs and lows", { u.player.pause(); drawing = true }, Modifier.weight(1f), Ic.Pen, "Highs and lows", size = 14)
                Knob("Change the video", addVideo, Modifier.weight(1f), Ic.Film, "Change video", size = 14)
            }

            Card {
                Label("What should I make?", 17)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Knob("New tune", { u.mode(false) }, Modifier.weight(1f), text = "New tune", active = M.Pink.takeIf { !p.keep }, state = if (!p.keep) "On" else "Off")
                    Knob("Keep my tune", { u.mode(true); if (p.tune == null) pickTune = true }, Modifier.weight(1f), text = "Keep my tune", active = M.Pink.takeIf { p.keep }, state = if (p.keep) "On" else "Off")
                }
                if (!p.keep) Small("New music for your video, related to your reference song but not a copy of it.") else {
                    Small("The melody stays the same. You choose which instruments play it.")
                    val t = songs.firstOrNull { it.id == p.tune }
                    if (t == null) Knob("Add my tune", { pickTune = true }, Modifier.fillMaxWidth(), Ic.Note, "Add my tune", M.Blue)
                    else Sunk {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Column(Modifier.weight(1f)) { Label(t.title, lines = 2); Small("The tune you're keeping") }; Knob("Change the tune", { pickTune = true }, text = "Change") }
                        if (!t.isSplit || t.isPartial) Splitting(t, job?.takeIf { it.songId == t.id }) else {
                            Small("Where is the melody?")
                            Chips { (listOf<Stem?>(null) + listOf(Stem.VOCALS, Stem.GUITAR, Stem.PIANO, Stem.OTHER)).forEach { s -> val n = when (s) { null -> "Find it for me"; Stem.VOCALS -> "The voice"; Stem.OTHER -> "Lead sound"; else -> s.label }; Chip(n, p.tuneIn == s) { if (u.busy == null) u.tuneIn(s) } } }
                        }
                    }
                }
            }

            Card {
                Label("Songs with instruments I like", 17)
                if (p.likes.isEmpty()) Small("Add songs and I'll take the instruments out of them to play your music. No voices.") else if (!p.keep) Small("The reference sets the rhythm. The others lend their instruments.")
                p.likes.mapNotNull { id -> songs.firstOrNull { it.id == id } }.forEach { s -> Liked(u, s, job?.takeIf { it.songId == s.id }) }
                Knob("Add songs", { adding = Adding.LIKED; many.launch(music) }, Modifier.fillMaxWidth(), Ic.Add, if (p.likes.isEmpty()) "Add songs" else "Add another song", M.Blue)
            }

            Card {
                Label("Feel", 17)
                Chips {
                    Chip(if (p.likes.isNotEmpty() && !p.keep) "Like my reference" else "Choose for me", p.style == null) { if (u.busy == null) u.style(null) }
                    Cover.Style.entries.forEach { s -> Chip(s.title, p.style == s) { if (u.busy == null) u.style(s) } }
                }
                if (p.scene != null) { var d by remember(p.depth) { mutableFloatStateOf(p.depth) }
                    Small("How much the music rises and falls with the video")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Small("Gentle"); Slide(d, "Highs and lows strength", Modifier.weight(1f), { d = it }) { u.depth(d) }; Small("Strong") } }
            }

            Column(Modifier.onGloballyPositioned { partsAt = it.positionInParent().y.toInt() }) { Card {
                Label("Instruments", 17); Small(if (p.made) "Tap one to change it. You hear it straight away." else "Tap one to choose it yourself, or leave them and I'll choose.")
                p.layers.forEach { l -> Instrument(u, l) }
                Add(u)
                if (p.video != null) Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Label("The video's own sound"); Small("The music dips under it") }; Switch(p.hear, { if (u.busy == null) u.hear(it) }, Modifier.semantics { contentDescription = "The video's own sound" }, colors = SwitchDefaults.colors(checkedTrackColor = M.Green)) }
            } }
            AiCard(u)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Copy(); Small("If something looks wrong, copy this and send it to Claude.", Modifier.weight(1f)) }
            Spacer(Modifier.height(4.dp))
        }
        Bottom(u, songs, { saving = true })
    }

    if (pickTune) AlertDialog({ pickTune = false }, title = { Text("Which tune?") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Knob("Tune from my phone", { pickTune = false; adding = Adding.TUNE; one.launch(music) }, Modifier.fillMaxWidth(), Ic.Add, "From my phone", M.Blue)
            songs.forEach { s -> Knob("Use ${s.title} as my tune", { pickTune = false; u.tune(s.id) }, Modifier.fillMaxWidth(), text = s.title, active = M.Pink.takeIf { s.id == p.tune }) }
        } }, confirmButton = { TextButton({ pickTune = false }) { Text("Close") } })
    if (saving) AlertDialog({ saving = false }, title = { Text("Save") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (p.video != null) Knob("Save the video with the music", { saving = false; u.save(MixExport.Kind.VIDEO) }, Modifier.fillMaxWidth(), Ic.Film, "Video with the music", M.Pink)
            Knob("Save the music", { saving = false; u.save(MixExport.Kind.M4A) }, Modifier.fillMaxWidth(), Ic.Note, "Just the music", M.Blue)
            Knob("Save each instrument", { saving = false; u.save(MixExport.Kind.PARTS) }, Modifier.fillMaxWidth(), text = "Each instrument on its own")
        } }, confirmButton = { TextButton({ saving = false }) { Text("Close") } })
}


@Composable private fun Chips(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) { content() }
@Composable private fun Chip(t: String, on: Boolean, label: String = t, color: Color = M.Green, f: () -> Unit) = Knob(label, f, text = t, active = color.takeIf { on }, height = 44.dp, size = 14, state = if (on) "On" else "Off")
@Composable private fun Slide(v: Float, label: String, modifier: Modifier, set: (Float) -> Unit, done: () -> Unit) = Slider(v, set, modifier.semantics { contentDescription = label }, onValueChangeFinished = done, colors = SliderDefaults.colors(thumbColor = M.Pink, activeTrackColor = M.Pink, inactiveTrackColor = M.TrayTop))
@Composable private fun Copy() { val ctx = LocalContext.current; Knob("Copy report", { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Report", Diag.report())); toast(ctx, "Copied. Paste it to Claude.") }, text = "Copy report", size = 14) }

// ---- Songs

@Composable
private fun Splitting(s: Song, job: com.byso.musicproducer.split.Job?) {
    if (job == null) Small("Waiting to be split into instruments") else { Small(job.step + (if (job.leftMs > 0) ", about ${spoken(job.leftMs)} left" else "")); Bar(job.progress); Knob("Stop splitting ${s.title}", { SplitService.cancel() }, text = "Stop", height = 40.dp, size = 14) }
}

@Composable
private fun Liked(u: MusicUi, s: Song, job: com.byso.musicproducer.split.Job?) = Sunk {
    var ask by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(s.title, modifier = Modifier.weight(1f), lines = 2); if (job == null) Knob("Remove ${s.title}", { ask = true }, icon = Ic.Bin, height = 42.dp)
    }
    if (!u.p.keep) {
        val on = u.p.reference == s.id && u.p.style == null
        Chip(if (on) "This is the reference" else "Make this the reference", on, "Reference: ${s.title}", M.Pink) { if (u.busy == null) u.reference(s.id) }
        if (on) { var l by remember(u.p.loose) { mutableFloatStateOf(u.p.loose) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Small("Close"); Slide(l, "How close to the reference", Modifier.weight(1f), { l = it }) { if (u.busy == null) u.loose(l) else l = u.p.loose }; Small("Looser") } }
    }
    if (!s.isSplit) Splitting(s, job) else {
        val all = u.known[s.id]; val off = u.p.off[s.id].orEmpty()
        if (all == null) Small("Listening...") else if (all.isEmpty()) Small("I can't hear any instruments in this one") else {
            Small("Tap off anything you don't want used"); Chips { listOf(Stem.DRUMS, Stem.BASS, Stem.GUITAR, Stem.PIANO, Stem.OTHER).filter { it in all }.forEach { st -> val n = if (st == Stem.OTHER) "Lead sound" else st.label; Chip(n, st !in off, "$n from ${s.title}") { if (u.busy == null) u.use(s.id, st, st in off) } } }
        }
    }
    if (ask) AlertDialog({ ask = false }, title = { Text("Remove ${s.title}?") }, text = { Text("It is taken out of this app. The file on your phone stays. Music you already made keeps playing.") }, confirmButton = { TextButton({ ask = false; u.forget(s.id) }) { Text("Remove") } }, dismissButton = { TextButton({ ask = false }) { Text("Keep it") } })
}

// ---- Instruments

@Composable
private fun Instrument(u: MusicUi, l: Layer) {
    var open by remember(l.id) { mutableStateOf(false) }; val color = M.part(l.role); val name = if (!u.p.made && !l.picked) "I'll choose" else u.name(l.sound)
    Sunk {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).tap { open = !open }.semantics(mergeDescendants = true) { contentDescription = "${l.role.title}: $name. Change" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(if (l.on) color else Color(0xFF8C97AC)), contentAlignment = Alignment.Center) { Icon(Ic.Note, null, Modifier.size(22.dp), tint = Color.White) }
                Column(Modifier.weight(1f)) { Label(name, 16, if (l.on) M.Ink else M.Soft, lines = 2); Small(l.role.title) }
                Icon(if (open) Ic.Up else Ic.Down, null, Modifier.size(24.dp), tint = M.Ink)
            }
            Knob(if (l.on) "Switch ${l.role.title} off" else "Switch ${l.role.title} on", { u.mute(l.id) }, icon = if (l.on) Ic.Loud else Ic.Quiet, active = color.takeIf { l.on }, height = 44.dp)
        }
        if (open) {
            var v by remember(l.vol) { mutableFloatStateOf(l.vol / 100f) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Small("Volume"); Slide(v / 1.5f, "${l.role.title} volume", Modifier.weight(1f), { v = it * 1.5f; u.vol(l.id, (v * 100).toInt(), false) }) { u.vol(l.id, (v * 100).toInt(), true) }; Small("${(v * 100).toInt()}") }
            Sounds(u, l.role, l.sound.takeIf { u.p.made || l.picked }) { u.change(l.id, it) }
            Small("Its job")
            Chips { Role.entries.forEach { r -> Chip(r.title, l.role == r, "Job: ${r.title}", M.Blue) { if (l.role != r) u.job(l.id, r) } } }; Small(l.role.note)
            Knob("Remove ${l.role.title}", { u.drop(l.id) }, Modifier.fillMaxWidth(), Ic.Bin, "Remove this instrument", height = 44.dp, size = 14)
        }
    }
}

/** Every instrument that can do this job: the user's songs first, then the app's own. */
@Composable
private fun Sounds(u: MusicUi, r: Role, now: String?, pick: (String) -> Unit) {
    val mine = u.offers(r)
    if (u.p.keep && (r == Role.TUNE || r == Role.CHORDS || r == Role.BASS || r == Role.DRUMS)) Chips { Chip("Same as my tune", now == "same") { if (now != "same") pick("same") } }
    if (mine.isNotEmpty()) { Small("From my songs"); Chips { mine.forEach { (id, s) -> val k = "song:$id:${s.name}"; Chip(u.name(k), now == k, "Play with ${u.name(k)}") { if (now != k) pick(k) } } } }
    else if (r != Role.SHAKE) Small("Add a song above to use its instruments here")
    Small("From the app"); Chips { BAND.getValue(r).forEach { (n, t) -> val k = "own:$n"; Chip(t, now == k) { if (now != k) pick(k) } } }
}

@Composable
private fun Add(u: MusicUi) {
    var open by remember { mutableStateOf(false) }; var r by remember { mutableStateOf(Role.ALONG) }
    Knob("Add an instrument", { open = !open }, Modifier.fillMaxWidth(), Ic.Add, "Add an instrument", M.Green)
    if (open) Sunk {
        Small("What should it do?"); Chips { listOf(Role.ALONG, Role.LONG, Role.CHORDS, Role.SHAKE, Role.TUNE, Role.BASS, Role.DRUMS).forEach { x -> Chip(x.title, r == x, "New job: ${x.title}", M.Blue) { r = x } } }; Small(r.note)
        Sounds(u, r, null) { u.add(r, it); open = false }
    }
}

// ---- The video

@Composable
private fun Picture(u: MusicUi, add: () -> Unit) {
    val name = u.p.video; val file = remember(name) { name?.let { MixStore.video(it) } }; val shape = RoundedCornerShape(20.dp)
    if (file == null) { Box(Modifier.fillMaxWidth().height(110.dp).clip(shape).background(Color(0xFF9ADCFF)).tap(add).semantics(mergeDescendants = true) { contentDescription = "Add a video" }, contentAlignment = Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(Ic.Film, null, Modifier.size(38.dp), tint = M.Ink); Label("Add a video", 19); Small("I'll watch it and make music that fits") } }; return }
    var bad by remember(file) { mutableStateOf(false) }; var ratio by remember(file) { mutableFloatStateOf(16f / 9f) }; var mp by remember(file) { mutableStateOf<MediaPlayer?>(null) }; var ready by remember(file) { mutableStateOf(false) }; var big by remember { mutableStateOf(false) }
    DisposableEffect(file) { onDispose { ready = false; mp?.release(); mp = null } }
    LaunchedEffect(mp, ready) {
        val v = mp ?: return@LaunchedEffect; if (!ready) return@LaunchedEffect; var shown = -1000L
        while (isActive) {
            runCatching {
                val want = (if (u.player.playing) u.player.frame else u.frame) * 1000 / RATE; val len = v.duration.toLong()
                if (u.player.playing && want < len) { if (abs(v.currentPosition - want) > 120) v.seekTo(want, MediaPlayer.SEEK_CLOSEST); if (!v.isPlaying) v.start(); shown = -1000 }
                else { if (v.isPlaying) v.pause(); val at = want.coerceAtMost(len); if (abs(at - shown) > 30) { v.seekTo(at, MediaPlayer.SEEK_CLOSEST); shown = at } }
            }
            delay(if (u.player.playing) 250 else 90)
        }
    }
    Box(Modifier.fillMaxWidth().height(if (big) 300.dp else 150.dp).clip(shape).background(M.Ink), contentAlignment = Alignment.Center) {
        AndroidView({ c -> TextureView(c).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
                    val m = MediaPlayer()
                    try {
                        m.setDataSource(file.path); val f = Surface(s); try { m.setSurface(f) } finally { f.release() }; m.setVolume(0f, 0f)
                        m.setOnVideoSizeChangedListener { _, a, b -> if (a > 0 && b > 0) ratio = a.toFloat() / b }
                        m.setOnPreparedListener { bad = false; ready = true }; m.setOnErrorListener { _, a, b -> Diag.note("Video", "The picture stopped ($a, $b)"); ready = false; bad = true; true }
                        m.prepareAsync(); mp = m
                    } catch (e: Exception) { m.release(); bad = true; Diag.problem("Showing the video", e) }
                }
                override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { ready = false; mp?.release(); mp = null; return true }
                override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
            }
        } }, Modifier.fillMaxHeight().aspectRatio(ratio, matchHeightConstraintsFirst = true))
        if (bad) Text("This phone can't show that video. Try an MP4.", color = Color.White, fontSize = 14.sp)
        Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { Knob(if (big) "Make the video smaller" else "Make the video bigger", { big = !big }, text = if (big) "Smaller" else "Bigger", height = 36.dp, size = 13) }
    }
}

/** The video's highs and lows. Slide along it to move through the video, or draw on it when [drawing]. */
@Composable
private fun Graph(u: MusicUi, drawing: Boolean, done: () -> Unit) {
    val s = u.p.scene ?: return; var c by remember(s, drawing) { mutableStateOf(s.curve) }; val now by rememberUpdatedState(c); val len = s.frames.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(if (drawing) 110.dp else 54.dp).clip(RoundedCornerShape(14.dp)).background(M.Lane).semantics { contentDescription = if (drawing) "Draw the highs and lows" else "Highs and lows" }
            .pointerInput(drawing, s) { awaitEachGesture {
                val d = awaitFirstDown(); var last: Offset? = null
                fun touch(o: Offset) {
                    if (!drawing) { u.seek((o.x / size.width * len).toLong()); return }
                    val n = now.size; val a = last ?: o; val x = c.copyOf(); val i = (a.x / size.width * (n - 1)).toInt().coerceIn(0, n - 1); val j = (o.x / size.width * (n - 1)).toInt().coerceIn(0, n - 1)
                    for (k in minOf(i, j)..maxOf(i, j)) { val t = if (i == j) 1f else (k - i).toFloat() / (j - i); x[k] = (1 - (a.y + (o.y - a.y) * t) / size.height).coerceIn(0f, 1f) }; c = x; last = o
                }
                touch(d.position); d.consume()
                while (true) { val e = awaitPointerEvent(); val q = e.changes.firstOrNull { it.id == d.id } ?: break; if (!q.pressed) break; touch(q.position); q.consume() }
            } }) {
            val n = 64; val w = size.width / n
            for (i in 0 until n) { val v = c[(i * (c.size - 1) / (n - 1))]; val h = (0.08f + 0.92f * v) * size.height; drawRoundRect(if (v < 0.34f) Color(0xFF3FB6F5) else if (v < 0.66f) M.Sun else M.Hot, Offset(i * w + 1, size.height - h), Size(w - 2, h), CornerRadius(4f)) }
            for (q in s.cues) drawRect(M.Ink.copy(alpha = 0.35f), Offset(q.toFloat() / len * size.width - 1, 0f), Size(2f, size.height))
            val x = u.frame.toFloat() / len * size.width; drawRect(M.Pink, Offset(x - 3, 0f), Size(6f, size.height))
        }
        if (drawing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Small("Draw with your finger. Higher means bigger music.", Modifier.weight(1f)); Knob("Leave highs and lows", done, text = "Cancel", height = 42.dp); Knob("Use these highs and lows", { u.draw(c); done() }, text = "Use it", active = M.Green, height = 42.dp) }
    }
}

// ---- The bottom bar

@Composable
private fun Bottom(u: MusicUi, songs: List<Song>, save: () -> Unit) = Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val busy = u.busy; val wait = u.missing(songs)
    if (busy != null) { Row(verticalAlignment = Alignment.CenterVertically) { Small("$busy...", Modifier.weight(1f)); Knob("Stop", { u.cancel() }, text = "Stop", height = 40.dp, size = 14) }; Bar(u.progress) }
    else Small(wait ?: if (u.stale) "You changed something. Tap Make it to hear it." else u.msg)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (u.p.made) { Knob(if (u.playing) "Pause" else "Play", { u.toggle() }, icon = if (u.playing) Ic.Pause else Ic.Play, active = M.Pink, height = 54.dp); Label("${clock(u.frame)} / ${clock(u.length)}", 13, M.Soft, lines = 1) }
        val fresh = u.p.made && !u.stale
        Knob("Make the music", { if (busy == null) { if (wait == null) u.make() else u.msg = wait } }, Modifier.weight(1f), text = if (fresh) "Another one" else "Make it", active = if (busy != null || wait != null) Color(0xFF7A869F) else M.Green, height = 54.dp, size = if (fresh) 15 else 18)
        if (u.p.made) Knob("Save", { if (busy == null) save() }, icon = Ic.Save, text = "Save", active = M.Blue, height = 54.dp)
    }
}

// ---- Optional: an AI that sees what is in the picture

@Composable
private fun AiCard(u: MusicUi) {
    if (u.p.video == null) return
    val ctx = LocalContext.current; var ai by remember { mutableStateOf(Keys.chosen(ctx)) }; var has by remember(ai) { mutableStateOf(Keys.has(ctx, ai)) }; var typed by remember { mutableStateOf("") }
    Card {
        Label("Let AI look at the video (optional)", 17)
        Small("On its own, the app sees movement, cuts and light. An AI can also tell what is happening. It sends 12 small pictures from your video to ${ai.company} and costs a few US cents each time.")
        if (u.p.said.isNotBlank()) Label("\"${u.p.said}\"", 15, M.Blue, lines = 6)
        Chips { Ai.entries.forEach { a -> Chip(a.label, ai == a, color = M.Blue) { ai = a; Keys.choose(ctx, a) } } }
        if (has) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Knob("Let AI watch it", { if (u.busy == null) u.askAi() }, Modifier.weight(1f), text = "Watch it now", active = M.Blue); Knob("Remove the ${ai.company} key", { Keys.remove(ctx, ai); has = false }, text = "Remove key", size = 14) }
        else { OutlinedTextField(typed, { typed = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Your ${ai.company} key") }, singleLine = true, visualTransformation = PasswordVisualTransformation()); Knob("Save the key", { if (typed.length > 10) { Keys.save(ctx, ai, typed); typed = ""; has = true } }, text = "Save key", active = M.Blue.takeIf { typed.length > 10 }) }
    }
}
