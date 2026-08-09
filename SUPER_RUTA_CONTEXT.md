# SuperRuta y AutoRuta - Contexto Arquitectónico y Memoria del Proyecto

## Filosofía del Ecosistema
La filosofía de SuperRuta no es la de un bot de "clic rápido". Es la de un copiloto experto que opera con lógica quirúrgica. Hemos separado el ecosistema en dos módulos distintos para aislar la toma de decisiones de la ejecución física.

### 1. SuperRuta (El Cerebro)
- **Rol:** Motor de evaluación matemática y orquestador.
- **Responsabilidad:** Su única función es procesar datos crudos (ej. mediante OCR) y evaluar reglas matemáticas complejas (como Geoballas y Umbrales de Tiempo).
- **Entradas:** Datos estructurados.
- **Salidas:** Una decisión lógica y exacta (Ej. "Aceptar Viaje").

### 2. AutoRuta (El Brazo Ejecutor)
- **Rol:** Motor de macros y ejecución táctil (Accesibilidad).
- **Responsabilidad:** Su única función es ejecutar la voluntad de SuperRuta. Si SuperRuta dice "Acepta", AutoRuta garantiza que el botón sea presionado.
- **Regla de Oro:** Prohibido acoplarse con IDs de apps de terceros (ej. `com.didi.driver:id/...`) o depender de textos visuales ("Aceptar"). AutoRuta debe ser 100% ciego a la lógica de negocio y semántica visual.
- **Entradas:** Secuencia estricta y agnóstica enviada por SuperRuta (JSON con coordenadas, tiempos y pausas).
- **Salidas:** Acción física verificada (Dispatch de Gestos de Android).
- **Política de Confiabilidad de Clics (Ráfagas):** Para vencer los micro-congelamientos de la app objetivo o latencias (ANR), AutoRuta implementa un mecanismo de **"Ráfaga de 3 intentos con delay(150)"**. 
- **Validación Nativa:** Durante la ráfaga, se utiliza el estado nativo de la ventana capturando una fotografía del `rootInActiveWindow`. Si la ventana cambia (indicando que la oferta fue aceptada o expiró), AutoRuta aborta la ráfaga automáticamente para evitar toques fantasma.
- **Diagnóstico Pasivo (Health Check):** Para detectar si el sistema revoca los permisos silenciosamente, AutoRuta mantiene un chequeo pasivo y de muy baja frecuencia (45-60 min). Este chequeo no realiza clics invasivos, solo prueba el acceso a `rootInActiveWindow` cuando el sistema está inactivo, reportando una alerta a la interfaz gráfica si los permisos han muerto.

---

> *"Si no es medible y explicable, no existe. Todo cambio debe ser exacto, basado en el estado interno del sistema, no en suposiciones de lo que ve en pantalla."*
