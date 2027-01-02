// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import java.time.Duration
import kotlin.random.Random

/** S9: the compact tables answer exactly like the standard collections they replace. */
class PathsTest {
    /** Names that share one hash code ("Aa" and "BB" do), numbers in a row, and every script a phone may hold. */
    private val names = (0..11).flatMap { n ->
        listOf("Aa", "BB").map { a -> a.repeat(1 + n % 3) + "BB".repeat(n % 2) + "Aa".repeat((n + 1) % 2) }
    } + (0..2_000).map { "IMG_$it.jpg" } + listOf("", "תמונה.jpg", "😀", "a", "A")

    private fun row(id: Long, path: String) = MediaRow(id, "v", path, 1, 1, null, false, false, id)

    @Test
    fun `a set of paths is the set of the paths it was given`() {
        for (seed in 1..40) {
            val random = Random(seed)
            val truth = HashSet<String>()
            val set = PathSet()
            repeat(random.nextInt(3_000)) {
                val name = names.random(random)
                set.add(name) shouldBe truth.add(name)
            }
            set.size shouldBe truth.size
            names.filter { it in set }.toSet() shouldBe truth
        }
    }

    @Test
    fun `rows are found by path, the last of several, and only what was met was met`() {
        for (seed in 1..40) {
            val random = Random(seed)
            val rows = List(random.nextInt(1_500)) { row(it.toLong(), names.random(random)) }
            val truth = rows.associateBy { it.path }
            val table = RowsByPath(rows)
            val met = HashSet<String>()
            names.shuffled(random).take(random.nextInt(names.size)).forEach { name ->
                table.meet(name) shouldBe truth[name]
                if (name in truth) met += name
            }
            rows.indices.filter { table.wasMet(it) } shouldBe rows.indices.filter { rows[it].path in met }
        }
    }

    @Test
    fun `names made to share one hash code don't slow it down`() {
        // 2^16 different names with the same String.hashCode(): with that one, this is two billion comparisons.
        val same = (0 until 65_536).map { n -> (0..15).joinToString("") { if (n shr it and 1 == 0) "Aa" else "BB" } }
        same.map { it.hashCode() }.toSet().size shouldBe 1
        assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            val set = PathSet()
            same.forEach { set.add(it) }
            set.size shouldBe same.size
        }
    }
}
