package com.smokylabs.macro
import org.junit.Assert.*
import org.junit.Test

class OfferResponseTest {
    @Test fun transitions() {
        assertFalse(OfferResponse.confirmed("Aceptar",true))
        assertFalse(OfferResponse.confirmed("Confirmar propuesta",false))
        assertFalse(OfferResponse.confirmed("viaje aceptado",false))
        assertFalse(OfferResponse.confirmed("Oferta enviada. Oferta rechazada",false))
        assertTrue(OfferResponse.confirmed("YA LLEGUÉ",true))
        assertTrue(OfferResponse.confirmed("Esperando la respuesta",false))
        assertFalse(OfferResponse.confirmed("Buscando",true))
    }
}
