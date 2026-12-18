'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = rel => fs.readFileSync(path.join(__dirname, '..', 'app/src/main', rel), 'utf8');
// Pull the actual Kotlin-generated QuickJS glue, not an imitation of its cache invalidation.
const kotlin = read('java/com/example/source/js/JsComicSource.kt');
const wrapper = kotlin.match(/"""(\(async \(\) => \{\s*const key = \$json;[\s\S]*?return await \(\$jsCall\);\s*\}\)\(\))""".trimIndent\(\)/);
assert.ok(wrapper, "production rule-snapshot QuickJS wrapper not found");
const discover = read('assets/venera/discover_bridge.js');

test('same bundled source invalidates old dynamic categories on actual managed rule change only', async () => {
    const context = vm.createContext({
        src: {
            key: 'aimanhua',
            isLogged: true,
            calls: 0,
            category: {parts: [{
                name: '题材',
                type: 'dynamic',
                loader() {
                    this.calls++;
                    const label = this.__cialloRules.discoverCategoryScopeClass;
                    return [{label, target: {page:'category', attributes:{category:label,param:'/category/tags/'+label}}}];
                },
            }]},
            categoryComics: {load() { return []; }},
        },
    });
    vm.runInContext(discover, context);
    async function catalog(label) {
        const profile = JSON.stringify({discoverCategoryScopeClass: label});
        const actualGlue = wrapper[1]
            .replace('$json', JSON.stringify(profile))
            .replace('$jsCall', '__cialloDiscover(src, {"catalogOnly":true,"resolveDynamic":true})');
        const results = await vm.runInContext(actualGlue, context);
        return Array.from(results.categories, category => category.label);
    }
    assert.deepEqual(await catalog('genres-alpha'), ['genres-alpha']);
    assert.deepEqual(await catalog('genres-alpha'), ['genres-alpha']);
    assert.equal(context.src.calls, 1, 'same revision should retain the existing category cache');
    assert.deepEqual(await catalog('genres-beta'), ['genres-beta']);
    assert.deepEqual(await catalog('genres-beta'), ['genres-beta']);
    assert.equal(context.src.calls, 2, 'new rules regenerate categories exactly once');
    assert.equal(context.src.isLogged, true, 'new rules must not change the source login');
});
