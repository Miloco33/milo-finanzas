# MILO FINANZAS 1.0.0-rc1

Auditoría técnica del candidato · 9 de diciembre de 2026

## Cambios

- **Conciliación.** Al editar importe, cuenta, fecha o tipo de un movimiento, se vuelve a evaluar si coincide inequívocamente con una obligación abierta. Un formulario obsoleto recibe un error si el movimiento se eliminó mientras estaba abierto. Si una notificación de pago coincide en fecha, cuenta e importe con un gasto manual ya vinculado, queda en revisión. La confirmación de ese mismo gasto también comprueba el vínculo para impedir el duplicado.
- **Respaldo.** La lectura de archivos autenticados aplica los mismos límites monetarios que la entrada manual. Un importe fuera de rango se rechaza antes de confirmar la sustitución.
- **Interfaz.** La navegación y los menús usan iconos Material y las tarjetas comparten tonos neutros de la paleta verde. Planificación y Detección comparten pestañas que pasan a una disposición vertical con letra grande. Las acciones de los encabezados se acomodan en varias filas, el cuadro con los alcances de eliminación admite desplazamiento y el botón de nuevo movimiento usa solo el icono en pantallas angostas.
- **Trabajo en segundo plano.** El chequeo de cambio de fecha de la interfaz se ejecuta mientras la actividad está en primer plano. Las alertas conservan sus trabajos del sistema y el listener mantiene su ciclo independiente. El cálculo de SHA-256 produce las mismas huellas persistidas con una conversión hexadecimal más liviana. El resumen reutiliza los cálculos entre recomposiciones con los mismos datos.

## Criterios auditados

| Área | Comportamiento comprobado por código y cubierto por las pruebas |
| --- | --- |
| Saldos y proyecciones | Saldo acumulado, balance mensual y estimación separados. El saldo incluye las dos patas de las transferencias propias y el balance mensual las excluye. Un pago vinculado se descuenta una sola vez, según la fecha del movimiento y el horizonte. Las reservas afectan la proyección. |
| Detección y conciliación | Autorización por aplicación y certificado, exclusión de credenciales, deduplicación persistente, transferencias propias, recargas y conciliación del sueldo manual. Ante ambigüedad se usa la bandeja. |
| Recurrencias | Edición, pausa, reactivación y tres alcances de eliminación. Las exclusiones persisten y los vencimientos pagados de las series retiradas mantienen el vínculo con el historial. |
| Protección local | Biometría y credencial del dispositivo, bloqueo de interfaz, `FLAG_SECURE`, SQLCipher, clave de cifrado local protegida por Android Keystore y respaldos portátiles AES-256-GCM. El listener sigue sujeto a su propia autorización. |
| Restauración | Integridad, contraseña, validación del contenido, restauración transaccional, preservación de huellas y nueva autorización de las aplicaciones restauradas. |
| Actualización | Se mantiene Room en esquema 4 y el identificador `ar.milo.finanzas`. El código de versión sube de 6 a 7. |

## Verificación y distribución

Desde PowerShell, con el SDK disponible y la cuenta de Windows que custodia el Keystore Release:

```powershell
.\gradlew.bat --offline --no-build-cache :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintRelease :app:assembleRelease
.\scripts\Sign-Release.ps1 -SdkRoot (Resolve-Path .gradle/android-sdk).Path -ApkName milo-finanzas-1.0.0-rc1.apk
```

El APK candidato se publica en `app/build/distributions/milo-finanzas-1.0.0-rc1.apk`. La firma reutiliza el certificado Release anterior. El material de firma se conserva en el almacén local excluido de Git.

- `apksigner` verificó v2 y v3 y `zipalign` verificó la alineación de 16 KiB. SHA-256 del APK `6a56d0581721ff44754bdb7797e792b76660636f01469def4f525559524517d5`. SHA-256 del certificado Release `896a5618f224e74930d794338f3932868034ff35496b1b04b85eb1afecb448d0`.
- Pasaron 30 pruebas unitarias de importes, saldos, proyecciones, estadísticas, deduplicación, cifrado y bloqueo.
- `lintRelease` y `assembleRelease` terminaron correctamente. Lint reportó 0 errores y 3 advertencias. Dos corresponden a la disponibilidad de una API posterior a 36 y otra sugiere migrar una escritura de privacidad a KTX. Se conserva la escritura que devuelve el resultado de `commit()` para detectar fallos de persistencia.
- En el emulador Android 16 pasaron la integración de Room desde los esquemas 1, 2 y 3 hasta el 4, y las regresiones de transferencias, recargas, sueldos, conciliación de pagos y mantenimiento de recurrencias.
- La actualización de la variante de pruebas sobre v0.5.1 conservó la planificación y movimientos sintéticos. Se restauró el respaldo cifrado de v0.5.0. La suite probó contraseña incorrecta, alteración del archivo, cambio de datos entre revisión y confirmación, rollback ante una referencia inválida e importe fuera de rango.
- El modo de instrumentación `audit-background` recibió y procesó una notificación del emisor sintético con la interfaz de MILO cerrada. La prueba devolvió la vinculación de la app emisora a su estado anterior.
- En el emulador se comprobó el desbloqueo de MILO con huella virtual y PIN, el enmascarado de importes y el bloqueo de la interfaz al volver desde segundo plano. También se recibió una notificación sintética con la interfaz bloqueada.
- El manifiesto fusionado conserva el listener protegido y autorizado por el usuario. Los permisos de Internet, SMS y accesibilidad están ausentes. El APK declara `minSdk 26` y `targetSdk 36`.

## Límites

Los analizadores bancarios siguen siendo experimentales. Los casos automatizados y las notificaciones del emulador son sintéticos. La instalación por fuera de Google Play sigue sujeta a la evaluación de Play Protect que aplica al acceso especial a notificaciones.

La confirmación de una notificación de pago se bloquea si coincide por completo con un pago manual ya vinculado. Dos gastos legítimos con la misma cuenta, fecha e importe requieren distinguirse mediante registro y revisión manuales.

Se revisó el trabajo en segundo plano por código y manifiesto. El listener usa una cola acotada y se activa a partir de entregas del sistema. Las alertas usan JobScheduler y no se solicita una exención de batería, un permiso de wakelock ni un servicio en primer plano. Queda pendiente medir autonomía, latencia y rendimiento sostenido en un teléfono físico.

En una muestra puntual del dashboard en el emulador, `dumpsys meminfo` informó 75.688 KiB de PSS. Es una observación de la variante de depuración que no representa un benchmark ni permite estimar la batería.

La revisión visual a 320 dp cubrió el dashboard y Planificación. «Presupuestos» apareció en una línea y la navegación siguió accesible con escala de letra del 150 %. La automatización de interfaz del emulador fue intermitente y no se obtuvo un recorrido visual completo de todos los formularios.

Las pruebas dinámicas se ejecutaron con la variante de depuración. La instalación del APK firmado quedó pendiente porque el emulador limpio separado no estableció conexión ADB. La compilación y firma Release se verificaron sobre el archivo publicado.
