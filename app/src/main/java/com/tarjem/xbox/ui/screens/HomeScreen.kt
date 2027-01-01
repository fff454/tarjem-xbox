package com.tarjem.xbox.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tarjem.xbox.data.xbox.StreamConnectionState
import com.tarjem.xbox.ui.MainViewModel
import com.tarjem.xbox.ui.components.QrCodeImage
import com.tarjem.xbox.ui.theme.AccentCyan
import com.tarjem.xbox.ui.theme.BgCard
import com.tarjem.xbox.ui.theme.DangerRed
import com.tarjem.xbox.ui.theme.TextMuted
import com.tarjem.xbox.ui.theme.XboxGreen
import com.tarjem.xbox.ui.theme.XboxGreenLight

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpenLogin: () -> Unit,
    onOpenPreview: () -> Unit
) {
    val tokens by vm.tokens.collectAsState()
    val consoles by vm.consoles.collectAsState()
    val isBusy by vm.isBusy.collectAsState()
    val streamState by vm.streamState.collectAsState()
    val isRunning by vm.isSessionRunning.collectAsState()
    val isPaused by vm.isPaused.collectAsState()
    val tvRunning by vm.tvServerRunning.collectAsState()
    val tvClients by vm.tvClientsCount.collectAsState()
    val livePayload by vm.livePayload.collectAsState()

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val tvUrl = vm.getTvUrl()
    val hasOverlayPermission = vm.canDrawOverlays()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "ترجم Xbox",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "ترجمة فورية لألعاب Xbox Remote Play عبر مترجم قوقل",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
            )
        }

        // Overlay permission banner (required for floating subtitles above screen)
        if (!hasOverlayPermission) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2111)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "إذن الظهور فوق التطبيقات مطلوب",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFBBF24)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "لعرض الترجمة العربية فوق شاشة اللعبة مباشرةً، فعّل إذن الظهور فوق التطبيقات.",
                            color = Color(0xFFE2E8F0),
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                            }
                        ) {
                            Text("تفعيل الإذن الآن")
                        }
                    }
                }
            }
        }

        // Xbox Account Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = BgCard),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("حساب Xbox", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                text = if (tokens.isSignedIn) {
                                    "متصل: ${tokens.gamertag.ifBlank { "حساب Xbox موثق" }}"
                                } else {
                                    "غير مسجّل الدخول بعد"
                                },
                                color = if (tokens.isSignedIn) XboxGreenLight else TextMuted,
                                fontSize = 13.sp
                            )
                        }
                        if (tokens.isSignedIn) {
                            IconButton(onClick = { vm.signOut() }) {
                                Icon(Icons.Default.Logout, contentDescription = "تسجيل الخروج", tint = DangerRed)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    if (!tokens.isSignedIn) {
                        Button(
                            onClick = onOpenLogin,
                            colors = ButtonDefaults.buttonColors(containerColor = XboxGreen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("تسجيل الدخول بحساب Microsoft / Xbox", color = Color.White)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { vm.refreshConsoles() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("تحديث أجهزة Xbox المرتبطة")
                        }
                    }
                }
            }
        }

        // Live Session Controls
        if (isRunning || streamState is StreamConnectionState.Connecting || streamState is StreamConnectionState.Error) {
            item {
                val bannerColor = when (streamState) {
                    is StreamConnectionState.Connected -> Color(0xFF0F291A)
                    is StreamConnectionState.Error -> Color(0xFF311417)
                    else -> Color(0xFF132433)
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = bannerColor),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = when (val s = streamState) {
                                is StreamConnectionState.Connected -> "جلسة اللعب عن بُعد نشطة: ${s.consoleName}"
                                is StreamConnectionState.Connecting -> s.stepArabic
                                is StreamConnectionState.Error -> "خطأ: ${s.messageArabic}"
                                StreamConnectionState.Idle -> if (isPaused) "الترجمة متوقفة مؤقتاً" else "الجلسة جاهزة"
                            },
                            fontWeight = FontWeight.Bold
                        )

                        if (livePayload.arabic.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = livePayload.arabic,
                                color = AccentCyan,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.togglePause() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (isPaused) "استئناف" else "إيقاف مؤقت")
                            }
                            Button(
                                onClick = { vm.stopSession() },
                                colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, tint = Color.White)
                                Spacer(Modifier.width(4.dp))
                                Text("إيقاف", color = Color.White)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = onOpenPreview, modifier = Modifier.fillMaxWidth()) {
                            Text("فتح معاينة البث وضبط منطقة الترجمة")
                        }
                    }
                }
            }
        }

        // Consoles List
        if (tokens.isSignedIn) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("أجهزة Xbox المتاحة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }

            if (consoles.isEmpty() && !isBusy) {
                item {
                    Text(
                        text = "لا توجد أجهزة بعد. تأكد من تفعيل Remote Features في إعدادات جهاز Xbox ثم اضغط تحديث.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
            }

            items(consoles, key = { it.serverId }) { console ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = BgCard),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            console.isPoweredOn -> XboxGreenLight
                                            console.isConnectedStandby -> Color(0xFFFBBF24)
                                            else -> TextMuted
                                        }
                                    )
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(console.deviceName, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "${console.consoleType} • ${console.powerState}",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Button(
                            onClick = { vm.startTranslation(console) },
                            colors = ButtonDefaults.buttonColors(containerColor = XboxGreen)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White)
                            Spacer(Modifier.width(4.dp))
                            Text("ابدأ", color = Color.White)
                        }
                    }
                }
            }
        }

        // Local TV Companion Card (like Sard's TV display)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = BgCard),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Tv, contentDescription = null, tint = AccentCyan)
                            Spacer(Modifier.width(8.dp))
                            Text("شاشة التلفزيون (مثل سرد)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        Text(
                            text = if (tvRunning) "متصل: $tvClients" else "متوقف",
                            color = if (tvRunning) XboxGreenLight else TextMuted,
                            fontSize = 12.sp
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "افتح هذا الرابط في متصفح التلفزيون الذكي (Android TV / LG / Samsung) أو امسح رمز QR:",
                        color = TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    QrCodeImage(content = tvUrl, size = 148.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = tvUrl,
                        color = AccentCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(tvUrl))
                                vm.startTvServerPreview()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("تشغيل ونسخ")
                        }
                        Button(
                            onClick = { vm.sendTestTranslation() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تجربة ترجمة")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
