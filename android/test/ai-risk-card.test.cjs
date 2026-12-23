'use strict';

const assert = require('node:assert/strict');
const {
    assessCommandRisk, unknownCommandRisk, toolRiskHtml
} = require('../app/src/main/assets/www/app.js');

// The WebView bridge is synchronous and local. Missing or broken analysis must
// fail closed rather than making a command look safe.
{
    delete global.window.LshellNative;
    const fallback = assessCommandRisk('df -h');
    assert.equal(fallback.level, 'L2');
    assert.equal(fallback.requiresExtraConfirmation, false);
    assert.match(toolRiskHtml({ risk: fallback }), /风险 L2/);

    global.window.LshellNative = {
        assessCommandRisk() { return '{not valid json'; }
    };
    assert.equal(assessCommandRisk('df -h').level, 'L2');

    global.window.LshellNative = {
        assessCommandRisk() { return JSON.stringify({ level: 'L4', label: '破坏性风险', reasons: ['删除 /'] }); }
    };
    const critical = assessCommandRisk('rm -rf /');
    assert.equal(critical.level, 'L4');
    assert.equal(critical.requiresExtraConfirmation, true);
    assert.match(toolRiskHtml({ risk: critical }), /risk-l4/);
}

// Native-provided labels and reasons are remote/untrusted for rendering purposes.
{
    const html = toolRiskHtml({
        risk: {
            level: 'L3', label: '<img src=x onerror=alert(1)>',
            reasons: ['<script>alert(1)</script>'], requiresExtraConfirmation: false
        }
    });
    assert.doesNotMatch(html, /<img|<script/i);
    assert.match(html, /&lt;script&gt;/);
    assert.match(html, /不会自动执行/);
}

assert.equal(unknownCommandRisk().matchedRules.includes('ANALYZER_UNAVAILABLE'), true);
console.log('Android risk card regression tests passed (3 groups).');
