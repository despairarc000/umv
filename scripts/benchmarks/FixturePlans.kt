package com.umv.app

import java.util.Base64
fun main() {
    fun encode(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    data class Case(val name: String, val filter: LibraryFilter)
    val values = MediaAvailability.entries
    val cases = mutableListOf(Case("all", LibraryFilter()), Case("search", LibraryFilter(search="100%_")),
        Case("combo", LibraryFilter(kinds=setOf("VIDEO","IMAGE"), source="remote", viewed=true,
            favorite=false, addedSince=120, addedBefore=1900)))
    for (mask in 0 until (1 shl values.size)) for (legacy in listOf(null, false, true)) {
        val states = values.filterIndexed { idx, _ -> (mask and (1 shl idx)) != 0 }.toSet()
        cases += Case("avail-$mask-$legacy", LibraryFilter(availability=states, offline=legacy))
        cases += Case("source-$mask-$legacy", LibraryFilter(availability=states, offline=legacy, source="remote"))
    }
    for ((name, baseFilter) in cases) for (sort in LibrarySort.entries) {
        val f = baseFilter.copy(sort=sort)
        val q=LibraryQuery(f); val orig = q.selection(); val new = q.idReadPlan()
        val cols = "id,title,source,kind,url,file,added,favorite,viewed,mime,byte_size,identity"
        fun statement(cols: String, sel: LibrarySelection) =
            "SELECT "+cols+" FROM media"+(sel.clause?.let { " WHERE "+it } ?: "")+" ORDER BY "+q.orderBy
        println(listOf(name+"-"+sort,encode(statement(cols,orig)),encode(statement(new.columns.joinToString(","),new.selection)),
            orig.args.joinToString(","){encode(it)},new.checkFiles.toString(),
            values.filter(f::acceptsAvailability).joinToString(","){it.name},
            f.needsAvailabilityCheck.toString()).joinToString("\t"))
    }
}
