package top.fumiama.copymangaweb.activity

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.fumiama.copymangaweb.BuildConfig
import top.fumiama.copymangaweb.R
import top.fumiama.copymangaweb.activity.DlActivity.Companion.json
import top.fumiama.copymangaweb.activity.template.ToolsBoxActivity
import top.fumiama.copymangaweb.activity.viewmodel.MainViewModel
import top.fumiama.copymangaweb.databinding.ActivityMainBinding
import top.fumiama.copymangaweb.handler.MainHandler
import top.fumiama.copymangaweb.tool.MangaDlTools.Companion.wmdlt
import top.fumiama.copymangaweb.tool.SetDraggable
import top.fumiama.copymangaweb.tool.UrlManager
import top.fumiama.copymangaweb.web.JS
import top.fumiama.copymangaweb.web.JSHidden
import top.fumiama.copymangaweb.web.WebChromeClient
import java.lang.ref.WeakReference

class MainActivity: ToolsBoxActivity() {
    var uploadMessageAboveL: ValueCallback<Array<Uri>>? = null
    var saveUrlsOnly = false
    @Volatile var isPrefetching = false
    @Volatile var prefetchedData: String? = null
    @Volatile private var prefetchingFor: String? = null
    lateinit var mBinding: ActivityMainBinding
    private val mViewModel = MainViewModel()
    private var isStatusBarHidden = false
    private lateinit var gestureDetector: GestureDetector

