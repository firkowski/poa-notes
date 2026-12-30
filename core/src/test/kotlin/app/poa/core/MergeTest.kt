package app.poa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MergeTest {
    @Test fun `edits to different lines combine`() =
        assertEquals("A\nb\nC\n", Merge.merge("a\nb\nc\n", "A\nb\nc\n", "a\nb\nC\n"))

    @Test fun `items added at the end on both sides are both kept`() =
        assertEquals("- milk\n- eggs\n- tea\n", Merge.merge("- milk\n", "- milk\n- tea\n", "- milk\n- eggs\n"))

    @Test fun `same addition on both sides appears once`() =
        assertEquals("a\nx\ny\n", Merge.merge("a\n", "a\nx\n", "a\nx\ny\n"))

    @Test fun `same line changed differently is a conflict`() =
        assertNull(Merge.merge("a\nb\nc", "a\nmine\nc", "a\ntheirs\nc"))

    @Test fun `delete against edit is a conflict`() =
        assertNull(Merge.merge("a\nb\nc", "a\nc", "a\nB!\nc"))

    @Test fun `ticks on different tasks combine`() =
        assertEquals("- [x] a\n- [ ] b\n- [x] c", Merge.merge("- [ ] a\n- [ ] b\n- [ ] c", "- [x] a\n- [ ] b\n- [ ] c", "- [ ] a\n- [ ] b\n- [x] c"))

    /** Whatever happens, every line either side added must survive a merge that claims success. */
    @Test fun `random merges never lose an added line`() {
        val random = Random(7)
        var merged = 0
        repeat(5000) { round ->
            val base = List(random.nextInt(0, 8)) { "line${random.nextInt(5)}" }
            fun edit(tag: String) = base.toMutableList().apply {
                repeat(random.nextInt(0, 3)) { n ->
                    when (random.nextInt(3)) {
                        0 -> add(random.nextInt(size + 1), "$tag$round.$n")
                        1 -> if (isNotEmpty()) removeAt(random.nextInt(size))
                        else -> if (isNotEmpty()) set(random.nextInt(size), "$tag$round.$n")
                    }
                }
            }
            val mine = edit("mine")
            val theirs = edit("theirs")
            val result = Merge.merge(base.joinToString("\n"), mine.joinToString("\n"), theirs.joinToString("\n"))
            if (result != null) {
                merged++
                val lines = result.split("\n")
                (mine + theirs).filter { it.startsWith("mine") || it.startsWith("theirs") }
                    .forEach { assertTrue("lost $it\n$base\n$mine\n$theirs\n$lines", it in lines) }
                val flipped = Merge.merge(base.joinToString("\n"), theirs.joinToString("\n"), mine.joinToString("\n"))
                assertEquals(lines.sorted(), flipped?.split("\n")?.sorted())
            }
        }
        assertTrue("only $merged merged", merged > 2500)
    }

    @Test fun `save plan covers every combination`() {
        assertEquals(SavePlan.Gone, SavePlan.decide("a", "a", null))
        assertEquals(SavePlan.Write("b"), SavePlan.decide("a", "b", null))
        assertEquals(SavePlan.Write("b"), SavePlan.decide("a", "b", "a"))
        assertEquals(SavePlan.Nothing("c"), SavePlan.decide("a", "a", "c"))
        assertEquals(SavePlan.Nothing("b"), SavePlan.decide("a", "b", "b"))
        assertEquals(SavePlan.KeepBoth("b", "c"), SavePlan.decide("a", "b", "c"))
        assertEquals(SavePlan.Write("1!\n2\n3!"), SavePlan.decide("1\n2\n3", "1!\n2\n3", "1\n2\n3!"))
    }
}
