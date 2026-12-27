package com.knoils.resourcebox

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 登录状态。session 为空就停在登录页 */
object Account {
    var session by mutableStateOf<String?>(null); private set
    val email get() = Store["email"].orEmpty()
    fun load() { session = Store["session"] }

    fun enter(email: String, token: String) {
        // 登录过期后换了别人登录，不能看到上一个人的记录
        if (this.email.isNotEmpty() && this.email != email) Store.forget()
        Store["email"] = email
        Store["token"] = null   // 以前的匿名编号，注册时已并入账号
        Store["session"] = token
        session = token
    }

    fun expire(token: String) {
        if (session != token) return
        Store["session"] = null
        session = null
        Ui.toast("登录已失效，请重新登录")
    }

    fun leave() {
        Store.forget()
        Store["session"] = null
        Store["email"] = null
        session = null
    }
}

enum class Door(val title: String, val tip: String, val action: String, val done: String) {
    Login("登录", "收藏和留言跟着账号走，换手机也在。", "登录", ""),
    Signup("注册账号", "用邮箱注册，我们会发一个验证码过去。", "获取验证码", "验证通过，账号已创建"),
    Reset("重设密码", "填注册时的邮箱和新密码，再用验证码确认。", "获取验证码", "验证通过，密码已更新")
}

const val DIGITS = 6
private const val RESEND = 60_000L

class AuthVM : ViewModel() {
    var door by mutableStateOf(Door.Login); private set
    var email by mutableStateOf(Account.email)
    var password by mutableStateOf("")
    var emailError by mutableStateOf<String?>(null)
    var passwordError by mutableStateOf<String?>(null)

    /** 在验证码页 */
    var coding by mutableStateOf(false); private set
    var code by mutableStateOf(""); private set
    var checking by mutableStateOf(false); private set
    /** true 通过，false 不对，null 还没核对 */
    var matched by mutableStateOf<Boolean?>(null); private set
    var note by mutableStateOf(""); private set
    /** 上一次没对上的数字 */
    private var wrong = ""
    /** 上一个验证码发给了谁、什么时候能再发 */
    private var sentFor: Pair<Door, String>? = null
    var resendAt by mutableLongStateOf(0L); private set
    private var entered = false

    fun open(next: Door) { door = next; emailError = null; passwordError = null }
    fun back() { coding = false }

    /** 上一次已经登录成功，现在是退出后又回来 */
    fun reopen() {
        if (!entered) return
        entered = false
        open(Door.Login)
        email = Account.email
        coding = false
        matched = null
        code = ""
        sentFor = null
        resendAt = 0
    }

    fun submit() {
        email = email.trim()
        emailError = if (email.isEmpty()) "先填邮箱" else if (!isEmail(email)) "邮箱格式不对，例如 name@qq.com" else null
        passwordError = if (password.isEmpty()) "先填密码" else if (door != Door.Login && password.length < 8) "密码至少 8 位" else null
        if (emailError != null || passwordError != null) return
        when {
            door == Door.Login -> Ui.submit(viewModelScope, "正在登录", { if (it is BizError && it.code == 403) passwordError = it.message else Ui.toast(it.message!!) }) {
                enter(Api.auth("login", "email" to email, "password" to password))
            }
            // 只是回来改了密码，刚发的验证码还能用
            sentFor == door to email && SystemClock.elapsedRealtime() < resendAt -> { clear(); coding = true }
            else -> send()
        }
    }

    fun send() = Ui.submit(viewModelScope, "正在发送验证码", { if (it is BizError && it.code == 409) { emailError = it.message; coding = false } else Ui.toast(it.message!!) }) {
        Api.auth("code", "email" to email, "purpose" to if (door == Door.Reset) "reset" else "signup")
        sentFor = door to email
        resendAt = SystemClock.elapsedRealtime() + RESEND
        clear()
        coding = true
    }

    private fun clear() { code = ""; matched = null; note = "" }

    /** text 是「旧内容 + 新输入」；上次没对上时从新输入的那一位重新开始 */
    fun type(text: String) {
        if (checking || matched == true) return
        if (matched == false) wrong = code
        val next = freshCode(text, wrong, matched == false)
        if (matched == false) clear()
        if (next == code) return
        note = ""
        code = next
        if (next.length == DIGITS) check()
    }

    private fun check() {
        checking = true
        viewModelScope.launch {
            attempt({ matched = false; note = it.message!! }) {
                val data = Api.auth(if (door == Door.Reset) "reset" else "signup", "email" to email, "password" to password, "code" to code, "device" to Store["token"])
                matched = true
                note = door.done
                delay(1100)   // 让人看清通过了
                enter(data)
            }
            checking = false
        }
    }

    private fun enter(data: org.json.JSONObject) {
        entered = true
        password = ""
        Account.enter(data.str("email"), data.str("token"))
    }
}

