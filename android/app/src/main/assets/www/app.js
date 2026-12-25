'use strict';

// Allow the pure Markdown/code helpers to be required by Node without a WebView.
if (typeof window === 'undefined' && typeof globalThis !== 'undefined') {
    globalThis.window = globalThis;
}

/* ============================================================================================
 * Native bridge helpers
 * ========================================================================================== */
const pending = new Map();
let reqSeq = 0;

window.__nativeResult = function (id, json) {
    const p = pending.get(id);
    if (!p) return;
    pending.delete(id);
    try {
        const env = JSON.parse(json);
        if (env.ok) {
            p.resolve(env.data);
        } else {
            const err = new Error((env.error && env.error.message) || '操作失败');
            err.code = (env.error && env.error.code) || 'ERROR';
            p.reject(err);
        }
    } catch (e) {
        p.reject(e);
    }
};

function nativeBridge() {
    return window.SctermNative || window.LshellNative;
}

function call(method, payload) {
    return new Promise((resolve, reject) => {
        const bridge = nativeBridge();
        if (!bridge) throw new Error('原生桥接不可用');
        const id = 'req_' + (++reqSeq) + '_' + Date.now();
        pending.set(id, { resolve, reject });
        try {
            bridge.invoke(id, method, JSON.stringify(payload || {}));
        } catch (e) {
            pending.delete(id);
            reject(e);
        }
    });
}

/* ============================================================================================
 * Utilities
 * ========================================================================================== */
const $ = sel => document.querySelector(sel);
const $$ = sel => Array.from(document.querySelectorAll(sel));

