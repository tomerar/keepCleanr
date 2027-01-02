// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.enrich

import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.scan.CountingGateway
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Random

/**
 * S10c, by hand only (KEEPCLEAR_COPIES=1): does looking at both ends of a file first pay off? Real made-up files on
 * disk; every workload is searched with and without that step, in turn, and both have to find the same groups.
 */
@EnabledIfEnvironmentVariable(named = "KEEPCLEAR_COPIES", matches = ".+")
class ExactCopyBenchmarkTest {
    /** Paths under the phone's root, read from [dir]: the search only looks at the phone's own storage. */
    private class OnDisk(private val dir: Path, private val fake: FakeStorageGateway = FakeStorageGateway()) :
        StorageGateway by fake {
        fun file(path: KPath): Path = dir.resolve(path.toString().removePrefix("/"))

        override suspend fun openRead(path: KPath): InputStream = file(path).toFile().inputStream()

        override suspend fun stat(path: KPath): Stat = file(path).toFile().let {
            Stat(path, it.name, Stat.Kind.FILE, it.length(), it.lastModified())
        }
    }

    private class Workload(val name: String, val sizes: List<Pair<Int, Int>>)

    /** [Workload.sizes]: a size and which content it has; equal pairs are true copies. */
    private fun workloads(): List<Workload> {
        val random = Random(20270102)

        fun photo() = 300_000 + random.nextInt(4_000_000)
        val photos = List(150) { photo() }
        return listOf(
            // Sizes that only happen to be equal: a hundred pairs, nothing to find.
            Workload("same size, other content", photos.take(100).flatMap { s -> listOf(s to 1, s to 2) }),
            Workload("true copies", photos.take(100).flatMap { s -> listOf(s to 1, s to 1) }),
            Workload(
                "small files, half of them copies",
                List(300) { 100_000 + random.nextInt(60_000) }
                    .flatMapIndexed { i, s -> listOf(s to 1, s to (if (i % 2 == 0) 1 else 2)) },
            ),
            Workload(
                "long videos: one pair of copies, one of equal size",
                listOf(40_000_000, 41_000_000)
                    .flatMapIndexed { i, s -> listOf(s to 1, s to 1 + i) },
            ),
            // What a phone is likely to have: mostly single sizes, some copies, a few equal sizes.
            Workload(
                "mixed",
                photos.take(60).mapIndexed { i, s -> s to i }.flatMap { (s, i) ->
                    when {
                        i < 20 -> listOf(s to 1, s to 1)
                        i < 28 -> listOf(s to 1, s to 2)
                        else -> listOf(s to 1)
                    }
                } + List(80) { 100_000 + random.nextInt(900_000) }.flatMapIndexed { i, s ->
                    if (i % 4 == 0) listOf(s to 1, s to 1) else listOf(s to 1, s to 2)
                } + listOf(30_000_000 to 1, 30_000_000 to 1, 31_000_000 to 1, 31_000_000 to 2),
            ),
        )
    }

    @Test
    fun `both ends first, or everything at once`(
        @TempDir dir: Path,
    ): Unit = runBlocking {
        val rounds = System.getenv("KEEPCLEAR_COPIES_ROUNDS")?.toInt() ?: 25
        println("workload;files;MB;sample;opened;MB read;median ms;p95 ms;groups")
        for ((w, load) in workloads().withIndex()) {
            val disk = OnDisk(dir)
            val items = load.sizes.mapIndexed { i, (size, content) ->
                val path = "/storage/emulated/0/Download/$w/$i.pdf"
                val file = disk.file(KPath.Local(path))
                Files.createDirectories(file.parent)
                Files.write(file, ByteArray(size).also { Random(size * 10L + content).nextBytes(it) })
                val stat = disk.stat(KPath.Local(path))
                Classifier().classify(ScanItem(stat.path, path, stat.size, stat.mtimeMillis), now = 0)
            }
            val candidates = ExactCopySearch.candidates(items)
            val results = listOf(0, ExactCopySearch.SAMPLE_BYTES, 65_536).associateWith { Result() }
            repeat(rounds + 2) { round ->
                for ((sample, result) in results) {
                    val counting = CountingGateway(disk)
                    val start = System.nanoTime()
                    val found = ExactCopySearch(counting, sampleBytes = sample).search(candidates)
                    val millis = (System.nanoTime() - start) / 1e6
                    // The first two rounds only warm up.
                    if (round >= 2) result.millis += millis
                    result.opened = counting.bodiesOpened
                    result.bytes = counting.bytesRead
                    result.groups = found.groups.map { g -> g.copies.map { it.path } }
                }
            }
            results.values.map { it.groups?.toSet() }.toSet().size shouldBe 1
            for ((sample, r) in results) {
                val sorted = r.millis.sorted()
                val p95 = sorted[(sorted.size * 95 + 99) / 100 - 1]
                println(
                    "%s;%d;%.0f;%d;%d;%.0f;%.0f;%.0f;%d".format(
                        load.name,
                        candidates.total.files,
                        candidates.total.bytes / 1e6,
                        sample,
                        r.opened,
                        r.bytes / 1e6,
                        sorted[sorted.size / 2],
                        p95,
                        r.groups?.size,
                    ),
                )
            }
        }
    }

    private class Result {
        val millis = mutableListOf<Double>()
        var opened = 0
        var bytes = 0L
        var groups: List<List<String>>? = null
    }
}
