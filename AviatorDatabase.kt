package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface AviatorDao {

    @Query("SELECT * FROM users WHERE userId = :userId LIMIT 1")
    fun observeUserById(userId: String): Flow<UserProfile?>

    @Query("SELECT * FROM users WHERE userId = :userId LIMIT 1")
    suspend fun getUserById(userId: String): UserProfile?

    @Query("SELECT * FROM users WHERE phoneNumber = :phoneNumber LIMIT 1")
    suspend fun getUserByPhone(phoneNumber: String): UserProfile?

    @Query("SELECT * FROM users ORDER BY lastActiveAt DESC")
    fun observeAllUsers(): Flow<List<UserProfile>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUser(user: UserProfile)

    @Update
    suspend fun updateUser(user: UserProfile)

    @Query("SELECT * FROM bets WHERE userId = :userId ORDER BY createdAt DESC LIMIT 200")
    fun observeUserBets(userId: String): Flow<List<BetRecord>>

    @Query("SELECT * FROM bets ORDER BY createdAt DESC LIMIT 200")
    fun observeAllBets(): Flow<List<BetRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBet(bet: BetRecord)

    @Query("SELECT * FROM rounds WHERE createdByUserId = :userId ORDER BY createdAt DESC LIMIT 100")
    fun observeUserRounds(userId: String): Flow<List<GameRound>>

    @Query("SELECT * FROM rounds ORDER BY createdAt DESC LIMIT 120")
    fun observeAllRounds(): Flow<List<GameRound>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRound(round: GameRound)

    @Query("SELECT * FROM wallet_transactions WHERE userId = :userId ORDER BY createdAt DESC LIMIT 200")
    fun observeUserTransactions(userId: String): Flow<List<WalletTransaction>>

    @Query("SELECT * FROM wallet_transactions ORDER BY createdAt DESC LIMIT 200")
    fun observeAllTransactions(): Flow<List<WalletTransaction>>

    @Query("SELECT * FROM wallet_transactions WHERE id = :txId LIMIT 1")
    suspend fun getTransactionById(txId: Long): WalletTransaction?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(tx: WalletTransaction)

    @Update
    suspend fun updateTransaction(tx: WalletTransaction)

    @Query("SELECT * FROM game_settings WHERE id = 'config' LIMIT 1")
    fun observeGameSettings(): Flow<GameSettings?>

    @Query("SELECT * FROM game_settings WHERE id = 'config' LIMIT 1")
    suspend fun getGameSettings(): GameSettings?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGameSettings(settings: GameSettings)

    @Query("SELECT COALESCE(SUM(totalWagered), 0) AS totalWagered, COALESCE(SUM(totalWon), 0) AS totalWon FROM users")
    fun observeHouseLedger(): Flow<HouseLedgerTotals>

    @Transaction
    suspend fun adjustUserBalanceAtomic(
        targetUserId: String,
        delta: Long,
        note: String,
        txId: Long = 0L,
    ): Boolean {
        val user = getUserById(targetUserId) ?: return false
        val newBalance = (user.virtualBalance + delta).coerceIn(0L, 1_000_000_000L)
        val actualDelta = newBalance - user.virtualBalance
        val now = System.currentTimeMillis()
        updateUser(
            user.copy(
                virtualBalance = newBalance,
                updatedAt = now,
            )
        )
        val txType = if (delta >= 0) WalletTxType.ADMIN_CREDIT else WalletTxType.ADMIN_DEBIT
        insertTransaction(
            WalletTransaction(
                id = txId,
                userId = user.userId,
                userName = user.displayName,
                type = txType.name,
                amount = kotlin.math.abs(actualDelta).coerceAtLeast(10L),
                method = "Admin Adjustment",
                referenceNote = note.trim().ifBlank { "Admin balance update" }.take(200),
                status = WalletTxStatus.APPROVED.name,
                adminNote = "Processed by Admin",
                createdAt = now,
                updatedAt = now,
            )
        )
        return true
    }

    @Transaction
    suspend fun processWalletTransactionAtomic(
        txId: Long,
        approve: Boolean,
        adminNote: String,
    ): String? {
        val tx = getTransactionById(txId) ?: return "Transaction not found"
        if (tx.parsedStatus != WalletTxStatus.PENDING) {
            return "Transaction is already processed"
        }
        val now = System.currentTimeMillis()
        if (approve) {
            val user = getUserById(tx.userId) ?: return "User account not found"
            val delta = when (tx.parsedType) {
                WalletTxType.DEPOSIT -> tx.amount
                WalletTxType.WITHDRAWAL -> -tx.amount
                else -> 0L
            }
            val nextBalance = user.virtualBalance + delta
            if (nextBalance < 0L) {
                return "Insufficient user balance for withdrawal approval"
            }
            updateUser(
                user.copy(
                    virtualBalance = nextBalance.coerceAtMost(1_000_000_000L),
                    updatedAt = now,
                )
            )
            updateTransaction(
                tx.copy(
                    status = WalletTxStatus.APPROVED.name,
                    adminNote = adminNote.trim().ifBlank { "Approved by Admin" }.take(200),
                    updatedAt = now,
                )
            )
        } else {
            updateTransaction(
                tx.copy(
                    status = WalletTxStatus.REJECTED.name,
                    adminNote = adminNote.trim().ifBlank { "Rejected by Admin" }.take(200),
                    updatedAt = now,
                )
            )
        }
        return null
    }
}

@Database(
    entities = [
        UserProfile::class,
        BetRecord::class,
        GameRound::class,
        WalletTransaction::class,
        GameSettings::class,
    ],
    version = 9,
    exportSchema = false,
)
abstract class AviatorDatabase : RoomDatabase() {
    abstract fun aviatorDao(): AviatorDao

    companion object {
        @Volatile
        private var INSTANCE: AviatorDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_settings ADD COLUMN bkashNumber TEXT NOT NULL DEFAULT '01700000000'")
                db.execSQL("ALTER TABLE game_settings ADD COLUMN nagadNumber TEXT NOT NULL DEFAULT '01800000000'")
                db.execSQL("ALTER TABLE wallet_transactions ADD COLUMN accountNumber TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE wallet_transactions ADD COLUMN transactionId TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_settings ADD COLUMN hourly100xCount INTEGER NOT NULL DEFAULT 4")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val stmt = db.compileStatement("UPDATE game_settings SET adminPinHash = ? WHERE id = 'config'")
                stmt.bindString(1, sha256Hex("Rsm321rsm@#"))
                stmt.executeUpdateDelete()
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE game_settings SET houseEdgePercent = 5.0, hourly100xCount = 0 WHERE id = 'config'")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE game_settings SET maintenanceMode = 0 WHERE id = 'config'")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE game_settings SET demoStartingBalance = 0, maintenanceMode = 0 WHERE id = 'config'")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE game_settings SET demoStartingBalance = 0, maintenanceMode = 0 WHERE id = 'config'")
            }
        }

        fun getInstance(context: Context): AviatorDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AviatorDatabase::class.java,
                    "aviator_crash_demo.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                    )
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
