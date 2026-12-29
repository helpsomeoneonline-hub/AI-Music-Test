package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What happens in a video, as the music needs it: how lively each quarter second is, where the cuts are,
 * and which moment is the biggest.
 */
class Scene(val frames: Long, val curve: FloatArray, val cues: List<Long>, val peak: Long, val bright: Float, val busy: Float, val own: Boolean = false) {
    fun at(f: Long): Float { val p = (f / STEP.toFloat()).coerceIn(0f, curve.size - 1f); val i = p.toInt(); val b = curve[min(i + 1, curve.size - 1)]; return curve[i] + (b - curve[i]) * (p - i) }
    fun mean(a: Long, b: Long): Float { val i = (a / STEP).toInt().coerceIn(0, curve.size - 1); val j = (b / STEP).toInt().coerceIn(i + 1, max(i + 1, curve.size)); var s = 0f; for (k in i until min(j, curve.size)) s += curve[k]; return s / (min(j, curve.size) - i).coerceAtLeast(1) }

    /** The same video with the highs and lows drawn by hand. */
    fun drawn(c: FloatArray) = Scene(frames, c, cues, peak(c, cues, frames), bright, busy)

    /** One look at the picture. [change] is how different it is from the look before, 0..1. */
    class Look(val at: Long, val change: Float, val light: Float)

    companion object {
        const val STEP = RATE / 4
        private fun size(frames: Long) = (frames / STEP + 1).toInt().coerceAtLeast(2)

        fun read(frames: Long, looks: List<Look>): Scene {
            val n = size(frames); if (looks.size < 4) return plain(frames)
            val sorted = looks.map { it.change }.sorted(); fun at(q: Double) = sorted[((sorted.size - 1) * q).toInt()]
            // A cut changes the whole picture at once: far above the movement on both sides of it.
            val cuts = looks.indices.filter { i -> val c = looks[i].change; val near = listOfNotNull(looks.getOrNull(i - 2), looks.getOrNull(i - 1), looks.getOrNull(i + 1), looks.getOrNull(i + 2)).map { it.change }.sorted(); c > 0.06f && c > near[near.size / 2] * 2.5f + 0.03f }
            val cues = ArrayList<Long>(); for (i in cuts.sortedByDescending { looks[it].change }) if (cues.size < 40 && looks[i].at > RATE / 2 && cues.none { abs(it - looks[i].at) < RATE * 7 / 10 }) cues += looks[i].at
            val cap = max(at(0.9), 0.01f)
            val move = FloatArray(n); val hits = FloatArray(n)
            for (i in 0 until n) { val t = i * STEP.toLong(); val near = looks.filter { abs(it.at - t) < RATE * 6 / 10 }.ifEmpty { listOf(looks.minByOrNull { abs(it.at - t) }!!) }; move[i] = near.map { min(it.change, cap) }.average().toFloat() }
            // Quick cutting feels lively even when each shot is still.
            for (c in cuts) { val k = (looks[c].at / STEP).toInt(); for (i in max(0, k - 6)..min(n - 1, k + 6)) hits[i] += (1 - abs(i - k) / 7f) }
            val rough = smooth(FloatArray(n) { move[it] / cap + min(1.2f, hits[it] * 0.35f) }, 3)
            val s = rough.sorted(); val lo = s[(n * 0.08).toInt()]; val hi = s[((n - 1) * 0.94).toInt()]
            val seen = FloatArray(n) { ((rough[it] - lo) / max(hi - lo, 1e-4f)).coerceIn(0f, 1f) }
            // With steady movement there is nothing to follow, so the music gets a rise and fall of its own.
            val spread = (hi - lo) / max(hi, 1e-4f); val trust = ((spread - 0.12f) / 0.3f).coerceIn(0f, 1f); val arc = story(n)
            val curve = smooth(FloatArray(n) { seen[it] * trust + arc[it] * (1 - trust) }, 2)
            val marks = cues.sorted()
            val busy = ((looks.map { it.change }.average().toFloat() * 9) + marks.size * 1.5f * RATE / frames).coerceIn(0f, 1f)
            return Scene(frames, curve, marks, peak(curve, marks, frames), looks.map { it.light }.average().toFloat(), busy, trust < 0.35f)
        }

        fun plain(frames: Long): Scene { val c = story(size(frames)); return Scene(frames, c, emptyList(), peak(c, emptyList(), frames), 0.55f, 0.4f, true) }

        /** For a whole song with no video: nothing gets quieter or louder than the song itself. */
        fun level(frames: Long, c: FloatArray) = Scene(frames, c, emptyList(), 0, 0.55f, 0.4f, true)

        /** Starts gently, builds, peaks late, then lets go. */
        private fun story(n: Int) = FloatArray(n) { i ->
            val p = listOf(0f to 0.2f, 0.16f to 0.45f, 0.36f to 0.62f, 0.5f to 0.35f, 0.62f to 0.95f, 0.88f to 1f, 1f to 0.3f); val x = i / (n - 1f)
            val k = p.indexOfLast { it.first <= x }.coerceIn(0, p.size - 2); val (a, u) = p[k]; val (b, v) = p[k + 1]; u + (v - u) * (x - a) / (b - a)
        }
        private fun smooth(x: FloatArray, r: Int) = FloatArray(x.size) { i -> var s = 0f; var w = 0f; for (k in -r..r) if (i + k in x.indices) { val g = r + 1f - abs(k); s += x[i + k] * g; w += g }; s / w }

        /** Where the picture goes from calm to lively the most, moved onto a cut when one is close. */
        internal fun peak(c: FloatArray, cues: List<Long>, frames: Long): Long {
            val w = min(8, max(2, c.size / 6)); if (c.size < 6) return frames / 2
            fun avg(a: Int, b: Int): Float { var s = 0f; val i = max(0, a); val j = min(c.size, b); for (k in i until j) s += c[k]; return s / max(1, j - i) }
            val best = (2 until c.size - 2).maxByOrNull { i -> (avg(i, i + w) - avg(i - w, i)) + avg(i, i + w) * 0.6f }!!
            val t = best * STEP.toLong(); return (cues.minByOrNull { abs(it - t) }?.takeIf { abs(it - t) < RATE * 3 / 2 } ?: t).coerceIn(0, frames)
        }
        /** The whole thing in a sentence. */
        fun words(s: Scene): String {
            fun t(f: Long): String { val q = f / RATE; return "%d:%02d".format(q / 60, q % 60) }
            val c = s.cues.size; val pace = if (s.busy < 0.25f) "Calm" else if (s.busy < 0.6f) "Lively" else "Fast"
            return "$pace video" + (if (c > 0) ", $c cut" + (if (c == 1) "" else "s") else "") + ". Biggest moment at ${t(s.peak)}."
        }
    }
}
