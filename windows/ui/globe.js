"use strict";

// Real-world Natural Earth 110m 3D orthographic vector globe:
// - 176 exact country polygons with true spherical horizon clipping
// - Grey minimalist globe with zero country labels when idle
// - Highlights ONLY the connected country polygon in blue + shows ONLY its name
// - Simple server beacon dot (no traffic arc)
// - Continues smoothly from the last server position on disconnect
window.RouteGlobe = (function () {
  const DEG = Math.PI / 180;

  // Precompute trig values for all 176 Natural Earth country rings once on startup
  const rawCountries = Array.isArray(window.WORLD_COUNTRIES) ? window.WORLD_COUNTRIES : [];
  const countryByCode = new Map();
  const preparedCountries = rawCountries.map(item => {
    const rings = (item.r || []).map(ring => {
      // Subdivide long edges (> 8 deg) so polar/large borders curve smoothly on the sphere
      const pts = [];
      for (let i = 0; i < ring.length; i++) {
        const a = ring[i];
        const b = ring[(i + 1) % ring.length];
        let dLon = b[0] - a[0];
        if (dLon > 180) dLon -= 360;
        if (dLon < -180) dLon += 360;
        const dLat = b[1] - a[1];
        const span = Math.hypot(dLon, dLat);
        const steps = span > 8 ? Math.min(10, Math.ceil(span / 8)) : 1;
        for (let s = 0; s < steps; s++) {
          const t = s / steps;
          const lon = (a[0] + dLon * t) * DEG;
          const lat = (a[1] + dLat * t) * DEG;
          pts.push(Math.cos(lat), Math.sin(lat), lon);
        }
      }
      return pts;
    });
    const obj = {code: (item.c || "").toUpperCase(), name: item.n || "", rings};
    if (obj.code) countryByCode.set(obj.code, obj);
    return obj;
  });

  const geoHints = [
    [/zurich|цюрих|ch\b|switz|швейцар/i, 47.37, 8.54, "CH", "Швейцария"],
    [/frankfurt|франкфурт|germany|de\b|герман|berlin|берлин/i, 50.11, 8.68, "DE", "Германия"],
    [/amsterdam|амстердам|nl\b|nether|нидерланд|голланд/i, 52.37, 4.90, "NL", "Нидерланды"],
    [/helsinki|хельсинки|fi\b|finland|финлянд/i, 60.17, 24.94, "FI", "Финляндия"],
    [/stockholm|стокгольм|se\b|sweden|швец/i, 59.33, 18.07, "SE", "Швеция"],
    [/london|лондон|uk\b|gb\b|britain|великобрит/i, 51.51, -0.13, "GB", "Великобритания"],
    [/paris|париж|fr\b|france|франц/i, 48.86, 2.35, "FR", "Франция"],
    [/warsaw|варшав|pl\b|poland|польш/i, 52.23, 21.01, "PL", "Польша"],
    [/riga|рига|lv\b|latvia|латв/i, 56.95, 24.11, "LV", "Латвия"],
    [/tallinn|таллин|ee\b|estonia|эстон/i, 59.44, 24.75, "EE", "Эстония"],
    [/vilnius|вильнюс|lt\b|lithuania|литв/i, 54.69, 25.28, "LT", "Литва"],
    [/istanbul|стамбул|tr\b|turkey|турц/i, 41.01, 28.98, "TR", "Турция"],
    [/moscow|москв|ru\b|russia|росс|spb|питер/i, 55.75, 37.62, "RU", "Россия"],
    [/almaty|алмат|kz\b|kazakh|казах/i, 43.24, 76.95, "KZ", "Казахстан"],
    [/tokyo|токио|jp\b|japan|япон/i, 35.68, 139.69, "JP", "Япония"],
    [/singapore|сингапур|sg\b/i, 1.35, 103.82, "SG", "Сингапур"],
    [/hong|гонконг|hk\b/i, 22.32, 114.17, "HK", "Гонконг"],
    [/new york|нью-йорк|us\b|usa|сша|ashburn|miami|dallas|chicago|los angeles/i, 40.71, -74.01, "US", "США"],
    [/toronto|торонто|ca\b|canada|канад/i, 43.65, -79.38, "CA", "Канада"],
    [/dubai|дубай|ae\b|uae|оаэ/i, 25.20, 55.27, "AE", "ОАЭ"],
    [/sydney|brisbane|melbourne|au\b|australia|австрал/i, -27.47, 153.02, "AU", "Австралия"]
  ];

  function coordsForName(name) {
    const label = String(name || "");
    for (const [re, lat, lon, code, country] of geoHints) {
      if (re.test(label)) return {lat, lon, code, country};
    }
    return {lat: 50.11, lon: 10.5, code: "", country: ""};
  }

  function countryFlag(code) {
    const c = String(code || "").trim().toUpperCase();
    if (!/^[A-Z]{2}$/.test(c)) return "🌐";
    return String.fromCodePoint(0x1f1e6 + c.charCodeAt(0) - 65, 0x1f1e6 + c.charCodeAt(1) - 65);
  }

  let rafId = 0;
  let camLon = 22, camLat = 34, camZoom = 1.0, connectMix = 0, pulsePhase = 0;
  let idleLon = 22, idleLat = 34, isDragging = false, dragMoved = false, downX = 0, downY = 0, lastX = 0, lastY = 0;
  let wasConnected = false;
  let hitTargets = [];
  let activeState = {
    connected: false,
    label: "",
    country: "",
    countryCode: "",
    lat: 50.11,
    lon: 10.5,
    idleNodes: [],
    secondaryNodes: [],
    onSelectProfile: null
  };

  function project(latDeg, lonDeg, radius, cx, cy, rotLonRad, sinRLat, cosRLat) {
    const lat = latDeg * DEG;
    const dLon = lonDeg * DEG - rotLonRad;
    const cosLat = Math.cos(lat);
    const sinLat = Math.sin(lat);
    const cosDLon = Math.cos(dLon);
    return {
      x: cx + cosLat * Math.sin(dLon) * radius,
      y: cy - (sinLat * cosRLat - cosLat * sinRLat * cosDLon) * radius,
      z: sinLat * sinRLat + cosLat * cosRLat * cosDLon
    };
  }

  function lerpAngle(a, b, t) {
    const diff = ((b - a + 540) % 360) - 180;
    return a + diff * t;
  }

  // Exact orthographic hemisphere clipper: clips a 3D ring against z >= 0 and stitches
  // any horizon crossings cleanly along the circular globe rim.
  function traceRingClipped(ctx, pts, radius, cx, cy, rotLonRad, sinRLat, cosRLat) {
    const count = pts.length / 3;
    if (count < 3) return false;

    const vx = new Float64Array(count);
    const vy = new Float64Array(count);
    const vz = new Float64Array(count);
    let visibleCount = 0;

    for (let i = 0; i < count; i++) {
      const cosLat = pts[i * 3];
      const sinLat = pts[i * 3 + 1];
      const dLon = pts[i * 3 + 2] - rotLonRad;
      const cosDLon = Math.cos(dLon);
      vx[i] = cosLat * Math.sin(dLon);
      vy[i] = -(sinLat * cosRLat - cosLat * sinRLat * cosDLon); // canvas Y down
      vz[i] = sinLat * sinRLat + cosLat * cosRLat * cosDLon;
      if (vz[i] >= 0) visibleCount++;
    }
    if (visibleCount === 0) return false;

    // Fast path: entire ring is on the front hemisphere
    if (visibleCount === count) {
      ctx.moveTo(cx + vx[0] * radius, cy + vy[0] * radius);
      for (let i = 1; i < count; i++) {
        ctx.lineTo(cx + vx[i] * radius, cy + vy[i] * radius);
      }
      ctx.closePath();
      return true;
    }

    // Hemisphere clipping: find a visible starting vertex
    let start = 0;
    while (start < count && vz[start] < 0) start++;

    const out = [];
    let exitAngle = null;

    const pushRimArc = (a1, a2) => {
      let diff = a2 - a1;
      while (diff > Math.PI) diff -= Math.PI * 2;
      while (diff < -Math.PI) diff += Math.PI * 2;
      const steps = Math.max(2, Math.ceil(Math.abs(diff) / 0.15));
      for (let s = 1; s < steps; s++) {
        const ang = a1 + diff * (s / steps);
        out.push(cx + Math.cos(ang) * radius, cy + Math.sin(ang) * radius);
      }
    };

    for (let k = 0; k < count; k++) {
      const i = (start + k) % count;
      const j = (i + 1) % count;
      const zi = vz[i], zj = vz[j];
      if (zi >= 0) {
        out.push(cx + vx[i] * radius, cy + vy[i] * radius);
        if (zj < 0) {
          const t = zi / (zi - zj);
          const ix = vx[i] + t * (vx[j] - vx[i]);
          const iy = vy[i] + t * (vy[j] - vy[i]);
          const len = Math.hypot(ix, iy) || 1;
          const nx = ix / len, ny = iy / len;
          out.push(cx + nx * radius, cy + ny * radius);
          exitAngle = Math.atan2(ny, nx);
        }
      } else if (zj >= 0) {
        const t = zi / (zi - zj);
        const ix = vx[i] + t * (vx[j] - vx[i]);
        const iy = vy[i] + t * (vy[j] - vy[i]);
        const len = Math.hypot(ix, iy) || 1;
        const nx = ix / len, ny = iy / len;
        const enterAngle = Math.atan2(ny, nx);
        if (exitAngle !== null) {
          pushRimArc(exitAngle, enterAngle);
          exitAngle = null;
        }
        out.push(cx + nx * radius, cy + ny * radius);
      }
    }

    if (out.length < 6) return false;
    ctx.moveTo(out[0], out[1]);
    for (let i = 2; i < out.length; i += 2) {
      ctx.lineTo(out[i], out[i + 1]);
    }
    ctx.closePath();
    return true;
  }

  function traceCountry(ctx, country, radius, cx, cy, rotLonRad, sinRLat, cosRLat) {
    ctx.beginPath();
    let any = false;
    for (let i = 0; i < country.rings.length; i++) {
      if (traceRingClipped(ctx, country.rings[i], radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
        any = true;
      }
    }
    return any;
  }

  function mount(canvas, panel, initialState) {
    unmount();
    if (initialState) update(initialState);
    const ctx = canvas.getContext("2d");
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    let width = 0, height = 0;

    function resize() {
      const rect = panel.getBoundingClientRect();
      width = Math.max(100, rect.width);
      height = Math.max(100, rect.height);
      canvas.width = Math.round(width * dpr);
      canvas.height = Math.round(height * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }
    resize();

    const onDown = e => {
      isDragging = true;
      lastX = e.clientX;
      lastY = e.clientY;
      try { canvas.setPointerCapture(e.pointerId); } catch {}
    };
    const onMove = e => {
      canvas.style.cursor = activeState.connected ? "default" : (isDragging ? "grabbing" : "grab");
      if (!isDragging || activeState.connected) return;
      idleLon -= (e.clientX - lastX) * 0.35;
      idleLat = Math.max(-55, Math.min(65, idleLat + (e.clientY - lastY) * 0.25));
      lastX = e.clientX;
      lastY = e.clientY;
    };
    const onUp = () => { isDragging = false; };
    canvas.addEventListener("pointerdown", onDown);
    canvas.addEventListener("pointermove", onMove);
    canvas.addEventListener("pointerup", onUp);
    window.addEventListener("resize", resize);

    let lastFrame = 0;
    const onVisibility = () => {
      if (!(document.hidden || window.__rpWindowHidden) && !rafId && canvas.isConnected) {
        lastFrame = 0;
        rafId = requestAnimationFrame(frame);
      }
    };
    document.addEventListener("visibilitychange", onVisibility);
    document.addEventListener("rp-visibility", onVisibility);

    function frame(now) {
      if (!canvas.isConnected) {
        window.removeEventListener("resize", resize);
        document.removeEventListener("visibilitychange", onVisibility);
        document.removeEventListener("rp-visibility", onVisibility);
        rafId = 0;
        return;
      }
      if (document.hidden || window.__rpWindowHidden) {
        rafId = 0;
        return;
      }
      if (lastFrame && now - lastFrame < 32) {
        rafId = requestAnimationFrame(frame);
        return;
      }
      const dtScale = lastFrame ? Math.min((now - lastFrame) / 16.67, 3) : 1;
      lastFrame = now;

      ctx.clearRect(0, 0, width, height);
      pulsePhase += 0.024 * dtScale;

      const connected = activeState.connected;
      // On disconnect, keep rotating seamlessly from current server position!
      if (wasConnected && !connected) {
        idleLon = camLon;
        idleLat = camLat;
      }
      wasConnected = connected;

      if (!connected && !isDragging) {
        idleLon += 0.06 * dtScale;
      }

      const targetLon = connected ? activeState.lon : idleLon;
      const targetLat = connected ? activeState.lat : idleLat;
      const targetZoom = connected ? 1.55 : 1.0;
      const targetMix = connected ? 1 : 0;

      const k = 1 - Math.pow(1 - 0.06, dtScale);
      const km = 1 - Math.pow(1 - 0.08, dtScale);
      camLon = lerpAngle(camLon, targetLon, k);
      camLat += (targetLat - camLat) * k;
      camZoom += (targetZoom - camZoom) * k;
      connectMix += (targetMix - connectMix) * km;

      const radius = Math.min(width, height) * 0.42 * camZoom;
      const cx = width * 0.5;
      const cy = height * 0.5;
      const rotLonRad = camLon * DEG;
      const rotLatRad = camLat * DEG;
      const sinRLat = Math.sin(rotLatRad);
      const cosRLat = Math.cos(rotLatRad);
      const dark = document.documentElement.dataset.theme === "dark";

      // Atmospheric fog halo
      const halo = ctx.createRadialGradient(cx, cy, radius * 0.88, cx, cy, radius * 1.18);
      halo.addColorStop(0, dark
        ? `rgba(148, 163, 184, ${(0.09 + connectMix * 0.06).toFixed(3)})`
        : `rgba(148, 163, 184, ${(0.20 + connectMix * 0.06).toFixed(3)})`);
      halo.addColorStop(1, "rgba(148, 163, 184, 0)");
      ctx.fillStyle = halo;
      ctx.beginPath();
      ctx.arc(cx, cy, radius * 1.18, 0, Math.PI * 2);
      ctx.fill();

      // Grey ocean sphere
      const ocean = ctx.createRadialGradient(cx - radius * 0.30, cy - radius * 0.28, radius * 0.08, cx, cy, radius);
      if (dark) {
        ocean.addColorStop(0, "#1c222e");
        ocean.addColorStop(0.68, "#141923");
        ocean.addColorStop(1, "#0d1118");
      } else {
        ocean.addColorStop(0, "#f5f7fa");
        ocean.addColorStop(0.68, "#e6ebf1");
        ocean.addColorStop(1, "#d5dde7");
      }
      ctx.beginPath();
      ctx.arc(cx, cy, radius, 0, Math.PI * 2);
      ctx.fillStyle = ocean;
      ctx.fill();

      ctx.save();
      ctx.beginPath();
      ctx.arc(cx, cy, radius, 0, Math.PI * 2);
      ctx.clip();

      // Subtle latitude/longitude grid (batched into a single draw call)
      ctx.lineWidth = 0.65;
      ctx.strokeStyle = dark ? "rgba(255, 255, 255, 0.04)" : "rgba(15, 23, 42, 0.045)";
      ctx.beginPath();
      for (let lat = -60; lat <= 60; lat += 30) {
        let started = false;
        for (let lon = -180; lon <= 180; lon += 6) {
          const pt = project(lat, lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (pt.z > 0) {
            if (!started) { ctx.moveTo(pt.x, pt.y); started = true; }
            else ctx.lineTo(pt.x, pt.y);
          } else started = false;
        }
      }
      for (let lon = -180; lon < 180; lon += 30) {
        let started = false;
        for (let lat = -84; lat <= 84; lat += 6) {
          const pt = project(lat, lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (pt.z > 0) {
            if (!started) { ctx.moveTo(pt.x, pt.y); started = true; }
            else ctx.lineTo(pt.x, pt.y);
          } else started = false;
        }
      }
      ctx.stroke();

      // 1. All 176 real countries in smooth grey with crisp borders
      const activeCode = (activeState.countryCode || "").toUpperCase();
      const secondaryList = Array.isArray(activeState.secondaryNodes) ? activeState.secondaryNodes : [];
      const secondaryCodes = new Set(secondaryList.map(s => (s.countryCode || "").toUpperCase()).filter(c => c && c !== activeCode));
      ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
      ctx.strokeStyle = dark ? "#141923" : "#e7ecf2";
      ctx.lineWidth = 0.75;
      ctx.lineJoin = "round";
      let activeCountryObj = null;
      const secondaryCountryObjs = [];

      ctx.beginPath();
      for (let i = 0; i < preparedCountries.length; i++) {
        const c = preparedCountries[i];
        if (connectMix > 0.02 && c.code === activeCode) {
          activeCountryObj = c;
          continue;
        }
        if (connectMix > 0.02 && secondaryCodes.has(c.code)) {
          secondaryCountryObjs.push(c);
          continue;
        }
        for (let r = 0; r < c.rings.length; r++) {
          traceRingClipped(ctx, c.rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat);
        }
      }
      ctx.fill();
      ctx.stroke();

      // 2. Highlight connected primary country (blue) + secondary rule-group countries (cyan/teal)
      if (activeCountryObj && connectMix > 0.02) {
        if (traceCountry(ctx, activeCountryObj, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
          ctx.fillStyle = dark
            ? `rgba(59, 130, 246, ${(0.58 * connectMix).toFixed(3)})`
            : `rgba(40, 123, 215, ${(0.45 * connectMix).toFixed(3)})`;
          ctx.fill();
          ctx.lineWidth = 1.4;
          ctx.strokeStyle = dark
            ? `rgba(96, 165, 250, ${(0.95 * connectMix).toFixed(3)})`
            : `rgba(36, 123, 212, ${(0.90 * connectMix).toFixed(3)})`;
          ctx.stroke();
        }
      }
      for (const sc of secondaryCountryObjs) {
        if (traceCountry(ctx, sc, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
          ctx.fillStyle = dark
            ? `rgba(56, 189, 248, ${(0.36 * connectMix).toFixed(3)})`
            : `rgba(14, 165, 233, ${(0.28 * connectMix).toFixed(3)})`;
          ctx.fill();
          ctx.lineWidth = 1.1;
          ctx.strokeStyle = dark
            ? `rgba(125, 211, 252, ${(0.85 * connectMix).toFixed(3)})`
            : `rgba(2, 132, 199, ${(0.75 * connectMix).toFixed(3)})`;
          ctx.stroke();
        }
      }

      // 3. Great-circle arcs between primary server and secondary active servers when connected
      if (connectMix > 0.15 && secondaryList.length > 0) {
        const toVec = (la, lo) => {
          const rLa = la * DEG, rLo = lo * DEG;
          return [Math.cos(rLa) * Math.cos(rLo), Math.cos(rLa) * Math.sin(rLo), Math.sin(rLa)];
        };
        const v1 = toVec(activeState.lat, activeState.lon);
        for (const sec of secondaryList) {
          const v2 = toVec(sec.lat, sec.lon);
          const dot = Math.max(-1, Math.min(1, v1[0]*v2[0] + v1[1]*v2[1] + v1[2]*v2[2]));
          const omega = Math.acos(dot);
          const steps = 28;
          ctx.beginPath();
          let started = false;
          for (let s = 0; s <= steps; s++) {
            const t = s / steps;
            let x, y, z;
            if (omega < 0.001) {
              x = v1[0]; y = v1[1]; z = v1[2];
            } else {
              const sinO = Math.sin(omega);
              const w1 = Math.sin((1 - t) * omega) / sinO;
              const w2 = Math.sin(t * omega) / sinO;
              x = w1 * v1[0] + w2 * v2[0];
              y = w1 * v1[1] + w2 * v2[1];
              z = w1 * v1[2] + w2 * v2[2];
            }
            const len = Math.hypot(x, y, z) || 1;
            const latDeg = Math.asin(z / len) / DEG;
            const lonDeg = Math.atan2(y, x) / DEG;
            const lift = 1 + Math.sin(t * Math.PI) * 0.08;
            const pt = project(latDeg, lonDeg, radius * lift, cx, cy, rotLonRad, sinRLat, cosRLat);
            if (pt.z > -0.05) {
              if (!started) { ctx.moveTo(pt.x, pt.y); started = true; }
              else ctx.lineTo(pt.x, pt.y);
            } else started = false;
          }
          ctx.lineWidth = 2;
          ctx.setLineDash([5, 4]);
          ctx.lineDashOffset = -(pulsePhase * 12);
          ctx.strokeStyle = dark
            ? `rgba(125, 211, 252, ${(0.85 * connectMix).toFixed(3)})`
            : `rgba(14, 165, 233, ${(0.85 * connectMix).toFixed(3)})`;
          ctx.stroke();
          ctx.setLineDash([]);

          // Secondary node dot + country pill (skip duplicate label if same country or overlapping primary)
          const sp = project(sec.lat, sec.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (sp.z > 0.02) {
            ctx.beginPath();
            ctx.arc(sp.x, sp.y, 4.5, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
            ctx.fill();
            ctx.lineWidth = 2;
            ctx.strokeStyle = "#38bdf8";
            ctx.stroke();

            const secCode = (sec.countryCode || "").toUpperCase();
            const primaryPtCheck = project(activeState.lat, activeState.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
            const tooClose = primaryPtCheck.z > 0 && Math.hypot(sp.x - primaryPtCheck.x, sp.y - primaryPtCheck.y) < 60;
            const sameCountry = Boolean(secCode && activeCode && secCode === activeCode);
            const secTitle = sec.country || sec.label || secCode || "";
            if (connectMix > 0.35 && secTitle && !sameCountry && !tooClose) {
              ctx.save();
              ctx.globalAlpha = Math.min(1, (connectMix - 0.35) / 0.65);
              ctx.font = "600 11px Inter, 'Segoe UI', sans-serif";
              const tw = ctx.measureText(secTitle).width;
              const lx = sp.x + 10;
              const ly = sp.y - 8;
              ctx.fillStyle = dark ? "rgba(15, 23, 42, 0.92)" : "rgba(14, 165, 233, 0.92)";
              ctx.beginPath();
              if (ctx.roundRect) ctx.roundRect(lx, ly - 13, tw + 16, 22, 11);
              else ctx.rect(lx, ly - 13, tw + 16, 22);
              ctx.fill();
              ctx.strokeStyle = "rgba(125, 211, 252, 0.6)";
              ctx.lineWidth = 1;
              ctx.stroke();
              ctx.fillStyle = "#ffffff";
              ctx.fillText(secTitle, lx + 8, ly + 1);
              ctx.restore();
            }
          }
        }
      }

      // 4. Disconnected overview: show all grouped server locations & best pings (clickable!)
      hitTargets = [];
      const idleNodes = Array.isArray(activeState.idleNodes) ? activeState.idleNodes : [];
      if (connectMix < 0.5 && idleNodes.length > 0) {
        const idleAlpha = 1 - connectMix * 2;
        const placedBoxes = [];
        ctx.save();
        ctx.globalAlpha = idleAlpha;
        ctx.font = "600 10.5px Inter, 'Segoe UI', sans-serif";
        for (const node of idleNodes) {
          const pt = project(node.lat, node.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (pt.z <= 0.08) continue;

          ctx.beginPath();
          ctx.arc(pt.x, pt.y, node.selected ? 5 : 4, 0, Math.PI * 2);
          ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
          ctx.fill();
          ctx.lineWidth = 2;
          ctx.strokeStyle = node.selected ? "#3b82f6" : (node.pingMs > 0 && node.pingMs < 150 ? "#22c55e" : "#94a3b8");
          ctx.stroke();

          const tag = node.pingText ? `${node.code || "SRV"} · ${node.pingText}` : (node.code || node.label || "SRV");
          const tw = ctx.measureText(tag).width;
          const bw = tw + 12, bh = 19;
          const bx = pt.x + 8, by = pt.y - 10;
          const overlaps = placedBoxes.some(b => bx < b.x + b.w + 4 && bx + bw + 4 > b.x && by < b.y + b.h + 2 && by + bh + 2 > b.y);
          if (!overlaps) {
            placedBoxes.push({x: bx, y: by, w: bw, h: bh});
            ctx.fillStyle = node.selected
              ? (dark ? "#3b82f6" : "#1d4ed8")
              : (dark ? "rgba(15, 17, 21, 0.88)" : "rgba(255, 255, 255, 0.92)");
            ctx.beginPath();
            if (ctx.roundRect) ctx.roundRect(bx, by, bw, bh, 9.5);
            else ctx.rect(bx, by, bw, bh);
            ctx.fill();
            ctx.lineWidth = 1;
            ctx.strokeStyle = node.selected ? "#60a5fa" : (dark ? "rgba(148,163,184,0.35)" : "rgba(15,23,42,0.16)");
            ctx.stroke();
            ctx.fillStyle = node.selected ? "#ffffff" : (dark ? "#e2e8f0" : "#0f172a");
            ctx.fillText(tag, bx + 6, by + 13);
            hitTargets.push({x: pt.x, y: pt.y, bx, by, bw, bh, profileId: node.profileId});
          } else {
            hitTargets.push({x: pt.x, y: pt.y, bx: pt.x - 10, by: pt.y - 10, bw: 20, bh: 20, profileId: node.profileId});
          }
        }
        ctx.restore();
      }

      // 5. Primary active server dot + connected country name ONLY when connected
      const activePt = project(activeState.lat, activeState.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
      if (activePt.z > 0.02 && (connectMix > 0.02 || idleNodes.length === 0)) {
        if (connectMix > 0.02) {
          const ring = 8 + ((pulsePhase * 15) % 22);
          const ringAlpha = (1 - (ring - 8) / 22) * 0.72 * connectMix;
          ctx.beginPath();
          ctx.arc(activePt.x, activePt.y, ring, 0, Math.PI * 2);
          ctx.lineWidth = 1.5;
          ctx.strokeStyle = `rgba(59, 130, 246, ${ringAlpha.toFixed(3)})`;
          ctx.stroke();
        }

        ctx.beginPath();
        ctx.arc(activePt.x, activePt.y, 5, 0, Math.PI * 2);
        ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
        ctx.fill();
        ctx.lineWidth = 2;
        ctx.strokeStyle = connectMix > 0.2 ? "#3b82f6" : "#888888";
        ctx.stroke();

        ctx.beginPath();
        ctx.arc(activePt.x, activePt.y, 2.4, 0, Math.PI * 2);
        ctx.fillStyle = connectMix > 0.2 ? "#3b82f6" : "#888888";
        ctx.fill();

        const countryTitle = activeState.country || (activeCountryObj?.name) || "";
        if (connectMix > 0.35 && countryTitle) {
          const labelAlpha = Math.min(1, (connectMix - 0.35) / 0.65);
          ctx.save();
          ctx.globalAlpha = labelAlpha;
          ctx.font = "600 12px Inter, 'Segoe UI', sans-serif";
          const tw = ctx.measureText(countryTitle).width;
          const lx = activePt.x + 12;
          const ly = activePt.y - 10;
          ctx.fillStyle = dark ? "#f3f4f6" : "#080808";
          ctx.beginPath();
          if (ctx.roundRect) ctx.roundRect(lx, ly - 15, tw + 20, 25, 12.5);
          else ctx.rect(lx, ly - 15, tw + 20, 25);
          ctx.fill();
          ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
          ctx.fillText(countryTitle, lx + 10, ly + 1);
          ctx.restore();
        }
      }

      // Soft inner limb shadow for 3D depth
      const innerRim = ctx.createRadialGradient(cx, cy, radius * 0.78, cx, cy, radius);
      innerRim.addColorStop(0, "rgba(0, 0, 0, 0)");
      innerRim.addColorStop(1, dark ? "rgba(0, 0, 0, 0.34)" : "rgba(15, 23, 42, 0.12)");
      ctx.fillStyle = innerRim;
      ctx.fillRect(cx - radius, cy - radius, radius * 2, radius * 2);

      ctx.restore();

      // Crisp outer rim
      ctx.beginPath();
      ctx.arc(cx, cy, radius, 0, Math.PI * 2);
      ctx.lineWidth = 1;
      ctx.strokeStyle = dark ? "rgba(148, 163, 184, 0.22)" : "rgba(100, 116, 139, 0.25)";
      ctx.stroke();

      const hasArcs = connected && Array.isArray(activeState.secondaryNodes) && activeState.secondaryNodes.length > 0;
      const settled = connected && !isDragging && !hasArcs &&
        Math.abs((((targetLon - camLon + 540) % 360) - 180)) < 0.08 &&
        Math.abs(targetLat - camLat) < 0.08 &&
        Math.abs(targetZoom - camZoom) < 0.005 &&
        Math.abs(targetMix - connectMix) < 0.005;
      if (settled) {
        rafId = 0;
        return;
      }
      rafId = requestAnimationFrame(frame);
    }

    rafId = requestAnimationFrame(frame);
    canvas._rpWake = () => {
      if (!rafId && canvas.isConnected && !(document.hidden || window.__rpWindowHidden)) {
        lastFrame = 0;
        rafId = requestAnimationFrame(frame);
      }
    };
  }

  function update(next) {
    const hasExact = typeof next.lat === "number" && typeof next.lon === "number" && Number.isFinite(next.lat) && Number.isFinite(next.lon);
    const hint = coordsForName(next.label);
    const coords = hasExact ? {lat: next.lat, lon: next.lon} : hint;
    activeState = {
      connected: Boolean(next.connected),
      label: next.label || "",
      country: next.country || hint.country || "",
      countryCode: (next.countryCode || hint.code || "").toUpperCase(),
      lat: coords.lat,
      lon: coords.lon,
      idleNodes: Array.isArray(next.idleNodes) ? next.idleNodes : activeState.idleNodes,
      secondaryNodes: Array.isArray(next.secondaryNodes) ? next.secondaryNodes : activeState.secondaryNodes,
      onSelectProfile: typeof next.onSelectProfile === "function" ? next.onSelectProfile : activeState.onSelectProfile
    };
    const cv = document.querySelector(".globe-canvas");
    if (cv && typeof cv._rpWake === "function") cv._rpWake();
  }

  function unmount() {
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
  }

  return {mount, update, unmount, coordsForName, countryFlag};
})();
