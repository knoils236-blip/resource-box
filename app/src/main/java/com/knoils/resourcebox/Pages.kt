package com.knoils.resourcebox

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.json.JSONObject

// ---------- 全部分类 ----------

class CategoryVM : ViewModel() {
    var cats by mutableStateOf<List<Category>>(emptyList()); private set
    var loading by mutableStateOf(true); private set
    var error by mutableStateOf(false); private set
    var active by mutableStateOf(""); private set
    /** 右边现在显示的分类，等新内容到了才跟上 active */
    var shown by mutableStateOf(""); private set
    val list = LazyListState()
    var sort by mutableStateOf("default"); private set
    val paged = Paged(viewModelScope) { fetchResources(it, active, sort) }

    init { load() }

    fun load() {
        loading = true; error = false
        viewModelScope.launch {
            attempt({ error = true }) {
                val arr = Api.data("getResources", "page" to 1, "pageSize" to 1, "withCategories" to true).optJSONArray("categories")
                Cats.update(arr)
                cats = arr.objects().map { Category(it.str("_id"), it.str("name")) }
                cats.firstOrNull()?.let { active = it.id; shown = it.id; paged.reset() }
            }
            loading = false
        }
    }
    fun pick(id: String) { if (id != active) { active = id; sort = "default"; reload() } }
    fun sortBy(key: String) { if (key != sort) { sort = key; reload() } }
    private fun reload() = paged.reset(keep = true) { shown = active; list.requestScrollToItem(0) }
}

