# MILO FINANZAS

Aplicación Android en español para llevar un registro local de finanzas personales en pesos argentinos. Los movimientos, cuentas y entidades se guardan en Room. DataStore conserva el mes seleccionado.

La pestaña **Detección** incorpora acceso autorizado a notificaciones, vinculación de aplicaciones, revisión y simulación. [Activación, límites y pruebas de la Fase 2](docs/FASE-2.md)

**Inicio → Planificar** reúne recurrentes, obligaciones, presupuestos, categorías, reglas de clasificación y objetivos de ahorro. [Cálculo del dinero libre, alertas y pruebas de la Fase 3](docs/FASE-3.md)

**Inicio → Ver estadísticas** muestra gráficos, comparaciones e historial, con filtros de cuenta, entidad y categoría. [Métodos de cálculo, proyección y pruebas de la Fase 4](docs/FASE-4.md)

**Inicio → Privacidad** controla el bloqueo, la visibilidad de importes, las capturas, los respaldos cifrados y el borrado local. [Cifrado, restauración y pruebas de la Fase 5](docs/FASE-5.md)

## Compilar y probar

Usá JDK 17 o superior y Android SDK Platform 36 con Build Tools 36.0.0. Configurá una ruta válida en `ANDROID_HOME` o en `local.properties` mediante `sdk.dir`. Android Studio puede sincronizar directamente el proyecto. La primera compilación requiere descargar las dependencias de Gradle. La aplicación instalada funciona sin conexión.

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

El APK de depuración se genera en `app/build/outputs/apk/debug/app-debug.apk`. Con un dispositivo Android 8.0 o superior y ADB disponible, instalalo con `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

## Uso

1. Abrí **Cuentas** y creá una cuenta de efectivo, bancaria o de billetera. Si querés asociarla a una entidad, agregá primero la entidad.
2. Abrí **Inicio** o **Movimientos** y registrá un ingreso, sueldo o gasto. Elegí la cuenta, la fecha y, opcionalmente, una categoría y descripción. Usá la coma para los centavos.
3. Cambiá el mes para consultar el historial. En **Movimientos** podés editar, eliminar y exportar el mes a CSV desde el selector de archivos de Android.
4. **Saldo acumulado hoy** suma los saldos iniciales y los movimientos hasta hoy. El **balance del mes** muestra los ingresos, incluido el sueldo, menos los gastos realizados. **Dinero libre proyectado** incorpora los movimientos futuros registrados, las obligaciones y las reservas de ahorro. Cargá como saldo inicial el importe anterior al primer registro de la cuenta.

## Arquitectura y roadmap

| Fase | Alcance |
| --- | --- |
| 1 · Registro local | Compose y Material 3 para pantallas y formularios. El ViewModel observa Room y DataStore mediante Flow. Los cálculos son Kotlin puro y operan con centavos enteros. La escritura del período y el movimiento ocurre en una transacción. Las claves foráneas protegen el historial ante eliminaciones. |
| 2 · Automatización | Listener con acceso autorizado, selección de paquetes visibles, catálogo experimental, analizador genérico configurable, revisión, conciliación y simulación. Room guarda asociaciones, detecciones estructuradas y huellas de deduplicación. |
| 3 · Planificación | Categorías, reglas locales, presupuestos, recurrentes, conciliación, proyección hasta el cobro, metas de ahorro y alertas de Android. |
| 4 · Estadísticas | Gráficos locales, historial mensual y anual, comparaciones para períodos completos o parciales, observaciones y una estimación de gastos habituales hasta el cobro. |
| 5 · Privacidad | Bloqueo con Android, Room cifrado, respaldos portátiles protegidos con contraseña y restauración transaccional. |
