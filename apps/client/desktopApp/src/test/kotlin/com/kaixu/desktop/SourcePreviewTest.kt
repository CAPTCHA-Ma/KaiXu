package com.kaixu.desktop

import androidx.compose.ui.text.font.FontWeight
import com.kaixu.desktop.presentation.ui.sources.candidateText
import org.junit.Assert.*
import org.junit.Test

internal val canvasNotice = """
    <h2>实验课 &amp; 答疑</h2>
    <p>请在<strong>周三</strong>前提交。<br>地点&nbsp;A&#49;。</p>
    <p style="padding-left: 30px; color: red">准备材料</p>
    <ol><li>阅读<a href="https://school.invalid/file?verifier=PRIVATE#frag">说明文档</a></li>
    <li>提交报告<ul><li>附上数据</li></ul></li></ol>
    <p><a href="https://school.invalid/?token=PRIVATE">https://user:pass@school.invalid/files/12?<b>verifier</b>=PRIVATE&amp;download=1#frag</a></p>
    <img src="https://image.invalid/pixel?verifier=PRIVATE" alt="跟踪图">
    <style>@import 'leak.css'</style><script>fetch('secret')</script>
""".trimIndent()

internal const val codeNotice = "代码示例 List<String>\n条件 x<y 且 z>0\n  第二行"
internal val foldedNotice = """
    <p><a href="/notes?verifier=PRIVATE">第 #7 讲 · <strong>如何提交?</strong></a></p>
    手动换行　<a href="/files/7">https://school.invalid/files/7?verifier=<br>ONLY_SYNTHETIC</a><br>
    源码折行　<a href="/files/8">https://school.invalid/files/8?verifier=
       WRAPPED_SYNTHETIC</a><br>
    空白实体　<a href="/files/9">https://name:pass@school.invalid/9?token=&nbsp;ENTITY_SYNTHETIC</a><br>
    强调分段　<a href="/files/10">https://school.invalid/10?<b>veri</b>fier=<strong>PART</strong><br>_SYNTHETIC#fragment</a>
""".trimIndent()

internal val prefixedNotice = """
    <p>附件下载</p>
    英文说明　<a href="/beacon?verifier=TEST_F">PDF verifier=<br>TEST_F</a><br>
    样式分段　<a href="/beacon?verifier=TEST_D">PDF <b>veri</b>fier= TEST_D</a><br>
    相对地址　<a href="/files/1">Download files/1#<em>TEST_C</em></a><br>
    普通标题　<a href="/notes?verifier=TEST_A">第 #12 讲 · <strong>要点 &amp; 复习?</strong></a>
""".trimIndent()

class SourcePreviewTest {
    @Test
    fun onlyUnambiguousTitlesRenderTheirStyledChildren() {
        val result = candidateText(prefixedNotice)
        assertEquals("附件下载\n\n英文说明　链接\n样式分段　链接\n相对地址　链接\n普通标题　第 #12 讲 · 要点 & 复习?", result.text)
        val bold = result.spanStyles.single()
        assertEquals(FontWeight.Bold, bold.item.fontWeight)
        assertEquals("要点 & 复习?", result.text.substring(bold.start, bold.end).trim())
        assertTrue(result.getStringAnnotations(0, result.length).isEmpty())

        for (label in listOf(
            "PDF ?verifier=<br>TEST_G", "附件 verifier= TEST_E", "PDF ver\ni<strong>fier</strong>=&nbsp;TEST",
            "Read <i>opaque</i>&#61;\nTEST", "Open&nbsp;download?TEST", "Notes #<b>TEST</b>",
            "Download user:<span>TEST</span>@school.invalid", "www.school.invalid/file", "../fold<br>ed",
            "Read https://user:TEST@school.invalid/", "file%3Ftoken%3DTEST", "javascript:TEST",
            "PDF #12<br>TEST", "#12<br>TEST", "PDF #123 TEST", "verifier=<strong>TEST</strong>",
        )) {
            assertEquals(label, "链接", candidateText("<a href='/beacon'>$label</a>").text)
        }
        assertEquals("PDF Download", candidateText("<a href='/f'>PDF <strong>Download</strong></a>").text)
        assertEquals("school.invalid", candidateText("<a>https://user:TEST@school.invalid/f#<br>TEST</a>").text)
    }

