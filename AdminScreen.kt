package com.example.ui.admin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AccountStatus
import com.example.data.BetOutcome
import com.example.data.BetRecord
import com.example.data.GameRound
import com.example.data.UserProfile
import com.example.data.WalletTransaction
import com.example.data.WalletTxStatus
import com.example.data.WalletTxType
import com.example.data.formatCredits
import com.example.data.formatMultiplier
import com.example.data.formatSignedCredits
import com.example.ui.game.MultiplierBadge
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBgSurface
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorCardBg
import com.example.ui.theme.AviatorGreen
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.BkashPink
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NagadOrange
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierGold
import com.example.ui.theme.TierPurple
import com.example.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminScreen(
    viewModel: AdminViewModel,
    onLogout: () -> Unit,
) {
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(onBack = onLogout)

    LaunchedEffect(feedback) {
        if (feedback != null) {
            snackbarHostState.showSnackbar(feedback!!)
            viewModel.clearFeedback()
        }
    }

    Scaffold(
        containerColor = AviatorBgDeep,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        AdminDashboardContent(
            viewModel = viewModel,
            onLogout = onLogout,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }
}

@Composable
private fun AdminDashboardContent(
    viewModel: AdminViewModel,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val users by viewModel.allUsers.collectAsStateWithLifecycle()
    val transactions by viewModel.allTransactions.collectAsStateWithLifecycle()
    val rounds by viewModel.allRounds.collectAsStateWithLifecycle()
    val bets by viewModel.allBets.collectAsStateWithLifecycle()
    val settings by viewModel.gameSettings.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val syncError by viewModel.syncError.collectAsStateWithLifecycle()

    val sections = listOf("Dashboard", "Bets", "Requests", "Users", "Rounds", "Settings")
    var selectedSection by remember { mutableIntStateOf(0) }
    var betFilter by remember { mutableStateOf("ALL") }
    var txFilter by remember { mutableStateOf("ALL") }
    var balanceEditTarget by remember { mutableStateOf<UserProfile?>(null) }

    val usersById = remember(users) { users.associateBy { it.userId } }
    val pendingTx = remember(transactions) {
        transactions.filter { it.parsedStatus == WalletTxStatus.PENDING }
    }
    val filteredTx = remember(transactions, txFilter) {
        when (txFilter) {
            "PENDING" -> transactions.filter { it.parsedStatus == WalletTxStatus.PENDING }
            "APPROVED" -> transactions.filter { it.parsedStatus == WalletTxStatus.APPROVED }
            "REJECTED" -> transactions.filter { it.parsedStatus == WalletTxStatus.REJECTED }
            else -> transactions
        }
    }
    val filteredBets = remember(bets, betFilter) {
        when (betFilter) {
            "PROFIT" -> bets.filter { it.houseProfit > 0L }
            "WON" -> bets.filter { it.parsedOutcome == BetOutcome.WON }
            else -> bets
        }
    }

    LazyColumn(
        modifier = modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.admin_panel_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimary,
                    )
                    Text(
                        text = "${pendingTx.size} pending requests • ${bets.size} bets recorded",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (pendingTx.isNotEmpty()) WarningAmber else AviatorGreen,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { viewModel.refreshAllData(showMessage = true) },
                        enabled = !isRefreshing,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("admin_refresh_button"),
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = AviatorGreen,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh Admin Data",
                                tint = AviatorGreen,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onLogout,
                        border = BorderStroke(1.dp, AviatorRed.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AviatorRed),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("admin_logout_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Logout")
                    }
                }
            }
        }

        if (!syncError.isNullOrBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = DangerCrimson.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, DangerCrimson),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("admin_sync_error_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Cloud Sync Alert",
                            style = MaterialTheme.typography.titleSmall,
                            color = DangerCrimson,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = syncError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                        )
                        OutlinedButton(
                            onClick = { viewModel.refreshAllData(showMessage = true) },
                            enabled = !isRefreshing,
                            border = BorderStroke(1.dp, DangerCrimson),
                            modifier = Modifier.height(40.dp),
                        ) {
                            Text("Retry Sync", color = DangerCrimson)
                        }
                    }
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sections.indices.toList()) { idx ->
                    val labelText = if (idx == 2 && pendingTx.isNotEmpty()) {
                        "Requests (${pendingTx.size})"
                    } else {
                        sections[idx]
                    }
                    FilterChip(
                        selected = selectedSection == idx,
                        onClick = { selectedSection = idx },
                        label = { Text(labelText) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AviatorRed,
                            selectedLabelColor = TextPrimary,
                            labelColor = TextSecondary,
                        ),
                        modifier = Modifier.testTag("admin_tab_${sections[idx].lowercase()}"),
                    )
                }
            }
        }

        when (selectedSection) {
            0 -> {
                // Dashboard & Reports/Statistics
                val activeUsers = users.count { it.parsedStatus == AccountStatus.ACTIVE }
                val totalWagered = users.sumOf { it.totalWagered }
                val totalWon = users.sumOf { it.totalWon }
                val netHouse = totalWagered - totalWon
                val pendingDep = pendingTx.count { it.parsedType == WalletTxType.DEPOSIT }
                val pendingWith = pendingTx.count { it.parsedType == WalletTxType.WITHDRAWAL }
                val avgCrash = if (rounds.isNotEmpty()) rounds.map { it.crashMultiplier }.average() else 0.0
                val maxCrash = rounds.maxOfOrNull { it.crashMultiplier } ?: 0.0
                val actualWinPct = if (totalWagered > 0L) (totalWon.toDouble() / totalWagered.toDouble()) * 100.0 else settings.playerPayoutPercent
                val actualHousePct = 100.0 - actualWinPct

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AdminMetricCard(
                                label = stringResource(R.string.admin_total_bets_placed),
                                value = formatCredits(totalWagered),
                                valueColor = TierGold,
                                modifier = Modifier.weight(1f),
                            )
                            AdminMetricCard(
                                label = stringResource(R.string.admin_total_house_profit),
                                value = formatSignedCredits(netHouse),
                                valueColor = if (netHouse >= 0L) AviatorGreen else DangerCrimson,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AdminMetricCard("Total Users", users.size.toString(), TextPrimary, Modifier.weight(1f))
                            AdminMetricCard("Active Users", activeUsers.toString(), AviatorGreen, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AdminMetricCard("Pending Deposits", pendingDep.toString(), WarningAmber, Modifier.weight(1f))
                            AdminMetricCard("Pending Withdraws", pendingWith.toString(), AviatorRed, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AdminMetricCard("Total Paid Out", formatCredits(totalWon), TierPurple, Modifier.weight(1f))
                            AdminMetricCard("Avg / Peak Crash", "${formatMultiplier(avgCrash)} / ${formatMultiplier(maxCrash)}", TextPrimary, Modifier.weight(1f))
                        }
                    }
                }

                // 80% Win / 20% House Profit Control Monitor Card
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                        border = BorderStroke(1.dp, AviatorGreen.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.payout_profit_split_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Configured Target: %.1f%% Win Payout • %.1f%% House Profit",
                                    settings.playerPayoutPercent,
                                    settings.houseEdgePercent,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TierGold,
                            )
                            LinearProgressIndicator(
                                progress = { (actualWinPct / 100.0).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(8.dp),
                                color = AviatorGreen,
                                trackColor = AviatorRed,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = String.format(Locale.US, "Actual Player Win: %.1f%%", actualWinPct),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AviatorGreen,
                                )
                                Text(
                                    text = String.format(Locale.US, "Actual House Profit: %.1f%%", actualHousePct),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (actualHousePct >= 0.0) TierGold else DangerCrimson,
                                )
                            }
                            Text(
                                text = "Auto-Crash Cap: Plane bursts once round wins hit ${String.format(Locale.US, "%.0f%%", settings.playerPayoutPercent)} of pool (${String.format(Locale.US, "%.0f%%", settings.houseEdgePercent)} guaranteed Admin profit)",
                                style = MaterialTheme.typography.labelSmall,
                                color = TierGold,
                            )
                        }
                    }
                }

                // Active bKash / Nagad Numbers Summary Card
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                        border = BorderStroke(1.dp, AviatorBorder),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("bKash & Nagad Numbers", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                TextButton(onClick = { selectedSection = 5 }) {
                                    Text("Edit in Settings", color = TierGold)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(
                                    color = BkashPink.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, BkashPink.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text("bKash", style = MaterialTheme.typography.labelSmall, color = BkashPink)
                                        Text(
                                            text = settings.bkashNumber.ifBlank { "Not Set" },
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary,
                                        )
                                    }
                                }
                                Surface(
                                    color = NagadOrange.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, NagadOrange.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text("Nagad", style = MaterialTheme.typography.labelSmall, color = NagadOrange)
                                        Text(
                                            text = settings.nagadNumber.ifBlank { "Not Set" },
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Recent Rounds & Profit Preview on Dashboard
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.recent_rounds_profit_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        TextButton(onClick = { selectedSection = 4 }) {
                            Text("All Rounds (${rounds.size})", color = TierGold)
                        }
                    }
                }
                if (rounds.isEmpty()) {
                    item { AdminEmptyCard("No completed rounds recorded yet.") }
                } else {
                    items(rounds.take(3), key = { "dash_round_${it.id}" }) { round ->
                        AdminRoundRow(round = round)
                    }
                }

                // Recent Bets & Profit Preview on Dashboard
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.recent_bets_profit_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        TextButton(onClick = { selectedSection = 1 }) {
                            Text("View All (${bets.size})", color = TierGold)
                        }
                    }
                }
                if (bets.isEmpty()) {
                    item { AdminEmptyCard("No bets placed yet.") }
                } else {
                    items(bets.take(5), key = { "dash_bet_${it.id}" }) { bet ->
                        AdminBetRow(bet = bet, player = usersById[bet.userId])
                    }
                }
            }

            1 -> {
                // Dedicated Per-Bet Amount & House Profit Ledger
                val recordedStakeSum = bets.sumOf { it.betAmount }
                val recordedPayoutSum = bets.sumOf { it.payoutAmount }
                val recordedProfitSum = recordedStakeSum - recordedPayoutSum

                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                        border = BorderStroke(1.dp, TierGold.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.all_bets_profit_ledger),
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AdminMetricCard(
                                    label = "Total Bet Stake (${bets.size})",
                                    value = formatCredits(recordedStakeSum),
                                    valueColor = TierGold,
                                    modifier = Modifier.weight(1f),
                                )
                                AdminMetricCard(
                                    label = "Net House Profit",
                                    value = formatSignedCredits(recordedProfitSum),
                                    valueColor = if (recordedProfitSum >= 0L) AviatorGreen else DangerCrimson,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(
                                text = "Total Paid to Players: ${formatCredits(recordedPayoutSum)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ALL" to "All Bets", "PROFIT" to "House Profit", "WON" to "Player Won").forEach { (key, label) ->
                            FilterChip(
                                selected = betFilter == key,
                                onClick = { betFilter = key },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AviatorRed.copy(alpha = 0.25f),
                                    selectedLabelColor = TextPrimary,
                                    labelColor = TextSecondary,
                                ),
                            )
                        }
                    }
                }

                if (filteredBets.isEmpty()) {
                    item { AdminEmptyCard("No bets match this filter yet.") }
                } else {
                    items(filteredBets, key = { "bet_${it.id}" }) { bet ->
                        AdminBetRow(bet = bet, player = usersById[bet.userId])
                    }
                }
            }

            2 -> {
                // Deposit & Withdrawal Management
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(
                            listOf(
                                "ALL" to "All (${transactions.size})",
                                "PENDING" to "Pending (${pendingTx.size})",
                                "APPROVED" to "Approved",
                                "REJECTED" to "Rejected",
                            )
                        ) { (key, label) ->
                            FilterChip(
                                selected = txFilter == key,
                                onClick = { txFilter = key },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AviatorRed.copy(alpha = 0.25f),
                                    selectedLabelColor = TextPrimary,
                                    labelColor = TextSecondary,
                                ),
                            )
                        }
                    }
                }
                if (filteredTx.isEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AdminEmptyCard(
                                if (transactions.isEmpty()) {
                                    "No deposit or withdrawal requests found."
                                } else {
                                    "No ${txFilter.lowercase()} requests."
                                }
                            )
                            OutlinedButton(
                                onClick = { viewModel.refreshAllData(showMessage = true) },
                                border = BorderStroke(1.dp, AviatorGreen),
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = AviatorGreen, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Refresh Requests", color = AviatorGreen)
                            }
                        }
                    }
                } else {
                    items(filteredTx, key = { "tx_${it.id}_${it.createdAt}_${it.userId}" }) { tx ->
                        AdminTransactionRow(
                            tx = tx,
                            onApprove = { viewModel.processTransaction(tx, approve = true, note = "Approved by Admin") },
                            onReject = { viewModel.processTransaction(tx, approve = false, note = "Rejected by Admin") },
                        )
                    }
                }
            }

            3 -> {
                // User Management & Balance Management
                if (users.isEmpty()) {
                    item { AdminEmptyCard("No registered users yet.") }
                } else {
                    items(users, key = { it.userId }) { user ->
                        AdminUserRow(
                            user = user,
                            onEditBalance = { balanceEditTarget = user },
                            onToggleStatus = { viewModel.toggleUserStatus(user) },
                        )
                    }
                }
            }

            4 -> {
                // Global Game Round History with Per-Round Total Bet & House Profit
                val roundsBetSum = rounds.sumOf { it.totalBetVolume }
                val roundsPayoutSum = rounds.sumOf { it.totalPayoutVolume }
                val roundsProfitSum = roundsBetSum - roundsPayoutSum

                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                        border = BorderStroke(1.dp, AviatorGreen.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.round_profit_ledger_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AdminMetricCard(
                                    label = "Total Round Bets (${rounds.size})",
                                    value = formatCredits(roundsBetSum),
                                    valueColor = TierGold,
                                    modifier = Modifier.weight(1f),
                                )
                                AdminMetricCard(
                                    label = "Total Round Profit",
                                    value = formatSignedCredits(roundsProfitSum),
                                    valueColor = if (roundsProfitSum >= 0L) AviatorGreen else DangerCrimson,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(
                                text = "Total Round Payouts: ${formatCredits(roundsPayoutSum)} • Min ${String.format(Locale.US, "%.0f%%", settings.houseEdgePercent)} Admin profit guaranteed per round",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }
                }
                if (rounds.isEmpty()) {
                    item { AdminEmptyCard("No completed rounds recorded yet.") }
                } else {
                    items(rounds.take(60), key = { "r_${it.id}" }) { round ->
                        AdminRoundRow(round = round)
                    }
                }
            }

            5 -> {
                // Game Settings + Admin bKash/Nagad Numbers + 95/5 Profit Split
                item {
                    var bkashNum by remember(settings.bkashNumber) { mutableStateOf(settings.bkashNumber) }
                    var nagadNum by remember(settings.nagadNumber) { mutableStateOf(settings.nagadNumber) }
                    var minBet by remember(settings.minBet) { mutableStateOf(settings.minBet.toString()) }
                    var maxBet by remember(settings.maxBet) { mutableStateOf(settings.maxBet.toString()) }
                    var houseEdge by remember(settings.houseEdgePercent) { mutableStateOf(String.format(Locale.US, "%.1f", settings.houseEdgePercent)) }
                    var maxMult by remember(settings.maxMultiplier) { mutableStateOf(String.format(Locale.US, "%.1f", settings.maxMultiplier)) }
                    var newAdminPassword by remember { mutableStateOf("") }

                    val parsedEdge = (houseEdge.toDoubleOrNull() ?: 5.0).coerceIn(1.0, 50.0)
                    val winReturnPreview = 100.0 - parsedEdge

                    Card(
                        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                        border = BorderStroke(1.dp, AviatorBorder),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("bKash & Nagad Payment Numbers", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                            Text(
                                text = "Players see these numbers when depositing and select bKash or Nagad during Withdraw.",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )

                            OutlinedTextField(
                                value = bkashNum,
                                onValueChange = { raw -> bkashNum = raw.filter { it.isDigit() || it == '+' }.take(16) },
                                label = { Text(stringResource(R.string.admin_bkash_number_label)) },
                                leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = BkashPink) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BkashPink,
                                    unfocusedBorderColor = AviatorBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                ),
                                modifier = Modifier.fillMaxWidth().testTag("admin_bkash_input"),
                            )

                            OutlinedTextField(
                                value = nagadNum,
                                onValueChange = { raw -> nagadNum = raw.filter { it.isDigit() || it == '+' }.take(16) },
                                label = { Text(stringResource(R.string.admin_nagad_number_label)) },
                                leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = NagadOrange) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = NagadOrange,
                                    unfocusedBorderColor = AviatorBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                ),
                                modifier = Modifier.fillMaxWidth().testTag("admin_nagad_input"),
                            )

                            Spacer(Modifier.height(4.dp))
                            Text("Payout Split & Game Configuration", style = MaterialTheme.typography.titleLarge, color = TextPrimary)

                            AdminField(
                                label = "House Profit Retention % (Default 5 = 95% Win)",
                                value = houseEdge,
                                onValueChange = { houseEdge = it },
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Live Rule: %.1f%% Player Win Payout • %.1f%% House Profit",
                                    winReturnPreview,
                                    parsedEdge,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = AviatorGreen,
                            )

                            AdminField("Min Bet (Credits)", minBet, { minBet = it.filter(Char::isDigit) })
                            AdminField("Max Bet (Credits)", maxBet, { maxBet = it.filter(Char::isDigit) })
                            AdminField("Max Crash Multiplier", maxMult, { maxMult = it })
                            AdminField(
                                label = "New Admin Password (optional)",
                                value = newAdminPassword,
                                onValueChange = { newAdminPassword = it.take(24) },
                                numeric = false,
                                isPassword = true,
                            )

                            Button(
                                onClick = {
                                    viewModel.saveSettings(
                                        minBetText = minBet,
                                        maxBetText = maxBet,
                                        houseEdgeText = houseEdge,
                                        maxMultText = maxMult,
                                        startingBalText = "0",
                                        bkashNumberText = bkashNum,
                                        nagadNumberText = nagadNum,
                                        maintenanceMode = false,
                                        newAdminPassword = newAdminPassword,
                                    )
                                    newAdminPassword = ""
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("admin_save_settings_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = AviatorGreen, contentColor = AviatorBgDeep),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Save All Settings", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    balanceEditTarget?.let { target ->
        BalanceAdjustDialog(
            user = target,
            onDismiss = { balanceEditTarget = null },
            onConfirm = { amountText, isCredit, note ->
                viewModel.adjustUserBalance(target, amountText, isCredit, note)
                balanceEditTarget = null
            },
        )
    }
}

@Composable
private fun AdminRoundRow(round: GameRound) {
    val profit = round.houseProfit
    val profitPositive = profit >= 0L
    val dateFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
    val dateStr = dateFmt.format(Date(round.createdAt))

    Surface(
        color = AviatorCardBg,
        border = BorderStroke(
            width = 1.dp,
            color = if (profitPositive) AviatorGreen.copy(alpha = 0.4f) else DangerCrimson.copy(alpha = 0.5f),
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Round #${round.roundNumber}",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                    )
                    Text(
                        text = "${round.totalPlayers} players • $dateStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                MultiplierBadge(multiplier = round.crashMultiplier)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Total Bet", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text(
                        text = formatCredits(round.totalBetVolume),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = TierGold,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Win Paid", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text(
                        text = formatCredits(round.totalPayoutVolume),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale.US, "Profit (%.1f%%)", round.houseProfitPercent),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                    Text(
                        text = formatSignedCredits(profit),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = if (profitPositive) AviatorGreen else DangerCrimson,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminBetRow(
    bet: BetRecord,
    player: UserProfile?,
) {
    val houseProfit = bet.houseProfit
    val houseGained = houseProfit >= 0L
    val won = bet.parsedOutcome == BetOutcome.WON
    val dateFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
    val dateStr = dateFmt.format(Date(bet.createdAt))

    Surface(
        color = AviatorCardBg,
        border = BorderStroke(
            width = 1.dp,
            color = if (houseGained) AviatorGreen.copy(alpha = 0.35f) else DangerCrimson.copy(alpha = 0.35f),
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val playerLabel = if (player != null) {
                        "${player.displayName} (${player.phoneNumber})"
                    } else {
                        bet.userId.take(12)
                    }
                    Text(
                        text = playerLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                    )
                    Text(
                        text = "Round #${bet.roundNumber} • Slot ${bet.slotIndex} • $dateStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Bet ${formatCredits(bet.betAmount)}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = TierGold,
                    )
                    Text(
                        text = "Profit ${formatSignedCredits(houseProfit)}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = if (houseGained) AviatorGreen else DangerCrimson,
                    )
                }
            }
            Text(
                text = if (won) {
                    "Player cashed @ ${formatMultiplier(bet.cashoutMultiplier)} • Paid ${formatCredits(bet.payoutAmount)}"
                } else {
                    "Flew away @ ${formatMultiplier(bet.crashMultiplier)} • Payout ৳0"
                },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun AdminMetricCard(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = AviatorCardBg,
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = valueColor,
            )
        }
    }
}

@Composable
private fun AdminTransactionRow(
    tx: WalletTransaction,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    val isPending = tx.parsedStatus == WalletTxStatus.PENDING
    val statusColor = when (tx.parsedStatus) {
        WalletTxStatus.APPROVED -> AviatorGreen
        WalletTxStatus.PENDING -> WarningAmber
        WalletTxStatus.REJECTED -> DangerCrimson
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
        border = BorderStroke(1.dp, if (isPending) WarningAmber.copy(alpha = 0.5f) else AviatorBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${tx.userName} • ${tx.type}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    val channelDetail = if (tx.accountNumber.isNotBlank()) {
                        "${tx.method}: ${tx.accountNumber}"
                    } else {
                        tx.method
                    }
                    Text(
                        text = channelDetail,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = when (tx.method) {
                            "bKash" -> BkashPink
                            "Nagad" -> NagadOrange
                            else -> TierGold
                        },
                    )
                    if (tx.transactionId.isNotBlank()) {
                        Text(
                            text = "TrxID: ${tx.transactionId}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = TierGold,
                        )
                    }
                    if (tx.referenceNote.isNotBlank()) {
                        Text(tx.referenceNote, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatCredits(tx.amount),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                    )
                    Text(tx.status, style = MaterialTheme.typography.labelSmall, color = statusColor)
                }
            }
            if (isPending) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onApprove,
                        modifier = Modifier.weight(1f).height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AviatorGreen, contentColor = AviatorBgDeep),
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Approve", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onReject,
                        modifier = Modifier.weight(1f).height(48.dp),
                        border = BorderStroke(1.dp, DangerCrimson),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerCrimson),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reject", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminUserRow(
    user: UserProfile,
    onEditBalance: () -> Unit,
    onToggleStatus: () -> Unit,
) {
    val active = user.parsedStatus == AccountStatus.ACTIVE
    Card(
        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(user.displayName, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text(user.phoneNumber.ifBlank { user.userId }, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
                Text(
                    text = formatCredits(user.virtualBalance),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AviatorGreen,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onEditBalance,
                    modifier = Modifier.weight(1f).height(48.dp),
                    border = BorderStroke(1.dp, TierGold),
                ) {
                    Text("Adjust Balance", color = TierGold)
                }
                OutlinedButton(
                    onClick = onToggleStatus,
                    modifier = Modifier.weight(1f).height(48.dp),
                    border = BorderStroke(1.dp, if (active) DangerCrimson else AviatorGreen),
                ) {
                    Text(
                        text = if (active) "Suspend" else "Activate",
                        color = if (active) DangerCrimson else AviatorGreen,
                    )
                }
            }
        }
    }
}

@Composable
private fun BalanceAdjustDialog(
    user: UserProfile,
    onDismiss: () -> Unit,
    onConfirm: (String, Boolean, String) -> Unit,
) {
    var amount by remember { mutableStateOf("1000") }
    var isCredit by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("Admin balance adjustment") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AviatorBgSurface,
        title = { Text("Adjust ${user.displayName}", color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Current: ${formatCredits(user.virtualBalance)}", color = AviatorGreen, fontFamily = JetBrainsMonoFontFamily)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = isCredit,
                        onClick = { isCredit = true },
                        label = { Text("+ Credit") },
                    )
                    FilterChip(
                        selected = !isCredit,
                        onClick = { isCredit = false },
                        label = { Text("- Debit") },
                    )
                }
                AdminField("Amount", amount, { amount = it.filter(Char::isDigit) })
                AdminField("Note", note, { note = it.take(100) }, numeric = false)
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(amount, isCredit, note) },
                colors = ButtonDefaults.buttonColors(containerColor = AviatorGreen, contentColor = AviatorBgDeep),
            ) {
                Text("Apply", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        },
    )
}

@Composable
private fun AdminField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    numeric: Boolean = true,
    isPassword: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                isPassword -> KeyboardType.Password
                numeric -> KeyboardType.Decimal
                else -> KeyboardType.Text
            }
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AviatorRed,
            unfocusedBorderColor = AviatorBorder,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AdminEmptyCard(message: String) {
    Surface(
        color = AviatorCardBg,
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(message, color = TextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(18.dp))
    }
}
