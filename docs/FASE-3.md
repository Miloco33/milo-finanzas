# Planificación local

Abrí **Inicio → Planificar**. La navegación principal conserva Inicio, Movimientos, Cuentas y Detección.

- **Obligaciones**. Creá gastos con cuenta, importe, primer vencimiento y frecuencia. Los estados son pendiente, pagada y vencida. Podés registrar un pago de hoy, vincular un gasto existente del mismo importe y cuenta, o desvincularlo conservando su movimiento. La programación futura se puede editar o pausar.
- **Presupuestos**. Elegí el mes y fijá un límite general, límites por categoría o ambos. En **Categorías y reglas** podés crear y editar nombres, símbolos y colores. Las reglas buscan frases sin distinguir mayúsculas ni tildes. Se aplica la primera coincidencia por orden de creación a gastos nuevos sin categoría explícita.
- **Ahorro**. Creá una meta y anotá cuánto ahorraste. Si marcás la reserva para la proyección, el importe baja el dinero libre. El saldo de la cuenta sigue mostrando el dinero que hay en ella.
- **Próximo cobro**. Cargá una fecha cuando quieras proyectar hasta el cobro y ver un importe diario. Un cobro esperado no se suma a la cuenta. Cargá el sueldo como movimiento cuando corresponda.

## Cómo se calculan los importes

| Importe | Qué incluye |
| --- | --- |
| Saldo acumulado hoy | Saldos iniciales más movimientos con fecha hasta hoy. Las transferencias propias cambian los saldos de cada cuenta y se compensan en el total. |
| Balance mensual | Ingresos y sueldo realizados menos gastos realizados del mes elegido. Las transferencias propias y las obligaciones pendientes quedan fuera. |
| Obligaciones comprometidas | Obligaciones abiertas vencidas o con vencimiento hasta el cobro inclusive. Sin una fecha de cobro vigente, el corte es fin del mes actual. |
| Dinero libre proyectado | Saldo acumulado, más movimientos futuros ya registrados antes del cobro, menos obligaciones comprometidas y reservas marcadas de ahorro. Sin fecha de cobro, considera los movimientos registrados hasta fin de mes. Un gasto futuro vinculado a una obligación comprometida se descuenta una sola vez. |
| Recomendación diaria | Dinero libre positivo dividido por los días calendario hasta el próximo cobro, redondeado hacia abajo al centavo. Un déficit recomienda $0. Si el cobro es hoy o la fecha falta o pasó, se oculta la recomendación. |

## Conciliación y alertas

Desde v0.5.1, el menú de tres puntos permite editar un vencimiento individual o una programación. Al borrar se puede quitar solo esa fecha, cerrar la programación desde esa fecha, o eliminar la serie. El borrado de una fecha queda guardado para que la serie no la vuelva a generar. El cierre y el borrado de la serie conservan los vencimientos con pagos vinculados. En todos los casos, los movimientos permanecen en Movimientos.

Pausar deja fuera los vencimientos futuros sin pago y conserva los vencidos, el de hoy y los pagos vinculados. Reactivar retoma la generación desde el día de reactivación, respetando las fechas excluidas y cualquier corte previo.

El modo automático de cada gasto recurrente requiere el mismo importe, la misma cuenta y una fecha dentro de tres días del vencimiento. Con varias obligaciones posibles o gastos existentes coincidentes se conserva la obligación para revisión manual. Si ya existe un pago manual vinculado del mismo día, cuenta e importe, la notificación se envía a la bandeja de **Detección**. El vínculo identifica un solo movimiento y cada movimiento puede pagar una sola obligación. Eliminar el movimiento vuelve a abrir la obligación. El cambio de importe, cuenta o tipo también quita el vínculo si deja de ser compatible.

Las frecuencias semanal, cada 14 días, mensual, trimestral y anual se calculan desde el primer vencimiento. Para los meses cortos se usa su último día y luego se vuelve al día original. Las ocurrencias abiertas se generan hasta al menos 35 días adelante o hasta el próximo cobro, con un máximo de 366 días hacia adelante. Las cuotas anteriores permanecen en el historial. Los pagos parciales y agrupados admiten registro manual. El vínculo requiere un gasto con el importe completo de una obligación.

Las alertas son opcionales. Android pide permiso para mostrarlas desde Android 13. Se avisa por vencimientos en los próximos tres días o vencidos y por presupuestos al 80 % o al llegar al límite. Si una revisión pasa directamente de menos del 80 % al límite, se envía el aviso del límite. Room deduplica cada aviso. El trabajo periódico se programa cada seis horas y persiste tras reinicios. Android decide cuándo ejecutarlo según sus políticas. [JobScheduler en Android 16](https://developer.android.com/about/versions/16/behavior-changes-all) · [Persistencia de JobInfo](https://developer.android.com/reference/android/app/job/JobInfo.Builder#setPersisted(boolean))

La Fase 2 mantiene su control de autorización y sus perfiles **experimentales**. La clasificación de avisos importados evalúa las frases en memoria. Los formatos bancarios siguen pendientes de validación con muestras reales redactadas.

## Migración y pruebas

Room conserva los esquemas 1 y 2 y los actualiza al esquema 3. Los movimientos anteriores conservan la categoría de texto. Un presupuesto por categoría reconoce el texto anterior si coincide con su nombre actual. El identificador de categoría se asigna a los movimientos nuevos y a los editados donde se elija una categoría del catálogo.

```powershell
.\gradlew.bat --offline testDebugUnitTest assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w ar.milo.finanzas.test/ar.milo.finanzas.FinanceIntegrationRunner
```

Las pruebas unitarias cubren recurrencias, estados, límites de presupuesto, transferencias, proyección, redondeo y alertas. La instrumentación prueba migraciones desde ambos esquemas anteriores, clasificación, conciliación, pagos repetidos o concurrentes, reapertura y persistencia. El emisor del APK de integración permite volver a probar el listener de la Fase 2 con ejemplos ficticios.

En v0.3.0 pasaron 17 pruebas unitarias y la instrumentación en Android 16. La actualización del APK de v0.2.0 conservó el sueldo manual y los registros de detección de prueba. En el emulador se creó una categoría, un presupuesto y una obligación desde la interfaz. Android publicó el aviso de vencimiento y los avisos del 80 % y del 100 %. El pago y la planificación persistieron al volver a abrir la aplicación.
