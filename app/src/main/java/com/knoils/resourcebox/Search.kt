package com.knoils.resourcebox

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HOT = listOf("办公软件", "解压工具", "系统优化", "Adobe", "微信")

/** 挂在 Activity 上：首页、详情页的标签都能把关键词送过来 */
class SearchVM : ViewModel() {
    var field by mutableStateOf(TextFieldValue()); private set
    val keyword get() = field.text.trim()
    var category by mutableStateOf("all"); private set
    var sort by mutableStateOf("default"); private set
    var history by mutableStateOf(Store.searchHistory); private set
    var wantFocus by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    val list = LazyListState()
    private var debounce: Job? = null
    /** 当前列表对应的词；翻页要用它，不能用正在输入的词 */
    private var searched = ""
    val paged = Paged(viewModelScope) { page -> fetchResources(page, category, sort, searched) }

    private var started = false

    /** 打开搜索页才请求；从别处带词进来时已经请求过 */
    fun start() { if (!started) { Cats.loadCache(); run() } }

    private fun run() {
        started = true
        debounce?.cancel()
        val word = keyword
        searched = word
        paged.reset(keep = true) {
            list.requestScrollToItem(0)
            if (word.isNotEmpty() && paged.items.isNotEmpty() && !paged.error) { Store.addSearch(word); history = Store.searchHistory }
        }
    }

    fun type(value: TextFieldValue) {
        val changed = value.text != field.text
        field = if (value.text.length <= 30) value else value.copy(value.text.take(30))
        if (!changed) return
        debounce?.cancel()
        if (keyword.isEmpty()) run() else debounce = viewModelScope.launch { delay(300); run() }
    }
    fun submit(word: String = field.text) { field = TextFieldValue(word.take(30), TextRange(word.length.coerceAtMost(30))); run() }
    fun clear() { field = TextFieldValue(); category = "all"; run() }
    fun pick(id: String) { if (id != category) { category = id; sort = "default"; run() } }
    fun sortBy(key: String) { if (key != sort) { sort = key; run() } }
    fun wipe() { Ui.dialog = DialogSpec("清空搜索记录", "搜过的词会全部删掉。", "清空") { Store[Store.SEARCH] = null; history = emptyList() } }
}

@Composable
fun searchVM(): SearchVM = viewModel(LocalActivity.current as ComponentActivity) { SearchVM() }

@Composable
fun SearchScreen() {
    val vm = searchVM()
    LaunchedEffect(Unit) { vm.start() }
    if (LocalWide.current != Wide.Expanded) return SearchList(Modifier.fillMaxSize(), null)
    // 横屏平板：左边列表，右边直接看详情
    val shown = vm.selected ?: vm.paged.items.firstOrNull()?.id
    Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(24.dp)) {
        SearchList(Modifier.width(360.dp).fillMaxHeight(), shown)
        Box(Modifier.weight(1f).fillMaxHeight().statusBarsPadding().padding(vertical = 24.dp).clip(MaterialTheme.shapes.large)) {
            if (shown != null) key(shown) { DetailScreen(shown, pane = true) }
        }
    }
}

