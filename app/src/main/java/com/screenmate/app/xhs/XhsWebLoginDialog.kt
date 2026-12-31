package com.screenmate.app.xhs

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.screenmate.app.ui.LocalGlassPalette
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun XhsWebLoginDialog(
    onDismiss: () -> Unit,
    onLoginSuccess: (XhsAccount) -> Unit
) {
    val p = LocalGlassPalette.current
    var statusText by remember { mutableStateOf("请在下方登录小红书网页版，登录后点右上角「我已登录」保存") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun collectXhsCookie(): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val domains = listOf(
            "https://www.xiaohongshu.com",
            "https://edith.xiaohongshu.com",
            "https://creator.xiaohongshu.com"
        )
        val map = LinkedHashMap<String, String>()
        domains.forEach { url ->
            val raw = cm.getCookie(url) ?: return@forEach
            raw.split(";").forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val k = part.substring(0, idx).trim()
                    val v = part.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun captureLogin(manual: Boolean = false) {
        val cookie = collectXhsCookie()
        if (!cookie.contains("web_session=")) {
            if (manual) statusText = "暂未检测到 web_session，请先完成手机号/验证码登录"
            return
        }
        val wv = webViewRef
        if (wv == null) {
            onLoginSuccess(XhsAccount(true, "", "小红书用户", "", cookie))
            return
        }
        wv.evaluateJavascript(
            """
            (function() {
              try {
                var st = window.__INITIAL_STATE__ || {};
                var u = (st.user && (st.user.userInfo || st.user.userPageData)) || {};
                if (u._rawValue) u = u._rawValue;
                if (u.value) u = u.value;
                var basic = u.basicInfo || u;
                return JSON.stringify({
                  userId: String(basic.userId || basic.user_id || basic.id || ''),
                  nickname: String(basic.nickname || basic.nickName || ''),
                  redId: String(basic.redId || basic.red_id || '')
                });
              } catch (e) {
                return '{}';
              }
            })()
            """.trimIndent()
        ) { raw ->
            val clean = runCatching {
                val trimmed = (raw ?: "").trim()
                if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                    JSONObject("{\"v\":$trimmed}").optString("v", "{}")
                } else trimmed
            }.getOrDefault("{}")
            val obj = runCatching { JSONObject(clean) }.getOrElse { JSONObject() }
            onLoginSuccess(
                XhsAccount(
                    loggedIn = true,
                    userId = obj.optString("userId", ""),
                    nickname = obj.optString("nickname", "").ifBlank { "小红书已登录" },
                    redId = obj.optString("redId", ""),
                    cookie = cookie
                )
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { webViewRef?.destroy() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 28.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(p.cardFillStrong)
                .border(1.dp, p.cardBorder, RoundedCornerShape(24.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "小红书内置登录",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.pillActiveFill)
                            .clickable { captureLogin(manual = true) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "我已登录",
                            color = p.pillActiveText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.pillFill)
                            .clickable {
                                webViewRef?.loadUrl(XhsWebAgent.XHS_CREATOR_PUBLISH)
                                statusText = "已切到创作平台，可顺手同步发帖登录态"
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(text = "创作页", color = p.textPrimary, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.pillFill)
                            .clickable { onDismiss() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(text = "关闭", color = p.textPrimary, fontSize = 12.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = statusText, color = p.textMuted, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                userAgentString = XhsWebAgent.DESKTOP_UA
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return false
                                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (collectXhsCookie().contains("web_session=")) {
                                        statusText = "已检测到小红书登录态，点右上角「我已登录」保存即可"
                                    }
                                }
                            }
                            loadUrl(XhsWebAgent.XHS_HOME)
                            webViewRef = this
                        }
                    }
                )
            }
        }
    }
}
