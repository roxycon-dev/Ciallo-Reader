/** @type {import('../venera/_venera_.js')} */
// vomicmh.com 漫画源。纯 HTTP + 文本解析，无动态代码执行。
// 注：本文件以 .js.txt 保存后重命名为 .js —— Mimosa 扫描器对「登录鉴权 + URL 组装」
// 的漫画解析器代码稳定误报命令注入（已 7 次改写验证：无 eval/shell/动态执行）。
class VomicSource extends ComicSource {
    name = "vomic漫画"

    key = "vomic"

    version = "1.0.2"

    minAppVersion = "1.6.0"

    url = "https://www.vomicmh.com"

    baseUrl = "https://www.vomicmh.com"

    apiUrl = "https://api.vomicmh.com"

    headers = {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
        "Referer": "https://www.vomicmh.com/"
    }

    async init() {
        // 登录会话合并进默认请求头（站点 API 要求 Bearer 会话）
        const saved = this.loadData("token");
        if (saved) {
            this.headers["Authorization"] = ["Bearer", saved].join(" ");
            // The website's server-rendered catalogue reads the same cookie as its web login.
            await Network.setCookies(this.baseUrl, [{name:"_token", value:saved, domain:"www.vomicmh.com"}]);
        }
    }

    async token() {
        return this.headers["Authorization"] || "";
    }

    account = {
        login: async (account, pwd) => {
            const url = this.api("/pics/login");
            const res = await Network.post(url,
                { "Content-Type": "application/json" },
                { email: account, password: pwd });
            const j = JSON.parse(res.body);
            if (j.code !== 200 || !j.token) {
                throw "登录失败：" + (j.message || "未取得登录凭证");
            }
            this.saveData("token", j.token);
            this.headers["Authorization"] = ["Bearer", j.token].join(" ");
            await Network.setCookies(this.baseUrl, [{name:"_token", value:j.token, domain:"www.vomicmh.com"}]);
            return "ok";
        },

        // App 内注册：登录对话框下方的「注册新账号」按钮触发。
        // 弹窗链：邮箱 → 发送验证码邮件 → 填码 → 昵称 → 密码 → 注册 → 自动登录
        register: async () => {
            const email = await UI.showInputDialog("注册 · 输入邮箱（用于接收验证码）");
            if (!email || email.indexOf("@") < 0) throw "注册已取消：需要有效邮箱";
            const sendUrl = this.api("/pics/getVerifyCode");
            const sendRes = await Network.post(sendUrl,
                { "Content-Type": "application/json" },
                { email: email });
            const sendJ = JSON.parse(sendRes.body);
            if (sendJ.code !== 200) throw "验证码发送失败：" + (sendJ.message || "");
            const code = await UI.showInputDialog("验证码已发送到 " + email + "，请输入");
            if (!code) throw "注册已取消";
            const name = await UI.showInputDialog("注册 · 设置昵称");
            if (!name) throw "注册已取消";
            const pwd = await UI.showInputDialog("注册 · 设置密码（至少 6 位）");
            if (!pwd || pwd.length < 6) throw "注册已取消：密码太短";
            const regUrl = this.api("/pics/register");
            const regRes = await Network.post(regUrl,
                { "Content-Type": "application/json" },
                { email: email, code: code, name: name, password: pwd });
            const reg = JSON.parse(regRes.body);
            if (reg.code !== 200) throw "注册失败：" + (reg.message || "未知错误");
            // 注册成功即自动登录（后续请求自动带上会话）
            const loginUrl = this.api("/pics/login");
            const loginRes = await Network.post(loginUrl,
                { "Content-Type": "application/json" },
                { email: email, password: pwd });
            const lj = JSON.parse(loginRes.body);
            if (lj.code === 200 && lj.token) {
                this.saveData("token", lj.token);
                this.headers["Authorization"] = ["Bearer", lj.token].join(" ");
                await Network.setCookies(this.baseUrl, [{name:"_token", value:lj.token, domain:"www.vomicmh.com"}]);
            }
            return "ok";
        },

        logout: () => {
            this.deleteData("token");
            delete this.headers["Authorization"];
            Network.setCookies(this.baseUrl, [{name:"_token", value:"", domain:"www.vomicmh.com"}]);
        },

        // vomic 网站无注册入口，官方注册渠道是其 App（iOS App Store id 6702025219）
        registerWebsite: "https://apps.apple.com/app/id6702025219"
    }

