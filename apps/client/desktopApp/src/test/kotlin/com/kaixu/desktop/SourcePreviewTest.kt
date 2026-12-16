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

class SourcePreviewTest {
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
