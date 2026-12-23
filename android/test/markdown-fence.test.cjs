'use strict';

const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const sameBlocks = (actual, expected, label) =>
    assert.equal(JSON.stringify(actual), JSON.stringify(expected), label);

const file = path.join(__dirname, '../app/src/main/assets/www/app.js');
const source = fs.readFileSync(file, 'utf8');
const start = source.indexOf('function replaceFencedCodeBlocks');
const end = source.indexOf('function copyButtonHtml', start);
assert.ok(start >= 0 && end > start, 'fence functions found');
const context = {};
vm.createContext(context);
vm.runInContext(source.slice(start, end) + `
globalThis.extract = extractMarkdownCodeBlocks;
globalThis.replaceBlocks = replaceFencedCodeBlocks;
`, context);

sameBlocks(context.extract('```bash\necho one\necho two\n```'),
    ['echo one\necho two'], 'ordinary triple fence');

const multiple = 'before\n```a\none\n```\nbetween\n```b\ntwo\n```\nafter';
sameBlocks(context.extract(multiple), ['one', 'two'], 'multiple blocks');
let replaced = context.replaceBlocks(multiple, code => '<' + code + '>');
assert.equal(replaced, 'before\n<one>\nbetween\n<two>\nafter',
    'text around blocks preserved');

const four = '````md\n```js\nconst x = 1;\n```\n````';
sameBlocks(context.extract(four), ['```js\nconst x = 1;\n```'],
    'four-backtick outer fence ignores triple inner fence');

const five = '`````text\n````\ninner\n````\n`````';
sameBlocks(context.extract(five), ['````\ninner\n````'],
    'five-backtick outer fence ignores four inner fence');

const shorterRun = '````text\n```\nstill code\n```\n````';
sameBlocks(context.extract(shorterRun), ['```\nstill code\n```'],
    'shorter closing run does not terminate longer opener');

sameBlocks(context.extract('```js\r\nconst x = 1;\r\n```'),
    ['const x = 1;'], 'CRLF normalized');

for (let i = 0; i < 5; i++) {
    sameBlocks(context.extract(four), ['```js\nconst x = 1;\n```'],
        'repeated calls have no regex lastIndex state');
}

const renderStart = source.indexOf('function renderInlineMd');
const renderEnd = source.indexOf('function renderAiMention', renderStart);
const renderContext = {
    esc: value => String(value).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'),
    copyButtonHtml: (kind, entryIndex, extra) =>
        '<button data-chat-copy="' + kind + '" data-e="' + entryIndex + '"' + (extra || '') + '></button>'
};
vm.createContext(renderContext);
vm.runInContext(source.slice(renderStart, renderEnd) + '\nglobalThis.render = renderMarkdown;', renderContext);
const html = renderContext.render(four, 7);
assert.equal((html.match(/class="md-code-block"/g) || []).length, 1,
    'outer fence renders exactly one block');
assert.ok(html.includes('data-code="0"'), 'copy button points to the only block');
assert.ok(html.includes('```js\nconst x = 1;\n```'), 'rendered code keeps inner triple fence');
assert.ok(!html.includes('CODE0'), 'placeholders are consumed');

console.log('Android fence regression tests passed (9 groups).');
