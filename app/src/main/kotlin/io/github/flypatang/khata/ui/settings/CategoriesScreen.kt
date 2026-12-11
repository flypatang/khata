@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.flypatang.khata.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import io.github.flypatang.khata.ui.components.ConfirmDialog
import io.github.flypatang.khata.ui.components.DropdownField
import io.github.flypatang.khata.ui.components.EmptyState
import io.github.flypatang.khata.ui.components.SectionHeader
import io.github.flypatang.khata.ui.components.SubScreen
import io.github.flypatang.khata.ui.khataViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CategoriesUiState(
    val categories: List<CategoryRecord> = emptyList(),
    val settings: Settings = Settings(),
)

class CategoriesViewModel(
    private val repository: Repository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    val uiState: StateFlow<CategoriesUiState> =
        combine(repository.categories, settingsStore.settings) { categories, settings ->
            CategoriesUiState(categories, settings)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CategoriesUiState())

    private val _saving = MutableStateFlow(false)

    /** True while a save or delete is running; further calls are ignored. */
    val saving: StateFlow<Boolean> = _saving

    fun save(category: CategoryRecord) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                repository.saveCategory(category)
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
                repository.deleteCategory(id)
                onDone()
            } finally {
                _saving.value = false
            }
        }
    }
}

@Composable
fun CategoriesScreen(onBack: () -> Unit) {
    val vm = khataViewModel { CategoriesViewModel(it.repository, it.settingsStore) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CategoryRecord?>(null) }

    val expense = state.categories.filter { it.kind == CategoryKind.EXPENSE }
    val income = state.categories.filter { it.kind == CategoryKind.INCOME }

    SubScreen(
        title = "Categories",
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = null; showEditor = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add category")
            }
        },
    ) { padding ->
        if (state.categories.isEmpty()) {
            EmptyState(text = "No categories yet", modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                item { SectionHeader("Expense") }
                items(expense, key = { it.id }) { category ->
                    CategoryItem(category) {
                        editing = category
                        showEditor = true
                    }
                }
                item { SectionHeader("Income") }
                items(income, key = { it.id }) { category ->
                    CategoryItem(category) {
                        editing = category
                        showEditor = true
                    }
                }
            }
        }
    }

    if (showEditor) {
        CategoryEditor(
            existing = editing,
            vm = vm,
            onClose = { showEditor = false },
        )
    }
}

@Composable
private fun CategoryItem(category: CategoryRecord, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(category.name) },
        supportingContent = if (category.archived) ({ Text("Archived") }) else null,
        leadingContent = {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(category.colorArgb)),
            )
        },
        modifier = Modifier
            .alpha(if (category.archived) 0.5f else 1f)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun CategoryEditor(
    existing: CategoryRecord?,
    vm: CategoriesViewModel,
    onClose: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var kind by remember { mutableStateOf(existing?.kind ?: CategoryKind.EXPENSE) }
    var color by remember { mutableStateOf(existing?.colorArgb ?: CategoryPalette.first()) }
    var archived by remember { mutableStateOf(existing?.archived ?: false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val saving by vm.saving.collectAsStateWithLifecycle()

    val nameOk = name.isNotBlank()

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) "New category" else "Edit category") },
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
                if (existing == null) {
                    DropdownField(
                        label = "Kind",
                        options = CategoryKind.entries,
                        selected = kind,
                        optionLabel = { it.label() },
                        onSelected = { kind = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text("Kind: ${existing.kind.label()}")
                }
                Text("Colour")
                ColorPalette(selected = color, onSelected = { color = it })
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
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameOk && !saving,
                onClick = {
                    vm.save(
                        CategoryRecord(
                            id = existing?.id ?: 0L,
                            name = name.trim(),
                            kind = kind,
                            colorArgb = color,
                            archived = archived,
                        ),
                    )
                    onClose()
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text("Cancel") }
        },
    )

    if (confirmDelete && existing != null) {
        ConfirmDialog(
            title = "Delete category?",
            text = "Transactions in this category will become uncategorised.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmDelete = false
                if (!saving) vm.delete(existing.id, onClose)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun ColorPalette(selected: Int, onSelected: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CategoryPalette.chunked(5).forEach { rowColors ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowColors.forEach { argb ->
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                width = if (argb == selected) 3.dp else 0.dp,
                                color = MaterialTheme.colorScheme.onSurface,
                                shape = CircleShape,
                            )
                            .clickable { onSelected(argb) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (argb == selected) {
                            Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}
