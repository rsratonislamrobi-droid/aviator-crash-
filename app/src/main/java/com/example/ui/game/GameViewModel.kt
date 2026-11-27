package com.example.ui.game

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccountStatus
import com.example.data.AviatorRepository
import com.example.data.BetOutcome
import com.example.data.BetRecord
import com.example.data.GameRound
import com.example.data.GameSettings
import com.example.data.HouseLedgerTotals
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.formatCredits
import com.example.data.formatMultiplier
import com.example.data.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToLong

enum class FlightPhase {
    WAITING,
    FLYING,
    CRASHED,
}

enum class SlotStatus {
    IDLE,
    QUEUED_NEXT_ROUND,
    ACTIVE_IN_FLIGHT,
    CASHED_OUT,
    LOST,
}

data class BetSlotState(
    val slotIndex: Int,
    val betAmount: Long = 100L,
    val autoMode: Boolean = false,
    val autoCashoutEnabled: Boolean = false,
    val autoCashoutTarget: Double = 2.00,
    val status: SlotStatus = SlotStatus.IDLE,
    val cashedOutMultiplier: Double = 0.0,
    val payoutAmount: Long = 0L,
)

data class LivePlayerEntry(
    val id: String,
    val playerName: String,
    val betAmount: Long,
    val targetCashout: Double,
    val cashedOutAt: Double? = null,
    val payoutAmount: Long = 0L,
    val isCurrentUser: Boolean = false,
)

data class RoundHistoryPill(
    val roundNumber: Long,
    val crashMultiplier: Double,
    val seedHash: String,
)

data class GameNotification(
    val id: Long,
    val title: String,
    val subtitle: String,
    val isWin: Boolean,
)

data class GameArenaUiState(
    val phase: FlightPhase = FlightPhase.WAITING,
    val roundNumber: Long = 1L,
    val countdownSeconds: Double = 5.0,
    val currentMultiplier: Double = 1.00,
    val crashPoint: Double = 2.00,
    val flightElapsedSec: Double = 0.0,
    val currentSeedHash: String = "",
    val slot1: BetSlotState = BetSlotState(slotIndex = 1, betAmount = 100L),
    val slot2: BetSlotState = BetSlotState(slotIndex = 2, betAmount = 200L),
    val livePlayers: List<LivePlayerEntry> = emptyList(),
    val recentRounds: List<RoundHistoryPill> = emptyList(),
    val notification: GameNotification? = null,
    val transientMessage: String? = null,
) {
    val totalLivePool: Long
        get() = livePlayers.sumOf { it.betAmount }
}

