package com.example.source.js

/** Choose one existing WNACG list only. Never interpolate syntax authored by the catalog. */
internal object ManagedWnacgSearchLayout {
    const val SOURCE_ID = "js_wnacg"
    private const val FIELD = "searchResultLayout"
    private val values = setOf("gallery-list", "classify-list", "image-list")

    fun decode(fields: Map<String, String>): String {
        require(fields.keys == setOf(FIELD) && fields[FIELD] in values) { "Unsupported WNACG search layout" }
        return fields.getValue(FIELD)
    }

    fun isLayoutError(message: String): Boolean = "CIALLO_WNACG_SEARCH_LAYOUT" in message

    val javascript: String = """
        const known = {
            'gallery-list': 'div.gallary_wrap > ul.cc',
            'classify-list': '#classify_container',
            'image-list': 'ul.imgBox'
        };
        if (resultLayout != null && !Object.prototype.hasOwnProperty.call(known, resultLayout))
            throw new Error('CIALLO_WNACG_SEARCH_LAYOUT');
        const resultSelector = resultLayout == null ? null : known[resultLayout];
        const outsideResults = node => {
            const a = node.attributes || {};
            const signs = [a.id, a.class, a.role, a['data-section']].filter(Boolean).join(' ').toLowerCase();
            return node.localName === 'aside' || node.localName === 'nav' ||
                /(?:^|[\s_-])(?:recommend(?:ed|ations?)?|related|popular|ranking|promo(?:tion)?|ads?|advert(?:isement)?|complementary)(?:[\s_-]|$)/.test(signs) ||
                /推薦|推荐|相關|相关|廣告|广告/.test(signs);
        };
        function cleanTrail(node, through) {
            let next = node;
            for (let depth = 0; next && depth < 32; depth++, next = next.parent) {
                if (outsideResults(next)) return false;
                if (through && next.key === through.key) return true;
            }
            return through == null && next == null;
        }
        function scopedChild(item, selector) {
            return resultSelector == null ? item.querySelector(selector) :
                item.querySelectorAll(selector).find(node => cleanTrail(node, item));
        }
    """.trimIndent()
}
