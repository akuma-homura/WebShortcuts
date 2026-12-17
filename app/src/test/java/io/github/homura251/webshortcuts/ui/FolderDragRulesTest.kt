package io.github.homura251.webshortcuts.ui

import io.github.homura251.webshortcuts.data.BookmarkFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderDragRulesTest {
    private val a = BookmarkFolder("a", "A")
    private val b = BookmarkFolder("b", "B")
    private val c = BookmarkFolder("c", "C")
    private val child = BookmarkFolder("child", "Child", "a")
    private val leaf = BookmarkFolder("leaf", "Leaf", "child")
    private val folders = listOf(a, b, c, child, leaf)

    @Test fun edgeInsertionAccountsForRemovingTheSourceAndRejectsNoOps() {
        val ids = listOf("a", "b", "c")
        val first = FolderDestinations(folders, a)
        val last = FolderDestinations(folders, c)
        assertNull(first.row(ids, "b", 0.1f))
        assertNull(last.row(ids, "b", 0.9f))
        assertEquals(FolderDrop.Insert("b", false, 1), first.row(ids, "b", 0.9f))
        assertEquals(FolderDrop.Insert("b", true, 1), last.row(ids, "b", 0.1f))
        assertEquals(FolderDrop.Move("c"), first.row(ids, "c", 0.5f))
        assertNull(first.row(ids, "c", 1.1f))
    }

    @Test fun searchCannotCreateCyclesOrReorderAcrossDifferentParents() {
        val options = FolderDestinations(folders, a)
        val ids = folders.map { it.id }
        assertNull(options.move("missing"))
        assertNull(options.move(null))
        assertNull(options.row(ids, "a", 0.5f))
        assertNull(options.row(ids, "child", 0.5f))
        assertNull(options.row(ids, "leaf", 0.5f))
        assertNull(options.row(ids, "leaf", 0.9f))
    }

    @Test fun movingUpOneLevelAndMovingToRootHaveDifferentDestinations() {
        val options = FolderDestinations(folders, leaf)
        assertEquals(FolderDrop.Move("a"), options.move(options.up))
        assertEquals(FolderDrop.Move(null), options.move(null))
        assertNull(options.move("child"))
        val collision = FolderDestinations(folders + BookmarkFolder("other", "LEAF", "a"), leaf)
        assertNull(collision.move("a"))
    }

    @Test fun scrollingIsProportionalAndStopsOutsideTheViewport() {
        assertEquals(-0.5f, edgeScrollFraction(20f, 300f, 40f), 0.001f)
        assertEquals(0.5f, edgeScrollFraction(280f, 300f, 40f), 0.001f)
        assertEquals(0f, edgeScrollFraction(150f, 300f, 40f), 0.001f)
        assertEquals(0f, edgeScrollFraction(300f, 300f, 40f), 0.001f)
        assertEquals(0f, edgeScrollFraction(-5f, 300f, 40f), 0.001f)
    }

    @Test fun accessibilitySkipsNonSiblingsInPathSearchResults() {
        val slots = siblingSlots(folders, listOf("b", "child", "a", "leaf", "c"))
        assertEquals(SiblingSlots(next = 2), slots["b"])
        assertEquals(SiblingSlots(previous = 0, next = 4), slots["a"])
        assertEquals(SiblingSlots(previous = 2), slots["c"])
        assertEquals(SiblingSlots(), slots["child"])
        assertEquals(SiblingSlots(), slots["leaf"])
    }

    @Test fun breadcrumbResolvesIdsNotPathSeparatorsOrRepeatedNames() {
        val renamed = folders.map { it.copy(name = "a / b") }
        assertEquals(listOf("a", "child", "leaf"), directoryTrail(renamed.reversed(), "leaf").map { it.id })
        assertEquals(emptyList<BookmarkFolder>(), directoryTrail(renamed, "missing"))
        assertEquals(emptyList<BookmarkFolder>(), directoryTrail(renamed, null))
    }

    @Test fun springExpansionOnlyShowsOpenedBranchesAndStopsCycles() {
        val cycle = listOf(a.copy(parentId = leaf.id), child, leaf, b)
        val branches = cycle.groupBy { it.parentId }
        assertEquals(listOf(a, child), expandedFolderTargets(a, branches, emptySet()))
        assertEquals(listOf(a, child, leaf), expandedFolderTargets(a, branches, setOf("child", "leaf")))
    }

    @Test fun fullDepthImportsNeverNeedRecursiveLayoutOrPathParsing() {
        val titles = (1..2000).map { depth ->
            BookmarkFolder("folder-$depth", "资料 / $depth", if (depth == 1) null else "folder-${depth - 1}")
        }
        assertEquals(titles, directoryTrail(titles.reversed(), "folder-2000"))
        assertEquals(titles, expandedFolderTargets(titles.first(), titles.groupBy { it.parentId },
            titles.mapTo(mutableSetOf()) { it.id }))
    }
}
