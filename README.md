# Cep WebCam 2.0 — Windows yerleşik ağ kamerası

Android telefonu ev Wi-Fi ağı üzerinden Windows 11 bilgisayara yerel bir ONVIF ağ kamerası olarak sunar. **OBS, bilgisayar istemcisi, tarayıcı veya harici sunucu gerekmez.** Bu, ONVIF Profile S yönelimli bir JPEG kamera uygulamasıdır; resmi ONVIF uyumluluk sertifikası yoktur ve gerçek Windows/Android eşleşmesi henüz fiziksel cihazda test edilmemiştir.

## İlk bağlantı (Windows 11)

1. Telefonu ve bilgisayarı aynı WPA2/WPA3 korumalı ev Wi-Fi ağına bağlayın.
2. Cep WebCam'i açın ve kamera iznini verin; uygulama açıkken kamera otomatik hazırlanır.
3. Bilgisayarda **Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara** bölümünden Cep WebCam'i bulun.
4. Kullanıcı adı **cep**, parola telefon ekranındaki 16 haneli rastgele paroladır.
5. Telefon ekranında bilgisayarın IP adresini kontrol edip izin verin.
6. Windows Kamera veya ilgili kamera uygulamasında Cep WebCam'i seçin.

Windows, güvenlik nedeniyle yerleşik ayarlardan ilk eşleştirmeyi kullanıcıya bırakır. Sonraki kullanımda kamera kimliği, parola (Android Keystore ile şifreli) ve aynı özel ağdaki onaylı IP korunur. Windows'ta kamera kaydı ve DHCP adresleri değişmezse tekrar eşleştirme gerekmemesi amaçlanmıştır. IP/ağ değişirse telefon onayı veya Windows'ta yeniden ekleme gerekebilir. Windows'un kamera ekleme işlemi veya herhangi bir bilgisayar uygulamasını uzaktan otomatik başlatma yapılmaz.

Uygulama ön planda açıldığında otomatik başlar; kapatıldığında veya ağ değiştiğinde durur. İstenirse yayın durdurulabilir. Mobil erişim noktası yalnızca elle seçilir; mobil operatör ağı üzerinden uzaktan erişim yoktur.

## Gizlilik

- Bağlantı yalnızca seçilen özel IPv4 Wi-Fi/hotspot adresi ve aynı alt ağ ile sınırlıdır. Dış sunucu, bulut, telemetri, reklam, görüntü kaydı, port yönlendirme, VPN veya WAN bağlantısı yoktur.
- WS-Discovery multicast yalnızca yerel ağda kamera adı ve yerel servis adresini duyurur (TTL 1); kamera görüntüsü multicast olarak gönderilmez.
- Video yalnızca doğru Digest kimlik doğrulamasından ve telefon onayından sonra, onaylanan bilgisayarın IP adresine unicast RTP/UDP veya RTSP/TCP olarak gönderilir. İstemciden gelen farklı hedef adresler reddedilir.
- Windows yerleşik ONVIF desteği TLS kullanmadığından RTP video uçtan uca şifrelenmez. Güvenilir, parola korumalı Wi-Fi kullanın. Digest parolayı düz metin olarak yollamaz, ancak video ağ dinlemesine karşı kendi başına gizlilik sağlamaz. Bilgisayarın veya yönlendiricinin görüntüyü sonradan aktarması uygulamanın denetiminde değildir.
- Resim telefonda depolanmaz, uygulama ekran görüntüsü almayı engeller ve arka plana geçince yayın kapanır.
- Uygulama mikrofon verisi göndermez. Ön/arka kamera, ayna ve kamera çözünürlüğü seçenekleri vardır; yerleşik Windows profilinin çözünürlüğü oturum başında sabitlenir.

**Windows desteği:** https://learn.microsoft.com/windows-hardware/drivers/stream/network-cameras

## Derleme ve test

GitHub Actions → Cep WebCam APK → son başarılı çalıştırma → Cep-WebCam artifact. ZIP dosyası `Cep-WebCam.apk` içerir.

JDK 17+, Android SDK 35 ve build-tools 35.0.0 ile `bash scripts/build-apk.sh`.

Testler: özel ağ ve hotspot sınırları, YUV döndürme, Digest doğrulama, WS-Discovery XML, SOAP, telefon eşleşme onayı, JPEG RTP paketleme, RTSP ve yerel UDP aktarımı. Windows işletim sistemiyle fiziksel uçtan uca uyumluluk testi ayrıca gerekir.

CI varsayılanında geçici APK imza anahtarı kullanılır; kalıcı imza için SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS ve gerekirse SIGNING_KEY_PASSWORD Actions secrets bilgileri tanımlanmalıdır. Özel anahtarı kaynak depoya eklemeyin.
