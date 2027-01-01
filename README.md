# ترجم Xbox — تطبيق أندرويد لترجمة ألعاب Xbox Remote Play للعربية

تطبيق أندرويد متكامل (Kotlin + Jetpack Compose + RTL) يعمل بفكرة تطبيق **سرد (SARD)**، ويربط مباشرةً بميزة **اللعب عن بُعد (xHome WebRTC)** في جهاز Xbox لديك لقراءة النصوص الإنجليزية **محلياً على الهاتف (ML Kit OCR)** ثم ترجمتها فوراً إلى العربية عبر **مترجم قوقل** وعرضها بطريقتين في نفس الوقت:
1. **طبقة عائمة (Overlay)** مباشرةً فوق الشاشة (قابلة للسحب وقفل اللمس وتخصيص الخط والخلفية).
2. **شاشة تلفزيون ذكي (TV Companion)** عبر خادم HTTP + WebSocket محلي مدمج داخل الهاتف — افتح الرابط أو امسح رمز QR من متصفح Android TV / Google TV / LG (Media Station X) / Samsung / الكمبيوتر.

---

## المزايا الرئيسية
- **ربط مباشر بحساب Xbox (`xHome WebRTC`)**: سلسلة توثيق كاملة (Microsoft OAuth2 عبر WebView أو رمز الجهاز `Device Code` ← Xbox Live User Token ← XSTS `gssv.xboxlive.com` ← `gsToken` ← جلسة `v5/sessions/home/play` + تبادل SDP/ICE + keepalive).
- **خصوصية كاملة وسرعة عالية**: فيديو اللعبة لا يُرسل لأي خادم خارجي؛ تُعالج الإطارات داخل ذاكرة الهاتف فقط بواسطة **Google ML Kit Text Recognition**، وتُرسل النصوص الإنجليزية المتغيرة فقط إلى مترجم قوقل.
- **مترجم قوقل بوضعين**:
  - **مجاني افتراضي** (بدون مفتاح API) مع ذاكرة تخزين مؤقت LRU لـ 500 جملة لتجنّب تكرار الطلبات.
  - **Google Cloud Translation API v2** (اختياري لمن يريد استخدام مفتاح API رسمي).
- **مربعان قابلان للضبط**: مربع للحوار الرئيسي + مربع إضافي اختياري للمهام والتلميحات (اسحبهما فوق معاينة البث المباشر).
- **سجل الحوارات**: مراجعة ونسخ آخر الحوارات المترجمة في الجلسة.

---

## هيكل المشروع
```text
app/src/main/java/com/tarjem/xbox/
├── TarjemApplication.kt
├── MainActivity.kt
├── data/
│   ├── AppContainer.kt
│   ├── xbox/
│   │   ├── XboxAuthModels.kt
│   │   ├── SecureTokenStore.kt
│   │   ├── XboxAuthManager.kt
│   │   ├── XboxXHomeClient.kt
│   │   └── XboxWebRtcManager.kt
│   ├── ocr/
│   │   ├── CaptureRegion.kt
│   │   ├── TextChangeDetector.kt
│   │   └── MlKitOcrEngine.kt
│   ├── translate/
│   │   └── GoogleTranslateService.kt
│   └── settings/
│       └── SettingsRepository.kt
├── server/
│   └── LocalTvServer.kt
├── service/
│   ├── FloatingOverlayController.kt
│   └── TranslationSessionService.kt
└── ui/
    ├── theme/Theme.kt
    ├── components/QrCodeImage.kt
    ├── MainViewModel.kt
    └── screens/
        ├── HomeScreen.kt
        ├── LoginWebViewScreen.kt
        ├── StreamPreviewScreen.kt
        ├── SettingsScreen.kt
        └── HistoryScreen.kt
app/src/main/assets/tv/index.html   # صفحة عرض الترجمة للتلفزيون الذكي
```

---

## طريقة البناء والتثبيت على الهاتف
1. افتح مجلد `tarjem-xbox-android` في **Android Studio** (إصدار Ladybug أو أحدث مع JDK 17).
2. انتظر حتى ينتهي **Gradle Sync** من تحميل المكتبات (`WebRTC`، `ML Kit`، `Ktor`، `Compose`).
3. وصّل هاتف الأندرويد (Android 8.0 / API 26 فأعلى) واضغط **Run** لتثبيت التطبيق، أو من Terminal:
   ```bash
   ./gradlew assembleDebug
   ```
   (في حال لم يتوفر `gradlew`، أنشئه عبر Android Studio تلقائياً عند فتح المشروع أو بالأمر `gradle wrapper`).

---

## طريقة الاستخدام
1. في جهاز **Xbox Series X|S أو Xbox One**: تأكد من تفعيل **Remote Features** (`الإعدادات → الأجهزة والاتصالات → الميزات عن بُعد`).
2. افتح تطبيق **ترجم Xbox** وسجّل الدخول بحساب Microsoft المرتبط بـ Xbox (تسجيل مباشر أو برمز الجهاز).
3. فعّل إذن **الظهور فوق التطبيقات** إذا أردت عرض الترجمة فوق شاشة الهاتف.
4. اختر جهاز Xbox واضغط **ابدأ**.
5. (اختياري) من تبويب **البث والمنطقة** اسحب المربع الأخضر ليطابق مكان الترجمة الإنجليزية في اللعبة.
6. (اختياري) للعرض على التلفزيون مثل **سرد**، افتح الرابط الظاهر أو امسح رمز **QR** من متصفح التلفزيون على نفس شبكة الواي فاي.

---

## ملاحظات تقنية مهمة
- يعتمد `xHome` على بروتوكولات غير موثّقة رسمياً من Microsoft (نفس البروتوكول المستخدم في مشاريع مفتوحة المصدر مثل Greenlight وBetter xCloud)، وقد تتطلب تغييرات مستقبلية من Microsoft تحديث معاملات `nanoVersion` أو `client_id` أو `X-MS-Device-Info`.
- تم تضمين معالجة ميزة إزالة بادئة `a=` من مرشّحات ICE التي يرسلها خادم `xhome.gssv-play-prod.xboxlive.com`.
- لا يجمع التطبيق أو يخزّن أي كلمات مرور؛ يتم تخزين الرموز مشفّرةً محلياً عبر `EncryptedSharedPreferences` (Android Keystore AES-256-GCM).
