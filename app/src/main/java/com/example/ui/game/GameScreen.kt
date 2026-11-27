package com.example.ui.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.formatCredits
import com.example.data.formatMultiplier
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBgSurface
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorCardBg
import com.example.ui.theme.AviatorGreen
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierBlue
import com.example.ui.theme.TierGold
import com.example.ui.theme.TierPurple

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameScreen(
    viewModel: GameViewModel,
    onNavigateToWallet: () -> Unit,
    isExpandedWidth: Boolean,
) {
    val profileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val arenaState by viewModel.arenaState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showFullRoundHistory by remember { mutableStateOf(false) }

    LaunchedEffect(arenaState.transientMessage) {
        val msg = arenaState.transientMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearTransientMessage()
        }
    }

    val balance = (profileState as? UiState.Success<UserProfile?>)?.data?.virtualBalance ?: 0L

    Scaffold(
        containerColor = AviatorBgDeep,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top Aviator Header Bar + Virtual Balance Chip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(AviatorRed),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.FlightTakeoff,
                                contentDescription = null,
                                tint = TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                            )
                            Text(
                                text = stringResource(R.string.demo_virtual_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = TierGold,
                            )
                        }
                    }

                    Surface(
                        color = AviatorCardBg,
                        border = BorderStroke(1.dp, AviatorGreen.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onNavigateToWallet)
                            .testTag("header_balance_chip"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = stringResource(R.string.cd_wallet),
                                tint = AviatorGreen,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = formatCredits(balance),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = AviatorGreen,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }

            // Previous Round History Multiplier Pills Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (arenaState.recentRounds.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.no_recent_rounds_yet),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                )
                            }
                        } else {
                            items(arenaState.recentRounds, key = { "${it.roundNumber}_${it.seedHash}" }) { round ->
                                MultiplierBadge(multiplier = round.crashMultiplier)
                            }
                        }
                    }

                    IconButton(
                        onClick = { showFullRoundHistory = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("expand_round_history_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = stringResource(R.string.cd_round_history),
                            tint = TextSecondary,
                        )
                    }
                }
            }

            // Live Flight Canvas
            item {
                AviatorFlightCanvas(arenaState = arenaState)
            }

            // Two Separate Betting Slots (side-by-side on medium/expanded screens, stacked on phones)
            item {
                if (isExpandedWidth) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BettingSlotCard(
                            slot = arenaState.slot1,
                            phase = arenaState.phase,
                            currentMultiplier = arenaState.currentMultiplier,
                            onStepBet = { viewModel.stepSlotBetAmount(1, it) },
                            onSetBet = { viewModel.updateSlotBetAmount(1, it) },
                            onToggleAutoMode = { viewModel.toggleSlotAutoMode(1, it) },
                            onToggleAutoCashout = { viewModel.toggleSlotAutoCashout(1, it) },
                            onUpdateAutoCashout = { viewModel.updateSlotAutoCashoutTarget(1, it) },
                            onPrimaryAction = { viewModel.onSlotPrimaryAction(1) },
                            modifier = Modifier.weight(1f),
                        )
                        BettingSlotCard(
                            slot = arenaState.slot2,
                            phase = arenaState.phase,
                            currentMultiplier = arenaState.currentMultiplier,
                            onStepBet = { viewModel.stepSlotBetAmount(2, it) },
                            onSetBet = { viewModel.updateSlotBetAmount(2, it) },
                            onToggleAutoMode = { viewModel.toggleSlotAutoMode(2, it) },
                            onToggleAutoCashout = { viewModel.toggleSlotAutoCashout(2, it) },
                            onUpdateAutoCashout = { viewModel.updateSlotAutoCashoutTarget(2, it) },
                            onPrimaryAction = { viewModel.onSlotPrimaryAction(2) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        BettingSlotCard(
                            slot = arenaState.slot1,
                            phase = arenaState.phase,
                            currentMultiplier = arenaState.currentMultiplier,
                            onStepBet = { viewModel.stepSlotBetAmount(1, it) },
                            onSetBet = { viewModel.updateSlotBetAmount(1, it) },
                            onToggleAutoMode = { viewModel.toggleSlotAutoMode(1, it) },
                            onToggleAutoCashout = { viewModel.toggleSlotAutoCashout(1, it) },
                            onUpdateAutoCashout = { viewModel.updateSlotAutoCashoutTarget(1, it) },
                            onPrimaryAction = { viewModel.onSlotPrimaryAction(1) },
                        )
                        BettingSlotCard(
                            slot = arenaState.slot2,
                            phase = arenaState.phase,
                            currentMultiplier = arenaState.currentMultiplier,
                            onStepBet = { viewModel.stepSlotBetAmount(2, it) },
                            onSetBet = { viewModel.updateSlotBetAmount(2, it) },
                            onToggleAutoMode = { viewModel.toggleSlotAutoMode(2, it) },
                            onToggleAutoCashout = { viewModel.toggleSlotAutoCashout(2, it) },
                            onUpdateAutoCashout = { viewModel.updateSlotAutoCashoutTarget(2, it) },
                            onPrimaryAction = { viewModel.onSlotPrimaryAction(2) },
                        )
                    }
                }
            }

            // Live Players & Total Bets Display
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Groups,
                                    contentDescription = null,
                                    tint = AviatorRed,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.live_bets_header, arenaState.livePlayers.size),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                )
                            }
                            Text(
                                text = "Pool ${formatCredits(arenaState.totalLivePool)}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = TierGold,
                                fontSize = 13.sp,
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("Player", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1.3f))
                            Text("Bet", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(0.9f))
                            Text("Mult", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(0.7f))
                            Text("Cashout", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
                        }
                        HorizontalDivider(color = AviatorBorder)
                        Spacer(Modifier.height(6.dp))

                        arenaState.livePlayers.forEach { entry ->
                            val won = entry.cashedOutAt != null
                            Surface(
                                color = when {
                                    won -> AviatorGreen.copy(alpha = 0.14f)
                                    entry.isCurrentUser -> AviatorRed.copy(alpha = 0.14f)
                                    else -> AviatorBgSurface
                                },
                                border = if (won) BorderStroke(1.dp, AviatorGreen.copy(alpha = 0.45f)) else null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = entry.playerName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (entry.isCurrentUser) TextPrimary else TextSecondary,
                                        fontWeight = if (entry.isCurrentUser) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1.3f),
                                    )
                                    Text(
                                        text = formatCredits(entry.betAmount),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(0.9f),
                                    )
                                    Text(
                                        text = entry.cashedOutAt?.let { formatMultiplier(it) } ?: "-",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (won) AviatorGreen else TextSecondary,
                                        modifier = Modifier.weight(0.7f),
                                    )
                                    Text(
                                        text = if (won) formatCredits(entry.payoutAmount) else "-",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (won) AviatorGreen else TextSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFullRoundHistory) {
        ModalBottomSheet(
            onDismissRequest = { showFullRoundHistory = false },
            containerColor = AviatorBgSurface,
            contentColor = TextPrimary,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = stringResource(R.string.round_history_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(arenaState.recentRounds) { item ->
                        Surface(
                            color = AviatorCardBg,
                            border = BorderStroke(1.dp, AviatorBorder),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(
                                        text = "Round #${item.roundNumber}",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                    )
                                    Text(
                                        text = "Seed: ${item.seedHash}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                    )
                                }
                                MultiplierBadge(multiplier = item.crashMultiplier)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
fun MultiplierBadge(multiplier: Double) {
    val color = when {
        multiplier >= 10.0 -> TierGold
        multiplier >= 2.0 -> TierPurple
        else -> TierBlue
    }
    Surface(
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = formatMultiplier(multiplier),
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
