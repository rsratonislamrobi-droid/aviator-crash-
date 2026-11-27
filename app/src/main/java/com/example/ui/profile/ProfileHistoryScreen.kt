package com.example.ui.profile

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.BetOutcome
import com.example.data.BetRecord
import com.example.data.GameRound
import com.example.data.UiState
import com.example.data.UserProfile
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
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierGold
import java.util.Locale

@Composable
fun ProfileHistoryScreen(
    viewModel: ProfileHistoryViewModel,
    onSignOut: () -> Unit,
) {
    val profileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val betsState by viewModel.betsState.collectAsStateWithLifecycle()
    val roundsState by viewModel.roundsState.collectAsStateWithLifecycle()
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()

    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val profile = (profileState as? UiState.Success<UserProfile?>)?.data
    val bets = (betsState as? UiState.Success<List<BetRecord>>)?.data.orEmpty()
    val rounds = (roundsState as? UiState.Success<List<GameRound>>)?.data.orEmpty()

    var nameInput by remember(profile?.displayName) { mutableStateOf(profile?.displayName ?: "") }
    var newPinInput by remember { mutableStateOf("") }
    var showNewPin by remember { mutableStateOf(false) }
    var selectedHistoryTab by remember { mutableIntStateOf(0) } // 0 = Bets / Win-Loss, 1 = Rounds
    var betOutcomeFilter by remember { mutableStateOf("ALL") }

    LaunchedEffect(feedback) {
        if (feedback != null) {
            snackbarHostState.showSnackbar(feedback!!)
            viewModel.clearFeedback()
            newPinInput = ""
        }
    }

    val filteredBets = remember(bets, betOutcomeFilter) {
        when (betOutcomeFilter) {
            "WON" -> bets.filter { it.parsedOutcome == BetOutcome.WON }
            "LOST" -> bets.filter { it.parsedOutcome == BetOutcome.LOST }
            else -> bets
        }
    }

    Scaffold(
        containerColor = AviatorBgDeep,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.profile_and_history_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimary,
                    )
                    OutlinedButton(
                        onClick = onSignOut,
                        border = BorderStroke(1.dp, AviatorRed.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AviatorRed),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("logout_button"),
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

            // Account Profile & ID Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Person, contentDescription = null, tint = AviatorRed)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = profile?.displayName ?: "Pilot",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = TextPrimary,
                                    )
                                    if (!profile?.phoneNumber.isNullOrBlank()) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.Phone,
                                                contentDescription = null,
                                                tint = TextSecondary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = profile!!.phoneNumber,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = TextSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                            Surface(
                                color = AviatorGreen.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = profile?.accountStatus ?: "ACTIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AviatorGreen,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Surface(
                            color = AviatorBgSurface,
                            border = BorderStroke(1.dp, AviatorBorder),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("USER ID", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                    Text(
                                        text = profile?.userId ?: "-",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        profile?.userId?.let {
                                            clipboardManager.setText(AnnotatedString(it))
                                        }
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = stringResource(R.string.cd_copy_user_id),
                                        tint = TextSecondary,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        // Win / Loss Stats Grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatTile(
                                label = "Total Bets",
                                value = (profile?.totalBetsCount ?: 0L).toString(),
                                modifier = Modifier.weight(1f),
                            )
                            StatTile(
                                label = "Win Rate",
                                value = String.format(Locale.US, "%.1f%%", profile?.winRatePercent ?: 0.0),
                                valueColor = TierGold,
                                modifier = Modifier.weight(1f),
                            )
                            StatTile(
                                label = "Net P&L",
                                value = formatSignedCredits(profile?.netProfit ?: 0L),
                                valueColor = if ((profile?.netProfit ?: 0L) >= 0L) AviatorGreen else DangerCrimson,
                                modifier = Modifier.weight(1.2f),
                            )
                        }
                    }
                }
            }

            // Profile & 6-Digit Password Settings
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = TierGold)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.account_security_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                            )
                        }
                        Spacer(Modifier.height(10.dp))

                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it.take(40) },
                            label = { Text(stringResource(R.string.player_name_label)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AviatorRed,
                                unfocusedBorderColor = AviatorBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_name_input"),
                        )
                        Spacer(Modifier.height(10.dp))

                        OutlinedTextField(
                            value = newPinInput,
                            onValueChange = { s -> newPinInput = s.filter { it.isDigit() }.take(6) },
                            label = { Text(stringResource(R.string.new_six_digit_password_optional)) },
                            placeholder = { Text("6 digits (optional)", color = TextSecondary.copy(alpha = 0.6f)) },
                            trailingIcon = {
                                IconButton(onClick = { showNewPin = !showNewPin }) {
                                    Icon(
                                        imageVector = if (showNewPin) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = stringResource(R.string.cd_toggle_password),
                                        tint = TextSecondary,
                                    )
                                }
                            },
                            singleLine = true,
                            visualTransformation = if (showNewPin) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AviatorRed,
                                unfocusedBorderColor = AviatorBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_pin_input"),
                        )

                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                viewModel.saveProfile(
                                    displayName = nameInput,
                                    newSixDigitPin = newPinInput,
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("save_profile_pin_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = AviatorRed, contentColor = TextPrimary),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Save Profile & Password", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Win/Loss Bet History & Game Round History Tabs
            item {
                TabRow(
                    selectedTabIndex = selectedHistoryTab,
                    containerColor = AviatorCardBg,
                    contentColor = TextPrimary,
                    indicator = { tabPositions ->
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(tabPositions[selectedHistoryTab]),
                            color = AviatorRed,
                        )
                    },
                ) {
                    Tab(
                        selected = selectedHistoryTab == 0,
                        onClick = { selectedHistoryTab = 0 },
                        text = { Text("Win/Loss History (${bets.size})") },
                    )
                    Tab(
                        selected = selectedHistoryTab == 1,
                        onClick = { selectedHistoryTab = 1 },
                        text = { Text("Game Rounds (${rounds.size})") },
                    )
                }
            }

            if (selectedHistoryTab == 0) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ALL", "WON", "LOST").forEach { filter ->
                            FilterChip(
                                selected = betOutcomeFilter == filter,
                                onClick = { betOutcomeFilter = filter },
                                label = { Text(filter) },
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
                    item {
                        EmptyHistoryBox("No bets recorded yet. Place a bet in the Aviator arena!")
                    }
                } else {
                    items(filteredBets, key = { it.id }) { bet ->
                        BetHistoryRow(bet)
                    }
                }
            } else {
                if (rounds.isEmpty()) {
                    item {
                        EmptyHistoryBox("No completed rounds yet.")
                    }
                } else {
                    items(rounds, key = { it.id }) { round ->
                        Surface(
                            color = AviatorCardBg,
                            border = BorderStroke(1.dp, AviatorBorder),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text("Round #${round.roundNumber}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                    Text(
                                        text = "${round.totalPlayers} players • Pool ${formatCredits(round.totalBetVolume)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                    )
                                }
                                MultiplierBadge(multiplier = round.crashMultiplier)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = TextPrimary,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = AviatorBgSurface,
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BetHistoryRow(bet: BetRecord) {
    val won = bet.parsedOutcome == BetOutcome.WON
    Surface(
        color = AviatorCardBg,
        border = BorderStroke(1.dp, if (won) AviatorGreen.copy(alpha = 0.4f) else AviatorBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Round #${bet.roundNumber} • Slot ${bet.slotIndex}",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                Text(
                    text = if (won) {
                        "Bet ${formatCredits(bet.betAmount)} • Cashed @ ${formatMultiplier(bet.cashoutMultiplier)}"
                    } else {
                        "Bet ${formatCredits(bet.betAmount)} • Crashed @ ${formatMultiplier(bet.crashMultiplier)}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatSignedCredits(bet.netProfit),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = if (won) AviatorGreen else DangerCrimson,
                )
                Text(
                    text = bet.outcome,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (won) AviatorGreen else DangerCrimson,
                )
            }
        }
    }
}

@Composable
private fun EmptyHistoryBox(text: String) {
    Surface(
        color = AviatorCardBg,
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.padding(18.dp),
        )
    }
}
