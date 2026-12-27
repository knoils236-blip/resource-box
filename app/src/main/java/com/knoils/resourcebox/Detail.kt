package com.knoils.resourcebox

import android.webkit.WebView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import org.json.JSONObject

private val REPORT_REASONS = listOf("违规内容", "侵权/盗版", "链接失效", "虚假信息", "其他")

class DetailVM(val id: String) : ViewModel() {
    var detail by mutableStateOf<Detail?>(null); private set
    var loading by mutableStateOf(true); private set
    var docHtml by mutableStateOf(""); private set
    var toc by mutableStateOf<List<TocItem>>(emptyList()); private set
    var faved by mutableStateOf(Store.saved(Store.FAV).any { it.id == id }); private set
    private var toggling = false

    init { load() }

    fun load() {
        loading = true
        viewModelScope.launch {
            attempt {
                val raw = Store.cached("detail_$id", Store.DETAIL_TTL)?.let(::JSONObject)
                    ?: Api.data("getResourceDetail", "id" to id).also { Store.cache("detail_$id", it.toString()) }
                val d = raw.toDetail()
                detail = d
                Store.addHistory(Saved(d.base.id, d.base.title, d.base.cover))
                loading = false
                launch { attempt { faved = Api.data("favorite", "action" to "status", "ids" to listOf(id).toJson()).optJSONObject("map")?.optBoolean(id) ?: faved } }
                if (d.docHtml.isNotEmpty()) {
                    val (html, items) = parseToc(d.docHtml)
                    toc = items
                    docHtml = attempt { Api.resolveHtml(html) } ?: html
                }
            }
            loading = false
        }
    }

    /** 先改界面再等云端；断网时收藏暂存本地，下次打开“我的”会补传 */
    fun toggleFav() {
        val base = detail?.base ?: return
        if (toggling) return
        toggling = true
        val old = faved
        faved = !old
        viewModelScope.launch {
            val local = Store.saved(Store.FAV)
            attempt({ e ->
                when {
                    !old -> { Store.setSaved(Store.FAV, listOf(Saved(base.id, base.title, base.cover)) + local.filter { it.id != id }); Ui.toast("没连上网络，先存在本机") }
                    local.any { it.id == id } -> Store.setSaved(Store.FAV, local.filter { it.id != id })
                    else -> { faved = old; Ui.toast(e.message!!) }
                }
            }) {
                faved = Api.data("favorite", "action" to "toggle", "id" to id).optBoolean("faved")
                Ui.toast(if (faved) "已加入收藏" else "已取消收藏")
            }
            toggling = false
        }
    }

    fun report(reason: String, note: String, onDone: () -> Unit) = Ui.submit(viewModelScope) {
        val res = Api.raw("report", json("resourceId" to id, "reason" to reason, "content" to note))
        onDone()
        Ui.toast(res.str("message").ifEmpty { "举报已提交" })
    }
}

