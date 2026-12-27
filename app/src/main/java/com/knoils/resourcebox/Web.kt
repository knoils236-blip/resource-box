package com.knoils.resourcebox

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private fun Color.css() = String.format("#%06X", toArgb() and 0xFFFFFF)

/** Compose 默认不裁剪嵌入的 View：玻璃取景时网页若不在取景范围内，系统仍会去画它并崩溃。打开裁剪后会跳过 */
private fun WebView.clip() { (parent as ViewGroup).clipChildren = true }

/** 显示安装文档。页面脚本被 CSP 禁掉，JS 开着只是为了从 App 侧量标题位置 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun HtmlView(html: String, modifier: Modifier = Modifier, onReady: (WebView) -> Unit = {}, onLink: (String) -> Unit) {
    WebOnScreen()
    val s = MaterialTheme.colorScheme
    val body = LocalExtra.current.bodyText
    val page = remember(html, s, body) {
        """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src http: https: data:; style-src 'unsafe-inline'">
<style>
body{margin:0;background:transparent;color:${body.css()};font:16px/26px sans-serif;overflow-wrap:break-word}
h1,h2,h3,h4{color:${s.onSurface.css()};font-weight:500;margin:20px 0 8px}h1{font-size:22px;line-height:28px}h2{font-size:20px;line-height:28px}h3{font-size:16px;line-height:24px}
body>:first-child{margin-top:0}p,ul,ol{margin:8px 0}ul,ol{padding-left:24px}li{margin:4px 0}
code{font:14px monospace;background:${s.surfaceContainerHigh.css()};border-radius:4px;padding:2px 5px}
pre{background:${s.surfaceContainerHigh.css()};border-radius:12px;padding:12px;overflow:auto}pre code{padding:0;background:none}
blockquote{margin:12px 0;padding:4px 16px;border-left:3px solid ${s.outline.css()};color:${s.onSurfaceVariant.css()}}
a{color:${s.onSurface.css()};text-decoration:underline}img{max-width:100%;border-radius:12px;margin:8px 0}
table{display:block;overflow:auto;border-collapse:collapse;font-size:14px}th,td{border:1px solid ${s.outlineVariant.css()};padding:8px;text-align:left}hr{border:0;border-top:1px solid ${s.outlineVariant.css()}}
</style></head><body>$html</body></html>"""
    }
    AndroidView(
        { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (isHttpUrl(request.url.toString())) onLink(request.url.toString())
                        return true
                    }
                }
                // 点图看大图
                val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapUp(e: MotionEvent): Boolean {
                        val hit = hitTestResult
                        if (hit.type == WebView.HitTestResult.IMAGE_TYPE) hit.extra?.let { Ui.preview = listOf(it) to 0 }
                        return false
                    }
                })
                setOnTouchListener { _, e -> taps.onTouchEvent(e); false }
                onReady(this)
            }
        }, modifier,
        // 用 http 作基址：文档里可能引用 http 图片，https 页面会拦掉
        update = { it.clip(); if (it.tag != page) { it.tag = page; it.loadDataWithBaseURL("http://localhost/", page, "text/html", "utf-8", null) } },
        onRelease = { it.destroy() }
    )
}

/** 官网等外部网页。打不开时退回到复制链接 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebScreen(url: String) {
    val nav = LocalNav.current
    val context = LocalContext.current
    var title by remember { mutableStateOf(Uri.parse(url).host ?: "网页") }
    var ok by remember { mutableStateOf(isHttpUrl(url)) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canBack by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    val done by animateFloatAsState(progress / 100f, label = "progress")
    val neon = LocalExtra.current.neon.mid
    val paper = MaterialTheme.colorScheme.surface.toArgb()
    BackHandler(ok && canBack) { web?.goBack() }
    Page(title, actions = { IconBtn(Icons.Rounded.ContentCopy, "复制链接", { context.copy(url, "链接已复制，请在浏览器打开") }) }, fade = false) {
        if (ok) Spacer(Modifier.fillMaxWidth().height(3.dp).drawBehind { if (progress < 100) drawRect(neon, size = Size(size.width * done, size.height)) })
        if (ok) WebOnScreen()
        if (ok) AndroidView(
            { c ->
                WebView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    // 网页出来前先用界面底色，深色下不闪白；出来后还给网页默认的白底
                    setBackgroundColor(paper)
                    webChromeClient = object : WebChromeClient() { override fun onProgressChanged(view: WebView, value: Int) { progress = value } }
                    webViewClient = object : WebViewClient() {
                        override fun onPageCommitVisible(view: WebView, u: String?) = view.setBackgroundColor(android.graphics.Color.WHITE)
                        // 只在页内打开网页，唤起其他 App 的链接一律不跟
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !isHttpUrl(request.url.toString())
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (request.isForMainFrame) ok = false }
                        override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) { canBack = view.canGoBack() }
                        override fun onPageFinished(view: WebView, u: String?) { view.title?.takeIf { it.isNotBlank() }?.let { title = it } }
                    }
                    setDownloadListener { link, _, _, _, _ ->
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                        } catch (e: ActivityNotFoundException) {
                            context.copy(link, "没有能下载的浏览器，链接已复制")
                        }
                    }
                    web = this
                    loadUrl(url)
                }
            }, Modifier.weight(1f).fillMaxWidth(), onRelease = { it.destroy() }, update = { it.clip() }
        ) else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            EmptyState(Empty.Error, "这个网页没打开", "复制下面的链接，到手机浏览器里打开", null)
            SelectionContainer { Text(url, Modifier.padding(horizontal = LocalWide.current.margin).fillMaxWidth().prism().padding(16.dp), style = Mono) }
            MainButton("复制链接", { context.copy(url, "链接已复制，请在浏览器打开") }, Modifier.padding(top = 24.dp))
            TextBtn("返回", { nav.popBackStack() })
        }
    }
}
