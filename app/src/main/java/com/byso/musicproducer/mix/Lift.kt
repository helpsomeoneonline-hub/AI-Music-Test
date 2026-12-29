package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** One recorded note. [midi] is its exact pitch, so it can be played in tune at any other. [hz] is the recording's rate. */
class Tone(val midi: Double, val pcm: FloatArray, val hz: Int)

/** An instrument that can play any tune. [clean] is false when its notes had to be picked out of chords. */
class Instrument(val tones: List<Tone>, val clean: Boolean) {
    /** The middle of the notes it was heard playing. */
    val home get() = tones.map { it.midi }.sorted().let { it[it.size / 2] }
}

/** Takes an instrument out of a split song: finds single notes it plays and keeps the best recording of each. */
object Lift {
    private const val LONG = RATE * 3
    private class Found(val midi: Double, val pcm: FloatArray, val score: Double)

    /** Null when the instrument is missing or never plays a note clearly enough to reuse. */
    fun notes(f: File, bass: Boolean, stop: () -> Boolean = { false }): Instrument? = WavReader(f).use { r ->
        val part = RATE * 6; val n = (r.frames / part).toInt() + 1
        val b = ShortArray(part * 2)
        // The loudest stretches are enough, and keep long songs quick.
        val loud = (0 until n).map { c -> var e = 0.0; for (k in 0 until 24) { val g = r.read(c.toLong() * part + k * part / 24, b, 512); for (i in 0 until g * 2) e += b[i].toDouble() * b[i] }; c to sqrt(e / (24 * 1024)) }
            .filter { it.second > 60 }.sortedByDescending { it.second }.take(14).map { it.first }
        if (loud.isEmpty()) return null
        val good = ArrayList<Found>()
        fun mono(c: Int): FloatArray { val g = r.read(c.toLong() * part, b, part); return FloatArray(g) { (b[it * 2] + b[it * 2 + 1]) / 65536f } }
        for (c in loud) { if (stop()) throw CancellationException("Stopped"); val x = mono(c); good += single(x, bass) }
        var clean = true
        if (good.map { it.midi.roundToInt() }.distinct().size < 3 && !bass) {
            // It plays chords. Pull single notes out of them instead.
            val more = ArrayList<Found>()
            for (c in loud.take(8)) { if (stop()) throw CancellationException("Stopped"); more += fromChords(mono(c)) }
            if (more.size > good.size) { if (good.isEmpty()) clean = false; good += more.map { Found(it.midi, it.pcm, it.score * 0.5) } }
        }
        if (good.isEmpty()) return null
        val best = good.groupBy { it.midi.roundToInt() }.map { (_, l) -> l.maxByOrNull { it.score }!! }.sortedByDescending { it.score }
        val top = best[0].score; val keep = ArrayList<Found>()
        for (t in best) if (keep.size < 9 && t.score > top * 0.25 && keep.none { abs(it.midi - t.midi) < 1.5 }) keep += t
        Instrument(keep.sortedBy { it.midi }.map { Tone(it.midi, even(stretch(it.pcm, it.midi)), RATE) }, clean)
    }

    /** Notes played one at a time. */
    private fun single(x: FloatArray, bass: Boolean): List<Found> {
        // Reading a bass at double speed puts its low notes where the note finder listens.
        val by = if (bass) 2 else 1
        val s = ShortArray(x.size / by) { i -> var v = 0f; for (k in 0 until by) v += x[i * by + k]; (v / by * 32000).toInt().coerceIn(-32000, 32000).toShort() }
        return Hum.notes(s).mapNotNull { n ->
            val at = start(x, n.start * by); val end = min(x.size, (n.start + n.len) * by); val len = min(end - at, RATE * 2)
            if (len < RATE * 0.13) return@mapNotNull null
            val midi = n.midi - (if (bass) 12 else 0)
            val exact = tune(x, at + len / 3, midi.toDouble()) ?: return@mapNotNull null
            val pure = purity(x, at + min(len / 4, 3000), exact); if (pure < 0.72) return@mapNotNull null
            Found(exact, x.copyOfRange(at, at + len), pure * pure * min(1.0, len / (RATE * 0.7)) * (0.5 + min(0.5, attack(x, at))))
        }
    }

    /** The exact moment a note begins, close to [near]. */
    private fun start(x: FloatArray, near: Int): Int {
        val a = max(0, near - 2400); val z = min(x.size - 1, near + 2000); val w = 96; var was = 0f; var best = 0f; var at = max(0, near)
        var i = a; while (i + w < z) { var e = 0f; for (k in i until i + w) e += abs(x[k]); if (e - was > best) { best = e - was; at = i }; was = was * 0.6f + e * 0.4f; i += w }
        return max(0, at - 60)
    }
    /** How cleanly a note starts: 1 when it comes out of silence. */
    private fun attack(x: FloatArray, at: Int): Double { var p = 1e-6; var q = 1e-6; for (k in 1..1500) { if (at - k >= 0) p += abs(x[at - k]); if (at + k + 200 < x.size) q += abs(x[at + k + 200]) }; return (1 - p / q).coerceIn(0.0, 1.0) }