@Composable
fun DetailScreen(id: String, pane: Boolean = false, item: Resource? = null, unfold: Unfolding = Unfolded) {
    val vm: DetailVM = viewModel(key = "detail_$id") { DetailVM(id) }
    val nav = LocalNav.current
    val context = LocalContext.current
    val detail = vm.detail
    val body = rememberBackdrop()
    // 已经加载过的（比如从补链页返回）直接显示，不再淡入一遍
    val waited = remember { vm.loading || !unfold.settled }
    val top = if (pane) 72.dp else statusBar() + 64.dp
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().backdrop(body).ambient().then(if (pane) Modifier.prism() else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                vm.loading || !unfold.settled -> Column(Modifier.widthIn(max = 720.dp).rise(unfold, top).padding(top = top)) { if (item != null) Head(item, LocalWide.current.margin); Skeleton() }
                detail == null -> Box(Modifier.padding(top = top)) { EmptyState(Empty.Error, "资源不存在或已下架", "也可能是网络没连上，可以再试一次") { vm.load() } }
                else -> Content(vm, detail, pane, top, unfold, waited)
            }
        }
        if (!pane) TopFade()
        Row(Modifier.fillMaxWidth().then(if (pane) Modifier else Modifier.statusBarsPadding()).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.SpaceBetween) {
            if (pane) Spacer(Modifier) else Box(Modifier.liquidGlass(body, 24.dp)) { BackButton { nav.popBackStack() } }
            if (detail != null) Row(Modifier.liquidGlass(body, 24.dp)) {
                IconBtn(if (vm.faved) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (vm.faved) "取消收藏" else "收藏", vm::toggleFav, MaterialTheme.colorScheme.onSurface)
                IconBtn(Icons.Rounded.Share, "分享", { context.share("${detail.base.title} · PickBox" + if (detail.jumpUrl.isEmpty()) "" else "\n${detail.jumpUrl}") }, MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** 卡片展开时，标题从卡片里一路升到页面顶部 */
private fun Modifier.rise(unfold: Unfolding, top: Dp) = if (unfold.card == null) this else graphicsLayer { translationY = (unfold.card.top - top.toPx() - 6.dp.toPx()) * unfold.left() }

@Composable
private fun Head(item: Resource, margin: Dp) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal = margin).padding(top = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        ResIcon(item.cover, 72.dp)
        Column {
            Text(item.title, Modifier.semantics { heading() }, style = if (item.title.length > 12) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.isTop) Tag("置顶")
                Hint("更新于 ${formatDate(item.updateTime).ifEmpty { "—" }}")
            }
        }
    }
    Text(
        listOf("v${item.version.ifEmpty { "1.0.0" }}", item.size.ifEmpty { "大小未知" }, "${formatCount(item.views)} 次浏览").joinToString(" | "),
        Modifier.padding(horizontal = margin).padding(top = 20.dp, bottom = 24.dp), style = Mono, color = scheme.onSurfaceVariant
    )
}

