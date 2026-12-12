package io.github.mangi.eta.agent.work

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class WorkIndexTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun reusesUnchangedRowsAndIsolatesBadRecords() {
        val store = WorkStore(temp.newFolder())
        val index = WorkIndex(store)
        val id = store.create("chat", "goal", "run").getString("id")
        store.update(id) { it.put("state", "blocked").put("payload", "a".repeat(500_000)) }
        val first = index.scan().single()
        assertFalse(first.item.has("payload"))
        assertSame(first, index.scan().single())
        store.update(id) { it.put("state", "completed") }
        assertEquals("completed", index.scan().single().item.getString("state"))
        store.directory.resolve("task-bad.json").writeText("{")
        assertEquals(setOf("completed", "corrupt"), index.scan().map { it.item.getString("state") }.toSet())
        store.erase(id)
        assertEquals("corrupt", index.scan().single().item.getString("state"))
    }
}
