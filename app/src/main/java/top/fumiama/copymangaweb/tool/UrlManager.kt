package top.fumiama.copymangaweb.tool

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL

object UrlManager {
    val candidates = listOf(
        "https://www.copy5000.com",
        "https://www.copy7000.com",
        "https://www.copy3000.com",
        "https://www.2026copy.com",
        "https://www.copy4000.com",
        "https://www.mangacopy.com",
    )

    val allowedPrefixes: List<String> by lazy {
        candidates + candidates.map { it.replace("://www.", "://") }
    }

    private const val PREF_NAME = "url_manager"
    private const val KEY_ACTIVE_URL = "active_url"
    private const val KEY_LAST_PROBE_SUMMARY = "last_probe_summary"
    private const val KEY_LAST_LOADING_PROFILE = "last_loading_profile"
    private const val KEY_MANUAL_OVERRIDE_URL = "manual_override_url"
    private const val TAG = "UrlManager"

    data class SourceDescriptor(
        val url: String,
        val title: String,
        val note: String,
    )

    data class ProbeMetrics(
        val faviconMs: Long,
        val rank: Int,
        val success: Boolean,
    )

    data class ProbeResult(
        val bestUrl: String,
        val bestMetrics: ProbeMetrics,
        val metricsByUrl: Map<String, ProbeMetrics>,
    )

    private val descriptors = listOf(
        SourceDescriptor("https://www.copy5000.com", "copy5000", "官方最新·大陆推荐"),
        SourceDescriptor("https://www.copy7000.com", "copy7000", "官方分享地址"),
        SourceDescriptor("https://www.copy3000.com", "copy3000", "大陆备用"),
        SourceDescriptor("https://www.2026copy.com", "2026copy", "大陆备用"),
        SourceDescriptor("https://www.copy4000.com", "copy4000", "大陆备用"),
        SourceDescriptor("https://www.mangacopy.com", "mangacopy", "国际线路"),
    )

    @Volatile
    var activeUrl: String = candidates[0]
        private set

    val comicDetailUrl: String get() = "$activeUrl/comic"

