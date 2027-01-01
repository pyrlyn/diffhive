package dev.pyrlyn.diffhive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnifiedDiffTest {
    /** Written by `git diff -M` over two trees with one file for each case. */
    private val golden = """
        |diff --git a/empty.txt b/empty.txt
        |new file mode 100644
        |index 0000000..e69de29
        |diff --git a/gone.txt b/gone.txt
        |deleted file mode 100644
        |index b023018..0000000
        |--- a/gone.txt
        |+++ /dev/null
        |@@ -1 +0,0 @@
        |-bye
        |diff --git a/logo.bin b/logo.bin
        |index bdc955b..8835708 100644
        |Binary files a/logo.bin and b/logo.bin differ
        |diff --git a/notes file.txt b/notes file.txt
        |index e031777..5f05eea 100644
        |--- a/notes file.txt<TAB>
        |+++ b/notes file.txt<TAB>
        |@@ -1,5 +1,5 @@
        | one
        |-two
        |+2
        | three
        | four
        | five
        |@@ -9,4 +9,4 @@ eight
        | nine
        | ten
        | eleven
        |-twelve
        |+twelve
        |\ No newline at end of file
        |diff --git a/q.sql b/q.sql
        |index 30e7509..df5c32c 100644
        |--- a/q.sql
        |+++ b/q.sql
        |@@ -1,2 +1,2 @@
        |--- old rule
        |+++ new rule
        | keep
        |diff --git a/run.sh b/run.sh
        |old mode 100644
        |new mode 100755
        |diff --git a/moved.txt b/to here.txt
        |similarity index 92%
        |rename from moved.txt
        |rename to to here.txt
        |index 0ff3bbb..6c69c71 100644
        |--- a/moved.txt
        |+++ b/to here.txt<TAB>
        |@@ -7,7 +7,7 @@
        | 7
        | 8
        | 9
        |-10
        |+ten
        | 11
        | 12
        | 13
        |diff --git "a/\320\270\320\274\321\217.txt" "b/\320\270\320\274\321\217.txt"
        |index c1b0730..975fbec 100644
        |--- "a/\320\270\320\274\321\217.txt"
        |+++ "b/\320\270\320\274\321\217.txt"
        |@@ -1 +1 @@
        |-x
        |\ No newline at end of file
        |+y
        |
    """.trimMargin().replace("<TAB>", "\t")

    private val files = parseUnifiedDiff(golden)

    private fun file(path: String) = files.single { it.path == path }

    @Test fun everyFileOfTheGoldenDiffIsRead() {
        assertEquals(
            listOf(
                Triple(null, "empty.txt", FileChange.ADDED),
                Triple("gone.txt", null, FileChange.DELETED),
                Triple("logo.bin", "logo.bin", FileChange.MODIFIED),
                Triple("notes file.txt", "notes file.txt", FileChange.MODIFIED),
                Triple("q.sql", "q.sql", FileChange.MODIFIED),
                Triple("run.sh", "run.sh", FileChange.MODIFIED),
                Triple("moved.txt", "to here.txt", FileChange.RENAMED),
                Triple("имя.txt", "имя.txt", FileChange.MODIFIED),
            ),
            files.map { Triple(it.oldPath, it.newPath, it.change) },
        )
        assertTrue(files.all { it.gap == null })
        assertEquals(listOf("logo.bin"), files.filter { it.binary }.map { it.path })
        assertEquals(listOf("empty.txt", "logo.bin", "run.sh"), files.filter { it.hunks.isEmpty() }.map { it.path })
    }

    @Test fun rowsHaveTheLineNumbersOfTheirSide() {
        val hunks = file("notes file.txt").hunks
        assertEquals(listOf(1 to 1, 9 to 9), hunks.map { it.oldStart to it.newStart })
        assertEquals(
            listOf(
                DiffRow(DiffKind.CONTEXT, "one", 1, 1),
                DiffRow(DiffKind.REMOVED, "two", 2, null),
                DiffRow(DiffKind.ADDED, "2", null, 2),
                DiffRow(DiffKind.CONTEXT, "three", 3, 3),
            ),
            hunks[0].rows.take(4),
        )
        assertEquals(
            listOf(DiffRow(DiffKind.REMOVED, "twelve", 12, null), DiffRow(DiffKind.ADDED, "twelve", null, 12, endsWithoutNewline = true)),
            hunks[1].rows.takeLast(2),
        )
    }

    @Test fun aRowThatLooksLikeAHeaderIsARow() {
        assertEquals(
            listOf(DiffKind.REMOVED to "-- old rule", DiffKind.ADDED to "++ new rule", DiffKind.CONTEXT to "keep"),
            file("q.sql").hunks.single().rows.map { it.kind to it.text },
        )
    }

    @Test fun carriageReturnsAndEmptyContextLinesStay() {
        val rows = fileDiffOf("a", "a", FileChange.MODIFIED, "@@ -1,3 +1,3 @@ fun main()\n x\r\n\n-y\n+z").hunks.single().also {
            assertEquals("fun main()", it.heading)
        }.rows
        assertEquals(listOf("x\r", "", "y", "z"), rows.map { it.text })
        assertEquals(listOf(1, 2, 3, null), rows.map { it.oldLine })
    }

    @Test fun textAroundTheFilesIsSkipped() {
        val shown = parseUnifiedDiff("commit 1234\n\n    Fix it\n\n$golden")
        assertEquals(files, shown)
        assertEquals(emptyList(), parseUnifiedDiff(""))
        assertEquals(emptyList(), parseUnifiedDiff("no diff here\n"))
    }

    @Test fun aDiffCutInsideAHunkIsMarked() {
        val start = golden.indexOf("diff --git a/notes")
        val hunk = golden.indexOf("@@ -9,4 +9,4 @@", start)
        val lastRow = golden.indexOf("+twelve", hunk)
        for (end in hunk + "@@ -9,4 +9,4 @@".length..lastRow) {
            val cut = parseUnifiedDiff(golden.substring(start, end)).single()
            assertEquals(DiffGap.CUT_OFF, cut.gap, golden.substring(hunk, end))
            assertEquals(6, cut.hunks.first().rows.size)
        }
        assertNull(parseUnifiedDiff(golden.substring(start, lastRow + "+twelve".length)).single().gap)
    }

    @Test fun aMergeDiffIsNamedButNotShown() {
        val merge = "diff --cc src/a.kt\nindex 1,2..3\n--- a/src/a.kt\n+++ b/src/a.kt\n@@@ -1,1 -1,1 +1,1 @@@\n- a\n -b\n++c\n"
        val read = parseUnifiedDiff(merge + golden)
        assertEquals(FileDiff("src/a.kt", "src/a.kt", FileChange.MODIFIED, gap = DiffGap.UNREADABLE), read.first())
        assertEquals(files, read.drop(1))
    }

    @Test fun brokenHunksAreMarkedAndTheNextFileIsStillRead() {
        for (hunk in listOf("@@ -1,9 +1,9 @@\n a\n", "@@ -1 +1 @@\n-a\n-b\n+c\n", "@@ -99999999999 +1 @@\n-a\n+b\n", "@@ what @@\n a\n")) {
            val read = parseUnifiedDiff("diff --git a/x b/x\n$hunk$golden")
            assertEquals(DiffGap.UNREADABLE, read.first().gap, hunk)
            assertEquals(files, read.drop(1), hunk)
        }
        assertEquals(DiffGap.UNREADABLE, parseUnifiedDiff("diff --git a/x y b/z\n").single().gap)
    }

    @Test fun limitsCutRowsButNotTheNumbersAfterThem() {
        val limits = DiffLimits(rowsPerFile = 2, charsPerRow = 3)
        val cut = fileDiffOf("a", "a", FileChange.MODIFIED, "@@ -1 +1 @@\n-ab\n+abc\n@@ -5 +5 @@\n-x\n+y", limits)
        assertEquals(DiffGap.TOO_LARGE, cut.gap)
        assertEquals(listOf("ab", "abc"), cut.hunks.single().rows.map { it.text })
        val long = fileDiffOf("a", "a", FileChange.MODIFIED, "@@ -1 +1 @@\n-ab🙂\n+c", limits)
        assertEquals(DiffGap.TOO_LARGE, long.gap)
        assertEquals(listOf(DiffRow(DiffKind.REMOVED, "ab", 1, null), DiffRow(DiffKind.ADDED, "c", null, 1)), long.hunks.single().rows)
    }

    @Test fun aHostThatSendsNoRowsLeavesAGap() {
        assertEquals(DiffGap.NOT_PROVIDED, fileDiffOf("a", "b", FileChange.RENAMED, null).gap)
        assertNull(fileDiffOf("a", "b", FileChange.RENAMED, "").gap)
    }
}
