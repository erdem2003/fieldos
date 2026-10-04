# FieldOS — Kullanıcı Akışları

Her akış: aktör, tetikleyici, adımlar, başarı durumu, kenar durumlar.

## J1. Şirket kurulumu (Company Admin)
Tetik: Yeni şirket FieldOS'a kaydolur.
1. Kayıt (ad, e-posta, şifre) → e-posta doğrulama
2. Organizasyon oluştur: şirket adı, sektör, saat dilimi, dil
3. Plan seç (sandbox ödeme, Stripe test mode) — Free plan ile atlanabilir
4. Kurulum kontrol listesi: ekip oluştur → çalışan davet et → ekipman ekle → ilk iş emri
Başarı: Dashboard boş durumda, kurulum adımları görünür.
Kenar: e-posta zaten kayıtlı; ödeme reddedildi (test kartı); plan limiti aşıldı.

## J2. Davet ile katılım (Teknisyen / Ekip lideri / Operasyon yöneticisi)
Tetik: Admin davet gönderir.
1. Davet e-postası / kod → uygulamayı aç
2. Şifre belirle → profil (ad, telefon, uzmanlıklar)
3. İzinler: bildirim, konum (yalnızca vardiya içinde), kamera
4. Rolüne göre ana ekran
Kenar: davetin süresi dolmuş; farklı e-postayla giriş; izin reddi (uygulama izinsiz de çalışır, kısıtlı).

## J3. Arıza → iş emri → atama (Operations Manager, web) — ana senaryo
Tetik: Çağrı merkezi / müşteri portalı / saha bildirimi.
1. Yeni İş Emri sihirbazı
   1. Temel bilgi: başlık, açıklama, kategori, ilgili ekipman (opsiyonel, QR/ara)
   2. Konum: haritadan seç / adres / ekipman konumu
   3. Öncelik: Kritik/Yüksek/Orta/Düşük, SLA bitişi otomatik
   4. Ekip ataması: uygun ekip listesi (uzaklık, uzmanlık, yük) — sonra AI önerisi
   5. Ekler: fotoğraf, doküman
   6. Özet: AI özeti, kontrol
   7. Oluştur → durum `ASSIGNED` (ekip seçildiyse) / `CREATED`
2. Teknisyene push bildirim; web dashboard canlı güncellenir
Kenar: ekip seçilmedi (atanmamış kuyruğa düşer); taslak kaydetme; SLA geçmiş tarih.

## J4. Saha görevi uçtan uca (Field Technician, mobil) — ana senaryo
1. Bildirim → Görev detayı (özet, konum, öncelik, SLA geri sayımı, ekipman)
2. Kabul et (`ACCEPTED`) / Reddet (sebep zorunlu → `REJECTED`, yönetici bilgilendirilir)
3. Yola çık (`ON_THE_WAY`) → harici navigasyon
4. Sahaya varış → İşe başla (`IN_PROGRESS`)
5. Ekipman QR okut → doğru ekipman doğrulanır
6. Kontrol listesi (şablondan), fotoğraf, not, kullanılan malzeme
7. Tamamla → `PENDING_REVIEW` (offline ise sync kuyruğuna)
8. Engel varsa → `BLOCKED` (sebep: malzeme yok, erişim yok, güvenlik)
Kenar: internet yok (tüm adımlar offline çalışır, durum geçişleri kuyruğa girer, sunucu reddederse kullanıcıya gösterilir); yanlış QR; fotoğraf yükleme yarıda kaldı.

## J5. İnceleme ve kapanış (Team Leader / Operations Manager)
1. "Onay bekleyen" listesi → iş emri detayı: kontrol listesi, fotoğraflar, notlar, zaman çizelgesi
2. Onayla → `COMPLETED` (müşteriye bildirim) / Geri gönder → `IN_PROGRESS` + yorum
Kenar: eksik zorunlu kontrol maddesi → onay butonu pasif.

## J6. Canlı operasyon takibi (Operations Manager, web)
1. Operasyon haritası: görevler (önceliğe göre işaret), ekipler, bölgeler
2. Filtre: durum, öncelik, ekip, SLA riski
3. İşarete tıkla → sağ detay paneli → yeniden ata / mesaj gönder
4. SLA riski uyarısı → hızlı yeniden atama
Kenar: teknisyen konum paylaşmıyor (son bilinen konum + zaman damgası, yoksa yalnızca görev konumu).

## J7. QR'dan ekipman (Technician)
QR tara → ekipman detayı (durum, garanti, bakım geçmişi, açık iş emirleri) → "Arıza bildir" → kısa iş emri formu (konum ve ekipman otomatik dolu) → `CREATED`, operasyona düşer.
Kenar: QR başka organizasyona ait → "Ekipman bulunamadı" (bilgi sızdırılmaz).

## J8. AI asistan (Operations Manager / Company Admin)
Soru ("Bugün en çok geciken görevler?") → asistan salt-okunur tool çağırır → cevap + tablo + ilgili kayıtlara linkler.
Kenar: yetki dışı veri (rol kapsamı dışında) → reddedilir; AI kotası doldu (plan limiti).

## J9. Müşteri portalı (Customer, web)
1. Müşteri hesabı (organizasyon tarafından davet veya portal kaydı)
2. Arıza bildir: konum, açıklama, fotoğraf → iş emri `CREATED` (kaynak: müşteri)
3. Durum takibi: zaman çizelgesi (teknik ayrıntı ve personel konumu gösterilmez)
4. Kapanınca geri bildirim (puan + yorum)

## J10. Super Admin
Organizasyon listesi → detay (plan, kullanım, kullanıcı sayısı) → askıya al / aktifleştir; sistem sağlığı ekranı.

## Rol × ana yetenek

| Yetenek | Super Admin | Company Admin | Ops Manager | Team Leader | Technician | Customer |
|---|---|---|---|---|---|---|
| Organizasyon yönetimi | tümü | kendi | — | — | — | — |
| Kullanıcı / rol | — | ✓ | görüntüle | ekibi görüntüle | — | — |
| İş emri oluştur | — | ✓ | ✓ | ✓ | QR'dan arıza | arıza bildirimi |
| Atama | — | ✓ | ✓ | kendi ekibi | — | — |
| Durum geçişi (saha) | — | — | — | ✓ | kendine atanan | — |
| Onay / kapanış | — | ✓ | ✓ | kendi ekibi | — | — |
| Harita | — | ✓ | ✓ | kendi ekibi | kendi görevleri | — |
| Ekipman / araç | — | ✓ | ✓ | görüntüle | görüntüle + QR | — |
| AI asistan | — | ✓ | ✓ | kendi ekibi kapsamı | görev özeti | — |
| Abonelik | tümü | ✓ | — | — | — | — |
