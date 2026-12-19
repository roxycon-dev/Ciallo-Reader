/* Offline Discover contracts. Only the bundled bridge is evaluated.
 * Third-party source scripts, when supplied as a metadata directory, are read as text.
 * No source init, account, live transport, chapters, or downloaded artwork. */
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.resolve(__dirname, '..');
const assets = path.join(root, 'app/src/main/assets');
const safety = name => fs.readFileSync(path.join(assets, 'js_safety', name), 'utf8');
// Exercise the app's bundled syntax instrumentation too. The native regexp callback
// is simulated on short fixture strings; this is not a QuickJS/JNI execution claim.
const ctx = vm.createContext({__cialloTick() {}, __boundedRegexBatch(pattern,flags,input,start) {
    const re = new RegExp(pattern, flags.includes('g') || flags.includes('y') ? flags : flags+'g');
    re.lastIndex = start;
    const m = re.exec(input);
    return JSON.stringify(m ? [{index:m.index, end:re.lastIndex, groups:[...m]}] : []);
}});
for (const name of ['acorn.js','instrument.js']) vm.runInContext(safety(name),ctx,{timeout:5000});
const bridge = fs.readFileSync(path.join(assets, 'venera/discover_bridge.js'), 'utf8');
const call = new vm.Script(ctx.__cialloInstrument('(() => { '+bridge+'; return __cialloDiscover(src,q); })()'));
const book = (id, extra = {}) => ({id, title:'示例' + id, ...extra});
const list = (id, page = 1) => ({comics:[book(id)], maxPage:page + 1});
const unique = rows => new Set(rows).size === rows.length;
const keys = new Set();
let checks = 0;
async function request(src, query = {}) {
    keys.add(src.key);
    // Same argument shape and JSON boundary as JsComicSource.discoverCall.
    ctx.src = src;
    ctx.q = {dimension:'updates', range:'最新', page:1, offset:0, ...query};
    const response = await call.runInContext(ctx, {timeout:2000});
    const data = JSON.parse(JSON.stringify(response));
    const feeds = (data.catalog || data).feeds;
    assert.ok(unique(feeds.map(f => f.id)), src.key + ': duplicate feed id');
    assert.ok(!feeds.some(f => 'route' in f), 'route internals must stay in JS');
    checks++;
    return data;
}
const directory = src => request(src, {catalogOnly:true});
const ranking = (src, range) => request(src, {dimension:'ranking', range});
function home(key, load, type = 'singlePageWithMultiPart') {
    return {key, explore:[{title:key, type, load}]};
}
function named(key, labels) {
    return {key, explore:labels.map(title => ({title, type:'multiPageComicList', load:page=>list(title,page)}))};
}
function nativeRanks(src, options, callback) {
    src.categoryComics = {ranking:{options, load:(value, page) => {
        callback?.(value, page);
        return list(value,page);
    }}};
    return src;
}
const part = (result, title) => result.catalog.feeds.find(f => f.type === 'part' && f.label === title);
const sort = (result, title) => result.feeds.find(f => f.type === 'categoryFeed' && f.label === title);
async function categoryCharts() {
    for (const key of ['copy_manga', 'copy_manga_multi_accounts', 'hot_manga']) {
        const hot = key === 'hot_manga';
        const rows = hot ? {'推荐漫画':[book('pick')], '每周免费漫画排行':[book('free')],
            '每周付费漫画排行':[book('paid-metadata')], '免费漫画更新':[book('update')]} :
            {'推荐':[book('pick')], '热门':[book('top')], '最新':[book('new')], '完结':[book('end')],
                '今日排行':[book('day')], '本周排行':[book('week')], '本月排行':[book('month')]};
        const src = home(key, () => rows);
        src.category = {parts:[{categories:['排行'],categoryParams:['ranking']}, {categories:['全部'],categoryParams:['']}]};
        const groups = hot ? ['-非韩漫','1-韩漫'] : ['male-男频','female-女频'];
        const periods = ['day-上升最快','week-最近7天','month-最近30天','total-總榜單'];
        let call;
        src.categoryComics = {optionList:[
            {options:groups, showWhen:['排行']}, {options:periods, showWhen:['排行']},
            ...hot ? [] : [{options:['-全部','finish-已完结'],showWhen:['全部']}],
            {options:['*datetime_updated-时间倒序','datetime_updated-时间正序','*popular-热度倒序','popular-热度正序'],showWhen:['全部']}
        ],load:(category,param,options,page) => {call = {category,param,options:[...options],page};return list('rank',page);}};
        const catalog = await directory(src);
        assert.equal(catalog.feeds.filter(f => f.type === 'categoryFeed' && f.label.includes(' · ')).length,8);
        for (const g of groups) for (const p of periods) {
            const [group,groupName] = g.split('-'), [period,periodName] = p.split('-');
            const feed = sort(catalog, groupName+' · '+periodName);
            const result = await request(src, {feedId:feed.id, page:2, offset:30,
                dimension:'ranking', range:'热门', categoryIds:['category:1:0']});
            assert.deepEqual(call,{category:'排行',param:'ranking',options:[group,period],page:2});
            assert.equal(result.entries[0].rank,31);
            assert.equal(result.entries[0].origin,feed.label);
            assert.equal(result.hasMore,true);
        }
        const oldId = sort(catalog,'热门').id;
        await ranking(src,'热门');
        assert.deepEqual(call.options,hot?['*popular']:['','*popular']);
        await request(src);
        assert.deepEqual(call.options,hot?['*datetime_updated']:['','*datetime_updated']);
        const picks = await request(src,{feedId:'recommend'});
        assert.deepEqual(picks.entries.map(b => b.id),['pick']);
        const label = hot ? '每周免费漫画排行' : '本月排行';
        const selected = await request(src,{feedId:part(picks,label).id});
        assert.deepEqual(selected.entries.map(b => b.id),[hot?'free':'month']);
        assert.equal(selected.hasMore,false);
        if (!hot) {
            assert.equal((await ranking(src,'完结')).entries[0].status,'完结');
            assert.equal((await ranking(src,'新作')).entries[0].id,'new');
        }
        // Reordering categories cannot route an old id to a different selector.
        src.category.parts.reverse();
        await request(src, {feedId:oldId});
        assert.equal(call.category,'全部');
        src.category.parts = [];
        assert.equal((await request(src,{feedId:oldId})).supported,false);
    }
    const src = home('mxs',()=>[{title:'最近更新',comics:[book('latest')]},
        {title:'热门漫画',comics:[book('hot')]},{title:'完结优选',comics:[book('picks')]}], 'multiPartPage');
    src.category = {parts:[{categories:['最近更新','排行榜','全部漫画']}]};
    const boards = {new:'新书榜',popular:'人气榜',end:'完结榜',recommend:'推荐榜'};
    src.categoryComics = {optionLoader:async category => category === '排行榜' ?
        [{options:Object.entries(boards).map(([key,label]) => key + '-' + label)}] : [],
        load:(category,param,options) => ({comics:[book(options[0] || category)],maxPage:1})};
    const catalog = await directory(src);
    for (const [id,label] of Object.entries(boards)) {
        const result = await request(src,{feedId:sort(catalog,label).id});
        assert.equal(result.entries[0].id,id);
        assert.equal(result.entries[0].status,id === 'end'?'完结':null);
    }
    assert.equal((await ranking(src,'新作')).entries[0].id,'new');
    assert.equal((await ranking(src,'热门')).entries[0].id,'popular');
    assert.equal((await request(src,{feedId:'recommend'})).entries[0].id,'picks');
    assert.equal((await ranking(src,'飙升')).supported,false);
}
async function sourceRanks() {
    for (const [key,options] of Object.entries({
        ehentai:['15-yesterday','13-month','12-year','11-all'],
        wnacg:['day-Day','week-Week','month-Month'],
        hitomi:['today-Today','week-Week','month-Month','year-Year'],
        jm:['mv-總排行','mv_m-月排行','mv_w-周排行','mv_t-日排行'],
        mycomic:['-views-历史排行','-week-週排行','-month-月排行'],
        nhentai:['date-Recent','today-Popular Today','week-Popular Week','month-Popular Month','popular-Popular All'],
        picacg:['H24-Day','D7-Week','D30-Month']
    })) {
        let calls = 0;
        const src = nativeRanks({key}, options, () => calls++);
        if (key === 'picacg') {
            Object.assign(src,named(key,['Picacg Random','Picacg Latest','Picacg H24','Picacg D7','Picacg D30']));
            const loggedOut = await request(src,{feedId:'ranking:H24'});
            assert.equal(loggedOut.supported,false);
            assert.match(loggedOut.notice,/登录/);
            assert.equal(calls,0);
            assert.equal(loggedOut.catalog.feeds.length,5);
            assert.equal(loggedOut.catalog.feeds.some(f=>f.kind==='recommend'),false);
            src.isLogged = true; // Synthetic flag; no login() implementation exists.
            assert.equal((await request(src,{feedId:'explore:0'})).entries[0].origin,'Picacg Random');
            assert.equal((await request(src,{feedId:'recommend'})).supported,false);
            assert.equal((await request(src,{feedId:'explore:2'})).entries[0].id,'H24');
        }
        if (key === 'hitomi') {
            Object.assign(src,named(key,['hitomi.la']));
            assert.equal((await request(src)).entries[0].origin,'最新收录');
        }
        if (key === 'mycomic') {
            Object.assign(src,named(key,['最新上架','最近更新','最高人气']));
            assert.equal((await request(src)).entries[0].id,'最近更新');
            assert.equal((await ranking(src,'新作')).entries[0].id,'最新上架');
        }
        if (key === 'nhentai') {
            assert.equal((await ranking(src,'热门')).entries[0].id,'popular');
            assert.equal((await request(src)).entries[0].id,'date');
        }
        if (key === 'ehentai') {
            src.explore = [{title:'eh watched',type:'multiPageComicList',loadNext:()=>{throw Error('personal route called');}}];
            assert.equal((await request(src,{feedId:'explore:0'})).supported,false);
            assert.equal((await request(src,{feedId:'recommend'})).supported,false);
        }
        const catalog = await directory(src);
        for (const raw of options) {
            const value = raw.slice(0, raw.lastIndexOf('-'));
            const selected = catalog.feeds.find(f => f.id === 'ranking:'+value);
            const page = await request(src,{feedId:selected.id,page:2,offset:23});
            assert.equal(page.entries[0].id,value);
            assert.equal(page.entries[0].nativeOrder,24);
        }
    }
}
async function groupedHomes() {
    const src = home('nhentai',page => ({data:page===1 ?
        [{title:'Popular Now',comics:[book('popular')]},{title:'New Uploads',comics:[book('new')]}] :
        [[book('next')]],maxPage:4}), 'mixed');
    const first = await request(src, {feedId:'native'});
    const current = await request(src, {feedId:part(first,'Popular Now').id});
    assert.deepEqual(current.entries.map(b=>b.id),['popular']);
    assert.equal(current.hasMore,false);
    const second = await request(src, {feedId:part(first,'New Uploads').id,page:2});
    assert.equal(second.entries[0].origin,'New Uploads');
    assert.equal(second.catalog.refreshedParts,undefined);
    assert.equal(second.hasMore,true);
    for (const key of ['jm','goda','manhuaren','wnacg']) {
        let rows = [{title:'首页推荐',comics:[book('recommended')]},
            {title:'人气周榜',comics:[book('weekly')]},{title:'近期更新',comics:[book('updated')]}];
        const src = home(key,()=>rows,'multiPartPage');
        const page = await request(src,{feedId:'native'});
        const id = part(page,'人气周榜').id;
        rows.reverse();
        assert.equal((await request(src,{feedId:id})).entries[0].id,'weekly');
        assert.equal((await request(src,{feedId:'recommend'})).entries[0].id,'recommended');
        assert.equal((await request(src)).entries[0].id,'updated');
        assert.deepEqual((await ranking(src,'热门')).entries.map(e=>e.id),['weekly']);
        rows = rows.filter(row=>row.title!=='人气周榜');
        assert.equal((await request(src,{feedId:id})).supported,false);
    }
    const wrapped = named('wnacg',['最新发布']);
    wrapped.explore.push({title:'首页推荐',type:'multiPartPage',
        load:()=>[{title:'最新更新',comics:[book('update')]},{title:'分组',comics:[book('other')]}]});
    assert.equal((await request(wrapped,{feedId:'native'})).catalog.feeds[0].label,'首页');
    assert.equal((await request(wrapped,{feedId:'recommend'})).supported,false);
    const anonymous = named('goda',['']);
    assert.equal((await request(anonymous,{feedId:'recommend'})).supported,false);
    const manwaba = home('manwaba',()=>({'最新更新':[book('genre')],'热门收藏':[book('school')]}));
    manwaba.category = {parts:[{categories:['全部'],categoryParams:['']}]};
    manwaba.categoryComics = {optionList:[{options:['2-全部','0-连载中','1-已完结']},
        {options:['0-全部','1-周一']},{options:['0-更新','1-新作','2-畅销','3-热门','4-收藏']}],
        load:(category,param,options)=>list(options.join('/'))};
    assert.equal((await request(manwaba)).entries[0].id,'2/0/0');
    assert.equal((await ranking(manwaba,'新作')).entries[0].id,'2/0/1');
    assert.equal((await ranking(manwaba,'热门')).entries[0].id,'2/0/3');
    assert.equal((await ranking(manwaba,'完结')).supported,false);
    const genres = await request(manwaba,{feedId:'native'});
    assert.deepEqual(genres.entries.map(e=>e.origin),['玄幻','校园']);
    const h = home('hcomic',()=>[{title:'随机漫画',comics:[book('one')]}],'multiPartPage');
    h.category = {enableRankingPage:false,parts:[{categories:[{label:'全部',target:{page:'category',attributes:{category:'全部'}}}]}]};
    h.categoryComics = {ranking:{options:[],load:()=>{throw Error('stub');}},
        optionList:[{options:['latest-最近更新','random-随机刷新']}],load:(c,p,o)=>list(o[0])};
    assert.equal((await request(h)).entries[0].id,'latest');
    assert.equal((await ranking(h,'热门')).supported,false);
    const hCatalog = await directory(h);
    assert.ok(!hCatalog.feeds.some(f=>f.kind==='ranking' || f.kind==='recommend'));
    const shuffle = sort(hCatalog,'随机刷新');
    assert.equal(shuffle.kind,'random');
    assert.equal((await request(h,{feedId:shuffle.id})).entries[0].id,'random');
    const hHome = await request(h,{feedId:'native'});
    const randomPart = part(hHome,'随机漫画');
    assert.equal(randomPart.kind,'random');
    assert.equal((await request(h,{feedId:randomPart.id})).entries[0].origin,'随机漫画');
    assert.equal((await request(h,{feedId:'recommend'})).supported,false);
    const completed = home('comick', () => ({'精选':[book('finished')], '未完结':[book('unfinished')]}));
    completed.explore[0].title = '完结排行';
    const finished = await ranking(completed,'完结');
    assert.deepEqual(finished.entries.map(e=>[e.id,e.status]),[['finished','完结']]);
    const c = home('comick',()=>({'热门 · 关注排行':[book('home')]}));
    c.discover = {capabilities:{updates:['最新'],ranking:['热门','飙升','新作','完结']},
        load:q=>({entries:[book(q.range)],hasMore:false,supported:true})};
    assert.equal((await ranking(c,'飙升')).entries[0].id,'飙升');
    const preview = await request(c,{feedId:'native'});
    assert.equal((await request(c,{feedId:part(preview,'热门 · 关注排行').id})).entries[0].id,'home');
}
async function randomIsNotCurated() {
    // hasPicks in comicDiscoverMenu checks for kind === 'recommend'. Random feeds
    // must stay selectable without relabelling the source tab or joining picks.
    for (const label of ['随机','隨機漫畫','Random']) {
        const src = named('goda',[label]);
        const catalog = await directory(src);
        assert.equal(catalog.feeds[0].kind,'random');
        assert.equal(catalog.feeds[0].range,null);
        assert.equal((await request(src,{feedId:'native'})).entries[0].origin,label);
        assert.equal((await request(src,{feedId:'recommend'})).supported,false);
    }
    for (const label of ['随机推荐','隨機精選','Random Recommendations']) {
        const src = named('goda',['随机',label]);
        const catalog = await directory(src);
        assert.deepEqual(catalog.feeds.map(f=>[f.label,f.kind]),[[label,'recommend'],['随机','random']]);
        assert.equal((await request(src,{feedId:'recommend'})).entries[0].origin,label);
        assert.equal((await request(src,{feedId:'explore:0'})).entries[0].origin,'随机');
    }
    // JM's anonymous group fallback must not re-admit a labelled random group.
    const grouped = home('jm',()=>({'隨機漫畫':[book('shuffle')]}));
    assert.equal((await request(grouped,{feedId:'recommend'})).supported,false);
    grouped.explore[0].load = ()=>({'隨機漫畫':[book('shuffle')],'隨機推薦':[book('pick')]});
    assert.deepEqual((await request(grouped,{feedId:'recommend'})).entries.map(e=>e.id),['pick']);
}
async function aggregateRecommendationsKeepIndependentPages() {
    const source = home('vomic', () => ({
        '首页推荐': [book('from-home'), book('duplicate')],
        '最新更新': [book('update')],
        '人气榜': [book('chart')]
    }));
    source.explore.push(
        {title:'编辑推荐', type:'multiPageComicList', load:page => ({
            comics:page === 1 ? [book('duplicate'), book('editorial')] : [book('editorial-' + page)],
            maxPage:3
        })},
        {title:'每周精选', type:'multiPageComicList', loadNext:cursor => ({
            comics:[book(cursor || 'weekly')], next:cursor ? null : 'weekly-2'
        })}
    );
    const first = await request(source, {feedId:'recommend'});
    assert.deepEqual(first.entries.map(row => row.id), ['duplicate','editorial','from-home','weekly']);
    const second = await request(source, {feedId:'recommend',page:2,cursor:first.nextCursor});
    assert.deepEqual(second.entries.map(row => row.id), ['editorial-2','weekly-2']);
    assert.notEqual(first.nextCursor, second.nextCursor);
    const third = await request(source, {feedId:'recommend',page:3,cursor:second.nextCursor});
    assert.deepEqual(third.entries.map(row => row.id), ['editorial-3']);
    assert.equal(third.hasMore, false);
}
async function localCatalogues() {
    // Keep the old new/finished identifiers vacant. Only the real editor-picked
    // slot can supply recommended works, independently of the two charts.
    const ai = nativeRanks(named('aimanhua',['最新更新','','','编辑推荐']),['hot-人气榜','week-周读榜']);
    ai.explore[1] = ai.explore[2] = null;
    assert.deepEqual((await directory(ai)).feeds.map(f=>f.label).sort(), ['最新更新','编辑推荐','人气榜','周读榜'].sort());
    for (const index of [1,2]) assert.equal((await request(ai,{feedId:'explore:'+index})).supported,false);
    assert.equal((await request(ai)).entries[0].id,'最新更新');
    assert.equal((await request(ai,{feedId:'recommend'})).entries[0].id,'编辑推荐');
    assert.equal((await ranking(ai,'热门')).entries[0].id,'hot');
    assert.equal((await request(ai,{feedId:'ranking:week'})).entries[0].id,'week');
    for (const [key,labels] of Object.entries({
        bilimanga:['最新更新','点击周榜'],
        nineteen:['最新更新','热门','完结'], xipi:['最新更新','热门','新作','完结'],
        pufei:['点击总榜'], vomic:['vomic 账号','vomic 最新更新']
    })) {
        const src = named(key,labels);
        if (key === 'vomic') {
            src.explore[0].load = () => {throw Error('account entry must not be requested');};
            src.explore[1].load = () => ({comics:[book('__register__'),book('public')],maxPage:1});
            assert.equal((await directory(src)).feeds.length,1);
            assert.deepEqual((await request(src,{feedId:'native'})).entries.map(b=>b.id),['public']);
        }
        if (key !== 'pufei') assert.equal((await request(src)).entries.length,1);
        if (['bilimanga','pufei'].includes(key)) {
            const chart = await ranking(src,'热门');
            assert.equal(chart.entries[0].id,key==='pufei'?'点击总榜':'点击周榜');
            assert.equal(chart.entries[0].clicks,undefined);
        }
        if (key !== 'vomic') assert.equal((await request(src,{feedId:'recommend'})).supported,false);
        for (const feed of (await directory(src)).feeds) {
            const page = await request(src,{feedId:feed.id});
            assert.equal(page.entries.length,1);
        }
    }
}
// Optional drift check: parse declarations only. Never execute source text, methods
// or initializers. Only fixed category/selector labels have meaning to these fixtures.
async function auditDeclarations(rootDir) {
    const names = ['copy_manga','copy_manga_multi_accounts','hot_manga','mxs','picacg','ehentai','nhentai',
        'wnacg','jm','hitomi','comick','manwaba','goda','manhuaren','hcomic','mycomic'];
    const literal = node => node?.type === 'Literal' ? node.value : undefined;
    const property = (obj,key) => obj?.properties?.find(n => (n.key?.name ?? literal(n.key)) === key)?.value;
    const strings = node => {
        if (node?.type === 'CallExpression' && node.callee?.object?.name === 'Object' &&
            ['category_param_dict','homepage_param_dict'].includes(node.arguments[0]?.property?.name)) {
            if (node.arguments[0].property.name === 'homepage_param_dict')
                return node.callee.property.name === 'keys' ? ['已完结'] : ['finish'];
            return node.callee.property.name === 'keys' ? ['全部'] : [''];
        }
        return node?.elements?.map(item => literal(item) ?? literal(property(item,'label'))).filter(x=>typeof x==='string');
    };
    const selector = obj => ({options:strings(property(obj,'options')) || [],
        showWhen:strings(property(obj,'showWhen')), notShowWhen:strings(property(obj,'notShowWhen')),
        default:literal(property(obj,'default'))});
    const summary = [];
    for (const key of names) {
        const raw = fs.readFileSync(path.join(rootDir,key+'.js.txt'),'utf8');
        const ast = ctx.acorn.parse(raw,{ecmaVersion:'latest'});
        const klass = ast.body.find(n=>n.type==='ClassDeclaration' && n.superClass?.name==='ComicSource');
        const field = k => klass.body.body.find(n=>n.key.name===k)?.value;
        assert.equal(literal(field('key')),key);
        const src = {key, isLogged:true};
        src.explore = field('explore').elements.map(entry=>{
            const title = literal(property(entry,'title')) || key;
            const type = literal(property(entry,'type'));
            const page = () => /multiPart|mixed/i.test(type) ? [{title,comics:[book('section')]}] : list('section');
            return {title,type,...(property(entry,'load') ? {load:page}:{loadNext:page})};
        });
        const cat = field('category'), api = field('categoryComics');
        src.category = {enableRankingPage:literal(property(cat,'enableRankingPage')),
            parts:(property(cat,'parts')?.elements || []).map(row=>({
                categories:strings(property(row,'categories')) || [], categoryParams:strings(property(row,'categoryParams')),
                itemType:literal(property(row,'itemType'))
            }))};
        const options = strings(property(property(api,'ranking'),'options')) || [];
        src.categoryComics = {optionList:property(api,'optionList')?.elements?.map(selector),
            ...property(api,'load') ? {load:()=>list('category')} : {},
            ...property(api,'ranking') ? {ranking:{options,load:()=>list('rank')}} : {}};
        if (key === 'mxs' || key === 'jm') {
            const optionLoader = property(api,'optionLoader');
            const labels = [];
            function inspect(node) {
                if (!node || typeof node !== 'object') return;
                if (node.type==='ObjectExpression') {
                    const values = selector(node);
                    if (values.options.includes(key==='mxs'?'new-新书榜':'mr-最新')) labels.push(values);
                }
                for (const v of Object.values(node)) if (typeof v === 'object') inspect(v);
            }
            inspect(optionLoader);
            assert.equal(labels.length,1,key);
            src.categoryComics.optionLoader = async c =>
                (c === '排行榜' || c === '最新A漫') ? labels : [];
        }
        const catalog = await directory(src);
        assert.ok(catalog.feeds.length,key);
        assert.equal(catalog.feeds.filter(f=>f.type==='ranking').length,options.length,key);
        if (key.startsWith('copy_manga') || key==='hot_manga') {
            assert.equal(catalog.feeds.filter(f=>f.type==='categoryFeed' && f.label.includes(' · ')).length,8,key);
        }
        if (key==='mxs') assert.ok(sort(catalog,'推荐榜'));
        for (const f of catalog.feeds) {
            if (f.kind === 'personal') continue;
            const page = await request(src,{feedId:f.id});
            assert.ok(page.supported && page.entries.length===1,key+' '+f.id);
        }
        summary.push(key+':'+catalog.feeds.length);
    }
    console.log('PASS: 16 read-only upstream declarations + fixture dispatch, before app-specific script repairs. '+summary.join(' '));
}
(async()=>{
    await categoryCharts();
    await sourceRanks();
    await groupedHomes();
    await randomIsNotCurated();
    await aggregateRecommendationsKeepIndependentPages();
    await localCatalogues();
    assert.equal(keys.size,22);
    if (process.argv[2]) await auditDeclarations(process.argv[2]);
    console.log('PASS: '+checks+' offline discovery calls across '+keys.size+' JS source profiles. No live availability claim.');
})().catch(error=>{console.error(error);process.exitCode=1;});
