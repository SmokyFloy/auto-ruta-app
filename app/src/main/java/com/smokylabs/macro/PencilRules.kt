package com.smokylabs.macro

internal object PencilRules {
    fun valid(prices: List<Double>, amount: Double?) =
        prices.size == 4 && prices.all { it.isFinite() && it > 0 } &&
        prices.zipWithNext().all { (a,b) -> a < b } && amount != null &&
        amount in 1.0..99999.0 && amount % 1.0 == 0.0 && amount > prices.last()

    fun key(c: Char): Pair<Int,Int> {
        require(c in '0'..'9')
        if (c == '0') return 409 to 2095
        val n = c - '1'
        return listOf(146,409,671)[n%3] to listOf(1562,1740,1917)[n/3]
    }

    fun value(text: String): Double? {
        val clean = text.trim().removePrefix("$").trim()
        if (!Regex("""(?:\d{1,5}|\d{1,2},\d{3})(?:\.\d{1,2})?""").matches(clean)) return null
        return clean.replace(",","").toDoubleOrNull()
    }

    fun pencil(white: (Int,Int)->Boolean): Boolean {
        var count = 0
        var offAxis = 0
        for (x in 900..958 step 2) for (y in 2010..2068 step 2) {
            if (white(x,y)) {
                count++
                if (kotlin.math.abs(x+y-2969) > 14) offAxis++
            }
        }
        return count in 85..255 && offAxis < 12
    }
}
