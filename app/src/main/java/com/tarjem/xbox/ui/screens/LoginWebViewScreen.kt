package com.tarjem.xbox.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tarjem.xbox.ui.MainViewModel
import com.tarjem.xbox.ui.theme.AccentCyan
import com.tarjem.xbox.ui.theme.BgCard
import com.tarjem.xbox.ui.theme.TextMuted

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebViewScreen(
    vm: MainViewModel,
    onBack: () -> Unit,
    onLoggedIn: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val isBusy by vm.isBusy.collectAsState()
    val deviceCode by vm.deviceCode.collectAsState()
    val clipboard = LocalClipboardManager.current

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
            }
            Text("تسجيل الدخول لحساب Microsoft / Xbox", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("تسجيل مباشر") }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("برمز الجهاز") }
            )
        }

        if (isBusy) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("جارٍ استكمال الربط مع خوادم Xbox…")
            }
            return
        }

        if (selectedTab == 0) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val url = request?.url?.toString().orEmpty()
                                val code = vm.extractAuthCode(url)
                                if (!code.isNullOrBlank()) {
                                    vm.completeWebViewLogin(code, onLoggedIn)
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                val code = vm.extractAuthCode(url.orEmpty())
                                if (!code.isNullOrBlank()) {
                                    vm.completeWebViewLogin(code, onLoggedIn)
                                }
                            }
                        }
                        loadUrl(vm.getAuthorizeUrl())
                    }
                }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = BgCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("تسجيل الدخول عبر متصفح خارجي", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "اضغط الزر بالأسفل لإصدار رمز دخول ثم أدخله في موقع microsoft.com/link.",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(16.dp))

                        val code = deviceCode
                        if (code == null) {
                            Button(
                                onClick = { vm.startDeviceCodeLogin(onLoggedIn) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("إصدار رمز الدخول")
                            }
                        } else {
                            Text(
                                text = code.userCode,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold,
                                color = AccentCyan
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(code.verificationUri, color = TextMuted)
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(code.userCode)) }) {
                                Text("نسخ الرمز")
                            }
                            Spacer(Modifier.height(10.dp))
                            CircularProgressIndicator()
                            Spacer(Modifier.height(6.dp))
                            Text("بانتظار إكمال الموافقة…", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
