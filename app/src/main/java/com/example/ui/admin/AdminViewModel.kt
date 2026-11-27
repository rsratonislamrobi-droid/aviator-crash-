package com.example.ui.admin

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccountStatus
import com.example.data.AviatorRepository
import com.example.data.BetRecord
import com.example.data.GameRound
import com.example.data.GameSettings
import com.example.data.UserProfile
import com.example.data.WalletTransaction
import com.example.data.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminViewModel(
    private val repository: AviatorRepository,
) : ViewModel() {

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    val gameSettings: StateFlow<GameSettings> = repository.observeGameSettings()
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing settings", error)
            emit(GameSettings())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = GameSettings(),
        )

    val allUsers: StateFlow<List<UserProfile>> = repository.observeAllUsers()
        .catch { error -> handleStreamError(error, "users") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allTransactions: StateFlow<List<WalletTransaction>> = repository.observeAllTransactions()
        .catch { error -> handleStreamError(error, "wallet_transactions") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allRounds: StateFlow<List<GameRound>> = repository.observeAllRounds()
        .catch { error -> handleStreamError(error, "rounds") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allBets: StateFlow<List<BetRecord>> = repository.observeAllBets()
        .catch { error -> handleStreamError(error, "bets") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    fun clearFeedback() {
        _feedback.value = null
    }

    fun adjustUserBalance(user: UserProfile, deltaText: String, isCredit: Boolean, note: String) {
        val magnitude = deltaText.trim().toLongOrNull()
        if (magnitude == null || magnitude < 10L || magnitude > 100_000_000L) {
            _feedback.value = "Enter a valid credit/debit amount (10 - 100,000,000)."
            return
        }
        val delta = if (isCredit) magnitude else -magnitude
        viewModelScope.launch {
            val result = repository.adminAdjustUserBalance(user, delta, note)
            _feedback.value = result.fold(
                onSuccess = { "Updated ${user.displayName}'s virtual balance." },
                onFailure = { it.localizedMessage ?: "Failed to update balance" },
            )
        }
    }

    fun toggleUserStatus(user: UserProfile) {
        val next = if (user.parsedStatus == AccountStatus.ACTIVE) AccountStatus.SUSPENDED else AccountStatus.ACTIVE
        viewModelScope.launch {
            val result = repository.adminToggleUserStatus(user, next)
            _feedback.value = result.fold(
                onSuccess = { "${user.displayName} is now ${next.name}." },
                onFailure = { it.localizedMessage ?: "Failed to update user status" },
            )
        }
    }

    fun processTransaction(tx: WalletTransaction, approve: Boolean, note: String) {
        viewModelScope.launch {
            val result = repository.adminProcessTransaction(tx, approve, note)
            _feedback.value = result.fold(
                onSuccess = {
                    if (approve) "Transaction approved and balance updated." else "Transaction rejected."
                },
                onFailure = { it.localizedMessage ?: "Failed to process transaction" },
            )
        }
    }

    fun saveSettings(
        minBetText: String,
        maxBetText: String,
        houseEdgeText: String,
        maxMultText: String,
        startingBalText: String,
        bkashNumberText: String,
        nagadNumberText: String,
        maintenanceMode: Boolean,
        newAdminPassword: String,
    ) {
        val minBet = minBetText.toLongOrNull() ?: 10L
        val maxBet = maxBetText.toLongOrNull() ?: 50000L
        val edge = houseEdgeText.toDoubleOrNull() ?: 5.0
        val maxMult = maxMultText.toDoubleOrNull() ?: 100.0
        val startBal = startingBalText.toLongOrNull() ?: 10000L
        if (maxBet < minBet) {
            _feedback.value = "Max bet must be greater than or equal to Min bet."
            return
        }
        val trimmedPass = newAdminPassword.trim()
        val pinHash = if (trimmedPass.isNotEmpty()) {
            if (trimmedPass.length < 4) {
                _feedback.value = "Admin password must be at least 4 characters."
                return
            }
            sha256Hex(trimmedPass)
        } else {
            gameSettings.value.adminPinHash.ifBlank { sha256Hex("Rsm321rsm@#") }
        }

        viewModelScope.launch {
            val result = repository.adminSaveGameSettings(
                GameSettings(
                    minBet = minBet.coerceIn(10L, 100000L),
                    maxBet = maxBet.coerceIn(minBet, 10_000_000L),
                    houseEdgePercent = edge.coerceIn(1.0, 50.0),
                    maxMultiplier = maxMult.coerceIn(5.0, 10000.0),
                    demoStartingBalance = startBal.coerceIn(100L, 10_000_000L),
                    maintenanceMode = maintenanceMode,
                    adminPinHash = pinHash,
                    bkashNumber = bkashNumberText,
                    nagadNumber = nagadNumberText,
                    hourly100xCount = 0,
                )
            )
            _feedback.value = result.fold(
                onSuccess = { "Settings & bKash/Nagad numbers saved." },
                onFailure = { it.localizedMessage ?: "Failed to save settings" },
            )
        }
    }

    private fun handleStreamError(error: Throwable, table: String) {
        if (error is CancellationException) throw error
        Log.w(TAG, "Admin stream error on $table", error)
    }

    private companion object {
        const val TAG = "AdminVM"
    }
}
