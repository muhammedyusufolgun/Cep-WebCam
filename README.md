# Cep WebCam 3.6 — USB kablolu ağ kamerası

**Cep-WebCam.apk** · Muhammed Yusuf OLGUN

Galaxy Z Flip7 gibi sistem USB tercihinde Web kamerası bulunmayan cihazlar için Android'in USB bağlanma (RNDIS/NCM) üzerinden oluşturduğu yerel ağda ONVIF Device/Media, WS-Discovery ve RTSP/RTP yayın geri getirildi. Wi-Fi, mobil ağ, bulut, telemetri veya ayrı PC istemcisi yoktur. Bağlantı yöntemi seçicisi yoktur; cihaz doğrudan UVC sağlıyorsa kendi sistem servisi kullanılır. Normal APK sistem USB işlevini etkinleştiremez.

## v3.6 Windows yerleşik kamera keşfi

WS-Discovery InstanceId her sunucu başlangıcında kalıcı ve artan biçimde oluşturulur; aynı saniye içindeki yeniden başlatmalar eski mesaj gibi görünmez. Hello ve ProbeMatches iletimleri sıralanır, metaveri sürümü ve kamera açıklaması güncellendi. Yerel HTTP directed discovery de desteklenir. Windows'a kurulan herhangi bir bileşen yoktur. Gerçek Windows 11 eşleştirme ve video önizleme testi hâlâ gereklidir; Linux döngü ağı testleri bu onayı vermez.

## v3.5 keşif ve bağlantı doğrulaması

UDP keşif soketleri HTTP/RTSP hizmetinden bağımsız olarak kurulup yeniden denenir. WS-Discovery yanıtları aynı mesaj kimliğiyle bir kez yeniden iletilir; ilk eşleşme öncesi duyurular sıklaştırıldı. Telefonda tek satırlık keşif aşaması bilgisi görünür. Windows Edge'de bağlantı bilgilerindeki `http://USB-IP:8080/usb-check` adresi açılırsa USB TCP erişimi, keşif yanıtı ve ONVIF aşaması birbirinden ayırt edilebilir. Test yalnızca yerel erişim durumunu verir, görüntü veya parola vermez, eşleştirme yapmaz. Kamera yayını için uygulama ön planda kalır; arka planda gizli yayın yapılmaz.

## v3.4 bağlantı değişiklikleri

Android 16/17 (API 36+) resmi TetheringManager paylaşım durumu geri bildirimi ile USB türü ve üreticiye özgü arayüz adı doğrulanır. SDK 35 derleme uyumluluğu için yalnızca belgelenmiş public API çağrıları kullanılır. API erişilemezse bilinen USB işlevi ve gadget arayüzüyle eski güvenli kontrol kullanılır; modern API'nin açıkça olumsuz bildirdiği durum eski veriyle geçersiz kılınmaz. IPv4 adresi ve çevrimdışı güvenlik doğrulanmadıkça yayın yapılmaz.

WS-Discovery 2005/2009, DPWS türleri, tek ONVIF ad kapsamı, USB IP'sine bağlı UDP 3702 yanıtı (port mevcut değilse yerel geçici port), düzenli keşif duyurusu, yalnız cihaz kimliğine ait okuma metaverisi ve kamera sunucusu otomatik yeniden denemesi. Medya, kullanıcı hesabı ve kamera yapılandırması için kimlik doğrulaması sürer. Windows tarafında cihazın ağ kamerası olarak ilk eklenmesi zorunludur; UVC desteği olmayan telefon bir APK ile gerçek USB kamera cihazına dönüştürülemez.

## Kullanım

1. Telefonun Wi-Fi, mobil veri ve VPN bağlantılarını kapatın. USB-C ↔ USB-C veya USB-C ↔ USB-A **veri kablosu** ile güvenilir bilgisayara bağlanın.
2. Android USB bildiriminde **USB bağlanma (USB bağlantı paylaşımı)** seçin. Cep WebCam'i açıp kamera iznini verin. USB gadget işlevi, çevrimdışı durum ve tek bir özel IPv4 USB arayüzü doğrulanırsa kamera yayını otomatik hazırlanır.
3. Windows 11 Ayarlar → Bluetooth ve cihazlar → Kameralar. Önceden eklenmiş MYO-Cep-WebCam'i kaldırın; **Kamera ara** düğmesine basıp yeni MYO-Cep-WebCam'i ekleyin. Windows'un ağ kamerası keşfini desteklemesi ve USB ağ adaptörünün çalışması gerekir.
4. Windows hesap isterse telefondaki Windows bağlantı bilgileri bölümünden kullanıcı ve parolaya bakın. Her yeni doğrulanmış kablo oturumunda yalnızca doğru hesapla gelen ilk bilgisayara otomatik izin verilir. Windows hesabı hatırlıyorsa telefon üzerinde ayrıca izin düğmesine basmak gerekmez. Başka bilgisayara geçmek için kullanıcı manuel izin verebilir. Önceki IP izni yeniden kullanılmaz.
5. Windows Kamera uygulamasında telefonu seçin. Uygulama telefonda ön planda açık kalmalıdır. Windows tarafından görüntünün alınabildiği gerçek cihazda doğrulanmalıdır.

