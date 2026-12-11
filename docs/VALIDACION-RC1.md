# Validación final de MILO FINANZAS v1.0.0-rc1

La versión de aplicación sigue en `1.0.0-rc1` (código 7). El candidato utiliza el Keystore Release de v0.5.1. Los resultados físicos y las condiciones pendientes se detallan abajo.

## Revisión de lint

| Hallazgo | Decisión |
| --- | --- |
| `UseKtx` | Se documentó y acotó la excepción a `PrivacyStore.write`. La extensión KTX devuelve `Unit` y la interfaz necesita el resultado booleano de `commit()` para avisar si no pudo guardar las opciones de privacidad. |
| `OldTargetApi` | Se mantiene `targetSdk 36` para validar el candidato existente. Subir a 37 implica revisar los cambios de comportamiento y repetir las pruebas. |
| `GradleDependency` | Se mantiene `compileSdk 36`, la plataforma instalada, y se conserva la advertencia de actualización. |

La documentación de Google Play indica API 36 como mínimo para nuevas apps y actualizaciones de Android móvil. El procedimiento de Android 17 distingue probar compatibilidad del dispositivo y cambiar el SDK objetivo. [Requisito de Google Play](https://developer.android.com/google/play/requirements/target-sdk) · [Migración a Android 17](https://developer.android.com/about/versions/17/migration)

## Validación en un teléfono físico

Usar un dispositivo autorizado por USB. La respuesta de `adb devices -l` debe identificar el teléfono como `device`. Si figura como `unauthorized`, desbloquear Android y aceptar el diálogo de depuración. Registrar el modelo, la versión de Android y el candidato probado. Si ya hay una instalación con datos personales, limitarse al inventario hasta confirmar el resguardo de un respaldo cifrado y el alcance de las pruebas. Las pruebas con restauración se hacen en una instalación de ensayo con datos sintéticos. [Documentación de ADB](https://developer.android.com/tools/adb)

```powershell
$adb = '.\.gradle\android-sdk\platform-tools\adb.exe'
& $adb devices -l
$serial = '<serie del teléfono autorizado>'
& $adb -s $serial shell getprop ro.product.model
& $adb -s $serial shell getprop ro.build.version.release
& $adb -s $serial shell getprop ro.build.version.sdk
& $adb -s $serial shell pm path ar.milo.finanzas
```

| Prueba | Criterio de aceptación |
| --- | --- |
| Instalación limpia | En un teléfono de ensayo sin MILO, instalar por el canal autorizado y abrir el APK Release. Si Android muestra un bloqueo, guardar su texto exacto y detener la instalación. |
| Actualización | Instalar v0.5.1 Release solo si el dispositivo de ensayo está limpio. Crear movimientos, un presupuesto, una obligación con pago asociado y un respaldo cifrado. Comprobar que ambas versiones tienen el mismo certificado. Actualizar con `adb -s $serial install -r <candidato>` y cotejar IDs, fechas, importes, saldos e historial. Ante una firma discrepante, detener la prueba y preservar la instalación existente. |
| Restauración | Con datos sintéticos, comprobar vista previa, cancelación y confirmación en la interfaz. Cotejar cuentas, movimientos, vencimientos y huellas. Repetir con contraseña incorrecta y copia alterada. Comprobar la reautorización de las apps vinculadas. |
| Navegación | Recorrer Inicio, Movimientos, Cuentas, Detección, Planificación, Estadísticas y Privacidad. Abrir los formularios y diálogos en dimensiones normales, pantalla compacta y letra grande. Comprobar el regreso mediante Atrás. |
| Borrado | Registrar un pago, guardar sus datos de referencia y probar por separado los tres alcances y el borrado desde la tarjeta de la programación. Reiniciar y volver a generar el calendario. Cotejar el historial financiero y los importes de las proyecciones. |
| Rendimiento | Con el mismo conjunto de datos, registrar cinco aperturas y el recorrido de navegación. Anotar tiempos de `am start -W` y capturas de `dumpsys meminfo` y `dumpsys gfxinfo` para v0.5.1 Release y el candidato. Separar arranque en frío de reaperturas. |
| Batería | Tomar lecturas iniciales y finales de `dumpsys batterystats` del paquete, sin restablecer contadores. Comparar intervalos equivalentes con el teléfono sin cargar, pantalla apagada y condiciones similares. Registrar por separado el reposo y una ventana con notificaciones autorizadas. Anotar trabajos, tiempo de CPU y eventos de activación. Un porcentaje aislado de batería no permite atribuir consumo a MILO. |

```powershell
& $adb -s $serial shell am start -W -n ar.milo.finanzas/.MainActivity
& $adb -s $serial shell dumpsys meminfo ar.milo.finanzas
& $adb -s $serial shell dumpsys gfxinfo ar.milo.finanzas
& $adb -s $serial shell dumpsys batterystats --charged ar.milo.finanzas
```

Para restaurar hay que confirmar el reemplazo de los datos de la instalación de ensayo. El procedimiento excluye el borrado o la desinstalación de una instalación con datos reales. [Diagnósticos Android](https://developer.android.com/tools/dumpsys) · [Perfil de batería](https://developer.android.com/topic/performance/power/setup-battery-historian)

Para cada arranque en frío de la instalación de ensayo, ejecutar `adb -s $serial shell am force-stop ar.milo.finanzas` antes de abrirla y medir. Para las reaperturas, conservar el proceso. Antes de comenzar la medición de batería, volver a abrir MILO y comprobar que el listener se reconectó. Las lecturas inicial y final tienen que pertenecer al mismo ciclo de contadores.

## Muestras bancarias

Por cada muestra, registrar entidad, título, texto y resultado esperado. Para un movimiento, indicar tipo, importe y moneda. Para los otros casos, indicar «revisar» o «ignorar». Para una transferencia propia, aportar ambas notificaciones si están disponibles, con el mismo identificador ficticio cuando el emisor comparta una referencia. Mantener etiquetas, puntuación, separadores y orden de líneas. Reemplazar nombres, documentos, cuentas y referencias por valores ficticios consistentes. Eliminar credenciales y códigos, incluso si vencieron.

La verificación compara el resultado real con el esperado en el analizador de la entidad y registra falsos positivos, duplicados y casos ambiguos. Incluir ejemplos de avisos legítimos que deben ignorarse, duplicados y monedas ajenas a ARS. Reproducir el texto en el simulador o en una prueba local valida el reconocimiento de ese formato. La captura de notificaciones en el teléfono se verifica por separado. Los casos y reportes se guardan sin datos identificatorios ni textos completos.

## Resultados

| Prueba | Estado |
| --- | --- |
| Lint y pruebas unitarias | `lintRelease` terminó con 0 errores y 2 advertencias de SDK. Pasaron las 30 pruebas unitarias. |
| Eliminación en el emulador Android 16 | La regresión comparó los movimientos completos antes y después de quitar un vencimiento, cortar una serie y retirar una programación desde su tarjeta. Conservó los pagos del historial, incluido el pago vinculado a un vencimiento posterior al corte. Al reabrir la base y regenerar el calendario, los vencimientos excluidos no reaparecieron. Se usaron bases de prueba separadas. |
| Restauración en el emulador Android 16 | Se restauró el respaldo cifrado de prueba de v0.5.0 en una base aislada de esquema 4. Se verificaron nueve movimientos, el vínculo de un vencimiento pagado y los valores predeterminados de las series migradas. |
| Integridad y continuidad de la firma | `apksigner` verificó los esquemas v2 y v3 de v0.5.1 y del RC1. Ambos APK tienen el certificado SHA-256 `896a5618f224e74930d794338f3932868034ff35496b1b04b85eb1afecb448d0`, el mismo paquete y códigos de versión 6 y 7, respectivamente. El RC1 conserva su archivo publicado y su SHA-256 `6a56d0581721ff44754bdb7797e792b76660636f01469def4f525559524517d5`. |
| ADB físico | 10 de diciembre de 2026. Teléfono Xiaomi 23100RN82L autorizado por ADB, Android 15 (API 35), ARM64, parche de seguridad del 1 de septiembre de 2026. |
| Instalación Release física | Antes de instalar se comprobó que el paquete no estaba registrado, incluyendo paquetes desinstalados con datos retenidos, y que no tenía APK instalado. El RC1 se instaló correctamente, abrió con el resumen vacío y su APK base coincidió byte a byte por SHA-256 con el candidato local. Las protecciones del teléfono se conservaron. |
| Actualización y restauración físicas | La instalación fue limpia. La actualización desde una versión anterior y la restauración con datos de ensayo siguen pendientes. |
| Navegación física | En pantalla de 720 × 1600 y densidad de 320 dpi se abrieron Inicio, Movimientos, Cuentas, Planificación, Presupuestos, Estadísticas, Privacidad y Detección. Se verificaron los estados iniciales vacíos, sin registrar cuentas ni movimientos. |
| Permisos físicos | `POST_NOTIFICATIONS` quedó sin conceder. El manifiesto del APK instalado declara `USE_BIOMETRIC` y `RECEIVE_BOOT_COMPLETED`, y carece de permiso de Internet. |
| Listener físico | Se abrió el panel de Android y el usuario concedió acceso temporal. MILO mostró «Servicio conectado» y se observó la conexión del sistema también con la interfaz en segundo plano. Sin aplicaciones vinculadas, la bandeja permaneció sin registros. Se revocó el acceso temporal al terminar y MILO volvió a mostrar «Acceso a notificaciones desactivado». |
| Rendimiento físico | Cinco arranques en frío del RC1 vacío en el Xiaomi, en milisegundos: 1154, 640, 864, 845 y 999. Mediana de 864 ms. En el recorrido de navegación, `gfxinfo` informó 470 fotogramas, 15 con saltos (3,19 %) y percentil 95 de 16 ms. La PSS fue de 95.400 KiB en la primera apertura, llegó a 442.573 KiB durante el recorrido automatizado y bajó a 64.488 KiB en reposo en segundo plano. Las muestras son de estados distintos y no establecen una fuga de memoria ni el rendimiento con historiales grandes. |
| Batería física | Pendiente de una medición controlada y sostenida con datos sintéticos. |
| Formatos bancarios reales | Pendientes de las muestras anonimizadas. Los analizadores siguen siendo experimentales. |

El recorrido físico no incluyó notificaciones de prueba, credenciales bancarias ni movimientos. El comportamiento del parser con notificaciones sintéticas se verificó por separado en el emulador. La revisión física no reveló un fallo funcional reproducible que requiriera cambios de código.
