package com.example.data

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.roundToLong

enum class ScheduledPhase {
    WAITING,
    FLYING,
    CRASHED,
}

data class ScheduledRoundSlot(
    val roundNumber: Long,
    val startOffsetMs: Long,
    val waitingMs: Long,
    val flightMs: Long,
    val crashedMs: Long,
    val crashPoint: Double,
    val seedHash: String,
) {
    val totalMs: Long get() = waitingMs + flightMs + crashedMs
    val endOffsetMs: Long get() = startOffsetMs + totalMs
}

data class ScheduledHistoryEntry(
    val roundNumber: Long,
    val crashMultiplier: Double,
    val seedHash: String,
)

data class ScheduledArenaSnapshot(
    val roundNumber: Long,
    val phase: ScheduledPhase,
    val countdownSeconds: Double,
    val currentMultiplier: Double,
    val crashPoint: Double,
    val flightElapsedSec: Double,
    val seedHash: String,
    val completedHistory: List<ScheduledHistoryEntry>,
)

/**
 * Deterministic, quota-free global Aviator round schedule.
 * Both Android and Web compute the exact same roundNumber, phase, multiplier, and history
 * from calibrated UTC server time without requiring continuous Firestore round writes/polls.
 */
object AviatorRoundSchedule {
    const val EPOCH_MS = 1_735_689_600_000L // 2025-01-01T00:00:00Z
    const val BLOCK_DURATION_MS = 900_000L // 15-minute deterministic blocks
    const val ROUNDS_PER_BLOCK = 120L
    const val WAITING_DURATION_SEC = 4.8
    const val CRASHED_DURATION_SEC = 3.0
    const val WAITING_MS = 4_800L
    const val CRASHED_MS = 3_000L
    const val MIN_FLIGHT_MS = 200L
    const val GROWTH_RATE = 0.088

    private var cachedKey: String = ""
    private var cachedBlockRounds: List<ScheduledRoundSlot> = emptyList()

    fun computeAt(
        serverNowMs: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
        historyLimit: Int = 24,
    ): ScheduledArenaSnapshot {
        val elapsedSinceEpoch = (serverNowMs - EPOCH_MS).coerceAtLeast(0L)
        val blockIdx = elapsedSinceEpoch / BLOCK_DURATION_MS
        val offsetInBlock = elapsedSinceEpoch % BLOCK_DURATION_MS

        val safeEdge = ((houseEdgePercent.coerceIn(1.0, 50.0) * 10.0).roundToLong()) / 10.0
        val safeMax = ((maxMultiplier.coerceIn(5.0, 10000.0) * 10.0).roundToLong()) / 10.0

        val blockRounds = getOrBuildBlock(blockIdx, safeEdge, safeMax)
        val activeIndex = findRoundIndex(blockRounds, offsetInBlock)
        val current = blockRounds[activeIndex]
        val posInRoundMs = (offsetInBlock - current.startOffsetMs).coerceAtLeast(0L)

        val completed = mutableListOf<ScheduledHistoryEntry>()
        for (i in activeIndex - 1 downTo 0) {
            val r = blockRounds[i]
            completed.add(ScheduledHistoryEntry(r.roundNumber, r.crashPoint, r.seedHash))
            if (completed.size >= historyLimit) break
        }
        if (completed.size < historyLimit && blockIdx > 0L) {
            val prevRounds = buildBlock(blockIdx - 1L, safeEdge, safeMax)
            for (i in prevRounds.lastIndex downTo 0) {
                val r = prevRounds[i]
                completed.add(ScheduledHistoryEntry(r.roundNumber, r.crashPoint, r.seedHash))
                if (completed.size >= historyLimit) break
            }
        }

        return when {
            posInRoundMs < current.waitingMs -> {
                val remainingSec = ((current.waitingMs - posInRoundMs).coerceAtLeast(0L)) / 1000.0
                ScheduledArenaSnapshot(
                    roundNumber = current.roundNumber,
                    phase = ScheduledPhase.WAITING,
                    countdownSeconds = remainingSec,
                    currentMultiplier = 1.00,
                    crashPoint = current.crashPoint,
                    flightElapsedSec = 0.0,
                    seedHash = current.seedHash,
                    completedHistory = completed,
                )
            }
            posInRoundMs < current.waitingMs + current.flightMs -> {
                val flyElapsedSec = (posInRoundMs - current.waitingMs).coerceAtLeast(0L) / 1000.0
                val rawMult = exp(GROWTH_RATE * flyElapsedSec)
                val displayMult = ((round(rawMult * 100.0)) / 100.0)
                    .coerceIn(1.00, current.crashPoint)
                ScheduledArenaSnapshot(
                    roundNumber = current.roundNumber,
                    phase = ScheduledPhase.FLYING,
                    countdownSeconds = 0.0,
                    currentMultiplier = displayMult,
                    crashPoint = current.crashPoint,
                    flightElapsedSec = flyElapsedSec,
                    seedHash = current.seedHash,
                    completedHistory = completed,
                )
            }
            else -> {
                ScheduledArenaSnapshot(
                    roundNumber = current.roundNumber,
                    phase = ScheduledPhase.CRASHED,
                    countdownSeconds = 0.0,
                    currentMultiplier = current.crashPoint,
                    crashPoint = current.crashPoint,
                    flightElapsedSec = current.flightMs / 1000.0,
                    seedHash = current.seedHash,
                    completedHistory = completed,
                )
            }
        }
    }

