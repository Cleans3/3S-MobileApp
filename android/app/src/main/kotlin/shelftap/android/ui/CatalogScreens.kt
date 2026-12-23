package shelftap.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import shelftap.android.ui.theme.AdaptiveSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.Motion
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.icons.LucideIcon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import shelftap.android.ui.icons.LucideMorphs
import shelftap.android.ui.icons.MorphIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ReservationStatus
import shelftap.android.api.ErrorCode
import shelftap.android.api.TitleDetail
import shelftap.android.api.TitleSummary
import shelftap.android.catalog.OfflineCatalog
import shelftap.android.data.Repository
import shelftap.android.recommend.Recommendation
import shelftap.android.recommend.RecommendationService
import shelftap.android.ui.theme.CoverSize
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.ShelfTapText
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.bannerBackground
import shelftap.android.ui.theme.bannerScrim
import shelftap.android.ui.theme.shelfTap
import shelftap.android.ui.theme.rememberRiseIn
import shelftap.android.ui.theme.riseIn
import shelftap.android.ui.theme.itemMotion

/** [offlineSearch]: the catalog on the phone, asked when the server cannot be reached ([OfflineCatalog.find]). */
class CatalogViewModel(
    private val repo: Repository,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val offlineSearch: suspend (String) -> List<TitleSummary> = { emptyList() },
) : ViewModel() {
    data class UiState(
        val query: String = "",
        val items: List<TitleSummary> = emptyList(),
        val page: Int = -1,
        val total: Long = 0,
        val loading: Boolean = false,
        val error: UiText? = null,
        val offline: Boolean = false,
        /** The items come from the catalog saved on the phone: no connection, availability unknown. */
        val fromDevice: Boolean = false,
    ) {
        val canLoadMore get() = !loading && error == null && items.size < total
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    @Volatile private var job: Job? = null

    private val _refreshing = MutableStateFlow(false)
    /** True while a pull-to-refresh runs (the indicator). */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** When the server last answered the first page (null: not yet, or the list shows the catalog saved on the phone). */
    private var firstPageAt: Long? = null

    init {
        search("")
        // A book's page got a fresh answer (copies left, cover): the row of that book in this list shows the same, without a pull.
        viewModelScope.launch {
            repo.titleUpdates.collect { fresh ->
                _state.update { s ->
                    if (s.items.none { it.titleId == fresh.titleId }) s
                    else s.copy(items = s.items.map { if (it.titleId == fresh.titleId) fresh else it })
                }
            }
        }
    }

    fun search(query: String) {
        job?.cancel()
        _refreshing.value = false
        _state.value = UiState(query = query.trim(), loading = true)
        loadPage(0)
    }

    /**
     * Pull to refresh: the first page of the same search again (a book the library just added, the copies left on the shelf), in
     * place of every page loaded so far. The rows stay while it asks; a failure keeps them and says why at the foot of the list. While
     * a page is loading it does nothing (that answer is on its way).
     */
    fun refresh() = reloadFirstPage(pulled = true)

    /**
     * When the list comes back into view (back from a book, from the loans, the app back in front), it reads its first page again
     * quietly if this phone just borrowed a book or freed a held copy ([Repository.takeCatalogStale]), or if the answer it shows is
     * a minute old and the member is still on the first page (a loan or a return at the desk changes the copies left too, and a
     * list scrolled further down is not pulled back to the top). At most one request a minute this way: the catalog routes share 120
     * a minute per address, a whole library Wi-Fi.
     */
    fun refreshIfStale() {
        if (_state.value.loading || _refreshing.value) return
        val at = firstPageAt
        val old = at == null || nowMs() - at >= STALE_MS
        if (repo.takeCatalogStale() || (old && _state.value.page <= 0)) reloadFirstPage(pulled = false)
    }

    private fun reloadFirstPage(pulled: Boolean) {
        if (_state.value.loading || _refreshing.value || busy) return
        if (pulled) _refreshing.value = true
        job = viewModelScope.launch {
            try {
                val result = repo.titles(_state.value.query, 0)
                firstPageAt = nowMs()
                _state.update {
                    it.copy(items = result.items, page = 0, total = result.total, error = null, offline = false, fromDevice = false)
                }
            } catch (e: ApiException) {
                _state.update { it.copy(error = e.userMessage(), offline = e is ApiException.Network) }
            } finally {
                _refreshing.value = false
            }
        }
    }

    fun retry() {
        if (_state.value.items.isNotEmpty() && _state.value.page == 0) {
            reloadFirstPage(pulled = true)
            return
        }
        _state.update { it.copy(error = null, offline = false, loading = true) }
        loadPage(_state.value.page + 1)
    }

    /** A page or a reload of the first page is on its way. */
    internal val busy: Boolean get() = job?.isActive == true

    fun loadMore() {
        // The member scrolled to the end while the first page was being read again: the next page goes first, the re-read is dropped
        // (its answer would replace the pages under the member's finger; a pull reads the list again).
        if (_state.value.canLoadMore) {
            if (busy) job?.cancel()
            _state.update { it.copy(loading = true) }
            loadPage(_state.value.page + 1)
        }
    }

    private fun loadPage(page: Int) {
        job = viewModelScope.launch {
            try {
                val result = repo.titles(_state.value.query, page)
                if (page == 0) firstPageAt = nowMs()
                _state.update { it.copy(items = it.items + result.items, page = page, total = result.total, loading = false, error = null) }
            } catch (e: ApiException) {
                // No connection: the first page comes from the catalog saved on the phone, when it has one.
                val local = if (e is ApiException.Network && page == 0) runCatching { offlineSearch(_state.value.query) }.getOrDefault(emptyList()) else emptyList()
                _state.update {
                    if (local.isNotEmpty()) it.copy(items = local, page = 0, total = local.size.toLong(), loading = false, error = null, fromDevice = true)
                    else it.copy(loading = false, error = e.userMessage(), offline = e is ApiException.Network)
                }
            }
        }
    }

    companion object {
        /** A first page this old is read again when the list comes back into view (see [refreshIfStale]). */
        const val STALE_MS = 60_000L
    }
}

private const val SEARCH_DEBOUNCE_MS = 300L

/** Books shown in one strip of the home, and strips shown. */
private const val STRIP_BOOKS = 8
private const val STRIPS = 2
private const val BANNER_BOOKS = 3
private const val BANNER_MAX_BOOKS = 5
private const val BANNER_SCRIM_ALPHA = 0.75f

/** Above this system font scale the banner stacks its text under the covers. */
private const val STACK_FONT_SCALE = 1.3f

/** One strip of the home: a subject and some of its books. */
private data class Strip(val subject: String?, val books: List<TitleSummary>)

/**
 * The home groups the books of the first page by their first subject: the two biggest groups (at least two books) become strips.
 * With no such group it shows one strip of the first books. (The API has no "new" or "most borrowed" and no subject filter, so
 * this is only the page the app already has; a subject strip opens the search for that subject.)
 */
private fun stripsOf(items: List<TitleSummary>): List<Strip> {
    val bySubject = items.filter { it.subjects.isNotEmpty() }.groupBy { it.subjects.first() }.filterValues { it.size >= 2 }
    val strips = bySubject.entries.sortedByDescending { it.value.size }.take(STRIPS).map { Strip(it.key, it.value.take(STRIP_BOOKS)) }
    return strips.ifEmpty { listOf(Strip(null, items.take(STRIP_BOOKS))) }
}

/** The subjects of the books on screen, the most frequent first, as many as fit a row of chips. */
private fun subjectsOf(items: List<TitleSummary>): List<String> =
    items.flatMap { it.subjects }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(CHIPS).map { it.key }

private const val CHIPS = 8

@Composable
fun CatalogScreen(onOpen: (String) -> Unit, guest: Boolean = false, onRecommend: (() -> Unit)? = null) {
    val vm = appViewModel { CatalogViewModel(it.repository, offlineSearch = it.offlineCatalog::find) }
    val state by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.refreshIfStale()
        onPauseOrDispose { }
    }
    // A member also gets the strip "Suggestions for you" (worked out on the phone; absent for a guest and while there is nothing to suggest).
    val recommender = if (onRecommend != null && !guest) LocalContainer.current.recommender else null
    LaunchedEffect(recommender) { recommender?.ensureLoaded() }
    val recState = recommender?.state?.collectAsStateWithLifecycle()
    val recommendations = (recState?.value as? RecommendationService.State.Ready)?.items.orEmpty().take(RECOMMEND_STRIP)
    var input by rememberSaveable { mutableStateOf("") }
    var listAll by rememberSaveable { mutableStateOf(false) }
    var scannerOpen by rememberSaveable { mutableStateOf(false) }
    // A subject tapped on a book's page arrives here as a search (and is used once).
    val subjectSearch = LocalContainer.current.subjectSearch
    val requested by subjectSearch.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        requested?.let { input = it; listAll = false; subjectSearch.value = null }
    }
    // Search while typing, after a pause, so a burst of keystrokes is one request; the older query is cancelled in the ViewModel.
    LaunchedEffect(input) {
        if (input.trim() != state.query) {
            delay(SEARCH_DEBOUNCE_MS)
            vm.search(input)
        }
    }
    // The subjects offered as chips come from the catalog as it shows with no search; they stay while a search narrows the results.
    var chipSubjects by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(state.items, state.query) {
        if (state.query.isBlank() && state.items.isNotEmpty()) chipSubjects = subjectsOf(state.items)
    }
    val showList = listAll || input.isNotBlank()
    // While the list is on screen, the top bar shows ← and the list's name; ← closes the list (the same as the back gesture).
    val listPage = LocalListPage.current
    val listTitle = if (input.isBlank()) R.string.list_title else R.string.list_results
    DisposableEffect(showList, listTitle) {
        if (showList) listPage?.value = ListPage(listTitle) { input = ""; listAll = false }
        onDispose { if (showList) listPage?.value = null }
    }
    // Typing or "see all" turns the home into the list of results; back returns to the home.
    BackHandler(enabled = showList) {
        input = ""
        listAll = false
    }

    val rise = rememberRiseIn()
    val searchLabel = stringResource(R.string.catalog_search_label)
    val search: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(vertical = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            SearchPill(
                value = input, onValueChange = { input = it }, label = searchLabel,
                placeholder = stringResource(R.string.catalog_search_placeholder), onSearch = { vm.search(input) },
                modifier = Modifier.weight(1f),
            )
            GlassCircleButton(
                onClick = { scannerOpen = true },
                description = stringResource(R.string.scanner_open),
            ) {
                LucideIcon(LucideIcons.ScanBarcode, tint = MaterialTheme.shelfTap.ink, size = GlassSize.menuIcon)
            }
        }
    }
    if (showList) {
        // The results: the search field stays on top (below the bar) over the rows, which run under it and under the bottom button.
        // The list's own top padding is the bar plus the field, so the first row starts below both and nothing is counted twice.
        // The field folds away to its middle while the rows scroll down and opens out to both sides on a scroll up (and while typing).
        // It changes state after a short run in one direction (no following the finger), then plays a 260 ms animation read in the draw phase.
        // With a screen reader on it stays. Folded away, it is not on screen, not touchable and not read out.
        val insets = LocalPageInsets.current
        // The search starts below the top bar's glass band ([BelowBand] from the bar to the field), not in its blur.
        val searchTop = BelowBand - Spacing.s
        val searchBlock = searchTop + GlassSize.search + Spacing.s * 2 + Spacing.touch
        val slopPx = with(LocalDensity.current) { Spacing.xl.toPx() }
        val screenReader = rememberTouchExploration()
        val tier = LocalEffectTier.current
        var shown by remember { mutableStateOf(true) }
        val open = remember { Animatable(1f) } // 1 open .. 0 folded
        LaunchedEffect(input, screenReader) { shown = true }
        LaunchedEffect(shown, tier) { open.animateTo(if (shown) 1f else 0f, Motion.spec(tier, Motion.MENU_MS)) }
        val onScreen by remember { derivedStateOf { open.value > 0f } }
        val follow = remember(slopPx, screenReader) {
            var run = 0f
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val dy = available.y
                    if (!screenReader && dy != 0f) {
                        if (dy * run < 0f) run = 0f
                        run += dy
                        if (run < -slopPx) shown = false else if (run > slopPx) shown = true
                    }
                    return Offset.Zero // only watching: the list scrolls as it would
                }
            }
        }
        Box(Modifier.fillMaxSize().nestedScroll(follow)) {
            RefreshBox(refreshing, onRefresh = vm::refresh, indicatorTop = searchBlock) {
                CatalogList(state, onOpen, rise, onLoadMore = vm::loadMore, onRetry = vm::retry, onRefresh = vm::refresh, topExtra = searchBlock)
            }
            if (onScreen) {
                Box(Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = open.value }) {
                    FadeBand(insets.top + searchBlock, fromTop = true)
                    Box(
                        Modifier.padding(top = insets.top + searchTop, start = GlassSize.page, end = GlassSize.page)
                            .drawWithContent {
                                val side = size.width * (1f - open.value) / 2f
                                // Open, nothing is clipped (the chips run out to the screen's edges); folding, the band narrows to its middle.
                                if (side <= 0f) drawContent() else clipRect(left = side, right = size.width - side) { this@drawWithContent.drawContent() }
                            },
                    ) {
                        Column {
                            search()
                            // The chip of the current search is selected; a subject searched from a book page is added when it is not among the first ones.
                            val current = input.trim().ifEmpty { null }
                            SubjectChipRow(
                                subjects = if (current != null && chipSubjects.none { it.equals(current, true) }) listOf(current) + chipSubjects else chipSubjects,
                                selected = current, allLabel = stringResource(R.string.catalog_chip_all),
                                onAll = { input = ""; listAll = true }, onSubject = { input = it; listAll = false },
                                modifier = Modifier.layout { m, c -> // the chips run to both edges of the page, past the search field's gutter
                                    val extra = (GlassSize.page * 2).roundToPx()
                                    val p = m.measure(c.copy(maxWidth = c.maxWidth + extra))
                                    layout(c.maxWidth, p.height) { p.place(-GlassSize.page.roundToPx(), 0) }
                                },
                            )
                        }
                    }
                }
            }
        }
    } else {
        // The home: greeting and search scroll with the page, so everything passes under the top bar as in the mockup.
        val header: @Composable () -> Unit = {
            Column(Modifier.padding(top = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                // A guest is told so, and what the page is for (the board `Guest`); a member is greeted.
                Text(stringResource(if (guest) R.string.guest_banner else R.string.catalog_hello), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.ink3)
                Text(stringResource(if (guest) R.string.guest_headline else R.string.catalog_headline), style = ShelfTapText.greeting)
            }
            search()
            if (guest) GuestNote(Modifier.padding(bottom = Spacing.xs))
        }
        // The strip "Suggestions for you" shows copies left too: a pull asks for those again with the list.
        val scope = rememberCoroutineScope()
        RefreshBox(refreshing, onRefresh = {
            vm.refresh()
            if (recommender != null) scope.launch { recommender.refresh(quiet = true) }
        }) {
            CatalogHome(state, onOpen, onSubject = { input = it }, onAll = { listAll = true }, onRetry = vm::retry, onRefresh = vm::refresh, header = header, recommendations = recommendations, onRecommend = onRecommend)
        }
    }
    if (scannerOpen) {
        BarcodeScannerDialog(
            onDismiss = { scannerOpen = false },
            onOpenTitle = { titleId ->
                scannerOpen = false
                onOpen(titleId)
            },
        )
    }
}

