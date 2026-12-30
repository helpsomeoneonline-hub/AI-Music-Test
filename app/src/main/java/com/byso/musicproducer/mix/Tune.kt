package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.split.Stem
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/** What an instrument does in the music. */
enum class Role(val title: String, val note: String) {
    TUNE("Tune", "Plays the melody"), ALONG("Plays along", "Answers the tune, and joins it when things get big"), CHORDS("Chords", "Short chords in time with the beat"),
    LONG("Long notes", "Soft held notes behind everything"), BASS("Bass", "The low notes"), DRUMS("Drums", "The beat"), SHAKE("Shaker", "Extra rhythm on top"),
}

/** The written music, before any instrument plays it. Every take of it can be played by different instruments. */
class Plan(
    val frames: Long, val beat: Double, val grid: Double, val key: Int, val chords: List<Int>, val tune: List<Note>, val bass: List<Hit>, val drums: List<Hit>,
    /** 0 low, 1 middle, 2 high, for each half bar. */
    val level: IntArray, val style: Cover.Style, val scene: Scene, val seed: Int, val kept: Kept? = null,
    /** The reference song's chord rhythm over two bars (step, length) and its swing, when there is one. */
    val comp: List<Pair<Int, Int>>? = null, val push: DoubleArray? = null,
) {
    /** For bass [what] is the note. For drums it is the General MIDI drum, or [RISE]. */
    class Hit(val at: Double, val what: Int, val len: Double, val gain: Float)
    /** Where in the user's own tune the music comes from. [pieces] are source start, place, length. */
    class Kept(val dir: File, val pieces: List<Triple<Long, Long, Long>>, val tuneStem: Stem)
    /** How late the given sixteenth is played, in frames. */
    fun late(i: Int) = push?.let { it[Math.floorMod(i, 16)] * step } ?: if (i % 2 != 0 && kept == null) style.swing * 2 * step else 0.0
    val step get() = beat / 4; val bar get() = beat * 4; val half get() = beat * 2
    val bars get() = ceil((frames - grid) / bar).toInt()
    fun levelAt(f: Double) = level[((f - grid) / half).toInt().coerceIn(0, level.size - 1)]

    companion object {
        const val RISE = -1
        /** Bar lines fall so that the biggest moment starts a bar. */
        internal fun gridFor(peak: Long, bar: Double): Double { val m = peak % bar; return if (m > 0) m - bar else 0.0 }

        internal fun levels(s: Scene, grid: Double, half: Double, count: Int): IntArray {
            val v = FloatArray(count) { s.mean(max(0.0, grid + it * half).toLong(), max(1.0, grid + (it + 1) * half).toLong()) }
            val l = IntArray(count) { if (v[it] < 0.34f) 0 else if (v[it] < 0.66f) 1 else 2 }
            // One odd half bar on its own is a stumble, not a change.
            for (i in 1 until count - 1) if (l[i - 1] == l[i + 1] && l[i] != l[i - 1]) l[i] = l[i - 1]
            // Changes start on a whole bar when the video allows it.
            for (i in 1 until count - 1 step 2) if (l[i] != l[i - 1] && l[i] == l[i + 1] && count > 8) l[i] = l[i - 1]
            if (count > 0) { val p = ((s.peak - grid) / half).roundToInt(); if (!s.own || s.cues.isEmpty()) for (i in p..min(p + 1, count - 1)) if (i in 0 until count && s.peak > 0) l[i] = 2 }
            return l
        }
    }
}

object Compose {
    private val SCALE = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MAJOR = listOf(intArrayOf(0, 7, 21, 5), intArrayOf(0, 5, 21, 7), intArrayOf(0, 21, 5, 7), intArrayOf(5, 0, 7, 21))
    private val MINOR = listOf(intArrayOf(21, 5, 0, 7), intArrayOf(21, 7, 5, 7), intArrayOf(21, 16, 5, 0), intArrayOf(21, 14, 5, 7))
    /** One bar rhythms: start and length in sixteenths. */
    private val RHYTHMS = listOf(
        listOf(0 to 3, 3 to 3, 6 to 2, 8 to 4, 12 to 4), listOf(0 to 2, 2 to 2, 4 to 4, 10 to 2, 12 to 4), listOf(0 to 6, 6 to 2, 8 to 6), listOf(2 to 2, 4 to 2, 6 to 4, 10 to 2, 12 to 4),
        listOf(0 to 4, 4 to 2, 6 to 4, 11 to 2, 13 to 3), listOf(0 to 3, 3 to 5, 8 to 3, 11 to 5), listOf(0 to 2, 3 to 2, 6 to 2, 8 to 2, 11 to 2, 14 to 2), listOf(0 to 8, 8 to 4, 12 to 4),
    )
    private fun speed(s: Cover.Style) = when (s) { Cover.Style.SOCA -> 122; Cover.Style.REGGAE -> 78; Cover.Style.DANCEHALL -> 100; Cover.Style.AFRO -> 106; Cover.Style.TRAP -> 74; Cover.Style.HOUSE -> 122; Cover.Style.RNB -> 86; Cover.Style.ACOUSTIC -> 98 }

    internal fun tones(c: Int) = listOf(c % 12, (c + if (c >= 12) 3 else 4) % 12, (c + 7) % 12)

