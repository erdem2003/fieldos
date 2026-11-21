"""Builds the FieldOS marketing site into site/dist (static HTML, no JavaScript framework).

    python site/build.py            (needs Pillow: use the backend virtualenv)

Pages, SEO tags (title, description, canonical, Open Graph), JSON-LD, sitemap.xml and robots.txt
are generated from content.py. Images become WebP with content-hashed names (cached for a year).
"""

from __future__ import annotations

import hashlib
import html
import json
import shutil
import sys
from datetime import date
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, str(Path(__file__).parent))
from content import FAQ, FEATURES, LEGAL, POSTS, SECTORS, SECURITY, STEPS  # noqa: E402

BASE = "https://fieldos-tr.web.app"
APP = "https://fieldos-saha.web.app"
# Google Search Console ownership (HTML tag method); shown on the home page only.
GOOGLE_VERIFICATION = "1X5v6hgYlk99a8MWDqu6wYbOfL4M13HIHnfa_cAo4NQ"
API = "https://fieldos-api-567520241418.europe-west3.run.app"
ROOT = Path(__file__).parent
SRC, OUT = ROOT / "src", ROOT / "dist"
FONTS = ROOT.parent / "client/shared/src/commonMain/composeResources/font"
TODAY = date.today().isoformat()

e = html.escape
assets: dict[str, str] = {}
sizes: dict[str, tuple[int, int]] = {}
pages: list[tuple[str, str]] = []  # (path, lastmod) for the sitemap


def hashed(name: str, data: bytes, folder: str = "") -> str:
    stem, ext = name.rsplit(".", 1)
    out = f"{folder}{stem}.{hashlib.sha256(data).hexdigest()[:10]}.{ext}"
    (OUT / out).parent.mkdir(parents=True, exist_ok=True)
    (OUT / out).write_bytes(data)
    return "/" + out


def prepare_assets() -> None:
    if OUT.exists():
        shutil.rmtree(OUT)
    (OUT / "fonts").mkdir(parents=True)
    for w in ("regular", "medium", "semibold"):
        shutil.copy(FONTS / f"ibm_plex_sans_{w}.ttf", OUT / "fonts" / f"ibm-plex-sans-{w}.ttf")
    assets["css"] = hashed("style.css", (SRC / "style.css").read_bytes())
    assets["js"] = hashed("demo.js", (SRC / "demo.js").read_bytes().replace(b"__API__", API.encode()))
    for png in sorted((SRC / "img").glob("*.png")):
        im = Image.open(png).convert("RGB")
        if im.width > 1600:
            im = im.resize((1600, round(im.height * 1600 / im.width)), Image.LANCZOS)
        from io import BytesIO

        buf = BytesIO()
        im.save(buf, "WEBP", quality=82, method=6)
        assets[png.stem] = hashed(f"{png.stem}.webp", buf.getvalue(), "img/")
        sizes[png.stem] = im.size
    assets["og"] = hashed("og.png", og_image(), "img/")
    (OUT / "favicon.svg").write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32"><rect width="32" height="32" rx="7" fill="#1d3b5c"/>'
        '<text x="16" y="22.5" text-anchor="middle" font-family="Arial,Helvetica,sans-serif" font-size="18" font-weight="700" fill="#fff">F</text></svg>',
        encoding="utf-8",
    )


