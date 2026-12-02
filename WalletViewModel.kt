package com.example.ui.wallet

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AviatorRepository
import com.example.data.GameSettings
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.WalletTransaction
import com.example.data.WalletTxType
import com.example.data.normalizePhoneNumber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class WalletViewModel(
    private val repository: AviatorRepository,
    private val currentUserId: String,
) : ViewModel() {

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing user profile", error)
            emit(UiState.Error(error.message ?: "Failed to load wallet balance"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading,
        )

    val transactionsState: StateFlow<UiState<List<WalletTransaction>>> =
        repository.observeUserTransactions(currentUserId)
            .map<List<WalletTransaction>, UiState<List<WalletTransaction>>> { UiState.Success(it) }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Error observing transactions", error)
                emit(UiState.Error(error.message ?: "Failed to load transactions"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading,
            )

    val settingsState: StateFlow<GameSettings> = repository.observeGameSettings()
        .catch { error ->
            if (error is CancellationException) throw error
            emit(GameSettings())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = GameSettings(),
        )

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    fun refreshWallet(showToastOnSuccess: Boolean = false) {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val res = repository.refreshUserAndTransactions(currentUserId)
                res.fold(
                    onSuccess = {
                        if (showToastOnSuccess) {
                            _feedbackMessage.value = "Wallet balance & requests synced."
                        }
                    },
                    onFailure = { err ->
                        _feedbackMessage.value = err.localizedMessage ?: "Failed to sync wallet."
                    },
                )
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun submitRequest(
        type: WalletTxType,
        amountText: String,
        method: String,
        accountNumber: String,
        transactionId: String,
        referenceNote: String,
        onSuccess: () -> Unit = {},
    ) {
        val profile = (userProfileState.value as? UiState.Success)?.data ?: run {
            _feedbackMessage.value = "Wallet profile not loaded yet."
            return
        }
        val amount = amountText.trim().toLongOrNull()
        if (amount == null || amount < 100L || amount > 10_000_000L) {
            _feedbackMessage.value = "Enter a valid amount between 100 and 10,000,000."
            return
        }
        if (type == WalletTxType.WITHDRAWAL && amount > profile.virtualBalance) {
            _feedbackMessage.value = "Withdrawal amount exceeds available balance."
            return
        }

        val normalizedAcc = normalizePhoneNumber(accountNumber)
        if ((method == "bKash" || method == "Nagad") && normalizedAcc.length !in 6..16) {
            _feedbackMessage.value = if (type == WalletTxType.WITHDRAWAL) {
                "Enter your $method number to receive withdrawal (6–16 digits)."
            } else {
                "Enter your sender $method number (6–16 digits)."
            }
            return
        }

        val cleanTrxId = transactionId.trim()
        if (type == WalletTxType.DEPOSIT && cleanTrxId.length < 4) {
            _feedbackMessage.value = "Enter your $method Transaction ID (min 4 characters)."
            return
        }

        viewModelScope.launch {
            _isSubmitting.value = true
            val result = repository.submitWalletRequest(
                userId = currentUserId,
                userName = profile.displayName,
                type = type,
                amount = amount,
                method = method,
                accountNumber = normalizedAcc.ifBlank { accountNumber.trim() },
                transactionId = if (type == WalletTxType.DEPOSIT) cleanTrxId else "",
                referenceNote = referenceNote.ifBlank {
                    if (type == WalletTxType.DEPOSIT) "$method deposit" else "$method withdrawal"
                },
            )
            _isSubmitting.value = false
            _feedbackMessage.value = result.fold(
                onSuccess = {
                    onSuccess()
                    if (type == WalletTxType.DEPOSIT) {
                        "Deposit request via $method (TrxID: $cleanTrxId) submitted."
                    } else {
                        "Withdrawal request to $method ($normalizedAcc) submitted."
                    }
                },
                onFailure = { it.localizedMessage ?: "Failed to submit wallet request" },
            )
        }
    }

    private companion object {
        const val TAG = "WalletVM"
    }
}
