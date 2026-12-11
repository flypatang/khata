package io.github.flypatang.khata.ui.reports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.flypatang.khata.core.report.MonthTotals
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.components.MonthSwitcher
import io.github.flypatang.khata.ui.formatMoney
import io.github.flypatang.khata.ui.khataViewModel
import io.github.flypatang.khata.ui.theme.ExpenseColor
import io.github.flypatang.khata.ui.theme.IncomeColor
import java.time.format.TextStyle
import java.util.Locale

private val GreyCategory = Color(0xFF9E9E9E)

@Composable
fun ReportsScreen() {
    val viewModel = khataViewModel { ReportsViewModel(it.repository, it.settingsStore) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val summary = state.summary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MonthSwitcher(month = state.month, onChange = viewModel::selectMonth)

        SectionCard("Summary") {
            val income = summary?.incomeMinor ?: 0L
            val expense = summary?.expenseMinor ?: 0L
            val net = income - expense
            AmountLine("Income", formatMoney(income, settings), IncomeColor)
            AmountLine("Expense", formatMoney(expense, settings), ExpenseColor)
            AmountLine(
                "Net",
                formatMoney(net, settings),
                if (net >= 0) IncomeColor else ExpenseColor,
            )
        }

        SectionCard("Spending by category") {
            if (state.spendRows.isEmpty()) {
                EmptyState("No spending this month")
            } else {
                state.spendRows.forEach { row ->
                    val color = if (row.colorArgb == 0) GreyCategory else Color(row.colorArgb)
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            row.name,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            formatMoney(row.amountMinor, settings),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "  ${row.percent}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(row.barFraction)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(4.dp))
                                .background(color),
                        )
                    }
                }
            }
        }

        SectionCard("Last 6 months") {
            TrendChart(state.trend)
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                state.trend.forEach { month ->
                    Text(
                        month.month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LegendDot(IncomeColor)
                Text("Income", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(16.dp))
                LegendDot(ExpenseColor)
                Text("Expense", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun AmountLine(label: String, value: String, color: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun LegendDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color),
    )
    Spacer(Modifier.width(4.dp))
}

/**
 * Pairs of adjacent bars per month: income then expense, scaled to the largest value.
 * Geometry is in pixels, so Float is used here for drawing only.
 */
@Composable
private fun TrendChart(trend: List<MonthTotals>) {
    val maxValue = trend.maxOfOrNull { maxOf(it.incomeMinor, it.expenseMinor) } ?: 0L
    Canvas(modifier = Modifier.fillMaxWidth().height(180.dp)) {
        if (trend.isEmpty()) return@Canvas
        val slot = size.width / trend.size
        val barWidth = slot * 0.3f
        val baseline = 1.dp.toPx()
        drawLine(
            color = Color.Gray.copy(alpha = 0.5f),
            start = Offset(0f, size.height),
            end = Offset(size.width, size.height),
            strokeWidth = baseline,
        )
        if (maxValue <= 0L) return@Canvas
        trend.forEachIndexed { index, month ->
            val left = index * slot
            drawBar(month.incomeMinor, maxValue, left + slot * 0.18f, barWidth, IncomeColor)
            drawBar(month.expenseMinor, maxValue, left + slot * 0.52f, barWidth, ExpenseColor)
        }
    }
}

private fun DrawScope.drawBar(
    value: Long,
    maxValue: Long,
    x: Float,
    width: Float,
    color: Color,
) {
    if (value <= 0L) return
    val height = size.height * (value.toFloat() / maxValue.toFloat())
    drawRect(
        color = color,
        topLeft = Offset(x, size.height - height),
        size = Size(width, height),
    )
}