def og_image() -> bytes:
    from io import BytesIO

    W, H = 1200, 630
    im = Image.new("RGB", (W, H), "#1d3b5c")
    d = ImageDraw.Draw(im)
    bold = ImageFont.truetype(str(FONTS / "ibm_plex_sans_semibold.ttf"), 64)
    small = ImageFont.truetype(str(FONTS / "ibm_plex_sans_regular.ttf"), 30)
    logo = ImageFont.truetype(str(FONTS / "ibm_plex_sans_semibold.ttf"), 36)
    d.rounded_rectangle((72, 72, 124, 124), 12, fill="#ffffff")
    d.text((98, 98), "F", font=logo, fill="#1d3b5c", anchor="mm")
    d.text((142, 98), "FieldOS", font=logo, fill="#ffffff", anchor="lm")
    y = 220
    for line in ("Sahadaki her işi", "tek ekrandan yönetin"):
        d.text((72, y), line, font=bold, fill="#ffffff")
        y += 80
    d.text((72, y + 24), "İş emirleri · SLA · Canlı harita · Depo · Raporlar", font=small, fill="#c9d6e6")
    shot = Image.open(SRC / "img" / "web-dashboard.png").convert("RGB")
    shot = shot.resize((620, round(shot.height * 620 / shot.width)))
    im.paste(shot.crop((0, 0, 620, 420)), (760, 200))
    buf = BytesIO()
    im.save(buf, "PNG", optimize=True)
    return buf.getvalue()


ICONS = {
    "list": '<path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"/>',
    "map": '<path d="M9 4 3 6v14l6-2 6 2 6-2V4l-6 2-6-2z"/><path d="M9 4v14M15 6v14"/>',
    "scan": '<path d="M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3M7 12h10"/>',
    "box": '<path d="m21 8-9-5-9 5 9 5 9-5z"/><path d="M3 8v8l9 5 9-5V8M12 13v8"/>',
    "chart": '<path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/>',
    "users": '<circle cx="9" cy="8" r="4"/><path d="M2 21a7 7 0 0 1 14 0M16 4a4 4 0 0 1 0 8M22 21a7 7 0 0 0-5-6.7"/>',
    "arrow": '<path d="M5 12h14M13 6l6 6-6 6"/>',
    "menu": '<path d="M3 6h18M3 12h18M3 18h18"/>',
}


def icon(name: str) -> str:
    return (
        '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" '
        f'stroke-linejoin="round" aria-hidden="true">{ICONS[name]}</svg>'
    )


def img(key: str, alt: str, cls: str = "", eager: bool = False) -> str:
    w, h = sizes[key]
    load = 'fetchpriority="high"' if eager else 'loading="lazy" decoding="async"'
    return f'<img src="{assets[key]}" width="{w}" height="{h}" alt="{e(alt)}" {load}{f" class={cls!r}" if cls else ""}>'


def ld(obj) -> str:
    return f'<script type="application/ld+json">{json.dumps(obj, ensure_ascii=False)}</script>'


ORG = {
    "@context": "https://schema.org",
    "@type": "Organization",
    "name": "FieldOS",
    "url": BASE,
    "logo": BASE + "/favicon.svg",
}
APP_LD = {
    "@context": "https://schema.org",
    "@type": "SoftwareApplication",
    "name": "FieldOS",
    "applicationCategory": "BusinessApplication",
    "operatingSystem": "Web, Android, iOS",
    "description": "Saha operasyon yönetimi: iş emirleri, SLA takibi, canlı harita, depo ve araç stoğu, raporlar.",
    "url": BASE,
    "inLanguage": "tr",
}


def crumbs_ld(items: list[tuple[str, str]]) -> dict:
    return {
        "@context": "https://schema.org",
        "@type": "BreadcrumbList",
        "itemListElement": [
            {"@type": "ListItem", "position": i + 1, "name": n, "item": BASE + p} for i, (n, p) in enumerate(items)
        ],
    }


def faq_ld(faqs) -> dict:
    return {
        "@context": "https://schema.org",
        "@type": "FAQPage",
        "mainEntity": [
            {"@type": "Question", "name": q, "acceptedAnswer": {"@type": "Answer", "text": a}} for q, a in faqs
        ],
    }


NAV = [("Özellikler", "/ozellikler"), ("Sektörler", "/sektorler"), ("Blog", "/blog"), ("SSS", "/sss")]


