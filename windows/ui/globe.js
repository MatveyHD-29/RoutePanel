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
  let mounted = false;
  let cleanupMount = null;
  let activeWake = null;
  // Camera zoom factors (tweak CONNECTED_ZOOM to adjust zoom-in strength on connect)
  const IDLE_ZOOM = 1.0;          // full overview of home country inside card margins
  const CONNECTED_ZOOM = 1.42;    // noticeable zoom-in toward connected VPN country (1.32–1.50x)

  let camLon = NEUTRAL_LOC.lon, camLat = NEUTRAL_LOC.lat, camZoom = IDLE_ZOOM, connectMix = 0, pulsePhase = 0;
  let idleLon = NEUTRAL_LOC.lon, idleLat = NEUTRAL_LOC.lat, isDragging = false, dragMoved = false, downX = 0, downY = 0, lastX = 0, lastY = 0;
  let wasConnected = false;
  let hasInitState = false;
  // Snappy symmetric transition timing & surgical glitch tuning constants
  const GLITCH_MS = 390;          // readable surgical rift pulse (360–420 ms)
  const GLITCH_TUNING = {
    stepMs: 36,                   // stepped cadence per burst
    holdRatio: 0.28,              // keep full/high intensity for first 28% (~109 ms)
    decayPower: 1.3,              // smooth ease-out (1 - k)^1.3 after impulse hold
    sliceMin: 2,                  // min horizontal clip slices with X-shift & chromatic contour split
    sliceMax: 4,                  // max horizontal clip slices (rest of globe stays crisp)
    sliceHeightMin: 6,            // min horizontal slice height (px)
    sliceHeightMax: 16,           // max horizontal slice height (px)
    minShiftX: 4,                 // min horizontal X-shift inside slices (px)
    maxShiftX: 7.5,               // max horizontal X-shift inside slices (px, ~6–8 px)
    contourAlphaCyan: 0.50,       // chromatic cyan contour split inside slices (0.42–0.55)
    contourAlphaWhite: 0.42,      // chromatic white contour split inside slices (0.42–0.55)
    lineMin: 3,                   // min fine horizontal scanlines
    lineMax: 5,                   // max fine horizontal scanlines (~3–5 total)
    lineAlphaWhite: 0.44,         // white scanline peak opacity (0.35–0.50)
    lineAlphaCyan: 0.58,          // cyan scanline peak opacity (0.45–0.65)
    edgeExtendMin: 6,             // min soft overhang past sphere rim (px)
    edgeExtendMax: 14,            // max soft overhang past sphere rim (px)
    rimAlpha: 0.36                // subtle rim glint on glitch peak
  };
  const BREAK_MS = 24;            // crisp short clean break
  const CONNECT_FLY_MS = 780;     // smooth ease-in-out rotation & zoom-in to VPN country (700–850 ms)
  const DISCONNECT_FLY_MS = 760;  // smooth ease-in-out pullback & zoom-out to home country (700–850 ms)
  const REVEAL_SCRAMBLE_MS = 160; // self-contained arrival pill scramble
  const REVEAL_RADAR_MS = 480;    // concentric radar wave impulse after landing

  // Symmetric phases:
  // Connect / Switch: "conn_glitch" -> "conn_break" -> "conn_fly" -> "reveal" -> "idle"
  // Disconnect:       "disc_fly"    -> "disc_glitch" -> "disc_break" -> "idle" (instant base return)
  let phase = "idle";
  let phaseToken = 0;
  let glitchSyncedToken = -1;
  let phaseStart = 0;
  let revealStart = 0;
  let revealEnd = 0;
  let revealScramble = null;
  let revealScrambleText = "";
  let departState = null;
  let lastTargetKey = "";

  function prefersReducedMotion() {
    return Boolean(
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches
    );
  }

  let glitchStart = 0;
  let glitchEnd = 0;
  let glitchDuration = 0;
  let glitchScratch = null;
  let flyStart = 0;
  let flyEnd = 0;
  let flyDuration = 0;
  let flyFromLon = NEUTRAL_LOC.lon;
  let flyFromLat = NEUTRAL_LOC.lat;
  let flyFromZoom = IDLE_ZOOM;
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

  function easeOutCubic(t) {
    return 1 - Math.pow(1 - t, 3);
  }

  function easeInOutCubic(t) {
    return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
  }

  function findActivePingMs(state) {
    if (!state) return 0;
    if (typeof state.pingMs === "number" && state.pingMs > 0) return Math.round(state.pingMs);
    const nodes = Array.isArray(state.idleNodes) ? state.idleNodes : [];
    const code = (state.countryCode || "").toUpperCase();
    const label = state.label || "";
    let match = nodes.find(n => n.selected && n.pingMs > 0);
    if (!match && label) match = nodes.find(n => n.label === label && n.pingMs > 0);
    if (!match && code) match = nodes.find(n => (n.code || "").toUpperCase() === code && n.pingMs > 0);
    return match ? Math.round(match.pingMs) : 0;
  }

  function formatActivePillText(state, fallbackCountryName) {
    const code = (state.countryCode || "").toUpperCase();
    const country = state.country || fallbackCountryName || code;
    const pingMs = findActivePingMs(state);
    if (pingMs > 0) {
      return `${code || country} · ${pingMs} ms`;
    }
    return country;
  }

  function formatRealPillText(state) {
    return state.realCountry || "";
  }

  const SCRAMBLE_GLYPHS = ["·", ":", "/", "_", "-", "0", "1", "a", "c", "e", "o", "x"];
  const SCRAMBLE_ALNUM = /[\p{L}\p{N}]/u;

  function createLocalScramble(rawText, durationMs) {
    const text = String(rawText == null ? "" : rawText);
    const chars = [...text];
    const duration = Math.min(160, Math.max(120, Math.round(durationMs || REVEAL_SCRAMBLE_MS)));
    const reduced = prefersReducedMotion();
    if (reduced || !chars.length || !SCRAMBLE_ALNUM.test(text)) {
      return { text, duration, sample: () => [{ text, glyph: false }] };
    }

    const len = chars.length;
    const lastIdx = Math.max(1, len - 1);
    const focals = [
      Math.floor(Math.random() * Math.max(1, Math.round(len * 0.25))),
      len - 1 - Math.floor(Math.random() * Math.max(1, Math.round(len * 0.25)))
    ];
    if (len >= 9) {
      focals.push(Math.round(lastIdx * (Math.random() < 0.5 ? 0.3 : 0.68)));
    }
    const clusterSize = Math.random() < 0.5 ? 2 : 3;
    const clusterJitter = Array.from({ length: Math.ceil(len / clusterSize) }, () => (Math.random() - 0.5) * 0.16);
    const dists = chars.map((_, i) => Math.min(...focals.map(f => Math.abs(i - f))));
    const maxDist = Math.max(1, ...dists);
    const thresholds = chars.map((ch, i) => {
      if (ch === " " || ch === "·" || ch === ":" || ch === "," || ch === "°" || ch === "—") return 0;
      const norm = dists[i] / maxDist;
      if (dists[i] <= 0.75 || norm <= 0.16) return 0;
      const cj = clusterJitter[Math.floor(i / clusterSize)];
      return Math.min(0.95, Math.max(0.08, 0.14 + norm * 0.72 + cj));
    });

    const stepMs = 38;
    let lastStepIdx = -1;
    let cachedRuns = null;

    function sample(progress, elapsedMs) {
      const p = Math.max(0, Math.min(1, progress));
      if (p >= 1) return [{ text, glyph: false }];
      const stepIdx = typeof elapsedMs === "number" ? Math.floor(elapsedMs / stepMs) : -1;
      if (stepIdx >= 0 && stepIdx === lastStepIdx && cachedRuns) return cachedRuns;
      const runs = [];
      let plainBuf = "";
      let glyphBuf = "";
      const flushPlain = () => { if (plainBuf) { runs.push({ text: plainBuf, glyph: false }); plainBuf = ""; } };
      const flushGlyph = () => { if (glyphBuf) { runs.push({ text: glyphBuf, glyph: true }); glyphBuf = ""; } };
      for (let i = 0; i < len; i++) {
        if (p >= thresholds[i]) {
          flushGlyph();
          plainBuf += chars[i];
        } else {
          flushPlain();
          glyphBuf += SCRAMBLE_GLYPHS[Math.floor(Math.random() * SCRAMBLE_GLYPHS.length)];
        }
      }
      flushGlyph();
      flushPlain();
      if (stepIdx >= 0) {
        lastStepIdx = stepIdx;
        cachedRuns = runs;
      }
      return runs;
    }

    return { text, duration, sample };
  }

  function startArrivalScramble(text) {
    const clean = String(text || "").trim();
    revealScrambleText = clean;
    revealScramble = clean ? createLocalScramble(clean, REVEAL_SCRAMBLE_MS) : null;
  }

  function drawPillText(ctx, finalText, x, y, color, scrambleRuns) {
    if (!scrambleRuns || (scrambleRuns.length === 1 && !scrambleRuns[0].glyph)) {
      ctx.fillStyle = color;
      ctx.fillText(finalText, x, y);
      return;
    }
    const origChars = [...finalText];
    let charIdx = 0;
    let cursorX = x;
    ctx.save();
    const baseAlpha = ctx.globalAlpha;
    for (let r = 0; r < scrambleRuns.length; r++) {
      const run = scrambleRuns[r];
      const runChars = [...run.text];
      ctx.fillStyle = color;
      ctx.globalAlpha = run.glyph ? baseAlpha * 0.48 : baseAlpha;
      for (let c = 0; c < runChars.length; c++) {
        const ch = runChars[c];
        const refCh = origChars[charIdx] != null ? origChars[charIdx] : ch;
        const adv = ctx.measureText(refCh).width;
        if (run.glyph) {
          const gw = ctx.measureText(ch).width;
          ctx.fillText(ch, cursorX + (adv - gw) * 0.5, y);
        } else {
          ctx.fillText(ch, cursorX, y);
        }
        cursorX += adv;
        charIdx++;
      }
    }
    ctx.restore();
  }

  function drawRadarImpulse(ctx, x, y, elapsedMs, dark, isNeutral) {
    if (elapsedMs < 0 || elapsedMs > REVEAL_RADAR_MS) return;
    const rings = [0, 130];
    const span = REVEAL_RADAR_MS - 130;
    for (let i = 0; i < rings.length; i++) {
      const t = (elapsedMs - rings[i]) / span;
      if (t <= 0 || t >= 1) continue;
      const eased = easeOutCubic(t);
      const r = 6 + eased * (i === 0 ? 32 : 24);
      const alpha = (1 - eased) * (i === 0 ? 0.72 : 0.46);
      ctx.beginPath();
      ctx.arc(x, y, r, 0, Math.PI * 2);
      ctx.lineWidth = i === 0 ? 1.8 : 1.2;
      if (isNeutral) {
        ctx.strokeStyle = dark
          ? `rgba(203, 213, 225, ${alpha.toFixed(3)})`
          : `rgba(71, 85, 105, ${alpha.toFixed(3)})`;
      } else {
        ctx.strokeStyle = dark
          ? `rgba(96, 165, 250, ${alpha.toFixed(3)})`
          : `rgba(37, 99, 235, ${alpha.toFixed(3)})`;
      }
      ctx.stroke();
    }
  }

  function snapshotDepartState(prev) {
    return {
      connected: prev.connected,
      countryCode: prev.countryCode,
      country: prev.country,
      label: prev.label,
      lat: prev.lat,
      lon: prev.lon,
      hasHomeLocation: prev.hasHomeLocation,
      realCountry: prev.realCountry,
      realCountryCode: prev.realCountryCode,
      realLat: prev.realLat,
      realLon: prev.realLon,
      pingMs: prev.pingMs,
      secondaryNodes: Array.isArray(prev.secondaryNodes) ? prev.secondaryNodes.slice() : [],
      pillText: prev.connected
        ? formatActivePillText(prev, countryByCode.get((prev.countryCode || "").toUpperCase())?.name || "")
        : formatRealPillText(prev)
    };
  }

  function buildTargetKey(connected, code, label, lat, lon) {
    if (!connected) return "OFF";
    return `ON|${(code || "").toUpperCase()}|${label || ""}|${Math.round(lat * 20)}|${Math.round(lon * 20)}`;
  }

  function resetPhaseState() {
    phase = "idle";
    phaseStart = 0;
    glitchStart = 0;
    glitchDuration = 0;
    glitchEnd = 0;
    flyStart = 0;
    flyDuration = 0;
    flyEnd = 0;
    revealStart = 0;
    revealEnd = 0;
    revealScramble = null;
    revealScrambleText = "";
    departState = null;
  }

  function startConnectSequence(prevSnapshot, nextLon, nextLat) {
    phaseToken++;
    if (prefersReducedMotion()) {
      resetPhaseState();
      if (typeof nextLon === "number" && typeof nextLat === "number") {
        camLon = nextLon;
        camLat = nextLat;
      }
      camZoom = CONNECTED_ZOOM;
      connectMix = 1;
      return;
    }
    const now = performance.now();
    // Freeze departing visual state so Step 1 glitches in place on current coordinates
    departState = prevSnapshot || snapshotDepartState(activeState);
    flyFromLon = camLon;
    flyFromLat = camLat;
    flyFromZoom = camZoom;
    flyFromMix = connectMix;

    // Step 1: glitch in place -> Step 2: clean break -> Step 3: single fly & zoom-in -> instant reveal
    phase = "conn_glitch";
    phaseStart = now;
    glitchStart = now;
    glitchDuration = GLITCH_MS;
    glitchEnd = now + GLITCH_MS;

    flyStart = 0;
    flyDuration = 0;
    flyEnd = 0;
    revealStart = 0;
    revealEnd = 0;
    revealScramble = null;
    revealScrambleText = "";
  }

  function startDisconnectSequence(prevSnapshot) {
    phaseToken++;
    if (prefersReducedMotion()) {
      resetPhaseState();
      camLon = idleLon;
      camLat = idleLat;
      camZoom = IDLE_ZOOM;
      connectMix = 0;
      return;
    }
    const now = performance.now();
    departState = prevSnapshot || snapshotDepartState(activeState);
    flyFromLon = camLon;
    flyFromLat = camLat;
    flyFromZoom = camZoom;
    flyFromMix = connectMix;

    // Step 1: zoom-out/rollback -> Step 2: glitch -> Step 3: clean break -> instant base return
    phase = "disc_fly";
    phaseStart = now;
    flyStart = now;
    flyDuration = DISCONNECT_FLY_MS;
    flyEnd = now + DISCONNECT_FLY_MS;

    glitchStart = 0;
    glitchDuration = 0;
    glitchEnd = 0;
    revealStart = 0;
    revealEnd = 0;
    revealScramble = null;
    revealScrambleText = "";
  }

  function traceAllContours(targetCtx, radius, cx, cy, rotLonRad, sinRLat, cosRLat) {
    for (let i = 0; i < preparedCountries.length; i++) {
      const rings = preparedCountries[i].rings;
      for (let r = 0; r < rings.length; r++) {
        traceRingClipped(targetCtx, rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat);
      }
    }
  }

  function computeGlitchIntensity(now) {
    if (now >= glitchEnd || glitchDuration <= 0) return 0;
    const progress = Math.max(0, Math.min(1, (now - glitchStart) / glitchDuration));
    const hold = GLITCH_TUNING.holdRatio;
    // Hold full/high intensity across first ~28% (~109 ms), then smooth ease-out (1 - k)^1.3
    if (progress <= hold) {
      return 0.94 + 0.06 * Math.sin((progress / hold) * Math.PI);
    }
    const decayT = (progress - hold) / Math.max(0.01, 1 - hold);
    return Math.max(0, Math.pow(1 - decayT, GLITCH_TUNING.decayPower));
  }

  function applyCanvasGlitch(ctx, canvas, width, height, dpr, cx, cy, radius, rotLonRad, sinRLat, cosRLat, now, dark) {
    if (now >= glitchEnd || glitchDuration <= 0 || !canvas || canvas.width < 2 || canvas.height < 2) return;
    const intensity = computeGlitchIntensity(now);
    if (intensity <= 0.015) return;

    const T = GLITCH_TUNING;
    const step = Math.floor((now - glitchStart) / T.stepMs) + 1;
    const rand = (seed) => {
      const x = Math.sin(step * 127.1 + seed * 311.7) * 43758.5453;
      return x - Math.floor(x);
    };

    try {
      ctx.save();

      // 1. Snapshot clean globe and apply X-shift + subtle chromatic contour split ONLY inside 2–4 narrow horizontal bands
      if (!glitchScratch) {
        glitchScratch = document.createElement("canvas");
      }
      if (glitchScratch.width !== canvas.width || glitchScratch.height !== canvas.height) {
        glitchScratch.width = canvas.width;
        glitchScratch.height = canvas.height;
      }

      const sliceCount = intensity > 0.35 ? T.sliceMax : T.sliceMin;
      const slices = [];
      const gTop = Math.max(0, cy - radius * 0.90);
      const gHeight = Math.min(height - gTop, radius * 1.80);
      for (let i = 0; i < sliceCount; i++) {
        const bandNorm = (i + 0.18 + rand(i * 5 + 1) * 0.64) / sliceCount;
        const syCss = gTop + gHeight * bandNorm;
        const shCss = (T.sliceHeightMin + rand(i * 5 + 2) * (T.sliceHeightMax - T.sliceHeightMin)) * (0.65 + 0.35 * intensity);
        const dir = rand(i * 5 + 3) < 0.5 ? -1 : 1;
        const dxCss = dir * (T.minShiftX + rand(i * 5 + 4) * (T.maxShiftX - T.minShiftX)) * intensity;
        slices.push({ syCss, shCss, dxCss });
      }

      if (glitchScratch.width >= 2 && glitchScratch.height >= 2) {
        const gCtx = glitchScratch.getContext("2d");
        if (gCtx) {
          gCtx.setTransform(1, 0, 0, 1, 0, 0);
          gCtx.clearRect(0, 0, glitchScratch.width, glitchScratch.height);
          gCtx.drawImage(canvas, 0, 0);

          // Clip horizontally shifted slices strictly to the sphere so the rest of the globe remains untouched
          ctx.save();
          ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
          ctx.beginPath();
          ctx.arc(cx, cy, radius, 0, Math.PI * 2);
          ctx.clip();

          ctx.setTransform(1, 0, 0, 1, 0, 0);
          for (let i = 0; i < slices.length; i++) {
            const sl = slices[i];
            const sy = Math.max(0, Math.min(canvas.height - 1, Math.round(sl.syCss * dpr)));
            const sh = Math.max(1, Math.min(canvas.height - sy, Math.round(sl.shCss * dpr)));
            if (sh < 1 || sy >= canvas.height) continue;
            const dx = Math.round(sl.dxCss * dpr);
            ctx.drawImage(glitchScratch, 0, sy, canvas.width, sh, dx, sy, canvas.width, sh);
          }
          ctx.restore();
        }
      }

      // Localized chromatic contour split strictly inside those 2–4 horizontal clip bands (never full-globe doubling)
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      if (preparedCountries.length > 0 && slices.length > 0) {
        const usePath2D = typeof Path2D === "function";
        let contourPath = null;
        if (usePath2D) {
          contourPath = new Path2D();
          traceAllContours(contourPath, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
        }

        const strokeBandContours = (dx, strokeStyle, lineWidth) => {
          ctx.save();
          if (dx) ctx.translate(dx, 0);
          ctx.strokeStyle = strokeStyle;
          ctx.lineWidth = lineWidth;
          ctx.lineJoin = "round";
          if (contourPath) {
            ctx.stroke(contourPath);
          } else {
            ctx.beginPath();
            traceAllContours(ctx, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
            ctx.stroke();
          }
          ctx.restore();
        };

        const cyanStroke = dark
          ? `rgba(56, 189, 248, ${(T.contourAlphaCyan * intensity).toFixed(3)})`
          : `rgba(14, 165, 233, ${(T.contourAlphaCyan * intensity).toFixed(3)})`;
        const whiteStroke = dark
          ? `rgba(240, 249, 255, ${(T.contourAlphaWhite * intensity).toFixed(3)})`
          : `rgba(255, 255, 255, ${(T.contourAlphaWhite * intensity).toFixed(3)})`;

        ctx.save();
        ctx.beginPath();
        ctx.arc(cx, cy, radius, 0, Math.PI * 2);
        ctx.clip();

        for (let i = 0; i < slices.length; i++) {
          const sl = slices[i];
          ctx.save();
          ctx.beginPath();
          ctx.rect(cx - radius, sl.syCss, radius * 2, sl.shCss);
          ctx.clip();
          strokeBandContours(sl.dxCss, cyanStroke, 0.95);
          strokeBandContours(-sl.dxCss * 0.65, whiteStroke, 0.85);
          ctx.restore();
        }
        ctx.restore();
      }

      // 2. Subtle outer sphere rim glint on peak
      ctx.beginPath();
      ctx.arc(cx, cy, radius, 0, Math.PI * 2);
      ctx.lineWidth = 1.1;
      ctx.strokeStyle = dark
        ? `rgba(186, 230, 253, ${(T.rimAlpha * intensity).toFixed(3)})`
        : `rgba(14, 165, 233, ${(T.rimAlpha * intensity).toFixed(3)})`;
      ctx.stroke();

      // 3. 3–5 fine horizontal scanlines of varied length & 1–1.5px weight with soft faded ends and restrained overhang (6–14px)
      ctx.save();
      ctx.beginPath();
      ctx.rect(0, 0, width, height);
      ctx.clip();
      const lineCount = intensity > 0.42 ? T.lineMax : T.lineMin;
      for (let j = 0; j < lineCount; j++) {
        const yNorm = (j + 0.20 + rand(60 + j) * 0.60) / lineCount;
        const sy = cy - radius * 0.84 + yNorm * (radius * 1.68);
        const dy = sy - cy;
        const chordHalf = Math.sqrt(Math.max(0, radius * radius - dy * dy));
        if (chordHalf < 18) continue;

        const lh = j === 0 && intensity > 0.55 ? 1.5 : 1.0;
        const extendSide = rand(40 + j) < 0.5 ? -1 : 1;
        const ext = (T.edgeExtendMin + rand(50 + j) * (T.edgeExtendMax - T.edgeExtendMin)) * intensity;
        const spanFrac = 0.42 + rand(70 + j) * 0.44;
        const segLen = chordHalf * 2 * spanFrac;

        let sx, ex;
        if (extendSide < 0) {
          sx = Math.max(4, cx - chordHalf - ext);
          ex = Math.min(width - 4, sx + segLen);
        } else {
          ex = Math.min(width - 4, cx + chordHalf + ext);
          sx = Math.max(4, ex - segLen);
        }
        if (ex <= sx + 14) continue;

        const isWhite = j % 2 === 0;
        const peakAlpha = (isWhite ? T.lineAlphaWhite : T.lineAlphaCyan) * intensity;
        const rgb = isWhite
          ? (dark ? "240, 249, 255" : "255, 255, 255")
          : (dark ? "56, 189, 248" : "14, 165, 233");

        const grad = ctx.createLinearGradient(sx, 0, ex, 0);
        grad.addColorStop(0, `rgba(${rgb}, 0)`);
        grad.addColorStop(0.16, `rgba(${rgb}, ${peakAlpha.toFixed(3)})`);
        grad.addColorStop(0.84, `rgba(${rgb}, ${peakAlpha.toFixed(3)})`);
        grad.addColorStop(1, `rgba(${rgb}, 0)`);

        ctx.fillStyle = grad;
        ctx.fillRect(sx, sy, ex - sx, lh);
      }
      ctx.restore();

      ctx.restore();
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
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
    // Preserve active transition when Home re-renders and swaps in a fresh <canvas>
    unmount(true);
    if (!canvas || !panel || !canvas.isConnected || !panel.isConnected) return;
    mounted = true;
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
      if (!mounted || !canvas.isConnected) return;
      forceRepaint = true;
      if (!rafId && !(document.hidden || window.__rpWindowHidden)) {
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
      if (phase !== "idle") {
        phaseToken++;
        resetPhaseState();
      }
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
      if (mounted && !(document.hidden || window.__rpWindowHidden) && !rafId && canvas.isConnected) {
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
      if (!mounted || !canvas.isConnected) {
        // Detached old canvas during Home re-render must NOT abort an active glitch/fly sequence
        unmount(true);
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
      const reduced = prefersReducedMotion();
      if (reduced && phase !== "idle") {
        phaseToken++;
        resetPhaseState();
      }
      // If a fresh <canvas> just mounted mid-startup of a glitch phase, align start to first visible frame
      if (!reduced && (phase === "conn_glitch" || phase === "disc_glitch") && glitchSyncedToken !== phaseToken && now - phaseStart < 90) {
        glitchSyncedToken = phaseToken;
        phaseStart = now;
        glitchStart = now;
        glitchDuration = GLITCH_MS;
        glitchEnd = now + GLITCH_MS;
      }
      // Advance symmetric state machine:
      // Connect / Switch: conn_glitch -> conn_break -> conn_fly -> reveal -> idle
      // Disconnect:       disc_fly    -> disc_glitch -> disc_break -> idle
      const frameToken = phaseToken;
      if (!isDragging && !reduced && phase !== "idle") {
        if (phase === "conn_glitch" && now - phaseStart >= GLITCH_MS) {
          glitchEnd = 0;
          phase = "conn_break";
          phaseStart = now;
        } else if (phase === "conn_break" && now - phaseStart >= BREAK_MS) {
          phase = "conn_fly";
          phaseStart = now;
          flyStart = now;
          flyDuration = CONNECT_FLY_MS;
          flyEnd = now + CONNECT_FLY_MS;
          flyFromLon = camLon;
          flyFromLat = camLat;
          flyFromZoom = camZoom;
          flyFromMix = connectMix;
        } else if (phase === "conn_fly" && now - phaseStart >= CONNECT_FLY_MS) {
          camLon = activeState.lon;
          camLat = activeState.lat;
          camZoom = CONNECTED_ZOOM;
          connectMix = 1;
          flyEnd = 0;
          phase = "reveal";
          phaseStart = now;
          revealStart = now;
          revealEnd = now + REVEAL_RADAR_MS;
        } else if (phase === "reveal" && now >= revealEnd) {
          if (frameToken === phaseToken) {
            phase = "idle";
            departState = null;
            revealScramble = null;
            revealScrambleText = "";
          }
        } else if (phase === "disc_fly" && now - phaseStart >= DISCONNECT_FLY_MS) {
          camLon = idleLon;
          camLat = idleLat;
          camZoom = IDLE_ZOOM;
          connectMix = 0;
          flyEnd = 0;
          phase = "disc_glitch";
          phaseStart = now;
          glitchStart = now;
          glitchDuration = GLITCH_MS;
          glitchEnd = now + GLITCH_MS;
          glitchSyncedToken = phaseToken;
        } else if (phase === "disc_glitch" && now - phaseStart >= GLITCH_MS) {
          glitchEnd = 0;
          phase = "disc_break";
          phaseStart = now;
        } else if (phase === "disc_break" && now - phaseStart >= BREAK_MS) {
          if (frameToken === phaseToken) {
            phase = "idle";
            departState = null;
            revealScramble = null;
            revealScrambleText = "";
          }
        }
      }

      const isGlitching = !reduced && (phase === "conn_glitch" || phase === "disc_glitch") && now < glitchEnd;
      const isBreaking = !reduced && (phase === "conn_break" || phase === "disc_break");
      const isFlying = !reduced && (phase === "conn_fly" || phase === "disc_fly") && !isDragging;
      const isRevealing = !reduced && phase === "reveal";
      const inPreFly = phase === "conn_glitch" || phase === "conn_break";
      const inDiscPost = phase === "disc_glitch" || phase === "disc_break";
      const inDiscSeq = phase === "disc_fly" || inDiscPost;
      const inTransition = phase !== "idle" && phase !== "reveal";
      const activeFlyDuration = phase === "disc_fly" ? DISCONNECT_FLY_MS : CONNECT_FLY_MS;
      const targetLonPreview = activeState.connected ? activeState.lon : idleLon;
      const targetLatPreview = activeState.connected ? activeState.lat : idleLat;
      const movingFast = forceRepaint || isGlitching || isBreaking || isFlying || isRevealing ||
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
        if (!reduced) {
          pulsePhase += 0.024 * dtScale;
        }

        const connected = activeState.connected;
        // On disconnect, smoothly fly focus back to home location
        if (wasConnected && !connected) {
          idleLon = activeState.realLon;
          idleLat = activeState.realLat;
        }
        wasConnected = connected;

        const targetLon = connected ? activeState.lon : idleLon;
        const targetLat = connected ? activeState.lat : idleLat;
        const targetZoom = connected ? CONNECTED_ZOOM : IDLE_ZOOM;
        const targetMix = connected ? 1 : 0;

        // Single shared opacity driver per phase: departing country + dot + pill fade/strobe together
        let departFade = 0;
        if (phase === "conn_glitch") {
          const gp = Math.max(0, Math.min(1, (now - phaseStart) / GLITCH_MS));
          const gStep = Math.floor((now - glitchStart) / 26) + 1;
          departFade = gp <= 0.76
            ? (gStep % 3 === 0 ? 0.82 : 1)
            : Math.max(0.22, 1 - ((gp - 0.76) / 0.24) * 0.78);
        }

        // Camera control strictly respects symmetric phases:
        // - conn_glitch / conn_break: locked at departure coordinates
        // - conn_fly: smooth zoom-in rotation to target VPN country (zero glitch)
        // - disc_fly: smooth zoom-out rollback to base overview (zero glitch)
        // - disc_glitch / disc_break: locked at base overview
        // - reveal / idle: locked at target or tracking user drag
        if (reduced) {
          camLon = targetLon;
          camLat = targetLat;
          camZoom = targetZoom;
          connectMix = targetMix;
        } else if (inPreFly) {
          camLon = flyFromLon;
          camLat = flyFromLat;
          camZoom = flyFromZoom;
          connectMix = flyFromMix;
        } else if (isFlying) {
          const flyT = Math.max(0, Math.min(1, (now - phaseStart) / activeFlyDuration));
          const flyEase = easeInOutCubic(flyT);
          camLon = lerpAngle(flyFromLon, targetLon, flyEase);
          camLat = flyFromLat + (targetLat - flyFromLat) * flyEase;
          camZoom = flyFromZoom + (targetZoom - flyFromZoom) * flyEase;
          connectMix = flyFromMix + (targetMix - flyFromMix) * flyEase;
        } else if (inDiscPost) {
          camLon = idleLon;
          camLat = idleLat;
          camZoom = IDLE_ZOOM;
          connectMix = 0;
        } else if (isRevealing) {
          camLon = targetLon;
          camLat = targetLat;
          camZoom = targetZoom;
          connectMix = targetMix;
        } else {
          const k = 1 - Math.pow(1 - 0.115, dtScale);
          const km = 1 - Math.pow(1 - 0.13, dtScale);
          camLon = lerpAngle(camLon, targetLon, k);
          camLat += (targetLat - camLat) * k;
          camZoom += (targetZoom - camZoom) * k;
          connectMix += (targetMix - connectMix) * km;
        }

        const narrowPadX = width < 560 ? Math.max(14, width * 0.055) : 14;
        const narrowPadY = height < 420 ? Math.max(14, height * 0.055) : 14;
        const maxRadiusX = Math.max(40, width * 0.5 - narrowPadX);
        const maxRadiusY = Math.max(40, height * 0.5 - narrowPadY);
        const fitRadius = Math.min(Math.min(width, height) * 0.44, maxRadiusX, maxRadiusY);
        const radius = fitRadius * camZoom;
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
        // Strictly mutually exclusive single state across glitch/break/fly/rollback (zero old+new overlap)
        const renderState = (inPreFly || phase === "disc_fly") && departState ? departState : activeState;
        const activeCode = (renderState.countryCode || "").toUpperCase();
        const realCode = ((phase === "disc_fly" ? activeState.realCountryCode : renderState.realCountryCode) || renderState.realCountryCode || "").toUpperCase();
        const offCode = realCode || activeCode;
        // Secondary countries use the exact same renderState and activeHl visibility cycle as primary (no transition delay)
        const secondaryList = renderState.connected && Array.isArray(renderState.secondaryNodes) ? renderState.secondaryNodes : [];
        const secondaryCodes = new Set(secondaryList.map(s => (s.countryCode || "").toUpperCase()).filter(c => c && c !== activeCode));

        // ONE shared reveal/opacity state drives BOTH the country highlight AND its dot + capsule pill:
        // - conn_glitch: ONLY departState (country + dot + pill share departFade)
        // - conn_break: clean neutral frame (activeHl = 0, realHl = 0)
        // - conn_fly: ONLY activeState (country + dot + pill fade in 0 -> 1 together with smooth ease-in-out)
        // - disc_fly: departing VPN fades out smoothly across first ~65%, then home country rises smoothly into disc_glitch (zero dark gap)
        // - disc_glitch: ONLY home location (strobing cleanly with glitch)
        // - disc_break: ONLY home location at 1
        // - reveal / idle: settled state at 1
        const discGlitchProgress = phase === "disc_glitch"
          ? Math.max(0, Math.min(1, (now - glitchStart) / Math.max(1, glitchDuration || GLITCH_MS)))
          : 0;
        // Single shared reveal curve for home country + neighbor pins exiting disc_glitch synchronously
        const discHomeReveal = phase === "disc_glitch"
          ? easeOutCubic(Math.min(1, Math.max(0, (discGlitchProgress - 0.24) / 0.68)))
          : 0;

        let realHl = 0;
        let activeHl = 0;
        if (phase === "conn_glitch") {
          if (renderState.connected) activeHl = departFade;
          else realHl = departFade;
        } else if (phase === "conn_break") {
          activeHl = 0;
          realHl = 0;
        } else if (phase === "conn_fly") {
          activeHl = easeInOutCubic(Math.max(0, Math.min(1, (now - phaseStart) / CONNECT_FLY_MS)));
          realHl = 0;
        } else if (phase === "disc_fly") {
          const dFlyT = Math.max(0, Math.min(1, (now - phaseStart) / DISCONNECT_FLY_MS));
          activeHl = renderState.connected ? Math.max(0, 1 - easeInOutCubic(Math.min(1, dFlyT / 0.72))) : 0;
          realHl = 0;
        } else if (phase === "disc_glitch") {
          activeHl = 0;
          realHl = discHomeReveal;
        } else if (phase === "disc_break") {
          activeHl = 0;
          realHl = 1;
        } else {
          activeHl = activeState.connected ? connectMix : 0;
          realHl = activeState.connected ? 0 : Math.max(0, 1 - connectMix);
        }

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
          const isActivePoly = activeHl > 0.02 && activeCode && c.code === activeCode;
          const isRealPoly = realHl > 0.02 && offCode && c.code === offCode;
          if (isActivePoly) activeCountryObj = c;
          if (isRealPoly) realCountryObj = c;
          if (isActivePoly || isRealPoly) continue;
          if (activeHl > 0.02 && secondaryCodes.has(c.code)) {
            secondaryCountryObjs.push(c);
            continue;
          }
          for (let r = 0; r < c.rings.length; r++) {
            traceRingClipped(ctx, c.rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          }
        }
        ctx.fill();
        if (isGlitching) {
          const gPeak = computeGlitchIntensity(now);
          ctx.save();
          ctx.globalAlpha = Math.max(0.65, 1 - 0.30 * gPeak);
          ctx.stroke();
          ctx.restore();
        } else {
          ctx.stroke();
        }

        // 1b. Highlight real user location (or selected country fallback) when disconnected
        if (realCountryObj && realHl > 0.02) {
          if (traceCountry(ctx, realCountryObj, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
            ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
            ctx.fill();
            ctx.strokeStyle = dark ? "#141923" : "#e7ecf2";
            ctx.lineWidth = 0.75;
            ctx.stroke();
            if (realHl > 0.02) {
              ctx.fillStyle = dark
                ? `rgba(125, 149, 184, ${(0.52 * realHl).toFixed(3)})`
                : `rgba(71, 85, 105, ${(0.38 * realHl).toFixed(3)})`;
              ctx.fill();
              ctx.lineWidth = 1.45;
              ctx.strokeStyle = dark
                ? `rgba(226, 232, 240, ${(0.88 * realHl).toFixed(3)})`
                : `rgba(51, 65, 85, ${(0.84 * realHl).toFixed(3)})`;
              ctx.stroke();
            }
          }
        }

        // 2. Highlight connected primary country (primary blue #3b82f6) + secondary rule-group countries (cyan/teal)
        if (activeCountryObj && activeHl > 0.02) {
          if (traceCountry(ctx, activeCountryObj, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
            if (activeCountryObj !== realCountryObj) {
              ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
              ctx.fill();
              ctx.strokeStyle = dark ? "#141923" : "#e7ecf2";
              ctx.lineWidth = 0.75;
              ctx.stroke();
            }
            if (activeHl > 0.02) {
              ctx.fillStyle = dark
                ? `rgba(59, 130, 246, ${(0.62 * activeHl).toFixed(3)})`
                : `rgba(37, 99, 235, ${(0.48 * activeHl).toFixed(3)})`;
              ctx.fill();
              ctx.lineWidth = 1.45;
              ctx.strokeStyle = dark
                ? `rgba(96, 165, 250, ${(0.96 * activeHl).toFixed(3)})`
                : `rgba(37, 99, 235, ${(0.92 * activeHl).toFixed(3)})`;
              ctx.stroke();
            }
          }
        }
        for (const sc of secondaryCountryObjs) {
          if (traceCountry(ctx, sc, radius, cx, cy, rotLonRad, sinRLat, cosRLat)) {
            ctx.fillStyle = dark ? "#2a3344" : "#c5cdd8";
            ctx.fill();
            ctx.strokeStyle = dark ? "#141923" : "#e7ecf2";
            ctx.lineWidth = 0.75;
            ctx.stroke();
            const secMatch = secondaryList.find(s => (s.countryCode || "").toUpperCase() === sc.code);
            let scEdgeFade = 1;
            if (secMatch) {
              const spt = project(secMatch.lat, secMatch.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
              scEdgeFade = Math.max(0, Math.min(1, (spt.z + 0.08) / 0.14));
            }
            const scAlpha = activeHl * scEdgeFade;
            if (scAlpha > 0.02) {
              ctx.fillStyle = dark
                ? `rgba(56, 189, 248, ${(0.36 * scAlpha).toFixed(3)})`
                : `rgba(14, 165, 233, ${(0.28 * scAlpha).toFixed(3)})`;
              ctx.fill();
              ctx.lineWidth = 1.1;
              ctx.strokeStyle = dark
                ? `rgba(125, 211, 252, ${(0.85 * scAlpha).toFixed(3)})`
                : `rgba(2, 132, 199, ${(0.75 * scAlpha).toFixed(3)})`;
              ctx.stroke();
            }
          }
        }

        // 3. Great-circle arcs between primary and secondary active countries (same activeHl timer, smooth fade on zoom/limb)
        const pendingSecondaryPills = [];
        if (activeHl > 0.02 && renderState.connected && secondaryList.length > 0) {
          const toVec = (la, lo) => {
            const rLa = la * DEG, rLo = lo * DEG;
            return [Math.cos(rLa) * Math.cos(rLo), Math.cos(rLa) * Math.sin(rLo), Math.sin(rLa)];
          };
          const v1 = toVec(renderState.lat, renderState.lon);
          const primaryPtCheck = project(renderState.lat, renderState.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          for (const sec of secondaryList) {
            const sp = project(sec.lat, sec.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
            const edgeFade = Math.max(0, Math.min(1, (sp.z + 0.08) / 0.14));
            const secVis = activeHl * edgeFade;
            if (secVis <= 0.02) continue;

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
              if (pt.z > -0.08) {
                if (!started) { ctx.moveTo(pt.x, pt.y); started = true; }
                else ctx.lineTo(pt.x, pt.y);
              } else started = false;
            }
            ctx.lineWidth = 2;
            ctx.setLineDash([5, 4]);
            ctx.lineDashOffset = -(pulsePhase * 12);
            ctx.strokeStyle = dark
              ? `rgba(125, 211, 252, ${(0.85 * secVis).toFixed(3)})`
              : `rgba(14, 165, 233, ${(0.85 * secVis).toFixed(3)})`;
            ctx.stroke();
            ctx.setLineDash([]);

            // Secondary node dot + country pill soften smoothly near zoom proximity and limb (zero 1-frame snap)
            ctx.save();
            ctx.globalAlpha = secVis;
            ctx.beginPath();
            ctx.arc(sp.x, sp.y, 4.5, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
            ctx.fill();
            ctx.lineWidth = 2;
            ctx.strokeStyle = "#38bdf8";
            ctx.stroke();
            ctx.restore();

            const secCode = (sec.countryCode || "").toUpperCase();
            let distFade = 1;
            if (primaryPtCheck.z > -0.08) {
              const dist = Math.hypot(sp.x - primaryPtCheck.x, sp.y - primaryPtCheck.y);
              distFade = Math.max(0, Math.min(1, (dist - 34) / 38));
            }
            const secPillAlpha = secVis * distFade;
            const sameCountry = Boolean(secCode && activeCode && secCode === activeCode);
            const secTitle = sec.country || sec.label || secCode || "";
            if (secTitle && !sameCountry && secPillAlpha > 0.02) {
              ctx.save();
              ctx.font = "600 11px Inter, 'Segoe UI', sans-serif";
              const tw = ctx.measureText(secTitle).width;
              ctx.restore();
              const bw = Math.min(Math.max(40, tw + 16), Math.max(40, width - 16));
              const bh = 22;
              let lx = sp.x + 10;
              let ly = sp.y - 21;
              if (lx + bw > width - 8) lx = sp.x - bw - 10;
              if (ly < 8) ly = sp.y + 8;
              lx = Math.max(8, Math.min(width - bw - 8, lx));
              ly = Math.max(8, Math.min(height - bh - 8, ly));
              pendingSecondaryPills.push({text: secTitle, x: lx, y: ly, bw, bh, alpha: secPillAlpha});
            }
          }
        }

        // 4. Unified markers & pills — bound to the EXACT same activeHl / realHl opacity as the country highlights:
        //    - Both primary and active secondary countries enter/fade synchronously with zero lag or extra threshold.
        //    - Unrelated background idleNodes stay strictly hidden during ANY transition.
        //    - Strict mutual exclusion: never draw old + new primary sets in the same frame.
        hitTargets = [];
        const placedBoxes = [];
        let pendingHomePill = null;
        let pendingActivePill = null;
        const pendingIdlePills = [];
        const showConnectedLayer = activeHl > 0.02 && renderState.connected;
        const showDisconnectedLayer = realHl > 0.02 && !showConnectedLayer;
        const idleNodesAlpha = phase === "conn_glitch"
          ? departFade
          : (phase === "disc_glitch"
            ? discHomeReveal
            : (!inTransition || phase === "disc_break" ? 1 : 0));
        const showIdleNodes = showDisconnectedLayer && idleNodesAlpha > 0.02;

        const homeState = phase === "disc_fly" ? activeState : renderState;
        if (showDisconnectedLayer && homeState.hasHomeLocation) {
          const realPt = project(homeState.realLat, homeState.realLon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (realPt.z > 0.02) {
            ctx.save();
            ctx.globalAlpha = realHl;

            if (isRevealing && !activeState.connected) {
              drawRadarImpulse(ctx, realPt.x, realPt.y, now - revealStart, dark, true);
            } else if (!inTransition && !reduced) {
              const rRing = 7 + ((pulsePhase * 11) % 18);
              const rRingAlpha = (1 - (rRing - 7) / 18) * 0.45;
              ctx.beginPath();
              ctx.arc(realPt.x, realPt.y, rRing, 0, Math.PI * 2);
              ctx.lineWidth = 1.25;
              ctx.strokeStyle = dark
                ? `rgba(148, 163, 184, ${rRingAlpha.toFixed(3)})`
                : `rgba(100, 116, 139, ${rRingAlpha.toFixed(3)})`;
              ctx.stroke();
            }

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
            ctx.restore();

            const realTitle = homeState.realCountry || "";
            if (realTitle) {
              ctx.save();
              ctx.font = "600 11.5px Inter, 'Segoe UI', sans-serif";
              const tw = ctx.measureText(realTitle).width;
              ctx.restore();
              const bw = tw + 18, bh = 23;
              let lx = realPt.x + 11;
              let ly = realPt.y - 12;
              if (lx + bw > width - 8) lx = realPt.x - bw - 11;
              if (ly < 8) ly = realPt.y + 10;
              lx = Math.max(8, Math.min(width - bw - 8, lx));
              ly = Math.max(8, Math.min(height - bh - 8, ly));
              placedBoxes.push({x: lx, y: ly, w: bw, h: bh});
              pendingHomePill = {text: realTitle, x: lx, y: ly, bw, bh, alpha: realHl};
            }
          }
        }

        const idleNodes = Array.isArray(activeState.idleNodes) ? activeState.idleNodes : [];
        if (showIdleNodes && idleNodes.length > 0) {
          ctx.save();
          ctx.font = "600 10.5px Inter, 'Segoe UI', sans-serif";
          const edgePadX = 8;
          const edgePadY = 8;
          for (const node of idleNodes) {
            const pt = project(node.lat, node.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
            if (pt.z <= 0.04) continue;
            // Smooth horizon fade near the outer limb so pins never pop or get sliced in half
            const limbFade = pt.z < 0.24 ? Math.max(0, Math.min(1, (pt.z - 0.04) / 0.20)) : 1;
            const nodeAlpha = idleNodesAlpha * limbFade;
            if (nodeAlpha <= 0.02) continue;

            ctx.globalAlpha = nodeAlpha;
            ctx.beginPath();
            ctx.arc(pt.x, pt.y, node.selected ? 5 : 4, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
            ctx.fill();
            ctx.lineWidth = 2;
            ctx.strokeStyle = node.selected ? (dark ? "#3b82f6" : "#2563eb") : (node.pingMs > 0 && node.pingMs < 150 ? "#22c55e" : "#94a3b8");
            ctx.stroke();

            const tag = node.pingText ? `${node.code || "SRV"} · ${node.pingText}` : (node.code || node.label || "SRV");
            const tw = ctx.measureText(tag).width;
            const bw = tw + 12, bh = 19;
            const preferLeft = pt.x > cx + radius * 0.35;
            const candidates = preferLeft
              ? [
                  {bx: pt.x - bw - 8, by: pt.y - 10},
                  {bx: pt.x - bw - 8, by: pt.y + 8},
                  {bx: pt.x + 8, by: pt.y - 10},
                  {bx: pt.x + 8, by: pt.y + 8}
                ]
              : [
                  {bx: pt.x + 8, by: pt.y - 10},
                  {bx: pt.x - bw - 8, by: pt.y - 10},
                  {bx: pt.x + 8, by: pt.y + 8},
                  {bx: pt.x - bw - 8, by: pt.y + 8}
                ];
            const fitsCanvas = (c) =>
              c.bx >= edgePadX &&
              c.bx + bw <= width - edgePadX &&
              c.by >= edgePadY &&
              c.by + bh <= height - edgePadY;
            const chosen = candidates.find(c =>
              fitsCanvas(c) &&
              !placedBoxes.some(b => c.bx < b.x + b.w + 4 && c.bx + bw + 4 > b.x && c.by < b.y + b.h + 2 && c.by + bh + 2 > b.y)
            );
            if (chosen) {
              const {bx, by} = chosen;
              placedBoxes.push({x: bx, y: by, w: bw, h: bh});
              pendingIdlePills.push({tag, bx, by, bw, bh, selected: Boolean(node.selected), alpha: nodeAlpha});
              hitTargets.push({x: pt.x, y: pt.y, bx, by, bw, bh, profileId: node.profileId});
            } else {
              hitTargets.push({x: pt.x, y: pt.y, bx: pt.x - 10, by: pt.y - 10, bw: 20, bh: 20, profileId: node.profileId});
            }
          }
          ctx.restore();
        }

        // 5. Primary active server dot (synchronized directly with activeHl & z > -0.05 threshold matching secondary countries)
        if (showConnectedLayer) {
          const activePt = project(renderState.lat, renderState.lon, radius, cx, cy, rotLonRad, sinRLat, cosRLat);
          if (activePt.z > -0.05) {
            ctx.save();
            ctx.globalAlpha = activeHl;

            if (isRevealing) {
              drawRadarImpulse(ctx, activePt.x, activePt.y, now - revealStart, dark, false);
            } else if (!inTransition && !reduced) {
              const ring = 8 + ((pulsePhase * 15) % 22);
              const ringAlpha = (1 - (ring - 8) / 22) * 0.68;
              ctx.beginPath();
              ctx.arc(activePt.x, activePt.y, ring, 0, Math.PI * 2);
              ctx.lineWidth = 1.5;
              ctx.strokeStyle = dark
                ? `rgba(59, 130, 246, ${ringAlpha.toFixed(3)})`
                : `rgba(37, 99, 235, ${ringAlpha.toFixed(3)})`;
              ctx.stroke();
            }

            ctx.beginPath();
            ctx.arc(activePt.x, activePt.y, 5, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#0f1115" : "#ffffff";
            ctx.fill();
            ctx.lineWidth = 2;
            ctx.strokeStyle = dark ? "#3b82f6" : "#2563eb";
            ctx.stroke();

            ctx.beginPath();
            ctx.arc(activePt.x, activePt.y, 2.4, 0, Math.PI * 2);
            ctx.fillStyle = dark ? "#3b82f6" : "#2563eb";
            ctx.fill();
            ctx.restore();

            const pillText = formatActivePillText(renderState, activeCountryObj?.name || "");
            if (pillText) {
              ctx.save();
              ctx.font = "600 12px Inter, 'Segoe UI', sans-serif";
              const tw = ctx.measureText(pillText).width;
              ctx.restore();
              const bw = Math.min(Math.max(48, tw + 20), Math.max(48, width - 16));
              const bh = 24;
              // Rigid offset relative to dot; flip cleanly near canvas edges so pill never detaches/lags
              let lx = activePt.x + 12;
              let ly = activePt.y - 26;
              if (lx + bw > width - 8) lx = activePt.x - bw - 12;
              if (ly < 8) ly = activePt.y + 10;
              lx = Math.max(8, Math.min(width - bw - 8, lx));
              ly = Math.max(8, Math.min(height - bh - 8, ly));
              pendingActivePill = {text: pillText, x: lx, y: ly, bw, bh, alpha: activeHl};
            }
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

        // Graphic glitch overlay runs BEFORE pill text so streaks pass behind/outside globe edges without dirtying text
        if (isGlitching && canvas.width > 0 && canvas.height > 0) {
          applyCanvasGlitch(ctx, canvas, width, height, dpr, cx, cy, radius, rotLonRad, sinRLat, cosRLat, now, dark);
        }

        // Render idle server pills OUTSIDE sphere clip (always strictly within canvas bounds, never sliced by sphere arc)
        if (pendingIdlePills.length > 0) {
          ctx.save();
          ctx.font = "600 10.5px Inter, 'Segoe UI', sans-serif";
          for (const pill of pendingIdlePills) {
            if (pill.alpha <= 0.02) continue;
            ctx.globalAlpha = pill.alpha;
            ctx.fillStyle = pill.selected
              ? (dark ? "#3b82f6" : "#2563eb")
              : (dark ? "rgba(15, 17, 21, 0.88)" : "rgba(255, 255, 255, 0.92)");
            ctx.beginPath();
            if (ctx.roundRect) ctx.roundRect(pill.bx, pill.by, pill.bw, pill.bh, 9.5);
            else ctx.rect(pill.bx, pill.by, pill.bw, pill.bh);
            ctx.fill();
            ctx.lineWidth = 1;
            ctx.strokeStyle = pill.selected
              ? (dark ? "#60a5fa" : "#2563eb")
              : (dark ? "rgba(148,163,184,0.35)" : "rgba(15,23,42,0.16)");
            ctx.stroke();
            ctx.fillStyle = pill.selected ? "#ffffff" : (dark ? "#e2e8f0" : "#0f172a");
            ctx.fillText(pill.tag, pill.bx + 6, pill.by + 13);
          }
          ctx.restore();
        }
        // Render active/home capsules OUTSIDE sphere clip at their exact synchronized country highlight alpha
        if (pendingHomePill && pendingHomePill.alpha > 0.02) {
          ctx.save();
          ctx.globalAlpha = pendingHomePill.alpha;
          ctx.font = "600 11.5px Inter, 'Segoe UI', sans-serif";
          ctx.fillStyle = dark ? "rgba(30, 36, 48, 0.94)" : "rgba(241, 245, 249, 0.96)";
          ctx.beginPath();
          if (ctx.roundRect) ctx.roundRect(pendingHomePill.x, pendingHomePill.y, pendingHomePill.bw, pendingHomePill.bh, 11.5);
          else ctx.rect(pendingHomePill.x, pendingHomePill.y, pendingHomePill.bw, pendingHomePill.bh);
          ctx.fill();
          ctx.lineWidth = 1;
          ctx.strokeStyle = dark ? "rgba(148, 163, 184, 0.44)" : "rgba(100, 116, 139, 0.34)";
          ctx.stroke();
          drawPillText(ctx, pendingHomePill.text, pendingHomePill.x + 9, pendingHomePill.y + 15.5, dark ? "#e2e8f0" : "#334155", null);
          ctx.restore();
        }
        if (pendingActivePill && pendingActivePill.alpha > 0.02) {
          ctx.save();
          ctx.globalAlpha = pendingActivePill.alpha;
          ctx.font = "600 12px Inter, 'Segoe UI', sans-serif";
          ctx.fillStyle = dark ? "#f2f3f5" : "#0f172a";
          ctx.beginPath();
          if (ctx.roundRect) ctx.roundRect(pendingActivePill.x, pendingActivePill.y, pendingActivePill.bw, pendingActivePill.bh, 12);
          else ctx.rect(pendingActivePill.x, pendingActivePill.y, pendingActivePill.bw, pendingActivePill.bh);
          ctx.fill();
          drawPillText(ctx, pendingActivePill.text, pendingActivePill.x + 10, pendingActivePill.y + 16, dark ? "#0a0b0e" : "#ffffff", null);
          ctx.restore();
        }
        for (const spPill of pendingSecondaryPills) {
          if (spPill.alpha <= 0.02) continue;
          ctx.save();
          ctx.globalAlpha = spPill.alpha;
          ctx.font = "600 11px Inter, 'Segoe UI', sans-serif";
          ctx.fillStyle = dark ? "rgba(15, 23, 42, 0.92)" : "rgba(14, 165, 233, 0.92)";
          ctx.beginPath();
          if (ctx.roundRect) ctx.roundRect(spPill.x, spPill.y, spPill.bw, spPill.bh, 11);
          else ctx.rect(spPill.x, spPill.y, spPill.bw, spPill.bh);
          ctx.fill();
          ctx.strokeStyle = "rgba(125, 211, 252, 0.6)";
          ctx.lineWidth = 1;
          ctx.stroke();
          drawPillText(ctx, spPill.text, spPill.x + 8, spPill.y + 14.5, "#ffffff", null);
          ctx.restore();
        }

        const hasArcs = connected && Array.isArray(activeState.secondaryNodes) && activeState.secondaryNodes.length > 0;
        settled = reduced
          ? !isDragging
          : (phase === "idle" && connected && !isDragging && !hasArcs && !isGlitching &&
            Math.abs((((targetLon - camLon + 540) % 360) - 180)) < 0.08 &&
            Math.abs(targetLat - camLat) < 0.08 &&
            Math.abs(targetZoom - camZoom) < 0.005 &&
            Math.abs(targetMix - connectMix) < 0.005);
      } catch (_) {
        try { ctx.restore(); } catch (_) {}
      }

      if (!mounted || (settled && !forceRepaint)) {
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

    const nextTargetKey = buildTargetKey(nextConnected, nextCode, nextLabel, nextLat, nextLon);

    if (hasInitState) {
      const targetChanged = nextTargetKey !== lastTargetKey;
      const connChanged = activeState.connected !== nextConnected;

      if (targetChanged) {
        const snap = snapshotDepartState(activeState);
        lastTargetKey = nextTargetKey;
        if (connChanged) {
          if (nextConnected) {
            // Connect: glitch -> break -> single fly & zoom-in -> instant reveal
            startConnectSequence(snap, nextLon, nextLat);
          } else {
            // Disconnect: rollback/zoom-out -> glitch -> break -> instant base return
            idleLon = nextRealLon;
            idleLat = nextRealLat;
            startDisconnectSequence(snap);
          }
        } else if (nextConnected) {
          // Server switch while connected: glitch -> break -> single fly -> instant reveal
          startConnectSequence(snap, nextLon, nextLat);
        }
      } else if (homeJustArrived && !nextConnected && !isDragging) {
        idleLon = nextRealLon;
        idleLat = nextRealLat;
      }
      // If nextTargetKey === lastTargetKey, NEVER cancel or reset an active phase timer!
    } else {
      hasInitState = true;
      lastTargetKey = nextTargetKey;
      wasConnected = nextConnected;
      if (nextConnected) {
        camLon = nextLon;
        camLat = nextLat;
        camZoom = CONNECTED_ZOOM;
        connectMix = 1;
      } else {
        camLon = nextRealLon;
        camLat = nextRealLat;
        idleLon = nextRealLon;
        idleLat = nextRealLat;
        camZoom = IDLE_ZOOM;
        connectMix = 0;
      }
    }

    const nextIdleNodes = Array.isArray(next.idleNodes) ? next.idleNodes : activeState.idleNodes;
    const nextPingMs = typeof next.pingMs === "number" && next.pingMs > 0
      ? Math.round(next.pingMs)
      : findActivePingMs({countryCode: nextCode, label: nextLabel, idleNodes: nextIdleNodes});

    activeState = {
      connected: nextConnected,
      label: nextLabel,
      country: next.country || hint.country || "",
      countryCode: nextCode,
      lat: nextLat,
      lon: nextLon,
      pingMs: nextPingMs,
      hasHomeLocation: nextHasHome,
      realCountry: nextRealCountry,
      realCountryCode: nextRealCode,
      realLat: nextRealLat,
      realLon: nextRealLon,
      idleNodes: nextIdleNodes,
      secondaryNodes: Array.isArray(next.secondaryNodes) ? next.secondaryNodes : activeState.secondaryNodes,
      onSelectProfile: typeof next.onSelectProfile === "function" ? next.onSelectProfile : activeState.onSelectProfile
    };
    if (typeof activeWake === "function") {
      activeWake();
    } else {
      const cv = document.querySelector(".globe-canvas");
      if (cv && typeof cv._rpWake === "function") cv._rpWake();
    }
  }

  function redraw() {
    if (typeof activeWake === "function") {
      activeWake();
      return;
    }
    if (typeof activeWake === "function") {
      activeWake();
    } else {
      const cv = document.querySelector(".globe-canvas");
      if (cv && typeof cv._rpWake === "function") cv._rpWake();
    }
  }

  function unmount(preserveTransition) {
    mounted = false;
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
    hitTargets = [];
    if (!preserveTransition) {
      phaseToken++;
      resetPhaseState();
      activeState.onSelectProfile = null;
      if (glitchScratch) {
        glitchScratch.width = 0;
        glitchScratch.height = 0;
        glitchScratch = null;
      }
    }
  }

  return {mount, update, redraw, unmount, coordsForName, countryFlag};
})();
