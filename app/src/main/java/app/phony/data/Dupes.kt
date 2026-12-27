package app.phony.data

/** Contacts that look like the same person. [sure] means that they share a name and a number or email. */
data class Dupe(val people: List<Contact>, val why: String, val sure: Boolean) { val id get() = people.map { it.lookup }.sorted().joinToString("|") }

object Dupes {
    private fun name(c: Contact) = c.name.trim().lowercase().replace(Regex("\\s+"), " ").takeIf { n -> n.any { it.isLetter() } }
    private fun reach(c: Contact) = c.numbers.map { "n" + it.key } + c.emails.map { "e" + it.key }

    fun find(all: List<Contact>, ignored: Set<String> = emptySet()): List<Dupe> {
        val parent = IntArray(all.size) { it }
        fun root(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        val first = HashMap<String, Int>()
        all.forEachIndexed { i, c -> (listOfNotNull(name(c)?.let { "=$it" }) + reach(c)).forEach { k -> first[k]?.let { parent[root(i)] = root(it) } ?: run { first[k] = i } } }
        return all.indices.groupBy(::root).values.filter { it.size > 1 }.map { g ->
            val p = g.map { all[it] }
            val sameName = p.all { name(it) != null && name(it) == name(p[0]) }
            val shared = p.flatMap { reach(it).distinct() }.groupingBy { it }.eachCount()
            val linked = p.all { c -> reach(c).any { (shared[it] ?: 0) > 1 } }
            Dupe(p, if (sameName && linked) "Same name and ${if (shared.any { it.value > 1 && it.key[0] == 'n' }) "number" else "email"}" else if (sameName) "Same name" else if (shared.any { it.value > 1 && it.key[0] == 'n' }) "Same number" else "Same email", sameName && linked)
        }.filter { it.id !in ignored }.sortedWith(compareByDescending<Dupe> { it.sure }.thenBy { it.people[0].name.lowercase() })
    }
    fun ignored(): Set<String> = Repo.prefs.getStringSet("notdup", null).orEmpty()
    fun ignore(d: Dupe) = Repo.prefs.edit().putStringSet("notdup", ignored() + d.id).apply()
}
