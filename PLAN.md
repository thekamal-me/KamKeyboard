# سند معماری و برنامه اجرایی تبدیل HeliBoard به **Kam Keyboard v1.0**

این سند نقشه راه مهندسی تبدیل سورس **HeliBoard** (`compileSdk = 37` / `targetSdk = 37` — سازگار با **اندروید ۱۶ و ۱۷ به بالا**) به محصول مستقل، امن و مینیمال **Kam Keyboard** با شناسه یکتای `com.kam.keyboard` است.

---

## ۱. فلسفه معماری: ایزوله‌سازی حداکثری برای کمترین تداخل در `Sync fork`

برای اینکه در آینده بتوان آپدیت‌های مخزن اصلی AOSP / HeliBoard را با کمترین Merge Conflict دریافت کرد، معماری بر پایه **الگوی هسته دست‌نخورده + پلاگین‌های داخلی ایزوله (`Bridge + Extension Packages`)** طراحی می‌شود:

1. **حفظ `namespace` داخلی کامپایلر و تغییر فقط `applicationId`:**
   - در `app/build.gradle.kts` مقدار `applicationId = "com.kam.keyboard"` تنظیم می‌شود تا هویت اپلیکیشن در اندروید، مجوزها و آپدیت‌های بعدی کاملاً ثابت بماند.
   - مقدار `namespace = "helium314.keyboard.latin"` تغییر **نمی‌کند** تا بیش از ۳۰۰ فایل هسته HeliBoard که `import helium314.keyboard.latin.R` دارند بدون هیچ تغییری کامپایل شوند و هنگام `Sync fork` هیچ تداخلی رخ ندهد.
2. **جداسازی فایل‌های منابع (Resource Split):**
   - به جای ویرایش گسترده `res/values/strings.xml` یا `colors.xml` اصلی، تمام رشته‌ها، رنگ‌ها، ابعاد و آیکون‌های جدید در فایل‌های مجزا با پیشوند `kam_` (مانند `kam_strings.xml`، `kam_colors.xml`، `kam_dimens.xml`، `ic_kam_*.xml`) ذخیره می‌شوند که سیستم بیلد اندروید (AAPT2) آن‌ها را بدون تداخل با فایل‌های HeliBoard ادغام می‌کند.
3. **پلی ارتباطی تک‌نقطه‌ای (`KamExtensionBridge.kt`):**
   - تمام قابلیت‌های جدید زیر مسیر کاملاً مجزای `app/src/main/java/com/kam/keyboard/ext/` پیاده‌سازی می‌شوند و فایل‌های هسته HeliBoard فقط از طریق متدهای ۱ تا ۳ خطی با `KamExtensionBridge` ارتباط می‌گیرند.
4. **صفر داده شخصی (Zero Hardcoded Secrets):**
   - هیچ کلید API، آدرس IP، توکن، Webhook یا متن شخصی در سورس‌کد قرار نمی‌گیرد. کلیدهای حساس کاربر (توکن جفت‌سازی `KamSync` و کلیدهای BYOK هوش مصنوعی) با رمزنگاری **Android Keystore (AES-256-GCM)** در حافظه خصوصی دستگاه ذخیره می‌شوند.

---

## ۲. ساختار پکیج‌های ایزوله جدید (`com.kam.keyboard.ext.*`)