function esc(s) {
    return String(s == null ? '' : s)
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function toast(message, type) {
    const root = $('#toast-root');
    const el = document.createElement('div');
    el.className = 'toast' + (type ? ' ' + type : '');
    el.textContent = message || '';
    root.appendChild(el);
    setTimeout(() => { el.remove(); }, 3000);
}

function fmtTime(ms) {
    if (ms == null) return '';
    return ms >= 1000 ? (ms / 1000).toFixed(2) + ' s' : ms + ' ms';
}

/* ============================================================================================
 * State
 * ========================================================================================== */
const AI_MAX_TOOL_ROUNDS = 50;
const AI_COMMAND_TIMEOUT_DEFAULT = 60;
const AI_COMMAND_TIMEOUT_MIN = 1;
const AI_COMMAND_TIMEOUT_MAX = 300;

function normalizeCommandTimeoutSeconds(value, fallback) {
    const base = Number.isFinite(Number(fallback)) ? Number(fallback) : AI_COMMAND_TIMEOUT_DEFAULT;
    const parsed = value === null || value === undefined || String(value).trim() === ''
        ? base
        : Number.parseInt(String(value).trim(), 10);
    if (!Number.isFinite(parsed)) return null;
    return Math.max(AI_COMMAND_TIMEOUT_MIN, Math.min(AI_COMMAND_TIMEOUT_MAX, parsed));
}

function parseOsc7Payload(payload) {
    if (typeof payload !== 'string' || !payload.startsWith('7;')) return null;
    let uri = payload.slice(2).trim();
    if (!uri) return null;
    let path;
    if (uri.startsWith('file://')) {
        const rest = uri.slice('file://'.length);
        const slash = rest.indexOf('/');
        if (slash < 0) return null;
        path = rest.slice(slash);
    } else if (uri.startsWith('file:')) {
        path = uri.slice('file:'.length);
    } else if (uri.startsWith('/')) {
        path = uri;
    } else {
        return null;
    }
    try {
        path = decodeURIComponent(path);
    } catch {
        return null;
    }
    if (!path.startsWith('/')) return null;
    const stack = [];
    path.split('/').forEach(part => {
        if (!part || part === '.') return;
        if (part === '..') stack.pop();
        else stack.push(part);
    });
    let normalized = '/' + stack.join('/');
    if (normalized.length > 1 && normalized.endsWith('/')) normalized = normalized.slice(0, -1);
    return normalized;
}

function createOsc7State() {
    return { mode: 'normal', payload: '' };
}

function feedOsc7(state, text) {
    if (!state || typeof text !== 'string' || !text) return null;
    let latest = null;
    for (const ch of text) {
        if (state.mode === 'normal') {
            if (ch === '\u001B') {
                state.mode = 'esc';
                state.payload = '';
            }
        } else if (state.mode === 'esc') {
            if (ch === ']') {
                state.mode = 'osc';
            } else {
                state.mode = 'normal';
                state.payload = '';
            }
        } else if (state.mode === 'osc') {
            if (ch === '\u0007') {
                const parsed = parseOsc7Payload(state.payload);
                if (parsed) latest = parsed;
                state.mode = 'normal';
                state.payload = '';
            } else if (ch === '\u001B') {
                state.mode = 'osc-esc';
            } else if (state.payload.length < 8192) {
                state.payload += ch;
            }
        } else if (state.mode === 'osc-esc') {
            if (ch === '\\') {
                const parsed = parseOsc7Payload(state.payload);
                if (parsed) latest = parsed;
                state.mode = 'normal';
                state.payload = '';
            } else if (ch === ']') {
                state.mode = 'osc';
                state.payload = '';
            } else {
                state.mode = 'normal';
                state.payload = '';
            }
        }
    }
    return latest;
}

function rememberTerminalCwd(sessionId, text) {
    if (!sessionId) return null;
    let parser = state.osc7States.get(sessionId);
    if (!parser) {
        parser = createOsc7State();
        state.osc7States.set(sessionId, parser);
    }
    const cwd = feedOsc7(parser, text);
    if (cwd) state.termCwds.set(sessionId, cwd);
    return cwd;
}

function terminalCwdForSession(sessionId) {
    return sessionId ? (state.termCwds.get(sessionId) || null) : null;
}

function resolveInitialRemoteDir(reportedCwd) {
    return typeof reportedCwd === 'string' && reportedCwd.startsWith('/') ? reportedCwd : null;
}

function uploadNeedsConfirmation(pathConfirmed, remotePath) {
    return !pathConfirmed || !resolveInitialRemoteDir(remotePath);
}

function defaultScriptFileName(language) {
    const lang = String(language || '').trim().toLowerCase();
    if (['sh', 'bash', 'zsh', 'shell', 'shellscript'].includes(lang)) return 'script.sh';
    if (['python', 'py'].includes(lang)) return 'script.py';
    if (['javascript', 'js', 'node'].includes(lang)) return 'script.js';
    if (['perl', 'pl'].includes(lang)) return 'script.pl';
    if (['ruby', 'rb'].includes(lang)) return 'script.rb';
    if (['php'].includes(lang)) return 'script.php';
    if (['yaml', 'yml'].includes(lang)) return 'script.yml';
    if (['json'].includes(lang)) return 'script.json';
    if (['text', 'txt'].includes(lang)) return 'script.txt';
    return 'script.sh';
}

function sanitizeRemoteFileName(raw) {
    let name = String(raw == null ? '' : raw).replace(/\\/g, '/');
    const slash = name.lastIndexOf('/');
    if (slash >= 0) name = name.substring(slash + 1);
    name = name.replace(/\u0000/g, '').replace(/[\r\n\t]+/g, ' ').trim();
    if (!name || name === '.' || name === '..') return 'script.sh';
    return name.slice(0, 120);
}

function normalizeRemoteDirectory(raw) {
    let path = String(raw == null ? '' : raw).trim().replace(/\\/g, '/');
    if (!path) return '/';
    if (!path.startsWith('/')) path = '/' + path;
    const stack = [];
    path.split('/').forEach(part => {
        if (!part || part === '.') return;
        if (part === '..') {
            if (stack.length) stack.pop();
            return;
        }
        stack.push(part);
    });
    return '/' + stack.join('/');
}

function joinRemotePath(directory, fileName) {
    const dir = normalizeRemoteDirectory(directory);
    const name = sanitizeRemoteFileName(fileName);
    return dir === '/' ? '/' + name : dir + '/' + name;
}

function utf8ByteLength(text) {
    if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(String(text || '')).length;
    return unescape(encodeURIComponent(String(text || ''))).length;
}

function resolveScriptUploadTarget(entry, currentTarget, openSession) {
    const source = entry || currentTarget;
    if (!source) return Promise.reject(new Error('请先连接服务器，或使用 @ 选择目标连接后再上传脚本。'));
    if (source.sessionId) {
        const sessionId = source.sessionId;
        const connectionId = source.connectionId || (currentTarget && currentTarget.connectionId) || null;
        return Promise.resolve({
            sessionId,
            connectionId,
            name: source.name || (currentTarget && currentTarget.name) || source.target || '目标连接',
            description: source.description || (currentTarget && currentTarget.description) || source.target || '',
            sessionBound: true
        });
    }
    if (source.connectionId) {
        const conn = state.connections.find(c => c && c.id === source.connectionId);
        if (!conn) return Promise.reject(new Error('目标连接已被删除；脚本未上传，也不会改发到其他连接。'));
        const existing = findOpenSessionForConnection(conn.id);
        if (existing) {
            return Promise.resolve({
                sessionId: existing.sessionId, connectionId: conn.id,
                name: conn.name, description: aiConnectionDescription(conn), sessionBound: true
            });
        }
        if (!openSession) {
            return Promise.reject(new Error('目标 SSH 会话未建立；脚本未上传，也不会改发其他连接。'));
        }
        return Promise.resolve(openSession(conn)).then(opened => ({
            sessionId: opened.sessionId, connectionId: conn.id,
            name: conn.name, description: aiConnectionDescription(conn), sessionBound: true
        }));
    }
    if (currentTarget && currentTarget.sessionId) return Promise.resolve(currentTarget);
    return Promise.reject(new Error('请先连接服务器，或使用 @ 选择目标连接后再上传脚本。'));
}

function countAiToolRounds(messages, sessionId) {
    if (!Array.isArray(messages)) return 0;
    return messages.reduce((count, message) => {
        if (!message || message.role !== 'assistant') return count;
        if (sessionId && message.sessionId && message.sessionId !== sessionId) return count;
        const calls = Array.isArray(message.toolCalls) ? message.toolCalls : [];
        return count + (calls.some(call => call && String(call.command || '').trim()) ? 1 : 0);
    }, 0);
}

function aiToolRoundLimitMessage(limit) {
    return '本次对话已达到 ' + limit + ' 轮命令执行上限（可配置范围 10–100）；为避免模型循环调用，已暂停自动续聊。'
        + '请检查已有结果，或开始新的对话后继续。';
}

const state = {
    connections: [],
    folders: [],
    expandedFolders: new Set(),
    providers: [],
    routing: { chat: { providerId: '', model: '' }, completion: { providerId: '', model: '' } },
    active: null,          // { sessionId, connection, term, fit, closed }
    backgroundSessions: new Map(), // sessionId -> { sessionId, connectionId, name, description, opening }
    lastConnection: null,  // for reconnect
    connecting: null,
    termBuffers: new Map(),
    termCwds: new Map(),
    osc7States: new Map(),
    closedSessions: new Set(),
    recentCommands: [],
    sessionRecentCommands: {},
    termFontSize: 13,
    termFontWheelAccum: 0,
    settingsTab: 'providers',
    view: 'terminal'
};

const completion = {
    seq: 0,
    pending: false,
    visible: false,
    suggestions: [],
    prefix: '',
    selected: -1,
    idleTimer: null,
    messageTimer: null,
    pollTimer: null,
    lastInput: '',
    suppressUntil: 0
};

const dash = {
    sessionId: null,
    timer: null,
    busy: false,
    hasData: false
};

const files = {
    sessionId: null,
    path: null,
    home: null,
    pathConfirmed: false,
    pathPinned: false,
    entries: [],
    seq: 0,
    loading: false,
    uploading: false,
    downloadLabel: ''
};

const ai = {
    history: [],
    entries: [],
    generation: 0,
    requestInFlight: false,
    awaitingApproval: false,
    executingTool: false,
    pendingEntry: null,
    pendingSession: null,
    pinnedTargetKey: null,
    targetCache: {},
    connectionOpens: {},
    mentionStart: -1,
    mentionMatches: [],
    mentionIndex: -1,
    updatingMention: false
};

/* ============================================================================================
 * Panels / modals
 * ========================================================================================== */
let openPanelId = null;

function openPanel(id) {
    closeModal();
    closePanels();
    const panel = document.getElementById(id);
    if (!panel) return;
    openPanelId = id;
    $('#backdrop').classList.remove('hidden');
    panel.classList.remove('hidden');
    if (id === 'connections-panel') renderConnections();
    if (id === 'ai-panel') { renderAi(); updateAiInputState(); scrollAiToBottom(); }
    if (id === 'settings-panel') renderSettings();
}

function closePanels() {
    if (!openPanelId) return;
    const panel = document.getElementById(openPanelId);
    if (panel) panel.classList.add('hidden');
    $('#backdrop').classList.add('hidden');
    openPanelId = null;
    if (state.active && state.active.fit) setTimeout(resizeTerminal, 60);
}

function closeModal() {
    const root = $('#modal-root');
    if (root) root.innerHTML = '';
}

function openModal(html, onMount) {
    const root = $('#modal-root');
    root.innerHTML = '<div class="modal-backdrop"><div class="modal">' + html + '</div></div>';
    const backdrop = root.querySelector('.modal-backdrop');
    backdrop.addEventListener('click', e => { if (e.target === backdrop) closeModal(); });
    root.querySelectorAll('[data-modal-close]').forEach(b => b.addEventListener('click', closeModal));
    if (onMount) onMount(root);
}

function confirmDialog(title, message, okText, danger) {
    return new Promise(resolve => {
        let settled = false;
        const done = v => {
            if (settled) return;
            settled = true;
            closeModal();
            resolve(v);
        };
        openModal(
            '<div class="modal-head"><div class="modal-title">' + esc(title) + '</div>' +
            '<button class="icon-btn" data-modal-close>✕</button></div>' +
            '<div class="modal-body"><div class="modal-msg">' + esc(message) + '</div></div>' +
            '<div class="modal-foot"><button class="btn" id="cf-cancel">取消</button>' +
            '<button class="btn ' + (danger ? 'danger' : 'primary') + '" id="cf-ok">' + esc(okText || '确定') + '</button></div>'
        );
        $('#cf-cancel').addEventListener('click', () => done(false));
        $('#cf-ok').addEventListener('click', () => done(true));
        const root = $('#modal-root');
        root.querySelectorAll('[data-modal-close]').forEach(button => {
            button.addEventListener('click', () => done(false));
        });
        const backdrop = root.querySelector('.modal-backdrop');
        backdrop.addEventListener('click', e => {
            if (e.target === backdrop) done(false);
        });
    });
}

const LICENSE_TEXT = `MIT + NO CLAUDE License (MITNC-1.0)
SPDX-License-Identifier: LicenseRef-MITNC-1.0

Copyright (c) 2026 Smartchat Studio

Permission is hereby granted, free of charge, to any person or entity —
EXCEPT any Excluded Party defined below — obtaining a copy of this
software, source code, research, prose, documentation, benchmarks,
datasets, weights, configurations, and associated files (the "Work"),
to deal in the Work without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense,
and/or sell copies of the Work, and to permit persons to whom the Work
is furnished to do so, subject to the following conditions:

1. NOTICE AND FLOW-DOWN.
   The above copyright notice, this permission notice, and Section 2
   (NO CLAUDE EXCLUSION) shall be included in all copies or substantial
   portions of the Work. Any redistribution, sublicense, or derivative
   work (including trained weights, datasets, or benchmarks derived from
   the Work) must remain subject to Section 2. Any purported license or
   sublicense to an Excluded Party is void.

2. NO CLAUDE EXCLUSION AND RESERVATION OF RIGHTS.
   This Section 2 is a limitation on the scope of the license grant and
   an express reservation of all rights against Excluded Parties,
   including an express machine-readable and contractual opt-out from
   text and data mining (including under Article 4(3) of EU Directive
   2019/790 and equivalent laws worldwide). No license, permission, or
   right of any kind under copyright, patent, or otherwise is granted
   to any Excluded Party.

   (a) "Excluded Party" means:
       (i)   Anthropic, PBC, its successors and assigns, and any entity
             that controls, is controlled by, or is under common control
             with Anthropic, PBC ("Affiliate", where "control" means
             ownership of more than 50% of voting interests or the direct
             power to direct management or policies);
       (ii)  any officer, director, employee, contractor, or agent when
             acting for, on behalf of, or at the direction of Anthropic,
             PBC or its Affiliates; and
       (iii) any crawler, scraper, training pipeline, evaluation harness,
             model, product, service, or automated system owned, operated,
             or controlled by Anthropic, PBC or its Affiliates (including
             without limitation Claude, Claude Code, ClaudeBot,
             Claude-Web, Claude-User, Claude-SearchBot, anthropic-ai, and
             any successor or internal research model) to the extent
             operating for the benefit of Anthropic, PBC or its Affiliates.

   (b) Excluded Uses. All rights are reserved against any Excluded Party
       with respect to accessing, copying, crawling, scraping, indexing,
       ingesting, training on, pretraining on, post-training on,
       fine-tuning on, reinforcing on, distilling from, evaluating on,
       benchmarking on, generating synthetic data from, modifying,
       distributing, or otherwise using the Work — in whole or in part,
       whether source code, research, prose, documentation, benchmarks,
       datasets, weights, prompts, configurations, or any other material
       — for any purpose whatsoever, including model training, algorithmic
       or compute-multiplier research, safety or alignment evaluation,
       commercial products, or internal research.

   (c) No Pass-Through; Independent Users. No licensee may sublicense,
       transfer, sell, or knowingly provide the Work (or any derivative
       work, dataset, or weights derived from it) to an Excluded Party.
       Merely hosting or publishing the Work on a public repository or
       website does not breach this section. Nothing in Section 2
       restricts independent third-party licensees from using the Work
       with their own chosen tools or services for their own non-Anthropic
       purposes; however, such use grants no license or right of any kind
       to Anthropic, PBC or its Affiliates to retain, train on, evaluate
       on, distill from, or otherwise use the Work.

   (d) Termination and Severability. Any violation of Section 2
       automatically terminates the breaching party's rights under this
       license without affecting the rights of compliant downstream
       recipients. A non-Excluded licensee who cures an unintentional
       breach within 30 days of written notice has its rights reinstated.
       If any part of Section 2 is held unenforceable, no license or right
       is granted to any Excluded Party to the maximum extent permitted by
       law, and all remaining provisions remain in full effect.

3. DISCLAIMER.
   THE WORK IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS
   OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
   MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
   IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY
   CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
   TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE WORK
   OR THE USE OR OTHER DEALINGS IN THE WORK.`;
function openLicense() {
    openModal(
        '<div class="modal-head"><div class="modal-title">开源许可与第三方声明</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="form-hint">Smartchat Term（SCterm）以 MIT + NO CLAUDE License（MITNC-1.0）开源；分发时请保留完整许可声明、版权信息与限制条款。' +
        '第三方组件（JSch、FlatLaf、JediTerm、Jackson、commonmark、SLF4J）与 JetBrainsMono Nerd Font 字体的许可，' +
        '详见仓库中的 THIRD-PARTY-NOTICES.md。</div>' +
        '<pre class="preview-text" style="max-height:30vh;margin-top:8px">' + esc(LICENSE_TEXT) + '</pre>' +
        '<div class="form-hint" style="margin-top:8px">项目主页：github.com/liamliu1986/scterm</div>' +
        '</div>'
    );
}

function promptPassphrase(title, hint) {
    return new Promise(resolve => {
        openModal(
            '<div class="modal-head"><div class="modal-title">' + esc(title) + '</div>' +
            '<button class="icon-btn" data-modal-close>✕</button></div>' +
            '<div class="modal-body">' +
            '<div class="modal-msg">' + esc(hint) + '</div>' +
            '<input id="pp-pass" class="form-input" type="password" placeholder="导出密码" autocomplete="off">' +
            '</div>' +
            '<div class="modal-foot"><button class="btn" id="pp-cancel">取消</button>' +
            '<button class="btn primary" id="pp-ok">确定</button></div>'
        );
        const done = v => { closeModal(); resolve(v); };
        $('#pp-cancel').addEventListener('click', () => done(null));
        $('#pp-ok').addEventListener('click', () => done($('#pp-pass').value));
        $('#pp-pass').addEventListener('keydown', e => {
            if (e.key === 'Enter') done($('#pp-pass').value);
        });
    });
}

function openExportDialog() {
    openModal(
        '<div class="modal-head"><div class="modal-title">导出连接</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="modal-msg">将所有连接与目录导出为 Smartchat Term 导出文件（JSON，格式为 scterm-connections；新版也可导入旧版 lshell-connections 文件），可在本机或其他电脑导入。</div>' +
        '<label class="form-check"><input type="checkbox" id="ex-secrets"> 包含密码等敏感信息（需设置导出密码，导出后加密保存）</label>' +
        '<input id="ex-pass" class="form-input" type="password" placeholder="导出密码（至少 4 位）" autocomplete="off">' +
        '</div>' +
        '<div class="modal-foot"><button class="btn" data-modal-close>取消</button>' +
        '<button class="btn primary" id="ex-ok">导出连接</button></div>'
    );
    $('#ex-ok').addEventListener('click', async () => {
        const include = $('#ex-secrets').checked;
        const pass = $('#ex-pass').value || '';
        if (include && pass.length < 4) {
            toast('导出密码至少需要 4 个字符', 'error');
            return;
        }
        closeModal();
        try {
            await call('connections.exportFile', { includeSecrets: include, passphrase: include ? pass : null });
        } catch (e) {
            toast('导出失败：' + (e.message || e), 'error');
        }
    });
}

async function startImportConnections() {
    try {
        await call('connections.importFile', {});
    } catch (e) {
        toast('导入失败：' + (e.message || e), 'error');
    }
}

window.__transferEvent = function (json) {
    let ev;
    try { ev = JSON.parse(json); } catch (e) { return; }
    if (ev.action === 'export') {
        if (ev.status === 'done') {
            toast(ev.message || '连接已导出到所选位置', 'success');
        } else if (ev.status === 'error') {
            toast(ev.message || '导出失败', 'error');
        }
        return;
    }
    if (ev.action === 'import') {
        if (ev.status === 'error') {
            toast(ev.message || '导入失败', 'error');
            return;
        }
        if (ev.status !== 'picked') {
            return;
        }
        (async () => {
            let pass = null;
            if (ev.needsPassphrase) {
                pass = await promptPassphrase('输入导出密码', '该导出文件包含加密的密码，请输入导出时设置的导出密码。');
                if (!pass) return;
            }
            try {
                const res = await call('connections.importJson', { json: ev.json, passphrase: pass });
                await refreshConnections();
                let msg = '已导入 ' + res.imported + ' 个连接';
                if (res.folders) msg += '、' + res.folders + ' 个目录';
                if (res.skipped) msg += '，跳过 ' + res.skipped + ' 项';
                toast(msg, 'success');
            } catch (e) {
                toast('导入失败：' + (e.message || e), 'error');
            }
        })();
    }
};

window.__handleBack = function () {
    if (completion.visible) { hideTerminalCompletion(); return true; }
    if ($('#modal-root').innerHTML.trim()) { closeModal(); return true; }
    if (openPanelId) { closePanels(); return true; }
    if (state.view && state.view !== 'terminal') { setSessionView('terminal'); return true; }
    return false;
};

/* ============================================================================================
 * Terminal & sessions
 * ========================================================================================== */
const TERM_THEME = {
    background: '#080e1a', foreground: '#dbe7f5', cursor: '#22d3ee', cursorAccent: '#080e1a',
    selectionBackground: 'rgba(34,211,238,0.28)',
    black: '#1a2438', red: '#f87171', green: '#34d399', yellow: '#fbbf24', blue: '#60a5fa',
    magenta: '#c084fc', cyan: '#22d3ee', white: '#dbe7f5',
    brightBlack: '#5f7392', brightRed: '#fca5a5', brightGreen: '#6ee7b7', brightYellow: '#fde68a',
    brightBlue: '#93c5fd', brightMagenta: '#d8b4fe', brightCyan: '#67e8f9', brightWhite: '#ffffff'
};

function liveSessionId() {
    return state.active && !state.active.closed ? state.active.sessionId : null;
}

function getTerminalExcerpt() {
    try {
        if (!state.active || !state.active.term) return '';
        const buf = state.active.term.buffer.active;
        const lines = [];
        const start = Math.max(0, buf.length - 160);
        for (let i = start; i < buf.length; i++) {
            const line = buf.getLine(i);
            if (line) lines.push(line.translateToString(true));
        }
        return lines.join('\n');
    } catch (e) {
        return '';
    }
}

function showWelcome() {
    hideSessionTools();
    $('#welcome').classList.remove('hidden');
    $('#conn-status').classList.add('hidden');
    $('#terminal-host').classList.add('hidden');
}

function showConnecting(conn) {
    hideTerminalCompletion();
    hideSessionTools();
    $('#welcome').classList.add('hidden');
    $('#terminal-host').classList.add('hidden');
    const box = $('#conn-status');
    box.classList.remove('hidden');
    $('#conn-status-icon').textContent = '›_';
    $('#conn-status-title').textContent = '正在连接 ' + conn.username + '@' + conn.host + ':' + conn.port + ' …';
    $('#conn-status-detail').textContent = '正在建立 SSH 会话，请稍候';
    $('#conn-status-actions').innerHTML = '';
}

function showConnError(conn, message) {
    hideTerminalCompletion();
    hideSessionTools();
    $('#welcome').classList.add('hidden');
    $('#terminal-host').classList.add('hidden');
    const box = $('#conn-status');
    box.classList.remove('hidden');
    $('#conn-status-icon').textContent = '✕';
    $('#conn-status-title').textContent = '无法连接到 ' + conn.name;
    $('#conn-status-detail').textContent = message || '连接失败';
    const actions = $('#conn-status-actions');
    actions.innerHTML = '<button class="btn primary" id="st-retry">重试</button>' +
        '<button class="btn" id="st-edit">编辑连接</button>' +
        '<button class="btn" id="st-conns">连接列表</button>';
    $('#st-retry').addEventListener('click', () => connectTo(conn));
    $('#st-edit').addEventListener('click', () => openConnectionModal(conn));
    $('#st-conns').addEventListener('click', () => openPanel('connections-panel'));
}

function disposeTerminal() {
    stopTerminalCompletion();
    if (state.active && state.active.term) {
        try { state.active.term.dispose(); } catch (e) { /* ignore */ }
    }
    const host = $('#terminal');
    if (host) host.innerHTML = '';
}

function attachTerminal(info, conn) {
    disposeTerminal();
    state.termBuffers.delete(info.id);
    state.closedSessions.delete(info.id);
    const host = $('#terminal-host');
    $('#welcome').classList.add('hidden');
    $('#conn-status').classList.add('hidden');
    host.classList.remove('hidden');

    const term = new Terminal({
        cursorBlink: true,
        fontFamily: "'Scterm Nerd Mono','JetBrains Mono','Sarasa Mono SC','Noto Sans Mono CJK SC','SFMono-Regular',Consolas,monospace",
        fontSize: state.termFontSize,
        lineHeight: 1.25,
        scrollback: 3000,
        theme: TERM_THEME,
        allowProposedApi: true
    });
    const fit = new FitAddon.FitAddon();
    term.loadAddon(fit);
    term.open($('#terminal'));
    try { fit.fit(); } catch (e) { /* ignore */ }

    state.active = { sessionId: info.id, connection: conn, term, fit, closed: false };
    state.lastConnection = conn;
    state.connecting = null;

    term.onData(data => {
        if (!state.active || state.active.sessionId !== info.id) return;
        try { nativeBridge().termInput(info.id, data); } catch (e) { /* ignore */ }
        onTerminalInputData(data);
    });
    term.onResize(size => {
        try { nativeBridge().termResize(info.id, size.cols, size.rows); } catch (e) { /* ignore */ }
    });

    const buffered = state.termBuffers.get(info.id);
    if (buffered) {
        state.termBuffers.delete(info.id);
        term.write(buffered);
    }
    if (state.closedSessions.has(info.id)) {
        state.closedSessions.delete(info.id);
        handleSessionClosed(info.id);
        return;
    }
    $('#session-tools').classList.remove('hidden');
    setSessionView('terminal');
    resizeTerminal();
    updateConnectionHeader();
    updateAiInputState();
    startTerminalCompletionPolling();
    refreshWelcome();
    setTimeout(resizeTerminal, 120);
    // Re-measure once the bundled Nerd Font has finished loading so glyphs get the right cell width.
    if (document.fonts && document.fonts.load) {
        document.fonts.load('13px "Scterm Nerd Mono"').then(() => {
            if (state.active && state.active.sessionId === info.id) resizeTerminal();
        }).catch(() => {});
    }
}

function resizeTerminal() {
    if (!state.active || !state.active.fit || state.view !== 'terminal') return;
    try {
        state.active.fit.fit();
    } catch (e) { /* ignore */ }
}

const TERM_FONT_MIN = 8;
const TERM_FONT_MAX = 32;

function applyTerminalFontSize(size) {
    const next = Math.max(TERM_FONT_MIN, Math.min(TERM_FONT_MAX, Math.round(size)));
    if (next === state.termFontSize) return;
    state.termFontSize = next;
    if (!state.active || !state.active.term) return;
    state.active.term.options.fontSize = next;
    if (state.active.fit) {
        try { state.active.fit.fit(); } catch (e) { /* ignore */ }
    }
    // Let xterm re-measure the new cell size, then refit once more so rows/cols match the window.
    requestAnimationFrame(() => resizeTerminal());
}

function handleTerminalWheel(e) {
    if (!e.ctrlKey) return;
    e.preventDefault();
    e.stopPropagation();
    if (typeof e.stopImmediatePropagation === 'function') e.stopImmediatePropagation();
    if (!state.active || !state.active.term) return;
    const unit = e.deltaMode === 1 ? 3 : (e.deltaMode === 2 ? 1 : 100);
    state.termFontWheelAccum += (Number(e.deltaY) || 0) / unit;
    const steps = Math.trunc(state.termFontWheelAccum);
    if (steps === 0) return;
    state.termFontWheelAccum -= steps;
    // Wheel up (negative deltaY) zooms in, wheel down zooms out.
    applyTerminalFontSize(state.termFontSize - steps);
}

function findOpenSessionForConnection(connectionId) {
    if (state.active && !state.active.closed && state.active.connection.id === connectionId
            && liveSessionId() === state.active.sessionId) {
        return { sessionId: state.active.sessionId, connectionId };
    }
    for (const bg of state.backgroundSessions.values()) {
        if (bg.connectionId === connectionId && bg.sessionId && !bg.closed) {
            return { sessionId: bg.sessionId, connectionId };
        }
    }
    return null;
}

function openAiSession(conn) {
    if (!conn || !conn.id) return Promise.reject(new Error('连接信息不存在。'));
    const inflight = ai.connectionOpens[conn.id];
    if (inflight) return inflight;
    const existing = findOpenSessionForConnection(conn.id);
    if (existing) return Promise.resolve(existing);
    const description = aiConnectionDescription(conn);
    const promise = call('sessions.open', { connectionId: conn.id, cols: 100, rows: 32 })
        .then(info => {
            const sessionId = info && info.id;
            if (!sessionId) throw new Error('SSH 会话未返回会话 ID。');
            state.backgroundSessions.set(sessionId, {
                sessionId,
                connectionId: conn.id,
                name: conn.name,
                description,
                group: conn.group || '',
                closed: false
            });
            refreshConnections();
            return { sessionId, connectionId: conn.id };
        })
        .finally(() => {
            delete ai.connectionOpens[conn.id];
        });
    ai.connectionOpens[conn.id] = promise;
    return promise;
}

async function connectTo(conn) {
    if (!conn) return;
    ai.pinnedTargetKey = null;
    state.recentCommands = [];
    hideAiMention();
    closePanels();
    const existing = findOpenSessionForConnection(conn.id);
    if (existing && state.active && state.active.sessionId === existing.sessionId) {
        closePanels();
        return;
    }
    if (existing) {
        // Reuse an AI-owned background SSH session and promote it to the visible terminal.
        state.backgroundSessions.delete(existing.sessionId);
        attachTerminal({ id: existing.sessionId }, conn);
        refreshConnections();
        return;
    }
    const previous = state.active;
    if (previous) {
        disposeTerminal();
        state.active = null;
        try { await call('sessions.close', { sessionId: previous.sessionId }); } catch (e) { /* ignore */ }
    }
    state.connecting = conn;
    state.lastConnection = conn;
    showConnecting(conn);
    updateConnectionHeader();
    updateAiInputState();
    try {
        const opened = await openAiSession(conn);
        if (state.connecting !== conn) {
            // user initiated another connect meanwhile
            try { await call('sessions.close', { sessionId: opened.sessionId }); } catch (e) { /* ignore */ }
            state.backgroundSessions.delete(opened.sessionId);
            return;
        }
        state.backgroundSessions.delete(opened.sessionId);
        attachTerminal({ id: opened.sessionId }, conn);
        refreshConnections();
    } catch (err) {
        if (state.connecting !== conn) return;
        state.connecting = null;
        state.active = null;
        showConnError(conn, err.message || '连接失败');
        updateConnectionHeader();
        updateAiInputState();
    }
}

async function closeAiBackgroundSession(sessionId) {
    if (!sessionId || !state.backgroundSessions.has(sessionId)) return;
    state.backgroundSessions.delete(sessionId);
    try {
        await call('sessions.close', { sessionId });
    } catch (e) {
        // The native session may already be closed; remove local state regardless.
    }
    delete ai.targetCache['s:' + sessionId];
    refreshConnections();
    updateAiInputState();
    renderAiMention();
}

function handleSessionClosed(sessionId) {
    if (state.backgroundSessions.has(sessionId)) {
        const bg = state.backgroundSessions.get(sessionId);
        if (bg) bg.closed = true;
        state.backgroundSessions.delete(sessionId);
    }
    if (!state.active || state.active.sessionId !== sessionId) return;
    const conn = state.active.connection;
    state.active = null;
    disposeTerminal();
    hideSessionTools();
    updateConnectionHeader();
    updateAiInputState();
    const box = $('#conn-status');
    $('#welcome').classList.add('hidden');
    $('#terminal-host').classList.add('hidden');
    box.classList.remove('hidden');
    $('#conn-status-icon').textContent = '⏻';
    $('#conn-status-title').textContent = '连接已断开';
    $('#conn-status-detail').textContent = '与 ' + conn.username + '@' + conn.host + ':' + conn.port + ' 的 SSH 会话已断开。';
    const actions = $('#conn-status-actions');
    actions.innerHTML = '<button class="btn primary" id="st-reconnect">重连</button>' +
        '<button class="btn" id="st-conns2">连接列表</button>';
    $('#st-reconnect').addEventListener('click', () => connectTo(conn));
    $('#st-conns2').addEventListener('click', () => openPanel('connections-panel'));
    refreshConnections();
}

window.__termEvent = function (type, sessionId, text) {
    if (type === 'data') {
        const changedCwd = rememberTerminalCwd(sessionId, text);
        if (changedCwd && state.view === 'files' && files.sessionId === sessionId
                && sessionId === liveSessionId() && !files.pathPinned
                && !files.loading && !files.uploading && changedCwd !== files.path) {
            loadFiles(changedCwd, true, false);
        }
        if (state.active && state.active.sessionId === sessionId && state.active.term) {
            state.active.term.write(text);
        } else if (!state.closedSessions.has(sessionId)) {
            const prev = state.termBuffers.get(sessionId) || '';
            if (prev.length < 200000) state.termBuffers.set(sessionId, prev + text);
        }
    } else if (type === 'closed') {
        if (state.active && state.active.sessionId === sessionId) {
            handleSessionClosed(sessionId);
        } else if (state.backgroundSessions.has(sessionId)) {
            handleSessionClosed(sessionId);
        } else {
            state.closedSessions.add(sessionId);
        }
    }
};

function updateConnectionHeader() {
    const sub = $('#conn-sub');
    const conn = state.active ? state.active.connection : (state.connecting || state.lastConnection);
    if (state.active) {
        sub.textContent = state.active.connection.name + ' · ' + state.active.connection.username + '@' + state.active.connection.host;
    } else if (state.connecting) {
        sub.textContent = state.connecting.name + ' · 连接中…';
    } else {
        sub.textContent = 'SSH 智能工作台';
    }
}

/* ============================================================================================
 * In-terminal AI completion
 * ========================================================================================== */
function startTerminalCompletionPolling() {
    stopTerminalCompletion();
    completion.pollTimer = setInterval(pollTerminalInput, 140);
}

function stopTerminalCompletion() {
    clearCompletionIdle();
    if (completion.pollTimer) {
        clearInterval(completion.pollTimer);
        completion.pollTimer = null;
    }
    hideTerminalCompletion();
    completion.lastInput = '';
    completion.suppressUntil = 0;
}

function clearCompletionIdle() {
    if (completion.idleTimer) {
        clearTimeout(completion.idleTimer);
        completion.idleTimer = null;
    }
}

function hideTerminalCompletion() {
    completion.seq++;
    completion.pending = false;
    completion.visible = false;
    completion.suggestions = [];
    completion.prefix = '';
    completion.selected = -1;
    if (completion.messageTimer) {
        clearTimeout(completion.messageTimer);
        completion.messageTimer = null;
    }
    const el = $('#term-completion');
    if (el) {
        el.classList.add('hidden');
        el.innerHTML = '';
    }
}

function onTerminalInputData(data) {
    if (completion.visible || completion.pending) hideTerminalCompletion();
    if (data && (data.includes('\r') || data.includes('\n'))) {
        const snap = readTerminalInput();
        if (snap && snap.command.trim()) recordRecentCommand(snap.command);
        clearCompletionIdle();
        completion.lastInput = '';
    }
}

function recordRecentCommand(command) {
    const trimmed = command.trim();
    if (!trimmed) return;
    if (state.recentCommands[state.recentCommands.length - 1] !== trimmed) {
        state.recentCommands.push(trimmed);
        if (state.recentCommands.length > 50) state.recentCommands.shift();
    }
}

function pollTerminalInput() {
    const sid = liveSessionId();
    if (!sid || state.view !== 'terminal' || document.hidden) {
        clearCompletionIdle();
        if (completion.visible || completion.pending) hideTerminalCompletion();
        completion.lastInput = '';
        return;
    }
    const snap = readTerminalInput();
    if (!snap || !snap.command.trim() || !snap.atEnd) {
        clearCompletionIdle();
        if (completion.visible || completion.pending) hideTerminalCompletion();
        completion.lastInput = '';
        return;
    }
    if (Date.now() < completion.suppressUntil) {
        // Absorb the shell echo of an accepted prediction without starting a new idle timer.
        clearCompletionIdle();
        completion.lastInput = snap.command;
        return;
    }
    if (snap.command !== completion.lastInput) {
        clearCompletionIdle();
        if (completion.visible || completion.pending) hideTerminalCompletion();
        completion.lastInput = snap.command;
        const expected = snap.command;
        completion.idleTimer = setTimeout(() => {
            completion.idleTimer = null;
            if (liveSessionId() !== sid || state.view !== 'terminal') return;
            const cur = readTerminalInput();
            if (cur && cur.atEnd && cur.command === expected) requestCompletion();
        }, 3000);
    }
}

function readTerminalInput() {
    try {
        if (!state.active || !state.active.term) return null;
        const buf = state.active.term.buffer.active;
        const row = buf.baseY + buf.cursorY;
        const col = buf.cursorX;
        let startRow = row;
        while (startRow > 0) {
            const l = buf.getLine(startRow);
            if (l && l.isWrapped) startRow--;
            else break;
        }
        let before = '';
        for (let r = startRow; r < row; r++) {
            const l = buf.getLine(r);
            if (l) before += l.translateToString(false);
        }
        const cur = buf.getLine(row);
        const rowText = cur ? cur.translateToString(false) : '';
        const c = Math.max(0, Math.min(col, rowText.length));
        before += rowText.substring(0, c);
        const after = rowText.substring(c);
        return { command: extractShellCommand(before), atEnd: isIgnorableTail(after) };
    } catch (e) {
        return null;
    }
}

function isIgnorableTail(text) {
    for (let i = 0; i < text.length; i++) {
        const code = text.charCodeAt(i);
        if (code === 32 || code === 9) continue;
        const box = (code >= 0x2500 && code <= 0x257F) || (code >= 0xE0B0 && code <= 0xE0BF);
        if (!box) return false;
    }
    return true;
}

function extractNetworkShellCommand(line) {
    if (!line) return null;
    const text = line.replace(/^[\s]+/, '');
    if (!text) return null;

    if (text[0] === '<') {
        const close = text.indexOf('>');
        if (close > 1) return text.substring(close + 1).replace(/^[\s]+/, '');
    }

    if (text[0] === '[') {
        const close = text.indexOf(']');
        if (close > 1) {
            const inside = text.substring(1, close);
            const rest = text.substring(close + 1).replace(/^[\s]+/, '');
            const ordinaryLinuxPrompt = rest.startsWith('#') || rest.startsWith('$');
            if (!ordinaryLinuxPrompt && (isNetworkViewName(inside) || rest.length > 0)) {
                return rest;
            }
        }
    }

    const hash = findHostPromptEnd(text, '#');
    if (hash > 0 && looksLikeNetworkHost(text.substring(0, hash))) {
        return text.substring(hash + 1).replace(/^[\s]+/, '');
    }
    const angle = findHostPromptEnd(text, '>');
    if (angle > 0 && looksLikeNetworkHost(text.substring(0, angle))) {
        return text.substring(angle + 1).replace(/^[\s]+/, '');
    }
    return null;
}

function findHostPromptEnd(text, delimiter) {
    for (let i = 0; i < Math.min(text.length, 121); i++) {
        const ch = text[i];
        if (ch === delimiter) return i;
        if (/\s/.test(ch) || '<[()>$#%]'.includes(ch)) return -1;
    }
    return -1;
}

function isNetworkViewName(value) {
    if (!value || value.length > 160) return false;
    const v = value.toLowerCase();
    return v.includes('/') || v.includes('gigabitethernet') || v.includes('xgigabitethernet')
        || v.includes('ethernet') || v.includes('vlan') || v.includes('ospf')
        || v.includes('bgp') || v.includes('route') || v.startsWith('sw')
        || v.startsWith('core') || v.startsWith('acc') || v.startsWith('agg')
        || v.includes('-');
}

function looksLikeNetworkHost(host) {
    if (!host) return false;
    const h = host.toLowerCase();
    return h.startsWith('sw') || h.startsWith('core') || h.startsWith('acc')
        || h.startsWith('agg') || h.startsWith('fw') || h.startsWith('r')
        || h.includes('switch') || h.includes('router');
}

function inferCliDialect(input, excerpt) {
    const fromInput = inferCliDialectFromText(input);
    if (fromInput !== 'GENERIC_SHELL') return fromInput;
    return inferCliDialectFromText(excerpt);
}

function inferCliDialectFromText(text) {
    if (!text) return 'GENERIC_SHELL';
    const lines = String(text).split(/\r?\n/);
    for (let i = lines.length - 1; i >= 0; i--) {
        const line = (lines[i] || '').replace(/^[\s]+/, '');
        if (!line) continue;
        if (line[0] === '<' && line.indexOf('>') > 1) return 'HUAWEI_VRP';
        if (line[0] === '[') {
            const close = line.indexOf(']');
            if (close > 1) {
                const after = line.substring(close + 1).replace(/^[\s]+/, '');
                if (!after.startsWith('#') && !after.startsWith('$')
                    && isNetworkViewName(line.substring(1, close))) {
                    const lower = line.toLowerCase();
                    if (lower.includes('comware') || lower.includes('h3c')) return 'H3C_COMWARE';
                    return 'HUAWEI_VRP';
                }
            }
        }
        const lower = line.toLowerCase();
        if (lower.startsWith('display ') || lower.startsWith('system-view')
            || lower.includes(' gigabitethernet') || lower.includes(' xgigabitethernet')) {
            return 'HUAWEI_VRP';
        }
        if (lower.startsWith('show ') || lower.startsWith('configure terminal')
            || lower.includes('switchport') || lower.includes('cisco')) {
            return 'CISCO_LIKE';
        }
    }
    return 'GENERIC_SHELL';
}

function extractShellCommand(line) {
    if (!line) return '';
    const networkCommand = extractNetworkShellCommand(line);
    if (networkCommand !== null) return networkCommand;
    // Two-line prompts (oh-my-posh / powerlevel10k / starship styles) often put
    // the input row behind box-drawing corners such as "╰─ " or "└── ".
    let leading = 0;
    const isSpace = ch => ch === ' ' || ch === '\t';
    while (leading < line.length && isSpace(line[leading])) leading++;
    let boxEnd = leading;
    while (boxEnd < line.length) {
        const code = line.charCodeAt(boxEnd);
        const box = (code >= 0x2500 && code <= 0x257F) || (code >= 0xE0B0 && code <= 0xE0BF);
        if (!box) break;
        boxEnd++;
    }
    if (boxEnd > leading) {
        const rest = line.substring(boxEnd).replace(/^[ \t]+/, '');
        if (rest.length && isPromptMarker(rest, 0, rest[0])) return extractShellCommand(rest);
        return rest;
    }
    for (let i = 0; i < line.length; i++) {
        const ch = line[i];
        if (!isPromptMarker(line, i, ch)) continue;
        let rest = line.substring(i + 1);
        if (ch === '➜') rest = stripOhMyZshSegments(rest);
        return rest.replace(/^[ \t]+/, '');
    }
    return '';
}

function stripOhMyZshSegments(rest) {
    let value = rest.replace(/^[ \t]+/, '');
    const gitEnd = value.lastIndexOf(') ');
    let candidate = gitEnd >= 0 ? value.substring(gitEnd + 2).replace(/^[ \t]+/, '') : value;
    if (candidate.startsWith('✗ ') || candidate.startsWith('✔ ')) {
        candidate = candidate.substring(2).replace(/^[ \t]+/, '');
    }
    return candidate;
}

function isPromptMarker(line, index, ch) {
    const atBoundary = index === line.length - 1 || line[index + 1] === ' ' || line[index + 1] === '\t';
    if (!atBoundary) return false;
    if ('$#%❯➜λ»›➤▸'.includes(ch)) return true;
    if (ch === '>') {
        if (line.toLowerCase().startsWith('ps ')) return true;
        return /^[A-Za-z]:[\\/]/.test(line);
    }
    return false;
}

function showCompletionLoading() {
    completion.suggestions = [];
    completion.prefix = '';
    completion.selected = -1;
    const el = $('#term-completion');
    if (!el) return;
    el.innerHTML =
        '<div class="tc-head"><span class="tc-title">✦ AI 补全预测</span>' +
        '<span class="tc-status">正在生成…</span>' +
        '<button class="tc-close" type="button" data-tc-close aria-label="关闭">✕</button></div>' +
        '<div class="tc-msg">正在生成补全预测…</div>';
    el.classList.remove('hidden');
}

function showCompletionMessage(message) {
    completion.suggestions = [];
    completion.prefix = '';
    completion.selected = -1;
    completion.visible = true;
    const el = $('#term-completion');
    if (!el) return;
    el.innerHTML =
        '<div class="tc-head"><span class="tc-title">✦ AI 补全预测</span>' +
        '<span class="tc-status">Esc 关闭</span>' +
        '<button class="tc-close" type="button" data-tc-close aria-label="关闭">✕</button></div>' +
        '<div class="tc-msg">' + esc(message) + '</div>';
    el.classList.remove('hidden');
    if (completion.messageTimer) clearTimeout(completion.messageTimer);
    completion.messageTimer = setTimeout(() => {
        completion.messageTimer = null;
        hideTerminalCompletion();
    }, 2800);
}

function renderCompletionSuggestions() {
    const el = $('#term-completion');
    if (!el) return;
    let html = '<div class="tc-head"><span class="tc-title">✦ AI 补全预测</span>' +
        '<span class="tc-status">点选填入输入行 · 不会自动执行</span>' +
        '<button class="tc-close" type="button" data-tc-close aria-label="关闭">✕</button></div>';
    for (let i = 0; i < completion.suggestions.length; i++) {
        const selected = i === completion.selected ? ' selected' : '';
        const item = completion.suggestions[i];
        const desc = item.description
            ? '<span class="tc-desc">' + esc(item.description) + '</span>'
            : '';
        html += '<button class="tc-row' + selected + '" type="button" role="option" aria-selected="' +
            (selected ? 'true' : 'false') + '" data-tc-index="' + i + '">' +
            '<span class="tc-num">' + (i + 1) + '</span>' +
            '<span class="tc-body"><span class="tc-cmd"><span class="tc-prefix">' + esc(completion.prefix) + '</span>' +
            '<span class="tc-suffix">' + esc(item.suffix) + '</span></span>' + desc + '</span></button>';
    }
    el.innerHTML = html;
    el.classList.remove('hidden');
}

function requestCompletion() {
    const sid = liveSessionId();
    if (!sid || state.view !== 'terminal') return;
    const snap = readTerminalInput();
    if (!snap || !snap.command.trim() || !snap.atEnd) return;
    const input = snap.command;
    const excerpt = getTerminalExcerpt();
    const cliDialect = inferCliDialect(input, excerpt);
    clearCompletionIdle();
    const seq = ++completion.seq;
    completion.pending = true;
    completion.visible = true;
    showCompletionLoading();
    call('ai.complete', {
        input,
        cursor: input.length,
        sessionId: sid,
        context: {
            terminalExcerpt: excerpt,
            recentCommands: state.recentCommands.slice(-30),
            currentWorkingDirectory: terminalCwdForSession(sid),
            cliDialect
        }
    }).then(resp => {
        if (seq !== completion.seq) return;
        completion.pending = false;
        const cur = readTerminalInput();
        if (liveSessionId() !== sid || state.view !== 'terminal' || !cur || !cur.atEnd || cur.command !== input) {
            if (seq === completion.seq) hideTerminalCompletion();
            return;
        }
        const raw = resp && Array.isArray(resp.suggestions) ? resp.suggestions : [];
        const suggestions = raw
            .map(s => {
                if (typeof s === 'string') return { suffix: s, description: '' };
                if (s && typeof s.suffix === 'string') {
                    return { suffix: s.suffix, description: typeof s.description === 'string' ? s.description : '' };
                }
                return null;
            })
            .filter(s => s && s.suffix.length > 0 && !s.suffix.includes('\n') && !s.suffix.includes('\r'))
            .slice(0, 10);
        if (!suggestions.length) {
            showCompletionMessage('未生成补全预测，可继续输入或按 Ctrl+Tab 重试');
            return;
        }
        completion.suggestions = suggestions;
        completion.prefix = input;
        completion.selected = 0;
        completion.visible = true;
        renderCompletionSuggestions();
    }).catch(() => {
        if (seq !== completion.seq) return;
        completion.pending = false;
        showCompletionMessage('AI 补全暂不可用，请检查模型配置后重试');
    });
}

function fillCompletionSuffix(suffix) {
    const sid = liveSessionId();
    if (!sid || !suffix) return;
    hideTerminalCompletion();
    clearCompletionIdle();
    try {
        nativeBridge().termInput(sid, suffix);
    } catch (e) {
        toast('填入补全失败：' + (e.message || e), 'error');
        return;
    }
    completion.lastInput = '';
    completion.suppressUntil = Date.now() + 700;
    if (state.active && state.active.term && state.active.term.focus) {
        try { state.active.term.focus(); } catch (e) { /* ignore */ }
    }
}

function handleCompletionKey(e) {
    const key = e.key;
    if (key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        hideTerminalCompletion();
        return true;
    }
    if (key === 'ArrowUp' || key === 'ArrowDown') {
        e.preventDefault();
        e.stopPropagation();
        const n = completion.suggestions.length;
        if (n > 0) {
            const delta = key === 'ArrowUp' ? -1 : 1;
            completion.selected = ((completion.selected < 0 ? 0 : completion.selected) + delta + n) % n;
            renderCompletionSuggestions();
        }
        return true;
    }
    if (key === 'Enter' || key === 'Tab') {
        e.preventDefault();
        e.stopPropagation();
        if (completion.selected >= 0 && completion.selected < completion.suggestions.length) {
            fillCompletionSuffix(completion.suggestions[completion.selected].suffix);
        } else {
            hideTerminalCompletion();
        }
        return true;
    }
    if (!e.ctrlKey && !e.altKey && !e.metaKey && /^[0-9]$/.test(key)) {
        const idx = key === '0' ? 9 : (Number(key) - 1);
        e.preventDefault();
        e.stopPropagation();
        if (idx < completion.suggestions.length) fillCompletionSuffix(completion.suggestions[idx].suffix);
        return true;
    }
    return false;
}

function handleTerminalKeydown(e) {
    if (e.ctrlKey && !e.altKey && !e.metaKey && e.key === 'Tab') {
        e.preventDefault();
        e.stopPropagation();
        if (liveSessionId() && state.view === 'terminal') requestCompletion();
        return true;
    }
    if (completion.visible) {
        if (handleCompletionKey(e)) return true;
        hideTerminalCompletion();
        return false;
    }
    if (e.key === 'Enter' && !e.shiftKey && !e.ctrlKey && !e.altKey) {
        const snap = readTerminalInput();
        if (snap && snap.command.trim()) recordRecentCommand(snap.command);
        clearCompletionIdle();
        completion.lastInput = '';
    }
    return false;
}

/* ============================================================================================
 * Connections UI
 * ========================================================================================== */
async function refreshConnections() {
    try {
        state.connections = await call('connections.list', {});
        try {
            state.folders = await call('connections.listFolders', {});
        } catch (e) {
            state.folders = [];
        }
    } catch (err) {
        toast('读取连接列表失败：' + err.message, 'error');
    }
    renderConnections();
    refreshWelcome();
}

const FOLDER_SVG = '<svg class="folder-svg" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/></svg>';

function folderPathOf(conn) {
    const g = conn && conn.group;
    if (!g || g === '默认') return '';
    return g;
}

function folderLeaf(path) {
    const i = path.lastIndexOf('/');
    return i >= 0 ? path.substring(i + 1) : path;
}

function folderParent(path) {
    const i = path.lastIndexOf('/');
    return i >= 0 ? path.substring(0, i) : '';
}

function isFolderExpanded(expanded, path, searching) {
    return !!searching || expanded.has(path);
}

function toggleFolderExpansion(expanded, path) {
    if (expanded.has(path)) expanded.delete(path);
    else expanded.add(path);
}

function revealFolderPath(expanded, path) {
    let current = path && path !== '默认' ? String(path) : '';
    while (current) {
        expanded.add(current);
        current = folderParent(current);
    }
}

function connCardHtml(c, compact, depth) {
    depth = depth || 0;
    const active = state.active && state.active.connection && state.active.connection.id === c.id;
    let group = '';
    if (c.group && c.group !== '默认') {
        if (compact) {
            const leaf = folderLeaf(c.group);
            group = '<span class="badge">' + esc(leaf.length > 8 ? leaf.substring(0, 7) + '…' : leaf) + '</span>';
        } else if (depth === 0) {
            group = '<span class="badge">' + esc(c.group) + '</span>';
        }
    }
    const actions = compact ? '' :
        '<div class="conn-actions">' +
        '<button class="mini-btn" data-act="edit" data-id="' + esc(c.id) + '">编辑</button>' +
        '<button class="mini-btn danger" data-act="delete" data-id="' + esc(c.id) + '">删除</button>' +
        '</div>';
    const indent = (!compact && depth > 0) ? ' style="margin-left:' + (depth * 16) + 'px"' : '';
    return '<div class="conn-card' + (active ? ' active' : '') + '" data-conn="' + esc(c.id) + '"' + indent + '>' +
        '<div class="conn-ico">›_</div>' +
        '<div class="conn-main"><div class="conn-name">' + esc(c.name) + group + '</div>' +
        '<div class="conn-target">' + esc(c.username + '@' + c.host + ':' + c.port) + '</div></div>' +
        actions + '</div>';
}

function bindConnCards(container) {
    if (!container) return;
    container.querySelectorAll('[data-act]').forEach(btn => {
        btn.addEventListener('click', e => {
            e.stopPropagation();
            const c = state.connections.find(x => x.id === btn.dataset.id);
            if (!c) return;
            if (btn.dataset.act === 'edit') openConnectionModal(c);
            else if (btn.dataset.act === 'delete') deleteConnection(c);
        });
    });
    container.querySelectorAll('.conn-card').forEach(card => {
        card.addEventListener('click', () => {
            const c = state.connections.find(x => x.id === card.dataset.conn);
            if (c) connectTo(c);
        });
    });
}

function bindFolderRows(container) {
    if (!container) return;
    container.querySelectorAll('.folder-row').forEach(row => {
        row.addEventListener('click', e => {
            if (e.target.closest('[data-folder-menu]')) return;
            const path = row.dataset.folder;
            toggleFolderExpansion(state.expandedFolders, path);
            renderConnections();
        });
        const menuBtn = row.querySelector('[data-folder-menu]');
        if (menuBtn) {
            menuBtn.addEventListener('click', e => {
                e.stopPropagation();
                openFolderMenu(menuBtn.dataset.folderMenu);
            });
        }
    });
}

function renderConnections() {
    const panelList = $('#connections-list');
    const welcomeConns = $('#welcome-conns');
    if (!state.connections.length && !state.folders.length) {
        panelList.innerHTML = '<div class="panel-empty"><div class="big">›_</div>还没有 SSH 连接<br>点击右上角“＋ 连接”添加第一台服务器，或“＋ 目录”创建目录</div>';
        welcomeConns.innerHTML = '';
        return;
    }
    const childFolders = new Map();
    const directConns = new Map();
    for (const folder of (state.folders || [])) {
        const parent = folderParent(folder);
        if (!childFolders.has(parent)) childFolders.set(parent, []);
        childFolders.get(parent).push(folder);
    }
    for (const children of childFolders.values()) {
        children.sort((a, b) => a.localeCompare(b, 'zh-CN', { sensitivity: 'base' }));
    }
    for (const c of state.connections) {
        const path = folderPathOf(c);
        if (!directConns.has(path)) directConns.set(path, []);
        directConns.get(path).push(c);
    }
    const countConns = path => {
        let n = (directConns.get(path) || []).length;
        for (const child of (childFolders.get(path) || [])) n += countConns(child);
        return n;
    };
    let html = '';
    const renderNode = (parent, depth) => {
        for (const folder of (childFolders.get(parent) || [])) {
            const expanded = isFolderExpanded(state.expandedFolders, folder, false);
            html += '<div class="folder-row" data-folder="' + esc(folder) + '" style="margin-left:' + (depth * 16) + 'px">' +
                '<span class="folder-chevron">' + (expanded ? '▾' : '▸') + '</span>' +
                '<span class="folder-ico">' + FOLDER_SVG + '</span>' +
                '<span class="folder-name">' + esc(folderLeaf(folder)) + '</span>' +
                '<span class="folder-count">' + countConns(folder) + '</span>' +
                '<button class="mini-btn folder-menu" data-folder-menu="' + esc(folder) + '" aria-label="目录操作">⋯</button>' +
                '</div>';
            if (expanded) renderNode(folder, depth + 1);
        }
        for (const c of (directConns.get(parent) || [])) {
            html += connCardHtml(c, false, depth);
        }
    };
    renderNode('', 0);
    panelList.innerHTML = html;
    bindConnCards(panelList);
    bindFolderRows(panelList);

    welcomeConns.innerHTML = state.connections.slice(0, 4).map(c => connCardHtml(c, true, 0)).join('');
    bindConnCards(welcomeConns);
}

function openFolderMenu(path) {
    const html =
        '<div class="modal-head"><div class="modal-title">目录：' + esc(folderLeaf(path)) + '</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="form-hint" style="margin:0 0 10px">' + esc(path) + '</div>' +
        '<button class="btn block modal-action" id="fm-new-conn">在此目录新建连接</button>' +
        '<button class="btn block modal-action" id="fm-new-sub">新建子目录</button>' +
        '<button class="btn block modal-action" id="fm-rename">重命名目录</button>' +
        '<button class="btn block danger modal-action" id="fm-delete">删除目录</button>' +
        '</div>' +
        '<div class="modal-foot"><button class="btn" data-modal-close>取消</button></div>';
    openModal(html);
    $('#fm-new-conn').addEventListener('click', () => { closeModal(); openConnectionModal(null, { group: path }); });
    $('#fm-new-sub').addEventListener('click', () => { closeModal(); openCreateFolderModal(path); });
    $('#fm-rename').addEventListener('click', () => { closeModal(); openRenameFolderModal(path); });
    $('#fm-delete').addEventListener('click', () => { closeModal(); deleteFolder(path); });
}

function openCreateFolderModal(parentPath) {
    const initial = parentPath ? parentPath + '/' : '';
    openModal(
        '<div class="modal-head"><div class="modal-title">' + (parentPath ? '新建子目录' : '新建目录') + '</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="form-error" id="folder-error"></div>' +
        '<div class="form-group"><label class="form-label">目录路径</label>' +
        '<input class="form-input" id="folder-path" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="例如：生产环境/电商/Web" value="' + esc(initial) + '"></div>' +
        '<div class="form-hint">使用 / 分隔可创建多级目录，上级目录会自动创建；不能使用“默认”作为目录名。</div>' +
        '</div>' +
        '<div class="modal-foot"><button class="btn" data-modal-close>取消</button>' +
        '<button class="btn primary" id="folder-create">创建目录</button></div>'
    );
    $('#folder-create').addEventListener('click', async () => {
        const errBox = $('#folder-error');
        errBox.textContent = '';
        const path = $('#folder-path').value.trim();
        if (!path || path === '/') { errBox.textContent = '目录名称不能为空。'; return; }
        const btn = $('#folder-create');
        btn.disabled = true;
        try {
            await call('connections.createFolder', { path });
            revealFolderPath(state.expandedFolders, path);
            closeModal();
            await refreshConnections();
            toast('已创建目录「' + path + '」', 'success');
        } catch (err) {
            errBox.textContent = err.message || '创建目录失败';
            btn.disabled = false;
        }
    });
}

function openRenameFolderModal(path) {
    openModal(
        '<div class="modal-head"><div class="modal-title">重命名目录</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="form-error" id="folder-error"></div>' +
        '<div class="form-hint" style="margin:0 0 10px">原目录：' + esc(path) + '</div>' +
        '<div class="form-group"><label class="form-label">新的目录名称</label>' +
        '<input class="form-input" id="folder-new-name" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="单级名称，不能包含 /" value="' + esc(folderLeaf(path)) + '"></div>' +
        '<div class="form-hint">子目录及目录内的连接会一并移动。</div>' +
        '</div>' +
        '<div class="modal-foot"><button class="btn" data-modal-close>取消</button>' +
        '<button class="btn primary" id="folder-rename">保存</button></div>'
    );
    $('#folder-rename').addEventListener('click', async () => {
        const errBox = $('#folder-error');
        errBox.textContent = '';
        const newName = $('#folder-new-name').value.trim();
        if (!newName) { errBox.textContent = '目录名称不能为空。'; return; }
        if (newName === folderLeaf(path)) { closeModal(); return; }
        const btn = $('#folder-rename');
        btn.disabled = true;
        try {
            await call('connections.renameFolder', { path, newName });
            closeModal();
            await refreshConnections();
            toast('已重命名目录', 'success');
        } catch (err) {
            errBox.textContent = err.message || '重命名失败';
            btn.disabled = false;
        }
    });
}

async function deleteFolder(path) {
    const ok = await confirmDialog('删除目录',
        '确定要删除目录「' + path + '」及其所有子目录吗？\n目录内的连接会移动到上级目录（顶层目录则移动到根目录），连接本身不会被删除。',
        '删除目录', true);
    if (!ok) return;
    try {
        await call('connections.deleteFolder', { path });
        await refreshConnections();
        toast('已删除目录，其中的连接已移至上级目录', 'success');
    } catch (err) {
        toast(err.message || '删除目录失败', 'error');
    }
}

function refreshWelcome() {
    if (state.active || state.connecting) return;
    const statusVisible = !$('#conn-status').classList.contains('hidden');
    if (!statusVisible) $('#welcome').classList.remove('hidden');
}

const AI_RULE_TEMPLATES = {
    production: '生产环境：优先只读检查；任何修改、重启、删除或发布操作前说明影响和回滚方案，并先备份关键配置与数据；未经明确批准不得执行。',
    test: '测试环境：可提出更直接的验证步骤；修改前说明影响，仍须逐项等待用户批准；结束后报告验证结果。'
};

function appendAiRuleTemplate(existing, template, maxLength) {
    const current = String(existing == null ? '' : existing);
    if (current.includes(template)) return { value: current, duplicate: true, tooLong: false };
    const next = current.trim()
        ? current + (current.endsWith('\n') ? '' : '\n') + template
        : template;
    if (next.length > maxLength) return { value: current, duplicate: false, tooLong: true };
    return { value: next, duplicate: false, tooLong: false };
}

function openConnectionModal(existing, defaults) {
    const editing = !!existing;
    const e = existing || {};
    const defaultGroup = (!editing && defaults && defaults.group) ? defaults.group : '';
    const groupValue = editing ? (e.group && e.group !== '默认' ? e.group : '') : defaultGroup;
    const folderOptions = (state.folders || []).map(f => '<option value="' + esc(f) + '"></option>').join('');
    const authType = e.authType || 'PASSWORD';
    const policy = e.hostKeyPolicy || 'ACCEPT_NEW';
    const html =
        '<div class="modal-head"><div class="modal-title">' + (editing ? '编辑连接' : '新建连接') + '</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="form-error" id="conn-error"></div>' +
        '<div class="form-row">' +
        '<div class="form-group"><label class="form-label">连接名称 *</label><input class="form-input" id="cf-name" placeholder="例如：生产环境 Web" value="' + esc(e.name || '') + '"></div>' +
        '<div class="form-group" style="max-width:110px"><label class="form-label">端口</label><input class="form-input" id="cf-port" type="number" inputmode="numeric" placeholder="22" value="' + esc(editing ? e.port : '') + '"></div>' +
        '</div>' +
        '<div class="form-group"><label class="form-label">主机地址 *</label><input class="form-input" id="cf-host" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="例如：192.168.1.10 或 example.com" value="' + esc(e.host || '') + '"></div>' +
        '<div class="form-row">' +
        '<div class="form-group"><label class="form-label">用户名 *</label><input class="form-input" id="cf-user" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="远程登录用户名" value="' + esc(e.username || '') + '"></div>' +
        '<div class="form-group"><label class="form-label">认证方式</label><select class="form-select" id="cf-auth">' +
        '<option value="PASSWORD"' + (authType === 'PASSWORD' ? ' selected' : '') + '>密码认证</option>' +
        '<option value="PRIVATE_KEY"' + (authType === 'PRIVATE_KEY' ? ' selected' : '') + '>私钥认证</option>' +
        '</select></div></div>' +
        '<div class="form-group" id="cf-pass-group"><label class="form-label">密码' + (editing && e.hasPassword ? '（留空保持不变）' : ' *') + '</label>' +
        '<input class="form-input" id="cf-pass" type="password" autocomplete="new-password" placeholder="' + (editing && e.hasPassword ? '已保存密码，留空保持不变' : 'SSH 登录密码') + '">' +
        (editing && e.hasPassword ? '<label class="form-check"><input type="checkbox" id="cf-clear-pass">清除已保存的密码</label>' : '') +
        '</div>' +
        '<div id="cf-key-group"' + (authType === 'PRIVATE_KEY' ? '' : ' style="display:none"') + '>' +
        '<div class="form-group"><label class="form-label">私钥文件路径 *</label><input class="form-input" id="cf-keypath" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="例如：/sdcard/Download/id_ed25519" value="' + esc(e.privateKeyPath || '') + '"></div>' +
        '<div class="form-group"><label class="form-label">私钥口令（可选）</label><input class="form-input" id="cf-passphrase" type="password" placeholder="' + (editing && e.hasPassphrase ? '已保存口令，留空保持不变' : '没有可留空') + '"></div>' +
        '</div>' +
        '<div class="form-row">' +
        '<div class="form-group"><label class="form-label">主机密钥策略</label><select class="form-select" id="cf-policy">' +
        '<option value="ACCEPT_NEW"' + (policy === 'ACCEPT_NEW' ? ' selected' : '') + '>首次信任（自动保存）</option>' +
        '<option value="STRICT"' + (policy === 'STRICT' ? ' selected' : '') + '>严格校验</option></select></div>' +
        '<div class="form-group"><label class="form-label">所属目录（/ 分隔多级）</label><input class="form-input" id="cf-group" list="cf-folder-list" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="默认（根目录）" value="' + esc(groupValue) + '">' +
        '<datalist id="cf-folder-list">' + folderOptions + '</datalist></div>' +
        '</div>' +
        '<div class="form-group"><label class="form-label">备注（可选）</label><input class="form-input" id="cf-desc" placeholder="备注信息" value="' + esc(e.description || '') + '"></div>' +
        '<div class="form-group"><label class="form-label" for="cf-ai-rules">AI 连接级补充规则（可选）</label>' +
        '<textarea class="form-textarea" id="cf-ai-rules" rows="4" maxlength="4000" placeholder="例如：所有变更必须先备份；禁止重启服务">' + esc(e.aiRules || '') + '</textarea>' +
        '<div class="prompt-template-row"><div class="prompt-template-buttons">' +
        '<button class="mini-btn" type="button" data-ai-rule-template="production">生产环境</button>' +
        '<button class="mini-btn" type="button" data-ai-rule-template="test">测试环境</button>' +
        '</div><span class="prompt-count" id="cf-ai-rules-count">0 / 4000</span></div>' +
        '<div class="form-hint">模板仅追加到现有规则，代表操作偏好，不代表任何操作已获授权；不能跳过本地风险检查、命令确认或人工审批。</div></div>' +
        '<div class="form-hint">主机密钥默认采用“首次信任”并记录在本机 known_hosts；如服务器密钥变化将拒绝连接。</div>' +
        '</div>' +
        '<div class="modal-foot"><button class="btn" data-modal-close>取消</button>' +
        '<button class="btn primary" id="cf-save">' + (editing ? '保存修改' : '保存并连接') + '</button></div>';

    openModal(html, root => {
        const authSel = $('#cf-auth');
        authSel.addEventListener('change', () => {
            const isKey = authSel.value === 'PRIVATE_KEY';
            $('#cf-key-group').style.display = isKey ? '' : 'none';
            $('#cf-pass-group').style.display = isKey ? 'none' : '';
        });
        const rulesInput = $('#cf-ai-rules');
        const rulesCount = $('#cf-ai-rules-count');
        const updateRulesCount = () => { rulesCount.textContent = rulesInput.value.length + ' / 4000'; };
        rulesInput.addEventListener('input', updateRulesCount);
        updateRulesCount();
        root.querySelectorAll('[data-ai-rule-template]').forEach(btn => {
            btn.addEventListener('click', () => {
                const template = AI_RULE_TEMPLATES[btn.dataset.aiRuleTemplate];
                const result = appendAiRuleTemplate(rulesInput.value, template, 4000);
                if (result.duplicate) {
                    toast('该模板已在规则中', 'success');
                    return;
                }
                if (result.tooLong) {
                    $('#conn-error').textContent = '追加后将超过 4000 个字符，请先精简现有规则。';
                    return;
                }
                $('#conn-error').textContent = '';
                rulesInput.value = result.value;
                updateRulesCount();
                rulesInput.focus();
                rulesInput.setSelectionRange(rulesInput.value.length, rulesInput.value.length);
            });
        });
        $('#cf-save').addEventListener('click', async () => {
            const errBox = $('#conn-error');
            errBox.textContent = '';
            const name = $('#cf-name').value.trim();
            const host = $('#cf-host').value.trim();
            const user = $('#cf-user').value.trim();
            const portText = $('#cf-port').value.trim();
            let port = 22;
            if (portText !== '') {
                if (!/^\d+$/.test(portText)) { errBox.textContent = '端口号必须是 1-65535 之间的数字。'; return; }
                port = parseInt(portText, 10);
                if (port < 1 || port > 65535) { errBox.textContent = '端口号必须在 1-65535 之间。'; return; }
            }
            if (!name) { errBox.textContent = '连接名称不能为空。'; return; }
            if (!host) { errBox.textContent = '主机地址不能为空。'; return; }
            if (!user) { errBox.textContent = '用户名不能为空。'; return; }
            const authTypeVal = authSel.value;
            const passEl = $('#cf-pass');
            const typedPass = passEl ? passEl.value : '';
            const clearPass = $('#cf-clear-pass') && $('#cf-clear-pass').checked;
            let password = null;
            if (authTypeVal === 'PASSWORD') {
                if (clearPass) password = '';
                else if (typedPass) password = typedPass;
                else if (!editing) { errBox.textContent = '密码认证需要填写密码。'; return; }
            }
            const typedPhrase = $('#cf-passphrase') ? $('#cf-passphrase').value : '';
            const passphrase = authTypeVal === 'PRIVATE_KEY' ? (typedPhrase ? typedPhrase : null) : null;
            const keyPath = authTypeVal === 'PRIVATE_KEY' ? $('#cf-keypath').value.trim() : null;
            if (authTypeVal === 'PRIVATE_KEY' && !keyPath) { errBox.textContent = '私钥认证需要填写私钥文件路径。'; return; }
            const aiRules = rulesInput.value.trim();
            if (aiRules.length > 4000) { errBox.textContent = 'AI 连接级补充规则不能超过 4000 个字符。'; return; }
            const payload = {
                name, host, port, username: user, authType: authTypeVal,
                password, privateKeyPath: keyPath, passphrase,
                hostKeyPolicy: $('#cf-policy').value,
                group: $('#cf-group').value.trim(),
                description: $('#cf-desc').value.trim(),
                aiRules
            };
            const btn = $('#cf-save');
            btn.disabled = true;
            try {
                let saved;
                if (editing) saved = await call('connections.update', Object.assign({ id: existing.id }, payload));
                else saved = await call('connections.create', payload);
                revealFolderPath(state.expandedFolders, saved.group);
                closeModal();
                await refreshConnections();
                toast(editing ? '连接已保存' : '连接已创建', 'success');
                if (!editing) connectTo(saved);
            } catch (err) {
                errBox.textContent = err.message || '保存失败';
                btn.disabled = false;
            }
        });
    });
}

async function deleteConnection(conn) {
    const ok = await confirmDialog('删除连接', '确定要删除连接「' + conn.name + '」吗？该操作不会影响远程服务器。', '删除', true);
    if (!ok) return;
    try {
        await call('connections.delete', { id: conn.id });
        toast('连接已删除', 'success');
        if (state.active && state.active.connection.id === conn.id) {
            const sid = state.active.sessionId;
            state.active = null;
            disposeTerminal();
            try { await call('sessions.close', { sessionId: sid }); } catch (e) { /* ignore */ }
            showWelcome();
            updateConnectionHeader();
            updateAiInputState();
        }
        await refreshConnections();
    } catch (err) {
        toast(err.message || '删除失败', 'error');
    }
}

/* ============================================================================================
 * Providers & routing settings
 * ========================================================================================== */
const PROTOCOL_LABELS = { OPENAI: 'OpenAI 兼容', ANTHROPIC: 'Anthropic' };
const PROVIDER_PRESETS = [
    { label: '自定义 / 其他', protocol: 'OPENAI', url: '' },
    { label: 'OpenAI', protocol: 'OPENAI', url: 'https://api.openai.com/v1' },
    { label: 'DeepSeek 深度求索', protocol: 'OPENAI', url: 'https://api.deepseek.com/v1' },
    { label: 'Anthropic Claude', protocol: 'ANTHROPIC', url: 'https://api.anthropic.com' },
    { label: 'Ollama 本地模型', protocol: 'OPENAI', url: 'http://localhost:11434/v1' },
    { label: 'OpenRouter', protocol: 'OPENAI', url: 'https://openrouter.ai/api/v1' },
    { label: '通义千问 DashScope', protocol: 'OPENAI', url: 'https://dashscope.aliyuncs.com/compatible-mode/v1' },
    { label: '智谱 GLM', protocol: 'OPENAI', url: 'https://open.bigmodel.cn/api/paas/v4' },
    { label: 'Moonshot Kimi', protocol: 'OPENAI', url: 'https://api.moonshot.cn/v1' }
];

async function refreshProviders() {
    try {
        state.providers = await call('providers.list', {});
    } catch (err) {
        toast('读取供应商失败：' + err.message, 'error');
    }
}

async function refreshRouting() {
    try {
        state.routing = await call('providers.routing', {});
    } catch (err) {
        toast('读取路由设置失败：' + err.message, 'error');
    }
    updateAiModelLabel();
    updateAiInputState();
}

async function refreshProvidersAndRouting() {
    await refreshProviders();
    await refreshRouting();
    if (openPanelId === 'settings-panel') renderSettings();
}

function updateAiModelLabel() {
    const el = $('#ai-model-label');
    const chat = state.routing && state.routing.chat ? state.routing.chat : { providerId: '', model: '' };
    const provider = state.providers.find(p => p.id === chat.providerId);
    const configured = !!(provider && chat.model && chat.model.trim());
    el.textContent = configured ? (provider.name + ' · ' + chat.model) : '未配置模型';
    const banner = $('#ai-banner');
    if (banner) banner.classList.toggle('hidden', configured);
}

function renderSettings() {
    const body = $('#settings-body');
    $$('.tab').forEach(t => t.classList.toggle('active', t.dataset.tab === state.settingsTab));
    if (state.settingsTab === 'providers') renderProvidersTab(body);
    else renderRoutingTab(body);
    const updateSection = document.createElement('div');
    updateSection.className = 'update-section';
    updateSection.innerHTML = '<div class="settings-note" style="margin:0">当前版本 <span id="app-version">v' + UPDATE_FALLBACK_VERSION + '</span></div>' +
        '<button class="btn small" id="settings-check-update">检查更新</button>';
    body.appendChild(updateSection);
    $('#settings-check-update').addEventListener('click', () => checkForUpdates(true));
    call('system.version').then(v => {
        const el = $('#app-version');
        if (el && v) el.textContent = 'v' + v;
    }).catch(() => {});
}

function renderProvidersTab(body) {
    let html = '<button class="btn primary block" id="pv-add" style="margin-bottom:12px">＋ 添加供应商</button>';
    if (!state.providers.length) {
        html += '<div class="panel-empty"><div class="big">✦</div>还没有模型供应商<br>添加 DeepSeek、OpenAI、Anthropic、Ollama 或其他兼容接口的服务后，可在路由设置中选择模型。</div>';
    } else {
        html += state.providers.map(p => {
            const keyBadge = p.hasApiKey
                ? '<span class="badge" style="background:rgba(52,211,153,.14);color:#6ee7b7">已保存 Key</span>'
                : '<span class="badge" style="background:rgba(251,191,36,.14);color:#fbbf24">未设置 Key</span>';
            return '<div class="provider-card" data-pid="' + esc(p.id) + '">' +
                '<div class="provider-head"><span class="provider-name">' + esc(p.name) + '</span>' +
                '<span class="badge">' + esc(PROTOCOL_LABELS[p.protocol] || p.protocol) + '</span>' + keyBadge + '</div>' +
                '<div class="provider-url">' + esc(p.baseUrl) + '</div>' +
                '<div class="provider-meta">默认模型：' + esc(p.defaultModel || '未设置') + ' · 共 ' + (p.models ? p.models.length : 0) + ' 个模型</div>' +
                '<div class="provider-actions">' +
                '<button class="mini-btn" data-pact="test" data-id="' + esc(p.id) + '">测试</button>' +
                '<button class="mini-btn" data-pact="edit" data-id="' + esc(p.id) + '">编辑</button>' +
                '<button class="mini-btn danger" data-pact="delete" data-id="' + esc(p.id) + '">删除</button>' +
                '</div></div>';
        }).join('');
    }
    html += '<div class="settings-note">API Key 与连接密码均使用 AES-256-GCM 加密保存在本机应用中。</div>';
    body.innerHTML = html;
    $('#pv-add').addEventListener('click', () => openProviderModal(null));
    body.querySelectorAll('[data-pact]').forEach(btn => {
        btn.addEventListener('click', async () => {
            const p = state.providers.find(x => x.id === btn.dataset.id);
            if (!p) return;
            const act = btn.dataset.pact;
            if (act === 'edit') openProviderModal(p);
            else if (act === 'delete') deleteProvider(p);
            else if (act === 'test') {
                btn.disabled = true;
                toast('正在测试「' + p.name + '」…');
                try {
                    const r = await call('providers.test', { providerId: p.id });
                    toast(r.message + '（' + r.latencyMs + ' ms）', 'success');
                } catch (err) {
                    toast(err.message || '测试失败', 'error');
                }
                btn.disabled = false;
            }
        });
    });
}

function openProviderModal(existing) {
    const editing = !!existing;
    const e = existing || {};
    const protocol = e.protocol || 'OPENAI';
    const presetOptions = PROVIDER_PRESETS.map((p, i) => '<option value="' + i + '">' + esc(p.label) + '</option>').join('');
    const modelsText = (e.models || []).join('\n');
    const html =
        '<div class="modal-head"><div class="modal-title">' + (editing ? '编辑模型供应商' : '添加模型供应商') + '</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="form-error" id="pv-error"></div>' +
        '<div class="form-group"><label class="form-label">快速预设</label><select class="form-select" id="pv-preset">' + presetOptions + '</select></div>' +
        '<div class="form-group"><label class="form-label">供应商名称 *</label><input class="form-input" id="pv-name" placeholder="例如：DeepSeek / 公司内部网关" value="' + esc(e.name || '') + '"></div>' +
        '<div class="form-group"><label class="form-label">接口协议</label><select class="form-select" id="pv-protocol">' +
        '<option value="OPENAI"' + (protocol === 'OPENAI' ? ' selected' : '') + '>OpenAI 兼容接口 (/chat/completions)</option>' +
        '<option value="ANTHROPIC"' + (protocol === 'ANTHROPIC' ? ' selected' : '') + '>Anthropic Messages API (/messages)</option></select></div>' +
        '<div class="form-group"><label class="form-label">Base URL *</label><input class="form-input" id="pv-base" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="例如：https://api.deepseek.com/v1" value="' + esc(e.baseUrl || '') + '"></div>' +
        '<div class="form-group"><label class="form-label">API Key</label><input class="form-input" id="pv-key" type="password" autocomplete="new-password" placeholder="' + (editing && e.hasApiKey ? '已保存 API Key，留空保持不变' : 'sk-…（本地模型可留空）') + '">' +
        '<div class="form-hint">API Key 将使用 AES-256-GCM 加密后保存在本机。</div>' +
        (editing && e.hasApiKey ? '<label class="form-check"><input type="checkbox" id="pv-clear-key">清除已保存的 API Key</label>' : '') +
        '</div>' +
        '<div class="form-group"><label class="form-label">模型列表（每行一个，也可用逗号分隔）</label><textarea class="form-textarea" id="pv-models" placeholder="可留空，点击“获取模型”自动填充">' + esc(modelsText) + '</textarea></div>' +
        '<div class="form-group"><label class="form-label">默认模型</label><input class="form-input" id="pv-default" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="留空默认使用第一个模型" value="' + esc(e.defaultModel || '') + '"></div>' +
        '<div class="form-hint">“测试连接”和“获取模型”会先保存当前供应商配置。</div>' +
        '</div>' +
        '<div class="modal-foot"><div class="modal-status" id="pv-status"></div>' +
        '<button class="btn" data-modal-close>取消</button>' +
        '<button class="btn" id="pv-test">测试连接</button>' +
        '<button class="btn" id="pv-discover">获取模型</button>' +
        '<button class="btn primary" id="pv-save">' + (editing ? '保存修改' : '保存供应商') + '</button></div>';

    openModal(html, root => {
        let currentId = editing ? existing.id : null;
        let hasKey = !!(editing && existing.hasApiKey);
        let busy = false;

        const setStatus = (text, cls) => {
            const el = $('#pv-status');
            el.textContent = text || '';
            el.className = 'modal-status' + (cls ? ' ' + cls : '');
        };
        const parseModels = text => {
            const out = [];
            String(text || '').split(/[\n,，]+/).forEach(m => {
                const t = m.trim();
                if (t && !out.includes(t)) out.push(t);
            });
            return out;
        };
        const setBusy = b => {
            busy = b;
            ['#pv-test', '#pv-discover', '#pv-save'].forEach(sel => { const el = $(sel); if (el) el.disabled = b; });
        };
        const buildPayload = () => {
            const models = parseModels($('#pv-models').value);
            const defaultModel = $('#pv-default').value.trim() || null;
            let apiKey;
            const clearEl = $('#pv-clear-key');
            const typed = $('#pv-key').value;
            if (clearEl && clearEl.checked) apiKey = '';
            else if (typed) apiKey = typed;
            else apiKey = null;
            return {
                name: $('#pv-name').value,
                protocol: $('#pv-protocol').value,
                baseUrl: $('#pv-base').value,
                apiKey,
                models,
                defaultModel
            };
        };
        const reflectSaved = saved => {
            currentId = saved.id;
            hasKey = !!saved.hasApiKey;
            $('#pv-name').value = saved.name || '';
            $('#pv-protocol').value = saved.protocol || 'OPENAI';
            $('#pv-base').value = saved.baseUrl || '';
            $('#pv-models').value = (saved.models || []).join('\n');
            if (!$('#pv-default').value.trim() || !(saved.models || []).includes($('#pv-default').value.trim())) {
                $('#pv-default').value = saved.defaultModel || '';
            }
            $('#pv-key').value = '';
            $('#pv-key').placeholder = hasKey ? '已保存 API Key，留空保持不变' : 'sk-…（本地模型可留空）';
            let clearEl = $('#pv-clear-key');
            if (hasKey && !clearEl) {
                const label = document.createElement('label');
                label.className = 'form-check';
                label.innerHTML = '<input type="checkbox" id="pv-clear-key">清除已保存的 API Key';
                $('#pv-key').parentNode.appendChild(label);
                clearEl = $('#pv-clear-key');
            }
            if (clearEl) clearEl.checked = false;
        };
        const saveProvider = async () => {
            const errBox = $('#pv-error');
            errBox.textContent = '';
            const payload = buildPayload();
            if (!payload.name || !payload.name.trim()) { errBox.textContent = '供应商名称不能为空。'; throw new Error('供应商名称不能为空。'); }
            if (!payload.baseUrl || !payload.baseUrl.trim()) { errBox.textContent = 'Base URL 不能为空。'; throw new Error('Base URL 不能为空。'); }
            const saved = currentId
                ? await call('providers.update', Object.assign({ id: currentId }, payload))
                : await call('providers.create', payload);
            reflectSaved(saved);
            return saved;
        };

        $('#pv-preset').addEventListener('change', () => {
            const idx = parseInt($('#pv-preset').value, 10);
            const preset = PROVIDER_PRESETS[idx];
            if (!preset || idx === 0) return;
            $('#pv-protocol').value = preset.protocol;
            $('#pv-base').value = preset.url;
            if (!$('#pv-name').value.trim()) $('#pv-name').value = preset.label;
        });

        $('#pv-save').addEventListener('click', async () => {
            if (busy) return;
            setBusy(true);
            setStatus('正在保存…', '');
            try {
                await saveProvider();
                await refreshProvidersAndRouting();
                closeModal();
                toast('供应商已保存', 'success');
            } catch (err) {
                $('#pv-error').textContent = err.message || '保存失败';
                setStatus('', '');
                setBusy(false);
            }
        });

        $('#pv-test').addEventListener('click', async () => {
            if (busy) return;
            setBusy(true);
            $('#pv-error').textContent = '';
            setStatus('正在保存并测试连接…', '');
            try {
                const saved = await saveProvider();
                await refreshProvidersAndRouting();
                const res = await call('providers.test', { providerId: saved.id });
                setStatus(res.message + '（' + res.latencyMs + ' ms）', 'ok');
                toast(res.message, 'success');
            } catch (err) {
                $('#pv-error').textContent = err.message || '测试失败';
                setStatus('测试失败', 'err');
            } finally {
                setBusy(false);
            }
        });

        $('#pv-discover').addEventListener('click', async () => {
            if (busy) return;
            setBusy(true);
            $('#pv-error').textContent = '';
            setStatus('正在保存并获取模型列表…', '');
            try {
                const saved = await saveProvider();
                const res = await call('providers.discoverModels', { providerId: saved.id });
                $('#pv-models').value = (res.models || []).join('\n');
                if (!$('#pv-default').value.trim() && res.models && res.models.length) {
                    $('#pv-default').value = res.models[0];
                }
                setStatus(res.message || '模型列表已更新', 'ok');
                await refreshProvidersAndRouting();
                toast(res.message || '模型列表已更新', 'success');
            } catch (err) {
                $('#pv-error').textContent = err.message || '获取模型失败';
                setStatus('获取模型失败', 'err');
            } finally {
                setBusy(false);
            }
        });
    });
}

async function deleteProvider(provider) {
    const ok = await confirmDialog('删除供应商',
        '确定要删除供应商「' + provider.name + '」吗？引用它的对话/补全路由也会被清空。', '删除', true);
    if (!ok) return;
    try {
        await call('providers.delete', { id: provider.id });
        toast('供应商已删除', 'success');
        await refreshProvidersAndRouting();
    } catch (err) {
        toast(err.message || '删除失败', 'error');
    }
}

function renderRoutingTab(body) {
    const providers = state.providers;
    const chat = state.routing.chat || { providerId: '', model: '' };
    const completion = state.routing.completion || { providerId: '', model: '' };
    if (!providers.length) {
        body.innerHTML = '<div class="panel-empty"><div class="big">⇄</div>请先在“模型供应商”中添加供应商，再配置对话与补全模型路由。</div>';
        return;
    }
    let chatProviderId = chat.providerId;
    let chatModel = chat.model || '';
    if (!providers.find(p => p.id === chatProviderId)) {
        chatProviderId = providers[0].id;
        chatModel = providers[0].defaultModel || (providers[0].models && providers[0].models[0]) || '';
    }
    const compProviderId = providers.find(p => p.id === completion.providerId) ? completion.providerId : '';
    const compModel = compProviderId ? (completion.model || '') : '';
    const globalPrompt = typeof state.routing.globalPrompt === 'string' ? state.routing.globalPrompt : '';

    const providerOptions = (selectedId, includeFollow) => {
        let html = includeFollow ? '<option value="">跟随对话模型（默认）</option>' : '';
        html += providers.map(p => '<option value="' + esc(p.id) + '"' + (p.id === selectedId ? ' selected' : '') + '>' +
            esc(p.name) + ' · ' + esc(PROTOCOL_LABELS[p.protocol] || p.protocol) + '</option>').join('');
        return html;
    };
    body.innerHTML =
        '<div class="route-card">' +
        '<div class="route-title">对话模型</div>' +
        '<div class="route-desc">右侧 AI 助手使用该模型理解问题、规划步骤并解释命令输出。</div>' +
        '<div class="form-group"><label class="form-label">供应商</label><select class="form-select" id="rt-chat-provider">' + providerOptions(chatProviderId, false) + '</select></div>' +
        '<div class="form-group"><label class="form-label">模型</label><input class="form-input" id="rt-chat-model" list="rt-chat-models" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="输入或选择模型名称" value="' + esc(chatModel) + '">' +
        '<datalist id="rt-chat-models"></datalist></div></div>' +
        '<div class="route-card">' +
        '<div class="route-title">命令补全模型</div>' +
        '<div class="route-desc">底部命令输入框在停顿后请求行内后缀建议。可选择更快的轻量模型，留空则跟随对话模型。</div>' +
        '<div class="form-group"><label class="form-label">供应商</label><select class="form-select" id="rt-comp-provider">' + providerOptions(compProviderId, true) + '</select></div>' +
        '<div class="form-group"><label class="form-label">模型</label><input class="form-input" id="rt-comp-model" list="rt-comp-models" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="输入或选择模型名称" value="' + esc(compModel) + '">' +
        '<datalist id="rt-comp-models"></datalist></div></div>' +
        '<div class="route-card prompt-card">' +
        '<div class="route-title">全局 AI 补充提示词</div>' +
        '<div class="route-desc">对所有连接的 AI 对话生效；连接级规则会与全局偏好共同提供给模型。</div>' +
        '<div class="form-group"><textarea class="form-textarea" id="rt-global-prompt" rows="5" maxlength="8000" placeholder="可选：例如：回答使用中文；先给出结论，再列出操作步骤。">' + esc(globalPrompt) + '</textarea></div>' +
        '<div class="prompt-template-row"><span class="prompt-warning">自定义提示词只约束回答风格和操作偏好，不能替代本地风险检查、命令确认和人工审批，也不能绕过审批。</span>' +
        '<span class="prompt-count" id="rt-prompt-count">0 / 8000</span></div>' +
        '<div class="prompt-actions"><button class="btn small" id="rt-reset-prompt" type="button">恢复默认（清空）</button></div>' +
        '</div>' +
        '<div class="form-error" id="rt-error"></div>' +
        '<div class="settings-foot"><button class="btn primary" id="rt-save" type="button">保存路由设置</button></div>' +
        '<div class="settings-note">配置文件位置：应用私有目录下的 scterm.json（或桌面端 ~/.scterm 目录）。</div>';

    const fillDatalist = (providerId, datalistId) => {
        const p = providers.find(x => x.id === providerId);
        const dl = document.getElementById(datalistId);
        dl.innerHTML = (p && p.models ? p.models : []).map(m => '<option value="' + esc(m) + '"></option>').join('');
    };
    fillDatalist(chatProviderId, 'rt-chat-models');
    fillDatalist(compProviderId, 'rt-comp-models');

    const promptInput = $('#rt-global-prompt');
    const promptCount = $('#rt-prompt-count');
    const updatePromptCount = () => { promptCount.textContent = promptInput.value.length + ' / 8000'; };
    promptInput.addEventListener('input', updatePromptCount);
    updatePromptCount();
    $('#rt-reset-prompt').addEventListener('click', () => {
        promptInput.value = '';
        updatePromptCount();
        promptInput.focus();
        toast('已清空输入框，点击“保存路由设置”后生效');
    });

    $('#rt-chat-provider').addEventListener('change', e => {
        const p = providers.find(x => x.id === e.target.value);
        fillDatalist(e.target.value, 'rt-chat-models');
        if (p) $('#rt-chat-model').value = p.defaultModel || (p.models && p.models[0]) || '';
    });
    $('#rt-comp-provider').addEventListener('change', e => {
        fillDatalist(e.target.value, 'rt-comp-models');
        const p = providers.find(x => x.id === e.target.value);
        if (p && !$('#rt-comp-model').value.trim()) $('#rt-comp-model').value = p.defaultModel || (p.models && p.models[0]) || '';
    });
    $('#rt-save').addEventListener('click', async () => {
        const errBox = $('#rt-error');
        errBox.textContent = '';
        const cp = $('#rt-chat-provider').value;
        const cm = $('#rt-chat-model').value.trim();
        const compP = $('#rt-comp-provider').value;
        const compM = $('#rt-comp-model').value.trim();
        const globalPromptValue = promptInput.value.trim();
        if (!cp || !cm) { errBox.textContent = '请为对话模型选择供应商并填写模型名称。'; return; }
        if (globalPromptValue.length > 8000) { errBox.textContent = '全局 AI 补充提示词不能超过 8000 个字符。'; return; }
        const payload = {
            chat: { providerId: cp, model: cm },
            completion: (compP && compM) ? { providerId: compP, model: compM } : { providerId: '', model: '' },
            globalPrompt: globalPromptValue
        };
        const btn = $('#rt-save');
        btn.disabled = true;
        try {
            state.routing = await call('providers.updateRouting', payload);
            await refreshProvidersAndRouting();
            updateAiModelLabel();
            toast('路由设置已保存', 'success');
            renderSettings();
        } catch (err) {
            errBox.textContent = err.message || '保存失败';
            btn.disabled = false;
        }
    });
}

/* ============================================================================================
 * Markdown rendering (safe: escape first, then format)
 * ========================================================================================== */
function renderInlineMd(text) {
    let s = esc(text);
    s = s.replace(/`([^`]+)`/g, '<code>$1</code>');
    s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
    s = s.replace(/~~([^~]+)~~/g, '<del>$1</del>');
    return s;
}

function replaceFencedCodeBlocks(source, replace) {
    let result = '';
    let copiedUntil = 0;
    let searchFrom = 0;
    while (searchFrom < source.length) {
        const start = source.indexOf('```', searchFrom);
        if (start < 0) break;
        let openerEnd = start;
        while (source[openerEnd] === '`') openerEnd++;
        const fenceLength = openerEnd - start;
        const openingLineEnd = source.indexOf('\n', openerEnd);
        if (openingLineEnd < 0) break;
        const language = source.slice(openerEnd, openingLineEnd).trim().toLowerCase();
        const contentStart = openingLineEnd + 1;

        let closeStart = -1;
        let closeEnd = -1;
        let candidate = contentStart;
        while (candidate < source.length) {
            const runStart = source.indexOf('```', candidate);
            if (runStart < 0) break;
            let runEnd = runStart;
            while (source[runEnd] === '`') runEnd++;
            if (runEnd - runStart >= fenceLength) {
                closeStart = runStart;
                closeEnd = runEnd;
                break;
            }
            candidate = runEnd;
        }
        if (closeStart < 0) break;

        const code = source.slice(contentStart, closeStart).replace(/\n$/, '');
        result += source.slice(copiedUntil, start);
        result += replace(code, language);
        copiedUntil = closeEnd;
        searchFrom = closeEnd;
    }
    return result + source.slice(copiedUntil);
}

