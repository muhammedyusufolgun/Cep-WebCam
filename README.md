# Cep WebCam 2.1 — Windows yerleşik ağ kamerası

Android telefonu ev Wi-Fi ağı üzerinden Windows 11 bilgisayara yerel bir ONVIF ağ kamerası olarak sunar. **OBS, bilgisayar istemcisi, tarayıcı veya harici sunucu gerekmez.** Bu, ONVIF Profile S yönelimli bir JPEG kamera uygulamasıdır; resmi ONVIF uyumluluk sertifikası yoktur ve gerçek Windows/Android eşleşmesi henüz fiziksel cihazda test edilmemiştir.

## İlk bağlantı (Windows 11)

1. Telefonu ve bilgisayarı aynı WPA2/WPA3 korumalı ev Wi-Fi ağına bağlayın.
2. Cep WebCam'i açın ve kamera iznini verin; uygulama açıkken kamera otomatik hazırlanır.
3. Bilgisayarda **Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara** bölümünden **MYO (Cep-WebCam)** kamerasını bulun.
4. Varsayılan kullanıcı adı **cep**, parola telefonda üretilir. **Kullanıcı adı / parola düzenle** düğmesiyle kendi hesabınızı belirleyin.
5. Telefon ekranında bilgisayarın IP adresini kontrol edip izin verin.
6. Windows Kamera veya ilgili kamera uygulamasında MYO (Cep-WebCam) kamerasını seçin.

Windows, güvenlik nedeniyle yerleşik ayarlardan ilk eşleştirmeyi kullanıcıya bırakır. Sonraki kullanımda kamera kimliği, parola (Android Keystore ile şifreli) ve aynı özel ağdaki onaylı IP korunur. Windows'ta kamera kaydı ve DHCP adresleri değişmezse tekrar eşleştirme gerekmemesi amaçlanmıştır. IP/ağ değişirse telefon onayı veya Windows'ta yeniden ekleme gerekebilir. Windows'un kamera ekleme işlemi veya herhangi bir bilgisayar uygulamasını uzaktan otomatik başlatma yapılmaz.

Uygulama ön planda açıldığında otomatik başlar; kapatıldığında veya ağ değiştiğinde durur. İstenirse yayın durdurulabilir. Mobil erişim noktası yalnızca elle seçilir; mobil operatör ağı üzerinden uzaktan erişim yoktur.

## Kamera ve görüntü ayarları (2.1)

- Windows ONVIF cihaz üreticisi **MYO**, model **Cep-WebCam**, WS-Discovery/WS-Transfer cihaz tanıtımı **MYO (Cep-WebCam)**. Windows önceki UNKNOWN adını önbellekten gösterebilir; eski kamerayı kaldırıp tekrar ekleyin.
- Kullanıcı adı (3–32 ASCII harf/rakam, nokta, tire veya alt çizgi) ve parola (12–64 yazdırılabilir ASCII karakter; harf ve rakam içermeli) uygulamadan düzenlenebilir. Hesap değişince önceki bilgisayar izni iptal edilir. Windows'ta yeni hesapla tekrar eşleştirin.
- Ön ve arka kamera yayın açıkken seçilebilir; eski Camera2 oturumu kapatılıp yeni sensör açılır.
- **Dikey / Yatay** gerçek yayın boyutunu değiştirir; 480p, 720p ve 1080p seçenekleri, ayna ve 90° döndürme vardır. Görüntü en-boy oranını koruyarak ortadan kırpılır. Yön veya çözünürlük değişince Windows kamera akışını yeniden açmak gerekebilir.
- **Normal**, **Sadece kişi** (arka plan siyah) ve **Resimli arka plan**. Yerel dosya seçicisinden resim seçilebilir. Kamera kareleri kaydedilmez; yalnızca seçilen arka plan resmi uygulamanın özel dosya alanında saklanır.
- MediaPipe Selfie Segmenter modeli ve LiteRT 1.4.1 APK içinde paketlenir, tamamen çevrimdışı CPU ile çalışır. Gizlilik modu başarısız olursa ham görüntü değil siyah kare yayınlanır. Maskenin kişi ve arka planı yanlış ayırabileceğini, birden fazla kişiyi içerebileceğini unutmayın; hassas ortamlarda fiziksel perde kullanın. İşlem hızı cihaz ve çözünürlüğe bağlıdır.

## Gizlilik

- Bağlantı yalnızca seçilen özel IPv4 Wi-Fi/hotspot adresi ve aynı alt ağ ile sınırlıdır. Dış sunucu, bulut, telemetri, reklam, görüntü kaydı, port yönlendirme, VPN veya WAN bağlantısı yoktur.
- WS-Discovery multicast yalnızca yerel ağda kamera adı ve yerel servis adresini duyurur (TTL 1); kamera görüntüsü multicast olarak gönderilmez.
- Video yalnızca doğru Digest kimlik doğrulamasından ve telefon onayından sonra, onaylanan bilgisayarın IP adresine unicast RTP/UDP veya RTSP/TCP olarak gönderilir. İstemciden gelen farklı hedef adresler reddedilir.
- Windows yerleşik ONVIF desteği TLS kullanmadığından RTP video uçtan uca şifrelenmez. Güvenilir, parola korumalı Wi-Fi kullanın. Digest parolayı düz metin olarak yollamaz, ancak video ağ dinlemesine karşı kendi başına gizlilik sağlamaz. Bilgisayarın veya yönlendiricinin görüntüyü sonradan aktarması uygulamanın denetiminde değildir.
- Kamera kareleri telefonda depolanmaz, uygulama ekran görüntüsü almayı engeller ve arka plana geçince yayın kapanır.
- Uygulama mikrofon verisi göndermez. Karelerin işlenmesi ve arka plan ayrımı telefonda gerçekleşir. Model kütüphanesi çalışma sırasında ağdan herhangi bir içerik indirmez.

**Windows desteği:** https://learn.microsoft.com/windows-hardware/drivers/stream/network-cameras

## Derleme ve test

GitHub Actions → Cep WebCam APK → son başarılı çalıştırma → Cep-WebCam artifact. ZIP dosyası `Cep-WebCam.apk` içerir.

JDK 17+, Android SDK 35 ve build-tools 35.0.0 ile `bash scripts/build-apk.sh`. Model ve LiteRT yalnızca derleme sırasında sabit SHA-256 doğrulamasıyla alınır; kullanıcı verisi gönderilmez. Model ve kütüphane lisansları için MODEL-NOTICE.txt dosyasına bakın.

Testler: özel ağ ve hotspot sınırları, YUV döndürme ve kırpma, kişi maskesi ve hatada siyah çıktı, Digest kullanıcı doğrulama, eski kamera karesi iptali, WS-Discovery ve MYO WS-Transfer XML, SOAP, telefon eşleşme onayı, JPEG RTP paketleme, RTSP ve yerel UDP aktarımı. Windows işletim sistemiyle fiziksel uçtan uca uyumluluk testi ayrıca gerekir.

CI varsayılanında geçici APK imza anahtarı kullanılır; kalıcı imza için SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS ve gerekirse SIGNING_KEY_PASSWORD Actions secrets bilgileri tanımlanmalıdır. Özel anahtarı kaynak depoya eklemeyin.
