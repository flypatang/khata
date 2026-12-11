# Khata architecture

Khata is a personal finance manager for Android that keeps its data on the device. The only
network traffic it ever produces is the upload of an encrypted backup to a WebDAV server the user
names. There are no accounts, no analytics, no crash reporting and no Google Play services.

This document is the contract the code is written against. Signatures given here are exact.

## Modules

| Module | What it is | Depends on |
|---|---|---|
| `:core` | Pure Kotlin/JVM. Data model, money, CSV, reports, recurrence, backup format, WebDAV. Fully unit tested on the JVM. | kotlinx-serialization-json, OkHttp |
| `:app` | The Android app. Room database, settings, backup scheduling, Compose UI. | `:core`, AndroidX |
| `tools/` | Python scripts for the PC: a backup receiver and a backup decryptor. | Python 3 standard library (`cryptography` for the decryptor) |

Base package: `io.github.flypatang.khata` (app), `io.github.flypatang.khata.core` (core).

## Rules that hold everywhere

- Money is a `Long` of minor units (paise, cents). No `Double`, no `Float`, no `BigDecimal` in
  storage or arithmetic. The app has one currency, set in Settings as a symbol and a number of
  fraction digits (0, 2 or 3).
- Dates are epoch days (`LocalDate.toEpochDay()`), timestamps are epoch milliseconds.
- A transaction's `amountMinor` is always positive. Its `type` gives the direction.
- `:core` has no Android imports and does no logging of user data.
- No new dependencies beyond `gradle/libs.versions.toml`.
- Icons come from `androidx.compose.material:material-icons-core` only (not `-extended`).

## `:core`

The data model is in `core/model/Models.kt` and the backup target interface and exceptions are in
`core/backup/BackupTarget.kt`.

### `core.money`

```kotlin
object MoneyFormat {
    /** "1,234.50" -> 123450 for fractionDigits = 2. Accepts an optional leading '-' or '+',
     *  ',' and ' ' as grouping separators, '.' as the decimal separator. Returns null for anything
     *  else: empty text, letters, more fraction digits than allowed, or a value that overflows. */
    fun parseMinor(text: String, fractionDigits: Int = 2): Long?

    /** 123450 -> "1,234.50". Groups in threes when [grouping]. Negative values get a leading '-'.
     *  Long.MIN_VALUE must not crash. With fractionDigits = 0 there is no decimal point. */
    fun formatMinor(minor: Long, fractionDigits: Int = 2, grouping: Boolean = true): String
}
```

### `core.csv`

```kotlin
object Csv {
    /** RFC 4180: quoted fields, "" as an escaped quote, commas and newlines inside quotes,
     *  CRLF or LF line ends. A trailing newline does not make an empty last row. */
    fun parse(text: String): List<List<String>>
    /** Quotes a field only when it holds a comma, a quote, CR or LF. Lines end with "\n". */
    fun write(rows: List<List<String>>): String
}

data class CsvTransaction(
    val dateEpochDay: Long, val type: TxType, val amountMinor: Long,
    val account: String, val toAccount: String, val category: String,
    val payee: String, val note: String,
)
data class CsvImportResult(val rows: List<CsvTransaction>, val errors: List<String>)

object TransactionCsv {
    val HEADER = listOf("date", "type", "amount", "account", "to_account", "category", "payee", "note")
    /** One row per transaction, newest first. date is ISO (2026-12-11), type is the enum name,
     *  amount is MoneyFormat.formatMinor without grouping. Names come from the snapshot's accounts
     *  and categories; a missing reference becomes "". Fields that start with = + - @ are
     *  prefixed with a single quote (') so a spreadsheet does not run them as formulas; this
     *  applies to the account, to_account, category, payee and note columns only. */
    fun export(snapshot: Snapshot, fractionDigits: Int): String
    /** Reads what export wrote. The first row must be HEADER (case-insensitive). A bad row adds
     *  "Line N: reason" to errors and is skipped. Amount must be positive. A TRANSFER needs a
     *  to_account that differs from account. Strips the leading quote that export added. */
    fun parse(text: String, fractionDigits: Int): CsvImportResult
}
```

### `core.report`

