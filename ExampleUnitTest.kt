package com.example

import com.example.data.AccountStatus
import com.example.data.AviatorDao
import com.example.data.AviatorRepository
import com.example.data.AviatorRoundSchedule
import com.example.data.BetRecord
import com.example.data.GameRound
import com.example.data.GameSettings
import com.example.data.HouseLedgerTotals
import com.example.data.ScheduledPhase
import com.example.data.UserProfile
import com.example.data.WalletTransaction
import com.example.data.WalletTxStatus
import com.example.data.WalletTxType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    private class FakeAviatorDao : AviatorDao {
        private val users = MutableStateFlow<List<UserProfile>>(emptyList())
        private val bets = MutableStateFlow<List<BetRecord>>(emptyList())
        private val rounds = MutableStateFlow<List<GameRound>>(emptyList())
        private val txs = MutableStateFlow<List<WalletTransaction>>(emptyList())
        private val settings = MutableStateFlow<GameSettings?>(null)
        private var nextId = 1L

        override fun observeUserById(userId: String): Flow<UserProfile?> =
            users.map { list -> list.firstOrNull { it.userId == userId } }

        override suspend fun getUserById(userId: String): UserProfile? =
            users.value.firstOrNull { it.userId == userId }

        override suspend fun getUserByPhone(phoneNumber: String): UserProfile? =
            users.value.firstOrNull { it.phoneNumber == phoneNumber }

        override fun observeAllUsers(): Flow<List<UserProfile>> = users

        override suspend fun insertUser(user: UserProfile) {
            users.value = users.value + user
        }

        override suspend fun updateUser(user: UserProfile) {
            users.value = users.value.map { if (it.userId == user.userId) user else it }
        }

        override fun observeUserBets(userId: String): Flow<List<BetRecord>> =
            bets.map { list -> list.filter { it.userId == userId } }

        override fun observeAllBets(): Flow<List<BetRecord>> = bets

        override suspend fun insertBet(bet: BetRecord) {
            bets.value = bets.value + bet.copy(id = nextId++)
        }

        override fun observeUserRounds(userId: String): Flow<List<GameRound>> =
            rounds.map { list -> list.filter { it.createdByUserId == userId } }

        override fun observeAllRounds(): Flow<List<GameRound>> = rounds

        override suspend fun insertRound(round: GameRound) {
            rounds.value = rounds.value + round.copy(id = nextId++)
        }

        override fun observeUserTransactions(userId: String): Flow<List<WalletTransaction>> =
            txs.map { list -> list.filter { it.userId == userId } }

        override fun observeAllTransactions(): Flow<List<WalletTransaction>> = txs

        override suspend fun getTransactionById(txId: Long): WalletTransaction? =
            txs.value.firstOrNull { it.id == txId }

        override suspend fun insertTransaction(tx: WalletTransaction) {
            txs.value = txs.value + tx.copy(id = nextId++)
        }

        override suspend fun updateTransaction(tx: WalletTransaction) {
            txs.value = txs.value.map { if (it.id == tx.id) tx else it }
        }

        override fun observeGameSettings(): Flow<GameSettings?> = settings

        override suspend fun getGameSettings(): GameSettings? = settings.value

        override suspend fun upsertGameSettings(settings: GameSettings) {
            this.settings.value = settings
        }

        override fun observeHouseLedger(): Flow<HouseLedgerTotals> =
            users.map { list ->
                HouseLedgerTotals(
                    totalWagered = list.sumOf { it.totalWagered },
                    totalWon = list.sumOf { it.totalWon },
                )
            }
    }

    @Test
    fun `default game settings enforce 95 percent win payout and 5 percent house profit`() {
        val defaults = GameSettings()
        assertEquals(5.0, defaults.houseEdgePercent, 0.001)
        assertEquals(95.0, defaults.playerPayoutPercent, 0.001)
    }

    @Test
    fun `phone and 6-digit password registration and login work without gmail`() = runTest {
        val repository = AviatorRepository(FakeAviatorDao())

        val reservedAdmin = repository.loginOrRegisterUser("admin", "123456", "Fake", isRegisterMode = true)
        assertTrue(reservedAdmin.isFailure)

        val invalidPin = repository.loginOrRegisterUser("01711223344", "1234", "Raton", isRegisterMode = true)
        assertTrue(invalidPin.isFailure)

        val registered = repository.loginOrRegisterUser("01711223344", "123456", "Raton", isRegisterMode = true)
        assertTrue(registered.isSuccess)
        val user = registered.getOrThrow()
        assertEquals("01711223344", user.phoneNumber)
        assertEquals(AccountStatus.ACTIVE, user.parsedStatus)

        val wrongPassword = repository.loginOrRegisterUser("01711223344", "654321", "", isRegisterMode = false)
        assertTrue(wrongPassword.isFailure)

        val loggedIn = repository.loginOrRegisterUser("01711223344", "123456", "", isRegisterMode = false)
        assertTrue(loggedIn.isSuccess)
        assertEquals(user.userId, loggedIn.getOrThrow().userId)
    }

    @Test
    fun `admin configures bkash and nagad numbers and processes user withdrawal`() = runTest {
        val repository = AviatorRepository(FakeAviatorDao())
        assertFalse(repository.verifyAdminPassword("wrong"))
        assertFalse(repository.verifyAdminPassword("2026"))
        assertTrue(repository.verifyAdminPassword("Rsm321rsm@#"))

        val saved = repository.adminSaveGameSettings(
            GameSettings(
                bkashNumber = "01712345678",
                nagadNumber = "01887654321",
                houseEdgePercent = 20.0,
            )
        )
        assertTrue(saved.isSuccess)
        val settings = repository.observeGameSettings().first()
        assertEquals("01712345678", settings.bkashNumber)
        assertEquals("01887654321", settings.nagadNumber)

        val user = repository.loginOrRegisterUser("01899887766", "654321", "Nadia", isRegisterMode = true).getOrThrow()
        assertEquals(0L, user.virtualBalance)
        assertFalse(settings.maintenanceMode)

        // Withdrawing at 0 balance should be rejected
        val zeroWithdraw = repository.submitWalletRequest(
            userId = user.userId,
            userName = user.displayName,
            type = WalletTxType.WITHDRAWAL,
            amount = 2000L,
            method = "bKash",
            accountNumber = "01755443322",
            referenceNote = "Personal bKash",
        )
        assertTrue(zeroWithdraw.isFailure)

        // User submits Deposit with TrxID and Admin approves 10000L balance
        val initialDeposit = repository.submitWalletRequest(
            userId = user.userId,
            userName = user.displayName,
            type = WalletTxType.DEPOSIT,
            amount = 10000L,
            method = "bKash",
            accountNumber = "01755443322",
            transactionId = "BKA_INIT_01",
            referenceNote = "Initial deposit",
        )
        assertTrue(initialDeposit.isSuccess)
        val pendingInitial = repository.observeAllTransactions().first().first()
        assertTrue(repository.adminProcessTransaction(pendingInitial, approve = true, adminNote = "Approved").isSuccess)
        assertEquals(10000L, repository.observeUserProfile(user.userId).first()!!.virtualBalance)

        // Invalid Nagad number should be rejected
        val invalidWithdraw = repository.submitWalletRequest(
            userId = user.userId,
            userName = user.displayName,
            type = WalletTxType.WITHDRAWAL,
            amount = 2000L,
            method = "Nagad",
            accountNumber = "123",
            referenceNote = "Withdraw to Nagad",
        )
        assertTrue(invalidWithdraw.isFailure)

        // Valid bKash withdrawal
        val validWithdraw = repository.submitWalletRequest(
            userId = user.userId,
            userName = user.displayName,
            type = WalletTxType.WITHDRAWAL,
            amount = 2000L,
            method = "bKash",
            accountNumber = "01755443322",
            referenceNote = "Personal bKash",
        )
        assertTrue(validWithdraw.isSuccess)

        val allAfterWithdraw = repository.observeAllTransactions().first()
        val pendingWithdraw = allAfterWithdraw.first { it.parsedType == WalletTxType.WITHDRAWAL }
        assertEquals("bKash", pendingWithdraw.method)
        assertEquals("01755443322", pendingWithdraw.accountNumber)
        assertEquals(WalletTxStatus.PENDING, pendingWithdraw.parsedStatus)

        val approved = repository.adminProcessTransaction(pendingWithdraw, approve = true, adminNote = "Sent via bKash")
        assertTrue(approved.isSuccess)
        assertEquals(8000L, repository.observeUserProfile(user.userId).first()!!.virtualBalance)

        // Deposit requires Transaction ID (TrxID)
        val missingTrxId = repository.submitWalletRequest(
            userId = user.userId,
            userName = user.displayName,
            type = WalletTxType.DEPOSIT,
            amount = 1000L,
            method = "bKash",
            accountNumber = "01755443322",
            transactionId = "",
            referenceNote = "Deposit",
        )
        assertTrue(missingTrxId.isFailure)

        val validDeposit = repository.submitWalletRequest(
            userId = user.userId,
            userName = user.displayName,
            type = WalletTxType.DEPOSIT,
            amount = 1000L,
            method = "bKash",
            accountNumber = "01755443322",
            transactionId = "BKA9X2M7Q1",
            referenceNote = "Sent via bKash",
        )
        assertTrue(validDeposit.isSuccess)

        val allTx = repository.observeAllTransactions().first()
        assertEquals(3, allTx.size)
        val depositTx = allTx.first { it.transactionId == "BKA9X2M7Q1" }
        assertEquals("BKA9X2M7Q1", depositTx.transactionId)

        val lostBet = BetRecord(
            userId = user.userId,
            roundNumber = 1L,
            slotIndex = 1L,
            betAmount = 500L,
            autoBet = false,
            autoCashoutTarget = 0.0,
            cashoutMultiplier = 0.0,
            crashMultiplier = 1.45,
            payoutAmount = 0L,
            netProfit = -500L,
            outcome = "LOST",
        )
        assertEquals(500L, lostBet.houseProfit)
    }

    @Test
    fun `round profit calculation enforces 5 percent retention on 100 bet pool`() {
        val round = GameRound(
            createdByUserId = "usr_1",
            roundNumber = 1L,
            crashMultiplier = 1.90,
            serverSeedHash = "abcd1234",
            totalPlayers = 10L,
            totalBetVolume = 100L,
            totalPayoutVolume = 95L,
        )
        assertEquals(5L, round.houseProfit)
        assertEquals(5.0, round.houseProfitPercent, 0.001)
    }

    @Test
    fun `deterministic round schedule produces identical state and 24 history items across calls`() {
        val now = AviatorRoundSchedule.EPOCH_MS + AviatorRoundSchedule.BLOCK_DURATION_MS + 123_456L
        val snap1 = AviatorRoundSchedule.computeAt(now, houseEdgePercent = 5.0, maxMultiplier = 250.0)
        val snap2 = AviatorRoundSchedule.computeAt(now, houseEdgePercent = 5.0, maxMultiplier = 250.0)
        assertEquals(snap1, snap2)
        assertEquals(24, snap1.completedHistory.size)

        // Verify 5th round showcase falls in [105.0, 245.95]
        val (showcaseCrash, _) = AviatorRoundSchedule.deterministicOutcome(5L, 5.0, 250.0)
        assertTrue(showcaseCrash in 105.0..245.95)

        // Verify waiting -> flying -> crashed progression within a round
        val waitingSnap = AviatorRoundSchedule.computeAt(AviatorRoundSchedule.EPOCH_MS + 100L, 5.0, 250.0)
        assertEquals(1L, waitingSnap.roundNumber)
        assertEquals(ScheduledPhase.WAITING, waitingSnap.phase)
    }
}