def layout(path: str, title: str, description: str, body: str, *, extra_ld=(), image: str | None = None, active: str = "") -> None:
    canonical = BASE + (path if path != "/" else "/")
    og = BASE + (image or assets["og"])
    full_title = title if "FieldOS" in title else f"{title} | FieldOS"
    verify = f'<meta name="google-site-verification" content="{GOOGLE_VERIFICATION}">' if path == "/" else ""
    menu = "".join(
        f'<a href="{href}"{" aria-current=page" if active == href else ""}>{label}</a>' for label, href in NAV
    )
    mobile = "".join(f'<a href="{href}">{label}</a>' for label, href in NAV) + f'<a href="{APP}">Giriş yap</a>'
    page = f"""<!doctype html>
<html lang="tr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{e(full_title)}</title>
<meta name="description" content="{e(description)}">
<link rel="canonical" href="{canonical}">
<meta name="robots" content="index, follow, max-image-preview:large">
<meta property="og:type" content="website">
<meta property="og:locale" content="tr_TR">
<meta property="og:site_name" content="FieldOS">
<meta property="og:title" content="{e(full_title)}">
<meta property="og:description" content="{e(description)}">
<meta property="og:url" content="{canonical}">
<meta property="og:image" content="{og}">
<meta name="twitter:card" content="summary_large_image">
<meta name="theme-color" content="#1d3b5c">
{verify}<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="preload" href="/fonts/ibm-plex-sans-semibold.ttf" as="font" type="font/ttf" crossorigin>
<link rel="stylesheet" href="{assets["css"]}">
{ld(ORG)}{"".join(ld(x) for x in extra_ld)}
</head>
<body>
<a class="skip" href="#icerik">İçeriğe geç</a>
<header class="top"><div class="wrap">
<a class="logo" href="/" aria-label="FieldOS ana sayfa"><i>F</i>FieldOS</a>
<nav class="menu" aria-label="Ana menü">{menu}</nav>
<div class="actions"><a class="btn btn-secondary btn-sm" href="{APP}">Giriş yap</a><a class="btn btn-primary btn-sm" href="/demo">Demo isteyin</a></div>
<details class="burger"><summary aria-label="Menüyü aç">{icon("menu")}</summary><nav aria-label="Mobil menü">{mobile}</nav></details>
</div></header>
<main id="icerik">
{body}
</main>
<footer><div class="wrap">
<div><a class="logo" href="/"><i>F</i>FieldOS</a><p style="margin-top:12px;color:var(--text-2)">Saha operasyonlarınız tek ekranda.</p><small>© {date.today().year} FieldOS</small></div>
<div><h4>Ürün</h4><ul>{"".join(f'<li><a href="/ozellikler/{f["slug"]}">{f["name"]}</a></li>' for f in FEATURES)}</ul></div>
<div><h4>Sektörler</h4><ul>{"".join(f'<li><a href="/sektorler/{s["slug"]}">{s["name"]}</a></li>' for s in SECTORS)}</ul></div>
<div><h4>Şirket</h4><ul><li><a href="/blog">Blog</a></li><li><a href="/sss">SSS</a></li><li><a href="/demo">Demo isteyin</a></li><li><a href="{APP}">Giriş yap</a></li></ul></div>
<div><h4>Yasal</h4><ul><li><a href="/kvkk">KVKK aydınlatma metni</a></li><li><a href="/gizlilik">Gizlilik</a></li><li><a href="/cerez">Çerez politikası</a></li></ul></div>
</div></footer>
</body>
</html>
"""
    target = OUT / ("index.html" if path == "/" else path.strip("/") + ".html")
    if path == "/404":
        target = OUT / "404.html"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(page, encoding="utf-8")
    if path != "/404":
        pages.append((path, TODAY))


def cta() -> str:
    return f"""<section class="dark cta"><div class="wrap">
<h2>Ekibinizi 30 dakikada sahaya çıkarın</h2>
<p>Size özel bir demo hazırlayalım: kendi iş akışınız, kendi ekibiniz.</p>
<a class="btn btn-light" href="/demo">{icon("arrow")}Demo isteyin</a>
</div></section>"""


def faq_block(faqs, open_first=True) -> str:
    items = "".join(
        f'<details{" open" if open_first and i == 0 else ""}><summary>{e(q)}</summary><p>{e(a)}</p></details>'
        for i, (q, a) in enumerate(faqs)
    )
    return f'<div class="faq">{items}</div>'