```kotlin
data class MonthSummary(
    val incomeMinor: Long, val expenseMinor: Long,
    /** Expense totals per category id; null key = uncategorised. */
    val expenseByCategory: Map<Long?, Long>,
    val incomeByCategory: Map<Long?, Long>,
)
data class MonthTotals(val month: java.time.YearMonth, val incomeMinor: Long, val expenseMinor: Long)
data class BudgetProgress(val budget: BudgetRecord, val spentMinor: Long)

object Reports {
    /** accountId -> opening balance + income - expense - transfers out + transfers in. Every
     *  account appears, including those with no transactions. */
    fun balances(accounts: List<AccountRecord>, transactions: List<TransactionRecord>): Map<Long, Long>
    /** Transfers count as neither income nor expense. */
    fun monthSummary(transactions: List<TransactionRecord>, month: YearMonth): MonthSummary
    /** [months] entries ending at [endMonth], oldest first, with zeros for empty months. */
    fun monthlyTrend(transactions: List<TransactionRecord>, endMonth: YearMonth, months: Int): List<MonthTotals>
    fun budgetProgress(budgets: List<BudgetRecord>, transactions: List<TransactionRecord>, month: YearMonth): List<BudgetProgress>
}
```

### `core.recurring`

```kotlin
data class DueResult(val dueEpochDays: List<Long>, val nextDateEpochDay: Long, val finished: Boolean)

object Recurrence {
    /** MONTHLY and YEARLY clamp to the end of a short month (Jan 31 + 1 month = Feb 28/29).
     *  interval < 1 is treated as 1. */
    fun next(date: LocalDate, frequency: Frequency, interval: Int): LocalDate
    /** Every occurrence from rule.nextDateEpochDay up to and including [todayEpochDay] (and not
     *  after rule.endDateEpochDay), at most [limit] of them. nextDateEpochDay is the first
     *  occurrence not returned. finished is true when that is past endDateEpochDay.
     *  Monthly and yearly steps aim for rule.anchorDayOfMonth, so a rule on the 31st returns to
     *  the 31st after February. Never throws: an out-of-range rule is reported as finished. */
    fun due(rule: RecurringRecord, todayEpochDay: Long, limit: Int = 366): DueResult
}
```

### `core.backup`

Backup file format, version 1. All integers big-endian.

| Offset | Size | Field |
|---|---|---|
| 0 | 7 | Magic: ASCII `KHATA1\n` |
| 7 | 1 | Format version, `1` |
| 8 | 4 | PBKDF2 iteration count |
| 12 | 16 | Salt |
| 28 | 12 | AES-GCM nonce |
| 40 | rest | AES-256-GCM ciphertext followed by the 16-byte tag |

Key: PBKDF2-HMAC-SHA256(passphrase as UTF-8, salt, iterations) -> 32 bytes. The 40 header bytes are
the GCM additional authenticated data. Plaintext: gzip of the UTF-8 JSON of a `Snapshot`.
Only JCA classes (`javax.crypto`, `java.security`) are used so the same code runs on Android.

