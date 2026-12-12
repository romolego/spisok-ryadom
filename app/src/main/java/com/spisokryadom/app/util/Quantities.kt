package com.spisokryadom.app.util
import kotlin.math.round
object Quantities {
    /** Subtracting a step must not turn a valid 0.000001 remainder into a smaller Double. */
    fun add(value:Double,delta:Double):Double =
        java.math.BigDecimal.valueOf(value).add(java.math.BigDecimal.valueOf(delta)).toDouble()

    fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()
        ?.takeIf { it.isFinite() && it >= 0.000001 && it <= 1_000_000_000.0 }
    fun valid(value: Double): Double {
        require(value.isFinite() && value >= 0.000001 && value <= 1_000_000_000.0) { "Укажите положительное количество" }
        return round(value * 1_000_000.0) / 1_000_000.0
    }
    fun unit(text: String) = FuzzySearch.normalize(text).let { when (it) {
        "ед.", "единица", "единицы", "единиц" -> "ед"
        "штук", "штука", "штуки", "шт." -> "шт"
        "килограмм", "килограмма", "килограммов", "кг." -> "кг"
        "литр", "литра", "литров", "л." -> "л"
        "г.", "грамм", "грамма", "граммов", "гр", "гр." -> "г"
        else -> it
    } }
    /** A card's number is a step only in the unit that gives that number meaning. */
    fun step(entryUnit: String, defaultUnit: String?, defaultQuantity: Double?): Double =
        defaultQuantity?.takeIf {
            it.isFinite() && it >= 0.000001 && it <= 1_000_000_000.0 &&
                unit(entryUnit) == unit(defaultUnit.orEmpty())
        } ?: 1.0
}
