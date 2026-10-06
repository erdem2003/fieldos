// QR helper for the Compose web app (asset labels). Needs qrcode-generator (window.qrcode).
(function () {
  function make(text) {
    var qr = window.qrcode(0, "M");
    qr.addData(text);
    qr.make();
    return qr;
  }
  function esc(s) {
    return String(s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  window.fosQr = {
    // Rows of 1/0, one line per module row.
    modules: function (text) {
      if (!window.qrcode) return "";
      var qr = make(text), n = qr.getModuleCount(), rows = [];
      for (var r = 0; r < n; r++) {
        var row = "";
        for (var c = 0; c < n; c++) row += qr.isDark(r, c) ? "1" : "0";
        rows.push(row);
      }
      return rows.join("\n");
    },
    // Print sheet: 3 labels per row, each with QR, name and code.
    print: function (json) {
      if (!window.qrcode) return;
      var labels = JSON.parse(json);
      var cells = labels.map(function (l) {
        return '<div class="l">' + make(l.payload).createSvgTag({ cellSize: 4, margin: 2, scalable: true }) +
          '<b>' + esc(l.name) + '</b><span>' + esc(l.code) + '</span></div>';
      }).join("");
      var w = window.open("", "_blank");
      if (!w) return;
      w.document.write('<!doctype html><html><head><meta charset="utf-8"><title>FieldOS QR</title><style>' +
        'body{font-family:"IBM Plex Sans",Arial,sans-serif;margin:12mm}' +
        '.g{display:grid;grid-template-columns:repeat(3,1fr);gap:6mm}' +
        '.l{border:1px solid #ccc;border-radius:3mm;padding:4mm;text-align:center;break-inside:avoid}' +
        '.l svg{width:32mm;height:32mm;display:block;margin:0 auto 2mm}' +
        '.l b{display:block;font-size:11pt}.l span{font-family:monospace;font-size:10pt;color:#555}' +
        '</style></head><body><div class="g">' + cells + '</div></body></html>');
      w.document.close();
      w.focus();
      w.print();
    },
  };
})();