    /** Speed for a new tune: the style's or the songs', pulled towards the video's own pace and its cuts. */
    /** A relative keeps its reference's speed, give or take what puts the video's cuts on the beat. */
    private fun near(scene: Scene, len: Double, loose: Float): Double = (-8..8).map { len * (1 + it * (0.002 + 0.003 * loose)) }.minByOrNull { b ->
        val g = Plan.gridFor(scene.peak, b * 4); (if (scene.cues.isEmpty()) 0.0 else scene.cues.sumOf { c -> val q = (c - g) / (b / 2); abs(q - q.roundToLong()) } / scene.cues.size) + abs(b / len - 1) * 4 }!!

    fun tempo(scene: Scene, style: Cover.Style?, songs: List<Double>): Double {
        var bpm = if (style == null && songs.isNotEmpty()) 60.0 * RATE / songs[0] else speed(style ?: pick(scene, 0)).toDouble()
        while (bpm < 70) bpm *= 2; while (bpm > 160) bpm /= 2
        bpm *= 0.92 + scene.busy * 0.16
        return (-12..12).map { 60.0 * RATE / (bpm * (1 + it * 0.005)) }.minByOrNull { b ->
            val g = Plan.gridFor(scene.peak, b * 4); val off = if (scene.cues.isEmpty()) 0.0 else scene.cues.sumOf { c -> val q = (c - g) / (b / 2); abs(q - q.roundToLong()) } / scene.cues.size
            off + abs(60.0 * RATE / b / bpm - 1) * 2
        }!!
    }
    private fun pick(s: Scene, seed: Int): Cover.Style { val l = if (s.busy < 0.25f) listOf(Cover.Style.ACOUSTIC, Cover.Style.RNB, Cover.Style.REGGAE) else if (s.busy < 0.6f) listOf(Cover.Style.AFRO, Cover.Style.DANCEHALL, Cover.Style.RNB) else listOf(Cover.Style.HOUSE, Cover.Style.SOCA, Cover.Style.AFRO); return l[Math.floorMod(seed, l.size)] }

    /** A new tune for the video. With a reference [kin] and no [style], it is a brother of that song: same bounce and mood, new notes. */
    fun invent(scene: Scene, style: Cover.Style?, kin: Kin?, loose: Float, seed: Int): Plan {
        val rng = Random(seed); val ref = if (style == null) kin else null; val like = ref?.take(loose, rng); val beat = if (ref != null) near(scene, ref.beat, loose) else tempo(scene, style, emptyList()); val bar = beat * 4; val step = beat / 4; val grid = Plan.gridFor(scene.peak, bar)
        val st = style ?: pick(scene, seed); val key = like?.key ?: intArrayOf(0, 2, 5, 7, 9, 10)[rng.nextInt(6)]
        val bars = ceil((scene.frames - grid) / bar).toInt(); val minor = ref?.minor ?: (scene.bright < 0.38f || (scene.bright < 0.5f && rng.nextBoolean()))
        val turn = (if (minor) MINOR else MAJOR).let { it[rng.nextInt(it.size)] }.map { (it % 12 + key) % 12 + (if (it >= 12) 12 else 0) }
        val quick = bars <= 6; val chords = List(bars * 2) { h -> if (like != null) like.chords[h % 8] else turn[(if (quick) h else h / 2) % 4] }
        val level = Plan.levels(scene, grid, beat * 2, bars * 2)

        // The tune is one short idea that keeps coming back, bent to fit each chord, so it sticks.
        val scale = (60..88).filter { Math.floorMod(it - key, 12) in intArrayOf(0, 2, 4, 7, 9) }; val mid = scale.indexOfFirst { it >= 71 }
        var turnOf = 0; fun late(s: Int) = (like?.push?.get(s % 16) ?: 0.0) * step
        fun idea(): List<Triple<Int, Int, Int>> { var p = rng.nextInt(-1, 3); val a = RHYTHMS[rng.nextInt(RHYTHMS.size)]; val b = RHYTHMS[rng.nextInt(RHYTHMS.size)]
            val beats = like?.sing?.getOrNull(turnOf++ % 3) ?: (a + b.map { it.first + 16 to it.second }); return beats.map { (s, l) -> p = (p + intArrayOf(-2, -1, -1, 0, 1, 1, 2, 3)[rng.nextInt(8)]).coerceIn(-4, 5); Triple(s, l, p) } }
        val main = idea(); val reply = main.filter { it.first < 16 } + idea().filter { it.first >= 16 }; val lift = idea()
        val tune = ArrayList<Note>()
        for (b in 0 until bars step 2) {
            val hi = level[min(level.size - 1, b * 2)] == 2; val what = when ((b / 2) % 4) { 0 -> main; 1 -> reply; 2 -> if (hi) lift else main; else -> reply }
            for ((s, l, p) in what) {
                val at = grid + b * bar + s * step + late(s); if (at < -RATE / 50 || at >= scene.frames - step * 2) continue
                val h = ((b * 16 + s) / 8).coerceAtMost(chords.size - 1); val lv = level[h]
                if (lv == 0 && s % 4 != 0 && (like == null || s % 2 != 0)) continue
                val c = tones(chords[h]); var m = scale[(mid + p).coerceIn(0, scale.size - 1)]
                if (s % 4 == 0 || l >= 4) m = (m - 4..m + 4).filter { it % 12 in c }.minByOrNull { abs(it - m) * 2 + (if (it > m) 1 else 0) } ?: m
                tune += Note(m, max(0.0, at).toInt(), ((if (lv == 0) max(l, 4) else l) * step * 0.95).toInt())
            }
        }
        // Come to rest on the home note.
        if (tune.size > 3) { val last = tune.removeAt(tune.size - 1); val home = if (minor) (key + 9) % 12 else key; val m = (last.midi - 6..last.midi + 6).first { it % 12 == home }; tune += last.copy(midi = m, len = (scene.frames - last.start).toInt().coerceAtMost((bar).toInt())) }

        val bass = ArrayList<Plan.Hit>(); val alt = rng.nextInt(3)
        for (h in chords.indices) {
            val c = chords[h] % 12; val low = if (c < 4) 36 + c else 24 + c; val t0 = grid + h * beat * 2
            if (like != null) {
                val soft = level[h] == 0; val part = like.bass.filter { it.first / 8 == h % 4 }
                // Quiet parts keep the bass moving only if the reference does that too.
                if (soft && !like.calmBass || part.isEmpty() && h % 2 == 0) { if (h % 2 == 0) bass += Plan.Hit(t0, low, beat * 3.8, 0.7f) } else for ((s, up, len) in part) bass += Plan.Hit(max(0.0, t0 + (s % 8) * step + late(s)), low + (if (up == 12 && low > 38) 0 else if (low + up > 47) up - 12 else up), len * step * 0.92, if (soft) 0.7f else 0.95f)
                continue
            }
            if (level[h] == 0) { if (h % 2 == 0 || quick) bass += Plan.Hit(t0, low, beat * (if (quick) 1.9 else 3.8), 0.7f); continue }
            st.bass.filterIndexed { k, _ -> k == 0 || (k + alt) % 5 != 4 }.filter { it.first / 8 == h % 2 }.forEach { (i, add) -> val later = st.bass.firstOrNull { it.first > i }?.first ?: 16; bass += Plan.Hit(t0 + (i % 8) * step, low + (if (add == 12 && low > 38) 0 else add), (later - i) * step * 0.85, 0.95f) }
        }
        return Plan(scene.frames, beat, grid, key, chords, tune.filter { it.len > 0 }, bass.filter { it.at < scene.frames }, beatFor(scene, st, like, level, grid, beat, bars, rng), level, st, scene, seed, null, like?.comp, like?.push)
    }