```text
app/src/main/java/com/kam/keyboard/ext/
├── bridge/
│   └── KamExtensionBridge.kt         # نقطه اتصال واحد بین هسته HeliBoard و ماژول‌های Kam
├── security/
│   ├── KamOpSecGuard.kt              # فیلتر Regex تشخیص کلیدهای حساس (sk-, AIza, ghp_, JWT, Bearer, Private Key)
│   └── SecureKeyStorePrefs.kt        # ذخیره‌سازی رمزنگاری‌شده توکن KamSync، کلیدهای AI و Webhookها
├── locale/
│   └── KamLocaleManager.kt           # مدیریت ۵ زبان مجاز، فعال‌سازی پیش‌فرض EN+FA و تغییر زبان رابط کاربری
├── theme/
│   ├── KamTypography.kt              # انتخاب هوشمند فونت Vazirmatn-Medium (500) برای خط فارسی/سورانی و Inter-Medium برای لاتین
│   └── KamMinimalPalette.kt          # پالت تم مینیمال روشن/تاریک با کلیدهای گرد و کنتراست استاندارد حروف فرعی
├── ui/
│   ├── KamTopBarController.kt        # نوار ابزار مینیمال بالا (منوی ۴ستونه، کلیپ‌بورد، Vault، تایپ صوتی، AI)
│   └── QuickGridMenuView.kt          # منوی شبکه‌ای ۴×۲ (Settings, Languages, Layouts, Themes, Resize, Modes, Incognito, Reorder)
├── clipboard/
│   ├── KamClipboardPolicy.kt         # قانون صف دائمی ۸۰تایی FIFO، حذف فایل‌های تصویر قدیمی و گارد دوگانه Incognito/OpSec
│   └── ClipboardLongPressSheet.kt    # منوی Long-Press آیتم‌ها (ارسال به KamSync، ارسال به Webhook، انتقال به Vault، حذف)
├── vault/
│   ├── VaultDatabase.kt              # دیتابیس SQLite/Room مجزا (kam_ext.db) برای یادداشت‌های دائمی، ایمیل‌ها و لینک‌ها
│   ├── VaultRepository.kt            # منطق CRUD دسته‌بندی‌ها + ادغام دوطرفه vault_sync بر اساس updatedAt
│   └── VaultPanelView.kt             # پنل سریع Vault در بالای کیبورد با درج یک‌لمسی در فیلد متن فعلی
├── voice/
│   ├── InlineVoiceBarView.kt         # نوار تایپ صوتی بالای کیبورد (< بستن، سوییچ FA/EN، وضعیت Speak now، انیمیشن میکروفون)
│   ├── InlineVoiceController.kt      # اتصال مستقیم به SpeechRecognizer بومی اندروید بدون بستن کیبورد
│   └── VoicePermissionActivity.kt    # اکتیویتی شفاف (Translucent) برای دریافت مجوز RECORD_AUDIO از داخل سرویس IME
├── sync/
│   ├── KamSyncModels.kt              # مدل‌های JSON پروتکل (QR Pairing, clip_push, vault_sync, UDP Discover)
│   ├── UdpDiscoveryClient.kt         # ارسال Broadcast پیام KAMSYNC_DISCOVER_V1 روی پورت UDP 8766
│   ├── KamSyncWebSocketClient.kt     # کلاینت OkHttp/WebSocket روی پورت 8765 با هدر X-Auth-Token و فشرده‌سازی WebP
│   ├── WebhookDispatcher.kt          # ارسال مستقیم آیتم‌های کلیپ‌بورد به Webhook URLهای تعریف‌شده توسط کاربر
│   └── QrScannerActivity.kt          # اسکنر سبک QR Code مبتنی بر CameraX + ZXing (بدون وابستگی به سرویس‌های گوگل)
├── ai/
│   ├── AiProviderClient.kt           # کلاینت مستقل BYOK برای Google Gemini API و OpenAI-Compatible (OpenRouter/Groq)
│   ├── AiPrompts.kt                  # پرامپت‌های دقیق برای Editor (نگارش و نیم‌فاصله)، Tone و Translate بین ۵ زبان
│   └── AiSlidingPanelView.kt         # پنل کشویی ۳تبه بالای کیبورد با جایگزینی/درج یک‌لمسی متن (غیرفعال در Incognito یا نبود کلید)
├── updater/
│   ├── DualUpdateManager.kt          # بررسی ۲ثانیه‌ای سرور محلی لپ‌تاپ (8765) و Fallback خودکار به GitHub Releases
│   └── ApkInstaller.kt               # دانلود APK و اجرای نصب رسمی اندروید با FileProvider + REQUEST_INSTALL_PACKAGES
└── settings/
    ├── KamSyncSettingsScreen.kt      # صفحه Compose تنظیمات اتصال لپ‌تاپ (اسکن QR)، Webhook و OpSec
    ├── KamAiSettingsScreen.kt        # صفحه Compose تنظیمات کلید شخصی BYOK و انتخاب مدل AI
    └── KamUpdateSection.kt           # کامپوننت دکمه واحد Check for Update در تنظیمات
```

