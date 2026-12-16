# Cep WebCam 3.0 — USB kablolu bilgisayar kamerası

**Cep-WebCam.apk** | Muhammed Yusuf OLGUN

3.0 sürümü eski Wi-Fi/hotspot yayınını kaldırır. İki ayrı ve birbirine otomatik geçmeyen USB yöntemi bulunur. Telefon ve Windows bilgisayar arasında bulut servisi, dış sunucu, telemetri veya harici kamera istemcisi kullanılmaz.

## 1. Doğrudan USB kamera (UVC) — varsayılan

1. Telefonu veri aktarabilen USB kablosuyla güvenilir Windows bilgisayara bağlayın.
2. Cep WebCam uygulamasında **USB kamera (UVC)** seçeneğini kullanın.
3. Android’in USB bildirimine dokunun veya uygulamadaki **Android USB ayarlarını aç** düğmesini kullanın. USB tercihleri içinden **Webcam / Web kamerası** işlevini seçin.
4. Windows Kamera uygulamasını açıp cihazın USB kamerasını seçin. Kameralar altında eski ONVIF kayıtlarını kaldırabilirsiniz; UVC için ağ kamerası araması yapılmaz.

Android 14 ve üstü için UVC desteği üretici tarafından cihazın işletim sistemi, Gadget HAL ve USB çekirdeğinde etkinleştirilmiş olmalıdır. Normal bir APK, bu sistem işlevini etkinleştiremez, USB tanımlayıcılarını değiştiremez veya kendi kamera karelerini UVC hattına enjekte edemez. Uygulama sistem ayarlarına yönlendirir ve Android USB durumunu gösterir; **UVC etkin** durumu, Windows'ta kare alındığını tek başına kanıtlamaz. Windows UVC uyumlu cihazlar için yerleşik Usbvideo.sys sürücüsünü kullanır. UVC sistem kamera kontrolünden ön/arka kamera seçilir; cihaz adı, çözünürlük/yön, önizleme işlevleri üreticiye bağlıdır. Cep WebCam ayarları, kullanıcı adı/parola ve özel arka plan UVC görüntüsünü değiştiremez. UVC'yi durdurmak için Android USB tercihinden Webcam'i kapatın veya kabloyu çıkarın; Cep WebCam uygulamasından çıkmak sistem yayınını mutlaka durdurmaz.

- Android UVC altyapısı: https://source.android.com/docs/core/camera/webcam
- Windows UVC sürücüsü: https://learn.microsoft.com/windows-hardware/drivers/stream/usb-video-class-driver-overview

## 2. USB kablolu ağ (ONVIF) — isteğe bağlı

Webcam seçeneği olmayan cihazlar için, aynı kablo üzerinde Android'in USB bağlantı paylaşımından oluşturulan RNDIS/NCM yerel IP ağı kullanılır. Bu, gerçek UVC değil, Windows 11 yerleşik ONVIF ağ kamerasıdır; önceki eşleştirme problemi fiziksel Windows cihazında hâlâ ortaya çıkabilir.

1. Telefonda **Wi-Fi ve mobil veriyi kapatın**, diğer internet/VPN bağlantılarını ayırın. Bu güvenlik koşulu sağlanmadan yayın başlamaz. Gerekirse uçak modu ve kapalı Wi-Fi ile deneyin. Üretici çevrimdışı USB paylaşımına izin vermiyorsa uygulama yayın yapmaz; mobil veriyi açarak güvenlik kontrolünü atlamayın.
2. Veri kablosunu takın; Galaxy cihazlarda Ayarlar → Bağlantılar → Mobil Erişim Noktası ve İnternet Paylaşımı → USB bağlantısı/USB internet paylaşımı. USB ayarları düğmesi sistem ayarlarına yönlendirir.
3. Cep WebCam'de **USB kablolu ağ (ONVIF)** seçin. Uygulama, Android'in yapılandırılmış RNDIS/NCM gadget işlevi ve tek bir uygun USB özel IPv4 arayüzü bildirmesi halinde kamera izni ister ve yayın hazırlar. IP adresi ve durum gösterilir.
4. Windows'ta önceden eklenmiş eski kamerayı kaldırın. Telefonda **Windows eşleştirmesine izin ver** düğmesine basın. Windows 11 Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara. MYO-Cep-WebCam'i seçin ve telefonda belirlenen kullanıcı adı/parolayı girin. Windows'un yerleşik ağ kamera eşleştirmesi gereklidir. Windows USB ağ bağdaştırıcısını otomatik tanıyamazsa yöntem çalışmaz.
5. Kamera uygulamasında görüntüyü sınayın. Sorun olursa Cep WebCam → Bağlantı günlüğü → Günlüğü kopyala. Parola, kullanıcı adı veya kamera görüntüsü günlüğe kaydedilmez.