@Composable
fun CategoryScreen() {
    val vm: CategoryVM = viewModel { CategoryVM() }
    val search = searchVM()
    val nav = LocalNav.current
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        PageBar("全部分类", { nav.popBackStack() })
        when {
            vm.loading -> Skeleton()
            vm.error -> EmptyState(Empty.Error) { vm.load() }
            vm.cats.isEmpty() -> EmptyState(text = "还没有任何分类", tip = "管理员添加分类后，就能在这里浏览")
            else -> Row {
                val thumb = LocalExtra.current.thumb
                val spots = remember { mutableStateMapOf<String, Rect>() }
                Column(
                    Modifier.navigationBarsPadding().padding(start = 12.dp, bottom = 12.dp).width(if (LocalWide.current == Wide.Compact) 92.dp else 184.dp).prism(28.dp)
                        .verticalScroll(rememberScrollState()).padding(4.dp).goo(remember { Blob() }, spots[vm.active], Liquid(thumb, thumb, thumb), vertical = true).selectableGroup()
                ) {
                    vm.cats.forEach { c ->
                        val on = c.id == vm.active
                        val ink by animateColorAsState(if (on) scheme.onSurface else scheme.onSurfaceVariant, tween(180), label = "ink")
                        Box(
                            Modifier.fillMaxWidth().onPlaced { spots[c.id] = it.boundsInParent() }.clip(CircleShape)
                                .selectable(on, role = Role.Tab) { vm.pick(c.id) }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), Alignment.CenterStart
                        ) { Text(c.name, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
                PagedColumn(vm.paged, { it.id }, "这个分类还是空的", "换个分类看看吧", vm.list, {
                    Column(Modifier.padding(horizontal = 8.dp)) {
                        SectionTitle(vm.cats.first { it.id == vm.shown }.name) { if (!vm.paged.loading && !vm.paged.error) Hint("${vm.paged.total} 个", Modifier.padding(end = 8.dp)) }
                        Segments(SORTS, vm.sort, vm::sortBy)
                    }
                }) { ResourceRow(it, null, { nav.detail(it.id, it) }, { tag -> search.submit(tag); nav.navigate("search") { launchSingleTop = true } }, margin = 8.dp) }
            }
        }
    }
}

// ---------- 求资源 / 补链 ----------

@Composable
fun FormBody(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LocalWide.current.margin, vertical = 16.dp), content = content)

/** 表单和长文的玻璃底，字不直接压在流动的背景上 */
@Composable
fun Panel(modifier: Modifier = Modifier, pad: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().prism(28.dp).padding(pad), content = content)

@Composable
fun RequestScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var content by rememberSaveable { mutableStateOf("") }
    var contact by rememberSaveable { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    Page("求资源", bottom = {
        MainButton("提交需求", {
            if (content.isBlank()) bad = true else Ui.submit(scope) {
                Api.data("userMessage", "action" to "add", "content" to content.trim(), "contact" to contact.trim())
                Ui.toast("已提交，感谢反馈")
                nav.popBackStack()
            }
        }, Modifier.fillMaxWidth())
    }) {
        FormBody {
            Text("写个名字就行，说得越细越好找。管理员收到后会尽快补上。", Modifier.padding(bottom = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Panel {
                Field("你需要的资源", content, { content = it; bad = false }, max = 500, hint = "比如：能剪 4K 视频的软件，要中文版", lines = 5, error = if (bad) "先写上你需要的资源" else null, counter = true)
                Field("联系方式，可以不写", contact, { contact = it }, Modifier.padding(top = 12.dp), 50, "微信号、QQ 或邮箱")
            }
            Text("我们只用这些信息补充资源，不会公开你的联系方式。", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun RelinkScreen(id: String) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<Detail?>(null) }
    var error by remember { mutableStateOf(false) }
    var attemptNo by remember { mutableIntStateOf(0) }
    var platform by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(attemptNo) {
        error = false
        val raw = Store.cached("detail_$id", Store.DETAIL_TTL)?.let(::JSONObject) ?: attempt({ error = true }) { Api.data("getResourceDetail", "id" to id) }
        detail = raw?.toDetail()
    }
    val platforms = detail?.links.orEmpty().map { it.platform.ifEmpty { "未知网盘" } }.distinct()
    Page("补链申请", bottom = if (platforms.isEmpty()) null else {
        {
            MainButton("提交补链申请", {
                if (platform.isEmpty()) Ui.toast("请选择失效的网盘") else Ui.submit(scope) {
                    Api.data("relink", "action" to "add", "resourceId" to id, "platform" to platform, "note" to note.trim())
                    Store["relink_sent_$id"] = "1"
                    Ui.toast("已发送补链申请")
                    nav.popBackStack()
                }
            }, Modifier.fillMaxWidth())
        }
    }) {
        when {
            error -> EmptyState(Empty.Error) { attemptNo++ }
            detail == null -> Skeleton(3)
            platforms.isEmpty() -> EmptyState(text = "这个资源没有网盘链接", tip = "没有可以反馈失效的链接，不用补链")
            else -> FormBody {
                Text("「${detail!!.base.title}」的哪个链接打不开？", style = MaterialTheme.typography.titleLarge)
                Hint("管理员收到后会尽快补上能用的链接。", Modifier.padding(top = 4.dp, bottom = 16.dp))
                Column(Modifier.prism(28.dp).padding(4.dp).selectableGroup()) {
                    platforms.forEach { p ->
                        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).selectable(platform == p, role = Role.RadioButton) { platform = p }.height(56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Mark(platform == p, Modifier.padding(start = 16.dp))
                            Box(Modifier.size(8.dp).background(Color(platformColor(p)), CircleShape))
                            Text(p, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Panel(Modifier.padding(top = 12.dp)) { Field("补充说明，可以不写", note, { note = it }, max = 300, hint = "比如：提示文件已失效，或想换一个网盘", lines = 4, counter = true) }
                Text("我们只用这些信息处理补链。", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------- 更新日志 / 我的留言 ----------

/** 按页取 JSON 列表的页面共用 */
class JsonListVM(load: suspend (Int) -> JSONObject) : ViewModel() {
    val paged = Paged(viewModelScope) { page -> load(page).let { PageData(it.optJSONArray("list").objects(), it.optBoolean("hasMore"), it.optInt("total", -1)) } }
    init { paged.reset() }
}

/** 列表里的一张玻璃卡片 */
@Composable
fun Modifier.card() = fillMaxWidth().padding(horizontal = LocalWide.current.margin, vertical = 4.dp).prism().padding(horizontal = 16.dp, vertical = 14.dp)

@Composable
fun LogRow(it: JSONObject) = Column(Modifier.card()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(it.str("title"), Modifier.weight(1f, false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Tag(if (it.str("action") == "create") "新增" else "更新", solid = it.str("action") == "create")
        }
        Text("v${it.str("version")}", style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(it.str("remark"), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium)
    Text(formatDate(it.str("createTime")), Modifier.padding(top = 4.dp), style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun ChangelogScreen() {
    val vm: JsonListVM = viewModel { JsonListVM { Api.data("getChangelog", "page" to it, "pageSize" to 15) } }
    Page("更新日志") {
        PagedColumn(vm.paged, { it.str("_id") }, "暂无更新记录", "资源有更新时会写在这里") { LogRow(it) }
    }
}

@Composable
fun MyMessagesScreen() {
    val nav = LocalNav.current
    val vm: JsonListVM = viewModel { JsonListVM { Api.data("myMessages", "page" to it, "pageSize" to 15) } }
    Page("我的留言", bottom = { MainButton(if (vm.paged.items.isEmpty()) "求资源" else "再提一条需求", { nav.request() }, Modifier.fillMaxWidth()) }) {
        PagedColumn(vm.paged, { it.str("_id") }, "还没有留言", "想要什么资源，点下面的按钮告诉我们") {
            Column(Modifier.card()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val done = it.str("status") == "done"
                    Tag(if (done) "已处理" else "处理中", solid = done)
                    Text(formatDate(it.str("createTime")), style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(it.str("content"), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge)
                if (it.str("contact").isNotEmpty()) Hint("联系方式：${it.str("contact")}", Modifier.padding(top = 2.dp))
            }
        }
    }
}

// ---------- 隐私政策 / 用户协议 ----------

private const val DOC_DATE = "更新于 2026-12-28"

/** # 开头是小标题，- 开头是条目，** 之间加粗 */
private val PRIVACY = """
# 一、我们收集的信息
在您使用「PickBox」时，我们仅收集为提供资源索引服务所必要的信息：
- 账号信息：注册时填写的邮箱和密码。邮箱用于登录、接收验证码，以及标识收藏、留言等个人数据的归属；密码只保存加密散列，我们看不到原文；
- 头像和昵称：默认只保存在您的手机上。您第一次发表评论或私信时会上传到服务器，并显示给其他用户；没有起昵称的显示为「盒友」加编号，不会显示您的邮箱；
- 评论和私信：您发表的评论所有用户可见；私信只有您和对方可见，保存在我们的服务器上，没有端到端加密；
- 网络地址：登录和获取验证码时会短时保存 IP 地址的散列，用于防止恶意尝试；
- 您主动提交的内容：包括补链申请、资源需求、留言反馈中填写的联系方式（如微信、QQ）与邮箱；
- 使用统计：资源浏览量、搜索词等聚合数据，用于优化检索体验。
# 二、我们如何使用信息
- 为您提供收藏、浏览记录等个性化功能；
- 处理您提交的补链申请和资源需求，处理进度可在「我的留言」查看；
- 用于产品运营统计与搜索排序优化。我们不会将您的个人信息用于上述目的之外的用途。
# 三、信息的存储与安全
您的数据存储在我们自己租用的服务器上，传输过程加密，密码只保存加密后的散列。我们采取合理的技术措施保护信息安全，防止数据泄露、篡改或丢失。
# 四、信息共享
我们**不向任何第三方出售或提供**您的个人信息。本平台仅提供资源信息的整理与索引，所有下载链接均指向第三方网盘，打开链接即离开本 App。发送验证码邮件时，您的邮箱地址会经过我们使用的邮件服务商。点「检查与更新」时会连接 GitHub 查询和下载安装包，GitHub 能看到您的网络地址。
# 五、您的权利
- 您可随时删除自己的评论，屏蔽不想收到私信的用户；
- 您可随时在「我的」中清空历史记录、取消收藏、退出登录；
- 您可随时在「我的」-「编辑」中注销账号，注销后账号、收藏、留言、评论、私信、头像等相关数据会立即删除，不能恢复；
- 如对信息处理有疑问或主张删除，可通过意见反馈中的邮箱联系我们，我们将在 3 个工作日内响应。
# 六、未成年人保护
本 App 主要面向成年用户。若您为未成年人，请在监护人陪同下使用。
# 七、政策更新
我们可能不时更新本政策，重大变更将通过 App 内公告或更新日志告知。继续使用即视为同意更新后的内容。
""".trim()

private val AGREEMENT = """
# 一、服务性质
「PickBox」是一个**资源信息索引平台**。本平台仅对网络上的资源信息进行整理、分类与检索呈现，**不存储、不分发任何资源文件本身**。
# 二、下载链接
所有下载链接均指向第三方网盘或官方网站。打开链接即离开本 App，相关资源的内容、安全性与合规性由资源提供方负责。请您在下载前自行判断，注意防范病毒与诈骗。
# 三、版权与侵权处理
- 所有资源的版权归原作者或原权利人所有；
- 如您认为本平台展示的内容侵犯您的合法权益，请通过「意见反馈 / 版权投诉」提交侵权说明与权属证明；
- 我们收到有效投诉后将在 3 个工作日内核实，并对涉嫌侵权的内容作下架或断开链接处理。
# 四、用户行为规范
- 不得利用本平台发布违法、侵权或骚扰性内容；
- 不得在评论和私信中发布违法违规、侵权、辱骂骚扰、广告或传播恶意链接的内容，被举报核实后我们会删除；
- 不得通过补链 / 需求提交功能传播违规链接；
- 违反上述规范，我们有权限制或终止相关功能的使用。
# 五、免责声明
在适用法律允许的最大范围内，本平台对以下情形不承担责任：因第三方资源失效、链接变动、资源本身问题导致的任何损失；因网络环境与不可抗力造成的服务中断；以及用户因使用外部链接产生的任何后果。
# 六、协议变更
我们保留随时修改本协议的权利，修改后的内容以 App 内展示为准。继续使用本服务即视为接受修改后的协议。
""".trim()

@Composable
private fun Doc(title: String, text: String, other: String, onBack: () -> Unit, onOther: () -> Unit) = Page(title, onBack) {
    FormBody {
        Text(DOC_DATE, style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
        text.removePrefix("# ").split("\n# ").forEach { part ->
            val lines = part.lines()
            Panel(Modifier.padding(top = 12.dp), 20.dp) {
                Text(lines[0], Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                lines.drop(1).forEach { line ->
                    Row(Modifier.padding(top = 8.dp)) {
                        if (line.startsWith("- ")) Text("•", Modifier.width(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(buildAnnotatedString {
                            line.removePrefix("- ").split("**").forEachIndexed { i, s -> if (i % 2 == 1) { pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold)); append(s); pop() } else append(s) }
                        }, style = MaterialTheme.typography.bodyLarge, color = LocalExtra.current.bodyText)
                    }
                }
            }
        }
        TextBtn("查看《$other》", onOther, Modifier.padding(vertical = 16.dp).offset(x = (-12).dp))
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit, onOther: () -> Unit) = Doc("隐私政策", PRIVACY, "用户协议与免责声明", onBack, onOther)

@Composable
fun AgreementScreen(onBack: () -> Unit, onOther: () -> Unit) = Doc("用户协议与免责声明", AGREEMENT, "隐私政策", onBack, onOther)

/** 账号第一次在这台手机登录后弹出：同意前不进主界面。字直接放在流动背景上，不垫玻璃 */
@Composable
fun PrivacyGate(onAgree: () -> Unit) {
    var doc by rememberSaveable { mutableStateOf("") }
    var privacy by rememberSaveable { mutableStateOf(false) }
    var user by rememberSaveable { mutableStateOf(false) }
    val rise = remember { Animatable(1f) }
    LaunchedEffect(Unit) { rise.animateTo(0f, settle()) }
    if (doc.isNotEmpty()) {
        androidx.activity.compose.BackHandler { doc = "" }
        if (doc == "privacy") PrivacyScreen({ doc = "" }) { doc = "user" } else AgreementScreen({ doc = "" }) { doc = "privacy" }
        return
    }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().graphicsLayer { translationY = 72.dp.toPx() * rise.value }.verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(24.dp)) {
            Logo(48.dp)
            Text("先看两份协议", Modifier.padding(top = 32.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            Text("同意后就能开始用。点协议名称可以看全文。", Modifier.padding(top = 8.dp, bottom = 24.dp))
            Agree("隐私政策", privacy, { privacy = it }) { doc = "privacy" }
            Agree("用户协议与免责声明", user, { user = it }) { doc = "user" }
            MainButton("同意并继续", onAgree, Modifier.fillMaxWidth().padding(top = 24.dp), enabled = privacy && user)
        }
    }
}

@Composable
private fun Agree(name: String, on: Boolean, set: (Boolean) -> Unit, open: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.clip(MaterialTheme.shapes.small).toggleable(on, role = Role.Checkbox, onValueChange = set).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(on, Modifier.padding(end = 12.dp), square = true)
        Text("我已阅读并同意", style = MaterialTheme.typography.bodyMedium)
    }
    TextButton(open, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("《$name》", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1) }
}
