package com.tarjem.xbox.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tarjem.xbox.data.ocr.CaptureRegion
import com.tarjem.xbox.ui.MainViewModel
import com.tarjem.xbox.ui.theme.AccentCyan
import com.tarjem.xbox.ui.theme.BgCard
import com.tarjem.xbox.ui.theme.TextMuted
import com.tarjem.xbox.ui.theme.XboxGreenLight
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import kotlin.math.roundToInt

/**
 * Shows the live Xbox Remote Play video feed with interactive draggable OCR capture boxes:
 *  - Green box: Main dialogue subtitles
 *  - Blue box: Optional Quests / Hints
 */
@Composable
fun StreamPreviewScreen(vm: MainViewModel) {
    val settings by vm.settings.collectAsState()
    val livePayload by vm.livePayload.collectAsState()
    val sub = settings.subtitleRegion
    val quest = settings.questRegion

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("معاينة البث ومنطقة القراءة (OCR)", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Text(
            text = "اسحب المربع الأخضر ليطابق مكان الترجمة الإنجليزية في اللعبة. كل إطار يُقرأ محلياً على هاتفك فقط.",
            color = TextMuted,
            fontSize = 13.sp
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black, RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
        ) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }

            // Live WebRTC Video Feed
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    SurfaceViewRenderer(ctx).apply {
                        init(vm.eglContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                        setEnableHardwareScaler(true)
                        vm.attachPreviewRenderer(this)
                    }
                },
                onRelease = { renderer ->
                    vm.attachPreviewRenderer(null)
                    renderer.release()
                }
            )

            // In-place Arabic replacement blocks (matched to original English position & colors!)
            if (settings.inPlaceReplaceMode && livePayload.blocks.isNotEmpty()) {
                livePayload.blocks.forEach { blk ->
                    val bLeft = (blk.left * widthPx).roundToInt()
                    val bTop = (blk.top * heightPx).roundToInt()
                    val bW = with(density) { ((blk.right - blk.left).coerceAtLeast(0.06f) * widthPx).toDp() }
                    val bH = with(density) { ((blk.bottom - blk.top).coerceAtLeast(0.04f) * heightPx).toDp() }
                    val bgColor = runCatching {
                        Color(android.graphics.Color.parseColor(blk.bgColorHex))
                    }.getOrDefault(Color.Black).copy(alpha = 0.92f)
                    val fgColor = runCatching {
                        Color(android.graphics.Color.parseColor(blk.textColorHex))
                    }.getOrDefault(Color.White)

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(bLeft, bTop) }
                            .size(width = bW, height = bH)
                            .background(bgColor, RoundedCornerShape(4.dp))
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = blk.arabic,
                            color = fgColor,
                            fontSize = (settings.fontSizeSp * 0.5f).coerceIn(9f, 16f).sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2
                        )
                    }
                }
            }

            // Subtitle OCR region box (draggable)
            val subLeft = (sub.left * widthPx).roundToInt()
            val subTop = (sub.top * heightPx).roundToInt()
            val subW = with(density) { ((sub.right - sub.left) * widthPx).toDp() }
            val subH = with(density) { ((sub.bottom - sub.top) * heightPx).toDp() }

            Box(
                modifier = Modifier
                    .offset { IntOffset(subLeft, subTop) }
                    .size(subW, subH)
                    .background(XboxGreenLight.copy(alpha = 0.16f))
                    .border(2.dp, XboxGreenLight)
                    .pointerInput(sub) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            val dx = drag.x / widthPx
                            val dy = drag.y / heightPx
                            vm.updateSubtitleRegion(
                                CaptureRegion(sub.left + dx, sub.top + dy, sub.right + dx, sub.bottom + dy)
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("منطقة الحوار", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            // Optional Quest OCR region box
            if (settings.enableQuestBox) {
                val qLeft = (quest.left * widthPx).roundToInt()
                val qTop = (quest.top * heightPx).roundToInt()
                val qW = with(density) { ((quest.right - quest.left) * widthPx).toDp() }
                val qH = with(density) { ((quest.bottom - quest.top) * heightPx).toDp() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(qLeft, qTop) }
                        .size(qW, qH)
                        .background(AccentCyan.copy(alpha = 0.16f))
                        .border(2.dp, AccentCyan)
                        .pointerInput(quest) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val dx = drag.x / widthPx
                                val dy = drag.y / heightPx
                                vm.updateQuestRegion(
                                    CaptureRegion(quest.left + dx, quest.top + dy, quest.right + dx, quest.bottom + dy)
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("المهمة / التلميح", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Latest OCR Result
        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("آخر نص مُلتقط ومترجم:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    text = livePayload.english.ifBlank { "بانتظار نص إنجليزي…" },
                    color = TextMuted,
                    fontSize = 12.sp
                )
                Text(
                    text = livePayload.arabic.ifBlank { "—" },
                    color = AccentCyan,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Fine-tune subtitle region sliders
        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("ضبط دقيق لمربع الحوار", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("الارتفاع العمودي (أعلى / أسفل): ${(sub.top * 100).roundToInt()}%", fontSize = 12.sp, color = TextMuted)
                Slider(
                    value = sub.top,
                    onValueChange = { newTop ->
                        val h = (sub.bottom - sub.top).coerceAtLeast(0.08f)
                        vm.updateSubtitleRegion(sub.copy(top = newTop, bottom = (newTop + h).coerceAtMost(1f)))
                    },
                    valueRange = 0.05f..0.88f
                )
                Text("سُمك المربع: ${((sub.bottom - sub.top) * 100).roundToInt()}%", fontSize = 12.sp, color = TextMuted)
                Slider(
                    value = (sub.bottom - sub.top).coerceIn(0.08f, 0.45f),
                    onValueChange = { newH ->
                        vm.updateSubtitleRegion(sub.copy(bottom = (sub.top + newH).coerceAtMost(1f)))
                    },
                    valueRange = 0.08f..0.45f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.updateSubtitleRegion(CaptureRegion.DEFAULT_SUBTITLE) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إعادة ضبط الحوار")
                    }
                    OutlinedButton(
                        onClick = { vm.updateQuestRegion(CaptureRegion.DEFAULT_QUEST) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إعادة ضبط المهمة")
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { vm.attachPreviewRenderer(null) }
    }
}
