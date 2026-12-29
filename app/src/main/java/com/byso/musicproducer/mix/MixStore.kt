package com.byso.musicproducer.mix

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.Measure
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/** The app's working files: the video, the played parts, and what is known about each song. */
@SuppressLint("StaticFieldLeak") // application context only
object MixStore {
    private lateinit var app: Context
    fun init(c: Context) { app = c.applicationContext }
    fun context() = app
    fun temp(name: String) = File(app.cacheDir, "export_$name")
    fun stopIf(b: Boolean) { if (b) throw CancellationException("Stopped") }

    private val videos get() = File(app.filesDir, "video").apply { mkdirs() }
    private val parts get() = File(app.filesDir, "parts").apply { mkdirs() }
    private val saved get() = File(app.filesDir, "project.json")
    fun video(name: String) = File(videos, name)
    fun part(id: String) = File(parts, id)
    /** Where the mixing engine looks for the sound of a part. */
    fun sound(id: String) = File(part(id), Stem.OTHER.fileName)

    fun load(): JSONObject? = runCatching { JSONObject(saved.readText()) }.getOrNull()
    @Synchronized fun save(o: JSONObject) { val t = File(saved.path + ".tmp"); t.writeText(o.toString()); if (!t.renameTo(saved)) throw IOException("Could not save your music") }
    fun partIds() = parts.list().orEmpty().toList()
    fun tidy(keepParts: Set<String>, keepVideo: String?) {
        parts.listFiles().orEmpty().filter { it.name !in keepParts }.forEach { it.deleteRecursively() }
        videos.listFiles().orEmpty().filter { it.name != keepVideo }.forEach { it.delete() }
    }

    fun frames(f: File): Long {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            if (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == null) throw IOException("There is no picture in that file")
            val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: throw IOException("Could not read how long that video is")
            if (ms < 3000) throw IOException("That video is too short. Use one of at least 3 seconds.")
            if (ms > 600_000) throw IOException("That video is over 10 minutes. Use a shorter one.")
            ms * RATE / 1000
        } catch (e: RuntimeException) { throw IOException("Android can't read that video") } finally { r.release() }
    }

    /** Copies the video in, so it keeps working if the original is moved. Returns its new name. */
    fun addVideo(uri: Uri, stop: () -> Boolean): String {
        val n = "video_${System.currentTimeMillis()}"; val f = video("$n.part")
        try {
            (app.contentResolver.openInputStream(uri) ?: throw IOException("Could not open that video")).use { i -> f.outputStream().use { o ->
                val b = ByteArray(128 * 1024); while (true) { stopIf(stop()); val k = i.read(b); if (k < 0) break; o.write(b, 0, k) }
            } }
            frames(f)
            if (!f.renameTo(video(n))) throw IOException("Could not finish copying the video")
            return n
        } catch (e: Exception) { f.delete(); throw e }
    }

    /** A split song's beat and key, worked out once and kept beside it. */
    fun source(song: String, stop: () -> Boolean): Remix.Source {
        val f = File(Library.dir(song), "beat.json")
        val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: Measure.song(Library.decoded(song, stop), null, emptyList(), stop).also { f.writeText(it.toString()) }
        val bpm = o.optDouble("tempo_bpm").takeIf { !it.isNaN() && it > 0 }; val d = Library.stemsDir(song)
        // Drums give the clearest beat; without them, listen to everything else in turn.
        val beat = bpm?.let { b -> listOf(Stem.DRUMS, Stem.BASS, Stem.PIANO, Stem.GUITAR, Stem.OTHER).firstNotNullOfOrNull { Beat.find(File(d, it.fileName), b) } }
        return Remix.Source(d, beat ?: Beat(60.0 * RATE / (bpm ?: 100.0), 0.0), Remix.keyOf(o.getString("likely_key")))
    }

    /** Which instruments can really be heard in a split song. */
    fun heard(song: String): Set<Stem> {
        val f = File(Library.stemsDir(song), "heard"); runCatching { f.readText() }.getOrNull()?.let { t -> return t.split(',').mapNotNull { n -> Stem.entries.firstOrNull { it.name == n } }.toSet() }
        val b = ShortArray(2048)
        val l = Stem.entries.filter { it != Stem.VOCALS }.filter { s -> WavReader(File(Library.stemsDir(song), s.fileName)).use { r ->
            (0 until 160).count { k -> val g = r.read(r.frames * k / 160, b, 1024); var e = 0.0; for (i in 0 until g * 2) e += b[i].toDouble() * b[i]; g > 0 && Math.sqrt(e / (g * 2)) > 150 } > 12
        } }.toSet()
        f.writeText(l.joinToString(",") { it.name }); return l
    }
}
