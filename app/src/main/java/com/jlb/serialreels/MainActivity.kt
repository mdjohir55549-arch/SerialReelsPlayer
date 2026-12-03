package com.jlb.serialreels

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2

data class VideoEntry(
    val name: String,
    val uri: Uri
)

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var viewPager: ViewPager2
    private lateinit var seekBar: SeekBar
    private lateinit var tvEmpty: TextView

    private val videoList = mutableListOf<VideoEntry>()
    private var currentIndex = -1
    private var userSeeking = false

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 250)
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
                setSortedVideos(items)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        viewPager = findViewById(R.id.viewPager)
        seekBar = findViewById(R.id.seekBar)
        tvEmpty = findViewById(R.id.tvEmpty)

        player = ExoPlayer.Builder(this).build()

        viewPager.orientation = ViewPager2.ORIENTATION_VERTICAL
        viewPager.offscreenPageLimit = 1
        viewPager.adapter = VideoAdapter(
            videoList,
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
                    if (currentIndex + 1 < videoList.size) {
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

        findViewById<Button>(R.id.btnPickFolder).setOnClickListener {
            folderPickerLauncher.launch(null)
        }

        findViewById<Button>(R.id.btnPickVideos).setOnClickListener {
            multiVideoPickerLauncher.launch(arrayOf("video/*"))
        }

        handler.post(progressRunnable)
    }

    private fun updateProgress() {
        val d = player.duration
        if (!userSeeking && d > 0) {
            seekBar.progress = ((player.currentPosition * 1000) / d).toInt()
        }
    }

    private fun togglePlayPause() {
        if (player.playWhenReady) player.pause() else player.play()
    }

    private fun loadFolderVideos(treeUri: Uri) {
        Toast.makeText(this, "ফোল্ডার স্ক্যান হচ্ছে...", Toast.LENGTH_SHORT).show()
        Thread {
            val found = mutableListOf<VideoEntry>()
            val root = DocumentFile.fromTreeUri(this, treeUri)
            if (root != null && root.canRead()) {
                collectVideosRecursive(root, found)
            }
            runOnUiThread {
                setSortedVideos(found)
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

    private fun setSortedVideos(items: List<VideoEntry>) {
        val sorted = items.sortedWith { a, b ->
            compareNatural(a.name, b.name)
        }
        videoList.clear()
        videoList.addAll(sorted)
        viewPager.adapter?.notifyDataSetChanged()

        if (videoList.isNotEmpty()) {
            tvEmpty.visibility = View.GONE
            Toast.makeText(this, "মোট ${videoList.size}টি ভিডিও", Toast.LENGTH_SHORT).show()
            currentIndex = -1
            viewPager.setCurrentItem(0, false)
            playAt(0)
        } else {
            player.stop()
            currentIndex = -1
            tvEmpty.text = "কোনো ভিডিও পাওয়া যায়নি"
            tvEmpty.visibility = View.VISIBLE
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
        seekBar.progress = 0

        player.setMediaItem(MediaItem.fromUri(videoList[index].uri))
        player.prepare()
        player.playWhenReady = true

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

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(progressRunnable)
        player.release()
    }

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
}
