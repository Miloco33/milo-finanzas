# Auditoría de seguridad y distribución de MILO FINANZAS

9 de diciembre de 2026 · v0.5.1 · `ar.milo.finanzas`

## Permisos y componentes

| Declaración en el manifiesto Release | Uso |
| --- | --- |
| `POST_NOTIFICATIONS` | Alertas locales autorizadas en Android 13 o posterior. |
| `RECEIVE_BOOT_COMPLETED` | JobScheduler lo requiere para conservar el trabajo periódico de alertas tras un reinicio. |
| `USE_BIOMETRIC` | Bloqueo de la interfaz mediante las APIs de Android. |
| `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Permiso de firma propio del paquete incorporado por AndroidX para receptores dinámicos privados. |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Protege el enlace al servicio. Android controla el acceso especial en Ajustes. |
| `BIND_JOB_SERVICE` | Protege el enlace al servicio de alertas persistentes. |
| `DUMP` | Protege el receptor exportado de AndroidX ProfileInstaller. MILO no solicita este permiso. |

La única interfaz pública de MILO es la actividad de inicio. El proveedor de AndroidX Startup y el servicio de invalidación de Room son privados. La visibilidad de paquetes se limita a la consulta de actividades de inicio. El APK carece de permisos de Internet, SMS, Accesibilidad, ubicación y almacenamiento amplio, así como de `QUERY_ALL_PACKAGES` y `REQUEST_INSTALL_PACKAGES`. Se configuró el manifiesto para eliminar `INTERNET` si una dependencia lo incorpora durante la fusión y se deshabilitó el tráfico en claro.

## Acceso a notificaciones y datos

El servicio se declara con `exported=false` y con el permiso de enlace indicado en la referencia de Android. Requiere una autorización explícita del sistema y la vinculación local de cada aplicación. Antes de leer título y cuerpo comprueba el perfil, la vinculación, la fecha de autorización y la huella del certificado de la aplicación emisora. El texto pasa por filtros de longitud y contenido sensible. La cola en memoria está limitada a 64 entregas. Se persisten movimientos, datos de revisión acotados y huellas de deduplicación. Los errores del procesamiento no registran cuerpos de notificaciones. El filtro de credenciales es heurístico y los formatos bancarios experimentales siguen pendientes de validación con muestras reales. [Referencia del listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

En el código de producción y el grafo de dependencias no se identificaron clientes HTTP, servicios de telemetría ni destinos de transmisión financiera. La base Room usa SQLCipher y una clave protegida por Android Keystore. Los respaldos del sistema están deshabilitados. La exportación de CSV y de respaldos cifrados es explícita mediante el selector del sistema. El usuario puede elegir un proveedor de almacenamiento en la nube desde ese selector, que maneja el destino por su cuenta. El CSV puede contener importes en texto claro.

## Dependencias y alcance

El grafo incluye AndroidX Compose, Activity, Lifecycle, Room y DataStore, Kotlin y coroutines, y SQLCipher para Android 4.17.0. JUnit se usa en pruebas y KSP en compilación. SQLCipher 4.17.0 incorpora SQLite 3.53.3. El proveedor publicó correcciones de bajo riesgo en 4.19.0 para los parámetros `hexkey` y `sqlcipher_export`. MILO abre su base por una ruta interna con clave binaria y realiza sus respaldos mediante una exportación propia de tablas. La revisión de avisos públicos y de estas rutas no certifica todas las dependencias ni sustituye una revisión sistemática de vulnerabilidades. [Notas de SQLCipher](https://github.com/sqlcipher/sqlcipher/releases/tag/v4.19.0)

Okio 3.4.0 incluye la corrección de CVE-2023-3635. El aviso CVE-2026-53914 corresponde al plugin de Gradle de Kotlin y a la caché de compilación. La biblioteca estándar dentro del APK es un artefacto distinto. La compilación local usó el modo offline y el proyecto no activa la caché de compilación. [Aviso de Okio](https://github.com/advisories/GHSA-w33c-445m-f8w7) · [Aviso del plugin de Kotlin](https://github.com/advisories/GHSA-r937-wjx7-w2jp)

## Bloqueo de Play Protect

Google identifica el acceso a notificaciones como motivo de bloqueo al instalar desde navegadores, aplicaciones de mensajería o gestores de archivos en mercados donde aplica esa protección. También distingue entre solicitud de análisis de una app desconocida y clasificación como potencialmente dañina. Confirmar qué ocurrió en el teléfono requiere el mensaje exacto, el origen de instalación y la versión de Android. Una firma de distribución válida permite verificar el origen y la integridad del archivo, pero Google hace su propia evaluación. Si la clasificación parece incorrecta, corresponde solicitar revisión por el canal oficial. [Guía y apelación de Play Protect](https://developers.google.com/android/play-protect/warning-dev-guidance)

Una instalación previa firmada con la clave de depuración tampoco se puede actualizar directamente con este certificado Release. Si existen datos, primero exportá un respaldo cifrado desde esa instalación y comprobá que lo conservás antes de cualquier desinstalación. El APK mantiene el identificador de aplicación. [Firma y actualización de apps en Android](https://developer.android.com/studio/publish/app-signing)

## Generación y custodia

En PowerShell de Windows con el perfil de la cuenta cargado y `JAVA_HOME` apuntando al JDK, ejecutá lo siguiente desde la raíz del proyecto. `-Initialize` solo corresponde al primer APK de una nueva identidad de firma. Para futuras firmas se reutiliza la clave ya creada.

```powershell
.\gradlew.bat --offline --no-build-cache :app:assembleRelease
.\scripts\Sign-Release.ps1 -SdkRoot (Resolve-Path .gradle/android-sdk).Path
```

El script alinea el APK, firma mediante `apksigner`, verifica la firma y publica el resultado junto con su SHA-256 en la salida del comando. El contenedor PKCS#12 está bajo `.gradle/milo-signing/`, con acceso restringido a la cuenta de Windows que lo generó y SYSTEM. La contraseña aleatoria se protege con DPAPI y solo se usa temporalmente en el entorno del proceso de firma. El material está excluido por `.gitignore` y no se incluye en el APK. Este directorio debe conservarse fuera de las limpiezas de caché. Para recuperar la capacidad de firmar en otra máquina hace falta una copia custodiada del PKCS#12 y disponer de su contraseña mediante un proceso seguro. El archivo DPAPI depende del perfil de Windows.

## Resultados del APK

- Archivo generado en `app/build/distributions/milo-finanzas-release.apk`.
- `apksigner verify --verbose --print-certs -Werr` verificó las firmas v2 y v3 con un solo certificado RSA de 3072 bits.
- SHA-256 del APK `417fb8ad60d97d26257e31e27266c446207f6b967cdb0e9c0dc132cbc7bc9338`.
- SHA-256 del certificado `896a5618f224e74930d794338f3932868034ff35496b1b04b85eb1afecb448d0`.
- AAPT confirmó `minSdk 26` (Android 8), `targetSdk 36` y `compileSdk 36` (Android 16). Se empaquetaron bibliotecas para arm64-v8a, armeabi-v7a, x86 y x86_64. `zipalign` verificó la alineación del APK para páginas de 16 KiB y los segmentos ELF de carga de las 12 bibliotecas cumplen ese mínimo de alineación.
- Gradle reportó 29 pruebas unitarias sin fallos y completó `lintVitalRelease`. La revisión de transmisión se basó en el manifiesto, código y dependencias, sin captura de tráfico en un dispositivo físico.
- La instalación de esta firma en un emulador limpio no pudo verificarse porque ADB mantuvo ese emulador desconectado. El diagnóstico de Play Protect en el teléfono queda pendiente del aviso exacto. No se modificaron las protecciones del dispositivo.
