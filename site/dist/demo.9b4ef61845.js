// Demo request form: validates, sends JSON to the FieldOS API, shows the result in place.
(function () {
  var form = document.getElementById("demo-form");
  if (!form) return;
  var msg = document.getElementById("demo-msg");
  var button = form.querySelector("button[type=submit]");

  function show(text, ok) {
    msg.textContent = text;
    msg.className = "msg " + (ok ? "ok" : "err");
  }

  form.addEventListener("submit", function (ev) {
    ev.preventDefault();
    var f = form.elements;
    var data = {
      name: f.name.value.trim(),
      company: f.company.value.trim(),
      email: f.email.value.trim(),
      phone: f.phone.value.trim(),
      team_size: f.team_size.value,
      sector: f.sector.value || "other",
      message: f.message.value.trim(),
      consent: f.consent.checked,
      website: f.website.value
    };
    if (!data.name || !data.company) return show("Lütfen adınızı ve şirketinizi yazın.", false);
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(data.email)) return show("Lütfen geçerli bir e-posta adresi yazın.", false);
    if (!data.team_size) return show("Lütfen saha ekibinizin büyüklüğünü seçin.", false);
    if (!data.consent) return show("Devam etmek için KVKK aydınlatma metnini onaylayın.", false);
    button.disabled = true;
    fetch("https://fieldos-api-567520241418.europe-west3.run.app/v1/public/demo-requests", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(data)
    }).then(function (r) {
      if (r.ok) {
        form.reset();
        show("Teşekkürler! Talebiniz bize ulaştı; bir iş günü içinde sizinle iletişime geçeceğiz.", true);
      } else if (r.status === 429) {
        show("Çok fazla deneme yapıldı. Lütfen biraz sonra tekrar deneyin.", false);
      } else {
        show("Bilgilerde bir sorun var; lütfen alanları kontrol edin.", false);
      }
    }).catch(function () {
      show("Bağlantı kurulamadı. Lütfen internet bağlantınızı kontrol edip tekrar deneyin.", false);
    }).then(function () {
      button.disabled = false;
    });
  });
})();
