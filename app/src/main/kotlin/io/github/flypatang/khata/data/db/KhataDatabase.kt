package io.github.flypatang.khata.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.core.model.TxType

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        BudgetEntity::class,
        RecurringEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(KhataConverters::class)
abstract class KhataDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun recurringDao(): RecurringDao

    companion object {
        const val FILE_NAME = "khata.db"

        fun build(context: Context): KhataDatabase =
            Room.databaseBuilder(context.applicationContext, KhataDatabase::class.java, FILE_NAME)
                .build()
    }
}

/** Enums are stored as their names. */
class KhataConverters {
    @TypeConverter fun accountTypeToString(value: AccountType): String = value.name
    @TypeConverter fun stringToAccountType(value: String): AccountType = AccountType.valueOf(value)

    @TypeConverter fun txTypeToString(value: TxType): String = value.name
    @TypeConverter fun stringToTxType(value: String): TxType = TxType.valueOf(value)

    @TypeConverter fun categoryKindToString(value: CategoryKind): String = value.name
    @TypeConverter fun stringToCategoryKind(value: String): CategoryKind = CategoryKind.valueOf(value)

    @TypeConverter fun frequencyToString(value: Frequency): String = value.name
    @TypeConverter fun stringToFrequency(value: String): Frequency = Frequency.valueOf(value)
}
