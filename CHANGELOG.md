# Changelog · سجل التغييرات

الملف مقسوم لقسمين: الإنكليزي أول، وبعده العربي.
*English first, then Arabic. For newer changes, see the [commit history](https://github.com/tareknahas85-star/family-guardian/commits/main).*

[English](#english) &nbsp;·&nbsp; [بالعربي](#arabic)

<a id="english"></a>

## In English

### What's new in 6.8

- **New app icon** on the launcher, splash screen and SOS widget. Nothing else changed, and pairing is kept.

### What's new in 6.3–6.4

- **Official TaNa Lab Identity Icon & Visual Theme (Default):** New **TaNa Lab Brand Kit** Guardian House launcher icon and unified DayNight theme across Light (`#F7F9FC`, `#0B192C`, `#0096C7`, `#F15A24`) and Dark (`#0B192C`, `#13243D`, `#1E355A`, `#00B4D8`) modes, while keeping Royal Blue, Deep Navy, Modern Violet, and Forest Sage selectable in Settings.

### What's new in 6.2

- **Power Off / Restart PIN Guard.** When the child's phone is locked (or always, via Settings), opening the system Power Off / Restart menu immediately dismisses it and shows an in-overlay numeric Parent PIN keypad, sending an alert to the parent.

### What's new in 6.1

- **GitHub Self-Updater & Remote Child Update.** Check GitHub Releases right
  from Settings or About, download with SHA-256 verification and progress bar,
  and install in place without losing pairing. Parents can also trigger a
  remote child update (silent install when Device Owner is active).
- **Royal Blue theme + 4 color palettes + full Dark Mode.** New Royal Blue &
  Emerald palette by default, with live Settings switchers for Royal Blue, Deep
  Navy, Modern Violet, and Forest Sage plus System/Light/Dark modes (including
  dark-mode OpenStreetMap tiles).
- **1-tap Age Presets, Ring Child Phone, Free Day & Guided Child Setup.**
  Recommended age templates (6–9, 10–13, 14–17), full-volume phone ring even
  when muted, 1-tap Free Day ("Pause limits today"), a numbered 5-step child
  setup wizard, 8-character pairing codes, and tighter auto-pruning.

### What's new in 6.0

- **Cleaner 3-tab parent app.** Home (status, map, controls, screen time), Apps &
  Logs (unified app usage + blocking + call log + live feed), and a 6-card
  Settings hub with focused bottom-sheet editors.
- **Embedded live map.** Built-in OpenStreetMap view shows your child's current
  position, safe-zone circles, and today's movement route right inside the app.
- **QR code pairing & multi-child families.** Pair new child devices or invite a
  second parent by scanning a QR code, and switch between multiple children from
  the top chip bar.
- **Child daily mode behind Parent PIN.** Once set up, the child only sees their
  remaining time, reward tasks, and SOS button; technical permissions stay tucked
  behind an optional parent PIN.
- **Call log viewer, Contact Picker & custom schedules.** View recent calls with
  1-tap block/call actions, pick trusted numbers from Contacts, set custom
  time/day rules with a time picker, and add safe zones at the child's location.
- **Hardened Firebase rules.** Parent-only write access for `policy`, `commands`,
  and pairing windows; child devices can only write reports, alerts, and pending
  requests.

### Earlier highlights (5.2–5.8)

- **Full Arabic.** Every screen, notification and message in Levantine Arabic,
  right-to-left. Settings → Language switches the whole app.
- **Ask for more time & rewards.** One-tap requests and task rewards approved
  straight from the notification.
- **Safe browsing.** CleanBrowsing Family DNS filter + custom blocked domains,
  plus support for an allowed external VPN without false tamper alerts.
- **Calls while locked & tamper alerts.** Trusted calling on the lock screen and
  instant alerts if device admin, VPN, or app blocking is turned off.

---

<a id="arabic"></a>

## بالعربي

### شو الجديد بـ 6.8

- **أيقونة جديدة** للتطبيق وشاشة البداية وزر الطوارئ. باقي الميزات ما تغيّرت، والربط بيضل متل ما هو.

### شو الجديد بـ 6.3–6.4

- **الأيقونة والثيم الرسمي لهوية TaNa Lab:** أيقونة **البيت المحمي** المعتمدة من TaNa Lab مع اعتماد ألوان الهوية رسمياً بالوضع النهاري (`#F7F9FC` و`#0B192C` و`#0096C7` و`#F15A24`) والوضع الليلي (`#0B192C` و`#13243D` و`#1E355A` و`#00B4D8`) مع بقاء الألوان التانية بالإعدادات.

### شو الجديد بـ 6.2

- **قفل زر الإغلاق والريستارت برمز الأهل.** وقت يكون جهاز الولد مقفول (أو دائماً من الإعدادات)، محاولة فتح قائمة إيقاف التشغيل أو إعادة التشغيل بتنحظر فوراً وبتطلب رمز PIN الأهل مع تنبيه مباشر لهاتف الأهل.

### شو الجديد بـ 6.1

- **تحديث مباشر من GitHub وتحديث جهاز الولد عن بُعد.** زر في الإعدادات وحول
  يفحص آخر إصدار على GitHub، يحمّله مع فحص SHA-256، ويثبّته فوق التطبيق بدون
  فقدان الربط، مع زر لتحديث جهاز الولد عن بُعد (تثبيت صامت مع Device Owner).
- **ثيم الأزرق الملكي + 4 ألوان + الوضع الليلي الكامل.** تصميم جديد بالأزرق
  الملكي والزمردي، مع إمكانية اختيار اللون (أزرق ملكي، كحلي، بنفسجي، أخضر غابي)
  والوضع الليلي/النهاري من الإعدادات.
- **قوالب الأعمار، رنين الموبايل، إجازة اليوم ومعالج إعداد الولد.** ضبط سريع حسب
  العمر بضغطة زر، رنين موبايل الولد بأعلى صوت حتى لو صامت، إيقاف الحدود لليوم
  فقط (إجازة اليوم)، معالج خطوة بخطوة للطفل، وأكواد ربط من 8 خانات.

### شو الجديد بـ 6.0

- **واجهة أهل أبسط بـ 3 تبويبات.** الرئيسية (الحالة والخريطة والتحكم ووقت الشاشة)،
  التطبيقات والسجل (استخدام التطبيقات وحظرها وسجل المكالمات والسجل المباشر)،
  وإعدادات مرتبة بـ 6 بطاقات تفتح نوافذ سفلية مريحة.
- **خريطة مدمجة داخل التطبيق.** خريطة OpenStreetMap مجانية بتعرض موقع الولد
  ودوائر الأماكن الآمنة ومسار تحركات اليوم مباشرة.
- **ربط بمسح QR ودعم أكثر من ولد.** اربط جهاز الولد أو ادعُ الطرف التاني بمسح
  رمز QR، وتنقّل بين عدة أولاد من الشريط العلوي.
- **فصل شاشة الولد اليومية برمز PIN للأهل.** الولد بيشوف فقط وقته المتبقي
  ومهمات المكافآت وزر الاستغاثة، بينما خطوات الصلاحيات التقنية محمية برمز PIN.
- **عرض سجل المكالمات ومنتقي جهات الاتصال وجداول مخصصة.** شوف المكالمات مباشرة
  مع زر حظر/اتصال سريع، اختار الأرقام من جهات الاتصال كبطاقات، واضبط جداول
  بمنتقي الساعة وأيام الأسبوع.
- **تشديد قواعد أمان Firebase.** كتابة السياسات والأوامر محصورة بحساب الأهل فقط.

### ميزات أساسية سابقة (5.2–5.8)

- **عربي كامل.** كل شاشة وإشعار ورسالة بالشامي ومن اليمين لليسار.
- **طلب وقت زيادة ومكافآت.** الولد بيطلب بكبسة والأهل بيوافقوا من الإشعار نفسه.
- **التصفح الآمن وتنبيهات التلاعب.** فلتر CleanBrowsing العائلي + حجب مواقع
  مخصصة + دعم VPN خارجي مسموح + اتصال مخصّص وقت قفل الشاشة.
