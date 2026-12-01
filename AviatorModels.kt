package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Locale

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AccountStatus {
    ACTIVE,
    SUSPENDED;

    companion object {
        fun fromRaw(raw: String?): AccountStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class BetOutcome {
    WON,
    LOST;

    companion object {
        fun fromRaw(raw: String?): BetOutcome =
            entries.firstOrNull { it.name == raw } ?: LOST
    }
}

enum class WalletTxType {
    DEPOSIT,
    WITHDRAWAL,
    ADMIN_CREDIT,
    ADMIN_DEBIT;

    companion object {
        fun fromRaw(raw: String?): WalletTxType =
            entries.firstOrNull { it.name == raw } ?: DEPOSIT
    }
}

enum class WalletTxStatus {
    PENDING,
    APPROVED,
    REJECTED;

    companion object {
        fun fromRaw(raw: String?): WalletTxStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

@Entity(
    tableName = "users",
    indices = [Index(value = ["phoneNumber"], unique = true)],
)
data class UserProfile(
    @PrimaryKey val userId: String,
    val displayName: String,
    val phoneNumber: String,
    val passwordHash: String,
    val virtualBalance: Long = 0L,
    val totalBetsCount: Long = 0L,
    val totalWinsCount: Long = 0L,
    val totalWagered: Long = 0L,
    val totalWon: Long = 0L,
    val accountStatus: String = AccountStatus.ACTIVE.name,
    val lastActiveAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val parsedStatus: AccountStatus get() = AccountStatus.fromRaw(accountStatus)
    val netProfit: Long get() = totalWon - totalWagered
    val winRatePercent: Double
        get() = if (totalBetsCount > 0L) (totalWinsCount.toDouble() / totalBetsCount.toDouble()) * 100.0 else 0.0
}

@Entity(tableName = "bets")
data class BetRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val userId: String,
    val roundNumber: Long,
    val slotIndex: Long,
    val betAmount: Long,
    val autoBet: Boolean,
    val autoCashoutTarget: Double,
    val cashoutMultiplier: Double,
    val crashMultiplier: Double,
    val payoutAmount: Long,
    val netProfit: Long,
    val outcome: String,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val parsedOutcome: BetOutcome get() = BetOutcome.fromRaw(outcome)
    val houseProfit: Long get() = betAmount - payoutAmount
}

@Entity(tableName = "rounds")
data class GameRound(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val createdByUserId: String,
    val roundNumber: Long,
    val crashMultiplier: Double,
    val serverSeedHash: String,
    val totalPlayers: Long,
    val totalBetVolume: Long,
    val totalPayoutVolume: Long,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val houseProfit: Long get() = totalBetVolume - totalPayoutVolume
    val houseProfitPercent: Double
        get() = if (totalBetVolume > 0L) (houseProfit.toDouble() / totalBetVolume.toDouble()) * 100.0 else 0.0
}

@Entity(tableName = "wallet_transactions")
data class WalletTransaction(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val userId: String,
    val userName: String,
    val type: String,
    val amount: Long,
    val method: String,
    val accountNumber: String = "",
    val transactionId: String = "",
    val referenceNote: String,
    val status: String,
    val adminNote: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val parsedType: WalletTxType get() = WalletTxType.fromRaw(type)
    val parsedStatus: WalletTxStatus get() = WalletTxStatus.fromRaw(status)
}

@Entity(tableName = "game_settings")
data class GameSettings(
    @PrimaryKey val id: String = "config",
    val minBet: Long = 10L,
    val maxBet: Long = 50000L,
    val houseEdgePercent: Double = 5.0,
    val maxMultiplier: Double = 250.0,
    val demoStartingBalance: Long = 0L,
    val maintenanceMode: Boolean = false,
    val adminPinHash: String = sha256Hex("Rsm321rsm@#"),
    val bkashNumber: String = "01700000000",
    val nagadNumber: String = "01800000000",
    val hourly100xCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val playerPayoutPercent: Double
        get() = (100.0 - houseEdgePercent).coerceIn(50.0, 99.0)
}

data class HouseLedgerTotals(
    val totalWagered: Long = 0L,
    val totalWon: Long = 0L,
) {
    val houseProfit: Long get() = totalWagered - totalWon
}

data class LiveArenaState(
    val roundNumber: Long = 1L,
    val phase: String = "WAITING",
    val phaseStartedAtMs: Long = System.currentTimeMillis(),
    val targetCrashMultiplier: Double = 2.00,
    val actualCrashMultiplier: Double = 0.0,
    val serverSeedHash: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

data class LiveBetRecord(
    val id: String = "",
    val roundNumber: Long = 1L,
    val userId: String = "",
    val playerName: String = "",
    val slotIndex: Int = 1,
    val betAmount: Long = 0L,
    val autoCashoutTarget: Double = 999.0,
    val cashedOutAt: Double? = null,
    val payoutAmount: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)

fun sha256Hex(input: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

fun normalizePhoneNumber(raw: String): String {
    return raw.trim().filter { it.isDigit() || it == '+' }
}

fun isValidSixDigitPin(raw: String): Boolean {
    return raw.length == 6 && raw.all { it.isDigit() }
}

fun formatCredits(amount: Long): String {
    val formatter = NumberFormat.getNumberInstance(Locale.US)
    return "৳${formatter.format(amount)}"
}

fun formatSignedCredits(amount: Long): String {
    val formatter = NumberFormat.getNumberInstance(Locale.US)
    return if (amount >= 0) "+৳${formatter.format(amount)}" else "-৳${formatter.format(-amount)}"
}

fun formatMultiplier(multiplier: Double): String {
    return String.format(Locale.US, "%.2fx", multiplier)
}