/** Banner, strips by subject, and a way to the full list. */
@Composable
private fun CatalogHome(
    state: CatalogViewModel.UiState, onOpen: (String) -> Unit, onSubject: (String) -> Unit, onAll: () -> Unit, onRetry: () -> Unit,
    onRefresh: () -> Unit, header: @Composable () -> Unit, recommendations: List<Recommendation> = emptyList(), onRecommend: (() -> Unit)? = null,
) {
    val top = LocalPageInsets.current.top
    when {
        state.items.isEmpty() && state.loading -> Column { Spacer(Modifier.height(top + Spacing.s)); Column(Modifier.padding(horizontal = GlassSize.page)) { header() }; SkeletonList(rows = 6, padded = false) }
        state.items.isEmpty() && state.error != null -> Column { Spacer(Modifier.height(top + Spacing.s)); Column(Modifier.padding(horizontal = GlassSize.page)) { header() }; ErrorState(state.error!!, state.offline, onRetry) }
        state.items.isEmpty() -> Column { Spacer(Modifier.height(top + Spacing.s)); Column(Modifier.padding(horizontal = GlassSize.page)) { header() }; EmptyState(R.string.catalog_empty, R.string.catalog_empty_hint) }
        else -> {
            val strips = remember(state.items) { stripsOf(state.items) }
            LazyColumn(Modifier.fillMaxSize(), state = rememberPreparedListState(), contentPadding = pagePadding(GlassSize.page, Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
                item { Column { header() } }
                state.error?.let { err -> item(key = "refreshError") { ErrorBanner(err, state.offline, onRetry = onRefresh) } }
                if (state.fromDevice) item(key = "fromDevice") { FromDeviceNote() }
                item {
                    val first = strips.first()
                    Banner(first.subject, first.books.take(BANNER_MAX_BOOKS), onClick = { first.subject?.let(onSubject) ?: onAll() })
                }
                if (recommendations.isNotEmpty() && onRecommend != null) item(key = "recommend") { RecommendStrip(recommendations, onOpen, onAll = onRecommend) }
                items(strips, key = { it.subject ?: "" }) { strip ->
                    Column(Modifier.then(itemMotion()), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        SectionHeader(
                            title = strip.subject ?: stringResource(R.string.catalog_library_strip),
                            actionLabel = stringResource(R.string.see_all),
                            onAction = { strip.subject?.let(onSubject) ?: onAll() },
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                            items(strip.books, key = { it.titleId }) { book ->
                                BookCard(
                                    modifier = Modifier.then(itemMotion()),
                                    title = book.title, author = book.authors.joinToString(", "),
                                    status = copiesText(book.copiesAvailable),
                                    onClick = { onOpen(book.titleId) },
                                    cover = { Cover(book.coverUrl, book.title, Modifier.fillMaxSize(), shape = RectangleShape, large = true) },
                                )
                            }
                        }
                    }
                }
                item { SecondaryButton(onClick = onAll, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.catalog_see_all_books)) } }
            }
        }
    }
}