    /** Drums that thin out when the picture is calm, build into the biggest moment, and hit on the cuts. */
    private fun beatFor(scene: Scene, st: Cover.Style, like: Kin.Take?, level: IntArray, grid: Double, beat: Double, bars: Int, rng: Random): List<Plan.Hit> {
        val out = ArrayList<Plan.Hit>(); val step = beat / 4; val bar = beat * 4
        fun hit(m: Int, at: Double, g: Float, len: Double = 0.0) { if (at > -RATE / 50 && at < scene.frames) out += Plan.Hit(max(0.0, at), m, len, g) }
        fun late(i: Int) = like?.push?.get(i) ?: if (i % 2 == 1) st.swing * 2 else 0.0
        val pat = if (like != null) arrayOf(like.kick, like.snare, like.hat) else arrayOf(BooleanArray(32) { it % 16 in st.kick }, BooleanArray(32) { it % 16 in st.snare }, BooleanArray(32) { it % 16 in st.hat })
        val ghost = BooleanArray(16) { it % 2 == 1 && rng.nextDouble() < 0.22 }; val snare = if (like == null) st.snareSound else 38
        val peakBar = ((scene.peak - grid) / bar).roundToInt()
        for (b in 0 until bars) for (i in 0 until 16) {
            val t = grid + b * bar + (i + late(i)) * step; val j = i + (b % 2) * 16; val lv = level[min(level.size - 1, b * 2 + i / 8)]; val next = level.getOrElse(b * 2 + i / 8 + 1) { lv }
            // A breath just before the biggest moment makes it land harder.
            if (b == peakBar - 1 && i >= 14 && b > 0) continue
            val fill = next > lv && i >= 12 || (b % 8 == 7 && i >= 13 && lv > 0)
            if (pat[2][j]) hit(42, t, (if (i % 4 == 0) 0.42f else 0.3f) * (if (lv == 0) 0.6f else 1f)) else if (lv == 2 && (like?.more?.get(j) ?: (i % 2 == 0))) hit(42, t, 0.26f)
            if (lv == 0) { if (like?.calmDrums == true) { if (pat[0][j]) hit(36, t, 0.5f); if (pat[1][j] && !fill) hit(snare, t, 0.32f) } else if (i == 0 && b % 2 == 0) hit(36, t, 0.55f); if (!fill) continue }
            if (pat[0][j] && lv > 0) hit(36, t, if (i == 0) 1f else 0.88f)
            if (pat[1][j] && !fill && lv > 0) hit(snare, t, if (like == null && st == Cover.Style.SOCA) 0.62f else 0.78f)
            if (fill) hit(38, t, 0.35f + 0.13f * (i - 12))
            if (lv == 2) { if (like == null && i % 4 == 2) hit(46, t, 0.24f); if (like == null && ghost[i] && !pat[0][j]) hit(38, t, 0.15f); if (like == null) st.extra.forEach { (m, at) -> if (i in at) hit(m, t, 0.32f) } }
        }
        for (h in 1 until level.size) if (level[h] == 2 && level[h - 1] < 2) hit(49, grid + h * beat * 2, 0.55f)
        marks(scene, grid, bar, out); return out.sortedBy { it.at }
    }

    /** Hits on the video's cuts, and a rise into its biggest moment. */
    private fun marks(scene: Scene, grid: Double, bar: Double, out: ArrayList<Plan.Hit>) {
        for (c in scene.cues) { val g = 0.55f + 0.45f * scene.at(c); out += Plan.Hit(c.toDouble(), 36, 0.0, g); if (scene.at(c) > 0.3f) out += Plan.Hit(c.toDouble(), 49, 0.0, 0.42f * g) }
        if (scene.peak > bar * 0.7) { val n = min(scene.peak.toDouble(), bar * 1.5); out += Plan.Hit(scene.peak - n, Plan.RISE, n, 0.6f); out += Plan.Hit(scene.peak.toDouble(), 36, 0.0, 1f); out += Plan.Hit(scene.peak.toDouble(), 49, 0.0, 0.75f) }
    }

