# Cep WebCam 2.5 — Windows yerleşik ağ kamerası

Android telefonu ev Wi-Fi ağı üzerinden Windows 11 bilgisayara yerel bir ONVIF ağ kamerası olarak sunar. **OBS, bilgisayar istemcisi, tarayıcı veya harici sunucu gerekmez.** Bu, ONVIF Profile S yönelimli H.264/MJPEG kamera uygulamasıdır; resmi ONVIF uyumluluk sertifikası yoktur ve gerçek Windows/Android eşleşmesi henüz fiziksel cihazda test edilmemiştir.

## İlk bağlantı (Windows 11)

1. Telefonu ve bilgisayarı aynı WPA2/WPA3 korumalı ev Wi-Fi ağına bağlayın.
2. Cep WebCam'i açın ve kamera iznini verin; uygulama açıkken kamera otomatik hazırlanır.
3. Telefonda **Windows eşleştirmesine izin ver** düğmesine basın. Ardından iki dakika içinde bilgisayarda **Ayarlar → Bluetooth ve cihazlar → Kameralar → Kamera ara** bölümünden **MYO-Cep-WebCam** kamerasını bulun.
4. Varsayılan kullanıcı adı **cep**, parola telefonda üretilir. **Kullanıcı adı / parola düzenle** düğmesiyle kendi hesabınızı belirleyin.
5. İki dakikalık izin süresinde yalnız doğru hesapla ilk yerel bilgisayar eşleşir; telefon ekranında onaylanan IP ve işlem durumu görünür. İzin süresi dışında gelen doğru hesap için telefon onayı gerekir.
6. Windows Kamera veya ilgili kamera uygulamasında MYO-Cep-WebCam kamerasını seçin.

Windows, güvenlik nedeniyle yerleşik ayarlardan ilk eşleştirmeyi kullanıcıya bırakır. Sonraki kullanımda kamera kimliği, parola (Android Keystore ile şifreli) ve aynı özel ağdaki onaylı IP korunur. Windows'ta kamera kaydı ve DHCP adresleri değişmezse tekrar eşleştirme gerekmemesi amaçlanmıştır. IP/ağ değişirse telefon onayı veya Windows'ta yeniden ekleme gerekebilir. Windows'un kamera ekleme işlemi veya herhangi bir bilgisayar uygulamasını uzaktan otomatik başlatma yapılmaz.

Uygulama ön planda açıldığında otomatik başlar; kapatıldığında veya ağ değiştiğinde durur. İstenirse yayın durdurulabilir. Mobil erişim noktası yalnızca elle seçilir; mobil operatör ağı üzerinden uzaktan erişim yoktur.

## 2.5 — Windows şifre ekranı ve önizleme

- ONVIF erişim sınıfları ayrıldı. GetDeviceInformation, GetScopes ve GetDiscoveryMode artık HTTP Digest veya geçerli WS-Security hesabı ve telefon izni gerektirir. GetSystemDateAndTime, GetCapabilities, GetServices, GetHostname, GetEndpointReference ve iki servisin GetServiceCapabilities çağrıları keşif için açıktır; görüntü veya hesap bilgisi içermez.
- Windows bağlantı ön kontrolünde HTTP GET/HEAD için 401 Digest isteği; doğru yanıt yalnızca kimlik doğrulamasını gösterir, eşleşme veya görüntü izni vermez. Eski veya tekrar kullanılan doğru Digest yanıtı yeniden doğrulama için yeni nonce ile reddedilir; replay kabul edilmez.
- Varsayılan Windows uyumluluk modu: **640×480 yatay MJPEG, 15 FPS**. Kapatarak kaydedilmiş HD/H.264 ve dikey/yatay seçeneklerine dönülür. Bu değişiklikte, eski Windows profilinin temizlenebilmesi için 2.5'e geçişte cihaz kimliği yeniden oluşturulur; kullanıcı adı ve parola korunur. Windows eski kayıt kaldırılmalıdır.
- WSD metadata servis adresleri, seçili GetCapabilities kategorisi, RTSP kontrol yolu ve UDP Transport yanıtı iyileştirildi. İsteğe bağlı standart ONVIF keşif ek adı Yerel; tek ad varsayılan olarak korunur.
- Bağlantı günlüğüne parola ekranı ön kontrolü, HTTP TCP ve eşleştirme olayları eklendi. Günlük kopyalama isteğe bağlıdır; parola, kullanıcı adı veya görüntü içermez. Uygulama internete veri göndermez.
- Yerel protokol ve gerçek FFmpeg çözme testleri geçer; fiziksel Windows önizleme sonucu ve resmi ONVIF sertifikası doğrulanmış değildir.