    fun toPcUrl(mobileUrl: String): String = when {
        mobileUrl.contains("/comicContent/") ->
            "$comicDetailUrl/${mobileUrl.substringAfter("comicContent/").substringBefore("/")}/chapter/${mobileUrl.substringAfterLast("/")}"
        else -> ""
    }

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        var manual = prefs.getString(KEY_MANUAL_OVERRIDE_URL, null)
        if (manual != null && manual !in candidates) {
            // 手动选过的源已下线：退回自动模式，避免一直卡在死链上
            prefs.edit().remove(KEY_MANUAL_OVERRIDE_URL).apply()
            manual = null
        }
        val cached = manual ?: prefs.getString(KEY_ACTIVE_URL, null)
        if (cached != null) {
            activeUrl = cached
            Log.d(TAG, "init: loaded cached url = $activeUrl")
        }
        if (!prefs.contains(KEY_LAST_LOADING_PROFILE)) {
            prefs.edit().putString(KEY_LAST_LOADING_PROFILE, normalProfile()).apply()
        }
    }

    fun hasCachedUrl(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .contains(KEY_ACTIVE_URL)

    fun getLastProbeSummary(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_PROBE_SUMMARY, "") ?: ""

    fun getLoadingProfile(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_LOADING_PROFILE, normalProfile())
            ?: normalProfile()

    fun isManualOverrideEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .contains(KEY_MANUAL_OVERRIDE_URL)

    fun getManualOverrideUrl(context: Context): String? =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_OVERRIDE_URL, null)

    fun getSourceDescriptors(): List<SourceDescriptor> = descriptors

    fun getDisplayName(url: String): String {
        val descriptor = descriptors.firstOrNull { it.url == url }
        return if (descriptor != null) "${descriptor.title}（${descriptor.note}）" else url
    }

    fun formatSourceLine(url: String, metrics: ProbeMetrics?, selected: Boolean): String {
        val prefix = if (selected) "当前使用" else "候选"
        if (metrics == null || !metrics.success) return "$prefix ${getDisplayName(url)} 排名=不可用 主页=FAIL"
        return "$prefix ${getDisplayName(url)} 排名=${metrics.rank} 主页=${displayMs(metrics.faviconMs)}"
    }

    fun setManualOverride(context: Context, url: String) {
        activeUrl = url
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MANUAL_OVERRIDE_URL, url)
            .apply()
    }

    fun setManualLoadingProfile(context: Context, profile: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_LOADING_PROFILE, profile)
            .apply()
    }

    fun clearManualOverride(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_MANUAL_OVERRIDE_URL).apply()
        activeUrl = prefs.getString(KEY_ACTIVE_URL, candidates[0]) ?: candidates[0]
    }

    fun buildInjectedConfigScript(context: Context): String {
        val profile = getLoadingProfile(context)
        return "window.__CM_SOURCE_PROFILE='" + profile + "';window.__CM_ACTIVE_URL='" + activeUrl + "';"
    }

    suspend fun probeDetailed(context: Context): ProbeResult = coroutineScope {
        Log.d(TAG, "probe: start, candidates = $candidates")
        val rawResults = candidates.map { url ->
            async(Dispatchers.IO) {
                url to measureSource(url)
            }
        }.map { it.await() }
        val ranked = rawResults.sortedWith(
            compareBy<Pair<String, ProbeMetrics>> { !it.second.success }
                .thenBy { if (it.second.success) it.second.faviconMs else Long.MAX_VALUE }
        ).mapIndexed { index, pair ->
            pair.first to pair.second.copy(rank = if (pair.second.success) index + 1 else 0)
        }

        val best = ranked
            .filter { it.second.success }
            .minByOrNull { it.second.rank }
            ?: (candidates[0] to ProbeMetrics(Long.MAX_VALUE, 0, false))

        val summary = buildSummary(best.first, ranked.toMap())

        withContext(Dispatchers.Main) {
            activeUrl = best.first
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_URL, best.first)
            .putString(KEY_LAST_PROBE_SUMMARY, summary)
            .remove(KEY_MANUAL_OVERRIDE_URL)
            .apply()
        Log.d(TAG, "probe: best = ${best.first}")
        ProbeResult(
            bestUrl = best.first,
            bestMetrics = best.second,
            metricsByUrl = ranked.toMap(),
        )
    }

    suspend fun inspectSources(context: Context): ProbeResult = coroutineScope {
        Log.d(TAG, "inspect: start, candidates = $candidates")
        val rawResults = candidates.map { url ->
            async(Dispatchers.IO) {
                url to measureSource(url)
            }
        }.map { it.await() }
        val ranked = rawResults.sortedWith(
            compareBy<Pair<String, ProbeMetrics>> { !it.second.success }
                .thenBy { if (it.second.success) it.second.faviconMs else Long.MAX_VALUE }
        ).mapIndexed { index, pair ->
            pair.first to pair.second.copy(rank = if (pair.second.success) index + 1 else 0)
        }
        val current = activeUrl
        val currentMetrics = ranked.toMap()[current] ?: ProbeMetrics(Long.MAX_VALUE, 0, false)
        ProbeResult(
            bestUrl = current,
            bestMetrics = currentMetrics,
            metricsByUrl = ranked.toMap(),
        )
    }

    /**
     * 启动时在后台确认当前源仍可用。登录状态按域名保存，换源等于掉登录，
     * 所以只有当前源连续两次探测失败、且另有可用源时才切换。
     * @return 切换后的新源；无需切换（含手动模式）时返回 null
     */
    suspend fun failoverIfDead(context: Context): String? = coroutineScope {
        val current = activeUrl
        if (isManualOverrideEnabled(context) || measureSource(current).success) return@coroutineScope null
        val metrics = candidates.map { url -> async(Dispatchers.IO) { url to measureSource(url) } }
            .associate { it.await() }
        val next = pickFailover(current, metrics) ?: return@coroutineScope null
        withContext(Dispatchers.Main) {
            // 探测期间用户可能已在设置里自行换源，以用户的选择为准
            if (activeUrl != current || isManualOverrideEnabled(context)) return@withContext null
            activeUrl = next
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_URL, next)
                .remove(KEY_LAST_PROBE_SUMMARY)
                .apply()
            Log.d(TAG, "failover: $current -> $next")
            next
        }
    }

    /** 当前源可用则返回 null，否则返回其余可用源中最快的一个（没有则为 null） */
    internal fun pickFailover(current: String, metrics: Map<String, ProbeMetrics>): String? {
        if (metrics[current]?.success == true) return null
        return metrics.filter { it.key != current && it.value.success }
            .minByOrNull { it.value.faviconMs }?.key
    }

    suspend fun probe(context: Context): String = probeDetailed(context).bestUrl

    fun markCurrentFailed(context: Context) {
        Log.d(TAG, "markCurrentFailed: clearing cached url")
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY_ACTIVE_URL).apply()
    }

    private fun measureSource(url: String): ProbeMetrics {
        val faviconMs = probeEndpoint("$url/favicon.ico", "HEAD")
        val success = faviconMs < Long.MAX_VALUE
        Log.d(TAG, "probe: $url favicon=${displayMs(faviconMs)}")
        return ProbeMetrics(
            faviconMs = faviconMs,
            rank = 0,
            success = success,
        )
    }

    private fun probeEndpoint(target: String, method: String): Long {
        val start = System.currentTimeMillis()
        return try {
            (URL(target).openConnection() as HttpURLConnection).run {
                requestMethod = method
                instanceFollowRedirects = false // 只看站点自身的响应，不受图标 CDN 影响
                connectTimeout = 3000
                readTimeout = 3000
                setRequestProperty("User-Agent", "Mozilla/5.0")
                connect()
                if (responseCode !in 200..399) {
                    disconnect()
                    return Long.MAX_VALUE
                }
                if (method == "GET") {
                    BufferedInputStream(inputStream).use { input ->
                        val buffer = ByteArray(256)
                        input.read(buffer)
                    }
                }
                disconnect()
            }
            System.currentTimeMillis() - start
        } catch (e: Exception) {
            Long.MAX_VALUE
        }
    }

    private fun normalProfile(): String = "fast"

    private fun buildSummary(bestUrl: String, metricsByUrl: Map<String, ProbeMetrics>): String {
        val header = if (metricsByUrl[bestUrl] != null)
            formatSourceLine(bestUrl, metricsByUrl[bestUrl], true)
        else
            "当前使用 ${getDisplayName(bestUrl)}"
        val details = candidates.joinToString("\n") { url ->
            if (url == bestUrl) return@joinToString header
            val metrics = metricsByUrl[url]
            if (metrics == null) formatSourceLine(url, null, false)
            else formatSourceLine(url, metrics, false)
        }
        return details
    }

    private fun displayMs(value: Long): String {
        return if (value >= Long.MAX_VALUE) "FAIL" else "${value}ms"
    }
}