    @Synchronized
    private fun getOrBuildBlock(
        blockIdx: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ): List<ScheduledRoundSlot> {
        val key = "$blockIdx:$houseEdgePercent:$maxMultiplier"
        if (cachedKey == key && cachedBlockRounds.isNotEmpty()) {
            return cachedBlockRounds
        }
        val built = buildBlock(blockIdx, houseEdgePercent, maxMultiplier)
        cachedKey = key
        cachedBlockRounds = built
        return built
    }

    private fun buildBlock(
        blockIdx: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ): List<ScheduledRoundSlot> {
        val rounds = ArrayList<ScheduledRoundSlot>(80)
        val baseRound = blockIdx * ROUNDS_PER_BLOCK + 1L
        var cursorMs = 0L
        var localIdx = 0L

        while (cursorMs < BLOCK_DURATION_MS) {
            val roundNum = baseRound + localIdx
            val (baseCrash, seedHash) = deterministicOutcome(roundNum, houseEdgePercent, maxMultiplier)
            val baseFlightMs = if (baseCrash <= 1.00) {
                MIN_FLIGHT_MS
            } else {
                round((ln(baseCrash) / GROWTH_RATE) * 1000.0).toLong().coerceAtLeast(MIN_FLIGHT_MS)
            }
            val fullRoundMs = WAITING_MS + baseFlightMs + CRASHED_MS
            val remainingMs = BLOCK_DURATION_MS - cursorMs

            when {
                fullRoundMs <= remainingMs -> {
                    rounds.add(
                        ScheduledRoundSlot(
                            roundNumber = roundNum,
                            startOffsetMs = cursorMs,
                            waitingMs = WAITING_MS,
                            flightMs = baseFlightMs,
                            crashedMs = CRASHED_MS,
                            crashPoint = baseCrash,
                            seedHash = seedHash,
                        )
                    )
                    cursorMs += fullRoundMs
                }
                remainingMs >= WAITING_MS + MIN_FLIGHT_MS + CRASHED_MS -> {
                    val fitFlightMs = remainingMs - WAITING_MS - CRASHED_MS
                    val fitCrash = ((round(exp(GROWTH_RATE * (fitFlightMs / 1000.0)) * 100.0)) / 100.0)
                        .coerceIn(1.00, maxMultiplier)
                    rounds.add(
                        ScheduledRoundSlot(
                            roundNumber = roundNum,
                            startOffsetMs = cursorMs,
                            waitingMs = WAITING_MS,
                            flightMs = fitFlightMs,
                            crashedMs = CRASHED_MS,
                            crashPoint = fitCrash,
                            seedHash = seedHash,
                        )
                    )
                    cursorMs = BLOCK_DURATION_MS
                }
                else -> {
                    if (rounds.isNotEmpty()) {
                        val last = rounds[rounds.lastIndex]
                        rounds[rounds.lastIndex] = last.copy(crashedMs = last.crashedMs + remainingMs)
                    }
                    cursorMs = BLOCK_DURATION_MS
                }
            }
            localIdx++
        }
        return rounds
    }

    private fun findRoundIndex(rounds: List<ScheduledRoundSlot>, offsetInBlock: Long): Int {
        var lo = 0
        var hi = rounds.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val item = rounds[mid]
            when {
                offsetInBlock < item.startOffsetMs -> hi = mid - 1
                offsetInBlock >= item.endOffsetMs -> lo = mid + 1
                else -> return mid
            }
        }
        return rounds.lastIndex.coerceAtLeast(0)
    }

    fun deterministicOutcome(
        roundNumber: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ): Pair<Double, String> {
        val hashHex = sha256Hex("GLOBAL_AVIATOR_ROUND_SEED:$roundNumber")
        val shortHash = hashHex.take(16)
        val rawBits = hashHex.take(8).toLongOrNull(16) ?: 500000L
        val safeMax = maxMultiplier.coerceIn(5.0, 10000.0)

        // Every 5th round showcases a high bot flight (105x - 245.95x) identically on all devices
        if (roundNumber % 5L == 0L && safeMax >= 105.0) {
            val frac = (rawBits % 14096L) / 100.0
            val megaCrash = (round((105.0 + frac).coerceAtMost(safeMax) * 100.0) / 100.0)
                .coerceIn(105.0, safeMax)
            return megaCrash to shortHash
        }

        val u = ((rawBits % 9998L) + 1L) / 10000.0
        val edgeFraction = houseEdgePercent.coerceIn(1.0, 50.0) / 100.0
        val edgeFactor = (1.0 - edgeFraction).coerceIn(0.50, 0.99)
        val raw = if (u < edgeFraction) {
            1.00
        } else {
            (edgeFactor / (1.0 - u)).coerceIn(1.01, safeMax)
        }
        val rounded = (round(raw * 100.0) / 100.0).coerceIn(1.00, safeMax)
        return rounded to shortHash
    }
}
