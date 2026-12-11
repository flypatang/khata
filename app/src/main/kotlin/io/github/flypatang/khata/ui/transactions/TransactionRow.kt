package io.github.flypatang.khata.ui.transactions

import androidx.compose.foundation.clickable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.ui.formatDate
import io.github.flypatang.khata.ui.formatMoney
import io.github.flypatang.khata.ui.theme.ExpenseColor
import io.github.flypatang.khata.ui.theme.IncomeColor

/** "Transfer: Cash → Bank" for transfers, otherwise the category name. */
fun transactionTitle(
    tx: TransactionRecord,
    accounts: Map<Long, AccountRecord>,
    categories: Map<Long, CategoryRecord>,
): String = when (tx.type) {
    TxType.TRANSFER -> {
        val from = accounts[tx.accountId]?.name ?: "?"
        val to = tx.toAccountId?.let { accounts[it]?.name } ?: "?"
        "Transfer: $from → $to"
    }
    else -> tx.categoryId?.let { categories[it]?.name } ?: "Uncategorised"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionRow(
    tx: TransactionRecord,
    accounts: Map<Long, AccountRecord>,
    categories: Map<Long, CategoryRecord>,
    settings: Settings,
    onClick: () -> Unit,
) {
    val supporting = listOf(formatDate(tx.dateEpochDay), tx.payee, tx.note)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    val (amountText, amountColor) = when (tx.type) {
        TxType.INCOME -> "+${formatMoney(tx.amountMinor, settings)}" to IncomeColor
        TxType.EXPENSE -> "-${formatMoney(tx.amountMinor, settings)}" to ExpenseColor
        TxType.TRANSFER -> formatMoney(tx.amountMinor, settings) to MaterialTheme.colorScheme.onSurface
    }
    ListItem(
        headlineContent = { Text(transactionTitle(tx, accounts, categories)) },
        supportingContent = { Text(supporting) },
        trailingContent = {
            Text(text = amountText, style = MaterialTheme.typography.titleSmall, color = amountColor)
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
