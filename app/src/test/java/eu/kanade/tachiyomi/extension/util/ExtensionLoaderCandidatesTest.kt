package eu.kanade.tachiyomi.extension.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Regression test adapted from Yomotsu v0.24.0 (14002549df, Apache-2.0). */
class ExtensionLoaderCandidatesTest {

    private data class FakePkg(val name: String, val tag: String)

    @Test
    fun consumesPrivateSequenceOnceAndPairsMatchingSharedPackages() {
        var privateReads = 0
        val shared = sequenceOf(FakePkg("a.ext", "shared"), FakePkg("b.ext", "shared"))
        val local = sequence {
            privateReads++
            yield(FakePkg("b.ext", "private"))
            privateReads++
            yield(FakePkg("c.ext", "private"))
        }

        val result = ExtensionLoader.extensionCandidates(shared, local) { it.name }
        assertEquals(2, privateReads)
        assertEquals(
            listOf(
                FakePkg("a.ext", "shared") to null,
                FakePkg("b.ext", "shared") to FakePkg("b.ext", "private"),
                FakePkg("c.ext", "private") to FakePkg("c.ext", "private"),
            ),
            result,
        )
    }
}
