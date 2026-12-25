'use strict';

const assert = require('node:assert/strict');
const test = require('node:test');
const { aiMentionAcceptsKey, aiComposerCanCancel, aiComposerHint } = require('../app/src/main/assets/www/app.js');

test('Enter and Tab accept the active mention', () => {
    assert.equal(aiMentionAcceptsKey({ key: 'Enter', shiftKey: false }), true);
    assert.equal(aiMentionAcceptsKey({ key: 'Tab', shiftKey: false }), true);
});

test('Shift+Enter stays a newline while mention suggestions are open', () => {
    assert.equal(aiMentionAcceptsKey({ key: 'Enter', shiftKey: true }), false);
});

test('other keys are not handled as mention acceptance', () => {
    assert.equal(aiMentionAcceptsKey({ key: 'Escape', shiftKey: false }), false);
    assert.equal(aiMentionAcceptsKey({ key: 'ArrowDown', shiftKey: false }), false);
});

test('composer becomes a cancel control while waiting for AI or approval', () => {
    assert.equal(aiComposerCanCancel(false, false, false), false);
    assert.equal(aiComposerCanCancel(true, false, false), true);
    assert.equal(aiComposerCanCancel(false, true, false), true);
    assert.equal(aiComposerCanCancel(false, true, true), false);
    assert.match(aiComposerHint(false, false, true, false, true, false), /取消等待/);
    assert.match(aiComposerHint(false, false, true, false, false, true), /不能从输入框取消/);
    assert.match(aiComposerHint(false, true, true, false, false, false), /发送消息或批准命令时才会连接/);
});
