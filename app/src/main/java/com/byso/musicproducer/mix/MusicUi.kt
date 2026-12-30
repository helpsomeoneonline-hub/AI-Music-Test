package com.byso.musicproducer.mix

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.Keys
import com.byso.musicproducer.taste.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.random.Random

/** The app's own recorded instruments, by the job they suit. */
val BAND: Map<Role, List<Pair<String, String>>> = run {
    val lead = Cover.Lead.entries.map { it.sound to it.title }; val keys = listOf("piano" to "Piano", "epiano" to "Electric piano", "organ" to "Organ", "guitar" to "Guitar", "strings" to "Strings", "steelpan" to "Steelpan", "marimba" to "Marimba")
    mapOf(Role.TUNE to lead, Role.ALONG to lead, Role.CHORDS to keys, Role.LONG to listOf("strings" to "Strings", "organ" to "Organ", "violin" to "Violin", "flute" to "Flute"), Role.BASS to listOf("bass" to "Bass guitar"),
        Role.DRUMS to listOf("kit" to "Drum kit"), Role.SHAKE to listOf("shaker" to "Shaker", "cowbell" to "Cowbell", "conga" to "Conga", "tambourine" to "Tambourine"))
}

/**
 * One instrument in the music. [sound] is "own:name", "song:id:STEM" or "same" (as it was in the user's tune).
 * [picked] is true once the user chose it, so the app never swaps it. [part] is its played sound, blank until made.
 */
data class Layer(val id: Int, val role: Role, val sound: String, val vol: Int = 100, val on: Boolean = true, val picked: Boolean = false, val part: String = "") {
    val fromSong get() = sound.takeIf { it.startsWith("song:") }?.split(':')?.let { it[1] to Stem.valueOf(it[2]) }
}

data class Project(
    val video: String? = null, val frames: Long = 0, val scene: Scene? = null, val drawn: Boolean = false, val said: String = "",
    val keep: Boolean = false, val tune: String? = null, val tuneIn: Stem? = null,
    /** Songs whose instruments may be used, and the ones switched off in each. */
    val likes: List<String> = emptyList(), val off: Map<String, Set<Stem>> = emptyMap(),
    val style: Cover.Style? = null, val seed: Int = 1, val depth: Float = 0.7f, val layers: List<Layer> = START, val next: Int = 5,
    val hear: Boolean = false, val sound: String = "", val soundAt: Long = 0, val made: Boolean = false, val length: Long = 0,
    /** The song a new beat is a brother of; the first one until the user picks. [loose] is how distant, 0..1. */
    val ref: String? = null, val loose: Float = 0.25f,
) {
    val reference get() = ref?.takeIf { it in likes } ?: likes.firstOrNull()
    fun json(): JSONObject = JSONObject().put("video", video ?: "").put("frames", frames).put("drawn", drawn).put("said", said).put("keep", keep).put("tune", tune ?: "").put("tuneIn", tuneIn?.name ?: "").put("likes", JSONArray(likes))
        .put("off", JSONObject().also { o -> off.forEach { (k, v) -> o.put(k, JSONArray(v.map { it.name })) } }).put("style", style?.name ?: "").put("seed", seed).put("depth", depth.toDouble()).put("next", next).put("hear", hear).put("sound", sound).put("soundAt", soundAt).put("made", made).put("length", length).put("ref", ref ?: "").put("loose", loose.toDouble())
        .put("layers", JSONArray().also { a -> layers.forEach { a.put(JSONObject().put("id", it.id).put("role", it.role.name).put("sound", it.sound).put("vol", it.vol).put("on", it.on).put("picked", it.picked).put("part", it.part)) } })
        .also { o -> scene?.let { s -> o.put("scene", JSONObject().put("curve", JSONArray(s.curve.map { it.toDouble() })).put("cues", JSONArray(s.cues)).put("peak", s.peak).put("bright", s.bright.toDouble()).put("busy", s.busy.toDouble()).put("own", s.own)) } }

    companion object {
        val START = listOf(Layer(1, Role.TUNE, "own:steelpan"), Layer(2, Role.CHORDS, "own:epiano"), Layer(3, Role.BASS, "own:bass"), Layer(4, Role.DRUMS, "own:kit"))
        fun from(o: JSONObject): Project {
            fun <T> list(a: JSONArray, f: (Int) -> T) = (0 until a.length()).map(f)
            val frames = o.getLong("frames"); val off = o.getJSONObject("off")
            return Project(o.getString("video").ifBlank { null }, frames, o.optJSONObject("scene")?.let { s -> val c = s.getJSONArray("curve"); val q = s.getJSONArray("cues"); Scene(frames, FloatArray(c.length()) { c.getDouble(it).toFloat() }, list(q) { q.getLong(it) }, s.getLong("peak"), s.getDouble("bright").toFloat(), s.getDouble("busy").toFloat(), s.optBoolean("own")) },
                o.getBoolean("drawn"), o.getString("said"), o.getBoolean("keep"), o.getString("tune").ifBlank { null }, o.getString("tuneIn").ifBlank { null }?.let { Stem.valueOf(it) }, o.getJSONArray("likes").let { a -> list(a) { a.getString(it) } },
                off.keys().asSequence().associateWith { k -> off.getJSONArray(k).let { a -> list(a) { Stem.valueOf(a.getString(it)) }.toSet() } }, o.getString("style").ifBlank { null }?.let { Cover.Style.valueOf(it) }, o.getInt("seed"), o.getDouble("depth").toFloat(),
                o.getJSONArray("layers").let { a -> list(a) { a.getJSONObject(it).let { l -> Layer(l.getInt("id"), Role.valueOf(l.getString("role")), l.getString("sound"), l.getInt("vol"), l.getBoolean("on"), l.getBoolean("picked"), l.getString("part")) } } },
                o.getInt("next"), o.getBoolean("hear"), o.getString("sound"), o.getLong("soundAt"), o.getBoolean("made"), o.getLong("length"), o.optString("ref").ifBlank { null }, o.optDouble("loose", 0.25).toFloat())
        }
    }
}

