# FieldOS — Özellik Listesi

> AI-Powered Field Operations Management Platform
> Durum: Product discovery tamamlandı, kapsam donduruldu (2026-10-04). Kod yazılmadı.

## Kararlar

| Konu | Karar |
|---|---|
| Frontend | Mobil: Kotlin Multiplatform + Compose Multiplatform (Android, iOS). Web paneli: React + TypeScript (2026-10-04 kullanıcı kararı; API tipleri `openapi.json`'dan üretilir, tasarım token'ları Figma'dan iki tarafa aktarılır). Compose Wasm web, React sürümü giriş + iş emirlerine ulaşınca kaldırılır |
| iOS | `iosMain` kodu yazılır; MVP Android + Web üzerinde test edilir, iOS build sonra (Mac / GitHub macOS runner) |
| Backend | Python + FastAPI, modüler monolith (domain sınırları net) |
| Veri | Firebase (Auth, Firestore, Storage, FCM, App Check, Crashlytics, Analytics) |
| LLM | OpenAI, AI servisinde sağlayıcı soyutlaması arkasında |
| Altyapı | Cloud Run (FastAPI) + Vercel/Firebase Hosting (Web) + Upstash Redis (pub/sub + Redis Streams kuyruk) + Qdrant Cloud free tier. Kubernetes yok. Event bus soyut, ileride RabbitMQ'ya geçilebilir |
| Harita | MapLibre + OpenStreetMap; navigasyon Google/Apple Maps deeplink |
| Dil | Türkçe + İngilizce, varsayılan Türkçe |
| Sektör | Genel ürün, yapılandırılabilir kontrol listesi şablonları ve ekipman kategorileri; demo verisi elektrik dağıtım |
| Ödeme | Sadece sandbox (Stripe test mode) |
| Maskot | Yok, sadece logo |
| Tasarım yönü | Concept 01 Premium Enterprise; Human-Centered'dan alınanlar: ekip kartları (Ara / Mesaj), "Senden bekleyenler", insan diliyle özet cümle, haritada ekip kartı |

## MVP

### F1. Kimlik, Organizasyon, RBAC
- Firebase Auth: e-posta/şifre ile giriş, kayıt, şifre sıfırlama
- Organizasyon oluşturma, e-posta/kod ile davet
- Roller: Super Admin, Company Admin, Operations Manager, Team Leader, Field Technician, Customer
- Yetki matrisi, custom claims (`organizationId`, `role`)
- Tenant isolation: Firestore Rules + FastAPI kontrolleri + testler

### F2. İş Emirleri
- 7 adımlı oluşturma sihirbazı: temel bilgi, konum, öncelik, ekip ataması, ekler, özet, oluştur
- State machine: `CREATED → ASSIGNED → ACCEPTED → ON_THE_WAY → IN_PROGRESS → PENDING_REVIEW → COMPLETED`, ayrıca `CANCELLED`, `REJECTED`, `BLOCKED`; geçersiz geçişler reddedilir
- Atama, kabul/ret, başlatma, tamamlama, yönetici onayı
- SLA bitiş zamanı ve SLA uyarıları
- Her geçişte audit log
- Liste, filtre, arama, pagination, detay, geçmiş, harita görünümü

### F3. İş Gücü
- Çalışan: ad, rol, uzmanlık, ekip, çalışma saatleri, müsaitlik, görev geçmişi
- Ekip: lider, üyeler, uzmanlıklar, bölge, aktif görev sayısı

### F4. Ekipman ve Araçlar
- Ekipman: ad, seri no, QR, kategori, konum, durum, garanti, bakım tarihi ve geçmişi
- QR üretimi (web), QR tarama (mobil) → ekipman detayı → iş emri oluştur
- Araçlar: liste, detay, ekibe atama, bakım tarihi (MVP'de canlı araç takibi yok)

### F5. Saha Uygulaması (mobil)
- Görevlerim, görev detayı, navigasyona yönlendirme
- Kontrol listesi / denetim, fotoğraf yükleme, kullanılan malzemeler
- Tamamlama formu

### F6. Harita
- Operasyon haritası: görevler, ekipler, teknisyenler, bölgeler, yakın görevler
- Privacy-first konum: kullanıcı izni, yalnızca vardiya içinde, şirket politikası, saklama süresi politikası

### F7. Bildirimler
- FCM push: görev atandı, değişti, yaklaşıyor, SLA riski, kritik arıza, yönetici mesajı
- Uygulama içi bildirim merkezi ve bildirim ayarları

### F8. Gerçek Zamanlı
- WebSocket + Redis Pub/Sub; web dashboard sayfa yenilemeden güncellenir

### F9. Asenkron Eventler
- `workorder.*`, `asset.registered`, `inspection.submitted`, `ai.analysis.completed`
- Redis Streams üzerinde idempotent consumer, retry, dead letter

### F10. Temel Offline
- SQLDelight: görevler, notlar, fotoğraflar, kontrol listesi, taslak rapor
- Sync queue, çakışma çözümü; kritik state'lerde sunucu otoritedir

### F11. AI
- İş emri özeti
- AI asistan: doğal dil soruları, FastAPI üzerindeki salt-okunur ve organizasyon kapsamlı tool'larla (LLM veritabanına doğrudan erişmez)

### F14. Super Admin Paneli
- Organizasyon listesi, askıya alma/aktifleştirme, plan, kullanım istatistikleri, sistem sağlığı (API/Firebase/Redis)

### F15. Müşteri Portalı
- Aynı Compose uygulamasında `customer` rolü; önce web, mobil aynı ekranları kullanır
- Arıza bildirimi, servis durumu, geçmiş işlemler, geri bildirim

### F16. Abonelik (sandbox)
- Stripe test mode ile plan seçimi ve ödeme akışı
- Plan limitleri backend'de uygulanır: kullanıcı, ekipman, AI kotası

### F18. Mesajlaşma (iki yönlü sohbet) — 2026-10-04 kullanıcı onayı
- Sohbet türleri: ekip sohbeti (ekip başına bir), iş emri sohbeti (iş emri başına bir), birebir (yönetici ↔ çalışan)
- İçerik: metin, fotoğraf, konum paylaşımı; sistem mesajları (durum değişiklikleri iş emri sohbetine otomatik düşer)
- Okundu bilgisi, yazıyor göstergesi yok (maliyet), okunmamış sayacı
- Bildirim: FCM push (sohbet sessize alınabilir); mobilde offline gönderim kuyruğu
- Erişim: yalnızca sohbet üyeleri + aynı organizasyon; müşteri sohbetlere erişemez
- Firestore: `organizations/{orgId}/threads/{threadId}/messages/{messageId}`; realtime listener yalnızca açık sohbette
- Saklama: varsayılan 12 ay, organizasyon ayarı
- Giriş noktaları: web dashboard ekip kartı "Mesaj", harita ekip kartı, iş emri detayı "Sohbet" sekmesi; mobilde üst çubukta mesaj ikonu ve görev detayında sohbet

### F17. Ayarlar
- Profil, bildirim, konum, offline sync, uygulama ayarları, rol yönetimi (web)

## Sonraki Sürümler
- AI öncelik önerisi, akıllı ekip önerisi
- Fotoğraftan arıza sınıflandırma (PyTorch / YOLO / OpenCV)
- AI servis raporu üretimi, önerilen aksiyonlar
- RAG: teknik doküman yükleme, Qdrant, kaynaklı cevap
- Gelişmiş raporlama / analitik, dışa aktarım
- Sesli not, video yükleme

## Ortak Gereksinimler
- Figma source of truth; 5 tasarım konsepti → seçim → design system
- Her ekranda default / loading / empty / error / success / disabled / offline durumları
- Erişilebilirlik, responsive web (desktop / laptop / tablet), dark mode hazırlığı
- Güvenlik: ID token doğrulama, rate limit, secure storage, secret'lar env üzerinden, dosya doğrulama, audit log
- Gözlemlenebilirlik: structured logging, request ID, Sentry, OpenTelemetry
- CI/CD: GitHub Actions
