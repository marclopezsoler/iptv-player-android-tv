package app.finestra.tv

import app.finestra.tv.ui.Look
import app.finestra.tv.ui.Style
import app.finestra.tv.ui.View
import java.io.IOException
import coil3.request.ErrorResult
import coil3.intercept.Interceptor
import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.finestra.tv.catalog.*
import app.finestra.tv.source.Kind
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class FinestraApp : Application(), SingletonImageLoader.Factory {
    /** Refreshes outlive screens; nothing here runs once the app is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Finestra/1.0").build()) }.build()
    }
    private val secrets by lazy { KeystoreSecrets(this) }
    private val db by lazy { Db.open(this, secrets) }
    val repo by lazy { Repository(db.dao(), http, secrets, filesDir) }
    val prefs by lazy { Prefs(this) }
    val homeArt by lazy { HomeArt(this) }

    private var refreshing: Job? = null
    fun refresh(profile: Long, force: Boolean = false) {
        if (refreshing?.isActive == true && !force) return
        refreshing = scope.launch {
            repo.refresh(profile, force)
            repo.refreshGuide(profile, force)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        val shelf = HomeShelf(this, homeArt)
        scope.launch {
            delay(3000) // the first screen comes first
            combine(repo.dao.profiles().map { it.firstOrNull()?.id }.distinctUntilChanged(), snapshotFlow { prefs.homeShelf }) { p, on -> p.takeIf { on } }
                .flatMapLatest { p ->
                    if (p == null) flowOf(emptyList())
                    else combine(repo.dao.continuing(p), repo.dao.recentChannels(p), repo.dao.categories(p, Kind.LIVE), repo.refresh.map { it.version }.distinctUntilChanged()) { a, b, _, _ -> repo.shelf(a, b) }
                }
                .debounce(300).distinctUntilChanged()
                .collect { withContext(Dispatchers.IO) { shelf.show(it, (chosenLanguage(this@FinestraApp)?.let(::createConfigurationContext) ?: this@FinestraApp).getString(R.string.live)) } }
        }
    }

    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(webOnly); add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(100L * 1024 * 1024).build() }
        .allowRgb565(true)
        .crossfade(180)
        .build()
}

/** Artwork addresses come from the provider and may only lead to the web. */
private val webOnly = Interceptor { chain ->
    val data = chain.request.data
    if (data is String && !data.startsWith("http://", true) && !data.startsWith("https://", true)) ErrorResult(null, chain.request, IOException("not a web address")) else chain.proceed()
}

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var _audio by mutableStateOf(store.getString("audio", "")!!)
    /** Language code, or empty for the original track. */
    var audio: String get() = _audio; set(v) { _audio = v; store.edit().putString("audio", v).apply() }
    private var _subs by mutableStateOf(store.getString("subs", "")!!)
    /** Language code, or empty for none. */
    var subs: String get() = _subs; set(v) { _subs = v; store.edit().putString("subs", v).apply() }
    private var _subSize by mutableStateOf(store.getInt("subSize", 1))
    var subSize: Int get() = _subSize; set(v) { _subSize = v; store.edit().putInt("subSize", v).apply() }
    private var _matchRate by mutableStateOf(store.getBoolean("matchRate", true))
    var matchRate: Boolean get() = _matchRate; set(v) { _matchRate = v; store.edit().putBoolean("matchRate", v).apply() }
    private var _shelf by mutableStateOf(store.getBoolean("homeShelf", true))
    var homeShelf: Boolean get() = _shelf; set(v) { _shelf = v; store.edit().putBoolean("homeShelf", v).apply() }
    private var _preview by mutableStateOf(store.getBoolean("livePreview", true))
    var livePreview: Boolean get() = _preview; set(v) { _preview = v; store.edit().putBoolean("livePreview", v).apply() }
    var view: View get() = Look.view; set(v) { Look.view = v; store.edit().putString("view", v.name).apply() }
    var style: Style get() = Look.style; set(v) { Look.style = v; store.edit().putString("style", v.name).apply() }
    init {
        Look.view = View.entries.find { it.name == store.getString("view", null) } ?: View.DOCK
        Look.style = Style.entries.find { it.name == store.getString("style", null) } ?: Style.GLASS
    }
    private var _language by mutableStateOf(store.getString("language", "")!!)
    /** Language of the interface, or empty for the TV's own. */
    var language: String get() = _language; set(v) { _language = v; store.edit().putString("language", v).commit() }
    private var _decode by mutableStateOf(store.getBoolean("decode", false))
    var alwaysDecode: Boolean get() = _decode; set(v) { _decode = v; store.edit().putBoolean("decode", v).apply() }
}