    // ---- Keeping the user's own tune

    /** Everything heard in a song once, so changing the video or the take doesn't mean listening again. */
    class Heard internal constructor(val src: Remix.Source, internal val song: Remix.Song, val all: Long, val tune: List<Note>, val tuneStem: Stem, val bass: List<Note>, internal val hits: List<Plan.Hit>)

    fun listen(src: Remix.Source, tuneIn: Stem? = null, stop: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Heard {
        var target = src.beat.length; while (60.0 * RATE / target < 70) target /= 2; while (60.0 * RATE / target > 160) target *= 2
        val song = Remix.load(src, target, stop); progress(0.2f)
        val all = WavReader(File(src.dir, Stem.DRUMS.fileName)).use { it.frames }
        // A voice first, then an instrument playing one note at a time, then the top line of one playing chords.
        var stem = tuneIn ?: Stem.VOCALS; var tune = Cover.sung(File(src.dir, stem.fileName), 0, all, src.key, stop); progress(0.4f)
        if (tune.size < 8 && tuneIn == null) song.riffs.map { it to Cover.sung(File(src.dir, it.fileName), 0, all, src.key, stop) }.maxByOrNull { p -> p.second.sumOf { it.len.toLong() } }?.let { if (it.second.size >= 8) { stem = it.first; tune = it.second } }
        progress(0.55f)
        if (tune.size < 4) for (s in tuneIn?.let { listOf(it) } ?: song.riffs) { stem = s; tune = Cover.played(File(src.dir, s.fileName), 0, all, song.len / 4, song.first % (song.len / 4), src.key, stop); if (tune.size >= 4) break }
        if (tune.size < 4) throw IOException("I couldn't find a clear melody in that tune")
        // Lean onto the beat without losing the feel.
        val step = song.len / 4; val g = song.first % step
        tune = tune.map { n -> val near = g + ((n.start - g) / step).roundToLong() * step; val d = near - n.start; if (abs(d) < step * 0.45) n.copy(start = max(0, (n.start + d * 0.65).toInt())) else n }
        val bass = low(File(src.dir, Stem.BASS.fileName), all, src.key, stop); progress(0.8f)
        val hits = struck(File(src.dir, Stem.DRUMS.fileName), song, stop); progress(1f)
        return Heard(src, song, all, tune, stem, bass, hits)
    }

    private fun low(f: File, all: Long, key: Int, stop: () -> Boolean): List<Note> = WavReader(f).use { r ->
        val out = ArrayList<Note>(); val part = RATE * 20; val over = RATE; val b = ShortArray(8192); var at = 0L
        while (at < all) {
            if (stop()) throw CancellationException("Stopped")
            val n = min((part + over).toLong(), all - at).toInt() / 2 * 2; val x = ShortArray(n / 2); var k = 0
            while (k < n) { val g = r.read(at + k, b, min(4096, n - k)) / 2 * 2; if (g <= 0) break; for (i in 0 until g / 2) x[k / 2 + i] = ((b[i * 4] + b[i * 4 + 1] + b[i * 4 + 2] + b[i * 4 + 3]) / 4).toShort(); k += g }
            Hum.notes(x).forEach { if (it.start * 2 < part) out += Note(it.midi - 12, it.start * 2 + at.toInt(), it.len * 2) }
            at += part
        }
        Cover.tidy(out.sortedBy { it.start }, key)
    }

    /** Learns a reference song's habits. Its tune is only used for where notes fall, so a song without one still works. */
    fun relate(src: Remix.Source, stop: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Kin {
        var target = src.beat.length; while (60.0 * RATE / target < 70) target /= 2; while (60.0 * RATE / target > 160) target *= 2
        val song = Remix.load(src, target, stop); progress(0.25f); val all = WavReader(File(src.dir, Stem.DRUMS.fileName)).use { it.frames }
        var tune = Cover.sung(File(src.dir, Stem.VOCALS.fileName), 0, all, src.key, stop); progress(0.5f)
        if (tune.size < 8) tune = song.riffs.map { Cover.sung(File(src.dir, it.fileName), 0, all, src.key, stop) }.maxByOrNull { l -> l.sumOf { it.len.toLong() } }?.takeIf { it.size >= 8 } ?: emptyList()
        progress(0.7f); val bass = low(File(src.dir, Stem.BASS.fileName), all, src.key, stop); progress(0.85f)
        return Kin.learn(song, struck(File(src.dir, Stem.DRUMS.fileName), song, stop), bass, tune, stop).also { progress(1f) }
    }

    /** Writes the drums down as kicks, snares and hats. */
    private fun struck(f: File, song: Remix.Song, stop: () -> Boolean): List<Plan.Hit> = WavReader(f).use { d ->
        val step = song.len / 4; val g = song.first % step; val cells = ((d.frames - g) / step).toInt(); val low = DoubleArray(cells); val mid = DoubleArray(cells); val high = DoubleArray(cells)
        val lead = (RATE * 0.02).toInt(); val n = min(step.toInt(), RATE / 9); val b = ShortArray((n + lead) * 2)
        for (c in 0 until cells) {
            if (c % 200 == 0 && stop()) throw CancellationException("Stopped")
            val got = d.read(max(0L, (g + c * step).toLong() - lead), b, n); var lp = 0.0; var hp = 0.0; var last = 0.0
            for (i in 0 until got) { val x = (b[i * 2] + b[i * 2 + 1]) / 2.0; lp += 0.02 * (x - lp); hp = 0.55 * (hp + x - last); last = x; low[c] += lp * lp; high[c] += hp * hp; mid[c] += (x - lp) * (x - lp) }
            low[c] = sqrt(low[c] / max(1, got)); mid[c] = sqrt(mid[c] / max(1, got)); high[c] = sqrt(high[c] / max(1, got))
        }
        fun top(x: List<Double>) = if (x.isEmpty()) 30.0 else x.sorted().let { it[(it.size * 0.96).toInt().coerceAtMost(it.size - 1)] }.coerceAtLeast(30.0)
        fun new(x: DoubleArray, c: Int) = c == 0 || x[c] > x[c - 1] * 1.25
        val tl = top(low.toList()); val kicks = (0 until cells).filter { low[it] / tl > 0.42 && new(low, it) }
        // A kick has a click and a body of its own. What is left over that is a snare or a hat landing with it.
        fun floor(x: DoubleArray) = kicks.map { x[it] / low[it] }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 5] }
        val fm = floor(mid); val fh = floor(high); val on = kicks.toSet()
        fun rest(x: DoubleArray, f: Double) = DoubleArray(cells) { c -> if (c in on) sqrt(max(0.0, x[c] * x[c] - 1.3 * f * f * low[c] * low[c])) else x[c] }
        val rm = rest(mid, fm); val rh = rest(high, fh); val tm = top(rm.filter { it > 0 }); val th = top(rh.filter { it > 0 }); val out = ArrayList<Plan.Hit>()
        for (c in 0 until cells) { val t = g + c * step; val k = low[c] / tl; val s = rm[c] / tm; val h = rh[c] / th
            if (c in on) out += Plan.Hit(t, 36, 0.0, min(1.0, 0.45 + 0.55 * k).toFloat())
            if (s > 0.55 && (c in on || new(rm, c)) && h > 0.3) out += Plan.Hit(t, 38, 0.0, min(0.85, 0.3 + 0.5 * s).toFloat()) else if (h > 0.12 && (c in on || new(rh, c))) out += Plan.Hit(t, 42, 0.0, (0.22 + 0.3 * min(1.0, h)).toFloat())
        }
        out
    }