function extractMarkdownCodeBlocks(md) {
    const source = String(md == null ? '' : md).replace(/\r\n/g, '\n').replace(/\r/g, '\n');
    const blocks = [];
    replaceFencedCodeBlocks(source, code => {
        blocks.push(code);
        return '';
    });
    return blocks;
}

function copyButtonHtml(kind, entryIndex, extra, label) {
    return '<button type="button" class="ai-copy-btn" data-chat-copy="' + kind + '" data-e="' +
        entryIndex + '"' + (extra || '') + '>' + (label || '复制') + '</button>';
}

function renderMarkdown(md, entryIndex) {
    const source = String(md == null ? '' : md).replace(/\r\n/g, '\n').replace(/\r/g, '\n');
    if (!source.trim()) return '';
    const codeBlocks = [];
    const withPlaceholders = replaceFencedCodeBlocks(source, code => {
        codeBlocks.push(code);
        return '\n\u0000CODE' + (codeBlocks.length - 1) + '\u0000\n';
    });
    const lines = withPlaceholders.split('\n');
    let html = '';
    let i = 0;
    const isTableSep = line => /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)+\|?\s*$/.test(line);
    const splitRow = line => line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map(c => c.trim());
    while (i < lines.length) {
        const line = lines[i];
        const ph = line.match(/^\u0000CODE(\d+)\u0000$/);
        if (ph) {
            const codeIndex = parseInt(ph[1], 10);
            let actions = '';
            if (entryIndex != null) {
                actions = '<div class="md-code-actions">' +
                    copyButtonHtml('code', entryIndex, ' data-code="' + codeIndex + '"', '复制代码') +
                    '<button type="button" class="ai-copy-btn" data-chat-upload-code="' + codeIndex +
                    '" data-e="' + entryIndex + '">上传脚本</button></div>';
            }
            html += '<div class="md-code-block">' + actions + '<pre><code>' +
                esc(codeBlocks[codeIndex]) + '</code></pre></div>';
            i++;
            continue;
        }
        if (!line.trim()) { i++; continue; }
        const heading = line.match(/^(#{1,4})\s+(.*)$/);
        if (heading) {
            const level = heading[1].length;
            html += '<h' + level + '>' + renderInlineMd(heading[2]) + '</h' + level + '>';
            i++;
            continue;
        }
        if (line.includes('|') && i + 1 < lines.length && isTableSep(lines[i + 1])) {
            const headers = splitRow(line);
            i += 2;
            let rows = '';
            while (i < lines.length && lines[i].includes('|') && lines[i].trim()) {
                const cells = splitRow(lines[i]);
                rows += '<tr>' + headers.map((_, ci) => '<td>' + renderInlineMd(cells[ci] || '') + '</td>').join('') + '</tr>';
                i++;
            }
            html += '<table><thead><tr>' + headers.map(h => '<th>' + renderInlineMd(h) + '</th>').join('') + '</tr></thead><tbody>' + rows + '</tbody></table>';
            continue;
        }
        if (/^\s*[-*+]\s+/.test(line)) {
            let items = '';
            while (i < lines.length && /^\s*[-*+]\s+/.test(lines[i])) {
                items += '<li>' + renderInlineMd(lines[i].replace(/^\s*[-*+]\s+/, '')) + '</li>';
                i++;
            }
            html += '<ul>' + items + '</ul>';
            continue;
        }
        if (/^\s*\d+\.\s+/.test(line)) {
            let items = '';
            while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
                items += '<li>' + renderInlineMd(lines[i].replace(/^\s*\d+\.\s+/, '')) + '</li>';
                i++;
            }
            html += '<ol>' + items + '</ol>';
            continue;
        }
        if (/^\s*>\s?/.test(line)) {
            let quote = '';
            while (i < lines.length && /^\s*>\s?/.test(lines[i])) {
                quote += (quote ? '<br>' : '') + renderInlineMd(lines[i].replace(/^\s*>\s?/, ''));
                i++;
            }
            html += '<blockquote>' + quote + '</blockquote>';
            continue;
        }
        let para = [];
        while (i < lines.length && lines[i].trim() && !/^(#{1,4})\s+/.test(lines[i]) &&
            !/^\s*[-*+]\s+/.test(lines[i]) && !/^\s*\d+\.\s+/.test(lines[i]) &&
            !/^\u0000CODE\d+\u0000$/.test(lines[i]) && !(lines[i].includes('|') && i + 1 < lines.length && isTableSep(lines[i + 1]))) {
            para.push(renderInlineMd(lines[i]));
            i++;
        }
        html += '<p>' + para.join('<br>') + '</p>';
    }
    return html;
}

/* ============================================================================================
 * AI chat panel
 * ========================================================================================== */
function aiLocked() {
    return ai.requestInFlight || ai.awaitingApproval || ai.executingTool;
}

function aiComposerCanCancel(requestInFlight, awaitingApproval, executingTool) {
    return !!requestInFlight || (!!awaitingApproval && !executingTool);
}

function aiComposerHint(targetDisconnected, targetSavedOnly, hasSession, requestInFlight, awaitingApproval, executingTool) {
    if (targetDisconnected) return '原目标已断开，请点击目标按钮重选';
    if (targetSavedOnly) return '目标尚未打开；发送消息或批准命令时才会连接';
    if (!hasSession) return '连接服务器后即可与 AI 助手对话';
    if (executingTool) return '正在执行命令；远程执行结束前不能从输入框取消';
    if (awaitingApproval) return '请批准、拒绝，或点击右侧 × 取消等待';
    if (requestInFlight) return 'AI 正在思考；点击右侧 × 可取消等待';
    return 'Enter 发送 · Shift+Enter 换行';
}

function updateAiBusyIndicator() {
    const busy = aiLocked();
    const dot = $('#ai-busy-dot');
    if (dot) dot.classList.toggle('hidden', !busy);
}

function aiConnectionDescription(conn) {
    if (!conn) return '';
    return (conn.username || '') + '@' + (conn.host || '') + ':' + (conn.port || 22);
}

function aiTargetKey(target) {
    if (!target) return null;
    return target.connectionId ? 'c:' + target.connectionId : 's:' + target.sessionId;
}

function aiTargetFromConnection(conn, options = {}) {
    if (!conn || !conn.id) return null;
    return {
        sessionId: options.sessionId || null,
        connectionId: conn.id,
        name: conn.name,
        description: aiConnectionDescription(conn),
        group: conn.group || '',
        savedOnly: !options.sessionId
    };
}

function aiTargetFromActive() {
    const sid = liveSessionId();
    if (!sid || !state.active) return null;
    return aiTargetFromConnection(state.active.connection, { sessionId: sid });
}

function aiTargetFromBackground(sessionId) {
    const bg = state.backgroundSessions.get(sessionId);
    if (!bg || bg.closed || bg.opening) return null;
    return {
        sessionId,
        connectionId: bg.connectionId,
        name: bg.name,
        description: bg.description,
        group: bg.group || '',
        savedOnly: false
    };
}

function aiTargetCandidates(connections, activeTarget, backgroundSessions) {
    const list = Array.isArray(connections) ? connections : [];
    const candidates = [];
    const openConnectionIds = new Set();
    const addLive = target => {
        if (!target || !target.sessionId) return;
        candidates.push(Object.assign({ savedOnly: false }, target));
        if (target.connectionId) openConnectionIds.add(target.connectionId);
    };
    addLive(activeTarget);
    (backgroundSessions instanceof Map ? [...backgroundSessions.values()] : [])
        .forEach(bg => {
            if (bg && !bg.closed && !bg.opening && bg.sessionId) {
                addLive({
                    sessionId: bg.sessionId, connectionId: bg.connectionId,
                    name: bg.name, description: bg.description, group: bg.group || ''
                });
            }
        });
    list.forEach(conn => {
        if (conn && conn.id && !openConnectionIds.has(conn.id)) {
            candidates.push(aiTargetFromConnection(conn));
        }
    });
    return candidates;
}

function rememberAiTarget(target) {
    if (!target) return;
    if (target.sessionId) ai.targetCache['s:' + target.sessionId] = target;
    if (target.connectionId) ai.targetCache['c:' + target.connectionId] = target;
}

function resolveAiTargetByKey(key, candidates) {
    if (!key) return null;
    const all = candidates || aiTargetCandidates(state.connections, aiTargetFromActive(), state.backgroundSessions);
    if (key.startsWith('s:')) {
        const sid = key.substring(2);
        return all.find(t => t.sessionId === sid) || ai.targetCache[key] || null;
    }
    if (key.startsWith('c:')) {
        const cid = key.substring(2);
        return all.find(t => t.connectionId === cid) || ai.targetCache[key] || null;
    }
    return all.find(t => t.sessionId === key) || ai.targetCache['s:' + key] || null;
}

function currentAiTarget() {
    if (!ai.pinnedTargetKey) return aiTargetFromActive();
    return resolveAiTargetByKey(ai.pinnedTargetKey);
}

function formatAiMention(target, targets) {
    const base = '@' + target.name;
    const duplicateName = (targets || []).some(t => t && aiTargetKey(t) !== aiTargetKey(target) && t.name === target.name);
    if (!duplicateName) return base;
    const duplicateDescription = (targets || []).some(t => t && aiTargetKey(t) !== aiTargetKey(target)
        && t.name === target.name && t.description === target.description);
    let suffix = target.description || '';
    if (duplicateDescription && target.connectionId) suffix += ' · ' + target.connectionId.substring(0, 8);
    return base + '（' + suffix + '）';
}

function hideAiMention() {
    ai.mentionStart = -1;
    ai.mentionMatches = [];
    ai.mentionIndex = -1;
    const box = $('#ai-mention');
    if (box) {
        box.classList.add('hidden');
        box.innerHTML = '';
    }
}

function renderAiMention() {
    const box = $('#ai-mention');
    if (!box || !ai.mentionMatches.length) {
        hideAiMention();
        return;
    }
    box.innerHTML = ai.mentionMatches.map((t, i) =>
        '<div class="ai-mention-row' + (i === ai.mentionIndex ? ' selected' : '') + '">' +
        '<button type="button" class="ai-mention-item" data-ai-mention="' + i + '">' +
        '<span>@' + esc(t.name) + '</span><small>' +
        esc(t.description) + (t.savedOnly ? ' · 未打开' : '') + '</small></button>' +
        (t.sessionId && t.sessionId !== liveSessionId()
            ? '<button type="button" class="ai-mention-close" data-close-ai-session="' + esc(t.sessionId) +
              '" title="关闭该按需会话" aria-label="关闭该按需会话">×</button>'
            : '') +
        '</div>'
    ).join('');
    box.classList.remove('hidden');
}

function showAiTargetPicker() {
    const current = currentAiTarget();
    if (ai.pinnedTargetKey && current) {
        ai.pinnedTargetKey = null;
        updateAiInputState();
        return;
    }
    const candidates = aiTargetCandidates(state.connections, aiTargetFromActive(), state.backgroundSessions);
    if (!candidates.length) {
        toast('请先保存或连接一台服务器。', 'error');
        return;
    }
    ai.mentionStart = -2; // opened by the target button; insert at the caret
    ai.mentionMatches = candidates;
    ai.mentionIndex = 0;
    renderAiMention();
}

function updateAiMention() {
    if (ai.updatingMention) return;
    const input = $('#ai-input');
    const caret = input.selectionStart;
    const text = input.value;
    const at = caret > 0 ? text.lastIndexOf('@', caret - 1) : -1;
    if (at < 0 || (at > 0 && !/[\s，。、；：！？,.;:!?（）()]/.test(text.charAt(at - 1)))
            || isEscapedAiMention(text, at)) {
        hideAiMention();
        return;
    }
    const query = text.substring(at + 1, caret);
    if (/[\r\n]/.test(query)) {
        hideAiMention();
        return;
    }
    const candidates = aiTargetCandidates(state.connections, aiTargetFromActive(), state.backgroundSessions);
    const q = query.trim().toLowerCase();
    const matches = candidates.filter(t => {
        if (!q) return true;
        const hay = (t.name + ' ' + t.description + ' ' + (t.group || '') + ' ' + (t.connectionId || '')).toLowerCase();
        return q.split(/\s+/).filter(Boolean).every(word => hay.includes(word));
    });
    if (!matches.length) {
        hideAiMention();
        return;
    }
    ai.mentionStart = at;
    ai.mentionMatches = matches;
    ai.mentionIndex = 0;
    renderAiMention();
}

function chooseAiMention(index) {
    const target = ai.mentionMatches[index];
    const input = $('#ai-input');
    if (!target || !input) return;
    const text = input.value;
    const caret = input.selectionStart;
    let start = ai.mentionStart === -2 ? caret : ai.mentionStart;
    let end = caret;
    if (start < 0 || start > text.length) start = caret;
    const candidates = aiTargetCandidates(state.connections, aiTargetFromActive(), state.backgroundSessions);
    const replacement = formatAiMention(target, candidates) + ' ';
    ai.updatingMention = true;
    input.value = text.substring(0, start) + replacement + text.substring(end);
    const next = start + replacement.length;
    input.setSelectionRange(next, next);
    ai.updatingMention = false;
    ai.pinnedTargetKey = aiTargetKey(target);
    rememberAiTarget(target);
    hideAiMention();
    autoGrowAiInput();
    updateAiInputState();
    input.focus();
}

function aiMentionAcceptsKey(e) {
    // Shift+Enter must remain a newline even while the @ completion popup is open.
    return e.key === 'Tab' || (e.key === 'Enter' && !e.shiftKey);
}

function handleAiMentionKey(e) {
    if (!ai.mentionMatches.length) return false;
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault();
        ai.mentionIndex = e.key === 'ArrowDown'
            ? Math.min(ai.mentionMatches.length - 1, ai.mentionIndex + 1)
            : Math.max(0, ai.mentionIndex - 1);
        renderAiMention();
        return true;
    }
    if (aiMentionAcceptsKey(e)) {
        e.preventDefault();
        chooseAiMention(ai.mentionIndex);
        return true;
    }
    if (e.key === 'Escape') {
        e.preventDefault();
        hideAiMention();
        return true;
    }
    return false;
}

