'use strict';

const assert = require('node:assert/strict');
const test = require('node:test');
const {
    aiTargetFromConnection,
    aiTargetCandidates,
    aiTargetKey,
    formatAiMention,
    containsExplicitAiMentionInCandidates,
    resolveAiTargetFromText
} = require('../app/src/main/assets/www/app.js');

const connA = { id: 'c-a', name: '未打开A', host: 'a.example', port: 22, username: 'ops', group: '默认' };
const connB = { id: 'c-b', name: '当前B', host: 'b.example', port: 22, username: 'ops', group: '默认' };

test('@ 候选同时包含在线会话和已保存但未打开的连接', () => {
    const activeB = aiTargetFromConnection(connB, { sessionId: 's-b' });
    const candidates = aiTargetCandidates([connA, connB], activeB, new Map());

    assert.equal(candidates.length, 2);
    assert.equal(candidates[0].sessionId, 's-b');
    assert.equal(candidates[0].savedOnly, false);
    assert.equal(candidates[1].connectionId, 'c-a');
    assert.equal(candidates[1].sessionId, null);
    assert.equal(candidates[1].savedOnly, true);
});

test('已保存连接可被 @ 解析且不会回退到当前 B', () => {
    const savedA = aiTargetFromConnection(connA);
    const onlineB = aiTargetFromConnection(connB, { sessionId: 's-b' });
    const candidates = [savedA, onlineB];

    const resolved = resolveAiTargetFromText('@未打开A 查询版本', candidates, onlineB);

    assert.equal(resolved, savedA);
    assert.equal(resolved.savedOnly, true);
    assert.equal(aiTargetKey(resolved), 'c:c-a');
    assert.equal(containsExplicitAiMentionInCandidates('请检查 @未打开A 的版本', candidates), true);
});

test('无 @ 时仍跟随当前目标，显式 @ 不会被当前目标替代', () => {
    const savedA = aiTargetFromConnection(connA);
    const onlineB = aiTargetFromConnection(connB, { sessionId: 's-b' });
    const candidates = [savedA, onlineB];

    assert.equal(resolveAiTargetFromText('普通查询', candidates, onlineB), onlineB);
    assert.equal(resolveAiTargetFromText('@未打开A 普通查询', candidates, onlineB), savedA);
});

test('一条消息不能指定两个不同连接', () => {
    const savedA = aiTargetFromConnection(connA);
    const onlineB = aiTargetFromConnection(connB, { sessionId: 's-b' });

    assert.throws(
        () => resolveAiTargetFromText('@未打开A 和 @当前B 分别执行', [savedA, onlineB], onlineB),
        /只能指定一个目标/
    );
});

test('未知 @ 给出可操作错误且不静默改发', () => {
    const onlineB = aiTargetFromConnection(connB, { sessionId: 's-b' });

    assert.throws(
        () => resolveAiTargetFromText('@不存在 检查', [onlineB], onlineB),
        /未找到已保存或已连接/
    );
});

test('同名连接使用描述消歧并保持稳定键', () => {
    const first = aiTargetFromConnection(
        { id: 'c-1', name: '核心交换机', host: '10.0.0.1', port: 22, username: 'admin' },
        { sessionId: 's-1' }
    );
    const second = aiTargetFromConnection(
        { id: 'c-2', name: '核心交换机', host: '10.0.0.2', port: 22, username: 'admin' }
    );
    const candidates = [first, second];
    const mention = formatAiMention(second, candidates);

    assert.match(mention, /10\.0\.0\.2/);
    assert.equal(resolveAiTargetFromText(mention + ' 查看版本', candidates, first), second);
});
