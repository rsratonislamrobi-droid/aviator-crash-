package com.example.ui.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AviatorRepository
import com.example.data.UserProfile
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorCardBg
import com.example.ui.theme.AviatorCardElevated
import com.example.ui.theme.AviatorGreen
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierGold
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    repository: AviatorRepository,
    onPlayerLoggedIn: (UserProfile) -> Unit,
    onAdminLoggedIn: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    var isRegisterMode by remember { mutableStateOf(false) }
    var phoneInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(AviatorBgDeep, Color(0xFF1A0D2E), AviatorBgDeep)
                )
            )
            .safeDrawingPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 520.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Hero Banner
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .border(1.dp, AviatorBorder, RoundedCornerShape(22.dp)),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_aviator_hero),
                        contentDescription = stringResource(R.string.cd_hero_banner),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, AviatorBgDeep.copy(alpha = 0.88f))
                                )
                            )
                    )
                    Surface(
                        color = AviatorRed.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.FlightTakeoff,
                                contentDescription = null,
                                tint = TextPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.demo_virtual_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(14.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name).uppercase(),
                            style = MaterialTheme.typography.headlineMedium,
                            color = TextPrimary,
                        )
                        Text(
                            text = stringResource(R.string.demo_disclaimer_short),
                            style = MaterialTheme.typography.labelSmall,
                            color = TierGold,
                        )
                    }
                }

                // Single Unified Login / Register Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.player_login_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = TextPrimary,
                                )
                                Text(
                                    text = stringResource(R.string.player_login_subtitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(AviatorBgDeep)
                                    .padding(3.dp),
                            ) {
                                AuthModePill(
                                    label = stringResource(R.string.tab_login),
                                    selected = !isRegisterMode,
                                    onClick = {
                                        isRegisterMode = false
                                        authError = null
                                    },
                                    tag = "auth_mode_login",
                                )
                                AuthModePill(
                                    label = stringResource(R.string.tab_register),
                                    selected = isRegisterMode,
                                    onClick = {
                                        isRegisterMode = true
                                        phoneInput = phoneInput.filter { it.isDigit() || it == '+' }.take(16)
                                        passwordInput = passwordInput.filter { it.isDigit() }.take(6)
                                        authError = null
                                    },
                                    tag = "auth_mode_register",
                                )
                            }
                        }

                        OutlinedTextField(
                            value = phoneInput,
                            onValueChange = { raw ->
                                phoneInput = if (isRegisterMode) {
                                    raw.filter { it.isDigit() || it == '+' }.take(16)
                                } else {
                                    raw.filter { it.isLetterOrDigit() || it == '+' }.take(24)
                                }
                                authError = null
                            },
                            label = { Text(stringResource(R.string.phone_number_label)) },
                            placeholder = { Text("01XXXXXXXXX", color = TextSecondary.copy(alpha = 0.6f)) },
                            leadingIcon = {
                                Icon(Icons.Default.Phone, contentDescription = null, tint = AviatorGreen)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (isRegisterMode) KeyboardType.Phone else KeyboardType.Text,
                            ),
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
                                .testTag("player_phone_input"),
                        )

                        AnimatedVisibility(visible = isRegisterMode) {
                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = {
                                    nameInput = it.take(40)
                                    authError = null
                                },
                                label = { Text(stringResource(R.string.player_name_label)) },
                                placeholder = { Text("Your Display Name", color = TextSecondary.copy(alpha = 0.6f)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Person, contentDescription = null, tint = TextSecondary)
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
                                    .testTag("player_name_input"),
                            )
                        }

                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { raw ->
                                passwordInput = if (isRegisterMode) {
                                    raw.filter { it.isDigit() }.take(6)
                                } else {
                                    raw.filter { !it.isWhitespace() }.take(32)
                                }
                                authError = null
                            },
                            label = {
                                Text(
                                    if (isRegisterMode) {
                                        stringResource(R.string.six_digit_password_label)
                                    } else {
                                        stringResource(R.string.password_login_label)
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    if (isRegisterMode) "6 digits (e.g. 123456)" else "Enter password",
                                    color = TextSecondary.copy(alpha = 0.6f),
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = AviatorGreen)
                            },
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = stringResource(R.string.cd_toggle_password),
                                        tint = TextSecondary,
                                    )
                                }
                            },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (isRegisterMode) KeyboardType.NumberPassword else KeyboardType.Password,
                            ),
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
                                .testTag("player_pin_input"),
                        )

                        AnimatedVisibility(visible = authError != null) {
                            Surface(
                                color = DangerCrimson.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, DangerCrimson.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = authError.orEmpty(),
                                    color = TextPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }

                        Button(
                            onClick = {
                                authError = null
                                isLoading = true
                                scope.launch {
                                    val trimmedId = phoneInput.trim()
                                    if (!isRegisterMode && trimmedId.equals("admin", ignoreCase = true)) {
                                        val isAdminValid = repository.verifyAdminPassword(passwordInput)
                                        isLoading = false
                                        if (isAdminValid) {
                                            phoneInput = ""
                                            passwordInput = ""
                                            onAdminLoggedIn()
                                        } else {
                                            authError = "Invalid credentials. Please check and try again."
                                        }
                                    } else {
                                        val result = repository.loginOrRegisterUser(
                                            phoneNumberRaw = phoneInput,
                                            sixDigitPin = passwordInput,
                                            displayNameRaw = nameInput,
                                            isRegisterMode = isRegisterMode,
                                        )
                                        isLoading = false
                                        result.fold(
                                            onSuccess = { user -> onPlayerLoggedIn(user) },
                                            onFailure = { err -> authError = err.message ?: "Authentication failed" },
                                        )
                                    }
                                }
                            },
                            enabled = !isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("player_auth_submit_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AviatorGreen,
                                contentColor = AviatorBgDeep,
                            ),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    color = AviatorBgDeep,
                                    strokeWidth = 2.5.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Login,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (isRegisterMode) {
                                        stringResource(R.string.register_and_play)
                                    } else {
                                        stringResource(R.string.login_with_phone_pin)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthModePill(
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
            .padding(horizontal = 14.dp, vertical = 7.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 12.sp,
            color = if (selected) TextPrimary else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