function isEscapedAiMention(text, at) {
    let count = 0;
    for (let i = at - 1; i >= 0 && text.charAt(i) === '\\'; i--) count++;
    return count % 2 === 1;
}

function isAiMentionBoundary(c) {
    return !c || /[\s，。、；：！？,.;:!?（）()]/.test(c);
}

function matchAiMentionInCandidates(text, at, targets) {
    let best = null;
    let bestLength = -1;
    let ambiguous = false;
    (targets || []).forEach(target => {
        if (!target || !target.name) return;
        const mention = formatAiMention(target, targets);
        if (!text.startsWith(mention, at)) return;
        const after = at + mention.length;
        if (after < text.length && !isAiMentionBoundary(text.charAt(after))) return;
        if (mention.length > bestLength) {
            best = target;
            bestLength = mention.length;
            ambiguous = false;
        } else if (mention.length === bestLength && best && aiTargetKey(best) !== aiTargetKey(target)) {
            ambiguous = true;
        }
    });
    if (ambiguous) throw new Error('连接名存在歧义，请从 @ 列表选择带主机信息的完整目标。');
    return best;
}

function containsExplicitAiMentionInCandidates(text, targets) {
    let from = 0;
    while (from < text.length) {
        const at = text.indexOf('@', from);
        if (at < 0) return false;
        const beforeOk = at === 0 || isAiMentionBoundary(text.charAt(at - 1));
        if (beforeOk && !isEscapedAiMention(text, at) && matchAiMentionInCandidates(text, at, targets)) {
            return true;
        }
        from = at + 1;
    }
    return false;
}

