"use strict";

// Real-world Natural Earth 110m 3D orthographic vector globe:
// - 176 exact country polygons with true spherical horizon clipping
// - Grey minimalist globe with zero country labels when idle
// - Highlights ONLY the connected country polygon in blue + shows ONLY its name
// - Simple server beacon dot (no traffic arc)
// - Continues smoothly from the last server position on disconnect
window.RouteGlobe = (function () {
  const DEG = Math.PI / 180;

  // Precompute trig values for all 176 Natural Earth country rings lazily once WORLD_COUNTRIES is ready
  const countryByCode = new Map();
  let preparedCountries = [];

  function ensurePreparedCountries() {
    if (preparedCountries.length > 0) return preparedCountries;
    const rawCountries = Array.isArray(window.WORLD_COUNTRIES) ? window.WORLD_COUNTRIES : [];
    if (rawCountries.length === 0) return preparedCountries;
    countryByCode.clear();
    preparedCountries = rawCountries.map(item => {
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
    return preparedCountries;
  }
  ensurePreparedCountries();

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

  const NEUTRAL_LOC = {
    countryCode: "",
    country: "",
    city: "",
    lat: 42.0,
    lon: 18.0
  };

  let rafId = 0;
  let cleanupMount = null;
  let activeWake = null;
  let camLon = NEUTRAL_LOC.lon, camLat = NEUTRAL_LOC.lat, camZoom = 1.18, connectMix = 0, pulsePhase = 0;
  let idleLon = NEUTRAL_LOC.lon, idleLat = NEUTRAL_LOC.lat, isDragging = false, dragMoved = false, downX = 0, downY = 0, lastX = 0, lastY = 0;
  let wasConnected = false;
  let hasInitState = false;
  let glitchStart = 0;
  let glitchEnd = 0;
  let glitchDuration = 0;
  let glitchScratch = null;
  let flyStart = 0;
  let flyEnd = 0;
  let flyDuration = 0;
  let flyFromLon = NEUTRAL_LOC.lon;
  let flyFromLat = NEUTRAL_LOC.lat;
  let flyFromZoom = 1.18;
  let flyFromMix = 0;
  let hitTargets = [];
  let activeState = {
    connected: false,
    label: "",
    country: "",
    countryCode: "",
    lat: NEUTRAL_LOC.lat,
    lon: NEUTRAL_LOC.lon,
    hasHomeLocation: false,
    realCountry: "",
    realCountryCode: "",
    realLat: NEUTRAL_LOC.lat,
    realLon: NEUTRAL_LOC.lon,
    idleNodes: [],
    secondaryNodes: [],
    onSelectProfile: null
  };

  function triggerGlitch(durationMs) {
    const now = performance.now();
    glitchStart = now;
    glitchDuration = Math.max(300, durationMs || 740);
    glitchEnd = now + glitchDuration;

    // Synchronize camera flyover duration with glitch decay so the final frame locks cleanly on target
    flyStart = now;
    flyDuration = glitchDuration;
    flyEnd = now + flyDuration;
    flyFromLon = camLon;
    flyFromLat = camLat;
    flyFromZoom = camZoom;
    flyFromMix = connectMix;
  }

  function applyCanvasGlitch(ctx, canvas, width, height, dpr, cx, cy, radius, now, dark) {
    if (now >= glitchEnd || glitchDuration <= 0 || !canvas || canvas.width < 2 || canvas.height < 2) return;
    const progress = Math.max(0, Math.min(1, (now - glitchStart) / glitchDuration));

    // Peak digital shift & blue RGB impulse during first 30%, then smooth ease-out decay over remaining 70%
    let intensity;
    if (progress <= 0.30) {
      intensity = 1;
    } else {
      const decayT = (progress - 0.30) / 0.70;
      const easeOutDecay = 1 - Math.pow(1 - decayT, 2.6);
      intensity = Math.max(0, 1 - easeOutDecay);
    }
    if (intensity <= 0.006) return;

    try {
      if (!glitchScratch) {
        glitchScratch = document.createElement("canvas");
      }
      if (glitchScratch.width !== canvas.width || glitchScratch.height !== canvas.height) {
        glitchScratch.width = canvas.width;
        glitchScratch.height = canvas.height;
      }
      if (glitchScratch.width < 2 || glitchScratch.height < 2) return;
      const gCtx = glitchScratch.getContext("2d");
      if (!gCtx) return;
      gCtx.setTransform(1, 0, 0, 1, 0, 0);
      gCtx.clearRect(0, 0, glitchScratch.width, glitchScratch.height);
      gCtx.drawImage(canvas, 0, 0);

      // Deterministic stepped pseudo-random per ~42ms slice for crisp, non-stroboscopic digital cadence
      const step = Math.floor((now - glitchStart) / 42) + 1;
      const rand = (seed) => {
        const x = Math.sin(step * 127.1 + seed * 311.7) * 43758.5453;
        return x - Math.floor(x);
      };

      const gTop = Math.max(0, cy - radius * 1.06);
      const gHeight = Math.min(height - gTop, radius * 2.12);

      ctx.save();
      ctx.setTransform(1, 0, 0, 1, 0, 0);

      // 1. Horizontal slice offsets copied from rendered globe canvas; amplitude & count taper smoothly
      const sliceCount = intensity > 0.6 ? 4 : (intensity > 0.25 ? 3 : 2);
      for (let i = 0; i < sliceCount; i++) {
        const syCss = gTop + gHeight * (0.12 + rand(i * 3 + 1) * 0.76);
        const shCss = (4 + rand(i * 3 + 2) * 11) * (0.55 + 0.45 * intensity);
        const dxCss = (rand(i * 3 + 3) - 0.5) * 30 * intensity;
        const sy = Math.max(0, Math.min(canvas.height - 1, Math.round(syCss * dpr)));
        const sh = Math.max(1, Math.min(canvas.height - sy, Math.round(shCss * dpr)));
        if (sh < 1 || sy >= canvas.height) continue;
        const dx = Math.round(dxCss * dpr);
        ctx.drawImage(glitchScratch, 0, sy, canvas.width, sh, dx, sy, canvas.width, sh);

        // Blue / cyan RGB edge shift along displaced strip fading smoothly with intensity
        ctx.fillStyle = i % 2 === 0
          ? `rgba(59, 130, 246, ${(0.26 * intensity).toFixed(3)})`
          : `rgba(56, 189, 248, ${(0.28 * intensity).toFixed(3)})`;
        ctx.fillRect(
          Math.round((cx - radius) * dpr + dx + (i % 2 === 0 ? 3 : -3) * intensity * dpr),
          sy,
          Math.round(radius * 2 * dpr),
          Math.max(1, Math.round(1.5 * dpr))
        );
      }

      // 2. Blue/cyan RGB chromatic ghost pass clipped inside the globe sphere
      ctx.save();
      ctx.beginPath();
      ctx.arc(cx * dpr, cy * dpr, radius * dpr, 0, Math.PI * 2);
      ctx.clip();
      ctx.globalCompositeOperation = dark ? "lighter" : "source-over";
      ctx.globalAlpha = (dark ? 0.26 : 0.16) * intensity;
      const rgbShift = Math.round((4.5 + rand(19) * 4) * intensity * dpr);
      if (rgbShift >= 1) {
        ctx.drawImage(glitchScratch, rgbShift, 0);
        ctx.globalAlpha = (dark ? 0.18 : 0.11) * intensity;
        ctx.drawImage(glitchScratch, -rgbShift, 0);
      }
      ctx.fillStyle = dark
        ? `rgba(56, 189, 248, ${(0.15 * intensity).toFixed(3)})`
        : `rgba(37, 99, 235, ${(0.11 * intensity).toFixed(3)})`;
      ctx.fillRect((cx - radius) * dpr, (cy - radius) * dpr, radius * 2 * dpr, radius * 2 * dpr);
      ctx.restore();

      // 3. Digital telemetry flashes whose count and opacity fade cleanly to 0
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      const flashCount = intensity > 0.5 ? 3 : (intensity > 0.18 ? 2 : 1);
      for (let j = 0; j < flashCount; j++) {
        if (rand(40 + j) < 0.22) continue;
        const fw = (16 + rand(50 + j) * 46) * (0.5 + 0.5 * intensity);
        const fh = 1.4 + rand(60 + j) * 2.1;
        const fx = cx - radius * 0.75 + rand(70 + j) * (radius * 1.5 - fw);
        const fy = cy - radius * 0.65 + rand(80 + j) * (radius * 1.3);
        ctx.fillStyle = j === 0
          ? `rgba(147, 197, 253, ${(0.75 * intensity).toFixed(3)})`
          : (j === 1
              ? `rgba(56, 189, 248, ${(0.64 * intensity).toFixed(3)})`
              : `rgba(59, 130, 246, ${(0.56 * intensity).toFixed(3)})`);
        ctx.fillRect(fx, fy, fw, fh);
      }

      ctx.restore();
    } catch (_) {
      try { ctx.restore(); } catch (_) {}
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }
  }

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
    if (!canvas || !panel) return;
    ensurePreparedCountries();
    if (initialState) update(initialState);
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    let width = 0, height = 0;
    let lastFrame = 0;
    let forceRepaint = false;

    function resize() {
      const rect = panel.getBoundingClientRect();
      if (!rect || rect.width < 10 || rect.height < 10) {
        return false;
      }
      const nextW = rect.width;
      const nextH = rect.height;
      const nextPw = Math.round(nextW * dpr);
      const nextPh = Math.round(nextH * dpr);
      width = nextW;
      height = nextH;
      if (canvas.width !== nextPw || canvas.height !== nextPh) {
        canvas.width = nextPw;
        canvas.height = nextPh;
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      return true;
    }

    function wake() {
      forceRepaint = true;
      if (!rafId && canvas.isConnected && !(document.hidden || window.__rpWindowHidden)) {
        lastFrame = 0;
        rafId = requestAnimationFrame(frame);
      }
    }

    const onResize = () => {
      if (resize()) wake();
    };
    resize();

    const onDown = e => {
      isDragging = true;
      flyEnd = 0;
      lastX = e.clientX;
      lastY = e.clientY;
      try { canvas.setPointerCapture(e.pointerId); } catch {}
      wake();
    };
    const onMove = e => {
      canvas.style.cursor = activeState.connected ? "default" : (isDragging ? "grabbing" : "grab");
      if (!isDragging || activeState.connected) return;
      idleLon -= (e.clientX - lastX) * 0.35;
      idleLat = Math.max(-55, Math.min(65, idleLat + (e.clientY - lastY) * 0.25));
      lastX = e.clientX;
      lastY = e.clientY;
      wake();
    };
    const onUp = () => { isDragging = false; };
    canvas.addEventListener("pointerdown", onDown);
    canvas.addEventListener("pointermove", onMove);
    canvas.addEventListener("pointerup", onUp);
    canvas.addEventListener("pointercancel", onUp);
    window.addEventListener("resize", onResize);

    let ro = null;
    if (typeof ResizeObserver !== "undefined") {
      ro = new ResizeObserver(onResize);
      ro.observe(panel);
    }

    let mo = null;
    if (typeof MutationObserver !== "undefined") {
      mo = new MutationObserver(() => wake());
      mo.observe(document.documentElement, {attributes: true, attributeFilter: ["data-theme"]});
    }

    const onVisibility = () => {
      if (!(document.hidden || window.__rpWindowHidden) && !rafId && canvas.isConnected) {
        lastFrame = 0;
        rafId = requestAnimationFrame(frame);
      }
    };
    document.addEventListener("visibilitychange", onVisibility);
    document.addEventListener("rp-visibility", onVisibility);

    canvas._rpWake = wake;
    activeWake = wake;
    cleanupMount = () => {
      canvas.removeEventListener("pointerdown", onDown);
      canvas.removeEventListener("pointermove", onMove);
      canvas.removeEventListener("pointerup", onUp);
      canvas.removeEventListener("pointercancel", onUp);
      window.removeEventListener("resize", onResize);
      document.removeEventListener("visibilitychange", onVisibility);
      document.removeEventListener("rp-visibility", onVisibility);
      if (ro) {
        ro.disconnect();
        ro = null;
      }
      if (mo) {
        mo.disconnect();
        mo = null;
      }
      if (canvas._rpWake === wake) delete canvas._rpWake;
    };

    function frame(now) {
      if (!canvas.isConnected) {
        unmount();
        return;
      }
      if (document.hidden || window.__rpWindowHidden) {
        rafId = 0;
        return;
      }
      if (preparedCountries.length === 0) {
        ensurePreparedCountries();
      }
      if (width < 10 || height < 10 || canvas.width < 2 || canvas.height < 2) {
        if (!resize()) {
          rafId = requestAnimationFrame(frame);
          return;
        }
      }
      const isGlitching = now < glitchEnd;
      const isFlying = flyEnd > 0 && !isDragging;
      const targetLonPreview = activeState.connected ? activeState.lon : idleLon;
      const targetLatPreview = activeState.connected ? activeState.lat : idleLat;
      const movingFast = forceRepaint || isGlitching || isFlying ||
        Math.abs((((targetLonPreview - camLon + 540) % 360) - 180)) > 0.5 ||
        Math.abs(targetLatPreview - camLat) > 0.5 ||
        Math.abs((activeState.connected ? 1 : 0) - connectMix) > 0.02;
      const minFrameGap = movingFast ? 15 : 32;
      if (!forceRepaint && lastFrame && now - lastFrame < minFrameGap) {
        rafId = requestAnimationFrame(frame);
        return;
      }
      forceRepaint = false;
      const dtScale = lastFrame ? Math.min((now - lastFrame) / 16.67, 3) : 1;
      lastFrame = now;

      let settled = false;
      try {
        ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
        ctx.clearRect(0, 0, width, height);
        pulsePhase += 0.024 * dtScale;

        const connected = activeState.connected;
        // On disconnect, smoothly fly focus back to home location
        if (wasConnected && !connected) {
          idleLon = activeState.realLon;
          idleLat = activeState.realLat;
        }
        wasConnected = connected;

        const targetLon = connected ? activeState.lon : idleLon;
        const targetLat = connected ? activeState.lat : idleLat;
        const targetZoom = connected ? 1.55 : 1.18;
        const targetMix = connected ? 1 : 0;

        // Synchronized ease-out camera flyover locks cleanly onto target right as glitch fades to 0
        if (isFlying) {
          if (now < flyEnd && flyDuration > 0) {
            const flyT = Math.max(0, Math.min(1, (now - flyStart) / flyDuration));
            const flyEase = 1 - Math.pow(1 - flyT, 3);
            camLon = lerpAngle(flyFromLon, targetLon, flyEase);
            camLat = flyFromLat + (targetLat - flyFromLat) * flyEase;
            camZoom = flyFromZoom + (targetZoom - flyFromZoom) * flyEase;
            connectMix = flyFromMix + (targetMix - flyFromMix) * flyEase;
          } else {
            camLon = targetLon;
            camLat = targetLat;
            camZoom = targetZoom;
            connectMix = targetMix;
            flyEnd = 0;
          }
        } else {
          const k = 1 - Math.pow(1 - 0.115, dtScale);
          const km = 1 - Math.pow(1 - 0.13, dtScale);
          camLon = lerpAngle(camLon, targetLon, k);
          camLat += (targetLat - camLat) * k;
          camZoom += (targetZoom - camZoom) * k;
          connectMix += (targetMix - connectMix) * km;
        }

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
        const realCode = (activeState.realCountryCode || "").toUpperCase();
        const realMix = Math.max(0, 1 - connectMix);
        const secondaryList = Array.isArray(activeState.secondaryNodes) ? activeState.secondaryNodes : [];
        const secondaryCodes = new Set(secondaryList.map(s => (s.countryCode || "").toUpperCase()).filter(c => c && c !== activeCode));
        ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
        ctx.strokeStyle = dark ? "#141923" : "#e7ecf2";
        ctx.lineWidth = 0.75;
        ctx.lineJoin = "round";
        let activeCountryObj = null;
        let realCountryObj = null;
        const secondaryCountryObjs = [];

        ctx.beginPath();
        for (let i = 0; i < preparedCountries.length; i++) {
          const c = preparedCountries[i];
          const isActivePoly = connectMix > 0.02 && activeCode && c.code === activeCode;
          const isRealPoly = realMix > 0.02 && realCode && c.code === realCode;
          if (isActivePoly) activeCountryObj = c;
          if (isRealPoly) realCountryObj = c;
          if (isActivePoly || isRealPoly) continue;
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

        // 1b. Highlight real user location country in calm neutral muted slate when disconnected
        if (realCountryObj && realMix > 0.02) {
          if (traceCountry(ctx, realCountryObj, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
            ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
            ctx.fill();
            ctx.fillStyle = dark
              ? `rgba(148, 163, 184, ${(0.34 * realMix).toFixed(3)})`
              : `rgba(100, 116, 139, ${(0.28 * realMix).toFixed(3)})`;
            ctx.fill();
            ctx.lineWidth = 1.25;
            ctx.strokeStyle = dark
              ? `rgba(203, 213, 225, ${(0.72 * realMix).toFixed(3)})`
              : `rgba(71, 85, 105, ${(0.68 * realMix).toFixed(3)})`;
            ctx.stroke();
          }
        }

        // 2. Highlight connected primary country (primary blue #3b82f6) + secondary rule-group countries (cyan/teal)
        if (activeCountryObj && connectMix > 0.02) {
          if (traceCountry(ctx, activeCountryObj, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
            if (activeCountryObj !== realCountryObj) {
              ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
              ctx.fill();
            }
            ctx.fillStyle = dark
              ? `rgba(59, 130, 246, ${(0.62 * connectMix).toFixed(3)})`
              : `rgba(37, 99, 235, ${(0.48 * connectMix).toFixed(3)})`;
            ctx.fill();
            ctx.lineWidth = 1.45;
            ctx.strokeStyle = dark
              ? `rgba(96, 165, 250, ${(0.96 * connectMix).toFixed(3)})`
              : `rgba(37, 99, 235, ${(0.92 * connectMix).toFixed(3)})`;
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

        // 4. Disconnected overview: show user's real location (when resolved) + grouped server locations with pings
        hitTargets = [];
        const placedBoxes = [];
        if (activeState.hasHomeLocation) {
          const realPt = project(activeState.realLat, activeState.realLon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (realMix > 0.04 && realPt.z > 0.02) {
            ctx.save();
            ctx.globalAlpha = Math.min(1, realMix);

            // Calm neutral pulse ring for real location
            const rRing = 7 + ((pulsePhase * 11) % 18);
            const rRingAlpha = (1 - (rRing - 7) / 18) * 0.45 * realMix;
            ctx.beginPath();
            ctx.arc(realPt.x, realPt.y, rRing, 0, Math.PI * 2);
            ctx.lineWidth = 1.25;
            ctx.strokeStyle = dark
              ? `rgba(148, 163, 184, ${rRingAlpha.toFixed(3)})`
              : `rgba(100, 116, 139, ${rRingAlpha.toFixed(3)})`;
            ctx.stroke();

            // Neutral location beacon dot
            ctx.beginPath();
            ctx.arc(realPt.x, realPt.y, 4.8, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
            ctx.fill();
            ctx.lineWidth = 2;
            ctx.strokeStyle = dark ? "#94a3b8" : "#64748b";
            ctx.stroke();

            ctx.beginPath();
            ctx.arc(realPt.x, realPt.y, 2.2, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#cbd5e1" : "#475569";
            ctx.fill();

            const realTitle = activeState.realCountry || "";
            if (realMix > 0.25 && realTitle) {
              ctx.font = "600 11.5px Inter, 'Segoe UI', sans-serif";
              const tw = ctx.measureText(realTitle).width;
              const bw = tw + 18, bh = 23;
              const lx = realPt.x + 11;
              const ly = realPt.y - 12;
              placedBoxes.push({x: lx, y: ly, w: bw, h: bh});
              ctx.fillStyle = dark ? "rgba(30, 36, 48, 0.92)" : "rgba(241, 245, 249, 0.95)";
              ctx.beginPath();
              if (ctx.roundRect) ctx.roundRect(lx, ly, bw, bh, 11.5);
              else ctx.rect(lx, ly, bw, bh);
              ctx.fill();
              ctx.lineWidth = 1;
              ctx.strokeStyle = dark ? "rgba(148, 163, 184, 0.42)" : "rgba(100, 116, 139, 0.32)";
              ctx.stroke();
              ctx.fillStyle = dark ? "#e2e8f0" : "#334155";
              ctx.fillText(realTitle, lx + 9, ly + 15.5);
            }
            ctx.restore();
          }
        }

        const idleNodes = Array.isArray(activeState.idleNodes) ? activeState.idleNodes : [];
        if (connectMix < 0.5 && idleNodes.length > 0) {
          const idleAlpha = 1 - connectMix * 2;
          ctx.save();
          ctx.globalAlpha = idleAlpha;
          ctx.font = "600 10.5px Inter, 'Segoe UI', sans-serif";
          for (const node of idleNodes) {
            const pt = project(node.lat, node.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
            if (pt.z <= 0.02) continue;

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
            const candidates = [
              {bx: pt.x + 8, by: pt.y - 10},
              {bx: pt.x + 8, by: pt.y + 10},
              {bx: pt.x - bw - 8, by: pt.y - 10}
            ];
            const chosen = candidates.find(c => !placedBoxes.some(b => c.bx < b.x + b.w + 4 && c.bx + bw + 4 > b.x && c.by < b.y + b.h + 2 && c.by + bh + 2 > b.y));
            if (chosen) {
              const {bx, by} = chosen;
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
        if (activePt.z > 0.02 && connectMix > 0.02) {
          const ring = 8 + ((pulsePhase * 15) % 22);
          const ringAlpha = (1 - (ring - 8) / 22) * 0.72 * connectMix;
          ctx.beginPath();
          ctx.arc(activePt.x, activePt.y, ring, 0, Math.PI * 2);
          ctx.lineWidth = 1.5;
          ctx.strokeStyle = `rgba(59, 130, 246, ${ringAlpha.toFixed(3)})`;
          ctx.stroke();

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

        // Digital glitch overlay during connect / disconnect / server switch transitions
        if (isGlitching && canvas.width > 0 && canvas.height > 0) {
          applyCanvasGlitch(ctx, canvas, width, height, dpr, cx, cy, radius, now, dark);
        }

        const hasArcs = connected && Array.isArray(activeState.secondaryNodes) && activeState.secondaryNodes.length > 0;
        settled = connected && !isDragging && !hasArcs && !isGlitching &&
          Math.abs((((targetLon - camLon + 540) % 360) - 180)) < 0.08 &&
          Math.abs(targetLat - camLat) < 0.08 &&
          Math.abs(targetZoom - camZoom) < 0.005 &&
          Math.abs(targetMix - connectMix) < 0.005;
      } catch (_) {
        try { ctx.restore(); } catch (_) {}
      }

      if (settled && !forceRepaint) {
        rafId = 0;
        return;
      }
      rafId = requestAnimationFrame(frame);
    }

    rafId = requestAnimationFrame(frame);
  }

  function update(next) {
    const hasExact = typeof next.lat === "number" && typeof next.lon === "number" && Number.isFinite(next.lat) && Number.isFinite(next.lon);
    const hint = coordsForName(next.label);
    const coords = hasExact ? {lat: next.lat, lon: next.lon} : hint;

    const nextConnected = Boolean(next.connected);
    const nextCode = (next.countryCode || hint.code || "").toUpperCase();
    const nextLabel = next.label || "";
    const nextLat = coords.lat;
    const nextLon = coords.lon;

    const hl = next.homeLocation && typeof next.homeLocation.lat === "number" && typeof next.homeLocation.lon === "number"
      ? next.homeLocation
      : null;
    const nextHasHome = Boolean(hl) || activeState.hasHomeLocation;
    const nextRealLat = hl ? hl.lat : activeState.realLat;
    const nextRealLon = hl ? hl.lon : activeState.realLon;
    const nextRealCountry = hl ? (hl.country || "") : activeState.realCountry;
    const nextRealCode = hl ? (hl.countryCode || "").toUpperCase() : activeState.realCountryCode;
    const homeJustArrived = Boolean(hl) && !activeState.hasHomeLocation;

    if (hasInitState) {
      const connChanged = activeState.connected !== nextConnected;
      const locChanged =
        nextConnected &&
        (activeState.countryCode !== nextCode ||
          activeState.label !== nextLabel ||
          Math.abs(activeState.lat - nextLat) > 0.05 ||
          Math.abs(activeState.lon - nextLon) > 0.05);

      if (connChanged) {
        if (nextConnected) {
          // disconnected -> connected: cinematic glitch (700-780ms) + synced flyover from homeLocation to VPN country
          triggerGlitch(750);
        } else {
          // connected -> disconnected: glitch (520-580ms) + synced return focus back to homeLocation
          idleLon = nextRealLon;
          idleLat = nextRealLat;
          triggerGlitch(550);
        }
      } else if (locChanged) {
        // active VPN server changed while connected (700-780ms)
        triggerGlitch(740);
      } else if (homeJustArrived && !nextConnected && !isDragging) {
        idleLon = nextRealLon;
        idleLat = nextRealLat;
      }
    } else {
      hasInitState = true;
      wasConnected = nextConnected;
      if (nextConnected) {
        camLon = nextLon;
        camLat = nextLat;
        camZoom = 1.55;
        connectMix = 1;
      } else {
        camLon = nextRealLon;
        camLat = nextRealLat;
        idleLon = nextRealLon;
        idleLat = nextRealLat;
        camZoom = 1.18;
        connectMix = 0;
      }
    }

    activeState = {
      connected: nextConnected,
      label: nextLabel,
      country: next.country || hint.country || "",
      countryCode: nextCode,
      lat: nextLat,
      lon: nextLon,
      hasHomeLocation: nextHasHome,
      realCountry: nextRealCountry,
      realCountryCode: nextRealCode,
      realLat: nextRealLat,
      realLon: nextRealLon,
      idleNodes: Array.isArray(next.idleNodes) ? next.idleNodes : activeState.idleNodes,
      secondaryNodes: Array.isArray(next.secondaryNodes) ? next.secondaryNodes : activeState.secondaryNodes,
      onSelectProfile: typeof next.onSelectProfile === "function" ? next.onSelectProfile : activeState.onSelectProfile
    };
    const cv = document.querySelector(".globe-canvas");
    if (cv && typeof cv._rpWake === "function") cv._rpWake();
  }

  function redraw() {
    if (typeof activeWake === "function") {
      activeWake();
      return;
    }
    const cv = document.querySelector(".globe-canvas");
    if (cv && typeof cv._rpWake === "function") cv._rpWake();
  }

  function unmount() {
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
    if (typeof cleanupMount === "function") {
      const fn = cleanupMount;
      cleanupMount = null;
      fn();
    }
    activeWake = null;
    isDragging = false;
  }

  return {mount, update, redraw, unmount, coordsForName, countryFlag};
})();
