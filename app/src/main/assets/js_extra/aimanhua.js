/**
 * Public MCCMS reader adapter. Protocol reference (not a Venera source):
 * https://github.com/keiyoushi/extensions-source/blob/main/lib-multisrc/mccms/src/eu/kanade/tachiyomi/multisrc/mccms/MCCMSWeb.kt
 * Uses the site's chapter API so the collapsed HTML catalogue cannot truncate downloads.
 */
class AiManhua extends ComicSource {
    name = "爱漫画";
    key = "aimanhua";
    version = "1.0.10";
    minAppVersion = "1.6.0";
    url = "https://www.alipaypay.com";
    baseUrl = "https://www.alipaypay.com";
    headers = {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Safari/537.36",
        "Accept": "text/html,application/json;q=0.9,*/*;q=0.8"
    };
    catalogs = {};
    // The publisher exposes this origin in Mcpath.url on the canonical website.
    // Keep canonical work/chapter IDs so existing shelves and progress still match.
    readOrigin = "https://mh.iqtao.cn";

    abs(value) {
        value = String(value || "").trim();
        if (!value || /^(?:data|javascript|blob):/i.test(value)) return "";
        if (value.startsWith("//")) return "https:" + value;
        if (/^https?:\/\//.test(value)) return value;
        return this.baseUrl + (value.startsWith("/") ? value : "/" + value);
    }

    bookId(value) {
        const match = String(value).match(/^(?:https:\/\/www\.alipaypay\.com)?\/(\d+)\.html$/);
        if (!match) throw new Error("爱漫画作品链接无效");
        return match[1];
    }

    async page(url, validate) {
        if (!url.startsWith(this.baseUrl + "/")) throw new Error("爱漫画请求地址无效");
        const path = url.substring(this.baseUrl.length);
        const allOrigins = [...new Set([this.readOrigin, "https://mh.iqtao.cn", this.baseUrl])];
        this.failedOrigins ??= {};
        const origins = allOrigins.filter(origin => !this.failedOrigins[origin] || Date.now() - this.failedOrigins[origin] > 60000);
        if (!origins.length) origins.push(...allOrigins);
        let lastError, unavailable = 0;
        const workRoute = /^\/\d+(?:\/\d+)?\.html$/.test(path);
        for (const origin of origins) {
            try {
                const r = await Network.get(origin + path, {...this.headers, "Referer": origin + "/"});
                if ([401,403,407,429,451].includes(r.status)) throw new Error("爱漫画站点访问受限：HTTP " + r.status);
                const finalPath = String(r.url || "").replace(/^https?:\/\/[^/]+/, "");
                if (workRoute && (r.status === 404 || /^\/err\/(?:comic|chapter)(?:[/?#]|$)/.test(finalPath))) {
                    unavailable++;
                    continue;
                }
                if (r.status !== 200 || !r.body || !String(r.body).trim()) throw new Error("爱漫画页面请求失败：" + r.status);
                const body = String(r.body);
                if (/<title[^>]*>\s*(?:Just a moment|Access denied|Forbidden)|\/cdn-cgi\/challenge-platform\//i.test(body))
                    throw new Error("爱漫画站点访问受限，请在源站确认");
                if (path.startsWith("/search/")) {
                    const normalizeSearchPath = value => {
                        const clean = value.split(/[?#]/, 1)[0].replace(/\/+$/, "");
                        try { return decodeURIComponent(clean); } catch (_) { return clean; }
                    };
                    if (!/^https:\/\/(?:www\.alipaypay\.com|mh\.iqtao\.cn)\//.test(String(r.url || "")) ||
                        normalizeSearchPath(finalPath) !== normalizeSearchPath(path))
                        throw new Error("爱漫画未返回本次搜索页面");
                }
                if (path.startsWith("/index.php/api/")) JSON.parse(body);
                else if (!/\bMcpath\s*=/.test(body)) throw new Error("爱漫画返回了无效页面");
                if (validate) validate(body);
                this.readOrigin = origin;
                delete this.failedOrigins[origin];
                return body;
            } catch (error) {
                if (/未返回本次搜索页面|访问受限|验证|拦截|HTTP (?:401|403|407|429|451)/.test(String(error))) throw error;
                // A missing title or malformed response is specific to this route, not the entire host.
                if (!workRoute && !path.startsWith("/index.php/api/")) this.failedOrigins[origin] = Date.now();
                lastError = error;
            }
        }
        if (unavailable === origins.length && origins.length === allOrigins.length) {
            throw new Error(path.split("/").length === 2 ? "爱漫画源站已移除此作品" : "爱漫画源站已移除此章节");
        }
        throw new Error("爱漫画线路暂时不可用" + (lastError ? "：" + String(lastError) : "，请稍后重试"));
    }

    async catalog(id) {
        const cached = this.catalogs[id];
        if (cached && Date.now() - cached.at < 5 * 60 * 1000) return cached.rows;
        const parse = body => {
            const json = JSON.parse(body);
            const chapterRows = json[this.__cialloRules?.catalogRowsKey || "data"];
            if (json.code !== 1 || !Array.isArray(chapterRows) || !chapterRows.length) throw new Error("爱漫画未返回完整章节目录");
            const seen = new Set();
            return chapterRows.map(item => {
                const path = String(item.link || "");
                if (!new RegExp("^/" + id + "/[0-9]+\\.html$").test(path) || !item.name || seen.has(path))
                    throw new Error("爱漫画章节数据不完整");
                seen.add(path);
                return {path, title: String(item.name), pages: Number(item.pnum),
                    locked: [item.price, item.vip, item.cion].some(value => Number(value) > 0)};
            });
        };
        let rows;
        const body = await this.page(this.baseUrl + "/index.php/api/comic/chapter?mid=" + id, value => { rows = parse(value); });
        rows ??= parse(body);
        this.catalogs[id] = {at: Date.now(), rows};
        return rows;
    }

    // Stable IDs keep shelves in sync even when a page uses absolute links on the reader host.
    workLink(raw) {
        const match = String(raw || "").trim().match(/^(?:https:\/\/(?:www\.alipaypay\.com|mh\.iqtao\.cn))?\/(\d+)\.html(?:[?#].*)?$/);
        return match ? this.abs("/" + match[1] + ".html") : "";
    }

    parseList(html, path, page = 1) {
        const doc = new HtmlDocument(html);
        try {
            const rules = this.__cialloRules;
            const gridClass = rules?.discoverGridClass;
            const cardClass = rules?.discoverCardClass;
            const main = doc.querySelector("main.shelf-main");
            const listedGrids = gridClass && main ? main.children.filter(el => el.classNames.includes(gridClass)
                && ["div", "section", "ul"].includes(el.localName) && el.attributes.hidden === undefined
                && el.attributes["aria-hidden"] !== "true") : null;
            if (gridClass && (!listedGrids || listedGrids.length !== 1))
                throw new Error("Invalid AiManhua discovery list");
            const grid = listedGrids ? listedGrids[0] : doc.querySelector("main.shelf-main > .shelf-grid");
            const title = doc.querySelector("main.shelf-main > h1")?.text.trim();
            const expected = {"/category":"漫画大全", "/custom/hot":"人气榜", "/custom/week":"周读榜", "/custom/update":"更新榜"};
            const tag = this.tagName(path);
            // A redirect to the home page or a detail's "you may also like" grid is not a result.
            if (grid && ((expected[path] && title !== expected[path]) || (tag && title !== tag)))
                throw new Error("爱漫画返回了其他栏目，请重新选择");
            if (cardClass && !grid) throw new Error("Invalid AiManhua discovery card scope");
            const items = grid && (gridClass || cardClass)
                ? grid.children.filter(row => row.classNames.includes(cardClass || "comic-card") &&
                    !row.classNames.some(name => /recommend|related|promot|featured|advert|(?:^|-)ads?(?:-|$)/i.test(name)) &&
                    row.attributes.hidden === undefined && row.attributes["aria-hidden"] !== "true")
                : grid ? grid.querySelectorAll(".comic-card") : doc.querySelectorAll(".bookList_3 .item");
            const comics = [], seen = new Set();
            for (const item of items) {
                const link = item.querySelector("h3 a, p.title a");
                const id = this.workLink(link?.attributes.href);
                if (!id || !link.text.trim() || seen.has(id)) continue;
                const img = item.querySelector("img.cover, .card-image img");
                const author = item.querySelector("p.byline, p.tip")?.text.trim() || "";
                const latestChapter = item.querySelector(".chapter-link, .msg")?.text.trim() || null;
                seen.add(id);
                const card = {id, title: link.text.trim(), author, subTitle: author, latestChapter,
                    cover: img ? this.imageUrl(img.attributes["data-src"] || img.attributes.src) : "", tags: []};
                comics.push(card);
            }
            if (!comics.length) {
                const empty = grid ? doc.querySelector("main.shelf-main > .empty-results") : doc.querySelector(".bookList_3");
                if (!empty || items.length || (grid || empty).text.trim() || path.startsWith("/custom/"))
                    throw new Error("爱漫画未返回此栏目列表，请更新书源后重试");
            }
            let maxPage = page;
            const pageClass = rules?.discoverPageLinkClass;
            const paginationScope = rules?.discoverPaginationScopeClass;
            const pageLinks = paginationScope
                ? "main.shelf-main ." + paginationScope + " a" + (pageClass ? "." + pageClass : "") + '[href*="/page/"]'
                : pageClass ? "main.shelf-main a." + pageClass + '[href*="/page/"]' : 'a[href*="/page/"]';
            for (const a of doc.querySelectorAll(pageLinks)) {
                const href = String(a.attributes.href || "").replace(/^https:\/\/(?:www\.alipaypay\.com|mh\.iqtao\.cn)/, "");
                const match = href.match(/^(.*?)\/page\/(\d+)(?:[/?#]|$)/);
                if (match && (match[1] === path || (tag && this.tagName(match[1]) === tag)))
                    maxPage = Math.max(maxPage, Number(match[2]));
            }
            return {comics, maxPage};
        } finally { doc.dispose(); }
    }

    // Rules are data-only. Match a token within the built-in, search-only page structure;
    // never turn catalog data into a selector, URL, operation name, or executable expression.
    recommendationClass(value) {
        value = String(value || "").toLowerCase();
        return /recommend|related|popular|promo|featured/.test(value) ||
            /(?:^|-)(?:ad|ads|hot|rank|ranking)(?:-|$)/.test(value);
    }

    officialSearchGrid(doc, resultClass, isSearchHeading) {
        if (typeof resultClass !== "string" ||
            !/^(?:search|shelf|result)-[a-z0-9][a-z0-9-]{0,24}$/.test(resultClass) ||
            this.recommendationClass(resultClass)) return null;
        const pages = doc.querySelectorAll("main.shelf-main");
        const matches = [];
        for (const page of pages) for (const child of page.children) {
            if (child.classNames.includes(resultClass)) matches.push({page, child});
        }
        if (!matches.length) return null; // Keep the bundled modern/legacy layout working.
        if (matches.length !== 1 || pages.length !== 1)
            throw new Error("爱漫画返回了重复的搜索区域，请更新书源");
        const {page, child} = matches[0];
        const headings = page.children.filter(node => node.localName === "h1");
        if (headings.length !== 1 || !isSearchHeading(headings[0].text.trim()) ||
            !["div", "section", "ul"].includes(child.localName) ||
            child.classNames.some(name => this.recommendationClass(name)) ||
            child.attributes.hidden !== undefined || child.attributes["aria-hidden"] === "true")
            throw new Error("爱漫画未返回有效的搜索结果区域，请更新书源");
        return child;
    }

    parseSearch(html, route = "", page = 1, resultClass = null) {
        const doc = new HtmlDocument(html);
        const bad = () => new Error("爱漫画未返回本次搜索列表");
        const isSearchHeading = text => /^搜索结果(?:\s*[：:].+)?$/.test(text);
        const isEmpty = text => /^(?:没有找到匹配的漫画|未找到相关漫画|暂无搜索结果)[。！.!]?$/u.test(text);
        try {
            const modern = doc.querySelector("main.shelf-main");
            // A recognized container is mandatory; a matching title in a recommendation is irrelevant.
            const legacyScope = doc.querySelector(".search-results, #search-results");
            const legacyHeading = legacyScope ? legacyScope.querySelector(".search-title, h1, h2")
                : doc.querySelector("h1, .search-title, .bookList_3_title");
            if (!isSearchHeading((modern ? modern.querySelector("h1") : legacyHeading)?.text.trim() || ""))
                throw bad();
            const officialGrid = modern ? this.officialSearchGrid(doc, resultClass, isSearchHeading) : null;
            const grids = officialGrid ? [officialGrid] : modern ? doc.querySelectorAll("main.shelf-main > .shelf-grid")
                : legacyScope ? legacyScope.querySelectorAll(".bookList_3")
                : doc.querySelectorAll("h1 + .bookList_3, .search-title + .bookList_3, .bookList_3_title + .bookList_3");
            if (grids.length !== 1) throw bad();
            const grid = grids[0];
            const items = officialGrid ? officialGrid.children.filter(row =>
                ["article", "div", "li"].includes(row.localName) && row.classNames.includes("comic-card") &&
                !row.classNames.some(name => this.recommendationClass(name)) &&
                row.attributes.hidden === undefined && row.attributes["aria-hidden"] !== "true")
                : modern ? doc.querySelectorAll("main.shelf-main > .shelf-grid > .comic-card")
                : legacyScope ? legacyScope.querySelectorAll(".bookList_3 > .item")
                : doc.querySelectorAll("h1 + .bookList_3 > .item, .search-title + .bookList_3 > .item, .bookList_3_title + .bookList_3 > .item");
            const comics = [];
            for (const item of items) {
                const links = officialGrid ? item.querySelectorAll("h3 a, p.title a") : null;
                if (links && links.length !== 1) throw new Error("爱漫画返回了不明确的搜索条目，请更新书源");
                const link = links ? links[0] : item.querySelector("h3 a, p.title a");
                const id = this.workLink(link?.attributes.href);
                const title = link?.text.trim();
                if (!id || !title) {
                    if (officialGrid) throw new Error("爱漫画返回了无效的搜索条目，请更新书源");
                    continue;
                }
                const img = item.querySelector("img.cover, .card-image img");
                const author = item.querySelector("p.byline, p.tip")?.text.trim() || "";
                const latestChapter = item.querySelector(".chapter-link, .msg")?.text.trim() || null;
                const comic = new Comic({id, title, author, subTitle: author, latestChapter,
                    cover: img ? this.imageUrl(img.attributes["data-src"] || img.attributes.src) : "", tags: []});
                comic.author = author;
                comic.alternateTitles = [...new Set([item.attributes["data-alias"], link.attributes["data-alias"],
                    ...item.querySelectorAll(".alternate-title, .comic-alias, .alias").map(node => node.text.trim()),
                ].filter(Boolean))];
                comics.push(comic);
            }
            const empty = (modern ? doc.querySelector("main.shelf-main > .empty-results") : grid)?.text.trim() || "";
            if (!comics.length && (items.length || !isEmpty(empty) ||
                (officialGrid && (officialGrid.children.length || officialGrid.text.trim())))) throw bad();
            let maxPage = page;
            const pageLinks = doc.querySelectorAll("main.shelf-main > .shelf-pagination a, main.shelf-main > .pagination a, .search-pagination a, .pages a, a[rel=next]");
            for (const a of pageLinks) {
                const href = String(a.attributes.href || "").replace(/^https:\/\/(?:www\.alipaypay\.com|mh\.iqtao\.cn)(?=\/)/, "");
                const match = href.match(/^(\/search\/.*?)\/page\/(\d+)\/?$/);
                if (!match || !route) continue;
                try {
                    if (decodeURIComponent(match[1]) !== decodeURIComponent(route)) continue;
                } catch (_) { continue; }
                const n = Number(match[2]);
                if (Number.isSafeInteger(n) && n > maxPage) maxPage = n;
            }
            return {comics, maxPage};
        } finally { doc.dispose(); }
    }

    // The current home page has an explicit editorial carousel. Never use hot searches,
    // generic grids or the other two homepage sections as synthetic recommendations.
    async editorPicks() {
        const doc = new HtmlDocument(await this.page(this.baseUrl + "/"));
        try {
            const comics = [], seen = new Set();
            const editorClass = this.__cialloRules?.editorCardClass || "feature";
            for (const item of doc.querySelectorAll(".spot .slides a." + editorClass + "[href]")) {
                if (item.querySelector(".kicker")?.text.trim() !== "编辑推荐") continue;
                const id = this.workLink(item.attributes.href);
                const title = item.querySelector(".feature-caption h1, .feature-caption h2")?.text.trim();
                if (!id || !title || seen.has(id)) continue;
                const img = item.querySelector("img.feature-art");
                seen.add(id);
                comics.push({id, title, cover: this.imageUrl(img?.attributes["data-fallback"] || img?.attributes.src), tags: []});
            }
            if (!comics.length) throw new Error("爱漫画未返回编辑推荐");
            return {comics, maxPage: 1};
        } finally { doc.dispose(); }
    }

    // Preserve explore:0. Leave the old new/completed IDs unused; their URLs now
    // either repeat another ordering or have no published section in the new site.
    explore = [
        {title:"最新更新", type:"multiPageComicList", load:page => this.browse("/custom/update", page)},
        null, null,
        {title:"编辑推荐", type:"multiPageComicList", load:() => this.editorPicks()}
    ];

    tagName(path) {
        const match = String(path || "").match(/^\/category\/tags\/((?:[\u3400-\u9fff\w-]|%[a-f0-9]{2}){1,144})$/i);
        if (!match) return "";
        try {
            const name = decodeURIComponent(match[1]);
            return /^[\u3400-\u9fff\w-]{1,32}$/.test(name) ? name : "";
        } catch (_) { return ""; }
    }

    async genres() {
        const doc = new HtmlDocument(await this.page(this.baseUrl + "/category"));
        try {
            const rows = [], seen = new Set();
            const categoryClass = this.__cialloRules?.discoverCategoryLinkClass;
            const scopeClass = this.__cialloRules?.discoverCategoryScopeClass;
            const scope = scopeClass ? "main.shelf-main ." + scopeClass : ".genre-filter";
            for (const a of doc.querySelectorAll(scope + " a" + (categoryClass ? "." + categoryClass : "") + "[href]")) {
                const label = a.text.trim(), tag = this.tagName(a.attributes.href);
                if (!tag || label !== tag || seen.has(tag)) continue;
                seen.add(tag);
                rows.push({label, target:{page:"category", attributes:{category:label, param:"/category/tags/" + encodeURIComponent(tag)}}});
            }
            if (!rows.length) throw new Error("爱漫画未返回源站分类，请稍后刷新");
            return rows;
        } finally { doc.dispose(); }
    }

    category = {title:"爱漫画分类", parts:[
        {name:"目录", type:"fixed", categories:["全部"], categoryParams:["/category"], itemType:"category"},
        {name:"题材", type:"dynamic", loader:() => this.genres()}
    ], enableRankingPage:true};

    categoryComics = {
        load:async (category, param, options, page) => {
            if (param !== "/category" && (!category || this.tagName(param) !== category))
                throw new Error("爱漫画分类已变化，请重新选择");
            return this.browse(param, page);
        },
        ranking:{options:["hot-人气榜", "week-周读榜"], load:async (key, page) => {
            if (key !== "hot" && key !== "week") throw new Error("爱漫画榜单已变化，请重新选择");
            return this.browse("/custom/" + key, page);
        }}
    };

    async browse(path, page) {
        page = Math.max(1, Number(page) || 1);
        if (!Number.isSafeInteger(page) || page > 10000) throw new Error("爱漫画页码无效");
        const html = await this.page(this.baseUrl + path + (page > 1 ? "/page/" + page : ""));
        return this.parseList(html, path, page);
    }

    imageUrl(raw) {
        const url = this.abs(raw);
        // WordPress serves valid JPEG bytes for these AVIF-named origin URLs.
        // Its explicit width rendition also repairs stale HTTP 400 cache entries.
        if (/^https:\/\/i[0-3]\.wp\.com\//.test(url) && !/[?&]w=/.test(url)) return url + (url.includes("?") ? "&" : "?") + "w=1080";
        return url;
    }

    readerImageUrl(raw) {
        const url = this.abs(raw);
        // The publisher's WordPress proxy can return 400 for individual pages
        // even when the original image is available. Its image host serves
        // these files over HTTP; do not rewrite unrelated hosts or covers.
        if (!/^https?:\/\/i[0-3]\.wp\.com\/manga\.iqtao\.cn\//i.test(url)) return url;
        return url.replace(/^https?:\/\/i[0-3]\.wp\.com\/manga\.iqtao\.cn\//i,
            "http://manga.iqtao.cn/").replace(/\?w=1080$/, "");
    }

    detailBlock(intro, field, fallback) {
        const token = this.__cialloRules?.[field];
        if (!token) return intro.querySelector(fallback);
        const blocks = intro.querySelectorAll("." + token).filter(node =>
            node.attributes.hidden === undefined && node.attributes["aria-hidden"] !== "true" &&
            !node.classNames.some(name => this.recommendationClass(name)));
        if (blocks.length !== 1 || !["p", "div", "section", "span"].includes(blocks[0].localName))
            throw new Error("爱漫画详情元数据结构已变化，请更新书源");
        return blocks[0];
    }

    parseMetadata(html, book) {
        const doc = new HtmlDocument(html);
        try {
            const intro = doc.querySelector(".work-intro");
            const selected = doc.querySelector("main[data-comic-id]")?.attributes["data-comic-id"];
            if (selected && selected !== this.bookId(book)) throw new Error("爱漫画返回了其他作品");
            const title = doc.querySelector(".work-intro h1, h1.name_mh")?.text.trim();
            if (!title) throw new Error("爱漫画详情页面无效");
            const img = intro ? intro.querySelector(".work-cover img") : doc.querySelector("img[title]");
            const cover = img ? this.imageUrl(img.attributes["data-src"] || img.attributes.src) : "";
            if (intro) {
                const credits = this.detailBlock(intro, "detailCreditsClass", ".credits");
                const status = credits?.querySelector("span")?.text.trim() || null;
                const updateTime = credits?.querySelector("time")?.text.trim() || null;
                let author = credits?.text.trim() || "";
                for (const field of [updateTime, status]) if (field && author.endsWith(field)) author = author.slice(0, -field.length).trim();
                const tags = intro.querySelectorAll('.work-type a[href*="/category/tags/"]').map(a => a.text.trim()).filter(Boolean);
                const synopsis = this.detailBlock(intro, "detailDescriptionClass", ".synopsis");
                return {id:book, title, cover, author, status, updateTime, tags, description:synopsis?.text.trim() || ""};
            }
            const spans = doc.querySelectorAll(".info > p > span").map(node => node.text.trim());
            const field = pattern => { const text = spans.find(value => pattern.test(value)); return text ? text.replace(pattern, "").trim() : null; };
            const author = field(/^作\s*者\s*[:：]\s*/);
            const status = field(/^状\s*态\s*[:：]\s*/);
            const updateTime = field(/^更新时间\s*[:：]\s*/);
            const tags = doc.querySelectorAll('.info a[href*="/category/tags/"]').map(a => a.text.trim()).filter(Boolean);
            return {id:book, title, cover, author:author || "", status, updateTime, tags,
                description:doc.querySelector(".info p.content")?.text.split("\\n")[0].trim() || ""};
        } finally { doc.dispose(); }
    }

    // One detail HTML request, without loading the chapter API, for progressive metadata.
    async discoverMetadata(book) {
        let metadata;
        await this.page(book, body => { metadata = this.parseMetadata(body, book); });
        return metadata;
    }

    parseImages(html, expected) {
        const doc = new HtmlDocument(html);
        try {
            const rowClass = this.__cialloRules?.readerRowClass;
            const imageSelector = rowClass ? "#comicContain ." + rowClass + " img, #comicContain img." + rowClass : "#comicContain img";
            const images = doc.querySelectorAll(imageSelector).map(img => this.readerImageUrl(img.attributes["data-src"] || img.attributes["data-original"] || img.attributes.src));
            if (!images.length) throw new Error("爱漫画未提供正文图片");
            const modern = doc.querySelectorAll("#comicContain ." + (rowClass || "comic-page"));
            const key = html.match(/const\s+XOR_KEY\s*=\s*(0x[0-9a-f]+|[0-9]+)/i);
            const shift = html.match(/const\s+SHIFT_VALUE\s*=\s*([0-9]+)/);
            if (modern.length && key && shift) {
                if (Number(key[1]) !== 171 || Number(shift[1]) !== 47) throw new Error("图片编码已更新，请更新书源");
                // Current browser pages exclude retired promotional images still counted
                // by the catalogue's pnum. The complete rendered list is authoritative.
                if (modern.length !== images.length || !html.includes("</ul>")) throw new Error("章节页面不完整");
            } else if (!Number.isInteger(expected) || expected <= 0 || images.length !== expected) {
                throw new Error("爱漫画章节图片不完整：" + images.length + "/" + expected);
            }
            if (images.some(url => !/^https?:\/\/[^/?#\s]+\/[^?#\s]/i.test(url)) || new Set(images).size !== images.length)
                throw new Error("爱漫画章节存在缺页或无效图片");
            return {images};
        } finally { doc.dispose(); }
    }

    search = {load: async (keyword, options, page = 1, resultClass = null) => {
        const route = "/search/" + encodeURIComponent(keyword);
        const path = route + (page > 1 ? "/page/" + page : "");
        let result;
        await this.page(this.baseUrl + path, body => { result = this.parseSearch(body, route, page, resultClass); });
        return result;
    }};

    // The Android search API returns one ordered list. Read only pages advertised
    // by this exact query, in order. The Android coordinator handles title variants.
    async loadSearchPages(keyword, resultClass = null) {
        const first = await this.search.load(keyword, [], 1, resultClass);
        const comics = first.comics.slice();
        let lastPage = first.maxPage;
        for (let page = 2; page <= lastPage; page++) {
            const result = await this.search.load(keyword, [], page, resultClass);
            if (!result.comics.length) throw new Error("爱漫画未返回已公布的搜索分页");
            comics.push(...result.comics);
            lastPage = Math.max(lastPage, result.maxPage);
        }
        return {comics, maxPage: lastPage};
    }

    comic = {
        loadInfo: async (book) => {
            const id = this.bookId(book);
            const url = this.baseUrl + "/" + id + ".html";
            const metadata = await this.discoverMetadata(url);
            const rows = await this.catalog(id), chapters = {};
            // API order preserves announcements and half chapters; IDs are not episode numbers.
            for (const row of rows) if (!row.locked) chapters[this.abs(row.path)] = row.title;
            if (!Object.keys(chapters).length) throw new Error("该作品全部章节需要源站授权");
            return new ComicDetails({...metadata, url, chapters, tags:{
                "作者": metadata.author ? [metadata.author] : [], "状态": metadata.status ? [metadata.status] : [],
                "更新": metadata.updateTime ? [metadata.updateTime] : [], "题材": metadata.tags}});
        },
        loadEp: async (comicId, epId) => {
            const url = this.abs(epId);
            const match = url.match(/^https:\/\/www\.alipaypay\.com\/(\d+)\/(\d+)\.html$/);
            if (!match || match[1] !== this.bookId(comicId)) throw new Error("爱漫画章节与作品不匹配");
            const row = (await this.catalog(match[1])).find(item => this.abs(item.path) === url);
            if (!row) throw new Error("该章节已不在源站目录中");
            if (row.locked) throw new Error("该章节需要源站授权");
            let parsed;
            const html = await this.page(url, body => { parsed = this.parseImages(body, row.pages); });
            return parsed || this.parseImages(html, row.pages);
        },
        // Rewrite previously cached proxy URLs as well as newly parsed pages.
        onImageLoad: (url) => ({url: this.readerImageUrl(url), headers: {"User-Agent": this.headers["User-Agent"], "Accept": "image/jpeg"}}),
        onThumbnailLoad: () => ({headers: {"User-Agent": this.headers["User-Agent"], "Accept": "image/jpeg"}})
    };
}
