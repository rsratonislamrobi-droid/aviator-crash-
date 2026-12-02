package com.example.ui.wallet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.WalletTransaction
import com.example.data.WalletTxStatus
import com.example.data.WalletTxType
import com.example.data.formatCredits
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBgSurface
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorCardBg
import com.example.ui.theme.AviatorCardElevated
import com.example.ui.theme.AviatorGreen
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.BkashPink
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NagadOrange
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierBlue
import com.example.ui.theme.TierGold
import com.example.ui.theme.WarningAmber
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WalletScreen(
    viewModel: WalletViewModel,
) {
    val profileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val txState by viewModel.transactionsState.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val feedback by viewModel.feedbackMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.refreshWallet(showToastOnSuccess = false)
    }

    LaunchedEffect(feedback) {
        if (feedback != null) {
            snackbarHostState.showSnackbar(feedback!!)
            viewModel.clearFeedback()
        }
    }

    val profile = (profileState as? UiState.Success<UserProfile?>)?.data
    val transactions = (txState as? UiState.Success<List<WalletTransaction>>)?.data.orEmpty()
    val pendingDeposits = transactions
        .filter { it.parsedType == WalletTxType.DEPOSIT && it.parsedStatus == WalletTxStatus.PENDING }
        .sumOf { it.amount }
    val pendingWithdrawals = transactions
        .filter { it.parsedType == WalletTxType.WITHDRAWAL && it.parsedStatus == WalletTxStatus.PENDING }
        .sumOf { it.amount }

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Deposit, 1 = Withdraw
    var amountInput by remember { mutableStateOf("1000") }
    var selectedMethod by remember { mutableStateOf("bKash") }
    var accountNumberInput by remember(profile?.phoneNumber) { mutableStateOf(profile?.phoneNumber ?: "") }
    var trxIdInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }

    val methods = listOf("bKash", "Nagad", "Bank")
    val quickAmounts = listOf("500", "1000", "5000", "10000")

    val adminTargetNumber = when (selectedMethod) {
        "bKash" -> settings.bkashNumber
        "Nagad" -> settings.nagadNumber
        else -> ""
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.wallet_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.wallet_demo_notice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TierGold,
                        )
                    }
                    IconButton(
                        onClick = { viewModel.refreshWallet(showToastOnSuccess = true) },
                        enabled = !isRefreshing,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("wallet_refresh_button"),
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
                                contentDescription = "Refresh Wallet",
                                tint = AviatorGreen,
                            )
                        }
                    }
                }
            }

            // Virtual Balance Summary Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = AviatorGreen,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.available_virtual_balance),
                                style = MaterialTheme.typography.labelLarge,
                                color = TextSecondary,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = formatCredits(profile?.virtualBalance ?: 0L),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 34.sp,
                            color = AviatorGreen,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PendingStatChip(
                                label = stringResource(R.string.pending_deposits),
                                amount = pendingDeposits,
                                modifier = Modifier.weight(1f),
                            )
                            PendingStatChip(
                                label = stringResource(R.string.pending_withdrawals),
                                amount = pendingWithdrawals,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Deposit / Withdrawal Request Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        TabRow(
                            selectedTabIndex = selectedTab,
                            containerColor = AviatorBgSurface,
                            contentColor = TextPrimary,
                            indicator = { tabPositions ->
                                TabRowDefaults.SecondaryIndicator(
                                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                                    color = if (selectedTab == 0) AviatorGreen else AviatorRed,
                                )
                            },
                        ) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Deposit Request", fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("wallet_tab_deposit"),
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Withdraw Request", fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("wallet_tab_withdraw"),
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Text(
                            text = if (selectedTab == 0) {
                                stringResource(R.string.select_deposit_method)
                            } else {
                                stringResource(R.string.select_withdraw_method)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            methods.forEach { method ->
                                val selected = selectedMethod == method
                                val accentColor = when (method) {
                                    "bKash" -> BkashPink
                                    "Nagad" -> NagadOrange
                                    else -> TierBlue
                                }
                                Surface(
                                    color = if (selected) accentColor.copy(alpha = 0.22f) else AviatorBgSurface,
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) accentColor else AviatorBorder,
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { selectedMethod = method }
                                        .testTag("wallet_method_${method.lowercase().replace(" ", "_")}"),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 6.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = if (method == "Bank") Icons.Default.AccountBalance else Icons.Default.PhoneAndroid,
                                            contentDescription = null,
                                            tint = if (selected) accentColor else TextSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = method,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) TextPrimary else TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }

                        // Show Admin bKash / Nagad Number on Deposit
                        if (selectedTab == 0 && (selectedMethod == "bKash" || selectedMethod == "Nagad")) {
                            Spacer(Modifier.height(12.dp))
                            val accent = if (selectedMethod == "bKash") BkashPink else NagadOrange
                            Surface(
                                color = accent.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.admin_channel_number_label, selectedMethod),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                        )
                                        Text(
                                            text = adminTargetNumber.ifBlank { stringResource(R.string.not_configured_by_admin) },
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            color = TextPrimary,
                                        )
                                    }
                                    if (adminTargetNumber.isNotBlank()) {
                                        IconButton(
                                            onClick = {
                                                clipboardManager.setText(AnnotatedString(adminTargetNumber))
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Copied $selectedMethod number: $adminTargetNumber")
                                                }
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("copy_admin_payment_number"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.ContentCopy,
                                                contentDescription = stringResource(R.string.cd_copy_payment_number),
                                                tint = accent,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = amountInput,
                            onValueChange = { input ->
                                amountInput = input.filter { it.isDigit() }.take(8)
                            },
                            label = { Text("Amount (৳)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AviatorRed,
                                unfocusedBorderColor = AviatorBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedLabelColor = TextPrimary,
                                unfocusedLabelColor = TextSecondary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wallet_amount_input"),
                        )

                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickAmounts.forEach { preset ->
                                FilterChip(
                                    selected = amountInput == preset,
                                    onClick = { amountInput = preset },
                                    label = {
                                        Text(
                                            text = preset,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 12.sp,
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AviatorCardElevated,
                                        selectedLabelColor = TextPrimary,
                                        labelColor = TextSecondary,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        val numberLabel = when {
                            selectedMethod == "Bank" -> "Bank Account Number"
                            selectedTab == 0 -> "Your Sender $selectedMethod Number"
                            else -> "Your $selectedMethod Number (Receive)"
                        }
                        OutlinedTextField(
                            value = accountNumberInput,
                            onValueChange = { raw ->
                                accountNumberInput = if (selectedMethod == "Bank") {
                                    raw.take(30)
                                } else {
                                    raw.filter { it.isDigit() || it == '+' }.take(16)
                                }
                            },
                            label = { Text(numberLabel) },
                            placeholder = {
                                Text(
                                    text = if (selectedMethod == "Bank") "Account ID / Number" else "01XXXXXXXXX",
                                    color = TextSecondary.copy(alpha = 0.6f),
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (selectedMethod == "Bank") Icons.Default.AccountBalance else Icons.Default.PhoneAndroid,
                                    contentDescription = null,
                                    tint = when (selectedMethod) {
                                        "bKash" -> BkashPink
                                        "Nagad" -> NagadOrange
                                        else -> TierBlue
                                    },
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (selectedMethod == "Bank") KeyboardType.Text else KeyboardType.Phone
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AviatorRed,
                                unfocusedBorderColor = AviatorBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedLabelColor = TextPrimary,
                                unfocusedLabelColor = TextSecondary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wallet_account_number_input"),
                        )

                        if (selectedTab == 0) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = trxIdInput,
                                onValueChange = { raw -> trxIdInput = raw.filter { !it.isWhitespace() }.take(32).uppercase() },
                                label = { Text(stringResource(R.string.deposit_trx_id_label)) },
                                placeholder = { Text("e.g. BKA9X2M7Q1", color = TextSecondary.copy(alpha = 0.6f)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Tag,
                                        contentDescription = null,
                                        tint = TierGold,
                                    )
                                },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AviatorGreen,
                                    unfocusedBorderColor = AviatorBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedLabelColor = AviatorGreen,
                                    unfocusedLabelColor = TextSecondary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("wallet_trx_id_input"),
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = noteInput,
                            onValueChange = { noteInput = it.take(120) },
                            label = {
                                Text(
                                    if (selectedTab == 0) "Reference Note (Optional)"
                                    else "Withdraw Note (Optional)"
                                )
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AviatorRed,
                                unfocusedBorderColor = AviatorBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedLabelColor = TextPrimary,
                                unfocusedLabelColor = TextSecondary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wallet_reference_input"),
                        )

                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                viewModel.submitRequest(
                                    type = if (selectedTab == 0) WalletTxType.DEPOSIT else WalletTxType.WITHDRAWAL,
                                    amountText = amountInput,
                                    method = selectedMethod,
                                    accountNumber = accountNumberInput,
                                    transactionId = trxIdInput,
                                    referenceNote = noteInput,
                                    onSuccess = {
                                        trxIdInput = ""
                                        noteInput = ""
                                    },
                                )
                            },
                            enabled = !isSubmitting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("wallet_submit_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selectedTab == 0) AviatorGreen else AviatorRed,
                                contentColor = if (selectedTab == 0) AviatorBgDeep else TextPrimary,
                            ),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Text(
                                    text = if (selectedTab == 0) "Submit $selectedMethod Deposit" else "Withdraw to $selectedMethod",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // Transaction History Header
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.ReceiptLong,
                        contentDescription = null,
                        tint = AviatorRed,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.transaction_history),
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                    )
                }
            }

            when (txState) {
                is UiState.Loading -> {
                    item {
                        CircularProgressIndicator(modifier = Modifier.padding(16.dp), color = AviatorRed)
                    }
                }
                is UiState.Error -> {
                    item {
                        Text(
                            text = (txState as UiState.Error).message,
                            color = DangerCrimson,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                is UiState.Success -> {
                    if (transactions.isEmpty()) {
                        item {
                            Surface(
                                color = AviatorCardBg,
                                border = BorderStroke(1.dp, AviatorBorder),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.Info, contentDescription = null, tint = TextSecondary)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.no_transactions_yet),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary,
                                    )
                                }
                            }
                        }
                    } else {
                        items(transactions, key = { it.id }) { tx ->
                            TransactionItemCard(tx = tx)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingStatChip(
    label: String,
    amount: Long,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = AviatorBgSurface,
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatCredits(amount),
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = WarningAmber,
            )
        }
    }
}

@Composable
private fun TransactionItemCard(tx: WalletTransaction) {
    val isPositive = tx.parsedType == WalletTxType.DEPOSIT || tx.parsedType == WalletTxType.ADMIN_CREDIT
    val statusColor = when (tx.parsedStatus) {
        WalletTxStatus.APPROVED -> AviatorGreen
        WalletTxStatus.PENDING -> WarningAmber
        WalletTxStatus.REJECTED -> DangerCrimson
    }
    val dateFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
    val dateStr = dateFmt.format(Date(tx.createdAt))

    Surface(
        color = AviatorCardBg,
        border = BorderStroke(1.dp, AviatorBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Surface(
                    color = (if (isPositive) AviatorGreen else AviatorRed).copy(alpha = 0.16f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(
                        imageVector = if (isPositive) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                        contentDescription = null,
                        tint = if (isPositive) AviatorGreen else AviatorRed,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = tx.type.replace("_", " "),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                    )
                    val methodWithNumber = if (tx.accountNumber.isNotBlank()) {
                        "${tx.method} (${tx.accountNumber})"
                    } else {
                        tx.method
                    }
                    Text(
                        text = "$methodWithNumber • $dateStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                    if (tx.transactionId.isNotBlank()) {
                        Text(
                            text = "TrxID: ${tx.transactionId}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TierGold,
                        )
                    }
                    if (tx.referenceNote.isNotBlank()) {
                        Text(
                            text = tx.referenceNote,
                            style = MaterialTheme.typography.bodyMedium,
                            fontSize = 12.sp,
                            color = TextSecondary,
                        )
                    }
                    if (!tx.adminNote.isNullOrBlank()) {
                        Text(
                            text = "Admin: ${tx.adminNote}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TierGold,
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${if (isPositive) "+" else "-"}${formatCredits(tx.amount)}",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = if (isPositive) AviatorGreen else TextPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    color = statusColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = tx.status,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}
