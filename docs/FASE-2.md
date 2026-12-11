# Detección financiera local

## Activar

1. En **Cuentas**, creá o elegí la cuenta que recibe los movimientos de cada aplicación.
2. En **Detección**, tocá **Abrir ajustes de acceso** y concedé a MILO el acceso a las notificaciones desde Android. Volvé a MILO para ver el estado del servicio y la última detección guardada.
3. Buscá la app por nombre o paquete. **Mostrar otras apps instaladas** incluye las demás aplicaciones que Android permite ver y que tienen entrada en el lanzador. Tocá **Vincular**, elegí una cuenta y guardá. Cada paquete habilitado se asocia a una sola cuenta.
4. Usá **Cuenta y reglas** para cambiar la asociación o las frases. En **Revisión** podés editar, confirmar o descartar las detecciones pendientes. Para una transferencia propia podés elegir la otra cuenta.

El permiso del sistema y la vinculación son independientes. Podés revocar el acceso desde los ajustes de Android o desvincular una app individual en MILO. Los movimientos ya registrados quedan en el historial. Una firma de aplicación distinta requiere volver a autorizar la app. Android puede ocultar contenido sensible o restringir la concesión del acceso según el dispositivo, el perfil y el origen de instalación. [NotificationListenerService de Android](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

## Qué reconoce

El catálogo incluye BNA+, Mercado Pago, Naranja X, Banco Provincia, Cuenta DNI, Ualá, Galicia, Santander, BBVA, Brubank, Personal Pay, MODO, ICBC, Banco Macro, Prex y Reba. MILO propone perfiles por el nombre visible y autoriza el paquete y la firma que la persona elige. Las etiquetas del catálogo sirven para clasificar la app.

Los perfiles por entidad son **experimentales**. Comparten el analizador genérico, reconocen sus propios nombres como encabezado opcional y admiten reglas locales. El catálogo tiene un punto de entrada para incorporar analizadores específicos cuando existan muestras redactadas y verificadas. La pantalla Simulador usa el mismo analizador con ejemplos ficticios y no modifica la base. La detección tampoco usa el historial de notificaciones ni consulta servicios externos.

- El registro automático exige un pago o ingreso con frase explícita, un único importe en pesos, una referencia y texto que se ajuste a los campos genéricos permitidos. Frases adicionales, coincidencias por regla personal, falta de referencia o montos múltiples pasan a revisión cuando hay una señal financiera.
- Las transferencias y recargas esperan revisión, salvo coincidencia de dos cuentas distintas, importes iguales, sentidos opuestos, referencia explícita de transferencia y entregas dentro de 24 horas. Un par usa la fecha de liquidación más tardía. Cambia ambos saldos por cuenta y queda fuera de ingresos y gastos. Se puede eliminar como par.
- Un sueldo detectado con datos inequívocos puede conciliarse con un solo sueldo manual de la misma cuenta, importe y fecha dentro de tres días. Los sueldos sin coincidencia requieren confirmación. Si el sueldo se importó primero, MILO evita que se cree otro sueldo manual coincidente.
- La deduplicación persiste al reiniciar y al descartar. Usa la identidad de entrega de Android y, cuando existe, una referencia normalizada por cuenta y paquete. Dos publicaciones distintas sin referencia pueden generar dos revisiones. La conciliación automática evita suponer que dos operaciones de igual importe son la misma.

## Datos y migración

Room actualiza el esquema de 1 a 2 con una migración generada a partir del esquema v1 versionado. Conserva cuentas, entidades, períodos, movimientos y categorías. La asociación de apps, sus reglas y los resultados se almacenan localmente. Los resultados guardan campos estructurados y huellas de deduplicación, sin título, cuerpo ni referencia de la notificación en claro. Los filtros de credenciales y relevancia se ejecutan en memoria. Las notificaciones descartadas por estos filtros no generan registros.

La visibilidad usa una consulta de actividades de lanzador. Android puede ocultar aplicaciones sin acceso desde el lanzador o de otros perfiles. [Visibilidad de paquetes en Android](https://developer.android.com/training/package-visibility)

## Pruebas

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w ar.milo.finanzas.test/ar.milo.finanzas.FinanceIntegrationRunner
```

La instrumentación usa bases de datos de prueba para migración, persistencia, reconciliación y duplicados. El APK de pruebas incluye un emisor ficticio para comprobar Android de extremo a extremo. Instalá ambos APK en un emulador, vinculá **Emisor ficticio MILO** y autorizá el acceso desde Android. Para enviar el ejemplo de un pago:

```powershell
adb shell am start -n ar.milo.finanzas.test/ar.milo.finanzas.NotificationFixtureActivity --es scenario payment --ei sequence 1
```

Para los escenarios `review` y `secret`, usá otra secuencia. Android 13 o superior requiere conceder al emisor ficticio permiso para publicar notificaciones. El emisor forma parte exclusiva del APK de integración.
