package com.byso.musicproducer

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.mix.Band
import com.byso.musicproducer.mix.Beat
import com.byso.musicproducer.mix.Compose
import com.byso.musicproducer.mix.Cover
import com.byso.musicproducer.mix.Hum
import com.byso.musicproducer.mix.Lift
import com.byso.musicproducer.mix.Note
import com.byso.musicproducer.mix.Perform
import com.byso.musicproducer.mix.Remix
import com.byso.musicproducer.mix.Role
import com.byso.musicproducer.mix.Scene
import com.byso.musicproducer.split.Stem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/** Real recorded instruments playing known notes, so every result can be checked note by note. */
class TuneTest {
    private val band = Band(File("src/main/assets/band.bin").inputStream()); private val dir = createTempDirectory("tune").toFile()
    private class N(val s: String, val m: Int, val at: Double, val len: Double, val g: Double)
    private val melody = listOf(listOf(Triple(0, 67, 4), Triple(4, 71, 2), Triple(6, 74, 6), Triple(12, 71, 3)), listOf(Triple(0, 69, 4), Triple(4, 66, 4), Triple(8, 69, 6)), listOf(Triple(2, 67, 2), Triple(4, 71, 4), Triple(8, 76, 4), Triple(12, 74, 4)), listOf(Triple(0, 72, 6), Triple(8, 71, 2), Triple(10, 69, 4)))

    private fun stem(d: File, st: Stem, n: Int, l: List<N>) {
        val x = FloatArray(n)
        for (q in l) { val t = if (q.s == "kit") band.drum(q.m) else band.of(q.s).minByOrNull { abs(it.midi - q.m) }!!; val r = (if (q.s == "kit") 1.0 else 2.0.pow((q.m - t.midi) / 12.0)) * Band.HZ / RATE
            for (i in 0 until (q.len + 3000).toInt()) { val p = i * r; val j = p.toInt(); if (j + 1 >= t.pcm.size) break; val o = q.at.toInt() + i; if (o in 0 until n) x[o] += t.pcm[j] * q.g.toFloat() * min(1.0, (q.len + 3000 - i) / 3000).toFloat() } }
        WavWriter(File(d, st.fileName)).use { w -> val b = ShortArray(n * 2) { (tanh(x[it / 2]) * 30000).toInt().toShort() }; w.write(b, b.size) }
    }
    private fun song(name: String, bpm: Double, lead: String): Pair<Remix.Source, List<Note>> {
        val d = File(dir, name).apply { mkdirs() }; val beat = 60 * RATE / bpm; val s = beat / 4; val at = 2500.0; val bars = 12; val n = (at + bars * 4 * beat).toInt(); val chords = intArrayOf(7, 2, 16, 0)
        val t = (0 until bars).flatMap { b -> melody[b % 4].map { (i, m, l) -> N(lead, m, at + (b * 16 + i) * s, l * s, 0.8) } }
        val c = (0 until bars).flatMap { b -> val q = chords[b % 4]; (0..3).flatMap { k -> listOf(0, if (q >= 12) 3 else 4, 7).map { i -> N("piano", 55 + (q % 12 + i + 5) % 12, at + (b * 4 + k) * beat, beat * 0.9, 0.35) } } }
        val ba = (0 until bars).map { b -> val r = chords[b % 4] % 12; N("bass", (if (r < 4) 36 else 24) + r, at + b * 4 * beat, 3.6 * beat, 0.9) }
        val dr = (0 until bars * 16).flatMap { k -> listOfNotNull(if (k % 8 == 0) N("kit", 36, at + k * s, 9e3, 1.6) else null, if (k % 8 == 4) N("kit", 38, at + k * s, 9e3, 0.8) else null, if (k % 2 == 0) N("kit", 42, at + k * s, 4e3, 1.0) else null) }
        for (st in Stem.entries) stem(d, st, n, when (st) { Stem.GUITAR -> t; Stem.PIANO -> c; Stem.BASS -> ba; Stem.DRUMS -> dr; else -> emptyList() })
        return Remix.Source(d, Beat.find(File(d, "drums.wav"), bpm + 0.1)!!, 7) to t.map { Note(it.m, it.at.toInt(), it.len.toInt()) }
    }
    private fun scene(secs: Int): Scene { val r = java.util.Random(2); return Scene.read(secs.toLong() * RATE, (0 until secs * 8).map { i -> val t = i / 8.0; Scene.Look((t * RATE).toLong(), (if (t > secs * 0.7) 0.09f else 0.015f) + r.nextFloat() * 0.01f + (if (i == (secs * 0.7 * 8).toInt()) 0.35f else 0f), 0.6f) }) }
    private fun heard(want: List<Note>, f: File): Double { val x = WavReader(f).use { r -> val b = ShortArray(r.frames.toInt() * 2); r.read(0, b, r.frames.toInt()); ShortArray(b.size / 2) { ((b[it * 2] + b[it * 2 + 1]) / 2).toShort() } }; val h = Hum.notes(x); return want.count { q -> h.any { abs(it.start - q.start) < RATE * 0.12 && Math.floorMod(it.midi - q.midi, 12) == 0 } } / want.size.toDouble() }
    private fun loud(f: File, a: Double, z: Double): Double = WavReader(f).use { r -> val n = ((z - a) * RATE).toInt(); val b = ShortArray(n * 2); r.read((a * RATE).toLong(), b, n); sqrt(b.sumOf { it.toDouble() * it } / b.size) }

