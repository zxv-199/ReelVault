package com.github.avbox.osc.ui.tv

import com.github.avbox.osc.R

import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.leanback.app.RowsSupportFragment
import androidx.leanback.widget.*
import com.github.avbox.osc.api.AppBootstrap
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.ui.LivePlayActivity
import com.github.avbox.osc.ui.PartitionListActivity
import com.github.avbox.osc.ui.SearchActivity
import com.github.avbox.osc.ui.SearchViewModel
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.page.*
import com.github.avbox.osc.ui.page.VodCardTarget
import com.github.avbox.osc.ui.page.resolveVodCardTarget
import com.github.avbox.osc.util.PermissionHelper
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class TvHomeActivity : BaseActivity() {

    private var autoSiteTries = 0
    private var lastAutoTryAt = 0L
    private val home by lazy { ViewModelProvider(this)[HomeViewModel::class.java] }
    private val history by lazy { ViewModelProvider(this)[HistoryViewModel::class.java] }
    private val collects by lazy { ViewModelProvider(this)[CollectViewModel::class.java] }
    private val search by lazy { ViewModelProvider(this)[SearchViewModel::class.java] }
    private val config by lazy {
        ViewModelProvider(this, ConfigManageViewModel.defaultFactory())[ConfigManageViewModel::class.java]
    }
    private val rows = RowsSupportFragment()
    private val rowAdapter = ArrayObjectAdapter(ListRowPresenter(FocusHighlight.ZOOM_FACTOR_SMALL, false).apply {
        headerPresenter = null
        setSelectEffectEnabled(true)
    })
    private val rails = linkedMapOf<String, Pair<ListRow, ArrayObjectAdapter>>()
    private lateinit var hero: TvHeroView
    private lateinit var status: TextView
    private lateinit var navigation: LinearLayout
    private lateinit var categoryNavigation: LinearLayout
    private var topBarView: View? = null
    private lateinit var drawer: FrameLayout
    private lateinit var drawerScrim: View
    private lateinit var drawerHandle: View
    private lateinit var menuButton: View
    private var drawerOpen = false
    private var drawerWidthPx = 0
    private var categoryKeys: List<String> = emptyList()
    private var section = 0
    private var selectedSort: String? = null
    private var initialFocusTaken = false

    override fun onResume() {
        super.onResume()
        cattv.update.TvUpdate.check(this)
    }

    override fun keepStatusBarHidden() = true

    /**
     * On the real remote the cursor often sits on the brand or a top tab, where DOWN has no
     * neighbour and simply does nothing. Always fall through into the poster wall instead.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && !drawerOpen) {
            val focused = currentFocus
            val wall = rows.view
            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                if (focused != null && topBarView != null && isInside(focused, topBarView!!)) {
                    wall?.requestFocus()
                    return true
                }
            }
            // Up from the first row must reach the header; otherwise the wall is a one-way street.
            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP &&
                wall is ViewGroup && focused != null && isInside(focused, wall) && isTopRow(focused, wall)) {
                (categoryNavigation.getChildAt(0) ?: menuButton)?.requestFocus()
                return true
            }
        }

        // From the first poster row there is nothing above, so UP used to be swallowed. Send it
        // back to the category bar instead of leaving the cursor stuck.
        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
            event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP && !drawerOpen) {
            val focused = currentFocus
            val wall = rows.view
            if (focused != null && wall != null && isInside(focused, wall) && rows.selectedPosition == 0) {
                categoryNavigation.getChildAt(0)?.let { chip -> chip.requestFocus(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** True when the focused card belongs to the first poster row. */
    private fun isTopRow(focused: View, wall: ViewGroup): Boolean {
        var node: android.view.ViewParent? = focused.parent
        while (node != null) {
            if (node is HorizontalGridView) {
                return node.parent === wall && wall.indexOfChild(node) == 0
            }
            node = node.parent
        }
        return false
    }

    private fun isInside(child: View, parent: View): Boolean {
        var node: android.view.ViewParent? = child.parent
        while (node != null) {
            if (node === parent) return true
            node = node.parent
        }
        return false
    }

    override fun init() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(20, 20, 20))
        }
        hero = TvHeroView(this, lifecycleScope)
        root.addView(hero, FrameLayout.LayoutParams(-1, -1))
        // Netflix-style: the backdrop stays as a very dim texture, never competing with text or posters.
        root.addView(View(this).apply { setBackgroundColor(0xE6141414.toInt()) }, FrameLayout.LayoutParams(-1, -1))
        navigation = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(16), dp(24))
            gravity = Gravity.TOP
        }
        navigation.addView(navAction("⌂") { showRecommended(); closeDrawer() }, LinearLayout.LayoutParams(-2, dp(60)))
        listOf(6 to R.string.tv_ui_008, 1 to R.string.tv_ui_003, 2 to R.string.tv_ui_004, 3 to R.string.tv_ui_005, 4 to R.string.tv_ui_006, 5 to R.string.tv_ui_007, 7 to R.string.tv_ui_009).forEach { (index, resource) ->
            val text = getString(resource)
            navigation.addView(navAction(text) {
                when (index) {
                    0 -> { section = 0; rails.clear(); rowAdapter.clear(); renderHome() }
                    1 -> showSearch()
                    2 -> { section = 2; showRecords() }
                    3 -> { section = 3; showRecords() }
                    4 -> showSources()
                    5 -> showSites()
                    6 -> startActivity(Intent(this, LivePlayActivity::class.java))
                    7 -> TvSettingsDialog(this,
                        onSources = { showSources() },
                        onTmdb = { TvTmdbDialog(this, config).show() },
                        onLiveSources = { showSources(false) },
                        sourceAddress = { vod -> if (vod) config.activeUrl.value else config.liveActiveUrl.value },
                        editSource = { vod -> showSourcePairing(vod, { showSources(vod) }, config::commitAdd) },
                    ).show()
                    8 -> { section = 0; home.reload() }
                }
                closeDrawer()
            }, LinearLayout.LayoutParams(-2, dp(60)).apply { bottomMargin = dp(10) })
        }
        // Main content column: persistent brand at the upper left, category chips, then the two-axis grid.
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Brand sits flush at the very left of the bar; the menu button follows it.
        val homeBrand = label(getString(R.string.app_name), 22f).apply {
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFE50914.toInt())
            setPadding(dp(28), 0, dp(10), 0)
        }
        menuButton = action("☰") { openDrawer() }
        topBar.addView(homeBrand, LinearLayout.LayoutParams(-2, dp(64)))
        topBar.addView(menuButton, LinearLayout.LayoutParams(dp(56), dp(40)).apply {
            leftMargin = dp(2)
            rightMargin = dp(14)
        })
        categoryNavigation = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(18), dp(32), dp(6))
        }
        val categories = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(categoryNavigation)
        }
        topBar.addView(categories, LinearLayout.LayoutParams(0, dp(64), 1f))
        content.addView(topBar, LinearLayout.LayoutParams(-1, dp(64)))
        topBarView = topBar
        status = label(getString(R.string.tv_ui_011), 16f)
        status.setPadding(dp(32), 0, dp(32), 0)
        status.setTextColor(Color.argb(165, 255, 255, 255))
        status.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(13).toFloat())
        // Raw fetch exceptions are long; keep this to a single readable line instead of overlapping.
        status.maxLines = 1
        status.ellipsize = android.text.TextUtils.TruncateAt.END
        content.addView(status, LinearLayout.LayoutParams(-1, dp(30)))
        val frame = FrameLayout(this).apply { id = View.generateViewId() }
        content.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        // Fill the screen: a fixed 640dp column was taller than the 540dp panel and pushed the header off-screen.
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        // The phone page underneath still holds a search field and buttons. Left focusable it can
        // swallow a D-pad press and pop the old search dialog, so the remote never reaches our cards.
        findViewById<View>(com.github.avbox.osc.R.id.compose_view)?.let { phone ->
            phone.isFocusable = false
            (phone as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R &&
            !PermissionHelper.isStorageGranted(this)) {
            PermissionHelper.requestStorage(this) { _, _ -> }
        }
        rows.adapter = rowAdapter
        rows.setOnItemViewClickedListener { _, item, _, _ ->
            when (item) {
                is Movie.Video -> openCard(item)
                is TvCommand -> item.run()
            }
        }
        rows.setOnItemViewSelectedListener { _, item, rowHolder, _ ->
            normalizeRows()
            if (item is Movie.Video) {
                hero.bind(item)
                autoLoadMoreFor(item)
            }
        }
        supportFragmentManager.beginTransaction().replace(frame.id, rows).commitNow()
        buildDrawer(root)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(home.rec, home.partitions, home.pageLoading, AppBootstrap.state) { _, _, _, _ -> Unit }
                        .collect {
                            if (section == 0) renderHome()
                            else if (section == 4) renderCategory()
                        }
                }
                launch { history.items.collect { if (section == 2) showRecords() } }
                launch { collects.items.collect { if (section == 3) showRecords() } }
                launch { combine(search.results, search.running) { _, _ -> Unit }
                    .collect { if (section == 5) renderSearch() } }
                launch { home.pageErrorEvents.collect { status.text = it } }
                launch { home.actionMessages.collect { Toast.makeText(this@TvHomeActivity, it, Toast.LENGTH_LONG).show() } }
                launch { config.toastEvent.collect { message ->
                    if (message != null) {
                        Toast.makeText(this@TvHomeActivity, message, Toast.LENGTH_LONG).show()
                        config.clearToast()
                    }
                } }
            }
        }
        AppBootstrap.start()
        pinWorkingHomeSource()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawerOpen) {
                    closeDrawer()
                } else if (rows.view?.hasFocus() == true) {
                    // First back: leave the wall and land on the category the viewer came from.
                    focusCurrentChip()
                } else if (section != 0) {
                    section = 0
                    rails.clear()
                    rowAdapter.clear()
                    renderHome()
                    focusCurrentChip()
                } else if (!categoryNavigation.hasFocus() && !menuButton.hasFocus()) {
                    focusCurrentChip()
                } else {
                    AlertDialog.Builder(this@TvHomeActivity).setMessage(getString(R.string.tv_ui_012))
                        .setPositiveButton(getString(R.string.tv_ui_013)) { _, _ -> finish() }
                        .setNegativeButton(getString(R.string.tv_ui_014), null).show()
                }
            }
        })
        // Start on content rather than the hidden drawer grip; a red ring there on first frame reads as a bug.
        rows.view?.post {
            val target = rows.view?.takeIf { it.hasFocusable() } ?: menuButton
            target.requestFocus()
        }
        intent.getStringExtra("tv_search")?.let(::startSearch)
    }

    // --- Hidden drawer: collapsed to a small left-edge handle, slides out on demand ---
    private fun buildDrawer(root: FrameLayout) {
        drawerWidthPx = dp(272)
        drawerScrim = View(this).apply {
            setBackgroundColor(0x99000000.toInt())
            alpha = 0f
            visibility = View.GONE
            isClickable = true
            setOnClickListener { closeDrawer() }
        }
        root.addView(drawerScrim, FrameLayout.LayoutParams(-1, -1))
        drawer = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(22, 22, 26))
            translationX = -drawerWidthPx.toFloat()
            elevation = dp(12).toFloat()
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        inner.addView(navigation, LinearLayout.LayoutParams(-1, -2))
        drawer.addView(inner, FrameLayout.LayoutParams(-1, -1))
        root.addView(drawer, FrameLayout.LayoutParams(drawerWidthPx, -1, Gravity.START))
        // The old focusable left-edge grip kept stealing focus mid-scroll. The menu now lives in
        // the top bar as an explicit button, so this view is just a non-focusable placeholder.
        drawerHandle = View(this).apply {
            visibility = View.GONE
            isFocusable = false
            isClickable = false
        }
        // Guarantee the drawer starts hidden even before the first layout pass settles.
        root.post { drawer.translationX = -drawerWidthPx.toFloat() }
    }

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        drawerScrim.visibility = View.VISIBLE
        drawerScrim.animate().alpha(1f).setDuration(200).start()
        drawer.animate().translationX(0f).setDuration(220).withEndAction {
            if (navigation.childCount > 1) navigation.getChildAt(1).requestFocus()
        }.start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        drawerScrim.animate().alpha(0f).setDuration(200).withEndAction {
            drawerScrim.visibility = View.GONE
        }.start()
        drawer.animate().translationX(-drawerWidthPx.toFloat()).setDuration(220).withEndAction {
            val target = rows.view?.takeIf { it.hasFocusable() }
            if (target != null) target.requestFocus() else menuButton.requestFocus()
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("tv_search")?.let(::startSearch)
    }

    private fun showSearch() {
        val input = EditText(this).apply { hint = getString(R.string.tv_ui_015); setSingleLine() }
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.tv_ui_016)).setView(input)
            .setPositiveButton(getString(R.string.tv_ui_003), null).setNegativeButton(getString(R.string.tv_ui_014), null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val query = input.text.toString().trim()
                if (query.isEmpty()) input.error = getString(R.string.tv_ui_017)
                else { startSearch(query); dialog.dismiss() }
            }
        }
        dialog.show()
    }

    private fun startSearch(query: String) {
        section = 5
        rails.clear()
        rowAdapter.clear()
        search.search(query)
        renderSearch()
    }

    private fun renderSearch() {
        val results = search.results.value
        status.text = "${search.searchedTitle.value} · " +
            if (search.running.value) getString(R.string.tv_ui_018) else getString(R.string.tv_ui_019, results.sumOf { it.videos.size })
        results.filter { it.videos.isNotEmpty() }.forEach { result ->
            updateRail("search:${result.sourceKey}", result.sourceName, result.videos)
        }
    }

    private fun renderHome() {
        val boot = AppBootstrap.state.value
        status.text = when (boot) {
            is AppBootstrap.Boot.Loading -> getString(R.string.tv_ui_020)
            is AppBootstrap.Boot.Error -> {
                android.util.Log.e("ReelVault", "config load failed: " + boot.msg)
                getString(R.string.tv_ui_061)
            }
            is AppBootstrap.Boot.Ready -> {
                val name = home.currentSource.value?.name.orEmpty()
                if (home.pageLoading.value) getString(R.string.tv_ui_022, name)
                else if (home.rec.value.videos.isEmpty() && home.partitions.value.none { it.videos.isNotEmpty() })
                    getString(R.string.tv_ui_023, name)
                else getString(R.string.tv_ui_024, name)
            }
        }
        if (boot is AppBootstrap.Boot.Error) {
            updateRail("recovery", getString(R.string.tv_ui_025), listOf(
                TvCommand(getString(R.string.tv_ui_026)) { AppBootstrap.retry() },
                TvCommand(getString(R.string.tv_ui_027)) { showSources() },
                TvCommand(getString(R.string.tv_ui_028)) { AppBootstrap.continueOffline() },
            ))
            return
        }
        removeRail("recovery")
        val sorts = home.sorts.value
        val recommended = home.rec.value.videos
        val keys = listOf("recommended:${recommended.isNotEmpty()}") + sorts.map { "${it.id}:${it.name}" }
        if (categoryKeys != keys) {
            categoryKeys = keys
            categoryNavigation.removeAllViews()
            if (recommended.isNotEmpty()) {
                categoryNavigation.addView(action(getString(R.string.tv_ui_030), ::showRecommended),
                    LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(14) })
            }
            sorts.forEach { sort ->
                categoryNavigation.addView(action(sort.name.orEmpty()) {
                    openCategory(sort.id.orEmpty())
                }, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(14) })
            }
        }
        val firstPartition = home.partitions.value.firstOrNull { it.videos.isNotEmpty() }
        val videos = recommended.ifEmpty { firstPartition?.videos.orEmpty() }
        selectCategoryChip(if (recommended.isNotEmpty()) null else firstPartition?.sort?.id)
        // Recommended is laid out as fixed rows of six, so left/right ends at the row edge and
        // up/down always moves to the next row instead of scrolling sideways forever.
        if (videos.isNotEmpty()) autoSiteTries = 0
        renderGrid("home", videos)
        if (videos.isEmpty() && boot is AppBootstrap.Boot.Ready && !home.pageLoading.value) {
            updateRail("empty", "这个站点没有返回内容", listOf(
                TvCommand("换下一个站点") { autoSwitchSite(force = true) },
                TvCommand("重试接口") { AppBootstrap.retry() },
            ))
            autoSwitchSite()
        } else {
            removeRail("empty")
        }
        val first = videos.firstOrNull()
        if (!hero.hasVideo && first != null) hero.bind(first)
    }

    private fun updateRail(key: String, title: String, items: List<Any>) {
        val existing = rails[key]
        if (existing != null) {
            existing.second.setItems(items, TvItemDiff)
        } else {
            val adapter = ArrayObjectAdapter(TvCardPresenter(lifecycleScope, ::dp, ::showVideoActions))
            adapter.addAll(0, items)
            val row = ListRow(HeaderItem(title), adapter)
            rails[key] = row to adapter
            rowAdapter.add(row)
        }
    }

    /**
     * Cards from search-only sources have no detail id: the phone build opens its portrait search
     * page there, which is unusable on a TV. Keep everything inside the TV grid instead.
     */
    private fun openCard(video: Movie.Video) {
        // Open at once. Resolving a better line first meant staring at the wall for up to ten
        // seconds; the detail page now aggregates other sites itself and shows them as chips.
        openTvDetail(video)
    }

    /**
     * Index cards carry no playable id. Rather than asking the viewer a question, quietly search
     * the enabled sites, take the best line (4K first) and open its detail page directly.
     */
    private fun pickBestSource(video: Movie.Video) {
        val title = video.name.orEmpty()
        status.text = "正在自动优选片源…"
        search.search(title)
        lifecycleScope.launch {
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline && search.running.value) {
                kotlinx.coroutines.delay(250)
            }
            if (isFinishing || isDestroyed) return@launch
            status.text = ""
            var best: Movie.Video? = null
            var bestRank = -1
            for (result in search.results.value) {
                for (candidate in result.videos) {
                    if (candidate.name.orEmpty().trim() != title.trim()) continue
                    val rank = qualityRankOf(candidate)
                    if (rank > bestRank) {
                        bestRank = rank
                        best = candidate
                    }
                }
            }
            val chosen = best
            if (chosen != null) openTvDetail(chosen) else openTvDetail(video)
        }
    }

    /**
     * 蜡笔 (AiNewLaBi) still serves its cached index while every domain of it is dead, so the wall
     * looks healthy and every detail request comes back empty. Whenever the home site is one of
     * those dead keys, move to the 虎斑 4K site that is known to answer on this box.
     */
    private companion object {
        const val FORCE_SOURCE = "forceSource"
        const val DEFAULT_SOURCE = "AiNewHuBan"
    }

    private fun pinWorkingHomeSource() {
        // The shipped feed opens on a Douban metadata site (key=Douban). Its ids are msearch:* and
        // carry no playable source at all, so every detail page came up empty. Wait for the config
        // to finish loading, then move the home source onto a real content site with 4K episodes.
        lifecycleScope.launch {
            kotlinx.coroutines.delay(5000)
            val forced = intent?.getStringExtra(FORCE_SOURCE)
            val want = if (!forced.isNullOrEmpty()) forced else DEFAULT_SOURCE
            val current = com.github.avbox.osc.api.ApiConfig.get().homeSourceBean().key
            if (current == want) return@launch
            val bean = com.github.avbox.osc.api.ApiConfig.get().getSourceBeanList()
                .firstOrNull { it.key == want } ?: return@launch
            status.text = "主站：" + bean.name
            home.switchSource(bean)
        }
    }

    private fun openTvDetail(video: Movie.Video) {
        // A home index card can outlive its site, and a dead key makes the detail page load
        // nothing at all. Never open it with a key that is not configured right now.
        val configured = video.sourceKey.orEmpty().takeIf { com.github.avbox.osc.api.ApiConfig.get().getSource(it) != null }
        val fallback = home.currentSource.value?.key?.takeIf { com.github.avbox.osc.api.ApiConfig.get().getSource(it) != null }
        val bundle = android.os.Bundle()
        bundle.putString("id", video.id.orEmpty())
        bundle.putString("sourceKey", configured ?: fallback.orEmpty())
        bundle.putString("title", video.name)
        bundle.putString("picture", video.pic)
        startActivity(Intent(this, TvDetailActivity::class.java).putExtras(bundle))
    }

    private fun showVideoActions(video: Movie.Video) {
        lifecycleScope.launch {
            val collected = home.isVideoCollected(video)
            AlertDialog.Builder(this@TvHomeActivity).setTitle(video.name)
                .setItems(arrayOf(getString(R.string.tv_ui_032), if (collected) getString(R.string.tv_ui_033) else getString(R.string.tv_ui_034), getString(R.string.tv_artwork_info), getString(R.string.tv_artwork_manual))) { _, index ->
                    when (index) {
                        0 -> openCard(video)
                        1 -> home.toggleVideoCollect(video, !collected)
                        3 -> manualMatch(video)
                        2 -> {
                            val info = TvArtworkRepository.displayedPoster(video)
                            val message = if (info == null) getString(R.string.tv_artwork_no_info) else
                                getString(R.string.tv_artwork_info_value,
                                    if (info.provider == "VOD") getString(R.string.tv_artwork_vod) else info.provider,
                                    info.width, info.height)
                            AlertDialog.Builder(this@TvHomeActivity).setTitle(R.string.tv_artwork_info)
                                .setMessage(message + "\n" + artworkStatus())
                                .setNeutralButton(R.string.tv_settings_artwork) { _, _ -> TvTmdbDialog(this@TvHomeActivity, config).show() }
                                .setPositiveButton(android.R.string.ok, null).show()
                        }
                    }
                }.show()
        }
    }

    private fun manualMatch(video: Movie.Video) {
        val input = EditText(this).apply { setSingleLine(); setText(video.name) }
        AlertDialog.Builder(this).setTitle(R.string.tv_artwork_manual).setView(input)
            .setPositiveButton(R.string.tv_ui_003) { _, _ ->
                lifecycleScope.launch {
                    try {
                        val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.github.avbox.osc.api.TmdbPoster.manualCandidates(input.text.toString())
                        }
                        if (isFinishing || isDestroyed) return@launch
                        if (hits.isEmpty()) {
                            AlertDialog.Builder(this@TvHomeActivity).setMessage(R.string.tv_artwork_match_empty)
                                .setPositiveButton(R.string.tv_settings_artwork) { _, _ -> TvTmdbDialog(this@TvHomeActivity, config).show() }.show()
                        } else AlertDialog.Builder(this@TvHomeActivity).setTitle(R.string.tv_artwork_manual)
                            .setItems(hits.map { "${'$'}{it.title} · ${'$'}{it.year} · ${'$'}{it.mediaType} · #${'$'}{it.id}" }.toTypedArray()) { _, index ->
                                com.github.avbox.osc.api.TmdbPoster.selectManualMatch(video.name.orEmpty(), hits[index])
                                hero.refresh(video)
                                showRecommended()
                            }.setNegativeButton(R.string.common_cancel, null).show()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        AlertDialog.Builder(this@TvHomeActivity).setMessage(R.string.tv_artwork_match_failed)
                            .setPositiveButton(android.R.string.ok, null).show()
                    }
                }
            }.setNegativeButton(R.string.common_cancel, null).show()
    }

    private fun artworkStatus(): String {
        val tmdb = config.tmdbState().value
        return getString(when {
            !tmdb.enabled -> R.string.tv_artwork_tmdb_disabled
            tmdb.apiKey.isBlank() -> R.string.tv_artwork_key_missing
            else -> R.string.tv_artwork_tmdb_enabled
        })
    }

    private fun showRecommended() {
        section = 0
        selectedSort = null
        rails.clear()
        rowAdapter.clear()
        renderHome()
    }

    private fun selectCategoryChip(id: String?) {
        val hasRecommended = categoryKeys.firstOrNull() == "recommended:true"
        val index = if (id == null) {
            if (hasRecommended) 0 else -1
        } else {
            val sortIndex = home.sorts.value.indexOfFirst { it.id == id }
            if (sortIndex < 0) -1 else sortIndex + if (hasRecommended) 1 else 0
        }
        for (i in 0 until categoryNavigation.childCount) {
            categoryNavigation.getChildAt(i).isSelected = i == index
        }
    }

    private fun openCategory(id: String) {
        section = 4
        selectedSort = id
        selectCategoryChip(id)
        rails.clear()
        rowAdapter.clear()
        home.ensureLoaded(id)
        renderCategory()
        rows.view?.requestFocus()
    }

    private fun renderCategory() {
        val partition = home.partitions.value.firstOrNull { it.sort.id == selectedSort } ?: return
        status.text = getString(R.string.tv_ui_035, partition.sort.name.orEmpty(), partition.videos.size)
        val items: List<Any> = partition.videos.ifEmpty {
            when (partition.state) {
                HomeViewModel.PartitionState.Error -> listOf(TvCommand(getString(R.string.tv_ui_036)) { home.retryPartition(partition) })
                HomeViewModel.PartitionState.Loading -> listOf(TvCommand(getString(R.string.tv_ui_037)) {})
                else -> emptyList()
            }
        }
        renderGrid("category", items)
    }

    private fun autoLoadMoreFor(video: Movie.Video) {
        if (section != 4) return
        val partition = home.partitions.value.firstOrNull { it.sort.id == selectedSort } ?: return
        val index = partition.videos.indexOfFirst { it.id == video.id && it.sourceKey == video.sourceKey }
        if (index < 0) return
        if (index >= partition.videos.size - TV_GRID_COLUMNS * 2) autoLoadMore(partition)
    }

    private fun autoLoadMore(partition: HomeViewModel.Partition) {
        if (!partition.hasMore || partition.state != HomeViewModel.PartitionState.Ready) return
        if (partition.videos.isEmpty()) return
        home.loadMorePartition(partition)
    }

    /** Lays items out as fixed rows of [TV_GRID_COLUMNS] so the grid is finite on both axes. */
    private fun renderGrid(prefix: String, items: List<Any>) {
        val chunks = items.chunked(TV_GRID_COLUMNS)
        val active = chunks.indices.map { "$prefix:$it" }.toSet()
        rails.keys.filter { it.startsWith("$prefix:") && it !in active }.toList().forEach(::removeRail)
        chunks.forEachIndexed { index, rowItems -> updateRail("$prefix:$index", "", rowItems) }
        normalizeRows()
        rows.view?.post { normalizeRows() }
        rows.view?.post { normalizeRows() }
        if (items.isNotEmpty()) {
            rows.view?.post {
                if (isFinishing || isDestroyed) return@post
                val current = rows.view?.findFocus()
                // On a cold start the top tabs grab the very first focus, so the wall looks unselected
                // and a single D-pad press can land on an invisible target. Put the cursor on the wall
                // once the first cards exist, then leave it wherever the viewer moves it.
                if (!initialFocusTaken || current == null) {
                    initialFocusTaken = true
                    rows.view?.requestFocus()
                }
            }
        }
    }

    /**
     * Every wall row must be measured with the same padding, otherwise the selected row shifts and
     * the two rows no longer line up. Applying it to the focused row alone was exactly that bug.
     */
    private fun normalizeRows() {
        val wall = rows.view as? ViewGroup ?: return
        for (index in 0 until wall.childCount) {
            val row = wall.getChildAt(index) as? HorizontalGridView ?: continue
            row.setPadding(dp(24), dp(6), dp(32), dp(4))
            row.clipToPadding = false
            row.horizontalSpacing = 0
        }
    }

    private fun removeRail(key: String) {
        rails.remove(key)?.let { rowAdapter.remove(it.first) }
    }

    private fun showRecords() {
        rails.clear()
        rowAdapter.clear()
        val title = if (section == 2) getString(R.string.tv_ui_039) else getString(R.string.tv_ui_040)
        val videos = if (section == 2) history.items.value.map { item ->
            Movie.Video().apply { id = item.id; name = item.name; pic = item.pic; sourceKey = item.sourceKey }
        } else collects.items.value.map { item ->
            Movie.Video().apply { id = item.vodId; name = item.name; pic = item.pic; sourceKey = item.sourceKey }
        }
        status.text = if (videos.isEmpty()) getString(R.string.tv_ui_041, title) else getString(R.string.tv_ui_035, title, videos.size)
        updateRail("records", title, videos)
    }

    /** Focus target when backing out of the wall: the chip that owns what is on screen. */
    private fun focusCurrentChip() {
        val index = when {
            section == 4 -> {
                val hasRecommended = categoryKeys.firstOrNull() == "recommended:true"
                val sortIndex = home.sorts.value.indexOfFirst { it.id == selectedSort }
                if (sortIndex < 0) 0 else sortIndex + if (hasRecommended) 1 else 0
            }
            else -> 0
        }
        val target = categoryNavigation.getChildAt(index) ?: categoryNavigation.getChildAt(0) ?: menuButton
        target.requestFocus()
    }

    /**
     * A dead site used to leave the wall permanently empty. Walk the interface's own site list
     * until one of them returns content, with a hard cap so a fully dead config cannot spin.
     */
    private fun autoSwitchSite(force: Boolean = false) {
        if (autoSiteTries >= 8 && !force) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoTryAt < 2500) return
        lastAutoTryAt = now
        val all = com.github.avbox.osc.api.ApiConfig.get().getSourceBeanList()
            .filter { !it.key.isNullOrBlank() }
        if (all.size < 2) return
        val currentKey = home.currentSource.value?.key
        val index = all.indexOfFirst { it.key == currentKey }
        val next = if (index < 0) all.first() else all[(index + 1) % all.size]
        if (next.key == currentKey) return
        autoSiteTries++
        status.text = "站点无内容，自动换站 " + autoSiteTries + "/8：" + next.name.orEmpty()
        home.switchSource(next)
    }

    private fun qualityOfSite(name: String): String =
        if (name.contains("4K", true)) "4K" else ""

    private fun showSites() {
        val ui = com.github.avbox.osc.api.SearchSourcesState.state.value
        val sites = ui.sources
        if (sites.isEmpty()) { showSources(); return }
        val checked = sites.map { it.key.orEmpty() in ui.pickedKeys }.toBooleanArray()
        val ctx = android.view.ContextThemeWrapper(this, R.style.TvAlertDialogTheme)
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }
        val boxes = mutableListOf<android.widget.CheckBox>()
        var focusIndex = 0
        val currentKey = home.currentSource.value?.key
        fun sync() { boxes.forEachIndexed { index, box -> box.isChecked = checked[index] } }
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("全选", "取消全选", "只选 4K").forEachIndexed { index, caption ->
            val button = TextView(ctx).apply {
                text = caption
                setTextColor(Color.WHITE)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(15).toFloat())
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                setPadding(dp(16), dp(8), dp(16), dp(8))
                background = android.graphics.drawable.StateListDrawable().apply {
                    fun shape(focused: Boolean) = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(if (focused) 0xFFE50914.toInt() else 0x22FFFFFF)
                    }
                    addState(intArrayOf(android.R.attr.state_focused), shape(true))
                    addState(intArrayOf(), shape(false))
                }
                setOnClickListener {
                    when (index) {
                        0 -> checked.fill(true)
                        1 -> checked.fill(false)
                        else -> sites.forEachIndexed { i, bean -> checked[i] = qualityOfSite(bean.name.orEmpty()) == "4K" }
                    }
                    sync()
                }
            }
            actions.addView(button, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        }
        panel.addView(actions, LinearLayout.LayoutParams(-1, -2))

        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        sites.forEachIndexed { index, bean ->
            val box = android.widget.CheckBox(ctx).apply {
                text = bean.name.orEmpty()
                isChecked = checked[index]
                setTextColor(Color.WHITE)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(16).toFloat())
                setPadding(dp(6), dp(6), dp(6), dp(6))
                isFocusable = true
                setOnFocusChangeListener { view, focused ->
                    if (focused) focusIndex = index
                    val box = view as TextView
                    box.setBackgroundColor(if (focused) 0x66E50914 else Color.TRANSPARENT)
                    box.setTextColor(if (focused) Color.WHITE else 0xE6FFFFFF.toInt())
                }
                setOnCheckedChangeListener { _, value -> checked[index] = value }
            }
            boxes += box
            list.addView(box, LinearLayout.LayoutParams(-1, -2))
        }
        val scroll = android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, dp(340)).apply { topMargin = dp(8) })

        AlertDialog.Builder(ctx).setTitle(getString(R.string.tv_ui_042) + "（主站：" + (home.currentSource.value?.name ?: "-") + "，可多选）")
            .setView(panel)
            .setPositiveButton("确定") { _, _ ->
                val picked = sites.filterIndexed { index, _ -> checked[index] }.mapNotNull { it.key }.toSet()
                if (picked.isEmpty()) {
                    status.text = "至少要选一个站点"
                    return@setPositiveButton
                }
                // Multi-select only decides which sites join the source aggregation. It must never
                // move the home site: picking a search-only site here used to blank the whole wall.
                com.github.avbox.osc.api.SearchSourcesState.applySelection(picked)
                status.text = "已启用 " + picked.size + " 个站点，打开影片会聚合全部片源"
                if (section == 0) renderHome()
            }
            .setNeutralButton("设为主站") { _, _ ->
                val bean = sites.getOrNull(focusIndex)
                if (bean == null) {
                    status.text = "先选中一个站点"
                    return@setNeutralButton
                }
                // A dead site still serves its cached index, so the wall looks fine while every
                // detail request 404s. Let the viewer pin a working site as the home source here.
                status.text = "正在切换到 " + bean.name
                home.switchSource(bean)
                renderHome()
            }
            .setNegativeButton(getString(R.string.tv_ui_014), null).show()
    }

    private fun showSources(vod: Boolean = true) {
        val sources = (if (vod) config.vodItems.value else config.liveItems.value).map(::parseSubscribe)
        AlertDialog.Builder(this).setTitle(if (vod) R.string.tv_ui_043 else R.string.tv_settings_live)
            .setItems((listOf(getString(R.string.tv_ui_044), getString(R.string.tv_ui_045), getString(if (vod) R.string.tv_settings_live else R.string.tv_settings_sources), getString(R.string.tv_pair_title)) + sources.map {
                (if (it.url == (if (vod) config.activeUrl.value else config.liveActiveUrl.value)) "✓ " else "") + it.name
            }).toTypedArray()) { _, index ->
                when (index) {
                    0 -> showSourcePairing(vod, { showSources(vod) }, config::commitAdd)
                    1 -> AppBootstrap.retry()
                    2 -> showSources(!vod)
                    3 -> showSourcePairing(vod, { showSources(vod) }, config::commitAdd)
                    else -> sourceActions(sources[index - 4], vod)
                }
            }.setNegativeButton(getString(R.string.tv_ui_047), null).show()
    }

    private fun sourceActions(source: SubscribeSource, vod: Boolean) {
        AlertDialog.Builder(this).setTitle(source.name)
            .setItems(arrayOf(getString(R.string.tv_ui_048), getString(R.string.tv_ui_049), getString(R.string.tv_ui_050))) { _, index ->
                when (index) {
                    0 -> {
                        if (vod) {
                            section = 0
                            rails.clear()
                            rowAdapter.clear()
                        }
                        config.requestSwitch(source, vod)
                        if (config.pendingSwitch.value != null) {
                            AlertDialog.Builder(this).setMessage(getString(R.string.tv_ui_051))
                                .setPositiveButton(getString(R.string.tv_ui_052)) { _, _ -> config.enableAndSwitch() }
                                .setNegativeButton(getString(R.string.tv_ui_014)) { _, _ -> config.cancelPendingSwitch() }.show()
                        }
                    }
                    1 -> editSource(source, vod)
                    2 -> AlertDialog.Builder(this).setMessage(getString(R.string.tv_ui_053, source.name))
                        .setPositiveButton(getString(R.string.tv_ui_054)) { _, _ ->
                            config.exitManageMode()
                            config.toggleSelected(source.name + SUBSCRIBE_SPLIT + source.url)
                            config.deleteSelected(if (vod) SubscribeMode.Vod else SubscribeMode.Live)
                            showSources(vod)
                        }.setNegativeButton(getString(R.string.tv_ui_014), null).show()
                }
            }.show()
    }

    private fun editSource(source: SubscribeSource?, vod: Boolean) {
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val name = EditText(this).apply { hint = getString(R.string.tv_ui_055); setText(source?.name.orEmpty()); setSingleLine() }
        val url = EditText(this).apply {
            hint = getString(R.string.tv_ui_056)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(source?.url.orEmpty())
            setSingleLine()
        }
        fields.addView(name)
        fields.addView(url)
        val dialog = AlertDialog.Builder(this).setTitle(if (source == null) getString(R.string.tv_ui_057) else getString(R.string.tv_ui_058))
            .setView(fields).setPositiveButton(getString(R.string.tv_ui_059), null).setNegativeButton(getString(R.string.tv_ui_014), null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val address = sanitizeConfigText(url.text.toString())
                if (address.isEmpty()) { url.error = getString(R.string.tv_ui_060); return@setOnClickListener }
                val title = sanitizeConfigText(name.text.toString()).ifEmpty { address }
                if (source == null) config.commitAdd(vod, title, address)
                else config.commitEdit(vod, source, title, address)
                dialog.dismiss()
                showSources(vod)
            }
        }
        dialog.show()
    }

    private fun label(value: String, size: Float) = TextView(this).apply {
        text = value
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * tvLayoutScale(this@TvHomeActivity))
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun action(value: String, click: () -> Unit) = label(value, 16f).apply {
        gravity = Gravity.CENTER
        setPadding(dp(18), 0, dp(18), 0)
        isFocusable = true
        isClickable = true
        background = android.graphics.drawable.StateListDrawable().apply {
            fun pill(focused: Boolean, selected: Boolean = false) = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                when {
                    focused -> setColor(0xFFE50914.toInt())
                    selected -> { setColor(0x33E50914); setStroke(dp(2), 0xFFE50914.toInt()) }
                    else -> setColor(Color.TRANSPARENT)
                }
            }
            addState(intArrayOf(android.R.attr.state_focused), pill(true))
            addState(intArrayOf(android.R.attr.state_selected), pill(false, true))
            addState(intArrayOf(), pill(false))
        }
        // Focused chips read as solid red with bold white type - unmistakable from three metres away.
        setOnFocusChangeListener { _, focused ->
            setTextColor(if (focused) Color.WHITE else 0xFFE8E8E8.toInt())
            setTypeface(null, if (focused) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            animate().scaleX(if (focused) 1.05f else 1f).scaleY(if (focused) 1.05f else 1f)
                .setDuration(120).start()
        }
        setOnClickListener { click() }
    }

    private fun navAction(value: String, click: () -> Unit): View {
        val root = FrameLayout(this).apply { isFocusable = true; isClickable = true }
        val text = label(value, 20f).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            alpha = .72f
        }
        val indicator = View(this).apply { setBackgroundColor(Color.WHITE); visibility = View.INVISIBLE }
        root.addView(text, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        root.addView(indicator, FrameLayout.LayoutParams(dp(24), dp(3), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(8)
        })
        root.setOnFocusChangeListener { _, focused ->
            text.alpha = if (focused) 1f else .72f
            text.setTypeface(null, if (focused) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            indicator.visibility = if (focused) View.VISIBLE else View.INVISIBLE
        }
        root.setOnClickListener { click() }
        return root
    }

    private fun qualityRankOf(video: Movie.Video): Int {
        val text = video.name.orEmpty().lowercase()
        return when {
            "4k" in text || "2160" in text || "uhd" in text -> 3
            "蓝光" in text || "bluray" in text || "bd" in text -> 2
            "1080" in text || "高清" in text -> 1
            else -> 0
        }
    }

    internal fun dp(value: Int): Int = (value * tvLayoutScale(this)).toInt()
}

