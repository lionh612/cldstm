# abdo_tuktukcinema
إضافة CloudStream لموقع tuktukcinemas (https://tuktukcinema.top)، مولّدة بتطبيق مولد إضافات abdo.

## التثبيت المحلي
1. ابنِ ملف .cs3: gradle :abdo_tuktukcinema:make  (أو make makePluginsJson للكل)
2. انسخ abdo_tuktukcinema.cs3 إلى Internal storage/Cloudstream3/plugins
3. امسح أي نسخة محلية قديمة بنفس الاسم قبل النسخ (منع التكرار)
4. اقفل CloudStream خالص وافتحه تاني، وفعّل الإضافات المحلية لو مطلوب
5. جرّب: قسم، بحث عربي، فيلم وحلقة، جودات 360/480

ملحوظة: التطبيق يولّد السورس فقط؛ بناء .cs3 يحتاج Gradle (كمبيوتر أو GitHub Actions).
${if (loginUsed) "تسجيل الدخول: الفحص احتاج/استخدم دخول. الإضافة ما بتسجلش دخول بنفسها وبتشتغل من غير كوكي حيثما أمكن؛ في sessionCookie اختياري في الـProvider لو المحتوى مقفول على حسابك (كوكي جلستك إنت، بينتهي ويتجدد، وما تشاركهوش). مفيش تجاوز محتوى مدفوع." else ""}