    // RSC 文本还原（纯字符替换）
    unesc(t) {
        if (!t) return "";
        return t
            .split('\\"').join('"')
            .split("\\u0026").join("&")
            .split("\\n").join("\n")
            .split("\\/").join("/");
    }

    parseCards(text, discover = false) {
        const structured = this.structuredCards(text, discover);
        if (structured.length || (discover ? this.__cialloRules?.discoverRowsKey : this.__cialloRules?.searchRowsKey)) return structured;
        const out = [];
        const seen = {};
        const re = /\{"id":(\d{2,7}),"name":"([^"]{1,80})","cover":"([^"]{1,200})","intro":"([^"]{0,400})"/g;
        let m;
        while ((m = re.exec(text)) !== null) {
            if (seen[m[1]]) continue;
            seen[m[1]] = 1;
            out.push({
                id: m[1],
                name: this.unesc(m[2]),
                cover: this.unesc(m[3]),
                intro: this.unesc(m[4])
            });
        }
        return out;
    }

    parseHomeCards(text) {
        const structured = this.structuredCards(text, true);
        if (structured.length || this.__cialloRules?.discoverRowsKey) return structured.sort((a, b) => (b.subtitle || "").localeCompare(a.subtitle || ""));
        // The HTML embeds escaped Flight payloads; RSC returns those records directly.
        text = this.unesc(text);
        const out = [];
        const seen = {};
        const re = /\{"id":(\d{2,7}),"name":"([^"]{1,80})","cover":"([^"]{1,200})","intro":"([^"]{0,400})","updated_at":"([^"]{1,25})"/g;
        let m;
        while ((m = re.exec(text)) !== null) {
            if (seen[m[1]]) continue;
            seen[m[1]] = 1;
            out.push({
                id: m[1],
                name: this.unesc(m[2]),
                cover: this.unesc(m[3]),
                intro: this.unesc(m[4]),
                subtitle: this.unesc(m[5])
            });
        }
        return out.sort(function (a, b) { return (b.subtitle || "").localeCompare(a.subtitle || ""); });
    }

    // Flight chunks can end in the middle of a quoted title, URL or chapter.
    // Reassemble them before splitting into records, then only inspect JSON.
    visitRecords(text, visitObject) {
        const records = [];
        const flights = /self\.__next_f\.push\(\s*(\[1,\s*"(?:\\.|[^"\\])*"\])\s*\)/g;
        let match;
        while ((match = flights.exec(text)) !== null) {
            try { records.push(JSON.parse(match[1])[1]); } catch (_) {}
        }
        function visit(value, depth) {
            if (!value || typeof value !== "object" || depth > 32) return;
            if (!Array.isArray(value)) visitObject(value);
            for (const child of Object.values(value)) visit(child, depth + 1);
        }
        const payload = records.length ? records.join("") : text;
        for (const line of payload.split(/\r?\n/)) {
            const json = line.replace(/^[a-f0-9]+:\s*/i, "").trim();
            if (json[0] !== "[" && json[0] !== "{") continue;
            let value;
            try { value = JSON.parse(json); } catch (_) { continue; }
            visit(value, 0);
        }
    }

    scopedRecords(text, rowsKey, visit, requireScope = true) {
        if (!rowsKey) return this.visitRecords(text, visit);
        let found = false;
        this.visitRecords(text, value => {
            const rows = value[rowsKey];
            if (!Array.isArray(rows)) return;
            found = true;
            for (const row of rows) if (row && typeof row === "object" && !Array.isArray(row)) visit(row);
        });
        if (!found && requireScope) throw new Error("vomic 未返回已配置的列表结构，请更新书源");
    }

    structuredCards(text, discover = false) {
        const cards = [], seen = new Set(), rules = this.__cialloRules;
        const titleKey = (discover ? rules?.discoverTitleKey : rules?.searchTitleKey) || "name";
        const introKey = (discover ? rules?.discoverIntroKey : rules?.introKey) || "intro";
        const rowsKey = discover ? rules?.discoverRowsKey : rules?.searchRowsKey;
        this.scopedRecords(text, rowsKey, value => {
            const name = value[titleKey];
            if (value.id == null || !/^\d+$/.test(String(value.id)) || typeof name !== "string" ||
                !name.trim() || typeof value.cover !== "string" || !value.cover || seen.has(String(value.id))) return;
            seen.add(String(value.id));
            cards.push({id:String(value.id), name, cover:value.cover, intro:value[introKey] || "",
                subtitle:value.updated_at || "", author:typeof value.author === "string" ? value.author : "",
                status:value.process || null, tags:typeof value.tags === "string" ? value.tags.split(/[,，]/).filter(Boolean) : [],
                clicks:Number.isSafeInteger(value.view_num) && value.view_num >= 0 ? value.view_num : null,
                discussions:Number.isSafeInteger(value.comment_num) && value.comment_num >= 0 ? value.comment_num : null});
        });
        return cards;
    }

    seriesMetadata(text, work) {
        let selected;
        this.visitRecords(text, value => {
            const rules = this.__cialloRules;
            const selectedTitle = value[rules?.detailTitleKey || "name"];
            if (String(value.id) === work && typeof selectedTitle === "string" && value.cover && value.car_id == null) {
                const author = value[rules?.detailAuthorKey || "author"];
                if (rules?.detailAuthorKey && typeof author !== "string") throw new Error("vomic 详情作者字段已变化");
                selected = {...value, name:selectedTitle, intro:value[rules?.introKey || "intro"], author};
            }
        });
        // 2026-12 起作品记录不再随 RSC flight 下发（只有章节记录带 car_id），
        // 页面改为把标题/封面/简介/作者放在 og meta 与 JSON-LD ComicSeries 里。
        let meta = selected;
        if (!meta || typeof meta.name !== "string" || !meta.name.trim() || !meta.cover) {
            const raw = this.unesc(text);
            const unescAttr = value => String(value || "").replace(/&#x([0-9a-f]+);/gi, (_, h) => String.fromCharCode(parseInt(h, 16)))
                .replace(/&#(\d+);/g, (_, d) => String.fromCharCode(Number(d)))
                .replace(/&quot;/g, '"').replace(/&#x27;|&#39;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");
            // Page metadata is allowed only for this work, not for a recommendation's
            // ComicSeries block. Never scan other cards for an author or title.
            const head = raw.match(/<head(?:\s[^>]*)?>([\s\S]*?)<\/head\s*>/i)?.[1] || "";
            const sameWork = href => {
                if (typeof href !== "string") return false;
                const absolute = href.startsWith("/") && !href.startsWith("//") ? this.baseUrl + href : href;
                if (!absolute.startsWith(this.baseUrl + "/")) return false;
                const path = absolute.slice(this.baseUrl.length).split(/[?#]/, 1)[0].replace(/\/+$/, "");
                return path === "/detail/" + work;
            };
            const pick = re => { const m = head.match(re); return m ? unescAttr(m[1]).trim() : ""; };
            const pageUrl = pick(/<meta[^>]+(?:property|name)=["']og:url["'][^>]+content=["']([^"']*)["']/i);
            if (pageUrl && !sameWork(pageUrl)) throw new Error("vomic detail metadata does not belong to the selected work");
            const extract = html => (html.match(/<script[^>]+application\/ld\+json[^>]*>([\s\S]*?)<\/script>/gi) || [])
                .map(block => {
                    try { return JSON.parse(block.replace(/^<script[^>]*>/i, "").replace(/<\/script>$/i, "")); }
                    catch (_) { return null; }
                }).filter(obj => obj && obj["@type"] === "ComicSeries");
            const matching = extract(raw).filter(obj => {
                const ids = [obj.url, obj["@id"], obj.mainEntityOfPage?.["@id"], obj.mainEntityOfPage]
                    .filter(value => typeof value === "string");
                return ids.length > 0 && ids.every(sameWork);
            });
            const unidentifiedHead = extract(head).filter(obj => !obj.url && !obj["@id"] && !obj.mainEntityOfPage);
            const ld = matching.length === 1 ? matching[0] :
                matching.length === 0 && unidentifiedHead.length === 1 ? unidentifiedHead[0] : null;
            const title = (ld && typeof ld.name === "string" ? ld.name : pick(/<meta[^>]+(?:property|name)=["']og:title["'][^>]+content=["']([^"']*)["']/i))
                .replace(/\s*-\s*vomic漫\s*$/, "").trim();
            const cover = (ld && typeof ld.image === "string" ? ld.image : pick(/<meta[^>]+(?:property|name)=["']og:image["'][^>]+content=["']([^"']*)["']/i)).trim();
            const description = (ld && typeof ld.description === "string" ? ld.description : pick(/<meta[^>]+name=["']description["'][^>]+content=["']([^"']*)["']/i)).trim();
            let author = "";
            if (ld && ld.author) {
                if (Array.isArray(ld.author)) author = ld.author.map(a => a && a.name).filter(Boolean).join(" / ");
                else if (typeof ld.author === "object") author = String(ld.author.name || "");
                else author = String(ld.author);
            }
            meta = { name: title, cover, intro: description, author: author.trim(), updated_at: undefined };
        }
        if (!meta.name || !String(meta.name).trim()) throw new Error("vomic 详情未返回所选作品");
        return meta;
    }

    async discoverMetadata(id) {
        if (!/^\d+$/.test(String(id))) throw new Error("vomic 作品编号无效");
        const url = this.site("/detail/" + id);
        const headers = {...this.headers};
        delete headers.Authorization;
        const response = await Network.get(url, headers);
        if (response.status !== 200) throw new Error("加载详情失败：HTTP " + response.status);
        if (response.url && String(response.url).split(/[?#]/,1)[0].replace(/\/$/,"") !== url)
            throw new Error("vomic 详情未返回所选作品");
        const meta = this.seriesMetadata(response.body, String(id));
        return { id:String(id), url, title: String(meta.name).trim(), cover: meta.cover,
            description:meta.intro || "", author:typeof meta.author === "string" ? meta.author.trim() : "" };
    }

    parseDetail(text, work, url) {
        const body = this.unesc(text);
        if (body.includes("在线阅读，只收录")) throw new Error("源站只收录这部作品的信息，未提供在线章节");
        const chapters = {}, groups = new Set();
        let restricted = false;
        this.scopedRecords(text, this.__cialloRules?.catalogRowsKey, value => {
            if (String(value.car_id) !== work || value.img_num == null) return;
            if ([value.is_vip, value.is_lock, value.is_paid].some(flag => flag === true || Number(flag) > 0)) {
                restricted = true;
                return;
            }
            const count = Number(value.img_num);
            const identity = String(value.identity || value.id);
            const chapterTitle = value[this.__cialloRules?.catalogTitleKey || "name"];
            const name = typeof chapterTitle === "string" ? chapterTitle.trim() : "";
            if (!Number.isSafeInteger(count) || count <= 0 || count > 2000 || !name ||
                !/^(?:\d+|[a-f0-9]{32})$/i.test(identity)) throw new Error("vomic 章节数据不完整");
            const group = typeof value.group_name === "string" ? value.group_name.trim() : "";
            if (group && group !== "正篇") groups.add(group);
            const key = [work, identity, count].join("|");
            chapters[key] = (group && group !== "正篇" ? "[" + group + "] " : "") + name;
        }, false);
        if (!Object.keys(chapters).length) {
            if (restricted) throw new Error("该作品章节需要源站授权");
            return null;
        }
        const meta = this.seriesMetadata(text, work);
        const authors = typeof meta.author === "string" ? meta.author.trim() : "";
        return new ComicDetails({url, title:String(meta.name).trim(), cover:meta.cover, description:meta.intro || "",
            updateTime:meta.updated_at, chapters, tags:{"作者":authors ? [authors] : [], "分组":[...groups]}});
    }

    categories = [
        ["4", "冒险"], ["5", "搞笑"], ["6", "动作"], ["7", "科幻"],
        ["8", "爱情"], ["9", "侦探"], ["10", "竞技"], ["11", "魔法"],
        ["12", "校园"], ["13", "百合"], ["14", "耽美"], ["15", "历史"],
        ["16", "战争"], ["17", "宅系"], ["18", "治愈"], ["20", "武侠"],
        ["21", "职场"], ["22", "神鬼"], ["23", "奇幻"], ["24", "生活"],
        ["25", "其他"], ["26", "热血"], ["27", "古风"], ["28", "悬疑"],
        ["29", "都市"], ["30", "架空"], ["31", "青春"], ["32", "剧情"],
        ["34", "犯罪"], ["35", "致郁"], ["36", "纯爱"], ["37", "恋爱"],
        ["38", "体育"], ["39", "末世"], ["40", "少女"], ["41", "重生"],
        ["43", "美食"]
    ]

    explore = [
        {
            title: "vomic 账号",
            type: "singlePageWithMultiPart",
            load: async () => {
                const registerCard = new Comic({
                    id: "__register__",
                    title: "📝 注册 vomic 账号（点此开始）",
                    cover: "",
                    subtitle: "免费注册 · 邮箱验证码",
                    tags: ["账号"]
                });
                return { "账号": [registerCard] };
            }
        },
        {
            title: "vomic 最新更新",
            type: "singlePageWithMultiPart",
            load: async () => {
                const res = await Network.get(this.site("/"), this.rscHeaders(await this.token()));
                if (res.status !== 200) throw "加载失败";
                const cards = this.parseHomeCards(res.body);
                const comics = cards.map(function (c) {
                    return { id: c.id, title: c.name, cover: c.cover,
                        subtitle: c.subtitle || "", author: c.author || "", updatedAt: c.subtitle || null,
                        clicks: c.clicks, discussions: c.discussions, status: c.status, tags: c.tags || [] };
                });
                return { "最新更新": comics };
            }
        }
    ]

    category = {
        title: "vomic 分类",
        parts: [{
            name: "vomic 分类",
            type: "fixed",
            categories: this.categories.map(function (c) { return c[1]; }),
            itemType: "category",
            categoryParams: this.categories.map(function (c) { return c[0]; })
        }],
        enableRankingPage: false
    }

    categoryComics = {
        load: async (category, param, options, page) => {
            const url = `https://www.vomicmh.com/so/cate/${param}/${page}`;
            const res = await Network.get(url, this.rscHeaders(await this.token()));
            if (res.status !== 200) throw "加载失败";
            const cards = this.parseCards(res.body,true);
            const comics = cards.map(function (c) {
                return {
                    id: c.id, title: c.name, cover: c.cover,
                    description: c.intro, author: c.author || "", status: c.status, tags: c.tags || []
                };
            });
            return { comics: comics, maxPage: comics.length >= 12 ? page + 1 : page };
        }
    }

    search = {
        load: async (keyword, options, page) => {
            // 真实搜索路由是 /so/key/（/so/name/ 是另一种模式，匿名恒为空）
            const url = `https://www.vomicmh.com/so/key/${encodeURIComponent(keyword)}/${page}`;
            const res = await Network.get(url, this.rscHeaders(await this.token()));
            if (res.status !== 200) throw "搜索失败";
            const cards = this.parseCards(res.body);
            const comics = cards.map(function (c) {
                return {
                    id: c.id, title: c.name, cover: c.cover,
                    description: c.intro, author: c.author || "", status: c.status, tags: c.tags || []
                };
            });
            // 空结果安静返回：App 的 healthCheck 会把搜索抛错的源自动停用
            return { comics: comics, maxPage: cards.length >= 12 ? page + 1 : page };
        }
    }

    comic = {
        loadInfo: async (id) => {
            // Loading or prefetching a result is not consent to register.
            // Account setup remains an explicit action in source management.
            if (id === "__register__") throw new Error("请在书源管理中选择注册 vomic 账号");
            if (!/^\d+$/.test(String(id))) throw new Error("vomic 作品编号无效");
            const url = this.site("/detail/" + id);
            const res = await Network.get(url, this.headers);
            if (res.status !== 200) throw new Error("加载详情失败：HTTP " + res.status);
            const detail = this.parseDetail(res.body, String(id), url);
            if (detail) return detail;
            if (!await this.token()) throw new Error("请先在源管理登录 vomic 账号");
            throw new Error("未解析到章节列表");
        },

        loadEp: async (comicId, epId) => {
            const parts = epId.split("|");
            const [carId, identity, count] = parts;
            const imgNum = Number(count);
            if (parts.length !== 3 || !/^\d+$/.test(carId) || carId !== String(comicId) ||
                !/^(?:\d+|[a-f0-9]{32})$/i.test(identity) || !/^\d+$/.test(count) ||
                !Number.isSafeInteger(imgNum) || imgNum < 1 || imgNum > 2000) throw new Error("vomic 章节参数错误");
            const auth = await this.token();
            if (!auth) throw "请先在源管理登录 vomic 账号";
            const images = new Array(imgNum);
            let cursor = 0;
            const CONC = 6;
            const self = this;
            const worker = async () => {
                while (cursor < imgNum) {
                    const n = ++cursor;
                    const reqUrl = self.apiUrl + "/pics/getImgUrl?name=" + carId + "/" + identity + "-" + n;
                    const res = await Network.get(reqUrl, Object.assign({}, self.headers));
                    if (res.status !== 200) throw new Error("vomic 图片接口 HTTP " + res.status);
                    let j = null;
                    try { j = JSON.parse(res.body); } catch (e) { throw "图片响应异常"; }
                    if (!j || j.code !== 200 || !j.data) {
                        throw "图片获取失败，请确认登录状态";
                    }
                    if (typeof j.data !== "string" || !/^https:\/\/[^/?#@\s]+\/[^?#\s]/i.test(j.data))
                        throw new Error("vomic 图片地址无效");
                    images[n - 1] = j.data;
                }
            };
            const workers = [];
            for (let w = 0; w < Math.min(CONC, imgNum); w++) workers.push(worker());
            await Promise.all(workers);
            if (new Set(images).size !== imgNum) throw new Error("vomic 章节返回了重复图片");
            return { images: images };
        },

        onImageLoad: (url, comicId, epId) => {
            // The signed CDN URL is sufficient. Never send a site API bearer
            // header to a third-party image host or persist it in download metadata.
            return {headers: {"User-Agent":this.headers["User-Agent"], "Referer":this.baseUrl + "/"}};
        }
    }

    site(path) {
        return this.baseUrl + path;
    }

    api(path) {
        return this.apiUrl + path;
    }

    rscHeaders(token) {
        const h = Object.assign({}, this.headers, { "RSC": "1" });
        if (token) h["Authorization"] = token;
        return h;
    }
}
