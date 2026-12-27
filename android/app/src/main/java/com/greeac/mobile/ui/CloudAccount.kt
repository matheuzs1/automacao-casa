package com.greeac.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greeac.mobile.AcRepository
import com.greeac.mobile.cloud.CloudException
import com.greeac.mobile.cloud.GreeCloud
import kotlinx.coroutines.launch

/** "Fora de casa" row: shows the linked Gree+ account, or offers to link one. */
@Composable
fun RemoteAccessRow(accent: Color, account: String?, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(groupColor())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Fora de casa", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (account == null) {
            Text(
                "Para controlar no 5G ou em outra rede, conecte sua conta Gree+. Em casa o app continua falando direto com o ar.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onConnect, modifier = Modifier.padding(top = 2.dp)) {
                Text("Conectar conta Gree+", color = accent, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Conectado como $account",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDisconnect) { Text("Desconectar", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Gree+ sign-in. The password goes straight to Gree's login; only a hash is kept on the phone. */
@Composable
fun CloudLoginSheet(accent: Color, onDismiss: () -> Unit, onSuccess: () -> Unit) {
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    SheetOverlay(onDismiss = { if (!busy) onDismiss() }) {
        Column(
            Modifier
                .padding(16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Conta Gree+", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Use o mesmo e-mail e senha do app Gree+. Sua senha não fica salva no celular.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = user,
                onValueChange = { user = it.trim() },
                label = { Text("E-mail") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Senha") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancelar") }
                Spacer(Modifier.width(4.dp))
                PressScale(
                    onClick = {
                        if (busy || user.isEmpty() || password.isEmpty()) return@PressScale
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                GreeCloud.signIn(user, password, AcRepository.deviceMac)
                                password = ""
                                onSuccess()
                            } catch (e: CloudException) {
                                error = e.message
                            } catch (e: Exception) {
                                error = "Sem internet ou servidor da Gree indisponível"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(accent).padding(horizontal = 22.dp, vertical = 11.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Text("Entrar", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

