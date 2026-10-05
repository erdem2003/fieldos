// Operations map for the FieldOS web panel: MapLibre GL JS + OpenFreeMap (OpenStreetMap data).
// Called from Kotlin/Wasm (shared/src/wasmJsMain/.../OpsMap.wasmJs.kt). Markers arrive as JSON:
// [{key, kind: "WorkOrder"|"Member", lat, lng, color, label, faded, popup}]
(function () {
  const STYLE = "https://tiles.openfreemap.org/styles/positron";
  const ISTANBUL = [29.03, 40.99];
  const state = new WeakMap();

  function init(el, onSelect, onOpen) {
    const s = { markers: new Map(), fitted: false, selected: "", onSelect, onOpen, popup: null, legend: null };
    state.set(el, s);
    // The element is attached by Compose right after creation; wait until it has a size.
    const start = () => {
      if (!el.isConnected || el.clientWidth === 0) return requestAnimationFrame(start);
      s.map = new maplibregl.Map({ container: el, style: STYLE, center: ISTANBUL, zoom: 11.5, attributionControl: { compact: true } });
      s.map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "bottom-right");
      s.map.on("click", (e) => { if (!e.originalEvent.fosMarker) { s.onSelect(""); } });
      new ResizeObserver(() => s.map && s.map.resize()).observe(el);
      if (s.pending) { setMarkers(el, s.pending); s.pending = null; }
      if (s.legendPending) { setLegend(el, s.legendPending); s.legendPending = null; }
    };
    start();
  }

  function markerElement(m) {
    const node = document.createElement("div");
    node.className = m.kind === "Member" ? "fos-mk fos-mk-member" : "fos-mk fos-mk-work";
    node.addEventListener("click", (e) => { e.stopPropagation(); e.fosMarker = true; });
    return node;
  }

  function paint(entry, m, selected) {
    const node = entry.marker.getElement();
    node.style.setProperty("--fos-color", m.color);
    node.classList.toggle("fos-faded", !!m.faded);
    node.classList.toggle("fos-selected", selected);
    if (m.kind === "Member") node.textContent = m.label;
    entry.data = m;
  }

  function setMarkers(el, json) {
    const s = state.get(el);
    if (!s) return;
    if (!s.map) { s.pending = json; return; }
    const list = JSON.parse(json);
    const seen = new Set();
    for (const m of list) {
      seen.add(m.key);
      let entry = s.markers.get(m.key);
      if (!entry) {
        const node = markerElement(m);
        const marker = new maplibregl.Marker({ element: node }).setLngLat([m.lng, m.lat]).addTo(s.map);
        entry = { marker };
        node.addEventListener("click", () => { s.onSelect(m.key); });
        s.markers.set(m.key, entry);
      } else {
        entry.marker.setLngLat([m.lng, m.lat]);
      }
      paint(entry, m, m.key === s.selected);
    }
    for (const [key, entry] of s.markers) {
      if (!seen.has(key)) { entry.marker.remove(); s.markers.delete(key); }
    }
    if (!s.fitted && list.length > 0) {
      const b = new maplibregl.LngLatBounds();
      list.forEach((m) => b.extend([m.lng, m.lat]));
      s.map.fitBounds(b, { padding: 80, maxZoom: 14, duration: 0 });
      s.fitted = true;
    }
    if (s.selected && s.popup) showPopup(s, s.selected, false);
  }

  function showPopup(s, key, fly) {
    const entry = s.markers.get(key);
    if (s.popup) { s.popup.remove(); s.popup = null; }
    if (!entry) return;
    const at = entry.marker.getLngLat();
    if (fly) s.map.flyTo({ center: at, zoom: Math.max(s.map.getZoom(), 14), duration: 600 });
    if (!entry.data.popup) return;
    s.popup = new maplibregl.Popup({ offset: 18, closeButton: true, maxWidth: "300px", className: "fos-popup" })
      .setLngLat(at).setHTML(entry.data.popup).addTo(s.map);
    s.popup.on("close", () => { if (s.selected === key) { s.selected = ""; s.onSelect(""); } });
    const button = s.popup.getElement().querySelector("[data-open]");
    if (button) button.addEventListener("click", () => s.onOpen(button.getAttribute("data-open")));
  }

  function select(el, key, fly) {
    const s = state.get(el);
    if (!s || !s.map) return;
    if (key === s.selected && !fly) return;
    s.selected = key;
    for (const [k, entry] of s.markers) entry.marker.getElement().classList.toggle("fos-selected", k === key);
    if (key) showPopup(s, key, fly);
    else if (s.popup) { const p = s.popup; s.popup = null; p.remove(); }
  }

  function setLegend(el, json) {
    const s = state.get(el);
    if (!s) return;
    if (!s.map) { s.legendPending = json; return; }
    if (!s.legend) { s.legend = document.createElement("div"); s.legend.className = "fos-legend"; el.appendChild(s.legend); }
    s.legend.innerHTML = "";
    for (const item of JSON.parse(json)) {
      const row = document.createElement("span");
      const dot = document.createElement("i");
      dot.style.background = item.color;
      if (item.square) dot.style.borderRadius = "3px";
      row.appendChild(dot);
      row.appendChild(document.createTextNode(item.label));
      s.legend.appendChild(row);
    }
  }

  function destroy(el) {
    const s = state.get(el);
    if (s && s.map) s.map.remove();
    state.delete(el);
  }

  window.fosMap = { init, setMarkers, select, setLegend, destroy };
})();
