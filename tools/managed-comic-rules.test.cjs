// node --test tools/managed-comic-rules.test.cjs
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
    // Literal selectors resolved by the runtime's validated class-token fields.
    for (let i = selectors.length - 1; i >= 0; i--) {
        if (selectors[i].includes('"+') || selectors[i].includes('" +') || selectors[i].includes('" ||')) selectors.splice(i, 1);
    }
    selectors.push(
        'main.shelf-main a.turn-a[href*="/page/"]', 'main.shelf-main a.turn-b[href*="/page/"]',
        ".detail-info-title, .detail-main-title", ".detail-info-content, .detail-main-content", ".detail-info-tip a, .detail-main-subtitle .block a",
        ".detail-info .author-alpha, .detail-main .author-alpha, .detail-bar .author-alpha",
        ".detail-info .author-beta, .detail-main .author-beta, .detail-bar .author-beta",
        ".detail-info .summary-alpha, .detail-main .summary-alpha, .detail-bar .summary-alpha",
        ".detail-info .summary-beta, .detail-main .summary-beta, .detail-bar .summary-beta",
        ".detail-list .chapters-alpha a[href]", ".detail-list .chapters-beta a[href]",
        "a.facet-alpha[href]", "a.facet-beta[href]", "a.nav-alpha[href]", "a.nav-beta[href]",
        ".comic-sort > li.search-alpha", ".comic-sort > li.search-beta",
        ".comic-sort > li.browse-alpha", ".comic-sort > li.browse-beta",
        ".comic-detail .author-alpha", ".comic-detail .author-beta",
        ".comic-detail .summary-alpha", ".comic-detail .summary-beta",
        ".comic-detail .topics-alpha", ".comic-detail .topics-beta",
        ".sort-class-container a.facet-alpha[href], .cate-col a.facet-alpha[href]",
        ".sort-class-container a.facet-beta[href], .cate-col a.facet-beta[href]",
        ".rd-article-wr .pages-alpha", ".rd-article-wr .pages-beta",
        "main .search-alpha", "main .search-beta", ".name-alpha", ".name-beta",
        "#bookDetailWrapper .author-alpha, .book-detail-info .author-alpha",
        "#bookDetailWrapper .author-beta, .book-detail-info .author-beta",
        "#bookDetailWrapper .summary-alpha, .book-detail-info .summary-alpha",
        "#bookDetailWrapper .summary-beta, .book-detail-info .summary-beta",
        ".page-alpha", ".page-beta", "a.chapter-alpha", "a.chapter-beta",
        "a.browse-alpha[href*='/detail/']", "a.browse-beta[href*='/detail/']",
        "a.nav-alpha[href]", "a.nav-beta[href]",
        ".comic-item, .common-comic-item",
        "#comicContain .page-alpha img, #comicContain img.page-alpha",
        "#comicContain .page-beta img, #comicContain img.page-beta",
        "#comicContain .page-alpha", "#comicContain .page-beta",
        ".credits", ".synopsis", ".credits-alpha", ".credits-beta", ".synopsis-alpha", ".synopsis-beta",
        "main.shelf-main .genres-alpha a[href]", "main.shelf-main .genres-beta a[href]",
        'main.shelf-main .pager-alpha a[href*="/page/"]', 'main.shelf-main .pager-beta a[href*="/page/"]',
        ".spot .slides a.slide-alpha[href]", ".spot .slides a.slide-beta[href]",
        "a.browse-link[href]",
        ".filter-alpha[data-category-id][data-genre-id]", ".filter-beta[data-category-id][data-genre-id]",
        "#comicContain img", ".spot .slides a.feature[href]", ".genre-filter a[href]", "a.book-layout[href*='/detail/']",
        "main.shelf-main a.turn-a[href*='/page/']", "main.shelf-main a.turn-b[href*='/page/']",
        "a.rank-a[href*='/detail/']", "a.rank-b[href*='/detail/']", ".rank-name",
        "a[href]", "a.turn-a[href]", "a.turn-b[href]", ".comic-sort > li.rank-a", ".comic-sort > li.rank-b",
        ".sort-class-container a[href], .cate-col a[href]",

        "#comicContain .comic-page", "a.chapter-li-a", ".imagecontent", ".comic-detail h1.name", "h1.name",
        ".rd-article-wr .rd-article__pic", "#comicContain .newPage img, #comicContain img.newPage",
        "#comicContain .newPage", "a.newChapter", ".comic-sort > li.newCard", ".comic-item", ".book-title", "#comicContain img", ".detail-list .newList a[href]", ".newHeading",
    );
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

