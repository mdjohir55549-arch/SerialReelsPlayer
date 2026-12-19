package com.jlb.serialreels

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class VideoEntry(
    val id: Long,
    val name: String,
    val uri: Uri,
    val title: String,
    val desc: String = "",
    val mute: Boolean = false,
    val musicUri: Uri? = null,
    val thumb: File? = null,
    val fav: Boolean = false,
    val deletedAt: Long = 0L
)

class Library(ctx: Context) {
    private val root = File(ctx.filesDir, "library")
    private val vDir = File(root, "videos")
    private val mDir = File(root, "music")
    private val tDir = File(root, "thumbs")
    private val meta = File(root, "library.json")
    private var lastId = 0L

    init {
        vDir.mkdirs()
        mDir.mkdirs()
        tDir.mkdirs()
    }

    @Synchronized
    private fun newId(): Long {
        var id = System.currentTimeMillis()
        if (id <= lastId) id = lastId + 1
        lastId = id
        return id
    }

    private fun extOf(name: String?, fallback: String): String {
        val e = (name ?: "").substringAfterLast('.', "").lowercase()
        return if (e.isNotEmpty() && e.length <= 5 && e.all { it.isLetterOrDigit() }) e else fallback
    }

    private fun toJson(e: VideoEntry, withDel: Boolean): JSONObject {
        val o = JSONObject()
        o.put("id", e.id)
        o.put("video", e.name)
        o.put("title", e.title)
        o.put("desc", e.desc)
        o.put("mute", e.mute)
        o.put("music", e.musicUri?.lastPathSegment ?: "")
        o.put("thumb", e.thumb?.name ?: "")
        o.put("fav", e.fav)
        if (withDel) o.put("del", e.deletedAt)
        return o
    }

    @Synchronized
    private fun readAll(): MutableList<VideoEntry> {
        val out = mutableListOf<VideoEntry>()
        if (!meta.exists()) return out
        try {
            val arr = JSONArray(meta.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val vf = File(vDir, o.getString("video"))
                if (!vf.exists()) continue
                val mName = o.optString("music", "")
                val mf = if (mName.isNotEmpty()) File(mDir, mName) else null
                val tName = o.optString("thumb", "")
                val tf = if (tName.isNotEmpty()) File(tDir, tName) else null
                out.add(
                    VideoEntry(
                        id = o.getLong("id"),
                        name = o.getString("video"),
                        uri = Uri.fromFile(vf),
                        title = o.optString("title", ""),
                        desc = o.optString("desc", ""),
                        mute = o.optBoolean("mute", false),
                        musicUri = if (mf != null && mf.exists()) Uri.fromFile(mf) else null,
                        thumb = if (tf != null && tf.exists()) tf else null,
                        fav = o.optBoolean("fav", false),
                        deletedAt = o.optLong("del", 0L)
                    )
                )
            }
        } catch (e: Exception) {
        }
        return out
    }

