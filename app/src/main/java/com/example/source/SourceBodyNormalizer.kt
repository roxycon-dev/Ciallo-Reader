package com.example.source

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

internal object SourceBodyNormalizer {
    private val protectedBlock = Regex(
        """<(pre|code)\b[^>]*>.*?</\1\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val blocks = setOf(
        "address", "article", "aside", "blockquote", "dd", "div", "dl", "dt", "fieldset",
        "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6",
        "header", "hr", "li", "main", "nav", "ol", "p", "pre", "section", "table", "tbody", "td", "tfoot", "th", "thead", "tr", "ul"
    )

    fun decodeBodyEntities(value: String): String {
        var decoded = value
        repeat(2) { decoded = Parser.unescapeEntities(decoded, false) }
        return decoded
    }

    fun decodeText(value: String): String {
        var decoded = value
        repeat(2) { decoded = Parser.unescapeEntities(decoded, false) }
        return decoded.replace("\r\n", "\n").replace('\r', '\n').replace("\u00A0", " ")
    }

    fun normalizeBlock(value: String): String {
        val decoded = decodeBodyEntities(value)
        val protected = mutableListOf<Pair<String, String>>()
        val shielded = protectedBlock.replace(decoded) { match ->
            val tag = match.groupValues[1].lowercase()
            val inner = match.value.substringAfter('>').substringBeforeLast("</")
            protected += tag to inner.trim('\n')
            "\u0000${protected.lastIndex}\u0000"
        }
        val markup = if (shielded.indexOf('<') >= 0 || protected.isNotEmpty()) shielded else {
            return finishText(shielded)
        }
        val doc = Jsoup.parseBodyFragment(markup)
        doc.select("script, style, noscript, template").remove()
        val normalized = finishText(walk(doc.body(), protected))
        return protected.foldIndexed(normalized) { index, text, (tag, replacement) ->
            val value = if (tag == "pre") "\n\n$replacement\n\n" else replacement
            text.replace("\u0000$index\u0000", value)
        }.replace(Regex("\n{3,}"), "\n\n").trim('\n')
    }

    private fun finishText(value: String): String = value
        .replace(Regex("[\\t\\f\\x0B ]+"), " ")
        .replace(Regex(" *\\n *"), "\n")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    private fun walk(root: Element, protected: MutableList<Pair<String, String>>): String {
        val out = StringBuilder()
        fun append(node: Node) {
            when (node) {
                is TextNode -> out.append(decodeText(node.wholeText))
                is Element -> when (node.normalName()) {
                    "script", "style", "noscript", "template" -> Unit
                    "pre", "code" -> {
                        if (node.normalName() == "pre") out.append('\n')
                        protected += node.normalName() to decodeText(node.wholeText())
                        out.append('\u0000').append(protected.lastIndex).append('\u0000')
                        if (node.normalName() == "pre") out.append('\n')
                    }
                    "br" -> out.append('\n')
                    else -> {
                        val block = node.normalName() in blocks
                        if (block) out.append('\n')
                        node.childNodes().forEach(::append)
                        if (block) out.append('\n')
                    }
                }
            }
        }
        root.childNodes().forEach(::append)
        return out.toString()
    }
}