## 2.4 — Windows profil ve bağlantı onarımı

- Cihaz adı **MYO-Cep-WebCam**; tek ad modu varsayılan olarak keşif takma adını göndermez. Windows'un parantez oluşturmasını uygulama doğrudan kontrol edemez. ONVIF standardı name scope öngördüğünden, keşif sorununda “Standart ONVIF ek adı (uyumluluk)” seçeneği açılabilir; bu seçenek Windows'ta parantezli ad gösterebilir.
- Windows'a bir adet sabit MJPEG profili ve kodlayıcı etkinse ayrıca H.264 Baseline profili sunulur. Her ikisi farklı sabit RTSP URI'leri ve ayrı video encoder tokenları kullanır; Windows kendi profilini oluşturabilir. MJPEG her zaman hazır tutulur. Kodlayıcı başlayamazsa H.264 profili kaldırılır, MJPEG devam eder. Eski /live yolu geçiş için korunur.
- Kimlik doğrulamalı anlık JPEG; RTP-Info zaman damgası işaretsiz 32 bit, SDP mutlak track URI, ONVIF encoder seçeneklerinde bitrate aralığı, doğru kaynak/encoder kullanım sayıları.
- Bağlantı günlüğü yalnızca cihazda: ONVIF işlem adları, HTTP durum kodları, RTSP DESCRIBE/SETUP/PLAY, ilk video karesi, RTCP alıcı raporları. Görüntü, kullanıcı adı ve parola günlüğe yazılmaz. Bir önceki yayın oturumunun son 64 kayıt satırı cihazda tutulur.
- İlk 2.4 açılışında yeni cihaz kimliği atanır ve eski Windows profil/izin kayıtları temizlenir. Telefon kullanıcı adı/parola korunur. Windows'taki eski kamera kaydını kaldırıp tekrar eklemek gerekir.
- Yerel testlerde gerçek FFmpeg istemcisiyle iki ayrı kimlik doğrulamalı RTSP/RTP UDP profilinin video kareleri çözülür; RTCP geri bildirimi, şifresiz anlık görüntü engeli ve üçüncü taraf hedef engeli de test edilir. Fiziksel Windows/Android cihaz testi ve resmi ONVIF sertifikasyonu yapılmamıştır.

## 2.2 eşleştirme ve bağlantı düzeltmeleri

- HTTP Digest kimlik doğrulaması, WinHTTP önbelleğindeki eski nonce, paralel nonce sayacı, eski Digest biçimi ve mutlak/göreli yerel URI desteği. ONVIF WS-Security UsernameToken PasswordDigest, zaman damgası ve nonce tekrar denetimi de eklendi. Düz metin PasswordText ve Basic doğrulama kabul edilmez.
- HTTP/1.1 kalıcı bağlantı, Expect: 100-continue ve parça aktarımı; cihaz servis özelliğinde doğru `HttpDigest` ve `UsernameToken` tanıtımı.
- Eşleştirmeden önce telefonda açılan iki dakikalık, tek bilgisayarlı izin penceresi Windows'un bekleme süresine takılmadan çalışır. Süre dışında aynı bilgisayardan gelen paralel istekler aynı telefon onayını bekler.
- Windows tarafından oluşturulan ONVIF medya profilleri uygulama özel alanında saklanır. **Eşleşmeyi sıfırla** eski cihaz iznini ve profil kataloğunu temizler; kullanıcı adı ve parola korunur.
- Bağlantı alanında parolayı veya güvenlik belirtecini kaydetmeden son yerel işlem durumu gösterilir.
- Önizlemeye **çift dokunarak tam ekran** açılır; ikinci çift dokunma ya da Android geri işlemiyle küçük önizlemeye dönülür. Kamera ve Windows bağlantısı yeniden başlatılmaz; görüntünün en-boy oranı korunur.
- Önceki başarısız/önbellekte kalmış Windows kamera kaydını kaldırıp yeniden eşleştirin. WS-Security için iki cihazın otomatik tarih/saat ayarları doğru olmalıdır.

## Kamera ve görüntü ayarları (2.2)

