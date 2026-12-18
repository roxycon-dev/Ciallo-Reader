// node --test tools/native-manga-flow.test.cjs
// Offline; Python 3 + beautifulsoup4 provide CSS matching for synthetic HTML only.
// No remote scripts, browser profiles, credentials, HTTP client, or production caches.
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {spawnSync} = require('node:child_process');

const read = file => {
    const candidate = path.resolve(__dirname, '..', 'app/src/main', file);
    const fixtureBase = process.env.CIALLO_NATIVE_FIXTURE_BASE;
    const resolved = !fixtureBase || fs.existsSync(candidate)
        ? candidate : path.resolve(fixtureBase, 'app/src/main', file);
    return fs.readFileSync(resolved, 'utf8').replaceAll('\r\n', '\n');
};
const venera = read('assets/venera/_venera_.js');
const models = venera.slice(venera.indexOf('function Comic('), venera.indexOf('class ComicSource '));
const engine = read('java/com/example/source/js/JsSourceEngine.kt');
const fields = engine.slice(engine.indexOf('const __cialloBaseComic = Comic;'), engine.indexOf('// ---- Convert（同步）'));
const responses = read('assets/venera/source_responses.js');
const discover = read('assets/venera/discover_bridge.js');
const acorn = read('assets/js_safety/acorn.js');
const guard = read('assets/js_safety/instrument.js');
const scripts = new Map();
function guarded(key, script) {
    if (!scripts.has(key)) {
        // Run the exact bundled AST instrumentation before evaluating the adapter.
        const instrument = vm.runInNewContext([acorn,guard,'__cialloInstrument'].join('\n'),
            {__cialloTick:() => {}}, {timeout:2500});
        scripts.set(key, instrument(script));
    }
    return scripts.get(key);
}

