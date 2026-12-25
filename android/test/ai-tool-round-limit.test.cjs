'use strict';

const assert = require('node:assert/strict');
const {
    countAiToolRounds,
    aiToolRoundLimitMessage,
    normalizeCommandTimeoutSeconds,
    AI_MAX_TOOL_ROUNDS
} = require('../app/src/main/assets/www/app.js');

assert.equal(AI_MAX_TOOL_ROUNDS, 50);

const call = (id, command, sessionId) => ({ id, command, sessionId });
const assistant = (id, command, sessionId) => ({
    role: 'assistant',
    sessionId,
    toolCalls: [call(id, command, sessionId)]
});

assert.equal(countAiToolRounds(null), 0);
assert.equal(countAiToolRounds([
    { role: 'user', content: '检查磁盘' },
    { role: 'assistant', content: '好的', toolCalls: [] },
    assistant('c1', 'df -h', 's-a')
]), 1);

// A batch with multiple tool calls in one assistant reply is one round.
assert.equal(countAiToolRounds([
    { role: 'assistant', sessionId: 's-a', toolCalls: [
        call('c1', 'df -h', 's-a'),
        call('c2', 'free -m', 's-a')
    ] }
]), 1);

// Only count the requested session when metadata is present.
assert.equal(countAiToolRounds([
    assistant('c1', 'df -h', 's-a'),
    assistant('c2', 'free -m', 's-b')
], 's-a'), 1);

assert.match(aiToolRoundLimitMessage(AI_MAX_TOOL_ROUNDS), /50 轮/);
assert.match(aiToolRoundLimitMessage(AI_MAX_TOOL_ROUNDS), /开始新的对话/);

assert.equal(normalizeCommandTimeoutSeconds(null, 60), 60);
assert.equal(normalizeCommandTimeoutSeconds('', 60), 60);
assert.equal(normalizeCommandTimeoutSeconds('120', 60), 120);
assert.equal(normalizeCommandTimeoutSeconds('0', 60), 1);
assert.equal(normalizeCommandTimeoutSeconds('-30', 60), 1);
assert.equal(normalizeCommandTimeoutSeconds('999', 60), 300);
assert.equal(normalizeCommandTimeoutSeconds('abc', 60), null);
assert.equal(normalizeCommandTimeoutSeconds('12', 'bad'), 12);

console.log('Android AI tool round/timeout limit tests passed.');
