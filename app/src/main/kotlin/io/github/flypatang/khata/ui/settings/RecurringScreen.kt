@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.flypatang.khata.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.core.model.RecurringRecord
import io.github.flypatang.khata.core.model.TxType
import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import io.github.flypatang.khata.ui.components.AmountField
import io.github.flypatang.khata.ui.components.ConfirmDialog
import io.github.flypatang.khata.ui.components.DateField
import io.github.flypatang.khata.ui.components.DropdownField
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.components.SubScreen
import io.github.flypatang.khata.ui.formatDate
import io.github.flypatang.khata.ui.formatMoney
import io.github.flypatang.khata.ui.khataViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class RecurringUiState(
    val rules: List<RecurringRecord> = emptyList(),
    val accounts: List<AccountRecord> = emptyList(),
    val categories: List<CategoryRecord> = emptyList(),
    val settings: Settings = Settings(),
)

class RecurringViewModel(
    private val repository: Repository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    val uiState: StateFlow<RecurringUiState> =
        combine(repository.recurring, repository.accounts, repository.categories, settingsStore.settings) {
                rules, accounts, categories, settings ->
            RecurringUiState(rules, accounts, categories, settings)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RecurringUiState())

    private val _saving = MutableStateFlow(false)

    /** True while a save or delete is running; further calls are ignored. */
    val saving: StateFlow<Boolean> = _saving

    /** [onResult] gets null on success, otherwise the message to show in the form. */
    fun save(rule: RecurringRecord, onResult: (String?) -> Unit) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                repository.saveRecurring(rule)
                repository.materialiseRecurring(LocalDate.now().toEpochDay())
                onResult(null)
            } catch (e: IllegalArgumentException) {
                onResult(e.message ?: "Check the form and try again.")
            } finally {
                _saving.value = false
            }
        }
    }

    fun delete(id: Long, onDone: () -> Unit) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                repository.deleteRecurring(id)
                onDone()
            } finally {
                _saving.value = false
            }
        }
    }
}

/** Stands for "no category" in the category dropdown. Real categories have ids above 0. */
private val NoCategory = CategoryRecord(id = 0L, name = "None", kind = CategoryKind.EXPENSE)

private fun TxType.categoryKind(): CategoryKind? = when (this) {
    TxType.EXPENSE -> CategoryKind.EXPENSE
    TxType.INCOME -> CategoryKind.INCOME
    TxType.TRANSFER -> null
}

@Composable
fun RecurringScreen(onBack: () -> Unit) {
    val vm = khataViewModel { RecurringViewModel(it.repository, it.settingsStore) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RecurringRecord?>(null) }

    SubScreen(
        title = "Recurring transactions",
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add recurring transaction")
            }
        },
    ) { padding ->
        if (state.rules.isEmpty()) {
            EmptyState(text = "No recurring transactions yet", modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                items(state.rules, key = { it.id }) { rule ->
                    RuleItem(rule, state) {
                        editing = rule
                        showEditor = true
                    }
                }
            }
        }
    }

    if (showEditor) {
        RecurringEditor(
            existing = editing,
            state = state,
            vm = vm,
            onClose = { showEditor = false },
        )
    }
}