@Composable
private fun SearchList(modifier: Modifier, shown: String?) {
    val vm = searchVM()
    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    val wide = LocalWide.current
    val margin = if (wide == Wide.Expanded) 0.dp else wide.margin
    var focused by remember { mutableStateOf(false) }
    val idle = focused && vm.keyword.isEmpty()
    LoadMore(vm.list, vm.paged)
    val dim = dimming(vm.paged.waiting)
    BackHandler(focused) { focus.clearFocus() }

    // 结果从搜索框底下滚过，搜索框浮在上面折射它
    val results = rememberBackdrop()
    val gap = if (wide == Wide.Expanded) 24.dp else 12.dp
    val head = statusBar() + gap + (if (idle) 56.dp else 108.dp) + 8.dp
    Box(modifier) {
        Box(Modifier.fillMaxSize().backdrop(results).ambient()) {
            val columns = if (wide == Wide.Medium) 2 else 1
            if (idle) Idle(vm, margin, head) { focus.clearFocus(); vm.submit(it) }
            else LazyColumn(Modifier.fillMaxSize(), vm.list, PaddingValues(top = head, bottom = (if (wide == Wide.Compact) TAB_BAR else 0.dp) + 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                // 加载时这一行也留着，换掉再重建的话排序滑块就没有动画了
                if (vm.paged.items.isNotEmpty()) item(key = "count") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = margin), verticalAlignment = Alignment.CenterVertically) {
                        Hint(if (vm.paged.error) "" else "共找到 ${vm.paged.total} 个", Modifier.weight(1f))
                        Segments(SORTS, vm.sort, vm::sortBy)
                    }
                }
                when {
                    vm.paged.loading -> item(key = "skeleton") { Skeleton(6, glide()) }
                    vm.paged.error -> item(key = "error") { EmptyState(Empty.Error) { vm.paged.reset() } }
                    vm.paged.items.isEmpty() -> item(key = "empty") { Box(glide()) { EmptyState(Empty.Search, action = "求资源") { nav.request() } } }
                    else -> {
                        resourceRows(vm.paged.items, columns, dim) { it, m ->
                            ResourceRow(
                                it, Cats.name(it.category), { focus.clearFocus(); if (wide == Wide.Expanded) vm.selected = it.id else nav.detail(it.id, it) },
                                { tag -> focus.clearFocus(); vm.submit(tag) }, m, vm.keyword, it.id == shown, if (wide == Wide.Expanded) 0.dp else if (columns == 2) 8.dp else margin
                            )
                        }
                        pagedFooter(vm.paged)
                    }
                }
            }
        }
        TopFade()
        Column(Modifier.statusBarsPadding().padding(top = gap).padding(horizontal = if (wide == Wide.Expanded) 0.dp else 12.dp).liquidGlass(results, 28.dp, blur = 8.dp)) {
            SearchBox(vm, Modifier) { focused = it }
            if (!idle) ChipRow(Modifier.padding(bottom = 4.dp), 12.dp) {
                Chip("全部", vm.category == "all", { vm.pick("all") })
                Cats.list.forEach { Chip(it.name, vm.category == it.id, { vm.pick(it.id) }) }
            }
        }
    }
}

@Composable
private fun SearchBox(vm: SearchVM, modifier: Modifier, onFocus: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(vm.wantFocus) { if (vm.wantFocus) { requester.requestFocus(); vm.wantFocus = false } }
    BasicTextField(
        vm.field, vm::type, modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { onFocus(it.isFocused) }.semantics { contentDescription = "搜索资源" },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface), singleLine = true, cursorBrush = SolidColor(scheme.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { focus.clearFocus(); vm.submit() }
    ) { inner ->
        Row(
            Modifier.height(56.dp).padding(start = 20.dp, end = 4.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, null)
            Box(Modifier.weight(1f)) {
                if (vm.field.text.isEmpty()) Text("搜名称或用途", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                inner()
            }
            if (vm.field.text.isNotEmpty()) IconBtn(Icons.Rounded.Close, "清空搜索", vm::clear)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Idle(vm: SearchVM, margin: Dp, top: Dp, onPick: (String) -> Unit) = LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(top = top, bottom = TAB_BAR + 32.dp)) {
    item {
        SectionTitle("最近搜过", Modifier.padding(top = 16.dp).padding(start = margin, end = 4.dp)) {
            if (vm.history.isNotEmpty()) TextBtn("清空", vm::wipe, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (vm.history.isEmpty()) Hint("搜过的词会留在这里。", Modifier.padding(horizontal = margin, vertical = 8.dp))
        else FlowRow(Modifier.padding(horizontal = margin), Arrangement.spacedBy(8.dp)) { vm.history.forEach { SmallButton(it, { onPick(it) }, tonal = true) } }
    }
    item {
        SectionTitle("大家在搜", Modifier.padding(top = 16.dp).padding(horizontal = margin))
        Column(Modifier.padding(horizontal = margin).fillMaxWidth().prism(28.dp).padding(vertical = 4.dp)) {
            HOT.forEachIndexed { i, word ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(word) }.height(52.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text("${i + 1}", Modifier.width(24.dp), textAlign = TextAlign.Center, style = Mono, color = if (i < 3) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (i < 3) FontWeight.Bold else null)
                    Text(word, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
