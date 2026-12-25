'use strict';

const assert = require('node:assert/strict');
const test = require('node:test');
const {
    parseOsc7Payload,
    createOsc7State,
    feedOsc7,
    resolveInitialRemoteDir,
    uploadNeedsConfirmation
} = require('../app/src/main/assets/www/app.js');

test('解析 OSC 7 的空主机 file URI、主机 URI 和 URL 编码', () => {
    assert.equal(parseOsc7Payload('7;file:///var/log'), '/var/log');
    assert.equal(parseOsc7Payload('7;file://server.example/etc/nginx'), '/etc/nginx');
    assert.equal(parseOsc7Payload('7;file:///home/liuzh/%E9%A1%B9%E7%9B%AE'), '/home/liuzh/项目');
    assert.equal(parseOsc7Payload('7;file:///var/tmp/../log/./'), '/var/log');
});

test('忽略其他 OSC 和非绝对路径', () => {
    assert.equal(parseOsc7Payload('0;Terminal Title'), null);
    assert.equal(parseOsc7Payload('7;relative/path'), null);
    assert.equal(parseOsc7Payload('7;'), null);
    assert.equal(parseOsc7Payload(null), null);
});

test('流式解析可跨读取块到达的 BEL 与 ST 序列', () => {
    const bel = createOsc7State();
    const full = 'prefix\u001B]7;file:///var/log\u0007suffix';
    assert.equal(feedOsc7(bel, full.slice(0, 10)), null);
    assert.equal(feedOsc7(bel, full.slice(10, 19)), null);
    assert.equal(feedOsc7(bel, full.slice(19)), '/var/log');

    const st = createOsc7State();
    const stFull = '\u001B]7;file:///home\u001B\\';
    assert.equal(feedOsc7(st, stFull.slice(0, stFull.length - 1)), null);
    assert.equal(feedOsc7(st, stFull.slice(-1)), '/home');
});

test('初始目录只接受终端上报的绝对路径，未知家目录仍需确认', () => {
    assert.equal(resolveInitialRemoteDir('/srv/app'), '/srv/app');
    assert.equal(resolveInitialRemoteDir(null), null);
    assert.equal(resolveInitialRemoteDir('relative'), null);

    assert.equal(uploadNeedsConfirmation(false, '/home/ops'), true);
    assert.equal(uploadNeedsConfirmation(true, null), true);
    assert.equal(uploadNeedsConfirmation(true, '/var/log'), false);
});