def feature_cards() -> str:
    return "".join(
        f'<a class="card" href="/ozellikler/{f["slug"]}" style="color:inherit;text-decoration:none">'
        f'<span class="ico">{icon(f["icon"])}</span><h3>{f["name"]}</h3><p>{f["card"]}</p><span class="more">Detaylar</span></a>'
        for f in FEATURES
    )


def sector_cards() -> str:
    return "".join(
        f'<a class="card" href="/sektorler/{s["slug"]}" style="color:inherit;text-decoration:none"><h3>{s["name"]}</h3><p>{s["card"]}</p>'
        f'<div class="tags">{"".join(f"<span class=tag>{t}</span>" for t in s["tags"])}</div><span class="more">Sektör sayfası</span></a>'
        for s in SECTORS
    )


# ---- pages -------------------------------------------------------------------------------------------


def home() -> None:
    body = f"""<section class="hero"><div class="wrap">
<div><span class="badge">Saha operasyon yönetimi</span>
<h1>Sahadaki her işi tek ekrandan yönetin</h1>
<p class="lead">İş emirleri, SLA takibi, ekiplerin canlı konumu, depo ve araç stoğu, onaylar ve raporlar tek bir platformda. Web, Android ve iOS’ta aynı anda.</p>
<div class="ctas"><a class="btn btn-primary" href="/demo">{icon("arrow")}Ücretsiz demo isteyin</a><a class="btn btn-secondary" href="/ozellikler">Özellikleri inceleyin</a></div>
<ul class="ticks"><li>Kurulum gerektirmez</li><li>KVKK’ya uygun</li><li>Türkçe destek</li></ul></div>
<div class="shot">{img("web-dashboard", "FieldOS yönetim paneli: ekipler, SLA riski ve karar bekleyen işler", eager=True)}</div>
</div></section>
<section class="alt"><div class="wrap">
<div class="head"><span class="eyebrow">Özellikler</span><h2>Saha operasyonunun tamamı, birbirine bağlı</h2>
<p>Talep geldiği andan iş kapandığı ana kadar her adım tek yerde: kim, nerede, ne zaman, hangi malzemeyle.</p></div>
<div class="grid g3">{feature_cards()}</div></div></section>
<section><div class="wrap">
<div class="head"><span class="eyebrow">Nasıl çalışır</span><h2>Arızadan kapanışa dört adım</h2></div>
<div class="grid g4">{"".join(f'<div class="step"><b>{i + 1}</b><h3>{t}</h3><p>{d}</p></div>' for i, (t, d) in enumerate(STEPS))}</div>
</div></section>
<section class="dark"><div class="wrap split">
<div><span class="eyebrow">Saha uygulaması</span><h2>Teknisyenin cebindeki ofis</h2>
<p class="lead" style="color:#dfe7f1">Günün işleri, yol tarifi, kontrol listesi, fotoğraf, malzeme ve ekip sohbeti tek uygulamada. Bağlantı kopsa da çalışır, geri gelince kendiliğinden eşitlenir.</p>
<ul class="checks"><li>Android ve iOS, aynı anda</li><li>QR ile ekipman tanıma ve arıza bildirimi</li><li>Aracındaki stoğu görür, malzeme ister</li></ul>
<div class="ctas"><a class="btn btn-light" href="/ozellikler/saha-uygulamasi">Saha uygulamasını inceleyin</a></div></div>
<div class="phones"><div class="phone">{img("mobile-today", "Saha uygulaması: bugünün işleri")}</div><div class="phone">{img("mobile-complete-job", "Saha uygulaması: işi kontrol listesi, fotoğraf ve malzemeyle tamamlama")}</div></div>
</div></section>
<section class="alt"><div class="wrap">
<div class="head"><span class="eyebrow">Sektörler</span><h2>Sahada iş yapan her ekip için</h2></div>
<div class="grid g4">{sector_cards()}</div></div></section>
<section><div class="wrap split">
<div><span class="eyebrow">Güvenlik ve KVKK</span><h2>Verileriniz sizin, erişim sizin kontrolünüzde</h2>
<p class="lead">Her şirketin verisi ayrı tutulur. Kişisel veriler rol bazlı yetkiyle görünür, hassas alanlar şifrelenir, her erişim kayıt altına alınır.</p></div>
<div class="grid g2">{"".join(f'<div class="card"><h3>{t}</h3><p>{d}</p></div>' for t, d in SECURITY)}</div>
</div></section>
<section class="alt"><div class="wrap">
<div class="head"><span class="eyebrow">SSS</span><h2>Sık sorulan sorular</h2></div>
{faq_block(FAQ[:5])}
<p style="text-align:center;margin-top:24px"><a href="/sss">Tüm soruları görün →</a></p>
</div></section>
{cta()}"""
    layout("/", "FieldOS · Saha operasyon yönetim yazılımı", "İş emirleri, SLA takibi, saha ekiplerinin canlı konumu, depo ve araç stoğu, raporlar ve yapay zekâ asistanı tek platformda. Web, Android ve iOS. Ücretsiz demo isteyin.", body,
           extra_ld=[APP_LD, faq_ld(FAQ[:5]), {"@context": "https://schema.org", "@type": "WebSite", "name": "FieldOS", "url": BASE, "inLanguage": "tr"}])


