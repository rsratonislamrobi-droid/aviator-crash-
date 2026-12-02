package com.example.data

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

class AviatorRepository(
    private val dao: AviatorDao,
    private val firestore: FirebaseFirestore? = null,
) {

    constructor(context: Context) : this(
        dao = AviatorDatabase.getInstance(context).aviatorDao(),
        firestore = createFirestoreSafe(context),
    )

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = SecureRandom()

    @Volatile
    private var serverClockOffsetMs: Long = 0L

    @Volatile
    var lastAdminSyncError: String? = null
        private set

    val isCloudSyncEnabled: Boolean get() = firestore != null

    fun currentServerTimeMs(): Long = System.currentTimeMillis() + serverClockOffsetMs

    /**
     * Calibrates UTC offset via a lightweight read-only HTTP HEAD Date header (0 Firestore reads/writes).
     */
    suspend fun syncServerClock(probeKey: String = "") {
        if (firestore == null) return
        try {
            withContext(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                val url = URL("https://firestore.googleapis.com/")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 4500
                    readTimeout = 4500
                    instanceFollowRedirects = false
                }
                try {
                    conn.connect()
                    val serverDateMs = conn.date
                    val t1 = System.currentTimeMillis()
                    if (serverDateMs > 0L && (t1 - t0) in 0L..8_000L) {
                        val midpoint = t0 + (t1 - t0) / 2L
                        serverClockOffsetMs = serverDateMs - midpoint
                    }
                } finally {
                    conn.disconnect()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "syncServerClock deferred", e)
        }
    }

    suspend fun loginOrRegisterUser(
        phoneNumberRaw: String,
        sixDigitPin: String,
        displayNameRaw: String,
        isRegisterMode: Boolean,
    ): Result<UserProfile> {
        if (phoneNumberRaw.trim().equals("admin", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Reserved ID. Enter a valid phone number."))
        }
        val phone = normalizePhoneNumber(phoneNumberRaw)
        if (phone.length !in 6..16) {
            return Result.failure(IllegalArgumentException("Enter a valid phone number (6–16 digits)."))
        }
        if (!isValidSixDigitPin(sixDigitPin)) {
            return Result.failure(IllegalArgumentException("Password must be exactly 6 digits."))
        }
        val pinHash = sha256Hex(sixDigitPin)

        // Check remote Firestore first when available so accounts work across devices.
        var remoteUser: UserProfile? = null
        var remoteChecked = false
        var remoteErrorMsg: String? = null
        if (firestore != null) {
            try {
                val querySnap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                    firestore.collection(COL_USERS)
                        .whereEqualTo("phoneNumber", phone)
                        .limit(1)
                        .get()
                        .awaitTask()
                }
                if (querySnap != null) {
                    remoteChecked = true
                    remoteUser = querySnap.documents.firstOrNull()?.toUserProfileOrNull()
                    if (remoteUser != null) {
                        upsertUserLocal(remoteUser)
                    }
                } else {
                    remoteErrorMsg = "Slow or unstable network while checking cloud account."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    return Result.failure(IllegalStateException(PERMISSION_DENIED_MSG))
                }
                if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED) {
                    remoteErrorMsg = QUOTA_EXCEEDED_MSG
                } else {
                    remoteErrorMsg = e.localizedMessage
                }
                Log.w(TAG, "Firestore user lookup failed", e)
            } catch (e: Exception) {
                remoteErrorMsg = e.localizedMessage
                Log.w(TAG, "Firestore user lookup failed", e)
            }
        }

        val localUser = dao.getUserByPhone(phone)
        val existing = remoteUser ?: localUser

        if (isRegisterMode) {
            if (existing != null) {
                return Result.failure(IllegalStateException("This phone number is already registered. Please switch to Login."))
            }
            if (firestore != null && !remoteChecked) {
                return Result.failure(
                    IllegalStateException(remoteErrorMsg ?: "Cannot reach server to verify registration. Check internet and try again.")
                )
            }
            val safeName = displayNameRaw.trim().ifBlank { "Pilot ${phone.takeLast(4)}" }.take(40)
            if (safeName.length < 2) {
                return Result.failure(IllegalArgumentException("Name must be at least 2 characters."))
            }
            val now = System.currentTimeMillis()
            val newUser = UserProfile(
                userId = "usr_${UUID.randomUUID().toString().take(12)}",
                displayName = safeName,
                phoneNumber = phone,
                passwordHash = pinHash,
                virtualBalance = 0L,
                accountStatus = AccountStatus.ACTIVE.name,
                lastActiveAt = now,
                createdAt = now,
                updatedAt = now,
            )
            if (firestore != null) {
                try {
                    val saved = withTimeoutOrNull(SUBMIT_TIMEOUT_MS) {
                        firestore.collection(COL_USERS)
                            .document(newUser.userId)
                            .set(newUser.toFirestoreMap())
                            .awaitTask()
                        true
                    }
                    if (saved != true) {
                        return Result.failure(IllegalStateException("Network slow or offline: account could not be saved to server. Please try again."))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FirebaseFirestoreException) {
                    return Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to register account")))
                } catch (e: Exception) {
                    return Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to register account"))
                }
            }
            upsertUserLocal(newUser)
            return Result.success(newUser)
        } else {
            val userToVerify = existing ?: if (remoteChecked) null else dao.getUserByPhone(phone)
            if (userToVerify == null) {
                if (firestore != null && !remoteChecked && remoteErrorMsg != null) {
                    return Result.failure(IllegalStateException(remoteErrorMsg))
                }
                return Result.failure(IllegalStateException("Account not found for this phone number. Please Register first."))
            }
            if (userToVerify.passwordHash != pinHash) {
                return Result.failure(IllegalArgumentException("Incorrect 6-digit password. Please try again."))
            }
            if (userToVerify.parsedStatus == AccountStatus.SUSPENDED) {
                return Result.failure(IllegalStateException("This account is suspended by Admin."))
            }
            val now = System.currentTimeMillis()
            val updated = userToVerify.copy(lastActiveAt = now, updatedAt = now)
            upsertUserLocal(updated)
            if (firestore != null) {
                try {
                    withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                        firestore.collection(COL_USERS)
                            .document(updated.userId)
                            .set(updated.toFirestoreMap(), SetOptions.merge())
                            .awaitTask()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to update user doc on login", e)
                }
            }
            return Result.success(updated)
        }
    }

    suspend fun verifyAdminPassword(password: String): Boolean {
        val settings = fetchLatestSettings()
        return sha256Hex(password.trim()) == settings.adminPinHash
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> {
        val fs = firestore ?: return dao.observeUserById(userId)
        return callbackFlow {
            val registration = fs.collection(COL_USERS)
                .document(userId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeUserProfile listener error", error)
                        syncScope.launch {
                            trySend(dao.getUserById(userId))
                        }
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        val profile = snapshot.toUserProfileOrNull()
                        if (profile != null) {
                            syncScope.launch { upsertUserLocal(profile) }
                            trySend(profile)
                        }
                    } else {
                        syncScope.launch {
                            trySend(dao.getUserById(userId))
                        }
                    }
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeUserBets(userId: String): Flow<List<BetRecord>> {
        val fs = firestore ?: return dao.observeUserBets(userId)
        return callbackFlow {
            val registration = fs.collection(COL_BETS)
                .whereEqualTo("userId", userId)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeUserBets listener error", error)
                        syncScope.launch { trySend(dao.observeUserBets(userId).first()) }
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toBetRecordOrNull() }
                        ?.sortedByDescending { it.createdAt }
                        ?.take(100)
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeUserRounds(userId: String): Flow<List<GameRound>> {
        val fs = firestore ?: return dao.observeUserRounds(userId)
        return callbackFlow {
            val registration = fs.collection(COL_ROUNDS)
                .whereEqualTo("createdByUserId", userId)
                .limit(60)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeUserRounds listener error", error)
                        syncScope.launch { trySend(dao.observeUserRounds(userId).first()) }
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toGameRoundOrNull() }
                        ?.sortedByDescending { it.createdAt }
                        ?.take(60)
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeUserTransactions(userId: String): Flow<List<WalletTransaction>> {
        val fs = firestore ?: return dao.observeUserTransactions(userId)
        return callbackFlow {
            val registration = fs.collection(COL_TRANSACTIONS)
                .whereEqualTo("userId", userId)
                .limit(60)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeUserTransactions listener error", error)
                        syncScope.launch { trySend(dao.observeUserTransactions(userId).first()) }
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toWalletTransactionOrNull() }
                        ?.sortedByDescending { it.createdAt }
                        ?.take(60)
                        ?: emptyList()
                    syncScope.launch {
                        list.forEach { tx ->
                            try {
                                dao.insertTransaction(tx)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    suspend fun refreshUserAndTransactions(userId: String): Result<Unit> {
        val fs = firestore ?: return Result.success(Unit)
        return try {
            val userSnap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                val ref = fs.collection(COL_USERS).document(userId)
                try {
                    ref.get(Source.SERVER).awaitTask()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) throw e
                    ref.get().awaitTask()
                }
            } ?: return Result.failure(IllegalStateException("Network slow while syncing balance."))

            if (userSnap.exists()) {
                userSnap.toUserProfileOrNull()?.let { upsertUserLocal(it) }
            } else {
                dao.getUserById(userId)?.let { localUser ->
                    fs.collection(COL_USERS).document(userId).set(localUser.toFirestoreMap()).awaitTask()
                }
            }

            val txSnap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                val query = fs.collection(COL_TRANSACTIONS).whereEqualTo("userId", userId).limit(60)
                try {
                    query.get(Source.SERVER).awaitTask()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) throw e
                    query.get().awaitTask()
                }
            }
            txSnap?.documents
                ?.mapNotNull { it.toWalletTransactionOrNull() }
                ?.forEach { tx ->
                    try {
                        dao.insertTransaction(tx)
                    } catch (_: Exception) {
                    }
                }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to sync wallet")))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to sync wallet"))
        }
    }

    fun observeGameSettings(): Flow<GameSettings> {
        val fs = firestore ?: return dao.observeGameSettings().map { it ?: GameSettings() }
        return callbackFlow {
            val registration = fs.collection(COL_SETTINGS)
                .document(DOC_CONFIG)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeGameSettings listener error", error)
                        syncScope.launch { trySend(dao.getGameSettings() ?: GameSettings()) }
                        return@addSnapshotListener
                    }
                    val parsed = if (snapshot != null && snapshot.exists()) {
                        resolveSettingsFromDocs(listOf(snapshot))
                    } else null
                    if (parsed != null) {
                        syncScope.launch { dao.upsertGameSettings(parsed) }
                        trySend(parsed)
                    } else {
                        syncScope.launch { trySend(dao.getGameSettings() ?: GameSettings()) }
                    }
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeHouseLedger(): Flow<HouseLedgerTotals> {
        val fs = firestore ?: return dao.observeHouseLedger()
        return observeAllUsers().map { users ->
            HouseLedgerTotals(
                totalWagered = users.sumOf { it.totalWagered },
                totalWon = users.sumOf { it.totalWon },
            )
        }
    }

    suspend fun updateProfileAndPassword(
        userId: String,
        displayName: String,
        newSixDigitPin: String,
    ): Result<Unit> {
        val existing = fetchUserById(userId)
            ?: return Result.failure(IllegalStateException("User not found"))
        val trimmedName = displayName.trim()
        if (trimmedName.length !in 2..40) {
            return Result.failure(IllegalArgumentException("Name must be between 2 and 40 characters."))
        }
        val nextHash = if (newSixDigitPin.isNotBlank()) {
            if (!isValidSixDigitPin(newSixDigitPin)) {
                return Result.failure(IllegalArgumentException("New password must be exactly 6 digits."))
            }
            sha256Hex(newSixDigitPin)
        } else {
            existing.passwordHash
        }
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            displayName = trimmedName,
            passwordHash = nextHash,
            updatedAt = now,
        )
        if (firestore != null) {
            try {
                withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                    firestore.collection(COL_USERS)
                        .document(userId)
                        .set(
                            mapOf(
                                "displayName" to trimmedName,
                                "passwordHash" to nextHash,
                                "updatedAt" to now,
                            ),
                            SetOptions.merge(),
                        )
                        .awaitTask()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    return Result.failure(IllegalStateException(PERMISSION_DENIED_MSG))
                }
                Log.w(TAG, "Failed to update profile in Firestore", e)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to update profile in Firestore", e)
            }
        }
        upsertUserLocal(updated)
        return Result.success(Unit)
    }

    suspend fun updateBalanceAfterGameAction(
        userId: String,
        newBalance: Long,
        totalBetsCount: Long,
        totalWinsCount: Long,
        totalWagered: Long,
        totalWon: Long,
    ): Result<Unit> {
        val existing = dao.getUserById(userId) ?: fetchUserById(userId)
            ?: return Result.failure(IllegalStateException("User not found"))
        val now = System.currentTimeMillis()
        val safeBalance = newBalance.coerceIn(0L, 1_000_000_000L)
        val safeBets = totalBetsCount.coerceAtLeast(0L)
        val safeWins = totalWinsCount.coerceAtLeast(0L)
        val safeWagered = totalWagered.coerceAtLeast(0L)
        val safeWon = totalWon.coerceAtLeast(0L)
        val updated = existing.copy(
            virtualBalance = safeBalance,
            totalBetsCount = safeBets,
            totalWinsCount = safeWins,
            totalWagered = safeWagered,
            totalWon = safeWon,
            lastActiveAt = now,
            updatedAt = now,
        )
        upsertUserLocal(updated)
        firestore?.let { fs ->
            try {
                fs.collection(COL_USERS)
                    .document(userId)
                    .set(
                        mapOf(
                            "virtualBalance" to safeBalance,
                            "totalBetsCount" to safeBets,
                            "totalWinsCount" to safeWins,
                            "totalWagered" to safeWagered,
                            "totalWon" to safeWon,
                            "lastActiveAt" to now,
                            "updatedAt" to now,
                        ),
                        SetOptions.merge(),
                    )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to sync game balance to Firestore", e)
            }
        }
        return Result.success(Unit)
    }

    suspend fun recordBet(bet: BetRecord) {
        val now = System.currentTimeMillis()
        val finalId = if (bet.id > 0L) bet.id else generateUniqueNumericId()
        val finalBet = bet.copy(id = finalId, createdAt = now)
        dao.insertBet(finalBet)
        firestore?.let { fs ->
            try {
                fs.collection(COL_BETS)
                    .document(finalId.toString())
                    .set(finalBet.toFirestoreMap())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to sync bet to Firestore", e)
            }
        }
    }

    suspend fun recordCompletedRound(round: GameRound) {
        val now = System.currentTimeMillis()
        val finalId = if (round.id > 0L) round.id else generateUniqueNumericId()
        val finalRound = round.copy(id = finalId, createdAt = now)
        dao.insertRound(finalRound)
        firestore?.let { fs ->
            try {
                fs.collection(COL_ROUNDS)
                    .document(finalId.toString())
                    .set(finalRound.toFirestoreMap())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to sync round to Firestore", e)
            }
        }
    }

    suspend fun submitWalletRequest(
        userId: String,
        userName: String,
        type: WalletTxType,
        amount: Long,
        method: String,
        accountNumber: String = "",
        transactionId: String = "",
        referenceNote: String,
    ): Result<Unit> {
        if (type != WalletTxType.DEPOSIT && type != WalletTxType.WITHDRAWAL) {
            return Result.failure(IllegalArgumentException("Invalid request type"))
        }
        if (amount !in 100L..100_000_000L) {
            return Result.failure(IllegalArgumentException("Amount must be between 100 and 100,000,000"))
        }
        val cleanAccount = normalizePhoneNumber(accountNumber).ifBlank { accountNumber.trim() }.take(30)
        if ((method.equals("bKash", ignoreCase = true) || method.equals("Nagad", ignoreCase = true)) &&
            normalizePhoneNumber(cleanAccount).length !in 6..16
        ) {
            return Result.failure(IllegalArgumentException("Enter a valid $method number (6–16 digits)."))
        }
        val cleanTrxId = transactionId.trim().take(40)
        if (type == WalletTxType.DEPOSIT && cleanTrxId.length < 4) {
            return Result.failure(IllegalArgumentException("Enter a valid Transaction ID (at least 4 characters)."))
        }
        if (type == WalletTxType.WITHDRAWAL) {
            val existingUser = dao.getUserById(userId)
            if (existingUser != null && amount > existingUser.virtualBalance) {
                return Result.failure(IllegalArgumentException("Withdrawal amount exceeds available balance."))
            }
        }
        val now = System.currentTimeMillis()
        val txId = if (firestore != null) generateUniqueNumericId() else 0L
        val tx = WalletTransaction(
            id = txId,
            userId = userId,
            userName = userName.trim().ifBlank { "Pilot" }.take(60),
            type = type.name,
            amount = amount,
            method = method.trim().ifBlank { "bKash" }.take(60),
            accountNumber = cleanAccount,
            transactionId = cleanTrxId,
            referenceNote = referenceNote.trim().take(200),
            status = WalletTxStatus.PENDING.name,
            adminNote = null,
            createdAt = now,
            updatedAt = now,
        )
        val fs = firestore
        if (fs != null) {
            var lastError: Exception? = null
            repeat(2) { attempt ->
                try {
                    val synced = withTimeoutOrNull(SUBMIT_TIMEOUT_MS) {
                        fs.collection(COL_TRANSACTIONS)
                            .document(txId.toString())
                            .set(tx.toFirestoreMap())
                            .awaitTask()
                        true
                    }
                    if (synced == true) {
                        dao.insertTransaction(tx)
                        return Result.success(Unit)
                    }
                    lastError = IllegalStateException("Request timed out on slow connection.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
                    ) {
                        return Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to submit request")))
                    }
                    lastError = e
                    Log.w(TAG, "Attempt ${attempt + 1} failed to submit wallet tx to Firestore", e)
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "Attempt ${attempt + 1} failed to submit wallet tx to Firestore", e)
                }
            }
            val reason = lastError?.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Slow or unstable network."
            return Result.failure(
                IllegalStateException("Could not send request to Admin ($reason). Check your internet and try again.")
            )
        }
        dao.insertTransaction(tx)
        return Result.success(Unit)
    }

    // --- Admin Operations ---

    fun observeAllUsers(): Flow<List<UserProfile>> {
        val fs = firestore ?: return dao.observeAllUsers()
        return callbackFlow {
            val registration = fs.collection(COL_USERS)
                .orderBy("lastActiveAt", Query.Direction.DESCENDING)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeAllUsers listener error", error)
                        lastAdminSyncError = (error as? FirebaseFirestoreException)?.let {
                            mapFirestoreError(it, "Failed to load users")
                        }
                        syncScope.launch { trySend(dao.observeAllUsers().first()) }
                        return@addSnapshotListener
                    }
                    lastAdminSyncError = null
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toUserProfileOrNull() }
                        ?.sortedByDescending { it.lastActiveAt }
                        ?: emptyList()
                    syncScope.launch {
                        list.forEach { upsertUserLocal(it) }
                    }
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeAllTransactions(): Flow<List<WalletTransaction>> {
        val fs = firestore ?: return dao.observeAllTransactions()
        return callbackFlow {
            val registration = fs.collection(COL_TRANSACTIONS)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeAllTransactions listener error", error)
                        lastAdminSyncError = (error as? FirebaseFirestoreException)?.let {
                            mapFirestoreError(it, "Failed to load requests")
                        }
                        syncScope.launch { trySend(dao.observeAllTransactions().first()) }
                        return@addSnapshotListener
                    }
                    lastAdminSyncError = null
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toWalletTransactionOrNull() }
                        ?.sortedByDescending { it.createdAt }
                        ?.take(100)
                        ?: emptyList()
                    syncScope.launch {
                        list.forEach { tx ->
                            try {
                                dao.insertTransaction(tx)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeAllRounds(): Flow<List<GameRound>> {
        val fs = firestore ?: return dao.observeAllRounds()
        return callbackFlow {
            val registration = fs.collection(COL_ROUNDS)
                .orderBy("roundNumber", Query.Direction.DESCENDING)
                .limit(60)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeAllRounds listener error", error)
                        syncScope.launch { trySend(dao.observeAllRounds().first()) }
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toGameRoundOrNull() }
                        ?.sortedByDescending { it.roundNumber }
                        ?.take(60)
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeAllBets(): Flow<List<BetRecord>> {
        val fs = firestore ?: return dao.observeAllBets()
        return callbackFlow {
            val registration = fs.collection(COL_BETS)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeAllBets listener error", error)
                        syncScope.launch { trySend(dao.observeAllBets().first()) }
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toBetRecordOrNull() }
                        ?.sortedByDescending { it.createdAt }
                        ?.take(100)
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    suspend fun fetchAllUsersOnce(): List<UserProfile>? {
        val fs = firestore ?: return null
        return try {
            val snap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                val ordered = fs.collection(COL_USERS)
                    .orderBy("lastActiveAt", Query.Direction.DESCENDING)
                    .limit(100)
                try {
                    ordered.get(Source.SERVER).awaitTask()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) throw e
                    fs.collection(COL_USERS).limit(100).get().awaitTask()
                }
            } ?: return null
            lastAdminSyncError = null
            val list = snap.documents
                .mapNotNull { it.toUserProfileOrNull() }
                .sortedByDescending { it.lastActiveAt }
            list.forEach { upsertUserLocal(it) }
            list
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            lastAdminSyncError = mapFirestoreError(e, "Failed to load users")
            Log.w(TAG, "fetchAllUsersOnce failed", e)
            null
        } catch (e: Exception) {
            lastAdminSyncError = e.localizedMessage
            Log.w(TAG, "fetchAllUsersOnce failed", e)
            null
        }
    }

    suspend fun fetchAllTransactionsOnce(): List<WalletTransaction>? {
        val fs = firestore ?: return null
        return try {
            val orderedSnap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                val query = fs.collection(COL_TRANSACTIONS)
                    .orderBy("createdAt", Query.Direction.DESCENDING)
                    .limit(100)
                try {
                    query.get(Source.SERVER).awaitTask()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) throw e
                    try {
                        query.get().awaitTask()
                    } catch (_: Exception) {
                        fs.collection(COL_TRANSACTIONS).limit(100).get(Source.SERVER).awaitTask()
                    }
                }
            } ?: return null
            lastAdminSyncError = null
            val list = orderedSnap.documents
                .mapNotNull { it.toWalletTransactionOrNull() }
                .sortedByDescending { it.createdAt }
                .take(100)
            list.forEach { tx ->
                try {
                    dao.insertTransaction(tx)
                } catch (_: Exception) {
                }
            }
            list
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            lastAdminSyncError = mapFirestoreError(e, "Failed to load wallet requests")
            Log.w(TAG, "fetchAllTransactionsOnce failed", e)
            null
        } catch (e: Exception) {
            lastAdminSyncError = e.localizedMessage
            Log.w(TAG, "fetchAllTransactionsOnce failed", e)
            null
        }
    }

    suspend fun fetchAllRoundsOnce(): List<GameRound>? {
        val fs = firestore ?: return null
        return try {
            val snap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                val query = fs.collection(COL_ROUNDS)
                    .orderBy("roundNumber", Query.Direction.DESCENDING)
                    .limit(60)
                try {
                    query.get(Source.SERVER).awaitTask()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) throw e
                    fs.collection(COL_ROUNDS).limit(60).get().awaitTask()
                }
            } ?: return null
            snap.documents
                .mapNotNull { it.toGameRoundOrNull() }
                .sortedByDescending { it.roundNumber }
                .take(60)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "fetchAllRoundsOnce failed", e)
            null
        }
    }

    suspend fun fetchAllBetsOnce(): List<BetRecord>? {
        val fs = firestore ?: return null
        return try {
            val snap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                val query = fs.collection(COL_BETS)
                    .orderBy("createdAt", Query.Direction.DESCENDING)
                    .limit(100)
                try {
                    query.get(Source.SERVER).awaitTask()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) throw e
                    fs.collection(COL_BETS).limit(100).get().awaitTask()
                }
            } ?: return null
            snap.documents
                .mapNotNull { it.toBetRecordOrNull() }
                .sortedByDescending { it.createdAt }
                .take(100)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "fetchAllBetsOnce failed", e)
            null
        }
    }

    suspend fun adminAdjustUserBalance(
        targetUser: UserProfile,
        delta: Long,
        note: String,
    ): Result<Unit> {
        if (delta == 0L) return Result.failure(IllegalArgumentException("Adjustment cannot be zero"))
        val fs = firestore
        if (fs != null) {
            try {
                val txId = generateUniqueNumericId()
                val now = System.currentTimeMillis()
                val userRef = fs.collection(COL_USERS).document(targetUser.userId)
                val txRef = fs.collection(COL_TRANSACTIONS).document(txId.toString())
                val completed = withTimeoutOrNull(SUBMIT_TIMEOUT_MS) {
                    fs.runTransaction { tr ->
                        val userSnap = tr.get(userRef)
                        val currentBalance = if (userSnap.exists()) {
                            userSnap.longVal("virtualBalance", targetUser.virtualBalance)
                        } else {
                            targetUser.virtualBalance
                        }
                        val displayName = if (userSnap.exists()) {
                            userSnap.getString("displayName")?.takeIf { it.isNotBlank() } ?: targetUser.displayName
                        } else {
                            targetUser.displayName
                        }
                        val newBalance = (currentBalance + delta).coerceIn(0L, 1_000_000_000L)
                        val actualDelta = newBalance - currentBalance
                        if (userSnap.exists()) {
                            tr.set(
                                userRef,
                                mapOf(
                                    "virtualBalance" to newBalance,
                                    "updatedAt" to now,
                                ),
                                SetOptions.merge(),
                            )
                        } else {
                            tr.set(
                                userRef,
                                targetUser.copy(virtualBalance = newBalance, updatedAt = now).toFirestoreMap(),
                            )
                        }
                        val txType = if (delta >= 0) WalletTxType.ADMIN_CREDIT else WalletTxType.ADMIN_DEBIT
                        val record = WalletTransaction(
                            id = txId,
                            userId = targetUser.userId,
                            userName = displayName,
                            type = txType.name,
                            amount = abs(actualDelta).coerceAtLeast(10L),
                            method = "Admin Adjustment",
                            referenceNote = note.trim().ifBlank { "Admin balance update" }.take(200),
                            status = WalletTxStatus.APPROVED.name,
                            adminNote = "Processed by Admin",
                            createdAt = now,
                            updatedAt = now,
                        )
                        tr.set(txRef, record.toFirestoreMap())
                    }.awaitTask()
                    true
                }
                if (completed != true) {
                    return Result.failure(IllegalStateException("Network slow or timed out while updating balance. Please try again."))
                }
                dao.adjustUserBalanceAtomic(targetUser.userId, delta, note, txId)
                return Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                return Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to adjust user balance")))
            } catch (e: Exception) {
                return Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to adjust user balance"))
            }
        }
        val ok = dao.adjustUserBalanceAtomic(targetUser.userId, delta, note)
        return if (ok) Result.success(Unit) else Result.failure(IllegalStateException("User not found"))
    }

    suspend fun adminToggleUserStatus(
        targetUser: UserProfile,
        newStatus: AccountStatus,
    ): Result<Unit> {
        val now = System.currentTimeMillis()
        val fs = firestore
        if (fs != null) {
            try {
                val ok = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                    fs.collection(COL_USERS)
                        .document(targetUser.userId)
                        .set(
                            mapOf("accountStatus" to newStatus.name, "updatedAt" to now),
                            SetOptions.merge(),
                        )
                        .awaitTask()
                    true
                }
                if (ok != true) {
                    return Result.failure(IllegalStateException("Network slow or timed out updating user status."))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                return Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to update user status")))
            } catch (e: Exception) {
                return Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to update user status"))
            }
        }
        val current = dao.getUserById(targetUser.userId)
        if (current != null) {
            dao.updateUser(current.copy(accountStatus = newStatus.name, updatedAt = now))
        }
        return Result.success(Unit)
    }

    suspend fun adminProcessTransaction(
        tx: WalletTransaction,
        approve: Boolean,
        adminNote: String,
    ): Result<Unit> {
        val fs = firestore
        if (fs != null) {
            try {
                val now = System.currentTimeMillis()
                val txRef = fs.collection(COL_TRANSACTIONS).document(tx.id.toString())
                val userRef = fs.collection(COL_USERS).document(tx.userId)
                val completed = withTimeoutOrNull(SUBMIT_TIMEOUT_MS) {
                    fs.runTransaction { tr ->
                        val txSnap = tr.get(txRef)
                        val remoteTx = txSnap.toWalletTransactionOrNull()
                            ?: throw IllegalStateException("Transaction not found")
                        if (remoteTx.parsedStatus != WalletTxStatus.PENDING) {
                            throw IllegalStateException("Transaction is already processed")
                        }
                        if (approve) {
                            val userSnap = tr.get(userRef)
                            if (!userSnap.exists()) {
                                throw IllegalStateException("User account not found in Firestore")
                            }
                            val currentBalance = userSnap.longVal("virtualBalance", 0L)
                            val delta = when (remoteTx.parsedType) {
                                WalletTxType.DEPOSIT -> remoteTx.amount
                                WalletTxType.WITHDRAWAL -> -remoteTx.amount
                                else -> 0L
                            }
                            val nextBalance = currentBalance + delta
                            if (nextBalance < 0L) {
                                throw IllegalStateException("Insufficient user balance for withdrawal approval")
                            }
                            tr.set(
                                userRef,
                                mapOf(
                                    "virtualBalance" to nextBalance.coerceAtMost(1_000_000_000L),
                                    "updatedAt" to now,
                                ),
                                SetOptions.merge(),
                            )
                            tr.set(
                                txRef,
                                mapOf(
                                    "status" to WalletTxStatus.APPROVED.name,
                                    "adminNote" to adminNote.trim().ifBlank { "Approved by Admin" }.take(200),
                                    "updatedAt" to now,
                                ),
                                SetOptions.merge(),
                            )
                        } else {
                            tr.set(
                                txRef,
                                mapOf(
                                    "status" to WalletTxStatus.REJECTED.name,
                                    "adminNote" to adminNote.trim().ifBlank { "Rejected by Admin" }.take(200),
                                    "updatedAt" to now,
                                ),
                                SetOptions.merge(),
                            )
                        }
                    }.awaitTask()
                    true
                }
                if (completed != true) {
                    return Result.failure(IllegalStateException("Network slow or timed out while processing request. Please try again."))
                }
                dao.processWalletTransactionAtomic(tx.id, approve, adminNote)
                return Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                return Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to process transaction")))
            } catch (e: Exception) {
                return Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to process transaction"))
            }
        }
        val error = dao.processWalletTransactionAtomic(tx.id, approve, adminNote)
        return if (error == null) Result.success(Unit) else Result.failure(IllegalStateException(error))
    }

    suspend fun adminSaveGameSettings(settings: GameSettings): Result<Unit> {
        val minBet = settings.minBet.coerceIn(10L, 100000L)
        val maxBet = settings.maxBet.coerceIn(minBet, 10_000_000L)
        val cleanBkash = normalizePhoneNumber(settings.bkashNumber).take(16)
        val cleanNagad = normalizePhoneNumber(settings.nagadNumber).take(16)
        if (cleanBkash.isNotEmpty() && cleanBkash.length !in 6..16) {
            return Result.failure(IllegalArgumentException("bKash number must be 6–16 digits (or leave blank)."))
        }
        if (cleanNagad.isNotEmpty() && cleanNagad.length !in 6..16) {
            return Result.failure(IllegalArgumentException("Nagad number must be 6–16 digits (or leave blank)."))
        }
        val sanitized = settings.copy(
            id = DOC_CONFIG,
            minBet = minBet,
            maxBet = maxBet,
            houseEdgePercent = settings.houseEdgePercent.coerceIn(1.0, 50.0),
            maxMultiplier = settings.maxMultiplier.coerceIn(5.0, 10000.0),
            demoStartingBalance = 0L,
            maintenanceMode = false,
            adminPinHash = settings.adminPinHash.ifBlank { sha256Hex("Rsm321rsm@#") },
            bkashNumber = cleanBkash,
            nagadNumber = cleanNagad,
            hourly100xCount = settings.hourly100xCount.coerceIn(0, 12),
            updatedAt = System.currentTimeMillis(),
        )
        if (firestore != null) {
            try {
                val ok = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                    firestore.collection(COL_SETTINGS)
                        .document(DOC_CONFIG)
                        .set(sanitized.toFirestoreMap())
                        .awaitTask()
                    true
                }
                if (ok != true) {
                    return Result.failure(IllegalStateException("Network slow or timed out saving settings."))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                return Result.failure(IllegalStateException(mapFirestoreError(e, "Failed to save settings")))
            } catch (e: Exception) {
                return Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to save settings"))
            }
        }
        dao.upsertGameSettings(sanitized)
        return Result.success(Unit)
    }

    // --- Shared Live Arena & Live Bets Operations ---

    fun observeLiveArenaState(): Flow<LiveArenaState?> {
        val fs = firestore ?: return kotlinx.coroutines.flow.flowOf(null)
        return callbackFlow {
            val registration = fs.collection(COL_LIVE_ARENA)
                .document(DOC_CURRENT)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeLiveArenaState listener error", error)
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        trySend(snapshot.toLiveArenaStateOrNull())
                    } else {
                        trySend(null)
                    }
                }
            awaitClose { registration.remove() }
        }
    }

    suspend fun fetchLiveArenaSnapshotOnce(): LiveArenaState? {
        val fs = firestore ?: return null
        return try {
            val ref = fs.collection(COL_LIVE_ARENA).document(DOC_CURRENT)
            val snap = withTimeoutOrNull(7000L) {
                try {
                    ref.get(Source.SERVER).awaitTask()
                } catch (_: Exception) {
                    ref.get().awaitTask()
                }
            }
            if (snap != null && snap.exists()) snap.toLiveArenaStateOrNull() else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "fetchLiveArenaSnapshotOnce failed", e)
            null
        }
    }

    suspend fun fetchLiveBetsOnce(roundNumber: Long): List<LiveBetRecord>? {
        val fs = firestore ?: return null
        return try {
            val snap = withTimeoutOrNull(7000L) {
                val query = fs.collection(COL_LIVE_BETS).whereEqualTo("roundNumber", roundNumber)
                try {
                    query.get(Source.SERVER).awaitTask()
                } catch (_: Exception) {
                    query.get().awaitTask()
                }
            } ?: return null
            snap.documents
                .mapNotNull { it.toLiveBetRecordOrNull() }
                .sortedByDescending { it.createdAt }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "fetchLiveBetsOnce failed", e)
            null
        }
    }

    fun observeLiveBetsForRound(roundNumber: Long): Flow<List<LiveBetRecord>> {
        val fs = firestore ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        return callbackFlow {
            val registration = fs.collection(COL_LIVE_BETS)
                .whereEqualTo("roundNumber", roundNumber)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeLiveBetsForRound listener error", error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toLiveBetRecordOrNull() }
                        ?.sortedByDescending { it.createdAt }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    fun observeRecentGlobalRounds(): Flow<List<GameRound>> {
        val fs = firestore ?: return dao.observeAllRounds()
        return callbackFlow {
            val registration = fs.collection(COL_ROUNDS)
                .orderBy("roundNumber", Query.Direction.DESCENDING)
                .limit(24)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeRecentGlobalRounds listener error", error)
                        syncScope.launch { trySend(dao.observeAllRounds().first()) }
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toGameRoundOrNull() }
                        ?.sortedByDescending { it.roundNumber }
                        ?.take(24)
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    suspend fun ensureLiveArenaInitialized(houseEdgePercent: Double, maxMultiplier: Double) {
        val fs = firestore ?: return
        try {
            val ref = fs.collection(COL_LIVE_ARENA).document(DOC_CURRENT)
            val existingRounds = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.collection(COL_ROUNDS).get().awaitTask()
            }
            val latestRoundNum = existingRounds?.documents
                ?.mapNotNull { it.toGameRoundOrNull()?.roundNumber }
                ?.maxOrNull() ?: 0L
            val initialRound = (latestRoundNum + 1L).coerceAtLeast(1L)
            val (crashPoint, seedHash) = generateSharedCrashOutcome(initialRound, houseEdgePercent, maxMultiplier)
            val now = currentServerTimeMs()
            withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.runTransaction { tr ->
                    val snap = tr.get(ref)
                    if (!snap.exists()) {
                        val initState = LiveArenaState(
                            roundNumber = initialRound,
                            phase = "WAITING",
                            phaseStartedAtMs = now,
                            targetCrashMultiplier = crashPoint,
                            actualCrashMultiplier = 0.0,
                            serverSeedHash = seedHash,
                            updatedAt = now,
                        )
                        tr.set(ref, initState.toFirestoreMap() + ("serverUpdatedAt" to FieldValue.serverTimestamp()))
                    }
                }.awaitTask()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ensureLiveArenaInitialized deferred", e)
        }
    }

    suspend fun advanceLiveArenaToFlying(
        expectedRound: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ) {
        val fs = firestore ?: return
        try {
            val ref = fs.collection(COL_LIVE_ARENA).document(DOC_CURRENT)
            val now = currentServerTimeMs()
            withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.runTransaction { tr ->
                    val snap = tr.get(ref)
                    val cur = snap.toLiveArenaStateOrNull() ?: return@runTransaction
                    if (cur.roundNumber != expectedRound || cur.phase != "WAITING") return@runTransaction
                    val (crashPoint, seedHash) = if (cur.targetCrashMultiplier >= 1.0 && cur.serverSeedHash.isNotBlank()) {
                        cur.targetCrashMultiplier to cur.serverSeedHash
                    } else {
                        generateSharedCrashOutcome(expectedRound, houseEdgePercent, maxMultiplier)
                    }
                    tr.update(
                        ref,
                        mapOf(
                            "phase" to "FLYING",
                            "phaseStartedAtMs" to now,
                            "targetCrashMultiplier" to crashPoint,
                            "serverSeedHash" to seedHash,
                            "updatedAt" to now,
                            "serverUpdatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }.awaitTask()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "advanceLiveArenaToFlying deferred", e)
        }
    }

    suspend fun advanceLiveArenaToCrashed(
        expectedRound: Long,
        crashMultiplier: Double,
        createdByUserId: String,
        totalPlayers: Long,
        totalBetVolume: Long,
        totalPayoutVolume: Long,
    ) {
        val fs = firestore ?: return
        try {
            val arenaRef = fs.collection(COL_LIVE_ARENA).document(DOC_CURRENT)
            val roundRef = fs.collection(COL_ROUNDS).document(expectedRound.toString())
            val now = currentServerTimeMs()
            var wonTransition = false
            var seedHashForRound = ""
            withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.runTransaction { tr ->
                    val snap = tr.get(arenaRef)
                    val cur = snap.toLiveArenaStateOrNull() ?: return@runTransaction
                    if (cur.roundNumber != expectedRound || cur.phase != "FLYING") return@runTransaction
                    seedHashForRound = cur.serverSeedHash
                    tr.update(
                        arenaRef,
                        mapOf(
                            "phase" to "CRASHED",
                            "phaseStartedAtMs" to now,
                            "actualCrashMultiplier" to crashMultiplier,
                            "updatedAt" to now,
                            "serverUpdatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                    val roundRecord = GameRound(
                        id = expectedRound,
                        createdByUserId = createdByUserId,
                        roundNumber = expectedRound,
                        crashMultiplier = crashMultiplier,
                        serverSeedHash = seedHashForRound,
                        totalPlayers = totalPlayers.coerceAtLeast(0L),
                        totalBetVolume = totalBetVolume,
                        totalPayoutVolume = totalPayoutVolume,
                        createdAt = now,
                    )
                    tr.set(roundRef, roundRecord.toFirestoreMap())
                    wonTransition = true
                }.awaitTask()
            }
            if (wonTransition) {
                dao.insertRound(
                    GameRound(
                        createdByUserId = createdByUserId,
                        roundNumber = expectedRound,
                        crashMultiplier = crashMultiplier,
                        serverSeedHash = seedHashForRound,
                        totalPlayers = totalPlayers.coerceAtLeast(0L),
                        totalBetVolume = totalBetVolume,
                        totalPayoutVolume = totalPayoutVolume,
                        createdAt = now,
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "advanceLiveArenaToCrashed deferred", e)
        }
    }

    suspend fun extendLiveArenaForBots(
        expectedRound: Long,
        boostedCrashMultiplier: Double,
    ) {
        val fs = firestore ?: return
        try {
            val arenaRef = fs.collection(COL_LIVE_ARENA).document(DOC_CURRENT)
            val now = currentServerTimeMs()
            withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.runTransaction { tr ->
                    val snap = tr.get(arenaRef)
                    val cur = snap.toLiveArenaStateOrNull() ?: return@runTransaction
                    if (cur.roundNumber != expectedRound || cur.phase != "FLYING") return@runTransaction
                    if (cur.targetCrashMultiplier >= boostedCrashMultiplier) return@runTransaction
                    tr.update(
                        arenaRef,
                        mapOf(
                            "targetCrashMultiplier" to boostedCrashMultiplier,
                            "updatedAt" to now,
                            "serverUpdatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }.awaitTask()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "extendLiveArenaForBots deferred", e)
        }
    }

    suspend fun advanceLiveArenaToNextRound(
        expectedRound: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ) {
        val fs = firestore ?: return
        try {
            val arenaRef = fs.collection(COL_LIVE_ARENA).document(DOC_CURRENT)
            val nextRound = expectedRound + 1L
            val (nextCrash, nextSeed) = generateSharedCrashOutcome(nextRound, houseEdgePercent, maxMultiplier)
            val now = currentServerTimeMs()
            withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.runTransaction { tr ->
                    val snap = tr.get(arenaRef)
                    val cur = snap.toLiveArenaStateOrNull() ?: return@runTransaction
                    if (cur.roundNumber != expectedRound || cur.phase != "CRASHED") return@runTransaction
                    tr.update(
                        arenaRef,
                        mapOf(
                            "roundNumber" to nextRound,
                            "phase" to "WAITING",
                            "phaseStartedAtMs" to now,
                            "targetCrashMultiplier" to nextCrash,
                            "actualCrashMultiplier" to 0.0,
                            "serverSeedHash" to nextSeed,
                            "updatedAt" to now,
                            "serverUpdatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }.awaitTask()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "advanceLiveArenaToNextRound deferred", e)
        }
    }

    suspend fun upsertLiveBet(
        roundNumber: Long,
        userId: String,
        playerName: String,
        slotIndex: Int,
        betAmount: Long,
        autoCashoutTarget: Double,
    ) {
        val fs = firestore ?: return
        val docId = "${roundNumber}_${userId}_$slotIndex"
        val record = LiveBetRecord(
            id = docId,
            roundNumber = roundNumber,
            userId = userId,
            playerName = playerName,
            slotIndex = slotIndex,
            betAmount = betAmount,
            autoCashoutTarget = autoCashoutTarget,
            cashedOutAt = null,
            payoutAmount = 0L,
            createdAt = System.currentTimeMillis(),
        )
        try {
            fs.collection(COL_LIVE_BETS).document(docId).set(record.toFirestoreMap())
        } catch (e: Exception) {
            Log.w(TAG, "upsertLiveBet failed", e)
        }
    }

    suspend fun deleteLiveBet(roundNumber: Long, userId: String, slotIndex: Int) {
        val fs = firestore ?: return
        val docId = "${roundNumber}_${userId}_$slotIndex"
        try {
            fs.collection(COL_LIVE_BETS).document(docId).delete()
        } catch (e: Exception) {
            Log.w(TAG, "deleteLiveBet failed", e)
        }
    }

    suspend fun markLiveBetCashedOut(
        roundNumber: Long,
        userId: String,
        slotIndex: Int,
        multiplier: Double,
        payoutAmount: Long,
    ) {
        val fs = firestore ?: return
        val docId = "${roundNumber}_${userId}_$slotIndex"
        try {
            fs.collection(COL_LIVE_BETS).document(docId).set(
                mapOf(
                    "cashedOutAt" to multiplier,
                    "payoutAmount" to payoutAmount,
                ),
                SetOptions.merge(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "markLiveBetCashedOut failed", e)
        }
    }

    private fun generateSharedCrashOutcome(
        roundNumber: Long,
        houseEdgePercent: Double,
        maxMultiplier: Double,
    ): Pair<Double, String> {
        val rawSeed = "LIVE_ROUND:$roundNumber:${secureRandom.nextLong()}:${System.nanoTime()}"
        val hash = sha256Hex(rawSeed).take(16)
        val configuredEdge = houseEdgePercent.coerceIn(1.0, 50.0)
        val edgeFraction = configuredEdge / 100.0
        val u = secureRandom.nextDouble().coerceIn(0.0001, 0.9999)
        val edgeFactor = (1.0 - edgeFraction).coerceIn(0.50, 0.99)
        val raw = if (u < edgeFraction) {
            1.00
        } else {
            (edgeFactor / (1.0 - u)).coerceIn(1.01, maxMultiplier)
        }
        val rounded = ((raw * 100.0).let { kotlin.math.round(it) } / 100.0).coerceIn(1.00, maxMultiplier)
        return rounded to hash
    }

    // --- Internal helpers ---

    private suspend fun fetchLatestSettings(): GameSettings {
        val local = dao.getGameSettings()
        val fs = firestore ?: return local ?: GameSettings()
        try {
            val docSnap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                fs.collection(COL_SETTINGS).document(DOC_CONFIG).get().awaitTask()
            }
            if (docSnap != null && docSnap.exists()) {
                val parsed = resolveSettingsFromDocs(listOf(docSnap))
                if (parsed != null) {
                    dao.upsertGameSettings(parsed)
                    return parsed
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch settings from Firestore", e)
        }
        return local ?: GameSettings().also { dao.upsertGameSettings(it) }
    }

    private fun resolveSettingsFromDocs(docs: List<DocumentSnapshot>): GameSettings? {
        val configDoc = docs.firstOrNull { it.id.trim().equals(DOC_CONFIG, ignoreCase = true) }
        val altDoc = docs.firstOrNull { it.id.trim().equals(DOC_ALT_CONFIG, ignoreCase = true) }
            ?: docs.firstOrNull { it.id != configDoc?.id }
        return when {
            configDoc != null -> configDoc.toGameSettingsOrNull().copy(maintenanceMode = false, demoStartingBalance = 0L)
            altDoc != null -> altDoc.toGameSettingsOrNull().copy(maintenanceMode = false, demoStartingBalance = 0L)
            else -> docs.firstOrNull()?.toGameSettingsOrNull()?.copy(maintenanceMode = false, demoStartingBalance = 0L)
        }
    }

    private suspend fun fetchUserById(userId: String): UserProfile? {
        val fs = firestore
        if (fs != null) {
            try {
                val snap = withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                    fs.collection(COL_USERS).document(userId).get().awaitTask()
                }
                if (snap != null && snap.exists()) {
                    val user = snap.toUserProfileOrNull()
                    if (user != null) {
                        upsertUserLocal(user)
                        return user
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to fetch user by ID from Firestore", e)
            }
        }
        return dao.getUserById(userId)
    }

    private suspend fun upsertUserLocal(user: UserProfile) {
        val byId = dao.getUserById(user.userId)
        if (byId != null) {
            dao.updateUser(user)
        } else if (dao.getUserByPhone(user.phoneNumber) == null) {
            dao.insertUser(user)
        }
    }

    private fun generateUniqueNumericId(): Long {
        return (System.currentTimeMillis() * 100L) + secureRandom.nextInt(100)
    }

    private fun mapFirestoreError(e: FirebaseFirestoreException, fallback: String): String {
        return when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> PERMISSION_DENIED_MSG
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED -> QUOTA_EXCEEDED_MSG
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "Slow or unreachable network. Check internet connection and try again."
            else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: fallback
        }
    }

    private companion object {
        const val TAG = "AviatorRepo"
        const val REMOTE_TIMEOUT_MS = 12000L
        const val SUBMIT_TIMEOUT_MS = 15000L
        const val COL_USERS = "users"
        const val COL_BETS = "bets"
        const val COL_ROUNDS = "rounds"
        const val COL_TRANSACTIONS = "wallet_transactions"
        const val COL_SETTINGS = "game_settings"
        const val COL_LIVE_ARENA = "live_arena"
        const val COL_LIVE_BETS = "live_bets"
        const val DOC_CONFIG = "config"
        const val DOC_ALT_CONFIG = "Aviator Crash"
        const val DOC_CURRENT = "current"
        const val DOC_CLOCK_PROBE = "clock_probe"
        const val PERMISSION_DENIED_MSG =
            "Firestore permission denied on rm-robi-d2a3b. Open Firestore Database → Rules in Firebase Console and publish allow rules."
        const val QUOTA_EXCEEDED_MSG =
            "Firebase project rm-robi-d2a3b reached its daily free Spark quota (429 Quota exceeded). Wait for daily reset or upgrade to Blaze plan in Firebase Console."

        fun createFirestoreSafe(context: Context): FirebaseFirestore? {
            return try {
                val app = FirebaseApp.getApps(context.applicationContext).firstOrNull()
                    ?: FirebaseApp.initializeApp(context.applicationContext)
                if (app != null) FirebaseFirestore.getInstance(app) else null
            } catch (t: Throwable) {
                Log.w(TAG, "FirebaseFirestore unavailable, using local Room", t)
                null
            }
        }
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { error ->
        if (cont.isActive) cont.resumeWithException(error)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}

private fun DocumentSnapshot.longVal(key: String, default: Long = 0L): Long {
    val raw = get(key) ?: return default
    return when (raw) {
        is Number -> raw.toLong()
        is String -> raw.trim().toLongOrNull() ?: default
        is Timestamp -> raw.toDate().time
        else -> default
    }
}

private fun DocumentSnapshot.doubleVal(key: String, default: Double = 0.0): Double {
    val raw = get(key) ?: return default
    return when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.trim().toDoubleOrNull() ?: default
        else -> default
    }
}

private fun DocumentSnapshot.intVal(key: String, default: Int = 0): Int {
    val raw = get(key) ?: return default
    return when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull() ?: default
        else -> default
    }
}

private fun DocumentSnapshot.boolVal(vararg keys: String, default: Boolean = false): Boolean {
    for (key in keys) {
        val raw = get(key) ?: continue
        when (raw) {
            is Boolean -> return raw
            is String -> return raw.equals("true", ignoreCase = true)
            is Number -> return raw.toLong() != 0L
        }
    }
    return default
}

private fun DocumentSnapshot.toUserProfileOrNull(): UserProfile? {
    val uid = getString("userId")?.takeIf { it.isNotBlank() } ?: id.takeIf { it.isNotBlank() } ?: return null
    val phone = getString("phoneNumber") ?: return null
    val hash = getString("passwordHash") ?: return null
    val now = System.currentTimeMillis()
    return UserProfile(
        userId = uid,
        displayName = getString("displayName") ?: "Pilot",
        phoneNumber = phone,
        passwordHash = hash,
        virtualBalance = longVal("virtualBalance", 0L),
        totalBetsCount = longVal("totalBetsCount", 0L),
        totalWinsCount = longVal("totalWinsCount", 0L),
        totalWagered = longVal("totalWagered", 0L),
        totalWon = longVal("totalWon", 0L),
        accountStatus = getString("accountStatus") ?: AccountStatus.ACTIVE.name,
        lastActiveAt = longVal("lastActiveAt", now),
        createdAt = longVal("createdAt", now),
        updatedAt = longVal("updatedAt", now),
    )
}

private fun UserProfile.toFirestoreMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "displayName" to displayName,
    "phoneNumber" to phoneNumber,
    "passwordHash" to passwordHash,
    "virtualBalance" to virtualBalance,
    "totalBetsCount" to totalBetsCount,
    "totalWinsCount" to totalWinsCount,
    "totalWagered" to totalWagered,
    "totalWon" to totalWon,
    "accountStatus" to accountStatus,
    "lastActiveAt" to lastActiveAt,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt,
)

private fun DocumentSnapshot.toBetRecordOrNull(): BetRecord? {
    val uid = getString("userId") ?: return null
    val docId = longVal("id", id.toLongOrNull() ?: 0L)
    return BetRecord(
        id = docId,
        userId = uid,
        roundNumber = longVal("roundNumber", 0L),
        slotIndex = longVal("slotIndex", 1L),
        betAmount = longVal("betAmount", 0L),
        autoBet = getBoolean("autoBet") ?: false,
        autoCashoutTarget = doubleVal("autoCashoutTarget", 0.0),
        cashoutMultiplier = doubleVal("cashoutMultiplier", 0.0),
        crashMultiplier = doubleVal("crashMultiplier", 1.0),
        payoutAmount = longVal("payoutAmount", 0L),
        netProfit = longVal("netProfit", 0L),
        outcome = getString("outcome") ?: BetOutcome.LOST.name,
        createdAt = longVal("createdAt", System.currentTimeMillis()),
    )
}

private fun BetRecord.toFirestoreMap(): Map<String, Any> = mapOf(
    "id" to id,
    "userId" to userId,
    "roundNumber" to roundNumber,
    "slotIndex" to slotIndex,
    "betAmount" to betAmount,
    "autoBet" to autoBet,
    "autoCashoutTarget" to autoCashoutTarget,
    "cashoutMultiplier" to cashoutMultiplier,
    "crashMultiplier" to crashMultiplier,
    "payoutAmount" to payoutAmount,
    "netProfit" to netProfit,
    "outcome" to outcome,
    "createdAt" to createdAt,
)

private fun DocumentSnapshot.toGameRoundOrNull(): GameRound? {
    val uid = getString("createdByUserId") ?: return null
    val docId = longVal("id", id.toLongOrNull() ?: 0L)
    return GameRound(
        id = docId,
        createdByUserId = uid,
        roundNumber = longVal("roundNumber", 0L),
        crashMultiplier = doubleVal("crashMultiplier", 1.0),
        serverSeedHash = getString("serverSeedHash") ?: "",
        totalPlayers = longVal("totalPlayers", 0L),
        totalBetVolume = longVal("totalBetVolume", 0L),
        totalPayoutVolume = longVal("totalPayoutVolume", 0L),
        createdAt = longVal("createdAt", System.currentTimeMillis()),
    )
}

private fun GameRound.toFirestoreMap(): Map<String, Any> = mapOf(
    "id" to id,
    "createdByUserId" to createdByUserId,
    "roundNumber" to roundNumber,
    "crashMultiplier" to crashMultiplier,
    "serverSeedHash" to serverSeedHash,
    "totalPlayers" to totalPlayers,
    "totalBetVolume" to totalBetVolume,
    "totalPayoutVolume" to totalPayoutVolume,
    "createdAt" to createdAt,
)

private fun DocumentSnapshot.toWalletTransactionOrNull(): WalletTransaction? {
    val uid = getString("userId")?.takeIf { it.isNotBlank() } ?: return null
    val docId = longVal("id", id.toLongOrNull() ?: abs(id.hashCode().toLong()).coerceAtLeast(1L))
    val now = System.currentTimeMillis()
    return WalletTransaction(
        id = docId,
        userId = uid,
        userName = getString("userName") ?: "Pilot",
        type = getString("type") ?: WalletTxType.DEPOSIT.name,
        amount = longVal("amount", 0L),
        method = getString("method") ?: "bKash",
        accountNumber = getString("accountNumber") ?: "",
        transactionId = getString("transactionId") ?: "",
        referenceNote = getString("referenceNote") ?: "",
        status = getString("status") ?: WalletTxStatus.PENDING.name,
        adminNote = getString("adminNote"),
        createdAt = longVal("createdAt", now),
        updatedAt = longVal("updatedAt", now),
    )
}

private fun WalletTransaction.toFirestoreMap(): Map<String, Any> = buildMap {
    put("id", id)
    put("userId", userId)
    put("userName", userName)
    put("type", type)
    put("amount", amount)
    put("method", method)
    put("accountNumber", accountNumber)
    put("transactionId", transactionId)
    put("referenceNote", referenceNote)
    put("status", status)
    adminNote?.let { put("adminNote", it) }
    put("createdAt", createdAt)
    put("updatedAt", updatedAt)
}

private fun DocumentSnapshot.toGameSettingsOrNull(): GameSettings {
    return GameSettings(
        id = getString("id")?.takeIf { it == "config" } ?: "config",
        minBet = longVal("minBet", 10L),
        maxBet = longVal("maxBet", 50000L),
        houseEdgePercent = doubleVal("houseEdgePercent", 5.0),
        maxMultiplier = doubleVal("maxMultiplier", 250.0),
        demoStartingBalance = 0L,
        maintenanceMode = false,
        adminPinHash = getString("adminPinHash") ?: sha256Hex("Rsm321rsm@#"),
        bkashNumber = getString("bkashNumber") ?: "01700000000",
        nagadNumber = getString("nagadNumber") ?: "01800000000",
        hourly100xCount = intVal("hourly100xCount", 0),
        updatedAt = longVal("updatedAt", System.currentTimeMillis()),
    )
}

private fun GameSettings.toFirestoreMap(): Map<String, Any> = mapOf(
    "id" to id,
    "minBet" to minBet,
    "maxBet" to maxBet,
    "houseEdgePercent" to houseEdgePercent,
    "maxMultiplier" to maxMultiplier,
    "demoStartingBalance" to 0L,
    "zeroDefaultStartingBalance" to 0L,
    "maintenanceMode" to false,
    "liveMaintenanceEnabled" to false,
    "adminPinHash" to adminPinHash,
    "bkashNumber" to bkashNumber,
    "nagadNumber" to nagadNumber,
    "hourly100xCount" to hourly100xCount,
    "updatedAt" to updatedAt,
)

private fun DocumentSnapshot.toLiveArenaStateOrNull(): LiveArenaState? {
    val roundNum = longVal("roundNumber", 0L)
    if (roundNum <= 0L) return null
    return LiveArenaState(
        roundNumber = roundNum,
        phase = getString("phase") ?: "WAITING",
        phaseStartedAtMs = longVal("phaseStartedAtMs", System.currentTimeMillis()),
        targetCrashMultiplier = doubleVal("targetCrashMultiplier", 2.00).coerceAtLeast(1.00),
        actualCrashMultiplier = doubleVal("actualCrashMultiplier", 0.0),
        serverSeedHash = getString("serverSeedHash") ?: "",
        updatedAt = longVal("updatedAt", System.currentTimeMillis()),
    )
}

private fun LiveArenaState.toFirestoreMap(): Map<String, Any> = mapOf(
    "roundNumber" to roundNumber,
    "phase" to phase,
    "phaseStartedAtMs" to phaseStartedAtMs,
    "targetCrashMultiplier" to targetCrashMultiplier,
    "actualCrashMultiplier" to actualCrashMultiplier,
    "serverSeedHash" to serverSeedHash,
    "updatedAt" to updatedAt,
)

private fun DocumentSnapshot.toLiveBetRecordOrNull(): LiveBetRecord? {
    val uid = getString("userId") ?: return null
    val docId = getString("id") ?: id
    val cashedRaw = (get("cashedOutAt") as? Number)?.toDouble()?.takeIf { it > 0.0 }
    return LiveBetRecord(
        id = docId,
        roundNumber = longVal("roundNumber", 1L),
        userId = uid,
        playerName = getString("playerName") ?: "Pilot",
        slotIndex = intVal("slotIndex", 1),
        betAmount = longVal("betAmount", 0L),
        autoCashoutTarget = doubleVal("autoCashoutTarget", 999.0),
        cashedOutAt = cashedRaw,
        payoutAmount = longVal("payoutAmount", 0L),
        createdAt = longVal("createdAt", System.currentTimeMillis()),
    )
}

private fun LiveBetRecord.toFirestoreMap(): Map<String, Any> = buildMap {
    put("id", id)
    put("roundNumber", roundNumber)
    put("userId", userId)
    put("playerName", playerName)
    put("slotIndex", slotIndex)
    put("betAmount", betAmount)
    put("autoCashoutTarget", autoCashoutTarget)
    cashedOutAt?.let { put("cashedOutAt", it) }
    put("payoutAmount", payoutAmount)
    put("createdAt", createdAt)
}

