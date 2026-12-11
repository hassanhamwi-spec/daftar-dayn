# Daftar Dayn · دفتر دين

[English](README.md) · [العربية](README.ar.md) · [Français](README.fr.md) · [Español](README.es.md) · **Türkçe**

Bir dükkânın veya akaryakıt istasyonunun günlük borç ve ödemelerini tutmak için küçük, **ücretsiz, açık kaynaklı ve çevrimdışı çalışan bir Android uygulaması**. Sohbet benzeri bir ekrana kısa mesajlar yazarsınız («سامي 75000», «سداد سامي 20000»); uygulama defteri tutar, belirsiz veya riskli girişlerden önce onay ister ve günlük kapanış raporu üretir.

Bir akaryakıt istasyonu muhasebecisinin kâğıt defter yerine kullandığı kişisel bir araç olarak başladı. Yapay zekâ (Claude) yardımıyla geliştirildi. Başkaları denesin ve eklenmesini istediklerini söylesin diye paylaşılıyor.

> **Önemli: şimdilik arayüz ve komutlar yalnızca Arapçadır.** Türkçe veya İngilizce arayüz ileride olabilir; istiyorsanız söyleyin.

## Ne yapar
- Borç ve ödemeleri isme göre, Lübnan lirası olarak kaydeder (tutarlar tam sayıdır; dolar yalnızca gösterim içindir).
- Tahmin etmeden önce sorar: benzer isimler, büyük tutarlar, fazla ödeme, birleştirme, iptal ve gün kapanışı onay ister.
- Yalnızca ekleme yapılan günlük: hiçbir şey silinmez; düzeltmeler ters kayıttır.
- Metin dosyası olarak günlük kapanış raporu ve istasyonlar için yağ kasası ekstresi.
- **Çevrimdışı** çalışır, **hiçbir Android izni istemez**; veriler cihazınızda kalır.

## Dürüst olmak gerekirse
- Bu bir **günlük taslak/defter aracıdır, sertifikalı muhasebe yazılımı değildir** ve **hiçbir garanti vermez** (lisansa bakın). Önemli rakamları kendiniz kontrol edin.
- Her gün sıfırdan başlar; uygulamayı güncellemeden önce raporunuzu dışa aktarın.
- Android arayüzü yalnızca tek bir telefonda elle denendi; çekirdek mantığın ~1.470 otomatik kontrolü var.

## Derleme ve test
Gereksinimler: JDK 17, Gradle 8.14.x, Android SDK (API 35).

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```
`app/src/main/assets/station_config.txt` başlangıç döviz kurunu ve örnek bir yağ fiyat listesini içerir; **fiyatlar yazarın kendi kullanımından örneklerdir. Kullanmadan önce kendi fiyatlarınızla değiştirin.**

## Geri bildirim
Bir **Issue** (hata, fikir) açın veya **Discussion** başlatın. Yardımcı bir soru: *«Uygulamanın yapmasını istediğiniz ama yapmadığı şey nedir?»*

## Çeviriler
Diğer dillerdeki README dosyaları yapay zekâ yardımıyla yazıldı ve **ana dili konuşanlarca denetlenmedi**. Düzeltmeler çok değerlidir.

## Lisans ve atıf
[Apache License 2.0](LICENSE) ile lisanslıdır. Telif hakkı 2026 Hasan Hamwi (حسن الحموي). Bkz. [NOTICE](NOTICE).
Ad ve yazarın adı marka olarak lisanslanmaz; dahil edilen simge/resim genel yer tutuculardır.
