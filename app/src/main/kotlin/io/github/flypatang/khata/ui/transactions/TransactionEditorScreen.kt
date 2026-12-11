package io.github.flypatang.khata.ui.transactions

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.flypatang.khata.core.model.TxType
import io.github.flypatang.khata.ui.components.AmountField
import io.github.flypatang.khata.ui.components.ConfirmDialog
import io.github.flypatang.khata.ui.components.DateField
import io.github.flypatang.khata.ui.components.DropdownField
import io.github.flypatang.khata.ui.components.SubScreen
import io.github.flypatang.khata.ui.khataViewModel

private fun TxType.label(): String = when (this) {
    TxType.EXPENSE -> "Expense"
    TxType.INCOME -> "Income"
    TxType.TRANSFER -> "Transfer"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionEditorScreen(transactionId: Long, onDone: () -> Unit) {
    val vm = khataViewModel { c -> TransactionEditorViewModel(c, transactionId) }
    val s by vm.state.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }

    SubScreen(
        title = if (s.isNew) "New transaction" else "Edit transaction",
        onBack = onDone,
    ) { padding ->
        if (!s.loaded) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@SubScreen
        }
        val isTransfer = s.type == TxType.TRANSFER
        val amountInvalid = s.amountText.isNotBlank() && s.amountMinor == null
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val types = TxType.entries
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                types.forEachIndexed { index, type ->
                    SegmentedButton(
                        selected = s.type == type,
                        onClick = { vm.setType(type) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = types.size),
                    ) { Text(type.label()) }
                }
            }

            AmountField(
                value = s.amountText,
                onValueChange = vm::setAmount,
                label = "Amount",
                isError = amountInvalid,
            )

            DropdownField(
                label = if (isTransfer) "From account" else "Account",
                options = s.accountOptions,
                selected = s.accountOptions.firstOrNull { it.id == s.accountId },
                optionLabel = { it.name },
                onSelected = { vm.setAccount(it.id) },
            )

            if (isTransfer) {
                DropdownField(
                    label = "To account",
                    options = s.toAccountOptions,
                    selected = s.toAccountOptions.firstOrNull { it.id == s.toAccountId },
                    optionLabel = { it.name },
                    onSelected = { vm.setToAccount(it.id) },
                )
            } else {
                DropdownField(
                    label = "Category",
                    options = s.categoryOptions,
                    selected = s.categoryOptions.firstOrNull { it.id == (s.categoryId ?: 0L) },
                    optionLabel = { it.name },
                    onSelected = { vm.setCategory(it.id.takeIf { id -> id != 0L }) },
                )
            }

            DateField(label = "Date", epochDay = s.dateEpochDay, onChange = vm::setDate)

            OutlinedTextField(
                value = s.payee,
                onValueChange = vm::setPayee,
                label = { Text("Payee") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = s.note,
                onValueChange = vm::setNote,
                label = { Text("Note") },
                modifier = Modifier.fillMaxWidth(),
            )

            if (s.transferNeedsSecondAccount) {
                Text(
                    "Add a second account to record transfers",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(
                onClick = { vm.save(onDone) },
                enabled = s.canSave,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }

            if (!s.isNew) {
                TextButton(
                    onClick = { confirmDelete = true },
                    enabled = !s.saving,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Delete transaction")
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete transaction?",
            text = "This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmDelete = false
                vm.delete(onDone)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