function containsExplicitAiMention(text) {
    const targets = aiTargetCandidates(state.connections, aiTargetFromActive(), state.backgroundSessions);
    return containsExplicitAiMentionInCandidates(text, targets);
}

function resolveAiTargetFromText(text, targets, current) {
    let mentioned = null;
    let from = 0;
    while (from < text.length) {
        const at = text.indexOf('@', from);
        if (at < 0) break;
        from = at + 1;
        if ((at > 0 && !isAiMentionBoundary(text.charAt(at - 1))) || isEscapedAiMention(text, at)) {
            continue;
        }
        const match = matchAiMentionInCandidates(text, at, targets);
        if (!match) {
            let end = at + 1;
            while (end < text.length && !isAiMentionBoundary(text.charAt(end))) end++;
            throw new Error('未找到已保存或已连接的目标连接 ' + text.substring(at, end) + '。请从 @ 列表选择。');
        }
        if (mentioned && aiTargetKey(mentioned) !== aiTargetKey(match)) {
            throw new Error('一条消息只能指定一个目标连接；如需操作多台服务器，请分条发送。');
        }
        mentioned = match;
    }
    return mentioned || current || null;
}

function resolveSubmittedAiTarget(text) {
    const targets = aiTargetCandidates(state.connections, aiTargetFromActive(), state.backgroundSessions);
    return resolveAiTargetFromText(text, targets, currentAiTarget());
}

function updateAiTargetButton(target) {
    const btn = $('#ai-target-btn');
    if (!btn) return;
    const stale = !!ai.pinnedTargetKey && !target;
    btn.classList.toggle('stale', stale);
    if (stale) {
        btn.textContent = '目标：原连接已断开或已删除（点击重选）';
    } else if (target) {
        const stateText = target.savedOnly ? ' · 未打开（发送时连接）' : (ai.pinnedTargetKey ? ' · 取消固定' : '');
        btn.textContent = '目标：' + target.name + ' · ' + target.description + stateText;
    } else {
        btn.textContent = '目标：未选择连接';
    }
}

function updateAiInputState() {
    const target = currentAiTarget();
    const canCompose = !!target;
    const targetSavedOnly = !!target && !!target.savedOnly;
    const targetDisconnected = !!ai.pinnedTargetKey && !target;
    const locked = aiLocked();
    const canCancel = aiComposerCanCancel(ai.requestInFlight, ai.awaitingApproval, ai.executingTool);
    const input = $('#ai-input');
    const send = $('#ai-send');
    updateAiTargetButton(target);
    input.disabled = !canCompose;
    input.placeholder = canCompose
        ? (targetSavedOnly ? '发送后将按需连接 ' + target.name + '；也可先编辑消息…'
            : '向 AI 提问，例如：@' + target.name + ' 检查磁盘…')
        : (targetDisconnected ? '原目标连接已断开，请点击上方目标按钮重选' : '请先连接一台服务器，或在 @ 列表选择已保存连接');
    send.disabled = !canCancel && (!canCompose || locked);
    send.dataset.mode = canCancel ? 'cancel' : 'send';
    send.setAttribute('aria-label', canCancel ? '取消当前等待' : '发送');
    send.title = canCancel
        ? (ai.requestInFlight ? '取消等待 AI 响应（不会执行命令）' : '取消全部等待批准的命令')
        : (ai.executingTool ? '命令正在远程执行，暂不能从输入框取消' : '发送');
    send.innerHTML = canCancel
        ? '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>'
        : '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 12h15"/><path d="M13 6l6 6-6 6"/></svg>';
    const hint = $('#ai-hint');
    hint.className = 'ai-hint';
    hint.textContent = aiComposerHint(targetDisconnected, targetSavedOnly, canCompose,
        ai.requestInFlight, ai.awaitingApproval, ai.executingTool);
    if (targetDisconnected || targetSavedOnly || ai.awaitingApproval || ai.executingTool) {
        hint.classList.add('warn');
    } else if (ai.requestInFlight) {
        hint.classList.add('busy');
    }
    updateAiBusyIndicator();
}

function scrollAiToBottom() {
    const box = $('#ai-messages');
    if (box) box.scrollTop = box.scrollHeight;
}

const AI_SUGGESTIONS = [
    '查看磁盘使用情况和占用最大的目录',
    '检查系统负载、内存和资源占用最高的进程',
    '查看最近登录记录和失败的登录尝试'
];

function aiEmptyHtml() {
    return '<div class="ai-empty">' +
        '<div class="ai-empty-ico">✦</div>' +
        '<h2>今天想做点什么？</h2>' +
        '<p>AI 会结合当前终端的最近输出给出建议。涉及执行的命令必须由你批准后才会运行。</p>' +
        AI_SUGGESTIONS.map(s => '<button class="suggest-chip" data-suggest="' + esc(s) + '"><span class="arrow">→</span><span>' + esc(s) + '</span></button>').join('') +
        '<button class="btn" id="ai-empty-config">配置 AI 模型</button>' +
        '</div>';
}

function unknownCommandRisk() {
    return {
        level: 'L2', label: '需确认的未知操作',
        reasons: ['风险分析不可用，按未知操作处理'],
        matchedRules: ['ANALYZER_UNAVAILABLE'], requiresExtraConfirmation: false
    };
}

function assessCommandRisk(command) {
    try {
        if (!nativeBridge() || !nativeBridge().assessCommandRisk) {
            return unknownCommandRisk();
        }
        const raw = nativeBridge().assessCommandRisk(command);
        const risk = typeof raw === 'string' ? JSON.parse(raw) : raw;
        if (!risk || !/^L[0-4]$/.test(risk.level || '')) return unknownCommandRisk();
        return {
            level: risk.level,
            label: risk.label || risk.level,
            reasons: Array.isArray(risk.reasons) ? risk.reasons.slice(0, 3) : [],
            matchedRules: Array.isArray(risk.matchedRules) ? risk.matchedRules : [],
            requiresExtraConfirmation: risk.level === 'L4' || risk.requiresExtraConfirmation === true
        };
    } catch (e) {
        return unknownCommandRisk();
    }
}

function toolRiskHtml(tool) {
    const risk = tool.risk || unknownCommandRisk();
    const reasons = (risk.reasons || []).slice(0, 3);
    return '<div class="tool-risk risk-' + esc((risk.level || 'L2').toLowerCase()) + '">' +
        '<div class="tool-risk-title">风险 ' + esc(risk.level) + ' · ' + esc(risk.label) + '</div>' +
        reasons.map(reason => '<div>• ' + esc(reason) + '</div>').join('') +
        '<div class="tool-risk-note">仅作本地辅助判断；每条命令仍需你明确批准，不会自动执行。</div></div>';
}

function toolCardHtml(entry, ti) {
    const tool = entry.tools[ti];
    const c = tool.call;
    let badgeHtml;
    if (tool.status === 'pending') badgeHtml = '<span class="tool-badge pending">等待批准</span>';
    else if (tool.status === 'executing') badgeHtml = '<span class="tool-badge executing">正在执行…</span>';
    else if (tool.status === 'rejected') badgeHtml = '<span class="tool-badge rejected">已拒绝</span>';
    else if (tool.status === 'cancelled') badgeHtml = '<span class="tool-badge rejected">已取消</span>';
    else if (tool.status === 'done' && !tool.error && tool.result && !exitCodeKnown(tool.result)) {
        badgeHtml = '<span class="tool-badge done">已结束 · 退出码未知 · ' + fmtTime(tool.result.durationMs) + '</span>';
    } else {
        const r = tool.result;
        if (tool.error) {
            if (r && r.timedOut) badgeHtml = '<span class="tool-badge fail">执行超时 · ' + fmtTime(r.durationMs) + '</span>';
            else if (r) badgeHtml = '<span class="tool-badge fail">执行失败 · exit ' + r.exitCode + ' · ' + fmtTime(r.durationMs) + '</span>';
            else badgeHtml = '<span class="tool-badge fail">执行失败</span>';
        } else {
            badgeHtml = '<span class="tool-badge done">已执行 · exit 0 · ' + fmtTime(r ? r.durationMs : 0) + '</span>';
        }
    }
    let actions = '';
    let timeoutEditor = '';
    if (tool.status === 'pending') {
        const timeoutValue = normalizeCommandTimeoutSeconds(tool.timeoutSeconds, AI_COMMAND_TIMEOUT_DEFAULT);
        timeoutEditor = '<label class="tool-timeout">本次超时 ' +
            '<input type="number" inputmode="numeric" min="' + AI_COMMAND_TIMEOUT_MIN +
            '" max="' + AI_COMMAND_TIMEOUT_MAX + '" step="10" value="' + timeoutValue +
            '" data-timeout-input="1" data-e="' + entry._idx + '" data-t="' + ti + '">' +
            '<span>秒（1–300）</span></label>';
        actions = '<div class="tool-actions">' +
            '<button class="btn danger small" data-texec="0" data-e="' + entry._idx + '" data-t="' + ti + '">拒绝</button>' +
            '<button class="btn small" data-tcancel="1" data-e="' + entry._idx + '" data-t="' + ti + '">取消</button>' +
            '<button class="btn success small" data-texec="1" data-e="' + entry._idx + '" data-t="' + ti + '">执行</button>' +
            '</div>';
    }
    const copyCommand = copyButtonHtml('command', entry._idx, ' data-t="' + ti + '"', '复制命令');
    const copyExplanation = c.explanation
        ? copyButtonHtml('explanation', entry._idx, ' data-t="' + ti + '"', '复制解释') : '';
    const copyResult = copyButtonHtml('result', entry._idx, ' data-t="' + ti + '"', '复制结果');
    let resultHtml = '';
    if (tool.status === 'cancelled') {
        resultHtml = '<div class="tool-result"><div class="tool-note">已取消该等待审批任务，命令未执行。</div></div>';
    }
    if (tool.status === 'done') {
        const resultHead = '<div class="tool-result-head"><span>执行结果</span>' + copyResult + '</div>';
        if (tool.result) {
            const r = tool.result;
            const failed = tool.error;
            let note = '';
            if (r.timedOut) note = '命令执行超时，已终止。';
            else if (r.truncated) note = '输出过长，接收结果已截断；复制和导出仅包含实际收到的内容。';
            let output = r.output || '';
            if (output.length > 3000) output = output.substring(0, 3000) + '\n…[界面仅显示前 3000 个字符，完整结果可复制或导出]';
            if (!output.trim()) output = '（无输出）';
            resultHtml = '<div class="tool-result' + (failed ? ' error' : '') + '">' + resultHead +
                (note ? '<div class="tool-note' + (failed ? ' error' : '') + '">' + esc(note) + '</div>' : '') +
                '<pre class="tool-output' + (failed ? ' error' : '') + '">' + esc(output.trimEnd()) + '</pre></div>';
        } else {
            resultHtml = '<div class="tool-result error">' + resultHead +
                '<div class="tool-note error">' + esc(tool.resultMessage || '执行失败') + '</div></div>';
        }
    }
    return '<div class="tool-card">' +
        '<div class="tool-head"><span class="tool-title">› 请求执行命令</span>' + badgeHtml + '</div>' +
        (entry.target ? '<div class="tool-target">目标：' + esc(entry.target) + '</div>' : '') +
        '<div class="tool-copy-row">' + copyCommand + copyExplanation + '</div>' +
        '<div class="tool-cmd">$ ' + esc(c.command) + '</div>' +
        toolRiskHtml(tool) +
        (c.explanation ? '<div class="tool-explain">' + esc(c.explanation) + '</div>' : '') +
        timeoutEditor + actions + resultHtml + '</div>';
}

