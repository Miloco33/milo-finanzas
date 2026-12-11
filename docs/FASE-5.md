# Privacidad y respaldos portátiles

Entrá en **Inicio → Privacidad**. Los controles de bloqueo, importes y capturas son independientes.

- **Bloqueo de la interfaz.** Requiere biometría fuerte o credencial del dispositivo mediante BiometricPrompt en Android 11 o superior. En Android 8 a 10 se usa la confirmación de la credencial del sistema. El plazo configurable empieza al pasar al fondo. Una apertura desde un proceso nuevo vuelve a pedir autenticación. [BiometricPrompt de Android](https://developer.android.com/reference/android/hardware/biometrics/BiometricPrompt)
- **Ocultar importes.** Enmascara los importes mostrados y los campos financieros de edición. Los gráficos de monto también se ocultan. El texto libre que escribas puede contener cifras. Las alertas de MILO usan texto genérico mientras el modo de importes ocultos o el bloqueo estén activos.
- **Bloquear capturas.** Se aplica FLAG_SECURE a la ventana. La interfaz bloqueada, la vista en segundo plano con bloqueo activo y los diálogos de respaldo reciben esa protección aunque la opción general esté desactivada.
- **Eliminar datos.** Requiere dos confirmaciones y escribir `ELIMINAR`. Android limpia los datos privados de la app y los permisos asociados. Los respaldos y CSV que guardaste en ubicaciones externas permanecen allí. [Borrado de datos de aplicaciones en Android](https://developer.android.com/reference/android/app/ActivityManager#clearApplicationUserData())

## Datos en el dispositivo

Room mantiene el esquema 3 y ahora usa SQLCipher Community. La base nueva se cifra con una clave aleatoria de 256 bits. Android Keystore protege esa clave mediante AES-GCM. La clave se guarda envuelta en el área que Android excluye de respaldo y se usa dentro del proceso, de modo que el listener y las alertas locales puedan operar con la interfaz bloqueada después del primer desbloqueo del dispositivo. El bloqueo protege el acceso visual a la app. La base cifrada protege sus archivos locales en reposo. [SQLCipher para Android](https://github.com/sqlcipher/sqlcipher-android)

Al actualizar, MILO abre la base anterior, copia los datos a una base cifrada temporal, verifica su esquema e integridad y publica el resultado mediante un cambio de nombre atómico. Después retira el archivo anterior y sus auxiliares. Un fallo anterior a la publicación conserva la base original. El borrado de archivos no garantiza sobreescritura forense en memoria flash. Android Keystore puede usar distintas implementaciones según el dispositivo. La app no exige StrongBox ni garantiza protección frente a un sistema comprometido.

Los respaldos automáticos del sistema están deshabilitados y las reglas de extracción excluyen los datos de MILO de las transferencias automáticas. [Reglas de extracción y Auto Backup](https://developer.android.com/identity/data/autobackup)

## Exportar y restaurar

1. En **Privacidad → Crear respaldo cifrado**, elegí dónde guardar el archivo `.milo` mediante el selector de Android. Usá una contraseña de al menos 12 caracteres y guardala por separado.
2. En la instalación de destino, elegí **Abrir respaldo cifrado**, seleccioná el archivo e ingresá la contraseña.
3. Revisá las cantidades de registros y aceptá el reemplazo. La restauración completa usa una sola transacción y conserva los identificadores y las huellas de deduplicación. Si hubo cambios locales entre la revisión y la confirmación, abrí el archivo otra vez. Si querés conservar los datos del destino, exportalos antes del reemplazo.
4. Volvé a autorizar las aplicaciones vinculadas en **Detección**. Las asociaciones y reglas siguen presentes, pero la autorización para leer avisos es local al dispositivo.

El formato portátil v1 usa AES-256-GCM, sal aleatoria de 16 bytes, IV aleatorio de 12 bytes y PBKDF2-HMAC-SHA256 con 600.000 iteraciones. Se autentica también el encabezado y se valida el formato, el esquema y los campos antes de escribir. Las claves de Android Keystore, la credencial del dispositivo, los permisos y los cuerpos de las notificaciones quedan fuera del archivo. El respaldo incluye entidades, cuentas, períodos, movimientos, planificación, reglas, vínculos y huellas estructuradas. El CSV mensual sigue siendo una exportación de texto sin cifrar. [Derivación de claves en OWASP](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)

El respaldo admite hasta 16 MiB de contenido y 100.000 filas. Desde v0.5.1 incluye las exclusiones recurrentes del esquema 4 y sigue admitiendo la restauración de archivos del esquema 3. Se prepara en memoria y una contraseña olvidada impide recuperar el archivo. Una interrupción o un proveedor de almacenamiento que falle puede dejar un archivo incompleto. La verificación detecta ese caso antes de modificar los datos.

## Compilar y probar

```powershell
.\gradlew.bat --offline testDebugUnitTest assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w ar.milo.finanzas.test/ar.milo.finanzas.FinanceIntegrationRunner
```

Para la compilación hace falta que SQLCipher esté en la caché local de Gradle. El modo `privacy-vault` se ejecuta sobre una actualización del emulador con los datos ficticios de la Fase 4. El emisor sintético de las pruebas sigue siendo el único usado para verificar la detección. Los analizadores bancarios permanecen experimentales.

En v0.5.0 pasaron 29 pruebas unitarias y las pruebas de integración en Android 16. La actualización desde v0.4.0 conservó la planificación y las detecciones y retiró los archivos SQLite en claro. Las pruebas comprobaron contraseñas incorrectas, archivos alterados, portabilidad con otra clave local, restauración repetida, contadores de SQLite y reversión ante referencias inválidas. En el emulador se verificaron la exportación mediante SAF, el desbloqueo con huella virtual y PIN, FLAG_SECURE, el enmascarado de importes y una detección nueva mientras la interfaz estaba bloqueada.

La prueba con el archivo exportado ejecutó el borrado doble, comprobó el retiro de la clave envuelta, desinstaló y reinstaló MILO. La instalación nueva rechazó una contraseña incorrecta, mostró la vista previa con la correcta y restauró los datos tras la confirmación. La prueba de portabilidad usó claves independientes y la prueba biométrica usó un sensor virtual de Android 16. El tiempo de derivación puede ser perceptible en equipos lentos, como se observó en el emulador.
