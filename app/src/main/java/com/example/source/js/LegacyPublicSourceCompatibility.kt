package com.example.source.js

/** Source-specific compatibility snippets; inputs remain page attributes and chapter addresses. */
internal object LegacyPublicSourceCompatibility {
    val mxsDataImageChoice = """
        ${ManagedMxsReaderPreference.pickFirstJavascript}
        for (let candidate of [preferred, alternate, attrs['data-lazy-src'], attrs.src]) {
            let value = String(candidate || '').trim();
            if (!value || /[\u0000-\u001f\u007f\\]/.test(value)) continue;
            if (/^\/\/[^/?#\s]+/i.test(value)) value = 'https:' + value;
            else if (!/^https?:\/\/[^/?#\s]+/i.test(value)) {
                if (/^(?:[a-z][a-z0-9+.-]*:|\/\/|[?#])/i.test(value)) continue;
                value = this.baseUrl + (value.startsWith('/') ? '' : '/') + value;
            }
            images.push(value);
            break;
        }
    """.trimIndent()

    val manhuarenChapterUrl = """
        const chapterInput = typeof epId === 'string' ? epId.trim() : '';
        const chapterBase = String(this.baseUrl).replace(/\/+$/, '');
        if (!chapterInput || /[\u0000-\u001f\u007f\\]/.test(chapterInput) ||
            !/^https?:\/\/[^/?#\s]+$/i.test(chapterBase)) throw '漫画人章节地址无效';
        let url;
        if (/^https?:\/\/[^/?#\s]+/i.test(chapterInput)) {
            url = chapterInput;
        } else if (chapterInput.startsWith('//')) {
            const chapterHost = chapterInput.slice(2).split(/[/?#]/)[0].toLowerCase();
            const baseHost = chapterBase.replace(/^https?:\/\//i, '').toLowerCase();
            if (chapterHost !== baseHost) throw '漫画人章节地址无效';
            url = 'https:' + chapterInput;
        } else {
            if (/^(?:[a-z][a-z0-9+.-]*:|[?#])/i.test(chapterInput)) throw '漫画人章节地址无效';
            url = chapterBase + (chapterInput.startsWith('/') ? '' : '/') + chapterInput;
        }
        const suffixStart = url.search(/[?#]/);
        const chapterPath = suffixStart < 0 ? url : url.slice(0, suffixStart);
        if (!/^https?:\/\/[^/?#\s]+\/[^/?#\s]+/i.test(chapterPath)) throw '漫画人章节地址无效';
        const suffix = suffixStart < 0 ? '' : url.slice(suffixStart);
        url = chapterPath + (chapterPath.endsWith('/') ? '' : '/') + suffix;
    """.trimIndent()
}
