package com.example.ui.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AviatorRepository
import com.example.data.BetRecord
import com.example.data.GameRound
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.isValidSixDigitPin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProfileHistoryViewModel(
    private val repository: AviatorRepository,
    private val currentUserId: String,
) : ViewModel() {

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing profile", error)
            emit(UiState.Error(error.message ?: "Failed to load profile"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading,
        )

    val betsState: StateFlow<UiState<List<BetRecord>>> = repository.observeUserBets(currentUserId)
        .map<List<BetRecord>, UiState<List<BetRecord>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing bets", error)
            emit(UiState.Error(error.message ?: "Failed to load bet history"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading,
        )

    val roundsState: StateFlow<UiState<List<GameRound>>> = repository.observeUserRounds(currentUserId)
        .map<List<GameRound>, UiState<List<GameRound>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing rounds", error)
            emit(UiState.Error(error.message ?: "Failed to load game history"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading,
        )

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    fun clearFeedback() {
        _feedback.value = null
    }

    fun saveProfile(
        displayName: String,
        newSixDigitPin: String,
    ) {
        val trimmedName = displayName.trim()
        if (trimmedName.length !in 2..40) {
            _feedback.value = "Display name must be 2 to 40 characters."
            return
        }
        val trimmedPin = newSixDigitPin.trim()
        if (trimmedPin.isNotEmpty() && !isValidSixDigitPin(trimmedPin)) {
            _feedback.value = "New password must be exactly 6 digits."
            return
        }

        viewModelScope.launch {
            val result = repository.updateProfileAndPassword(
                userId = currentUserId,
                displayName = trimmedName,
                newSixDigitPin = trimmedPin,
            )
            _feedback.value = result.fold(
                onSuccess = { "Profile & password settings saved." },
                onFailure = { it.localizedMessage ?: "Failed to update profile" },
            )
        }
    }

    private companion object {
        const val TAG = "ProfileHistoryVM"
    }
}