class GameViewModel(
    private val repository: AviatorRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val secureRandom = SecureRandom()

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing user profile", error)
            emit(UiState.Error(error.message ?: "Failed to load profile"))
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

    private val houseLedgerState: StateFlow<HouseLedgerTotals> = repository.observeHouseLedger()
        .catch { error ->
            if (error is CancellationException) throw error
            emit(HouseLedgerTotals())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = HouseLedgerTotals(),
        )

    private val _arenaState = MutableStateFlow(GameArenaUiState())
    val arenaState: StateFlow<GameArenaUiState> = _arenaState.asStateFlow()

    private var lastSyncedProfile: UserProfile? = null
    private var optimisticBalance: Long? = null

    @Volatile
    private var currentRoundPayoutCap: Long = Long.MAX_VALUE

    @Volatile
    private var currentRoundPoolSize: Long = 0L

    @Volatile
    private var poolCapForcedCrash: Boolean = false

    init {
        viewModelScope.launch {
            userProfileState.collect { state ->
                if (state is UiState.Success && state.data != null) {
                    lastSyncedProfile = state.data
                    optimisticBalance = state.data.virtualBalance
                }
            }
        }
        viewModelScope.launch {
            repository.observeUserRounds(currentUserId)
                .catch { error ->
                    if (error is CancellationException) throw error
                }
                .collect { rounds ->
                    if (rounds.isNotEmpty() && _arenaState.value.recentRounds.isEmpty()) {
                        val nextRoundNum = (rounds.maxOfOrNull { it.roundNumber } ?: 0L) + 1L
                        _arenaState.update { state ->
                            state.copy(
                                roundNumber = max(state.roundNumber, nextRoundNum),
                                recentRounds = rounds.take(24).map {
                                    RoundHistoryPill(it.roundNumber, it.crashMultiplier, it.serverSeedHash)
                                }
                            )
                        }
                    }
                }
        }
        startFlightLoop()
    }

    fun clearTransientMessage() {
        _arenaState.update { it.copy(transientMessage = null) }
    }

    fun updateSlotBetAmount(slotIndex: Int, newAmount: Long) {
        val settings = settingsState.value
        val clamped = newAmount.coerceIn(settings.minBet, settings.maxBet)
        _arenaState.update { state ->
            if (slotIndex == 1) state.copy(slot1 = state.slot1.copy(betAmount = clamped))
            else state.copy(slot2 = state.slot2.copy(betAmount = clamped))
        }
    }

    fun stepSlotBetAmount(slotIndex: Int, delta: Long) {
        val slot = if (slotIndex == 1) _arenaState.value.slot1 else _arenaState.value.slot2
        updateSlotBetAmount(slotIndex, slot.betAmount + delta)
    }

    fun toggleSlotAutoMode(slotIndex: Int, autoMode: Boolean) {
        _arenaState.update { state ->
            if (slotIndex == 1) state.copy(slot1 = state.slot1.copy(autoMode = autoMode))
            else state.copy(slot2 = state.slot2.copy(autoMode = autoMode))
        }
    }

    fun toggleSlotAutoCashout(slotIndex: Int, enabled: Boolean) {
        _arenaState.update { state ->
            if (slotIndex == 1) state.copy(slot1 = state.slot1.copy(autoCashoutEnabled = enabled))
            else state.copy(slot2 = state.slot2.copy(autoCashoutEnabled = enabled))
        }
    }

    fun updateSlotAutoCashoutTarget(slotIndex: Int, target: Double) {
        val clamped = ((target * 100.0).roundToLong() / 100.0).coerceIn(1.05, 1000.0)
        _arenaState.update { state ->
            if (slotIndex == 1) state.copy(slot1 = state.slot1.copy(autoCashoutTarget = clamped))
            else state.copy(slot2 = state.slot2.copy(autoCashoutTarget = clamped))
        }
    }

    fun onSlotPrimaryAction(slotIndex: Int) {
        val state = _arenaState.value
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        when (slot.status) {
            SlotStatus.IDLE, SlotStatus.CASHED_OUT, SlotStatus.LOST -> placeBetInSlot(slotIndex)
            SlotStatus.QUEUED_NEXT_ROUND -> {
                if (state.phase == FlightPhase.WAITING || state.phase == FlightPhase.CRASHED) {
                    cancelQueuedBet(slotIndex)
                }
            }
            SlotStatus.ACTIVE_IN_FLIGHT -> {
                if (state.phase == FlightPhase.FLYING) {
                    cashOutSlot(slotIndex)
                }
            }
        }
    }

    private fun placeBetInSlot(slotIndex: Int) {
        val profile = lastSyncedProfile ?: run {
            postMessage("Loading account profile...")
            return
        }
        if (profile.parsedStatus == AccountStatus.SUSPENDED) {
            postMessage("Account is suspended by admin.")
            return
        }
        val settings = settingsState.value
        if (settings.maintenanceMode) {
            postMessage("Game is currently in maintenance mode.")
            return
        }
        val state = _arenaState.value
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        if (slot.betAmount < settings.minBet || slot.betAmount > settings.maxBet) {
            postMessage("Bet must be between ${formatCredits(settings.minBet)} and ${formatCredits(settings.maxBet)}")
            return
        }
        val available = optimisticBalance ?: profile.virtualBalance
        if (available < slot.betAmount) {
            postMessage("Insufficient virtual balance. Request a demo refill in Wallet.")
            return
        }

        val updatedBalance = available - slot.betAmount
        optimisticBalance = updatedBalance

        _arenaState.update { cur ->
            val updatedSlot = (if (slotIndex == 1) cur.slot1 else cur.slot2).copy(
                status = SlotStatus.QUEUED_NEXT_ROUND,
                cashedOutMultiplier = 0.0,
                payoutAmount = 0L,
            )
            val userEntry = LivePlayerEntry(
                id = "you_$slotIndex",
                playerName = "${profile.displayName} (S$slotIndex)",
                betAmount = updatedSlot.betAmount,
                targetCashout = if (updatedSlot.autoCashoutEnabled) updatedSlot.autoCashoutTarget else 999.0,
                isCurrentUser = true,
            )
            val nextPlayers = (cur.livePlayers.filterNot { it.id == "you_$slotIndex" } + userEntry)
                .sortedByDescending { it.isCurrentUser }
            if (slotIndex == 1) cur.copy(slot1 = updatedSlot, livePlayers = nextPlayers)
            else cur.copy(slot2 = updatedSlot, livePlayers = nextPlayers)
        }

        viewModelScope.launch {
            val updatedProfile = profile.copy(
                virtualBalance = updatedBalance,
                totalBetsCount = profile.totalBetsCount + 1L,
                totalWagered = profile.totalWagered + slot.betAmount,
            )
            lastSyncedProfile = updatedProfile
            repository.updateBalanceAfterGameAction(
                userId = currentUserId,
                newBalance = updatedBalance,
                totalBetsCount = updatedProfile.totalBetsCount,
                totalWinsCount = updatedProfile.totalWinsCount,
                totalWagered = updatedProfile.totalWagered,
                totalWon = updatedProfile.totalWon,
            )
        }
    }

    private fun cancelQueuedBet(slotIndex: Int) {
        val profile = lastSyncedProfile ?: return
        val state = _arenaState.value
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        if (slot.status != SlotStatus.QUEUED_NEXT_ROUND) return

        val available = optimisticBalance ?: profile.virtualBalance
        val refundedBalance = available + slot.betAmount
        optimisticBalance = refundedBalance

        _arenaState.update { cur ->
            val updatedSlot = (if (slotIndex == 1) cur.slot1 else cur.slot2).copy(
                status = SlotStatus.IDLE,
                cashedOutMultiplier = 0.0,
                payoutAmount = 0L,
            )
            val nextPlayers = cur.livePlayers.filterNot { it.id == "you_$slotIndex" }
            if (slotIndex == 1) cur.copy(slot1 = updatedSlot, livePlayers = nextPlayers)
            else cur.copy(slot2 = updatedSlot, livePlayers = nextPlayers)
        }

        viewModelScope.launch {
            val nextBetsCount = (profile.totalBetsCount - 1L).coerceAtLeast(0L)
            val nextWagered = (profile.totalWagered - slot.betAmount).coerceAtLeast(0L)
            val updatedProfile = profile.copy(
                virtualBalance = refundedBalance,
                totalBetsCount = nextBetsCount,
                totalWagered = nextWagered,
            )
            lastSyncedProfile = updatedProfile
            repository.updateBalanceAfterGameAction(
                userId = currentUserId,
                newBalance = refundedBalance,
                totalBetsCount = nextBetsCount,
                totalWinsCount = updatedProfile.totalWinsCount,
                totalWagered = nextWagered,
                totalWon = updatedProfile.totalWon,
            )
        }
    }

    private fun cashOutSlot(slotIndex: Int, overrideMultiplier: Double? = null) {
        val state = _arenaState.value
        if (state.phase != FlightPhase.FLYING) return
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        if (slot.status != SlotStatus.ACTIVE_IN_FLIGHT) return

        val rawMult = overrideMultiplier ?: state.currentMultiplier
        val multiplier = ((rawMult * 100.0).roundToLong() / 100.0).coerceAtLeast(1.00)
        val payout = (slot.betAmount * multiplier).roundToLong()
        val alreadyPaidInRound = state.livePlayers.sumOf { it.payoutAmount }
        if (currentRoundPoolSize > 0L && (alreadyPaidInRound + payout) > currentRoundPayoutCap) {
            poolCapForcedCrash = true
            return
        }

        val profit = payout - slot.betAmount
        val profile = lastSyncedProfile ?: return
        val available = optimisticBalance ?: profile.virtualBalance
        val newBalance = (available + payout).coerceAtMost(1_000_000_000L)
        optimisticBalance = newBalance

        _arenaState.update { cur ->
            val updatedSlot = (if (slotIndex == 1) cur.slot1 else cur.slot2).copy(
                status = SlotStatus.CASHED_OUT,
                cashedOutMultiplier = multiplier,
                payoutAmount = payout,
            )
            val updatedPlayers = cur.livePlayers.map { entry ->
                if (entry.id == "you_$slotIndex") {
                    entry.copy(cashedOutAt = multiplier, payoutAmount = payout)
                } else entry
            }
            val notif = GameNotification(
                id = System.nanoTime(),
                title = "Cashed Out Slot $slotIndex @ ${formatMultiplier(multiplier)}",
                subtitle = "+${formatCredits(payout)} won (Net +${formatCredits(profit)})",
                isWin = true,
            )
            if (slotIndex == 1) cur.copy(slot1 = updatedSlot, livePlayers = updatedPlayers, notification = notif)
            else cur.copy(slot2 = updatedSlot, livePlayers = updatedPlayers, notification = notif)
        }

        if (currentRoundPoolSize > 0L && (alreadyPaidInRound + payout) >= currentRoundPayoutCap) {
            poolCapForcedCrash = true
        }

        val crashPoint = state.crashPoint
        val roundNum = state.roundNumber
        viewModelScope.launch {
            val updatedProfile = profile.copy(
                virtualBalance = newBalance,
                totalWinsCount = profile.totalWinsCount + 1L,
                totalWon = profile.totalWon + payout,
            )
            lastSyncedProfile = updatedProfile
            repository.updateBalanceAfterGameAction(
                userId = currentUserId,
                newBalance = newBalance,
                totalBetsCount = updatedProfile.totalBetsCount,
                totalWinsCount = updatedProfile.totalWinsCount,
                totalWagered = updatedProfile.totalWagered,
                totalWon = updatedProfile.totalWon,
            )
            repository.recordBet(
                BetRecord(
                    userId = currentUserId,
                    roundNumber = roundNum,
                    slotIndex = slotIndex.toLong(),
                    betAmount = slot.betAmount,
                    autoBet = slot.autoMode,
                    autoCashoutTarget = if (slot.autoCashoutEnabled) slot.autoCashoutTarget else 0.0,
                    cashoutMultiplier = multiplier,
                    crashMultiplier = crashPoint,
                    payoutAmount = payout,
                    netProfit = profit,
                    outcome = BetOutcome.WON.name,
                )
            )
        }
    }

    private fun startFlightLoop() {
        viewModelScope.launch {
            while (isActive) {
                val roundNum = _arenaState.value.roundNumber
                val settings = settingsState.value
                val ledger = houseLedgerState.value

                val (crashPoint, seedHash) = generateCrashOutcome(
                    roundNumber = roundNum,
                    houseEdgePercent = settings.houseEdgePercent,
                    maxMultiplier = settings.maxMultiplier,
                    ledger = ledger,
                )

                val virtualPlayers = generateSimulatedCoPlayers()

                _arenaState.update { state ->
                    val s1 = if (state.slot1.status == SlotStatus.CASHED_OUT || state.slot1.status == SlotStatus.LOST) {
                        state.slot1.copy(status = SlotStatus.IDLE, cashedOutMultiplier = 0.0, payoutAmount = 0L)
                    } else state.slot1
                    val s2 = if (state.slot2.status == SlotStatus.CASHED_OUT || state.slot2.status == SlotStatus.LOST) {
                        state.slot2.copy(status = SlotStatus.IDLE, cashedOutMultiplier = 0.0, payoutAmount = 0L)
                    } else state.slot2
                    val existingYou = state.livePlayers.filter { it.isCurrentUser }
                    state.copy(
                        phase = FlightPhase.WAITING,
                        countdownSeconds = 4.8,
                        currentMultiplier = 1.00,
                        crashPoint = crashPoint,
                        flightElapsedSec = 0.0,
                        currentSeedHash = seedHash,
                        slot1 = s1,
                        slot2 = s2,
                        livePlayers = existingYou + virtualPlayers,
                    )
                }

                if (_arenaState.value.slot1.autoMode && _arenaState.value.slot1.status == SlotStatus.IDLE) {
                    placeBetInSlot(1)
                }
                if (_arenaState.value.slot2.autoMode && _arenaState.value.slot2.status == SlotStatus.IDLE) {
                    placeBetInSlot(2)
                }

                var remaining = 4.8
                while (remaining > 0.0 && isActive) {
                    delay(100L)
                    remaining = (remaining - 0.1).coerceAtLeast(0.0)
                    _arenaState.update { it.copy(countdownSeconds = remaining) }
                }

                // Lock in the round pool: retain Admin profit % (default 5%) and cap total payouts at 95% of pool
                val preTakeoffPool = _arenaState.value.livePlayers.sumOf { it.betAmount }
                val retentionRatio = settings.houseEdgePercent.coerceIn(1.0, 50.0) / 100.0
                val minHouseRetention = ceil(preTakeoffPool * retentionRatio).toLong()
                currentRoundPoolSize = preTakeoffPool
                currentRoundPayoutCap = (preTakeoffPool - minHouseRetention).coerceAtLeast(0L)
                poolCapForcedCrash = false

                _arenaState.update { state ->
                    val s1 = if (state.slot1.status == SlotStatus.QUEUED_NEXT_ROUND) {
                        state.slot1.copy(status = SlotStatus.ACTIVE_IN_FLIGHT)
                    } else state.slot1
                    val s2 = if (state.slot2.status == SlotStatus.QUEUED_NEXT_ROUND) {
                        state.slot2.copy(status = SlotStatus.ACTIVE_IN_FLIGHT)
                    } else state.slot2
                    state.copy(
                        phase = FlightPhase.FLYING,
                        currentMultiplier = 1.00,
                        flightElapsedSec = 0.0,
                        slot1 = s1,
                        slot2 = s2,
                        notification = null,
                    )
                }

                val startTimeNs = System.nanoTime()
                var actualCrashMultiplier = crashPoint
                while (isActive) {
                    val elapsedSec = (System.nanoTime() - startTimeNs) / 1_000_000_000.0
                    val rawMultiplier = exp(0.088 * elapsedSec)
                    val displayMult = ((rawMultiplier * 100.0).roundToLong() / 100.0).coerceAtLeast(1.00)

                    if (displayMult >= crashPoint) {
                        actualCrashMultiplier = crashPoint
                        break
                    }
                    if (poolCapForcedCrash) {
                        actualCrashMultiplier = displayMult
                        break
                    }

                    // Enforce strict 80% payout cap across the round pool in real time (zero Admin loss in any round)
                    var poolExceededAtTick = false
                    _arenaState.update { state ->
                        var paidSoFar = state.livePlayers.sumOf { it.payoutAmount }
                        val updatedPlayers = state.livePlayers.map { p ->
                            if (!p.isCurrentUser && p.cashedOutAt == null && displayMult >= p.targetCashout) {
                                val payout = (p.betAmount * p.targetCashout).roundToLong()
                                if (currentRoundPoolSize == 0L || (paidSoFar + payout) <= currentRoundPayoutCap) {
                                    paidSoFar += payout
                                    p.copy(cashedOutAt = p.targetCashout, payoutAmount = payout)
                                } else {
                                    poolExceededAtTick = true
                                    p
                                }
                            } else p
                        }

                        if (currentRoundPoolSize > 0L && paidSoFar >= currentRoundPayoutCap) {
                            poolExceededAtTick = true
                        }

                        state.copy(
                            currentMultiplier = displayMult,
                            flightElapsedSec = elapsedSec,
                            livePlayers = updatedPlayers,
                        )
                    }

                    if (poolExceededAtTick) {
                        actualCrashMultiplier = displayMult
                        break
                    }

                    // Process valid auto-cashouts that fit inside the 80% cap before checking excess exposure
                    val curBeforeAuto = _arenaState.value
                    if (curBeforeAuto.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT &&
                        curBeforeAuto.slot1.autoCashoutEnabled &&
                        curBeforeAuto.currentMultiplier >= curBeforeAuto.slot1.autoCashoutTarget
                    ) {
                        cashOutSlot(1, overrideMultiplier = curBeforeAuto.slot1.autoCashoutTarget)
                    }
                    val curAfterS1 = _arenaState.value
                    if (curAfterS1.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT &&
                        curAfterS1.slot2.autoCashoutEnabled &&
                        curAfterS1.currentMultiplier >= curAfterS1.slot2.autoCashoutTarget
                    ) {
                        cashOutSlot(2, overrideMultiplier = curAfterS1.slot2.autoCashoutTarget)
                    }

                    if (poolCapForcedCrash) {
                        actualCrashMultiplier = _arenaState.value.currentMultiplier
                        break
                    }

                    // Burst immediately if remaining active player exposure would breach the 80% cap
                    val cur = _arenaState.value
                    if (currentRoundPoolSize > 0L) {
                        val paidNow = cur.livePlayers.sumOf { it.payoutAmount }
                        val activeUserStake =
                            (if (cur.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT) cur.slot1.betAmount else 0L) +
                                (if (cur.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT) cur.slot2.betAmount else 0L)
                        if (paidNow >= currentRoundPayoutCap ||
                            (activeUserStake > 0L && (paidNow + (activeUserStake * displayMult).roundToLong()) > currentRoundPayoutCap)
                        ) {
                            actualCrashMultiplier = displayMult
                            break
                        }
                    }

                    delay(33L)
                }

                val finalState = _arenaState.value
                val lostSlot1 = finalState.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT
                val lostSlot2 = finalState.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT

                _arenaState.update { state ->
                    val s1 = if (lostSlot1) state.slot1.copy(status = SlotStatus.LOST) else state.slot1
                    val s2 = if (lostSlot2) state.slot2.copy(status = SlotStatus.LOST) else state.slot2
                    val lossSum = (if (lostSlot1) s1.betAmount else 0L) + (if (lostSlot2) s2.betAmount else 0L)
                    val lossNotif = if (lossSum > 0L) {
                        GameNotification(
                            id = System.nanoTime(),
                            title = "Flew Away @ ${formatMultiplier(actualCrashMultiplier)}",
                            subtitle = "Lost ${formatCredits(lossSum)} this flight",
                            isWin = false,
                        )
                    } else state.notification

                    val pill = RoundHistoryPill(roundNum, actualCrashMultiplier, seedHash)
                    state.copy(
                        phase = FlightPhase.CRASHED,
                        currentMultiplier = actualCrashMultiplier,
                        slot1 = s1,
                        slot2 = s2,
                        notification = lossNotif,
                        recentRounds = (listOf(pill) + state.recentRounds).take(30),
                    )
                }

                viewModelScope.launch {
                    if (lostSlot1) {
                        repository.recordBet(
                            BetRecord(
                                userId = currentUserId,
                                roundNumber = roundNum,
                                slotIndex = 1L,
                                betAmount = finalState.slot1.betAmount,
                                autoBet = finalState.slot1.autoMode,
                                autoCashoutTarget = if (finalState.slot1.autoCashoutEnabled) finalState.slot1.autoCashoutTarget else 0.0,
                                cashoutMultiplier = 0.0,
                                crashMultiplier = actualCrashMultiplier,
                                payoutAmount = 0L,
                                netProfit = -finalState.slot1.betAmount,
                                outcome = BetOutcome.LOST.name,
                            )
                        )
                    }
                    if (lostSlot2) {
                        repository.recordBet(
                            BetRecord(
                                userId = currentUserId,
                                roundNumber = roundNum,
                                slotIndex = 2L,
                                betAmount = finalState.slot2.betAmount,
                                autoBet = finalState.slot2.autoMode,
                                autoCashoutTarget = if (finalState.slot2.autoCashoutEnabled) finalState.slot2.autoCashoutTarget else 0.0,
                                cashoutMultiplier = 0.0,
                                crashMultiplier = actualCrashMultiplier,
                                payoutAmount = 0L,
                                netProfit = -finalState.slot2.betAmount,
                                outcome = BetOutcome.LOST.name,
                            )
                        )
                    }
                    val allPlayers = _arenaState.value.livePlayers
                    repository.recordCompletedRound(
                        GameRound(
                            createdByUserId = currentUserId,
                            roundNumber = roundNum,
                            crashMultiplier = actualCrashMultiplier,
                            serverSeedHash = seedHash,
                            totalPlayers = allPlayers.size.toLong().coerceAtLeast(1L),
                            totalBetVolume = allPlayers.sumOf { it.betAmount },
                            totalPayoutVolume = allPlayers.sumOf { it.payoutAmount },
                        )
                    )
                }

                delay(3000L)
                _arenaState.update { state ->
                    state.copy(roundNumber = state.roundNumber + 1L, notification = null)
                }
            }
        }
    }

    private fun generateCrashOutcome(
        roundNumber: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
        ledger: HouseLedgerTotals,
    ): Pair<Double, String> {
        val rawSeed = "$currentUserId:$roundNumber:${secureRandom.nextLong()}:${System.nanoTime()}"
        val hash = sha256Hex(rawSeed).take(16)
        val configuredEdge = houseEdgePercent.coerceIn(1.0, 50.0)
        val targetPayoutRatio = (100.0 - configuredEdge) / 100.0

        // Gentle pool stabilizer so long-run player return stays near 80% and house retention near 20%
        val effectiveEdgePercent = if (ledger.totalWagered >= 500L) {
            val actualPayoutRatio = ledger.totalWon.toDouble() / ledger.totalWagered.toDouble()
            val drift = actualPayoutRatio - targetPayoutRatio
            (configuredEdge + drift * 35.0).coerceIn(
                (configuredEdge * 0.65).coerceAtLeast(1.0),
                (configuredEdge * 1.65).coerceAtMost(48.0),
            )
        } else {
            configuredEdge
        }

        val edgeFraction = effectiveEdgePercent / 100.0
        val u = secureRandom.nextDouble().coerceIn(0.0001, 0.9999)
        val edgeFactor = (1.0 - edgeFraction).coerceIn(0.50, 0.99)
        val raw = if (u < edgeFraction) {
            1.00
        } else {
            (edgeFactor / (1.0 - u)).coerceIn(1.01, maxMultiplier)
        }
        val rounded = ((raw * 100.0).roundToLong() / 100.0).coerceIn(1.00, maxMultiplier)
        return rounded to hash
    }

    private fun generateSimulatedCoPlayers(): List<LivePlayerEntry> {
        val names = listOf(
            "SkyKing", "Nadia_BD", "TurboAce", "RatonX", "Vortex99",
            "FalconPro", "MinaFly", "ApexJet", "Sadia77", "RedBaron",
            "ZahinVIP", "AeroPulse",
        )
        val amounts = listOf(100L, 200L, 500L, 1000L, 2000L, 5000L, 10000L)
        val count = 8 + secureRandom.nextInt(4)
        return names.shuffled(secureRandom).take(count).mapIndexed { index, name ->
            val amt = amounts[secureRandom.nextInt(amounts.size)]
            val target = ((1.20 + secureRandom.nextDouble() * 4.5) * 100.0).roundToLong() / 100.0
            LivePlayerEntry(
                id = "sim_${index}_$name",
                playerName = name,
                betAmount = amt,
                targetCashout = target,
                isCurrentUser = false,
            )
        }
    }

    private fun postMessage(message: String) {
        _arenaState.update { it.copy(transientMessage = message) }
    }

    private companion object {
        const val TAG = "GameVM"
    }
}