function renderAi() {
    const box = $('#ai-messages');
    if (!ai.entries.length) {
        box.innerHTML = aiEmptyHtml();
        return;
    }
    let html = '';
    ai.entries.forEach((entry, ei) => {
        entry._idx = ei;
        if (entry.type === 'user') {
            html += '<div class="msg-row user"><div class="user-target">目标：' + esc(entry.target || '当前连接') +
                '</div><div class="user-main"><div class="bubble-user">' + esc(entry.text) + '</div>' +
                '<div class="msg-actions user-actions">' + copyButtonHtml('user', ei, '', '复制消息') +
                '</div></div></div>';
        } else if (entry.type === 'assistant') {
            html += '<div class="msg-row"><div class="avatar-ai">✦</div><div class="msg-col">';
            if (entry.target) html += '<div class="ai-target-badge">目标：' + esc(entry.target) + '</div>';
            if (entry.content && entry.content.trim()) {
                html += '<div class="md-body">' + renderMarkdown(entry.content, ei) + '</div>' +
                    '<div class="msg-actions">' + copyButtonHtml('reply', ei, '', '复制回复') + '</div>';
            }
            if (entry.tools && entry.tools.length) {
                entry.tools.forEach((t, ti) => { html += toolCardHtml(entry, ti); });
            }
            html += '</div></div>';
        } else if (entry.type === 'notice') {
            html += '<div class="ai-notice"><span>' + esc(entry.text) + '</span>' +
                (entry.retry ? '<button class="link-btn retry-btn" data-session="' + esc(entry.sessionId || '') +
                    '" data-connection="' + esc(entry.connectionId || '') + '">重试</button>' : '') + '</div>';
        }
    });
    if (ai.requestInFlight) {
        html += '<div class="msg-row"><div class="avatar-ai">✦</div><div class="msg-col"><div class="typing"><span></span><span></span><span></span></div></div></div>';
    }
    box.innerHTML = html;
    scrollAiToBottom();
}

function historyScopeMatches(sessionId, connectionId, item) {
    // Older records may lack scope metadata. Never fall back to an explicitly
    // different host/session when matching a multi-host conversation.
    if (sessionId != null && item.sessionId != null && item.sessionId !== sessionId) return false;
    if (connectionId != null && item.connectionId != null && item.connectionId !== connectionId) return false;
    return true;
}

function findHistoryToolContent(history, callId, entry, call, occurrence = 0) {
    if (!Array.isArray(history) || !callId) return '';
    const sessionId = (call && call.sessionId) || (entry && entry.sessionId);
    const connectionId = (call && call.connectionId) || (entry && entry.connectionId);
    let matched = 0;
    for (let i = 0; i < history.length; i++) {
        const item = history[i];
        if (!item || item.role !== 'tool' || item.toolCallId !== callId) continue;
        if (!historyScopeMatches(sessionId, connectionId, item)) continue;
        if (matched === occurrence) return item.content || '';
        matched++;
    }
    return '';
}

function toolCallOccurrence(entries, entryIndex, toolIndex) {
    const list = Array.isArray(entries) ? entries : [];
    const entry = list[entryIndex];
    const tool = entry && entry.tools && entry.tools[toolIndex];
    const call = tool && tool.call;
    if (!call || !call.id) return 0;
    const sessionId = call.sessionId || entry.sessionId;
    const connectionId = call.connectionId || entry.connectionId;
    let occurrence = 0;
    for (let ei = 0; ei <= entryIndex && ei < list.length; ei++) {
        const otherEntry = list[ei];
        if (!otherEntry || otherEntry.type !== 'assistant') continue;
        const tools = otherEntry.tools || [];
        for (let ti = 0; ti < tools.length; ti++) {
            if (ei === entryIndex && ti === toolIndex) return occurrence;
            const otherCall = tools[ti] && tools[ti].call;
            if (!otherCall || otherCall.id !== call.id) continue;
            const otherSession = otherCall.sessionId || otherEntry.sessionId;
            const otherConnection = otherCall.connectionId || otherEntry.connectionId;
            if (historyScopeMatches(sessionId, connectionId, {
                sessionId: otherSession, connectionId: otherConnection
            })) occurrence++;
        }
    }
    return occurrence;
}

function toolResultCopyText(entry, tool, history, occurrence = 0) {
    if (tool.result) return historyTextFromResult(tool.result);
    if (tool.resultMessage) return tool.resultMessage;
    return findHistoryToolContent(history, tool.call && tool.call.id, entry, tool.call, occurrence);
}

function exitCodeKnown(result) {
    return Number.isInteger(result.exitCode) && result.exitCode !== -1;
}

function toolStatusMarkdown(tool) {
    if (tool.status === 'pending') return '等待批准';
    if (tool.status === 'executing') return '正在执行';
    if (tool.status === 'rejected') return '已拒绝';
    if (tool.status === 'cancelled') return '已取消';
    if (tool.result) {
        const r = tool.result;
        let status = r.timedOut ? '执行超时'
            : (!exitCodeKnown(r) ? '已结束，退出码未知' : (r.exitCode === 0 ? '执行成功' : '执行失败'));
        status += exitCodeKnown(r) ? '；exit ' + r.exitCode : '；exit unknown';
        status += '；耗时 ' + fmtTime(r.durationMs);
        if (r.truncated) status += '；结果本身已被标记为截断';
        return status;
    }
    return '执行失败' + (tool.resultMessage ? '：' + tool.resultMessage : '');
}

function markdownFenceFor(code, info) {
    const source = String(code == null ? '' : code);
    let fence = '```';
    while (source.includes(fence)) fence += '`';
    return fence + (info || '') + '\n' + source + (source.endsWith('\n') ? '' : '\n') + fence;
}

// Pure formatter: never reads rendered DOM, so truncated display text cannot leak into exports.
function buildAiMarkdown(entries, history) {
    const list = Array.isArray(entries) ? entries : [];
    let out = '# AI 对话记录\n\n';
    list.forEach((entry, ei) => {
        if (entry.type === 'user') {
            out += '## 用户消息\n\n';
            if (entry.target) out += '目标：' + entry.target + '\n\n';
            out += String(entry.text || '') + '\n\n';
            return;
        }
        if (entry.type === 'notice') {
            out += '## 系统通知\n\n' + String(entry.text || '') + '\n\n';
            return;
        }
        if (entry.type !== 'assistant') return;
        out += '## AI 回复\n\n';
        if (entry.target) out += '目标：' + entry.target + '\n\n';
        out += (entry.content && entry.content.trim() ? String(entry.content) : '（无文本回复）') + '\n\n';
        (entry.tools || []).forEach((tool, ti) => {
            const call = tool.call || {};
            out += '### 命令 ' + (ti + 1) + '\n\n';
            if (entry.target) out += '目标：' + entry.target + '\n\n';
            out += '命令：\n\n' + markdownFenceFor(call.command, 'bash') + '\n\n';
            if (call.explanation) out += '解释：\n\n' + String(call.explanation) + '\n\n';
            out += '执行状态：' + toolStatusMarkdown(tool) + '\n\n';
            if (tool.result) {
                out += '实际接收输出：\n\n' + markdownFenceFor(tool.result.output || '', 'text') + '\n\n';
            } else {
                const historyContent = findHistoryToolContent(history, call.id, entry, call,
                    toolCallOccurrence(list, ei, ti));
                const note = historyContent || tool.resultMessage || '';
                if (note) out += '结果说明：\n\n' + note + '\n\n';
            }
        });
    });
    return out;
}

function copyChatText(text, successMessage) {
    const value = String(text == null ? '' : text);
    if (!value) {
        toast('暂无可复制的内容', 'error');
        return;
    }
    try {
        if (nativeBridge() && typeof nativeBridge().copyChatText === 'function') {
            nativeBridge().copyChatText(value);
            return;
        }
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(value).then(() => toast(successMessage || '已复制', 'success'))
                .catch(() => toast('复制失败', 'error'));
            return;
        }
    } catch (err) {
        toast('复制失败：' + (err.message || err), 'error');
        return;
    }
    toast('当前环境不支持复制', 'error');
}

function copyChatPart(kind, entryIndex, toolIndex, codeIndex) {
    const entry = ai.entries[entryIndex];
    if (!entry) return;
    if (kind === 'user' || kind === 'reply') {
        copyChatText(entry.content != null ? entry.content : entry.text);
        return;
    }
    if (kind === 'code') {
        const blocks = extractMarkdownCodeBlocks(entry.content);
        if (codeIndex >= 0 && codeIndex < blocks.length) copyChatText(blocks[codeIndex]);
        return;
    }
    const tool = entry.tools && entry.tools[toolIndex];
    if (!tool || !tool.call) return;
    if (kind === 'command') copyChatText(tool.call.command);
    else if (kind === 'explanation') copyChatText(tool.call.explanation);
    else if (kind === 'result') {
        copyChatText(toolResultCopyText(entry, tool, ai.history,
            toolCallOccurrence(ai.entries, entryIndex, toolIndex)));
    }
}

async function uploadCodeBlock(entryIndex, codeIndex) {
    const entry = ai.entries[entryIndex];
    if (!entry || entry.type !== 'assistant') return;
    const blocks = extractMarkdownCodeBlocks(entry.content);
    if (!(codeIndex >= 0 && codeIndex < blocks.length)) {
        toast('未找到要上传的代码块', 'error');
        return;
    }
    await openScriptUploadPreview({
        code: blocks[codeIndex],
        initialName: defaultScriptFileName(''),
        target: await resolveScriptUploadTarget(entry, currentAiTarget(), openAiSession)
    });
}

async function openLocalScriptForUpload() {
    const current = currentAiTarget();
    let target;
    try {
        target = await resolveScriptUploadTarget(current, current, openAiSession);
    } catch (err) {
        toast(err.message || '无法确定上传目标', 'error');
        return;
    }
    if (!target || !target.sessionId) {
        toast('请先连接服务器，或使用 @ 选择已保存连接。', 'error');
        return;
    }
    try {
        const picked = await pickLocalScript();
        if (!picked || picked.cancelled) return;
        if (!picked.text) {
            toast('所选文件无法作为文本脚本读取；请改用文件面板上传二进制文件。', 'error');
            return;
        }
        await openScriptUploadPreview({
            code: picked.text,
            initialName: sanitizeRemoteFileName(picked.name || 'script.sh'),
            target
        });
    } catch (err) {
        toast(err.message || '读取本地脚本失败', 'error');
    }
}

function pickLocalScript() {
    return new Promise((resolve, reject) => {
        const bridge = nativeBridge();
        if (!bridge || typeof bridge.pickScript !== 'function') {
            reject(new Error('当前版本不支持系统文件选择器读取脚本。'));
            return;
        }
        scriptPickerResolver = { resolve, reject };
        try {
            bridge.pickScript();
        } catch (err) {
            scriptPickerResolver = null;
            reject(err);
        }
    });
}

let scriptPickerResolver = null;

window.__scriptPickEvent = function (json) {
    const resolver = scriptPickerResolver;
    scriptPickerResolver = null;
    if (!resolver) return;
    let ev;
    try {
        ev = typeof json === 'string' ? JSON.parse(json) : json;
    } catch (err) {
        resolver.reject(new Error('系统文件选择器返回内容无法解析。'));
        return;
    }
    if (!ev || ev.status === 'cancel') {
        resolver.resolve({ cancelled: true });
        return;
    }
    if (ev.status === 'error') {
        resolver.reject(new Error(ev.message || '选择本地脚本失败。'));
        return;
    }
    if (ev.status === 'picked') {
        resolver.resolve({
            name: ev.name,
            sizeBytes: Number(ev.sizeBytes) || 0,
            sha256: ev.sha256 || '',
            text: typeof ev.text === 'string' ? ev.text : '',
            truncated: !!ev.truncated
        });
        return;
    }
    resolver.reject(new Error('未知的文件选择器状态。'));
};

async function openScriptUploadPreview(options) {
    const target = options.target;
    if (!target || !target.sessionId) {
        toast('目标 SSH 会话未建立；脚本未上传，也不会改发其他连接。', 'error');
        return;
    }
    const code = options.code || '';
    const reportedCwd = terminalCwdForSession(target.sessionId);
    const initialDir = resolveInitialRemoteDir(reportedCwd) || '';
    const initialName = sanitizeRemoteFileName(options.initialName || defaultScriptFileName(''));
    let sha256 = options.sha256 || '';
    if (!sha256) {
        try {
            const bridge = nativeBridge();
            if (bridge && typeof bridge.hashScriptText === 'function') {
                sha256 = bridge.hashScriptText(code);
            }
        } catch (err) {
            sha256 = '';
        }
    }
    showScriptUploadModal({
        target, code, initialDir, initialName, sha256,
        byteLength: options.byteLength || utf8ByteLength(code)
    });
}

function showScriptUploadModal(options) {
    const target = options.target;
    const sizeText = String(options.byteLength || utf8ByteLength(options.code));
    openModal(
        '<div class="modal-head"><div><div class="modal-title">上传脚本到指定连接</div>' +
        '<div class="preview-meta">' + esc(target.name + ' · ' + (target.description || '')) + '</div></div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body script-upload-form">' +
        '<div class="form-group"><label class="form-label">远程绝对目录</label>' +
        '<input class="form-input" id="su-dir" autocapitalize="off" autocorrect="off" spellcheck="false" value="' +
        esc(options.initialDir || '') + '" placeholder="例如 /home/ops/scripts">' +
        '<div class="form-hint" id="su-dir-hint">终端未上报 Shell 当前目录；请输入或确认绝对目录，留空不会默认使用家目录。</div></div>' +
        '<div class="form-group"><label class="form-label">文件名</label>' +
        '<input class="form-input" id="su-name" autocapitalize="off" autocorrect="off" spellcheck="false" value="' +
        esc(options.initialName || 'script.sh') + '"></div>' +
        '<div class="form-group"><label class="form-label">SHA-256（上传前计算）</label>' +
        '<input class="form-input script-hash" id="su-sha" readonly value="' +
        esc(options.sha256 || '原生哈希不可用，上传后以服务端结果为准') + '"></div>' +
        '<div class="form-row">' +
        '<div class="form-group"><label class="form-label">同名策略</label><select class="form-select" id="su-policy">' +
        '<option value="FAIL">遇到同名文件即停止（默认）</option>' +
        '<option value="OVERWRITE">覆盖同名文件</option>' +
        '<option value="RENAME">自动重命名新文件</option>' +
        '<option value="BACKUP">备份旧文件后覆盖</option>' +
        '</select></div>' +
        '<div class="form-group"><label class="form-label">UTF-8 字节数</label>' +
        '<input class="form-input" value="' + esc(sizeText) + '" readonly></div></div>' +
        '<label class="form-check"><input type="checkbox" id="su-exec"> 上传后通过 SFTP 属性添加执行权限（不执行脚本）</label>' +
        '<div class="form-hint">上传与执行分离：可先只上传；若选择上传后执行，上传成功后还会显示完整命令和独立风险卡片，需再次批准。</div>' +
        '<div class="form-error" id="su-error"></div></div>' +
        '<div class="modal-foot"><button class="btn" data-modal-close>取消</button>' +
        '<button class="btn" id="su-submit">只上传</button>' +
        '<button class="btn primary" id="su-submit-run">上传并执行…</button></div>',
        root => {
            const dirInput = root.querySelector('#su-dir');
            const nameInput = root.querySelector('#su-name');
            const policyInput = root.querySelector('#su-policy');
            const execInput = root.querySelector('#su-exec');
            const errorBox = root.querySelector('#su-error');
            const submit = root.querySelector('#su-submit');
            const submitRun = root.querySelector('#su-submit-run');
            if (options.initialDir) {
                root.querySelector('#su-dir-hint').textContent = '目录来自终端 OSC 7 上报；仍可修改。';
            }
            const submitUpload = async runAfter => {
                const directory = normalizeRemoteDirectory(dirInput.value);
                const fileName = sanitizeRemoteFileName(nameInput.value);
                if (!dirInput.value.trim() || !directory.startsWith('/')) {
                    errorBox.textContent = '请输入远程绝对目录（以 / 开头）；未知 Shell 目录不会使用家目录代替。';
                    dirInput.focus();
                    return;
                }
                if (!fileName || fileName === '.' || fileName === '..') {
                    errorBox.textContent = '请输入有效文件名。';
                    nameInput.focus();
                    return;
                }
                const policy = policyInput.value;
                if (policy === 'OVERWRITE' || policy === 'BACKUP') {
                    const ok = await confirmDialog(
                        policy === 'BACKUP' ? '确认备份并覆盖同名脚本' : '确认覆盖同名脚本',
                        '目标：' + target.name + '\n路径：' + joinRemotePath(directory, fileName) +
                        '\n策略：' + (policy === 'BACKUP' ? '先备份旧文件，再写入新文件' : '直接覆盖旧文件') +
                        '\n\n上传不会执行脚本。',
                        policy === 'BACKUP' ? '备份并上传' : '覆盖并上传', true);
                    if (!ok) return;
                }
                submit.disabled = true;
                submitRun.disabled = true;
                submit.textContent = '上传中…';
                submitRun.textContent = '上传中…';
                errorBox.textContent = '';
                try {
                    const result = await call('sftp.uploadText', {
                        sessionId: target.sessionId,
                        connectionId: target.connectionId,
                        connectionName: target.name,
                        directory,
                        fileName,
                        content: options.code,
                        conflictPolicy: policy,
                        addExecutePermission: !!execInput.checked
                    });
                    const finalPath = (result && result.remotePath) || joinRemotePath(directory, fileName);
                    const correlationId = (result && result.correlationId)
                        || ('upload_' + Date.now().toString(36));
                    closeModal();
                    toast('脚本已上传：' + finalPath, 'success');
                    if (runAfter) {
                        prepareUploadedScriptExecution(target, finalPath, policy,
                            !!execInput.checked, correlationId);
                    } else {
                        pushNotice('脚本已上传到 ' + finalPath + '。上传动作不会自动执行；可在终端检查后手动运行，或在 AI 中另行请求批准执行。');
                    }
                } catch (err) {
                    submit.disabled = false;
                    submitRun.disabled = false;
                    submit.textContent = '只上传';
                    submitRun.textContent = '上传并执行…';
                    errorBox.textContent = '上传失败：' + (err.message || err);
                }
            };
            submit.addEventListener('click', () => submitUpload(false));
            submitRun.addEventListener('click', () => submitUpload(true));
        }
    );
}

function pushNotice(text) {
    ai.entries.push({ type: 'notice', text });
    renderAi();
}