    /** The user's tune, laid so that a bar begins on the video's biggest moment. [scene] null keeps the whole tune. */
    fun keep(h: Heard, scene: Scene?, style: Cover.Style, seed: Int, stop: () -> Boolean = { false }): Plan {
        val beat = h.song.len; val bar = beat * 4; val step = beat / 4; val frames = scene?.frames ?: h.all
        val first = ((h.song.first % bar) + bar) % bar
        val from: Long; val span: Long
        if (scene == null) { from = 0; span = h.all } else {
            val lead = Plan.gridFor(scene.peak, bar).let { if (it < 0) it + bar else 0.0 } // how far into the video the first bar line is
            val n = max(0, ((h.all - frames - first) / bar).toInt())
            from = (0..n).map { (first + it * bar - lead).roundToLong() }.filter { it >= 0 || h.all < frames + bar }.ifEmpty { listOf(0L.coerceAtLeast((first + bar - lead).roundToLong())) }
                .maxByOrNull { a -> h.tune.sumOf { q -> (min(a + frames, q.start.toLong() + q.len) - max(a, q.start.toLong())).coerceAtLeast(0) } - a * 0.002 }!!
            span = if (h.all - from >= frames) frames else (((h.all - from) / bar).toInt().coerceAtLeast(1) * bar).roundToLong()
        }
        // A tune shorter than the video goes round again.
        val pieces = ArrayList<Triple<Long, Long, Long>>(); var at = 0L; while (at < frames) { val n = min(span, frames - at); pieces += Triple(from, at, n); at += n; if (n < 1) break }
        val grid = if (scene == null) (if (first > 0) first - bar else 0.0) else Plan.gridFor(scene.peak, bar)
        val count = ceil((frames - grid) / (bar / 2)).toInt(); val own = min(count, ceil((span - grid) / (bar / 2)).toInt()); val c = Cover.chords(h.src.dir, from, grid, bar / 2, own, h.src.key, stop); val round = max(1, (span / (bar / 2)).roundToInt())
        val chords = List(count) { c[if (it < c.size) it else min(c.size - 1, it % round)] }
        fun <T> lay(l: List<T>, start: (T) -> Double, put: (T, Double) -> T) = pieces.flatMap { (s, d, n) -> l.filter { start(it) >= s - RATE / 40 && start(it) < s + n - RATE / 20 }.map { put(it, max(0.0, start(it) - s + d)) } }
        val tune = lay(h.tune, { it.start.toDouble() }) { q, t -> q.copy(start = t.toInt()) }
        if (tune.isEmpty()) throw IOException("I couldn't find a clear melody in that part of the tune")
        val bass = lay(h.bass, { it.start.toDouble() }) { q, t -> q.copy(start = t.toInt()) }.map { Plan.Hit(it.start.toDouble(), it.midi, it.len.toDouble(), 0.95f) }
        val s = scene ?: loudness(h, frames); val level = Plan.levels(s, grid, beat * 2, count)
        val drums = ArrayList(lay(h.hits, { it.at }) { q, t -> Plan.Hit(t, q.what, q.len, q.gain) }.filter { scene == null || when (level[((it.at - grid) / (bar / 2)).toInt().coerceIn(0, count - 1)]) { 0 -> it.what == 42 || (it.what == 36 && ((it.at - grid) % bar) < step); else -> true } })
        if (scene != null) marks(scene, grid, bar, drums)
        return Plan(frames, beat, grid, h.src.key, chords, tune, bass, drums.sortedBy { it.at }, level, style, s, seed, Plan.Kept(h.src.dir, pieces, h.tuneStem))
    }

