# Cep WebCam

Android telefonu kablosuz bilgisayar kamerası olarak kullanmak için yerel ağ uygulaması.

## Kullanım
1. Telefon ve bilgisayar aynı güvenilir Wi-Fi ağına bağlanır.
2. Telefonda **Yayını başlat** düğmesine basılır.
3. Bilgisayar tarayıcısına kısa adres yazılır; telefonda gösterilen 8 haneli kod girilir.
4. OBS Studio'da sanal kamera kullanmak için tarayıcıdaki **OBS görünümü** adresini kopyalayın ve OBS'de Tarayıcı kaynağına ekleyin.

Ön/arka kamera, 480p/720p/1080p seçimi (cihazın desteklediği en yakın boyut), ayna, döndürme ve canlı ön izleme bulunur. Görüntü yerel HTTP/MJPEG üzerinden aktarılır; mikrofon aktarımı yoktur. Şifrelenmemiş ağ yayını yalnızca güvenilir yerel ağda kullanılmalıdır. Uygulama arka plana geçince kamera durdurulur.

## APK derleme

GitHub Actions → **Cep WebCam APK** → son başarılı çalıştırma → **Cep-WebCam** artifact. ZIP içindeki dosya: `Cep-WebCam.apk`.

Yerel derleme: JDK 17+, Android SDK 35 ve build-tools 35.0.0 gereklidir. `ANDROID_SDK_ROOT` tanımlandıktan sonra:

```bash
bash scripts/build-apk.sh
```

Derleme APK imzasını, YUV döndürme/ayna işlemini, HTTP bağlantı kodunu ve yerel MJPEG akışını test eder. Fiziksel Android cihaz testi ayrıca gerekir.

### İmzalama

Varsayılan CI derlemesi geçici bir test anahtarı ile imzalanır; aynı uygulamanın farklı anahtarla imzalanmış sürümleri birbirinin üzerine güncellenemez. Sürekli aynı anahtarla güncelleme için GitHub Actions secrets alanında şu değerleri saklayın:

- SIGNING_KEYSTORE_BASE64
- SIGNING_STORE_PASSWORD
- SIGNING_KEY_ALIAS
- SIGNING_KEY_PASSWORD (anahtar parolası farklıysa)

İmzalama anahtarları hiçbir zaman kaynak kod deposuna eklenmemelidir.