    @SuppressLint("JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("app_settings", MODE_PRIVATE)
        val darkMode = prefs.getBoolean("dark_mode", false)
        if (darkMode) setTheme(R.style.Theme_App_Starting_Dark)
        installSplashScreen()
        super.onCreate(savedInstanceState)
        mBinding = ActivityMainBinding.inflate(layoutInflater)
        mBinding.mainViewModel = mViewModel
        mBinding.lifecycleOwner = this
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(mBinding.root)

        ViewCompat.setOnApplyWindowInsetsListener(mBinding.root) { v, insets ->
            // systemBars() 在三键/手势/HyperOS/Carbon 上都会报告真实占位；
            // tappableElement 在部分 ROM 会返回 0，导致手势条覆盖内容，故改为与 systemBars 取 max。
            val sys      = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout   = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val tappable = insets.getInsets(WindowInsetsCompat.Type.tappableElement())

            val topPad    = if (isStatusBarHidden) 0 else maxOf(sys.top, cutout.top)
            val bottomPad = maxOf(sys.bottom, tappable.bottom)
            val leftPad   = maxOf(sys.left, cutout.left, tappable.left)
            val rightPad  = maxOf(sys.right, cutout.right, tappable.right)

            v.setPadding(leftPad, topPad, rightPad, bottomPad)
            insets
        }

        wm = WeakReference(this)
        mh = MainHandler(Looper.myLooper()!!)

        mBinding.root.setBackgroundColor(if (darkMode) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        mBinding.w.applyDarkMode(darkMode)
        mBinding.wh.applyDarkMode(darkMode)
        if (darkMode) {
            window.statusBarColor = android.graphics.Color.BLACK
            WindowInsetsControllerCompat(window, mBinding.root).isAppearanceLightStatusBars = false
        }
        if (prefs.getBoolean("hide_status_bar", false)) { isStatusBarHidden = true; toggleStatusBar() }

        setupWebViews()
        val netInfo = toolsBox.netInfo
        if (netInfo == "无网络" || netInfo == "错误") {
            Toast.makeText(this, R.string.offline_hint, Toast.LENGTH_LONG).show()
        } else lifecycleScope.launch {
            if (!UrlManager.hasCachedUrl(this@MainActivity)) {
                // 首次启动：并发探测最快地址后再加载
                withContext(Dispatchers.IO) { UrlManager.probe(this@MainActivity) }
                mBinding.w.loadUrl(UrlManager.activeUrl)
            } else {
                // 后续启动：立即用缓存地址；后台确认其仍可用，失效才换源并重新加载
                UrlManager.init(this@MainActivity)
                mBinding.w.loadUrl(UrlManager.activeUrl)
                withContext(Dispatchers.IO) { UrlManager.failoverIfDead(this@MainActivity) }?.let {
                    loadSource(it)
                    Toast.makeText(
                        this@MainActivity,
                        "原网址无法访问，已切换至 ${UrlManager.getDisplayName(it)}，需重新登录",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        SetDraggable().apply {
            onto(mBinding.fabSettings, mBinding.fabGroup)
            onto(mBinding.fab, mBinding.fabGroup)
        }

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean { toggleStatusBar(); return true }
        })
        mBinding.w.setOnTouchListener { _, event -> gestureDetector.onTouchEvent(event); false }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (mBinding.w.canGoBack()) {
                    mBinding.w.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun setupWebViews() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        mBinding.w.apply {
            setWebViewClient("i.js")
            webChromeClient = WebChromeClient()
            loadJSInterface(JS())
        }
        mBinding.wh.apply {
            settings.userAgentString = getString(R.string.pc_ua)
            webChromeClient = WebChromeClient()
            setWebViewClient("h.js")
            loadJSInterface(JSHidden())
        }
    }

    /** 换源后立即让两个 WebView 都切到新网址 */
    fun loadSource(url: String) {
        loadVisibleUrl(url)
        loadHiddenUrl(url)
    }

    private fun toggleStatusBar() {
        isStatusBarHidden = !isStatusBarHidden
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (isStatusBarHidden) window.insetsController?.hide(WindowInsets.Type.statusBars())
            else window.insetsController?.show(WindowInsets.Type.statusBars())
        } else {
            @Suppress("DEPRECATION")
            if (isStatusBarHidden) window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        ViewCompat.requestApplyInsets(mBinding.root)
    }

    fun setStatusBarHidden(hidden: Boolean) { if (hidden != isStatusBarHidden) toggleStatusBar() }

    fun setTopOffset(dp: Int) {
        val px = (dp * resources.displayMetrics.density).toInt()
        mBinding.w.post { mBinding.w.setPadding(0, px, 0, 0) }
        mBinding.wh.post { mBinding.wh.setPadding(0, px, 0, 0) }
    }

    fun applyDarkMode(enabled: Boolean) {
        val js = if (enabled)
            "javascript:(function(){var e=document.getElementById('_dk');if(!e){e=document.createElement('style');e.id='_dk';document.head.appendChild(e);}e.textContent='html{filter:invert(1) hue-rotate(180deg)!important}img,video{filter:invert(1) hue-rotate(180deg)!important}'})();"
        else
            "javascript:(function(){var e=document.getElementById('_dk');if(e)e.remove();})();"
        mBinding.w.post { mBinding.w.loadUrl(js) }
        mBinding.w.applyDarkMode(enabled)
        mBinding.wh.applyDarkMode(enabled)
        val bgColor = if (enabled) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        mBinding.root.setBackgroundColor(bgColor)
        window.statusBarColor = if (enabled) android.graphics.Color.BLACK else android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, mBinding.root).isAppearanceLightStatusBars = !enabled
    }

    fun onSettingsFabClicked(v: View) { startActivity(Intent(this, SettingsActivity::class.java)) }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CHOOSER_RESULT_CODE) {  //处理返回的图片，并进行上传
            if (uploadMessageAboveL == null || resultCode != RESULT_OK) return
            data?.let {
                onActivityResultAboveL(requestCode, resultCode, it)
            }
        }
    }

    private fun onActivityResultAboveL(requestCode: Int, resultCode: Int, intent: Intent) {
        if (requestCode != FILE_CHOOSER_RESULT_CODE ||
            uploadMessageAboveL == null ||
            resultCode != RESULT_OK
        ) return
        intent.clipData?.let { clipData ->
            var results = arrayOf<Uri>()
            for (i in 0 until clipData.itemCount) {
                val item = clipData.getItemAt(i)
                results += item.uri
            }
            uploadMessageAboveL?.onReceiveValue(results)
            uploadMessageAboveL = null
        }
    }

    fun loadHiddenUrl(u: String) {
        mBinding.wh.apply { post {
            loadUrl(u)
        } }
    }

    fun loadVisibleUrl(u: String) {
        mBinding.w.post { mBinding.w.loadUrl(u) }
    }

    fun updateLoadProgress(p: Int) {
        lifecycleScope.launch { mViewModel.updateLoadProgress(p) }
    }

    fun setFab(content: String) {
        json = content
        lifecycleScope.launch {
            withContext(Dispatchers.Main) {
                mViewModel.setFabVisibility(true)
            }
        }
    }

    fun hideFab() {
        lifecycleScope.launch { mViewModel.setFabVisibility(false) }
    }

    fun onFabClicked(v: View) {
        // 下载完成通知会直接打开 DlListActivity，需先定位到下载根目录
        DlListActivity.currentDir = getExternalFilesDir("")
        startActivity(
            Intent(this, DlActivity::class.java).putExtra("title", getString(R.string.my_downloads))
        )
    }

    fun openImageChooserActivity() {
        // 调用自己的图库
        startActivityForResult(
            Intent.createChooser(
                Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*"), "Image Chooser"
            ), FILE_CHOOSER_RESULT_CODE
        )
    }

    fun callViewManga(content: String) {
        lifecycleScope.launch { withContext(Dispatchers.IO) {
            val listChapter = content.split('\n')
            if (listChapter.size < 3) return@withContext
            when {
                saveUrlsOnly -> {
                    var imgs = arrayOf<String>()
                    for(i in 3 until listChapter.size) imgs += listChapter[i]
                    wmdlt?.get()?.setChapterImages(listChapter[0].substringAfterLast(' '), imgs)
                }
                isPrefetching -> { isPrefetching = false; prefetchedData = content }
                else -> launchViewer(listChapter)
            }
        } }
    }

    fun callViewMangaFromPrefetch(content: String) {
        lifecycleScope.launch { withContext(Dispatchers.IO) {
            val listChapter = content.split('\n')
            if (listChapter.size >= 3) launchViewer(listChapter)
        } }
    }

    private suspend fun launchViewer(listChapter: List<String>) {
        val imgs = Array(maxOf(0, listChapter.size - 3)) { listChapter[it + 3] }
        withContext(Dispatchers.Main) {
            startActivity(
                Intent(this@MainActivity, ViewMangaActivity::class.java)
                    .putExtra(ViewMangaActivity.EXTRA_TITLE, listChapter[0].substringBeforeLast(' '))
                    .putExtra(ViewMangaActivity.EXTRA_NEXT_CHAPTER_URL, listChapter[1].let { if(it == "null") null else it })
                    .putExtra(ViewMangaActivity.EXTRA_PREV_CHAPTER_URL, listChapter[2].let { if(it == "null") null else it })
                    .putExtra(ViewMangaActivity.EXTRA_IMG_URLS, imgs)
            )
        }
    }

    fun prefetchChapter(mobileUrl: String) {
        if (prefetchingFor == mobileUrl) return
        prefetchingFor = mobileUrl
        prefetchedData = null
        val pcUrl = UrlManager.toPcUrl(mobileUrl)
        if (pcUrl.isNotEmpty()) {
            isPrefetching = true
            loadHiddenUrl(pcUrl)
            mBinding.root.postDelayed({
                if (isPrefetching) { isPrefetching = false }
            }, 60_000L)
        }
    }

    fun consumePrefetchedData(): String? {
        val d = prefetchedData
        prefetchedData = null
        prefetchingFor = null
        isPrefetching = false
        return d
    }

    override fun onDestroy() {
        mh?.clear()
        super.onDestroy()
    }

    companion object {
        const val FILE_CHOOSER_RESULT_CODE = 1
        var wm: WeakReference<MainActivity>? = null
        var mh: MainHandler? = null
    }
}