    @Test fun liftedInstrumentsAreInTune() {
        val (s, _) = song("a", 92.0, "guitar")
        val g = Lift.notes(File(s.dir, "guitar.wav"), false)!!; assertTrue(g.clean); assertTrue("${g.tones.map { it.midi }}", g.tones.size >= 4 && g.tones.all { abs(it.midi - it.midi.roundToInt()) < 0.12 && it.midi.roundToInt() in listOf(66, 67, 69, 71, 72, 74, 76) })
        val b = Lift.notes(File(s.dir, "bass.wav"), true)!!; assertTrue("${b.tones.map { it.midi }}", b.tones.all { it.midi.roundToInt() in listOf(28, 31, 36, 38) })
        // Out of chords, each note must still be one that was really played.
        val p = Lift.notes(File(s.dir, "piano.wav"), false); assertNotNull(p); assertTrue("${p!!.tones.map { it.midi }}", p.tones.all { it.midi.roundToInt() % 12 in listOf(7, 11, 2, 6, 9, 4, 0) })
        assertEquals(null, Lift.notes(File(s.dir, "other.wav"), false))
    }

    @Test fun newTuneRisesWithTheVideoAndUsesTheSongsInstruments() {
        val (s, _) = song("b", 96.0, "guitar"); val sc = scene(24); assertTrue("peak ${sc.peak}", abs(sc.peak / RATE.toDouble() - 16.8) < 0.5)
        val lift = Lift.notes(File(s.dir, "guitar.wav"), false)!!; val loaded = Remix.load(s, s.beat.length) { false }; val kin = Compose.relate(s)
        for (style in listOf<Cover.Style?>(null) + Cover.Style.entries) {
            val p = Compose.invent(sc, style, if (style == null) kin else null, 0.25f, 7); val t = File(dir, "t.wav"); val d = File(dir, "d.wav")
            Perform.play(p, Role.TUNE, Perform.Lifted(lift), band, 0.7f, t); assertTrue("$style tune ${heard(p.tune, t)}", heard(p.tune, t) > 0.85)
            Perform.play(p, Role.DRUMS, if (style == null) Perform.kit(loaded)!! else Perform.Own("kit"), band, 0.7f, d); assertTrue("$style rise", loud(d, 18.0, 23.0) > 1.7 * loud(d, 3.0, 13.0))
            assertEquals(0.0, ((sc.peak - p.grid) / p.bar).let { abs(it - it.roundToInt()) }, 0.01)
            for (r in Role.entries) { val f = File(dir, "r.wav"); Perform.play(p, r, Perform.Own(com.byso.musicproducer.TuneTest.OWN.getValue(r)), band, 0.7f, f); assertEquals(sc.frames, WavReader(f).use { it.frames }); assertTrue("$style $r is silent", loud(f, 17.0, 23.0) > 40) }
        }
        val a = Compose.invent(sc, null, kin, 0.25f, 1); val b = Compose.invent(sc, null, kin, 0.25f, 2); assertTrue(a.tune != b.tune)
    }

