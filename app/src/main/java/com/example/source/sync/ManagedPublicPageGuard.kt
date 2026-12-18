package com.example.source.sync

import com.example.source.SourceException
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeTraversor

/**
 * HTML configured as public data must not harvest markup meant to stay hidden or
 * behind a site access gate. This is deliberately not a browser: no stylesheets,
 * scripts, form submissions, or gate interactions are fetched or executed.
 */
internal object ManagedPublicPageGuard {
    private val inactive = setOf("script", "style", "template", "noscript", "object", "embed", "iframe")
    private val furniture = setOf("header", "footer", "nav")
    private val hiddenClasses = setOf("hidden", "d-none", "is-hidden", "invisible", "visually-hidden", "sr-only", "screen-reader-only")
    private val lockedClasses = setOf("paid-content", "premium-only", "subscriber-only", "paywalled-content",
        "locked-chapter", "locked-content", "login-required-content", "age-restricted-content")
    private val strongMarkers = setOf(
        "access-denied", "authentication-required", "authorization-required", "age-gate", "age-validation",
        "age-verification", "age-confirmation", "age-verification-modal", "reader-login-required", "login-gate",
        "login-required", "require-login", "subscription-required", "subscription-gate", "subscriber-gate",
        "paywall", "reader-paywall", "chapter-paywall", "paywall-modal", "captcha-gate", "captcha-challenge",
        "challenge-form", "challenge-running", "challenge-stage", "cf-challenge-running",
    )
    private val gateTags = setOf("body", "main", "article", "div", "section", "aside", "dialog", "form")
    private val gateStates = setOf("denied", "blocked", "forbidden", "restricted", "paywalled", "login-required",
        "subscriber-only", "subscription-required", "age-required", "age-restricted", "verification-required",
        "captcha-required", "locked", "unauthorized")
    private val gateHeading = Regex(
        """(?i)^(?:access denied|(?:reader )?login required|sign in to continue(?: reading)?|""" +
            """log in to continue(?: reading)?|subscription required|subscribers only|age verification(?: required)?|""" +
            """confirm your age(?: to continue)?|verify (?:you are human|your age)|human verification|""" +
            """prove you(?:'re| are) human|captcha verification(?: required)?|just a moment(?:\.{3})?|""" +
            """访问受限|访问被拒绝|需要登录(?:后继续阅读)?|(?:请)?登录后(?:再|继续)?阅读|""" +
            """(?:请)?先登录(?:后继续阅读)?|(?:请)?验证年龄|年龄验证|成年验证|请确认年龄|""" +
            """您必须年满 ?18 ?岁|本章仅限(?:订阅|付费)用户|订阅后(?:继续)?阅读|人机验证|安全验证|"""+
            """年齢確認|ログインが必要です|購読が必要です)[.!。！…]*$"""
    )
    private val disclaimerHeading = Regex("""(?i)^(?:are you (?:18|over 18)(?: years old)?\?|""" +
        """(?:你|您)是否(?:已年满|已满|年满) ?18 ?岁[？?])$""")
    private val accessAttrs = listOf("data-access", "data-access-state", "data-content-access", "data-gate")
    private val comments = Regex("""(?s)/\*.*?\*/""")
    private val whitespace = Regex("""\s+""")
    private val simpleCssName = Regex("""[.#][A-Za-z_][A-Za-z0-9_-]{0,31}""")
    private val zero = Regex("""(?:0+(?:\.0+)?|\.0+)%?""")

    fun publicView(source: Document, inertJsonId: String? = null): Document {
        val doc = source.clone()
        val inlineRules = hiddenSelectors(doc)
        // Strip hiding before checking for access gates. Many public pages ship hidden login
        // modal templates and account links even though the anonymous page is accessible.
        trim(doc) { node -> isHidden(node, inlineRules, inertJsonId) ||
            generateSequence(node.parent()) { it.parent() }.take(80).any { ancestor ->
                ancestor.normalName() == "details" && !ancestor.hasAttr("open") &&
                    generateSequence(node) { it.parent() }.take(80).takeWhile { it != ancestor }
                        .none { it.normalName() == "summary" && it.parent() == ancestor }
            }
        }
        val gated = doc.allElements.any { node ->
            val tag = node.normalName()
            if (generateSequence(node) { it.parent() }.take(80).any { it.normalName() in furniture }) {
                false
            } else {
                val status = hasGateState(node)
                val strong = tag in gateTags && (normal(node.id()) in strongMarkers ||
                    node.classNames().any { normal(it) in strongMarkers } ||
                    listOf("data-testid", "data-gate").any { normal(node.attr(it)) in strongMarkers })
                val mainStatus = status && (tag in setOf("html", "body", "main") || modal(node))
                val gateText = (tag in setOf("title", "h1", "h2", "h3", "legend") ||
                    node.attr("role") == "alertdialog") && node.text().trim().takeIf { it.length in 1..180 }?.let {
                    val phrase = whitespace.replace(it, " ")
                    gateHeading.matches(phrase) || disclaimerHeading.matches(phrase)
                } == true
                val requiredDialog = modal(node) &&
                    node.selectFirst("input[type=password],iframe,form#challenge-form") != null &&
                    node.text().take(180).let { text ->
                        text.contains("log in", true) || text.contains("sign in", true) ||
                            text.contains("verify", true) || text.contains("登录") || text.contains("验证")
                    }
                strong || mainStatus || gateText || requiredDialog
            }
        }
        if (gated) throw SourceException.ParseError("This source requires verification, authorization, or payment")
        // A public landing/search page may display paid entries. Their marked private payloads
        // are not public chapter content and cannot be selected by a repository rule.
        trim(doc) { node -> node.normalName() == "form" || hasGateState(node) ||
            node.classNames().any { normal(it) in lockedClasses } }
        return doc
    }

