package io.github.flypatang.khata.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.flypatang.khata.AppContainer
import io.github.flypatang.khata.KhataApp
import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.data.Settings
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun rememberContainer(): AppContainer =
    (LocalContext.current.applicationContext as KhataApp).container

/** viewModel() with a factory that hands the AppContainer to [create]. */
@Composable
inline fun <reified VM : ViewModel> khataViewModel(crossinline create: (AppContainer) -> VM): VM {
    val container = rememberContainer()
    return viewModel(factory = viewModelFactory { initializer { create(container) } })
}

/** "₹1,234.50", "-₹20.00". */
fun formatMoney(minor: Long, settings: Settings): String {
    val text = MoneyFormat.formatMinor(minor, settings.fractionDigits)
    return if (text.startsWith("-")) {
        "-${settings.currencySymbol}${text.substring(1)}"
    } else {
        "${settings.currencySymbol}$text"
    }
}

private val DATE_FORMAT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** "11 Dec 2026". */
fun formatDate(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(DATE_FORMAT)