function adapter(key, route, allowFixtureAuth = () => false) {
    const script = read('assets/js_extra/' + key + '.js');
    const name = script.match(/class (\w+) extends ComicSource/)[1];
    const open = new Set(), store = new Map(), calls = [];
    const get = async (url, headers = {}) => {
        const parsed = new URL(url);
        assert.ok(!headers.Cookie && (!headers.Authorization || allowFixtureAuth(parsed,headers)), 'anonymous fixture expected');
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
    return {...fixture, calls, fixtureConvert:sandbox.Convert, clean:() => assert.equal(open.size,0,'all host DOMs released')};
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

test('managed AiManhua profiles: bookmarked chapters survive catalogue aliases; protected rows still cannot open', async () => {
    const f = adapter('aimanhua', url => {
        if (url.pathname === '/index.php/api/comic/chapter') return JSON.stringify({code: 1, episodes: [
            {link: '/321/6.html', name: 'Public', pnum: 2, price: 0},
            {link: '/321/7.html', name: 'Locked', pnum: 1, price: 1},
        ]});
        if (url.pathname === '/321/6.html') return mccms('<ul id="comicContain"><li class="newPage"><img src="/a.png"></li><li class="newPage"><img src="/b.png"></li></ul>');
        throw new Error('A locked chapter must not make a reader request');
    });
    const work = 'https://www.alipaypay.com/321.html';
    const free = 'https://www.alipaypay.com/321/6.html';
    await assert.rejects(f.src.comic.loadEp(work, free));
    f.src.__cialloRules = Object.freeze({catalogRowsKey: 'episodes', readerRowClass: 'newPage'});
    assert.deepEqual(plain((await f.src.comic.loadEp(work, free)).images),
        ['https://www.alipaypay.com/a.png', 'https://www.alipaypay.com/b.png']);
    await assert.rejects(f.src.comic.loadEp(work, 'https://www.alipaypay.com/321/7.html'));
    assert.equal(f.calls.filter(url => url.pathname === '/321/7.html').length, 0);
    f.clean();
});
test('managed BiliManga catalogue class still rejects chapter links to another title', () => {
    const f = adapter('bilimanga', () => error('Unexpected network'));
    f.src.__cialloRules = Object.freeze({catalogLinkClass:'newChapter'});
    // The exact checked-in source parser is tested via its ordinary adapter data path.
    // Use links previously accepted by work identity, scoped to the new class.
    const sample = [{attributes:{href:'/read/123/786.html'},text:'Sample'},
        {attributes:{href:'/read/999/787.html'},text:'Not the same work'}];
    const dom = {querySelectorAll(selector) { assert.equal(selector,'a.newChapter'); return sample; }};
    const chapters = f.src.catalogLinks(dom,'123');
    assert.equal(chapters.length,1);
    assert.ok(chapters[0].href.includes('/123/786.html'));
});
test('managed Vomic JSON aliases repair selected metadata and chapter titles without changing authentication', async () => {
    const f = adapter('vomic', () => { throw new Error('An anonymous reader must fail before HTTP'); });
    f.src.__cialloRules = Object.freeze({searchTitleKey:'work_label', detailTitleKey:'work_label',
        catalogTitleKey:'episode_label', introKey:'summary'});
    const raw = JSON.stringify([
        {id:123, work_label:'Example', summary:'Public metadata',cover:'/image.png'},
        {id:9, car_id:123, img_num:1, episode_label:'Public chapter'},
        {id:10, car_id:123, img_num:1, episode_label:'Locked chapter', is_paid:true},
    ]);
    assert.equal(f.src.structuredCards(raw)[0].name,'Example');
    assert.equal(f.src.parseDetail(raw,'123','https://www.vomicmh.com/detail/123').title,'Example');
    await assert.rejects(f.src.comic.loadEp('123','123|9|1'));
    assert.equal(f.calls.length,0);
});

test('managed Nineteen card token remains inside the search list and keeps source order', () => {
    const f = adapter('nineteen', () => { throw new Error('No network expected'); });
    f.src.__cialloRules = Object.freeze({searchCardClass:'newCard'});
    const html = '<ul class="comic-sort"><li class="newCard"><a href="/comic/2"><p class="title">Second</p></a></li>' +
        '<li class="newCard"><a href="/comic/1"><p class="title">First</p></a></li></ul>' +
        '<ul class="recommend"><li class="newCard"><a href="/comic/3"><p class="title">Ignore</p></a></li></ul>';
    assert.deepEqual(plain(f.src.parseCards(html,1).comics.map(v => v.id)),
        ['https://m.sxchex.com/comic/2', 'https://m.sxchex.com/comic/1']);
    f.clean();
});
test('managed Pufei chapter selector stays in the chapter list and selected work', () => {
    const f = adapter('pufei', () => { throw new Error('No network expected'); });
    f.src.__cialloRules = Object.freeze({catalogListClass:'newList', detailTitleClass:'newHeading'});
    const html = '<h1 class="newHeading">Example</h1><script>/api/hits/comic/42</script>' +
        '<div class="detail-list"><div class="newList"><a href="/chapter/42-2.html">02</a>' +
        '<a href="/chapter/11-3.html">Wrong work</a></div></div>' +
        '<aside class="newList"><a href="/chapter/42-4.html">Ignore recommendation</a></aside>';
    const data = f.src.parseDetails(html);
    assert.equal(data.title, 'Example');
    assert.deepEqual(Object.keys(data.chapters), ['https://www.pufeimh.com/chapter/42-2.html']);
    f.clean();
});
test('managed Xipi shape aliases work in search, details, paginated directory and reader', async () => {
    const mid = 'bTo0Mg', hid = Buffer.from('m:42-c:7').toString('base64url') + '-fixture';
    const f = adapter('xipi', url => {
        if (url.pathname === '/v1/search') return json({pagination_count:1, works:[
            {id:mid+'-paper-boat',title:'Example',vertical_image_url:'/cover.png'}]});
        if (url.pathname === '/v1/manga') return json({id:42,work_name:'Example'});
        if (url.pathname === '/v1/manga/chapters') return json({page:1,total_pages:1,total:1,episodes:[{hid,title:'One'}]});
        if (url.pathname === '/v2/chapter') return json({manga_id:42,chapter_id:7,chapter_title:'One',sid:1,
            order_id:77,line:9,image_manifest:'qM97IrG39qwjQ3wXD0QnAVxqPf4sDiJmwTRnOz3K2kpL0kM3JogXlrOvloA2z0QZ7'});
    });
    f.src.__cialloRules = Object.freeze({searchRowsKey:'works',searchPageCountKey:'pagination_count',
        detailTitleKey:'work_name',catalogRowsKey:'episodes',pagesPayloadKey:'image_manifest'});
    const work = await openWork(f, 'Example', mid, 'Example');
    assert.equal(work.chapter.id, hid);
    await readPages(f,work,['https://hip-tx-s1.s3imgs.top/i/fixture/a.webp','https://hip-tx-s1.s3imgs.top/i/fixture/b.webp']);
});
test('managed Pufei parsed-page cache never shares another rule snapshot or replaces the stock cache', () => {
    const f = adapter('pufei', () => { throw new Error('No network expected'); });
    f.src.rememberPages('episode-1', [imageA]);
    f.src.__cialloRules = Object.freeze({readerImagesKey:'first_payload'});
    f.src.__cialloRuleKey = JSON.stringify(f.src.__cialloRules);
    assert.deepEqual(plain(f.src.cachedPages()), []);
    f.src.rememberPages('episode-1', [imageB]);
    assert.deepEqual(plain(f.src.cachedPages()[0].images), [imageB]);
    f.src.__cialloRules = Object.freeze({readerImagesKey:'next_payload'});
    f.src.__cialloRuleKey = JSON.stringify(f.src.__cialloRules);
    assert.deepEqual(plain(f.src.cachedPages()), []);
    f.src.__cialloRules = Object.freeze({});
    f.src.__cialloRuleKey = '{}';
    assert.deepEqual(plain(f.src.cachedPages()[0].images), [imageA]);
});

test('AiManhua two discovery revisions keep saved feed, pagination and real detail targets', async () => {
    const row = (cls, id, title) => `<article class="${cls}"><h3><a href="/${id}.html">${title}</a></h3></article>`;
    const feed = page => mccms(`<main class="shelf-main"><h1>人气榜</h1>
        <section class="sheet-a">${row('rank-a', page===2?43:42, 'Revision A page '+page)}</section>
        <section class="sheet-b">${row('rank-b', page===2?52:51, 'Revision B page '+page)}
        <aside>${row('rank-b', 999, 'Not a chart entry')}</aside></section>
        <a class="turn-a" href="/custom/hot/page/2">2</a><a class="turn-b" href="/custom/hot/page/2">2</a>
        <a class="turn-b" href="/custom/week/page/9">Unrelated chart</a></main>`);
    const f = adapter('aimanhua', url => {
        if (url.pathname === '/custom/hot') return feed(1);
        if (url.pathname === '/custom/hot/page/2') return feed(2);
        if (url.pathname === '/52.html') return mccms('<main data-comic-id="52"><div class="work-intro"><h1>Clicked 52</h1></div></main>');
        if (url.pathname === '/index.php/api/comic/chapter') return JSON.stringify({code:1,data:[
            {link:'/52/12.html',name:'A chapter',pnum:1,price:0}
        ]});
    });
    const query = {feedId:'ranking:hot',dimension:'ranking',range:'热门',page:1};
    f.src.__cialloRules = Object.freeze({discoverGridClass:'sheet-a',discoverCardClass:'rank-a',discoverPageLinkClass:'turn-a'});
    const before = await f.browse(query);
    assert.deepEqual(plain(before.entries.map(row => row.id)), ['https://www.alipaypay.com/42.html']);
    assert.equal(before.hasMore,true);
    f.src.__cialloRules = Object.freeze({discoverGridClass:'sheet-b',discoverCardClass:'rank-b',discoverPageLinkClass:'turn-b'});
    const after = await f.browse(query);
    assert.deepEqual(plain(after.entries.map(row => row.id)), ['https://www.alipaypay.com/51.html']);
    const next = await f.browse({...query,page:2});
    assert.deepEqual(plain(next.entries.map(row => row.id)), ['https://www.alipaypay.com/52.html']);
    assert.equal(next.hasMore,false);
    const detail = await f.src.comic.loadInfo(next.entries[0].id);
    assert.equal(detail.title,'Clicked 52');
    assert.equal(plain(f.rows(detail.chapters))[0].id,'https://www.alipaypay.com/52/12.html');
    assert.equal(f.calls.some(url => url.pathname.includes('/999.html')),false);
    f.clean();
});

test('BiliManga names and lists discovered books using the active revision but keeps chart links stable', async () => {
    const f = adapter('bilimanga', url => {
        if (url.pathname.startsWith('/top/weekvisit/')) return `
            <a class="rank-a" href="/detail/26.html"><img alt="A"></a>
            <a class="rank-b" href="/detail/27.html"><span class="rank-name">B</span></a>
            <a class="turn-b" href="/top/weekvisit/2.html">2</a>
            <a class="turn-b" href="/top/lastupdate/99.html">Not this chart</a>`;
        if (url.pathname === '/detail/27.html') return '<h1 class="book-title">B detail</h1>';
        if (url.pathname === '/read/27/catalog') return '<a class="chapter-li-a" href="/read/27/1.html">X</a>';
    });
    const q = {feedId:'explore:1',dimension:'ranking',page:1};
    f.src.__cialloRules = Object.freeze({discoverCardClass:'rank-a'});
    assert.equal((await f.browse(q)).entries[0].id,'https://www.bilimanga.net/detail/26.html');
    f.src.__cialloRules = Object.freeze({discoverCardClass:'rank-b',discoverTitleClass:'rank-name',discoverPageLinkClass:'turn-b'});
    const b = await f.browse(q);
    assert.equal(b.entries[0].title,'B');
    assert.equal(b.hasMore,true);
    assert.equal((await f.src.comic.loadInfo(b.entries[0].id)).title,'B detail');
    assert.equal((await f.browse({...q,page:2})).hasMore,false);
    f.clean();
});

test('19 Manga route-specific pagination and ranking cards do not repurpose search', async () => {
    const f = adapter('nineteen', url => {
        if (url.pathname.startsWith('/category/order/hits/page/')) return mccms(`
            <ul class="comic-sort">
                <li class="rank-a"><a href="/comic/42"><p class="title">A</p></a></li>
                <li class="rank-b"><a href="/comic/43"><p class="title">B</p></a></li>
            </ul><ul class="recommend"><li class="rank-b"><a href="/comic/999"><p class="title">Ignore</p></a></li></ul>
            <a class="turn-b" href="/category/order/hits/page/2">2</a>
            <a class="turn-b" href="/category/order/addtime/page/99">Other order</a>`);
        if (url.pathname === '/comic/43') return mccms('<div class="comic-detail"><h1 class="name">B detail</h1></div>');
        if (url.pathname === '/search') return mccms('<ul class="comic-sort"><li class="comic-item"><a href="/comic/44"><p class="title">Search unchanged</p></a></li></ul>');
    });
    const q={feedId:'explore:1',dimension:'ranking',page:1};
    f.src.__cialloRules = Object.freeze({discoverCardClass:'rank-a'});
    assert.equal((await f.browse(q)).entries[0].id,'https://m.sxchex.com/comic/42');
    f.src.__cialloRules = Object.freeze({discoverCardClass:'rank-b',discoverPageLinkClass:'turn-b'});
    const b = await f.browse(q);
    assert.deepEqual(plain(b.entries.map(row => row.id)),['https://m.sxchex.com/comic/43']);
    assert.equal(b.hasMore,true);
    assert.equal((await f.browse({...q,page:2})).hasMore,false);
    assert.equal((await f.src.discoverMetadata(b.entries[0].id)).title,'B detail');
    assert.equal((await f.src.search.load('Search',[],1)).comics[0].title,'Search unchanged');
    f.clean();
});

test('Pufei changes the actual discovery size parameter and page decision without changing search wire format', async () => {
    const f = adapter('pufei', url => {
        assert.equal(url.pathname,'/index.php/api/data/comic');
        const size=Number(url.searchParams.get('size')), page=Number(url.searchParams.get('page'));
        const work=(slug,title)=>({name:title,url:'/comic/'+slug,chapter_nums:1,chapter_url:'/chapter/42-7.html'});
        if (size===3) return 'pufei('+JSON.stringify({code:1,chart_a:[work('a','A')]})+')';
        if (size===2) return 'pufei('+JSON.stringify({code:1,chart_b:[work('b'+page,'B'+page),...(page===1?[work('c','C')]:[])]})+')';
        if (size===300) return 'pufei('+JSON.stringify({code:1,data:[work('q','Query')]})+')';
    });
    const q={feedId:'explore:0',dimension:'ranking',page:1};
    f.src.initial = () => 'Q';
    f.src.__cialloRules = Object.freeze({discoverRowsKey:'chart_a',discoverPageLimit:'3'});
    assert.equal((await f.browse(q)).entries[0].title,'A');
    f.src.__cialloRules = Object.freeze({discoverRowsKey:'chart_b',discoverPageLimit:'2'});
    const b=await f.browse(q);
    assert.equal(b.entries[0].title,'B1');
    assert.equal(b.hasMore,true);
    assert.equal((await f.browse({...q,page:2})).entries[0].title,'B2');
    assert.equal((await f.src.search.load('Query',[],1)).comics[0].title,'Query');
});

test('Vomic discovery parses the revised RSC card fields while keeping the same category route without a fake ranking', async () => {
    const f = adapter('vomic', url => {
        assert.ok(url.pathname.startsWith('/so/cate/'));
        return JSON.stringify([{id:42,old_label:'A',new_label:'B',old_intro:'Intro A',new_intro:'Intro B',cover:'/image.webp'}]);
    });
    const catalog=f.catalog();
    assert.equal(catalog.feeds.some(row => row.id.startsWith('ranking:')),false);
    const q={categoryId:catalog.categories[0].id,dimension:'updates',page:2};
    f.src.__cialloRules=Object.freeze({discoverTitleKey:'old_label',discoverIntroKey:'old_intro'});
    assert.equal((await f.browse(q)).entries[0].title,'A');
    f.src.__cialloRules=Object.freeze({discoverTitleKey:'new_label',discoverIntroKey:'new_intro'});
    const next=await f.browse(q);
    assert.equal(next.entries[0].id,'42');
    assert.equal(next.entries[0].title,'B');
    assert.equal(next.entries[0].description,'Intro B');
    assert.ok(f.calls.every(url => url.pathname.endsWith('/2')));
});

test('Xipi updates rank payload rows and page bounds for the same ranking UI and opens exact selected work', async () => {
    const idA='bTo0Mg', idB='bTo0Mw';
    const f=adapter('xipi',url => {
        if(url.pathname==='/v1/mangas') {
            assert.equal(url.searchParams.get('sort'),'popular');
            return json({old_list:[{id:idA,title:'Rank A'}],old_pages:1,
                new_list:[{id:idB,title:'Rank B'}],new_pages:2});
        }
        if(url.pathname==='/v1/manga') {
            assert.equal(url.searchParams.get('mid'),idB);
            return json({id:43,title:'B authoritative work'});
        }
    });
    const q={feedId:'explore:1',dimension:'ranking',page:1};
    f.src.__cialloRules=Object.freeze({discoverRowsKey:'old_list',discoverPageCountKey:'old_pages'});
    assert.equal((await f.browse(q)).entries[0].id,idA);
    f.src.__cialloRules=Object.freeze({discoverRowsKey:'new_list',discoverPageCountKey:'new_pages'});
    const next=await f.browse(q);
    assert.equal(next.entries[0].id,idB);
    assert.equal(next.hasMore,true);
    assert.equal((await f.src.discoverMetadata(next.entries[0].id)).title,'B authoritative work');
    assert.equal((await f.browse({...q,page:2})).hasMore,false);
});

const batchProfiles=JSON.parse(fs.readFileSync(path.join(__dirname,"fixtures","comic-batch-a-profiles.json"),"utf8"));
const batchCode=fs.readFileSync(path.join(__dirname,"..","app","src","androidTest","assets","comic-batch-a","response-fixtures.js"),"utf8");
const batchResponse=vm.runInNewContext(batchCode+"\nbatchAResponse",{}, {timeout:1500});
function batchAdapter(key) { return adapter(key,(url,h)=>batchResponse(key,url.href,h)); }
function batchInstall(f,key,phase) {
    const profile=batchProfiles[phase]["js_"+key];
    // Node preflight models cache reset; Android instrumentation tests the real bridge.
    f.src.__cialloRules=Object.freeze(profile.nativeComic);
    f.src.catalogs={}; f.src.browseCategories=null; f.src.__cialloDynamicCategories=null; f.src.browseFilters={};
    return profile.comicSearch?.resultClass;
}
test("Batch A AiManhua: literal multilingual results and observed search/detail/catalog/image changes", async()=>{
    const f=batchAdapter("aimanhua"), id="https://www.alipaypay.com/772424873.html";
    const ep=n=>"https://www.alipaypay.com/772424873/"+n+".html";
    for (const phase of ["before","after"]) {
        const value=batchInstall(f,"aimanhua",phase), b=phase==="after", p=b?"Beta":"Alpha";
        const s=q=>f.src.loadSearchPages(q,value).then(rows=>plain(rows.comics.map(r=>r.title)));
        assert.deepEqual(await s("魔棒物语"),["魔棒物语"]); assert.deepEqual(await s("步天歌"),[]);
        assert.deepEqual(await s("Song of The Sky Pacers"),["诺尔的情歌","浴火重生"]);
        assert.deepEqual(await s("Bu Tian Ge"),["囚笼正传","错位的霸权","囚笼之爱","面纱里的影"]);
        const order=["First original result","Second original result"];
        assert.deepEqual(await s("Batch Fixture"),b?order.reverse():order);
        const d=await f.src.discoverMetadata(id);
        assert.equal(d.id,id); assert.equal(d.description,p+" synopsis"); assert.equal(d.author,p+" Artist");
        assert.deepEqual(plain(f.rows((await f.src.comic.loadInfo(id)).chapters).map(i=>i.id)),[ep(7),ep(b?9:6)]);
        assert.deepEqual(plain((await f.src.comic.loadEp(id,ep(7))).images),["https://dm.iqtao.cn/qa/"+p.toLowerCase()+".png"]);
        const requests=f.calls.length;
        await assert.rejects(f.src.comic.loadEp(id,ep(8)),/授权/); assert.equal(f.calls.length,requests);
    }
    f.clean();
});

test("Batch A AiManhua: real adapter feed paging/category/editor through the selected work and pages", async()=>{
    const f=batchAdapter("aimanhua"), id="https://www.alipaypay.com/772424873.html";
    const q={feedId:"ranking:hot",dimension:"ranking",range:"热门",page:1};
    batchInstall(f,"aimanhua","before");
    assert.deepEqual(plain((await f.src.genres()).map(c=>c.label)),["Old"]);
    assert.equal((await f.browse(q)).hasMore,false);
    assert.equal((await f.src.editorPicks()).comics[0].id,"https://www.alipaypay.com/42.html");
    batchInstall(f,"aimanhua","after");
    const g=(await f.src.genres()).find(c=>c.label==="New");
    const dynamic=(await f.browse({catalogOnly:true,resolveDynamic:true})).categories.find(c=>c.label===g.label);
    const cat=(await f.browse({dimension:"updates",range:"最新",categoryId:dynamic.id,page:2})).entries[0];
    const rank=(await f.browse({...q,page:2})).entries[0];
    const update=(await f.src.explore[0].load(2)).comics[0];
    const editor=(await f.browse({...q,feedId:"recommend"})).entries[0];
    assert.equal((await f.browse(q)).hasMore,true);
    for (const row of [cat,rank,update,editor]) {
        assert.equal(row.id,id);
        assert.equal((await f.src.discoverMetadata(row.id)).description,"Beta synopsis");
        const ch=f.rows((await f.src.comic.loadInfo(row.id)).chapters)[0].id;
        assert.deepEqual(plain((await f.src.comic.loadEp(row.id,ch)).images),["https://dm.iqtao.cn/qa/beta.png"]);
    }
    f.clean();
});

test("Batch A Xipi: non-title metadata, old chapter identity and actual synthetic image payload", async()=>{
    const f=batchAdapter("xipi"), mid="bTo0Mg", old="bTo0Mi1jOjc-fixture", next="bTo0Mi1jOjk-fixture";
    for (const phase of ["before","after"]) {
        const b=phase==="after", p=b?"Beta":"Alpha";
        batchInstall(f,"xipi",phase);
        const s=await f.src.search.load("Batch Fixture",[],1), d=await f.src.discoverMetadata(mid);
        assert.equal(s.comics[0].id,mid); assert.equal(s.comics[0].title,"Search "+p); assert.equal(s.maxPage,b?2:1);
        assert.equal(d.id,mid); assert.equal(d.description,p+" synopsis"); assert.equal(d.author,p+" Artist");
        assert.deepEqual(plain(d.tags),[p+" Region",p+" Genre"]);
        assert.deepEqual(plain(f.rows((await f.src.comic.loadInfo(mid)).chapters).map(r=>r.id)),[old,b?next:"bTo0Mi1jOjY-fixture"]);
        const want=["https://hip-tx-s1.s3imgs.top/i/fixture/a.webp","https://hip-tx-s1.s3imgs.top/i/fixture/b.webp"];
        assert.deepEqual(plain((await f.src.comic.loadEp(mid,b?next:old)).images),b?want.map(url=>url.replace("hip-tx-s1.", "hip-tx-1.")):want);
        assert.deepEqual(plain((await f.src.comic.loadEp(mid,old)).images),want);
        const requests=f.calls.length;
        await assert.rejects(f.src.comic.loadEp(mid,"bTo0Mi1jOjg-fixture"),/登录或购买/);
        assert.equal(f.calls.length,requests);
    }
    f.clean();
});

test("Batch A Xipi: region/genre, updates plus popular/new/completed page two to public fixture reading", async()=>{
    const f=batchAdapter("xipi"), mid="bTo0Mg";
    batchInstall(f,"xipi","before");
    const area=(await f.src.nativeCategories("地区"))[0].target.attributes.param;
    const topic=(await f.src.nativeCategories("题材"))[0].target.attributes.param;
    const region=page=>f.src.categoryComics.load("Fixture region",area,["","popular"],page);
    assert.equal((await region(1)).comics[0].title,"Alpha popular-all-p1-region11");
    batchInstall(f,"xipi","after");
    assert.equal((await region(2)).comics[0].title,"Beta popular-all-p2-region21");
    const genre=await f.src.categoryComics.load("Fixture genre",topic,["","latest"],2);
    assert.equal(genre.comics[0].title,"Beta latest-all-p2-genre25");
    const labels=["updated-all","popular-all","latest-all","popular-completed"];
    for (let i=0;i<labels.length;i++) {
        const result=await f.src.explore[i].load(2);
        assert.equal(result.maxPage,2);
        const row=result.comics[0];
        assert.equal(row.id,mid); assert.equal(row.title,"Beta "+labels[i]+"-p2");
        assert.equal((await f.src.discoverMetadata(row.id)).description,"Beta synopsis");
        const ch=f.rows((await f.src.comic.loadInfo(row.id)).chapters)[1].id;
        assert.equal((await f.src.comic.loadEp(row.id,ch)).images.length,2);
    }
    f.clean();
});

const batchBProfiles=JSON.parse(fs.readFileSync(path.join(__dirname,"fixtures","comic-batch-b-profiles.json"),"utf8"));
const batchBCode=fs.readFileSync(path.join(__dirname,"..","app","src","androidTest","assets","comic-batch-b","response-fixtures.js"),"utf8");
const batchBMocks=vm.runInNewContext(batchBCode+"\n({reply:batchBReply,array:batchBPufeiPublicArray})",{}, {timeout:1500});
function batchBAdapter(key) {
    const f=adapter(key,(url,h)=>batchBMocks.reply(key,url.href,h));
    if (key==="pufei") f.fixtureConvert.decryptAesCbc=()=>Buffer.from(JSON.stringify(batchBMocks.array()),"utf8");
    return f;
}
function batchBSwitch(f,key,phase) {
    f.src.__cialloRules=Object.freeze(batchBProfiles[phase]["js_"+key].nativeComic);
    f.src.__cialloRuleKey=JSON.stringify(f.src.__cialloRules);
    f.src.catalogs={}; f.src.browseCategories=null; f.src.__cialloDynamicCategories=null;
}
test("Batch B Pufei core: changed result list, authors, descriptions, chapter rows and shaped public page array", async()=>{
    const f=batchBAdapter("pufei"), id="https://www.pufeimh.com/comic/batch-b", stable="https://www.pufeimh.com/chapter/42-7.html";
    for (const phase of ["before","after"]) {
        const b=phase==="after", p=b?"Beta":"Alpha";
        batchBSwitch(f,"pufei",phase);
        // Same exact search term on the same adapter; old rule-derived cache must not survive.
        const result=await f.src.search.load("Fixture",[],1);
        assert.equal(result.comics.length,1); assert.equal(result.comics[0].id,id); assert.equal(result.comics[0].title,"Fixture "+p);
        assert.ok(f.src.parseDetails(batchBMocks.reply("pufei",id,{}).body));
        const work=await f.src.comic.loadInfo(id);
        assert.equal(work.description,p+" synopsis"); assert.equal(work.author,p+" Artist"); assert.deepEqual(Object.keys(work.chapters),[stable,stable.replace("-7.",b?"-9.":"-6.")]);
        assert.deepEqual(plain((await f.src.comic.loadEp(id,stable)).images),["https://www.pufeimh.com/qa/"+p.toLowerCase()+".png"]);
        await assert.rejects(f.src.comic.loadEp(id,stable.replace("-7.","-8.")),/访问受限/);
    }
    f.clean();
});
test("Batch B Pufei discover: class-selected genre, click chart pagination reaches the same book and pages", async()=>{
    const f=batchBAdapter("pufei");
    for (const phase of ["before","after"]) {
        const b=phase==="after", p=b?"Beta":"Alpha";
        batchBSwitch(f,"pufei",phase);
        const dir=await f.browse({catalogOnly:true,resolveDynamic:true});
        const facet=dir.categories.find(r=>r.label===(b?"New genre":"Old genre"));
        const facetResult=await f.browse({dimension:"clicks",range:"总",categoryId:facet.id,page:1});
        assert.equal(facetResult.entries[0].title,p+"-p1-tag"+(b?21:11));
        const q={dimension:"clicks",range:"总",feedId:"explore:0",page:1};
        const first=await f.browse(q);
        assert.equal(first.hasMore,true); assert.equal(first.entries.length,b?2:1);
        const row=(await f.browse({...q,page:2})).entries[0];
        assert.equal(row.title,p+"-p2");
        const detail=await f.src.comic.loadInfo(row.id);
        const stable=Object.keys(detail.chapters)[0];
        assert.equal(detail.description,p+" synopsis");
        assert.deepEqual(plain((await f.src.comic.loadEp(row.id,stable)).images),["https://www.pufeimh.com/qa/"+p.toLowerCase()+".png"]);
    }
    f.clean();
});
test("Batch B Nineteen core: list scope, author/synopsis/topic, bookmarked chapter and denied chapter", async()=>{
    const f=batchBAdapter("nineteen"), id="https://m.sxchex.com/comic/42";
    for (const phase of ["before","after"]) {
        const b=phase==="after", p=b?"Beta":"Alpha";
        batchBSwitch(f,"nineteen",phase);
        const s=await f.src.search.load("Fixture",[],1);
        assert.equal(s.comics.length,1); assert.equal(s.comics[0].id,id); assert.equal(s.comics[0].title,"Search "+p);
        const meta=await f.src.discoverMetadata(id);
        assert.equal(meta.author,p+" Artist"); assert.equal(meta.description,p+" synopsis"); assert.deepEqual(plain(meta.tags),[p+" topic"]);
        assert.deepEqual(Object.keys((await f.src.comic.loadInfo(id)).chapters),["/chapter/7",b?"/chapter/9":"/chapter/6"]);
        assert.deepEqual(plain((await f.src.comic.loadEp(id,"/chapter/7")).images),["https://m.sxchex.com/qa/"+p.toLowerCase()+".png"]);
        const calls=f.calls.length;
        await assert.rejects(f.src.comic.loadEp(id,"/chapter/8"),/登录或购买/);
        assert.equal(f.calls.length,calls);
    }
    f.clean();
});
test("Batch B Nineteen discover: region, topic, latest and ranking second pages lead to real adapter metadata and pixels route", async()=>{
    const f=batchBAdapter("nineteen");
    for (const phase of ["before","after"]) {
        const b=phase==="after", p=b?"Beta":"Alpha", page=b?2:1;
        batchBSwitch(f,"nineteen",phase);
        const dir=await f.browse({catalogOnly:true,resolveDynamic:true});
        for (const [type,label] of [["city",b?"New region":"Old region"],["tags",b?"New topic":"Old topic"]]) {
            const c=dir.categories.find(c=>c.label===label);
            const found=await f.browse({dimension:"updates",range:"最新",categoryId:c.id,page});
            assert.ok(found.entries[0].title.includes("/"+type+"/"));
        }
        const lists=[["updates","最新","/custom/update"],["ranking","热门","/category/order/hits"],
            ["ranking","完结","/category/finish/2/order/hits"]];
        for (let i=0;i<lists.length;i++) {
            const [dimension,range,path]=lists[i], q={dimension,range,feedId:"explore:"+i,page:1};
            assert.equal((await f.browse(q)).hasMore,b);
            const row=(await f.browse({...q,page})).entries[0];
            assert.equal(row.title,p+" "+path+" p"+page);
            assert.equal((await f.src.discoverMetadata(row.id)).description,p+" synopsis");
            assert.equal((await f.src.comic.loadEp(row.id,"/chapter/7")).images.length,1);
        }
    }
    f.clean();
});

const batchCProfiles=JSON.parse(fs.readFileSync(path.join(__dirname,"fixtures","comic-batch-c-profiles.json"),"utf8"));
const batchCCode=fs.readFileSync(path.join(__dirname,"..","app","src","androidTest","assets","comic-batch-c","response-fixtures.js"),"utf8");
const batchCReply=vm.runInNewContext(batchCCode+"\nbatchCReply",{}, {timeout:1500});
function batchCAdapter(key) {
    let granted=false;
    const f=adapter(key,(url,h)=>batchCReply(key,url.href,h,granted),
        (url,h)=>key==="vomic" && granted && h.Authorization===f.src.headers.Authorization &&
            ((url.host==="www.vomicmh.com" && url.pathname==="/detail/42") ||
             (url.host==="api.vomicmh.com" && url.pathname==="/pics/getImgUrl")));
    f.grant=()=>{ granted=true; if(key==="vomic") f.src.headers.Authorization="Bearer "+require("node:crypto").randomUUID(); };
    f.revoke=()=>{ granted=false; delete f.src.headers.Authorization; };
    return f;
}
function batchCSwitch(f,key,phase) {
    f.src.__cialloRules=Object.freeze(batchCProfiles[phase]["js_"+key].nativeComic);
    f.src.__cialloRuleKey=JSON.stringify(f.src.__cialloRules);
    f.src.__cialloDynamicCategories=null;
}
test("Batch C Bili core: strict result container, author/description fields, ID-bound catalogue and challenge refusal", async()=>{
    const f=batchCAdapter("bilimanga"), id="https://www.bilimanga.net/detail/42.html", ch="https://www.bilimanga.net/read/42/8.html";
    for (const phase of ["before","after"]) {
        const b=phase==="after", label=b?"Beta":"Alpha";
        batchCSwitch(f,"bilimanga",phase);
        const hits=(await f.src.search.load("Fixture",[],1)).comics;
        assert.deepEqual(plain(hits.map(row=>[row.id,row.title])),[[id,label+" search"]]);
        await assert.rejects(f.src.search.load("Denied",[],1),/403/);
        const d=await f.src.comic.loadInfo(id);
        assert.deepEqual(plain(d.tags["作者"]),[label+" Artist"]); assert.equal(d.description,label+" synopsis");
        const expected=new Set([ch,ch.replace("/8.html",b?"/9.html":"/6.html")]);
        assert.deepEqual(new Set(Object.keys(d.chapters)),expected);
        assert.deepEqual(plain((await f.src.comic.loadEp(id,ch)).images),["https://www.bilimanga.net/qa/"+label.toLowerCase()+".png"]);
        await assert.rejects(f.src.comic.loadEp(id,ch.replace("/8.html","/77.html")),/403/);
    }
    f.clean();
});
test("Batch C Bili discover: exact weekly/update/category paths and current pagination lead to the same owned fixture", async()=>{
    const f=batchCAdapter("bilimanga");
    for (const phase of ["before","after"]) {
        const b=phase==="after", label=b?"Beta":"Alpha", page=b?2:1;
        batchCSwitch(f,"bilimanga",phase);
        const catalog=await f.browse({catalogOnly:true,resolveDynamic:true});
        const chosen=catalog.categories.find(row=>row.label==="奇幻冒險");
        const category=(await f.browse({dimension:"updates",range:"最新",categoryId:chosen.id,page})).entries[0];
        assert.equal(category.title,label+" /filter/FantasyAdventure/p"+page);
        const q={dimension:"clicks",range:"周",feedId:"explore:1",page:1};
        assert.equal((await f.browse(q)).hasMore,b);
        const weekly=(await f.browse({...q,page})).entries[0];
        const update=(await f.browse({dimension:"updates",range:"最新",feedId:"explore:0",page})).entries[0];
        assert.equal(weekly.title,label+" /top/weekvisit/p"+page);
        assert.equal(update.title,label+" /top/lastupdate/p"+page);
        const detail=await f.src.comic.loadInfo(weekly.id);
        assert.equal(detail.description,label+" synopsis");
        const ch=Object.keys(detail.chapters)[0];
        assert.equal((await f.src.comic.loadEp(weekly.id,ch)).images.length,1);
    }
    f.clean();
});
test("Batch C Vomic core: public rows and work detail, anonymous refusal, synthetic authorized chapter inputs only", async()=>{
    const f=batchCAdapter("vomic"), id="42", stable="42|7|1";
    for (const phase of ["before","after"]) {
        const b=phase==="after", label=b?"Beta":"Alpha";
        batchCSwitch(f,"vomic",phase); f.revoke();
        assert.deepEqual(plain((await f.src.search.load("Fixture",[],1)).comics.map(i=>[i.id,i.title])),[[id,label+" search"]]);
        const meta=await f.src.discoverMetadata(id);
        assert.equal(meta.description,label+" synopsis"); assert.equal(meta.author,label+" Artist");
        await assert.rejects(f.src.comic.loadEp(id,stable),/登录/);
        await assert.rejects(f.src.comic.loadInfo(id),/登录/);
        f.grant();
        const full=await f.src.comic.loadInfo(id);
        assert.deepEqual(Object.keys(full.chapters),[stable,b?"42|9|1":"42|6|1"]);
        const next=b?"42|9|1":"42|6|1";
        // The fixture route carries an in-memory synthetic authorization only.
        const result=await f.src.comic.loadEp(id,next);
        const out=result.images[0];
        assert.equal(out,"https://www.vomicmh.com/qa/"+label.toLowerCase()+".png");
        const h=f.src.comic.onImageLoad(out,id,next).headers;
        assert.equal(h.Authorization,undefined); assert.equal(h.Cookie,undefined);
        f.revoke(); await assert.rejects(f.src.comic.loadEp(id,stable),/登录/);
    }
    f.clean();
});
test("Batch C Vomic discover: real category pager and dedicated updates without a fabricated ranking", async()=>{
    const f=batchCAdapter("vomic");
    for (const phase of ["before","after"]) {
        const b=phase==="after", label=b?"Beta":"Alpha";
        batchCSwitch(f,"vomic",phase); f.revoke();
        const c=await f.browse({catalogOnly:true,resolveDynamic:true});
        const facet=c.categories.find(row=>row.label==="冒险");
        const q={dimension:"updates",range:"最新",categoryId:facet.id,page:1};
        assert.equal((await f.browse(q)).hasMore,b);
        const page=b?2:1;
        const selected=(await f.browse({...q,page})).entries[0];
        assert.equal(selected.title,label+" category p"+page);
        const update=(await f.browse({dimension:"updates",range:"最新",feedId:"explore:1",page:1})).entries[0];
        assert.equal(update.title,label+" updates p1");
        assert.equal((await f.browse({dimension:"ranking",range:"热门",page:1})).supported,false);
        const detail=await f.src.discoverMetadata(selected.id);
        assert.equal(detail.description,label+" synopsis");
        f.grant();
        assert.ok(Object.keys((await f.src.comic.loadInfo(detail.id)).chapters).includes("42|7|1"));
        f.revoke();
    }
    f.clean();
});
