package app.phony.data

import android.provider.CallLog.Calls

data class StatRow(val person: Person, val seconds: Long, val calls: Int)
data class Stats(val calls: Int, val seconds: Long, val outgoing: Int, val incoming: Int, val missed: Int, val people: List<StatRow>) {
    companion object {
        /** Calls since [from], with the people talked to longest first. */
        fun of(all: List<CallRow>, from: Long, who: (String) -> Person): Stats {
            val l = all.filter { it.date >= from && it.type != Calls.BLOCKED_TYPE }
            val people = HashMap<String, Person>()
            val rows = l.filter { it.key.isNotBlank() }.groupBy { c -> people.getOrPut(c.key) { who(c.number) }.let { p -> p.contact?.let { "c${it.id}" } ?: c.key } }
                .map { (_, x) -> StatRow(people[x[0].key]!!, x.sumOf { it.seconds }, x.size) }.sortedWith(compareByDescending<StatRow> { it.seconds }.thenByDescending { it.calls })
            val out = l.count { it.type == Calls.OUTGOING_TYPE }; val inc = l.count { it.type == Calls.INCOMING_TYPE || it.type == Calls.ANSWERED_EXTERNALLY_TYPE }
            return Stats(l.size, l.sumOf { it.seconds }, out, inc, l.size - out - inc, rows)
        }
        fun load(days: Int?): Stats = of(Repo.db.calls(null), days?.let { System.currentTimeMillis() - it * 86_400_000L } ?: 0) { Person(Repo.byNumber(it), it) }
    }
}
