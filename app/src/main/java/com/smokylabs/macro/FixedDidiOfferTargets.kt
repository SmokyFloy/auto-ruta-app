package com.smokylabs.macro

/**
 * Posiciones calibradas para la interfaz estable de ofertas directas de DiDi
 * en el dispositivo 1080 x 2340 usado por el conductor.
 *
 * SuperRuta decide si la orden está autorizada. AutoRuta únicamente traduce la
 * acción autorizada a un toque fijo, sin volver a buscar botones en pantalla.
 */
object FixedDidiOfferTargets {
    const val REFERENCE_WIDTH = 1080
    const val REFERENCE_HEIGHT = 2340

    data class Target(val x: Float, val y: Float)

    // Verify the icon and the four prices before tapping.
    val customOfferPencil = Target(930f, 2040f)

    fun forAction(action: String?): Target? = when (action) {
        "SR_ACEPTAR" -> Target(540f, 2019f)
        "PON_TU_PRECIO_P1" -> Target(540f, 1870f)
        "PON_TU_PRECIO_P2" -> Target(192f, 2040f)
        "PON_TU_PRECIO_P3" -> Target(451f, 2040f)
        "PON_TU_PRECIO_P4" -> Target(711f, 2040f)
        else -> null
    }
}
