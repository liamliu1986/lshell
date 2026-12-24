package com.scterm.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FolderExpansionTest {

    @Test
    void foldersAreCollapsedByDefaultAndExpandOnlyWhenClicked() {
        FolderExpansion expansion = new FolderExpansion();
        assertFalse(expansion.isExpanded("生产环境", false));
        assertFalse(expansion.isExpanded("生产环境/数据库", false));

        expansion.toggle("生产环境");
        assertTrue(expansion.isExpanded("生产环境", false));
        assertFalse(expansion.isExpanded("生产环境/数据库", false));

        expansion.toggle("生产环境");
        assertFalse(expansion.isExpanded("生产环境", false));
    }

    @Test
    void searchTemporarilyExpandsMatchesWithoutChangingManualState() {
        FolderExpansion expansion = new FolderExpansion();
        assertTrue(expansion.isExpanded("生产环境/数据库", true));
        assertFalse(expansion.isExpanded("生产环境/数据库", false));

        expansion.toggle("生产环境/数据库");
        assertTrue(expansion.isExpanded("生产环境/数据库", false));
    }

    @Test
    void revealingNestedPathExpandsAllAncestorsButNotSiblings() {
        FolderExpansion expansion = new FolderExpansion();
        expansion.reveal("生产环境/数据库/PostgreSQL");

        assertTrue(expansion.isExpanded("生产环境", false));
        assertTrue(expansion.isExpanded("生产环境/数据库", false));
        assertTrue(expansion.isExpanded("生产环境/数据库/PostgreSQL", false));
        assertFalse(expansion.isExpanded("生产环境/Web", false));
    }

    @Test
    void rootAndDefaultGroupDoNotNeedExpansionState() {
        FolderExpansion expansion = new FolderExpansion();
        expansion.reveal("");
        expansion.reveal(null);
        expansion.reveal("默认");
        assertFalse(expansion.isExpanded("默认", false));
    }
}