// Use a real HTML parser; record document order and descendant spans for the
// selectors that are declared in this bundled adapter, not a table of results.
const css = `
import sys, json
from bs4 import BeautifulSoup
args=json.load(sys.stdin)
doc=BeautifulSoup(args["html"], "html.parser")
nodes=[doc]+doc.find_all(True)
index={id(n):i for i,n in enumerate(nodes)}
matches={s:[index[id(t)] for t in doc.select(s)] for s in args["selectors"]}
rows=[dict(text=n.get_text(" ",strip=True),attributes=n.attrs,end=i+len(n.find_all(True)),
           children=[index[id(c)] for c in n.find_all(recursive=False)],
           classNames=n.get("class", []), localName=n.name)
      for i,n in enumerate(nodes)]
print(json.dumps(dict(rows=rows,matches=matches)))
`;
const parsed = new Map();
function documentClass(script, open) {
    const selectors = [...new Set(Array.from(script.matchAll(/querySelector(?:All)?\((["'])(.*?)\1\)/g), m => m[2]))];
    return class HtmlDocument {
        constructor(html) {
            const input = JSON.stringify({selectors,html});
            if (!parsed.has(input)) {
                const r = spawnSync(process.env.PYTHON || (process.platform === 'win32' ? 'python' : 'python3'),
                    ['-X','utf8','-c',css], {input,encoding:'utf8',windowsHide:true});
                assert.equal(r.status,0,String(r.error || r.stderr));
                parsed.set(input,JSON.parse(r.stdout));
            }
            const {rows,matches} = parsed.get(input);
            const element = i => ({...rows[i],
                get children() { return rows[i].children.map(element); },
                querySelectorAll(q) {
                    assert.ok(matches[q], 'Unknown fixture selector: ' + q);
                    return matches[q].filter(j => i < j && j <= this.end).map(element);
                },
                querySelector(q) { return this.querySelectorAll(q)[0] || null; }
            });
            Object.assign(this,element(0));
            open.add(this);
        }
        dispose() { assert.ok(open.delete(this)); }
    };
}

function adapter(key, route) {
    const script = read('assets/js_extra/' + key + '.js');
    const name = script.match(/class (\w+) extends ComicSource/)[1];
    const open = new Set(), store = new Map(), calls = [];
    const get = async (url, headers = {}) => {
        assert.ok(!headers.Cookie && !headers.Authorization,'anonymous fixture expected');
        const parsed = new URL(url);
        calls.push(parsed);
        const result = await route(parsed,headers);
        assert.notEqual(result, undefined, 'Unexpected route ' + parsed);
        return typeof result === 'string' ? {body:result,status:200,url} : {...result,url:result.url || url};
    };
    class ComicSource {
        loadData(k) { return store.get(k) ?? null; }
        saveData(k,v) { store.set(k,JSON.parse(JSON.stringify(v))); }
    }
    const sandbox = {
        ComicSource, HtmlDocument:documentClass(script,open), __cialloTick:() => {},
        Network:{get, getCookies:async () => []},
        sendMessage:async r => {
            assert.equal(r.method,'http');
            assert.equal(r.http_method,'GET');
            return get(r.url,r.headers);
        },
        Convert:{
            encodeUtf8:v => Buffer.from(v,'utf8'), decodeUtf8:v => Buffer.from(v).toString('utf8'),
            encodeBase64:v => Buffer.from(v).toString('base64'), decodeBase64:v => Buffer.from(v,'base64')
        }
    };
    const fixture = vm.runInNewContext(
        [models, fields, responses, discover, guarded(key,script), 'const src=new '+name+'();',
            '({src, rows:v=>CialloSourceResponse.chapters(v), catalog:()=>__cialloDiscoverCatalog(src),' +
            'browse:q=>__cialloDiscover(src,q)})'].join('\n'),sandbox,{timeout:2000});
    return {...fixture, calls, clean:() => assert.equal(open.size,0,'all host DOMs released')};
}
const plain = v => JSON.parse(JSON.stringify(v));
const json = data => JSON.stringify({code:200,data});
const mccms = html => '<script>var Mcpath={};</script>' + html;
const imageA = 'https://pages.example/a.png', imageB = 'https://pages.example/b.png';

async function openWork(f, keyword, expectedId, title = '纸船') {
    const src = f.src;
    const result = await src.search.load.call(src,keyword,[],1);
    assert.equal(result.comics.length,1);
    const book = result.comics[0];
    assert.equal(book.id,expectedId);
    assert.equal(book.title,title);
    const detail = await src.comic.loadInfo.call(src,book.id);
    assert.equal(detail.title,title);
    const chapters = plain(f.rows(detail.chapters));
    assert.equal(chapters.length,1,'only free chapters belonging to selected work');
    f.clean();
    return {book,detail,chapter:chapters[0]};
}

async function readPages(f, work, expected = [imageA,imageB]) {
    const src = f.src, id = work.book.id, ep = work.chapter.id;
    const {images} = await src.comic.loadEp.call(src,id,ep);
    assert.deepEqual(plain(images),expected);
    for (const url of images) {
        const config = src.comic.onImageLoad.call(src,url,id,ep);
        assert.equal(config.url || url,url);
        assert.ok(config.headers['User-Agent']);
        assert.ok(!config.headers.Authorization && !config.headers.Cookie);
    }
    f.clean();
}

test('aimanhua: canonical work, lazy cover, free chapter and exact page order across adapter restart', async () => {
    const route = url => {
        if (url.pathname.startsWith('/search/')) return mccms(`<h1>搜索结果</h1><div class="bookList_3">
            <div class="item"><p class="title"><a href="/promo">other</a></p></div>
            <div class="item"><p class="title"><a href="https://mh.iqtao.cn/42.html">纸船</a></p>
            <img class="cover" data-src="/cover.png" src="data:image/png"></div></div>`);
        if (url.pathname === '/42.html') return mccms('<h1 class="name_mh">纸船</h1>');
        if (url.pathname.endsWith('/api/comic/chapter')) return JSON.stringify({code:1,data:[
            {link:'/42/7.html',name:'第一话',pnum:2},{link:'/42/8.html',name:'授权',pnum:4,vip:1}]});
        if (url.pathname === '/42/7.html') return mccms(`<ul id="comicContain"><li><img data-src="${imageA}"></li><li><img src="${imageB}"></li></ul>`);
    };
    const f = adapter('aimanhua',route);
    const work = await openWork(f,'纸船','https://www.alipaypay.com/42.html');
    assert.equal(work.book.cover,'https://www.alipaypay.com/cover.png');
    await readPages(f,work);
    await readPages(adapter('aimanhua',route),work);
    const before = f.calls.length;
    await assert.rejects(f.src.comic.loadEp(work.book.id,'/43/7.html'),/不匹配/);
    await assert.rejects(f.src.comic.loadEp(work.book.id,'/42/8.html'),/授权/);
    assert.equal(f.calls.length,before);
    assert.throws(() => f.src.parseImages('<ul id="comicContain"><img></ul>',1),/无效/);
    f.clean();
});

test('aimanhua: five source rows in order, no keyword-matching recommendations, safe pages and distinct empty/error states', async () => {
    const names = ['異文題目', '纸船', '无别名甲', '作者未公开', '第五部'];
    const cards = names.map((title, i) => '<article class="comic-card"><h3><a href="/'+(40+i)+'.html">'+title+'</a></h3></article>');
    const rec = '<aside><div class="shelf-grid"><article class="comic-card"><h3><a href="/99.html">纸船 推荐</a></h3></article></div></aside>';
    const legacyRows = names.map((title, i) => '<div class="item"><p class="title"><a href="/'+(40+i)+'.html">'+title+'</a></p></div>');
    const shelf = (cards, extra = '', heading = '搜索结果') => mccms('<main class="shelf-main"><h1>'+heading+'</h1>'+
        '<div class="shelf-grid">'+cards+'</div>'+extra+rec+'</main>');
    const f = adapter('aimanhua', url => {
        switch (decodeURIComponent(url.pathname)) {
            case '/search/纸船': return shelf(cards.join(''),
                '<nav class="shelf-pagination"><a href="/search/纸船/page/2">2</a>'+
                '<a href="/search/别的/page/5">5</a><a href="https://external.invalid/search/纸船/page/9">广告</a></nav>');
            case '/search/纸船/page/2': return shelf('<article class="comic-card"><h3><a href="/55.html">第2页结果</a></h3></article>');
            case '/search/旧版': return mccms('<section class="search-results"><h1>搜索结果</h1><div class="bookList_3">'+
                legacyRows.join('')+'</div></section><aside><div class="bookList_3">'+legacyRows[1]+'</div></aside>');
            case '/search/空': return shelf(rec, '<p class="empty-results">没有找到匹配的漫画。</p>');
            case '/search/空壳': return shelf('');
            case '/search/首页': return shelf(cards.join(''), '', '首页');
            case '/search/旧首页': return mccms('<h1>首页</h1><div class="bookList_3">'+legacyRows[1]+'</div>');
            case '/search/重定向': return {url:'https://mh.iqtao.cn/', status:200, body:shelf(cards.join(''))};
            case '/search/外站': return {url:'https://external.invalid'+url.pathname, status:200, body:shelf(cards.join(''))};
        }
    });
    const first = await f.src.search.load('纸船', [], 1);
    assert.deepEqual(plain(first.comics.map(x=>x.title)), names);
    assert.equal(first.maxPage, 2);
    assert.deepEqual(plain((await f.src.loadSearchPages('纸船')).comics.map(x=>x.title)), [...names,'第2页结果']);
    assert.deepEqual(plain((await f.src.loadSearchPages('旧版')).comics.map(x=>x.title)), names);
    assert.deepEqual(plain((await f.src.loadSearchPages('空')).comics), []);
    for (const word of ['空壳','首页','旧首页','重定向','外站']) await assert.rejects(f.src.loadSearchPages(word), /本次搜索/);
    assert.ok(!f.calls.some(url => /page\/(5|9)$/.test(url.pathname)));
    f.clean();
});

test('aimanhua: shelf search, editorial, native rankings and dynamic genres use the same canonical IDs', async () => {
    const card = '<article class="comic-card"><a class="card-image"><img src="/cover.png"></a>' +
        '<h3><a href="https://mh.iqtao.cn/42.html?ref=home">纸船</a></h3><p class="byline">作者甲</p></article>';
    const shelf = (heading,body) => mccms('<main class="shelf-main"><h1>'+heading+'</h1>' +
        '<nav class="genre-filter"><a href="/category/tags/%E9%83%BD%E5%B8%82">都市</a>' +
        '<a href="/category/tags/都市">都市</a><a href="/category/tags/悬疑">不匹配</a>' +
        '<a href="/category/tags/%2F">异常</a><a href="https://example.invalid/category/tags/未来">未来</a></nav>' +
        '<div class="shelf-grid">'+body+'</div><p class="empty-results" hidden>没有找到匹配的漫画。</p>' +
        '<a href="/category/tags/都市/page/2">2</a><a href="/category/tags/历史/page/9">9</a></main>');
    const route = url => {
        const path = decodeURIComponent(url.pathname);
        if (path === '/search/未录入') return shelf('搜索结果','');
        const title = {'/search/纸船':'搜索结果','/category':'漫画大全','/category/tags/都市':'都市',
            '/category/tags/都市/page/2':'都市','/custom/update':'更新榜','/custom/hot':'人气榜','/custom/week':'周读榜'}[path];
        if (title) return shelf(title,path.startsWith("/search/") ? card : card + card);
        if (path === '/') return mccms('<section class="spot"><div class="slides"><a class="feature" href="/42.html">' +
            '<div class="feature-caption"><span class="kicker">编辑推荐</span><h2>纸船</h2></div></a>' +
            '<a class="feature" href="/41.html"><span class="kicker">广告</span></a></div></section>');
        if (path === '/42.html') return mccms('<main data-comic-id="42"><div class="work-intro"><h1>纸船</h1>' +
            '<p class="credits">作者甲<span>连载中</span><time>2026-12-14</time></p><div class="synopsis">简介</div></div></main>');
        if (path === '/index.php/api/comic/chapter') return JSON.stringify({code:1,data:[{link:'/42/1.html',name:'第一话',pnum:2}]});
        if (path === '/42/1.html') return mccms('<ul id="comicContain"><li><img src="'+imageA+'"></li><li><img src="'+imageB+'"></li></ul>');
    };
    const f = adapter('aimanhua',route);
    const work = await openWork(f,'纸船','https://www.alipaypay.com/42.html');
    assert.deepEqual(plain(work.detail.tags['作者']),['作者甲']);
    await readPages(f,work);
    assert.equal((await f.src.search.load('未录入',[],1)).comics.length,0);
    const catalog = await f.browse({catalogOnly:true,resolveDynamic:true});
    assert.deepEqual(plain(catalog.categories.map(row=>row.label)),['全部','都市']);
    assert.deepEqual(plain(catalog.feeds.map(row=>row.label)).sort(),['最新更新','编辑推荐','人气榜','周读榜'].sort());
    const base = {dimension:'updates',range:'最新',page:1};
    for (const feed of catalog.feeds) {
        const result = await f.browse({...base,feedId:feed.id});
        assert.deepEqual(plain(result.entries.map(row=>row.id)),[work.book.id]);
    }
    const byTag = {...base,categoryId:catalog.categories[1].id};
    assert.equal((await f.browse(byTag)).hasMore,true);
    assert.equal((await f.browse({...byTag,page:2})).hasMore,false);
    assert.throws(()=>f.src.parseSearch(shelf('都市',card)),/本次搜索/);
    assert.throws(()=>f.src.parseSearch(shelf('搜索结果','<article class="comic-card">异常</article>')),/搜索列表/);
    assert.throws(()=>f.src.parseMetadata('<main data-comic-id="7"><h1 class="name_mh">纸船</h1></main>',work.book.id),/其他作品/);
    f.clean();
});

const ruleMangaCard = (id, title, classes = '') =>
    '<article class="comic-card '+classes+'"><h3><a href="/'+id+'.html">'+title+'</a></h3></article>';
const ruleSearchPage = (content, heading = '搜索结果') =>
    mccms('<main class="shelf-main"><h1>'+heading+'</h1>'+content+'</main>');
const ruleEmpty = '<p class="empty-results" hidden>没有找到匹配的漫画。</p>';

test('aimanhua: a changed signed class restores exactly the five source results, not nested or sibling promotions', async () => {
    const sourceIds = [12,53,71,123,45];
    const actual = sourceIds.map((id,i) => ruleMangaCard(id,'真实作品'+i)).join('');
    const sibling = '<section class="search-suggestions">'+ruleMangaCard(91,'侧栏推荐')+'</section>';
    const nested = '<aside class="recommendations">'+ruleMangaCard(99,'内嵌推荐')+'</aside>';
    const hidden = ruleMangaCard(97,'不应显示','promo');
    const legacyPromotion = '<aside class="bookList_3"><div class="item"><p class="title"><a href="/89.html">兜底推荐</a></p></div></aside>';
    const html = ruleSearchPage(sibling+'<div class="search-results-grid">'+actual+nested+hidden+'</div>'+ruleEmpty)+legacyPromotion;
    const f = adapter('aimanhua', url => {
        assert.ok(new Set(['www.alipaypay.com','mh.iqtao.cn']).has(url.host));
        assert.ok(['/search/步天歌','/search/Bu Tian Ge','/search/Chasing the Sky'].includes(decodeURIComponent(url.pathname)));
        return html;
    });
    assert.throws(() => f.src.parseSearch(html), /搜索列表/);
    for (const keyword of ['步天歌','Bu Tian Ge','Chasing the Sky']) {
        const result = await f.src.loadSearchPages(keyword,'search-results-grid');
        assert.deepEqual(plain(result.comics.map(card => card.id)),
            sourceIds.map(id=>'https://www.alipaypay.com/'+id+'.html'));
    }
    assert.equal(f.calls.length,3);
    f.clean();
});

test('aimanhua: official rule remains on every same-query page and retains reported aliases', async () => {
    const key = '搜好看的';
    const route = '/search/'+encodeURIComponent(key);
    const alternate = '副标题';
    const f = adapter('aimanhua', url => {
        const first = url.pathname === route;
        assert.ok(first || url.pathname === route+'/page/2');
        const cards = first ? ruleMangaCard(6,'第一条').replace('href="/6.html"', 'href="/6.html" data-alias="'+alternate+'"')
            : ruleMangaCard(8,'第二条')+ruleMangaCard(5,'第三条');
        return ruleSearchPage('<div class="search-results-grid">'+cards+'</div>'+ruleEmpty+
            (first ? '<nav class="shelf-pagination"><a href="'+route+'/page/2">2</a>'+
                '<a href="/search/unrelated/page/88">88</a></nav>' : ''), '搜索结果：'+key);
    });
    const got = await f.src.loadSearchPages(key,'search-results-grid');
    assert.deepEqual(plain(got.comics.map(card => card.title)), ['第一条','第二条','第三条']);
    assert.deepEqual(plain(got.comics[0].alternateTitles), [alternate]);
    assert.equal(got.maxPage,2);
    assert.equal(f.calls.length,2);
    f.clean();
});

test('aimanhua: stale rule retains both bundled layouts, verified empty stays empty', () => {
    const f = adapter('aimanhua', () => { throw Error('No network expected'); });
    const legacy = mccms('<main><h1>搜索结果</h1><div class="bookList_3"><div class="item"><p class="title"><a href="/11.html">旧模板</a></p></div></div></main>');
    const modern = ruleSearchPage('<div class="shelf-grid">'+ruleMangaCard(12,'默认模板')+'</div>'+ruleEmpty);
    assert.equal(f.src.parseSearch(legacy, '', 1,'search-results-v99').comics[0].title,'旧模板');
    assert.equal(f.src.parseSearch(modern, '', 1,'search-results-v99').comics[0].title,'默认模板');
    assert.equal(f.src.parseSearch(modern, '', 1,'shelf-grid').comics[0].title,'默认模板');
    const empty = ruleSearchPage('<div class="search-results-grid"></div>'+ruleEmpty+
        '<aside class="recommendations">'+ruleMangaCard(21,'不应填充空结果')+'</aside>');
    assert.equal(f.src.parseSearch(empty, '', 1,'search-results-grid').comics.length,0);
    f.clean();
});

test('aimanhua: search heading, uniqueness, visibility, and route-specific semantics are enforced', () => {
    const f = adapter('aimanhua', () => { throw Error('No network expected'); });
    const child = ruleMangaCard(76,'不要误用此区域');
    const result = '<section class="search-results-grid">'+child+'</section>';
    const normal = ruleSearchPage(result+ruleEmpty);
    assert.throws(() => f.src.parseSearch(ruleSearchPage(result,'漫画首页'),'',1,'search-results-grid'), /本次搜索列表/);
    assert.throws(() => f.src.parseSearch(ruleSearchPage(result+result),'',1,'search-results-grid'), /重复的搜索区域/);
    assert.throws(() => f.src.parseSearch(ruleSearchPage(result)+normal,'',1,'search-results-grid'), /重复的搜索区域/);
    assert.throws(() => f.src.parseSearch(ruleSearchPage(result.replace('class=', 'hidden class=')),'',1,'search-results-grid'), /搜索结果区域/);
    assert.throws(() => f.src.parseSearch(ruleSearchPage(result.replace('search-results-grid','search-results-grid related')),'',1,'search-results-grid'), /搜索结果区域/);
    assert.throws(() => f.src.parseSearch(ruleSearchPage('<aside>'+result+'</aside>'),'',1,'search-results-grid'), /搜索列表/);
    assert.throws(() => f.src.parseList(normal,'/category',1,'search-results-grid'), /栏目列表/);
    for (const bad of ['.search-results-grid','search-results-grid, .shelf-grid','search-results-recommended','search-results-ads','search-results-hot','search-results-featured','search-results-grid ',null]) {
        const candidate = normal.replace('search-results-grid', bad == null ? 'search-results-grid' : bad);
        assert.throws(() => f.src.parseSearch(candidate,'',1,bad), /搜索列表/);
    }
    f.clean();
});

test('aimanhua: an ambiguous row never substitutes a recommendation, and wrong-origin links fail', () => {
    const f = adapter('aimanhua', () => { throw Error('No network expected'); });
    const ambiguous = '<article class="comic-card"><h3><a href="/76.html">结果</a></h3>' +
        '<aside><h3><a href="/91.html">不是结果</a></h3></aside></article>';
    const broken = '<article class="comic-card"><h3><a href="https://outside.invalid/1.html">无效</a></h3></article>';
    const html = flag => ruleSearchPage('<div class="search-results-grid">'+flag+'</div>'+ruleEmpty);
    assert.throws(() => f.src.parseSearch(html(ambiguous),'',1,'search-results-grid'), /不明确/);
    assert.throws(() => f.src.parseSearch(html(broken),'',1,'search-results-grid'), /无效的搜索条目/);
    f.clean();
});

test('nineteen: category URL fields override shuffled labels and malformed lists are not empty hits', async () => {
    const f = adapter('nineteen',url => {
        if (url.pathname === '/category/') return mccms('<div class="sort-class-container">' +
            '<a href="https://www.sxchex.com/category/city/4/">地区甲</a>' +
            '<a href="/category/tags/9">标签甲</a><a href="/category/list/4">类型甲</a>' +
            '<a href="/category/city/4">重复</a><a href="https://outside.invalid/category/tags/7">外部</a></div>');
        if (url.pathname === '/category/tags/9/order/addtime/page/1') return mccms('<li class="comic-item">' +
            '<a href="/comic/42"><p class="title">纸船</p></a></li>');
    });
    const catalog = await f.browse({catalogOnly:true,resolveDynamic:true});
    assert.deepEqual(plain(catalog.categories.map(row=>row.label)),['类型甲','标签甲','地区甲']);
    const result = await f.browse({categoryId:catalog.categories[1].id,dimension:'updates',range:'最新',page:1});
    assert.equal(result.entries[0].title,'纸船');
    assert.equal(f.src.parseCards('<p class="no-result">暂无作品</p>',1).comics.length,0);
    assert.throws(()=>f.src.parseCards('<p>服务暂时不可用</p>',1),/有效列表/);
    assert.throws(()=>f.src.parseCards('<li class="comic-item">异常</li>',1),/有效列表/);
    f.clean();
});

test('pufei: source tag and list routes dispatch the correct numeric filters; broken JSONP is not zero', async () => {
    const f = adapter('pufei',url => {
        if (url.pathname === '/category') return '<a href="https://www.pufeimh.com/category/list/8/">热血</a>' +
            '<a href="/category/tags/9">幻想</a><a href="/category/tags/9/">重复</a><a href="https://outside.invalid/category/list/1">伪造</a>';
        const title = url.searchParams.get('type[cid]') === '8' ? '纸船' : url.searchParams.get('type[tags]') === '9' ? '山海' : '';
        assert.ok(title);
        return 'pufei('+JSON.stringify({code:1,data:[{url:'/comic/42',name:title,chapter_nums:1}]})+');';
    });
    const catalog = await f.browse({catalogOnly:true,resolveDynamic:true});
    assert.deepEqual(plain(catalog.categories.map(row=>row.label)),['热血','幻想']);
    for(const [index,tag] of catalog.categories.entries()){
        const page=await f.browse({categoryId:tag.id,dimension:'updates',range:'最新',page:1});
        assert.equal(page.entries[0].title,['纸船','山海'][index]);
    }
    for (const bad of ['pufei({"code":1,"data":[]}', '{"code":1,"data":[{}]}', '{"code":0,"data":[]}']) {
        const malformed = adapter('pufei', () => bad);
        await assert.rejects(malformed.src.discoverRows(1),/列表/);
    }
    f.clean();
});

test('nineteen: template compatibility, free-only catalogue, missing index and wrong entry rejection', async () => {
    const route = url => {
        if (url.pathname === '/search') return mccms(`<li class="comic-item"><a href="https://www.sxchex.com/comic/42"><p class="title">纸船</p></a></li>`);
        if (url.pathname === '/comic/42') return mccms('<div class="comic-detail"><h1 class="name">纸船</h1></div>');
        if (url.pathname === '/api/comic/chapter') return JSON.stringify({code:1,data:[
            {link:'/chapter/7',name:'第一话'},{link:'/chapter/8',name:'第二话',price:2}]});
        if (url.pathname === '/chapter/7') return mccms(`<ul class="comic-list">
            <li class="comic-page" data-index="0"><img data-original="${imageA}"></li>
            <li class="comic-page" data-index="1"><img data-src="${imageB}"></li></ul>`);
        if (url.pathname === '/category/') return mccms('<div class="cate-col"><a href="/category/city/13">地区甲</a></div>');
    };
    const f = adapter('nineteen',route);
    const work = await openWork(f,'纸船','https://m.sxchex.com/comic/42');
    await readPages(f,work);
    await readPages(adapter('nineteen',route),work);
    const before = f.calls.length;
    await assert.rejects(f.src.comic.loadEp(work.book.id,'/chapter/8'),/购买/);
    await assert.rejects(f.src.comic.loadEp(work.book.id,'/chapter/9'),/目录/);
    assert.equal(f.calls.length,before);
    const good = route(new URL('https://m.sxchex.com/chapter/7'));
    assert.throws(() => f.src.parseImages(good.replace('index="1"','index="2"'),'42','/chapter/7'),/缺页/);
    assert.equal((await f.src.nativeCategories('地区'))[0].label,'地区甲');
    f.clean();
});

test('bilimanga: direct chapter links stay in the selected work and the host DOM is disposed', async () => {
    const route = url => {
        if (url.pathname.startsWith('/search/')) return `<a class="book-layout" href="/detail/42.html"><img alt="纸船"></a>
            <a class="book-layout" href="https://outside.invalid/detail/13.html"><img alt="广告"></a>`;
        if (url.pathname === '/detail/42.html') return '<h1 class="book-title">纸船</h1>';
        if (url.pathname === '/read/42/catalog') return `<a class="chapter-li-a" href="/read/13/11.html">其他作品</a>
            <a class="chapter-li-a" href="javascript:cid(1)">未开放</a>
            <a class="chapter-li-a" href="/read/42/7.html">第１话</a>`;
        if (url.pathname === '/read/42/7.html') return `<img class="imagecontent" data-src="${imageA}">
            <img class="imagecontent" src="${imageB}">`;
    };
    const f = adapter('bilimanga',route);
    const work = await openWork(f,'纸船','https://www.bilimanga.net/detail/42.html');
    assert.equal(work.chapter.title,'第1话');
    await readPages(f,work);
    await readPages(adapter('bilimanga',route),work);
    const before = f.calls.length;
    for (const ep of ['/read/13/11.html', 'https://outside.invalid/read/42/7.html', '/read/42/7.html#next'])
        await assert.rejects(f.src.comic.loadEp(work.book.id,ep),/不匹配/);
    assert.equal(f.calls.length,before);
});

test('pufei: one click feed, no duplicate/zero-chapter cards, complete page list and warm-cache read', async () => {
    const route = url => {
        if (url.pathname === '/index.php/api/data/comic') {
            assert.equal(url.searchParams.get('type[order]'),'hits');
            const row = {name:'纸船', url:'/comic/test',chapter_nums:1, chapter_url:'/chapter/42-7.html',
                author:'A',source_url:'https://goda.mh.com/manga/test',hits:37};
            return 'pufei(' + JSON.stringify({code:1,data:[row,{...row,url:'https://m.pufeimh.com/comic/test'},
                {...row,url:'/comic/removed',chapter_nums:0},{...row,url:'https://outside.invalid/comic/test'}]}) + ')';
        }
        if (url.pathname === '/manga/test') return '<div id="mangachapters" data-mid="42"></div>';
        if (url.pathname.endsWith('/manga/get')) {
            assert.equal(url.searchParams.get('mode'),'all');
            return JSON.stringify({status:true,data:{title:'纸船',chapters:[{id:7,attributes:{title:'第一话'}}]}});
        }
        if (url.pathname.endsWith('/chapter/getinfo')) {
            assert.equal(url.searchParams.get('m'),'42');
            assert.equal(url.searchParams.get('c'),'7');
            return JSON.stringify({status:true,data:{info:{images:{line:2,images:[{url:'/a.png'},{url:'/b.png'}]}}}});
        }
    };
    const f = adapter('pufei',route);
    // Use an ASCII initial to keep GBK entirely out of this transport fixture.
    f.src.initial = () => 'Z';
    assert.deepEqual(plain(f.catalog().feeds.map(v => v.label)),['点击总榜']);
    const top = await f.src.explore[0].load(1);
    assert.equal(top.comics.length,1);
    assert.equal(top.comics[0].clicks,37);
    const work = await openWork(f,'纸船','https://www.pufeimh.com/comic/test');
    const images = ['https://c-nd2-1.6wm.top/a.png','https://c-nd2-1.6wm.top/b.png'];
    await readPages(f,work,images);
    const calls = f.calls.length;
    await readPages(f,work,images);
    assert.equal(f.calls.length,calls);
    await readPages(adapter('pufei',route),work,images);
});

test('xipi: encoded search ID, numeric detail identity, paged catalogue and two synthetic pages', async () => {
    const mid = 'bTo0Mg', hid = n => Buffer.from('m:42-c:'+n).toString('base64url') + '-fixture';
    const route = url => {
        if (url.pathname === '/v1/search') return json({total_pages:1,data:[
            {id:mid+'-paper-boat',title:'纸船',vertical_image_url:'/cover.png',authors:[{name:'A'}],views:37}]});
        if (url.pathname === '/v1/manga') return json({id:42,title:'纸船',authors:[{name:'A'}]});
        if (url.pathname === '/v1/manga/chapters') {
            const page = Number(url.searchParams.get('page'));
            return json({page,total_pages:2,total:2,items:page===1
                ? [{hid:hid(8),title:'第二话',is_locked:1}] : [{hid:hid(7),title:'第一话'}]});
        }
        if (url.pathname === '/v2/chapter') return json({manga_id:42,chapter_id:7,chapter_title:'第一话',
            // Synthetic "/i/fixture/{a,b}.webp" entries in the existing adapter wire format.
            sid:1,order_id:77,line:9,images:'qM97IrG39qwjQ3wXD0QnAVxqPf4sDiJmwTRnOz3K2kpL0kM3JogXlrOvloA2z0QZ7'});
    };
    const f = adapter('xipi',route);
    const work = await openWork(f,'纸船',mid);
    assert.equal(work.book.clicks,37);
    assert.equal(work.chapter.id,hid(7));
    const images = ['https://hip-tx-s1.s3imgs.top/i/fixture/a.webp','https://hip-tx-s1.s3imgs.top/i/fixture/b.webp'];
    await readPages(f,work,images);
    await readPages(adapter('xipi',route),work,images);
    const before = f.calls.length;
    await assert.rejects(f.src.comic.loadEp(mid,hid(8)),/登录或购买/);
    assert.throws(() => f.src.metadata(mid,{id:43,title:'另一部'}),/其他作品/);
    assert.equal(f.calls.length,before);
});

test('vomic: Flight split inside a quoted name, reordered fields, selected-work catalogue, anonymous login gate', async () => {
    const selected = {id:42,name:'纸"船',aliases:null,cover:'https://images.example/cover.jpg',intro:'简介',author:'A'};
    const other = {id:8,name:'推荐',cover:'https://images.example/other.jpg'};
    const chapter = {car_id:42,img_num:2,id:7,group_name:'正篇',name:'第一话',identity:null};
    function flight(rows) {
        const body = '3:' + JSON.stringify(rows) + '\n';
        const split = body.indexOf('纸') + 1;
        return [body.slice(0,split), body.slice(split)].map(part =>
            '<script>self.__next_f.push(' + JSON.stringify([1,part]) + ')</script>').join('');
    }
    const route = url => {
        if (url.pathname.startsWith('/so/key/')) return flight([selected]);
        if (url.pathname === '/detail/42') return flight([other,selected,{...chapter,car_id:8,id:1},
            {...chapter,id:8,is_vip:1},chapter]);
    };
    const f = adapter('vomic',route);
    const work = await openWork(f,'纸船','42','纸"船');
    assert.equal(work.chapter.id,'42|7|2');
    assert.deepEqual(plain(work.detail.tags['作者']),['A']);
    const before = f.calls.length;
    await assert.rejects(f.src.comic.loadEp('42',work.chapter.id),/登录/);
    for (const ep of ['43|7|2','42|7|2001','42|7|2oops','42|7|2|3'])
        await assert.rejects(f.src.comic.loadEp('42',ep),/参数/);
    assert.equal(f.calls.length,before,'no CDN request without login');
    assert.throws(() => f.src.parseDetail('在线阅读，只收录','42','/detail/42'),/只收录/);
    assert.deepEqual(Object.keys(f.src.comic.onImageLoad(imageA).headers).sort(),['Referer','User-Agent']);
    assert.equal(f.catalog().feeds.some(feed => feed.label.includes('账号')),false);
});

for (const key of ['aimanhua','nineteen','bilimanga','pufei','xipi','vomic']) {
    test(key+': a denied request is terminal, not an alternate route or empty result',async () => {
        const f = adapter(key, () => ({status:403,body:'denied'}));
        await assert.rejects(f.src.search.load('Test',[],1));
        assert.equal(f.calls.length,1);
        f.clean();
    });
}

test('vomic: metadata reads never open registration or accept the wrong chapter owner', async () => {
    const f = adapter('vomic', () => { throw new Error('unexpected network'); });
    await assert.rejects(f.src.comic.loadInfo('__register__'), /书源管理/);
    const payload = 'a:' + JSON.stringify([{id:42,name:'纸船',cover:'/cover.png'},
        {car_id:8,name:'其他作品',id:1,img_num:1}]);
    assert.equal(f.src.parseDetail(payload,'42','/detail/42'),null);
    assert.equal(f.calls.length,0);
});

test('vomic: chapter-only detail does not borrow a recommendation’s metadata', () => {
    const f = adapter('vomic', () => { throw new Error('unexpected network'); });
    const ld = obj => '<script type="application/ld+json">' + JSON.stringify(obj) + '</script>';
    const recommendation = ld({"@type":"ComicSeries",url:"/detail/8",name:"Wrong title",author:{name:"Wrong author"}});
    const main = ld({"@type":"ComicSeries",url:"/detail/42",name:"Expected title",author:{name:"Verified author"}});
    const chapter = '\na:' + JSON.stringify([{car_id:42,img_num:1,id:7,name:'Chapter'}]);
    const detail = f.src.parseDetail('<head><meta property="og:title" content="Page title"></head>' + recommendation + main + chapter,'42','/detail/42');
    assert.equal(detail.title,'Expected title');
    assert.deepEqual(plain(detail.tags['作者']),['Verified author']);
    const fallback = f.src.parseDetail('<head><meta property="og:title" content="Page title"></head>' + recommendation + chapter,'42','/detail/42');
    assert.equal(fallback.title,'Page title');
    assert.deepEqual(plain(fallback.tags['作者']),[]);
    assert.throws(() => f.src.parseDetail('<head><meta property="og:url" content="/detail/8"></head>' + main + chapter,'42','/detail/42'), /selected work/);
    assert.equal(f.calls.length,0);
});

test('pufei: a rights-only supplier response is terminal and never cached as pages', async () => {
    const f = adapter('pufei', () => JSON.stringify({status:true,data:{info:{
        is_locked:true,images:{line:2,images:[{url:'/blocked.png'}]}}}}));
    await assert.rejects(f.src.comic.loadEp('/comic/test','https://v2.apikk.top/api/v2/chapter/getinfo?m=42&c=7'),/登录或购买/);
    assert.equal(f.calls.length,1);
    assert.equal(f.src.cachedPages().length,0);
});

test('xipi: a changing catalogue is rejected rather than cached as a partial download', async () => {
    const f = adapter('xipi', url => {
        const page = Number(url.searchParams.get('page'));
        return json({page,total_pages:2,total:page===1?2:3,items:[{hid:'fixture',title:'test'}]});
    });
    await assert.rejects(f.src.catalog('bTo0Mg'), /目录已变化/);
    assert.equal(f.calls.length,2);
    assert.equal(Object.keys(f.src.catalogs).length,0);
});

test('bilimanga: challenge or mismatched work is never silently interpreted as results', async () => {
    const f = adapter('bilimanga', () => '<form class="aui-ver-form">搜索验证</form>');
    await assert.rejects(f.src.search.load('test',[],1), /验证/);
    await assert.rejects(f.src.comic.loadInfo('https://outside.invalid/detail/42.html'), /链接/);
    assert.equal(f.calls.length,1);
    f.clean();
});

for (const key of ['aimanhua','nineteen']) {
    test(key + ': an all-locked catalogue does not create a fake read-whole-book entry', async () => {
        const f = adapter(key, url => {
            if (url.pathname.endsWith('/api/comic/chapter'))
                return JSON.stringify({code:1,data:[{name:'仅授权',vip:1,link:key==='aimanhua'?'/42/7.html':'/chapter/7'}]});
            if (url.pathname === '/42.html') return mccms('<h1 class="name_mh">纸船</h1>');
            if (url.pathname === '/comic/42') return mccms('<h1 class="name">纸船</h1>');
        });
        await assert.rejects(f.src.comic.loadInfo(key==='aimanhua'?'/42.html':'/comic/42'), /授权|购买/);
        assert.equal(f.calls.length,2);
        f.clean();
    });
}

test('xipi: category calls keep native status filters and the service’s nested numeric view count', async () => {
    const f = adapter('xipi', url => {
        assert.equal(url.pathname,'/v1/mangas');
        const status = url.searchParams.get('status');
        const item = {mid:'bTo0Mg',title:'纸船',author_names:['A'],vertical_image_url:'/cover.png'};
        if (status) item.stats = {views:37};
        return json({items:[item],total_pages:1});
    });
    const completed = await f.src.explore.find(e => e.title==='完结').load(1);
    assert.equal(f.calls[0].searchParams.get('status'),'completed');
    assert.equal(completed.comics[0].status,'完结');
    assert.equal(completed.comics[0].clicks,37);
    const popular = await f.src.explore.find(e => e.title==='热门').load(1);
    assert.equal(f.calls[1].searchParams.get('status'),null);
    assert.equal(popular.comics[0].status,null);
    assert.equal(popular.comics[0].clicks,null);
    assert.equal(f.src.card({mid:'bTo0Mg',title:'纸船',status:'ongoing'},'completed').status,'连载');
});
