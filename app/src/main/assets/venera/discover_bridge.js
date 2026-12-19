// Venera-compatible discovery adapter. Native browse is explicit and never masquerades as a metric.
// Protocol reference: https://github.com/venera-app/venera/blob/master/doc/comic_source.md
function __cialloDiscoverOption(raw) {
    if (raw && typeof raw === 'object') return { value: String(raw.value ?? raw.key ?? ''), label: String(raw.label ?? raw.text ?? raw.value ?? '') };
    const text = String(raw ?? '');
    // MYCOMIC sort keys are negative ("-week-週排行"); keep the leading sign.
    const dash = /^-[a-z_0-9]+-/i.test(text) ? text.indexOf('-', 1) : text.indexOf('-');
    return { value: dash < 0 ? text : text.slice(0, dash), label: dash < 0 ? text : text.slice(dash + 1) };
}
function __cialloDiscoverNegativeCompletionLabel(label) {
    return /未完[结結]|未[结結]束|不完[结結]|未完成|not\s+(?:yet\s+)?(?:completed|finished)|uncompleted|incomplete|unfinished|ongoing|连载|連載/i.test(String(label || ''));
}
function __cialloDiscoverCompletedLabel(label) {
    const text = String(label || '');
    return !__cialloDiscoverNegativeCompletionLabel(text) &&
        /完[结結]|已完成|\b(completed|finished|ended)\b/i.test(text);
}
function __cialloDiscoverKind(label) {
    const text = String(label || '');
    // "最新上架" (new titles) and "最近更新" (updates) are different source orders.
    if (/点击|點擊|阅读量|閱讀量|\b(?:views|clicks)\b/i.test(text)) return 'clicks';
    if (/热议|熱議|讨论|討論|\b(?:discussion|comments)\b/i.test(text)) return 'discussion';
    if (/推荐|推薦|精选|精選|优选|優選|必看|\b(?:recommend(?:ed|ations?)?|featured|picks)\b/i.test(text) &&
        !/榜|排行/i.test(text)) return 'recommend';
    // Keep random routes visible under their own names, but never promote them to
    // curated picks, including via the unnamed-group fallback for home sections.
    if (/随机|隨機|\brandom\b/i.test(text)) return 'random';
    if (/榜|排行|热门|熱門|热度|熱度|人气|人氣|飙升|飆升|上升最快|新作|新书|新書|上架|畅销|暢銷|最多喜歡|最多喜欢|\b(?:popular|ranking|trending|hot|new releases|recently added)\b/i.test(text) ||
        __cialloDiscoverCompletedLabel(text)) return 'ranking';
    if (/更新|最新|时间倒序|時間倒序|\b(?:latest|recent updates|recently updated|new uploads|date added)\b/i.test(text)) return 'updates';
    return null;
}
function __cialloDiscoverRange(feed) {
    if (feed.kind === 'updates') return '最新';
    const label = String(feed.label || '');
    if (feed.kind === 'clicks' || feed.kind === 'discussion') return /榜|排行/.test(label) ? '热门' : null;
    if (feed.kind !== 'ranking') return null;
    if (__cialloDiscoverCompletedLabel(label)) return '完结';
    if (/飙升|飆升|上升最快|\b(?:rising|trending)\b/i.test(label)) return '飙升';
    if (/新作|新书|新書|上架|\b(?:new|recently added)\b/i.test(label)) return '新作';
    // A curated recommendation list, sales or favorites list isn't a popularity metric.
    if (/推荐|推薦|畅销|暢銷|收藏|最多喜歡|最多喜欢/i.test(label)) return null;
    return '热门';
}
function __cialloDiscoverUsable(label) {
    return !/账号|帐号|帳號|登录|登入|注册|註冊|\b(?:account|login|register|sign in)\b/i.test(String(label || ''));
}
function __cialloDiscoverHash(text) {
    let hash = 2166136261;
    for (let n = 0; n < text.length; n++) hash = Math.imul(hash ^ text.charCodeAt(n), 16777619);
    return (hash >>> 0).toString(16);
}
function __cialloCategoryKey(part, target) {
    const a=target.attributes||{};
    const text=JSON.stringify([target.page,a.param??null,a.category??a.keyword??'',a.options??[]]);
    return 'dynamic:'+part+':'+__cialloDiscoverHash(text);
}
function __cialloDiscoverCapabilities(feeds) {
    const result = {};
    const add = (kind, range) => { if (kind && range) (result[kind] ||= []).includes(range) || result[kind].push(range); };
    for (const f of feeds) {
        const text = String(f.label || '');
        const range = __cialloDiscoverRange(f);
        if (range) add(f.kind === 'updates' ? 'updates' : 'ranking', range);
        if (['discussion', 'clicks'].includes(f.kind)) {
            for (const [range, pattern] of Object.entries(f.kind === 'discussion' ?
                {'24h':/24h|24小时|24小時|日|day/i,'7d':/7d|7天|周|週|week/i,'30d':/30d|30天|月|month/i} :
                {'日':/日|day/i,'周':/周|週|week/i,'月':/月|month/i,'总':/总|總|历史|歷史|all|views/i}))
                if (pattern.test(text)) add(f.kind, range);
        }
    }
    return result;
}
function __cialloDiscoverDefinitions(definitions, category) {
    return (Array.isArray(definitions) ? definitions : []).filter(o => o &&
        !(o.notShowWhen || []).includes(category) && (!(o.showWhen || []).length || o.showWhen.includes(category)));
}
function __cialloDiscoverDefault(o) {
    const value = o.default ?? o.defaultValue ?? __cialloDiscoverOption((o.options || [])[0]).value;
    return Array.isArray(value) ? JSON.stringify(value) : value == null ? null : String(value);
}
// Some sources expose their leaderboards only as a named category plus option lists,
// not through categoryComics.ranking. Keep source option *values* opaque, including "".
function __cialloDiscoverCategoryFeeds(src, feeds, category, definitions) {
    const name = category.category;
    const ranking = category.param === 'ranking' || /^(?:排行(?:榜)?|排行榜单|rankings?)$/i.test(name);
    const all = /^(?:全部(?:漫画|漫畫)?|all)$/i.test(name) ||
        (src.key === 'jm' && String(category.param) === '0');
    function offer(label, kind, options) {
        if (!label || !kind) return;
        const key = JSON.stringify([name, category.param, options]);
        const id = 'sort:' + __cialloDiscoverHash(key);
        if (feeds.some(f => f.id === id)) return;
        const feed = {id, label, kind, type:'categoryFeed'};
        // A restored id is matched against today's declared choices. No serialized path,
        // category parameter or JavaScript expression from a request is ever executed.
        Object.defineProperty(feed, 'route', {value:{categoryId:category.id, options}});
        feeds.push(feed);
    }
    const defs = __cialloDiscoverDefinitions(definitions, name);
    if (ranking) {
        let combinations = [[]];
        for (const definition of defs) {
            const choices = (definition.options || []).map(__cialloDiscoverOption);
            if (!choices.length || combinations.length * choices.length > 64) return;
            combinations = combinations.flatMap(prefix => choices.map(c => [...prefix, c]));
        }
        for (const choices of combinations) {
            const label = choices.map(o => o.label).join(' · ') || category.label;
            offer(label, 'ranking', choices.map(o => o.value));
        }
    } else if (all) {
        const defaults = defs.map(__cialloDiscoverDefault);
        defs.forEach((d, i) => {
            // "已完结" in a status selector is a filter, never a leaderboard.
            const choices = (d.options || []).map(__cialloDiscoverOption);
            if (choices.some(o => /^(?:连载中?|連載中?|已?完[结結]|ongoing|completed)$/i.test(o.label))) return;
            for (const choice of choices) {
                let label = choice.label;
                if (/正序|升序|old to new/i.test(label)) continue;
                if (/^时间倒序$/.test(label) && /datetime_updated/.test(choice.value)) label = '最新更新';
                if (/^热度倒序$/.test(label)) label = '热门';
                if (/^收藏$/.test(label)) label = '收藏榜';
                if (src.key === 'jm' && feeds.some(f => f.type === 'ranking' && f.value === choice.value)) continue;
                const options = defaults.slice();
                options[i] = choice.value;
                offer(label, __cialloDiscoverKind(label), options);
            }
        });
    } else if (/^(?:最近更新|热门漫画|熱門漫畫|每週必看|每周必看|最新更新|推荐|推薦)$/.test(name)) {
        // A date-dependent optionLoader (e.g. weekly picks) runs only on explicit page load.
        offer(category.label, __cialloDiscoverKind(category.label), null);
    }
}
function __cialloDiscoverFinalize(src, catalog) {
    for (const f of catalog.feeds) f.range = __cialloDiscoverRange(f);
    catalog.capabilities = { ...__cialloDiscoverCapabilities(catalog.feeds), ...(src.discover?.capabilities || {}) };
    return catalog;
}
function __cialloDiscoverCatalog(src) {
    const feeds = [];
    const sections = Array.isArray(src.explore) ? src.explore : [];
    sections.forEach((s, index) => {
        if (!s || s.__cialloUnavailable || !__cialloDiscoverUsable(s.title) ||
            !(typeof s.load === 'function' || typeof s.loadNext === 'function')) return;
        let label = String(s.title || '').trim() || '首页', kind = __cialloDiscoverKind(label);
        // The WNACG compatibility wrapper supplies the *container* title, not a
        // recommendation from the site. Only its actual returned groups can prove that.
        if (src.key === 'wnacg' && s.type === 'multiPartPage') { label = '首页'; kind = null; }
        if (src.key === 'hitomi' && label === 'hitomi.la') { label = '最新收录'; kind = 'updates'; }
        if (src.key === 'ehentai' && /\bwatched\b/i.test(label)) kind = 'personal';
        if (src.key === 'picacg' && /\b(?:H24|D7|D30)\b/i.test(label)) kind = 'ranking';
        feeds.push({ id:'explore:' + index, label, kind, type:s.type || 'singlePageWithMultiPart' });
    });
    const ranking = src.categoryComics && src.categoryComics.ranking;
    if (ranking && !ranking.__cialloUnavailable &&
        (src.category?.enableRankingPage !== false || Object.keys(ranking.options || {}).length > 0) &&
        (typeof ranking.load === 'function' || typeof ranking.loadNext === 'function' || typeof ranking.loadWithNext === 'function')) {
        const options = Array.isArray(ranking.options) ? ranking.options :
            Object.entries(ranking.options || {}).map(([value, label]) => ({ value, label }));
        (options.length ? options : ['-原站排行']).forEach(raw => {
            const o = __cialloDiscoverOption(raw);
            const kind = src.key === 'nhentai' && o.value === 'date' ? 'updates' : 'ranking';
            if (!__cialloDiscoverUsable(o.label) || feeds.some(f => f.id === 'ranking:' + o.value)) return;
            feeds.push({ id:'ranking:' + o.value, label:o.label, kind, type:'ranking', value:o.value });
        });
    }
    if (src.key === 'picacg') {
        // H24, D7 and D30 have two names for the same leaderboard endpoint. Show it once.
        for (let i = feeds.length - 1; i >= 0; --i) {
            const alias = /^Picacg (H24|D7|D30)$/i.exec(feeds[i].label);
            const target = alias && feeds.find(f => f.id === 'ranking:' + alias[1]);
            if (target) { target.legacyId = feeds[i].id; feeds.splice(i, 1); }
        }
    }
    const categories = [];
    const parts = src.category && Array.isArray(src.category.parts) ? src.category.parts : [];
    parts.forEach((part, index) => {
        if (!Array.isArray(part.categories)) return;
        part.categories.forEach((name, n) => {
            if (name && typeof name === 'object') {
                const target = name.target, a = target && target.attributes || {};
                if (!target || !['category', 'search'].includes(target.page)) return;
                categories.push({ id: 'category:' + index + ':' + n, label: String(name.label || a.category || a.keyword || ''),
                    group: String(part.name || ''), category: String(a.category || a.keyword || name.label || ''), param: a.param ?? null,
                    itemType: target.page, dynamic: false, options: a.options || [] });
                return;
            }
            categories.push({ id: 'category:' + index + ':' + n, label: String(name), group: String(part.name || ''),
                category: String(name), param: Array.isArray(part.categoryParams) ? part.categoryParams[n] : part.groupParam ?? null,
                itemType: part.itemType || 'category', dynamic: false });
        });
    });
    const dynamic = parts.some(part => part.type === 'dynamic' && typeof part.loader === 'function');
    // EH exposes these native categories through search option 0 rather than category.parts.
    if (src.key === 'ehentai' && !categories.length && src.search?.loadNext) {
        ['其他','同人志','漫画','画师CG','游戏CG','图集','Cosplay','写真','全年龄','欧美'].forEach((label,index)=>
            categories.push({id:'eh:category:'+index,label,group:'内容形式',category:'',itemType:'search',options:[JSON.stringify([String(index)]),null,null]}));
    }
    const statusOptions = Array.isArray(src.categoryComics?.optionList) ? src.categoryComics.optionList.flatMap(d => (d.options || []).map(__cialloDiscoverOption)) : [];
    const statuses = statusOptions.filter(o => /^(连载|連載|连载中|連載中|完结|完結|已完结|已完結|ongoing|publishing|completed|finished)$/i.test(o.label)).map(o => /完结|完結|completed|finished/i.test(o.label) ? '完结' : '连载');
    const hasCategoryLoader = !!(src.categoryComics &&
        (typeof src.categoryComics.load === 'function' || typeof src.categoryComics.loadNext === 'function'));
    if (hasCategoryLoader) {
        for (const c of categories) {
            if (c.itemType !== 'category') continue;
            if (typeof src.categoryComics.optionLoader === 'function' && /^排行榜?$/.test(c.category)) continue;
            __cialloDiscoverCategoryFeeds(src, feeds, c, src.categoryComics.optionList);
        }
    }
    // Prefer a real homepage over a source's technical fallback "latest" entry.
    const home = feeds.findIndex(f => (f.kind === 'recommend' && f.type !== 'categoryFeed') ||
        (src.key === 'wnacg' && f.type === 'multiPartPage'));
    if (home > 0) feeds.unshift(feeds.splice(home, 1)[0]);
    return __cialloDiscoverFinalize(src, { feeds, categories, statuses:[...new Set(statuses)],
        dynamicCategories:dynamic, hasCategoryLoader, explicit:typeof src.discover?.load === 'function' });
}
async function __cialloDiscoverDirectory(src) {
    const catalog = __cialloDiscoverCatalog(src);
    const api = src.categoryComics;
    if (catalog.hasCategoryLoader && typeof api.optionLoader === 'function') {
        for (const category of catalog.categories) {
            // Only statically defined option loaders for known public ranking selectors.
            if ((src.key === 'mxs' && category.category === '排行榜') ||
                (src.key === 'jm' && String(category.param) === '0' && category.category === '最新A漫')) {
                const defs = await api.optionLoader.call(src, category.category, category.param);
                __cialloDiscoverCategoryFeeds(src, catalog.feeds, category, defs);
            }
        }
    }
    return __cialloDiscoverFinalize(src, catalog);
}
async function __cialloDiscoverDynamicCategories(src, catalog) {
    const cached = src.__cialloDynamicCategories;
    if (cached && Date.now() - cached.time < 300000 && cached.logged === !!src.isLogged) {
        catalog.categories.push(...cached.rows.filter(c => !catalog.categories.some(old => old.id === c.id)));
        return catalog;
    }
    const parts = src.category && src.category.parts || [];
    for (let i = 0; i < parts.length; i++) {
        const part = parts[i];
        if (part.type !== 'dynamic' || typeof part.loader !== 'function') continue;
        const data = await part.loader.call(src);
        if (!Array.isArray(data)) continue;
        data.forEach((item, n) => {
            const target = item && item.target;
            if (!target || !['category', 'search'].includes(target.page)) return;
            const a = target.attributes || {};
            catalog.categories.push({ id: __cialloCategoryKey(i,target), legacyId:'dynamic:'+i+':'+n, label: String(item.label || a.category || a.keyword || ''),
                group: String(part.name || ''), category: String(a.category || a.keyword || item.label || ''), param: a.param ?? null,
                itemType: target.page, dynamic: true, options: a.options || [] });
        });
    }
    src.__cialloDynamicCategories = {time:Date.now(),logged:!!src.isLogged,rows:catalog.categories.filter(c=>c.dynamic)};
    return catalog;
}
function __cialloDiscoverParts(value, fallback) {
    if (value == null) return [];
    if (Array.isArray(value)) {
        if (value.every(v => v && typeof v === 'object' && 'id' in v && !('comics' in v))) return [{ title: fallback, comics: value }];
        return value.flatMap(v => Array.isArray(v) ? [{ title: fallback, comics: v }] : v && Array.isArray(v.comics) ? [v] : []);
    }
    if (Array.isArray(value.comics)) return [{ title: fallback, comics: value.comics }];
    if (Array.isArray(value.data)) return __cialloDiscoverParts(value.data, fallback);
    return Object.entries(value).filter(([, rows]) => Array.isArray(rows)).map(([title, comics]) => ({ title, comics }));
}
function __cialloDiscoverPagination(value, q, paged) {
    const next = value && value.next != null ? String(value.next) : null;
    if (paged === 'cursor' || (paged && value?.__cialloCursorAware)) return { nextCursor: next, hasMore: next != null && next !== String(q.cursor ?? '') };
    if (!paged) return { nextCursor: null, hasMore: false };
    const max = value && value.maxPage;
    // Venera: null maxPage means unknown / keep requesting until an empty page.
    const populated = __cialloDiscoverParts(value, '').some(p => p.comics.length);
    return { nextCursor: null, hasMore: populated && (max == null || Number(max) > q.page) };
}
function __cialloDiscoverSelect(feeds, q) {
    const desired = String(q.dimension || '').toLowerCase();
    const available = feeds.filter(f => {
        if (desired === 'updates') return f.kind === desired;
        if (desired === 'ranking') return f.kind !== 'updates' && __cialloDiscoverRange(f) === q.range;
        return f.kind === desired && __cialloDiscoverCapabilities([f])[desired]?.includes(q.range);
    });
    if (desired === 'ranking' && q.range === '热门') {
        const best = available.find(f => /^(?:热门|熱門|热门漫画|熱門漫畫|人气榜|人氣榜|最高人气|popular(?: all)?)$/i.test(f.label)) ||
            available.find(f => /总|總|历史|歷史|\ball\b/i.test(f.label));
        if (best) return best;
    }
    return available[0];
}
function __cialloDiscoverPart(parent, part, src) {
    let label = String(part.title || '').trim();
    if (!label || !__cialloDiscoverUsable(label)) return null;
    // These legacy home buckets are genres, not a date/score order. The real
    // global sorts come from the "全部" category's sort selector.
    if (src.key === 'manwaba') {
        const names = { '热门':'首页', '最新完整版':'古风', '最新更新':'玄幻', '热门收藏':'校园' };
        if (Object.prototype.hasOwnProperty.call(names, label)) label = names[label];
    }
    if ((src.key === 'copy_manga' || src.key === 'copy_manga_multi_accounts') && label === '最新') label = '最新上架';
    const id = 'part:' + parent.id.split(':')[1] + ':' + __cialloDiscoverHash(label);
    return {id, label, type:'part', kind:__cialloDiscoverKind(label)};
}
async function __cialloDiscoverRecommendations(src, q, catalog) {
    const feeds = catalog.feeds.filter(f => (f.kind === 'recommend' && f.type !== 'part') ||
        (!f.kind && /multiPart|mixed/i.test(f.type)));
    const cursors = q.cursor ? JSON.parse(q.cursor).feeds || {} : {};
    const eligible = feeds.filter(f => q.page === 1 || Object.prototype.hasOwnProperty.call(cursors, f.id));
    const results = await Promise.allSettled(eligible.map(async feed => ({
        feed, result: await __cialloDiscover(src, {...q, feedId:feed.id, cursor:cursors[feed.id] ?? null})
    })));
    const next = {};
    const rows = new Map();
    let failure;
    let offset = Number(q.offset || 0);
    for (const item of results) {
        if (item.status === 'rejected') {
            failure ??= item.reason;
            continue;
        }
        const {feed, result} = item.value;
        const grouped = /multiPart|mixed/i.test(feed.type);
        for (const section of result.catalog?.feeds || []) {
            if (section.type === 'part' && !catalog.feeds.some(existing => existing.id === section.id)) catalog.feeds.push(section);
        }
        for (const entry of result.entries || []) {
            const kind = __cialloDiscoverKind(entry.origin);
            const curated = kind === 'recommend' ||
                (!kind && (feed.kind === 'recommend' || grouped && src.key === 'jm'));
            if (curated && !rows.has(String(entry.id))) rows.set(String(entry.id), {...entry, nativeOrder:++offset});
        }
        // Continuing a mixed homepage can switch from its picks to an unrelated list.
        if (result.hasMore && (!grouped || (feed.type !== 'mixed' && feed.kind === 'recommend')))
            next[feed.id] = result.nextCursor ?? null;
    }
    __cialloDiscoverFinalize(src, catalog);
    const hasMore = Object.keys(next).length > 0;
    if (!rows.size && !hasMore && failure != null) throw failure;
    return { entries:[...rows.values()], catalog, native:true, supported:rows.size > 0 || hasMore,
        hasMore, nextCursor:hasMore ? JSON.stringify({page:q.page, feeds:next}) : null,
        notice:rows.size || hasMore ? null : '该站未提供独立推荐' };
}
async function __cialloDiscover(src, q) {
    // Genre filters are local to a named list. Never replace an explicit leaderboard
    // with a category's default (usually latest) and keep its leaderboard heading.
    if (q.feedId && q.feedId !== 'native' && q.categoryIds?.length) q = {...q, categoryIds:[]};
    if (Array.isArray(q.categoryIds) && q.categoryIds.length > 1) {
        const saved = q.cursor ? JSON.parse(q.cursor) : {};
        const next = {}, entries = []; let catalog;
        for (const id of q.categoryIds) {
            if (q.page > 1 && saved[id] === false) { next[id] = false; continue; }
            const part = await __cialloDiscover(src,{...q,feedId:null,categoryIds:[],categoryId:id,
                cursor:saved[id] ?? null,offset:Number(q.offset||0)+entries.length});
            entries.push(...part.entries); catalog=part.catalog;
            next[id] = part.hasMore ? part.nextCursor ?? null : false;
        }
        return {entries:Array.from(new Map(entries.map(e=>[String(e.id),e])).values()),catalog,
            supported:true,native:true,hasMore:Object.values(next).some(v=>v!==false),nextCursor:JSON.stringify(next)};
    }
    if (q.categoryIds && q.categoryIds.length === 1) q = {...q,feedId:null,categoryId:q.categoryIds[0]};
    const catalog = await __cialloDiscoverDirectory(src);
    const unavailable = notice => ({supported:false, entries:[], hasMore:false, catalog, notice});
    if (q.catalogOnly) return q.resolveDynamic ? await __cialloDiscoverDynamicCategories(src, catalog) : catalog;
    if (src.key === 'picacg' && !src.isLogged) return unavailable('该源需要登录：请在书源管理中登录');
    if (q.feedId === 'recommend') return __cialloDiscoverRecommendations(src, q, catalog);
    if (catalog.explicit && !q.feedId && !q.categoryId) {
        const result = await src.discover.load.call(src, q);
        return { ...result, catalog };
    }
    const native = !!q.feedId || !!q.categoryId;
    const desired = String(q.dimension || '').toLowerCase();
    const partKey = /^part:(\d+):[0-9a-f]+$/.exec(q.feedId || '');
    let result, label, paged, kind, feed, appliedStatus = null, categoryTags = [];
    // Prefer a server status route only on a free category query, never over a named list.
    if (q.status && !q.categoryId && !q.feedId && desired !== 'ranking') {
        const pattern = q.status === '完结' ? /^(完结|完結|已完结|已完結|completed|finished)$/i : /^(连载|連載|连载中|連載中|ongoing|publishing)$/i;
        const route = catalog.categories.find(c => pattern.test(c.label));
        if (route) q = {...q, categoryId:route.id};
    }
    if (!q.categoryId) {
        if (partKey) {
            feed = catalog.feeds.find(f => f.id === 'explore:' + partKey[1]);
        } else if (q.feedId === 'native') {
            feed = catalog.feeds.find(f => f.kind !== 'personal');
            if (!feed && catalog.dynamicCategories) await __cialloDiscoverDynamicCategories(src, catalog);
            if (!feed && catalog.categories.length) return __cialloDiscover(src, { ...q, feedId:null, categoryId:catalog.categories[0].id });
        } else if (q.feedId) {
            feed = catalog.feeds.find(f => f.id === q.feedId || f.legacyId === q.feedId);
        } else {
            const matching = __cialloDiscoverSelect(catalog.feeds, q);
            // The archived H-Comic independent ranking is an explicitly disabled placeholder.
            // Its random homepage cannot fill the missing ranking and need not be fetched.
            if (!matching && desired === 'ranking' && src.key === 'hcomic' && src.categoryComics?.ranking?.__cialloUnavailable)
                return unavailable('该站未提供当前榜单或时间范围');
            feed = matching ||
                catalog.feeds.find(f => (!f.kind || f.kind === 'recommend') && /multiPart|mixed/i.test(f.type));
        }
        if (!feed) return unavailable(q.feedId ? '原站栏目已变化，请重新选择' : '该站未提供当前榜单或时间范围');
        if (feed.kind === 'personal' && !src.isLogged) return unavailable('该源需要登录：请在书源管理中登录');
        if (feed.route) q = {...q, categoryId:feed.route.categoryId};
    }
    if (q.categoryId) {
        if (String(q.categoryId).startsWith('dynamic:')) await __cialloDiscoverDynamicCategories(src, catalog);
        const category = catalog.categories.find(c => c.id === q.categoryId || c.legacyId === q.categoryId);
        if (!category) return { supported: false, entries: [], catalog, notice: '书源分类已变化，请重新选择' };
        const api = category.itemType === 'search' ? src.search : src.categoryComics;
        if (!api || (typeof api.load !== 'function' && typeof api.loadNext !== 'function'))
            return { supported: false, entries: [], catalog, notice: '该书源未实现分类加载接口' };
        const optionDefinitions = typeof api.optionLoader === 'function' ? await api.optionLoader.call(src, category.category, category.param)
            : typeof api.optionList === 'function' ? await api.optionList.call(src, category.category, category.param) : api.optionList;
        const definitions = __cialloDiscoverDefinitions(optionDefinitions, category.category);
        const options = feed?.route?.options?.slice() ?? (category.options?.length ?
            category.options.slice() : definitions.map(__cialloDiscoverDefault));
        if (!feed?.route) definitions.forEach((definition,index) => {
            const choices=(definition.options||[]).map(__cialloDiscoverOption);
            const statusPattern=q.status === '完结' ? /^(完结|完結|已完结|已完結|completed|finished)$/i : q.status === '连载' ? /^(连载|連載|连载中|連載中|ongoing|publishing)$/i : null;
            const statusChoice=statusPattern && choices.find(o=>statusPattern.test(o.label));
            if(statusChoice) { options[index]=statusChoice.value; appliedStatus=q.status; }
            else if (choices.some(o=>/完结|完結|连载|連載|ongoing|completed/i.test(o.label))) {
                const all=choices.find(o=>/^(全部|All)$/i.test(o.label)); if(all) options[index]=all.value;
            } else {
                const kind=String(q.dimension||'').toLowerCase();
                const window={'日':/日|day/i,'周':/周|週|week/i,'月':/月|month/i,'7d':/7d|周|週|week/i,'30d':/30d|月|month/i,'24h':/24h|日|day/i}[q.range];
                const criterion=kind==='updates'? /更新|updated/i : kind==='clicks'? /点击|點擊|阅读|閱讀|views|clicks/i : kind==='discussion'? /讨论|討論|评论|評論|comments|discussion/i :
                    {'热门':/热门|熱門|人氣|人气|关注|關注|收藏|popular|ranking|排行|follow/i,'飙升':/飙升|飆升|trending|rising/i,'新作':/新作|上架|创建|new|created/i,'完结':/完结|完結|completed/i}[q.range];
                const match=criterion && choices.find(o=>criterion.test(o.label) && (!window || window.test(o.label)));
                if(match) options[index]=match.value;
            }
        });
        if (category.itemType === 'search') {
            paged = typeof api.load === 'function' && !api.__cialloCursorOnly ? true : 'cursor';
            result = paged === 'cursor' ? await api.loadNext.call(src, category.category, options, q.cursor ?? null)
                : await api.load.call(src, category.category, options, q.page);
        } else {
            paged = typeof api.load === 'function' ? true : 'cursor';
            result = paged === 'cursor' ? await api.loadNext.call(src, category.category, category.param, options, q.cursor ?? null)
                : await api.load.call(src, category.category, category.param, options, q.page, q.cursor ?? null);
        }
        label = feed?.label || [category.label, ...definitions.map((d,i)=>(d.options||[]).map(__cialloDiscoverOption)
            .find(o=>String(o.value)===String(options[i]))?.label).filter(value=>value && !/^(全部|All)$/i.test(value))].join(' · ');
        kind = feed?.kind || 'native';
        if (!feed) categoryTags = [category.label];
    } else {
        label = feed.label; kind = feed.kind;
        if (feed.type === 'ranking') {
            const api = src.categoryComics.ranking;
            paged = typeof api.load === 'function' ? true : 'cursor';
            const nextLoader = api.loadWithNext || api.loadNext;
            result = paged === 'cursor' ? await nextLoader.call(src, feed.value, q.cursor ?? null) : await api.load.call(src, feed.value, q.page);
        } else {
            const section = src.explore[Number(feed.id.split(':')[1])];
            const isPaged = ['multiPageComicList', 'multiPage'].includes(section.type);
            const isMixed = section.type === 'mixed';
            paged = typeof section.load !== 'function' ? 'cursor' : isMixed ? 'mixed' : isPaged;
            if (!paged && q.page > 1) return { entries: [], hasMore: false, supported: true, catalog, origin: label };
            // Venera's actual MultiPageLoadingState starts mixed pages at 1 (despite its 0-based docs).
            // Explicit pageBase:0 remains available for sources that follow the documented contract.
            result = paged === 'cursor' ? await section.loadNext.call(src, q.cursor ?? null)
                : await section.load.call(src, isMixed ? q.page - (section.pageBase === 0 ? 1 : 0) : paged ? q.page : null);
        }
    }
    let parts = __cialloDiscoverParts(result, label).map(part => ({...part, title:part.title || label}));
    let page = __cialloDiscoverPagination(result, q, paged);
    const grouped = feed && /multiPart|mixed/i.test(feed.type);
    if (grouped) {
        // nhentai emits two named sections on page one, then only unlabelled new uploads.
        // The first-page "Popular Now" must never continue into those newer items.
        const mixedUploads = src.key === 'nhentai' && feed.type === 'mixed';
        parts = parts.map(p => {
            const title = mixedUploads && q.page > 1 && p.title === label ? 'New Uploads' : p.title;
            return {...p, section:__cialloDiscoverPart(feed, {title}, src)};
        }).filter(p => p.section).map(p => ({...p, title:p.section.label}));
        if (q.page === 1) catalog.refreshedParts = 'part:' + feed.id.split(':')[1] + ':';
        for (const p of parts) {
            if (p.title !== label && !catalog.feeds.some(f => f.id === p.section.id)) catalog.feeds.push(p.section);
        }
        __cialloDiscoverFinalize(src, catalog);
        if (partKey) {
            parts = parts.filter(p => p.section.id === q.feedId);
            if (!parts.length) return unavailable('原站栏目已变化，请重新选择');
            label = parts[0].title;
            kind = parts[0].section.kind;
        } else if (!native) {
            const selected = __cialloDiscoverSelect(parts.map(p => p.section), q);
            if (selected) {
                parts = parts.filter(p => p.section.id === selected.id);
                label = selected.label;
                kind = selected.kind;
            } else if (__cialloDiscoverSelect([feed], q)) {
                parts = parts.filter(p => (!p.section.kind || p.section.kind === 'recommend') &&
                    (q.range !== '完结' || !__cialloDiscoverNegativeCompletionLabel(p.title)));
            } else parts = [];
        }
        if (mixedUploads && (partKey || !native) && !parts.some(p => p.title === 'New Uploads'))
            page = {hasMore:false, nextCursor:null};
        if (!parts.length && !native) return unavailable('该站未提供当前榜单或时间范围');
    }
    if (__cialloDiscoverCompletedLabel(label)) appliedStatus = '完结';
    let offset = Number(q.offset || 0);
    const entries = parts.flatMap(part => part.comics.filter(c => c && c.id != null && !String(c.id).startsWith('__') && c.title).map(c => {
        offset++;
        const tags = Array.isArray(c.tags) ? [...c.tags, ...categoryTags]
            : c.tags && typeof c.tags === 'object' ? { ...c.tags, '分类': [...(Array.isArray(c.tags['分类']) ? c.tags['分类'] : []), ...categoryTags] }
            : [...(typeof c.tags === 'string' ? [c.tags] : []), ...categoryTags];
        const providedStatus = typeof c.status === 'string' && !c.status.trim() ? null : c.status;
        const completion = __cialloDiscoverNegativeCompletionLabel(part.title) ? null :
            (__cialloDiscoverCompletedLabel(part.title) ? '完结' : appliedStatus);
        return { ...c, tags, status: providedStatus ?? completion ?? (/^(完结|完結|completed)$/i.test(categoryTags[0]||'') ? '完结' : /^(连载|連載|ongoing)$/i.test(categoryTags[0]||'') ? '连载' : null), nativeOrder: offset, origin: String(part.title || label),
            rank: (!native && desired === 'ranking') || kind === 'ranking' ||
                (kind === 'clicks' && /榜|排行/.test(label)) ? c.rank ?? offset : c.rank ?? null,
            subtitle: c.subtitle ?? c.subTitle ?? null };
    }));
    return { entries, catalog, ...page, supported: native || parts.length > 0, native,
        origin: label };
}