/**
 * The theme banner: a few covers, a scrim at the foot for the white text, the subject, an arrow. The whole banner is one button.
 * With an enlarged system font the text no longer fits under the covers, so it moves to its own area below them and the banner grows,
 * instead of drawing over the covers' titles.
 */
@Composable
private fun Banner(subject: String?, books: List<TitleSummary>, onClick: () -> Unit) {
    val theme = stringResource(R.string.catalog_theme)
    val name = subject ?: stringResource(R.string.catalog_library_strip)
    val stacked = LocalDensity.current.fontScale > STACK_FONT_SCALE
    BoxWithConstraints {
    // The covers fill the banner's width: three where it is narrow, up to BANNER_MAX_BOOKS where the pane is wide (a medium window).
    val fit = ((maxWidth - Spacing.xl * 2 + Spacing.m) / (GlassSize.bannerCoverWidth + Spacing.m)).toInt()
    val shown = books.take(fit.coerceIn(BANNER_BOOKS, BANNER_MAX_BOOKS))
    val frame = Modifier.fillMaxWidth().pressable(RoundedCornerShape(Radius.banner), onClick, row = true).background(bannerBackground)
        .semantics(mergeDescendants = true) { contentDescription = "$theme: $name" }
    val covers: @Composable () -> Unit = {
        Row(Modifier.padding(start = Spacing.xl, top = Spacing.xl), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            shown.forEach { book ->
                Cover(
                    book.coverUrl, book.title,
                    Modifier.size(GlassSize.bannerCoverWidth, GlassSize.bannerCoverHeight).shadow(GlassSize.shadow, RoundedCornerShape(Radius.cover)),
                    shape = RoundedCornerShape(Radius.cover), large = true,
                )
            }
        }
    }
    val label: @Composable (Modifier) -> Unit = { m ->
        Row(m.fillMaxWidth().padding(start = Spacing.xl, end = Spacing.l, bottom = Spacing.l), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(theme, style = MaterialTheme.typography.labelLarge, color = Color.White)
                Text(name, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            GlassArrow()
        }
    }
    if (stacked) {
        Column(frame) {
            covers()
            Spacer(Modifier.height(Spacing.m))
            label(Modifier)
        }
    } else {
        Box(frame.height(GlassSize.bannerHeight)) {
            covers()
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(GlassSize.scrimHeight)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, bannerScrim.copy(alpha = BANNER_SCRIM_ALPHA)))),
            )
            label(Modifier.align(Alignment.BottomCenter))
        }
    }
    }
}