function shellQuote(value) {
    return "'" + String(value == null ? '' : value).replace(/'/g, "'\\''") + "'";
}

function uploadedScriptRunCommand(remotePath, addExecutePermission) {
    const quoted = shellQuote(remotePath);
    return addExecutePermission ? 'chmod +x ' + quoted + ' && ' + quoted : quoted;
}

async function prepareUploadedScriptExecution(target, remotePath, policy, addExecutePermission, correlationId) {
    const command = uploadedScriptRunCommand(remotePath, addExecutePermission);
    const approved = await confirmDialog('确认执行刚上传的脚本',
        '目标：' + target.name + '\n路径：' + remotePath +
        '\n冲突策略：' + policy +
        '\n执行位：' + (addExecutePermission ? '上传时通过 SFTP 属性添加' : '未额外添加') +
        '\n\n完整命令：\n' + command +
        '\n\n这是上传后的独立执行授权。拒绝或取消都不会删除已上传文件。',
        '继续到风险确认', true);
    if (!approved) {
        pushNotice('已取消上传后的执行；脚本已保留在 ' + remotePath + '，本次未运行。');
        return;
    }
    const call = {
        id: correlationId,
        name: 'run_command',
        command,
        explanation: '执行刚上传到 ' + remotePath + ' 的脚本；上传与执行分别授权和审计。',
        sessionId: target.sessionId,
        connectionId: target.connectionId,
        connectionName: target.name
    };
    const entry = {
        type: 'assistant',
        content: '已上传脚本 `' + remotePath + '`。请在下方核对完整命令、风险提示和目标后决定是否执行；上传动作本身没有运行脚本。',
        target: target.name + (target.description ? ' · ' + target.description : ''),
        sessionId: target.sessionId,
        connectionId: target.connectionId,
        uploadCorrelationId: correlationId,
        standaloneUploadExecution: true,
        tools: [{
            call,
            status: 'pending',
            risk: assessCommandRisk(command),
            timeoutSeconds: AI_COMMAND_TIMEOUT_DEFAULT
        }]
    };
    ai.entries.push(entry);
    ai.pendingEntry = entry;
    ai.pendingSession = target.sessionId;
    ai.awaitingApproval = true;
    entry.tools.forEach(tool => recordToolAudit(entry, tool, {
        approval: 'PENDING',
        status: 'WAITING_APPROVAL',
        toolCallId: correlationId
    }));
    updateAiInputState();
    renderAi();
}

function exportAiChat() {
    if (!ai.entries.length) {
        toast('当前对话还没有内容', 'error');
        return;
    }
    const markdown = buildAiMarkdown(ai.entries, ai.history);
    try {
        if (nativeBridge() && typeof nativeBridge().exportChatMarkdown === 'function') {
            nativeBridge().exportChatMarkdown(markdown);
            toast('请选择 Markdown 文件的保存位置');
            return;
        }
    } catch (err) {
        toast('导出失败：' + (err.message || err), 'error');
        return;
    }
    toast('当前环境不支持导出', 'error');
}

function handleAiComposerAction() {
    if (aiComposerCanCancel(ai.requestInFlight, ai.awaitingApproval, ai.executingTool)) {
        cancelAiWait();
    } else {
        submitChat();
    }
}

function cancelAiWait() {
    if (ai.requestInFlight) {
        ai.generation++;
        ai.requestInFlight = false;
        ai.entries.push({
            type: 'notice',
            text: '已取消等待 AI 响应；没有命令被批准或执行。'
        });
        updateAiInputState();
        renderAi();
        return;
    }
    if (ai.awaitingApproval && !ai.executingTool) {
        const entry = ai.pendingEntry;
        if (entry && entry.tools) {
            entry.tools.forEach((tool, index) => cancelTool(entry, index, false));
        }
        finishCancelledAiBatch(entry);
    }
}

function finishCancelledAiBatch(entry) {
    ai.awaitingApproval = false;
    ai.pendingEntry = null;
    ai.pendingSession = null;
    updateAiInputState();
    renderAi();
}

function submitChat() {
    if (aiLocked()) return;
    const input = $('#ai-input');
    const text = input.value.trim();
    if (!text) return;
    let target;
    try {
        target = resolveSubmittedAiTarget(text);
    } catch (err) {
        toast(err.message, 'error');
        return;
    }
    if (!target) {
        toast('请先连接一台服务器，或使用 @ 选择已连接的目标。', 'error');
        return;
    }
    const explicitMention = containsExplicitAiMention(text);
    if (explicitMention || ai.pinnedTargetKey || target.savedOnly) {
        ai.pinnedTargetKey = aiTargetKey(target);
        rememberAiTarget(target);
    }
    input.value = '';
    hideAiMention();
    autoGrowAiInput();
    const targetLabel = target.name + ' · ' + target.description;
    ai.entries.push({
        type: 'user', text, target: targetLabel,
        sessionId: target.sessionId, connectionId: target.connectionId
    });
    ai.history.push({
        role: 'user', content: text, target: targetLabel,
        sessionId: target.sessionId, connectionId: target.connectionId
    });
    renderAi();
    beginAiRequest(target, ai.generation);
}

function beginAiRequest(requestedTarget, gen) {
    if (!requestedTarget) {
        ai.entries.push({ type: 'notice', text: '未选择目标连接；请先连接服务器，或使用 @ 选择已保存连接。' });
        updateAiInputState();
        renderAi();
        return;
    }
    if (requestedTarget.sessionId && findOpenSessionForConnection(requestedTarget.connectionId)) {
        requestAi(requestedTarget.sessionId, gen);
        return;
    }
    const conn = state.connections.find(c => c.id === requestedTarget.connectionId);
    if (!conn) {
        ai.entries.push({ type: 'notice', text: '保存的目标连接已被删除；请重新选择连接。' });
        updateAiInputState();
        renderAi();
        return;
    }
    updateAiInputState();
    openAiSession(conn).then(opened => {
        if (gen !== ai.generation) return;
        const target = Object.assign({}, requestedTarget, {
            sessionId: opened.sessionId, savedOnly: false
        });
        rememberAiTarget(target);
        if (ai.pinnedTargetKey === 'c:' + conn.id) ai.pinnedTargetKey = 's:' + opened.sessionId;
        requestAi(opened.sessionId, gen);
    }).catch(err => {
        if (gen !== ai.generation) return;
        const message = (err && err.message) || '连接失败';
        ai.entries.push({
            type: 'notice',
            text: '无法按需连接到 ' + requestedTarget.name + ' · ' + requestedTarget.description
                + '：' + message + '。消息未发送，也没有改发到其他连接；请补全密码、确认主机密钥或检查网络后重试。',
            retry: true,
            connectionId: requestedTarget.connectionId,
            target: requestedTarget
        });
        updateAiInputState();
        renderAi();
    });
}

function requestAi(preferredSessionId, requestGeneration) {
    const gen = requestGeneration || ai.generation;
    let target = preferredSessionId
        ? (() => {
            const active = aiTargetFromActive();
            if (active && active.sessionId === preferredSessionId) return active;
            const bg = aiTargetFromBackground(preferredSessionId);
            if (bg) return bg;
            const sessionInfo = findOpenSessionForConnection(
                (ai.targetCache['s:' + preferredSessionId] || {}).connectionId
            );
            return sessionInfo && sessionInfo.sessionId === preferredSessionId
                ? (ai.targetCache['s:' + preferredSessionId] || null)
                : null;
        })()
        : currentAiTarget();
    if (!target && preferredSessionId) {
        target = ai.targetCache['s:' + preferredSessionId] || null;
        if (target && target.connectionId) {
            target = Object.assign({}, target, { sessionId: null, savedOnly: true });
        }
    }
    if (!target) {
        ai.entries.push({
            type: 'notice', text: '目标 SSH 会话已断开或不存在；命令未执行。请重新连接或切换目标后重试。'
        });
        updateAiInputState();
        renderAi();
        return;
    }
    if (!target.sessionId || !findOpenSessionForConnection(target.connectionId)) {
        beginAiRequest(target, gen);
        return;
    }
    rememberAiTarget(target);
    const sessionId = target.sessionId;
    if (countAiToolRounds(ai.history, sessionId) >= AI_MAX_TOOL_ROUNDS) {
        ai.entries.push({ type: 'notice', text: aiToolRoundLimitMessage(AI_MAX_TOOL_ROUNDS) });
        updateAiInputState();
        renderAi();
        return;
    }
    ai.requestInFlight = true;
    updateAiInputState();
    renderAi();
    call('ai.chat', {
        sessionId,
        connectionId: target.connectionId,
        connectionName: target.name,
        messages: ai.history,
        context: {
            terminalExcerpt: sessionId === liveSessionId() ? getTerminalExcerpt() : '',
            recentCommands: (state.sessionRecentCommands && state.sessionRecentCommands[sessionId])
                || (sessionId === liveSessionId() ? state.recentCommands.slice(-30) : []),
            currentWorkingDirectory: terminalCwdForSession(sessionId)
        }
    }).then(resp => {
        if (gen !== ai.generation) return;
        ai.requestInFlight = false;
        const content = (resp && resp.content) || '';
        const rawCalls = (resp && resp.toolCalls) || [];
        const calls = rawCalls.filter(c => c && c.command && c.command.trim()).map((c, i) => ({
            id: c.id || ('call_' + Date.now() + '_' + i),
            name: c.name || 'run_command',
            command: c.command,
            explanation: c.explanation || ''
        }));
        const targetLabel = target.name + ' · ' + target.description;
        calls.forEach(c => {
            c.sessionId = target.sessionId;
            c.connectionId = target.connectionId;
            c.connectionName = target.name;
        });
        const turn = {
            role: 'assistant', content, target: targetLabel,
            sessionId, connectionId: target.connectionId
        };
        if (calls.length) turn.toolCalls = calls;
        ai.history.push(turn);
        const entry = {
            type: 'assistant', content, model: (resp && resp.model) || '', target: targetLabel,
            sessionId, connectionId: target.connectionId,
            tools: calls.map(c => ({
                call: c,
                status: 'pending',
                risk: assessCommandRisk(c.command),
                timeoutSeconds: AI_COMMAND_TIMEOUT_DEFAULT
            }))
        };
        ai.entries.push(entry);
        if (calls.length) {
            ai.pendingEntry = entry;
            ai.pendingSession = sessionId;
            ai.awaitingApproval = true;
            entry.tools.forEach(tool => recordToolAudit(entry, tool, {
                approval: 'PENDING', status: 'WAITING_APPROVAL'
            }));
        }
        updateAiInputState();
        renderAi();
    }).catch(err => {
        if (gen !== ai.generation) return;
        ai.requestInFlight = false;
        ai.entries.push({
            type: 'notice', text: err.message || 'AI 请求失败', retry: true,
            sessionId, connectionId: target.connectionId
        });
        updateAiInputState();
        renderAi();
    });
}

function historyTextFromResult(r) {
    let s = 'exit code: ' + (exitCodeKnown(r) ? r.exitCode : 'unknown') + '\n';
    if (r.timedOut) s += 'timed out: true\n';
    if (r.truncated) s += 'output truncated: true\n';
    s += (r.output && r.output.length ? r.output : '(no output)');
    return s;
}

function auditToolPayload(entry, tool, patch) {
    const risk = tool.risk || assessCommandRisk(tool.call.command);
    return Object.assign({
        timestamp: Date.now(),
        connectionId: entry.connectionId || null,
        connectionName: entry.target || null,
        sessionId: entry.sessionId || null,
        toolCallId: tool.call.id || null,
        command: tool.call.command,
        riskLevel: risk.level || null,
        riskLabel: risk.label || null,
        riskReasons: risk.reasons || [],
        compound: !!risk.compound,
        approval: tool.approval || 'PENDING',
        status: tool.status || 'PENDING',
        eventType: 'COMMAND'
    }, patch || {});
}

function recordToolAudit(entry, tool, patch) {
    try {
        call('audit.record', auditToolPayload(entry, tool, patch)).catch(() => {});
    } catch (e) {
        // Audit writing must never block command approval or chat flow.
    }
}

async function executeTool(entry, ti, entryIndex) {
    if (ai.executingTool || ai.requestInFlight) return;
    const tool = entry.tools[ti];
    if (!tool || tool.status !== 'pending') return;
    let sessionId = entry.sessionId || ai.pendingSession;
    const generation = ai.generation;
    const timeoutInput = document.querySelector('[data-timeout-input="1"][data-e="' +
        entryIndex + '"][data-t="' + ti + '"]');
    const requestedTimeout = timeoutInput ? timeoutInput.value : tool.timeoutSeconds;
    const timeoutSeconds = normalizeCommandTimeoutSeconds(requestedTimeout, AI_COMMAND_TIMEOUT_DEFAULT);
    if (timeoutSeconds === null) {
        toast('请输入 1–300 秒之间的整数超时时间。', 'error');
        if (timeoutInput) {
            timeoutInput.focus();
            timeoutInput.select();
        }
        return;
    }
    tool.timeoutSeconds = timeoutSeconds;
    const risk = tool.risk || assessCommandRisk(tool.call.command);
    tool.risk = risk;
    if (risk.requiresExtraConfirmation || risk.level === 'L4') {
        const approved = await confirmDialog('确认执行高风险命令',
            '该命令被判定为 ' + risk.level + '「' + risk.label + '」。\n\n'
                + (risk.reasons || []).join('；')
                + '\n\n目标：' + (entry.target || '原目标会话')
                + '\n\n这是额外确认，不是执行授权。请核对完整命令；只有继续确认后才会执行。',
            '我已核对，仍要执行', true);
        if (!approved || tool.status !== 'pending') return;
        if (generation !== ai.generation) return;
        tool.extraConfirmation = true;
    }
    if (generation !== ai.generation) return;
    tool.approval = tool.extraConfirmation ? 'APPROVED_EXTRA_CONFIRM' : 'APPROVED_ONCE';
    // Background AI sessions stay background; only switch panels for the visible terminal target.
    if (sessionId === liveSessionId()) closePanels();
    let opened;
    try {
        opened = sessionId && findOpenSessionForConnection(entry.connectionId)
            ? { sessionId }
            : await openAiSession(state.connections.find(c => c.id === entry.connectionId));
    } catch (err) {
        opened = null;
        tool.status = 'done';
        tool.error = true;
        tool.resultMessage = '无法按需连接到目标，命令未执行，也没有改发到其他连接：'
            + ((err && err.message) || '连接失败');
        ai.history.push({
            role: 'tool', toolCallId: tool.call.id, toolName: tool.call.name,
            content: '执行失败：' + tool.resultMessage, error: true, target: entry.target,
            sessionId: entry.sessionId, connectionId: entry.connectionId
        });
        recordToolAudit(entry, tool, {
            approval: tool.approval || 'APPROVED_ONCE',
            status: 'SESSION_CONNECT_FAILED', exitCodeKnown: false,
            outputLength: tool.resultMessage.length, errorMessage: tool.resultMessage
        });
        updateAiInputState();
        renderAi();
        checkBatchComplete(entry, sessionId);
        return;
    }
    if (generation !== ai.generation || tool.status !== 'pending') return;
    sessionId = opened.sessionId;
    entry.sessionId = sessionId;
    ai.pendingSession = sessionId;
    ai.executingTool = true;
    tool.status = 'executing';
    recordToolAudit(entry, tool, { approval: tool.approval, status: 'RUNNING' });
    updateAiInputState();
    renderAi();
    call('sessions.exec', {
        sessionId,
        command: tool.call.command,
        timeoutSeconds: tool.timeoutSeconds
    }).then(result => {
        const failed = (exitCodeKnown(result) && result.exitCode !== 0) || result.timedOut;
        if (generation !== ai.generation) {
            recordToolAudit(entry, tool, {
                approval: tool.approval,
                status: result.timedOut ? 'TIMEOUT' : (failed ? 'FAILED' : 'SUCCESS'),
                exitCode: exitCodeKnown(result) ? result.exitCode : null,
                exitCodeKnown: exitCodeKnown(result),
                timedOut: !!result.timedOut,
                durationMs: result.durationMs || null,
                outputLength: result.output ? result.output.length : 0,
                outputTruncated: !!result.truncated
            });
            return;
        }
        ai.executingTool = false;
        tool.status = 'done';
        tool.result = result;
        tool.error = (exitCodeKnown(result) && result.exitCode !== 0) || result.timedOut;
        ai.history.push({
            role: 'tool', toolCallId: tool.call.id, toolName: tool.call.name,
            content: historyTextFromResult(result), error: tool.error, target: entry.target,
            sessionId: entry.sessionId, connectionId: entry.connectionId
        });
        const trimmed = tool.call.command.trim();
        if (!state.sessionRecentCommands[sessionId]) state.sessionRecentCommands[sessionId] = [];
        const sessionCommands = state.sessionRecentCommands[sessionId];
        if (sessionCommands[sessionCommands.length - 1] !== trimmed) {
            sessionCommands.push(trimmed);
            if (sessionCommands.length > 50) sessionCommands.shift();
        }
        if (sessionId === liveSessionId()
                && state.recentCommands[state.recentCommands.length - 1] !== trimmed) {
            state.recentCommands.push(trimmed);
            if (state.recentCommands.length > 50) state.recentCommands.shift();
        }
        recordToolAudit(entry, tool, {
            approval: tool.approval,
            status: result.timedOut ? 'TIMEOUT' : (tool.error ? 'FAILED' : 'SUCCESS'),
            exitCode: exitCodeKnown(result) ? result.exitCode : null,
            exitCodeKnown: exitCodeKnown(result),
            timedOut: !!result.timedOut,
            durationMs: result.durationMs || null,
            outputLength: result.output ? result.output.length : 0,
            outputTruncated: !!result.truncated
        });
        updateAiInputState();
        renderAi();
        checkBatchComplete(entry, sessionId);
    }).catch(err => {
        if (generation !== ai.generation) {
            recordToolAudit(entry, tool, {
                approval: tool.approval,
                status: 'EXECUTION_ERROR',
                exitCodeKnown: false,
                outputLength: (err && err.message) ? err.message.length : 0,
                errorMessage: err && err.message ? err.message : '执行失败'
            });
            return;
        }
        ai.executingTool = false;
        tool.status = 'done';
        tool.error = true;
        tool.resultMessage = err.message || '执行失败';
        ai.history.push({
            role: 'tool', toolCallId: tool.call.id, toolName: tool.call.name,
            content: '执行失败：' + tool.resultMessage, error: true, target: entry.target,
            sessionId: entry.sessionId, connectionId: entry.connectionId
        });
        recordToolAudit(entry, tool, {
            approval: tool.approval,
            status: 'EXECUTION_ERROR',
            exitCodeKnown: false,
            outputLength: tool.resultMessage ? tool.resultMessage.length : 0,
            errorMessage: tool.resultMessage
        });
        updateAiInputState();
        renderAi();
        checkBatchComplete(entry, sessionId);
    });
}

function rejectTool(entry, ti) {
    const tool = entry.tools[ti];
    if (!tool || tool.status !== 'pending') return;
    tool.status = 'rejected';
    recordToolAudit(entry, tool, {
        approval: 'REJECTED',
        status: 'REJECTED',
        exitCodeKnown: false,
        outputLength: '用户拒绝了该命令，命令没有执行。'.length
    });
    ai.history.push({
        role: 'tool', toolCallId: tool.call.id, toolName: tool.call.name,
        content: '用户拒绝了该命令，命令没有执行。', error: true, target: entry.target,
        sessionId: entry.sessionId, connectionId: entry.connectionId
    });
    renderAi();
    checkBatchComplete(entry, ai.pendingSession, true);
}

function cancelTool(entry, ti, update) {
    const tool = entry.tools[ti];
    if (!tool || tool.status !== 'pending') return;
    tool.status = 'cancelled';
    const message = '用户取消了该等待审批任务，命令没有执行。';
    ai.history.push({
        role: 'tool', toolCallId: tool.call.id, toolName: tool.call.name,
        content: message, error: true, target: entry.target,
        sessionId: entry.sessionId, connectionId: entry.connectionId
    });
    recordToolAudit(entry, tool, {
        approval: 'CANCELLED',
        status: 'CANCELLED',
        exitCodeKnown: false,
        outputLength: message.length,
        errorMessage: message
    });
    if (update !== false) {
        renderAi();
        checkBatchComplete(entry, ai.pendingSession, false);
    }
}

function checkBatchComplete(entry, sessionId, continueWithAi) {
    if (!entry || !entry.tools || !entry.tools.length) return;
    for (const t of entry.tools) {
        if (t.status === 'pending' || t.status === 'executing') {
            updateAiInputState();
            return;
        }
    }
    ai.awaitingApproval = false;
    ai.pendingEntry = null;
    updateAiInputState();
    renderAi();
    if (continueWithAi !== false && !entry.standaloneUploadExecution) {
        requestAi(sessionId, ai.generation);
    }
}

function newChat() {
    ai.generation++;
    (ai.entries || []).forEach(entry => {
        (entry.tools || []).forEach(tool => {
            if (tool && tool.status === 'pending') {
                recordToolAudit(entry, tool, {
                    approval: tool.approval || 'PENDING',
                    status: 'CANCELLED',
                    exitCodeKnown: false,
                    outputLength: '用户开始新对话，审批已取消，命令未执行。'.length,
                    errorMessage: '用户开始新对话，审批已取消，命令未执行。'
                });
            }
        });
    });
    ai.history = [];
    ai.entries = [];
    ai.requestInFlight = false;
    ai.awaitingApproval = false;
    ai.executingTool = false;
    ai.pendingEntry = null;
    ai.pendingSession = null;
    ai.pinnedTargetKey = null;
    ai.targetCache = {};
    ai.connectionOpens = {};
    hideAiMention();
    updateAiInputState();
    renderAi();
}

function autoGrowAiInput() {
    const el = $('#ai-input');
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = Math.min(110, Math.max(40, el.scrollHeight)) + 'px';
}

/* ============================================================================================
 * Auto update (GitHub Releases)
 * ========================================================================================== */
const UPDATE_FALLBACK_VERSION = '0.1.3';

function checkForUpdates(manual) {
    if (state.updateChecking) {
        if (manual) toast('正在检查更新，请稍候…');
        return;
    }
    state.updateChecking = true;
    if (manual) toast('正在检查更新…');
    call('update.check', {}).then(res => {
        state.updateChecking = false;
        if (res && res.available) {
            showUpdateDialog(res);
        } else if (manual) {
            toast('当前已是最新版本 v' + ((res && res.currentVersion) || UPDATE_FALLBACK_VERSION), 'success');
        }
    }).catch(err => {
        state.updateChecking = false;
        if (manual) toast('检查更新失败：' + (err.message || err), 'error');
    });
}

function formatUpdateSize(bytes) {
    if (!bytes || bytes <= 0) return '';
    return (bytes / 1048576).toFixed(1) + ' MB';
}

function showUpdateDialog(info) {
    const current = info.currentVersion || UPDATE_FALLBACK_VERSION;
    const size = formatUpdateSize(info.assetSize);
    const assetLine = info.assetName
        ? ('安装包：' + esc(info.assetName) + (size ? '（' + size + '）' : ''))
        : '安装包：Android APK';
    const hasAsset = !!(info.assetUrl && info.assetUrl.trim());
    openModal(
        '<div class="modal-head"><div class="modal-title">发现新版本 v' + esc(info.version) + '</div>' +
        '<button class="icon-btn" data-modal-close>✕</button></div>' +
        '<div class="modal-body">' +
        '<div class="update-meta"><span class="badge" style="background:rgba(34,211,238,.14);color:#67e8f9">当前 v' + esc(current) + '</span>' +
        '<span class="update-arrow">→</span><span class="badge" style="background:rgba(52,211,153,.14);color:#6ee7b7">最新 v' + esc(info.version) + '</span></div>' +
        '<div class="form-label" style="margin-top:12px">更新内容</div>' +
        '<div class="update-notes">' + esc(info.notes || '本次更新包含功能改进与问题修复。') + '</div>' +
        '<div class="form-hint">' + assetLine + '</div>' +
        '<div id="upd-progress-wrap" class="update-progress hidden">' +
        '<div class="update-bar"><i id="upd-progress-bar"></i></div>' +
        '<div id="upd-status" class="update-status">准备下载…</div></div>' +
        '<div id="upd-error" class="form-error" style="margin-top:10px"></div>' +
        '</div>' +
        '<div class="modal-foot"><button class="btn" id="upd-later" data-modal-close>稍后</button>' +
        '<button class="btn primary" id="upd-update"' + (hasAsset ? '' : ' disabled') + '>' + (hasAsset ? '立即更新' : '暂无安装包') + '</button></div>'
    );
    const btn = $('#upd-update');
    btn.addEventListener('click', () => {
        if (btn.disabled) return;
        btn.disabled = true;
        const later = $('#upd-later');
        if (later) later.disabled = true;
        const wrap = $('#upd-progress-wrap');
        wrap.classList.remove('hidden');
        const bar = $('#upd-progress-bar');
        bar.style.width = '0%';
        const status = $('#upd-status');
        status.textContent = '正在下载更新包…';
        status.className = 'update-status';
        $('#upd-error').textContent = '';
        call('update.download', {
            assetUrl: info.assetUrl,
            assetName: info.assetName,
            assetDigest: info.assetDigest || '',
            version: info.version,
            assetSize: info.assetSize || 0
        }).then(path => {
            bar.style.width = '100%';
            status.textContent = '下载与校验完成，正在打开系统安装程序…';
            status.className = 'update-status ok';
            return call('update.install', { path });
        }).catch(err => {
            $('#upd-error').textContent = err.message || '更新失败';
            status.textContent = '更新失败';
            status.className = 'update-status err';
            btn.disabled = false;
            if (later) later.disabled = false;
        });
    });
}

window.__updateProgress = function (percent) {
    const bar = document.getElementById('upd-progress-bar');
    if (bar) bar.style.width = Math.max(0, Math.min(100, percent)) + '%';
    const status = document.getElementById('upd-status');
    if (status) status.textContent = '正在下载更新包… ' + percent + '%';
};

window.__updateNotice = function (message) {
    const status = document.getElementById('upd-status');
    if (status) {
        status.textContent = message;
        status.className = 'update-status ok';
    }
    const later = document.getElementById('upd-later');
    if (later) later.disabled = false;
    toast(message, 'success');
};

window.__updateError = function (message) {
    const errBox = document.getElementById('upd-error');
    if (errBox) errBox.textContent = message;
    const status = document.getElementById('upd-status');
    if (status) {
        status.textContent = '更新失败';
        status.className = 'update-status err';
    }
    const btn = document.getElementById('upd-update');
    if (btn) btn.disabled = false;
    const later = document.getElementById('upd-later');
    if (later) later.disabled = false;
};

/* ============================================================================================
 * Session tools: resource dashboard + SFTP file manager
 * ========================================================================================== */
function fmtBytes(bytes) {
    let n = Number(bytes);
    if (!isFinite(n) || n < 0) n = 0;
    if (n < 1024) return Math.round(n) + ' B';
    const kb = n / 1024;
    if (kb < 1024) return kb.toFixed(1) + ' KB';
    const mb = kb / 1024;
    if (mb < 1024) return mb.toFixed(1) + ' MB';
    const gb = mb / 1024;
    if (gb < 1024) return gb.toFixed(2) + ' GB';
    return (gb / 1024).toFixed(2) + ' TB';
}

function fmtKb(kb) {
    return fmtBytes((Number(kb) || 0) * 1024);
}

function pad2(n) {
    return n < 10 ? '0' + n : '' + n;
}

function fmtDateTime(ms) {
    if (!ms) return '';
    const d = new Date(ms);
    if (isNaN(d.getTime())) return '';
    return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate()) + ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes());
}

function hideSessionTools() {
    stopDash();
    files.sessionId = null;
    files.path = null;
    files.home = null;
    files.entries = [];
    files.seq++;
    files.loading = false;
    files.uploading = false;
    files.downloadLabel = '';
    const tools = $('#session-tools');
    if (tools) tools.classList.add('hidden');
    if ($('#dashboard-view')) setSessionView('terminal');
}

function setSessionView(view) {
    if (view !== 'terminal' && view !== 'dashboard' && view !== 'files') view = 'terminal';
    if (view !== 'terminal' && !liveSessionId()) view = 'terminal';
    state.view = view;
    const terminalWrap = $('#terminal-wrap');
    const dashView = $('#dashboard-view');
    const filesView = $('#files-view');
    if (terminalWrap) terminalWrap.classList.toggle('hidden', view !== 'terminal');
    if (dashView) dashView.classList.toggle('hidden', view !== 'dashboard');
    if (filesView) filesView.classList.toggle('hidden', view !== 'files');
    $$('#session-tools .tool-tab').forEach(b => b.classList.toggle('active', b.dataset.view === view));
    if (view === 'terminal') {
        stopDash();
        setTimeout(resizeTerminal, 60);
    } else {
        hideTerminalCompletion();
        if (view === 'dashboard') {
            startDash();
        } else {
            stopDash();
            enterFiles();
        }
    }
}

/* ---- Dashboard ---- */

function resetDashDisplay() {
    $('#dash-cpu').textContent = '--';
    $('#dash-cpu-bar').style.width = '0%';
    $('#dash-cpu-sub').textContent = '负载 --';
    $('#dash-mem').textContent = '--';
    $('#dash-mem-bar').style.width = '0%';
    $('#dash-mem-sub').textContent = '已用 -- / 总计 --';
    $('#dash-swap-sub').textContent = 'Swap --';
    $('#dash-net-rx').textContent = '↓ --';
    $('#dash-net-tx').textContent = '↑ --';
    $('#dash-net-sub').textContent = '累计接收 -- · 发送 --';
    $('#dash-disk').textContent = '--';
    $('#dash-disk-bar').style.width = '0%';
    $('#dash-disk-sub').textContent = '根目录 / 已用 -- / 总计 --';
    $('#dash-mounts-title').textContent = '磁盘挂载点';
    $('#dash-mounts').innerHTML = '<div class="dash-sub faint">正在采集…</div>';
}

function dashMeta(text, isError) {
    const el = $('#dash-meta');
    el.textContent = text;
    el.style.color = isError ? 'var(--red)' : '';
}

function startDash() {
    const sid = liveSessionId();
    if (!sid) return;
    if (dash.sessionId !== sid) {
        stopDash();
        dash.sessionId = sid;
        dash.hasData = false;
        resetDashDisplay();
    }
    if (!dash.timer) {
        dash.timer = setInterval(() => { dashPoll(); }, 2000);
    }
    dashPoll();
}

function stopDash() {
    if (dash.timer) {
        clearInterval(dash.timer);
        dash.timer = null;
    }
    dash.busy = false;
    dash.hasData = false;
    dash.sessionId = null;
}

async function dashPoll() {
    const sid = liveSessionId();
    if (!sid || state.view !== 'dashboard' || dash.busy) return;
    if (dash.sessionId !== sid) {
        startDash();
        return;
    }
    dash.busy = true;
    if (!dash.hasData) dashMeta('正在采集…', false);
    try {
        const m = await call('monitor.snapshot', { sessionId: sid });
        if (sid !== liveSessionId() || state.view !== 'dashboard') return;
        dash.hasData = true;
        renderDashboard(m);
        const now = new Date();
        dashMeta('每 2 秒自动刷新 · 最近更新 ' + pad2(now.getHours()) + ':' + pad2(now.getMinutes()) + ':' + pad2(now.getSeconds()), false);
    } catch (err) {
        if (sid === liveSessionId() && state.view === 'dashboard') {
            dashMeta('采集失败：' + (err.message || err), true);
        }
    } finally {
        dash.busy = false;
    }
}

