package io.github.flypatang.khata.ui.transactions

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.components.MonthSwitcher
import io.github.flypatang.khata.ui.components.SectionHeader
import io.github.flypatang.khata.ui.formatDate
import io.github.flypatang.khata.ui.khataViewModel

@Composable
fun TransactionsScreen(onAddTransaction: () -> Unit, onOpenTransaction: (Long) -> Unit) {
    val vm = khataViewModel { c -> TransactionsViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            MonthSwitcher(month = state.month, onChange = vm::setMonth, modifier = Modifier.padding(top = 8.dp))
            OutlinedTextField(
                value = state.query,
                onValueChange = vm::setQuery,
                label = { Text("Search payee, note or category") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (state.groups.isEmpty()) {
                EmptyState(
                    if (state.query.isBlank()) {
                        "No transactions in this month. Tap + to add one."
                    } else {
                        "No transactions match your search."
                    },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    state.groups.forEach { (day, transactions) ->
                        item(key = "day-$day") { SectionHeader(formatDate(day)) }
                        items(transactions, key = { it.id }) { tx ->
                            TransactionRow(
                                tx = tx,
                                accounts = state.accounts,
                                categories = state.categories,
                                settings = state.settings,
                                onClick = { onOpenTransaction(tx.id) },
                            )
                        }
                    }
                }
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
