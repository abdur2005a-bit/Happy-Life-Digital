package com.cleantv.signage
import android.app.Activity
import android.net.Uri
import android.os.*
import android.view.*
import android.widget.TextView
import android.widget.VideoView

class MainActivity : Activity() {
    private lateinit var videoView: VideoView
    private lateinit var emptyMessage: TextView
    private lateinit var uploadServer: LocalUploadServer
    private val playlist = mutableListOf<Uri>()
    private var currentIndex = 0
    private val handler = Handler(Looper.getMainLooper())
    private var taps = 0
    private val resetTaps = Runnable { taps = 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        videoView = findViewById(R.id.videoView)
        emptyMessage = findViewById(R.id.emptyMessage)
        enterImmersive()
        try { startLockTask() } catch (_: Exception) {}
        uploadServer = LocalUploadServer(this, 8080) { loadPlaylist(); currentIndex = 0; setupPlayer() }
        uploadServer.start()
        loadPlaylist()
        setupPlayer()
    }

    override fun onResume() {
        super.onResume(); enterImmersive()
        if (playlist.isNotEmpty() && !videoView.isPlaying) videoView.setVideoURI(playlist[currentIndex])
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) enterImmersive() }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); uploadServer.stop(); super.onDestroy() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() {}

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            taps++; handler.removeCallbacks(resetTaps); handler.postDelayed(resetTaps, 2000)
            if (taps >= 5) { taps = 0; try { stopLockTask() } catch (_: Exception) {}; finish(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun enterImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    private fun loadPlaylist() {
        playlist.clear()
        uploadServer.adsDir().listFiles { f -> f.isFile && f.extension.equals("mp4", true) }
            ?.sortedBy { it.name.lowercase() }?.forEach { playlist.add(Uri.fromFile(it)) }
    }

    private fun setupPlayer() {
        if (playlist.isEmpty()) {
            videoView.visibility = View.GONE
            emptyMessage.visibility = View.VISIBLE
            emptyMessage.text = "Upload video from phone:\nhttp://${uploadServer.getLocalIpAddress()}:8080"
            return
        }
        emptyMessage.visibility = View.GONE; videoView.visibility = View.VISIBLE
        videoView.setOnPreparedListener { mp -> mp.isLooping = playlist.size == 1; videoView.start() }
        videoView.setOnCompletionListener {
            if (playlist.size > 1) { currentIndex = (currentIndex + 1) % playlist.size; videoView.setVideoURI(playlist[currentIndex]) }
        }
        videoView.setOnErrorListener { _, _, _ ->
            handler.postDelayed({
                if (playlist.isNotEmpty()) {
                    if (playlist.size > 1) currentIndex = (currentIndex + 1) % playlist.size
                    videoView.setVideoURI(playlist[currentIndex])
                }
            }, 3000); true
        }
        videoView.setVideoURI(playlist[currentIndex])
    }
}