Android çevrimdışı USB paylaşımını desteklemiyorsa, USB durumunu veya özel gadget arayüzünü bildirmiyorsa yayın açılmaz. Mobil veriyi açarak güvenlik şartını atlamayın. USB bağlanma, doğrudan UVC değildir; Windows'a ağ kamerası olarak eklenir, fiziksel entegre kamera olarak tanıtılamaz. Windows kamera görünen adını kendi biçimlendirebilir; cihaz bilgileri MYO / Cep-WebCam olarak sunulur, keşif adında tekrar yoktur.

## Görüntü

Ortalanmış başlık, ön/arka kamera, dikey/yatay, görüntüye dokunarak tam ekran, ayna, döndürme, HD varsayılan H.264 ve MJPEG, 480p MJPEG Windows uyumluluk modu ve 1080p seçenekleri. H.264 hazır olduğunda ilk ONVIF profilidir. Keşif görüntü kodlayıcısından bağımsız olarak otomatik başlar. H.264 profili yalnızca gerçek IDR karesi hazır olduğunda duyurulur. Siyah beyaz, yalnız kişi ve yerel resim arka planı telefon üzerinde işlenir. Kişi ayrımı hatalı olabilir; model hatasında siyah kare. Görüntü cihazda kaydedilmez. Özel görüntü ayarları uygulamanın kablolu ONVIF akışına uygulanır; cihazın sistem UVC akışı Android tarafından yönetilir.

## Güvenlik

Kamera verisi yalnız doğrulanan USB gadget IPv4 adresinde açılan soketlerle, kimlik doğrulaması ve tek bilgisayar izni sonrasında unicast ile gönderilir. HTTP Digest, WS-Security, RTSP Digest, cihaz içi şifreli parola deposu, üçüncü taraf RTP hedef engeli korunur. Ağ durumu değişiklikleri ve düzenli kontrol ile yayın kapatılır. Ek çıkış kontrolü USB durumunu en fazla 200 ms önbellekleyerek doğrular; şüpheli durumda mevcut oturumu geri dönülmez biçimde iptal eder. Kablo çıkarılırsa, Wi-Fi/mobil veri/VPN açılırsa veya uygulama arka plana giderse ağ yayını kapanır. Bağlantı yardımı, gereksiz açıklamalar, bağlantı günlüğü ve eşleşme sıfırlama ekranları yoktur. Yalnız kısa durum bilgileri ve gerekli güvenlik denetimleri korunur.

ONVIF görüntüsü TLS ile şifrelenmez; güvenilir fiziksel bağlantı kullanın. Bilgisayarın görüntüyü kaydetmesi/yeniden paylaşması veya işletim sisteminin diğer trafik akışları APK'nın denetiminde değildir. Android ağ soketleri için INTERNET izni teknik olarak gerekir; uygulamada internet sunucusuna giden istemci yoktur. Root, ADB veya sistem güvenliğini kapatma gerekmez. Fiziksel donanım testi zorunludur.

## Derleme ve test

`bash scripts/build-apk.sh` (Android SDK 35, Java 17). Çıktı `out/Cep-WebCam.apk` ve SHA-256. USB güvenlik politikası, ağ iptali, Digest/WS-Security, ONVIF, RTSP/RTP, görüntü efektleri ve FFmpeg ile H.264/MJPEG gerçek kare çözme testleri. Kalıcı yayın imzası yoksa yeni imza nedeniyle eski APK'yı kaldırıp yüklemek gerekebilir. Windows ONVIF uyumluluğu fiziksel testle kesinleşir.

- https://learn.microsoft.com/windows-hardware/drivers/stream/network-cameras
- https://source.android.com/docs/core/camera/webcam