    /** A swung, syncopated groove: the new beat must share its habits and never be the same beat. */
    @Test fun aBrotherOfTheReference() {
        val beat = 60 * RATE / 92.0; val s = beat / 4; val bars = 16; val n = (3000 + bars * 4 * beat).toInt(); val d = File(dir, "ref").apply { mkdirs() }; val kick = setOf(0, 3, 10, 16, 19, 26); val low = setOf(0, 3, 10, 16, 19, 26); val roots = intArrayOf(9, 5, 0, 7)
        val dr = ArrayList<N>(); val ba = ArrayList<N>(); val ch = ArrayList<N>()
        for (c in 0 until bars * 16) { val j = c % 32; val at = 3000 + (c + (if (c % 2 == 1) 0.28 else 0.0)) * s; val r = roots[c / 16 % 4]; if (j in kick) dr += N("kit", 36, at, 9e3, 1.6); if (j % 8 == 4) dr += N("kit", 38, at, 9e3, 0.8); if (j % 2 == 0 || j == 15) dr += N("kit", 42, at, 4e3, 1.0)
            if (j in low) ba += N("bass", (if (r < 4) 36 else 24) + r, at, s * 3, 0.9); if (j % 4 == 2) for (k in listOf(0, if (r == 9) 3 else 4, 7)) ch += N("piano", 55 + (r + k + 5) % 12, at, s, 0.35) }
        for (st in Stem.entries) stem(d, st, n, when (st) { Stem.DRUMS -> dr; Stem.BASS -> ba; Stem.PIANO -> ch; else -> emptyList() })
        val k = Compose.relate(Remix.Source(d, Beat.find(File(d, "drums.wav"), 92.1)!!, 0)); assertTrue(k.words(), k.words().startsWith("92 BPM") && k.words().contains("swung")); assertTrue(k.push.joinToString(), abs(k.push[3] - 0.28) < 0.06 && abs(k.push[4]) < 0.05)
        fun steps(p: com.byso.musicproducer.mix.Plan, l: List<Double>) = l.map { (((it - p.grid) / p.step).let { x -> kotlin.math.floor(x + 0.4) }).toInt() }.map { Math.floorMod(it, 32) }.toSet()
        val sc = scene(24); val seen = HashSet<Any>(); var close = 0.0; var far = 0.0
        for (seed in 1..12) for (loose in listOf(0f, 1f)) { val p = Compose.invent(sc, null, k, loose, seed); val b = steps(p, p.bass.filter { p.levelAt(it.at) == 2 }.map { it.at }); val like = (b intersect low).size / (b union low).size.toDouble(); if (loose == 0f) { close += like / 12; assertTrue(abs(p.beat / beat - 1) < 0.02); assertTrue("the same beat", seen.add(p.drums.filter { it.what > 0 }.map { it.what to it.at.toInt() })); assertTrue("the same chords", p.chords.take(8) != k.loop) } else far += like / 12 }
        assertTrue("close $close far $far", close > 0.6 && close > far + 0.1)
    }

    @Test fun keptTuneStaysTheSameOnAnotherInstrument() {
        for (lead in listOf("guitar", "trumpet")) {
            val (s, truth) = song(lead, 100.0, lead); val h = Compose.listen(s); assertEquals(Stem.GUITAR, h.tuneStem)
            // Shorter than the tune, longer than the tune, and no video at all.
            for (sc in listOf(scene(16), scene(40), null)) {
                val p = Compose.keep(h, sc, Cover.Style.AFRO, 1); val want = truth.flatMap { n -> p.kept!!.pieces.filter { n.start >= it.first && n.start < it.first + it.third - 3000 }.map { n.copy(start = (n.start - it.first + it.second).toInt()) } }
                val right = want.count { a -> p.tune.any { abs(it.start - a.start) < RATE * 0.09 && Math.floorMod(it.midi - a.midi, 12) == 0 } }; assertTrue("$lead $right of ${want.size}", right >= want.size * 0.93)
                val f = File(dir, "k.wav"); Perform.play(p, Role.TUNE, Perform.Own("violin"), band, 0.7f, f); assertTrue(heard(p.tune, f) > 0.85); assertEquals(sc?.frames ?: h.all, WavReader(f).use { it.frames })
                for (r in listOf(Role.TUNE, Role.CHORDS, Role.BASS, Role.DRUMS)) { Perform.play(p, r, Perform.Same, band, 0.7f, f); assertEquals(p.frames, WavReader(f).use { it.frames }) }
            }
        }
    }
    companion object { val OWN = mapOf(Role.TUNE to "steelpan", Role.ALONG to "flute", Role.CHORDS to "epiano", Role.LONG to "strings", Role.BASS to "bass", Role.DRUMS to "kit", Role.SHAKE to "shaker") }
}
