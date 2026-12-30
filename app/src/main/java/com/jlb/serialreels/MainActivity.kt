package com.jlb.serialreels

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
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
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var musicPlayer: ExoPlayer
    private lateinit var library: Library
    private lateinit var auth: Auth

    private lateinit var galleryLayout: View
    private lateinit var reelsLayout: View
    private lateinit var loginLayout: View
    private lateinit var viewPager: ViewPager2
    private lateinit var seekBar: SeekBar
    private lateinit var rvGallery: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvStorage: TextView
    private lateinit var tvBusy: TextView
    private lateinit var tvSkip: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvLoginSub: TextView
    private lateinit var tvLoginMsg: TextView
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var etPass2: EditText
    private lateinit var etSearch: EditText
    private lateinit var btnLogin: Button
    private lateinit var btnFingerprint: Button
    private lateinit var btnForgot: Button
    private lateinit var btnSort: Button
    private lateinit var btnFav: TextView
    private lateinit var reelInfo: View
    private lateinit var tvReelTitle: TextView
    private lateinit var tvReelDesc: TextView
    private val modeHistory = mutableListOf<Int>()
    private var formTitle: EditText? = null
    private lateinit var tabGallery: Button
    private lateinit var tabFav: Button
    private lateinit var tabReels: Button
    private lateinit var sideButtons: View
    private lateinit var searchRow: View
    private lateinit var tabBar: View
    private lateinit var selectBar: View

    private val libraryItems = mutableListOf<VideoEntry>()
    private val shownItems = mutableListOf<VideoEntry>()
    private val reelList = mutableListOf<VideoEntry>()
    private val selectedIds = mutableSetOf<Long>()

    private var homeMode = 0
    private var sortMode = 0
    private var searchText = ""
    private var selecting = false
    private var currentIndex = -1
    private var userSeeking = false
    private var unlocked = false
    private var lastLeft = 0L
    private var skipLockOnce = false
    private var pickPurpose = 0
    private var pendingShare: List<Uri> = emptyList()
    private var activeDialog: AlertDialog? = null

    private var pendingVideos: List<Uri> = emptyList()
    private var pendingMusic: Uri? = null
    private var formVideoLabel: TextView? = null
    private var formMusicLabel: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 250)
        }
    }
    private val hideSkip = Runnable { tvSkip.visibility = View.GONE }
    private val lockTicker = object : Runnable {
        override fun run() {
            val left = auth.lockRemainingMs()
            if (left > 0) {
                btnLogin.isEnabled = false
                tvLoginMsg.text = "অনেকবার ভুল হয়েছে। ${(left + 999) / 1000} সেকেন্ড পরে চেষ্টা করুন"
                tvLoginMsg.visibility = View.VISIBLE
                handler.postDelayed(this, 500)
            } else if (!btnLogin.isEnabled) {
                btnLogin.isEnabled = true
                tvLoginMsg.visibility = View.GONE
            }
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

    private val galleryPickerLauncher =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
            handlePicked(uris, false)
        }

    private val filePickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            handlePicked(uris, true)
        }

    private val importMusicLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                pendingMusic = uri
                formMusicLabel?.text = queryDisplayName(uri) ?: "মিউজিক বাছা হয়েছে"
            }
        }

    private val backupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) runBackup(uri)
        }

    private val restoreLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) runRestore(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        galleryLayout = findViewById(R.id.galleryLayout)
        reelsLayout = findViewById(R.id.reelsLayout)
        loginLayout = findViewById(R.id.loginLayout)
        viewPager = findViewById(R.id.viewPager)
        seekBar = findViewById(R.id.seekBar)
        rvGallery = findViewById(R.id.rvGallery)
        tvEmpty = findViewById(R.id.tvEmpty)
        tvCount = findViewById(R.id.tvCount)
        tvStorage = findViewById(R.id.tvStorage)
        tvBusy = findViewById(R.id.tvBusy)
        tvSkip = findViewById(R.id.tvSkip)
        tvTitle = findViewById(R.id.tvTitle)
        tvLoginSub = findViewById(R.id.tvLoginSub)
        tvLoginMsg = findViewById(R.id.tvLoginMsg)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        etPass2 = findViewById(R.id.etPass2)
        etSearch = findViewById(R.id.etSearch)
        btnLogin = findViewById(R.id.btnLogin)
        btnFingerprint = findViewById(R.id.btnFingerprint)
        btnForgot = findViewById(R.id.btnForgot)
        btnSort = findViewById(R.id.btnSort)
        btnFav = findViewById(R.id.btnFav)
        tabGallery = findViewById(R.id.tabGallery)
        tabFav = findViewById(R.id.tabFav)
        tabReels = findViewById(R.id.tabReels)
        sideButtons = findViewById(R.id.sideButtons)
        reelInfo = findViewById(R.id.reelInfo)
        tvReelTitle = findViewById(R.id.tvReelTitle)
        tvReelDesc = findViewById(R.id.tvReelDesc)
        searchRow = findViewById(R.id.searchRow)
        tabBar = findViewById(R.id.tabBar)
        selectBar = findViewById(R.id.selectBar)

        library = Library(this)
        auth = Auth(this)
        applySecure()

        player = ExoPlayer.Builder(this).build()
        musicPlayer = ExoPlayer.Builder(this).build()

        rvGallery.layoutManager = GridLayoutManager(this, 3)
        rvGallery.adapter = ThumbAdapter(
            shownItems,
            { selecting },
            { id -> selectedIds.contains(id) },
            { pos -> onThumbClick(pos) },
            { pos -> onThumbLong(pos) }
        )

        viewPager.orientation = ViewPager2.ORIENTATION_VERTICAL
        viewPager.offscreenPageLimit = 1
        viewPager.adapter = VideoAdapter(
            reelList,
            { togglePlayPause() },
            { left -> skip(!left) },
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
            skipLockOnce = true
            folderPickerLauncher.launch(null)
        }
        findViewById<Button>(R.id.btnPickVideos).setOnClickListener {
            choosePickSource(1)
        }

        tabGallery.setOnClickListener {
            exitSelection()
            goToMode(1)
            refreshHome()
            rvGallery.scrollToPosition(0)
        }
        tabFav.setOnClickListener {
            exitSelection()
            goToMode(2)
            refreshHome()
            rvGallery.scrollToPosition(0)
        }
        tabReels.setOnClickListener {
            exitSelection()
            if (libraryItems.isNotEmpty()) {
                openReels(libraryItems.toList(), 0)
            } else {
                Toast.makeText(this, "আগে + ইম্পোর্ট দিয়ে ভিডিও যোগ করুন", Toast.LENGTH_SHORT).show()
            }
        }

        tvTitle.setOnLongClickListener {
            showSettings()
            true
        }

        etSearch.doAfterTextChanged {
            searchText = it?.toString() ?: ""
            refreshHome(false)
        }
        btnSort.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("সাজান")
                .setItems(arrayOf("নাম অনুযায়ী", "নতুন আগে", "পুরনো আগে")) { _, which ->
                    sortMode = which
                    refreshHome(false)
                }
                .showT()
        }

        findViewById<Button>(R.id.btnSelAll).setOnClickListener {
            selectedIds.clear()
            selectedIds.addAll(shownItems.map { it.id })
            refreshHome(false)
        }
        findViewById<Button>(R.id.btnSelFav).setOnClickListener {
            val chosen = shownItems.filter { selectedIds.contains(it.id) }
            if (chosen.isNotEmpty()) {
                val makeFav = !chosen.all { it.fav }
                library.setFav(chosen.map { it.id }, makeFav)
                Toast.makeText(
                    this,
                    if (makeFav) "পছন্দের তালিকায় যোগ হয়েছে" else "পছন্দ থেকে বাদ দেওয়া হয়েছে",
                    Toast.LENGTH_SHORT
                ).show()
            }
            exitSelection()
        }
        findViewById<Button>(R.id.btnSelDown).setOnClickListener {
            val chosen = shownItems.filter { selectedIds.contains(it.id) }
            if (chosen.isNotEmpty()) downloadMany(chosen)
            exitSelection()
        }
        findViewById<Button>(R.id.btnSelDel).setOnClickListener {
            confirmTrash(shownItems.filter { selectedIds.contains(it.id) }.map { it.id })
        }
        findViewById<Button>(R.id.btnSelCancel).setOnClickListener { exitSelection() }

        findViewById<View>(R.id.btnBack).setOnClickListener { showHome() }
        setupReelIcons()
        btnFav.setOnClickListener { toggleFav() }
        findViewById<View>(R.id.btnMore).setOnClickListener { showReelMenu() }
        findViewById<View>(R.id.btnCaption).setOnClickListener {
            reelList.getOrNull(currentIndex)?.let { showEditForm(it) }
        }
        findViewById<View>(R.id.btnShare).setOnClickListener {
            reelList.getOrNull(currentIndex)?.let { shareVideo(it) }
        }
        tvReelDesc.setOnClickListener {
            tvReelDesc.maxLines = if (tvReelDesc.maxLines == 2) 12 else 2
        }
        findViewById<View>(R.id.btnDownload).setOnClickListener {
            val item = reelList.getOrNull(currentIndex)
            if (item != null) downloadMany(listOf(item))
        }

        btnLogin.setOnClickListener { onLoginClick() }
        btnForgot.setOnClickListener { showCredentialsDialog(true) }
        btnFingerprint.setOnClickListener { tryFingerprintLogin() }

        addOnNewIntentListener { i -> onShareIntent(i) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    loginLayout.visibility == View.VISIBLE -> finish()
                    reelsLayout.visibility == View.VISIBLE -> showHome()
                    selecting -> exitSelection()
                    etSearch.text.isNotEmpty() -> etSearch.setText("")
                    modeHistory.isNotEmpty() -> {
                        homeMode = modeHistory.removeAt(modeHistory.lastIndex)
                        refreshHome()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        handler.post(progressRunnable)
        Thread { library.purgeOld(7) }.start()
        pendingShare = sharedUris(intent)
        showLogin()
    }

    // ---------- ভিডিও বাছাই ----------

    private fun choosePickSource(purpose: Int) {
        pickPurpose = purpose
        AlertDialog.Builder(this)
            .setTitle("ভিডিও কোথা থেকে বাছবেন?")
            .setItems(arrayOf("গ্যালারি থেকে (থাম্বনেইল দেখা যাবে)", "ফাইল ম্যানেজার থেকে")) { _, which ->
                skipLockOnce = true
                if (which == 0) {
                    openGalleryWithPermission()
                } else {
                    filePickerLauncher.launch(arrayOf("video/*"))
                }
            }
            .show()
    }

    private val mediaPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { launchGallery() }

    // আসল ফাইলের নাম পড়তে ভিডিও দেখার অনুমতি লাগে; না দিলেও গ্যালারি খুলবে
    private fun openGalleryWithPermission() {
        val perm = if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.Manifest.permission.READ_MEDIA_VIDEO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }
        skipLockOnce = true
        if (checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            launchGallery()
        } else {
            mediaPermissionLauncher.launch(perm)
        }
    }

    private fun launchGallery() {
        skipLockOnce = true
        galleryPickerLauncher.launch(
            PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.VideoOnly)
                .build()
        )
    }

    private fun mediaStoreName(uri: Uri): String? {
        if (uri.authority != MediaStore.AUTHORITY) return null
        val id = uri.lastPathSegment?.toLongOrNull() ?: return null
        return try {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Video.Media.DISPLAY_NAME),
                "${MediaStore.Video.Media._ID}=?",
                arrayOf(id.toString()),
                null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) {
            null
        }
    }

    private fun handlePicked(uris: List<Uri>, fromFiles: Boolean) {
        if (uris.isEmpty()) return
        if (pickPurpose == 0) {
            pendingVideos = uris
            showPickedNames(uris)
        } else {
            val items = uris.mapNotNull { uri ->
                if (fromFiles) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {
                    }
                }
                val fileName = queryDisplayName(uri) ?: (uri.lastPathSegment ?: "video")
                if (isVideoFile(fileName, contentResolver.getType(uri))) {
                    VideoEntry(0L, fileName, uri, fileName)
                } else null
            }
            openSorted(items)
        }
    }

    // ---------- লগইন ----------

    private fun showLogin() {
        unlocked = false
        activeDialog?.dismiss()
        player.pause()
        musicPlayer.pause()
        tvSkip.visibility = View.GONE
        reelsLayout.visibility = View.GONE
        galleryLayout.visibility = View.VISIBLE
        applyImmersive(false)
        exitSelection()
        homeMode = 0
        modeHistory.clear()
        refreshHome()

        val setup = !auth.isSetUp()
        etUser.setText("")
        etPass.setText("")
        etPass2.setText("")
        if (setup) {
            tvLoginSub.text = "নতুন ইউজারনেম ও পাসওয়ার্ড বানান"
        } else {
            tvLoginSub.text = "স্বাগতম, ${auth.currentUser()}\nপাসওয়ার্ড দিন"
        }
        etUser.visibility = if (setup) View.VISIBLE else View.GONE
        etPass2.visibility = if (setup) View.VISIBLE else View.GONE
        btnLogin.text = if (setup) "সেভ করুন" else "লগইন"
        btnForgot.visibility = if (setup) View.GONE else View.VISIBLE
        val fp = !setup && auth.fingerprint
        btnFingerprint.visibility = if (fp) View.VISIBLE else View.GONE
        tvLoginMsg.visibility = View.GONE
        btnLogin.isEnabled = true
        loginLayout.visibility = View.VISIBLE
        if (!setup) etPass.requestFocus()
        handler.removeCallbacks(lockTicker)
        handler.post(lockTicker)
        if (fp) {
            handler.postDelayed({ tryFingerprintLogin() }, 400)
        }
    }

    private fun loginMsg(text: String) {
        tvLoginMsg.text = text
        tvLoginMsg.visibility = View.VISIBLE
    }

    private fun onLoginClick() {
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString()
        if (!auth.isSetUp()) {
            val pass2 = etPass2.text.toString()
            when {
                user.length < 3 -> loginMsg("ইউজারনেম কমপক্ষে ৩ অক্ষরের হতে হবে")
                pass.length < 4 -> loginMsg("পাসওয়ার্ড কমপক্ষে ৪ অক্ষরের হতে হবে")
                pass != pass2 -> loginMsg("দুই পাসওয়ার্ড মেলেনি")
                else -> {
                    auth.setCredentials(user, pass)
                    val code = auth.newRecoveryCode()
                    showRecoveryCode(code) { unlock() }
                }
            }
            return
        }
        if (auth.lockRemainingMs() > 0) return
        if (auth.verifyPassword(pass)) {
            auth.clearFails()
            unlock()
        } else {
            val locked = auth.registerFail()
            if (locked) {
                handler.removeCallbacks(lockTicker)
                handler.post(lockTicker)
            } else {
                loginMsg("পাসওয়ার্ড ভুল। আর ${auth.failsLeft()}বার চেষ্টা করতে পারবেন")
            }
        }
    }

    private fun unlock() {
        unlocked = true
        loginLayout.visibility = View.GONE
        hideKeyboard()
        etUser.setText("")
        etPass.setText("")
        etPass2.setText("")
        homeMode = 0
        modeHistory.clear()
        searchText = ""
        etSearch.setText("")
        refreshHome()
        handler.post { takePendingShare() }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(loginLayout.windowToken, 0)
    }

    private fun showRecoveryCode(code: String, onOk: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("রিকভারি কোড")
            .setMessage(
                "আপনার রিকভারি কোড:\n\n$code\n\n" +
                    "এটা এখনই কোথাও লিখে রাখুন। পাসওয়ার্ড ভুলে গেলে এই কোড দিয়ে নতুন পাসওয়ার্ড বানাতে পারবেন। " +
                    "এই কোড আর দেখানো হবে না।"
            )
            .setCancelable(false)
            .setPositiveButton("লিখে রেখেছি") { _, _ -> onOk() }
            .showT()
    }

    private fun showCredentialsDialog(reset: Boolean) {
        val v = layoutInflater.inflate(R.layout.dialog_credentials, null)
        val etOld = v.findViewById<EditText>(R.id.etOld)
        val etCode = v.findViewById<EditText>(R.id.etCode)
        val etNewUser = v.findViewById<EditText>(R.id.etNewUser)
        val etNewPass = v.findViewById<EditText>(R.id.etNewPass)
        val etNewPass2 = v.findViewById<EditText>(R.id.etNewPass2)
        if (reset) {
            etOld.visibility = View.GONE
        } else {
            etCode.visibility = View.GONE
        }
        etNewUser.setText(auth.currentUser())

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (reset) "পাসওয়ার্ড রিসেট" else "ইউজারনেম/পাসওয়ার্ড বদলান")
            .setView(v)
            .setPositiveButton("সেভ করুন", null)
            .setNegativeButton("বাতিল", null)
            .showT()

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val user = etNewUser.text.toString().trim()
            val p1 = etNewPass.text.toString()
            val p2 = etNewPass2.text.toString()
            val err: String? = when {
                reset && !auth.verifyRecovery(etCode.text.toString().trim()) -> "রিকভারি কোড ঠিক নয়"
                !reset && !auth.verifyPassword(etOld.text.toString()) -> "পুরনো পাসওয়ার্ড ঠিক নয়"
                user.length < 3 -> "ইউজারনেম কমপক্ষে ৩ অক্ষরের হতে হবে"
                p1.length < 4 -> "পাসওয়ার্ড কমপক্ষে ৪ অক্ষরের হতে হবে"
                p1 != p2 -> "দুই পাসওয়ার্ড মেলেনি"
                else -> null
            }
            if (err != null) {
                Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            } else {
                auth.setCredentials(user, p1)
                dialog.dismiss()
                if (reset) {
                    auth.clearFails()
                    handler.removeCallbacks(lockTicker)
                    handler.post(lockTicker)
                    val code = auth.newRecoveryCode()
                    showRecoveryCode(code) {
                        tvLoginSub.text = "স্বাগতম, $user\nপাসওয়ার্ড দিন"
                        Toast.makeText(this, "নতুন পাসওয়ার্ড সেট হয়েছে, এবার লগইন করুন", Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(this, "বদলানো হয়েছে", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun promptFingerprint(onSuccess: () -> Unit, onFail: (String) -> Unit) {
        val can = BiometricManager.from(this)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            onFail("এই ফোনে ফিঙ্গারপ্রিন্ট চালু নেই")
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onFail(errString.toString())
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("আনলক করুন")
            .setNegativeButtonText("পাসওয়ার্ড দিন")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        prompt.authenticate(info)
    }

    private fun tryFingerprintLogin() {
        if (unlocked || loginLayout.visibility != View.VISIBLE) return
        promptFingerprint(
            {
                auth.clearFails()
                unlock()
            },
            { _ -> }
        )
    }

    private fun applySecure() {
        if (auth.secureWindow) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // ---------- সেটিংস ----------

    private fun showSettings() {
        if (!unlocked) return
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        labels.add("ইউজারনেম/পাসওয়ার্ড বদলান")
        actions.add({ showCredentialsDialog(false) })

        labels.add("ফিঙ্গারপ্রিন্ট দিয়ে আনলক: ${if (auth.fingerprint) "চালু" else "বন্ধ"}")
        actions.add({ toggleFingerprint() })

        labels.add("রিসেন্ট অ্যাপে লুকান (স্ক্রিনশটও বন্ধ): ${if (auth.secureWindow) "চালু" else "বন্ধ"}")
        actions.add({ toggleSecure() })

        labels.add("ছদ্মবেশ (ক্যালকুলেটর নামে): ${if (auth.disguise) "চালু" else "বন্ধ"}")
        actions.add({ setDisguise(!auth.disguise) })

        labels.add("ব্যাকআপ করুন")
        actions.add({
            Toast.makeText(this, "একটা ফোল্ডার বাছুন (Download ফোল্ডার নয়, আলাদা ফোল্ডার ভালো)", Toast.LENGTH_LONG).show()
            skipLockOnce = true
            backupLauncher.launch(null)
        })

        labels.add("রিস্টোর করুন")
        actions.add({
            Toast.makeText(this, "SerialReelsBackup ফোল্ডারটা বাছুন", Toast.LENGTH_LONG).show()
            skipLockOnce = true
            restoreLauncher.launch(null)
        })

        labels.add("ট্র্যাশ")
        actions.add({ showTrash() })

        AlertDialog.Builder(this)
            .setTitle("সেটিংস")
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .showT()
    }

    private fun toggleFingerprint() {
        if (auth.fingerprint) {
            auth.fingerprint = false
            Toast.makeText(this, "ফিঙ্গারপ্রিন্ট আনলক বন্ধ হয়েছে", Toast.LENGTH_SHORT).show()
        } else {
            promptFingerprint(
                {
                    auth.fingerprint = true
                    Toast.makeText(this, "ফিঙ্গারপ্রিন্ট আনলক চালু হয়েছে", Toast.LENGTH_SHORT).show()
                },
                { msg ->
                    Toast.makeText(this, "চালু করা যায়নি: $msg", Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    private fun toggleSecure() {
        auth.secureWindow = !auth.secureWindow
        applySecure()
        Toast.makeText(
            this,
            if (auth.secureWindow) "চালু: রিসেন্ট অ্যাপে লুকাবে, স্ক্রিনশট নেওয়া যাবে না" else "বন্ধ করা হয়েছে",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun setDisguise(on: Boolean) {
        val pm = packageManager
        val main = ComponentName(packageName, "$packageName.AliasMain")
        val calc = ComponentName(packageName, "$packageName.AliasCalc")
        val enable = if (on) calc else main
        val disable = if (on) main else calc
        pm.setComponentEnabledSetting(
            enable,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        pm.setComponentEnabledSetting(
            disable,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
        auth.disguise = on
        Toast.makeText(
            this,
            if (on) "ছদ্মবেশ চালু। কিছুক্ষণ পরে হোম স্ক্রিনে ক্যালকুলেটর নামে দেখাবে" else "ছদ্মবেশ বন্ধ। কিছুক্ষণ পরে আসল নামে ফিরবে",
            Toast.LENGTH_LONG
        ).show()
    }

    // ---------- ট্র্যাশ ----------

    private fun showTrash() {
        val items = library.loadTrash().sortedByDescending { it.deletedAt }
        if (items.isEmpty()) {
            Toast.makeText(this, "ট্র্যাশ খালি", Toast.LENGTH_SHORT).show()
            return
        }
        val now = System.currentTimeMillis()
        val labels = items.map {
            val daysLeft = 7 - ((now - it.deletedAt) / 86400000L).toInt()
            "${it.title} (${maxOf(daysLeft, 1)} দিন বাকি)"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("ট্র্যাশ (${items.size}টি)")
            .setItems(labels) { _, which -> showTrashItemOptions(items[which]) }
            .setPositiveButton("সব খালি করুন") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("ট্র্যাশ খালি করবেন?")
                    .setMessage("ভিডিওগুলো চিরতরে মুছে যাবে, আর ফেরানো যাবে না।")
                    .setPositiveButton("খালি করুন") { _, _ ->
                        library.emptyTrash()
                        refreshHome()
                    }
                    .setNegativeButton("না", null)
                    .showT()
            }
            .setNegativeButton("বন্ধ", null)
            .showT()
    }

    private fun showTrashItemOptions(item: VideoEntry) {
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(arrayOf("ফিরিয়ে আনুন", "চিরতরে মুছুন")) { _, which ->
                if (which == 0) {
                    library.restore(item.id)
                    refreshHome()
                    Toast.makeText(this, "ফিরিয়ে আনা হয়েছে", Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("চিরতরে মুছবেন?")
                        .setMessage("এটা আর ফেরানো যাবে না।")
                        .setPositiveButton("মুছুন") { _, _ ->
                            library.deleteForever(listOf(item.id))
                            refreshHome()
                        }
                        .setNegativeButton("না", null)
                        .showT()
                }
            }
            .showT()
    }

    // ---------- ব্যাকআপ / রিস্টোর ----------

    private fun runBackup(treeUri: Uri) {
        val dir = DocumentFile.fromTreeUri(this, treeUri) ?: return
        tvBusy.text = "ব্যাকআপ হচ্ছে..."
        tvBusy.visibility = View.VISIBLE
        Thread {
            val msg = try {
                val n = library.backupTo(contentResolver, dir) { d, t ->
                    runOnUiThread { tvBusy.text = "ব্যাকআপ হচ্ছে... $d/$t" }
                }
                "${n}টি ভিডিওর ব্যাকআপ হয়েছে (SerialReelsBackup ফোল্ডারে)"
            } catch (e: Exception) {
                "ব্যাকআপ হয়নি। ফোল্ডার বা ফোনের জায়গা পরীক্ষা করুন"
            }
            runOnUiThread {
                tvBusy.visibility = View.GONE
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun runRestore(treeUri: Uri) {
        val dir = DocumentFile.fromTreeUri(this, treeUri) ?: return
        tvBusy.text = "রিস্টোর হচ্ছে..."
        tvBusy.visibility = View.VISIBLE
        Thread {
            val msg = try {
                val n = library.restoreFrom(contentResolver, dir) { d, t ->
                    runOnUiThread { tvBusy.text = "রিস্টোর হচ্ছে... $d/$t" }
                }
                if (n > 0) "${n}টি ভিডিও ফিরে এসেছে" else "নতুন কোনো ভিডিও পাওয়া যায়নি"
            } catch (e: Exception) {
                "ব্যাকআপ পাওয়া যায়নি। SerialReelsBackup ফোল্ডার বা তার বাইরের ফোল্ডার বাছুন"
            }
            runOnUiThread {
                tvBusy.visibility = View.GONE
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refreshHome()
            }
        }.start()
    }

    // ---------- হোম / গ্যালারি ----------

    private fun refreshHome(reload: Boolean = true) {
        if (reload) {
            val all = library.load().sortedWith { a, b -> compareNatural(a.title, b.title) }
            libraryItems.clear()
            libraryItems.addAll(all)
            val free = StatFs(filesDir.path).availableBytes
            tvStorage.text = "ব্যবহৃত: ${fmtBytes(library.usedBytes())} | খালি: ${fmtBytes(free)}"
        }

        val base: List<VideoEntry> = if (homeMode == 2) libraryItems.filter { it.fav } else libraryItems
        var list: List<VideoEntry> = base
        val q = searchText.trim().lowercase()
        if (q.isNotEmpty()) {
            list = list.filter { it.title.lowercase().contains(q) }
        }
        list = when (sortMode) {
            1 -> list.sortedByDescending { it.id }
            2 -> list.sortedBy { it.id }
            else -> list
        }
        shownItems.clear()
        if (homeMode != 0) shownItems.addAll(list)
        selectedIds.retainAll(shownItems.map { it.id }.toSet())

        rvGallery.visibility = if (homeMode == 0) View.GONE else View.VISIBLE
        searchRow.visibility = if (homeMode == 0) View.GONE else View.VISIBLE
        rvGallery.adapter?.notifyDataSetChanged()

        if (homeMode == 0) {
            tvEmpty.visibility = View.GONE
        } else {
            tvEmpty.text = when {
                q.isNotEmpty() -> "কিছু পাওয়া যায়নি"
                homeMode == 2 -> "কোনো পছন্দের ভিডিও নেই। রিলসে ♡ চেপে পছন্দ করুন"
                else -> "কোনো ভিডিও সেভ করা নেই। + ইম্পোর্ট চেপে ভিডিও যোগ করুন"
            }
            tvEmpty.visibility = if (shownItems.isEmpty()) View.VISIBLE else View.GONE
        }

        tvCount.text = when {
            selecting -> "${selectedIds.size}টি বাছা হয়েছে"
            homeMode == 2 -> "পছন্দের: ${base.size}টি"
            else -> "রিলস: ${libraryItems.size}টি"
        }
        btnSort.text = "সাজান: " + arrayOf("নাম", "নতুন আগে", "পুরনো আগে")[sortMode]

        val active = 0xFF6AA6FF.toInt()
        val idle = 0xFFB0B3B8.toInt()
        tabGallery.setTextColor(if (homeMode == 1) active else idle)
        tabFav.setTextColor(if (homeMode == 2) active else idle)
        tabReels.setTextColor(idle)
    }

    private fun fmtBytes(b: Long): String {
        return if (b >= 1024L * 1024 * 1024) {
            String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024 * 1024))
        } else {
            "${b / (1024 * 1024)} MB"
        }
    }

    private fun goToMode(mode: Int) {
        if (mode != homeMode) {
            modeHistory.remove(mode)
            modeHistory.add(homeMode)
            homeMode = mode
        }
    }

    private val ICON_LIKE = "M7,10 V21 H3 V10 Z M7,10 L11,3 C13,3 14,4.5 13.5,7 L13,9 H19 C20.5,9 21.3,10.3 21,11.5 L19.3,19 C19,20.3 18,21 17,21 H7"

    // ফাইল ছাড়াই কোড দিয়ে সাদা লাইন আইকন আঁকা
    private fun lineIcon(data: String, color: Int, sizeDp: Int = 30): android.graphics.drawable.Drawable {
        val px = (sizeDp * resources.displayMetrics.density).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.scale(px / 24f, px / 24f)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 1.9f
        paint.strokeCap = android.graphics.Paint.Cap.ROUND
        paint.strokeJoin = android.graphics.Paint.Join.ROUND
        paint.color = color
        paint.setShadowLayer(1f, 0f, 0f, 0x99000000.toInt())
        canvas.drawPath(androidx.core.graphics.PathParser.createPathFromPathData(data), paint)
        return android.graphics.drawable.BitmapDrawable(resources, bmp)
    }

    private fun setTopIcon(view: TextView, icon: android.graphics.drawable.Drawable) {
        view.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null)
    }

    private fun setupReelIcons() {
        val white = 0xFFFFFFFF.toInt()
        fun top(id: Int, data: String) = setTopIcon(findViewById(id), lineIcon(data, white))
        fun image(id: Int, data: String) =
            findViewById<android.widget.ImageView>(id).setImageDrawable(lineIcon(data, white, 26))

        top(R.id.btnFav, ICON_LIKE)
        top(R.id.btnCaption, "M12,3 C17,3 21,6.6 21,11 C21,15.4 17,19 12,19 C10.8,19 9.7,18.8 8.7,18.5 L4,21 L5,16.5 C3.7,15 3,13.1 3,11 C3,6.6 7,3 12,3 Z")
        top(R.id.btnShare, "M14,4 L21,11 L14,18 V14 C8,14 5,16 3,20 C3,13 7,8.5 14,8 Z")
        top(R.id.btnDownload, "M12,3 V15 M7,11 L12,16 L17,11 M4,21 H20")
        top(R.id.btnMore, "M5,12 H5.1 M12,12 H12.1 M19,12 H19.1")
        image(R.id.btnBack, "M20,12 H4 M10,6 L4,12 L10,18")
        image(R.id.btnSearch, "M4,11 C4,7.1 7.1,4 11,4 C14.9,4 18,7.1 18,11 C18,14.9 14.9,18 11,18 C7.1,18 4,14.9 4,11 Z M16,16 L21,21")
        image(R.id.btnProfile, "M8,8 C8,5.8 9.8,4 12,4 C14.2,4 16,5.8 16,8 C16,10.2 14.2,12 12,12 C9.8,12 8,10.2 8,8 Z M4,21 C5,15 19,15 20,21")

        val circle = android.graphics.drawable.GradientDrawable()
        circle.shape = android.graphics.drawable.GradientDrawable.OVAL
        circle.setColor(0xFF1877F2.toInt())
        findViewById<View>(R.id.tvAvatar).background = circle

        findViewById<View>(R.id.btnProfile).setOnClickListener { showSettings() }
        findViewById<View>(R.id.btnSearch).setOnClickListener {
            showHome()
            if (homeMode == 0) {
                goToMode(1)
                refreshHome()
            }
            etSearch.requestFocus()
            etSearch.post {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun showReelMenu() {
        val item = reelList.getOrNull(currentIndex) ?: return
        AlertDialog.Builder(this)
            .setItems(arrayOf("বিস্তারিত", "এডিট / রিনেইম", "ডিলিট")) { _, which ->
                when (which) {
                    0 -> showInfo(item)
                    1 -> showEditForm(item)
                    else -> confirmTrash(listOf(item.id)) { showHome() }
                }
            }
            .showT()
    }

    private fun showHome() {
        player.pause()
        musicPlayer.pause()
        tvSkip.visibility = View.GONE
        reelsLayout.visibility = View.GONE
        galleryLayout.visibility = View.VISIBLE
        applyImmersive(false)
        refreshHome()
    }

    private fun applyImmersive(on: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            c.hide(WindowInsetsCompat.Type.systemBars())
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun onThumbClick(pos: Int) {
        val item = shownItems.getOrNull(pos) ?: return
        if (selecting) {
            toggleSelect(item.id)
        } else {
            openReels(shownItems.toList(), pos)
        }
    }

    private fun onThumbLong(pos: Int) {
        val item = shownItems.getOrNull(pos) ?: return
        if (selecting) {
            toggleSelect(item.id)
        } else {
            showItemOptions(item)
        }
    }

    private fun toggleSelect(id: Long) {
        if (selectedIds.contains(id)) {
            selectedIds.remove(id)
        } else {
            selectedIds.add(id)
        }
        refreshHome(false)
    }

    private fun enterSelection(first: VideoEntry?) {
        selecting = true
        selectedIds.clear()
        if (first != null) selectedIds.add(first.id)
        tabBar.visibility = View.GONE
        selectBar.visibility = View.VISIBLE
        refreshHome(false)
    }

    private fun exitSelection() {
        if (!selecting) return
        selecting = false
        selectedIds.clear()
        selectBar.visibility = View.GONE
        tabBar.visibility = View.VISIBLE
        refreshHome()
    }

    private fun showItemOptions(item: VideoEntry) {
        val favLabel = if (item.fav) "পছন্দ থেকে বাদ দিন" else "পছন্দের তালিকায় যোগ করুন"
        AlertDialog.Builder(this)
            .setItems(
                arrayOf("একাধিক বাছুন", favLabel, "ডাউনলোড (ফোনে সেভ)", "শেয়ার", "এডিট / রিনেইম", "ডিলিট")
            ) { _, which ->
                when (which) {
                    0 -> enterSelection(item)
                    1 -> {
                        library.setFav(listOf(item.id), !item.fav)
                        refreshHome()
                    }
                    2 -> downloadMany(listOf(item))
                    3 -> shareVideo(item)
                    4 -> showEditForm(item)
                    else -> confirmTrash(listOf(item.id))
                }
            }
            .showT()
    }

    private fun confirmTrash(ids: List<Long>, onDone: () -> Unit = {}) {
        if (ids.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("ডিলিট করবেন?")
            .setMessage(
                "${ids.size}টি ভিডিও ট্র্যাশে যাবে। ৭ দিন পরে চিরতরে মুছে যাবে, তার আগে ট্র্যাশ থেকে ফিরিয়ে আনতে পারবেন।"
            )
            .setPositiveButton("ডিলিট") { _, _ ->
                library.trash(ids)
                if (selecting) exitSelection() else refreshHome()
                onDone()
            }
            .setNegativeButton("না", null)
            .showT()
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
                val i = reelList.indexOfFirst { it.id == item.id }
                if (i >= 0 && reelsLayout.visibility == View.VISIBLE) {
                    reelList[i] = reelList[i].copy(title = t, desc = etDesc.text.toString(), mute = cbMute.isChecked)
                    if (i == currentIndex) {
                        player.volume = if (cbMute.isChecked) 0f else 1f
                        updateSideButtons()
                    }
                }
                refreshHome()
            }
            .setNegativeButton("বাতিল", null)
            .showT()
    }

    private fun showInfo(item: VideoEntry) {
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setMessage(if (item.desc.isBlank()) "ডেসক্রিপশন নেই" else item.desc)
            .setPositiveButton("ঠিক আছে", null)
            .showT()
    }

    // ---------- শেয়ার ----------

    @Suppress("DEPRECATION")
    private fun sharedUris(i: Intent?): List<Uri> {
        if (i == null) return emptyList()
        if (i.action == Intent.ACTION_SEND) {
            val u: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            return if (u != null) listOf(u) else emptyList()
        }
        if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            val l: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= 33) {
                i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            }
            return l ?: emptyList()
        }
        return emptyList()
    }

    private fun onShareIntent(i: Intent) {
        val u = sharedUris(i)
        if (u.isNotEmpty()) {
            pendingShare = u
            handler.post {
                if (unlocked) takePendingShare()
            }
        }
    }

    private fun takePendingShare() {
        val uris = pendingShare
        pendingShare = emptyList()
        if (uris.isNotEmpty()) showImportForm(uris)
    }

    private fun shareVideo(item: VideoEntry) {
        if (item.uri.scheme != "file") {
            Toast.makeText(this, "শুধু অ্যাপে সেভ করা ভিডিও শেয়ার করা যায়", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val f = File(item.uri.path ?: "")
            val u = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            val i = Intent(Intent.ACTION_SEND)
            i.type = "video/*"
            i.putExtra(Intent.EXTRA_STREAM, u)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            skipLockOnce = true
            startActivity(Intent.createChooser(i, "ভিডিও শেয়ার করুন"))
        } catch (e: Exception) {
            Toast.makeText(this, "শেয়ার করা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- ডাউনলোড (Movies/SerialReels) ----------

    private fun mimeFor(ext: String): String = when (ext.lowercase()) {
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "avi" -> "video/x-msvideo"
        "m4v" -> "video/x-m4v"
        else -> "video/mp4"
    }

    private fun downloadOne(item: VideoEntry): Boolean {
        var created: Uri? = null
        try {
            val src = File(item.uri.path ?: return false)
            val ext = src.extension.ifEmpty { "mp4" }
            val safeTitle = item.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "video" }
            val values = ContentValues()
            values.put(MediaStore.Video.Media.DISPLAY_NAME, "$safeTitle.$ext")
            values.put(MediaStore.Video.Media.MIME_TYPE, mimeFor(ext))
            values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SerialReels")
            values.put(MediaStore.Video.Media.IS_PENDING, 1)

            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val newUri = contentResolver.insert(collection, values) ?: return false
            created = newUri
            val out = contentResolver.openOutputStream(newUri)
            if (out == null) {
                contentResolver.delete(newUri, null, null)
                return false
            }
            out.use { o ->
                src.inputStream().use { i -> i.copyTo(o) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(newUri, values, null, null)
            return true
        } catch (e: Exception) {
            try {
                created?.let { contentResolver.delete(it, null, null) }
            } catch (e2: Exception) {
            }
            return false
        }
    }

    private fun downloadMany(items: List<VideoEntry>) {
        val files = items.filter { it.id != 0L && it.uri.scheme == "file" }
        if (files.isEmpty()) {
            Toast.makeText(this, "শুধু অ্যাপে সেভ করা ভিডিও ডাউনলোড করা যায়", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(this, "এই সুবিধা Android 10 বা তার পরের ফোনে কাজ করে", Toast.LENGTH_LONG).show()
            return
        }
        tvBusy.text = "ডাউনলোড হচ্ছে... 0/${files.size}"
        tvBusy.visibility = View.VISIBLE
        Thread {
            var ok = 0
            for ((i, item) in files.withIndex()) {
                if (downloadOne(item)) ok++
                runOnUiThread {
                    tvBusy.text = "ডাউনলোড হচ্ছে... ${i + 1}/${files.size}"
                }
            }
            runOnUiThread {
                tvBusy.visibility = View.GONE
                val msg = if (ok == files.size) {
                    "${ok}টি ভিডিও Movies/SerialReels ফোল্ডারে সেভ হয়েছে"
                } else {
                    "${ok}টি হয়েছে, ${files.size - ok}টি হয়নি। ফোনে জায়গা আছে কিনা দেখুন"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    // ---------- ইম্পোর্ট ----------

    private fun showImportForm(preset: List<Uri> = emptyList()) {
        pendingVideos = preset
        pendingMusic = null
        val v = layoutInflater.inflate(R.layout.dialog_reel_form, null)
        val etTitle = v.findViewById<EditText>(R.id.etTitle)
        val etDesc = v.findViewById<EditText>(R.id.etDesc)
        val cbMute = v.findViewById<CheckBox>(R.id.cbMute)
        formVideoLabel = v.findViewById<TextView>(R.id.tvFormVideo)
        formMusicLabel = v.findViewById<TextView>(R.id.tvFormMusic)
        formTitle = etTitle
        if (preset.isNotEmpty()) {
            showPickedNames(preset)
        }
        v.findViewById<Button>(R.id.btnFormVideo).setOnClickListener {
            choosePickSource(0)
        }
        v.findViewById<Button>(R.id.btnFormMusic).setOnClickListener {
            skipLockOnce = true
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
                formTitle = null
            }
            .showT()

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

    private fun showPickedNames(uris: List<Uri>) {
        val names = uris.map { queryDisplayName(it) ?: "video.mp4" }
        formVideoLabel?.text = "${uris.size}টি ভিডিও বাছা হয়েছে\n" + names.joinToString("\n")
        formTitle?.isEnabled = names.size == 1
        formTitle?.setText(if (names.size == 1) names[0].substringBeforeLast('.') else "")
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
            var ok = 0
            var fail = 0
            for ((i, uri) in uris.withIndex()) {
                try {
                    val name = queryDisplayName(uri) ?: "video.mp4"
                    val base = name.substringBeforeLast('.', name)
                    val itemTitle = if (uris.size == 1 && title.isNotEmpty()) title else base
                    library.addItem(contentResolver, uri, name, music, musicName, itemTitle, desc, mute)
                    ok++
                } catch (e: Exception) {
                    fail++
                }
                runOnUiThread {
                    tvBusy.text = "ইম্পোর্ট হচ্ছে... ${i + 1}/${uris.size}"
                }
            }
            runOnUiThread {
                tvBusy.visibility = View.GONE
                val msg = if (fail == 0) "${ok}টি ভিডিও সেভ হয়েছে" else "${ok}টি হয়েছে, ${fail}টি হয়নি"
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refreshHome()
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
        mediaStoreName(uri)?.let { return it }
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
        applyImmersive(true)
        val s = start.coerceIn(0, reelList.size - 1)
        currentIndex = -1
        viewPager.setCurrentItem(s, false)
        playAt(s)
    }

    private fun playAt(index: Int) {
        if (index !in reelList.indices) return
        currentIndex = index
        seekBar.progress = 0
        val item = reelList[index]

        player.setMediaItem(MediaItem.fromUri(item.uri))
        player.volume = if (item.mute) 0f else 1f
        player.prepare()
        player.playWhenReady = true

        val music = item.musicUri
        if (music != null) {
            musicPlayer.setMediaItem(MediaItem.fromUri(music))
            musicPlayer.repeatMode = Player.REPEAT_MODE_ALL
            musicPlayer.prepare()
            musicPlayer.playWhenReady = true
        } else {
            musicPlayer.stop()
            musicPlayer.clearMediaItems()
        }

        updateSideButtons()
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

    private fun updateSideButtons() {
        val item = reelList.getOrNull(currentIndex)
        reelInfo.visibility = if (item == null) View.GONE else View.VISIBLE
        tvReelTitle.text = item?.title ?: ""
        findViewById<TextView>(R.id.tvAudio).text =
            if (item?.musicUri != null) "\u266B ব্যাকগ্রাউন্ড মিউজিক" else "\u266B অরিজিনাল অডিও"
        tvReelDesc.text = item?.desc ?: ""
        tvReelDesc.maxLines = 2
        tvReelDesc.visibility = if (item?.desc.isNullOrBlank()) View.GONE else View.VISIBLE
        if (item == null || item.id == 0L) {
            sideButtons.visibility = View.GONE
            return
        }
        sideButtons.visibility = View.VISIBLE
        val likeColor = if (item.fav) 0xFF4599FF.toInt() else 0xFFFFFFFF.toInt()
        btnFav.text = if (item.fav) "লাইকড" else "লাইক"
        btnFav.setTextColor(likeColor)
        setTopIcon(btnFav, lineIcon(ICON_LIKE, likeColor))
    }

    private fun toggleFav() {
        val item = reelList.getOrNull(currentIndex) ?: return
        if (item.id == 0L) return
        val newFav = !item.fav
        library.setFav(listOf(item.id), newFav)
        reelList[currentIndex] = item.copy(fav = newFav)
        updateSideButtons()
    }

    private fun skip(forward: Boolean) {
        val d = player.duration
        var pos = player.currentPosition + (if (forward) 10000L else -10000L)
        if (pos < 0L) pos = 0L
        if (d > 0 && pos > d) pos = d
        player.seekTo(pos)
        tvSkip.text = if (forward) "+১০ সেকেন্ড" else "-১০ সেকেন্ড"
        tvSkip.visibility = View.VISIBLE
        handler.removeCallbacks(hideSkip)
        handler.postDelayed(hideSkip, 700)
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

    // ---------- লাইফসাইকেল ----------

    override fun onStart() {
        super.onStart()
        if (skipLockOnce) {
            skipLockOnce = false
        } else if (unlocked && lastLeft != 0L &&
            SystemClock.elapsedRealtime() - lastLeft > 60000L
        ) {
            showLogin()
        }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
        musicPlayer.pause()
        lastLeft = SystemClock.elapsedRealtime()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(progressRunnable)
        handler.removeCallbacks(hideSkip)
        handler.removeCallbacks(lockTicker)
        player.release()
        musicPlayer.release()
    }

    private fun AlertDialog.Builder.showT(): AlertDialog {
        val d = this.show()
        activeDialog = d
        return d
    }

    // ---------- অ্যাডাপ্টার ----------

    private class VideoAdapter(
        private val items: List<VideoEntry>,
        private val onSingleTap: () -> Unit,
        private val onDoubleTapSide: (Boolean) -> Unit,
        private val onAttached: (VideoAdapter.VH) -> Unit
    ) : RecyclerView.Adapter<VideoAdapter.VH>() {

        class VH(val playerView: PlayerView) : RecyclerView.ViewHolder(playerView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val pv = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_video, parent, false) as PlayerView
            val detector = GestureDetector(
                parent.context,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(e: MotionEvent): Boolean = true

                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        onSingleTap()
                        return true
                    }

                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        onDoubleTapSide(e.x < pv.width / 2f)
                        return true
                    }
                }
            )
            pv.setOnTouchListener { _, ev ->
                detector.onTouchEvent(ev)
                true
            }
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
        private val isSelecting: () -> Boolean,
        private val isSelected: (Long) -> Boolean,
        private val onClick: (Int) -> Unit,
        private val onLong: (Int) -> Unit
    ) : RecyclerView.Adapter<ThumbAdapter.VH>() {

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val iv: ImageView = view.findViewById(R.id.ivThumb)
            val tv: TextView = view.findViewById(R.id.tvThumbTitle)
            val fav: TextView = view.findViewById(R.id.tvThumbFav)
            val dim: View = view.findViewById(R.id.vDim)
            val check: TextView = view.findViewById(R.id.tvThumbCheck)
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
            holder.fav.visibility = if (item.fav) View.VISIBLE else View.GONE
            val t = item.thumb
            if (t != null) {
                holder.iv.setImageURI(Uri.fromFile(t))
            } else {
                holder.iv.setImageDrawable(null)
            }
            val sel = isSelecting() && isSelected(item.id)
            holder.dim.visibility = if (sel) View.VISIBLE else View.GONE
            holder.check.visibility = if (isSelecting()) View.VISIBLE else View.GONE
            holder.check.text = if (sel) "✓" else "○"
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
