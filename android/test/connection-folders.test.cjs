'use strict';

const assert = require('node:assert/strict');
const {
    isFolderExpanded, toggleFolderExpansion, revealFolderPath
} = require('../app/src/main/assets/www/app.js');

// New and existing folders stay compact until explicitly expanded.
{
    const expanded = new Set();
    assert.equal(isFolderExpanded(expanded, '生产环境', false), false);
    assert.equal(isFolderExpanded(expanded, '生产环境/数据库', false), false);

    toggleFolderExpansion(expanded, '生产环境');
    assert.equal(isFolderExpanded(expanded, '生产环境', false), true);
    assert.equal(isFolderExpanded(expanded, '生产环境/数据库', false), false);

    toggleFolderExpansion(expanded, '生产环境');
    assert.equal(isFolderExpanded(expanded, '生产环境', false), false);
}

// Search reveals matching paths without persisting every folder as expanded.
{
    const expanded = new Set();
    assert.equal(isFolderExpanded(expanded, '生产环境/数据库', true), true);
    assert.equal(isFolderExpanded(expanded, '生产环境/数据库', false), false);
}

// Saving a nested connection or creating a nested folder reveals its ancestors.
{
    const expanded = new Set();
    revealFolderPath(expanded, '生产环境/数据库/PostgreSQL');
    assert.deepEqual([...expanded], [
        '生产环境/数据库/PostgreSQL', '生产环境/数据库', '生产环境'
    ]);
    assert.equal(isFolderExpanded(expanded, '生产环境', false), true);
    assert.equal(isFolderExpanded(expanded, '生产环境/数据库', false), true);
    assert.equal(isFolderExpanded(expanded, '生产环境/Web', false), false);

    revealFolderPath(expanded, '');
    revealFolderPath(expanded, null);
    revealFolderPath(expanded, '默认');
    assert.equal(expanded.has('默认'), false);
}

console.log('Connection folder expansion regression tests passed (3 groups).');