```kotlin
object BackupCrypto {
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 100_000      // decrypt refuses less: guards against a downgraded header
    const val MAX_ITERATIONS = 10_000_000   // decrypt refuses more: guards against a DoS header
    fun encrypt(plaintext: ByteArray, passphrase: CharArray,
                iterations: Int = DEFAULT_ITERATIONS, random: SecureRandom = SecureRandom()): ByteArray
    /** @throws BackupFormatException bad magic, version, length or iteration count
     *  @throws WrongPassphraseException the GCM tag does not verify */
    fun decrypt(blob: ByteArray, passphrase: CharArray): ByteArray
}

object BackupCodec {
    const val EXTENSION = ".khata"
    const val MAX_BACKUP_BYTES = 128L * 1024 * 1024   // downloads and picked files larger than this are refused
    /** JSON with ignoreUnknownKeys = true and encodeDefaults = true. */
    fun encode(snapshot: Snapshot, passphrase: CharArray, iterations: Int = BackupCrypto.DEFAULT_ITERATIONS): ByteArray
    /** @throws BackupFormatException also when the JSON is malformed, the gunzipped size exceeds
     *  256 MiB, or snapshot.schemaVersion > Snapshot.CURRENT_SCHEMA_VERSION */
    fun decode(blob: ByteArray, passphrase: CharArray): Snapshot
    /** "khata-20261211-193000.khata", in UTC, so names sort by time. */
    fun fileName(epochMillis: Long): String
    /** True only for exactly the shape fileName produces, with a real calendar date and time. */
    fun isBackupFileName(name: String): Boolean
}

object Retention {
    /** The backup files to delete so that only the [keep] newest remain. Names that are not
     *  backup file names are never returned. keep < 1 is treated as 1. */
    /** When [nowMillis] is given, names dated more than 24 h after it are ignored: never deleted
     *  and not counted, so a future-dated file cannot push real backups out. */
    fun selectForDeletion(names: List<String>, keep: Int, nowMillis: Long? = null): List<String>
}

data class BackupOutcome(val fileName: String, val sizeBytes: Int, val deleted: List<String>)

object BackupRunner {
    /** prepare, upload, confirm the name is in list() and (when the target reports one) that the
     *  stored size matches, then delete what Retention selects.
     *  A failed delete of an old file does not fail the backup.
     *  @throws BackupTargetException if the upload cannot be confirmed */
    fun run(target: BackupTarget, snapshot: Snapshot, passphrase: CharArray,
            keep: Int, nowMillis: Long, iterations: Int = BackupCrypto.DEFAULT_ITERATIONS): BackupOutcome
}

object WebDavUrlPolicy {
    /** null when the URL is acceptable, otherwise a message for the user. https is always fine.
     *  http is accepted only when [allowInsecureLan] and the host is "localhost" or an IPv4
     *  literal in 10/8, 172.16/12, 192.168/16 or 127/8 (no leading zeros: libc reads those as
     *  octal). Anything else (other schemes, no host,
     *  embedded user:password@) is refused. */
    fun validate(url: String, allowInsecureLan: Boolean): String?
}

/** [baseUrl] is the folder that holds the backups; a trailing slash is added if missing.
 *  Sends HTTP Basic credentials preemptively. Never follows a redirect to another host and never
 *  sends credentials after an https -> http redirect (configure the client it is given:
 *  followSslRedirects(false), and a new client built from the given one). */
class WebDavTarget(client: OkHttpClient, baseUrl: String, username: String, password: String,
                   allowInsecureLan: Boolean = false) : BackupTarget   // validates baseUrl with WebDavUrlPolicy
```

`WebDavTarget` details:

- `prepare()`: `PROPFIND` (Depth: 0) on the folder. 207/200 means it exists. On 404, `MKCOL` each
  missing path segment from the server root down; 201 is success and 405 means it already exists.
  401/403 raise `BackupTargetException("Sign-in was refused (HTTP 401) ...")`.
- `list()`: `PROPFIND` with `Depth: 1` and a body asking for `resourcetype`. Parse the 207 XML with
  a namespace-aware `DocumentBuilderFactory` with DOCTYPE declarations disallowed and external
  entities off (wrap each `setFeature` in try/catch: Android's parser does not know every
  feature). For each `{DAV:}href`: resolve against the folder URL, URL-decode the last path
  segment, skip the folder itself and sub-collections.
- `upload()`: `PUT` to `<name>.part`, then `MOVE` with `Destination:` and `Overwrite: T` to the
  final name, so a dropped connection never leaves a truncated file under a backup name. If MOVE
  answers 405 or 501, fall back to a direct `PUT` and delete the `.part` file.
- `download()`: `GET`. `delete()`: `DELETE`; 404 is success. `sizeOf()`: `PROPFIND` Depth 0 for
  `getcontentlength`.