- Windows ONVIF cihaz üreticisi **MYO**, model **Cep-WebCam**, WS-Transfer cihaz tanıtımı **MYO-Cep-WebCam**. Windows önceki UNKNOWN adını önbellekten gösterebilir; eski kamerayı kaldırıp tekrar ekleyin.
- Kullanıcı adı (3–32 ASCII harf/rakam, nokta, tire veya alt çizgi) ve parola (12–64 yazdırılabilir ASCII karakter; harf ve rakam içermeli) uygulamadan düzenlenebilir. Hesap değişince önceki bilgisayar izni iptal edilir. Windows'ta yeni hesapla tekrar eşleştirin.
- Ön ve arka kamera yayın açıkken seçilebilir; eski Camera2 oturumu kapatılıp yeni sensör açılır.
- **Dikey / Yatay** gerçek yayın boyutunu değiştirir; 480p, 720p ve 1080p seçenekleri, ayna ve 90° döndürme vardır. Görüntü en-boy oranını koruyarak ortadan kırpılır. Yön veya çözünürlük değişince Windows kamera akışını yeniden açmak gerekebilir.
- **Normal**, **Sadece kişi** (arka plan siyah) ve **Resimli arka plan**. Yerel dosya seçicisinden resim seçilebilir. Kamera kareleri kaydedilmez; yalnızca seçilen arka plan resmi uygulamanın özel dosya alanında saklanır.
- MediaPipe Selfie Segmenter modeli ve LiteRT 1.4.1 APK içinde paketlenir, tamamen çevrimdışı CPU ile çalışır. Gizlilik modu başarısız olursa ham görüntü değil siyah kare yayınlanır. Maskenin kişi ve arka planı yanlış ayırabileceğini, birden fazla kişiyi içerebileceğini unutmayın; hassas ortamlarda fiziksel perde kullanın. İşlem hızı cihaz ve çözünürlüğe bağlıdır.

## Gizlilik

- Bağlantı yalnızca seçilen özel IPv4 Wi-Fi/hotspot adresi ve aynı alt ağ ile sınırlıdır. Dış sunucu, bulut, telemetri, reklam, görüntü kaydı, port yönlendirme, VPN veya WAN bağlantısı yoktur.
- WS-Discovery multicast yalnızca yerel ağda kamera adı ve yerel servis adresini duyurur (TTL 1); kamera görüntüsü multicast olarak gönderilmez.
- Video yalnızca doğru Digest veya WS-Security doğrulaması ve telefonun açık onayından sonra, onaylanan bilgisayarın IP adresine unicast RTP/UDP veya RTSP/TCP olarak gönderilir. İstemciden gelen farklı hedef adresler reddedilir.
- Windows yerleşik ONVIF desteği TLS kullanmadığından RTP video uçtan uca şifrelenmez. Güvenilir, parola korumalı Wi-Fi kullanın. Digest parolayı düz metin olarak yollamaz, ancak video ağ dinlemesine karşı kendi başına gizlilik sağlamaz. Bilgisayarın veya yönlendiricinin görüntüyü sonradan aktarması uygulamanın denetiminde değildir.
- Kamera kareleri telefonda depolanmaz, uygulama ekran görüntüsü almayı engeller ve arka plana geçince yayın kapanır.
- Uygulama mikrofon verisi göndermez. Karelerin işlenmesi ve arka plan ayrımı telefonda gerçekleşir. Model kütüphanesi çalışma sırasında ağdan herhangi bir içerik indirmez.

**Windows desteği:** https://learn.microsoft.com/windows-hardware/drivers/stream/network-cameras

## Derleme ve test

GitHub Actions → Cep WebCam APK → son başarılı çalıştırma → Cep-WebCam artifact. ZIP dosyası `Cep-WebCam.apk` içerir.

JDK 17+, Android SDK 35 ve build-tools 35.0.0 ile `bash scripts/build-apk.sh`. Model ve LiteRT yalnızca derleme sırasında sabit SHA-256 doğrulamasıyla alınır; kullanıcı verisi gönderilmez. Model ve kütüphane lisansları için MODEL-NOTICE.txt dosyasına bakın.

Testler: özel ağ ve hotspot sınırları, YUV döndürme ve kırpma, kişi maskesi ve hatada siyah çıktı, HTTP Digest (eski biçim, mutlak URI ve tekrar koruması), WS-Security PasswordDigest (yanlış parola, zaman damgası, nonce tekrar engeli), HTTP kalıcı bağlantı ve Expect 100, paralel eşleşme, iki dakikalık izin, profil saklama, eski kamera karesi iptali, WS-Discovery ve MYO WS-Transfer XML, SOAP, telefon eşleşme onayı, JPEG RTP paketleme, RTSP ve yerel UDP aktarımı. Windows işletim sistemiyle fiziksel uçtan uca uyumluluk testi ayrıca gerekir.

CI varsayılanında geçici APK imza anahtarı kullanılır; kalıcı imza için SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS ve gerekirse SIGNING_KEY_PASSWORD Actions secrets bilgileri tanımlanmalıdır. Özel anahtarı kaynak depoya eklemeyin.
