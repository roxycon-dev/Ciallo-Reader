/** @type {import('../venera/_vener_.js')} */
class BiliManga extends ComicSource {
    // Adapted from Keiyoushi BiliManga.kt. A verification page is not an
    // empty search. Only the publisher's own links identify readable chapters.
    name = "嗶哩漫畫"

    key = "bilimanga"

    version = "1.2.1"

    minAppVersion = "1.6.0"

    url = "https://www.bilimanga.net"

    baseUrl = "https://www.bilimanga.net"

    headers = {
        "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Mobile Safari/537.36",
        "Accept": "*/*",
        "Referer": "https://www.bilimanga.net/",
        "Accept-Language": "zh"
    }

    readerHeaders() {
        return Object.assign({}, this.headers);
    }

    verificationError(status) {
        return new Error("哔哩漫画需要源站验证" + (status ? "（HTTP " + status + "）" : "") +
            "：请在书源管理中打开该源的「验证」，完成后重试");
    }

    workId(value) {
        const text = String(value || "");
        if (/^\d+$/.test(text)) return text;
        const match = text.match(/^(?:https:\/\/www\.bilimanga\.net)?\/detail\/(\d+)\.html(?:[?#].*)?$/);
        if (!match) throw new Error("哔哩漫画作品链接无效");
        return match[1];
    }

    episode(raw, work) {
        const url = this.absUrl(raw);
        const match = url.match(/^https:\/\/www\.bilimanga\.net\/read\/(\d+)\/\d+(?:_\d+)?\.html(?:\?[^#\s]*)?$/);
        return match && match[1] === work ? url : "";
    }

    async page(url, headers) {
        if (!String(url).startsWith(this.baseUrl + "/")) throw new Error("哔哩漫画请求地址无效");
        const res = await Network.get(url, headers || this.headers);
        if (res.status === 403 || res.status === 401) throw this.verificationError(res.status);
        if (res.status !== 200) throw new Error("哔哩页面返回 " + res.status);
        if (typeof res.body !== "string" || !res.body.trim()) throw new Error("哔哩页面返回空响应，请重试");
        if (this.isCaptchaPage(res.body)) throw this.verificationError();
        return res;
    }

    isCaptchaPage(body) {
        return typeof body === "string" &&
            (body.indexOf("search_challenge") !== -1 || body.indexOf("搜尋驗證") !== -1 || body.indexOf("搜索验证") !== -1);
    }

    search = {
        load: async (keyword, options, page) => {
            page = Math.max(1, Number(page) || 1);
            const res = await this.page(
                `${this.baseUrl}/search/${encodeURIComponent(keyword)}_${page}.html`, this.headers
            );
            return this.parseSearch(res, page);
        }
    }

    // Public catalogue routes and pagination follow Keiyoushi BiliManga.kt.
    explore = [
        { title: "最新更新", type: "multiPageComicList", load: async page => this.discoverList("lastupdate", page) },
        { title: "点击周榜", type: "multiPageComicList", load: async page => this.discoverList("weekvisit", page) }
    ]

    category = {title:"嗶哩分類",parts:[{name:"題材",itemType:"category",
        categories:["奇幻冒險","戰鬥熱血","懸疑驚悚","校園青春","愛情浪漫","職場都市","歷史文化","科幻未來","奇異幻想","治癒溫馨","末日生存","其他分類"],
        categoryParams:["FantasyAdventure","Action","SuspenseHorror","SchoolLife","Romance","Workplace","Historical","Sci-Fi","Supernatural","Healing","Survival","Other"]}]};
    categoryComics = {load:async(category,param,options,page)=>this.browsePath(`/filter/${encodeURIComponent(param)}/${page}.html`,page,[category])};
    async discoverList(order, page) {
        return this.browsePath(`/top/${order}/${page}.html`,page,[]);
    }
    async browsePath(path, page, categoryTags) {
        const response = await this.page(this.baseUrl + path, this.headers);
        const doc = new HtmlDocument(response.body);
        try {
            const comics = [];
            const cardClass = this.__cialloRules?.discoverCardClass || "book-layout";
            for (const card of doc.querySelectorAll("a." + cardClass + "[href*='/detail/']")) {
                const image = card.querySelector("img");
                const href = card.attributes.href || "";
                const titleClass = this.__cialloRules?.discoverTitleClass;
                const title = titleClass ? card.querySelector("." + titleClass)?.text.trim() : image && image.attributes.alt;
                if (!title || !href) continue;
                let id;
                try { id = this.workId(href); } catch (_) { continue; }
                const tags = card.querySelectorAll('.tag-small.yellow').flatMap(tag => tag.text.trim().split(/[\s,，/、]+/)).filter(Boolean);
                const status = card.querySelector('.tag-small.red');
                const author = card.querySelector('.book-author');
                const count = card.querySelector('.tag-small.blue')?.text.trim().match(/^([\d.]+)(萬|万|億|亿)?$/);
                const clicks = count ? Number(count[1]) * (count[2] === '萬' || count[2] === '万' ? 10000 : count[2] ? 100000000 : 1) : null;
                comics.push({ id: this.baseUrl + "/detail/" + id + ".html", title, cover: this.absUrl(image?.attributes["data-src"] || image?.attributes.src || ""),
                    author: author?.text.replace(/^作者\s*/, '').trim() || '', status: status?.text.trim() || null,
                    clicks, tags: [...new Set([...tags,...categoryTags])] });
            }
            if (!comics.length) this.requireEmptyList(doc);
            const prefix = path.slice(0, path.lastIndexOf('/') + 1);
            const pageClass = this.__cialloRules?.discoverPageLinkClass;
            const pages = doc.querySelectorAll(pageClass ? "a." + pageClass + "[href]" : "a[href]").map(a => a.attributes.href || '')
                .filter(href => href.startsWith(prefix)).map(href => Number(href.slice(prefix.length).match(/^(\d+)\.html/)?.[1] || 0));
            return { comics, maxPage: Math.max(page, ...pages) };
        } finally { doc.dispose(); }
    }

    requireEmptyList(doc) {
        if (doc.querySelector(".aui-ver-form")) throw this.verificationError();
        const body = doc.querySelector("body")?.text || "";
        if (!doc.querySelector(".empty-results, .no-result, .no-data") &&
            !/(?:没有找到|未找到|暂无|沒有找到|找不到|未能找到|未搜尋到|沒有符合|暫無|查無)(?:相关|匹配|符合条件的|相關|符合條件的)?(?:漫画|漫畫|内容|內容|作品|结果|結果|资料|資料)/.test(body))
            throw new Error("哔哩漫画未返回有效列表，请更新书源后重试");
    }

    scopedSearchCards(doc, res) {
        const scope = this.__cialloRules?.searchScopeClass;
        if (!scope) return doc.querySelectorAll('a.book-layout[href*="/detail/"]');
        if (!String(res.url || "").startsWith(this.baseUrl + "/search/"))
            throw new Error("站点未返回本次搜索结果");
        const areas = doc.querySelectorAll("main ." + scope);
        if (areas.length !== 1 || !["div","section","ul"].includes(areas[0].localName) ||
            areas[0].attributes.hidden !== undefined || areas[0].attributes["aria-hidden"] === "true")
            throw new Error("哔哩漫画未返回有效搜索区域");
        const cards = areas[0].children.filter(el => el.localName === "a" && el.classNames.includes("book-layout") &&
            el.attributes.hidden === undefined && el.attributes["aria-hidden"] !== "true" &&
            !el.classNames.some(name => /recommend|related|promot|featured|advert|(?:^|-)ads?(?:-|$)/i.test(name)));
        if (!cards.length && areas[0].children.length) throw new Error("哔哩漫画搜索条目结构已变化");
        return cards;
    }

    detailBlock(doc, field) {
        const token = this.__cialloRules?.[field];
        if (!token) return null;
        const nodes = doc.querySelectorAll("#bookDetailWrapper ." + token + ", .book-detail-info ." + token)
            .filter(el => el.attributes.hidden === undefined && el.attributes["aria-hidden"] !== "true" &&
                ["div","p","a","span","section"].includes(el.localName));
        if (nodes.length !== 1) throw new Error("哔哩漫画详情元数据结构已变化");
        return nodes[0];
    }

    parseSearch(res, page) {
            const doc = new HtmlDocument(res.body);
            try {
            // A single match redirects to its own detail page. Recommended books
            // elsewhere in that document must never supply the selected book ID.
            const detail = doc.querySelector("#bookDetailWrapper, .page-book-detail");
            if (detail) {
                const title = doc.querySelector("#bookDetailWrapper .book-title, .book-detail-info .book-title");
                const cover = doc.querySelector(".book-cover");
                const target = (res.url || "").match(/\/detail\/(\d+)\.html(?:[?#]|$)/);
                const coverId = ((cover && (cover.attributes["data-src"] || cover.attributes.src)) || "").match(/\/(\d+)\/\1s\./);
                const id = target ? target[1] : (coverId ? coverId[1] : "");
                if (!id || !title) throw "搜索详情未返回有效漫画标识，请重试";
                return { comics: [new Comic({ id: this.baseUrl + "/detail/" + id + ".html",
                    title: title.text.trim(), cover: cover ? this.absUrl(cover.attributes["data-src"] || cover.attributes.src || "") : "", tags: [] })], maxPage: 1 };
            }
            if (res.url && !/\/search(?:\/|\.html)/.test(res.url)) throw "站点未返回搜索结果，请稍后重试";
            if (doc.querySelector(".aui-ver-form")) throw this.verificationError();
            const comics = [], seen = new Set();
            for (const el of this.scopedSearchCards(doc, res)) {
                const img = el.querySelector("img");
                let id;
                try { id = this.workId(el.attributes.href); } catch (_) { continue; }
                const title = String(img?.attributes.alt || el.attributes.title || el.querySelector("." + (this.__cialloRules?.searchTitleClass || "book-title"))?.text || "").trim();
                if (!title || seen.has(id)) continue;
                seen.add(id);
                comics.push(new Comic({
                    id: this.baseUrl + "/detail/" + id + ".html", title,
                    cover: this.absUrl(img?.attributes["data-src"] || img?.attributes.src || ""), tags: []
                }));
            }
            if (!comics.length) this.requireEmptyList(doc);
            let maxPage = page;
            const pageEl = doc.querySelector("#pagelink > span");
            if (pageEl) {
                const m = pageEl.text.match(/第\s*(\d+)\s*\/\s*(\d+)\s*[页頁]/);
                if (m) maxPage = parseInt(m[2], 10);
            }
            return { comics, maxPage };
            } finally { doc.dispose(); }
    }

    absUrl(href) {
        href = String(href || "").trim();
        if (!href || /^(?:javascript|data|blob):/i.test(href)) return "";
        if (href.startsWith("http")) return href;
        if (href.startsWith("//")) return "https:" + href;
        if (href.startsWith("/")) return this.baseUrl + href;
        return this.baseUrl + "/" + href;
    }

    toHalfWidthDigits(s) {
        let out = "";
        for (const ch of s) {
            const code = ch.charCodeAt(0);
            out += (code >= 0xFF10 && code <= 0xFF19) ? String.fromCharCode(code - 65248) : ch;
        }
        return out;
    }

    catalogLinks(doc, work) {
        const out = [];
        for (const item of doc.querySelectorAll("a." + (this.__cialloRules?.catalogLinkClass || "chapter-li-a"))) {
            const href = this.episode(item.attributes.href, work);
            const title = this.toHalfWidthDigits(item.text.trim());
            if (!href || !title) continue;
            out.push({href, title});
        }
        return out;
    }

    comic = {
        loadInfo: async id => {
            const mangaId = this.workId(id);
            const url = this.baseUrl + "/detail/" + mangaId + ".html";
            const res = await this.page(url, this.headers);
            const doc = new HtmlDocument(res.body);
            let metadata;
            try {
                if (doc.querySelector(".aui-ver-form")) throw this.verificationError();
                const heading = this.__cialloRules?.detailTitleClass;
                const title = doc.querySelector(heading ? "#bookDetailWrapper ." + heading + ", .book-detail-info ." + heading : ".book-title")?.text.trim();
                if (!title) throw new Error("哔哩漫画未返回作品详情");
                const cover = doc.querySelector(".book-cover")?.attributes;
                const author = this.detailBlock(doc, "detailAuthorClass")?.text.trim() ||
                    doc.querySelector(".illname")?.text.trim() || doc.querySelector(".authorname")?.text.trim() || "";
                const status = doc.querySelectorAll(".book-meta em").map(item => item.text.trim())
                    .find(value => ["連載中", "已完結"].includes(value));
                const genres = doc.querySelectorAll(".tag-small").map(item => item.text.trim()).filter(Boolean);
                metadata = {title, url, cover: this.absUrl(cover?.["data-src"] || cover?.src || ""),
                    description: this.detailBlock(doc, "detailDescriptionClass")?.text.trim() ||
                        doc.querySelector("#bookSummary > content")?.text.trim() || "",
                    tags: {"作者": author ? [author] : [], "分類": genres, "状态": status ? [status] : []}};
            } finally { doc.dispose(); }
            const catalogue = await this.page(this.baseUrl + "/read/" + mangaId + "/catalog", this.headers);
            const cdoc = new HtmlDocument(catalogue.body);
            try {
                if (cdoc.querySelector(".aui-ver-form")) throw this.verificationError();
                const chapters = {};
                for (const item of this.catalogLinks(cdoc, mangaId).reverse()) chapters[item.href] = item.title;
                if (!Object.keys(chapters).length) throw new Error("源站未提供可读取的章节目录");
                return new ComicDetails({...metadata, chapters});
            } finally { cdoc.dispose(); }
        },

        loadEp: async (comicId, epId) => {
            const mangaId = this.workId(comicId);
            const url = this.episode(epId, mangaId);
            // Old saved #prev/#next placeholders have no stable chapter identity.
            // Never guess IDs or serve an adjacent chapter in their place.
            if (!url) throw new Error("哔哩漫画章节地址不匹配，请刷新目录");
            const res = await this.page(url, this.readerHeaders());
            if (res.url && this.episode(res.url, mangaId).split("?")[0] !== url.split("?")[0])
                throw new Error("哔哩漫画返回了其他章节");
            const doc = new HtmlDocument(res.body);
            try {
                if (doc.querySelector(".aui-ver-form")) throw this.verificationError();
                const images = doc.querySelectorAll("." + (this.__cialloRules?.readerImageClass || "imagecontent")).map(img =>
                    this.absUrl(img.attributes["data-src"] || img.attributes["data-original"] || img.attributes.src));
                if (!images.length) throw new Error("未取到章节图片（可能已下架或需要权限）");
                if (new Set(images).size !== images.length || images.some(value => !/^https?:\/\/[^/?#\s]+\/[^?#\s]/i.test(value)))
                    throw new Error("哔哩漫画章节存在缺页或无效图片");
                return {images};
            } finally { doc.dispose(); }
        },

        onImageLoad: (url, comicId, epId) => {
            return {
                headers: Object.assign({}, this.readerHeaders(), { Referer: this.baseUrl + "/" })
            };
        }
    }
}
