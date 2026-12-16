# Cep WebCam 3.2 — Type-C tak ve çalıştır

**Cep-WebCam.apk** · Muhammed Yusuf OLGUN

Bu sürüm yalnızca Android'in yerleşik USB web kamerası işlevine göre tasarlanmıştır. Eski ONVIF/RTSP, USB ağ paylaşımı, Wi-Fi, eşleşme, kullanıcı adı, parola ve bağlantı günlüğü altyapısı kaynak koddan ve APK'dan kaldırıldı. İnternet ve ağ durumu izinleri yoktur. Yükseltmede eski bağlantı bilgileri ve ilgili Android Keystore anahtarı uygulamanın özel alanından temizlenir; yerel görüntü tercihleri korunur.

## Type-C bağlantısı

1. Güvenilir Windows bilgisayara USB-C ↔ USB-C veya USB-C ↔ USB-A **veri aktarabilen** kabloyla bağlanın. Sadece şarj kablosu çalışmaz.
2. Telefon yerleşik USB kamera modundaysa Windows, UVC cihazını yerleşik USB video sınıf sürücüsüyle otomatik tanır. Android USB kamera işlevi etkin değilse uygulama kablonun takıldığını algılayıp bir defa Android USB ayarlarını açmayı dener; sistem izin vermiyorsa USB bildiriminden Web kamerasını etkinleştirin. Otomatik yönlendirme yalnız ön planda ve telefon önizlemesi bırakıldıktan sonra yapılır.
3. Windows Kamera uygulamasını açıp **Kamera değiştir** düğmesinden telefonun kamerasını seçin. Windows 11 Ayarlar → Bluetooth ve cihazlar → Kameralar → Bağlı kameralar altında görünebilir. Ağ kamerası araması, parola, IP adresi ve ek bilgisayar yazılımı gerekmez. Eski ağ kamerası kaydı Windows'ta kalmışsa kullanıcı tarafından kaldırılabilir.
4. USB kamera görünmüyorsa farklı bir veri kablosu veya USB portu deneyin. USB bildiriminden Web kamerası seçeneğini kontrol edin. Bu seçenek üretici tarafından sunulmuyorsa stok Android'e yüklenen normal APK'nın telefonu USB kamera olarak tanıtması mümkün değildir. Üretici destekli sistem güncellemesi veya USB webcam özelliği olan cihaz gerekir.
5. İşiniz bitince USB kablosunu çıkarın veya Android USB tercihlerinden Web kamerasını kapatın.

## Windows ve Android sınırları

Android USB kamera (UVC) desteği işletim sistemi, üretici Gadget HAL ve çekirdeği tarafından sağlanır. Android 14+ olması tek başına yeterli değildir. Normal APK sistem USB işlevini zorla değiştiremez, USB ürün adı/kimliğini belirleyemez veya sistemin video akışına kendi efektlerini enjekte edemez. Windows kamera listesinde gerçek **harici USB kamera** olarak tanınır; bilgisayarın fiziksel entegre kamera kimliği veya varsayılan cihaz seçimi bu APK tarafından değiştirilemez. Android USB durumunun hazır olması Windows'un önizleme aldığını doğrulamaz; fiziksel Galaxy Z Flip7 ve Windows donanım testi ayrıdır.

- https://source.android.com/docs/core/camera/webcam
- https://learn.microsoft.com/windows-hardware/drivers/stream/usb-video-class-driver-overview

## Telefon önizlemesi

Kablo bağlı değilken yerel görüntü, ön/arka kamera, dikey/yatay, 480p/720p/1080p, ayna, 90° döndürme, normal/sadece kişi/resimli arka plan/siyah-beyaz efektler ve dokunarak tam ekran kullanılır. Bunlar yalnızca telefon önizlemesi için geçerlidir. Kamera görüntüleri kaydedilmez. Seçilen arka plan resmi cihazda saklanır; kişi ayrımı cihazda çevrimdışıdır ve hata halinde siyah kare gösterir.

Fiziksel veri bağlantısı algılandığında uygulama kamera sensörünü bırakır ve Android sistem kamera servisine öncelik verir. USB bağlantısı sırasında önizleme efektleri gizlenir ve sistem kamera bildirimi kullanılır. Geçici USB yeniden tanımlamasında tekrar kamera açma ve ayar ekranını tekrar tekrar gösterme önlenir. USB durumu bildirilmiyorsa hazır gösterilmez; telefon önizlemesi kullanıcı tarafından açılabilir. Uygulamanın kapatılması Android USB kamera servisini tek başına kapatmayabilir.

## Güvenlik

Uygulama internet ve ağ erişim izni istemez, herhangi bir sunucu veya ağ portu açmaz; bulut, dış sunucu, telemetri, şifreli veya şifresiz IP kamera yayını yoktur. Bilgisayara yalnız Android'in yerleşik fiziksel USB kamera yolu üzerinden kamera görüntüsü ulaşabilir. Windows'un görüntüyü sonradan kaydetmesi veya aktarması uygulamanın denetiminde değildir. Root, USB hata ayıklama veya üçüncü taraf bilgisayar sürücüsü kurulumu istenmez.

## Derleme ve doğrulama

`bash scripts/build-apk.sh` (Android SDK 35 ve Java 17). Çıktı `out/Cep-WebCam.apk` ve SHA-256; GitHub Actions APK paketini oluşturur. APK manifesti ve DEX eski ağ izinleri/sınıfları açısından denetlenir. USB bağlantı durumları, kamera bırakma, bir defalık sistem ayarı yönlendirmesi, geçici yeniden tanımlama, görüntü dönüşümleri ve maske birim testleri çalıştırılır. Gerçek donanım USB enumerasyonu ve Windows Kamera önizlemesi ancak fiziksel cihazda doğrulanabilir. Kalıcı yayın imzası yoksa eski APK'yı kaldırıp temiz kurulum yapmak gerekebilir.