    private fun modal(node: Element): Boolean =
        node.normalName() == "dialog" && node.hasAttr("open") ||
            node.attr("role") in setOf("dialog", "alertdialog") && node.attr("aria-modal").equals("true", true)

    private fun hasGateState(node: Element): Boolean = accessAttrs.any { normal(node.attr(it)) in gateStates }

    private fun normal(value: String): String =
        value.trim().lowercase().replace('_','-').let { whitespace.replace(it, "-") }

    private fun isHidden(node: Element, css: Set<String>, inertJsonId: String?): Boolean =
        (node.normalName() in inactive && !isAllowedInertJson(node, inertJsonId)) || node.hasAttr("hidden") || node.hasAttr("inert") || node.hasAttr("popover") ||
            node.attr("aria-hidden").equals("true", true) ||
            node.normalName() == "dialog" && !node.hasAttr("open") ||
            node.normalName() == "input" && node.attr("type").equals("hidden", true) ||
            node.classNames().any { it.lowercase() in hiddenClasses || ".$it" in css } ||
            node.id().isNotEmpty() && "#" + node.id() in css || hides(node.attr("style"))

    // Preserve only the exact inert application/json node expected by an APK-owned
    // parser. Hidden ancestors, external scripts, and all other inactive tags still go.
    private fun isAllowedInertJson(node: Element, id: String?): Boolean =
        id != null && node.normalName() == "script" && node.id() == id &&
            node.attr("type").equals("application/json", true) && !node.hasAttr("src")

    private fun hides(style: String): Boolean {
        if (style.length > 2_048) return true
        return comments.replace(style, "").split(';').any { entry ->
            val prop = entry.substringBefore(':', "").trim().lowercase()
            val value = whitespace.replace(entry.substringAfter(':', "").trim().lowercase(), "").removeSuffix("!important")
            when (prop) {
                "display" -> value == "none"
                "visibility" -> value == "hidden" || value == "collapse"
                "content-visibility" -> value == "hidden"
                "opacity" -> zero.matches(value)
                else -> false
            }
        }
    }

    /**
     * Only simple embedded .class {display:none} or #id {visibility:hidden} rules
     * are recognized. No @rules, selector execution, cascade, computed styles, imports,
     * remote CSS, pseudo selectors, or presentation-dependent DOM is supported.
     */
    private fun hiddenSelectors(doc: Document): Set<String> = buildSet {
        var remaining = 16_384
        for (style in doc.select("style").take(4)) {
            if (size >= 64 || remaining <= 0) break
            val data = style.data()
            if (data.length > remaining) break
            remaining -= data.length
            val css = comments.replace(data, "")
            var depth = 0
            var start = 0
            var properties = 0
            for (index in css.indices) {
                when (css[index]) {
                    '{' -> if (depth++ == 0) properties = index
                    '}' -> if (depth > 0 && --depth == 0) {
                        val name = css.substring(start, properties).trim()
                        if (simpleCssName.matches(name) && hides(css.substring(properties + 1, index))) add(name)
                        if (size >= 64) break
                        start = index + 1
                    }
                    ';' -> if (depth == 0) start = index + 1
                }
            }
        }
    }

    private fun trim(doc: Document, drop: (Element) -> Boolean) {
        NodeTraversor.filter(object : NodeFilter {
            override fun head(node: Node, depth: Int): NodeFilter.FilterResult =
                if (node is Element && node !is Document && drop(node)) NodeFilter.FilterResult.REMOVE
                else NodeFilter.FilterResult.CONTINUE
        }, doc)
    }
}