    @Synchronized
    private fun saveAll(list: List<VideoEntry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(toJson(e, true))
        }
        val tmp = File(root, "library.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(meta)) {
            meta.writeText(arr.toString())
            tmp.delete()
        }
    }

    @Synchronized
    private fun appendEntry(e: VideoEntry) {
        val list = readAll()
        list.add(e)
        saveAll(list)
    }

    fun load(): MutableList<VideoEntry> {
        return readAll().filter { it.deletedAt == 0L }.toMutableList()
    }

    fun loadTrash(): List<VideoEntry> {
        return readAll().filter { it.deletedAt != 0L }
    }

    private fun copy(resolver: ContentResolver, src: Uri, dst: File) {
        val input = resolver.openInputStream(src) ?: throw IOException("open failed")
        input.use { i ->
            FileOutputStream(dst).use { o ->
                i.copyTo(o)
            }
        }
    }

    private fun makeThumb(video: File, out: File): File? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.absolutePath)
            val bmp = r.getFrameAtTime(500000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0)
            if (bmp != null) {
                val w = 270
                val h = (bmp.height * (w.toFloat() / bmp.width)).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
                FileOutputStream(out).use { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            }
        } catch (e: Exception) {
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
        return if (out.exists()) out else null
    }

    fun addItem(
        resolver: ContentResolver,
        src: Uri,
        displayName: String,
        music: Uri?,
        musicName: String?,
        title: String,
        desc: String,
        mute: Boolean
    ) {
        val id = newId()
        val vFile = File(vDir, "$id.${extOf(displayName, "mp4")}")
        val tFile = File(tDir, "$id.jpg")
        var mFile: File? = null
        try {
            copy(resolver, src, vFile)
            if (music != null) {
                val mf = File(mDir, "${id}_m.${extOf(musicName, "mp3")}")
                mFile = mf
                copy(resolver, music, mf)
            }
            val thumb = makeThumb(vFile, tFile)
            appendEntry(
                VideoEntry(
                    id, vFile.name, Uri.fromFile(vFile), title, desc, mute,
                    mFile?.let { Uri.fromFile(it) }, thumb
                )
            )
        } catch (e: Exception) {
            vFile.delete()
            mFile?.delete()
            tFile.delete()
            throw e
        }
    }

    @Synchronized
    fun updateInfo(id: Long, title: String, desc: String, mute: Boolean) {
        val list = readAll().map {
            if (it.id == id) it.copy(title = title, desc = desc, mute = mute) else it
        }
        saveAll(list)
    }

    @Synchronized
    fun setFav(ids: Collection<Long>, fav: Boolean) {
        val list = readAll().map {
            if (it.id in ids) it.copy(fav = fav) else it
        }
        saveAll(list)
    }

    @Synchronized
    fun trash(ids: Collection<Long>) {
        val now = System.currentTimeMillis()
        val list = readAll().map {
            if (it.id in ids) it.copy(deletedAt = now) else it
        }
        saveAll(list)
    }

    @Synchronized
    fun restore(id: Long) {
        val list = readAll().map {
            if (it.id == id) it.copy(deletedAt = 0L) else it
        }
        saveAll(list)
    }

    private fun removeFiles(e: VideoEntry) {
        File(vDir, e.name).delete()
        e.musicUri?.path?.let { File(it).delete() }
        e.thumb?.delete()
    }

    @Synchronized
    fun deleteForever(ids: Collection<Long>) {
        val list = readAll()
        for (e in list) {
            if (e.id in ids) removeFiles(e)
        }
        saveAll(list.filter { it.id !in ids })
    }

    @Synchronized
    fun emptyTrash() {
        deleteForever(readAll().filter { it.deletedAt != 0L }.map { it.id })
    }

    @Synchronized
    fun purgeOld(days: Int) {
        val limit = System.currentTimeMillis() - days * 86400000L
        val ids = readAll().filter { it.deletedAt != 0L && it.deletedAt < limit }.map { it.id }
        if (ids.isNotEmpty()) deleteForever(ids)
    }

    fun usedBytes(): Long {
        var sum = 0L
        for (d in listOf(vDir, mDir, tDir)) {
            d.listFiles()?.forEach { sum += it.length() }
        }
        return sum
    }

    // ---------- ব্যাকআপ ও রিস্টোর ----------

    private fun copyOut(
        resolver: ContentResolver,
        dest: DocumentFile,
        existing: HashMap<String, DocumentFile>,
        src: File
    ) {
        if (!src.exists()) return
        val ex = existing[src.name]
        if (ex != null && ex.length() == src.length()) return
        ex?.delete()
        val df = dest.createFile("application/octet-stream", src.name)
            ?: throw IOException("create failed")
        val out = resolver.openOutputStream(df.uri) ?: throw IOException("open failed")
        out.use { o ->
            src.inputStream().use { i ->
                i.copyTo(o)
            }
        }
        existing[src.name] = df
    }

    fun backupTo(
        resolver: ContentResolver,
        parent: DocumentFile,
        progress: (Int, Int) -> Unit
    ): Int {
        val dest = parent.findFile("SerialReelsBackup")
            ?: parent.createDirectory("SerialReelsBackup")
            ?: throw IOException("folder failed")
        val existing = HashMap<String, DocumentFile>()
        for (f in dest.listFiles()) {
            val n = f.name
            if (n != null) existing[n] = f
        }
        val list = load()
        var done = 0
        for (e in list) {
            progress(done, list.size)
            copyOut(resolver, dest, existing, File(vDir, e.name))
            e.musicUri?.path?.let { copyOut(resolver, dest, existing, File(it)) }
            e.thumb?.let { copyOut(resolver, dest, existing, it) }
            done++
        }
        val arr = JSONArray()
        for (e in list) {
            arr.put(toJson(e, false))
        }
        existing["library.json"]?.delete()
        val jf = dest.createFile("application/octet-stream", "library.json")
            ?: throw IOException("json failed")
        val jout = resolver.openOutputStream(jf.uri, "wt") ?: throw IOException("json open failed")
        jout.use { it.write(arr.toString().toByteArray(Charsets.UTF_8)) }
        progress(list.size, list.size)
        return list.size
    }

    private fun copyIn(resolver: ContentResolver, src: DocumentFile, dst: File) {
        val input = resolver.openInputStream(src.uri) ?: throw IOException("open failed")
        input.use { i ->
            FileOutputStream(dst).use { o ->
                i.copyTo(o)
            }
        }
    }

    fun restoreFrom(
        resolver: ContentResolver,
        picked: DocumentFile,
        progress: (Int, Int) -> Unit
    ): Int {
        var dir: DocumentFile = picked
        if (dir.findFile("library.json") == null) {
            dir = picked.findFile("SerialReelsBackup") ?: throw IOException("backup not found")
        }
        val metaDoc = dir.findFile("library.json") ?: throw IOException("backup not found")
        val text = resolver.openInputStream(metaDoc.uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IOException("read failed")
        val arr = JSONArray(text)
        val files = HashMap<String, DocumentFile>()
        for (f in dir.listFiles()) {
            val n = f.name
            if (n != null) files[n] = f
        }
        val have = readAll().map { it.id }.toSet()
        var added = 0
        for (i in 0 until arr.length()) {
            progress(i, arr.length())
            val o = arr.getJSONObject(i)
            val id = o.getLong("id")
            if (id in have) continue
            val vName = o.getString("video")
            val vDoc = files[vName] ?: continue
            val mName = o.optString("music", "")
            val tName = o.optString("thumb", "")
            val vFile = File(vDir, vName)
            var mFile: File? = null
            var tFile: File? = null
            try {
                copyIn(resolver, vDoc, vFile)
                val mDoc = if (mName.isNotEmpty()) files[mName] else null
                if (mDoc != null) {
                    val mf = File(mDir, mName)
                    mFile = mf
                    copyIn(resolver, mDoc, mf)
                }
                val tDoc = if (tName.isNotEmpty()) files[tName] else null
                if (tDoc != null) {
                    val tf = File(tDir, tName)
                    tFile = tf
                    copyIn(resolver, tDoc, tf)
                }
                appendEntry(
                    VideoEntry(
                        id, vName, Uri.fromFile(vFile),
                        o.optString("title", ""), o.optString("desc", ""),
                        o.optBoolean("mute", false),
                        mFile?.let { Uri.fromFile(it) }, tFile,
                        o.optBoolean("fav", false)
                    )
                )
                added++
            } catch (e: Exception) {
                vFile.delete()
                mFile?.delete()
                tFile?.delete()
            }
        }
        progress(arr.length(), arr.length())
        return added
    }
}
