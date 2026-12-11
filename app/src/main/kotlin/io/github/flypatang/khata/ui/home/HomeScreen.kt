package io.github.flypatang.khata.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.components.SectionHeader
import io.github.flypatang.khata.ui.formatMoney
import io.github.flypatang.khata.ui.khataViewModel
import io.github.flypatang.khata.ui.theme.ExpenseColor
import io.github.flypatang.khata.ui.theme.IncomeColor
import io.github.flypatang.khata.ui.transactions.TransactionRow

@Composable
fun HomeScreen(onAddTransaction: () -> Unit, onOpenTransaction: (Long) -> Unit) {
    val vm = khataViewModel { c -> HomeViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings = state.settings

    LifecycleResumeEffect(Unit) {
        vm.refreshClock()
        onPauseOrDispose { }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            "Total balance",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            formatMoney(state.totalMinor, settings),
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            item { SectionHeader("This month") }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SummaryCard(
                        label = "Income",
                        amount = formatMoney(state.incomeMinor, settings),
                        color = IncomeColor,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryCard(
                        label = "Expense",
                        amount = formatMoney(state.expenseMinor, settings),
                        color = ExpenseColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item { SectionHeader("Accounts") }
            if (state.accounts.isEmpty()) {
                item { EmptyState("No accounts yet. Add one in Settings.") }
            }
            items(state.accounts, key = { "account-${it.account.id}" }) { row ->
                ListItem(
                    headlineContent = { Text(row.account.name) },
                    trailingContent = { Text(formatMoney(row.balanceMinor, settings)) },
                )
            }

            item { SectionHeader("Recent") }
            if (state.recent.isEmpty()) {
                item { EmptyState("No transactions yet. Tap + to add one.") }
            }
            items(state.recent, key = { "tx-${it.id}" }) { tx ->
                TransactionRow(
                    tx = tx,
                    accounts = state.accountsById,
                    categories = state.categoriesById,
                    settings = settings,
                    onClick = { onOpenTransaction(tx.id) },
                )
            }
        }

        FloatingActionButton(
            onClick = onAddTransaction,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add transaction")
        }
    }
}

@Composable
private fun SummaryCard(label: String, amount: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Card(modifier = modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(amount, style = MaterialTheme.typography.titleMedium, color = color)
        }
    }
}
