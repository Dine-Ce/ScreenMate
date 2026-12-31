package com.screenmate.app.xhs

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.screenmate.app.data.AppStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class XhsAccount(
    val loggedIn: Boolean,
    val userId: String,
    val nickname: String,
    val redId: String,
    val cookie: String
)

/**
 * Background headless WebView engine for Xiaohongshu (RedNote).
 * Runs real browser JS context with persisted WebView cookies so XHS web signatures
 * are generated natively without reverse-engineering anti-bot headers.
 */
class XhsWebAgent(private val context: Context) {

    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val XHS_HOME = "https://www.xiaohongshu.com/explore"
        const val XHS_CREATOR_PUBLISH = "https://creator.xiaohongshu.com/publish/publish?from=menu&target=image"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var webView: WebView? = null
    private var pendingUploadUris: Array<Uri>? = null
    private var pageFinishedLatch: AtomicReference<CountDownLatch?> = AtomicReference(null)

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebViewOnMain(): WebView {
        webView?.let { return it }
        val wv = WebView(context.applicationContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                userAgentString = DESKTOP_UA
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            // Give the headless WebView a desktop viewport so XHS renders desktop layout
            measure(
                View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, 1280, 900)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        return true
                    }
                    return false
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageFinishedLatch.getAndSet(null)?.countDown()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    val uris = pendingUploadUris
                    pendingUploadUris = null
                    filePathCallback?.onReceiveValue(uris)
                    return true
                }
            }
        }
        webView = wv
        return wv
    }

    fun destroy() {
        mainHandler.post {
            runCatching { webView?.destroy() }
            webView = null
        }
    }

    private fun collectCookies(): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val urls = listOf(
            "https://www.xiaohongshu.com",
            "https://edith.xiaohongshu.com",
            "https://creator.xiaohongshu.com"
        )
        val map = LinkedHashMap<String, String>()
        urls.forEach { u ->
            val raw = cm.getCookie(u) ?: return@forEach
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

    private fun syncSavedCookieIfNeeded() {
        val saved = AppStore.settings.value.xhsCookie.trim()
        if (saved.isBlank()) return
        val current = collectCookies()
        if (current.contains("web_session=")) return
        val cm = CookieManager.getInstance()
        saved.split(";").forEach { part ->
            val clean = part.trim()
            if (clean.contains("=")) {
                cm.setCookie("https://www.xiaohongshu.com", clean)
                cm.setCookie("https://edith.xiaohongshu.com", clean)
                cm.setCookie("https://creator.xiaohongshu.com", clean)
            }
        }
        cm.flush()
    }

    private fun loadUrlAndWait(url: String, waitAfterFinishMs: Long = 1600L, timeoutSec: Long = 22L): Boolean {
        syncSavedCookieIfNeeded()
        val latch = CountDownLatch(1)
        pageFinishedLatch.set(latch)
        mainHandler.post {
            val wv = ensureWebViewOnMain()
            wv.loadUrl(url)
        }
        val ok = runCatching { latch.await(timeoutSec, TimeUnit.SECONDS) }.getOrDefault(false)
        if (waitAfterFinishMs > 0L) {
            runCatching { Thread.sleep(waitAfterFinishMs) }
        }
        return ok
    }

    private fun evalJs(script: String, timeoutSec: Long = 12L): String {
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference("")
        mainHandler.post {
            val wv = ensureWebViewOnMain()
            wv.evaluateJavascript(script) { raw ->
                resultRef.set(raw ?: "")
                latch.countDown()
            }
        }
        runCatching { latch.await(timeoutSec, TimeUnit.SECONDS) }
        return decodeJsResult(resultRef.get())
    }

    private fun decodeJsResult(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return ""
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return runCatching {
                JSONObject("{\"v\":$trimmed}").optString("v", "")
            }.getOrElse { trimmed.removeSurrounding("\"") }
        }
        return trimmed
    }

    fun refreshAccountStatus(): JSONObject = synchronized(lock) {
        val cookie = collectCookies().ifBlank { AppStore.settings.value.xhsCookie }
        val hasSession = cookie.contains("web_session=")
        if (!hasSession) {
            AppStore.updateRuntime {
                it.copy(xhsLoggedIn = false, xhsNickname = "", xhsStatus = "未登录")
            }
            return JSONObject()
                .put("ok", true)
                .put("logged_in", false)
                .put("hint", "请先在 ScreenMate「设置」页通过小红书内置登录绑定账号")
        }
        loadUrlAndWait(XHS_HOME, waitAfterFinishMs = 1800L)
        val raw = evalJs(
            """
            (function() {
              try {
                var st = window.__INITIAL_STATE__ || {};
                var u = (st.user && (st.user.userInfo || st.user.userPageData)) || {};
                if (u._rawValue) u = u._rawValue;
                if (u.value) u = u.value;
                var basic = u.basicInfo || u;
                var uid = basic.userId || basic.user_id || basic.id || '';
                var nick = basic.nickname || basic.nickName || '';
                var redId = basic.redId || basic.red_id || '';
                var logged = !!(uid || (st.user && st.user.loggedIn && (st.user.loggedIn._value || st.user.loggedIn.value || st.user.loggedIn === true)));
                return JSON.stringify({loggedIn: logged, userId: String(uid), nickname: String(nick), redId: String(redId), url: location.href, title: document.title});
              } catch (e) {
                return JSON.stringify({error: String(e), url: location.href});
              }
            })()
            """.trimIndent()
        )
        val parsed = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val uid = parsed.optString("userId", AppStore.settings.value.xhsUserId)
        val nick = parsed.optString("nickname", AppStore.settings.value.xhsNickname)
        val redId = parsed.optString("redId", AppStore.settings.value.xhsRedId)
        val logged = parsed.optBoolean("loggedIn", false) || uid.isNotBlank() || hasSession
        if (logged && (nick.isNotBlank() || uid.isNotBlank())) {
            val s = AppStore.settings.value
            AppStore.saveSettings(
                context,
                s.copy(
                    xhsCookie = cookie,
                    xhsUserId = uid.ifBlank { s.xhsUserId },
                    xhsNickname = nick.ifBlank { s.xhsNickname },
                    xhsRedId = redId.ifBlank { s.xhsRedId }
                )
            )
        }
        AppStore.updateRuntime {
            it.copy(
                xhsLoggedIn = logged,
                xhsNickname = nick.ifBlank { AppStore.settings.value.xhsNickname },
                xhsStatus = if (logged) "已连接" else "未登录"
            )
        }
        JSONObject()
            .put("ok", true)
            .put("logged_in", logged)
            .put("user_id", uid.ifBlank { AppStore.settings.value.xhsUserId })
            .put("nickname", nick.ifBlank { AppStore.settings.value.xhsNickname })
            .put("red_id", redId.ifBlank { AppStore.settings.value.xhsRedId })
            .put("url", parsed.optString("url", XHS_HOME))
    }

    fun fetchExploreFeed(limit: Int = 10): JSONObject = synchronized(lock) {
        loadUrlAndWait(XHS_HOME, waitAfterFinishMs = 2400L)
        extractFeedItems(limit, "explore")
    }

    fun searchNotes(keyword: String, limit: Int = 10): JSONObject = synchronized(lock) {
        val q = keyword.trim()
        if (q.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "empty_keyword")
        }
        val encoded = URLEncoder.encode(q, "UTF-8")
        val url = "https://www.xiaohongshu.com/search_result?keyword=$encoded&source=web_search_result_notes"
        loadUrlAndWait(url, waitAfterFinishMs = 2800L)
        extractFeedItems(limit, "search:$q")
    }

    private fun extractFeedItems(limit: Int, source: String): JSONObject {
        val safeLimit = limit.coerceIn(1, 20)
        val raw = evalJs(
            """
            (function() {
              var results = [];
              var seen = {};
              function pushItem(id, title, author, likes, xsec, href) {
                if (!id || seen[id]) return;
                seen[id] = true;
                results.push({
                  note_id: String(id),
                  title: String(title || '').trim(),
                  author: String(author || '').trim(),
                  likes: String(likes || '').trim(),
                  xsec_token: String(xsec || ''),
                  url: href || ('https://www.xiaohongshu.com/explore/' + id + (xsec ? ('?xsec_token=' + encodeURIComponent(xsec) + '&xsec_source=pc_feed') : ''))
                });
              }
              try {
                var st = window.__INITIAL_STATE__ || {};
                var feeds = (st.feed && (st.feed.feeds || st.feed.feedList)) || (st.search && (st.search.feeds || st.search.notes)) || null;
                if (feeds && feeds._rawValue) feeds = feeds._rawValue;
                if (feeds && feeds.value) feeds = feeds.value;
                if (Array.isArray(feeds)) {
                  for (var i = 0; i < feeds.length && results.length < $safeLimit; i++) {
                    var f = feeds[i] || {};
                    var card = f.noteCard || f.note_card || f;
                    var id = f.id || card.noteId || card.id || '';
                    var title = card.displayTitle || card.title || '';
                    var user = card.user || {};
                    var author = user.nickname || user.nickName || '';
                    var inter = card.interactInfo || {};
                    var likes = inter.likedCount || inter.liked_count || '';
                    var xsec = f.xsecToken || f.xsec_token || card.xsecToken || '';
                    pushItem(id, title, author, likes, xsec, '');
                  }
                }
              } catch (e) {}
              if (results.length < $safeLimit) {
                var cards = document.querySelectorAll('section.note-item, [class*="note-item"]');
                for (var j = 0; j < cards.length && results.length < $safeLimit; j++) {
                  var el = cards[j];
                  var a = el.querySelector('a[href*="/explore/"], a[href*="/search_result/"], a[href*="/discovery/item/"]');
                  var href = a ? a.href : '';
                  var m = href.match(/\/(?:explore|discovery\/item)\/([a-zA-Z0-9]+)/);
                  var id = m ? m[1] : '';
                  var xm = href.match(/xsec_token=([^&]+)/);
                  var xsec = xm ? decodeURIComponent(xm[1]) : '';
                  var titleEl = el.querySelector('.title, a.title span, [class*="title"]');
                  var authorEl = el.querySelector('.author .name, .name, [class*="author"]');
                  var likeEl = el.querySelector('.like-wrapper .count, .count');
                  pushItem(id, titleEl ? titleEl.innerText : '', authorEl ? authorEl.innerText : '', likeEl ? likeEl.innerText : '', xsec, href);
                }
              }
              return JSON.stringify({url: location.href, count: results.length, items: results});
            })()
            """.trimIndent()
        )
        val obj = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val items = obj.optJSONArray("items") ?: JSONArray()
        return JSONObject()
            .put("ok", true)
            .put("source", source)
            .put("url", obj.optString("url", ""))
            .put("count", items.length())
            .put("notes", items)
    }

    fun getNoteDetail(noteIdOrUrl: String, xsecToken: String = ""): JSONObject = synchronized(lock) {
        val targetUrl = buildNoteUrl(noteIdOrUrl, xsecToken)
        if (targetUrl.isBlank()) {
            return JSONObject().put("ok", false).put("error", "invalid_note_id")
        }
        loadUrlAndWait(targetUrl, waitAfterFinishMs = 2600L)
        val raw = evalJs(
            """
            (function() {
              var title = '';
              var desc = '';
              var author = '';
              var likedCount = '';
              var commentCount = '';
              var comments = [];
              var titleEl = document.querySelector('#detail-title, .title');
              if (titleEl) title = titleEl.innerText.trim();
              var descEl = document.querySelector('#detail-desc, .desc, .note-text');
              if (descEl) desc = descEl.innerText.trim();
              var authorEl = document.querySelector('.author-wrapper .username, .username, .author .name');
              if (authorEl) author = authorEl.innerText.trim();
              var likeEl = document.querySelector('.engage-bar-container .like-wrapper .count, .like-wrapper .count');
              if (likeEl) likedCount = likeEl.innerText.trim();
              var cmtCountEl = document.querySelector('.comments-container .total, .total');
              if (cmtCountEl) commentCount = cmtCountEl.innerText.trim();
              var cmtNodes = document.querySelectorAll('.comment-item, .parent-comment');
              for (var i = 0; i < cmtNodes.length && comments.length < 15; i++) {
                var cn = cmtNodes[i];
                var u = cn.querySelector('.author .name, .name');
                var t = cn.querySelector('.content, .note-text');
                var txt = t ? t.innerText.trim() : '';
                if (txt) {
                  comments.push({author: u ? u.innerText.trim() : '', content: txt});
                }
              }
              return JSON.stringify({
                url: location.href,
                title: title,
                desc: desc,
                author: author,
                likes: likedCount,
                comment_count: commentCount,
                comments: comments
              });
            })()
            """.trimIndent()
        )
        val obj = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        obj.put("ok", true)
    }

    fun interactNote(
        noteIdOrUrl: String,
        xsecToken: String = "",
        like: Boolean = false,
        comment: String = ""
    ): JSONObject = synchronized(lock) {
        val targetUrl = buildNoteUrl(noteIdOrUrl, xsecToken)
        if (targetUrl.isBlank()) {
            return JSONObject().put("ok", false).put("error", "invalid_note_id")
        }
        loadUrlAndWait(targetUrl, waitAfterFinishMs = 2600L)
        var likedResult = false
        if (like) {
            val res = evalJs(
                """
                (function() {
                  var btn = document.querySelector('.engage-bar-container .like-wrapper, .interact-container .like-wrapper, .like-lottie');
                  if (!btn) return 'not_found';
                  btn.click();
                  return 'clicked';
                })()
                """.trimIndent()
            )
            likedResult = res == "clicked"
            runCatching { Thread.sleep(600L) }
        }

        var commentResult = "skipped"
        val cleanComment = comment.trim()
        if (cleanComment.isNotEmpty()) {
            val escaped = JSONObject.quote(cleanComment)
            val step1 = evalJs(
                """
                (function() {
                  var trigger = document.querySelector('.engage-bar-container .input-box, .comment-input, .inner-when-not-active, [placeholder*="说点什么"]');
                  if (trigger) trigger.click();
                  return trigger ? 'triggered' : 'no_trigger';
                })()
                """.trimIndent()
            )
            runCatching { Thread.sleep(700L) }
            val step2 = evalJs(
                """
                (function() {
                  var text = $escaped;
                  var el = document.querySelector('#content-textarea, [contenteditable="true"].content-input, textarea[placeholder*="说点什么"], [contenteditable="true"]');
                  if (!el) return 'no_input';
                  el.focus();
                  if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                    var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')?.set
                      || Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set;
                    if (setter) setter.call(el, text); else el.value = text;
                  } else {
                    el.innerText = text;
                  }
                  el.dispatchEvent(new Event('input', {bubbles: true}));
                  el.dispatchEvent(new Event('change', {bubbles: true}));
                  return 'filled';
                })()
                """.trimIndent()
            )
            runCatching { Thread.sleep(500L) }
            val step3 = if (step2 == "filled") {
                evalJs(
                    """
                    (function() {
                      var btns = Array.from(document.querySelectorAll('button, .btn, .submit'));
                      var send = btns.find(function(b) { return (b.innerText || '').trim() === '发送'; });
                      if (!send) return 'no_send_btn';
                      send.click();
                      return 'sent';
                    })()
                    """.trimIndent()
                )
            } else step2
            commentResult = "$step1->$step2->$step3"
            runCatching { Thread.sleep(1000L) }
        }
        JSONObject()
            .put("ok", true)
            .put("url", targetUrl)
            .put("liked", likedResult)
            .put("comment_status", commentResult)
    }

    /**
     * Publish an image-text note via Xiaohongshu Creator Platform.
     * If no image path is supplied, generates a clean typographic card image locally
     * so text-only thoughts can still be published as a valid XHS note.
     */
    fun publishNote(
        title: String,
        content: String,
        tags: List<String> = emptyList(),
        imagePath: String = ""
    ): JSONObject = synchronized(lock) {
        val cleanTitle = title.trim().take(20)
        val tagLine = tags.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.joinToString(" ") { "#$it" }
        val fullContent = if (tagLine.isNotEmpty()) "${content.trim()}\n\n$tagLine" else content.trim()
        if (cleanTitle.isEmpty() && fullContent.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "empty_post")
        }

        val imgFile = if (imagePath.isNotBlank() && File(imagePath).exists()) {
            File(imagePath)
        } else {
            generateNoteCardImage(cleanTitle.ifBlank { "随记" }, content.trim())
        }

        loadUrlAndWait(XHS_CREATOR_PUBLISH, waitAfterFinishMs = 3200L)

        val currentUrl = evalJs("location.href")
        if (currentUrl.contains("/login")) {
            return JSONObject()
                .put("ok", false)
                .put("error", "creator_login_required")
                .put("hint", "小红书创作服务平台登录态未同步，请在设置页打开小红书内置登录并切到创作者页确认一次")
        }

        // Switch to image-text tab if needed and upload image via DataTransfer
        evalJs(
            """
            (function() {
              var tabs = Array.from(document.querySelectorAll('.creator-tab, [class*="tab"]'));
              var imgTab = tabs.find(function(t) { return (t.innerText || '').indexOf('上传图文') >= 0; });
              if (imgTab) imgTab.click();
              return imgTab ? 'switched' : 'already';
            })()
            """.trimIndent()
        )
        runCatching { Thread.sleep(1000L) }

        val b64 = Base64.encodeToString(imgFile.readBytes(), Base64.NO_WRAP)
        val uploadRes = evalJs(
            """
            (function() {
              try {
                var input = document.querySelector('input.upload-input, input[type="file"][accept*="image"], input[type="file"]');
                if (!input) return 'no_file_input';
                var b64 = '$b64';
                var bin = atob(b64);
                var arr = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
                var file = new File([arr], 'note_card.jpg', {type: 'image/jpeg'});
                var dt = new DataTransfer();
                dt.items.add(file);
                input.files = dt.files;
                input.dispatchEvent(new Event('change', {bubbles: true}));
                return 'uploaded';
              } catch (e) {
                return 'err:' + e;
              }
            })()
            """.trimIndent()
        )

        if (uploadRes != "uploaded") {
            return JSONObject()
                .put("ok", false)
                .put("error", "upload_failed")
                .put("detail", uploadRes)
                .put("url", currentUrl)
        }

        // Wait for creator editor to mount after image upload
        runCatching { Thread.sleep(3600L) }

        val qTitle = JSONObject.quote(cleanTitle)
        val qBody = JSONObject.quote(fullContent)
        val fillRes = evalJs(
            """
            (function() {
              var titleInput = document.querySelector('input[placeholder*="填写标题"], input.d-text, .titleInput input');
              var bodyEl = document.querySelector('#post-textarea, .ql-editor, [contenteditable="true"][data-placeholder], [contenteditable="true"]');
              if (titleInput) {
                var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set;
                if (setter) setter.call(titleInput, $qTitle); else titleInput.value = $qTitle;
                titleInput.dispatchEvent(new Event('input', {bubbles: true}));
              }
              if (bodyEl) {
                bodyEl.focus();
                bodyEl.innerText = $qBody;
                bodyEl.dispatchEvent(new Event('input', {bubbles: true}));
              }
              return JSON.stringify({hasTitle: !!titleInput, hasBody: !!bodyEl});
            })()
            """.trimIndent()
        )
        runCatching { Thread.sleep(1000L) }

        val pubRes = evalJs(
            """
            (function() {
              var btns = Array.from(document.querySelectorAll('button'));
              var pub = btns.find(function(b) {
                var t = (b.innerText || '').trim();
                return t === '发布' || t === '发布笔记';
              });
              if (!pub) return 'no_publish_btn';
              pub.click();
              return 'publish_clicked';
            })()
            """.trimIndent()
        )
        runCatching { Thread.sleep(2200L) }
        val afterUrl = evalJs("location.href")
        JSONObject()
            .put("ok", pubRes == "publish_clicked")
            .put("title", cleanTitle)
            .put("upload", uploadRes)
            .put("fill", fillRes)
            .put("publish", pubRes)
            .put("after_url", afterUrl)
    }

    private fun generateNoteCardImage(title: String, body: String): File {
        val width = 1080
        val height = 1440
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(Color.parseColor("#181A20"), Color.parseColor("#252936"), Color.parseColor("#1B1E28")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(26, 255, 255, 255)
        }
        canvas.drawRoundRect(76f, 140f, width - 76f, height - 160f, 44f, 44f, cardPaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F3F5FA")
            textSize = 62f
            isFakeBoldText = true
        }
        val titleLayout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint, width - 240)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(14f, 1f)
            .build()
        canvas.save()
        canvas.translate(120f, 230f)
        titleLayout.draw(canvas)
        canvas.restore()

        val bodyText = body.take(260)
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C8CEDD")
            textSize = 40f
        }
        val bodyLayout = StaticLayout.Builder.obtain(bodyText, 0, bodyText.length, bodyPaint, width - 240)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(20f, 1f)
            .build()
        canvas.save()
        canvas.translate(120f, 260f + titleLayout.height + 56f)
        bodyLayout.draw(canvas)
        canvas.restore()

        val file = File(context.cacheDir, "xhs_note_card.jpg")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bmp.recycle()
        return file
    }

    fun getMessages(contact: String = "", limit: Int = 15): JSONObject = synchronized(lock) {
        val safeLimit = limit.coerceIn(1, 30)
        val targetContact = contact.trim()
        val msgUrls = listOf(
            "https://creator.xiaohongshu.com/creator/im",
            "https://www.xiaohongshu.com/notification"
        )
        var loadedUrl = ""
        var pageOk = false
        for (u in msgUrls) {
            loadUrlAndWait(u, waitAfterFinishMs = 2600L)
            loadedUrl = evalJs("location.href")
            if (!loadedUrl.contains("/login") && loadedUrl.isNotBlank()) {
                pageOk = true
                break
            }
        }
        if (!pageOk) {
            return JSONObject()
                .put("ok", false)
                .put("error", "message_login_required")
                .put("hint", "小红书私信页需要同步登录态，请在设置页打开小红书内置登录并点「创作页」确认一次")
        }

        val qContact = JSONObject.quote(targetContact)
        val raw = evalJs(
            """
            (function() {
              var target = $qContact;
              var convs = [];
              var convEls = Array.from(document.querySelectorAll('[class*="chat-item"], [class*="session-item"], [class*="conversation"], [class*="contact-item"], .message-item, .tabs-content-container .container'));
              var matchedEl = null;
              for (var i = 0; i < convEls.length && convs.length < $safeLimit; i++) {
                var el = convEls[i];
                var txt = (el.innerText || '').trim().replace(/\s+/g, ' ');
                if (!txt) continue;
                var nameEl = el.querySelector('[class*="name"], [class*="nickname"], [class*="title"], .user-info a');
                var name = nameEl ? (nameEl.innerText || '').trim() : txt.slice(0, 24);
                var previewEl = el.querySelector('[class*="content"], [class*="last"], [class*="desc"], [class*="preview"]');
                var preview = previewEl ? (previewEl.innerText || '').trim() : txt.slice(0, 80);
                convs.push({name: name, preview: preview});
                if (target && !matchedEl && (name.indexOf(target) >= 0 || txt.indexOf(target) >= 0)) {
                  matchedEl = el;
                }
              }
              if (matchedEl) {
                matchedEl.click();
              }
              return JSON.stringify({
                url: location.href,
                clicked: !!matchedEl,
                conversations: convs
              });
            })()
            """.trimIndent()
        )
        val firstObj = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val clicked = firstObj.optBoolean("clicked", false)
        if (targetContact.isNotEmpty() && clicked) {
            runCatching { Thread.sleep(1600L) }
        }

        val detailRaw = evalJs(
            """
            (function() {
              var msgs = [];
              var sharedNotes = [];
              var seenNotes = {};
              var msgEls = Array.from(document.querySelectorAll('[class*="msg-item"], [class*="message-bubble"], [class*="chat-message"], [class*="im-msg"], [class*="bubble"]'));
              var slice = msgEls.slice(-$safeLimit);
              for (var i = 0; i < slice.length; i++) {
                var el = slice[i];
                var text = (el.innerText || '').trim();
                var link = el.querySelector('a[href*="/explore/"], a[href*="/discovery/item/"], a[href*="xhslink.com"]');
                var href = link ? link.href : '';
                var noteMatch = (href || text).match(/(?:explore|discovery\/item)\/([a-zA-Z0-9]{16,32})/);
                var noteId = noteMatch ? noteMatch[1] : '';
                var xsecMatch = href.match(/xsec_token=([^&]+)/);
                var xsec = xsecMatch ? decodeURIComponent(xsecMatch[1]) : '';
                var isNoteCard = !!noteId || /笔记|小红书|note-card|share-card/i.test((el.className || '') + ' ' + text);
                if (text || href) {
                  msgs.push({
                    text: text.slice(0, 300),
                    note_id: noteId,
                    xsec_token: xsec,
                    url: href,
                    is_note_card: isNoteCard
                  });
                }
                if (noteId && !seenNotes[noteId]) {
                  seenNotes[noteId] = true;
                  sharedNotes.push({note_id: noteId, xsec_token: xsec, url: href, summary: text.slice(0, 120)});
                }
              }
              var allLinks = Array.from(document.querySelectorAll('a[href*="/explore/"], a[href*="/discovery/item/"]'));
              for (var j = 0; j < allLinks.length; j++) {
                var h = allLinks[j].href || '';
                var m = h.match(/(?:explore|discovery\/item)\/([a-zA-Z0-9]{16,32})/);
                if (m && !seenNotes[m[1]]) {
                  seenNotes[m[1]] = true;
                  var xm = h.match(/xsec_token=([^&]+)/);
                  sharedNotes.push({
                    note_id: m[1],
                    xsec_token: xm ? decodeURIComponent(xm[1]) : '',
                    url: h,
                    summary: (allLinks[j].innerText || '').trim().slice(0, 120)
                  });
                }
              }
              return JSON.stringify({messages: msgs, shared_notes: sharedNotes});
            })()
            """.trimIndent()
        )
        val detailObj = runCatching { JSONObject(detailRaw) }.getOrElse { JSONObject() }
        JSONObject()
            .put("ok", true)
            .put("url", firstObj.optString("url", loadedUrl))
            .put("contact", targetContact)
            .put("contact_opened", clicked)
            .put("conversations", firstObj.optJSONArray("conversations") ?: JSONArray())
            .put("messages", detailObj.optJSONArray("messages") ?: JSONArray())
            .put("shared_notes", detailObj.optJSONArray("shared_notes") ?: JSONArray())
    }

    fun sendMessage(contact: String, message: String): JSONObject = synchronized(lock) {
        val targetContact = contact.trim()
        val cleanMsg = message.trim()
        if (cleanMsg.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "empty_message")
        }
        loadUrlAndWait("https://creator.xiaohongshu.com/creator/im", waitAfterFinishMs = 2600L)
        val currentUrl = evalJs("location.href")
        if (currentUrl.contains("/login")) {
            return JSONObject()
                .put("ok", false)
                .put("error", "message_login_required")
                .put("hint", "小红书私信页未同步登录态，请在设置页打开小红书内置登录并点「创作页」确认一次")
        }

        if (targetContact.isNotEmpty()) {
            val qContact = JSONObject.quote(targetContact)
            val openRes = evalJs(
                """
                (function() {
                  var target = $qContact;
                  var els = Array.from(document.querySelectorAll('[class*="chat-item"], [class*="session-item"], [class*="conversation"], [class*="contact-item"]'));
                  var match = els.find(function(el) { return (el.innerText || '').indexOf(target) >= 0; });
                  if (!match) return 'contact_not_found';
                  match.click();
                  return 'opened';
                })()
                """.trimIndent()
            )
            if (openRes != "opened") {
                return JSONObject()
                    .put("ok", false)
                    .put("error", openRes)
                    .put("contact", targetContact)
                    .put("url", currentUrl)
            }
            runCatching { Thread.sleep(1400L) }
        }

        val qMsg = JSONObject.quote(cleanMsg)
        val sendRes = evalJs(
            """
            (function() {
              var text = $qMsg;
              var input = document.querySelector('textarea, [contenteditable="true"], input[placeholder*="发消息"], input[placeholder*="输入"]');
              if (!input) return 'no_input';
              input.focus();
              if (input.tagName === 'TEXTAREA' || input.tagName === 'INPUT') {
                var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')?.set
                  || Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set;
                if (setter) setter.call(input, text); else input.value = text;
              } else {
                input.innerText = text;
              }
              input.dispatchEvent(new Event('input', {bubbles: true}));
              input.dispatchEvent(new Event('change', {bubbles: true}));
              var btns = Array.from(document.querySelectorAll('button, [class*="send"]'));
              var sendBtn = btns.find(function(b) {
                var t = (b.innerText || '').trim();
                return t === '发送' || t === 'Send';
              });
              if (sendBtn) {
                sendBtn.click();
                return 'sent';
              }
              input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', code: 'Enter', keyCode: 13, bubbles: true}));
              return 'enter_sent';
            })()
            """.trimIndent()
        )
        runCatching { Thread.sleep(900L) }
        JSONObject()
            .put("ok", sendRes == "sent" || sendRes == "enter_sent")
            .put("contact", targetContact)
            .put("status", sendRes)
            .put("url", currentUrl)
    }

    private fun buildNoteUrl(noteIdOrUrl: String, xsecToken: String): String {
        val raw = noteIdOrUrl.trim()
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        if (raw.isEmpty()) return ""
        val base = "https://www.xiaohongshu.com/explore/$raw"
        return if (xsecToken.isNotBlank()) {
            "$base?xsec_token=${URLEncoder.encode(xsecToken, "UTF-8")}&xsec_source=pc_feed"
        } else {
            base
        }
    }
}
