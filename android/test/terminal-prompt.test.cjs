'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');

const appPath = path.join(__dirname, '../app/src/main/assets/www/app.js');
const app = require(appPath);

test('Android 终端输入提取支持 VRP/Comware 提示符', () => {
    assert.equal(app.extractShellCommand('<Core-SW1>display vlan'), 'display vlan');
    assert.equal(app.extractShellCommand('[SW1]sysname Core'), 'sysname Core');
    assert.equal(
        app.extractShellCommand('[SW1-GigabitEthernet0/0/1]port link-type access'),
        'port link-type access'
    );
    assert.equal(app.extractShellCommand('CoreSW#show vlan brief'), 'show vlan brief');
});

test('Android 终端输入提取保留普通 Shell 行为', () => {
    assert.equal(app.extractShellCommand('user@host:~$ ls -la'), 'ls -la');
    assert.equal(app.extractShellCommand('[root@host ~]# systemctl status nginx'),
        'systemctl status nginx');
    assert.equal(app.extractShellCommand('C:\\Users\\me> dir'), 'dir');
    assert.equal(app.extractShellCommand('<Core-SW1>'), '');
});

test('根据提示符和最近输出推断 CLI 画像', () => {
    assert.equal(app.inferCliDialect('dis vlan', '<Core-SW1>'), 'HUAWEI_VRP');
    assert.equal(app.inferCliDialect('', '[SW1-GigabitEthernet0/0/1]'), 'HUAWEI_VRP');
    assert.equal(app.inferCliDialect('show vlan', 'CoreSW#'), 'CISCO_LIKE');
    assert.equal(app.inferCliDialect('ls -la', 'user@host:~$'), 'GENERIC_SHELL');
    assert.equal(app.inferCliDialect('systemctl status nginx', '[root@host ~]#'), 'GENERIC_SHELL');
});
