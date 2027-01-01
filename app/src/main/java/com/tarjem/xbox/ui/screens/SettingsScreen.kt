package com.tarjem.xbox.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tarjem.xbox.data.translate.TranslationEngineMode
import com.tarjem.xbox.ui.MainViewModel
import com.tarjem.xbox.ui.theme.AccentCyan
import com.tarjem.xbox.ui.theme.BgCard
import com.tarjem.xbox.ui.theme.TextMuted
import kotlin.math.roundToInt

private val textColors = listOf("#FFFFFF", "#FDE047", "#38BDF8", "#4ADE80")
private val bgColors = listOf("#000000", "#0F172A", "#14532D", "#1E1B4B")

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("إعدادات الترجمة والمظهر", fontWeight = FontWeight.Bold, fontSize = 19.sp)

        // Live Subtitle Preview Box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0A0F14), RoundedCornerShape(14.dp))
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            val bgBase = runCatching { Color(android.graphics.Color.parseColor(s.backgroundColorHex)) }.getOrDefault(Color.Black)
            val txtColor = runCatching { Color(android.graphics.Color.parseColor(s.textColorHex)) }.getOrDefault(Color.White)
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(bgBase.copy(alpha = s.backgroundOpacity))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "تمهل، علينا الوصول قبل غروب الشمس.",
                    color = txtColor,
                    fontSize = s.fontSizeSp.sp,
                    fontWeight = FontWeight.Bold
                )
                if (s.showEnglishOriginal) {
                    Text(
                        text = "Hold on, we need to arrive before sunset.",
                        color = Color.LightGray,
                        fontSize = (s.fontSizeSp * 0.56f).coerceAtLeast(11f).sp
                    )
                }
            }
        }

        // Appearance Settings
        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("تخصيص شكل الترجمة", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                Text("حجم الخط: ${s.fontSizeSp.roundToInt()}sp", color = TextMuted, fontSize = 12.sp)
                Slider(
                    value = s.fontSizeSp,
                    onValueChange = { v -> vm.updateSettings { it.copy(fontSizeSp = v) } },
                    valueRange = 14f..36f
                )

                Text("شفافية الخلفية: ${(s.backgroundOpacity * 100).roundToInt()}%", color = TextMuted, fontSize = 12.sp)
                Slider(
                    value = s.backgroundOpacity,
                    onValueChange = { v -> vm.updateSettings { it.copy(backgroundOpacity = v) } },
                    valueRange = 0f..1f
                )

                Text("موضع الترجمة من الأسفل: ${(s.subtitleBottomPercent * 100).roundToInt()}%", color = TextMuted, fontSize = 12.sp)
                Slider(
                    value = s.subtitleBottomPercent,
                    onValueChange = { v -> vm.updateSettings { it.copy(subtitleBottomPercent = v) } },
                    valueRange = 0.02f..0.45f
                )

                Text("لون النص:", color = TextMuted, fontSize = 12.sp)
                ColorRow(colors = textColors, selected = s.textColorHex) { c ->
                    vm.updateSettings { it.copy(textColorHex = c) }
                }

                Text("لون الخلفية:", color = TextMuted, fontSize = 12.sp)
                ColorRow(colors = bgColors, selected = s.backgroundColorHex) { c ->
                    vm.updateSettings { it.copy(backgroundColorHex = c) }
                }
            }
        }

        // Display Modes
        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("طرق العرض والالتقاط", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                SettingToggle("استبدال النص في مكانه ومطابقة اللون (مثل قوقل)", s.inPlaceReplaceMode) {
                    vm.updateSettings { st -> st.copy(inPlaceReplaceMode = it) }
                }
                SettingToggle("إظهار طبقة الترجمة فوق الشاشة", s.enableOverlayAboveScreen) {
                    vm.updateSettings { st -> st.copy(enableOverlayAboveScreen = it) }
                }
                SettingToggle("تفعيل مربع المهام والتلميحات الإضافي", s.enableQuestBox) {
                    vm.updateSettings { st -> st.copy(enableQuestBox = it) }
                }
                SettingToggle("إظهار النص الإنجليزي أسفل الترجمة", s.showEnglishOriginal) {
                    vm.updateSettings { st -> st.copy(showEnglishOriginal = it) }
                }
                SettingToggle("قفل لمس الطبقة العائمة (تمرير النقرات للعبة)", s.lockOverlayTouch) {
                    vm.updateSettings { st -> st.copy(lockOverlayTouch = it) }
                }

                Spacer(Modifier.height(4.dp))
                Text("سرعة القراءة (كل ${s.captureIntervalMs} مللي ثانية):", color = TextMuted, fontSize = 12.sp)
                Slider(
                    value = s.captureIntervalMs.toFloat(),
                    onValueChange = { v -> vm.updateSettings { it.copy(captureIntervalMs = v.roundToInt()) } },
                    valueRange = 350f..1500f
                )
            }
        }

        // Google Translate Engine Settings
        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("محرك مترجم قوقل (EN → AR)", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            vm.updateSettings { it.copy(translateMode = TranslationEngineMode.FREE_GOOGLE) }
                        }
                ) {
                    RadioButton(
                        selected = s.translateMode == TranslationEngineMode.FREE_GOOGLE,
                        onClick = { vm.updateSettings { it.copy(translateMode = TranslationEngineMode.FREE_GOOGLE) } }
                    )
                    Column {
                        Text("مترجم قوقل المجاني (افتراضي)")
                        Text("يعمل مباشرةً بدون أي مفتاح API", color = TextMuted, fontSize = 12.sp)
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            vm.updateSettings { it.copy(translateMode = TranslationEngineMode.GOOGLE_CLOUD_API) }
                        }
                ) {
                    RadioButton(
                        selected = s.translateMode == TranslationEngineMode.GOOGLE_CLOUD_API,
                        onClick = { vm.updateSettings { it.copy(translateMode = TranslationEngineMode.GOOGLE_CLOUD_API) } }
                    )
                    Column {
                        Text("Google Cloud Translation API (اختياري)")
                        Text("لاستخدام مفتاح API رسمي خاص بك", color = TextMuted, fontSize = 12.sp)
                    }
                }

                if (s.translateMode == TranslationEngineMode.GOOGLE_CLOUD_API) {
                    OutlinedTextField(
                        value = s.cloudApiKey,
                        onValueChange = { key -> vm.updateSettings { it.copy(cloudApiKey = key) } },
                        label = { Text("مفتاح Google Cloud API") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text("منفذ خادم التلفزيون المحلي: ${s.tvServerPort}", color = AccentCyan, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SettingToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ColorRow(colors: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colors.forEach { hex ->
            val color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.White)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = if (hex.equals(selected, ignoreCase = true)) 3.dp else 1.dp,
                        color = if (hex.equals(selected, ignoreCase = true)) AccentCyan else Color.Gray,
                        shape = CircleShape
                    )
                    .clickable { onSelect(hex) }
            )
        }
    }
}