    private fun loudness(h: Heard, frames: Long): Scene {
        val n = (frames / Scene.STEP + 1).toInt(); val b = ShortArray(1024); val e = FloatArray(n)
        for (s in Stem.entries) WavReader(File(h.src.dir, s.fileName)).use { r -> for (i in 0 until n) { val g = r.read(i * Scene.STEP.toLong(), b, 512); for (k in 0 until g * 2 step 4) e[i] += abs(b[k].toInt()) / 32768f } }
        val slow = FloatArray(n) { i -> var t = 0f; var c = 0; for (k in max(0, i - 8)..min(n - 1, i + 8)) { t += e[k]; c++ }; t / c }; val top = slow.sorted()[(n * 0.9).toInt().coerceAtMost(n - 1)].coerceAtLeast(1e-4f)
        return Scene.level(frames, FloatArray(n) { (slow[it] / top).coerceIn(0.4f, 1f) })
    }
}

/** Plays one part of a [Plan] with one instrument and writes it to a file. */
object Perform {
    sealed interface Sound
    /** One of the app's own recorded instruments. */
    class Own(val name: String) : Sound
    class Lifted(val it: Instrument) : Sound
    /** Kick, snare and hat out of a song. Missing ones come from the app's own kit. */
    class Kit internal constructor(internal val kick: Remix.Hit?, internal val snare: Remix.Hit?, internal val hat: Remix.Hit?) : Sound
    /** The part as it was in the user's tune. */
    data object Same : Sound

    internal fun kit(s: Remix.Song): Kit? = if (s.kick == null && s.snare == null) null else Kit(s.kick, s.snare, s.hat)

    private class Voice(val pcm: FloatArray, val wide: Boolean, val rate: Double, val at: Long, val len: Int, val gain: Float, val pan: Float, val fade: Int)

