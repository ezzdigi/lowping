# قالب‌های JSON برای LOWPiNG

فایل‌های JSON باید UTF-8 و JSON معتبر باشند. بعد از تغییر فایل‌ها در شاخه `main`، برنامه آن‌ها را از GitHub دریافت می‌کند.

## ۱) افزودن DNS — فایل `dns.json`

یک سرویس جدید را به آرایه `providers` اضافه کن:

```json
{
  "providers": [
    {
      "id": "my-gaming-dns",
      "name": "My Gaming DNS",
      "dns": [
        "1.1.1.1",
        "8.8.8.8"
      ]
    }
  ],
  "defaultProvider": "my-gaming-dns",
  "version": 2
}
```

- `id` باید یکتا باشد.
- `name` نامی است که در برنامه دیده می‌شود.
- `dns` آرایه‌ای از IPهای DNS است.
- `defaultProvider` باید با یکی از `id`ها برابر باشد.

## ۲) افزودن سرور WireGuard با لینک فایل — فایل `servers.json`

یک مورد به آرایه `servers` اضافه کن:

```json
{
  "servers": [
    {
      "id": "my-wg-server",
      "name": "My WireGuard Server",
      "region": "Germany",
      "enabled": true,
      "protocol": "wireguard",
      "sourceUrl": "https://raw.githubusercontent.com/OWNER/REPO/main/path/server.conf"
    }
  ]
}
```

لینک `sourceUrl` باید به فایل متنی واقعی کانفیگ برسد، نه صفحه HTML گیت‌هاب.

## ۳) افزودن کانفیگ WireGuard به‌صورت مستقیم — فایل `servers.json`

اگر می‌خواهی خود کانفیگ در JSON باشد، یک شیء به آرایه `configs` اضافه کن:

```json
{
  "version": 2,
  "configs": [
    {
      "name": "My WireGuard Server",
      "conf": "[Interface]\\nPrivateKey = CLIENT_PRIVATE_KEY\\nAddress = 10.0.0.2/32\\nDNS = 1.1.1.1\\n\\n[Peer]\\nPublicKey = SERVER_PUBLIC_KEY\\nAllowedIPs = 0.0.0.0/0\\nEndpoint = vpn.example.com:51820\\nPersistentKeepalive = 25\\n",
      "group": "Gaming",
      "displayName": "My Server"
    }
  ]
}
```

در رشته `conf`، برای رفتن به خط بعد از `\\n` استفاده کن. کلید خصوصی کلاینت و کلید عمومی سرور باید واقعی باشند.

## ۴) فایل مستقل WireGuard

فایل `*.conf` باید ساختار wg-quick داشته باشد:

```ini
[Interface]
PrivateKey = CLIENT_PRIVATE_KEY
Address = 10.0.0.2/32
DNS = 1.1.1.1

[Peer]
PublicKey = SERVER_PUBLIC_KEY
AllowedIPs = 0.0.0.0/0
Endpoint = vpn.example.com:51820
PersistentKeepalive = 25
```

**Endpoint:** از نظر قالب و تجزیه، Endpoint اجباری نیست و نبودنش نباید مانع خواندن کانفیگ شود. اما برای شروع ارتباط خروجی، کلاینت باید آدرس و پورت Peer را بداند. بدون Endpoint و بدون مقصدی که از قبل از راه دیگری شناخته شده باشد، تونل ممکن است ساخته شود ولی Handshake اولیه و اتصال واقعی آغاز نمی‌شود.

نمونه JSON با Endpoint اختیاری (فیلد `conf` همان متن کامل کانفیگ است):

```json
{
  "version": 2,
  "configs": [
    {
      "name": "WG without endpoint",
      "protocol": "wireguard",
      "conf": "[Interface]\\nPrivateKey = CLIENT_PRIVATE_KEY\\nAddress = 10.0.0.2/32\\n\\n[Peer]\\nPublicKey = SERVER_PUBLIC_KEY\\nAllowedIPs = 0.0.0.0/0\\n"
    }
  ]
}
```

این نمونه از نظر ساختار قابل خواندن است؛ برای اتصال واقعی باید Endpoint یا سازوکار مسیریابی/مقصد از پیش تنظیم‌شده وجود داشته باشد. برنامه نباید برای صرفاً خواندن فایل، وجود خط `Endpoint` را اجباری کند.

## ۵) AmneziaWG

