package ar.milo.finanzas.statistics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ar.milo.finanzas.argentina
import ar.milo.finanzas.ars
import ar.milo.finanzas.privacy.LocalHideAmounts
import java.time.format.DateTimeFormatter

private val incomeColor = Color(0xFF187052)
private val expenseColor = Color(0xFFBA5847)
private val chartDate = DateTimeFormatter.ofPattern("dd/MM", argentina)

@Composable
internal fun FlowChart(points: List<FlowPoint>) {
    if (LocalHideAmounts.current) {
        Text("Gráfico oculto por privacidad.")
        return
    }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val peak = points.maxOfOrNull { maxOf(it.flow.income, it.flow.expenses) }?.coerceAtLeast(1) ?: 1L
    val description = points.joinToString(". ") {
        "${it.start.format(chartDate)}: ingresos ${ars(it.flow.income)}, gastos ${ars(it.flow.expenses)}"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("● Ingresos", color = incomeColor, style = MaterialTheme.typography.labelMedium)
            Text("● Gastos", color = expenseColor, style = MaterialTheme.typography.labelMedium)
        }
        Canvas(Modifier.fillMaxWidth().height(145.dp).semantics { contentDescription = description }) {
            for (step in 0..3) {
                val y = size.height * step / 3f
                drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            val group = size.width / points.size.coerceAtLeast(1)
            val bar = (group * 0.28f).coerceAtMost(26.dp.toPx())
            points.forEachIndexed { index, point ->
                val center = (index + 0.5f) * group
                val incomes = size.height * (point.flow.income.toDouble() / peak).toFloat()
                val expenses = size.height * (point.flow.expenses.toDouble() / peak).toFloat()
                if (incomes > 0f) drawRoundRect(incomeColor,
                    Offset(center - bar - 1.dp.toPx(), size.height - incomes), Size(bar, incomes), CornerRadius(3.dp.toPx()))
                if (expenses > 0f) drawRoundRect(expenseColor,
                    Offset(center + 1.dp.toPx(), size.height - expenses), Size(bar, expenses), CornerRadius(3.dp.toPx()))
            }
        }
        ChartEndpoints(points.firstOrNull()?.start?.format(chartDate), points.lastOrNull()?.start?.format(chartDate))
        Text("Escala · ${ars(0)} a ${ars(peak)}", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun BalanceChart(points: List<BalancePoint>) {
    if (LocalHideAmounts.current) {
        Text("Gráfico oculto por privacidad.")
        return
    }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val line = MaterialTheme.colorScheme.primary
    val low = points.minOf { it.cents }.toDouble()
    val high = points.maxOf { it.cents }.toDouble()
    val description = "Evolución del saldo: " + points.joinToString(". ") { "${it.day.format(chartDate)} ${ars(it.cents)}" }
    val first = points.first().day.toEpochDay()
    val duration = (points.last().day.toEpochDay() - first).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = description }) {
            val inset = 4.dp.toPx()
            val height = (size.height - 2 * inset).coerceAtLeast(0f)
            val width = (size.width - 2 * inset).coerceAtLeast(0f)
            fun ordinate(amount: Double): Float =
                if (high == low) size.height / 2 else inset + height * ((high - amount) / (high - low)).toFloat()
            for (step in 0..3) {
                val y = inset + height * step / 3f
                drawLine(grid, Offset(inset, y), Offset(inset + width, y), 1.dp.toPx())
            }
            if (low < 0 && high > 0) {
                val zero = ordinate(0.0)
                drawLine(grid, Offset(inset, zero), Offset(inset + width, zero), 2.dp.toPx())
            }
            val path = Path()
            points.forEachIndexed { index, item ->
                val x = inset + width * ((item.day.toEpochDay() - first).toDouble() / duration).toFloat()
                val y = ordinate(item.cents.toDouble())
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, line, style = Stroke(width = 2.5.dp.toPx()))
            drawCircle(line, 3.dp.toPx(), Offset(inset + width, ordinate(points.last().cents.toDouble())))
        }
        ChartEndpoints(points.first().day.format(chartDate), points.last().day.format(chartDate))
        Text("Cierre · ${ars(points.last().cents)}", style = MaterialTheme.typography.labelLarge)
        if (low != high) Text("Rango · ${ars(low.toLong())} a ${ars(high.toLong())}",
            style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ChartEndpoints(first: String?, last: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(first.orEmpty(), style = MaterialTheme.typography.labelSmall)
        if (first != last) Text(last.orEmpty(), style = MaterialTheme.typography.labelSmall)
    }
}