    /** Exact pitch near [midi], or null when the wave does not repeat there. */
    private fun tune(x: FloatArray, at: Int, midi: Double): Double? {
        val p = RATE / (440 * 2.0.pow((midi - 69) / 12)); val lo = (p * 0.94).toInt(); val hi = (p * 1.06).toInt() + 1; val w = max(1500, (p * 4).toInt())
        if (at + w + hi + 1 >= x.size || lo < 2) return null
        fun d(l: Int): Double { var s = 0.0; var e = 1e-9; for (i in 0 until w) { val v = x[at + i] - x[at + i + l]; s += v * v; e += x[at + i] * x[at + i] + x[at + i + l] * x[at + i + l] }; return s / e }
        val l = (lo..hi).minByOrNull { d(it) }!!; if (l == lo || l == hi) return null
        val a = d(l - 1); val b = d(l); val c = d(l + 1); if (b > 0.25) return null
        val den = a - 2 * b + c; val off = if (den > 1e-12) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
        return 69 + 12 * ln(RATE / (l + off) / 440) / ln(2.0)
    }

    /** Share of the sound that belongs to this one note. */
    private fun purity(x: FloatArray, at: Int, midi: Double): Double {
        val n = 4096; val f = Cover.Fft(n); val e = min(n, x.size - at); if (e < 2000) return 0.0
        f.re.fill(0f); f.im.fill(0f); for (i in 0 until e) f.re[i] = x[at + i] * f.win[(i.toLong() * n / e).toInt()]
        f.run(); val hz = RATE.toDouble() / n; val f0 = 440 * 2.0.pow((midi - 69) / 12); var own = 0.0; var all = 1e-12
        val wide = max(2.2 * n / e, 2.2)
        for (k in 2 until (6000 / hz).toInt()) { val p = (f.re[k] * f.re[k] + f.im[k] * f.im[k]).toDouble(); val h = (k * hz / f0).roundToLong().coerceAtLeast(1); all += p; if (abs(k - h * f0 / hz) < wide + h * 0.12) own += p }
        // When harmonics sit close together everything looks like a match, so only trust well spaced ones fully.
        return own / all
    }

    /** Single notes picked out of chords, by keeping only the sound at one note's own harmonics. */
    private fun fromChords(x: FloatArray): List<Found> {
        val w = 256; val env = FloatArray(x.size / w) { i -> var e = 0f; for (k in i * w until i * w + w) e += abs(x[k]); e / w }
        if (env.size < 40) return emptyList()
        val typical = env.sorted()[env.size * 3 / 4]
        val hits = (4 until env.size - 60).filter { i -> env[i] > typical * 0.6f && env[i] > env[i - 3] * 1.5f && env[i] >= env[i - 1] }.sortedByDescending { env[it] - env[it - 3] }
        val used = ArrayList<Int>(); for (h in hits) { if (used.none { abs(it - h) < 50 }) used += h; if (used.size == 6) break }
        val n = 8192; val f = Cover.Fft(n); val hz = RATE.toDouble() / n
        return used.mapNotNull { h ->
            val at = max(0, h * w - 200); if (at + n + 2000 >= x.size) return@mapNotNull null
            for (i in 0 until n) { f.re[i] = x[at + 1500 + i] * f.win[i]; f.im[i] = 0f }; f.run()
            val mag = FloatArray(n / 2) { sqrt(f.re[it] * f.re[it] + f.im[it] * f.im[it]) }
            fun near(q: Double): Float { val c = q / hz; var t = 0f; for (k in (c * 0.985).toInt()..(c * 1.015).toInt() + 1) if (k in 1 until n / 2) t = max(t, mag[k]); return t }
            val sal = (50..84).map { m -> val q = 440 * 2.0.pow((m - 69) / 12.0); m to near(q) + 0.6f * near(2 * q) + 0.4f * near(3 * q) + 0.25f * near(4 * q) - 0.6f * near(q / 2) - 0.3f * near(q / 3) }
            val m = sal.maxByOrNull { it.second }!!.first; val q = 440 * 2.0.pow((m - 69) / 12.0)
            val k = ((q / hz * 0.975).toInt()..(q / hz * 1.025).toInt() + 1).maxByOrNull { mag[it] }!!; val a = mag[k - 1]; val b = mag[k]; val c = mag[k + 1]
            if (b < mag.maxOrNull()!! * 0.15f) return@mapNotNull null
            val f0 = (k + (0.5f * (a - c) / (a - 2 * b + c)).coerceIn(-0.5f, 0.5f)) * hz
            val next = (h + 12 until env.size).firstOrNull { env[it] > env[it - 3] * 1.6f && env[it] > typical * 0.6f } ?: env.size
            val len = min(min((next - h) * w, RATE * 3 / 2), x.size - at); if (len < RATE / 5) return@mapNotNull null
            val y = comb(x.copyOfRange(at, at + len), f0); var own = 0.0; var all = 1e-9; for (i in y.indices) { own += y[i] * y[i]; all += x[at + i] * x[at + i] }
            Found(69 + 12 * ln(f0 / 440) / ln(2.0), y, min(1.0, own / all * 2) * min(1.0, len / (RATE * 0.7)))
        }
    }