AmneziaWG فقط یک فایل WireGuard معمولی با نام متفاوت نیست؛ پارامترهای پوشاننده مانند `Jc`, `Jmin`, `Jmax`, `S1-S4`, `H1-H4` باید توسط موتور AmneziaWG تفسیر و در بسته‌های شبکه اعمال شوند. موتور فعلی پروژه از کتابخانه استاندارد WireGuard استفاده می‌کند؛ بنابراین این پارامترها در این نسخه هنوز پشتیبانی اجرایی ندارند. حذف یا نادیده گرفتن آن‌ها اتصال واقعی به سرور AmneziaWG را برقرار نمی‌کند.

## نکات امنیتی

- هیچ‌وقت PrivateKey واقعی یا اطلاعات حساس را در مخزن عمومی قرار نده.
- `id`ها را تکراری انتخاب نکن.
- قبل از Commit، JSON را از نظر ویرگول و کوتیشن بررسی کن.

## ۶) کانفیگ‌های گیمینگ اشتراکی از GitHub

برای اینکه کانفیگ در بخش «کانفیگ گیمینگ اختصاصی» نمایش داده شود، فایل زیر را ویرایش کن:

`premium/servers.json`

کانفیگ‌ها را در آرایه `configs` یا `servers` قرار بده. نمونه با متن مستقیم WireGuard:

```json
{
  "version": 1,
  "configs": [
    {
      "id": "premium-pubg-de",
      "name": "PUBG Germany",
      "displayName": "سرور پابجی آلمان",
      "protocol": "wireguard",
      "enabled": true,
      "conf": "[Interface]\\nPrivateKey = CLIENT_PRIVATE_KEY\\nAddress = 10.10.0.2/32\\nDNS = 1.1.1.1\\n\\n[Peer]\\nPublicKey = SERVER_PUBLIC_KEY\\nAllowedIPs = 0.0.0.0/0\\nEndpoint = vpn.example.com:51820\\nPersistentKeepalive = 25\\n"
    }
  ],
  "servers": []
}
```

یا اگر فایل کانفیگ جداگانه داری، از `sourceUrl` با لینک Raw گیت‌هاب استفاده کن:

```json
{
  "version": 1,
  "configs": [],
  "servers": [
    {
      "id": "premium-pubg-raw",
      "name": "PUBG Premium",
      "displayName": "پابجی اشتراکی",
      "protocol": "wireguard",
      "enabled": true,
      "sourceUrl": "https://raw.githubusercontent.com/OWNER/REPO/main/path/server.conf"
    }
  ]
}
```

- لینک باید از نوع Raw باشد و مستقیم متن فایل `.conf` را برگرداند.
- برای هر کانفیگ `id` یکتا بگذار و `enabled` را `true` قرار بده.
- بعد از Commit در شاخه `main`، کاربر اشتراکی با زدن «به‌روزرسانی سرورها و DNS» فهرست را دوباره دریافت می‌کند؛ نیازی به بیلد یا آپدیت APK برای اضافه‌کردن کانفیگ نیست.
- دسترسی نمایش و اتصال همچنان با ورود و اعتبار اشتراک کنترل می‌شود.



## ۷) سرور گیمینگ اختصاصی با V2Ray

برای گزینه‌ی «سرور گیمینگ اختصاصی» در کادر «اختصاصی»، پنل مدیریت باید کانفیگ را در پاسخ `data.php` برای همان اشتراک برگرداند. اپ آرایه‌های `servers`، `configs` یا `v2ray` را می‌خواند. هر مورد می‌تواند لینک مستقیم یا لینک اشتراک داشته باشد:

```json
{
  "id": "premium-vless-de",
  "name": "VLESS Germany",
  "displayName": "سرور VLESS آلمان",
  "protocol": "vless",
  "enabled": true,
  "conf": "vless://UUID@server.example.com:443?security=tls&type=ws&path=%2F#Germany"
}
```

برای VMess، Trojan و Shadowsocks نیز مقدار `protocol` را به‌ترتیب `vmess`، `trojan` یا `shadowsocks` قرار بده و لینک را در `conf` بگذار. به‌جای `conf` می‌توان از `sourceUrl` یا `url` استفاده کرد؛ آدرس باید Raw و قابل دریافت مستقیم باشد. این اطلاعات از API اشتراک دریافت می‌شوند و برای تغییرشان نیازی به بیلد APK جدید نیست.

### پیام پنل مدیریت

برای نمایش پیام مدیر در کادر «اختصاصی»، پاسخ موفق `data.php` می‌تواند یک فیلد متنی با یکی از نام‌های `message`، `announcement`، `notice`، `banner` یا `admin_message` داشته باشد. اپ این پیام را در کادر اختصاصی نمایش می‌دهد. سورس پنل/API در این ZIP وجود ندارد؛ بنابراین اضافه‌کردن فیلد پیام به خروجی سمت سرور باید در فایل‌های PHP پنل/API انجام شود.