- Response bodies are read with a cap (4 MiB for listings, `MAX_BACKUP_BYTES` for downloads).
- Only direct children of the folder are listed.
- File names are percent-encoded as a single path segment. Any name containing `/`, `\` or equal to
  `.` or `..` is refused with `BackupTargetException`.
- Every non-success status becomes a `BackupTargetException` with the method, the status code and
  no response body. `IOException` is wrapped. The password never appears in a message.

## `:app`

Package layout under `io.github.flypatang.khata`:

```
KhataApp.kt            Application; builds AppContainer; implements Configuration.Provider is NOT needed
MainActivity.kt        FragmentActivity; FLAG_SECURE; app lock gate; hosts the Compose UI
AppContainer.kt        manual dependency injection: database, Repository, SettingsStore, SecretStore, BackupManager
data/db/               Room: Entities.kt, Daos.kt, KhataDatabase.kt, Mappers.kt
data/Repository.kt
data/SettingsStore.kt  DataStore preferences
data/SecretStore.kt    Android Keystore AES-GCM wrapped secrets
backup/                SafFolderTarget.kt, BackupManager.kt, BackupWorker.kt, BackupScheduler.kt
ui/                    theme/, components/, one package per screen, AppNav.kt
```

### Database

Room entities `AccountEntity`, `CategoryEntity`, `TransactionEntity`, `BudgetEntity`,
`RecurringEntity` in tables `accounts`, `categories`, `transactions`, `budgets`, `recurring`.
Each has the same fields as its record in `core.model`, with `@PrimaryKey(autoGenerate = true) val id: Long = 0`.
Enums are stored as their names through `@TypeConverter`s. `transactions` has indices on
`dateEpochDay`, `accountId`, `categoryId`. `budgets.categoryId` has a unique index. No foreign
keys: the repository keeps references consistent, and restore inserts in any order.
`Mappers.kt` has `fun XEntity.toRecord(): XRecord` and `fun XRecord.toEntity(): XEntity` for all five.
Database file name: `khata.db`. Version 1, `exportSchema = true`.

### Repository

```kotlin
class Repository(private val db: KhataDatabase) {
    val accounts: Flow<List<AccountRecord>>            // ordered by archived, name
    val categories: Flow<List<CategoryRecord>>         // ordered by archived, kind, name
    val transactions: Flow<List<TransactionRecord>>    // ordered by dateEpochDay desc, id desc
    val budgets: Flow<List<BudgetRecord>>
    val recurring: Flow<List<RecurringRecord>>

    suspend fun getTransaction(id: Long): TransactionRecord?
    /** id == 0 inserts, otherwise updates. Returns the row id. Sets createdAt/updatedAt. */
    suspend fun saveAccount(a: AccountRecord): Long
    suspend fun saveCategory(c: CategoryRecord): Long
    suspend fun saveTransaction(t: TransactionRecord): Long
    suspend fun saveRecurring(r: RecurringRecord): Long
    /** amountMinor <= 0 removes the category's budget. */
    suspend fun setBudget(categoryId: Long, amountMinor: Long)
    suspend fun deleteTransaction(id: Long)
    suspend fun deleteRecurring(id: Long)
    /** Refuses (returns false) when transactions or recurring rules still use the account. */
    suspend fun deleteAccount(id: Long): Boolean
    /** Clears categoryId on the transactions and recurring rules that used it, removes its budget. */
    suspend fun deleteCategory(id: Long)

    /** Inserts the default categories and a "Cash" account when the database is empty. */
    suspend fun seedIfEmpty()
    /** Turns due recurring rules into transactions (core Recurrence.due). Returns how many were made. */
    suspend fun materialiseRecurring(todayEpochDay: Long): Int
    suspend fun exportSnapshot(appVersion: String): Snapshot
    /** In one database transaction: delete everything, insert the snapshot keeping its ids. */
    suspend fun restoreSnapshot(snapshot: Snapshot)
    /** Appends rows, creating accounts and categories that do not exist by (case-insensitive) name. Returns rows added. */
    suspend fun importCsv(rows: List<CsvTransaction>): Int
}
```

### Settings and secrets

```kotlin
data class Settings(
    val currencySymbol: String = "₹",
    val fractionDigits: Int = 2,
    val appLock: Boolean = false,
    val backupEnabled: Boolean = false,
    val backupIntervalHours: Int = 24,        // 24 or 168
    val backupKeep: Int = 14,
    val folderUri: String = "",               // SAF tree URI; "" = folder target off
    val webDavUrl: String = "",               // "" = WebDAV target off
    val webDavUser: String = "",
    val allowInsecureLan: Boolean = false,
    val lastBackupAt: Long = 0,
    val lastBackupMessage: String = "",
    val lastBackupOk: Boolean = true,
)
class SettingsStore(context: Context) {
    val settings: Flow<Settings>
    suspend fun update(transform: (Settings) -> Settings)
}
/** Values are AES-256-GCM encrypted with a key that lives in the Android Keystore
 *  (alias "khata_secrets", not exportable) and stored in the private SharedPreferences file
 *  "khata_secrets". A value that fails to decrypt reads as null. */
