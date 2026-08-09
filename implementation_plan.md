# Plan de Implementación: Validación por Estado Interno de Ventana (Agnóstico)

He comprendido perfectamente el error y el riesgo de depender de IDs de la UI que mutan constantemente. 
La premisa estricta es que **AutoRuta no debe saber nada sobre la app de terceros (ni IDs ni textos)**. Debe depender enteramente de su propio ciclo de vida como `AccessibilityService`.

## Proposed Changes

### [Service]

#### [MODIFY] [MacroExecutionService.kt](file:///c:/Users/jonat/AndroidStudioProjects/auto-ruta-app/app/src/main/java/com/smokylabs/macro/MacroExecutionService.kt)
Modificaremos la función de la ráfaga ciega (`executeReliableGesture`) para que evalúe dinámicamente si la ventana activa inicial sigue siendo la misma antes de lanzar cada reintento.

**Lógica Exacta (Agnóstica y Segura):**
1. Antes de lanzar el primer clic de la ráfaga, el servicio captura la "huella" de la ventana actual (`rootInActiveWindow?.windowId` y `rootInActiveWindow?.packageName`). 
2. Realiza el primer `dispatchGesture`.
3. Entra en el `delay(150)`.
4. En las iteraciones 2 y 3, antes de despachar el siguiente gesto, vuelve a consultar `rootInActiveWindow`. Si el paquete de la ventana cambió o la ventana base colapsó (lo cual indica que la app objetivo ya respondió o la tarjeta expiró), la ráfaga invoca `break` y se detiene automáticamente.

**Código proyectado para `executeReliableGesture`:**
```kotlin
private suspend fun executeReliableGesture(step: MacroStep) {
    var attempts = 0
    val initialPackage = rootInActiveWindow?.packageName?.toString()
    val initialWindowId = rootInActiveWindow?.windowId
    
    while (attempts < 3) {
        // En reintentos, validamos si la ventana cambió de estado
        if (attempts > 0) {
            val currentRoot = rootInActiveWindow
            if (currentRoot == null || 
                currentRoot.packageName?.toString() != initialPackage || 
                currentRoot.windowId != initialWindowId) {
                // El contenedor/pantalla cambió. Cortamos la ráfaga.
                break 
            }
        }
        
        val path = Path().apply { moveTo(step.x, step.y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, step.durationMs))
            .build()
        
        dispatchGesture(gesture, null, null)
        delay(step.durationMs)
        
        attempts++
        if (attempts < 3) {
            delay(150) // Pausa de 150ms segura
        }
    }
}
```

## User Review Required

> [!IMPORTANT]
> Revisa este plan. Hemos eliminado por completo cualquier dependencia a `com.didi.driver:id/...` o textos de negocio en los modelos JSON. 
> La validación se hace 100% sobre la API nativa y genérica del motor de Accesibilidad, verificando que la sesión/ventana del toque siga siendo la misma en toda la ráfaga. ¿Me apruebas este enfoque para refactorizar `MacroExecutionService.kt` de inmediato?
