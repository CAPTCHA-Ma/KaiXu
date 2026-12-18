package com.kaixu.desktop.sync

import java.net.URLDecoder
import org.jsoup.parser.Parser

// The editor uses ordinary line breaks. The wire format forbids every Unicode Cc, including LF.
private fun String.wireLines() = replace("\r\n", "\n").replace('\r', '\n').replace('\n', '\u2028')
internal fun String.displayLines() = replace('\u2028', '\n').replace('\u2029', '\n')

private val path = Regex("""(?i)\bfile\h*:|[a-z]:/|\\|//|(?<![a-z0-9._/-])/(?=[^\s\p{Z}])|(?:^|[\s\p{Z}])~/""")
private val webLink = Regex("""(?i)https?://[^\s\p{Z}\\<>"'，。；、）]+""")
private val sensitive = Regex(
    """(?i)(?:verifier|token|signature|sig|x-(?:amz|goog)-[\w-]+|awsaccesskeyid|policy|key-pair-id|""" +
        """password|secret|api[_-]?key|authorization|credential|pat|cookie|密码|令牌)[\s\p{Z}]*[=:：]""" +
        """|bearer[\s\p{Z}]+|\?[^\s\p{Z}?#=]+=|-----BEGIN .*PRIVATE KEY|https?://[^/\p{Z}\s]*@""",
)
private val markup = Regex("""<(?:[/!?]|[a-zA-Z][^<>]*>)|\[CQ:""")
private val unsafeCharacter = Regex("""[\p{Cc}\p{Cs}\u202A-\u202E\u2066-\u2069]""")
private val percentBytes = Regex("""(?:%[0-9a-fA-F]{2})++""")

// Decode only for inspection, like intake/privacy.py. Keep literal text and '+' in the approved value.
private fun String.inspectText(): String {
    var current = this
    repeat(4) {
        val unescaped = percentBytes.replace(current) { URLDecoder.decode(it.value, Charsets.UTF_8) }
        val next = if ('&' in unescaped) Parser.unescapeEntities(unescaped, false) else unescaped
        if (next == current) return current
        current = next
    }
    return current
}

internal fun safeSelectionText(text: String, identifier: Boolean = false): Boolean {
    val decoded = text.inspectText()
    return !decoded.trimStart().startsWith('/') &&
        !unsafeCharacter.containsMatchIn(text) && !unsafeCharacter.containsMatchIn(decoded) &&
        !path.containsMatchIn(decoded) && !sensitive.containsMatchIn(decoded) && !markup.containsMatchIn(decoded) &&
        (!identifier || text == text.trim() && decoded.none { it in "/?#" })
}

internal fun validTitle(title: String) = title.length in 1..120 && title.isNotBlank() &&
    '\u2028' !in title && '\u2029' !in title && "://" !in title && safeSelectionText(title)

internal fun String.removeLinkParameters() = webLink.replace(this) {
    it.value.substringBefore('?').substringBefore('#')
}

/** Immutable per-message selection. Confirmation and the outbound allowlist use the same value. */
internal data class MessageDraft(val title: String, val body: String = "", val sendBody: Boolean = true) {
    private val input = if (sendBody) body.wireLines() else ""
    val count = input.codePointCount(0, input.length)
    private val sanitized = if (count <= 4000) input.removeLinkParameters() else ""
    private val decoded = if (count <= 4000) input.inspectText() else ""
    val error = when {
        count > 4000 -> "正文超过 4,000 字，请删减或取消发送正文。"
        unsafeCharacter.containsMatchIn(input) || unsafeCharacter.containsMatchIn(decoded) ->
            "请移除正文中的控制字符，或取消发送正文。"
        decoded.trimStart().startsWith('/') || path.containsMatchIn(webLink.replace(decoded, "")) ->
            "请移除正文中的本机路径，或取消发送正文。"
        sensitive.containsMatchIn(sanitized.inspectText()) || markup.containsMatchIn(decoded) ->
            "请移除标记、密钥或凭据，或取消发送正文。"
        else -> null
    }
    val content = if (error == null && input.isNotBlank()) sanitized else null
    val valid = validTitle(title) && error == null
}

internal fun LocalMessage.draft(): MessageDraft {
    val first = text.displayLines().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    val summary = first.takeIf { "://" !in it && safeSelectionText(it) }.orEmpty()
    val name = files.firstOrNull()?.name?.takeIf(::safeFileName).orEmpty()
    val title = summary.ifBlank { name }.take(120).dropLastWhile { it.isHighSurrogate() }.trimEnd()
    return MessageDraft(title.takeIf(::validTitle).orEmpty(), text.displayLines())
}
