package io.github.flypatang.khata.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.AppContainer
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Placeholder shown first in the category dropdown; id 0 means "no category". */
val NO_CATEGORY = CategoryRecord(id = 0, name = "None", kind = CategoryKind.EXPENSE)

/** What the user has typed. Account and category choices may still be unset here. */
data class EditorDraft(
    val loaded: Boolean,
    val type: TxType = TxType.EXPENSE,
    val amountText: String = "",
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val dateEpochDay: Long = LocalDate.now().toEpochDay(),
    val payee: String = "",
    val note: String = "",
    val error: String? = null,
)

data class EditorUiState(
    val isNew: Boolean = true,
    val loaded: Boolean = false,
    val type: TxType = TxType.EXPENSE,
    val amountText: String = "",
    val amountMinor: Long? = null,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val dateEpochDay: Long = LocalDate.now().toEpochDay(),
    val payee: String = "",
    val note: String = "",
    val error: String? = null,
    val canSave: Boolean = false,
    val accountOptions: List<AccountRecord> = emptyList(),
    val toAccountOptions: List<AccountRecord> = emptyList(),
    val categoryOptions: List<CategoryRecord> = emptyList(),
)

class TransactionEditorViewModel(
    private val container: AppContainer,
    private val transactionId: Long,
) : ViewModel() {
    private val repository = container.repository
    private val draft = MutableStateFlow(EditorDraft(loaded = transactionId == 0L))

    val state: StateFlow<EditorUiState> = combine(
        draft,
        repository.accounts,
        repository.categories,
        container.settingsStore.settings,
    ) { d, accounts, categories, settings ->
        val active = accounts.filter { !it.archived }
        val accountId = d.accountId ?: active.firstOrNull()?.id
        val accountOptions = active + accounts.filter { it.id == accountId && it.archived }

        val toAccountId = if (d.type == TxType.TRANSFER) {
            d.toAccountId ?: active.firstOrNull { it.id != accountId }?.id
        } else {
            null
        }
        val toAccountOptions = (active + accounts.filter { it.id == toAccountId && it.archived })
            .filter { it.id != accountId }

        val kind = if (d.type == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val categoryPool = categories.filter { it.kind == kind }
        val categoryId = if (d.type == TxType.TRANSFER) {
            null
        } else {
            d.categoryId?.takeIf { id -> categoryPool.any { it.id == id } }
        }
        val categoryOptions = listOf(NO_CATEGORY) + categoryPool.filter { !it.archived || it.id == categoryId }

        val amount = MoneyFormat.parseMinor(d.amountText, settings.fractionDigits)?.takeIf { it > 0 }
        val transferOk = d.type != TxType.TRANSFER ||
            (toAccountId != null && toAccountId != accountId)

        EditorUiState(
            isNew = transactionId == 0L,
            loaded = d.loaded,
            type = d.type,
            amountText = d.amountText,
            amountMinor = amount,
            accountId = accountId,
            toAccountId = toAccountId,
            categoryId = categoryId,
            dateEpochDay = d.dateEpochDay,
            payee = d.payee,
            note = d.note,
            error = d.error,
            canSave = d.loaded && amount != null && accountId != null && transferOk,
            accountOptions = accountOptions,
            toAccountOptions = toAccountOptions,
            categoryOptions = categoryOptions,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EditorUiState(isNew = transactionId == 0L))

    init {
        if (transactionId != 0L) {
            viewModelScope.launch {
                val existing = repository.getTransaction(transactionId)
                val settings: Settings = container.settingsStore.settings.first()
                draft.value = if (existing == null) {
                    EditorDraft(loaded = true, error = "This transaction no longer exists")
                } else {
                    EditorDraft(
                        loaded = true,
                        type = existing.type,
                        amountText = MoneyFormat.formatMinor(
                            existing.amountMinor, settings.fractionDigits, grouping = false,
                        ),
                        accountId = existing.accountId,
                        toAccountId = existing.toAccountId,
                        categoryId = existing.categoryId,
                        dateEpochDay = existing.dateEpochDay,
                        payee = existing.payee,
                        note = existing.note,
                    )
                }
            }
        }
    }

    fun setType(type: TxType) = draft.update { it.copy(type = type, error = null) }
    fun setAmount(text: String) = draft.update { it.copy(amountText = text, error = null) }
    fun setAccount(id: Long) = draft.update { it.copy(accountId = id, error = null) }
    fun setToAccount(id: Long) = draft.update { it.copy(toAccountId = id, error = null) }
    fun setCategory(id: Long?) = draft.update { it.copy(categoryId = id, error = null) }
    fun setDate(epochDay: Long) = draft.update { it.copy(dateEpochDay = epochDay, error = null) }
    fun setPayee(text: String) = draft.update { it.copy(payee = text, error = null) }
    fun setNote(text: String) = draft.update { it.copy(note = text, error = null) }

    /** Saves and calls [onDone]; a refused record stays on screen with its message. */
    fun save(onDone: () -> Unit) {
        val s = state.value
        val amount = s.amountMinor ?: return
        val accountId = s.accountId ?: return
        if (!s.canSave) return
        viewModelScope.launch {
            try {
                repository.saveTransaction(
                    TransactionRecord(
                        id = transactionId,
                        type = s.type,
                        amountMinor = amount,
                        accountId = accountId,
                        toAccountId = s.toAccountId,
                        categoryId = s.categoryId,
                        dateEpochDay = s.dateEpochDay,
                        payee = s.payee.trim(),
                        note = s.note.trim(),
                    ),
                )
                onDone()
            } catch (e: IllegalArgumentException) {
                draft.update { it.copy(error = e.message ?: "This transaction cannot be saved") }
            }
        }
    }

    fun delete(onDone: () -> Unit) {
        viewModelScope.launch {
            repository.deleteTransaction(transactionId)
            onDone()
        }
    }
}
