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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AdminViewModel(
    private val repository: AviatorRepository,
) : ViewModel() {

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _polledUsers = MutableStateFlow<List<UserProfile>>(emptyList())
    private val _polledTransactions = MutableStateFlow<List<WalletTransaction>>(emptyList())
    private val _polledRounds = MutableStateFlow<List<GameRound>>(emptyList())
    private val _polledBets = MutableStateFlow<List<BetRecord>>(emptyList())

    val gameSettings: StateFlow<GameSettings> = repository.observeGameSettings()
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing settings", error)
            emit(GameSettings())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = GameSettings(),
        )

    val allUsers: StateFlow<List<UserProfile>> = combine(
        repository.observeAllUsers().catch { error ->
            handleStreamError(error, "users")
            emit(emptyList())
        },
        _polledUsers,
    ) { streamed, polled ->
        repository.lastAdminSyncError?.let { _syncError.value = it }
        when {
            streamed.isEmpty() -> polled
            polled.isEmpty() -> streamed
            else -> {
                val map = LinkedHashMap<String, UserProfile>()
                polled.forEach { map[it.userId] = it }
                streamed.forEach { u ->
                    val existing = map[u.userId]
                    if (existing == null || u.updatedAt >= existing.updatedAt) {
                        map[u.userId] = u
                    }
                }
                map.values.sortedByDescending { it.lastActiveAt }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allTransactions: StateFlow<List<WalletTransaction>> = combine(
        repository.observeAllTransactions().catch { error ->
            handleStreamError(error, "wallet_transactions")
            emit(emptyList())
        },
        _polledTransactions,
    ) { streamed, polled ->
        repository.lastAdminSyncError?.let { _syncError.value = it }
        when {
            streamed.isEmpty() -> polled
            polled.isEmpty() -> streamed
            else -> {
                val map = LinkedHashMap<String, WalletTransaction>()
                polled.forEach { tx -> map["${tx.id}_${tx.userId}_${tx.createdAt}"] = tx }
                streamed.forEach { tx ->
                    val key = "${tx.id}_${tx.userId}_${tx.createdAt}"
                    val existing = map[key]
                    if (existing == null || tx.updatedAt >= existing.updatedAt) {
                        map[key] = tx
                    }
                }
                map.values.sortedByDescending { it.createdAt }.take(250)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allRounds: StateFlow<List<GameRound>> = combine(
        repository.observeAllRounds().catch { error ->
            handleStreamError(error, "rounds")
            emit(emptyList())
        },
        _polledRounds,
    ) { streamed, polled ->
        if (polled.size > streamed.size) polled else streamed
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allBets: StateFlow<List<BetRecord>> = combine(
        repository.observeAllBets().catch { error ->
            handleStreamError(error, "bets")
            emit(emptyList())
        },
        _polledBets,
    ) { streamed, polled ->
        if (polled.size > streamed.size) polled else streamed
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        if (repository.isCloudSyncEnabled) {
            refreshAllData(showMessage = false)
        }
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun refreshAllData(showMessage: Boolean = true) {
        if (!repository.isCloudSyncEnabled) {
            if (showMessage) _feedback.value = "Synced local admin data."
            return
        }
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val ok = refreshAllDataSilent()
                if (showMessage) {
                    _feedback.value = if (ok) {
                        "Synced latest requests, users, and bets."
                    } else {
                        _syncError.value ?: "Network slow — showing cached data. Tap refresh to retry."
                    }
                }
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    private suspend fun refreshAllDataSilent(): Boolean {
        return try {
            coroutineScope {
                val usersDef = async { repository.fetchAllUsersOnce() }
                val txsDef = async { repository.fetchAllTransactionsOnce() }
                val roundsDef = async { repository.fetchAllRoundsOnce() }
                val betsDef = async { repository.fetchAllBetsOnce() }

                val users = usersDef.await()
                val txs = txsDef.await()
                val rounds = roundsDef.await()
                val bets = betsDef.await()

                if (users != null) _polledUsers.value = users
                if (txs != null) _polledTransactions.value = txs
                if (rounds != null) _polledRounds.value = rounds
                if (bets != null) _polledBets.value = bets

                if (users != null && txs != null) {
                    _syncError.value = null
                    true
                } else {
                    _syncError.value = repository.lastAdminSyncError
                        ?: "Network slow or Firestore unreachable. Tap refresh to retry."
                    txs != null || users != null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "refreshAllDataSilent failed", e)
            _syncError.value = e.localizedMessage
            false
        }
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
                onSuccess = {
                    refreshAllData(showMessage = false)
                    "Updated ${user.displayName}'s balance."
                },
                onFailure = { it.localizedMessage ?: "Failed to update balance" },
            )
        }
    }

    fun toggleUserStatus(user: UserProfile) {
        val next = if (user.parsedStatus == AccountStatus.ACTIVE) AccountStatus.SUSPENDED else AccountStatus.ACTIVE
        viewModelScope.launch {
            val result = repository.adminToggleUserStatus(user, next)
            _feedback.value = result.fold(
                onSuccess = {
                    refreshAllData(showMessage = false)
                    "${user.displayName} is now ${next.name}."
                },
                onFailure = { it.localizedMessage ?: "Failed to update user status" },
            )
        }
    }

    fun processTransaction(tx: WalletTransaction, approve: Boolean, note: String) {
        viewModelScope.launch {
            val result = repository.adminProcessTransaction(tx, approve, note)
            _feedback.value = result.fold(
                onSuccess = {
                    refreshAllData(showMessage = false)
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
        val maxMult = maxMultText.toDoubleOrNull() ?: 250.0
        val startBal = startingBalText.toLongOrNull() ?: 0L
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
                    demoStartingBalance = startBal.coerceIn(0L, 10_000_000L),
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