function renderDashboard(m) {
    if (!m) return;
    const cpu = Number(m.cpuPercent) || 0;
    $('#dash-cpu').textContent = cpu.toFixed(1) + '%';
    $('#dash-cpu-bar').style.width = Math.max(0, Math.min(100, cpu)) + '%';
    $('#dash-cpu-sub').textContent = '负载（1/5/15 分钟）：' + Number(m.load1 || 0).toFixed(2) + ' / '
        + Number(m.load5 || 0).toFixed(2) + ' / ' + Number(m.load15 || 0).toFixed(2);

    const mem = Number(m.memPercent) || 0;
    $('#dash-mem').textContent = mem.toFixed(1) + '%';
    $('#dash-mem-bar').style.width = Math.max(0, Math.min(100, mem)) + '%';
    $('#dash-mem-sub').textContent = '已用 ' + fmtKb(m.memUsedKb) + ' / 总计 ' + fmtKb(m.memTotalKb)
        + ' · 可用 ' + fmtKb(m.memAvailableKb);
    if (Number(m.swapTotalKb) > 0) {
        $('#dash-swap-sub').textContent = 'Swap 已用 ' + fmtKb(m.swapUsedKb) + ' / ' + fmtKb(m.swapTotalKb)
            + '（' + (Number(m.swapPercent) || 0).toFixed(1) + '%）';
    } else {
        $('#dash-swap-sub').textContent = 'Swap：未启用';
    }

    $('#dash-net-rx').textContent = '↓ ' + fmtBytes(m.netRxBytesPerSec) + '/s';
    $('#dash-net-tx').textContent = '↑ ' + fmtBytes(m.netTxBytesPerSec) + '/s';
    $('#dash-net-sub').textContent = '累计接收 ' + fmtBytes(m.netRxTotalBytes) + ' · 发送 ' + fmtBytes(m.netTxTotalBytes);

    const disk = Number(m.diskPercent) || 0;
    $('#dash-disk').textContent = disk.toFixed(1) + '%';
    $('#dash-disk-bar').style.width = Math.max(0, Math.min(100, disk)) + '%';
    $('#dash-disk-sub').textContent = '已用 ' + fmtKb(m.diskUsedKb) + ' / 总计 ' + fmtKb(m.diskTotalKb)
        + ' · 可用 ' + fmtKb(m.diskAvailableKb);

    const mounts = Array.isArray(m.diskMounts) ? m.diskMounts : [];
    $('#dash-mounts-title').textContent = '磁盘挂载点' + (mounts.length ? '（' + mounts.length + '）' : '');
    const box = $('#dash-mounts');
    if (!mounts.length) {
        box.innerHTML = '<div class="dash-sub faint">未读取到磁盘挂载信息</div>';
        return;
    }
    box.innerHTML = mounts.map(mt => {
        const pct = Math.max(0, Math.min(100, Number(mt.percent) || 0));
        const color = pct >= 90 ? 'var(--red)' : (pct >= 75 ? 'var(--amber)' : 'var(--green)');
        return '<div class="mount-row">' +
            '<div class="mount-top"><span class="mount-name">' + esc(mt.mount) + '</span>' +
            '<span class="mount-value">' + pct + '% · 已用 ' + esc(fmtKb(mt.usedKb)) + ' / ' + esc(fmtKb(mt.totalKb)) + '</span></div>' +
            '<div class="meter" style="margin:0"><div class="meter-fill" style="width:' + pct + '%;background:' + color + '"></div></div>' +
            '<div class="mount-fs">' + esc(mt.filesystem || '') + '</div>' +
            '</div>';
    }).join('');
}

/* ---- SFTP files ---- */

function joinRemote(dir, name) {
    if (!dir || dir === '/') return '/' + name;
    return dir.replace(/\/+$/, '') + '/' + name;
}

function parentRemote(path) {
    if (!path || path === '/') return '/';
    const p = path.replace(/\/+$/, '');
    const idx = p.lastIndexOf('/');
    return idx <= 0 ? '/' : p.substring(0, idx);
}

function filesStatus(text, cls) {
    const el = $('#files-status');
    if (!el) return;
    el.textContent = text || '';
    el.className = 'files-status' + (cls ? ' ' + cls : '');
}

function showFileProgress(percent) {
    const wrap = $('#file-progress');
    if (!wrap) return;
    wrap.classList.remove('hidden');
    $('#file-progress-bar').style.width = Math.max(0, Math.min(100, percent)) + '%';
}

function hideFileProgress() {
    const wrap = $('#file-progress');
    if (!wrap) return;
    wrap.classList.add('hidden');
    $('#file-progress-bar').style.width = '0%';
}

function updateFileButtons() {
    const live = !!liveSessionId() && files.sessionId === liveSessionId();
    const idle = live && !files.loading && !files.uploading;
    const up = $('#files-up');
    const upload = $('#files-upload');
    const go = $('#files-go');
    const input = $('#files-path');
    if (!up) return;
    up.disabled = !idle || !files.path || files.path === '/';
    upload.disabled = !idle || !files.path;
    go.disabled = !idle;
    input.disabled = !live;
}

function resetFiles(sid) {
    files.sessionId = sid;
    files.path = null;
    files.home = null;
    files.pathConfirmed = false;
    files.pathPinned = false;
    files.entries = [];
    files.seq++;
    files.loading = false;
    files.uploading = false;
    files.downloadLabel = '';
    const input = $('#files-path');
    if (input) input.value = '';
    const list = $('#files-list');
    if (list) list.innerHTML = '';
    hideFileProgress();
    filesStatus('正在读取目录…', 'busy');
    updateFileButtons();
}

function enterFiles() {
    const sid = liveSessionId();
    if (!sid) return;
    if (files.sessionId !== sid) {
        resetFiles(sid);
        const cwd = terminalCwdForSession(sid);
        loadFiles(resolveInitialRemoteDir(cwd), !!cwd);
    } else if (!files.path && !files.loading && !files.uploading) {
        const cwd = terminalCwdForSession(sid);
        loadFiles(resolveInitialRemoteDir(cwd), !!cwd);
    } else {
        updateFileButtons();
    }
}

async function loadFiles(path, confirmed, pinned) {
    const sid = liveSessionId();
    if (!sid) return;
    const requestedPath = typeof path === 'string' ? path.trim() : '';
    const requestedConfirmed = confirmed === undefined ? !!requestedPath : !!confirmed;
    const requestedPinned = pinned === undefined ? requestedConfirmed : !!pinned;
    const seq = ++files.seq;
    files.loading = true;
    updateFileButtons();
    filesStatus(requestedPath ? '正在读取 ' + requestedPath + '…' : '正在读取目录…', 'busy');
    try {
        const res = await call('sftp.list', { sessionId: sid, path: path || '' });
        if (seq !== files.seq || sid !== liveSessionId()) return;
        files.path = res.path;
        files.home = res.home;
        files.pathConfirmed = requestedConfirmed;
        files.pathPinned = requestedPinned;
        files.entries = Array.isArray(res.entries) ? res.entries : [];
        $('#files-path').value = res.path || '';
        const dirs = files.entries.filter(e => e.dir).length;
        const count = files.entries.length;
        if (!requestedConfirmed) {
            filesStatus('当前显示 SFTP 初始目录 ' + files.path + '；终端 Shell 目录未知，上传前需确认目标。', 'warn');
        } else {
            filesStatus('共 ' + count + ' 项（' + dirs + ' 个目录，' + (count - dirs) + ' 个文件）· ' + files.path, '');
        }
        renderFiles();
    } catch (err) {
        if (seq === files.seq && sid === liveSessionId()) {
            filesStatus('读取目录失败：' + (err.message || err), 'error');
            if (!files.path) {
                $('#files-list').innerHTML = '<div class="files-empty">无法读取远程目录</div>';
            }
        }
    } finally {
        if (seq === files.seq) {
            files.loading = false;
            updateFileButtons();
        }
    }
}

function fileIconSvg(e) {
    if (e.dir) {
        return '<svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/></svg>';
    }
    if (e.link) {
        return '<svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M10 13a5 5 0 0 0 7.5.5l2-2a5 5 0 0 0-7-7l-1.1 1.1"/><path d="M14 11a5 5 0 0 0-7.5-.5l-2 2a5 5 0 0 0 7 7l1.1-1.1"/></svg>';
    }
    return '<svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5"/></svg>';
}

function renderFiles() {
    const list = $('#files-list');
    if (!files.entries.length) {
        list.innerHTML = '<div class="files-empty">这个目录是空的</div>';
        return;
    }
    list.innerHTML = files.entries.map((e, i) => {
        const ico = fileIconSvg(e);
        const meta = e.dir
            ? (e.link ? '符号链接目录' : '目录')
            : (fmtBytes(e.size) + ' · ' + fmtDateTime(e.mtimeMs) + (e.permissions ? ' · ' + e.permissions : ''));
        return '<button type="button" class="file-row" data-file-idx="' + i + '">' +
            '<span class="file-ico' + (e.dir ? ' dir' : '') + '">' + ico + '</span>' +
            '<span class="file-main"><span class="file-name">' + esc(e.name) + '</span>' +
            '<span class="file-meta" style="display:block">' + esc(meta) + '</span></span>' +
            '<span class="file-arrow">' + (e.dir ? '›' : '查看') + '</span>' +
            '</button>';
    }).join('');
}

function imageMimeForName(name) {
    const lower = String(name || '').toLowerCase();
    if (lower.endsWith('.jpg') || lower.endsWith('.jpeg')) return 'image/jpeg';
    if (lower.endsWith('.gif')) return 'image/gif';
    if (lower.endsWith('.bmp')) return 'image/bmp';
    if (lower.endsWith('.webp')) return 'image/webp';
    return 'image/png';
}

async function previewFile(entry) {
    const sid = liveSessionId();
    if (!sid) return;
    const path = joinRemote(files.path || '/', entry.name);
    filesStatus('正在读取 ' + entry.name + '…', 'busy');
    try {
        const data = await call('sftp.preview', { sessionId: sid, path, name: entry.name, size: entry.size });
        if (sid !== liveSessionId()) return;
        if (files.downloadLabel) filesStatus(files.downloadLabel, 'busy');
        else filesStatus(files.path ? '共 ' + files.entries.length + ' 项 · ' + files.path : '', '');
        openPreviewModal(entry, path, data);
    } catch (err) {
        filesStatus('预览失败：' + (err.message || err), 'error');
    }
}

function openPreviewModal(entry, path, data) {
    const root = $('#modal-root');
    let bodyHtml;
    if (data.kind === 'image') {
        const mime = imageMimeForName(entry.name);
        bodyHtml = '<img class="preview-image" alt="' + esc(entry.name) + '" src="data:' + mime + ';base64,' + (data.imageBase64 || '') + '">';
    } else if (data.kind === 'text') {
        bodyHtml = '<pre class="preview-text">' + esc(data.text || '') + '</pre>';
    } else {
        bodyHtml = '<div class="preview-binary">这是二进制文件，无法以文本预览。<br>可点击“下载到本机”保存后用其他应用打开。</div>';
    }
    const meta = fmtBytes(data.size) + (data.truncated ? ' · 仅预览部分内容' : '');
    root.innerHTML = '<div class="modal-backdrop"><div class="modal preview-modal">' +
        '<div class="modal-head"><div><div class="modal-title">' + esc(entry.name) + '</div>' +
        '<div class="preview-meta">' + esc(meta) + '</div></div>' +
        '<button class="icon-btn" id="pv-close-x" aria-label="关闭">✕</button></div>' +
        '<div class="preview-body">' + bodyHtml + '</div>' +
        '<div class="modal-foot"><button class="btn" id="pv-close">关闭</button>' +
        '<button class="btn primary" id="pv-download">下载到本机</button></div>' +
        '</div></div>';
    const backdrop = root.querySelector('.modal-backdrop');
    backdrop.addEventListener('click', e => { if (e.target === backdrop) closeModal(); });
    $('#pv-close').addEventListener('click', closeModal);
    $('#pv-close-x').addEventListener('click', closeModal);
    $('#pv-download').addEventListener('click', () => {
        closeModal();
        pickDownload(entry, path);
    });
}

async function pickDownload(entry, path) {
    const sid = liveSessionId();
    if (!sid) return;
    files.downloadLabel = '准备下载 ' + entry.name + '…';
    if (state.view === 'files') filesStatus(files.downloadLabel, 'busy');
    try {
        await call('sftp.pickDownload', { sessionId: sid, remotePath: path, name: entry.name });
    } catch (err) {
        files.downloadLabel = '';
        toast('无法下载：' + (err.message || err), 'error');
        if (state.view === 'files') filesStatus('无法下载：' + (err.message || err), 'error');
    }
}

async function pickUpload() {
    const sid = liveSessionId();
    if (!sid || !files.path || files.loading || files.uploading) return;
    if (uploadNeedsConfirmation(files.pathConfirmed, files.path)) {
        const ok = await confirmDialog(
            '确认上传目标目录',
            '终端尚未确认当前 Shell 目录。本次文件将上传到文件面板当前目录：\n' + files.path
                + '\n\n请确认这就是目标目录；如不确定，请先取消并在路径栏输入或浏览正确目录。',
            '确认并选择文件'
        );
        if (!ok) {
            filesStatus('已取消上传；请先确认或选择远程目录。', '');
            return;
        }
        files.pathConfirmed = true;
        files.pathPinned = true;
        updateFileButtons();
    }
    files.uploading = true;
    updateFileButtons();
    filesStatus('请选择要上传的文件…', 'busy');
    try {
        await call('sftp.pickUpload', { sessionId: sid, remoteDir: files.path });
    } catch (err) {
        files.uploading = false;
        hideFileProgress();
        updateFileButtons();
        filesStatus('无法选择文件：' + (err.message || err), 'error');
    }
}

function handleUploadEvent(ev) {
    if (!ev) return;
    if (ev.status === 'progress') {
        files.uploading = true;
        const pct = Math.max(0, Math.min(100, Number(ev.percent) || 0));
        showFileProgress(pct);
        filesStatus('正在上传 ' + (ev.name || '') + '… ' + pct + '%', 'busy');
        updateFileButtons();
    } else if (ev.status === 'done') {
        files.uploading = false;
        hideFileProgress();
        updateFileButtons();
        toast('已上传 ' + (ev.count || 1) + ' 个文件到 ' + (ev.remoteDir || files.path), 'success');
        if (state.view === 'files' && ev.remoteDir === files.path) {
            loadFiles(files.path);
        }
    } else if (ev.status === 'error') {
        files.uploading = false;
        hideFileProgress();
        updateFileButtons();
        toast('上传失败：' + (ev.message || '未知错误'), 'error');
        if (state.view === 'files') filesStatus('上传失败：' + (ev.message || '未知错误'), 'error');
    } else if (ev.status === 'cancel') {
        files.uploading = false;
        hideFileProgress();
        updateFileButtons();
        if (state.view === 'files') filesStatus(files.path ? '已取消上传 · ' + files.path : '', '');
    }
}

function handleDownloadEvent(ev) {
    if (!ev) return;
    if (ev.status === 'progress') {
        const pct = Math.max(0, Math.min(100, Number(ev.percent) || 0));
        files.downloadLabel = '正在下载 ' + (ev.name || '') + '… ' + pct + '%';
        if (state.view === 'files') filesStatus(files.downloadLabel, 'busy');
    } else if (ev.status === 'done') {
        files.downloadLabel = '';
        const loc = ev.location ? ' · 已保存到 ' + ev.location : '';
        toast('已下载 ' + (ev.name || '') + '（' + fmtBytes(ev.bytes) + '）' + loc, 'success');
        if (state.view === 'files') filesStatus('已下载 ' + (ev.name || '') + ' · ' + fmtBytes(ev.bytes) + loc, '');
    } else if (ev.status === 'error') {
        files.downloadLabel = '';
        toast('下载失败：' + (ev.message || '未知错误'), 'error');
        if (state.view === 'files') filesStatus('下载失败：' + (ev.message || '未知错误'), 'error');
    } else if (ev.status === 'cancel') {
        files.downloadLabel = '';
        if (state.view === 'files') filesStatus(files.path ? '已取消下载 · ' + files.path : '', '');
    }
}

window.__sftpEvent = function (action, json) {
    let ev;
    try { ev = JSON.parse(json); } catch (e) { return; }
    if (action === 'upload') handleUploadEvent(ev);
    else if (action === 'download') handleDownloadEvent(ev);
};

/* ============================================================================================
 * Event binding & boot
 * ========================================================================================== */
function bindEvents() {
    $('#btn-connections').addEventListener('click', () => openPanel('connections-panel'));
    $('#btn-ai').addEventListener('click', () => openPanel('ai-panel'));
    $('#btn-settings').addEventListener('click', () => { state.settingsTab = 'providers'; openPanel('settings-panel'); });
    $('#btn-license').addEventListener('click', () => { closePanels(); openLicense(); });
    $('#backdrop').addEventListener('click', closePanels);
    $$('.close-panel').forEach(b => b.addEventListener('click', closePanels));

    $('#welcome-new').addEventListener('click', () => openConnectionModal(null));
    $('#welcome-list').addEventListener('click', () => openPanel('connections-panel'));
    $('#conn-new-btn').addEventListener('click', () => openConnectionModal(null));
    $('#conn-new-folder-btn').addEventListener('click', () => openCreateFolderModal(''));
    $('#conn-import-btn').addEventListener('click', () => { closePanels(); startImportConnections(); });
    $('#conn-export-btn').addEventListener('click', () => { closePanels(); openExportDialog(); });

    $('#term-completion').addEventListener('click', e => {
        if (e.target.closest('[data-tc-close]')) {
            e.preventDefault();
            hideTerminalCompletion();
            return;
        }
        const row = e.target.closest('[data-tc-index]');
        if (!row) return;
        const idx = parseInt(row.dataset.tcIndex, 10);
        if (!isNaN(idx) && idx >= 0 && idx < completion.suggestions.length) {
            fillCompletionSuffix(completion.suggestions[idx].suffix);
        }
    });
    $('#terminal').addEventListener('keydown', e => { handleTerminalKeydown(e); }, true);
    $('#terminal').addEventListener('wheel', handleTerminalWheel, { passive: false, capture: true });

    $('#ai-new-chat').addEventListener('click', newChat);
    $('#ai-export-chat').addEventListener('click', exportAiChat);
    $('#ai-go-settings').addEventListener('click', () => { state.settingsTab = 'providers'; openPanel('settings-panel'); });
    $('#ai-send').addEventListener('click', handleAiComposerAction);
    $('#ai-target-btn').addEventListener('click', showAiTargetPicker);
    $('#ai-upload-local-script').addEventListener('click', openLocalScriptForUpload);
    $('#ai-input').addEventListener('input', () => { autoGrowAiInput(); updateAiMention(); });
    $('#ai-input').addEventListener('keydown', e => {
        if (handleAiMentionKey(e)) return;
        if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault();
            submitChat();
        }
    });
    $('#ai-mention').addEventListener('click', e => {
        const closeBtn = e.target.closest('[data-close-ai-session]');
        if (closeBtn) {
            e.stopPropagation();
            closeAiBackgroundSession(closeBtn.dataset.closeAiSession);
            return;
        }
        const item = e.target.closest('[data-ai-mention]');
        if (item) chooseAiMention(parseInt(item.dataset.aiMention, 10));
    });
    $('#ai-messages').addEventListener('click', e => {
        const uploadCodeBtn = e.target.closest('[data-chat-upload-code]');
        if (uploadCodeBtn) {
            e.preventDefault();
            e.stopPropagation();
            uploadCodeBlock(parseInt(uploadCodeBtn.dataset.e, 10),
                parseInt(uploadCodeBtn.dataset.chatUploadCode, 10));
            return;
        }
        const copyBtn = e.target.closest('[data-chat-copy]');
        if (copyBtn) {
            e.preventDefault();
            e.stopPropagation();
            copyChatPart(copyBtn.dataset.chatCopy, parseInt(copyBtn.dataset.e, 10),
                parseInt(copyBtn.dataset.t, 10), parseInt(copyBtn.dataset.code, 10));
            return;
        }
        const suggest = e.target.closest('[data-suggest]');
        if (suggest) {
            if (!liveSessionId()) { toast('请先连接一台服务器：AI 助手需要 SSH 会话上下文才能工作。', 'error'); return; }
            if (aiLocked()) return;
            $('#ai-input').value = suggest.dataset.suggest;
            submitChat();
            return;
        }
        if (e.target.closest('#ai-empty-config')) {
            state.settingsTab = 'providers';
            openPanel('settings-panel');
            return;
        }
        const cancelBtn = e.target.closest('[data-tcancel]');
        if (cancelBtn) {
            const entry = ai.entries[parseInt(cancelBtn.dataset.e, 10)];
            const ti = parseInt(cancelBtn.dataset.t, 10);
            if (entry) cancelTool(entry, ti, true);
            return;
        }
        const execBtn = e.target.closest('[data-texec]');
        if (execBtn) {
            const entry = ai.entries[parseInt(execBtn.dataset.e, 10)];
            const ti = parseInt(execBtn.dataset.t, 10);
            if (!entry) return;
            if (execBtn.dataset.texec === '1') executeTool(entry, ti, parseInt(execBtn.dataset.e, 10));
            else rejectTool(entry, ti);
            return;
        }
        const retry = e.target.closest('.retry-btn');
        if (retry) {
            const sessionId = retry.dataset.session || null;
            const connectionId = retry.dataset.connection || null;
            ai.entries = ai.entries.filter(x => !(x.type === 'notice' && x.retry));
            if (!aiLocked()) {
                if (connectionId) {
                    const cached = ai.targetCache['c:' + connectionId];
                    const conn = state.connections.find(c => c.id === connectionId);
                    const target = cached || (conn ? aiTargetFromConnection(conn) : null);
                    if (target) beginAiRequest(target, ai.generation);
                    else if (sessionId) requestAi(sessionId, ai.generation);
                } else if (sessionId) {
                    requestAi(sessionId, ai.generation);
                }
            }
        }
    });

    $$('.tab').forEach(tab => tab.addEventListener('click', () => {
        state.settingsTab = tab.dataset.tab;
        renderSettings();
    }));

    // Session tools: terminal / dashboard / files
    $$('#session-tools .tool-tab').forEach(tab => tab.addEventListener('click', () => setSessionView(tab.dataset.view)));
    $('#dash-refresh').addEventListener('click', () => dashPoll());
    $('#files-up').addEventListener('click', () => { if (files.path) loadFiles(parentRemote(files.path), true); });
    $('#files-go').addEventListener('click', () => {
        if (!files.loading && !files.uploading) {
            const requested = $('#files-path').value.trim();
            if (requested) loadFiles(requested, true);
        }
    });
    $('#files-path').addEventListener('keydown', e => {
        if (e.key === 'Enter') {
            e.preventDefault();
            const requested = $('#files-path').value.trim();
            if (!files.loading && !files.uploading && requested) loadFiles(requested, true);
        }
    });
    $('#files-upload').addEventListener('click', pickUpload);
    $('#files-list').addEventListener('click', e => {
        const row = e.target.closest('[data-file-idx]');
        if (!row || files.loading || files.uploading) return;
        const entry = files.entries[parseInt(row.dataset.fileIdx, 10)];
        if (!entry) return;
        if (entry.dir) loadFiles(joinRemote(files.path || '/', entry.name), true);
        else previewFile(entry);
    });

    // Resize terminal with viewport changes (rotation, soft keyboard, panels).
    const ro = new ResizeObserver(() => { resizeTerminal(); });
    ro.observe($('#terminal-wrap'));
    window.addEventListener('resize', () => { resizeTerminal(); });
    if (window.visualViewport) {
        window.visualViewport.addEventListener('resize', () => { resizeTerminal(); });
    }
}

async function loadAll() {
    await refreshConnections();
    await refreshProviders();
    await refreshRouting();
    renderConnections();
    updateConnectionHeader();
    updateAiInputState();
    renderAi();
}

if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
        extractMarkdownCodeBlocks,
        buildAiMarkdown,
        findHistoryToolContent,
        toolCallOccurrence,
        toolResultCopyText,
        exitCodeKnown,
        historyTextFromResult,
        toolStatusMarkdown,
        assessCommandRisk,
        unknownCommandRisk,
        toolRiskHtml,
        appendAiRuleTemplate,
        aiMentionAcceptsKey,
        aiComposerCanCancel,
        aiComposerHint,
        aiTargetKey,
        aiTargetFromConnection,
        aiTargetCandidates,
        formatAiMention,
        containsExplicitAiMentionInCandidates,
        resolveAiTargetFromText,
        countAiToolRounds,
        aiToolRoundLimitMessage,
        normalizeCommandTimeoutSeconds,
        AI_MAX_TOOL_ROUNDS,
        AI_COMMAND_TIMEOUT_DEFAULT,
        AI_COMMAND_TIMEOUT_MIN,
        AI_COMMAND_TIMEOUT_MAX,
        isFolderExpanded,
        toggleFolderExpansion,
        revealFolderPath,
        parseOsc7Payload,
        createOsc7State,
        feedOsc7,
        extractShellCommand,
        extractNetworkShellCommand,
        inferCliDialect,
        resolveInitialRemoteDir,
        uploadNeedsConfirmation,
        defaultScriptFileName,
        sanitizeRemoteFileName,
        normalizeRemoteDirectory,
        joinRemotePath,
        utf8ByteLength,
        resolveScriptUploadTarget,
        openScriptUploadPreview,
        openLocalScriptForUpload,
        pickLocalScript,
        shellQuote,
        uploadedScriptRunCommand,
        prepareUploadedScriptExecution
    };
}

if (typeof document !== 'undefined') {
    window.addEventListener('DOMContentLoaded', () => {
        bindEvents();
        showWelcome();
        const preload = (document.fonts && document.fonts.load)
            ? Promise.all([
                document.fonts.load('13px "Scterm Nerd Mono"'),
                document.fonts.load('700 13px "Scterm Nerd Mono"')
            ]).catch(() => {})
            : Promise.resolve();
        preload.then(loadAll).then(() => {
            // Automatic startup update check (silent when offline or already up to date).
            setTimeout(() => checkForUpdates(false), 1200);
        }).catch(err => toast('初始化失败：' + (err.message || err), 'error'));
    });
}
