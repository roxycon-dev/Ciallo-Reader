/** Anonymous MCCMS public reader. Adapted from the site's own search/catalogue/reader HTML. */
class Nineteen extends ComicSource {
    name = "19漫画";
    key = "nineteen";
    version = "1.2.1";
    minAppVersion = "1.6.0";
    url = "https://m.sxchex.com";
    baseUrl = "https://m.sxchex.com";
    headers = {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Safari/537.36",
        "Accept": "text/html,application/json;q=0.9,*/*;q=0.8"
    };
    catalogs = {};
    readOrigin = "https://m.sxchex.com";

    abs(raw) {
        const value = String(raw || "").trim();
        if (!value || /^(?:data|javascript|blob):/i.test(value)) return "";
        if (value.startsWith("//")) return "https:" + value;
        if (/^https?:\/\//.test(value)) return value;
        return this.baseUrl + (value.startsWith("/") ? value : "/" + value);
    }

    workId(value) {
        const match = String(value).match(/^(?:https:\/\/(?:m|www)\.sxchex\.com)?\/comic\/(\d+)$/);
        if (!match) throw new Error("19漫画作品链接无效");
        return match[1];
    }

    async page(path) {
        if (!path.startsWith("/") || path.startsWith("//")) throw new Error("19漫画请求地址无效");
        const origins = [...new Set([this.readOrigin, this.baseUrl, "https://www.sxchex.com"])];
        let lastError;
        for (const origin of origins) {
            try {
                const response = await Network.get(origin + path, this.headers);
                if ([401,403,407,429,451].includes(response.status))
                    throw new Error("19漫画站点访问受限：HTTP " + response.status);
                if (response.status !== 200 || !response.body || !String(response.body).trim())
                    throw new Error("19漫画页面请求失败：HTTP " + response.status);
                const body = String(response.body);
                if (/<title[^>]*>\s*(?:Just a moment|Access denied|Forbidden)|\/cdn-cgi\/challenge-platform\//i.test(body))
                    throw new Error("19漫画站点访问受限，请在源站确认");
                if (path.startsWith("/api/")) JSON.parse(body);
                else if (!/\bMcpath\s*=/.test(body)) throw new Error("19漫画返回了无效页面");
                this.readOrigin = origin;
                return body;
            } catch (error) {
                if (/访问受限|验证|拦截|HTTP (?:401|403|407|429|451)/.test(String(error))) throw error;
                lastError = error;
            }
        }
        throw new Error("19漫画两个站点线路均不可用：" + String(lastError));
    }

    coverFrom(img) {
        if (!img) return "";
        const attrs = img.attributes || {};
        let url = attrs["data-original"] || attrs["data-src"] || "";
        if (!url || url.indexOf("data:") === 0) {
            const m = String(attrs["style"] || "").match(/url\(['"]?(https?:\/\/[^'")]+)['"]?\)/);
            url = m ? m[1] : "";
        }
        if (!url || url.indexOf("data:") === 0) {
            const src = attrs["src"] || "";
            url = src.indexOf("data:") === 0 ? "" : src;
        }
        return url ? this.abs(url) : "";
    }

    parseCards(html, page, discoverPath = null) {
        const doc = new HtmlDocument(html);
        try {
            const comics = [], seen = new Set();
            const canonical = href => {
                const match = String(href || "").match(/^(?:https:\/\/(?:m|www)\.sxchex\.com)?(\/comic\/\d+)(?:[?#].*)?$/);
                return match ? this.abs(match[1]) : "";
            };
            // 新模板（2026-11）：ul.comic-sort > li.comic-item > a[href=/comic/N]
            const rowClass = discoverPath ? this.__cialloRules?.discoverCardClass : this.__cialloRules?.searchCardClass;
            for (const item of doc.querySelectorAll(rowClass ? ".comic-sort > li." + rowClass : ".comic-item")) {
                const link = item.querySelector("a[href]");
                const href = link ? (link.attributes.href || "") : "";
                const id = canonical(href);
                if (!id) continue;
                if (seen.has(id)) continue;
                const titleEl = item.querySelector("p.title");
                const title = (titleEl ? titleEl.text : (link.attributes.title || "")).trim();
                if (!title) continue;
                seen.add(id);
                const latest = item.querySelector("span.chapter");
                comics.push(new Comic({id, title, cover: this.coverFrom(item.querySelector("img")),
                    latestChapter: latest ? latest.text.trim() : null, tags: []}));
            }
            // 旧模板兜底：.common-comic-item
            if (!comics.length && !rowClass) {
                for (const item of doc.querySelectorAll(".common-comic-item")) {
                    const title = item.querySelector(".comic__title a"), image = item.querySelector("img");
                    const id = title && canonical(title.attributes.href);
                    if (!id || !title.text.trim()) continue;
                    if (seen.has(id)) continue;
                    seen.add(id);
                    const latest = item.querySelector(".comic-update a");
                    comics.push(new Comic({id, title: title.text.trim(),
                        cover: this.coverFrom(image),
                        latestChapter: latest ? latest.text.trim() : null, tags: []}));
                }
            }
            if (!comics.length) {
                const malformed = doc.querySelector(rowClass ? ".comic-sort > li." + rowClass : ".comic-item, .common-comic-item");
                const list = doc.querySelector(".comic-sort, .comic-list");
                const emptyList = doc.querySelector(".empty-results, .no-data, .no-result") || (list && !list.text.trim());
                const explicit = /(?:没有找到|未找到|暂无|沒有找到|暫無)(?:相关|匹配|符合条件的|符合條件的|相關)?(?:作品|漫画|漫畫|数据|结果|結果)/.test(html);
                if (malformed || (!emptyList && !explicit))
                    throw new Error("19漫画未返回有效列表，请更新书源后重试");
            }
            let maxPage = page;
            const pageClass = discoverPath && this.__cialloRules?.discoverPageLinkClass;
            for (const link of doc.querySelectorAll(pageClass ? "a." + pageClass + "[href]" : "a[href]")) {
                const href = String(link.attributes.href || "").replace(/^https:\/\/(?:m|www)\.sxchex\.com(?=\/)/, "");
                let match;
                if (discoverPath && this.__cialloRules?.discoverRequireOwnPagePath === "true") {
                    const linkWithoutFragment = href.split("#", 1)[0];
                    const queryAt = linkWithoutFragment.indexOf("?");
                    const route = queryAt < 0 ? linkWithoutFragment : linkWithoutFragment.slice(0, queryAt);
                    if (route === discoverPath) {
                        match = queryAt < 0 ? null : linkWithoutFragment.slice(queryAt + 1).match(/(?:^|&)page=(\d+)(?=&|$)/);
                    } else if (route.startsWith(discoverPath + "/page/")) {
                        match = route.slice(discoverPath.length).match(/^\/page\/(\d+)\/?$/);
                    }
                } else {
                    if (pageClass && !(href.startsWith(discoverPath + "/page/") || href.startsWith(discoverPath + "?page="))) continue;
                    match = href.match(/(?:[?&]page=|\/page\/)(\d+)/);
                }
                if (match && Number(match[1]) <= 10000) maxPage = Math.max(maxPage, Number(match[1]));
            }
            return {comics, maxPage};
        } finally { doc.dispose(); }
    }

    search = {load: async (keyword, options, page) => {
        keyword = String(keyword).trim();
        // These are the source's published work titles, not synthetic chapter entries.
        if (keyword === "海贼王") keyword = "航海王";
        if (keyword === "葬送的芙莉莲" || keyword === "葬送者芙莉莲") keyword = "芙莉莲";
        if (keyword === "这个勇者是个金钱至上主义者") keyword = "这个勇者是金钱至上主义者";
        page = Math.max(1, Number(page) || 1);
        return this.parseCards(await this.page("/search?key=" + encodeURIComponent(keyword) + "&page=" + page), page);
    }};

    explore = [
        {title:"最新更新", type:"multiPageComicList", load:async page => {
            page = Math.max(1, Number(page) || 1);
            return this.parseCards(await this.page("/custom/update?page=" + page), page, "/custom/update");
        }},
        {title:"热门", type:"multiPageComicList", load:page => this.browse("/category/order/hits", [], page)},
        {title:"完结", type:"multiPageComicList", load:page => this.browse("/category/finish/2/order/hits", [], page)}
    ];

    async nativeCategories(group) {
        if (!this.browseCategories || Date.now() - this.browseCategories.at >= 300000) {
            const doc = new HtmlDocument(await this.page("/category/"));
            try {
                const rows = [], seen = new Set();
                // The site's mobile blocks can be reordered. Use the URL field, not
                // the display position, and keep distinct same-label IDs intact.
                const categoryClass = this.__cialloRules?.discoverCategoryLinkClass;
                const categorySelector = categoryClass
                    ? ".sort-class-container a." + categoryClass + "[href], .cate-col a." + categoryClass + "[href]"
                    : ".sort-class-container a[href], .cate-col a[href]";
                for (const link of doc.querySelectorAll(categorySelector)) {
                    const route = String(link.attributes.href || "").replace(/^https:\/\/(?:m|www)\.sxchex\.com/, "").replace(/\/$/, "");
                    const label = link.text.trim();
                    const match = route.match(/^\/category\/(list|tags|city)\/\d+$/);
                    if (!match || !label || seen.has(route)) continue;
                    seen.add(route);
                    rows.push({group:{list:"类型", tags:"标签", city:"地区"}[match[1]], label, route});
                }
                if (!rows.length) throw new Error("19漫画未返回源站分类，请稍后刷新");
                this.browseCategories = {at:Date.now(), rows};
            } finally { doc.dispose(); }
        }
        return this.browseCategories.rows.filter(row => row.group === group).map(row => ({label:row.label,
            target:{page:"category", attributes:{category:row.label, param:row.route}}}));
    }

    category = {title:"19漫画分类", parts:["类型", "标签", "地区"]
        .map(name => ({name, type:"dynamic", loader:() => this.nativeCategories(name)}))};

    async browse(route, options, page) {
        if (!/^\/category(?:\/(?:list|tags|theme|quality|city|copyright|pay|finish)\/\d+|\/order\/(?:hits|addtime))*\/?$/.test(String(route)))
            throw new Error("19漫画分类入口已变化，请重新选择");
        page = Math.max(1, Number(page) || 1);
        const fields = route.replace(/^\/category\/?/, "").split("/").filter(Boolean);
        const filters = {};
        for (let i = 0; i < fields.length; i += 2) filters[fields[i]] = fields[i + 1];
        if (options[0]) filters.finish = options[0];
        if (options[1]) filters.order = options[1];
        const path = "/category" + Object.entries(filters).map(([key,value]) => "/" + key + "/" + encodeURIComponent(value)).join("");
        return this.parseCards(await this.page(path + "/page/" + page), page, path);
    }

    categoryComics = {
        optionList:[
            {name:"状态", options:["-全部", "1-连载", "2-完结"]},
            {name:"排序", options:["addtime-更新", "hits-热门"]}
        ],
        load:(category, param, options, page) => this.browse(param, options, page)
    };

    async catalog(id) {
        const cached = this.catalogs[id];
        if (cached && Date.now() - cached.at < 5 * 60 * 1000) return cached.rows;
        const data = JSON.parse(await this.page("/api/comic/chapter?mid=" + id));
        const chapterRows = data[this.__cialloRules?.catalogRowsKey || "data"];
        if (data.code !== 1 || !Array.isArray(chapterRows) || !chapterRows.length)
            throw new Error("19漫画未返回完整章节目录");
        const seen = new Set();
        const rows = chapterRows.map(item => {
            const path = String(item.link || "");
            if (!/^\/chapter\/\d+$/.test(path) || !item.name || seen.has(path))
                throw new Error("19漫画章节目录数据不完整");
            seen.add(path);
            return {path, title: String(item.name),
                locked: Number(item.price) > 0 || Number(item.vip) > 0 || Number(item.cion) > 0};
        });
        this.catalogs[id] = {at: Date.now(), rows};
        return rows;
    }

    detailBlock(doc, field) {
        const token = this.__cialloRules?.[field];
        if (!token) return null;
        const nodes = doc.querySelectorAll(".comic-detail ." + token).filter(node =>
            node.attributes.hidden === undefined && node.attributes["aria-hidden"] !== "true" &&
            ["p","div","section","ul","a","span"].includes(node.localName));
        if (nodes.length !== 1) throw new Error("19漫画详情元数据结构已变化，请更新书源");
        return nodes[0];
    }

    parseMetadata(html, book) {
        const doc = new HtmlDocument(html);
        try {
            // 新模板（2026-11）
            const heading = this.__cialloRules?.detailTitleClass || "name";
            let title = doc.querySelector(".comic-detail h1." + heading) || doc.querySelector("h1." + heading);
            let cover = doc.querySelector(".comic-cover img");
            let description = this.detailBlock(doc, "detailDescriptionClass") ||
                doc.querySelector(".comic-describe") || doc.querySelector("#js_desc_content");
            const author = this.detailBlock(doc, "detailAuthorClass") || doc.querySelector(".comic-author .name");
            const topicBlock = this.detailBlock(doc, "detailTagsClass");
            let tags = topicBlock ? topicBlock.querySelectorAll("a[href]").filter(n =>
                /^(?:https:\/\/(?:m|www)\.sxchex\.com)?\/category\/tags\/\d+\/?$/.test(String(n.attributes.href || "")) &&
                n.attributes.hidden === undefined && n.attributes["aria-hidden"] !== "true").map(n => n.text.trim()).filter(Boolean)
                : doc.querySelectorAll('.comic-types a[href*="/category/tags/"]').map(n => n.text.trim()).filter(Boolean);
            // 旧模板兜底
            if (!title) {
                title = doc.querySelector(".de-info__box .j-comic-title");
                cover = cover || doc.querySelector(".de-info__cover img");
                description = description || doc.querySelector(".comic-intro .intro-total") || doc.querySelector(".comic-intro .intro");
                if (!topicBlock && !tags.length) tags = doc.querySelectorAll('.comic-status a[href*="/category/tags/"]').map(n => n.text.trim()).filter(Boolean);
            }
            if (!title || !title.text.trim()) throw new Error("19漫画作品已下架或详情页面无效");
            const descText = (description ? description.text.trim() : "").replace(/(全文|收起)$/, "").trim();
            return {id: book, title: title.text.trim(),
                cover: cover ? this.coverFrom(cover) : "",
                author: author ? author.text.trim() : "", description: descText, tags};
        } finally { doc.dispose(); }
    }

    async discoverMetadata(book) { return this.parseMetadata(await this.page("/comic/" + this.workId(book)), book); }

    parseImages(html, bookId, chapterPath) {
        // 旧模板：readPic 权限校验 + .rd-article__pic
        const permission = html.match(/\breadPic\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\)/);
        if (permission) {
            if (permission[1] !== String(bookId) || "/chapter/" + permission[2] !== chapterPath)
                throw new Error("19漫画阅读页与所选章节不匹配");
            if (Number(permission[3]) > 0 || Number(permission[4]) > 0) throw new Error("该章节需要源站登录或购买");
            const doc = new HtmlDocument(html);
            try {
                const counter = doc.querySelector(".page-index__btn .count");
                const expected = counter ? Number(counter.text.trim()) : 0;
                const pages = doc.querySelectorAll(".rd-article-wr ." + (this.__cialloRules?.readerRowClass || "rd-article__pic"));
                if (!Number.isInteger(expected) || expected <= 0 || pages.length !== expected)
                    throw new Error("19漫画章节图片不完整：" + pages.length + "/" + expected);
                const seen = new Set();
                const images = pages.map((node, index) => {
                    const image = node.querySelector("img[data-original]");
                    const url = image ? image.attributes["data-original"] : "";
                    if (Number(node.attributes["data-index"]) !== index + 1 || !/^https:\/\//.test(url) || seen.has(url))
                        throw new Error("19漫画章节存在缺页或无效图片");
                    seen.add(url);
                    return url;
                });
                return {images};
            } finally { doc.dispose(); }
        }
        // 新模板（2026-11）：ul.comic-list > li.comic-page[data-index] > img.lazy[data-original]
        const doc = new HtmlDocument(html);
        try {
            const pages = doc.querySelectorAll("ul.comic-list li.comic-page");
            if (!pages.length) throw new Error("19漫画未返回章节图片（可能已下架或需要权限）");
            const seen = new Set();
            const images = [];
            const indexed = pages.some(node => !!node.attributes["data-index"]);
            const first = Number(pages[0].attributes["data-index"]);
            if (indexed && first !== 0 && first !== 1) throw new Error("19漫画章节缺少起始页");
            pages.forEach((node, index) => {
                const image = node.querySelector("img");
                const url = image ? this.abs(image.attributes["data-original"] || image.attributes["data-src"] || image.attributes.src) : "";
                if ((indexed && Number(node.attributes["data-index"]) !== first + index) ||
                    !/^https?:\/\/[^/?#\s]+\/[^?#\s]/i.test(url) || seen.has(url))
                    throw new Error("19漫画章节存在缺页或无效图片");
                seen.add(url);
                images.push(url);
            });
            return {images};
        } finally { doc.dispose(); }
    }

    comic = {
        loadInfo: async book => {
            const id = this.workId(book);
            const metadata = this.parseMetadata(await this.page("/comic/" + id), book);
            const rows = await this.catalog(id), chapters = {};
            for (const row of rows) if (!row.locked) chapters[row.path] = row.title;
            if (!Object.keys(chapters).length) throw new Error("该作品全部章节需要源站登录或购买");
            return new ComicDetails({...metadata, tags: {"作者": metadata.author ? [metadata.author] : [], "题材": metadata.tags},
                chapters, url: this.baseUrl + "/comic/" + id});
        },
        loadEp: async (book, chapterPath) => {
            const id = this.workId(book);
            const row = (await this.catalog(id)).find(item => item.path === chapterPath);
            if (!row) throw new Error("该章节已不在源站目录中");
            if (row.locked) throw new Error("该章节需要源站登录或购买");
            return this.parseImages(await this.page(chapterPath), id, chapterPath);
        },
        onImageLoad: () => ({headers: {"User-Agent": this.headers["User-Agent"], "Referer": this.baseUrl + "/"}}),
        onThumbnailLoad: () => ({headers: {"User-Agent": this.headers["User-Agent"], "Referer": this.baseUrl + "/"}})
    };
}