---

## ۳. جدول فایل‌های هسته HeliBoard که فقط «حداقل تغییر» (Minimal Hook) می‌بینند

| فایل هسته در HeliBoard | نوع و میزان تغییر | دلیل مهندسی تغییر |
|---|---|---|
| `app/build.gradle.kts` | تنظیم `applicationId = "com.kam.keyboard"`، افزودن `signingConfigs.release` (خواندن از `keystore.properties` محلی یا Env Vars در CI) و افزودن وابستگی‌های سبک (`okhttp`, `zxing-core`, `camerax`) | ثبات هویت اپ و امضای دیجیتال در آپدیت‌های بعدی بدون پریدن مجوزها |
| `.gitignore` | افزودن `keystore.properties`, `*.jks`, `*.keystore`, `.env` | جلوگیری صددرصدی از نشت کلید امضا به Git |
| `app/src/main/AndroidManifest.xml` | افزودن مجوزهای `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `RECORD_AUDIO`, `CAMERA`, `REQUEST_INSTALL_PACKAGES`، تگ `<queries>` برای `RecognitionService` (الزامی در اندروید ۱۶/۱۷)، `networkSecurityConfig` برای مجوز ترافیک شبکه محلی LAN و معرفی ۳ کامپوننت `VoicePermissionActivity`، `QrScannerActivity` و `UpdateFileProvider` | سازگاری کامل با محدودیت‌های امنیتی اندروید ۱۶ و ۱۷ |
| `res/xml/method.xml` و `res/xml/locales_config.xml` | محدودسازی Subtypeها دقیقاً به **۵ زبان هدف** (`en_US`, `tr`, `fa`, `ku` کورمانجی، `ckb` سورانی) | حذف شلوغی صدها زبان اضافی و بهینه‌سازی حجم APK |
| `LatinIME.java` | هوک ۳ خطی در `onCreate`/`onDestroy` برای `KamExtensionBridge` و ۱ خط در `onEvent` روی `KeyCode.VOICE_INPUT` جهت باز کردن `InlineVoiceBar` به‌جای خروج از کیبورد | حفظ کیبورد باز هنگام تایپ صوتی و مدیریت چرخه حیات همگام‌سازی |
| `res/layout/main_keyboard_frame.xml` | افزودن دو `FrameLayout` خالی (`@+id/kam_top_panel_slot` بالای کیبورد و `@+id/kam_overlay_slot` روی بدنه کیبورد) | میزبانی تمیز از نوار تایپ صوتی، پنل AI، پنل Vault و منوی شبکه‌ای ۴ستونه بدون دستکاری `KeyboardSwitcher` |
| `SuggestionStripView.kt` و `ToolbarUtils.kt` | افزودن کلیدهای نوار ابزار `VAULT` و `AI_EDITOR` و دکمه بازکننده منوی ۴ستونه با آیکون‌های خطی مینیمال | دسترسی یک‌لمسی به Vault کنار آیکون کلیپ‌بورد و باز کردن منوی ۴ستونه |
| `KeyboardTypeface.kt` و `KeyDrawParams.java` | هوک ۲ خطی به `KamTypography.resolve(...)` و تنظیم مقیاس استاندارد حروف اصلی (`21sp–23sp`) و حروف فرعی (`12sp`) | اعمال خودکار `Vazirmatn-Medium` روی حروف فارسی/سورانی و `Inter-Medium` روی لاتین |
| `Defaults.kt` و `SubtypeSettings.kt` | فعال‌سازی پیش‌فرض `en_US` + `fa` در اولین نصب، تنظیم `PREF_SPACE_HORIZONTAL_SWIPE = SWITCH_LANGUAGE`، استایل پیش‌فرض `STYLE_ROUNDED`، ردیف اعداد بومی و حذف محدودیت زمانی ۱۰ دقیقه‌ای کلیپ‌بورد | تجربه کاربری آماده استفاده در اولین نصب و سوییچ زبان با کشیدن Space (`< en/fa >`) |
| `KeyboardParser.kt` | اصلاح ۱ خطی محل درج کلید `ZWNJ` به سمت **چپ** دکمه Space (`spaceIndex` به‌جای `spaceIndex + 1`) برای زبان فارسی | حفظ کلید نیم‌فاصله در پایین سمت چپ چیدمان فارسی طبق مشخصات |
| `ClipboardHistoryManager.kt`، `ClipboardDao.kt`، `ClipboardAdapter.kt` و `clipboard_entry_key.xml` | ۱) بررسی گارد `Incognito` + `KamOpSecGuard` پیش از ذخیره کلیپ جدید، ۲) اعمال صف دائمی **۸۰تایی FIFO** روی آیتم‌های غیرپین‌شده، ۳) تنظیم `android:maxLines="3"` و ۴) اتصال `onLongClick` به `ClipboardLongPressSheet` | کلیپ‌بورد دائمی ۸۰تایی، امنیت OpSec/Incognito و منوی عملیات Long-Press |
| `SettingsActivity.kt`، `SettingsNavHost.kt` و `MainSettingsScreen.kt` | اعمال زبان انتخابی رابط کاربری (تابع سیستم با قابلیت تغییر دستی بین ۵ زبان) و افزودن لینک صفحات `KamSync & Webhook`، `AI Assistant (BYOK)` و `Check for Update` | یکپارچگی تنظیمات جدید با رابط مدرن Jetpack Compose |

---

## ۴. جزئیات فنی پیاده‌سازی هر بخش از مشخصات فاز ۱

### بخش ۱: زبان‌ها، دیکشنری‌ها و محلی‌سازی ۵گانه
* **۵ زبان انحصاری کیبورد:**
  1. **English (US)** (`en_US` — چیدمان `qwerty` + دیکشنری `main_en-US.dict`)
  2. **Turkish (TR)** (`tr` — چیدمان `turkish` + دیکشنری `main_tr.dict`)
  3. **Persian (IR)** (`fa` — چیدمان استاندارد فارسی با `پ چ ژ گ ک ی` و کلید `نیم‌فاصله` در پایین سمت چپ + دیکشنری باینری فارسی `main_fa.dict`)
  4. **Kurdish (Kurmanji)** (`ku` — ایجاد چیدمان لاتین هاوار `kurmanji.txt` شامل کاراکترهای استاندارد `ç, ê, î, ş, û` و `locale_key_texts/ku.txt` + پشتیبانی دیکشنری)
  5. **Kurdish (Sorani)** (`ckb` — چیدمان استاندارد سورانی `central_kurdish.txt` شامل `ە، ڕ، ڵ، ێ، ۆ، ڤ، چ، پ، ژ، گ` با ردیف اعداد بومی در `locale_key_texts/ckb.txt` + پشتیبانی دیکشنری)
* **حذف دیکشنری‌های غیرمرتبط** از `assets/dicts/` (مانند روسی، رومانیایی، آلمانی، بنگالی و...) که بیش از ۲۵ مگابایت از حجم APK را کاهش می‌دهد.
* **فعال‌سازی پیش‌فرض دو زبانه:** در اولین اجرا، `SubtypeSettings` به‌طور خودکار `Persian (fa)` و `English (en_US)` را فعال کرده و ژست کشیدن افقی روی Spacebar (`< en/fa >`) را برای سوییچ آنی زبان روشن می‌کند.
* **زبان رابط کاربری برنامه:** استفاده از `LocaleManagerCompat` / `AppCompatDelegate` محدود به ۵ زبان (`values`, `values-tr`, `values-fa`, `values-ku`, `values-b+ckb`)؛ به‌صورت پیش‌فرض تابع زبان سیستم‌عامل (با Fallback به انگلیسی برای سایر زبان‌های سیستم) به همراه گزینه انتخاب دستی زبان داخل تنظیمات.

### بخش ۲: تایپوگرافی، ظاهر مینیمال، منوی ۴ستونه و چیدمان ماشین‌حسابی `123` / `{&=`
* **فونت‌های تعبیه‌شده در `assets/fonts/`:**
  * `Vazirmatn-Medium.ttf` (وزن استاندارد ۵۰۰) برای کلیدها، نوار پیشنهادات و پنل‌های فارسی و کردی سورانی.
  * `Inter-Medium.ttf` (وزن ۵۰۰) برای کلیدها و پنل‌های انگلیسی، ترکی و کردی کورمانجی.
  * تنظیم اندازه حروف اصلی کلیدها روی حدود **`22sp`** (`21sp–23sp`) و کاراکترهای راهنمای بالای کلیدها روی **`12sp`** با شفافیت ملایم.
* **تم مینیمال روشن و تاریک:** فعال‌سازی پیش‌فرض استایل کلیدهای گرد (`Rounded`) با لبه‌های نرم، پس‌زمینه یکدست و آیکون‌های خطی (Outline Vector Drawables) در نوار ابزار بالا.
* **منوی شبکه‌ای ۴ستونه (۲ ردیف × ۴ ستون):** با لمس آیکون منوی نوار بالا باز می‌شود و دقیقاً شامل ۸ آیتم زیر است (بدون هیچ گزینه تبلیغاتی مثل Tips یا Rewards):
  `Settings` | `Languages` | `Layouts` | `Themes` | `Resize` | `Modes` | `Incognito` | `Reorder`
* **چیدمان دوقسمتی صفحه `123` و `{&=` (Split Calculator & Symbols):**
  * طراحی فایل‌های چیدمان JSON اختصاصی با عرض دقیق ستون‌ها:
    * **صفحه `123` در حالت لاتین (`symbols_kam_latin.json`) و در حالت فارسی (`symbols_kam_fa.json`):**
      * ستون کناری چپ: `#`، `@`، کلید تغییر صفحه `{&=` و در پایین کلید بازگشت به حروف (`ABC` / `ا ب پ`).
      * بلوک ۳×۴ ماشین‌حسابی سمت چپ/میانی: در حالت انگلیسی/ترکی/کورمانجی اعداد `1..9, 0` و **در حالت فارسی اعداد فارسی `۱ ۲ ۳` / `۴ ۵ ۶` / `۷ ۸ ۹` / `۰`** که هم روی کلید با فونت وزیرمتن نمایش داده می‌شوند و هم مستقیماً کد یونیکد اعداد فارسی (`U+06F0..U+06F9`) را تایپ می‌کنند.
      * بخش سمت راست: علائم پرکاربرد `$ & _ -`، `؟ ( ) =`، `+ ! : % / *` به همراه کلیدهای `Space`، `Backspace` و `Enter`.
    * **صفحه `{&=` (`more_symbols_kam.json`):** نمادهای ارز (`£ € ¥ ₺ ﷼ $`)، براکت‌ها و کاراکترهای فنی (`[ ] { } < > \ | ~ ^`) و علائم ریاضی (`÷ × ° ± ≠ ≈`).

### بخش ۳: نوار تایپ صوتی داخلی (`com.kam.keyboard.ext.voice`)
* نوار باریک و مینیمال که دقیقاً بالای کیبورد (در `kam_top_panel_slot`) باز می‌شود و کیبورد را **نمی‌بندد**:
  * دکمه بستن (`<`) در کناره برای بازگشت سریع به نوار پیشنهادات.
  * دکمه سوییچ سریع زبان تشخیص گفتار (`FA` ↔ `EN` با ارسال `fa-IR` یا `en-US` به `RecognizerIntent.EXTRA_LANGUAGE`).
  * نمایشگر وضعیت (`Speak now` / متن تشخیص‌داده‌شده لحظه‌ای `onPartialResults`) و درج مستقیم متن نهایی در `CurrentInputConnection`.
  * آیکون میکروفون با انیمیشن موج صوتی بر اساس `onRmsChanged`.
  * بررسی خودکار مجوز `RECORD_AUDIO` و درخواست بی‌وقفه آن از طریق `VoicePermissionActivity` شفاف در اولین استفاده.

### بخش ۴: کلیپ‌بورد ۸۰تایی دائمی + پنل Vault + گارد امنیتی OpSec و Incognito
* **صف ۸۰تایی دائمی SQLite:** نگه‌داری دقیق ۸۰ آیتم آخر کپی‌شده (متن و تصویر) در دیتابیس محلی بدون حذف زمانی؛ با ورود آیتم ۸۱ام، قدیمی‌ترین آیتم غیرپین‌شده و فایل تصویری مرتبط با آن به‌طور خودکار پاک می‌شوند.
* **نمایش استاندارد کارت‌ها:** متن کارت‌های کلیپ‌بورد حداکثر در **۳ خط** (`maxLines = 3`, `ellipsize = END`) با تشخیص جهت خودکار RTL/LTR نمایش داده می‌شود.
* **منوی Long-Press روی هر آیتم کلیپ‌بورد:** نمایش شیت داخلی روی کیبورد با ۴ گزینه:
  1. **ارسال به لپ‌تاپ (KamSync)**
  2. **ارسال به Webhook**
  3. **ذخیره در یادداشت‌های دائمی (Vault)**
  4. **حذف**
* **پنل مستقل Vault:** آیکون اختصاصی در نوار بالای کیبورد (کنار آیکون کلیپ‌بورد)، ذخیره‌شده در دیتابیس مجزای `kam_ext.db` (مصون از صف ۸۰تایی)، دارای فیلتر دسته‌بندی ساده (**همه، ایمیل‌ها، لینک‌ها، یادداشت‌های ثابت**) با درج یک‌لمسی، افزودن سریع آیتم جدید و همگام‌سازی کامل با بخش Vault در دسکتاپ `KamSync`.
* **امنیت دوگانه OpSec + Incognito:**
  * فیلتر `KamOpSecGuard` از ضبط یا ارسال شبکه کلیدهای حساس (`sk-`, `AIza`, `ghp_`, `PRIVATE KEY`, `Bearer`, `JWT`) جلوگیری می‌کند (قابل تنظیم در Settings و فعال به‌طور پیش‌فرض).
  * روشن کردن **Incognito** از منوی ۴ستونه، همزمان **یادگیری کلمات دیکشنری** و **ضبط تاریخچه کلیپ‌بورد** را متوقف کرده و پنل AI را نیز موقتاً غیرفعال می‌سازد.

### بخش ۵: همگام‌سازی شبکه محلی با `KamSync` و ارسال به Webhook (`com.kam.keyboard.ext.sync`)
* **جفت‌سازی با اسکن QR Code:** خواندن JSON استاندارد `{ "ip", "port": 8765, "token", "deviceId", "deviceName" }` و ذخیره امن توکن در `SecureKeyStorePrefs`.
* **کشف خودکار آی‌پی روی وای‌فای و هات‌اسپات (بدون اینترنت):** ارسال بسته Broadcast با متن `KAMSYNC_DISCOVER_V1` روی پورت **UDP `8766`** برای یافتن آی‌پی جدید لپ‌تاپ در کمتر از ۱ ثانیه در صورت تغییر شبکه یا هات‌اسپات، بدون نیاز به اسکن مجدد QR Code.
* **تبادل WebSocket (`ws://<ip>:8765/ws?token=<token>` + هدر `X-Auth-Token`):**
  * ارسال دستی متن و تصویر (تبدیل و فشرده‌سازی خودکار تصاویر به `Bitmap.CompressFormat.WEBP_LOSSY` پیش از کدگذاری Base64) در قالب پیام `clip_push`.
  * دریافت `clip_push` از لپ‌تاپ و قرار دادن مستقیم متن یا تصویر در `ClipboardManager` اندروید و تاریخچه ۸۰تایی.
  * تبادل و ادغام پیام `vault_sync` برای همگام‌سازی یادداشت‌های دائمی گوشی و لپ‌تاپ.
* **Custom Webhooks:** امکان ثبت آدرس Webhook دلخواه در تنظیمات (خالی در حالت پیش‌فرض) جهت ارسال مستقیم آیتم‌های کلیپ‌بورد با متد `POST`.

### بخش ۶: پنل کشویی ویرایشگر هوش مصنوعی BYOK (`com.kam.keyboard.ext.ai`)
* پنل کشویی سبک بالای کیبورد با ۳ تب کاربردی:
  1. **Editor:** اصلاح املا، گرامر، علائم نگارشی و استانداردسازی **نیم‌فاصله فارسی** بدون تغییر لحن اصلی.
  2. **Tone:** بازنویسی متن با ۴ لحن انتخابی (**رسمی**، **صمیمی**، **خلاصه**، **حرفه‌ای B2B**).
  3. **Translate:** ترجمه سریع یک‌لمسی بین ۵ زبان کیبورد (فارسی، انگلیسی، ترکی استانبولی، کردی کورمانجی، کردی سورانی).
* خواندن هوشمند متن انتخاب‌شده (`getSelectedText`) یا کل متن فیلد فعلی (`getExtractedText`) و دکمه **جایگزینی یک‌لمسی (Replace)** یا **درج (Insert)**.
* معماری کاملاً **BYOK**: پشتیبانی از **Google Gemini API** و **OpenAI-Compatible API** (مانند OpenRouter، Groq و OpenAI). در صورت وارد نکردن کلید API توسط کاربر یا فعال بودن حالت **Incognito**، آیکون و پنل AI کاملاً غیرفعال و بدون هیچ‌گونه مزاحمت یا مصرف شبکه خواهد بود.

### بخش ۷: سیستم آپدیت دوگانه (شبکه محلی + GitHub Releases) و پایپ‌لاین CI/CD
* **دکمه واحد `Check for Update` در تنظیمات (`com.kam.keyboard.ext.updater`):**
  1. **گام اول (LAN — تایم‌اوت ۲ ثانیه):** در صورت جفت‌بودن با لپ‌تاپ (یا کشف آی‌پی از طریق UDP `8766`)، ابتدا آدرس محلی `http://<laptop-ip>:8765/update/android/version.json` را بدون نیاز به اینترنت بررسی می‌کند.
  2. **گام دوم (GitHub Fallback):** اگر لپ‌تاپ در دسترس نبود یا نسخه جدیدتری نداشت، آخرین Release مخزن گیت‌هاب (`thekamal-me/KamKeyboard` — قابل پیکربندی در `BuildConfig`) و فایل `version.json` آن را بررسی می‌کند.
  3. **نصب درجا (In-Place Upgrade):** در صورت بزرگ‌تر بودن `versionCode` جدید از `BuildConfig.VERSION_CODE`، فایل APK امضاشده را با نمایش نوار پیشرفت دانلود کرده و از طریق `FileProvider` و مجوز `REQUEST_INSTALL_PACKAGES` پنجره رسمی آپدیت اندروید را باز می‌کند تا برنامه بدون حذف نسخه قبلی و بدون پریدن مجوزها یا فعال‌سازی کیبورد بروزرسانی شود.
* **پایپ‌لاین انتشار خودکار (`.github/workflows/release.yml`):**
  * اجرا با هر `git push` تگ دارای پیشوند `v` (مانند `v1.0.0`).
  * بازگشایی امن فایل Keystore از `KEYSTORE_BASE64` و تزریق متغیرهای `KEYSTORE_PASSWORD`، `KEY_ALIAS` و `KEY_PASSWORD`.
  * ساخت خروجی Release امضاشده (`KamKeyboard.apk`)، تولید خودکار `version.json` (شامل `versionCode`، `versionName` و لینک دانلود APK) و انتشار هر دو فایل در **GitHub Releases**.

---

## ۵. ترتیب مراحل پیاده‌سازی و دروازه‌های اعتبارسنجی (`assembleDebug`)

پس از تأیید شما، پیاده‌سازی دقیقاً در **۶ گام متوالی** انجام می‌شود و در پایان هر گام دستور `.\gradlew.bat assembleDebug` برای اطمینان از صفر بودن خطاهای کامپایل و منابع اجرا خواهد شد:

1. **گام ۱ — زیرساخت بیلد، برندینگ، امضای Release و ۵ زبان اصلی:**
   تنظیم `com.kam.keyboard`، پیکربندی امضای دوگانه (`keystore.properties` / Env Vars)، `.gitignore`، محدودسازی به ۵ زبان، چیدمان کورمانجی/سورانی/فارسی، فعال‌سازی پیش‌فرض `FA + EN`، ژست `< en/fa >` روی Space، حذف دیکشنری‌های اضافی و زبان رابط کاربری برنامه ⬅️ **تست `assembleDebug`**.
2. **گام ۲ — تایپوگرافی سفارشی، تم مینیمال، منوی ۴ستونه و صفحه اعداد/علائم دوقسمتی:**
   افزودن فونت‌های `Vazirmatn-Medium` و `Inter-Medium`، اندازه کلیدها (`22sp` / `12sp`)، کلید نیم‌فاصله در پایین چپ فارسی، چیدمان ماشین‌حسابی `123` (با اعداد فارسی در حالت فارسی) و `{&=`، نوار بالای خطی و منوی شبکه‌ای ۴ستونه ⬅️ **تست `assembleDebug`**.
3. **گام ۳ — کلیپ‌بورد ۸۰تایی دائمی، پنل Vault و امنیت OpSec / Incognito:**
   پیاده‌سازی `KamOpSecGuard`، صف ۸۰تایی FIFO، نمایش ۳ خطی، منوی Long-Press کلیپ‌بورد، دیتابیس و پنل `Vault` کنار آیکون کلیپ‌بورد و قفل دوگانه `Incognito` ⬅️ **تست `assembleDebug`**.
4. **گام ۴ — تایپ صوتی داخلی (`ext.voice`) و پنل هوش مصنوعی BYOK (`ext.ai`):**
   ساخت `InlineVoiceBar` بالای کیبورد (بدون بسته شدن کیبورد، سوییچ `FA/EN` و `SpeechRecognizer`) و پنل کشویی ۳تبه هوش مصنوعی (Editor / Tone / Translate) با کلید شخصی Gemini و OpenAI-Compatible ⬅️ **تست `assembleDebug`**.
5. **گام ۵ — همگام‌سازی شبکه محلی با `KamSync` و ارسال به Webhook (`ext.sync`):**
   اسکنر QR Code، کشف خودکار UDP `8766` (`KAMSYNC_DISCOVER_V1`)، کلاینت WebSocket پورت `8765` (`clip_push` متن و تصویر WebP + `vault_sync`) و ارسال به Webhook ⬅️ **تست `assembleDebug`**.
6. **گام ۶ — سیستم آپدیت دوگانه (`ext.updater`) و GitHub Actions Release:**
   پیاده‌سازی `DualUpdateManager` (تایم‌اوت ۲ثانیه‌ای لپ‌تاپ + گیت‌هاب + نصب با `FileProvider`)، تکمیل صفحات تنظیمات Compose، نوشتن `.github/workflows/release.yml` و اجرای بیلد و تست نهایی ⬅️ **تست نهایی `assembleDebug`**.
