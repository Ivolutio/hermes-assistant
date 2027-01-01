package dk.foss.jarvis.androidtools

/** The durable store must commit before returning, including the initial unknown outcome.
 * A process death between handing off an intent and receiving its result must never
 * cause a second timer. Origin is part of every key; credentials/conversations cannot share receipts.
 */
interface ReceiptStore {
    fun read(key: String): AndroidToolResult?
    fun write(key: String, result: AndroidToolResult)
}

class ExecutionLedger(private val store: ReceiptStore) {
    @Synchronized fun cached(origin: String, requestId: String): AndroidToolResult? = store.read("$origin|$requestId")

    @Synchronized fun reserve(origin: String, requestId: String): Boolean {
        val key = "$origin|$requestId"
        if (store.read(key) != null) return false
        store.write(key, AndroidToolResult("unknown", "Execution may have been interrupted; check the phone before retrying"))
        return true
    }

    @Synchronized fun finish(origin: String, requestId: String, result: AndroidToolResult) = store.write("$origin|$requestId", result)
}