/** Every book of the search, one row each, with paging. Rows are solid and carry no blur (plan section 7). */
@Composable
private fun CatalogList(
    state: CatalogViewModel.UiState, onOpen: (String) -> Unit, rise: Boolean, onLoadMore: () -> Unit, onRetry: () -> Unit, onRefresh: () -> Unit, topExtra: Dp,
) {
    val insets = LocalPageInsets.current
    val refreshFailed = state.error != null && state.items.isNotEmpty() && state.page == 0
    // Where the pane is wide enough (a medium window, a phone on its side) the rows run in two columns, as the board's list does.
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val columns = if (maxWidth >= AdaptiveSize.twoColumnMin) 2 else 1
    val gap = Spacing.s + Spacing.xs / 2
    LazyColumn(
        Modifier.fillMaxSize(), state = rememberPreparedListState(),
        contentPadding = PaddingValues(start = GlassSize.page, end = GlassSize.page, top = insets.top + topExtra, bottom = insets.bottom),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (refreshFailed) {
            item(key = "refreshError") { ErrorBanner(state.error!!, state.offline, onRetry = onRefresh) }
        }
        if (state.fromDevice) {
            item(key = "fromDevice") { FromDeviceNote() }
        } else if (state.total > 0) {
            item(key = "count") {
                Text(
                    stringResource(R.string.list_count, state.total), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.ink3,
                    modifier = Modifier.padding(horizontal = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (columns == 1) {
            itemsIndexed(state.items, key = { _, item -> item.titleId }) { index, item ->
                TitleRow(item, onClick = { onOpen(item.titleId) }, modifier = Modifier.then(itemMotion()).riseIn(index, rise))
                if (index == state.items.lastIndex) LaunchedEffect(state.items.size) { onLoadMore() }
            }
        } else {
            val rows = state.items.chunked(columns)
            itemsIndexed(rows, key = { _, row -> row.first().titleId }) { index, row ->
                // The two cards of a row are as high as the taller one.
                Row(Modifier.then(itemMotion()).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEachIndexed { i, item -> TitleRow(item, onClick = { onOpen(item.titleId) }, modifier = Modifier.weight(1f).fillMaxHeight().riseIn(index * columns + i, rise)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) } // the last row may be short: its book keeps the width of one column
                }
                if (index == rows.lastIndex) LaunchedEffect(state.items.size) { onLoadMore() }
            }
        }
        item {
            when {
                state.loading -> SkeletonList(rows = if (state.items.isEmpty()) 6 else 1, padded = false) // first page: full skeleton; later pages: one row
                state.error != null && !refreshFailed -> ErrorState(state.error!!, state.offline, onRetry, Modifier.fillMaxWidth())
                state.items.isEmpty() -> EmptyState(R.string.catalog_empty, R.string.catalog_empty_hint, Modifier.fillMaxWidth())
            }
        }
    }
    }
}

/**
 * One book of the list, as a glass card (the board `List`): the cover, the title, the authors and how many copies are in, and an arrow.
 * (The board also says the shelf; the API does not give it yet, plan section 11 item 13.)
 */
@Composable
private fun TitleRow(item: TitleSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.shelfTap
    val shape = RoundedCornerShape(Radius.card)
    val available = item.copiesAvailable > 0
    val known = item.copiesAvailable != OfflineCatalog.COPIES_UNKNOWN
    val tone = if (!known) c.ink2 else if (available) c.ok else c.danger
    Row(
        modifier.fillMaxWidth().pressable(shape, onClick, role = null, row = true).background(c.glass.copy(alpha = ROW_FILL)).padding(Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m + Spacing.xs / 2), verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item.coverUrl, item.title, Modifier.size(width = CoverSize.rowWidth, height = CoverSize.rowHeight), shape = RoundedCornerShape(Radius.cover - Spacing.xs))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs - 1.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text(item.authors.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // The state as a pill: green for copies in, red for all on loan (the words carry the meaning, the colour only helps).
            Text(
                copiesText(item.copiesAvailable),
                style = MaterialTheme.typography.labelMedium, color = tone,
                modifier = Modifier.padding(top = Spacing.xs).clip(CircleShape).background(tone.copy(alpha = PILL_FILL))
                    .padding(horizontal = Spacing.m - Spacing.xs / 2, vertical = Spacing.xs),
            )
        }
        LucideIcon(LucideIcons.ChevronRight, tint = c.ink3, size = Spacing.l + Spacing.xs)
    }
}

private const val ROW_FILL = 0.72f

/** How many copies are in, all on loan, or unknown for a book found on the phone with no connection. */
@Composable
private fun copiesText(copies: Int): String = when {
    copies == OfflineCatalog.COPIES_UNKNOWN -> stringResource(R.string.catalog_copies_unknown)
    copies > 0 -> stringResource(R.string.catalog_available, copies)
    else -> stringResource(R.string.catalog_all_on_loan)
}

/** Says the list is the catalog saved on the phone, because the server could not be reached. */
@Composable
private fun FromDeviceNote() {
    Text(
        stringResource(R.string.catalog_from_device), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.shelfTap.ink2,
        modifier = Modifier.padding(horizontal = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
    )
}
private const val PILL_FILL = 0.12f

/** Cover addresses that failed to load: held back for a minute, at most 256 of them (see [FailedCovers]). */
private val failedCovers = FailedCovers()

/**
 * The cover: its colour and title underneath (so a book without an image is never an empty box), the image on top when there is one.
 * An address that failed is not requested again for a while ([FailedCovers]): with an unreachable image host (measured on the phone, where the
 * development data points at the emulator's 10.0.2.2) every card scrolling into view started a request that could only fail.
 */
@Composable
internal fun Cover(coverUrl: String?, title: String, modifier: Modifier, shape: Shape = RoundedCornerShape(Radius.tile), large: Boolean = false) {
    val baseUrl = LocalContainer.current.baseUrl
    val url = coverUrl?.let { baseUrl.resolve(it)?.toString() } // absolute or server-relative
    Box(modifier.clip(shape)) {
        TextCover(title, Modifier.fillMaxSize(), shape = shape, large = large)
        if (url != null && !failedCovers.isHeldBack(url)) {
            AsyncImage(
                model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                onError = { failedCovers.failed(url) },
            )
        }
    }
}

/**
 * [nowMs] is a monotonic clock in milliseconds (a seam for tests). The view model is kept for the session, one per book, so the page
 * asks the server again each time it opens ([refresh]), unless it got its answer less than [FRESH_MS] ago: a member going back and
 * forth between the list and the same book does not spend the shared per-address budget of the catalog routes (120 a minute for a
 * whole library Wi-Fi). A pull always asks.
 */
class TitleViewModel(
    private val repo: Repository,
    private val titleId: String,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : ViewModel() {
    data class PendingReserve(val shelfCopies: Int)

    data class UiState(
        val title: Load<TitleDetail> = Load.Loading, val busy: Boolean = false, val message: UiText? = null, val error: UiText? = null,
        val errorOffline: Boolean = false,
        val errorIsRetryableRefresh: Boolean = false,
        /** The page is drawn from what the list knew, and the server's answer (the total number of copies) has not arrived yet. */
        val partial: Boolean = false,
        /** Reserved now (queued), or the server said ALREADY_RESERVED: the button stays off and says why. */
        val reserved: Boolean = false,
        /** Held from the shelf for the member on this page (one reservation per member per title), and when it ends. */
        val heldHere: Int = 0,
        val holdUntil: String? = null,
        /** Non-null while the reserve confirmation dialog is open. */
        val pendingReserve: PendingReserve? = null,
        /** True after a COPY_TAKEN race when reload found 0 free copies, offering to join the queue. */
        val offerQueue: Boolean = false,
    )

    // A book the list showed opens at once from what the list knew (everything but the total number of copies); the server's answer replaces it.
    private val _state = MutableStateFlow(
        repo.seenTitle(titleId)?.let { s ->
            UiState(title = Load.Ready(TitleDetail(s.titleId, s.isbn, s.title, s.authors, s.subjects, s.coverUrl, s.copiesAvailable, copiesTotal = 0)), partial = true)
        } ?: UiState(),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    internal val fetches = Fetches(viewModelScope)
    /** True while a pull-to-refresh runs (the indicator). */
    val refreshing: StateFlow<Boolean> = fetches.pulling
    private var answeredAt: Long? = null

    init {
        fetches.restart { fetch() }
    }

    fun load() {
        _state.update { it.copy(title = Load.Loading, partial = false, error = null, errorOffline = false, errorIsRetryableRefresh = false) }
        fetches.restart { fetch() }
    }

    /**
     * Asks again for the copies on the shelf (someone borrowed the last one, a copy came back, the cover changed): quietly when the page
     * opens again, unless the answer is younger than [FRESH_MS], and always on a pull ([pulled]). The page stays while it asks; a
     * failure is said under the title. Before the page has loaded it is the plain load, and nothing runs twice.
     */
    fun refresh(pulled: Boolean = false) {
        if (_state.value.title !is Load.Ready) {
            if (!fetches.running) load()
            return
        }
        val at = answeredAt
        if (!pulled && at != null && nowMs() - at < FRESH_MS) return
        fetches.again(pulled) { fetch() }
    }

    private suspend fun fetch() {
        try {
            val detail = repo.title(titleId)
            answeredAt = nowMs()
            _state.update {
                it.copy(
                    title = Load.Ready(detail),
                    partial = false,
                    error = null,
                    errorOffline = false,
                    errorIsRetryableRefresh = false,
                    offerQueue = if (detail.copiesAvailable > 0) false else it.offerQueue,
                )
            }
            mine()
        } catch (e: ApiException) {
            // With the page already on screen (from the list, or an earlier answer), a failed answer is said under the title, not
            // instead of the page.
            _state.update {
                if (it.title is Load.Ready) it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network, errorIsRetryableRefresh = true)
                else it.copy(title = e.toFailed())
            }
        }
    }

    /**
     * The member's own reservations of this book, from the server: the copy held from the shelf (and when it ends) and a
     * queued reservation. A guest asks nothing; a failure is surfaced under the title with retry.
     */
    private suspend fun mine() {
        if (!repo.signedIn) return
        val open = try {
            repo.reservations().filter { it.titleId == titleId }
        } catch (e: ApiException) {
            _state.update {
                if (it.busy || it.error != null) it
                else it.copy(error = e.userMessage(), errorOffline = e is ApiException.Network, errorIsRetryableRefresh = true)
            }
            return
        }
        val holds = open.filter { it.fromShelf && it.status == ReservationStatus.READY }
        val queued = open.any { !it.fromShelf && (it.status == ReservationStatus.WAITING || it.status == ReservationStatus.READY) }
        val until = holds.mapNotNull { it.holdUntil }.maxOrNull()?.let(::formatDayTime)
        _state.update { if (it.busy) it else it.copy(heldHere = holds.size, holdUntil = until, reserved = queued) }
    }

    companion object {
        /** An answer younger than this is shown again without asking when the page reopens (a pull always asks). */
        const val FRESH_MS = 15_000L
    }

    /** Opens the confirmation dialog showing free copy count and pickup window (or queue note when 0 free). */
    fun requestReserve() {
        val current = _state.value
        val detail = (current.title as? Load.Ready)?.value ?: return
        if (current.busy || current.reserved || current.heldHere > 0) return
        _state.update {
            it.copy(
                pendingReserve = PendingReserve(shelfCopies = detail.copiesAvailable),
                error = null,
                errorOffline = false,
                errorIsRetryableRefresh = false,
                message = null,
                offerQueue = false,
            )
        }
    }

    fun dismissReserve() {
        _state.update { it.copy(pendingReserve = null) }
    }

    /** Confirms the open reservation dialog: sends expect="SHELF" when copies were free, omits expect for queue. */
    fun confirmReserve() {
        val pending = _state.value.pendingReserve ?: return
        _state.update { it.copy(pendingReserve = null) }
        reserve(expectShelf = pending.shelfCopies >= 1)
    }

    /** Joins the waitlist directly after a COPY_TAKEN race left 0 copies available. */
    fun joinQueue() {
        reserve(expectShelf = false)
    }

    fun reserve(expectShelf: Boolean? = null) {
        if (_state.value.busy) return
        val currentCopies = (_state.value.title as? Load.Ready)?.value?.copiesAvailable ?: OfflineCatalog.COPIES_UNKNOWN
        val sendExpectShelf = expectShelf ?: (currentCopies >= 1)
        _state.update {
            it.copy(
                busy = true,
                message = null,
                error = null,
                errorOffline = false,
                errorIsRetryableRefresh = false,
                offerQueue = false,
                pendingReserve = null,
            )
        }
        viewModelScope.launch {
            try {
                val r = repo.reserve(titleId, expect = if (sendExpectShelf) EXPECT_SHELF else null)
                if (r.fromShelf) {
                    val until = r.holdUntil?.let(::formatDayTime).orEmpty()
                    _state.update { it.copy(busy = false, heldHere = 1, holdUntil = until, message = uiText(R.string.title_held_msg, until)) }
                    try {
                        val detail = repo.title(titleId)
                        answeredAt = nowMs()
                        _state.update { it.copy(title = Load.Ready(detail), partial = false) }
                    } catch (_: ApiException) {
                        // the count is asked again on the next refresh
                    }
                } else {
                    _state.update { it.copy(busy = false, reserved = true, message = uiText(R.string.title_reserved)) }
                }
            } catch (e: ApiException) {
                val isCopyTaken = e is ApiException.Http && e.code == ErrorCode.COPY_TAKEN
                var reloadedCopies: Int? = null
                if (e is ApiException.Http && (isCopyTaken || e.code == ErrorCode.HOLD_LIMIT_REACHED)) {
                    try {
                        val detail = repo.title(titleId)
                        answeredAt = nowMs()
                        reloadedCopies = detail.copiesAvailable
                        _state.update { it.copy(title = Load.Ready(detail), partial = false) }
                    } catch (_: ApiException) {
                        // the reason below is still said; the count is asked again on the next refresh
                    }
                }
                _state.update {
                    it.copy(
                        busy = false,
                        error = e.userMessage(),
                        errorOffline = e is ApiException.Network,
                        errorIsRetryableRefresh = e is ApiException.Network,
                        reserved = it.reserved || (e is ApiException.Http && e.code == ErrorCode.ALREADY_RESERVED),
                        offerQueue = isCopyTaken && reloadedCopies == 0,
                    )
                }
            }
        }
    }
}

private const val EXPECT_SHELF = "SHELF"
