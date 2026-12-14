// Offline bridge checks. Only app-owned JS and synthetic fixtures are evaluated.
// No downloaded source code, device, account, or outbound traffic is used.
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const test = require('node:test');
const root = path.resolve(__dirname, '..');
const read = name => fs.readFileSync(path.join(root, name), 'utf8').replace(/\r\n/g, '\n');
const java = 'app/src/main/java/com/example/source/js/';
const runtime = read('app/src/main/assets/venera/source_responses.js');
const repo = read(java + 'JsSourceRepo.kt');
const engine = read(java + 'JsSourceEngine.kt');
const wrapper = engine.split('suspend fun call(jsCall: String)')[1].split('val code = """')[1].split('""".trimIndent()')[0];

test('import preview reads capabilities from syntax alone, including cursor-only and dynamic fields', () => {
    const source = read(java + 'ImportedComicSources.kt').split('private const val INSPECT = """')[1].split('"""')[0];
    const inspect = vm.runInNewContext(source, {acorn:require(path.join(root,'app/src/main/assets/js_safety/acorn.js'))});
    for (const [members, search, login] of [
        ['search = {}; account = {loginWithWebview:{}};', false, false],
        ['search = {load:null}; account = {login:false};', false, false],
        ['search = {loadNext:async()=>{}}; account = {login(){}};', true, true],
        ['get search(){throw Error()}; account = supplied;', true, true],
        ['search = {...shared}; account = {__proto__:base};', true, true]
    ]) {
        const result = JSON.parse(inspect("throw Error('must not run'); class A extends ComicSource { key='fixture'; name='Fixture'; " + members + ' }'));
        assert.equal(result.hasSearch, search);
        assert.equal(!!result.hasAccount, login);
    }
});

function environment() {
    const context = vm.createContext({});
    vm.runInContext(runtime, context);
    return context;
}
function invoke(ctx, expression) {
    const body = wrapper.replace('$jsCall', () => expression);
    return vm.runInContext('(async () => ' + body.trim().replace(/;$/, '') + ')()', ctx)
        .then(JSON.parse);
}
function fixture(optionList, cursorOnly = false) {
    const ctx = environment();
    const api = cursorOnly ? 'loadNext' : 'load';
    const script = [
        "globalThis.__veneraSrc = { name:'Fixture', search: {",
        'optionList:' + JSON.stringify(optionList) + ',',
        api + '(keyword, options, position) {',
        "if (this.name !== 'Fixture') throw Error('bad binding');",
        "return {comics:[{id:'book',title:keyword}], options, position};",
        '} }, comic: {',
        "loadInfo(){return {title:'Fixture',chapters: new Map([['V1', new Map([['ep2','Second'], ['ep1','First']])]])}}," ,
        "loadEp(book,ep){return {images:['https://cdn.invalid/'+book+'/'+ep+'/1.png','https://cdn.invalid/'+book+'/'+ep+'/2.png']}}",
        '} };'
    ].join('\n');
    vm.runInContext(script, ctx);
    return ctx;
}

test('standard page-one search uses the advertised sort key and preserves the book and episode identifiers', async () => {
    for (const [option, expected] of [['mr-最新', 'mr'], ['dd-New to old', 'dd'], ['-全部', ''], ['-id-最新上架', '-id']]) {
        const ctx = fixture([{options: [option]}]);
        const hit = await invoke(ctx, "CialloSourceResponse.search(src, 'Original fixture')");
        assert.equal(hit.ok, true);
        assert.deepEqual(hit.data.options, [expected]);
        assert.equal(hit.data.position, 1);
        const book = hit.data.comics[0].id;
        const info = await invoke(ctx, 'src.comic.loadInfo.call(src,' + JSON.stringify(book) + ')');
        assert.deepEqual(info.data.chapters, [
            {id: 'ep2', title: 'Second', group: 'V1'}, {id: 'ep1', title: 'First', group: 'V1'}
        ]);
        const episode = info.data.chapters[0].id;
        const pages = await invoke(ctx, 'src.comic.loadEp.call(src,' + JSON.stringify(book) + ',' + JSON.stringify(episode) + ')');
        assert.deepEqual(pages.data.images, ['https://cdn.invalid/book/ep2/1.png', 'https://cdn.invalid/book/ep2/2.png']);
    }
});

test('cursor-only search receives a null initial cursor and JSON-encoded multi-select defaults', async () => {
    const ctx = fixture([{default:['0','1']}, {options:['-<none>']}, {options:['-<none>']}], true);
    const result = await invoke(ctx, "CialloSourceResponse.search(src, 'fixture')");
    assert.deepEqual(result.data.options, ['["0","1"]', '', '']);
    assert.equal(result.data.position, null);
});

