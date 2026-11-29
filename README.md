# LOWPiNG — VPN گیمینگ (V2Ray + WireGuard + DNS)

ظاهر اپ همان `index.html` نئونی است (داخل WebView)، و اتصال واقعی با VpnService اندروید انجام می‌شود.

## ساخت APK با GitHub
1. این پوشه را کامل در یک ریپوی جدید GitHub آپلود کن (پوشه‌ی `.github` هم باشد).
2. تب **Actions** ← workflow به اسم *Build APK* ← **Run workflow**.
3. بعد از ~۵ دقیقه، از پایین صفحه‌ی همان اجرا، فایل **LOWPiNG-apk** را دانلود و نصب کن.

## امکانات
- **V2Ray**: vless / vmess / trojan / ss (+ reality, ws, grpc, xhttp, tls) با هسته Xray
- **WireGuard**: فایل `.conf` را در «＋ کانفیگ من» بچسبان
- **DNS**: لیست آنلاین یا DNS دلخواه خودت
- **اتصال خودکار**: از اشتراک‌ها، کم‌پینگ‌ترین کانفیگی که واقعاً جواب می‌دهد انتخاب می‌شود
- **حالت گیم**: فقط بازی‌های انتخاب‌شده از VPN رد می‌شوند

## نکته
هسته Xray (`libv2ray.aar`) هنگام build از ریلیزهای 2dust/AndroidLibXrayLite دانلود می‌شود (LGPL-3.0).

## فرمت فایل‌های DNS و سرورها

قالب‌های آماده برای افزودن DNS و سرور جدید در [CONFIG_FORMATS.md](CONFIG_FORMATS.md) قرار دارد.
