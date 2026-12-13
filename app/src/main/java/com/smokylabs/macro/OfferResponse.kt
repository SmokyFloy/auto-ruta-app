package com.smokylabs.macro

internal object OfferResponse {
    fun confirmed(text:String, direct:Boolean):Boolean {
        val normalized = java.text.Normalizer.normalize(text.lowercase(),java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"),"").replace(Regex("\\s+")," ")
        val signals = if (direct) listOf("llegue al punto","ya llegue","iniciar viaje","recoger al pasajero",
            "viaje aceptado","llegue por el pasajero")
            else listOf("esperando que el pasajero acepte","oferta enviada","propuesta enviada","esperando respuesta","esperando la respuesta","oferta aceptada")
        return signals.any { it in normalized } && listOf("no se pudo","ya no esta disponible","tiempo agotado","oferta rechazada","no enviado","no enviada","error al").none { it in normalized }
    }
}
