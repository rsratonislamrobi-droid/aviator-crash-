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
import com.example.data.LiveArenaState
import com.example.data.LiveBetRecord
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.formatCredits
import com.example.data.formatMultiplier
import com.example.data.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.round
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
    val queuedForRoundNumber: Long = 0L,
)

data class LivePlayerEntry(
    val id: String,
    val playerName: String,
    val betAmount: Long,
    val targetCashout: Double,
    val cashedOutAt: Double? = null,
    val payoutAmount: Long = 0L,
    val isCurrentUser: Boolean = false,
    val isBot: Boolean = false,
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
    val countdownSeconds: Double = 4.8,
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
    val transientMessageId: Long = 0L,
) {
    val totalLivePool: Long
        get() = livePlayers.sumOf { it.betAmount }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModel(
    private val repository: AviatorRepository,
    private val currentUserId: String,
) : ViewModel() {

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing user profile", error)
            emit(UiState.Error(error.message ?: "Failed to load profile"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = UiState.Loading,
        )

    val settingsState: StateFlow<GameSettings> = repository.observeGameSettings()
        .catch { error ->
            if (error is CancellationException) throw error
            emit(GameSettings())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = GameSettings(),
        )

    private val _arenaState = MutableStateFlow(GameArenaUiState())
    val arenaState: StateFlow<GameArenaUiState> = _arenaState.asStateFlow()

    private val _polledLiveArenaState = MutableStateFlow<LiveArenaState?>(null)
    private val _listenerLastEmitMs = MutableStateFlow(0L)

    private val liveArenaState: StateFlow<LiveArenaState?> = combine(
        repository.observeLiveArenaState()
            .map { state ->
                if (state != null) {
                    _listenerLastEmitMs.value = System.currentTimeMillis()
                }
                state
            }
            .catch { error ->
                if (error is CancellationException) throw error
                emit(null)
            },
        _polledLiveArenaState,
    ) { streamed, polled ->
        pickNewerArena(streamed, polled)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null,
    )

    private val _polledLiveBets = MutableStateFlow<List<LiveBetRecord>>(emptyList())

    private val remoteLiveBetsState: StateFlow<List<LiveBetRecord>> = liveArenaState
        .map { it?.roundNumber ?: 0L }
        .distinctUntilChanged()
        .flatMapLatest { roundNum ->
            if (roundNum > 0L && repository.isCloudSyncEnabled) {
                combine(
                    repository.observeLiveBetsForRound(roundNum),
                    _polledLiveBets,
                ) { streamed, polled ->
                    val filteredPolled = polled.filter { it.roundNumber == roundNum }
                    if (streamed.isNotEmpty() || filteredPolled.isEmpty()) streamed else filteredPolled
                }
            } else {
                flowOf(emptyList())
            }
        }
        .catch { error ->
            if (error is CancellationException) throw error
            emit(emptyList())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList(),
        )

    private var lastSyncedProfile: UserProfile? = null
    private var optimisticBalance: Long? = null

    @Volatile
    private var currentRoundPayoutCap: Long = Long.MAX_VALUE

    @Volatile
    private var currentRoundPoolSize: Long = 0L

    @Volatile
    private var currentRoundDistinctRealPlayers: Int = 0

    @Volatile
    private var poolCapForcedCrash: Boolean = false

    @Volatile
    private var localPhaseStartMs: Long = System.currentTimeMillis()

    private var lastPhaseKey: String? = null
    private var resetHandledRound: Long = -1L
    private var takeoffHandledRound: Long = -1L
    private var crashSettledRound: Long = -1L
    private var lastTransitionKey: String? = null
    private var lastTransitionAttemptAtMs: Long = 0L
    private var lastInitAttemptAtMs: Long = 0L
    private var lastActivePollAtMs: Long = 0L
    private var activePollInFlight: Boolean = false
    private val startupGraceUntilMs: Long = System.currentTimeMillis() + 4500L
    private var botExtensionAttemptedRound: Long = -1L
    private var botExtensionPendingUntilMs: Long = 0L
    private var hadRealBetsInRound: Boolean = false
    private var fallbackBoostedRound: Long = -1L
    private var fallbackBoostedCrash: Double = 0.0

    private var cachedBotKey: String = ""
    private var cachedBotPlayers: List<LivePlayerEntry> = emptyList()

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
            repository.observeRecentGlobalRounds()
                .catch { error ->
                    if (error is CancellationException) throw error
                }
                .collect { rounds ->
                    _arenaState.update { state ->
                        state.copy(
                            recentRounds = rounds
                                .sortedByDescending { it.roundNumber }
                                .take(24)
                                .map { RoundHistoryPill(it.roundNumber, it.crashMultiplier, it.serverSeedHash) }
                        )
                    }
                }
        }

        viewModelScope.launch {
            remoteLiveBetsState.collect { bets ->
                syncMergedLivePlayers(bets)
            }
        }

        if (repository.isCloudSyncEnabled) {
            viewModelScope.launch {
                repository.syncServerClock(currentUserId)
                val settings = settingsState.value
                lastInitAttemptAtMs = System.currentTimeMillis()
                val snapshot = repository.fetchLiveArenaSnapshotOnce()
                if (snapshot != null) {
                    _polledLiveArenaState.value = snapshot
                } else {
                    repository.ensureLiveArenaInitialized(settings.houseEdgePercent, settings.maxMultiplier)
                    repository.fetchLiveArenaSnapshotOnce()?.let { _polledLiveArenaState.value = it }
                }
            }
            viewModelScope.launch {
                while (isActive) {
                    delay(45_000L)
                    repository.syncServerClock(currentUserId)
                }
            }
        }

        startSharedFlightLoop()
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
                if (state.phase != FlightPhase.FLYING || slot.queuedForRoundNumber > state.roundNumber) {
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
        val profile = lastSyncedProfile
            ?: (userProfileState.value as? UiState.Success<UserProfile?>)?.data?.also {
                lastSyncedProfile = it
                optimisticBalance = it.virtualBalance
            }
            ?: run {
                postMessage("Loading account profile...")
                return
            }
        if (profile.parsedStatus == AccountStatus.SUSPENDED) {
            postMessage("Account is suspended by admin.")
            return
        }
        val settings = settingsState.value
        val state = _arenaState.value
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        if (slot.betAmount < settings.minBet || slot.betAmount > settings.maxBet) {
            postMessage("Bet must be between ${formatCredits(settings.minBet)} and ${formatCredits(settings.maxBet)}")
            return
        }
        val available = optimisticBalance ?: profile.virtualBalance
        if (available <= 0L || available < slot.betAmount) {
            postMessage("Insufficient balance. Submit a Deposit request with TrxID in Wallet or contact Admin.")
            return
        }

        val targetRoundNumber = if (state.phase == FlightPhase.WAITING) state.roundNumber else state.roundNumber + 1L
        val updatedBalance = available - slot.betAmount
        optimisticBalance = updatedBalance

        val betId = "${targetRoundNumber}_${currentUserId}_$slotIndex"
        val autoTarget = if (slot.autoCashoutEnabled) slot.autoCashoutTarget else 999.0

        _arenaState.update { cur ->
            val updatedSlot = (if (slotIndex == 1) cur.slot1 else cur.slot2).copy(
                status = SlotStatus.QUEUED_NEXT_ROUND,
                cashedOutMultiplier = 0.0,
                payoutAmount = 0L,
                queuedForRoundNumber = targetRoundNumber,
            )
            val nextPlayers = if (targetRoundNumber == cur.roundNumber) {
                val userEntry = LivePlayerEntry(
                    id = betId,
                    playerName = "${profile.displayName} (S$slotIndex)",
                    betAmount = updatedSlot.betAmount,
                    targetCashout = autoTarget,
                    isCurrentUser = true,
                    isBot = false,
                )
                (cur.livePlayers.filterNot { it.id == betId } + userEntry)
                    .sortedWith(
                        compareByDescending<LivePlayerEntry> { it.isCurrentUser }
                            .thenByDescending { !it.isBot }
                            .thenByDescending { it.betAmount }
                    )
            } else {
                cur.livePlayers
            }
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
            repository.upsertLiveBet(
                roundNumber = targetRoundNumber,
                userId = currentUserId,
                playerName = "${profile.displayName} (S$slotIndex)",
                slotIndex = slotIndex,
                betAmount = slot.betAmount,
                autoCashoutTarget = autoTarget,
            )
        }
    }

    private fun cancelQueuedBet(slotIndex: Int) {
        val profile = lastSyncedProfile ?: return
        val state = _arenaState.value
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        if (slot.status != SlotStatus.QUEUED_NEXT_ROUND) return

        val queuedRound = if (slot.queuedForRoundNumber > 0L) slot.queuedForRoundNumber else state.roundNumber
        if (state.phase == FlightPhase.FLYING && queuedRound <= state.roundNumber) return
        val betId = "${queuedRound}_${currentUserId}_$slotIndex"

        val available = optimisticBalance ?: profile.virtualBalance
        val refundedBalance = available + slot.betAmount
        optimisticBalance = refundedBalance

        _arenaState.update { cur ->
            val updatedSlot = (if (slotIndex == 1) cur.slot1 else cur.slot2).copy(
                status = SlotStatus.IDLE,
                cashedOutMultiplier = 0.0,
                payoutAmount = 0L,
                queuedForRoundNumber = 0L,
            )
            val nextPlayers = cur.livePlayers.filterNot { it.id == betId }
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
            repository.deleteLiveBet(queuedRound, currentUserId, slotIndex)
        }
    }

    private fun cashOutSlot(slotIndex: Int, overrideMultiplier: Double? = null) {
        val state = _arenaState.value
        if (state.phase != FlightPhase.FLYING) return
        val slot = if (slotIndex == 1) state.slot1 else state.slot2
        if (slot.status != SlotStatus.ACTIVE_IN_FLIGHT) return

        val roundNum = if (slot.queuedForRoundNumber > 0L) slot.queuedForRoundNumber else state.roundNumber
        val betId = "${roundNum}_${currentUserId}_$slotIndex"

        val rawMult = overrideMultiplier ?: state.currentMultiplier
        val multiplier = ((rawMult * 100.0).roundToLong() / 100.0).coerceAtLeast(1.00)
        val payout = (slot.betAmount * multiplier).roundToLong()
        val realPlayers = state.livePlayers.filter { !it.isBot }
        val alreadyPaidReal = realPlayers.sumOf { it.payoutAmount }
        val otherRealUncashed = hasOtherRealUncashedBets(roundNum, betId, slotIndex, state)

        if (currentRoundDistinctRealPlayers >= 2 &&
            currentRoundPoolSize > 0L &&
            alreadyPaidReal > 0L &&
            (alreadyPaidReal + payout) > currentRoundPayoutCap
        ) {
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
                if (entry.id == betId) {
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

        if (otherRealUncashed &&
            currentRoundDistinctRealPlayers >= 2 &&
            currentRoundPoolSize > 0L &&
            (alreadyPaidReal + payout) >= currentRoundPayoutCap
        ) {
            poolCapForcedCrash = true
        }

        val crashPoint = state.crashPoint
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
            repository.markLiveBetCashedOut(
                roundNumber = roundNum,
                userId = currentUserId,
                slotIndex = slotIndex,
                multiplier = multiplier,
                payoutAmount = payout,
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

    private fun pickNewerArena(a: LiveArenaState?, b: LiveArenaState?): LiveArenaState? {
        if (a == null) return b
        if (b == null) return a
        if (a.roundNumber != b.roundNumber) return if (a.roundNumber > b.roundNumber) a else b
        fun phaseRank(p: String): Int = when (p) {
            "WAITING" -> 0
            "FLYING" -> 1
            else -> 2
        }
        val ra = phaseRank(a.phase)
        val rb = phaseRank(b.phase)
        if (ra != rb) return if (ra > rb) a else b
        if (a.targetCrashMultiplier != b.targetCrashMultiplier) {
            return if (a.targetCrashMultiplier > b.targetCrashMultiplier) a else b
        }
        return if (a.updatedAt >= b.updatedAt) a else b
    }

    private fun triggerActiveCloudPollIfNeeded(nowWallMs: Long, minIntervalMs: Long) {
        if (!repository.isCloudSyncEnabled || activePollInFlight) return
        if (nowWallMs - lastActivePollAtMs < minIntervalMs) return
        lastActivePollAtMs = nowWallMs
        activePollInFlight = true
        viewModelScope.launch {
            try {
                val fresh = repository.fetchLiveArenaSnapshotOnce()
                if (fresh != null) {
                    _polledLiveArenaState.value = pickNewerArena(_polledLiveArenaState.value, fresh)
                    val bets = repository.fetchLiveBetsOnce(fresh.roundNumber)
                    if (bets != null) {
                        _polledLiveBets.value = bets
                    }
                }
            } finally {
                activePollInFlight = false
            }
        }
    }

    private fun startSharedFlightLoop() {
        viewModelScope.launch {
            while (isActive) {
                val settings = settingsState.value
                val remote = liveArenaState.value
                val wallNowMs = System.currentTimeMillis()

                if (remote != null) {
                    driveSynchronizedRound(remote, settings)
                    // Keep listener backed up by a light heartbeat poll every 3s if stream stalls across Wi-Fi/Mobile Data switch
                    if (wallNowMs - _listenerLastEmitMs.value >= 3000L) {
                        triggerActiveCloudPollIfNeeded(wallNowMs, 2500L)
                    }
                } else {
                    if (repository.isCloudSyncEnabled) {
                        triggerActiveCloudPollIfNeeded(wallNowMs, 1200L)
                        if (wallNowMs - lastInitAttemptAtMs >= 3000L) {
                            lastInitAttemptAtMs = wallNowMs
                            launch {
                                repository.ensureLiveArenaInitialized(settings.houseEdgePercent, settings.maxMultiplier)
                            }
                        }
                        if (wallNowMs < startupGraceUntilMs) {
                            _arenaState.update { state ->
                                state.copy(
                                    phase = FlightPhase.WAITING,
                                    countdownSeconds = ((startupGraceUntilMs - wallNowMs).coerceAtLeast(0L) / 1000.0).coerceAtMost(WAITING_DURATION_SEC),
                                    currentMultiplier = 1.00,
                                )
                            }
                        } else {
                            driveDeterministicFallbackRound(settings)
                        }
                    } else {
                        driveDeterministicFallbackRound(settings)
                    }
                }

                delay(33L)
            }
        }
    }

    private fun driveSynchronizedRound(remote: LiveArenaState, settings: GameSettings) {
        val phaseKey = "${remote.roundNumber}:${remote.phase}"
        val serverNowMs = repository.currentServerTimeMs()
        val wallNowMs = System.currentTimeMillis()

        if (lastPhaseKey != phaseKey) {
            lastPhaseKey = phaseKey
            val skewDiff = serverNowMs - remote.phaseStartedAtMs
            localPhaseStartMs = if (skewDiff in -2_000L..120_000L) {
                remote.phaseStartedAtMs.coerceAtMost(serverNowMs)
            } else {
                serverNowMs
            }
        }

        val elapsedSec = ((serverNowMs - localPhaseStartMs).coerceAtLeast(0L)) / 1000.0

        when (remote.phase) {
            "WAITING" -> {
                if (resetHandledRound != remote.roundNumber) {
                    resetHandledRound = remote.roundNumber
                    handleEnterWaitingPhase(remote.roundNumber, remote.targetCrashMultiplier, remote.serverSeedHash)
                }

                val remaining = (WAITING_DURATION_SEC - elapsedSec).coerceAtLeast(0.0)
                _arenaState.update { state ->
                    state.copy(
                        phase = FlightPhase.WAITING,
                        roundNumber = remote.roundNumber,
                        countdownSeconds = remaining,
                        currentMultiplier = 1.00,
                        crashPoint = remote.targetCrashMultiplier,
                        flightElapsedSec = 0.0,
                        currentSeedHash = remote.serverSeedHash,
                    )
                }

                if (remaining <= 0.0) {
                    if (canAttemptTransition("FLYING:${remote.roundNumber}", serverNowMs)) {
                        viewModelScope.launch {
                            repository.advanceLiveArenaToFlying(
                                expectedRound = remote.roundNumber,
                                houseEdgePercent = settings.houseEdgePercent,
                                maxMultiplier = settings.maxMultiplier,
                            )
                            repository.fetchLiveArenaSnapshotOnce()?.let {
                                _polledLiveArenaState.value = pickNewerArena(_polledLiveArenaState.value, it)
                            }
                        }
                    }
                    if (elapsedSec > WAITING_DURATION_SEC + 1.5) {
                        triggerActiveCloudPollIfNeeded(wallNowMs, 1500L)
                    }
                }
            }

            "FLYING" -> {
                if (takeoffHandledRound != remote.roundNumber) {
                    takeoffHandledRound = remote.roundNumber
                    handleEnterFlyingPhase(remote.roundNumber, remote.targetCrashMultiplier, remote.serverSeedHash, settings)
                }

                val rawMultiplier = exp(0.088 * elapsedSec)
                val displayMult = ((rawMultiplier * 100.0).roundToLong() / 100.0)
                    .coerceAtLeast(1.00)
                    .coerceAtMost(remote.targetCrashMultiplier)

                _arenaState.update { state ->
                    state.copy(
                        phase = FlightPhase.FLYING,
                        roundNumber = remote.roundNumber,
                        currentMultiplier = displayMult,
                        crashPoint = remote.targetCrashMultiplier,
                        flightElapsedSec = elapsedSec,
                        currentSeedHash = remote.serverSeedHash,
                    )
                }

                updateBotCashoutsForMultiplier(remote.roundNumber, remote.serverSeedHash, displayMult)
                checkAutoCashouts()
                maybeExtendFlightForBots(remote, serverNowMs)

                val crashMult = computeCrashTriggerIfReached(displayMult, remote.targetCrashMultiplier, serverNowMs)
                if (crashMult != null) {
                    if (canAttemptTransition("CRASH:${remote.roundNumber}", serverNowMs)) {
                        val realPlayersSnapshot = _arenaState.value.livePlayers.filter { !it.isBot }
                        viewModelScope.launch {
                            repository.advanceLiveArenaToCrashed(
                                expectedRound = remote.roundNumber,
                                crashMultiplier = crashMult,
                                createdByUserId = currentUserId,
                                totalPlayers = realPlayersSnapshot.size.toLong(),
                                totalBetVolume = realPlayersSnapshot.sumOf { it.betAmount },
                                totalPayoutVolume = realPlayersSnapshot.sumOf { it.payoutAmount },
                            )
                            repository.fetchLiveArenaSnapshotOnce()?.let {
                                _polledLiveArenaState.value = pickNewerArena(_polledLiveArenaState.value, it)
                            }
                        }
                    }
                    triggerActiveCloudPollIfNeeded(wallNowMs, 1500L)
                }
            }

            else -> { // CRASHED
                val finalCrash = if (remote.actualCrashMultiplier >= 1.00) {
                    remote.actualCrashMultiplier
                } else {
                    remote.targetCrashMultiplier
                }
                if (crashSettledRound != remote.roundNumber) {
                    crashSettledRound = remote.roundNumber
                    handleEnterCrashedPhase(remote.roundNumber, finalCrash, remote.serverSeedHash)
                }

                _arenaState.update { state ->
                    state.copy(
                        phase = FlightPhase.CRASHED,
                        roundNumber = remote.roundNumber,
                        currentMultiplier = finalCrash,
                        crashPoint = finalCrash,
                        currentSeedHash = remote.serverSeedHash,
                    )
                }

                if (elapsedSec >= CRASHED_DURATION_SEC) {
                    if (canAttemptTransition("NEXT:${remote.roundNumber}", serverNowMs)) {
                        viewModelScope.launch {
                            repository.advanceLiveArenaToNextRound(
                                expectedRound = remote.roundNumber,
                                houseEdgePercent = settings.houseEdgePercent,
                                maxMultiplier = settings.maxMultiplier,
                            )
                            repository.fetchLiveArenaSnapshotOnce()?.let {
                                _polledLiveArenaState.value = pickNewerArena(_polledLiveArenaState.value, it)
                            }
                        }
                    }
                    if (elapsedSec > CRASHED_DURATION_SEC + 1.5) {
                        triggerActiveCloudPollIfNeeded(wallNowMs, 1500L)
                    }
                }
            }
        }
    }

    private fun driveDeterministicFallbackRound(settings: GameSettings) {
        val nowMs = System.currentTimeMillis()
        val elapsedEpochMs = (nowMs - FALLBACK_EPOCH_MS).coerceAtLeast(0L)
        val roundNum = (elapsedEpochMs / FALLBACK_CYCLE_MS) + 1L
        val posInCycleSec = (elapsedEpochMs % FALLBACK_CYCLE_MS) / 1000.0
        val (crashPoint, seedHash) = deterministicFallbackOutcome(
            roundNumber = roundNum,
            houseEdgePercent = settings.houseEdgePercent,
            maxMultiplier = settings.maxMultiplier,
        )

        // Compute flight duration to reach crashPoint: mult = exp(0.088 * t)
        val flightSec = if (crashPoint <= 1.0) 0.1 else kotlin.math.ln(crashPoint) / 0.088
        val cappedFlightSec = flightSec.coerceAtMost(FALLBACK_MAX_FLIGHT_SEC)

        when {
            posInCycleSec < WAITING_DURATION_SEC -> {
                if (resetHandledRound != roundNum) {
                    resetHandledRound = roundNum
                    handleEnterWaitingPhase(roundNum, crashPoint, seedHash)
                }
                val remaining = (WAITING_DURATION_SEC - posInCycleSec).coerceAtLeast(0.0)
                _arenaState.update { state ->
                    state.copy(
                        phase = FlightPhase.WAITING,
                        roundNumber = roundNum,
                        countdownSeconds = remaining,
                        currentMultiplier = 1.00,
                        crashPoint = crashPoint,
                        flightElapsedSec = 0.0,
                        currentSeedHash = seedHash,
                    )
                }
            }

            posInCycleSec < WAITING_DURATION_SEC + cappedFlightSec -> {
                if (takeoffHandledRound != roundNum) {
                    takeoffHandledRound = roundNum
                    handleEnterFlyingPhase(roundNum, crashPoint, seedHash, settings)
                }
                val activeCrashPoint = if (fallbackBoostedRound == roundNum && fallbackBoostedCrash > crashPoint) {
                    fallbackBoostedCrash
                } else crashPoint
                val flyElapsed = (posInCycleSec - WAITING_DURATION_SEC).coerceAtLeast(0.0)
                val displayMult = ((exp(0.088 * flyElapsed) * 100.0).roundToLong() / 100.0)
                    .coerceIn(1.00, activeCrashPoint)
                _arenaState.update { state ->
                    state.copy(
                        phase = FlightPhase.FLYING,
                        roundNumber = roundNum,
                        currentMultiplier = displayMult,
                        crashPoint = activeCrashPoint,
                        flightElapsedSec = flyElapsed,
                        currentSeedHash = seedHash,
                    )
                }
                updateBotCashoutsForMultiplier(roundNum, seedHash, displayMult)
                checkAutoCashouts()

                val cur = _arenaState.value
                val anyRealActive = cur.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT ||
                    cur.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT
                if (hadRealBetsInRound && !anyRealActive && fallbackBoostedRound != roundNum && activeCrashPoint < 100.0) {
                    fallbackBoostedRound = roundNum
                    fallbackBoostedCrash = computeDeterministicBotShowcaseCrash(roundNum, seedHash)
                }
            }

            else -> {
                val activeCrashPoint = if (fallbackBoostedRound == roundNum && fallbackBoostedCrash > crashPoint) {
                    fallbackBoostedCrash
                } else crashPoint
                if (crashSettledRound != roundNum) {
                    crashSettledRound = roundNum
                    handleEnterCrashedPhase(roundNum, activeCrashPoint, seedHash)
                }
                _arenaState.update { state ->
                    state.copy(
                        phase = FlightPhase.CRASHED,
                        roundNumber = roundNum,
                        currentMultiplier = activeCrashPoint,
                        crashPoint = activeCrashPoint,
                        currentSeedHash = seedHash,
                    )
                }
            }
        }
    }

    private fun handleEnterWaitingPhase(roundNum: Long, crashPoint: Double, seedHash: String) {
        hadRealBetsInRound = false
        botExtensionPendingUntilMs = 0L
        _arenaState.update { state ->
            val s1 = if (state.slot1.status == SlotStatus.CASHED_OUT || state.slot1.status == SlotStatus.LOST) {
                state.slot1.copy(status = SlotStatus.IDLE, cashedOutMultiplier = 0.0, payoutAmount = 0L, queuedForRoundNumber = 0L)
            } else state.slot1
            val s2 = if (state.slot2.status == SlotStatus.CASHED_OUT || state.slot2.status == SlotStatus.LOST) {
                state.slot2.copy(status = SlotStatus.IDLE, cashedOutMultiplier = 0.0, payoutAmount = 0L, queuedForRoundNumber = 0L)
            } else state.slot2
            state.copy(
                phase = FlightPhase.WAITING,
                roundNumber = roundNum,
                countdownSeconds = WAITING_DURATION_SEC,
                currentMultiplier = 1.00,
                crashPoint = crashPoint,
                flightElapsedSec = 0.0,
                currentSeedHash = seedHash,
                slot1 = s1,
                slot2 = s2,
                notification = null,
            )
        }
        syncMergedLivePlayers(remoteLiveBetsState.value)

        if (_arenaState.value.slot1.autoMode && _arenaState.value.slot1.status == SlotStatus.IDLE) {
            placeBetInSlot(1)
        }
        if (_arenaState.value.slot2.autoMode && _arenaState.value.slot2.status == SlotStatus.IDLE) {
            placeBetInSlot(2)
        }
    }

    private fun handleEnterFlyingPhase(
        roundNum: Long,
        crashPoint: Double,
        seedHash: String,
        settings: GameSettings,
    ) {
        _arenaState.update { state ->
            val s1 = if (state.slot1.status == SlotStatus.QUEUED_NEXT_ROUND &&
                (state.slot1.queuedForRoundNumber == 0L || state.slot1.queuedForRoundNumber <= roundNum)
            ) {
                state.slot1.copy(status = SlotStatus.ACTIVE_IN_FLIGHT, queuedForRoundNumber = roundNum)
            } else state.slot1
            val s2 = if (state.slot2.status == SlotStatus.QUEUED_NEXT_ROUND &&
                (state.slot2.queuedForRoundNumber == 0L || state.slot2.queuedForRoundNumber <= roundNum)
            ) {
                state.slot2.copy(status = SlotStatus.ACTIVE_IN_FLIGHT, queuedForRoundNumber = roundNum)
            } else state.slot2
            state.copy(
                phase = FlightPhase.FLYING,
                roundNumber = roundNum,
                currentMultiplier = 1.00,
                crashPoint = crashPoint,
                flightElapsedSec = 0.0,
                currentSeedHash = seedHash,
                slot1 = s1,
                slot2 = s2,
                notification = null,
            )
        }

        recomputeRealUserPoolMetrics(roundNum, settings)
    }

    private fun recomputeRealUserPoolMetrics(roundNum: Long, settings: GameSettings) {
        val state = _arenaState.value
        val realPlayers = state.livePlayers.filter { !it.isBot }
        val preTakeoffPool = realPlayers.sumOf { it.betAmount }
        val retentionRatio = settings.houseEdgePercent.coerceIn(1.0, 50.0) / 100.0
        val minHouseRetention = ceil(preTakeoffPool * retentionRatio).toLong()
        currentRoundPoolSize = preTakeoffPool
        currentRoundPayoutCap = (preTakeoffPool - minHouseRetention).coerceAtLeast(0L)
        currentRoundDistinctRealPlayers = realPlayers
            .map { it.id.substringAfter('_').substringBeforeLast('_') }
            .distinct()
            .size
        hadRealBetsInRound = realPlayers.isNotEmpty() ||
            remoteLiveBetsState.value.any { it.roundNumber == roundNum } ||
            state.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT ||
            state.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT
        poolCapForcedCrash = false
    }

    private fun handleEnterCrashedPhase(roundNum: Long, finalCrash: Double, seedHash: String) {
        val snapshot = _arenaState.value
        val lostSlot1 = snapshot.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT
        val lostSlot2 = snapshot.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT

        _arenaState.update { state ->
            val s1 = if (lostSlot1) state.slot1.copy(status = SlotStatus.LOST) else state.slot1
            val s2 = if (lostSlot2) state.slot2.copy(status = SlotStatus.LOST) else state.slot2
            val lossSum = (if (lostSlot1) s1.betAmount else 0L) + (if (lostSlot2) s2.betAmount else 0L)
            val lossNotif = if (lossSum > 0L) {
                GameNotification(
                    id = System.nanoTime(),
                    title = "Flew Away @ ${formatMultiplier(finalCrash)}",
                    subtitle = "Lost ${formatCredits(lossSum)} this flight",
                    isWin = false,
                )
            } else state.notification

            val pill = RoundHistoryPill(roundNum, finalCrash, seedHash)
            val nextHistory = if (state.recentRounds.any { it.roundNumber == roundNum }) {
                state.recentRounds
            } else {
                (listOf(pill) + state.recentRounds).take(24)
            }

            state.copy(
                phase = FlightPhase.CRASHED,
                roundNumber = roundNum,
                currentMultiplier = finalCrash,
                crashPoint = finalCrash,
                slot1 = s1,
                slot2 = s2,
                notification = lossNotif,
                recentRounds = nextHistory,
            )
        }

        if (lostSlot1 || lostSlot2 || !repository.isCloudSyncEnabled) {
            viewModelScope.launch {
                if (lostSlot1) {
                    repository.recordBet(
                        BetRecord(
                            userId = currentUserId,
                            roundNumber = roundNum,
                            slotIndex = 1L,
                            betAmount = snapshot.slot1.betAmount,
                            autoBet = snapshot.slot1.autoMode,
                            autoCashoutTarget = if (snapshot.slot1.autoCashoutEnabled) snapshot.slot1.autoCashoutTarget else 0.0,
                            cashoutMultiplier = 0.0,
                            crashMultiplier = finalCrash,
                            payoutAmount = 0L,
                            netProfit = -snapshot.slot1.betAmount,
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
                            betAmount = snapshot.slot2.betAmount,
                            autoBet = snapshot.slot2.autoMode,
                            autoCashoutTarget = if (snapshot.slot2.autoCashoutEnabled) snapshot.slot2.autoCashoutTarget else 0.0,
                            cashoutMultiplier = 0.0,
                            crashMultiplier = finalCrash,
                            payoutAmount = 0L,
                            netProfit = -snapshot.slot2.betAmount,
                            outcome = BetOutcome.LOST.name,
                        )
                    )
                }
                if (!repository.isCloudSyncEnabled) {
                    val realPlayers = _arenaState.value.livePlayers.filter { !it.isBot }
                    repository.recordCompletedRound(
                        GameRound(
                            createdByUserId = currentUserId,
                            roundNumber = roundNum,
                            crashMultiplier = finalCrash,
                            serverSeedHash = seedHash,
                            totalPlayers = realPlayers.size.toLong(),
                            totalBetVolume = realPlayers.sumOf { it.betAmount },
                            totalPayoutVolume = realPlayers.sumOf { it.payoutAmount },
                        )
                    )
                }
            }
        }
    }

    private fun checkAutoCashouts() {
        val curBefore = _arenaState.value
        if (curBefore.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT &&
            curBefore.slot1.autoCashoutEnabled &&
            curBefore.currentMultiplier >= curBefore.slot1.autoCashoutTarget
        ) {
            cashOutSlot(1, overrideMultiplier = curBefore.slot1.autoCashoutTarget)
        }
        val curAfterS1 = _arenaState.value
        if (curAfterS1.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT &&
            curAfterS1.slot2.autoCashoutEnabled &&
            curAfterS1.currentMultiplier >= curAfterS1.slot2.autoCashoutTarget
        ) {
            cashOutSlot(2, overrideMultiplier = curAfterS1.slot2.autoCashoutTarget)
        }
    }

    private fun hasOtherRealUncashedBets(
        roundNum: Long,
        excludedBetId: String,
        excludedSlotIndex: Int,
        state: GameArenaUiState,
    ): Boolean {
        val localOtherActive =
            (excludedSlotIndex != 1 && state.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT) ||
                (excludedSlotIndex != 2 && state.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT)
        if (localOtherActive) return true
        return remoteLiveBetsState.value.any {
            it.roundNumber == roundNum && it.id != excludedBetId && it.cashedOutAt == null
        }
    }

    private fun hasAnyRealUncashedBets(state: GameArenaUiState): Boolean {
        if (state.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT ||
            state.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT
        ) {
            return true
        }
        return remoteLiveBetsState.value.any {
            it.roundNumber == state.roundNumber && it.cashedOutAt == null
        }
    }

    private fun maybeExtendFlightForBots(remote: LiveArenaState, nowMs: Long) {
        if (remote.targetCrashMultiplier >= 100.0) return
        if (botExtensionAttemptedRound == remote.roundNumber) return
        val cur = _arenaState.value
        val realBets = remoteLiveBetsState.value.filter { it.roundNumber == remote.roundNumber }
        val localRealActiveOrCashed = cur.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT ||
            cur.slot1.status == SlotStatus.CASHED_OUT ||
            cur.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT ||
            cur.slot2.status == SlotStatus.CASHED_OUT
        val hadReal = hadRealBetsInRound || realBets.isNotEmpty() || localRealActiveOrCashed
        val anyRealUncashed = hasAnyRealUncashedBets(cur)
        val shouldExtendForAllCashedOut = hadReal && !anyRealUncashed
        val shouldExtendForBotShowcase = !hadReal && (remote.roundNumber % 3L == 0L)

        if (shouldExtendForAllCashedOut || shouldExtendForBotShowcase) {
            botExtensionAttemptedRound = remote.roundNumber
            botExtensionPendingUntilMs = nowMs + 1400L
            val boostedTarget = computeDeterministicBotShowcaseCrash(remote.roundNumber, remote.serverSeedHash)
            viewModelScope.launch {
                repository.extendLiveArenaForBots(remote.roundNumber, boostedTarget)
            }
        }
    }

    private fun computeCrashTriggerIfReached(
        displayMult: Double,
        targetCrash: Double,
        nowMs: Long,
    ): Double? {
        if (targetCrash < 100.0 && nowMs < botExtensionPendingUntilMs) {
            return null
        }
        if (displayMult >= targetCrash) return targetCrash

        val cur = _arenaState.value
        val anyRealActive = hasAnyRealUncashedBets(cur)
        if (!anyRealActive) {
            poolCapForcedCrash = false
            return null
        }
        if (poolCapForcedCrash) return displayMult

        if (currentRoundDistinctRealPlayers >= 2 && currentRoundPoolSize > 0L) {
            val realPlayers = cur.livePlayers.filter { !it.isBot }
            val paidRealNow = realPlayers.sumOf { it.payoutAmount }
            val activeUserStake =
                (if (cur.slot1.status == SlotStatus.ACTIVE_IN_FLIGHT) cur.slot1.betAmount else 0L) +
                    (if (cur.slot2.status == SlotStatus.ACTIVE_IN_FLIGHT) cur.slot2.betAmount else 0L)
            if (paidRealNow > 0L && (
                    paidRealNow >= currentRoundPayoutCap ||
                        (activeUserStake > 0L && (paidRealNow + (activeUserStake * displayMult).roundToLong()) > currentRoundPayoutCap)
                    )
            ) {
                return displayMult
            }
        }
        return null
    }

    private fun canAttemptTransition(key: String, nowMs: Long): Boolean {
        if (lastTransitionKey == key && (nowMs - lastTransitionAttemptAtMs) < 1500L) {
            return false
        }
        lastTransitionKey = key
        lastTransitionAttemptAtMs = nowMs
        return true
    }

    private fun getOrBuildBotPlayers(roundNumber: Long, seedHash: String): List<LivePlayerEntry> {
        val key = "$roundNumber:$seedHash"
        if (cachedBotKey == key && cachedBotPlayers.size == BOT_PLAYER_COUNT) {
            return cachedBotPlayers
        }
        val built = generateDeterministicBotPlayers(roundNumber, seedHash)
        cachedBotKey = key
        cachedBotPlayers = built
        return built
    }

    private fun updateBotCashoutsForMultiplier(roundNumber: Long, seedHash: String, displayMult: Double) {
        val currentBots = getOrBuildBotPlayers(roundNumber, seedHash)
        var changed = false
        val updatedBots = currentBots.map { bot ->
            if (bot.cashedOutAt == null && displayMult >= bot.targetCashout) {
                changed = true
                bot.copy(
                    cashedOutAt = bot.targetCashout,
                    payoutAmount = (bot.betAmount * bot.targetCashout).roundToLong(),
                )
            } else bot
        }
        if (changed) {
            cachedBotPlayers = updatedBots
            syncMergedLivePlayers(remoteLiveBetsState.value)
        }
    }

    private fun syncMergedLivePlayers(remoteBets: List<LiveBetRecord>) {
        _arenaState.update { state ->
            val currentRound = state.roundNumber
            val realEntries = remoteBets
                .filter { it.roundNumber == currentRound }
                .map { bet ->
                    LivePlayerEntry(
                        id = bet.id,
                        playerName = bet.playerName,
                        betAmount = bet.betAmount,
                        targetCashout = bet.autoCashoutTarget,
                        cashedOutAt = bet.cashedOutAt,
                        payoutAmount = bet.payoutAmount,
                        isCurrentUser = bet.userId == currentUserId,
                        isBot = false,
                    )
                }
                .toMutableList()

            val profileName = lastSyncedProfile?.displayName ?: "You"
            listOf(state.slot1, state.slot2).forEach { slot ->
                val isForCurrent = (slot.status == SlotStatus.QUEUED_NEXT_ROUND ||
                    slot.status == SlotStatus.ACTIVE_IN_FLIGHT ||
                    slot.status == SlotStatus.CASHED_OUT) &&
                    (slot.queuedForRoundNumber == currentRound ||
                        (slot.queuedForRoundNumber == 0L && slot.status == SlotStatus.ACTIVE_IN_FLIGHT))
                if (isForCurrent) {
                    val expectedId = "${currentRound}_${currentUserId}_${slot.slotIndex}"
                    if (realEntries.none { it.id == expectedId }) {
                        realEntries += LivePlayerEntry(
                            id = expectedId,
                            playerName = "$profileName (S${slot.slotIndex})",
                            betAmount = slot.betAmount,
                            targetCashout = if (slot.autoCashoutEnabled) slot.autoCashoutTarget else 999.0,
                            cashedOutAt = if (slot.status == SlotStatus.CASHED_OUT) slot.cashedOutMultiplier else null,
                            payoutAmount = if (slot.status == SlotStatus.CASHED_OUT) slot.payoutAmount else 0L,
                            isCurrentUser = true,
                            isBot = false,
                        )
                    }
                }
            }

            val botEntries = getOrBuildBotPlayers(currentRound, state.currentSeedHash)
            val merged = (realEntries + botEntries).sortedWith(
                compareByDescending<LivePlayerEntry> { it.isCurrentUser }
                    .thenByDescending { !it.isBot }
                    .thenByDescending { it.betAmount }
            )
            state.copy(livePlayers = merged)
        }
        if (_arenaState.value.phase == FlightPhase.FLYING) {
            recomputeRealUserPoolMetrics(_arenaState.value.roundNumber, settingsState.value)
        }
    }

    private class Mulberry32(seed: Int) {
        private var a: Int = seed
        fun nextDouble(): Double {
            a += 0x6D2B79F5
            var t = a
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + ((t xor (t ushr 7)) * (t or 61)))
            val unsigned = (t xor (t ushr 14)).toLong() and 0xFFFFFFFFL
            return unsigned.toDouble() / 4294967296.0
        }

        fun nextInt(bound: Int): Int = ((nextDouble() * bound).toInt()).coerceIn(0, bound - 1)
    }

    private fun computeDeterministicBotShowcaseCrash(roundNumber: Long, seedHash: String): Double {
        val hex = sha256Hex("BOT_SHOWCASE:$roundNumber:$seedHash").take(8)
        val bits = (hex.toLongOrNull(16) ?: 5000L)
        val frac = (bits % 14096L) / 100.0
        return ((105.0 + frac) * 100.0).roundToLong() / 100.0
    }

    private fun generateDeterministicBotPlayers(roundNumber: Long, seedHash: String): List<LivePlayerEntry> {
        val seedHex = sha256Hex("BOTS:$roundNumber:$seedHash").take(8)
        val seedInt = (seedHex.toLongOrNull(16) ?: 1337L).toInt()
        val rng = Mulberry32(seedInt)

        val betPool = longArrayOf(
            50L, 80L, 100L, 100L, 120L, 150L, 200L, 200L, 250L, 300L,
            350L, 450L, 500L, 500L, 680L, 750L, 1000L, 1200L, 1500L,
            2000L, 2500L, 3500L, 5000L, 7500L, 10000L
        )
        val baseNames = arrayOf(
            "Rafi_77", "SakibBD", "Nadia_X", "Tanvir99", "MehediPro",
            "Arif_King", "Siam24", "Faysal_01", "Mitu_BD", "ShakilX",
            "Hasan_VIP", "Sumon99", "Tarek_Jet", "RonyBD", "Nusrat_K",
            "Imran_Pro", "Jihad77", "Kawsar_X", "Babu_007", "Shuvo_99",
            "Ashik_BD", "Farhan88", "Mim_24", "RakibPro", "Sohel_07",
            "FahimX", "Sadia_99", "Monir_BD", "Noman_VIP", "Alamin77",
            "Liton_22", "Kader_X", "Emon_BD", "RashedPro", "Tania_09",
            "Jony_88", "NasirBD", "Kamal_VIP", "Pappu_77", "Sajib_X",
            "Munna99", "Rana_BD", "Zihad_Pro", "Biplob_01", "Mizan_88",
            "Arman_BD", "Sabina_X", "Habib77", "YasinPro", "BD_Tiger"
        )

        return List(BOT_PLAYER_COUNT) { idx ->
            val bet = betPool[rng.nextInt(betPool.size)].coerceIn(50L, 10000L)
            val rawTarget = when {
                idx < 105 -> 1.12 + rng.nextDouble() * 3.38
                idx < 160 -> 4.50 + rng.nextDouble() * 20.50
                idx < 185 -> 25.00 + rng.nextDouble() * 70.00
                else -> 100.00 + rng.nextDouble() * 145.95
            }
            val target = ((rawTarget * 100.0).roundToLong() / 100.0).coerceIn(1.10, 245.95)
            val base = baseNames[idx % baseNames.size]
            val name = if (idx < baseNames.size) base else "${base}_${10 + idx}"
            LivePlayerEntry(
                id = "bot_${roundNumber}_$idx",
                playerName = name,
                betAmount = bet,
                targetCashout = target,
                cashedOutAt = null,
                payoutAmount = 0L,
                isCurrentUser = false,
                isBot = true,
            )
        }
    }

    private fun deterministicFallbackOutcome(
        roundNumber: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ): Pair<Double, String> {
        val hashHex = sha256Hex("GLOBAL_AVIATOR_ROUND_SEED:$roundNumber")
        val shortHash = hashHex.take(16)
        val rawBits = hashHex.take(8).toLongOrNull(16) ?: 500000L
        val u = ((abs(rawBits) % 9998L) + 1L) / 10000.0
        val edgeFraction = houseEdgePercent.coerceIn(1.0, 50.0) / 100.0
        val edgeFactor = (1.0 - edgeFraction).coerceIn(0.50, 0.99)
        val raw = if (u < edgeFraction) {
            1.00
        } else {
            (edgeFactor / (1.0 - u)).coerceIn(1.01, maxMultiplier)
        }
        val rounded = (round(raw * 100.0) / 100.0).coerceIn(1.00, maxMultiplier)
        return rounded to shortHash
    }

    private fun postMessage(message: String) {
        _arenaState.update {
            it.copy(
                transientMessage = message,
                transientMessageId = System.nanoTime(),
            )
        }
    }

    private companion object {
        const val TAG = "GameVM"
        const val BOT_PLAYER_COUNT = 200
        const val WAITING_DURATION_SEC = 4.8
        const val CRASHED_DURATION_SEC = 3.0
        const val FALLBACK_EPOCH_MS = 1_735_689_600_000L // 2025-01-01T00:00:00Z
        const val FALLBACK_CYCLE_MS = 22_000L
        const val FALLBACK_MAX_FLIGHT_SEC = 14.2
    }
}
