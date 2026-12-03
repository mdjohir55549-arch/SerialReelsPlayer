package com.jlb.serialreels

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

data class VideoEntry(
    val name: String,
    val uri: Uri
)

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var rvVideos: RecyclerView
    private lateinit var tvStatus: TextView
    private lateinit var tvNowPlaying: TextView
    private lateinit var btnAutoNext: Button

    private val videoList = mutableListOf<VideoEntry>()
    private var currentIndex = -1
    private var autoNext = true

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
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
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
                        VideoEntry(fileName, uri)
                    } else null
                }
                setSortedVideos(items, "সিলেক্ট করা ভিডিও")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvNowPlaying = findViewById(R.id.tvNowPlaying)
        btnAutoNext = findViewById(R.id.btnAutoNext)
        playerView = findViewById(R.id.playerView)
        rvVideos = findViewById(R.id.rvVideos)

        rvVideos.layoutManager = LinearLayoutManager(this)
        rvVideos.adapter = VideoAdapter(videoList) { position ->
            playAt(position)
        }

        player = ExoPlayer.Builder(this).build()
        playerView.player = player

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && autoNext) {
                    if (currentIndex + 1 < videoList.size) {
                        playAt(currentIndex + 1)
                    }
                }
            }
        })

        findViewById<Button>(R.id.btnPickFolder).setOnClickListener {
            folderPickerLauncher.launch(null)
        }

        findViewById<Button>(R.id.btnPickVideos).setOnClickListener {
            multiVideoPickerLauncher.launch(arrayOf("video/*"))
        }

        findViewById<Button>(R.id.btnPrev).setOnClickListener {
            if (currentIndex - 1 >= 0) {
                playAt(currentIndex - 1)
            }
        }

        findViewById<Button>(R.id.btnNext).setOnClickListener {
            if (currentIndex + 1 < videoList.size) {
                playAt(currentIndex + 1)
            }
        }

        btnAutoNext.setOnClickListener {
            autoNext = !autoNext
            btnAutoNext.text = if (autoNext) "অটো: চালু" else "অটো: বন্ধ"
        }
    }

    private fun loadFolderVideos(treeUri: Uri) {
        tvStatus.text = "ফোল্ডার স্ক্যান হচ্ছে..."
        Thread {
            val found = mutableListOf<VideoEntry>()
            val root = DocumentFile.fromTreeUri(this, treeUri)
            if (root != null && root.canRead()) {
                collectVideosRecursive(root, found)
            }
            val folderTitle = root?.name ?: "ফোল্ডার"
            runOnUiThread {
                setSortedVideos(found, folderTitle)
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
                    out.add(VideoEntry(name, file.uri))
                }
            }
        }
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

    private fun setSortedVideos(items: List<VideoEntry>, sourceLabel: String) {
        val sorted = items.sortedWith { a, b ->
            compareNatural(a.name, b.name)
        }
        videoList.clear()
        videoList.addAll(sorted)
        rvVideos.adapter?.notifyDataSetChanged()
        tvStatus.text = "$sourceLabel: মোট ${videoList.size}টি ভিডিও (নাম অনুযায়ী সাজানো)"

        if (videoList.isNotEmpty()) {
            playAt(0)
        } else {
            player.stop()
            currentIndex = -1
            tvNowPlaying.text = "কোনো ভিডিও পাওয়া যায়নি"
        }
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

    private fun playAt(index: Int) {
        if (index !in videoList.indices) return
        currentIndex = index
        val item = videoList[index]
        tvNowPlaying.text = "${index + 1}/${videoList.size}: ${item.name}"
        rvVideos.smoothScrollToPosition(index)

        player.setMediaItem(MediaItem.fromUri(item.uri))
        player.prepare()
        player.playWhenReady = true
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
    }

    private class VideoAdapter(
        private val items: List<VideoEntry>,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<VideoAdapter.VH>() {

        class VH(val textView: TextView) : RecyclerView.ViewHolder(textView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val tv = LayoutInflater.from(parent.context)
                .inflate(android.R.layout.simple_list_item_1, parent, false) as TextView
            tv.setTextColor(0xFFFFFFFF.toInt())
            tv.setBackgroundColor(0xFF141517.toInt())
            tv.textSize = 14f
            tv.setPadding(28, 22, 28, 22)
            return VH(tv)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.textView.text = "${position + 1}. ${item.name}"
            holder.itemView.setOnClickListener { onClick(position) }
        }

        override fun getItemCount(): Int = items.size
    }
}
