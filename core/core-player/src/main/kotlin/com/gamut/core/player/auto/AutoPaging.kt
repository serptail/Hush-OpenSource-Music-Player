package com.gamut.core.player.auto

object AutoPaging {
    /**
     * Most rows one response carries. Controllers that cannot page (the legacy browser behind Android Auto asks for
     * `Int.MAX_VALUE` rows in one go) get the first page only: a list in a car is for glancing, and the long tail is
     * reached by voice or search. Bounds the work and memory of one browse call.
     */
    const val MAX_PAGE_SIZE = 100

    fun <T> page(
        items: List<T>,
        page: Int,
        pageSize: Int,
    ): List<T> {
        if (page < 0 || pageSize <= 0 || items.isEmpty()) return emptyList()
        val size = pageSize.coerceAtMost(MAX_PAGE_SIZE)
        val from = page.toLong() * size
        if (from >= items.size) return emptyList()
        val to = minOf(from + size, items.size.toLong())
        return items.subList(from.toInt(), to.toInt()).toList()
    }
}
