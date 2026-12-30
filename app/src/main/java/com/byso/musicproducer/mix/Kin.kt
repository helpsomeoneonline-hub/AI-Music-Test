package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.split.Stem
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * What makes one song's rhythm feel like itself, written down as habits rather than notes, so a new beat can be its
 * brother without being a copy. Every pattern is two bars long: [TWO] sixteenths.
 */
class Kin internal constructor(
    /** Frames per beat, and the note of the relative major. */
    val beat: Double, val key: Int, val minor: Boolean,
    /** How often kick, snare and hat land on each step, 0..1. */
    val drums: Array<DoubleArray>,
    /** How early or late each sixteenth of the bar is played, in sixteenths. This is the swing. */
    val push: DoubleArray,
    val bass: DoubleArray, /** Usual distance above the chord's root on each step. */ internal val bassUp: IntArray, internal val bassLen: DoubleArray,
    internal val comp: DoubleArray, /** Sixteenths a chord is held. */ internal val hold: Int,
    /** The chord of each half bar in the four bars it keeps coming back to. */
    val loop: List<Int>,
    internal val sing: DoubleArray, /** Tune notes in a bar. */ internal val busy: Double,
    /** Whether drums and bass keep going when the song gets quiet. */
    val calmDrums: Boolean, val calmBass: Boolean,
) {
    /** One take of the family resemblance. [loose] 0 is close, 1 is a distant relative. */
    internal class Take(val kick: BooleanArray, val snare: BooleanArray, val hat: BooleanArray, val more: BooleanArray, val push: DoubleArray, val bass: List<Triple<Int, Int, Int>>, val comp: List<Pair<Int, Int>>, val chords: List<Int>, val key: Int, val calmDrums: Boolean, val calmBass: Boolean, val sing: List<List<Pair<Int, Int>>>)

    internal fun take(loose: Float, r: Random): Take {
        val wild = 0.12 + 0.55 * loose
        /** Keeps the strong habits, lets the weak ones change. */
        fun roll(p: DoubleArray, need: Double, few: Int, most: Int): BooleanArray {
            val b = BooleanArray(TWO) { p[it] + (r.nextDouble() - 0.5) * wild * (if (p[it] > 0.8) 0.8 else 1.0) > need }
            val order = p.indices.sortedByDescending { p[it] }
            for (i in order) { if (b.count { it } >= few) break; if (p[i] > 0.08) b[i] = true }
            for (i in order.reversed()) { if (b.count { it } <= most) break; b[i] = false }
            return b
        }
        /** A brother is never a twin: at least [n] of the steps that could go either way are different. */
        fun differ(b: BooleanArray, p: DoubleArray, need: Double, n: Int) { val same = p.indices.count { b[it] != p[it] > need }; if (same < n) p.indices.filter { it % 16 != 0 && b[it] == p[it] > need }.sortedBy { abs(p[it] - need) + r.nextDouble() * 0.15 }.take(n - same).forEach { b[it] = !b[it] } }
        val any = drums.any { d -> d.any { it > 0.2 } }; val change = 1 + (loose * 4).roundToInt()
        val kick = roll(drums[0], 0.42, if (any) 2 else 0, 14); if (any) differ(kick, drums[0], 0.42, change)
        val snare = roll(drums[1], 0.5, if (drums[1].any { it > 0.25 }) 2 else 0, 10)
        val hat = roll(drums[2], 0.4, if (any) 4 else 0, 32); if (any) differ(hat, drums[2], 0.4, change)
        val more = BooleanArray(TWO) { !hat[it] && drums[2][it] > 0.12 && r.nextDouble() < 0.7 }

        val low = roll(bass, 0.36, if (bass.any { it > 0.1 }) 2 else 0, 16); if (bass.any { it > 0.1 }) { differ(low, bass, 0.36, change); if (!low[0] && bass[0] > 0.15) low[0] = true }
        val at = low.indices.filter { low[it] }
        val line = at.mapIndexed { i, s -> val room = (at.getOrNull(i + 1) ?: TWO) - s; var up = if (bass[s] > 0.05) bassUp[s] else 0; if (s % 16 != 0 && r.nextDouble() < 0.08 + 0.35 * loose) up = intArrayOf(0, 7, 0, 12, 7)[r.nextInt(5)]; Triple(s, up, bassLen[s].roundToInt().coerceIn(1, room.coerceIn(1, 16))) }

        val on = roll(comp, 0.4, if (comp.any { it > 0.1 }) 2 else 0, 14).also { if (it.none { x -> x }) { it[0] = true; it[16] = true } }
        val c = on.indices.filter { on[it] }; val chordsOn = c.mapIndexed { i, s -> s to min(hold, (c.getOrNull(i + 1) ?: TWO) - s).coerceAtLeast(1) }

        // Same mood and the same pace of change, but its own road through the chords.
        val move = if (loose > 0.7f) intArrayOf(0, 5, 7)[r.nextInt(3)] else 0
        val swaps = 1 + (loose * 2.4f).toInt(); val new = loop.toMutableList(); val blocks = ArrayList<IntRange>(); var i = 0
        while (i < new.size) { var j = i; while (j + 1 < new.size && new[j + 1] == new[i]) j++; blocks += i..j; i = j + 1 }
        val open = if (blocks.size > 1) blocks.drop(1) else listOf(new.size / 2 until new.size)
        // A chord's nearest relatives share two of its three notes.
        for (b in open.shuffled(r).take(swaps)) { val q = new[b.first]; val near = if (q < 12) listOf((q + 9) % 12 + 12, (q + 4) % 12 + 12) else listOf((q + 3) % 12, (q + 8) % 12); val fit = near.filter { inKey(it) && it != new.getOrNull(b.first - 1) }; val to = fit.ifEmpty { near }[r.nextInt(fit.size.coerceAtLeast(1).coerceAtMost(near.size))]; for (k in b) new[k] = to }
        val chords = new.map { (it % 12 + move) % 12 + (if (it >= 12) 12 else 0) }

        // How often and where the tune speaks. Its notes are new.
        val lines = if (sing.none { it > 0.05 }) emptyList() else List(3) {
            val n = (busy * 2 * (1 + (r.nextDouble() - 0.5) * (0.3 + loose))).roundToInt().coerceIn(3, 18)
            val steps = sing.indices.sortedByDescending { sing[it] + r.nextDouble() * (0.18 + 0.5 * loose) }.take(n).sorted()
            steps.mapIndexed { k, s -> s to ((steps.getOrNull(k + 1) ?: TWO) - s).coerceIn(1, 8) }
        }
        return Take(kick, snare, hat, more, push, line, chordsOn, chords, (key + move) % 12, calmDrums, calmBass, lines)
    }
    private fun inKey(q: Int): Boolean { val s = intArrayOf(0, 2, 4, 5, 7, 9, 11); return listOf(q % 12, (q + if (q < 12) 4 else 3) % 12, (q + 7) % 12).all { Math.floorMod(it - key, 12) in s } }

    /** What was learned, in a few words. */
    fun words(): String { val s = (1 until 16 step 2).map { push[it] }.average(); return "${Math.round(60.0 * RATE / beat)} BPM, ${if (minor) "darker" else "brighter"} mood, ${if (s > 0.12) "swung" else if (s < -0.08) "pushing" else "straight"} feel" }

    companion object {
        const val TWO = 32

        /** [hits] and [bass] are the song's drums and bass written down; [tune] is its melody, or empty. */
        internal fun learn(song: Remix.Song, hits: List<Plan.Hit>, bass: List<Note>, tune: List<Note>, stop: () -> Boolean): Kin {
            val step = song.len / 4; val pairs = max(1, song.bars / 2); val dir = song.s.dir; val key = song.s.key
            fun check() { if (stop()) throw CancellationException("Stopped") }
            fun place(at: Double): Int? { val c = ((at - song.first) / step).roundToInt(); return if (c < 0 || c >= pairs * TWO) null else c }
            /** Counts only the bars where the part plays, so a silent intro doesn't thin it out. */
            fun habit(at: List<Double>): DoubleArray { val p = DoubleArray(TWO); val on = at.mapNotNull { place(it) }.distinct(); val used = on.map { it / TWO }.distinct().size.coerceAtLeast(1); for (c in on) p[c % TWO] += 1.0 / used; return p }
            val drums = arrayOf(36, 38, 42).map { m -> habit(hits.filter { it.what == m }.map { it.at }) }.toTypedArray()
            // A snare in one bar is usually in the other, and a loud drum hides the hat that lands with it.
            drums[1].copyOf().let { s -> for (i in 0 until TWO) drums[1][i] = max(s[i], 0.7 * s[(i + 16) % TWO]) }
            drums[2].copyOf().let { h -> fun hides(i: Int) = drums[0][i] > 0.4 || drums[1][i] > 0.4
                for (i in 0 until TWO) if (hides(i) && (i % 4 until TWO step 4).any { !hides(it) && h[it] > 0.3 }) for (w in intArrayOf(2, 4)) drums[2][i] = max(drums[2][i], min(h[(i + w) % TWO], h[(i + TWO - w) % TWO])) }
            val push = feel(File(dir, Stem.DRUMS.fileName), song, BooleanArray(16) { i -> drums.any { d -> d[i] > 0.25 || d[i + 16] > 0.25 } }, stop)

            check(); val half = song.len * 2; val n = song.bars * 2
            val chords = Cover.chords(dir, song.first.toLong(), 0.0, half, n, key, stop)
            // The four bars most of the song agrees on.
            val loop = List(8) { h -> (h until n step 8).map { chords[it] }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: key }
            val major = chords.count { it == key }; val minor = chords.count { it == (key + 9) % 12 + 12 }; val dark = chords.count { it >= 12 } * 2 > chords.size
            val start = chords.take(8).firstOrNull { it == key || it == (key + 9) % 12 + 12 }; val sad = if (abs(major - minor) <= n / 12) (if (start != null) start >= 12 else dark) else minor > major

            val ups = Array(TWO) { ArrayList<Int>() }; val lens = Array(TWO) { ArrayList<Double>() }
            for (b in bass) { val c = place(b.start.toDouble()) ?: continue; val up = Math.floorMod(b.midi - chords[(c / 8).coerceAtMost(n - 1)] % 12, 12); ups[c % TWO] += if (up in intArrayOf(0, 3, 4, 5, 7, 9, 10)) up else 0; lens[c % TWO] += b.len / step }
            val bassUp = IntArray(TWO) { i -> ups[i].groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let { if (it == 3 || it == 4) 0 else it } ?: 0 }
            val bassLen = DoubleArray(TWO) { i -> lens[i].sorted().let { if (it.isEmpty()) 2.0 else it[it.size / 2] } }

            check(); val riff = song.riffs.maxByOrNull { s -> song.level.getValue(s).average() * (if (tune.isNotEmpty() && s == song.riffs.first() && song.riffs.size > 1) 0.5 else 1.0) }
            val struck = riff?.let { strikes(File(dir, it.fileName), song, stop) } ?: emptyList(); val comp = habit(struck)
            val gaps = struck.mapNotNull { place(it) }.zipWithNext { a, b -> b - a }.sorted(); val hold = (gaps.getOrNull(gaps.size / 2) ?: 8).coerceIn(1, 16)

            val sing = habit(tune.map { it.start.toDouble() }); val sung = tune.mapNotNull { place(it.start.toDouble()) }; val busy = if (sung.isEmpty()) 0.0 else sung.size.toDouble() / sung.map { it / 16 }.distinct().size
            // What stays in when the song itself is at its quietest.
            val total = DoubleArray(song.bars) { b -> song.level.values.sumOf { it[b] } }; val quiet = total.indices.sortedBy { total[it] }.filter { total[it] > (total.maxOrNull() ?: 0.0) * 0.08 }.take(max(1, song.bars / 5))
            fun stays(s: Stem): Boolean { val l = song.level.getValue(s); val top = l.sorted()[(l.size * 0.8).toInt().coerceAtMost(l.size - 1)]; return top > 40 && quiet.isNotEmpty() && quiet.map { l[it] }.average() > top * 0.45 }
            // Patterns begin where the chords come home, so a new beat starts on the right foot.
            val home = if (sad) (key + 9) % 12 + 12 else key; val turn = (0 until 8 step 2).firstOrNull { loop[it] == home && loop[(it + 6) % 8] != home } ?: 0; val odd = turn / 2 % 2 * 16
            fun face(x: DoubleArray) = DoubleArray(TWO) { x[(it + odd) % TWO] }
            return Kin(song.len, key, sad, drums.map { face(it) }.toTypedArray(), push, face(habit(bass.map { it.start.toDouble() })), IntArray(TWO) { bassUp[(it + odd) % TWO] }, face(bassLen), face(comp), hold, List(8) { loop[(it + turn) % 8] }, face(sing), busy, stays(Stem.DRUMS), stays(Stem.BASS))
        }

        /** How far each sixteenth sits from the even grid, measured where drums really start. */
        private fun feel(f: File, song: Remix.Song, played: BooleanArray, stop: () -> Boolean): DoubleArray = WavReader(f).use { r ->
            val step = song.len / 4; val hop = 88; val reach = (step * 0.45).toInt(); val n = (reach * 2) / hop; val b = ShortArray(n * hop * 2); val off = Array(16) { ArrayList<Double>() }
            for (bar in 0 until min(song.bars, 90)) {
                if (stop()) throw CancellationException("Stopped")
                val at = arrayOfNulls<Double>(16); val rise = DoubleArray(16)
                for (i in 0 until 16) { if (!played[i]) continue; val from = (song.first + (bar * 16 + i) * step).toLong() - reach; if (from < 0) continue; val g = r.read(from, b, n * hop); val e = DoubleArray(n); var last = 0
                    for (k in 0 until g) { val x = (b[k * 2] + b[k * 2 + 1]) / 2; e[k / hop] += abs(x - last).toDouble(); last = x }
                    var was = e.take(3).average(); var best = 0.0; var bi = -1; for (k in 1 until n) { if (e[k] - was > best) { best = e[k] - was; bi = k }; was = was * 0.6 + e[k] * 0.4 }
                    if (bi > 2 && bi < n - 2 && best > hop * 60 && best > e.average() * 1.2) { at[i] = (bi * hop - reach) / step; rise[i] = best } }
                val strong = rise.maxOrNull()!! * 0.12; val even = (0 until 16 step 2).mapNotNull { i -> at[i]?.takeIf { rise[i] > strong } }.sorted(); if (even.size < 3) continue
                // Against the bar's own even steps, so a slowly drifting band doesn't look like swing.
                val mid = even[even.size / 2]; for (i in 0 until 16) at[i]?.let { if (rise[i] > strong) off[i] += it - mid }
            }
            fun middle(l: List<Double>) = l.sorted()[l.size / 2]
            val odd = (1 until 16 step 2).flatMap { off[it] }; val swing = if (odd.size >= 6) middle(odd) else 0.0
            DoubleArray(16) { i -> val v = if (off[i].size >= max(3, song.bars / 5)) middle(off[i]) else if (i % 2 == 1) swing else 0.0; if (abs(v) < 0.03) 0.0 else v.coerceIn(-0.2, 0.4) }
        }

        /** When an instrument strikes, whatever notes it plays. */
        private fun strikes(f: File, song: Remix.Song, stop: () -> Boolean): List<Double> = WavReader(f).use { r ->
            val step = song.len / 4; val cells = song.bars * 16; val part = max(64, (step / 4).toInt()); val b = ShortArray(part * 2); val e = DoubleArray(cells * 4)
            for (i in e.indices) { if (i % 400 == 0 && stop()) throw CancellationException("Stopped"); val g = r.read((song.first + i * step / 4).toLong().coerceAtLeast(0), b, part); var s = 0.0; var last = 0; for (k in 0 until g) { val x = (b[k * 2] + b[k * 2 + 1]) / 2; s += x.toDouble() * x + 4.0 * (x - last) * (x - last); last = x }; e[i] = sqrt(s / max(1, g)) }
            val typical = e.filter { it > 60 }.sorted().let { if (it.isEmpty()) return emptyList() else it[it.size / 2] }; val out = ArrayList<Double>()
            for (c in 0 until cells) { val before = if (c == 0) 0.0 else (e[c * 4 - 1] + e[max(0, c * 4 - 2)]) / 2; val after = max(e[c * 4], e[c * 4 + 1]); if (after > typical * 0.5 && after > before * 1.3) out += song.first + c * step }
            out
        }
    }
}
