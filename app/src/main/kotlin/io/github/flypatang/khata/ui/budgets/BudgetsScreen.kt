package io.github.flypatang.khata.ui.budgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.ui.components.AmountField
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.formatMoney
import io.github.flypatang.khata.ui.khataViewModel
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@Composable
fun BudgetsScreen() {
    val viewModel = khataViewModel { BudgetsViewModel(it.repository, it.settingsStore) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<BudgetRow?>(null) }
    val settings = state.settings
    val monthName = state.month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Budgets", style = MaterialTheme.typography.headlineMedium)
            Text(
                monthName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.rows.isEmpty()) {
            item {
                EmptyState("No expense categories yet. Add one in Settings.")
            }
        } else {
            item { SummaryCard(state.totalBudgetedMinor, state.totalSpentMinor, state.remainingMinor, settings) }
            items(state.rows, key = { it.category.id }) { row ->
                BudgetRowCard(row, settings) { editing = row }
            }
        }
    }

    editing?.let { row ->
        BudgetEditDialog(
            row = row,
            settings = settings,
            onSave = { amount ->
                viewModel.setBudget(row.category.id, amount)
                editing = null
            },
            onRemove = {
                viewModel.setBudget(row.category.id, 0L)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun SummaryCard(
    budgetedMinor: Long,
    spentMinor: Long,
    remainingMinor: Long,
    settings: Settings,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("This month", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            MoneyLine("Budgeted", formatMoney(budgetedMinor, settings), MaterialTheme.colorScheme.onSurface)
            MoneyLine("Spent (budgeted categories)", formatMoney(spentMinor, settings), MaterialTheme.colorScheme.onSurface)
            MoneyLine(
                if (remainingMinor < 0) "Over budget" else "Remaining",
                formatMoney(abs(remainingMinor), settings),
                if (remainingMinor < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (budgetedMinor == 0L) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "No budgets set. Tap a category to set one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MoneyLine(label: String, value: String, color: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun BudgetRowCard(row: BudgetRow, settings: Settings, onClick: () -> Unit) {
    val budget = row.budget
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(row.category.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (budget == null) {
                        formatMoney(row.spentMinor, settings)
                    } else {
                        "${formatMoney(row.spentMinor, settings)} / ${formatMoney(budget.amountMinor, settings)}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (budget == null) {
                Text(
                    "No budget set",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val over = row.spentMinor > budget.amountMinor
                // Float is used only for the progress fraction, never for money.
                val progress = if (budget.amountMinor > 0) {
                    (row.spentMinor.toFloat() / budget.amountMinor.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                if (over) {
                    Text(
                        "over by ${formatMoney(row.spentMinor - budget.amountMinor, settings)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        "left ${formatMoney(budget.amountMinor - row.spentMinor, settings)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun BudgetEditDialog(
    row: BudgetRow,
    settings: Settings,
    onSave: (Long) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = row.budget?.let {
        MoneyFormat.formatMinor(it.amountMinor, settings.fractionDigits, grouping = false)
    } ?: ""
    var text by remember(row.category.id) { mutableStateOf(initial) }
    var isError by remember(row.category.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Budget for ${row.category.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AmountField(
                    value = text,
                    onValueChange = {
                        text = it
                        isError = false
                    },
                    label = "Monthly budget",
                    isError = isError,
                )
                if (isError) {
                    Text(
                        "Enter an amount greater than zero",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (row.budget != null) {
                    TextButton(onClick = onRemove, modifier = Modifier.fillMaxWidth()) {
                        Text("Remove budget")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsed = MoneyFormat.parseMinor(text, settings.fractionDigits)
                if (parsed != null && parsed > 0) {
                    onSave(parsed)
                } else {
                    isError = true
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
