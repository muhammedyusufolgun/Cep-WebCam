# Cep-WebCam 4.2 — yerel kablosuz bilgisayar kamerası

Cep-WebCam, Android telefonun ön veya arka kamerasını Windows'un yerleşik ONVIF ağ kamerası keşfiyle kullanmayı hedefler. Bu sürüm yalnızca aynı yerel Wi-Fi ağına odaklanır; USB kablolu yayın, Bluetooth veya mobil ağ üzerinden yayın yoktur. Windows'a ek program veya sürücü kurulmaz. Windows'un kendi kamera ekleme işlemi ilk eşleşmede gereklidir.

## Kullanım (Windows 11)

1. Cep-WebCam'i telefona yükleyin, kamera iznini verin. Telefon ve bilgisayar aynı güvenilir ev Wi-Fi ağına bağlanmalıdır (aynı özel IPv4 alt ağı). VPN kapalı olmalıdır.
2. Uygulamayı ön planda açın. **Wi-Fi kamerası hazır** ve yerel IP gösterildiğinde Windows'ta Ayarlar → Bluetooth ve cihazlar → Kameralar menüsünü açın. Eski MYO-Cep-WebCam kaydını kaldırın.
3. Kamera ara düğmesine basın; **Cep-WebCam** cihazını ekleyin. İstenirse telefondaki Windows bağlantı bilgileri bölümünde görülen hesap bilgilerini girin. Uygulama ön plandayken doğru hesabı sunan ilk yerel bilgisayar otomatik kabul edilir. Başka bir bilgisayar eklemek için telefondan yeni eşleştirme izni gerekir.
4. Windows önizleme başlamazsa, telefondaki Windows bağlantı bilgileri bölümünde gösterilen yerel bağlantı testi adresini Windows Edge'de açın. Test sadece bağlantı durumunu ve keşif sayaçlarını gösterir; görüntü veya kimlik bilgisi içermez. Kamerayı yeniden ararken uygulamayı telefonda ön planda tutun.

Modem istemci izolasyonu veya Windows ağ keşfi kısıtlamaları cihazların birbirini bulmasını önleyebilir. Güvenlik duvarını kapatmayın; yalnızca güvenilen ev ağı için gerekli yerel ağ keşfi ayarlarını kontrol edin. Windows ağ kamerası keşfi ve canlı önizlemenin fiziksel Windows 11 testi gereklidir. ONVIF sertifikasyonu iddia edilmez. Windows kendi görüntülenen cihaz adı biçimini belirleyebilir; uygulama tek cihaz adı ve keşif kapsamında Cep-WebCam sunar.

## Gizlilik ve bağlantı

- Android ConnectivityManager ile doğrulanmış Wi-Fi ağı, tek özel IPv4 adresi ve doğrudan aynı alt ağ rotası gereklidir. VPN veya belirsiz/çoklu Wi-Fi bağlantısında yayın kapalıdır. IP, arayüz veya Android ağ kimliği değiştiğinde eski oturum iptal edilir.
- Wi-Fi multicast kilidi yalnızca yayın açıkken alınır; uygulama kapanınca bırakılır. Keşif UDP soketleri ve RTP/RTCP soketleri Android'in doğruladığı Wi-Fi ağına açıkça bağlanır. HTTP ve RTSP yalnızca o yerel IPv4 adresinde dinler.
- Yalnız aynı özel IPv4 alt ağından gelen bağlantılar kabul edilir; yayın hedefi doğru kimlik bilgilerini sunmuş ve onaylanmış tek bilgisayardır. HTTP Digest, RTSP Digest ve ONVIF WS-Security doğrulaması, yerel şifreli parola deposu ve üçüncü taraf RTP hedef engeli korunur.
- Uygulama bulut, dış sunucu, analitik, telemetri veya dış URL kullanmaz. Telefonun Wi-Fi ağı internet erişimine sahip olsa bile uygulama dış IP adreslerine bağlantı başlatmaz. Windows'un yerleşik ONVIF desteği TLS kullanmadığından görüntü uygulama düzeyinde uçtan uca şifrelenmiş değildir; yalnızca güvenilir, WPA2/WPA3 korumalı ev ağı kullanın. Alıcı bilgisayarın görüntüyü başka yere iletmesini telefon uygulaması engelleyemez.
- Wi-Fi değişirse, VPN açılırsa, uygulama durdurulur veya arka plana geçerse canlı yayın kapanır.

## v4.2 Düşük gecikmeli HD görüntü

