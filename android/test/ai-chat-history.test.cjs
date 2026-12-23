'use strict';

const assert = require('node:assert/strict');
const {
    buildAiMarkdown, findHistoryToolContent, toolCallOccurrence, toolResultCopyText,
    exitCodeKnown, historyTextFromResult, toolStatusMarkdown
} = require('../app/src/main/assets/www/app.js');

function call(id, command, sessionId, connectionId) {
    return { id, command, explanation: '', sessionId, connectionId };
}
function assistant(entryIndex, id, command, sessionId, connectionId) {
    const c = call(id, command, sessionId, connectionId);
    return {
        type: 'assistant', content: '', sessionId, connectionId,
        tools: [{ call: c, status: 'done' }]
    };
}
function result(id, content, sessionId, connectionId) {
    return { role: 'tool', toolCallId: id, content, sessionId, connectionId };
}
function historyFor(entries) {
    return entries.flatMap(entry => (entry.tools || []).map(tool => {
        const c = tool.call;
        return result(c.id, 'output:' + c.command, entry.sessionId, entry.connectionId);
    }));
}
function exportedResults(markdown) {
    return [...markdown.matchAll(/结果说明：\n\n([^\n]+)/g)].map(m => m[1]);
}
function copyFor(entries, history, ei, ti = 0) {
    const entry = entries[ei];
    const tool = entry.tools[ti];
    const occurrence = toolCallOccurrence(entries, ei, ti);
    return toolResultCopyText(entry, tool, history, occurrence);
}

// Same session and same ID in successive assistant turns: FIFO, not last result.
{
    const entries = [
        assistant(0, 'toolu_0', 'first', 's-a', 'c-a'),
        assistant(1, 'toolu_0', 'second', 's-a', 'c-a')
    ];
    const history = historyFor(entries);
    assert.equal(toolCallOccurrence(entries, 0, 0), 0);
    assert.equal(toolCallOccurrence(entries, 1, 0), 1);
    assert.equal(copyFor(entries, history, 0), 'output:first');
    assert.equal(copyFor(entries, history, 1), 'output:second');
    const md1 = buildAiMarkdown(entries, history);
    const md2 = buildAiMarkdown(entries, history);
    assert.deepEqual(exportedResults(md1), ['output:first', 'output:second']);
    assert.equal(md2, md1, 'repeated export is stable and does not consume queues');
}

// A/B same ID must have independent occurrence counters and never cross hosts.
{
    const entries = [
        assistant(0, 'call-1', 'a1', 's-a', 'c-a'),
        assistant(1, 'call-1', 'b1', 's-b', 'c-b'),
        assistant(2, 'call-1', 'a2', 's-a', 'c-a')
    ];
    const history = historyFor(entries);
    assert.equal(toolCallOccurrence(entries, 0, 0), 0);
    assert.equal(toolCallOccurrence(entries, 1, 0), 0);
    assert.equal(toolCallOccurrence(entries, 2, 0), 1);
    assert.equal(copyFor(entries, history, 0), 'output:a1');
    assert.equal(copyFor(entries, history, 1), 'output:b1');
    assert.equal(copyFor(entries, history, 2), 'output:a2');
    assert.deepEqual(exportedResults(buildAiMarkdown(entries, history)),
        ['output:a1', 'output:b1', 'output:a2']);
}

// Multiple calls with duplicate IDs in one assistant turn also preserve order.
{
    const first = assistant(0, 'dup', 'one', 's-a', 'c-a');
    const second = assistant(1, 'other', 'middle', 's-a', 'c-a');
    const third = assistant(2, 'dup', 'two', 's-a', 'c-a');
    const entries = [first, second, third];
    const history = historyFor(entries);
    assert.equal(copyFor(entries, history, 0), 'output:one');
    assert.equal(copyFor(entries, history, 2), 'output:two');
}

// Legacy calls/results without scope metadata remain compatible; explicit other
// sessions are still excluded.
{
    const legacyCall = { id: 'old-1', command: 'old' };
    const legacyEntry = { type: 'assistant', content: '', tools: [{ call: legacyCall }] };
    const history = [result('old-1', 'legacy output', null, null)];
    assert.equal(findHistoryToolContent(history, 'old-1', legacyEntry, legacyCall),
        'legacy output');
    assert.equal(findHistoryToolContent([result('old-1', 'other host', 's-b', 'c-b')],
        'old-1', { sessionId: 's-a', connectionId: 'c-a' },
        call('old-1', 'old', 's-a', 'c-a')), '');
    assert.equal(findHistoryToolContent(history, 'old-1',
        { sessionId: 's-a', connectionId: 'c-a' },
        call('old-1', 'old', 's-a', 'c-a')), 'legacy output');
}

// Direct legacy four-argument calls retain occurrence zero.
{
    const entry = { sessionId: 's-a', connectionId: 'c-a' };
    const c = call('same', 'x', 's-a', 'c-a');
    const history = [result('same', 'zero', 's-a', 'c-a'), result('same', 'one', 's-a', 'c-a')];
    assert.equal(findHistoryToolContent(history, 'same', entry, c), 'zero');
}

// Network devices may close an exec channel without an exit status (-1).
{
    const unknown = { exitCode: -1, output: 'display version output', timedOut: false, durationMs: 25 };
    assert.equal(exitCodeKnown(unknown), false);
    assert.equal(exitCodeKnown({ exitCode: 0 }), true);
    assert.equal(historyTextFromResult(unknown),
        'exit code: unknown\ndisplay version output');
    const tool = { status: 'done', result: unknown };
    assert.match(toolStatusMarkdown(tool), /已结束，退出码未知/);
    assert.doesNotMatch(toolStatusMarkdown(tool), /执行失败/);
    assert.match(toolStatusMarkdown({
        status: 'done', result: { ...unknown, exitCode: 2 }
    }), /执行失败；exit 2/);
}

console.log('Android history matching regression tests passed (6 groups).');