/** 登录、注册、重设密码，和它们后面的验证码页 */
@Composable
fun AuthScreen() {
    val vm: AuthVM = viewModel { AuthVM() }
    val folds = LocalFolds.current
    remember { vm.reopen() }
    // 通过时背景染绿，不对时染红
    val mood = if (vm.coding && Account.session == null) vm.matched else null
    LaunchedEffect(mood) { folds.mood = mood }
    val autofill = LocalAutofillManager.current
    LaunchedEffect(Account.session) { if (Account.session != null) autofill?.commit() }
    BackHandler(vm.coding && vm.matched != true) { vm.back() }
    BackHandler(!vm.coding && vm.door == Door.Reset) { vm.open(Door.Login) }
    Crossfade(vm.coding, Modifier.fillMaxSize(), tween(350), label = "auth") { if (it) CodePage(vm) else DoorPage(vm) }
}

@Composable
private fun DoorPage(vm: AuthVM) = Box(Modifier.fillMaxSize().imePadding(), Alignment.Center) {
    var shown by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); vm.submit() }
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 32.dp).frost(36.dp).animateContentSize(settle(IntSize.VisibilityThreshold)).padding(24.dp)) {
        Logo(48.dp)
        Text(vm.door.title, Modifier.padding(top = 24.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmall)
        Text(vm.door.tip, Modifier.padding(top = 8.dp, bottom = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (vm.door != Door.Reset) Segments(listOf(Door.Login to "登录", Door.Signup to "注册"), vm.door, vm::open, Modifier.fillMaxWidth().padding(bottom = 16.dp), fill = true)
        Field(
            "邮箱", vm.email, { vm.email = it; vm.emailError = null }, max = 100, error = vm.emailError,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next), fillAs = ContentType.EmailAddress, inside = true
        )
        Field(
            if (vm.door == Door.Reset) "新密码" else "密码", vm.password, { vm.password = it; vm.passwordError = null }, Modifier.padding(top = 12.dp), 64,
            when (vm.door) { Door.Login -> ""; Door.Signup -> "密码，至少 8 位"; Door.Reset -> "新密码，至少 8 位" }, error = vm.passwordError, keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onDone = submit, fillAs = if (vm.door == Door.Login) ContentType.Password else ContentType.NewPassword, shown = shown, onShow = { shown = !shown }, inside = true
        )
        MainButton(vm.door.action, submit, Modifier.fillMaxWidth().padding(top = 24.dp))
        when (vm.door) {
            Door.Login -> TextBtn("忘记密码", { vm.open(Door.Reset) }, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
            Door.Signup -> TextBtn("已有账号，去登录", { vm.open(Door.Login) }, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
            Door.Reset -> TextBtn("返回登录", { vm.open(Door.Login) }, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
        }
    }
}

@Composable
private fun CodePage(vm: AuthVM) = Box(Modifier.fillMaxSize().imePadding(), Alignment.Center) {
    val ink = MaterialTheme.colorScheme.onSurface
    val type = MaterialTheme.typography
    val cursor = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val shake = remember { Animatable(0f) }
    LaunchedEffect(Unit) { cursor.requestFocus() }
    LaunchedEffect(vm.matched) {
        if (vm.matched == true) focus.clearFocus()
        if (vm.matched == false) shake.animateTo(0f, keyframes { durationMillis = 420; -10f at 60; 9f at 140; -6f at 220; 4f at 300 })
    }
    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("验证\n你的邮箱", Modifier.semantics { heading() }, style = type.displaySmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text("6 位验证码已发到\n${vm.email}", Modifier.padding(top = 16.dp), color = ink, textAlign = TextAlign.Center)
        Hint("没收到？看看垃圾邮件", Modifier.padding(top = 8.dp))
        BasicTextField(
            // 光标始终在末尾，输入和粘贴都只会接在后面
            TextFieldValue(vm.code, TextRange(vm.code.length)), { vm.type(it.text) },
            Modifier.padding(vertical = 32.dp).fillMaxWidth().focusRequester(cursor).semantics { contentDescription = "6 位验证码"; contentType = ContentType.SmsOtpCode },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { }, singleLine = true
        ) { inner ->
            Box {
                Row(Modifier.fillMaxWidth().graphicsLayer { translationX = shake.value.dp.toPx() }, Arrangement.spacedBy(8.dp)) {
                    repeat(DIGITS) { i -> Pod(vm.code.getOrNull(i), i == vm.code.length && vm.matched == null, vm.matched == false, Modifier.weight(1f)) }
                }
                // 真正的输入框看不见，铺满是为了长按能粘贴
                Box(Modifier.matchParentSize().alpha(0f)) { inner() }
            }
        }
        Row(Modifier.heightIn(min = 32.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (vm.matched == true) Icon(Icons.Rounded.Check, null, Modifier.size(24.dp).background(ink, CircleShape).padding(4.dp), MaterialTheme.colorScheme.surface)
            if (vm.checking && vm.matched == null) CircularProgressIndicator(Modifier.size(20.dp), ink, 2.dp)
            Text(if (vm.checking && vm.matched == null) "正在核对" else vm.note, style = type.titleMedium, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(32.dp))
        val left by produceState(0L, vm.resendAt) {
            while (true) {
                value = (vm.resendAt - SystemClock.elapsedRealtime() + 999).coerceAtLeast(0) / 1000
                if (value == 0L) break
                delay(250)
            }
        }
        TextBtn(if (left > 0) "重新发送 ${countdown(left)}" else "重新发送", { vm.send() }, enabled = left == 0L && !vm.checking)
        TextBtn("返回修改邮箱", { vm.back() }, enabled = !vm.checking)
    }
}

/** 验证码的一格，长圆的玻璃 */
@Composable
private fun Pod(digit: Char?, next: Boolean, wrong: Boolean, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val seen by animateFloatAsState(if (wrong) 0.5f else 1f, tween(300), label = "digit")
    val ring by animateFloatAsState(if (next) 1f else 0f, tween(200), label = "next")
    Box(modifier.aspectRatio(0.6f).prism(99.dp).border(1.5.dp, ink.copy(alpha = 0.75f * ring), CircleShape), Alignment.Center) {
        if (digit != null) Text("$digit", Modifier.graphicsLayer { alpha = seen }, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Medium)
    }
}

// ---------- 登录以后：改密码、注销 ----------

/** 两个页面都要再输一次当前密码 */
class SafeVM : ViewModel() {
    var now by mutableStateOf("")
    var next by mutableStateOf("")
    var nowError by mutableStateOf<String?>(null)
    var nextError by mutableStateOf<String?>(null)

    private fun send(busy: String, block: suspend () -> Unit) =
        Ui.submit(viewModelScope, busy, { if (it is BizError && it.code == 403) nowError = "当前密码不对" else Ui.toast(it.message!!) }, block)

    fun change(onDone: () -> Unit) {
        nowError = if (now.isEmpty()) "先填当前密码" else null
        nextError = if (next.length < 8) "新密码至少 8 位" else if (next == now) "新密码和当前密码一样" else null
        if (nowError != null || nextError != null) return
        send("正在修改") {
            val data = Api.auth("change", "email" to Account.email, "password" to now, "next" to next)
            Account.enter(data.str("email"), data.str("token"))
            Ui.toast("密码已修改，其他设备需要重新登录")
            onDone()
        }
    }

    fun close(context: Context) {
        nowError = if (now.isEmpty()) "先填当前密码" else null
        if (nowError != null) return
        Ui.dialog = DialogSpec("注销账号", "${Account.email} 和它的全部数据会立即删除，不能恢复。", "注销", danger = true) {
            send("正在注销") {
                Api.auth("close", "email" to Account.email, "password" to now)
                savePhoto(context, null)
                Store["name_${Account.email}"] = null
                Store["agreed_${Account.email}"] = null
                Store["public_${Account.email}"] = null
                Account.leave()
                Ui.toast("账号已注销")
            }
        }
    }
}

@Composable
private fun NowField(vm: SafeVM, action: ImeAction, onDone: (() -> Unit)? = null) {
    var shown by remember { mutableStateOf(false) }
    Field(
        "当前密码", vm.now, { vm.now = it; vm.nowError = null }, max = 64, error = vm.nowError, keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = action),
        onDone = onDone, fillAs = ContentType.Password, shown = shown, onShow = { shown = !shown }
    )
}

@Composable
fun PasswordScreen() {
    val vm: SafeVM = viewModel { SafeVM() }
    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    val autofill = LocalAutofillManager.current
    var shown by remember { mutableStateOf(false) }
    val submit = { focus.clearFocus(); vm.change { autofill?.commit(); nav.popBackStack() } }
    Page("修改密码", bottom = { MainButton("修改密码", submit, Modifier.fillMaxWidth()) }) {
        FormBody {
            Hint("改完以后，其他设备上的登录会失效，要用新密码重新登录。", Modifier.padding(bottom = 24.dp))
            Panel {
                NowField(vm, ImeAction.Next)
                Field(
                    "新密码", vm.next, { vm.next = it; vm.nextError = null }, Modifier.padding(top = 12.dp), 64, "至少 8 位", error = vm.nextError,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), onDone = submit, fillAs = ContentType.NewPassword, shown = shown, onShow = { shown = !shown }
                )
            }
            Hint("忘了当前密码？先退出登录，再点登录页的「忘记密码」，用邮箱验证码重设。", Modifier.padding(top = 16.dp))
        }
    }
}

@Composable
fun CloseScreen() {
    val vm: SafeVM = viewModel { SafeVM() }
    val context = LocalContext.current.applicationContext
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); vm.close(context) }
    Page("注销账号", bottom = { MainButton("注销账号", submit, Modifier.fillMaxWidth(), danger = true) }) {
        FormBody {
            Text("注销后会立即删除，不能恢复：", style = MaterialTheme.typography.titleMedium)
            Hint("• 账号 ${Account.email}\n• 收藏\n• 评论和私信，评论下面别人的回复也会一起删\n• 留言、求资源和补链申请、举报记录\n• 这台手机上的历史记录、搜索记录、头像和昵称", Modifier.padding(top = 8.dp, bottom = 24.dp))
            Panel { NowField(vm, ImeAction.Done, submit) }
            Hint("以后可以用同一个邮箱重新注册，但原来的数据找不回来。", Modifier.padding(top = 16.dp))
        }
    }
}
