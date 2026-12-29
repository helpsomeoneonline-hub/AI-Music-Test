package com.byso.musicproducer.mix

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.Base64
import com.byso.musicproducer.audio.Decoder
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.taste.Ai
import com.byso.musicproducer.taste.AiClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max

/** Looks at a video to find out what the music should do. */
object Watch {
    /** On the phone: how much the picture moves, how light it is, and where it cuts. */
    fun read(f: File, frames: Long, stop: () -> Boolean, progress: (Float) -> Unit): Scene {
        val ms = frames * 1000 / RATE; val gap = max(125L, ms / 200); val r = MediaMetadataRetriever(); val out = ArrayList<Scene.Look>(); var last: IntArray? = null
        try {
            r.setDataSource(f.path)
            for (t in 0 until ms step gap) {
                MixStore.stopIf(stop())
                val b = try { r.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 48, 48) } catch (e: RuntimeException) { Diag.problem("Reading the video", e); null } ?: continue
                val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); b.recycle()
                var light = 0L; var change = 0L; val old = last
                for (i in px.indices) for (k in 0..16 step 8) { val v = (px[i] shr k) and 255; light += v; if (old != null && old.size == px.size) change += abs(v - ((old[i] shr k) and 255)) }
                if (old != null) out += Scene.Look(t * RATE / 1000, change / (px.size * 3 * 255f), light / (px.size * 3 * 255f))
                last = px; progress(t.toFloat() / ms)
            }
        } finally { r.release() }
        Diag.note("Video", "Looked at ${out.size} pictures"); return Scene.read(frames, out)
    }

    class Seen(val scene: Scene, val what: String, val style: Cover.Style)

    /** Sends a dozen small pictures to the chosen AI, which says what is happening and how lively each one is. */
    fun ask(f: File, s: Scene, ai: Ai, key: String, client: AiClient = AiClient()): Seen {
        val n = 12; val r = MediaMetadataRetriever(); val pics = ArrayList<String>(); val at = ArrayList<Long>()
        try {
            r.setDataSource(f.path)
            for (i in 0 until n) { val t = s.frames * (2 * i + 1) / (2 * n); val b = r.getScaledFrameAtTime(t * 1_000_000 / RATE, MediaMetadataRetriever.OPTION_CLOSEST, 384, 384) ?: continue
                val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 70, o); b.recycle(); pics += Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP); at += t }
        } finally { r.release() }
        if (pics.size < 4) throw IOException("Android can't read that video")
        val str = JSONObject().put("type", "string")
        val schema = JSONObject().put("type", "object").put("additionalProperties", false).put("required", JSONArray(listOf("what", "energy", "brightness", "style"))).put("properties", JSONObject()
            .put("what", str).put("energy", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer"))).put("brightness", JSONObject().put("type", "integer"))
            .put("style", JSONObject().put("type", "string").put("enum", JSONArray(Cover.Style.entries.map { it.name }))))
        val a = client.ask(ai, key, "You plan background music for short videos.", "These ${pics.size} pictures are from one video, in order, evenly spaced over ${s.frames / RATE} seconds. " +
            "what: one plain sentence, at most 20 words, on what happens and where it peaks. energy: exactly ${pics.size} whole numbers from 0 (calm) to 100 (most exciting), one per picture, saying how much the music should lift there because of what is happening, using the full range. " +
            "brightness: 0 for a dark or serious mood, 100 for a happy one. style: the best fitting style.", schema, null, pics)
        return merge(s, a.json, at)
    }

    internal fun merge(s: Scene, o: JSONObject, at: List<Long>): Seen {
        val e = o.getJSONArray("energy"); val v = List(minOf(e.length(), at.size)) { (e.getDouble(it) / 100).toFloat().coerceIn(0f, 1f) }
        if (v.size < 4) throw IOException("The AI's answer was incomplete. Try again.")
        val c = FloatArray(s.curve.size) { i -> val t = i * Scene.STEP.toLong(); val k = v.indices.lastOrNull { at[it] <= t } ?: -1
            val y = if (k < 0) v[0] else if (k >= v.size - 1) v.last() else v[k] + (v[k + 1] - v[k]) * ((t - at[k]).toFloat() / (at[k + 1] - at[k]))
            // The AI knows what matters; the phone knows exactly when.
            y * 0.6f + s.curve[i] * 0.4f }
        val lo = c.minOrNull()!!; val hi = c.maxOrNull()!!; if (hi - lo > 0.15f) for (i in c.indices) c[i] = (c[i] - lo) / (hi - lo)
        return Seen(Scene(s.frames, c, s.cues, Scene.peak(c, s.cues, s.frames), (o.getInt("brightness") / 100f).coerceIn(0f, 1f), s.busy), o.getString("what").take(220), Cover.Style.entries.firstOrNull { it.name == o.getString("style") } ?: Cover.Style.AFRO)
    }

    /** The video's own sound. Returns how far in it starts, or null when it is silent. */
    fun sound(f: File, to: File, stop: () -> Boolean): Long? {
        val x = MediaExtractor()
        val at = try { x.setDataSource(f.path); (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }?.let { x.selectTrack(it); x.sampleTime.coerceAtLeast(0) * RATE / 1_000_000 } } finally { x.release() } ?: return null
        to.parentFile!!.mkdirs(); Decoder.toWav(f, to, stop); return at
    }
}