720p HD ve Windows uyumlu MJPEG/ONVIF korunur. Kamera yakalama, JPEG işleme ve telefon önizlemesi ayrı iş parçacıklarında yürür; yoğunlukta eski bekleyen kareler atılır. Donanım desteği ve ağ koşullarına göre 30 FPS hedeflenir, JPEG sıkıştırma oranı ve gerekirse kare hızı otomatik dengelenir. TCP aktarımında küçük gönderim tamponu ve kare sonu aktarımı, UDP aktarımında kısa paket aralığı gecikme birikimini azaltır. Gerçek uçtan uca gecikme Wi-Fi koşullarına, efekt moduna ve Windows alıcı tamponuna bağlıdır.

## v4.1 HD görüntü

Kamera ve ONVIF yayın profili otomatik olarak yatay 1280×720 (16:9), dikey 720×1280 (9:16) kullanır. Telefon önizlemesinde de HD kare korunur. Windows ile çalışan MJPEG akışı, uygulama kimliği, eşleştirme, güvenlik ve yerel kişi ayrımı değiştirilmemiştir. Windows eski çözünürlüğü önbelleğe aldıysa kamera kaydının yeniden eklenmesi gerekebilir. Entegrasyon testi her iki yönelimde gerçek HD RTSP/RTP kare çözümünü doğrular.

## v4.0 Sade kamera ve kişi ayrımı

Windows için v3.9'da çalışan 640×480 MJPEG (dikeyde 480×640) profili otomatik kullanılır. Çözünürlük, video biçimi ve uyumluluk modu seçimleri arayüzden kaldırılmıştır. Windows keşif, hesap doğrulaması ve medya protokolü değiştirilmemiştir; v3.9 cihaz kimliği sıradan güncellemede korunur. Kişi ve resimli arka plan efektleri merkez hizalı çift doğrusal örnekleme, görüntünün gerçek parlaklık sınırlarına duyarlı alfa maskesi, kontrollü zamansal dengeleme, yumuşak kenar geçişi ve renk kanallarını da kapsayan birleştirme kullanır. Geçersiz maske siyah kareye neden olur. Kişi ayrımı bir görsel efekttir; hassas bilgileri kesin olarak sansürlemek için kullanılmamalıdır.

## v3.9 Windows eşleştirme

DPWS 1.1 cihaz açıklamasındaki zorunlu üretici/model alanları ve WS-MetadataExchange 2004/09 ad alanı düzeltildi. Cihaz dost adı yalnızca Cep-WebCam, üretici Olgun ve model Kamera olarak ayrı sunulur. Windows, kendi arayüzünde bu alanları parantezli bir ad olarak birleştirebilir. Yerel bağlantı testi artık WSD açıklama, başarılı yetkili SOAP çağrısı ve kimlik doğrulama durumunu da gösterir; geçmiş olay günlüğü, parola veya görüntü sunmaz. Cihaz kimliği bir kez yenilenir.

## v3.8 Windows eşleştirme

Cihaz bilgisi sorgusunda ONVIF READ_SYSTEM Digest doğrulaması, boş HTTP kimlik doğrulama isteği, bağımsız HTTP Digest/WS-Security doğrulaması ve tekrar edilen CreateProfile çağrıları düzeltildi. Eksik ONVIF profilleri kalıcı kayda alınmaz. Windows uyumluluk modu ilk güncellemede 480p yatay MJPEG olarak başlatılır. Hesap değişikliklerinde yeni cihaz kimliği kullanılarak Windows önbelleği ayrılır.

## Kamera

Ön/arka kamera, yatay/dikey görüntü, aynalama, çift dokunarak tam ekran önizleme, otomatik Windows uyumlu görüntü, yumuşak kenarlı yerel kişi ayrımı ve arka plan efektleri. Efekt modeli APK içinde çalışır. Mikrofon kaydı yoktur.

## Derleme

`bash scripts/build-apk.sh` (Android SDK 35, Java 17). Çıktı `out/Cep-WebCam.apk` ve SHA-256. Birim testleri özel alt ağ sınırları, Android ağ kimliği, UDP bağlantı yönlendirmesi, gerçek multicast/unicast WS-Discovery, kimlik doğrulama, kenar duyarlı ve zamansal kişi maskesi, FFmpeg H.264/MJPEG kare çözme testlerini kapsar. Gerçek Android/Windows cihazında test ayrıca gereklidir. Kalıcı yayın imzası yoksa eski sürümü kaldırmanız gerekebilir.