class SecretStore(context: Context) {
    fun get(name: String): String?
    fun put(name: String, value: String?)   // null removes
    companion object { const val BACKUP_PASSPHRASE = "backup_passphrase"; const val WEBDAV_PASSWORD = "webdav_password" }
}
```

The backup passphrase has to be on the device for unattended backups. It is held only in
Keystore-wrapped form and is never written to a backup, a log or the database.

### Backups in the app

```kotlin
/** A SAF document tree as a BackupTarget (androidx.documentfile). MIME type application/octet-stream. */
class SafFolderTarget(context: Context, treeUri: Uri) : BackupTarget

/** retriable: a destination failed while being talked to, as opposed to a configuration problem. */
data class BackupReport(val ok: Boolean, val message: String, val retriable: Boolean = false)

class BackupManager(context: Context, repository: Repository, settingsStore: SettingsStore, secretStore: SecretStore) {
    /** The targets switched on in settings, each with a label ("Folder", "WebDAV"). The WebDAV
     *  URL is checked with WebDavUrlPolicy first. */
    suspend fun targets(): List<Pair<String, BackupTarget>>
    /** Materialises recurring transactions, exports one snapshot and sends it to every target
     *  with BackupRunner. Records lastBackupAt / lastBackupOk / lastBackupMessage. Never throws. */
    suspend fun backupNow(): BackupReport
    suspend fun listBackups(target: BackupTarget): List<String>   // newest first, backup names only
    /** Downloads, decrypts with [passphrase] and replaces the database. Throws on failure. */
    suspend fun restore(target: BackupTarget, name: String, passphrase: CharArray)
    /** Restores from a single file the user picked with the system file picker. */
    suspend fun restoreFromUri(uri: Uri, passphrase: CharArray)
}
```

`BackupWorker` is a `CoroutineWorker` that calls `backupNow()` and returns `Result.success()` when
it worked, `Result.retry()` for a retriable failure (at most 3 attempts) and `Result.failure()`
otherwise. `BackupScheduler.apply(context,
settings)` enqueues it as unique periodic work `"khata-backup"` with `ExistingPeriodicWorkPolicy.UPDATE`
every `backupIntervalHours`, requiring a connected network only when a WebDAV URL is set, and
cancels the work when backups are off. It is called on app start and whenever backup settings change.

All blocking I/O (`BackupTarget` calls, PBKDF2) runs on `Dispatchers.IO`.

### UI

Material 3, Jetpack Compose, light and dark themes, dynamic colour off (a fixed palette built
around a deep green, `#1B5E4B`). Single activity, Navigation Compose. One `ViewModel` per
screen, created with a `viewModelFactory` that reads the `AppContainer` from the `KhataApp`.
State is exposed as `StateFlow` and collected with `collectAsStateWithLifecycle`.

Bottom bar destinations: **Home**, **Transactions**, **Budgets**, **Reports**, **Settings**.

- Home: total balance, balance per account, this month's income and expense, the last 10
  transactions, a floating button to add a transaction.
- Transactions: list grouped by day, month switcher, text search over payee/note/category.
  Tapping a row opens the editor.
- Transaction editor (`tx/{id}`, id 0 = new): type (expense/income/transfer), amount, account,
  destination account for a transfer, category, date picker, payee, note, delete.
- Budgets: this month's spend against each budget with a progress bar; set or clear a budget per
  expense category.
- Reports: month switcher; expenses by category as horizontal bars with share; six-month
  income-versus-expense bar chart drawn on a Canvas.
- Settings: currency; accounts (add, rename, archive, delete); categories (same); recurring
  transactions (add, edit, delete); backup (see below); CSV export and import through the system
  file picker; app lock toggle; an About block stating the privacy properties.
- Backup settings: passphrase (set/change, entered twice), periodic on/off, daily or weekly,
  how many to keep, "Folder on this device" (system folder picker, persisted permission),
  WebDAV (URL, user, password, "allow http on my own network"), a "mailbox.org" button that
  fills in `https://dav.mailbox.org/servlet/webdav.infostore/`, "Test connection", "Back up now",
  last backup status, "Restore" (pick a target, pick a backup, type the passphrase, confirm that
  current data will be replaced).

