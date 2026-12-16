# Cep WebCam 3.1 — USB webcam

**Cep-WebCam.apk** · Muhammed Yusuf OLGUN

3.1 sürümü tek ekran ve otomatik bağlantı algılama kullanır. UVC/ONVIF bağlantı türü seçicisi kaldırılmıştır. USB-C ↔ USB-C veya USB-C ↔ USB-A **veri aktarabilen** kablo kullanın. USB konnektörü tek başına kamera desteği veya veri aktarımı garantisi değildir.

## Kullanım

1. Cep WebCam'i açın, gerekirse kamera iznini verin. Uygulama yerel önizlemeyi açar.
2. Telefonu güvenilir Windows bilgisayara USB veri kablosuyla bağlayın. Android'in etkin USB işlevi otomatik izlenir.
3. Cihazın Android USB tercihlerinde **Web kamerası** etkinse, uygulama kendi kamerasını kapatıp sistem kamerasına bırakır. Windows, uyumlu USB web kameralarını kendi sürücüsü ile tanır. Windows Kamera uygulamasında telefonun kamerasını seçin. USB kamera işlevini normal APK otomatik etkinleştiremez; gerekiyorsa USB bildirimi veya USB ayarları düğmesi üzerinden sistem seçeneğini açın.
4. Üretici sistem USB kamera özelliğini sunmuyorsa **Bağlantı yardımı** bölümünden USB bağlantı paylaşımı ayarlarına ulaşın. Telefonda Wi-Fi, mobil veri, VPN ve diğer internet bağlantılarını kapatın; USB veri bağlantı paylaşımını açın. Uygulama yalnızca Android'in doğrulanmış çevrimdışı USB kablolu ağını otomatik algılayarak yerel kamera yayını hazırlar. Windows 11'de Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara ile MYO-Cep-WebCam'i ekleyin, telefondaki hesap ve telefon iznini kullanın. Bu yöntem Windows ONVIF ağ kamerasıdır; Windows eşleştirmesi hâlâ gereklidir ve fiziksel önizleme sorunu devam edebilir. Android çevrimdışı USB paylaşımına izin vermezse uygulama yayın başlatmaz.

## Görüntü

- Ortalanmış başlık ve kısa USB bağlantı açıklaması; durum gösterimi gerçek USB işlevine bağlıdır.
- Kablo olmadan da yerel önizleme, canlı çözünürlük/FPS bilgisi. Önizleme tek dokunuş veya çift dokunuşla tam ekran; yeniden dokunarak ya da geri işlemiyle küçültme. Aynı çekim oturumu korunur.
- Ön/arka, dikey/yatay (480p uyumluluk seçeneğinde 640×480 veya 480×640), ayna, 90° döndürme, HD (uyumluluk seçeneği kapalıyken).
- Normal, sadece kişi (siyah arka plan), resimli arka plan ve siyah beyaz efektler. Kişi ayrımı çevrimdışı, telefondaki paketlenmiş modelle gerçekleştirilir; model hata verirse çerçeve siyah olur. Kişi maskesi kusursuz değildir.
- Görüntü ayarları yerel önizlemeye ve uygulamanın USB kablolu ağ yayınına uygulanır. Android sistem USB kamera servisi etkinse uygulama sensörü serbest bırakır; sistemin kendi önizleme ve desteklediği kamera seçenekleri kullanılır. Cep WebCam, doğrudan UVC görüntüsünü, adını/parolasını veya özel efektlerini değiştiremez.
- USB kamera kapatma: Android USB tercihinden Web kamerasını kapatın veya kabloyu çıkarın. Uygulamadan çıkmak sistemin kamerasını mutlaka durdurmaz.

## Güvenlik

Wi-Fi veya mobil ağ üzerinden yayın yoktur. Kamera önizlemesi yereldir; ağ portları ancak yapılandırılmış USB RNDIS/NCM işlevi, tek bir bilinen USB gadget arayüzü ve özel IPv4, internet/VPN kapalı koşullarda açılır. Kablo veya çevrimdışı güvenlik koşulu değişirse yayın kapatılır; yalnızca yerel önizleme sürer. Android UVC etkin olduğunda uygulama ağ servisini ve kendi kamera çekimini kapatır. Her yeni kablolu ağ oturumunda yeni telefon izni gerekir; IP adresi tekrar kullanılsa bile eski bilgisayar izni devredilmez. Ağ modunda Digest/WS-Security doğrulaması ve yalnızca onaylanan bilgisayara gönderim; video uçtan uca şifrelenmez. Bulut, telemetri, dış sunucu, root, ADB veya PC istemcisi kullanılmaz. PC'nin görüntüyü sonradan aktarması uygulamanın denetiminde değildir.

## Teknik sınır

Android'in doğrudan USB web kamerası (UVC) üretici işletim sisteminde etkinleştirilen bir USB gadget ve sistem hizmetidir. Normal APK sistem USB işlevini kendi başına değiştiremez veya başka hizmetin kamera karelerini değiştiremez; Galaxy Z Flip7 desteği cihaz üzerinde doğrulanmalıdır. Windows'un UVC sürücüsü yerleşiktir. Uygulamanın otomatik algılaması USB işlevinin hazır olduğunu gösterir, Windows'un video aldığı anlamına gelmez. Kablolu ağ yöntemi fiziksel Windows testine tabidir.

- https://source.android.com/docs/core/camera/webcam
- https://learn.microsoft.com/windows-hardware/drivers/stream/usb-video-class-driver-overview

## Derleme

`bash scripts/build-apk.sh` (Android SDK 35, Java 17). APK ve SHA-256 `out/` altında; GitHub Actions sonucu paketler. Kalıcı yayın imzası yoksa yeni test anahtarı üretilir, eski APK kaldırılıp kurulması gerekebilir. Testler USB politika, maske/siyah beyaz, kimlik doğrulama, RTSP ve FFmpeg kare çözmeyi kontrol eder. Android/Windows fiziksel USB bağlantısı ayrıca sınanmalıdır.