def features_index() -> None:
    body = f"""<section><div class="wrap">
<div class="head"><span class="eyebrow">Özellikler</span><h1>Saha operasyonu için gereken her şey</h1>
<p>İş emrinden stoğa, haritadan rapora: modüller birbirine bağlı çalışır, veriyi tekrar girmezsiniz.</p></div>
<div class="grid g3">{feature_cards()}</div></div></section>{cta()}"""
    layout("/ozellikler", "Özellikler", "FieldOS özellikleri: iş emirleri ve SLA, saha uygulaması, canlı harita, depo ve araç stoğu, raporlar ve yapay zekâ, müşteri portalı.", body,
           extra_ld=[crumbs_ld([("Ana sayfa", "/"), ("Özellikler", "/ozellikler")])], active="/ozellikler")


def feature(f) -> None:
    hero_img = f'<div class="phone" style="max-width:320px;margin:0 auto">{img(f["image"], f["name"], eager=True)}</div>' if f.get("phone") else f'<div class="shot">{img(f["image"], f["name"], eager=True)}</div>'
    rows = ""
    for i, (title, text, image, bullets) in enumerate(f["sections"]):
        pic = f'<div class="phone" style="max-width:300px;margin:0 auto">{img(image, title)}</div>' if image.startswith("mobile") or image == "customer-portal" else f'<div class="shot">{img(image, title)}</div>'
        rows += f"""<section{' class="alt"' if i % 2 else ""}><div class="wrap split{" flip" if i % 2 else ""}">
<div><span class="eyebrow">{i + 1:02d}</span><h2>{title}</h2><p class="lead">{text}</p><ul class="checks">{"".join(f"<li>{b}</li>" for b in bullets)}</ul></div>
{pic}</div></section>"""
    path = f"/ozellikler/{f['slug']}"
    body = f"""<section class="hero"><div class="wrap">
<div><nav class="crumbs" aria-label="Sayfa yolu"><a href="/">Ana sayfa</a> / <a href="/ozellikler">Özellikler</a> / {f["name"]}</nav>
<h1>{f["h1"]}</h1><p class="lead">{f["lead"]}</p>
<div class="ctas"><a class="btn btn-primary" href="/demo">{icon("arrow")}Demo isteyin</a><a class="btn btn-secondary" href="/ozellikler">Tüm özellikler</a></div></div>
{hero_img}</div></section>
<section class="alt" style="padding:56px 0"><div class="wrap grid g3">{"".join(f'<div class="step"><span class="kpi">{k}</span><h3>{t}</h3><p>{d}</p></div>' for k, t, d in f["benefits"])}</div></section>
{rows}
<section{' class="alt"' if len(f["sections"]) % 2 == 0 else ""}><div class="wrap"><div class="head"><h2>{f["name"]}: sık sorulanlar</h2></div>{faq_block(f["faqs"])}</div></section>
{cta()}"""
    layout(path, f["title"], f["description"], body, image=assets[f["image"]],
           extra_ld=[APP_LD, faq_ld(f["faqs"]), crumbs_ld([("Ana sayfa", "/"), ("Özellikler", "/ozellikler"), (f["name"], path)])], active="/ozellikler")