test('async imported option definitions keep explicit defaults, zero, false and option values', async () => {
    const ctx = fixture([]);
    vm.runInContext("globalThis.__veneraSrc.search.optionList = async () => [{default:0},{default:false},{defaultValue:'test'},{options:[{value:'item'}]},{}]", ctx);
    const result = await invoke(ctx, "CialloSourceResponse.search(src, 'fixture')");
    assert.deepEqual(result.data.options, ['0','false','test','item',null]);
});

test('expired mock accounts stop without replaying credentials or reporting success', async () => {
    const ctx = fixture([{options:['dd-New to old']}]);
    vm.runInContext([
        'globalThis.replayed = false;',
        'globalThis.__veneraSrc.account = {reLogin: async () => { replayed = true; return true; }};',
        "CialloSourceResponse.install(globalThis.__veneraSrc, 'picacg');"
    ].join('\n'), ctx);
    const result = await invoke(ctx, 'src.account.reLogin()');
    assert.equal(result.ok, false);
    assert.match(result.error, /Login expired/);
    assert.equal(ctx.replayed, false);
    assert.equal(repo.includes("this.saveData('account', [account, pwd])"), false);
});

test('an unavailable search API returns an explicit error, never a fabricated empty list', async () => {
    const ctx = environment();
    vm.runInContext('globalThis.__veneraSrc = {search:{}}', ctx);
    const result = await invoke(ctx, "CialloSourceResponse.search(src, 'fixture')");
    assert.equal(result.ok, false);
    assert.match(result.error, /未提供搜索接口/);
});

// Use the app's real Kotlin-embedded WNACG parser against a tiny DOM stand-in.
function homeFixture(mode) {
    const source = repo.split('private fun patchWnacgDiscovery')[1].split('private fun patchDiscoverSource')[0];
    const snippet = name => source.split('val ' + name + ' = """')[1].split('""".trimIndent()')[0];
    const latest = source.match(/val latest = "([^"]+)"/)[1];
    const browse = snippet('browse').replace(latest + '];', latest + ',\n' + snippet('home'));
    const ctx = environment();
    let disposals = 0;
    const link = {attributes:{href:'/photos-index-aid-17.html'},querySelector:()=>({attributes:{'data-src':'//cdn.invalid/17.jpg'}})};
    const row = {querySelector(selector) {
        if (selector.startsWith('a[href')) return link;
        if (selector.startsWith('div.info >')) return {text:'Original fixture'};
        return null;
    }};
    const skipped = {querySelector: () => null};
    const headings = ['Recent','Invalid','Other'].map((text, i) => ({
        querySelector: selector => selector === 'div.title_h2' ? {text}
            : i === 0 ? {attributes:{href:'/albums/first'}} : null
    }));
    const blocks = [[row,skipped],[skipped],[row]].map(rows => ({querySelectorAll:()=>rows}));
    ctx.Network = {get: async url => ({status:mode === 'denied' ? 403 : 200, body:url})};
    ctx.HtmlDocument = class {
        querySelectorAll(selector) {
            if (selector === 'div.title_sort') return headings;
            if (selector === 'div.bodywrap') return mode === 'mismatch' ? [] : blocks;
            if (selector.startsWith('.gallary_wrap')) return [row,skipped];
            return [];
        }
        dispose() { disposals++; }
    };
    vm.runInContext("globalThis.__veneraSrc = new (class { baseUrl='https://site.invalid';\n" + browse + '\n})();', ctx);
    return {ctx, disposals:()=>disposals};
}

test('latest remains feed zero; the homepage keeps only genuine nonempty sections and releases the document', async () => {
    const home = homeFixture('ok');
    const latest = await invoke(home.ctx, 'src.explore[0].load(1)');
    assert.equal(latest.data.comics[0].id, '17');
    const feed = await invoke(home.ctx, 'src.explore[1].load(null)');
    assert.equal(feed.ok, true);
    assert.deepEqual(feed.data.map(group => group.title), ['Recent','Other']);
    assert.equal(feed.data[0].comics.length, 1);
    assert.equal(feed.data[0].comics[0].cover, 'https://cdn.invalid/17.jpg');
    assert.equal(feed.data[0].viewMore, 'category:Recent@/albums/first');
    assert.equal(feed.data[1].viewMore, undefined);
    assert.equal(home.disposals(), 2);
});

test('malformed homepage groups and access denials never become made-up recommendations', async () => {
    for (const mode of ['mismatch','denied']) {
        const home = homeFixture(mode);
        const result = await invoke(home.ctx, 'src.explore[1].load(null)');
        assert.equal(result.ok, false);
        assert.equal(home.disposals(), mode === 'mismatch' ? 1 : 0);
    }
});