    /** [depth] is how strongly the loudness follows the video, 0..1. */
    fun play(plan: Plan, role: Role, sound: Sound, band: Band, depth: Float, out: File, stop: () -> Boolean = { false }) {
        if (sound is Same) return same(plan, role, depth, out, stop)
        val v = ArrayList<Voice>(); val step = plan.step; fun late(i: Int) = plan.late(i)
        val tones = when (sound) { is Own -> if (role == Role.DRUMS || role == Role.SHAKE) emptyList() else band.of(sound.name).map { Tone(it.midi.toDouble(), it.pcm, Band.HZ) }; is Lifted -> sound.it.tones; else -> emptyList() }
        val home = when (sound) { is Own -> Cover.Lead.entries.firstOrNull { it.sound == sound.name }?.home?.toDouble() ?: 66.0; is Lifted -> sound.it.home; else -> 66.0 }
        fun note(m: Int, at: Double, dur: Double, g: Float, pan: Float = 0f, fade: Int = RATE / 12) {
            if (at >= plan.frames || at < -RATE / 50) return; val s = tones.minByOrNull { abs(it.midi - m) } ?: return
            v += Voice(s.pcm, false, 2.0.pow((m - s.midi) / 12) * s.hz / RATE, max(0L, at.roundToLong()), dur.toInt().coerceAtLeast(300), g, pan, fade)
        }
        fun octave(mid: Double, to: Double) = ((to - mid) / 12).roundToInt() * 12
        val tune = plan.tune; val middle = tune.map { it.midi }.sorted().let { if (it.isEmpty()) 70 else it[it.size / 2] }
        when (role) {
            Role.TUNE -> { val up = octave(middle.toDouble(), home.coerceIn(55.0, 80.0)); val roll = sound is Own && (sound.name == "steelpan" || sound.name == "marimba")
                tune.forEachIndexed { i, n ->
                    val next = tune.getOrNull(i + 1)?.start ?: Int.MAX_VALUE; val on = ((n.start - plan.grid) / plan.beat).let { abs(it - it.roundToLong()) } < 0.08; val g = if (on) 1f else 0.88f; val big = plan.levelAt(n.start.toDouble()) == 2 && plan.kept == null
                    val m = n.midi + up; val dur = min(n.len * 1.15, (next - n.start) * 1.02 + 300)
                    if (roll && n.len > plan.beat * 1.4) { var k = 0; while (k * step / 2 < n.len) { note(m, n.start + k * step / 2, step, if (k == 0) g else 0.5f + 0.06f * (k % 3)); k++ } } else note(m, n.start.toDouble(), dur, g, fade = RATE / 12)
                    if (big) note(m + (if (m > 76) -12 else 12), n.start.toDouble(), dur, 0.34f, 0.15f)
                } }
            Role.ALONG -> { val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11); val up = octave(middle.toDouble(), home.coerceIn(55.0, 80.0))
                fun third(m: Int): Int { var k = m; var c = 0; while (c < 2) { k--; if (Math.floorMod(k - plan.key, 12) in scale) c++ }; return k }
                tune.forEachIndexed { i, n -> val lv = plan.levelAt(n.start.toDouble()); if (lv == 2 && n.len > step * 1.5) note(third(n.midi) + up, n.start.toDouble(), n.len * 1.0, 0.75f, 0.3f)
                    // Two or three notes in the gaps the tune leaves.
                    val end = n.start + n.len; val gap = (tune.getOrNull(i + 1)?.start ?: plan.frames.toInt()) - end
                    if (gap > step * 3 && lv > 0) { val c = chord(plan, end.toDouble()); val t0 = plan.grid + ceil((end - plan.grid) / (step * 2)) * step * 2; for (k in 0 until min(3, (gap / (step * 2)).toInt())) { var m = 60 + c[k % 3]; while (m < middle - 3) m += 12; note(m + up, t0 + k * step * 2, step * 2.2, 0.62f, 0.3f) } } } }
            Role.CHORDS, Role.LONG -> { val up = octave(60.0, home.coerceIn(48.0, 72.0))
                plan.chords.forEachIndexed { h, c -> val t0 = plan.grid + h * plan.half; val lv = plan.level[h]; val l = Compose.tones(c).map { p -> var m = 48 + p; while (m < 56) m += 12; m + up }.sorted()
                    if (role == Role.LONG) { if (h % 2 == 0 || plan.chords[h - 1] != c) { val long = if (h % 2 == 0 && plan.chords.getOrNull(h + 1) == c) 2 else 1; l.forEach { note(it, t0, plan.half * long * 1.02, 0.34f + 0.05f * lv, 0.2f, RATE / 4) } } }
                    else if (lv == 0) { if (h % 2 == 0 || plan.chords[h - 1] != c) l.forEachIndexed { k, m -> note(m, t0 + k * 400, plan.half * 1.6, 0.4f, -0.25f, RATE / 5) } }
                    else if (plan.comp != null) plan.comp.filter { it.first / 8 == h % 4 }.forEach { (i, long) -> l.forEachIndexed { k, m -> note(m, t0 + (i % 8) * step + late(i) + k * 60, long * step * 0.95, 0.4f, -0.25f, RATE / 25) } }
                    else if (plan.style == Cover.Style.ACOUSTIC) for (k in 0..3) note(l[intArrayOf(0, 1, 2, 1)[k]], t0 + k * 2 * step, step * 5, if (k == 0) 0.62f else 0.5f, -0.25f)
                    else plan.style.chords.filter { it / 8 == h % 2 }.forEach { i -> l.forEachIndexed { k, m -> note(m, t0 + (i % 8) * step + late(i) + k * 60, plan.style.hold.coerceAtLeast(1) * step * 0.95, 0.4f, -0.25f, RATE / 25) } } } }
            Role.BASS -> { val up = octave(plan.bass.map { it.what }.sorted().let { if (it.isEmpty()) 36 else it[it.size / 2] }.toDouble(), 36.0); val move = if (sound is Lifted) octave(36.0, home.coerceIn(28.0, 48.0)) else 0
                val l = plan.bass.ifEmpty { plan.chords.mapIndexed { h, c -> Plan.Hit(plan.grid + h * plan.half, 24 + c % 12 + (if (c % 12 < 4) 12 else 0), plan.half * 0.9, 0.9f) } }
                l.forEachIndexed { i, n -> val room = (l.getOrNull(i + 1)?.at ?: 1e18) - n.at; note(n.what + up + move, n.at, min(n.len, room), n.gain, fade = RATE / 30) } }
            Role.DRUMS -> for (d in plan.drums) {
                if (d.what == Plan.RISE) { v += Voice(Lift.riser(d.len.toInt(), plan.seed), false, 1.0, max(0L, d.at.toLong()), d.len.toInt(), d.gain, 0f, 200); continue }
                val own = (sound as? Kit)?.let { when (d.what) { 36 -> it.kick; 37, 38, 39 -> it.snare; 42 -> it.hat; else -> null } }
                if (own != null) v += Voice(own.pcm, true, 1.0, d.at.roundToLong(), own.pcm.size / 2, d.gain * level(own) * (if (d.what == 42) 1.1f else 1f), 0f, 300)
                else { val s = band.drum(d.what); v += Voice(s.pcm, false, Band.HZ.toDouble() / RATE, d.at.roundToLong(), (s.pcm.size * RATE.toLong() / Band.HZ).toInt(), d.gain * when (d.what) { 36 -> 1.9f; 42 -> 2.6f; 46 -> 1.6f; else -> 1f }, when (d.what) { 42, 46 -> 0.25f; 49 -> -0.2f; 56, 63 -> -0.35f; 36, 38 -> 0f; else -> 0.4f }, 400) }
            }
            Role.SHAKE -> { val name = (sound as? Own)?.name; val drum = when (name) { "cowbell" -> 56; "conga" -> 63; "tambourine" -> 54; else -> 70 }; val s = band.drum(drum); val on = if (drum == 56) intArrayOf(0, 3, 6, 8, 11, 14) else if (drum == 63) intArrayOf(3, 6, 7, 11, 14, 15) else if (drum == 54) intArrayOf(4, 12, 14) else IntArray(16) { it }
                for (b in 0 until plan.bars) for (i in on) { val t = plan.grid + (b * 16 + i) * step + late(i); val lv = plan.levelAt(max(t, plan.grid)); if (t < 0 || t >= plan.frames || (lv == 0 && i % 4 != 0)) continue; v += Voice(s.pcm, false, Band.HZ.toDouble() / RATE, t.roundToLong(), (s.pcm.size * RATE.toLong() / Band.HZ).toInt(), (if (i % 4 == 0) 0.6f else 0.42f), if (drum == 56) -0.35f else 0.4f, 400) } }
        }
        val loud = when (role) { Role.DRUMS -> 1.2f; Role.BASS -> if (sound is Lifted) 1.5f else 0.75f; Role.TUNE -> if (sound is Lifted) 1.9f else 0.95f; Role.ALONG -> if (sound is Lifted) 1.0f else 0.5f; Role.SHAKE -> 3f; else -> if (sound is Lifted) 1.35f else 0.95f }
        val sing = role == Role.TUNE || role == Role.ALONG
        write(plan, out, v.sortedBy { it.at }, loud, if (sing) (plan.beat * 0.75).toInt() else 0, if (sing) 0.22f else 0f, depth, stop)
    }

    private fun chord(p: Plan, at: Double) = Compose.tones(p.chords[((at - p.grid) / p.half).toInt().coerceIn(0, p.chords.size - 1)])
    private fun level(h: Remix.Hit): Float { var m = 0.02f; for (x in h.pcm) m = max(m, abs(x)); return (0.62f / m).coerceAtMost(12f) }

    /** Quiet where the picture is calm, full where it is lively. */
    private fun swell(p: Plan, f: Long, depth: Float) = 1 - depth * 0.62f * (1 - p.scene.at(f))

    private fun same(p: Plan, role: Role, depth: Float, out: File, stop: () -> Boolean) {
        val k = p.kept ?: throw IOException("There is no tune to keep"); val songs = listOf(Stem.GUITAR, Stem.PIANO, Stem.OTHER)
        val stems = when (role) { Role.TUNE -> listOf(k.tuneStem); Role.BASS -> listOf(Stem.BASS); Role.DRUMS -> listOf(Stem.DRUMS); else -> songs.filter { it != k.tuneStem } }
        val rs = stems.map { WavReader(File(k.dir, it.fileName)) }
        try { WavWriter(out).use { w -> val n = 4096; val b = ShortArray(n * 2); val s = ShortArray(n * 2); val mix = FloatArray(n * 2)
            for ((from, _, len) in k.pieces) { var at = 0L
                while (at < len) {
                    if (stop()) throw CancellationException("Stopped")
                    val c = min(n.toLong(), len - at).toInt(); mix.fill(0f); val a = from + at; val skip = if (a < 0) min(c.toLong(), -a).toInt() else 0
                    for (r in rs) { val g = if (c > skip) r.read(a + skip, b, c - skip) else 0; for (i in 0 until g * 2) mix[skip * 2 + i] += b[i].toFloat() }
                    for (i in 0 until c) { val f = w.frames + i; val e = swell(p, f, depth) * min(1f, (p.frames - f) / (RATE * 0.5f)) * min(1f, min((at + i) / 200f + (if (w.frames + i < 200) 1f else 0f), (len - at - i) / 200f)); s[i * 2] = (mix[i * 2] * e).toInt().coerceIn(-32000, 32000).toShort(); s[i * 2 + 1] = (mix[i * 2 + 1] * e).toInt().coerceIn(-32000, 32000).toShort() }
                    w.write(s, c * 2); at += c
                } }
        } } finally { rs.forEach { it.close() } }
    }

    private fun write(p: Plan, f: File, v: List<Voice>, gain: Float, echo: Int, wet: Float, depth: Float, stop: () -> Boolean) {
        val n = 4096; val mix = FloatArray(n * 2); val out = ShortArray(n * 2); val ring = FloatArray(max(1, echo) * 2); var ri = 0; var next = 0; val live = ArrayList<Voice>(); var at = 0L
        WavWriter(f).use { w ->
            while (at < p.frames) {
                if (stop()) throw CancellationException("Stopped")
                val c = min(n.toLong(), p.frames - at).toInt(); mix.fill(0f)
                while (next < v.size && v[next].at < at + c) live += v[next++]
                val it = live.iterator()
                while (it.hasNext()) {
                    val e = it.next(); val a = max(0L, e.at - at).toInt(); val z = min(c.toLong(), e.at + e.len + e.fade - at).toInt(); val lg = e.gain * min(1f, 1 - e.pan); val rg = e.gain * min(1f, 1 + e.pan); var done = false
                    for (i in a until z) {
                        val k = at + i - e.at; val g = min(1f, (k + 1) / 40f) * (if (k > e.len) 1 - (k - e.len) / e.fade.toFloat() else 1f)
                        if (e.wide) { val j = k.toInt() * 2; if (j + 1 >= e.pcm.size) { done = true; break }; val end = min(1f, (e.pcm.size - j) / 1200f); mix[i * 2] += e.pcm[j] * g * lg * end; mix[i * 2 + 1] += e.pcm[j + 1] * g * rg * end }
                        else { val q = k * e.rate; val j = q.toInt(); if (j + 1 >= e.pcm.size) { done = true; break }; val x = e.pcm[j] + (e.pcm[j + 1] - e.pcm[j]) * (q - j).toFloat(); mix[i * 2] += x * g * lg; mix[i * 2 + 1] += x * g * rg }
                    }
                    if (done || e.at + e.len + e.fade <= at + c) it.remove()
                }
                for (i in 0 until c) {
                    var l = mix[i * 2]; var r = mix[i * 2 + 1]
                    if (echo > 0) { val x = ring[ri * 2]; val y = ring[ri * 2 + 1]; ring[ri * 2] = l * 0.8f + y * 0.35f; ring[ri * 2 + 1] = r * 0.5f + x * 0.35f; ri = (ri + 1) % echo; l += x * wet; r += y * wet }
                    val e = swell(p, at + i, depth) * min(1f, (p.frames - at - i) / (RATE * 0.5f)) * 32000
                    out[i * 2] = (tanh(l * gain) * e).toInt().toShort(); out[i * 2 + 1] = (tanh(r * gain) * e).toInt().toShort()
                }
                w.write(out, c * 2); at += c
            }
        }
    }
}
