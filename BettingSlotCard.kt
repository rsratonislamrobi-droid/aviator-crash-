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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.R
import com.example.data.formatCredits
import com.example.data.formatMultiplier
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBgSurface
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorCardBg
import com.example.ui.theme.AviatorCardElevated
import com.example.ui.theme.AviatorGreen
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierGold
import com.example.ui.theme.WarningAmber
import kotlin.math.roundToLong

@Composable
fun BettingSlotCard(
    slot: BetSlotState,
    phase: FlightPhase,
    currentMultiplier: Double,
    onStepBet: (Long) -> Unit,
    onSetBet: (Long) -> Unit,
    onToggleAutoMode: (Boolean) -> Unit,
    onToggleAutoCashout: (Boolean) -> Unit,
    onUpdateAutoCashout: (Double) -> Unit,
    onPrimaryAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quickBets = listOf(100L, 200L, 500L, 10000L)
    val isLockedInFlight = slot.status == SlotStatus.ACTIVE_IN_FLIGHT || slot.status == SlotStatus.QUEUED_NEXT_ROUND

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
        border = BorderStroke(
            width = 1.dp,
            color = when (slot.status) {
                SlotStatus.ACTIVE_IN_FLIGHT -> TierGold
                SlotStatus.CASHED_OUT -> AviatorGreen
                SlotStatus.QUEUED_NEXT_ROUND -> WarningAmber
                else -> AviatorBorder
            },
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Top bar: Slot label + Manual / Auto segmented switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "SLOT ${slot.slotIndex}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.Bold,
                )

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(AviatorBgDeep)
                        .padding(3.dp),
                ) {
                    ModePill(
                        label = stringResource(R.string.mode_manual),
                        selected = !slot.autoMode,
                        onClick = { onToggleAutoMode(false) },
                        tag = "slot_${slot.slotIndex}_manual_tab",
                    )
                    ModePill(
                        label = stringResource(R.string.mode_auto),
                        selected = slot.autoMode,
                        onClick = { onToggleAutoMode(true) },
                        tag = "slot_${slot.slotIndex}_auto_tab",
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Main Row: Amount Stepper + Quick Bets (left) & Big Bet / Cashout Button (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1.1f)) {
                    // Amount Stepper
                    Surface(
                        color = AviatorBgDeep,
                        border = BorderStroke(1.dp, AviatorBorder),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            IconButton(
                                onClick = { onStepBet(-50L) },
                                enabled = !isLockedInFlight,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("slot_${slot.slotIndex}_minus"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Remove,
                                    contentDescription = stringResource(R.string.cd_decrease_bet),
                                    tint = if (isLockedInFlight) TextSecondary.copy(alpha = 0.4f) else TextPrimary,
                                )
                            }

                            Text(
                                text = formatCredits(slot.betAmount),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            IconButton(
                                onClick = { onStepBet(50L) },
                                enabled = !isLockedInFlight,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("slot_${slot.slotIndex}_plus"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cd_increase_bet),
                                    tint = if (isLockedInFlight) TextSecondary.copy(alpha = 0.4f) else TextPrimary,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Quick Bet Buttons: 100, 200, 500, 10,000
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        quickBets.forEach { preset ->
                            val selected = slot.betAmount == preset
                            OutlinedButton(
                                onClick = { onSetBet(preset) },
                                enabled = !isLockedInFlight,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .testTag("slot_${slot.slotIndex}_quick_$preset"),
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) AviatorRed else AviatorBorder,
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) AviatorRed.copy(alpha = 0.2f) else AviatorBgSurface,
                                    contentColor = TextPrimary,
                                ),
                            ) {
                                Text(
                                    text = if (preset == 10000L) "10K" else preset.toString(),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Right Column: Big Primary Action Button (BET / CANCEL / CASH OUT)
                val (btnColor, btnTextColor, primaryLabel, secondaryLabel, enabled) = when (slot.status) {
                    SlotStatus.ACTIVE_IN_FLIGHT -> {
                        if (phase == FlightPhase.FLYING) {
                            val livePayout = (slot.betAmount * currentMultiplier).roundToLong()
                            ActionButtonStyle(
                                bg = TierGold,
                                fg = AviatorBgDeep,
                                title = stringResource(R.string.action_cash_out),
                                subtitle = formatCredits(livePayout),
                                enabled = true,
                            )
                        } else {
                            ActionButtonStyle(
                                bg = AviatorCardElevated,
                                fg = TextSecondary,
                                title = stringResource(R.string.action_wait),
                                subtitle = formatCredits(slot.betAmount),
                                enabled = false,
                            )
                        }
                    }
                    SlotStatus.QUEUED_NEXT_ROUND -> {
                        ActionButtonStyle(
                            bg = AviatorRed,
                            fg = TextPrimary,
                            title = stringResource(R.string.action_cancel),
                            subtitle = if (phase == FlightPhase.FLYING) "Queued Next" else "Tap to Cancel",
                            enabled = true,
                        )
                    }
                    else -> {
                        ActionButtonStyle(
                            bg = AviatorGreen,
                            fg = AviatorBgDeep,
                            title = stringResource(R.string.action_bet),
                            subtitle = formatCredits(slot.betAmount),
                            enabled = true,
                        )
                    }
                }

                Button(
                    onClick = onPrimaryAction,
                    enabled = enabled,
                    modifier = Modifier
                        .weight(0.85f)
                        .height(90.dp)
                        .testTag("slot_${slot.slotIndex}_primary_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = btnColor,
                        contentColor = btnTextColor,
                        disabledContainerColor = AviatorCardElevated,
                        disabledContentColor = TextSecondary,
                    ),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = secondaryLabel,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Auto Cashout controls (shown when Auto mode is active or toggled)
            if (slot.autoMode) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = AviatorBgSurface,
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = slot.autoCashoutEnabled,
                                onCheckedChange = onToggleAutoCashout,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = TextPrimary,
                                    checkedTrackColor = AviatorGreen,
                                ),
                                modifier = Modifier.testTag("slot_${slot.slotIndex}_auto_cashout_switch"),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.auto_cash_out),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onUpdateAutoCashout(slot.autoCashoutTarget - 0.25) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease target", tint = TextSecondary)
                            }
                            Text(
                                text = formatMultiplier(slot.autoCashoutTarget),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = TierGold,
                            )
                            IconButton(
                                onClick = { onUpdateAutoCashout(slot.autoCashoutTarget + 0.25) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Increase target", tint = TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) AviatorCardElevated else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) TextPrimary else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

private data class ActionButtonStyle(
    val bg: Color,
    val fg: Color,
    val title: String,
    val subtitle: String,
    val enabled: Boolean,
)
