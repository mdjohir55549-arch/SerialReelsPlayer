package com.jlb.serialreels

import android.content.ContentResolver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class VideoEntry(
    val id: Long,
    val name: String,
    val uri: Uri,
    val title: String,
    val desc: String = "",
    val mute: Boolean = false,
    val musicUri: Uri? = null,
    val thumb: File? = null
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

    @Synchronized
    fun load(): MutableList<VideoEntry> {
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
                        thumb = if (tf != null && tf.exists()) tf else null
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
            val o = JSONObject()
            o.put("id", e.id)
            o.put("video", e.name)
            o.put("title", e.title)
            o.put("desc", e.desc)
            o.put("mute", e.mute)
            o.put("music", e.musicUri?.lastPathSegment ?: "")
            o.put("thumb", e.thumb?.name ?: "")
            arr.put(o)
        }
        meta.writeText(arr.toString())
    }

    @Synchronized
    fun appendEntry(entry: VideoEntry) {
        val list = load()
        list.add(entry)
        saveAll(list)
    }

    private fun copy(resolver: ContentResolver, src: Uri, dst: File) {
        val input = resolver.openInputStream(src) ?: throw IOException("open failed")
        val buf = ByteArray(64 * 1024)
        input.buffered(64 * 1024).use { i ->
            FileOutputStream(dst).buffered(64 * 1024).use { o ->
                var read: Int
                while (true) {
                    read = i.read(buf)
                    if (read == -1) break
                    o.write(buf, 0, read)
                }
                o.flush()
            }
        }
    }

    private fun makeThumb(video: File, out: File): File? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.absolutePath)
            val bmp = r.getFrameAtTime(200000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (bmp != null) {
                val w = 240
                val h = (bmp.height * (w.toFloat() / bmp.width)).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bmp, w, h, false)
                FileOutputStream(out).use { scaled.compress(Bitmap.CompressFormat.JPEG, 75, it) }
                if (scaled !== bmp) scaled.recycle()
                bmp.recycle()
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
        mute: Boolean,
        sharedMusicFile: File? = null
    ) {
        val id = newId()
        val vFile = File(vDir, "$id.${extOf(displayName, "mp4")}")
        val tFile = File(tDir, "$id.jpg")
        var mFile: File? = null
        try {
            copy(resolver, src, vFile)
            if (sharedMusicFile != null && sharedMusicFile.exists()) {
                val mf = File(mDir, "${id}_m.${extOf(musicName, "mp3")}")
                mFile = mf
                sharedMusicFile.inputStream().buffered(64 * 1024).use { i ->
                    FileOutputStream(mf).buffered(64 * 1024).use { o -> i.copyTo(o, 64 * 1024) }
                }
            } else if (music != null) {
                val mf = File(mDir, "${id}_m.${extOf(musicName, "mp3")}")
                mFile = mf
                copy(resolver, music, mf)
            }
            val thumb = makeThumb(vFile, tFile)
            val entry = VideoEntry(
                id, vFile.name, Uri.fromFile(vFile), title, desc, mute,
                mFile?.let { Uri.fromFile(it) }, thumb
            )
            appendEntry(entry)
        } catch (e: Exception) {
            vFile.delete()
            if (mFile != sharedMusicFile) mFile?.delete()
            tFile.delete()
            throw e
        }
    }

    fun prepareTempMusic(resolver: ContentResolver, music: Uri, musicName: String?): File? {
        val temp = File(mDir, "tmp_${System.nanoTime()}.${extOf(musicName, "mp3")}")
        return try {
            copy(resolver, music, temp)
            temp
        } catch (_: Exception) {
            temp.delete()
            null
        }
    }

    fun updateInfo(id: Long, title: String, desc: String, mute: Boolean) {
        val list = load().map {
            if (it.id == id) it.copy(title = title, desc = desc, mute = mute) else it
        }
        saveAll(list)
    }

    fun delete(id: Long) {
        val list = load()
        val target = list.firstOrNull { it.id == id } ?: return
        File(vDir, target.name).delete()
        target.musicUri?.path?.let { File(it).delete() }
        target.thumb?.delete()
        saveAll(list.filter { it.id != id })
    }

    fun usedBytes(): Long {
        var sum = 0L
        for (d in listOf(vDir, mDir, tDir)) {
            d.listFiles()?.forEach { sum += it.length() }
        }
        return sum
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var musicPlayer: ExoPlayer
    private lateinit var viewPager: ViewPager2
    private lateinit var seekBar: SeekBar
    private lateinit var galleryLayout: View
    private lateinit var reelsLayout: View
    private lateinit var rvGallery: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvStorage: TextView
    private lateinit var tvBusy: TextView
    private lateinit var library: Library

    private val libraryItems = mutableListOf<VideoEntry>()
    private val reelList = mutableListOf<VideoEntry>()
    private var currentIndex = -1
    private var userSeeking = false
    private var currentMusicUri: Uri? = null

    private var pendingVideos: List<Uri> = emptyList()
    private var pendingMusic: Uri? = null
    private var formVideoLabel: TextView? = null
    private var formMusicLabel: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 200)
        }
    }

    private val folderPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri: Uri? ->
            if (treeUri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                loadFolderVideos(treeUri)
            }
        }

    private val multiVideoPickerLauncher =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                val items = uris.mapNotNull { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {
                    }
                    val fileName = queryDisplayName(uri) ?: (uri.lastPathSegment ?: "video")
                    if (isVideoFile(fileName, contentResolver.getType(uri))) {
                        VideoEntry(0L, fileName, uri, fileName)
                    } else null
                }
                openSorted(items)
            }
        }

    private val importVideoLauncher =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                pendingVideos = uris
                formVideoLabel?.text = "${uris.size}টি ভিডিও বাছা হয়েছে"
            }
        }

    private val importMusicLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                pendingMusic = uri
                formMusicLabel?.text = queryDisplayName(uri) ?: "মিউজিক বাছা হয়েছে"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        galleryLayout = findViewById(R.id.galleryLayout)
        reelsLayout = findViewById(R.id.reelsLayout)
        viewPager = findViewById(R.id.viewPager)
        seekBar = findViewById(R.id.seekBar)
        rvGallery = findViewById(R.id.rvGallery)
        tvEmpty = findViewById(R.id.tvEmpty)
        tvCount = findViewById(R.id.tvCount)
        tvStorage = findViewById(R.id.tvStorage)
        tvBusy = findViewById(R.id.tvBusy)

        library = Library(this)
        player = ExoPlayer.Builder(this).build()
        musicPlayer = ExoPlayer.Builder(this).build()

        rvGallery.layoutManager = GridLayoutManager(this, 3)
        rvGallery.setItemViewCacheSize(12)
        rvGallery.adapter = ThumbAdapter(
            libraryItems,
            { pos -> openReels(libraryItems, pos) },
            { pos -> showItemOptions(libraryItems[pos]) }
        )

        viewPager.orientation = ViewPager2.ORIENTATION_VERTICAL
        viewPager.offscreenPageLimit = 2
        viewPager.adapter = VideoAdapter(
            reelList,
            { togglePlayPause() },
            { holder ->
                if (holder.bindingAdapterPosition == currentIndex) {
                    holder.playerView.player = player
                }
            }
        )
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (position != currentIndex) {
                    playAt(position)
                }
            }
        })

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (currentIndex + 1 < reelList.size) {
                        viewPager.setCurrentItem(currentIndex + 1, true)
                    } else {
                        player.seekTo(0)
                        player.play()
                    }
                }
            }
        })

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val d = player.duration
                    if (d > 0) {
                        player.seekTo(d * progress / 1000)
                    }
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                userSeeking = false
            }
        })

        findViewById<Button>(R.id.btnImport).setOnClickListener { showImportForm() }
        findViewById<Button>(R.id.btnPickFolder).setOnClickListener {
            folderPickerLauncher.launch(null)
        }
        findViewById<Button>(R.id.btnPickVideos).setOnClickListener {
            multiVideoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
            )
        }
        findViewById<Button>(R.id.tabGallery).setOnClickListener {
            rvGallery.scrollToPosition(0)
        }
        findViewById<Button>(R.id.tabReels).setOnClickListener {
            if (libraryItems.isNotEmpty()) {
                openReels(libraryItems, 0)
            } else {
                Toast.makeText(this, "আগে + ইম্পোর্ট দিয়ে ভিডিও যোগ করুন", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btnBack).setOnClickListener { showGallery() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (reelsLayout.visibility == View.VISIBLE) {
                    showGallery()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        handler.post(progressRunnable)
        refreshGallery()
    }

    // ---------- গ্যালারি ----------

    private fun refreshGallery() {
        val items = library.load().sortedWith { a, b -> compareNatural(a.title, b.title) }
        libraryItems.clear()
        libraryItems.addAll(items)
        rvGallery.adapter?.notifyDataSetChanged()
        tvEmpty.visibility = if (libraryItems.isEmpty()) View.VISIBLE else View.GONE
        tvCount.text = "রিলস: ${libraryItems.size}টি"
        val free = StatFs(filesDir.path).availableBytes
        tvStorage.text = "ব্যবহৃত: ${fmtBytes(library.usedBytes())} | খালি: ${fmtBytes(free)}"
    }

    private fun fmtBytes(b: Long): String {
        return if (b >= 1024L * 1024 * 1024) {
            String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024 * 1024))
        } else {
            "${b / (1024 * 1024)} MB"
        }
    }

    private fun showGallery() {
        player.pause()
        musicPlayer.pause()
        currentMusicUri = null
        reelsLayout.visibility = View.GONE
        galleryLayout.visibility = View.VISIBLE
        setImmersive(false)
        refreshGallery()
    }

    override fun setImmersive(on: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            c.hide(WindowInsetsCompat.Type.systemBars())
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun showItemOptions(item: VideoEntry) {
        AlertDialog.Builder(this)
            .setItems(arrayOf("এডিট / রিনেইম", "ডিলিট")) { _, which ->
                if (which == 0) showEditForm(item) else confirmDelete(item)
            }
            .show()
    }

    private fun confirmDelete(item: VideoEntry) {
        AlertDialog.Builder(this)
            .setTitle("ডিলিট করবেন?")
            .setMessage("এই ভিডিওটা অ্যাপ থেকে মুছে যাবে।")
            .setPositiveButton("ডিলিট") { _, _ ->
                library.delete(item.id)
                refreshGallery()
            }
            .setNegativeButton("না", null)
            .show()
    }

    private fun showEditForm(item: VideoEntry) {
        val v = layoutInflater.inflate(R.layout.dialog_reel_form, null)
        v.findViewById<View>(R.id.rowFiles).visibility = View.GONE
        val etTitle = v.findViewById<EditText>(R.id.etTitle)
        val etDesc = v.findViewById<EditText>(R.id.etDesc)
        val cbMute = v.findViewById<CheckBox>(R.id.cbMute)
        etTitle.setText(item.title)
        etDesc.setText(item.desc)
        cbMute.isChecked = item.mute
        AlertDialog.Builder(this)
            .setTitle("এডিট করুন")
            .setView(v)
            .setPositiveButton("সেভ করুন") { _, _ ->
                val t = etTitle.text.toString().trim().ifEmpty { item.title }
                library.updateInfo(item.id, t, etDesc.text.toString(), cbMute.isChecked)
                refreshGallery()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    // ---------- ইম্পোর্ট ----------

    private fun showImportForm() {
        pendingVideos = emptyList()
        pendingMusic = null
        val v = layoutInflater.inflate(R.layout.dialog_reel_form, null)
        val etTitle = v.findViewById<EditText>(R.id.etTitle)
        val etDesc = v.findViewById<EditText>(R.id.etDesc)
        val cbMute = v.findViewById<CheckBox>(R.id.cbMute)
        formVideoLabel = v.findViewById(R.id.tvFormVideo)
        formMusicLabel = v.findViewById(R.id.tvFormMusic)
        v.findViewById<Button>(R.id.btnFormVideo).setOnClickListener {
            importVideoLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
            )
        }
        v.findViewById<Button>(R.id.btnFormMusic).setOnClickListener {
            importMusicLauncher.launch(arrayOf("audio/*"))
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("নতুন রিলস যোগ করুন")
            .setView(v)
            .setPositiveButton("সেভ করুন", null)
            .setNegativeButton("বাতিল", null)
            .setOnDismissListener {
                formVideoLabel = null
                formMusicLabel = null
            }
            .show()

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            if (pendingVideos.isEmpty()) {
                Toast.makeText(this, "একটি ভিডিও বাছুন", Toast.LENGTH_SHORT).show()
            } else {
                val title = etTitle.text.toString().trim()
                val desc = etDesc.text.toString()
                val mute = cbMute.isChecked
                dialog.dismiss()
                startImport(pendingVideos, pendingMusic, title, desc, mute)
            }
        }
    }

    private fun startImport(
        uris: List<Uri>,
        music: Uri?,
        title: String,
        desc: String,
        mute: Boolean
    ) {
        player.pause()
        tvBusy.text = "ইম্পোর্ট হচ্ছে... 0/${uris.size}"
        tvBusy.visibility = View.VISIBLE
        val musicName = if (music != null) queryDisplayName(music) else null

        Thread {
            val sharedMusic = if (music != null) library.prepareTempMusic(contentResolver, music, musicName) else null
            val workers = Executors.newFixedThreadPool(3)
            val doneCount = AtomicInteger(0)
            val okCount = AtomicInteger(0)
            val failCount = AtomicInteger(0)

            for (uri in uris) {
                workers.submit {
                    try {
                        val name = queryDisplayName(uri) ?: "video.mp4"
                        val base = name.substringBeforeLast('.', name)
                        val itemTitle = if (uris.size == 1 && title.isNotEmpty()) title else base
                        library.addItem(
                            contentResolver, uri, name, music, musicName,
                            itemTitle, desc, mute, sharedMusic
                        )
                        okCount.incrementAndGet()
                    } catch (e: Exception) {
                        failCount.incrementAndGet()
                    }
                    val now = doneCount.incrementAndGet()
                    runOnUiThread {
                        tvBusy.text = "ইম্পোর্ট হচ্ছে... $now/${uris.size}"
                    }
                }
            }

            workers.shutdown()
            workers.awaitTermination(10, TimeUnit.MINUTES)
            sharedMusic?.delete()

            val ok = okCount.get()
            val fail = failCount.get()

            runOnUiThread {
                tvBusy.visibility = View.GONE
                val msg = if (fail == 0) "${ok}টি ভিডিও সেভ হয়েছে" else "${ok}টি হয়েছে, ${fail}টি হয়নি"
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refreshGallery()
            }
        }.start()
    }

    // ---------- সরাসরি চালানো (ফোল্ডার / ভিডিও সিলেক্ট) ----------

    private fun loadFolderVideos(treeUri: Uri) {
        Toast.makeText(this, "ফোল্ডার স্ক্যান হচ্ছে...", Toast.LENGTH_SHORT).show()
        Thread {
            val found = mutableListOf<VideoEntry>()
            val root = DocumentFile.fromTreeUri(this, treeUri)
            if (root != null && root.canRead()) {
                collectVideosRecursive(root, found)
            }
            runOnUiThread {
                openSorted(found)
            }
        }.start()
    }

    private fun collectVideosRecursive(dir: DocumentFile, out: MutableList<VideoEntry>) {
        val children = dir.listFiles()
        for (file in children) {
            if (file.isDirectory) {
                collectVideosRecursive(file, out)
            } else if (file.isFile) {
                val name = file.name ?: continue
                if (isVideoFile(name, file.type)) {
                    out.add(VideoEntry(0L, name, file.uri, name))
                }
            }
        }
    }

    private fun openSorted(items: List<VideoEntry>) {
        if (items.isEmpty()) {
            Toast.makeText(this, "কোনো ভিডিও পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            return
        }
        val sorted = items.sortedWith { a, b -> compareNatural(a.title, b.title) }
        openReels(sorted, 0)
    }

    private fun isVideoFile(name: String, mimeType: String?): Boolean {
        if (mimeType != null && mimeType.startsWith("video/")) return true
        val lower = name.lowercase()
        return lower.endsWith(".mp4") ||
            lower.endsWith(".mkv") ||
            lower.endsWith(".webm") ||
            lower.endsWith(".mov") ||
            lower.endsWith(".3gp") ||
            lower.endsWith(".avi") ||
            lower.endsWith(".m4v")
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return null
    }

    private fun compareNatural(a: String, b: String): Int {
        val regex = Regex("(\\d+|\\D+)")
        val tokensA = regex.findAll(a.lowercase()).map { it.value }.toList()
        val tokensB = regex.findAll(b.lowercase()).map { it.value }.toList()
        val maxLen = maxOf(tokensA.size, tokensB.size)

        for (i in 0 until maxLen) {
            val partA = tokensA.getOrNull(i) ?: return -1
            val partB = tokensB.getOrNull(i) ?: return 1

            val numA = partA.toBigIntegerOrNull()
            val numB = partB.toBigIntegerOrNull()

            val cmp = if (numA != null && numB != null) {
                numA.compareTo(numB)
            } else {
                partA.compareTo(partB)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    // ---------- রিলস প্লেয়ার ----------

    private fun openReels(items: List<VideoEntry>, start: Int) {
        if (items.isEmpty()) return
        reelList.clear()
        reelList.addAll(items)
        viewPager.adapter?.notifyDataSetChanged()
        galleryLayout.visibility = View.GONE
        reelsLayout.visibility = View.VISIBLE
        setImmersive(true)

        val s = start.coerceIn(0, reelList.size - 1)
        currentIndex = -1
        currentMusicUri = null

        player.stop()
        player.setMediaItems(reelList.map { MediaItem.fromUri(it.uri) }, s, C.TIME_UNSET)
        player.prepare()
        player.playWhenReady = true

        viewPager.setCurrentItem(s, false)
        playAt(s)
    }

    private fun playAt(index: Int) {
        if (index !in reelList.indices) return
        currentIndex = index
        seekBar.progress = 0
        val item = reelList[index]

        if (player.mediaItemCount == reelList.size) {
            if (player.currentMediaItemIndex != index) {
                player.seekTo(index, C.TIME_UNSET)
            }
            player.playWhenReady = true
        } else {
            player.setMediaItem(MediaItem.fromUri(item.uri))
            player.prepare()
            player.playWhenReady = true
        }
        player.volume = if (item.mute) 0f else 1f

        val music = item.musicUri
        if (music != null) {
            if (music != currentMusicUri) {
                currentMusicUri = music
                musicPlayer.setMediaItem(MediaItem.fromUri(music))
                musicPlayer.repeatMode = Player.REPEAT_MODE_ALL
                musicPlayer.prepare()
                musicPlayer.playWhenReady = true
            } else if (!musicPlayer.playWhenReady) {
                musicPlayer.play()
            }
        } else {
            currentMusicUri = null
            musicPlayer.stop()
            musicPlayer.clearMediaItems()
        }

        viewPager.post { attachPlayer(index) }
    }

    private fun attachPlayer(position: Int) {
        val rv = viewPager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val holder = rv.getChildViewHolder(rv.getChildAt(i)) as? VideoAdapter.VH ?: continue
            holder.playerView.player =
                if (holder.bindingAdapterPosition == position) player else null
        }
    }

    private fun togglePlayPause() {
        if (player.playWhenReady) {
            player.pause()
            musicPlayer.pause()
        } else {
            player.play()
            if (musicPlayer.mediaItemCount > 0) musicPlayer.play()
        }
    }

    private fun updateProgress() {
        val d = player.duration
        if (!userSeeking && d > 0) {
            seekBar.progress = ((player.currentPosition * 1000) / d).toInt()
        }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
        musicPlayer.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(progressRunnable)
        player.release()
        musicPlayer.release()
    }

    // ---------- অ্যাডাপ্টার ----------

    private class VideoAdapter(
        private val items: List<VideoEntry>,
        private val onTap: () -> Unit,
        private val onAttached: (VideoAdapter.VH) -> Unit
    ) : RecyclerView.Adapter<VideoAdapter.VH>() {

        class VH(val playerView: PlayerView) : RecyclerView.ViewHolder(playerView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val pv = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_video, parent, false) as PlayerView
            pv.setOnClickListener { onTap() }
            return VH(pv)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
        }

        override fun onViewAttachedToWindow(holder: VH) {
            super.onViewAttachedToWindow(holder)
            onAttached(holder)
        }

        override fun getItemCount(): Int = items.size
    }

    private class ThumbAdapter(
        private val items: List<VideoEntry>,
        private val onClick: (Int) -> Unit,
        private val onLong: (Int) -> Unit
    ) : RecyclerView.Adapter<ThumbAdapter.VH>() {

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val iv: ImageView = view.findViewById(R.id.ivThumb)
            val tv: TextView = view.findViewById(R.id.tvThumbTitle)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_thumb, parent, false)
            var w = parent.width / 3
            if (w <= 0) w = parent.resources.displayMetrics.widthPixels / 3
            v.layoutParams.height = (w * 16f / 9f).toInt()
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.tv.text = item.title
            val t = item.thumb
            if (t != null) {
                holder.iv.setImageURI(Uri.fromFile(t))
            } else {
                holder.iv.setImageDrawable(null)
            }
            holder.itemView.setOnClickListener {
                val p = holder.bindingAdapterPosition
                if (p >= 0) onClick(p)
            }
            holder.itemView.setOnLongClickListener {
                val p = holder.bindingAdapterPosition
                if (p >= 0) onLong(p)
                true
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