    private fun comb(x: FloatArray, f0: Double): FloatArray {
        val n = 4096; val hop = n / 4; val f = Cover.Fft(n); val out = FloatArray(x.size); val hz = RATE.toDouble() / n
        val mask = FloatArray(n / 2 + 1) { k -> val h = (k * hz / f0).roundToLong(); if (h < 1 || k * hz > 9000) 0f else { val d = abs(k * hz - h * f0) / (24 + h * f0 * 0.002); if (d < 1) 1f else if (d < 1.8) ((1.8 - d) / 0.8).toFloat() else 0f } }
        var at = -n + hop
        while (at < x.size) {
            for (i in 0 until n) { f.re[i] = (if (at + i in x.indices) x[at + i] else 0f) * f.win[i]; f.im[i] = 0f }
            f.run(); for (k in 0 until n) { val g = mask[min(k, n - k)]; f.re[k] *= g; f.im[k] = -f.im[k] * g }
            f.run(); for (i in 0 until n) if (at + i in x.indices) out[at + i] += f.re[i] * f.win[i] / n / 1.5f
            at += hop
        }
        for (i in 0 until min(200, out.size)) out[i] *= i / 200f
        return out
    }

    /** Carries a short note on for as long as a tune may need it, by repeating its steady part and dying away as it did. */
    private fun stretch(x: FloatArray, midi: Double): FloatArray {
        val p = RATE / (440 * 2.0.pow((midi - 69) / 12)); val fade = min(1500, x.size / 5)
        val z = (x.size * 0.92).toInt(); val body = (((z * 0.5) / p).toInt().coerceAtLeast(1) * p).roundToInt()
        val a = z - body; if (a <= fade || x.size >= LONG) return x
        fun rms(i: Int): Double { var e = 1e-9; for (k in i until min(x.size, i + fade)) e += x[k] * x[k]; return sqrt(e) }
        // Line the repeat up with the wave so it can't click.
        val off = (-(p / 2).toInt()..(p / 2).toInt()).maxByOrNull { o -> var s = 0.0; for (k in 0 until fade step 2) { val i = a - fade + k + o; if (i in x.indices) s += x[i] * x[z - fade + k] }; s }!!
        val from = (a + off).coerceAtLeast(fade); val turn = z - from
        val drop = (rms(z - fade) / rms(max(0, from - fade))).coerceIn(0.15, 0.97)
        val out = FloatArray(LONG); System.arraycopy(x, 0, out, 0, z); var at = z; var g = drop
        while (at < LONG) {
            for (k in 0 until fade) { val i = at - fade + k; if (i < LONG) { val t = k / fade.toFloat(); out[i] = out[i] * (1 - t) + (x[from - fade + k] * g).toFloat() * t } }
            for (k in 0 until turn) { if (at + k >= LONG) break; out[at + k] = (x[from + k] * g).toFloat() }
            at += turn; g *= drop
        }
        return out
    }

    /** Every note at the same strength. */
    private fun even(x: FloatArray): FloatArray {
        var top = 1e-4; val w = 2205; var i = 0; while (i + w <= min(x.size, RATE)) { var e = 0.0; for (k in i until i + w) e += x[k] * x[k]; top = max(top, sqrt(e / w)); i += w / 2 }
        var peak = 1e-4f; for (v in x) peak = max(peak, abs(v)); val g = min(0.19 / top, 0.95 / peak).toFloat(); return FloatArray(x.size) { x[it] * g }
    }

    /** A short rising whoosh that leads into a big moment. */
    internal fun riser(n: Int, seed: Int): FloatArray {
        val r = java.util.Random(seed.toLong()); var a = 0.0; var b = 0.0
        return FloatArray(n) { i -> val t = i / n.toDouble(); val c = 0.02 + 0.5 * t * t; a += c * (r.nextDouble() * 2 - 1 - a); b += c * 0.25 * (a - b); ((a - b) * t * t * 0.9 * min(1.0, (n - i) / 400.0) + 0.05 * t * t * sin(2 * PI * (200 + 500 * t) * i / RATE)).toFloat() }
    }
}