def sectors_index() -> None:
    body = f"""<section><div class="wrap">
<div class="head"><span class="eyebrow">Sektörler</span><h1>Sahada iş yapan her ekip için</h1>
<p>Elektrik, su, bakım-onarım ve telekom ekiplerinin günlük işine göre kurgulanmış akışlar.</p></div>
<div class="grid g2">{sector_cards()}</div></div></section>{cta()}"""
    layout("/sektorler", "Sektörler", "Elektrik dağıtım, su ve altyapı, bakım-onarım ve telekom ekipleri için saha operasyon yönetimi.", body,
           extra_ld=[crumbs_ld([("Ana sayfa", "/"), ("Sektörler", "/sektorler")])], active="/sektorler")


def sector(s) -> None:
    by = {f["slug"]: f for f in FEATURES}
    path = f"/sektorler/{s['slug']}"
    uses = "".join(
        f'<a class="card" href="/ozellikler/{by[u]["slug"]}" style="color:inherit;text-decoration:none"><span class="ico">{icon(by[u]["icon"])}</span><h3>{by[u]["name"]}</h3><p>{by[u]["card"]}</p><span class="more">Detaylar</span></a>'
        for u in s["uses"]
    )
    body = f"""<section class="hero"><div class="wrap">
<div><nav class="crumbs" aria-label="Sayfa yolu"><a href="/">Ana sayfa</a> / <a href="/sektorler">Sektörler</a> / {s["name"]}</nav>
<h1>{s["h1"]}</h1><p class="lead">{s["lead"]}</p>
<div class="ctas"><a class="btn btn-primary" href="/demo">{icon("arrow")}Demo isteyin</a></div></div>
<div class="shot">{img(s["image"], s["name"], eager=True)}</div></div></section>
<section class="alt"><div class="wrap split">
<div><span class="eyebrow">Tanıdık geldi mi?</span><h2>{s["name"]} ekiplerinin sık yaşadığı sorunlar</h2></div>
<ul class="checks" style="margin:0">{"".join(f"<li>{p}</li>" for p in s["pains"])}</ul></div></section>
<section><div class="wrap"><div class="head"><h2>FieldOS bunu nasıl çözer</h2></div><div class="grid g2">{uses}</div></div></section>
{cta()}"""
    layout(path, s["title"], s["description"], body, image=assets[s["image"]],
           extra_ld=[APP_LD, crumbs_ld([("Ana sayfa", "/"), ("Sektörler", "/sektorler"), (s["name"], path)])], active="/sektorler")


def faq_page() -> None:
    body = f"""<section><div class="wrap">
<div class="head"><span class="eyebrow">SSS</span><h1>Sık sorulan sorular</h1><p>Aradığınız cevap yoksa demo formundan bize yazın.</p></div>
{faq_block(FAQ, open_first=False)}</div></section>{cta()}"""
    layout("/sss", "Sık sorulan sorular", "FieldOS hakkında sık sorulan sorular: kurulum, kullanıcı sayısı, çevrimdışı çalışma, veri aktarımı, KVKK ve güvenlik.", body,
           extra_ld=[faq_ld(FAQ), crumbs_ld([("Ana sayfa", "/"), ("SSS", "/sss")])], active="/sss")