App lock: when on, `MainActivity` shows a lock screen in place of the app content and a `BiometricPrompt`
(`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`) on cold start and after the app has been in the
background for more than 60 seconds. `FLAG_SECURE` is always set, so the app does not appear in
screenshots or the recent-apps thumbnail.

## `tools/`

- `khata_pc_server.py`: a WebDAV-subset server for one folder (PROPFIND, MKCOL, PUT, GET,
  DELETE, MOVE) with HTTP Basic auth, for a PC on the home network. Standard library only.
- `khata_decrypt.py`: turns a `.khata` file into JSON on the PC. Needs the `cryptography` package.

## UI contracts

These are the seams between separately written parts of the app. Signatures are exact.

```kotlin
// AppContainer.kt
class AppContainer(context: Context) {
    val database: KhataDatabase; val repository: Repository; val settingsStore: SettingsStore
    val secretStore: SecretStore; val backupManager: BackupManager
}
// KhataApp.kt
class KhataApp : Application() {
    val container: AppContainer   // by lazy
    // onCreate: on an application CoroutineScope(SupervisorJob() + Dispatchers.IO):
    //   repository.seedIfEmpty(); repository.materialiseRecurring(today); BackupScheduler.apply(this, settings.first())
}

// ui/Common.kt
@Composable fun rememberContainer(): AppContainer
/** viewModel() with a factory that hands the AppContainer to [create]. */
@Composable inline fun <reified VM : ViewModel> khataViewModel(crossinline create: (AppContainer) -> VM): VM
/** "₹1,234.50", "-₹20.00". */
fun formatMoney(minor: Long, settings: Settings): String
fun formatDate(epochDay: Long): String          // "11 Dec 2026"

// ui/theme/Theme.kt
@Composable fun KhataTheme(content: @Composable () -> Unit)
val IncomeColor: Color   // readable green in both themes
val ExpenseColor: Color  // readable red in both themes

// ui/components/Components.kt
@Composable fun MonthSwitcher(month: YearMonth, onChange: (YearMonth) -> Unit, modifier: Modifier = Modifier)
@Composable fun AmountField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, isError: Boolean = false)
@Composable fun <T> DropdownField(label: String, options: List<T>, selected: T?, optionLabel: (T) -> String, onSelected: (T) -> Unit, modifier: Modifier = Modifier)
@Composable fun DateField(label: String, epochDay: Long, onChange: (Long) -> Unit, modifier: Modifier = Modifier)
@Composable fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit)
@Composable fun SectionHeader(text: String, modifier: Modifier = Modifier)
@Composable fun EmptyState(text: String, modifier: Modifier = Modifier)
/** A Scaffold with a top bar holding [title] and a back arrow, for the screens below Settings. */
@Composable fun SubScreen(title: String, onBack: () -> Unit, floatingActionButton: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit)

// Screens. The five bottom-bar screens are drawn inside AppNav's Scaffold and must NOT add their
// own Scaffold or top bar; they take a Modifier-free signature and fill the space they are given.
// ui/home/HomeScreen.kt
@Composable fun HomeScreen(onAddTransaction: () -> Unit, onOpenTransaction: (Long) -> Unit)
// ui/transactions/TransactionsScreen.kt, ui/transactions/TransactionEditorScreen.kt
@Composable fun TransactionsScreen(onAddTransaction: () -> Unit, onOpenTransaction: (Long) -> Unit)
@Composable fun TransactionEditorScreen(transactionId: Long, onDone: () -> Unit)   // uses SubScreen
// ui/budgets/BudgetsScreen.kt
@Composable fun BudgetsScreen()
// ui/reports/ReportsScreen.kt
@Composable fun ReportsScreen()
// ui/settings/*.kt
@Composable fun SettingsScreen(onOpen: (String) -> Unit)   // routes: "settings/accounts", "settings/categories", "settings/recurring", "settings/backup"
@Composable fun AccountsScreen(onBack: () -> Unit)         // these three use SubScreen
@Composable fun CategoriesScreen(onBack: () -> Unit)
@Composable fun RecurringScreen(onBack: () -> Unit)
// ui/backup/BackupScreen.kt
@Composable fun BackupScreen(onBack: () -> Unit)           // uses SubScreen
// ui/AppNav.kt
@Composable fun AppNav()   // NavHost + bottom bar; routes "home", "transactions", "budgets", "reports", "settings", "tx/{id}", and the four settings routes
```
