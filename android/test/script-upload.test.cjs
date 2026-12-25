'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const appPath = path.join(__dirname, '../app/src/main/assets/www/app.js');
const app = require(appPath);

test('Android 脚本上传纯函数归一文件名和远程绝对路径', () => {
    assert.equal(app.defaultScriptFileName('bash'), 'script.sh');
    assert.equal(app.defaultScriptFileName('Python'), 'script.py');
    assert.equal(app.defaultScriptFileName('unknown'), 'script.sh');

    assert.equal(app.sanitizeRemoteFileName('  ../a/b check.sh\r\n'), 'b check.sh');
    assert.equal(app.sanitizeRemoteFileName(''), 'script.sh');
    assert.equal(app.normalizeRemoteDirectory('srv/scripts/./a/..'), '/srv/scripts');
    assert.equal(app.normalizeRemoteDirectory(''), '/');
    assert.equal(app.joinRemotePath('srv/scripts', 'check.sh'), '/srv/scripts/check.sh');
    assert.equal(app.utf8ByteLength('echo ok\n'), 8);
});

test('代码块渲染包含上传按钮和代码索引', () => {
    const source = fs.readFileSync(appPath, 'utf8');
    const start = source.indexOf('function renderInlineMd');
    const end = source.indexOf('function renderAiMention', start);
    const context = {
        esc: value => String(value)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;'),
        copyButtonHtml: (kind, entryIndex, extra) =>
            '<button data-chat-copy="' + kind + '" data-e="' + entryIndex + '"' + (extra || '') + '></button>'
    };
    vm.createContext(context);
    vm.runInContext(source.slice(start, end) + '\nglobalThis.render = renderMarkdown;', context);

    const html = context.render('```bash\necho ok\n```', 3);
    assert.match(html, /data-chat-upload-code="0"/);
    assert.match(html, /data-e="3"/);
    assert.match(html, /上传脚本/);
});

test('上传目标优先使用消息绑定会话，本地入口使用当前 AI 目标', async () => {
    let opened = false;
    const bound = await app.resolveScriptUploadTarget(
        { sessionId: 's1', connectionId: 'c1' },
        { sessionId: 'current' },
        async () => { opened = true; return { sessionId: 'x' }; }
    );
    assert.equal(bound.sessionId, 's1');
    assert.equal(opened, false);

    const local = await app.resolveScriptUploadTarget(
        null,
        { sessionId: 's2', connectionId: 'c2', name: 'Web' },
        async () => { throw new Error('不应打开新会话'); }
    );
    assert.equal(local.sessionId, 's2');
    assert.equal(local.name, 'Web');

    await assert.rejects(
        app.resolveScriptUploadTarget(null, null, async () => {})
    );
});

test('上传后执行命令使用安全引号，并在勾选执行位时先 chmod', () => {
    assert.equal(app.shellQuote("/srv/a'b.sh"), "'/srv/a'\\''b.sh'");
    assert.equal(app.uploadedScriptRunCommand('/srv/a b.sh', false), "'/srv/a b.sh'");
    assert.equal(app.uploadedScriptRunCommand('/srv/a b.sh', true),
        "chmod +x '/srv/a b.sh' && '/srv/a b.sh'");
});

test('AI 面板包含本地脚本入口，选择结果进入同一上传预览', () => {
    const html = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/www/index.html'), 'utf8');
    assert.match(html, /id="ai-upload-local-script"/);

    const source = fs.readFileSync(appPath, 'utf8');
    assert.match(source, /function openLocalScriptForUpload/);
    assert.match(source, /bridge\.pickScript\(\)/);
    assert.match(source, /window\.__scriptPickEvent/);
    assert.match(source, /openScriptUploadPreview\(/);
    assert.match(source, /sftp\.uploadText/);
});