def demo_page() -> None:
    opts = lambda pairs: "".join(f'<option value="{v}">{t}</option>' for v, t in pairs)  # noqa: E731
    body = f"""<section><div class="wrap split" style="align-items:start">
<div><span class="eyebrow">Demo</span><h1>Size özel bir demo hazırlayalım</h1>
<p class="lead">Formu doldurun, bir iş günü içinde sizi arayalım. 30 dakikalık görüşmede kendi iş akışınızı FieldOS üzerinde birlikte kuralım.</p>
<ul class="checks"><li>Kendi verinizle deneme ortamı</li><li>Saha ekibi için kurulum desteği</li><li>Kredi kartı gerekmez</li></ul></div>
<form class="form" id="demo-form" method="post" novalidate>
<h2 style="font-size:1.4rem">Demo talebi</h2>
<div class="row2"><label>Ad soyad<input name="name" autocomplete="name" required maxlength="80"></label>
<label>Şirket<input name="company" autocomplete="organization" required maxlength="120"></label></div>
<div class="row2"><label>İş e-postası<input name="email" type="email" autocomplete="email" required maxlength="120" placeholder="ornek@sirket.com.tr"></label>
<label>Telefon<input name="phone" type="tel" autocomplete="tel" maxlength="20" placeholder="05xx xxx xx xx"></label></div>
<div class="row2"><label>Saha ekibi büyüklüğü<select name="team_size" required><option value="">Seçin</option>{opts([("1-10", "1–10 kişi"), ("11-50", "11–50 kişi"), ("51-200", "51–200 kişi"), ("200+", "200+ kişi")])}</select></label>
<label>Sektör<select name="sector"><option value="">Seçin</option>{opts([("electricity", "Elektrik dağıtım"), ("water", "Su ve altyapı"), ("maintenance", "Bakım ve onarım"), ("telecom", "Telekom"), ("other", "Diğer")])}</select></label></div>
<label>Mesajınız (isteğe bağlı)<textarea name="message" maxlength="1000" placeholder="Şu an nasıl çalışıyorsunuz, neyi iyileştirmek istiyorsunuz?"></textarea></label>
<div class="hp" aria-hidden="true"><label>Web sitesi<input name="website" tabindex="-1" autocomplete="off"></label></div>
<label class="consent"><input type="checkbox" name="consent" required><span><a href="/kvkk">KVKK aydınlatma metnini</a> okudum, iletişim için verilerimin işlenmesini kabul ediyorum.</span></label>
<div class="msg" id="demo-msg" role="status" aria-live="polite"></div>
<button class="btn btn-primary" type="submit" style="justify-content:center">Demo talebini gönder</button>
<p class="note">Bilgileriniz yalnızca sizinle iletişim için kullanılır.</p>
</form></div></section>
<script src="{assets["js"]}" defer></script>"""
    layout("/demo", "Demo isteyin", "FieldOS için ücretsiz demo isteyin: 30 dakikalık görüşmede kendi saha iş akışınızı birlikte kuralım.", body,
           extra_ld=[crumbs_ld([("Ana sayfa", "/"), ("Demo", "/demo")])])