    @Test
    fun foldedAnchorLabelsAreRedactedAsOneAddressAndNaturalTitlesKeepFormatting() {
        val result = candidateText(foldedNotice)
        assertEquals("第 #7 讲 · 如何提交?\n\n手动换行　school.invalid\n源码折行　school.invalid\n空白实体　school.invalid\n强调分段　school.invalid", result.text)
        assertEquals(FontWeight.Bold, result.spanStyles.single().item.fontWeight)
        assertTrue(result.getStringAnnotations(0, result.length).isEmpty())
        assertEquals("链接", candidateText("<a href='/url'>/file?verifier=<br>PRIVATE</a>").text)
        assertEquals("链接", candidateText("<a href='/url'>https://broken host/?token=<br>PRIVATE</a>").text)
        assertEquals("#7 如何使用 v2.0?", candidateText("<a href='/notes?token=PRIVATE'>#7 如何使用 v2.0?</a>").text)
        assertEquals("school.invalid", candidateText("<a>//school.invalid/file#<br>PRIVATE</a>").text)
    }

    @Test
    fun genericsAndComparisonsAreNotMarkup() {
        for (plain in listOf(codeNotice, "Map<K, List<T>>\n\tval list: List<B>", "if (a<b && c>d) {\n    print(x)\n}",
            "x<y 且 z>0", "a < b && c > d", "List<String>\n  & <T>\n", "//类型示例\nList<Object>\n  Set<Input>")) {
            assertEquals(plain, candidateText(plain).text)
        }
        assertEquals("周三\n提交", candidateText("<P>周三<BR>提交</P>").text)
        assertEquals("请阅读附件", candidateText("请阅读<strong>附件</strong>").text)
    }

    @Test
    fun canvasFormattingAndVisibleUrlUseOnlyNativeText() {
        val rich = candidateText(canvasNotice)
        assertEquals("实验课 & 答疑\n\n请在周三前提交。\n地点\u00a0A1。\n\n　准备材料\n\n　1. 阅读说明文档\n　2. 提交报告\n　　• 附上数据\n\nschool.invalid", rich.text)
        val bold = rich.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        assertEquals(listOf("实验课 & 答疑", "周三"), bold.map { rich.text.substring(it.start, it.end) })
        assertTrue(bold.first().item.fontSize.value > 14)
        assertTrue(rich.getStringAnnotations(0, rich.length).isEmpty())
        assertFalse(rich.text.contains("PRIVATE"))
    }

    @Test
    fun plainTextLineBreaksEntitiesAndSensitiveLinks() {
        assertEquals("5 < 8 & 9 > 3\n  保留缩进\nexample.test", candidateText(
            "5 < 8 &amp; 9 > 3\n  保留缩进\nhttps://alice:pass@example.test/path?token=test#fragment"
        ).text)
        assertEquals("附件", candidateText("<a href='javascript:alert(1)'>附件</a>").text)
        assertEquals("第一行\n  第二行", candidateText("<pre>第一行\n  <b>第二行</b></pre>").text)
        assertEquals("链接", candidateText("<a href='/files/1'>/files/1#private</a>").text)
        assertEquals("　• 材料", candidateText("<ul><li><p>材料</p></li></ul>").text)
        assertEquals("暂无原文", candidateText("<script>hidden</script><img src='https://remote.invalid'/>").text)
        assertEquals("本周\n\n答疑", candidateText("<p>本周<p><weird onclick='secret()'>答疑</b>").text)
        assertEquals("　　嵌套", candidateText("<blockquote><blockquote>嵌套</blockquote></blockquote>").text)
        assertEquals("　　　　限制", candidateText("<p style='margin-left:9999px'>限制</p>").text)
        assertEquals("公开", candidateText("<iframe>隐藏</iframe><svg><text>隐藏</text></svg>公开").text)
    }
}
