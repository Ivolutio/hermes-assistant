package dk.foss.jarvis.androidtools

import org.junit.Assert.*
import org.junit.Test

class ExecutionLedgerTest {
    private class Store : ReceiptStore {
        val data = mutableMapOf<String, AndroidToolResult>()
        override fun read(key: String) = data[key]
        override fun write(key: String, result: AndroidToolResult) { data[key] = result }
    }
    @Test fun `process restart after reservation cannot execute again`() {
        val store = Store()
        assertTrue(ExecutionLedger(store).reserve("origin", "id"))
        val restarted = ExecutionLedger(store)
        assertFalse(restarted.reserve("origin", "id"))
        assertEquals("unknown", restarted.cached("origin", "id")?.status)
    }
    @Test fun `completed result returned for duplicate request`() {
        val ledger = ExecutionLedger(Store())
        ledger.reserve("origin", "id")
        val result = AndroidToolResult("dispatched", "Clock intent sent")
        ledger.finish("origin", "id", result)
        assertFalse(ledger.reserve("origin", "id"))
        assertEquals(result, ledger.cached("origin", "id"))
    }
    @Test fun `another endpoint cannot reuse a receipt`() {
        val ledger = ExecutionLedger(Store())
        assertTrue(ledger.reserve("first", "id"))
        assertTrue(ledger.reserve("second", "id"))
    }
    @Test fun `failed durable write throws before execution is permitted`() {
        val ledger = ExecutionLedger(object : ReceiptStore {
            override fun read(key: String): AndroidToolResult? = null
            override fun write(key: String, result: AndroidToolResult) { error("disk full") }
        })
        assertThrows(IllegalStateException::class.java) { ledger.reserve("origin", "id") }
    }
}