def blog() -> None:
    cards = "".join(
        f'<a class="card post-card" href="/blog/{p["slug"]}" style="color:inherit;text-decoration:none"><div class="cover">{img(p["image"], p["title"])}</div>'
        f'<div class="body"><span class="tag">{p["tag"]}</span><h3>{p["title"]}</h3><p>{p["excerpt"]}</p>'
        f'<span class="meta">{p["minutes"]} dk okuma · {tr_date(p["date"])}</span></div></a>'
        for p in POSTS
    )
    body = f"""<section><div class="wrap">
<div class="head"><span class="eyebrow">Blog</span><h1>Saha operasyonları üzerine</h1><p>SLA yönetimi, ekip planlama, stok ve dijital dönüşüm hakkında pratik yazılar.</p></div>
<div class="grid g3">{cards}</div></div></section>{cta()}"""
    layout("/blog", "Blog", "Saha operasyonları, SLA yönetimi, ekip planlama, depo ve araç stoğu ve dijital dönüşüm üzerine pratik yazılar.", body,
           extra_ld=[crumbs_ld([("Ana sayfa", "/"), ("Blog", "/blog")])], active="/blog")
    for p in POSTS:
        path = f"/blog/{p['slug']}"
        content = "".join(f"<h2>{t}</h2>" if k == "h2" else f"<p>{t}</p>" for k, t in p["body"])
        body = f"""<section><div class="wrap"><article class="prose">
<nav class="crumbs" aria-label="Sayfa yolu"><a href="/">Ana sayfa</a> / <a href="/blog">Blog</a></nav>
<span class="tag">{p["tag"]}</span>
<h1 style="margin:14px 0 10px">{p["title"]}</h1>
<p class="meta">{tr_date(p["date"])} · {p["minutes"]} dk okuma</p>
<div class="shot" style="margin:28px 0 32px">{img(p["image"], p["title"], eager=True)}</div>
{content}
<p><a class="btn btn-primary" href="/demo">{icon("arrow")}FieldOS’u deneyin</a></p>
</article></div></section>"""
        posting = {
            "@context": "https://schema.org",
            "@type": "BlogPosting",
            "headline": p["title"],
            "description": p["description"],
            "datePublished": p["date"],
            "dateModified": p["date"],
            "inLanguage": "tr",
            "image": BASE + assets[p["image"]],
            "author": {"@type": "Organization", "name": "FieldOS"},
            "publisher": {"@type": "Organization", "name": "FieldOS", "logo": {"@type": "ImageObject", "url": BASE + "/favicon.svg"}},
            "mainEntityOfPage": BASE + path,
        }
        layout(path, p["title"], p["description"], body, image=assets[p["image"]],
               extra_ld=[posting, crumbs_ld([("Ana sayfa", "/"), ("Blog", "/blog"), (p["title"], path)])], active="/blog")


MONTHS = ["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"]


def tr_date(iso: str) -> str:
    y, m, d = iso.split("-")
    return f"{int(d)} {MONTHS[int(m) - 1]} {y}"


def legal() -> None:
    for slug, (title, desc, parts) in LEGAL.items():
        content = "".join(f"<h2>{h}</h2><p>{t}</p>" for h, t in parts)
        body = f"""<section><div class="wrap"><article class="prose legal"><h1>{title}</h1>
<p class="meta">Son güncelleme: {tr_date(TODAY)}</p>{content}</article></div></section>"""
        layout(f"/{slug}", title, desc, body)


def not_found() -> None:
    body = """<section><div class="wrap" style="text-align:center;padding:40px 0">
<h1>Aradığınız sayfa bulunamadı</h1><p class="lead">Adres değişmiş ya da sayfa kaldırılmış olabilir.</p>
<div class="ctas" style="justify-content:center"><a class="btn btn-primary" href="/">Ana sayfaya dön</a><a class="btn btn-secondary" href="/ozellikler">Özellikler</a></div>
</div></section>"""
    layout("/404", "Sayfa bulunamadı", "Aradığınız sayfa bulunamadı.", body)
    html_404 = (OUT / "404.html").read_text(encoding="utf-8").replace('<meta name="robots" content="index, follow, max-image-preview:large">', '<meta name="robots" content="noindex">')
    (OUT / "404.html").write_text(html_404, encoding="utf-8")


def sitemap() -> None:
    urls = "".join(
        f"<url><loc>{BASE}{p if p != '/' else '/'}</loc><lastmod>{m}</lastmod></url>" for p, m in pages
    )
    (OUT / "sitemap.xml").write_text(
        f'<?xml version="1.0" encoding="UTF-8"?><urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">{urls}</urlset>',
        encoding="utf-8",
    )
    (OUT / "robots.txt").write_text(f"User-agent: *\nAllow: /\n\nSitemap: {BASE}/sitemap.xml\n", encoding="utf-8")


def main() -> None:
    prepare_assets()
    home()
    features_index()
    for f in FEATURES:
        feature(f)
    sectors_index()
    for s in SECTORS:
        sector(s)
    faq_page()
    demo_page()
    blog()
    legal()
    not_found()
    sitemap()
    print(f"{len(pages)} pages -> {OUT}")


if __name__ == "__main__":
    main()