/** Everything the one screen shows and does. Used on the main thread; slow work runs in [scope]. */
class MusicUi(private val ctx: Context, private val scope: CoroutineScope, start: Project) {
    var p by mutableStateOf(start); private set
    var busy by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(0f)
    var problem by mutableStateOf<String?>(null)
    var msg by mutableStateOf(if (start.made) "Welcome back. Your music is ready to play." else if (start.video != null) "Tap Make it when you're ready." else "Add a video to begin.")
    var frame by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    /** Goes up with every new take, so the screen can show its instruments. */
    var takes by mutableIntStateOf(0); private set
    /** True when something was changed that only shows up in a new take. */
    var stale by mutableStateOf(false); private set
    private val engine = Engine(mixOf(start)) { MixStore.part(it.songId) }
    /** Goes round until it is paused. */
    val player = MixPlayer(ctx, engine).also { it.repeatRange = around(start) }
    private fun around(p: Project) = (if (p.video != null) p.frames else p.length).let { if (it > RATE) 0L until it else null }
    private var job: Job? = null
    @Volatile private var halt = false
    private val stop: () -> Boolean = { halt }

    // Slow to work out, so kept until the app closes.
    private val band by lazy { Band(ctx.assets.open("band.bin")) }
    private val lifted = HashMap<String, Instrument?>()
    private val songs = HashMap<String, Remix.Song?>()
    private val heard = HashMap<String, Compose.Heard>()
    private val kin = HashMap<String, Kin>()
    private var plan: Pair<String, Plan>? = null

    private val past = ArrayDeque<Project>()
    var canUndo by mutableStateOf(false); private set

    /** The parts as the mixing engine sees them: one track each. */
    private fun mixOf(p: Project): Mix {
        val len = if (p.video != null) p.frames else p.length; var m = Mix(videoFrames = if (p.video != null) p.frames else 0, video = p.video)
        if (p.made) for (l in p.layers) if (l.part.isNotBlank()) { m = m.add(l.part, l.role.title, len); m = m.with(m.tracks.last().copy(on = List(6) { l.on }, vol = List(6) { l.vol }, role = "music")) }
        if (p.hear && p.sound.isNotBlank()) { val n = (p.frames - p.soundAt).coerceAtLeast(1); m = m.add(p.sound, "Video sound", n); m = m.with(m.tracks.last().copy(role = "original")).with(m.clips.last().copy(x = p.soundAt)) }
        return m
    }
    fun mix() = mixOf(p)

    private fun set(n: Project, remember: Boolean = true) {
        if (remember) { past.addLast(p); if (past.size > 6) past.removeFirst(); canUndo = true }
        p = n; engine.mix = mixOf(n); player.repeatRange = around(n); scope.launch(Dispatchers.IO) { runCatching { MixStore.save(n.json()) }.onFailure { Diag.problem("Saving", it) } }
    }
    fun undo() {
        if (busy != null) return; val b = past.removeLastOrNull() ?: return; canUndo = past.isNotEmpty()
        // The songs and their splits are never undone, only the music.
        set(b, false); stale = false; msg = "Went back one step"
    }

