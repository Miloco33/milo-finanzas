# Estadísticas locales

Abrí **Inicio → Ver estadísticas**. Elegí **Mes** o **Año** y navegá con **Anterior** y **Siguiente**. Los filtros de entidad, cuenta y categoría se combinan. El historial anual permite abrir el detalle de un mes.

## Valores registrados

- **Ingresos y gastos.** Incluyen movimientos con fecha hasta hoy. Las transferencias propias quedan fuera de ingresos, gastos, promedios, distribuciones, balances mensuales y tasas.
- **Saldo acumulado.** Suma el saldo inicial y los movimientos de cada cuenta hasta el cierre del día o mes. Una transferencia propia cambia el saldo de cada cuenta y se compensa si ambas están en la selección. El gráfico se filtra por cuenta y entidad. Cuando se aplica un filtro de categoría, el gráfico sigue mostrando el saldo completo de esas cuentas. El saldo inicial se trata como anterior a los registros, porque las cuentas no tienen una fecha de apertura contable.
- **Categorías.** Se usa el identificador del catálogo y, para movimientos antiguos, la coincidencia del texto con el nombre actual sin distinguir tildes ni mayúsculas. Se incluyen las categorías históricas escritas como texto. El gráfico de distribución agrupa las categorías menores en **Otras categorías**.
- **Promedios.** El diario divide gastos por días calendario observados, incluidos los días sin gasto. El mensual usa los meses completos observados del período seleccionado. La cobertura empieza en el primer movimiento de las cuentas elegidas. Los períodos previos se muestran sin datos.
- **Balance y tasa de ahorro.** El balance es ingresos menos gastos. La tasa estimada es balance dividido por ingresos registrados. Si no hay ingresos registrados, se muestra el motivo.

El mes en curso se compara con los primeros días del mes anterior usando la menor cantidad de días disponible en ambos. Si el anterior tiene menos días, el total del resumen actual puede abarcar más días que su cifra de comparación. Dos meses históricos se comparan completos cuando existe cobertura desde el primer día del mes anterior. La variación es la diferencia dividida por la magnitud del valor anterior. Si el valor anterior es cero se muestran ambos importes y se omite el porcentaje.

## Estimación hasta el sueldo y observaciones

La estimación usa todas las cuentas y la fecha de cobro de **Planificar**. Parte del saldo acumulado hoy e incorpora movimientos futuros registrados antes del cobro, obligaciones pendientes hasta el cobro incluido y reservas de ahorro marcadas. El sueldo esperado no se suma. Las obligaciones ya pagadas quedan fuera del compromiso. Un movimiento futuro que ya está vinculado a una obligación comprometida se descuenta una sola vez.

El ritmo habitual toma los últimos 60 días calendario como máximo. Requiere 14 días observados y gastos habituales en al menos tres fechas distintas. Los pagos vinculados a obligaciones quedan fuera de esa muestra. La estimación agrega únicamente el gasto habitual que excede los gastos habituales ya registrados entre hoy y el día anterior al cobro. Con una muestra insuficiente se muestra la proyección base de planificación. Estas cifras son proyecciones condicionadas al historial y a los datos ingresados.

Las observaciones locales se calculan con reglas matemáticas. Señalan variaciones de gasto de al menos 15 % en tramos comparables, balance negativo del filtro, gasto concentrado en una categoría que reúna al menos 50 % del total con tres o más gastos registrados y déficit según la proyección habitual. Los gráficos usan Canvas de Compose y los cálculos se ejecutan fuera del hilo de interfaz. El historial y las listas se renderizan a medida que aparecen en pantalla.

## Compilación y verificación

```powershell
.\gradlew.bat --offline testDebugUnitTest assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w ar.milo.finanzas.test/ar.milo.finanzas.FinanceIntegrationRunner
```

v0.4.0 conserva el esquema Room 3. La instrumentación conserva las pruebas de migración 1 → 3 y 2 → 3. Las pruebas nuevas cubren filtros combinados, transferencias, promedios, comparaciones parciales, historial, tasas, reservas y proyecciones con obligaciones vinculadas. El modo de instrumentación `statistics-ui` usa una instalación de emulador con datos de prueba de la Fase 3 y agrega movimientos ficticios para verificar los gráficos.

Los perfiles bancarios de la Fase 2 siguen siendo experimentales. Las pruebas usan el emisor ficticio y formatos sintéticos.

En v0.4.0 pasaron 25 pruebas unitarias y la instrumentación en Android 16. Se actualizó el APK v0.3.0 sobre la instalación existente, se comprobó que la planificación seguía disponible y que el listener recibía una notificación ficticia nueva. La prueba de interfaz recorrió los filtros combinados, el gráfico de saldo, la comparación parcial, el historial anual y un período vacío. También se verificó la navegación compacta y el acceso a la proyección a 320 dp.
