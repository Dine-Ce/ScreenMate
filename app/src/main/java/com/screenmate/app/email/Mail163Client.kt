package com.screenmate.app.email

import android.util.Base64
import com.screenmate.app.data.AppStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object Mail163Client {

    private const val TIMEOUT_MS = 15000

    private fun cfg() = AppStore.settings.value

    private fun checkAuth(): JSONObject? {
        val s = cfg()
        if (s.emailAddress.isBlank() || s.emailAuthCode.isBlank()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "email_not_configured")
                .put("hint", "请先在 ScreenMate「设置 → 邮箱」中填写 163 邮箱地址与授权码")
        }
        return null
    }

    private fun encodeHeader(text: String): String {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "=?UTF-8?B?$b64?="
    }

    private fun decodeMimeWord(raw: String): String {
        val regex = Regex("=\\?([^?]+)\\?([BQbq])\\?([^?]+)\\?=")
        return regex.replace(raw) { m ->
            val charset = runCatching { java.nio.charset.Charset.forName(m.groupValues[1]) }
                .getOrDefault(StandardCharsets.UTF_8)
            val enc = m.groupValues[2].uppercase()
            val data = m.groupValues[3]
            runCatching {
                if (enc == "B") {
                    String(Base64.decode(data, Base64.DEFAULT), charset)
                } else {
                    val sb = java.io.ByteArrayOutputStream()
                    var i = 0
                    while (i < data.length) {
                        val c = data[i]
                        when {
                            c == '_' -> { sb.write(' '.code); i++ }
                            c == '=' && i + 2 < data.length -> {
                                val hex = data.substring(i + 1, i + 3).toIntOrNull(16)
                                if (hex != null) { sb.write(hex); i += 3 } else { sb.write(c.code); i++ }
                            }
                            else -> { sb.write(c.code); i++ }
                        }
                    }
                    String(sb.toByteArray(), charset)
                }
            }.getOrDefault(m.value)
        }
    }

    private fun openSsl(host: String, port: Int): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = factory.createSocket(host, port) as SSLSocket
        socket.soTimeout = TIMEOUT_MS
        socket.startHandshake()
        return socket
    }

    private fun readSmtpReply(reader: BufferedReader): Pair<Int, String> {
        val sb = StringBuilder()
        var code = 0
        while (true) {
            val line = reader.readLine() ?: break
            sb.append(line).append('\n')
            if (line.length >= 4 && line[0].isDigit() && line[1].isDigit() && line[2].isDigit()) {
                code = line.substring(0, 3).toIntOrNull() ?: 0
                if (line[3] == ' ') break
            } else if (line.length == 3) {
                code = line.toIntOrNull() ?: 0
                break
            }
        }
        return code to sb.toString().trim()
    }

    private fun sendSmtpCmd(writer: BufferedWriter, reader: BufferedReader, cmd: String): Pair<Int, String> {
        writer.write(cmd)
        writer.write("\r\n")
        writer.flush()
        return readSmtpReply(reader)
    }

    fun sendEmail(to: String, subject: String, body: String, html: Boolean = false, inReplyTo: String = ""): JSONObject {
        checkAuth()?.let { return it }
        if (to.isBlank() || subject.isBlank()) {
            return JSONObject().put("ok", false).put("error", "missing_to_or_subject")
        }
        val s = cfg()
        val host = s.emailSmtpHost.ifBlank { "smtp.163.com" }
        val port = if (s.emailSmtpPort > 0) s.emailSmtpPort else 465
        return runCatching {
            openSsl(host, port).use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))
                val (gCode, gMsg) = readSmtpReply(reader)
                if (gCode !in 200..299) return JSONObject().put("ok", false).put("error", "smtp_greeting_failed").put("detail", gMsg)
                sendSmtpCmd(writer, reader, "EHLO screenmate.local")
                val (aCode, aMsg) = sendSmtpCmd(writer, reader, "AUTH LOGIN")
                if (aCode != 334) return JSONObject().put("ok", false).put("error", "smtp_auth_init_failed").put("detail", aMsg)
                sendSmtpCmd(writer, reader, Base64.encodeToString(s.emailAddress.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP))
                val (pCode, pMsg) = sendSmtpCmd(writer, reader, Base64.encodeToString(s.emailAuthCode.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP))
                if (pCode != 235) return JSONObject().put("ok", false).put("error", "smtp_auth_failed").put("detail", pMsg)
                val (mCode, mMsg) = sendSmtpCmd(writer, reader, "MAIL FROM:<${s.emailAddress}>")
                if (mCode !in 200..299) return JSONObject().put("ok", false).put("error", "mail_from_failed").put("detail", mMsg)
                val (rCode, rMsg) = sendSmtpCmd(writer, reader, "RCPT TO:<$to>")
                if (rCode !in 200..299) return JSONObject().put("ok", false).put("error", "rcpt_to_failed").put("detail", rMsg)
                val (dCode, dMsg) = sendSmtpCmd(writer, reader, "DATA")
                if (dCode != 354) return JSONObject().put("ok", false).put("error", "data_cmd_failed").put("detail", dMsg)

                val msgId = "<${UUID.randomUUID()}@screenmate.local>"
                val contentType = if (html) "text/html; charset=UTF-8" else "text/plain; charset=UTF-8"
                val bodyB64 = Base64.encodeToString(body.toByteArray(StandardCharsets.UTF_8), Base64.MIME_WRAP).replace("\n", "\r\n")
                val raw = buildString {
                    append("From: ${s.emailAddress}\r\n")
                    append("To: $to\r\n")
                    append("Subject: ${encodeHeader(subject)}\r\n")
                    append("Message-ID: $msgId\r\n")
                    if (inReplyTo.isNotBlank()) {
                        append("In-Reply-To: $inReplyTo\r\n")
                        append("References: $inReplyTo\r\n")
                    }
                    append("MIME-Version: 1.0\r\n")
                    append("Content-Type: $contentType\r\n")
                    append("Content-Transfer-Encoding: base64\r\n")
                    append("\r\n")
                    append(bodyB64)
                    append("\r\n.\r\n")
                }
                writer.write(raw)
                writer.flush()
                val (endCode, endMsg) = readSmtpReply(reader)
                runCatching { sendSmtpCmd(writer, reader, "QUIT") }
                if (endCode !in 200..299) {
                    JSONObject().put("ok", false).put("error", "smtp_send_failed").put("detail", endMsg)
                } else {
                    JSONObject().put("ok", true).put("to", to).put("subject", subject).put("message_id", msgId)
                }
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", "smtp_exception").put("detail", err.message ?: err.javaClass.simpleName)
        }
    }

    private fun imapCmd(writer: BufferedWriter, reader: BufferedReader, tag: String, cmd: String): List<String> {
        writer.write("$tag $cmd\r\n")
        writer.flush()
        val lines = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: break
            lines.add(line)
            if (line.startsWith("$tag ")) break
        }
        return lines
    }

    private fun quoteImap(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun parseUidList(lines: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (line in lines) {
            if (line.startsWith("* SEARCH")) {
                val rest = line.removePrefix("* SEARCH").trim()
                if (rest.isNotEmpty()) out.addAll(rest.split(Regex("\\s+")).filter { it.all(Char::isDigit) })
            }
        }
        return out
    }

    private fun fetchHeaders(writer: BufferedWriter, reader: BufferedReader, tag: String, uid: String): JSONObject {
        val lines = imapCmd(
            writer,
            reader,
            tag,
            "UID FETCH $uid (FLAGS BODY.PEEK[HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID)])"
        )
        val headerLines = mutableListOf<String>()
        var inHeader = false
        var flags = ""
        for (l in lines) {
            if (l.startsWith("* ") && l.contains("FETCH")) {
                val fm = Regex("FLAGS \\(([^)]*)\\)").find(l)
                if (fm != null) flags = fm.groupValues[1]
                inHeader = true
                continue
            }
            if (l == ")" || l.startsWith("$tag ")) {
                inHeader = false
                continue
            }
            if (inHeader) headerLines.add(l)
        }
        val unfolded = mutableListOf<String>()
        for (hl in headerLines) {
            if ((hl.startsWith(" ") || hl.startsWith("\t")) && unfolded.isNotEmpty()) {
                unfolded[unfolded.lastIndex] = unfolded.last() + " " + hl.trim()
            } else {
                unfolded.add(hl)
            }
        }
        val map = mutableMapOf<String, String>()
        for (hl in unfolded) {
            val idx = hl.indexOf(':')
            if (idx > 0) {
                val k = hl.substring(0, idx).trim().lowercase()
                val v = decodeMimeWord(hl.substring(idx + 1).trim())
                map[k] = v
            }
        }
        return JSONObject()
            .put("messageId", uid)
            .put("from", map["from"] ?: "")
            .put("to", map["to"] ?: "")
            .put("subject", map["subject"] ?: "(无主题)")
            .put("date", map["date"] ?: "")
            .put("rfcMessageId", map["message-id"] ?: "")
            .put("unread", !flags.contains("\\Seen"))
    }

    fun readEmails(folder: String = "INBOX", limit: Int = 10, unreadOnly: Boolean = false, query: String = ""): JSONObject {
        checkAuth()?.let { return it }
        val s = cfg()
        val host = s.emailImapHost.ifBlank { "imap.163.com" }
        val port = if (s.emailImapPort > 0) s.emailImapPort else 993
        val safeLimit = limit.coerceIn(1, 30)
        return runCatching {
            openSsl(host, port).use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))
                reader.readLine()
                val login = imapCmd(writer, reader, "A1", "LOGIN ${quoteImap(s.emailAddress)} ${quoteImap(s.emailAuthCode)}")
                if (login.lastOrNull()?.startsWith("A1 OK") != true) {
                    return JSONObject().put("ok", false).put("error", "imap_login_failed").put("detail", login.lastOrNull() ?: "")
                }
                imapCmd(writer, reader, "A2", "ID (\"name\" \"ScreenMate\" \"version\" \"1.1.0\" \"vendor\" \"ScreenMate\")")
                val sel = imapCmd(writer, reader, "A3", "SELECT ${quoteImap(folder.ifBlank { "INBOX" })}")
                if (sel.lastOrNull()?.startsWith("A3 OK") != true) {
                    return JSONObject().put("ok", false).put("error", "folder_select_failed").put("detail", sel.lastOrNull() ?: "")
                }
                val searchCriteria = when {
                    query.isNotBlank() -> "ALL"
                    unreadOnly -> "UNSEEN"
                    else -> "ALL"
                }
                val search = imapCmd(writer, reader, "A4", "UID SEARCH $searchCriteria")
                val uids = parseUidList(search).reversed()
                val items = JSONArray()
                var tagIdx = 5
                val q = query.trim().lowercase()
                for (uid in uids) {
                    if (items.length() >= safeLimit) break
                    val hdr = fetchHeaders(writer, reader, "A$tagIdx", uid)
                    tagIdx++
                    if (q.isNotEmpty()) {
                        val hay = (hdr.optString("subject") + " " + hdr.optString("from") + " " + hdr.optString("to")).lowercase()
                        if (!hay.contains(q)) continue
                    }
                    items.put(hdr)
                }
                runCatching { imapCmd(writer, reader, "A$tagIdx", "LOGOUT") }
                JSONObject()
                    .put("ok", true)
                    .put("folder", folder.ifBlank { "INBOX" })
                    .put("count", items.length())
                    .put("emails", items)
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", "imap_exception").put("detail", err.message ?: err.javaClass.simpleName)
        }
    }

    fun replyEmail(messageId: String, body: String, html: Boolean = false): JSONObject {
        checkAuth()?.let { return it }
        if (messageId.isBlank() || body.isBlank()) {
            return JSONObject().put("ok", false).put("error", "missing_message_id_or_body")
        }
        val list = readEmails("INBOX", limit = 30, unreadOnly = false, query = "")
        if (!list.optBoolean("ok", false)) return list
        val emails = list.optJSONArray("emails") ?: JSONArray()
        var target: JSONObject? = null
        for (i in 0 until emails.length()) {
            val e = emails.optJSONObject(i) ?: continue
            if (e.optString("messageId") == messageId) { target = e; break }
        }
        if (target == null) {
            return JSONObject().put("ok", false).put("error", "message_not_found").put("messageId", messageId)
        }
        val fromRaw = target.optString("from", "")
        val toAddr = Regex("<([^>]+)>").find(fromRaw)?.groupValues?.get(1) ?: fromRaw.trim()
        val subj = target.optString("subject", "")
        val replySubj = if (subj.lowercase().startsWith("re:")) subj else "Re: $subj"
        val rfcId = target.optString("rfcMessageId", "")
        return sendEmail(to = toAddr, subject = replySubj, body = body, html = html, inReplyTo = rfcId)
    }

    fun deleteEmail(messageId: String, folder: String = "INBOX"): JSONObject {
        checkAuth()?.let { return it }
        if (messageId.isBlank()) return JSONObject().put("ok", false).put("error", "missing_message_id")
        val s = cfg()
        val host = s.emailImapHost.ifBlank { "imap.163.com" }
        val port = if (s.emailImapPort > 0) s.emailImapPort else 993
        return runCatching {
            openSsl(host, port).use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))
                reader.readLine()
                val login = imapCmd(writer, reader, "A1", "LOGIN ${quoteImap(s.emailAddress)} ${quoteImap(s.emailAuthCode)}")
                if (login.lastOrNull()?.startsWith("A1 OK") != true) {
                    return JSONObject().put("ok", false).put("error", "imap_login_failed")
                }
                imapCmd(writer, reader, "A2", "ID (\"name\" \"ScreenMate\" \"version\" \"1.1.0\" \"vendor\" \"ScreenMate\")")
                val sel = imapCmd(writer, reader, "A3", "SELECT ${quoteImap(folder.ifBlank { "INBOX" })}")
                if (sel.lastOrNull()?.startsWith("A3 OK") != true) {
                    return JSONObject().put("ok", false).put("error", "folder_select_failed")
                }
                imapCmd(writer, reader, "A4", "UID STORE $messageId +FLAGS (\\Deleted)")
                imapCmd(writer, reader, "A5", "UID EXPUNGE $messageId")
                runCatching { imapCmd(writer, reader, "A6", "LOGOUT") }
                JSONObject().put("ok", true).put("deleted", messageId)
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", "imap_exception").put("detail", err.message ?: err.javaClass.simpleName)
        }
    }
}
