package com.byso.musicproducer

import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.mix.Band
import com.byso.musicproducer.mix.MixStore
import com.byso.musicproducer.mix.Project
import com.byso.musicproducer.mix.Role
import com.byso.musicproducer.mix.Scene
import com.byso.musicproducer.mix.Watch
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.Ai
import com.byso.musicproducer.taste.AiClient
import com.byso.musicproducer.ui.MainActivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/** The whole screen by touch: a real video, real splitting, and songs with known notes. */
class MusicTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext

    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(500); val b = inst.uiAutomation.takeScreenshot() ?: return
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.let { File(it, "$name.jpg") }.outputStream().use { Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 540, 540 * b.height / b.width, true).compress(Bitmap.CompressFormat.JPEG, 78, it) }
    }
    private fun any(d: String) = rule.onAllNodes(hasContentDescription(d, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun text(t: String) = rule.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun until(what: String, ms: Long = 20_000, f: () -> Boolean) = try { rule.waitUntil(ms) { f() } } catch (e: Throwable) { shot("fail"); throw AssertionError("Waited for: $what", e) }
    private fun find(d: String) = rule.onAllNodes(hasContentDescription(d)).onFirst()
    private fun press(d: String) { until(d) { any(d) }; runCatching { find(d).performScrollTo() }; find(d).performTouchInput { down(center); advanceEventTime(60); up() }; rule.waitForIdle() }
    private fun open(role: String) { until(role) { any("$role: ") }; val n = rule.onAllNodes(hasContentDescription("$role: ", substring = true)).onFirst(); n.performScrollTo(); n.performTouchInput { down(center); advanceEventTime(60); up() }; rule.waitForIdle() }
    /** The saved work, once nothing is still being made. */
    private fun now(ms: Long = 120_000): Project {
        val f = File(ctx.filesDir, "project.json"); var was = ""; val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { rule.waitForIdle(); Thread.sleep(700); if (text("...")) { was = ""; continue }; val t = if (f.exists()) f.readText() else ""; if (t == was && t != "") break; was = t }
        assertTrue("an error is showing", !text("Something went wrong").also { if (it) shot("fail") }); return Project.from(JSONObject(f.readText()))
    }

    private val band by lazy { Band(ctx.assets.open("band.bin")) }
    /** Guitar tune, piano chords, bass and drums. */
    private fun parts(secs: Int, lead: String): Map<Stem, FloatArray> {
        val beat = RATE * 0.6; val s = beat / 4; val n = secs * RATE; val out = listOf(Stem.GUITAR, Stem.PIANO, Stem.BASS, Stem.DRUMS).associateWith { FloatArray(n) }; val chords = intArrayOf(7, 2, 16, 0)
        fun put(st: Stem, sound: String, m: Int, at: Double, len: Double, g: Float) { val t = if (sound == "kit") band.drum(m) else band.of(sound).minByOrNull { abs(it.midi - m) }!!; val r = (if (sound == "kit") 1.0 else 2.0.pow((m - t.midi) / 12.0)) * Band.HZ / RATE; val x = out.getValue(st)
            for (i in 0 until (len + 3000).toInt()) { val j = (i * r).toInt(); val o = at.toInt() + i; if (j >= t.pcm.size || o >= n) break; x[o] += t.pcm[j] * g * min(1.0, (len + 3000 - i) / 3000).toFloat() } }
        val tune = listOf(listOf(0 to 67, 4 to 71, 6 to 74, 12 to 71), listOf(0 to 69, 4 to 66, 8 to 69), listOf(2 to 67, 4 to 71, 8 to 76, 12 to 74), listOf(0 to 72, 8 to 71, 10 to 69))
        for (b in 0 until (n / (beat * 4)).toInt()) { val t = b * beat * 4; val q = chords[b % 4]; val r = q % 12
            tune[b % 4].forEach { (i, m) -> put(Stem.GUITAR, lead, m, t + i * s, s * 3.6, 0.8f) }; for (k in 0..3) for (i in listOf(0, if (q > 11) 3 else 4, 7)) put(Stem.PIANO, "piano", 55 + (r + i + 5) % 12, t + k * beat, beat * 0.9, 0.3f)
            put(Stem.BASS, "bass", (if (r < 4) 36 else 24) + r, t, beat * 3.5, 0.9f); for (k in 0 until 16) { if (k % 8 == 0) put(Stem.DRUMS, "kit", 36, t + k * s, 9e3, 1.6f); if (k % 8 == 4) put(Stem.DRUMS, "kit", 38, t + k * s, 9e3, 0.8f); if (k % 2 == 0) put(Stem.DRUMS, "kit", 42, t + k * s, 4e3, 1f) } }
        return out
    }
    private fun wav(f: File, x: FloatArray) = f.also { WavWriter(it).use { w -> val b = ShortArray(x.size * 2) { i -> (tanh(x[i / 2]) * 28000).toInt().toShort() }; w.write(b, b.size) } }
    private fun split(name: String, secs: Int, lead: String): String { val p = parts(secs, lead); return Library.addRendered(name, p.mapValues { (s, x) -> wav(File(ctx.cacheDir, "t-$name-${s.name}.pcm"), x) }, secs.toLong() * RATE).id }
    private fun video(): Project {
        val f = File(ctx.cacheDir, "v.mp4"); inst.context.assets.open("calm_wild_calm.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        val n = MixStore.addVideo(Uri.fromFile(f)) { false }; val fr = MixStore.frames(MixStore.video(n)); val s = Watch.read(MixStore.video(n), fr, { false }) {}
        println("SCENE ${Scene.words(s)} ${s.curve.joinToString(" ") { "%.1f".format(it) }}")
        // Still for 6 seconds, wild for 5, still again.
        assertTrue("wild ${s.mean(7L * RATE, 10L * RATE)} calm ${s.mean(RATE.toLong(), 4L * RATE)}", s.mean(7L * RATE, 10L * RATE) > s.mean(RATE.toLong(), 4L * RATE) + 0.4f); assertTrue("peak ${s.peak / RATE.toDouble()}", abs(s.peak / RATE.toDouble() - 6) < 1.2)
        return Project(video = n, frames = fr, scene = s)
    }

    @Test fun everything() {
        val a = split("Sunset Road", 24, "guitar"); val b = split("Island Night", 24, "steelpan"); MixStore.save(video().copy(likes = listOf(a, b)).json())
        ActivityScenario.launch(MainActivity::class.java); until("the songs") { any("Guitar from Sunset Road") }; shot("01-ready")

        // A new tune with instruments from the songs.
        press("Make the music"); until("music", 180_000) { any("Play") }; var p = now(); shot("02-made")
        assertTrue(p.made && p.layers.size == 4 && p.layers.all { MixStore.sound(it.part).exists() }); assertTrue("${p.layers}", p.layers.first { it.role == Role.TUNE }.sound.startsWith("song:")); assertTrue(p.layers.first { it.role == Role.DRUMS }.sound.startsWith("song:$a:"))
        press("Play"); until("playing") { any("Pause") }; until("the clock to move") { !text("0:00 /") }; shot("03-playing"); press("Pause")

        // It goes round by itself: past the end and playing again without a touch.
        press("Highs and lows"); find("Highs and lows").performTouchInput { down(Offset(width * 0.93f, height / 2f)); up() }; press("Play"); until("the start again", 30_000) { text("0:01 /") }; assertTrue("it stopped", any("Pause")); press("Pause")
        // Another song as the reference: its drums and bass take over.
        press("Reference: Island Night"); press("Make the music"); p = now(); assertEquals(b, p.reference); assertTrue("${p.layers}", p.layers.first { it.role == Role.DRUMS }.sound.startsWith("song:$b:")); shot("03-reference")
        find("How close to the reference").performScrollTo(); shot("03-slider"); find("How close to the reference").performTouchInput { down(Offset(width * 0.27f, height / 2f)); for (i in 1..12) { advanceEventTime(20); moveTo(Offset(width * (0.27f + 0.06f * i), height / 2f)) }; up() }; val was = p.layers.map { it.part }; p = now(); shot("03-slid"); assertTrue("${p.loose}", p.loose > 0.8f); assertTrue(p.layers.none { it.part in was })

        // Change one instrument: only that one is played again.
        open("Tune"); shot("04-change"); press("Steelpan"); val q = now(); assertEquals("own:steelpan", q.layers[0].sound); assertNotEquals(p.layers[0].part, q.layers[0].part); assertEquals(p.layers.drop(1), q.layers.drop(1))
        press("Undo"); assertEquals(p.layers, now().layers); open("Tune")
        // Add, give it a new job, switch it off, remove, undo.
        press("Add an instrument"); shot("05-add"); press("Flute"); p = now(); assertEquals(5, p.layers.size); assertEquals("own:flute", p.layers.last().sound); shot("06-added")
        press("Switch Plays along off"); assertEquals(false, now().layers.last().on); open("Plays along"); press("Job: Long notes"); assertEquals(Role.LONG, now().layers.last().role); press("Remove Long notes"); assertEquals(4, now().layers.size); press("Undo"); assertEquals(5, now().layers.size)
        // A choice of the user's own survives another take.
        press("Make the music"); val n = now(); assertNotEquals(p.seed, n.seed); assertEquals("own:flute", n.layers.last().sound)
        press("Soca"); assertEquals("SOCA", now().style!!.name)
        press("Change highs and lows"); find("Draw the highs and lows").performTouchInput { down(Offset(width * 0.02f, height * 0.05f)); for (i in 1..20) moveTo(Offset(width * i / 21f, height * (0.05f + 0.045f * i))); up() }; shot("07-draw"); press("Use these highs and lows"); p = now(); assertTrue(p.drawn && p.scene!!.curve[3] > 0.7f && p.scene!!.curve.last() < 0.3f)
        find("The video's own sound").performScrollTo(); find("The video's own sound").performClick(); p = now(); assertTrue(p.hear && MixStore.sound(p.sound).length() > 1_000_000); shot("08-sound")

        // Keep a tune.
        press("Keep my tune"); press("Use Sunset Road as my tune"); shot("09-keep"); press("Make the music"); p = now(); assertTrue(p.keep && p.made); assertEquals("same", p.layers.first { it.role == Role.BASS }.sound); shot("10-kept")
        open("Drums"); press("Play with Drums from Island Night"); assertEquals("song:$b:DRUMS", now().layers.first { it.role == Role.DRUMS }.sound)
        press("Save"); shot("11-save"); press("Save the video with the music"); until("saved", 90_000) { text("Saved in") }
        ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE), null, null, null)!!.use { c -> assertTrue(c.moveToFirst()); println("SAVED ${c.getLong(0)}ms ${c.getLong(1)} bytes"); assertTrue(c.getLong(1) > 200_000) }
        val parts = File(ctx.filesDir, "parts").list()!!.size; assertTrue("too many files kept: $parts", parts < 40); shot("12-end")
    }

    /** A plain song file goes through the real splitter by itself, then its instruments are used. */
    @Test fun realSplit() {
        val p = parts(20, "guitar"); val all = FloatArray(20 * RATE) { i -> p.values.sumOf { it[i].toDouble() }.toFloat() * 0.6f }; val f = wav(File(ctx.cacheDir, "Whole song.mus"), all); val s = Library.add(Uri.fromFile(f))
        MixStore.save(video().copy(likes = listOf(s.id)).json()); ActivityScenario.launch(MainActivity::class.java)
        until("the download question") { text("Download the splitter?") }; rule.onAllNodes(hasText("Download")).onFirst().performClick(); until("splitting to begin", 180_000) { any("Stop splitting") }; Thread.sleep(3000); shot("20-splitting"); assertTrue(text("still being split"))
        until("the split", 900_000) { Library.song(s.id)!!.isSplit }; until("instruments") { text("Tap off anything") }; shot("21-split"); println("SPLIT ${Library.song(s.id)!!.splitTookMs}ms heard ${MixStore.heard(s.id)}")
        press("Make the music"); until("music", 180_000) { any("Play") }; val q = now(); println("CAST ${q.layers.map { it.role to it.sound }}"); assertTrue("${q.layers}", q.layers.count { it.sound.startsWith("song:") } >= 2); shot("22-made")
    }

    /** The AI's answer, made up here, moves the highs and lows. No key and no internet are used. */
    @Test fun aiAnswer() {
        val p = video(); val v = MixStore.video(p.video!!)
        for (ai in Ai.entries) { var sent = ""
            val reply = JSONObject().put("what", "A calm start, then a wild spin.").put("energy", org.json.JSONArray(listOf(0, 0, 0, 0, 0, 20, 30, 40, 60, 80, 100, 100))).put("brightness", 20).put("style", "TRAP").toString()
            val a = Watch.ask(v, p.scene!!, ai, "k", AiClient { _, _, _, body -> sent = body!!; 200 to (if (ai == Ai.ASTRA) JSONObject().put("status", "completed").put("output", org.json.JSONArray().put(JSONObject().put("type", "message").put("content", org.json.JSONArray().put(JSONObject().put("type", "output_text").put("text", reply))))) else JSONObject().put("candidates", org.json.JSONArray().put(JSONObject().put("content", JSONObject().put("parts", org.json.JSONArray().put(JSONObject().put("text", reply))))))).toString() })
            assertEquals(12, sent.replace("\\/", "/").split("image/jpeg").size - 1); assertEquals("TRAP", a.style.name); assertTrue(a.scene.mean(12L * RATE, 14L * RATE) > a.scene.mean(0, 4L * RATE) + 0.3f)
        }
    }
}
