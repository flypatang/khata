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
import kotlin.coroutines.cancellation.CancellationException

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
    /** Set while a save or delete is in flight; cleared only if it fails. */
    val saving: Boolean = false,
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
    val saving: Boolean = false,
    val canSave: Boolean = false,
    /** A transfer needs two non-archived accounts; shown as a hint when there are fewer. */
    val transferNeedsSecondAccount: Boolean = false,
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

        // A To account that is missing or equal to the From account falls back to the first other account,
        // so the dropdown never shows blank while holding a stale id.
        val toAccountId = if (d.type == TxType.TRANSFER) {
            d.toAccountId
                ?.takeIf { id -> id != accountId && accounts.any { it.id == id } }
                ?: active.firstOrNull { it.id != accountId }?.id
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
            saving = d.saving,
            transferNeedsSecondAccount = d.type == TxType.TRANSFER && active.size < 2,
            canSave = d.loaded && !d.saving && amount != null && accountId != null && transferOk,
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
    fun setAccount(id: Long) = draft.update {
        // Picking the From account that is already the To account clears To; state then picks the first other one.
        it.copy(
            accountId = id,
            toAccountId = it.toAccountId.takeIf { to -> to != id },
            error = null,
        )
    }
    fun setToAccount(id: Long) = draft.update { it.copy(toAccountId = id, error = null) }
    fun setCategory(id: Long?) = draft.update { it.copy(categoryId = id, error = null) }
    fun setDate(epochDay: Long) = draft.update { it.copy(dateEpochDay = epochDay, error = null) }
    fun setPayee(text: String) = draft.update { it.copy(payee = text, error = null) }
    fun setNote(text: String) = draft.update { it.copy(note = text, error = null) }

    /** Saves and calls [onDone]; a refused record stays on screen with its message. */
    fun save(onDone: () -> Unit) {
        // Checked against the draft, which updates synchronously, so a second tap before the UI recomposes is ignored.
        if (draft.value.saving) return
        val s = state.value
        val amount = s.amountMinor ?: return
        val accountId = s.accountId ?: return
        if (!s.canSave) return
        draft.update { it.copy(saving = true, error = null) }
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
            } catch (e: IllegalArgumentException) {
                // A refused record stays on screen with its message; only this path re-enables the form.
                draft.update {
                    it.copy(saving = false, error = e.message ?: "This transaction cannot be saved")
                }
                return@launch
            }
            onDone()
        }
    }

    fun delete(onDone: () -> Unit) {
        if (draft.value.saving) return
        draft.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                repository.deleteTransaction(transactionId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                draft.update { it.copy(saving = false, error = "This transaction could not be deleted") }
                return@launch
            }
            onDone()
        }
    }
}
