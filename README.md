# Cep WebCam 1.2 — Ev Wi-Fi Öncelikli

Android telefonu Wi-Fi veya mobil erişim noktası üzerinden kablosuz bilgisayar kamerası olarak kullanın.

## Bağlantı

**Wi-Fi:** Telefon ve bilgisayar aynı güvenilir özel yerel ağa bağlanır. Uygulama açıldığında **Ev Wi-Fi (varsayılan)** seçilidir ve yalnızca Wi-Fi kullanılır. Ev ağının internet erişimi olmasa da aynı özel IPv4 alt ağında bağlantı kurulabilir. Wi-Fi kesilirse yayın durur; mobil erişim noktasına veya operatör ağına otomatik geçiş yapılmaz.

**Mobil erişim noktası:** Telefonun Android ayarlarından parola korumalı mobil erişim noktası (hotspot) açılır; bilgisayar bu Wi-Fi ağına bağlanır. Uygulamada Mobil erişim noktası elle seçilir. Telefonun mobil verisi açık olabilir ancak kamera verisi yerel Wi-Fi bağlantısından geçer; internet bağlantısı gerekmez. Cihazın erişim noktası arayüzü uygulama tarafından görülemiyorsa yayın güvenli biçimde başlatılmaz.

Yayını başlatın, bilgisayarda kısa yerel IP adresini açın, sekiz haneli bağlantı kodunu girin ve telefonda bilgisayarın IP adresini doğrulayıp bağlantıya izin verin. Bir oturumda yalnızca onaylanan IP adresi bağlanabilir.

OBS Studio sanal kamera için tarayıcıdaki **OBS görünümü** adresini kopyalayıp OBS'de Tarayıcı kaynağına ekleyin.

## Gizlilik ve güvenlik

- Uygulamada bulut, harici hizmet, analiz, reklam, kayıt, arka planda yükleme, DNS keşfi veya dışa doğru bağlantı kuran istemci kodu bulunmaz.
- Yayın sadece seçili özel IPv4 Wi-Fi/hotspot adresinde dinler. Diğer alt ağlar, genel IPv4, CGNAT ve IPv6 reddedilir; mobil operatör ve VPN arayüzlerine bağlanılmaz.
- Tek kullanımlık yayın oturumu, sekiz haneli kod, hatalı kod sınırlaması, telefon ekranında açık onay ve IP ile oturum kısıtlama uygulanır. Yanlış Host/Origin ve çapraz site istekleri reddedilir.
- Ağ değiştiğinde veya uygulama arka plana geçtiğinde yayın kapanır. Görüntü telefonda depolanmaz.
- Veri aktarımı HTTP/MJPEG olduğundan yerel ağ katmanında uçtan uca şifreleme yoktur. WPA2/WPA3 ile parola korumalı kişisel erişim noktası veya güvenilir yerel ağ kullanın. Telefon işletim sistemi, yönlendirici ve alıcı bilgisayarın davranışları uygulamanın denetiminde değildir; alıcı bilgisayar görüntüyü başka bir yere aktarabilir. Cep WebCam bunu engelleyemez.
- Farklı mobil operatör ağları üzerinden uzaktan yayın desteklenmez. Port yönlendirme, tünel, VPN veya harici aktarma sunucusu kullanılmaz.

Ön/arka kamera, 480p/720p/1080p (cihazın desteklediği yakın boyut), ayna, döndürme ve canlı ön izleme vardır. Mikrofon gönderilmez.

## APK derleme

GitHub Actions → **Cep WebCam APK** → son başarılı çalıştırma → **Cep-WebCam** artifact. ZIP içindeki dosya: `Cep-WebCam.apk`.

JDK 17+, Android SDK 35 ve build-tools 35.0.0 ile:

```bash
bash scripts/build-apk.sh
```

Derleme imzayı, YUV dönüştürmeyi, alt ağ kısıtlarını, bağlantı onayını, HTTP istek güvenliğini ve yerel MJPEG'i test eder. Fiziksel Android telefon/hotspot testi ayrıca gerekir.

### İmzalama

Varsayılan CI derlemesi geçici bir test anahtarı ile imzalanır; farklı anahtarlı sürümler birbirinin üzerine yüklenemez. Kalıcı anahtar için GitHub Actions secrets alanında SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS ve (farklıysa) SIGNING_KEY_PASSWORD tanımlayın.

İmzalama anahtarlarını kaynak kod deposuna eklemeyin.