    private fun work(what: String, body: suspend () -> Unit) {
        if (busy != null) return
        busy = what; progress = 0f; problem = null; halt = false
        job = scope.launch(Dispatchers.Default) {
            try { body() } catch (e: java.util.concurrent.CancellationException) { withContext(Dispatchers.Main) { msg = "Stopped. Nothing was changed." }
            } catch (e: Throwable) { Diag.problem(what, e); val q = Problem.of(e); withContext(Dispatchers.Main) { problem = q.what + "\n" + q.fix } }
            finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { busy = null; prune() } }
        }
    }
    fun cancel() { halt = true }
    /** Drops played parts that neither the music nor Undo needs. */
    private fun prune() { val keep = (past + p).flatMap { q -> q.layers.map { it.part } + q.sound }.toSet(); MixStore.partIds().filter { it !in keep }.let { l -> if (l.isNotEmpty()) scope.launch(Dispatchers.IO) { l.forEach { MixStore.part(it).deleteRecursively() } } } }
    private suspend fun say(t: String) = withContext(Dispatchers.Main) { busy = t }

    // ---- Video

    fun video(uri: Uri) = work("Adding your video") {
        val n = MixStore.addVideo(uri, stop); val f = MixStore.video(n); val frames = MixStore.frames(f); say("Watching your video")
        val s = Watch.read(f, frames, stop) { progress = it }
        withContext(Dispatchers.Main) { player.pause(); player.seek(0); frame = 0; plan = null
            set(p.copy(video = n, frames = frames, scene = s, drawn = false, said = "", hear = false, sound = "", soundAt = 0, made = false))
            msg = Scene.words(s) + (if (s.own) " The movement is steady, so I'll give the music its own highs and lows." else "") }
    }
    fun keyFor() = Keys.chosen(ctx)
    fun askAi() {
        val v = p.video ?: return; val s = p.scene ?: return; val ai = Keys.chosen(ctx); val k = Keys.get(ctx, ai) ?: return
        work("${ai.label} is watching your video") { val a = Watch.ask(MixStore.video(v), s, ai, k); withContext(Dispatchers.Main) { set(p.copy(scene = a.scene, said = a.what, drawn = false, style = p.style ?: if (p.likes.isEmpty()) a.style else null)); plan = null; msg = a.what }; if (p.made) take(p) }
    }
    fun draw(c: FloatArray) { val s = p.scene ?: return; set(p.copy(scene = s.drawn(c), drawn = true)); plan = null; msg = "Highs and lows changed"; again() }
    fun hear(on: Boolean) {
        if (!on || p.sound.isNotBlank()) { set(p.copy(hear = on)); return }
        val v = p.video ?: return
        work("Getting the video's own sound") { val id = fresh(); val at = Watch.sound(MixStore.video(v), MixStore.sound(id), stop); withContext(Dispatchers.Main) { if (at == null) msg = "That video has no sound of its own" else set(p.copy(hear = true, sound = id, soundAt = at)) } }
    }

    // ---- Choices. After the music exists, each one is heard straight away.

    fun mode(keep: Boolean) { if (keep == p.keep) return; set(p.copy(keep = keep)); stale = p.made; plan = null; msg = if (keep) "Your tune stays the same. Choose what plays it." else "I'll write a new tune for your video." }
    fun tune(id: String?) { set(p.copy(tune = id, tuneIn = null)); stale = p.made; plan = null }
    fun tuneIn(s: Stem?) { set(p.copy(tuneIn = s)); plan = null; again() }
    fun like(id: String) { if (id !in p.likes) { set(p.copy(likes = p.likes + id)); stale = p.made; plan = null } }
    fun unlike(id: String) { set(p.copy(likes = p.likes - id)); stale = p.made; plan = null }
    fun use(id: String, s: Stem, on: Boolean) { val o = p.off[id].orEmpty(); set(p.copy(off = p.off + (id to if (on) o - s else o + s))); stale = p.made; plan = null }
    fun style(s: Cover.Style?) { if (s == p.style) return; set(p.copy(style = s)); plan = null; again() }
    fun reference(id: String) { if (id == p.reference && p.style == null) return; set(p.copy(ref = id, style = null)); stale = p.made; plan = null; msg = "New music will be related to ${Library.song(id)?.title}" }
    fun loose(l: Float) { set(p.copy(loose = l)); plan = null; again() }
    fun depth(d: Float) { set(p.copy(depth = d)); again() }
    private fun again() { if (p.made) work("Playing it your way") { take(p) } }

    // ---- Instruments

    fun name(sound: String): String = when {
        sound == "same" -> "Same as your tune"
        sound.startsWith("own:") -> { val n = sound.drop(4); BAND.values.flatten().firstOrNull { it.first == n }?.second ?: n }
        else -> { val (_, id, s) = sound.split(':'); Stem.valueOf(s).let { if (it == Stem.OTHER) "Lead sound" else it.label } + " from " + (Library.song(id)?.title ?: "a removed song") }
    }
    /** What a role can be played by, taken from the songs the user added. */
    fun offers(r: Role): List<Pair<String, Stem>> = p.likes.filter { Library.song(it)?.isSplit == true }.flatMap { id -> val h = known[id].orEmpty(); h.filter { s -> s !in p.off[id].orEmpty() && fits(r, s) }.map { id to it } }
    private fun fits(r: Role, s: Stem) = when (r) { Role.DRUMS -> s == Stem.DRUMS; Role.SHAKE -> false; Role.BASS -> s == Stem.BASS; else -> s == Stem.GUITAR || s == Stem.PIANO || s == Stem.OTHER }
    var known by mutableStateOf<Map<String, Set<Stem>>>(emptyMap()); private set
    fun learn(l: List<Song>) { scope.launch(Dispatchers.IO) { val m = l.filter { it.isSplit }.associate { it.id to runCatching { MixStore.heard(it.id) }.getOrDefault(emptySet()) }; withContext(Dispatchers.Main) { known = m } } }

    fun change(id: Int, sound: String) = edit(id, "Changing the instrument") { it.copy(sound = sound, picked = true) }
    fun job(id: Int, r: Role) = edit(id, "Changing its job") { l -> l.copy(role = r, sound = if (l.sound.startsWith("own:") && BAND.getValue(r).none { "own:" + it.first == l.sound }) "own:" + BAND.getValue(r)[0].first else if (l.fromSong?.let { !fits(r, it.second) } == true) "own:" + BAND.getValue(r)[0].first else l.sound, picked = true) }
    private fun edit(id: Int, what: String, f: (Layer) -> Layer) {
        if (busy != null) return; val n = p.copy(layers = p.layers.map { if (it.id == id) f(it) else it })
        if (!p.made) { set(n); return }
        work(what) { val l = n.layers.first { it.id == id }; val done = perform(n, l, planOf(n)); withContext(Dispatchers.Main) { set(n.copy(layers = n.layers.map { if (it.id == id) done.first else it })); msg = done.second ?: "${l.role.title}: ${name(done.first.sound)}" } }
    }
    fun add(r: Role, sound: String) {
        if (busy != null) return; val l = Layer(p.next, r, sound, vol = 85, picked = true); val n = p.copy(layers = p.layers + l, next = p.next + 1)
        if (!p.made) { set(n); msg = "${name(sound)} will be in your music"; return }
        work("Adding ${name(sound)}") { val done = perform(n, l, planOf(n)); withContext(Dispatchers.Main) { set(n.copy(layers = p.layers + done.first)); msg = done.second ?: "${name(sound)} added" } }
    }
    fun drop(id: Int) { if (busy != null) return; val l = p.layers.firstOrNull { it.id == id } ?: return; set(p.copy(layers = p.layers - l)); msg = "${name(l.sound)} removed. Tap Undo to bring it back." }
    fun mute(id: Int) { if (busy == null) set(p.copy(layers = p.layers.map { if (it.id == id) it.copy(on = !it.on) else it })) }
    fun vol(id: Int, v: Int, done: Boolean) { if (busy != null) return; val n = p.copy(layers = p.layers.map { if (it.id == id) it.copy(vol = v) else it }); if (done) set(n, false) else { p = n; engine.mix = mixOf(n) } }

    // ---- Making the music

    /** What still has to happen before music can be made, or null. */
    fun missing(all: List<Song>): String? = when {
        p.video == null && !p.keep -> "Add a video first"
        p.keep && p.tune == null -> "Add the tune you want to keep"
        p.keep && all.firstOrNull { it.id == p.tune }.let { it == null || !it.isSplit || it.isPartial } -> "Your tune is still being split"
        // Only the reference has to be ready. The others join in once they are split.
        !p.keep && p.style == null && p.reference?.let { id -> all.firstOrNull { it.id == id }?.isSplit == false } == true -> "Your reference song is still being split"
        else -> null
    }
    fun make() { val fresh = p.made && !stale; work(if (fresh) "Making another one" else "Making your music") { take(p.copy(seed = if (fresh) Random.nextInt(1, 1_000_000) else p.seed), true) } }

    private suspend fun take(q: Project, choose: Boolean = false) {
        val pl = planOf(q) { progress = it * 0.5f }; var n = if (choose) q.copy(layers = casting(q)) else q; val notes = ArrayList<String>()
        n = n.copy(layers = n.layers.mapIndexed { i, l -> val (done, note) = perform(n, l, pl); if (note != null) notes += note; progress = 0.5f + 0.5f * (i + 1) / n.layers.size; done }, made = true, length = pl.frames)
        withContext(Dispatchers.Main) { val first = !p.made; set(n); stale = false; if (choose) takes++; if (first) { player.seek(0); frame = 0 }
            msg = notes.firstOrNull() ?: "Ready. ${Math.round(60.0 * RATE / pl.beat)} BPM" + (if (n.keep) ", same melody" else if (n.style == null) kin[n.reference]?.let { ", related to ${Library.song(n.reference!!)?.title}" } ?: "" else "") + ". Tap an instrument to change it." }
    }

    /** Picks an instrument for every part the user hasn't chosen one for. */
    private fun casting(q: Project): List<Layer> {
        val r = Random(q.seed); val used = HashSet<String>()
        fun able(role: Role) = offers(role).map { (id, s) -> "song:$id:${s.name}" }
        return q.layers.map { l ->
            if (l.picked && (l.sound != "same" || q.keep) && l.fromSong?.let { Library.song(it.first)?.isSplit != true } != true) return@map l.also { used += it.sound }
            val own = BAND.getValue(l.role).map { "own:" + it.first }; val song = able(l.role).filter { it !in used }.shuffled(r).let { s -> if (!q.keep && q.style == null && (l.role == Role.DRUMS || l.role == Role.BASS)) s.sortedByDescending { it.startsWith("song:${q.reference}:") } else s }
            val s = when {
                // A kept tune holds on to its own bass and drums, so it still feels like itself.
                q.keep && (l.role == Role.BASS || l.role == Role.DRUMS) -> "same"
                l.role == Role.TUNE || l.role == Role.CHORDS || l.role == Role.ALONG -> song.firstOrNull { val (id, st) = it.drop(5).split(':'); lift(id, Stem.valueOf(st)) != null } ?: own.filter { it !in used }.random(r)
                else -> song.firstOrNull() ?: own.random(r)
            }
            used += s; l.copy(sound = s, picked = false)
        }
    }

    private fun lift(id: String, s: Stem): Instrument? = synchronized(lifted) { lifted.getOrPut("$id:${s.name}") { Lift.notes(File(Library.stemsDir(id), s.fileName), s == Stem.BASS, stop) } }
    private fun song(id: String): Remix.Song? = songs.getOrPut(id) { runCatching { val s = MixStore.source(id, stop); Remix.load(s, s.beat.length.let { var b = it; while (60.0 * RATE / b < 70) b /= 2; while (60.0 * RATE / b > 160) b *= 2; b }, stop) }.getOrElse { if (it is java.util.concurrent.CancellationException) throw it; Diag.problem("Reading a song's beat", it); null } }

    private fun planOf(q: Project, tell: (Float) -> Unit = {}): Plan {
        val id = listOf(q.video, q.keep, q.tune, q.tuneIn, q.style ?: "${q.reference} ${q.loose}", q.seed, q.scene?.curve?.contentHashCode()).joinToString("|")
        plan?.let { if (it.first == id) return it.second }
        val made = if (q.keep) {
            val t = q.tune ?: throw IOException("Add the tune you want to keep")
            val h = heard.getOrPut("$t:${q.tuneIn}") { Compose.listen(MixStore.source(t, stop), q.tuneIn, stop, tell) }
            Compose.keep(h, if (q.video != null) q.scene else null, q.style ?: Cover.Style.entries[Math.floorMod(q.seed, 4) + 2], q.seed, stop)
        } else {
            val r = q.reference?.takeIf { q.style == null && Library.song(it)?.isSplit == true }
            Compose.invent(q.scene ?: throw IOException("Add a video first"), q.style, r?.let { kin.getOrPut(it) { Compose.relate(MixStore.source(it, stop), stop, tell) } }, q.loose, q.seed)
        }
        plan = id to made; return made
    }

    private fun fresh() = UUID.randomUUID().toString().take(12)
    /** Plays one part to a new file. The second value explains a swap the app had to make. */
    private fun perform(q: Project, l: Layer, pl: Plan): Pair<Layer, String?> {
        var use = l; var note: String? = null
        fun swap(why: String) { use = l.copy(sound = "own:" + BAND.getValue(l.role)[0].first); note = why }
        var s: Perform.Sound? = when {
            l.sound == "same" -> if (pl.kept != null) Perform.Same else null
            l.sound.startsWith("own:") -> Perform.Own(l.sound.drop(4))
            else -> l.fromSong!!.let { (id, st) -> if (Library.song(id)?.isSplit != true) null else if (st == Stem.DRUMS) song(id)?.let { Perform.kit(it) } else lift(id, st)?.let { Perform.Lifted(it) } }
        }
        if (s == null) { val was = name(l.sound); swap(if (l.sound == "same") "${l.role.title} needs an instrument of its own here" else "I couldn't get clean notes for $was, so I used another instrument"); s = Perform.Own(use.sound.drop(4)) }
        val id = fresh(); val f = MixStore.sound(id); f.parentFile!!.mkdirs()
        try { Perform.play(pl, l.role, s, band, q.depth, f, stop) } catch (e: Throwable) { f.parentFile!!.deleteRecursively(); throw e }
        return use.copy(part = id) to note
    }

    fun toggle() { if (player.playing) player.pause() else if (mix().end > 0) player.play() }
    fun seek(f: Long) { frame = f.coerceIn(0, length); player.seek(frame) }
    val length get() = if (p.video != null) p.frames else p.length

    fun save(kind: MixExport.Kind) = work("Saving") {
        val name = "AI Music " + java.text.SimpleDateFormat("d MMM HH.mm", java.util.Locale.US).format(java.util.Date())
        val m = p.copy().let { mixOf(it) }.let { if (kind == MixExport.Kind.VIDEO) it else it.copy(tracks = it.tracks.filter { t -> t.role != "original" }, clips = it.clips.filter { c -> it.track(c.track)?.role != "original" }) }
        val where = MixExport.run(kind, name, m, p.video?.let { MixStore.video(it) }, { MixStore.part(it.songId) }, stop) { progress = it }
        withContext(Dispatchers.Main) { msg = where }
    }
    fun forget(id: String) {
        if (busy != null) return
        set(p.copy(likes = p.likes - id, tune = p.tune.takeIf { it != id }), false); past.clear(); canUndo = false
        synchronized(lifted) { lifted.keys.removeAll { it.startsWith("$id:") } }; songs.remove(id); heard.keys.removeAll { it.startsWith("$id:") }; kin.remove(id); plan = null
        scope.launch(Dispatchers.IO) { Library.remove(id) }
    }
    /** A song split again has new parts. */
    fun renewed(id: String) { synchronized(lifted) { lifted.keys.removeAll { it.startsWith("$id:") } }; songs.remove(id); heard.keys.removeAll { it.startsWith("$id:") }; kin.remove(id); plan = null }
    fun close() { halt = true; player.close() }

    companion object {
        /** Opens the saved work and clears out files nothing uses any more. Call off the main thread. */
        fun open(): Project {
            var p = MixStore.load()?.let { o -> runCatching { Project.from(o) }.onFailure { Diag.problem("Opening your music", it) }.getOrNull() } ?: Project()
            if (p.video?.let { MixStore.video(it).exists() } == false) p = p.copy(video = null, frames = 0, scene = null, made = false, hear = false, sound = "")
            val ids = Library.songs.value.map { it.id }.toSet(); p = p.copy(likes = p.likes.filter { it in ids }, tune = p.tune?.takeIf { it in ids })
            if (p.made && p.layers.any { it.part.isBlank() || !MixStore.sound(it.part).exists() }) p = p.copy(made = false)
            if (p.sound.isNotBlank() && !MixStore.sound(p.sound).exists()) p = p.copy(sound = "", hear = false)
            MixStore.tidy((p.layers.map { it.part } + p.sound).toSet(), p.video); return p
        }
    }
}
