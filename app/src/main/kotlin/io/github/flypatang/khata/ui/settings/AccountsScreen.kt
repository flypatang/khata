@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.flypatang.khata.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.core.report.Reports
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import io.github.flypatang.khata.ui.components.AmountField
import io.github.flypatang.khata.ui.components.ConfirmDialog
import io.github.flypatang.khata.ui.components.DropdownField
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.components.SubScreen
import io.github.flypatang.khata.ui.formatMoney
import io.github.flypatang.khata.ui.khataViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AccountRow(val account: AccountRecord, val balanceMinor: Long)

data class AccountsUiState(
    val rows: List<AccountRow> = emptyList(),
    val settings: Settings = Settings(),
)

class AccountsViewModel(
    private val repository: Repository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    val uiState: StateFlow<AccountsUiState> =
        combine(repository.accounts, repository.transactions, settingsStore.settings) { accounts, transactions, settings ->
            val balances = Reports.balances(accounts, transactions)
            AccountsUiState(
                rows = accounts.map { AccountRow(it, balances[it.id] ?: it.openingBalanceMinor) },
                settings = settings,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AccountsUiState())

    private val _saving = MutableStateFlow(false)

    /** True while a save or delete is running; further calls are ignored. */
    val saving: StateFlow<Boolean> = _saving

    fun save(account: AccountRecord) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                repository.saveAccount(account)
            } finally {
                _saving.value = false
            }
        }
    }

    /** [onResult] gets false when the account still has transactions or recurring rules. */
    fun delete(id: Long, onResult: (Boolean) -> Unit) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                onResult(repository.deleteAccount(id))
            } finally {
                _saving.value = false
            }
        }
    }
}

@Composable
fun AccountsScreen(onBack: () -> Unit) {
    val vm = khataViewModel { AccountsViewModel(it.repository, it.settingsStore) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AccountRecord?>(null) }

    SubScreen(
        title = "Accounts",
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add account")
            }
        },
    ) { padding ->
        if (state.rows.isEmpty()) {
            EmptyState(text = "No accounts yet", modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                items(state.rows, key = { it.account.id }) { row ->
                    ListItem(
                        headlineContent = { Text(row.account.name) },
                        supportingContent = {
                            Text(
                                if (row.account.archived) "${row.account.type.label()} - Archived"
                                else row.account.type.label(),
                            )
                        },
                        trailingContent = { Text(formatMoney(row.balanceMinor, state.settings)) },
                        modifier = Modifier
                            .alpha(if (row.account.archived) 0.5f else 1f)
                            .clickable {
                                editing = row.account
                                showEditor = true
                            },
                    )
                }
            }
        }
    }

    if (showEditor) {
        AccountEditor(
            existing = editing,
            settings = state.settings,
            vm = vm,
            onClose = { showEditor = false },
        )
    }
}

@Composable
private fun AccountEditor(
    existing: AccountRecord?,
    settings: Settings,
    vm: AccountsViewModel,
    onClose: () -> Unit,
) {
    val fractionDigits = settings.fractionDigits
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: AccountType.BANK) }
    var opening by remember {
        mutableStateOf(MoneyFormat.formatMinor(existing?.openingBalanceMinor ?: 0L, fractionDigits, grouping = false))
    }
    var archived by remember { mutableStateOf(existing?.archived ?: false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val saving by vm.saving.collectAsStateWithLifecycle()

    val nameOk = name.isNotBlank()
    val openingMinor = MoneyFormat.parseMinor(opening, fractionDigits)

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) "New account" else "Edit account") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    isError = !nameOk && name.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownField(
                    label = "Type",
                    options = AccountType.entries,
                    selected = type,
                    optionLabel = { it.label() },
                    onSelected = { type = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                AmountField(
                    value = opening,
                    onValueChange = { opening = it },
                    label = "Opening balance",
                    isError = openingMinor == null,
                    modifier = Modifier.fillMaxWidth(),
                    allowNegative = true,
                )
                Text(
                    "Use a minus sign for money you owe",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (existing != null) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Archived")
                        Switch(checked = archived, onCheckedChange = { archived = it })
                    }
                    TextButton(onClick = { confirmDelete = true }, enabled = !saving) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                deleteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameOk && openingMinor != null && !saving,
                onClick = {
                    openingMinor?.let { amount ->
                        vm.save(
                            AccountRecord(
                                id = existing?.id ?: 0L,
                                name = name.trim(),
                                type = type,
                                openingBalanceMinor = amount,
                                archived = archived,
                                createdAt = existing?.createdAt ?: 0L,
                            ),
                        )
                        onClose()
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text("Cancel") }
        },
    )

    if (confirmDelete && existing != null) {
        ConfirmDialog(
            title = "Delete account?",
            text = "This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmDelete = false
                if (!saving) vm.delete(existing.id) { deleted ->
                    if (deleted) {
                        onClose()
                    } else {
                        deleteError = "This account has transactions. Archive it instead."
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