@Composable
private fun Content(vm: DetailVM, d: Detail, pane: Boolean, top: Dp, unfold: Unfolding, waited: Boolean) {
    val nav = LocalNav.current
    val search = searchVM()
    val scheme = MaterialTheme.colorScheme
    val margin = if (pane) 24.dp else LocalWide.current.margin
    val inline = LocalWide.current == Wide.Expanded
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var sheet by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    var tocOpen by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var webTop by remember { mutableFloatStateOf(0f) }
    var viewTop by remember { mutableFloatStateOf(0f) }
    var sent by remember { mutableStateOf(false) }
    LifecycleResumeEffect(d.base.id) { sent = Store["relink_sent_${d.base.id}"] != null; onPauseOrDispose {} }
    val relink = { sheet = false; if (sent) Ui.toast("补链申请已提交") else nav.navigate("relink/${android.net.Uri.encode(d.base.id)}") }

    val shown = remember { Animatable(if (waited) 0f else 1f) }
    val fading by remember { derivedStateOf { shown.value < 1f } }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(420)) }
    Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().onGloballyPositioned { viewTop = it.positionInRoot().y }.rise(unfold, top).verticalScroll(scroll).navigationBarsPadding().padding(top = top, bottom = 24.dp)) {
        Head(d.base, margin)
        // 标题已经在了，其余内容加载好后淡入，占位条同时在原处淡出
        if (fading) Box(Modifier.layout { m, c -> val p = m.measure(c); layout(p.width, 0) { p.place(0, 0) } }.graphicsLayer { alpha = 1f - shown.value }.clearAndSetSemantics { }) { Skeleton() }
        Column(Modifier.graphicsLayer { alpha = shown.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
            if (!(inline && d.jumpUrl.isEmpty())) Row(Modifier.padding(horizontal = margin), Arrangement.spacedBy(8.dp)) {
                if (d.links.isNotEmpty() && !inline) MainButton("获取资源", { sheet = true }, Modifier.weight(1f))
                if (d.jumpUrl.isNotEmpty()) {
                    if (d.links.isEmpty() || inline) MainButton("前往官网下载", { nav.web(d.jumpUrl) }, Modifier.weight(1f))
                    else LineButton("官网", { nav.web(d.jumpUrl) }, icon = Icons.Rounded.Language)
                }
            }
            if (inline && d.links.isNotEmpty()) Section("从哪里下载", margin) { Links(d.links, relink) }
            val banners = d.screenshots.ifEmpty { listOf(d.base.cover).filter { it.isNotEmpty() } }
            if (banners.isNotEmpty()) Row(Modifier.padding(top = 32.dp).horizontalScroll(rememberScrollState()).padding(horizontal = margin), Arrangement.spacedBy(8.dp)) {
                banners.forEachIndexed { i, url ->
                    AsyncImage(
                        url, "第 ${i + 1} 张截图",
                        Modifier.height(216.dp).widthIn(min = 120.dp, max = 380.dp).clip(RoundedCornerShape(24.dp)).background(scheme.surfaceContainerHigh).border(1.dp, LocalExtra.current.ring, RoundedCornerShape(24.dp)).clickable { Ui.preview = banners to i },
                        contentScale = ContentScale.FillHeight
                    )
                }
            }
            if (d.description.isNotEmpty() || d.base.tags.isNotEmpty()) Section("介绍", margin) {
                if (d.description.isNotEmpty()) Text(d.description, style = MaterialTheme.typography.bodyLarge, color = LocalExtra.current.bodyText)
                if (d.base.tags.isNotEmpty()) ChipRow(Modifier.padding(top = 8.dp), 0.dp) {
                    d.base.tags.forEach { tag -> Chip(tag, false, { search.submit(tag); nav.navigate("search") { launchSingleTop = true } }) }
                }
            }
            if (d.features.isNotEmpty()) Section("能做什么", margin) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    d.features.forEach { Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { Icon(Icons.Rounded.Check, null, tint = scheme.onSurfaceVariant); Text(it, style = MaterialTheme.typography.bodyLarge) } }
                }
            }
            if (vm.docHtml.isNotEmpty() || d.steps.isNotEmpty()) Section("怎么安装", margin, { if (vm.toc.isNotEmpty()) TextBtn("目录", { tocOpen = true }) }) {
                if (vm.docHtml.isNotEmpty()) HtmlView(
                    vm.docHtml, Modifier.fillMaxWidth().onGloballyPositioned { webTop = it.positionInRoot().y }, onReady = { web = it }, onLink = nav::web
                ) else Steps(d.steps)
            }
            if (d.related.isNotEmpty()) Section("相关资源", margin, panel = false) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = margin - 8.dp), Arrangement.spacedBy(8.dp)) {
                    d.related.forEach { r ->
                        Column(
                            Modifier.width(88.dp).clip(MaterialTheme.shapes.medium).clickable {
                                if (pane) search.selected = r.id else nav.detail(r.id) { popUpTo(DETAIL) { inclusive = true } }
                            }.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ResIcon(r.cover, 72.dp)
                            Text(r.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            Text(r.relReason, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Talk(d.base.id, margin)
            Column(Modifier.padding(horizontal = margin).padding(top = 12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HelpCard(if (sent) Icons.Rounded.Check else Icons.Rounded.LinkOff, if (sent) "已申请补链" else "链接打不开", scheme.onSurfaceVariant, relink)
                    HelpCard(Icons.Outlined.Flag, "举报", scheme.error) { report = true }
                }
                if (d.copyright.isNotEmpty()) Text("版权信息：${d.copyright}", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Text(
                    "本平台仅提供资源信息索引与整理，所有资源版权归原作者所有。如认为内容侵犯您的权益，请通过「我的 - 意见反馈」联系我们，我们将及时处理。",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
                )
            }
        }
    }

    if (sheet) Sheet("从哪里下载", { sheet = false }) { Links(d.links, relink) }
    if (report) ReportSheet({ report = false }) { reason, note -> vm.report(reason, note) { report = false } }
    if (tocOpen) ActionSheet("目录", vm.toc.map { if (it.level == 3) "　　${it.text}" else it.text }, { tocOpen = false }) { i ->
        web?.evaluateJavascript("document.getElementById('${vm.toc[i].id}').getBoundingClientRect().top") { inDoc ->
            // 标题停在顶部按钮下面一点
            val y = with(density) { ((inDoc.toFloatOrNull() ?: 0f).dp - top - 16.dp).toPx() }
            scope.launch { scroll.animateScrollBy(webTop - viewTop + y) }
        }
    }
}

@Composable
private fun Section(title: String, margin: Dp, trailing: @Composable RowScope.() -> Unit = {}, panel: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(top = 24.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = margin), trailing)
        Column(if (panel) Modifier.padding(horizontal = margin).fillMaxWidth().prism(28.dp).padding(20.dp) else Modifier, content = content)
    }

/** 详情页底部的求助入口，两张等宽 */
@Composable
private fun RowScope.HelpCard(icon: ImageVector, text: String, tint: Color, onClick: () -> Unit) = Row(
    Modifier.weight(1f).tapCard(onClick = onClick).semantics { role = Role.Button }.heightIn(min = 60.dp).padding(horizontal = 12.dp),
    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically
) {
    Icon(icon, null, Modifier.size(22.dp), tint)
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Steps(steps: List<Step>) = steps.forEachIndexed { i, s ->
    val images = steps.map { it.image }.filter { it.isNotEmpty() }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 12.dp), Arrangement.spacedBy(16.dp)) {
        Text("${i + 1}", Modifier.width(24.dp).padding(top = 4.dp), style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Column(Modifier.weight(1f)) {
            Text(s.title, style = MaterialTheme.typography.bodyLarge)
            if (s.content.isNotEmpty()) Hint(s.content, Modifier.padding(top = 2.dp))
            if (s.image.isNotEmpty()) AsyncImage(
                s.image, "第 ${i + 1} 步配图",
                Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 80.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { Ui.preview = images to images.indexOf(s.image) },
                contentScale = ContentScale.FillWidth
            )
        }
    }
    if (i < steps.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ColumnScope.Links(links: List<Link>, onBroken: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(-1) }
    Hint("链接和提取码一起复制。App 不会直接跳转，请到浏览器或网盘 App 里打开。", Modifier.padding(top = 4.dp, bottom = 12.dp))
    links.forEachIndexed { i, l ->
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(scheme.surfaceContainerHigh, CircleShape), Alignment.Center) {
                Text(l.platform.takeWhile { it.isDigit() }.take(3).ifEmpty { l.platform.take(1) }, style = MaterialTheme.typography.titleMedium)
                Box(Modifier.align(Alignment.BottomEnd).size(12.dp).background(LocalExtra.current.sheet, CircleShape).padding(2.dp).background(Color(platformColor(l.platform)), CircleShape))
            }
            Column(Modifier.weight(1f)) {
                Text(l.platform.ifEmpty { "未知网盘" }, style = MaterialTheme.typography.bodyLarge)
                if (l.code.isNotEmpty()) Text(
                    "提取码 ${l.code}", Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClickLabel = "只复制提取码") { context.copy(l.code, "提取码已复制") }.padding(vertical = 4.dp), style = Mono, color = scheme.onSurfaceVariant
                ) else Text("不用提取码", style = Mono, color = scheme.onSurfaceVariant)
                if (l.note.isNotEmpty()) Text(l.note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            SmallButton(if (copied == i) "已复制" else "复制链接", { copied = i; context.copy(if (l.code.isEmpty()) l.url else "${l.url} 提取码：${l.code}") }, Modifier.width(96.dp), tonal = copied == i)
        }
    }
    TextBtn("链接打不开", onBroken, Modifier.offset(x = (-12).dp), scheme.onSurfaceVariant)
}

@Composable
private fun ReportSheet(onClose: () -> Unit, onSend: (String, String) -> Unit) = Sheet("举报这个资源", onClose) {
    var reason by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    Column(Modifier.padding(top = 8.dp).selectableGroup()) {
        REPORT_REASONS.forEach { r ->
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).selectable(reason == r, role = Role.RadioButton) { reason = r }.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                Mark(reason == r, Modifier.padding(start = 4.dp, end = 12.dp)); Text(r, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    Field("补充说明，可以不写", note, { note = it }, Modifier.padding(top = 12.dp), 200, lines = 3, counter = true)
    Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
        LineButton("取消", LocalClose.current, Modifier.weight(1f))
        MainButton("提交举报", { if (reason.isEmpty()) Ui.toast("请选择举报原因") else onSend(reason, note.trim()) }, Modifier.weight(1f), enabled = reason.isNotEmpty())
    }
}
