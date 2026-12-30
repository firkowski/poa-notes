package app.poa.core

/** Line-based three-way merge. */
object Merge {
    private const val MAX_CELLS = 4_000_000L

    /** The merged text, or null if both sides changed the same lines differently. */
    fun merge(base: String, mine: String, theirs: String): String? {
        if (mine == theirs || theirs == base) return mine
        if (mine == base) return theirs
        val b = base.split("\n")
        val m = mine.split("\n")
        val t = theirs.split("\n")
        val toMine = match(b, m)
        val toTheirs = match(b, t)

        val out = ArrayList<String>()
        var bi = 0
        var mi = 0
        var ti = 0
        while (true) {
            // Next base line that survived on both sides.
            var next = bi
            while (next < b.size && (toMine[next] < 0 || toTheirs[next] < 0)) next++
            val mEnd = if (next < b.size) toMine[next] else m.size
            val tEnd = if (next < b.size) toTheirs[next] else t.size
            out += mergeChunk(b.subList(bi, next), m.subList(mi, mEnd), t.subList(ti, tEnd)) ?: return null
            if (next == b.size) break
            out += b[next]
            bi = next + 1
            mi = mEnd + 1
            ti = tEnd + 1
        }
        return out.joinToString("\n")
    }

    private fun mergeChunk(base: List<String>, mine: List<String>, theirs: List<String>): List<String>? = when {
        mine == theirs -> mine
        mine == base -> theirs
        theirs == base -> mine
        // Both sides only added lines here (say, two new to-dos): keep both sets.
        base.isEmpty() -> {
            var shared = 0
            while (shared < mine.size && shared < theirs.size && mine[shared] == theirs[shared]) shared++
            theirs + mine.drop(shared)
        }
        else -> null
    }

    /** For each line of [a], the index of its counterpart in [b], or -1. Longest common subsequence. */
    private fun match(a: List<String>, b: List<String>): IntArray {
        val result = IntArray(a.size) { -1 }
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) {
            result[start] = start
            start++
        }
        var endA = a.size
        var endB = b.size
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
            endA--
            endB--
            result[endA] = endB
        }
        val n = endA - start
        val m = endB - start
        // Too big to align: treating it as one changed block is safe, it can only cause a conflict copy.
        if (n == 0 || m == 0 || n.toLong() * m > MAX_CELLS) return result
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            lcs[i][j] = if (a[start + i] == b[start + j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[start + i] == b[start + j] -> {
                    result[start + i] = start + j
                    i++
                    j++
                }
                lcs[i + 1][j] >= lcs[i][j + 1] -> i++
                else -> j++
            }
        }
        return result
    }
}

/** What to do when saving, given what the file looked like when it was opened and what it holds now. */
sealed interface SavePlan {
    /** The file already holds the right text. [text] is what the editor should show. */
    data class Nothing(val text: String) : SavePlan

    /** Write [text] to the note. */
    data class Write(val text: String) : SavePlan

    /** Both sides changed the same lines: keep [mine] in the note, put [theirs] in a separate copy. */
    data class KeepBoth(val mine: String, val theirs: String) : SavePlan

    /** The note is gone (deleted or renamed elsewhere) and there is nothing unsaved to protect. */
    data object Gone : SavePlan

    companion object {
        fun decide(base: String, mine: String, disk: String?): SavePlan = when {
            disk == null -> if (mine == base) Gone else Write(mine)
            disk == mine -> Nothing(mine)
            mine == base -> Nothing(disk)
            disk == base -> Write(mine)
            else -> {
                val merged = Merge.merge(base, mine, disk)
                when (merged) {
                    null -> KeepBoth(mine, disk)
                    disk -> Nothing(disk)
                    else -> Write(merged)
                }
            }
        }
    }
}
