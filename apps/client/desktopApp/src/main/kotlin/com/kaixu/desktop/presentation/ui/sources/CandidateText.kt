package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.sync.displayLines
import com.kaixu.desktop.sync.removeLinkParameters
import java.net.URI
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.parser.Tag

private val tagToken = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9]*)(?:\s[^<>]*)?/?>""")
private val ignored = setOf("script", "style", "template", "noscript", "iframe", "frame", "object", "embed",
    "svg", "math", "canvas", "audio", "video", "picture", "img", "form", "input", "button", "select", "textarea")
private val headings = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val horizontalSpace = Regex("[\\t\\n\\r ]+")
private val indentPx = Regex("""(?i)(?:^|;)\s*(?:padding|margin)-left\s*:\s*(\d{1,4})px\s*(?:;|$)""")
private val url = Regex("""(?i)(?:[a-z][a-z0-9+.-]{0,15}://|//(?=[^\s/]*[./@?#]))[^\s<>"，。；、）]+|(?:mailto|data|javascript):[^\s<>]+""")
private val webAddress = Regex("""(?i)^(?:https?:)?//""")
private val lectureNumber = Regex("""^(?:第\h*)?#(?=\d+\h)""")
private val titleText = Regex("""[\p{L}\p{M}\p{N}\p{Z}\t\r\n.,!…·，。：；！？、()（）【】《》'"“”‘’&+_–—-]+\??""")
private val query = Regex("""(?i)(?:\?[^\s?=#]{1,128}=|\b(?:verifier|access_token|token|signature)\s*=)[^\s<>"，。；、）]+""")

// Unpaired tokens inside expressions (List<B>, x<y && z>0) are not evidence of HTML.
private fun hasMarkup(raw: String): Boolean {
    if ("<!--" in raw) return true
    val first = raw.indexOfFirst { !it.isWhitespace() }
    val opened = mutableSetOf<String>()
    for (token in tagToken.findAll(raw)) {
        val name = token.groupValues[2].lowercase()
        if (token.groupValues[1] == "/") {
            if (name in opened) return true
            continue
        }
        if (name == "br" || name == "hr" || name == "script" || name == "style") return true
        if (!Tag.isKnownTag(name) && name !in ignored) continue
        // A bare type parameter can itself have an HTML name, e.g. List<Object>.
        if (name in ignored && !token.value[1].isUpperCase()) return true
        if ((name in ignored || name == "a") && '=' in token.value) return true
        if (token.range.first == first) return true
        opened.add(name)
    }
    return false
}

private fun safeHost(address: String) = runCatching { URI(address).host }.getOrNull() ?: "链接"

// Only a readable title may render its styled children. Decide once on the entire decoded
// caption, so a line break or an inline element cannot separate a parameter from its value.
private fun addressCaption(anchor: Element): String? {
    val caption = anchor.wholeText().trim()
    if (webAddress.containsMatchIn(caption)) {
        return safeHost(caption.substringBefore('?').substringBefore('#'))
    }
    // Allow lecture numbers and a final question mark, but no URL delimiters, assignments
    // (including unknown parameter names), user info or escapes. Never display href.
    val title = caption.replaceFirst(lectureNumber, "")
    return if (titleText.matches(title) && !title.startsWith("www.", ignoreCase = true)) null else "链接"
}

// Strip after joining text nodes so a tag cannot split a visible URL or its query into separate runs.
private fun AnnotatedString.redacted(): AnnotatedString {
    fun replace(input: AnnotatedString, pattern: Regex, safe: (String) -> String): AnnotatedString {
        if (!pattern.containsMatchIn(input.text)) return input
        return buildAnnotatedString {
            var start = 0
            for (match in pattern.findAll(input.text)) {
                append(input.subSequence(start, match.range.first))
                append(safe(match.value))
                start = match.range.last + 1
            }
            append(input.subSequence(start, input.length))
        }
    }
    return replace(replace(this, url, ::safeHost), query) { "" }
}

/** Group messages are literal text, even if a legacy record looks like Canvas markup. */
internal fun chatOriginal(raw: String?, title: String): AnnotatedString =
    AnnotatedString((raw?.takeUnless { it.isBlank() } ?: title).displayLines().removeLinkParameters())

/** Parse strings only. Never resolve attributes, construct a browser, fetch resources or emit clickable annotations. */
internal fun candidateText(raw: String?): AnnotatedString {
    if (raw.isNullOrBlank()) return AnnotatedString("暂无原文")
    val result = if (!hasMarkup(raw)) {
        AnnotatedString(Parser.unescapeEntities(raw, false))
    } else buildAnnotatedString {
        var breaks = 0
        var space = false
        var marker = false
        fun separate(lines: Int) {
            if (marker) return
            breaks = maxOf(lines, breaks)
            space = false
        }
        fun emit(text: String, indent: Int) {
            if (text.isEmpty()) return
            if (length > 0 && breaks > 0) append("\n".repeat(breaks))
            if (length == 0 || breaks > 0) append("　".repeat(indent.coerceIn(0, 4)))
            else if (space) append(" ")
            append(text)
            breaks = 0
            space = false
            marker = false
        }
        fun visit(node: Node, indent: Int, depth: Int, preformatted: Boolean = false) {
            if (depth > 64) return
            if (node is TextNode) {
                if (preformatted) return emit(node.wholeText, indent)
                val value = node.wholeText.replace(horizontalSpace, " ")
                if (value.startsWith(' ')) space = true
                emit(value.trim(' '), indent)
                if (value.endsWith(' ')) space = true
                return
            }
            if (node !is Element) return
            val tag = node.normalName()
            if (tag in ignored) return
            val inset = indentPx.find(node.attr("style"))?.groupValues?.get(1)?.toInt()?.let { (it + 29) / 30 } ?: 0
            val level = (indent + inset).coerceAtMost(4)
            fun children(at: Int = level) = node.childNodes().forEach { visit(it, at, depth + 1, preformatted || tag == "pre") }
            when (tag) {
                "br" -> separate((breaks + 1).coerceAtMost(2))
                "a" -> addressCaption(node)?.let { emit(it, level) } ?: children()
                "strong", "b" -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children() }
                in headings -> {
                    separate(2)
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = if (tag == "h1") 20.sp else 17.sp)) {
                        children()
                    }
                    separate(1)
                }
                "ol", "ul" -> {
                    separate(1)
                    children(level + 1)
                    separate(1)
                }
                "li" -> {
                    separate(1)
                    val prefix = if (node.parent()?.normalName() == "ol") "${node.elementSiblingIndex() + 1}. " else "• "
                    emit(prefix, level)
                    marker = true
                    children()
                    marker = false
                    separate(1)
                }
                "p", "blockquote", "div", "section", "article", "tr", "pre" -> {
                    val lines = if (tag == "p") 2 else 1
                    separate(lines)
                    children(if (tag == "blockquote") level + 1 else level)
                    separate(lines)
                }
                else -> children()
            }
        }
        Parser.parseBodyFragment(raw, "").body().childNodes().forEach { visit(it, 0, 0) }
    }
    return result.redacted().takeUnless { it.isBlank() } ?: AnnotatedString("暂无原文")
}