USB kablolu ağ modunda ön/arka kamera, dikey/yatay, HD veya Windows uyumluluk modu (640×480 MJPEG, 15 FPS), H.264, ayna, 90° döndürme, çevrimdışı kişi ayrımı ve yerel resim arka planı; çift dokunuşla tam ekran önizleme korunur. Yön ve kalite ayarları için uyumluluk modunu kapatın. Kişi ayrımı hatalı olabilir; çok hassas ortamlarda fiziksel arka plan kullanın. Windows kendi kamera adını/parantezini biçimlendirebilir.

## Güvenlik

- UVC modunda Cep-WebCam ağ servisi açmaz, kamera izni istemez ve görüntüyü Android sistemi yönetir. Yalnız güvenilen fiziksel bilgisayara bağlayın.
- USB ağ modu yalnızca yapılandırılmış USB RNDIS/NCM, bilinen USB gadget adı (rndis0, usb0, ncm0 gibi), özel IPv4 ve çevrimdışı koşullarda sunucu açar. Wi-Fi, hotspot, mobil ağ, VPN, normal Ethernet veya belirsiz arayüze geçmez. Radyo durumu ve USB durum değişikliği izlenir; ayrılma, çevrimiçi olma veya arayüz değişiminde kamera kapanır. Arka plana geçince ağ yayını kesilir.
- HTTP Digest/WS-Security doğrulaması, tek bilgisayar izni ve yalnız aynı USB alt ağındaki onaylı hedefe RTSP/RTP. Her yeni USB yayın oturumunda telefon onayı gerekir; aynı DHCP IP'sine sahip başka bir bilgisayara eski izin aktarılmaz. Parola güvenli Android Keystore alanında saklanır. ONVIF videonun kendisi TLS ile şifrelenmez; fiziksel kablolu bağlantı ve güvenilir bilgisayar kullanın.
- Uygulama dış sunucuya veri göndermez; USB paylaşımının işletim sistemi seviyesindeki diğer trafik akışını veya Windows'un daha sonra görüntüyü dışarı aktarmasını kontrol edemez. UVC modunda cihaz üreticisi sistem davranışını belirler. Güvenlik nedeniyle mobil veri/Wi-Fi açıldığında USB ağ yayını durdurulur.
- USB hata ayıklama, root, sistem güvenliğini kapatma veya PC'ye ek istemci kurulumu gerekmez.

## Derleme ve test

`bash scripts/build-apk.sh` (Android SDK 35 ve Java 17). Çıktı: `out/Cep-WebCam.apk` ve SHA-256. GitHub Actions aynı APK'yı derler. Kalıcı imzalama anahtarı yapılandırılmamışsa test imzası yeni oluşturulur; eski APK kaldırılarak temiz kurulum gerekebilir.
USB politika birim testleri (UVC durumu, RNDIS/NCM, çevrimdışı zorunluluğu, kablo ayrılma, arayüz engeli), Digest/WS-Security/RTP/ONVIF yerel protokol testleri ve FFmpeg video çözme testleri çalıştırılır. Farklı Android üretici yazılımlarındaki gerçek USB gadget durumu ve Windows UVC/ONVIF önizlemesi fiziksel cihazda ayrıca doğrulanmalıdır.
