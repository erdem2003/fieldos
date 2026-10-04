# FieldOS — Information Architecture

## Mobil (Technician, Team Leader) — alt navigasyon, 4 sekme + tarama

```
Splash → Onboarding (3) → Giriş / Davet kodu → İzinler
│
├── Bugün            görev özeti, sıradaki görev kartı, SLA riski, offline/sync durumu
├── Görevler         liste (Atanan / Devam eden / Tamamlanan), filtre, arama
│     └── Görev detayı
│           ├── Özet · Konum · Ekipman · Ekler · Zaman çizelgesi
│           ├── Aksiyon çubuğu (durum makinesine göre tek birincil buton)
│           ├── Kontrol listesi
│           ├── Fotoğraf / not / malzeme
│           └── Tamamlama
├── [ QR tara ]      ortadaki birincil aksiyon → Ekipman detayı → Arıza bildir
├── Harita           kendi görevleri; Team Leader: ekibi
└── Profil           bildirimler, konum ayarları, offline sync, dil, çıkış
     (Bildirimler: üst çubuktaki zil ikonu)
```

Team Leader ek: Görevler içinde "Onay bekleyen" sekmesi, Bugün'de ekip özeti.

## Web (Admin, Ops Manager, Team Leader) — sol sidebar

```
Operasyon
  ├── Dashboard            KPI şeridi, SLA riskindeki işler, ekip yükü, canlı akış
  ├── Operasyon Haritası   harita + filtre + sağ detay paneli
  ├── İş Emirleri          tablo (kaydedilmiş görünümler), detay (sağ panel / tam sayfa), Yeni (sihirbaz)
  └── Onay Bekleyenler
Kaynaklar
  ├── Ekipler
  ├── Çalışanlar
  ├── Ekipman              liste, detay, QR yazdır
  └── Araçlar
Zeka
  ├── AI Asistan
  └── Raporlar             (MVP: temel KPI'lar)
Yönetim (Company Admin)
  ├── Roller ve Yetkiler
  ├── Kontrol Listesi Şablonları
  ├── Abonelik
  └── Şirket Ayarları
Üst çubuk: global arama (⌘K), bildirimler, organizasyon adı, profil
```

## Web — Müşteri portalı (ayrı, sade kabuk)
Ana sayfa (açık talepler) · Arıza bildir · Talep detayı (zaman çizelgesi) · Geçmiş · Profil

## Web — Super Admin (ayrı kabuk)
Organizasyonlar · Organizasyon detayı · Planlar · Sistem sağlığı

## Responsive davranış
| Genişlik | Kabuk |
|---|---|
| ≥ 1280 | Sidebar + içerik + sağ detay paneli |
| 840–1279 | Daraltılmış sidebar (ikon) + içerik; detay panel overlay |
| < 840 | Alt navigasyon (mobil IA) |

## Ortak kavramlar
- Durum rozeti: iş emri state machine'deki her durum için tek renk/ikon eşlemesi
- Öncelik: Kritik / Yüksek / Orta / Düşük (renk + ikon + metin; yalnız renge dayanmaz)
- SLA: kalan süre; %75 geçince uyarı, aşılınca ihlal
- Boş / yükleniyor / hata / offline durumları her liste ve detay ekranında