@Composable
private fun RuleItem(rule: RecurringRecord, state: RecurringUiState, onClick: () -> Unit) {
    val accountName = state.accounts.firstOrNull { it.id == rule.accountId }?.name ?: "Unknown account"
    val toName = rule.toAccountId?.let { id -> state.accounts.firstOrNull { it.id == id }?.name }
    val categoryName = rule.categoryId?.let { id -> state.categories.firstOrNull { it.id == id }?.name }
    val title = rule.payee.ifBlank { if (rule.type == TxType.TRANSFER) "Transfer" else categoryName ?: rule.type.label() }
    val endText = rule.endDateEpochDay?.let { " · until ${formatDate(it)}" }.orEmpty()
    val accountsLine = if (rule.type == TxType.TRANSFER) {
        "$accountName to ${toName ?: "unknown account"}"
    } else {
        listOfNotNull(accountName, categoryName).joinToString(" · ")
    }

    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text("${scheduleText(rule.frequency, rule.interval)} · next ${formatDate(rule.nextDateEpochDay)}$endText")
                Text(accountsLine)
            }
        },
        trailingContent = { Text(formatMoney(rule.amountMinor, state.settings)) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun RecurringEditor(
    existing: RecurringRecord?,
    state: RecurringUiState,
    vm: RecurringViewModel,
    onClose: () -> Unit,
) {
    val fractionDigits = state.settings.fractionDigits
    val activeAccounts = state.accounts.filter { !it.archived || it.id == existing?.accountId || it.id == existing?.toAccountId }
    val activeCategories = state.categories.filter { !it.archived || it.id == existing?.categoryId }

    var type by remember { mutableStateOf(existing?.type ?: TxType.EXPENSE) }
    var amount by remember {
        mutableStateOf(
            existing?.let { MoneyFormat.formatMinor(it.amountMinor, fractionDigits, grouping = false) }.orEmpty(),
        )
    }
    var accountId by remember { mutableStateOf(existing?.accountId ?: activeAccounts.firstOrNull()?.id) }
    var toAccountId by remember {
        mutableStateOf(existing?.toAccountId ?: activeAccounts.firstOrNull { it.id != accountId }?.id)
    }
    var categoryId by remember { mutableStateOf(existing?.categoryId) }
    var payee by remember { mutableStateOf(existing?.payee.orEmpty()) }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }
    var frequency by remember { mutableStateOf(existing?.frequency ?: Frequency.MONTHLY) }
    var interval by remember { mutableStateOf((existing?.interval ?: 1).toString()) }
    var nextDate by remember { mutableStateOf(existing?.nextDateEpochDay ?: LocalDate.now().toEpochDay()) }
    var hasEnd by remember { mutableStateOf(existing?.endDateEpochDay != null) }
    var endDate by remember { mutableStateOf(existing?.endDateEpochDay ?: nextDate) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val saving by vm.saving.collectAsStateWithLifecycle()

    val amountMinor = MoneyFormat.parseMinor(amount, fractionDigits)
    val intervalValue = interval.toIntOrNull()?.takeIf { it in 1..365 }
    val selectedCategory = categoryId?.let { id -> state.categories.firstOrNull { it.id == id } }
    val categoryKind = type.categoryKind()
    val categoryOptions = listOf(NoCategory) + activeCategories.filter { it.kind == categoryKind }

    ModalBottomSheet(onDismissRequest = onClose) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (existing == null) "New recurring transaction" else "Edit recurring transaction",
                style = MaterialTheme.typography.headlineSmall,
            )

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                TxType.entries.forEachIndexed { index, t ->
                    SegmentedButton(
                        selected = type == t,
                        onClick = {
                            type = t
                            if (t == TxType.TRANSFER) {
                                categoryId = null
                            } else if (selectedCategory != null && selectedCategory.kind != t.categoryKind()) {
                                categoryId = null
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = TxType.entries.size),
                    ) {
                        Text(t.label())
                    }
                }
            }

            AmountField(
                value = amount,
                onValueChange = { amount = it },
                label = "Amount",
                isError = amountMinor == null,
                modifier = Modifier.fillMaxWidth(),
            )

            DropdownField(
                label = if (type == TxType.TRANSFER) "From account" else "Account",
                options = activeAccounts,
                selected = activeAccounts.firstOrNull { it.id == accountId },
                optionLabel = { it.name },
                onSelected = { accountId = it.id },
                modifier = Modifier.fillMaxWidth(),
            )

            if (type == TxType.TRANSFER) {
                DropdownField(
                    label = "To account",
                    options = activeAccounts,
                    selected = activeAccounts.firstOrNull { it.id == toAccountId },
                    optionLabel = { it.name },
                    onSelected = { toAccountId = it.id },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                DropdownField(
                    label = "Category",
                    options = categoryOptions,
                    selected = selectedCategory ?: NoCategory,
                    optionLabel = { it.name },
                    onSelected = { categoryId = if (it.id == 0L) null else it.id },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(
                value = payee,
                onValueChange = { payee = it },
                label = { Text("Payee") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note") },
                modifier = Modifier.fillMaxWidth(),
            )

            DropdownField(
                label = "Frequency",
                options = Frequency.entries,
                selected = frequency,
                optionLabel = { it.label() },
                onSelected = { frequency = it },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = interval,
                onValueChange = { interval = it.filter(Char::isDigit).take(3) },
                label = { Text("Every (1 to 365)") },
                singleLine = true,
                isError = intervalValue == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            DateField(
                label = "Next date",
                epochDay = nextDate,
                onChange = { nextDate = it },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { hasEnd = !hasEnd },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = hasEnd, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text("Has end date")
            }
            if (hasEnd) {
                DateField(
                    label = "End date",
                    epochDay = endDate,
                    onChange = { endDate = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }, enabled = !saving) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Cancel") }
                TextButton(
                    enabled = !saving,
                    onClick = {
                        val accountKey = accountId
                        val amountValue = amountMinor
                        val every = intervalValue
                        when {
                            amountValue == null || amountValue <= 0L ->
                                error = "Enter an amount above zero."
                            accountKey == null ->
                                error = "Choose an account."
                            type == TxType.TRANSFER && toAccountId == null ->
                                error = "Choose a destination account."
                            every == null ->
                                error = "Interval must be a whole number from 1 to 365."
                            hasEnd && endDate < nextDate ->
                                error = "The end date must be on or after the next date."
                            else -> {
                                error = null
                                vm.save(
                                    RecurringRecord(
                                        id = existing?.id ?: 0L,
                                        type = type,
                                        amountMinor = amountValue,
                                        accountId = accountKey,
                                        toAccountId = if (type == TxType.TRANSFER) toAccountId else null,
                                        categoryId = if (type == TxType.TRANSFER) null else categoryId,
                                        payee = payee.trim(),
                                        note = note.trim(),
                                        frequency = frequency,
                                        interval = every,
                                        nextDateEpochDay = nextDate,
                                        endDateEpochDay = if (hasEnd) endDate else null,
                                    ),
                                ) { message ->
                                    if (message == null) onClose() else error = message
                                }
                            }
                        }
                    },
                ) { Text("Save") }
            }
        }
    }

    if (confirmDelete && existing != null) {
        ConfirmDialog(
            title = "Delete recurring transaction?",
            text = "Transactions it already created are kept.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmDelete = false
                if (!vm.saving.value) vm.delete(existing.id, onClose)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
