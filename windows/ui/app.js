"use strict";

const $ = id => document.getElementById(id);
const titles = {home: "Главная", servers: "Серверы", routing: "Маршрутизация", config: "Конфигурации", traffic: "Логи и домены", settings: "Настройки"};

function pluralRu(n, one, few, many) {
  const abs = Math.abs(n) % 100;
  const mod = abs % 10;
  if (abs > 10 && abs < 20) return `${n} ${many}`;
  if (mod === 1) return `${n} ${one}`;
  if (mod >= 2 && mod <= 4) return `${n} ${few}`;
  return `${n} ${many}`;
}
const modeLabels = {rules: "По правилам файла", proxy: "Всё через выбранный сервер", direct: "Всё напрямую"};
const captureLabels = {local: "Локальный прокси", system: "Системный прокси Windows", tun: "Системный VPN (TUN)"};
const groupIconLabels = {
  globe: "Общее",
  google: "Google",
  gemini: "Gemini",
  youtube: "YouTube",
  telegram: "Telegram",
  discord: "Discord",
  openai: "ChatGPT / AI",
  steam: "Steam",
  spotify: "Spotify",
  github: "GitHub",
  bank: "Банки",
  video: "Видео",
  music: "Музыка",
  game: "Игры",
  chat: "Мессенджеры",
  social: "Соцсети",
  mail: "Почта",
  shop: "Магазины",
  cloud: "Облако",
  work: "Работа",
  shield: "Защита"
};

function resolveGroupIconKey(g) {
  const raw = (g?.icon || "").toLowerCase();
  if (raw && raw !== "globe" && groupIconLabels[raw]) return raw;
  const name = (g?.name || "").toLowerCase();
  if (name.includes("gemini")) return "gemini";
  if (name.includes("youtube") || name.includes("ютуб")) return "youtube";
  if (name.includes("telegram") || name.includes("телеграм") || name.includes("tg")) return "telegram";
  if (name.includes("discord") || name.includes("дискорд")) return "discord";
  if (name.includes("openai") || name.includes("chatgpt") || name.includes("gpt") || name.includes("claude")) return "openai";
  if (name.includes("steam") || name.includes("стим")) return "steam";
  if (name.includes("spotify")) return "spotify";
  if (name.includes("github")) return "github";
  if (name.includes("google") || name.includes("гугл")) return "google";
  if (name.includes("банк") || name.includes("bank") || name.includes("сбер") || name.includes("тиньк") || name.includes("альфа")) return "bank";
  return groupIconLabels[raw] ? raw : "globe";
}

function groupIconSvg(key) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("class", "rg-icon-svg");
  svg.setAttribute("width", "16");
  svg.setAttribute("height", "16");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  const mk = (tag, attrs) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    return el;
  };
  if (key === "google") {
    const uid = Math.random().toString(36).slice(2, 7);
    const clipId = "ggl-clip-" + uid;
    const rRed = "ggl-r-" + uid, rYel = "ggl-y-" + uid, rGrn = "ggl-g-" + uid;
    const defs = mk("defs", {});
    const cp = mk("clipPath", {id: clipId});
    cp.append(
      mk("path", {d: "M21.8 12.23c0-.7-.06-1.38-.18-2.03H12v3.84h5.5a4.7 4.7 0 0 1-2.04 3.08v2.56h3.3c1.93-1.78 3.04-4.4 3.04-7.45z"}),
      mk("path", {d: "M12 22c2.76 0 5.08-.91 6.77-2.47l-3.3-2.56c-.91.61-2.08.98-3.47.98-2.67 0-4.93-1.8-5.74-4.22H2.85v2.64A10 10 0 0 0 12 22z"}),
      mk("path", {d: "M6.26 13.73a6.03 6.03 0 0 1 0-3.46V7.63H2.85a10 10 0 0 0 0 8.74l3.41-2.64z"}),
      mk("path", {d: "M12 6.05c1.5 0 2.85.52 3.91 1.53l2.93-2.93C17.07 2.99 14.76 2 12 2a10 10 0 0 0-9.15 5.63l3.41 2.64C7.07 7.85 9.33 6.05 12 6.05z"})
    );
    const makeRad = (id, cx, cy, r, col) => {
      const g = mk("radialGradient", {id, cx, cy, r, gradientUnits: "userSpaceOnUse"});
      g.append(
        mk("stop", {offset: "0%", "stop-color": col, "stop-opacity": "1"}),
        mk("stop", {offset: "55%", "stop-color": col, "stop-opacity": "0.9"}),
        mk("stop", {offset: "100%", "stop-color": col, "stop-opacity": "0"})
      );
      return g;
    };
    defs.append(
      cp,
      makeRad(rRed, 11, 2.5, 11.5, "#EA4335"),
      makeRad(rGrn, 10.5, 22, 11.5, "#34A853"),
      makeRad(rYel, 2.5, 12.5, 10.5, "#FBBC05")
    );
    const grp = mk("g", {"clip-path": `url(#${clipId})`});
    grp.append(
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: "#4285F4"}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rRed})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rGrn})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rYel})`})
    );
    svg.append(defs, grp);
    return svg;
  }
  if (key === "gemini") {
    const uid = Math.random().toString(36).slice(2, 7);
    const clipId = "gem-clip-" + uid;
    const rRed = "gem-r-" + uid, rYel = "gem-y-" + uid, rGrn = "gem-g-" + uid;
    const defs = mk("defs", {});
    const cp = mk("clipPath", {id: clipId});
    cp.append(mk("path", {
      d: "M12 1C12 7.075 16.925 12 23 12C16.925 12 12 16.925 12 23C12 16.925 7.075 12 1 12C7.075 12 12 7.075 12 1Z"
    }));
    const makeRad = (id, cx, cy, r, col) => {
      const g = mk("radialGradient", {id, cx, cy, r, gradientUnits: "userSpaceOnUse"});
      g.append(
        mk("stop", {offset: "0%", "stop-color": col, "stop-opacity": "1"}),
        mk("stop", {offset: "48%", "stop-color": col, "stop-opacity": "0.85"}),
        mk("stop", {offset: "100%", "stop-color": col, "stop-opacity": "0"})
      );
      return g;
    };
    defs.append(
      cp,
      makeRad(rRed, 12, 2.5, 10.5, "#EA4335"),
      makeRad(rGrn, 12, 21.5, 10.5, "#34A853"),
      makeRad(rYel, 2.5, 12, 10.5, "#FBBC05")
    );
    const grp = mk("g", {"clip-path": `url(#${clipId})`});
    grp.append(
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: "#3186FF"}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rRed})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rGrn})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rYel})`})
    );
    svg.append(defs, grp);
    return svg;
  }
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.8");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  switch (key) {
    case "bank":
      svg.append(
        mk("path", {d: "M3 10h18M5 10v8M9 10v8M15 10v8M19 10v8M2 20h20M12 3l9 5H3l9-5z"})
      );
      break;
    case "video":
      svg.append(
        mk("rect", {x: 2, y: 4, width: 20, height: 16, rx: 3}),
        mk("polygon", {points: "10 8.5 16 12 10 15.5", fill: "currentColor", stroke: "none"})
      );
      break;
    case "work":
      svg.append(
        mk("rect", {x: 3, y: 7, width: 18, height: 13, rx: 2}),
        mk("path", {d: "M8 7V5a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2M3 12h18"})
      );
      break;
    case "game":
      svg.append(
        mk("rect", {x: 2, y: 6, width: 20, height: 12, rx: 4}),
        mk("path", {d: "M6 12h4M8 10v4"}),
        mk("circle", {cx: 15.5, cy: 11, r: 0.9, fill: "currentColor"}),
        mk("circle", {cx: 17.5, cy: 13, r: 0.9, fill: "currentColor"})
      );
      break;
    case "chat":
      svg.append(
        mk("path", {d: "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z"})
      );
      break;
    case "youtube":
      svg.append(
        mk("rect", {x: 2.5, y: 5, width: 19, height: 14, rx: 4, fill: "#FF0000", stroke: "none"}),
        mk("polygon", {points: "10,9 16,12 10,15", fill: "#FFFFFF", stroke: "none"})
      );
      break;
    case "telegram":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 10, fill: "#2AABEE", stroke: "none"}),
        mk("path", {d: "M16.8 7.8L6.4 11.8c-.7.3-.7.8-.1 1l2.7.8 6.2-3.9c.3-.2.6-.1.3.2l-5 4.5-.2 2.9c.3 0 .4-.1.6-.3l1.4-1.4 2.9 2.1c.5.3.9.1 1-.5l1.8-8.6c.2-.7-.3-1.1-1.2-.8z", fill: "#FFFFFF", stroke: "none"})
      );
      break;
    case "discord":
      svg.append(
        mk("rect", {x: 2.5, y: 4.5, width: 19, height: 15, rx: 5, fill: "#5865F2", stroke: "none"}),
        mk("circle", {cx: 9.2, cy: 12.2, r: 1.6, fill: "#FFFFFF", stroke: "none"}),
        mk("circle", {cx: 14.8, cy: 12.2, r: 1.6, fill: "#FFFFFF", stroke: "none"})
      );
      break;
    case "openai":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9}),
        mk("path", {d: "M12 6v12M6.8 9l10.4 6M17.2 9L6.8 15"})
      );
      break;
    case "steam":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9.5, fill: "#1B2838", stroke: "none"}),
        mk("circle", {cx: 14.5, cy: 9.5, r: 2.8, fill: "none", stroke: "#FFFFFF", "stroke-width": 1.6}),
        mk("circle", {cx: 8.8, cy: 14.8, r: 2, fill: "none", stroke: "#FFFFFF", "stroke-width": 1.6}),
        mk("line", {x1: 10.3, y1: 13.5, x2: 12.4, y2: 11.4, stroke: "#FFFFFF", "stroke-width": 1.6})
      );
      break;
    case "spotify":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9.5, fill: "#1DB954", stroke: "none"}),
        mk("path", {d: "M7.5 9.8c2.8-.8 6.4-.6 9 .7M8.2 12.6c2.3-.6 5.2-.4 7.3.6M9 15.2c1.8-.4 4-.3 5.7.5", fill: "none", stroke: "#FFFFFF", "stroke-width": 1.5})
      );
      break;
    case "github":
      svg.append(
        mk("path", {d: "M12 2.5a9.5 9.5 0 0 0-3 18.5c.5.1.7-.2.7-.5v-1.7c-2.8.6-3.4-1.2-3.4-1.2-.5-1.1-1.1-1.4-1.1-1.4-.9-.6.1-.6.1-.6 1 .1 1.5 1 1.5 1 .9 1.5 2.3 1.1 2.9.8.1-.6.3-1.1.6-1.3-2.2-.3-4.6-1.1-4.6-5 0-1.1.4-2 1-2.7-.1-.3-.4-1.3.1-2.6 0 0 .8-.3 2.7 1a9.4 9.4 0 0 1 5 0c1.9-1.3 2.7-1 2.7-1 .5 1.3.2 2.3.1 2.6.6.7 1 1.6 1 2.7 0 3.9-2.4 4.7-4.6 5 .4.3.7.9.7 1.9v2.8c0 .3.2.6.7.5A9.5 9.5 0 0 0 12 2.5z", fill: "currentColor", stroke: "none"})
      );
      break;
    case "music":
      svg.append(
        mk("path", {d: "M9 18V6l11-2v12"}),
        mk("circle", {cx: 6.5, cy: 18, r: 2.5}),
        mk("circle", {cx: 17.5, cy: 16, r: 2.5})
      );
      break;
    case "social":
      svg.append(
        mk("circle", {cx: 18, cy: 5.5, r: 2.5}),
        mk("circle", {cx: 6, cy: 12, r: 2.5}),
        mk("circle", {cx: 18, cy: 18.5, r: 2.5}),
        mk("line", {x1: 8.2, y1: 10.8, x2: 15.8, y2: 6.7}),
        mk("line", {x1: 8.2, y1: 13.2, x2: 15.8, y2: 17.3})
      );
      break;
    case "mail":
      svg.append(
        mk("rect", {x: 3, y: 5, width: 18, height: 14, rx: 2.5}),
        mk("path", {d: "M4 7l8 6 8-6"})
      );
      break;
    case "shop":
      svg.append(
        mk("path", {d: "M6 8h12l-1 12H7L6 8z"}),
        mk("path", {d: "M9 8V6a3 3 0 0 1 6 0v2"})
      );
      break;
    case "cloud":
      svg.append(mk("path", {d: "M6.5 18h11a4 4 0 0 0 .8-7.9A5.5 5.5 0 0 0 7.6 8.5 4.2 4.2 0 0 0 6.5 18z"}));
      break;
    case "shield":
      svg.append(mk("path", {d: "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"}));
      break;
    default:
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9}),
        mk("path", {d: "M3.6 9h16.8M3.6 15h16.8M12 3a13 13 0 0 1 0 18M12 3a13 13 0 0 0 0 18"})
      );
      break;
  }
  return svg;
}

function boltSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "13");
  svg.setAttribute("height", "13");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "2");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const poly = document.createElementNS(ns, "polygon");
  poly.setAttribute("points", "13 2 3 14 12 14 11 22 21 10 12 10 13 2");
  svg.append(poly);
  return svg;
}

function plusSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "14");
  svg.setAttribute("height", "14");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "2.2");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const path = document.createElementNS(ns, "path");
  path.setAttribute("d", "M12 5v14M5 12h14");
  svg.append(path);
  return svg;
}

function trashSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "14");
  svg.setAttribute("height", "14");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.9");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const mk = (tag, attrs) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    return el;
  };
  svg.append(
    mk("polyline", {points: "3 6 5 6 21 6"}),
    mk("path", {d: "M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6"}),
    mk("path", {d: "M10 11v6"}),
    mk("path", {d: "M14 11v6"}),
    mk("path", {d: "M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2"})
  );
  return svg;
}

function iconPicker(initial = "globe") {
  const wrap = element("div", undefined, "icon-dropdown");
  let currentVal = groupIconLabels[initial] ? initial : "globe";
  let isOpen = false;

  const triggerIcon = element("span", undefined, "icon-dd-ico");
  const triggerLabel = element("span", groupIconLabels[currentVal], "icon-dd-label");
  const trigger = children(
    element("button", undefined, "icon-dd-trigger"),
    triggerIcon,
    triggerLabel,
    element("span", "▾", "icon-dd-chev")
  );
  trigger.type = "button";
  const menu = element("div", undefined, "icon-dd-menu");
  menu.hidden = true;

  function syncTrigger() {
    triggerIcon.replaceChildren(groupIconSvg(currentVal));
    triggerLabel.textContent = groupIconLabels[currentVal] || "Общее";
    for (const item of menu.querySelectorAll(".icon-dd-item")) {
      item.classList.toggle("active", item.dataset.key === currentVal);
    }
  }

  Object.defineProperty(wrap, "value", {
    get() { return currentVal; },
    set(v) {
      currentVal = groupIconLabels[v] ? v : "globe";
      syncTrigger();
    }
  });

  for (const [key, label] of Object.entries(groupIconLabels)) {
    const item = children(
      element("button", undefined, "icon-dd-item" + (key === currentVal ? " active" : "")),
      groupIconSvg(key),
      element("span", label)
    );
    item.type = "button";
    item.dataset.key = key;
    item.addEventListener("click", () => {
      currentVal = key;
      syncTrigger();
      isOpen = false;
      menu.hidden = true;
    });
    menu.append(item);
  }

  trigger.addEventListener("click", e => {
    e.stopPropagation();
    isOpen = !isOpen;
    menu.hidden = !isOpen;
  });
  document.addEventListener("click", () => {
    if (isOpen) {
      isOpen = false;
      menu.hidden = true;
    }
  });

  syncTrigger();
  wrap.append(trigger, menu);
  return wrap;
}

const collapsedSubs = new Set((() => {
  try { return JSON.parse(localStorage.getItem("rp-collapsed-subs") || "[]"); } catch { return []; }
})());
function saveCollapsedSubs() {
  try { localStorage.setItem("rp-collapsed-subs", JSON.stringify([...collapsedSubs])); } catch {}
}
let page = "home";
let model = {settings: {}};
let current = {};
let editing = null;
let showSource = false;
let trafficTab = "recorded";
let trafficFilter = "";
let expandedRuleGroups = new Set();
let expandedRecBases = new Set();
let selectedRecRules = new Map(); // key -> {kind, value}
let recPaused = false;
let recFrozenList = null;
let hideExistingRec = false;
let rightGroupTag = "proxy";
let rightSearch = "";
let rightFilter = "all";
let lastTraffic = {down: 0, up: 0, at: 0, downMbps: 0, upMbps: 0};
let toggleDebounceTimer = null;
let modalSubmit;
let lastNotified;
let pending = false;
const delays = new Map();
const geoCache = new Map(); // host -> {found, country, countryCode, city, lat, lon}
const geoPending = new Set();
const geoQueue = [];
let geoActive = 0;
let geoUiTimer = null;
let userGeo = null;
let userGeoPending = false;
let userGeoAttempted = false;

function ensureUserGeo(force = false) {
  if (userGeoPending) return;
  if (!force && (userGeo || userGeoAttempted)) return;
  if (current.running) return;
  userGeoPending = true;
  userGeoAttempted = true;
  api("/api/action", {action: "geoip", value: ""}).then(info => {
    if (info && info.found) {
      userGeo = {
        country: info.country || "",
        countryCode: (info.countryCode || "").toUpperCase(),
        city: info.city || "",
        lat: Number(info.lat),
        lon: Number(info.lon)
      };
      if (page === "home") {
        updateHomeGlobeHUD();
        if (window.RouteGlobe) {
          window.RouteGlobe.update(buildGlobePayload(activeProfileObj(), Boolean(current.running)));
        }
      }
    }
  }).catch(() => {}).finally(() => {
    userGeoPending = false;
  });
}

function scheduleGeoUiRefresh() {
  if (geoUiTimer) return;
  geoUiTimer = setTimeout(() => {
    geoUiTimer = null;
    syncShell();
    renderRightSidebar();
    if (page === "home") updateHomeGlobeHUD();
  }, 120);
}

function pumpGeoQueue() {
  while (geoActive < 2 && geoQueue.length > 0) {
    const h = geoQueue.shift();
    geoActive++;
    api("/api/action", {action: "geoip", value: h}).then(info => {
      geoCache.set(h, info && info.found ? info : {found: false});
      if (info && info.found) scheduleGeoUiRefresh();
    }).catch(() => {
      geoCache.set(h, {found: false});
    }).finally(() => {
      geoPending.delete(h);
      geoActive--;
      pumpGeoQueue();
    });
  }
}

function ensureGeo(host) {
  const h = String(host || "").trim();
  if (!h || geoCache.has(h) || geoPending.has(h)) return;
  geoPending.add(h);
  geoQueue.push(h);
  pumpGeoQueue();
}

function geoForProfile(p) {
  if (!p) return null;
  const host = p.outbound?.server;
  if (host) ensureGeo(host);
  const g = host ? geoCache.get(host) : null;
  return g && g.found ? g : null;
}

function updateHomeGlobeHUD() {
  const active = activeProfileObj();
  const geo = geoForProfile(active);
  const running = Boolean(current.running);
  if (!running) ensureUserGeo();
  const coordsEl = $("home-globe-coords");
  const pillEl = $("home-node-pill");
  const badgeTextEl = document.querySelector(".globe-badge span:last-child");
  if (badgeTextEl) {
    badgeTextEl.textContent = running
      ? "Туннель активен"
      : (userGeo?.country ? `Отключено · ${userGeo.country}` : "Отключено");
  }
  if (coordsEl) {
    if (running) {
      const c = geo ? {lat: geo.lat, lon: geo.lon} : (window.RouteGlobe ? window.RouteGlobe.coordsForName(active?.name) : {lat: 50.11, lon: 14.43});
      coordsEl.textContent = formatCoords(c.lat, c.lon);
    } else if (userGeo && Number.isFinite(userGeo.lat) && Number.isFinite(userGeo.lon)) {
      coordsEl.textContent = formatCoords(userGeo.lat, userGeo.lon);
    } else {
      coordsEl.textContent = "—";
    }
  }
  if (pillEl) {
    if (running && active) {
      const flag = window.RouteGlobe ? window.RouteGlobe.countryFlag(geo?.countryCode) : "🌐";
      const proto = active.outbound?.type === "socks" ? "SOCKS5" : (active.outbound?.type || "").toUpperCase();
      const loc = geo ? [geo.city, geo.country].filter(Boolean).join(", ") : (active.outbound?.server || "");
      pillEl.replaceChildren(
        element("span", flag),
        element("strong", active.name),
        element("span", `${loc} · ${proto}`, "small")
      );
    } else if (userGeo && userGeo.country) {
      const uFlag = window.RouteGlobe ? window.RouteGlobe.countryFlag(userGeo.countryCode) : "🌐";
      const subParts = [userGeo.city, active ? `Выбран: ${active.name}` : "Без VPN"].filter(Boolean);
      pillEl.replaceChildren(
        element("span", uFlag),
        element("strong", userGeo.country),
        element("span", subParts.join(" · "), "small")
      );
    } else {
      pillEl.replaceChildren(
        element("span", "🌐"),
        element("strong", "Без VPN"),
        element("span", active ? `Выбран: ${active.name}` : "Подключитесь к серверу", "small")
      );
    }
  }
}

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function button(text, click, className) {
  const node = element("button", text, className);
  node.type = "button";
  node.addEventListener("click", click);
  return node;
}

function children(node, ...items) {
  node.append(...items);
  return node;
}

function panel(title, ...items) {
  const section = element("section", undefined, "panel");
  if (title) section.append(children(element("div", undefined, "section-head"), element("h2", title)));
  return children(section, ...items);
}

let openSelectMenu = null;
function closeSelectMenu() {
  if (!openSelectMenu) return;
  openSelectMenu.btn.setAttribute("aria-expanded", "false");
  openSelectMenu.menu.remove();
  openSelectMenu = null;
}
document.addEventListener("pointerdown", e => {
  if (openSelectMenu && !openSelectMenu.menu.contains(e.target) && !openSelectMenu.btn.contains(e.target)) {
    closeSelectMenu();
  }
});
document.addEventListener("keydown", e => {
  if (e.key === "Escape") closeSelectMenu();
});
window.addEventListener("resize", closeSelectMenu);

function select(options, selected, change) {
  const entries = Object.entries(options || {});
  const wrap = element("div", undefined, "rp-select");
  const btn = element("button", undefined, "rp-select-btn");
  btn.type = "button";
  btn.setAttribute("aria-haspopup", "listbox");
  btn.setAttribute("aria-expanded", "false");
  const label = element("span", "", "rp-select-label");
  const chev = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  chev.setAttribute("class", "rp-select-chev");
  chev.setAttribute("viewBox", "0 0 24 24");
  chev.setAttribute("fill", "none");
  chev.setAttribute("stroke", "currentColor");
  chev.setAttribute("stroke-width", "2");
  const poly = document.createElementNS("http://www.w3.org/2000/svg", "polyline");
  poly.setAttribute("points", "6 9 12 15 18 9");
  chev.append(poly);
  btn.append(label, chev);
  wrap.append(btn);

  let currentVal = selected !== undefined && Object.prototype.hasOwnProperty.call(options, selected)
    ? String(selected)
    : (entries[0]?.[0] ?? "");
  let isDisabled = false;
  const syncLabel = () => {
    label.textContent = options[currentVal] ?? (entries[0]?.[1] ?? "—");
  };
  syncLabel();

  Object.defineProperty(wrap, "value", {
    get: () => currentVal,
    set: v => {
      currentVal = String(v ?? "");
      syncLabel();
    }
  });
  Object.defineProperty(wrap, "disabled", {
    get: () => isDisabled,
    set: v => {
      isDisabled = Boolean(v);
      btn.disabled = isDisabled;
    }
  });
  Object.defineProperty(wrap, "options", {
    get: () => entries
  });

  btn.addEventListener("click", e => {
    e.stopPropagation();
    if (isDisabled || !entries.length) return;
    if (openSelectMenu && openSelectMenu.btn === btn) {
      closeSelectMenu();
      return;
    }
    closeSelectMenu();
    const menu = element("div", undefined, "rp-select-menu");
    menu.setAttribute("role", "listbox");
    for (const [val, text] of entries) {
      const opt = element("button", undefined, "rp-select-opt" + (val === currentVal ? " active" : ""));
      opt.type = "button";
      opt.setAttribute("role", "option");
      opt.setAttribute("aria-selected", String(val === currentVal));
      opt.append(element("span", text));
      if (val === currentVal) opt.append(element("span", "✓", "rp-select-check"));
      opt.addEventListener("click", () => {
        const changed = currentVal !== val;
        currentVal = val;
        syncLabel();
        closeSelectMenu();
        if (changed) {
          if (change) change(currentVal);
          if (typeof wrap.onchange === "function") wrap.onchange();
          wrap.dispatchEvent(new Event("change"));
        }
      });
      menu.append(opt);
    }
    const host = wrap.closest("dialog[open]") || document.body;
    host.append(menu);
    const rect = btn.getBoundingClientRect();
    const menuW = Math.max(rect.width, 190);
    const maxLeft = Math.max(8, window.innerWidth - menuW - 8);
    menu.style.left = Math.min(rect.left, maxLeft) + "px";
    menu.style.minWidth = menuW + "px";
    const spaceBelow = window.innerHeight - rect.bottom - 12;
    if (spaceBelow < 180 && rect.top > 200) {
      menu.style.bottom = (window.innerHeight - rect.top + 4) + "px";
    } else {
      menu.style.top = (rect.bottom + 4) + "px";
    }
    btn.setAttribute("aria-expanded", "true");
    openSelectMenu = {btn, menu};
  });

  return wrap;
}

function input(type, placeholder, initial = "") {
  const field = element("input");
  if (type === "password") {
    field.type = "text";
    field.className = "masked-input";
  } else {
    field.type = type;
  }
  field.placeholder = placeholder;
  field.value = initial;
  field.autocomplete = "off";
  field.spellcheck = false;
  field.setAttribute("autocapitalize", "off");
  field.setAttribute("autocorrect", "off");
  field.setAttribute("data-lpignore", "true");
  field.setAttribute("data-form-type", "other");
  return field;
}

function setting(title, control) {
  control.setAttribute("aria-label", title);
  return children(element("div", undefined, "setting"), element("span", title), control);
}

async function api(path, payload, timeoutMs) {
  const controller = new AbortController();
  const limit = timeoutMs || (payload ? 20000 : 10000);
  const timer = setTimeout(() => controller.abort(), limit);
  try {
    const response = await (window.__rpFetch || window.fetch)(path, {
      ...(payload ? {
        method: "POST",
        headers: {"Content-Type": "application/json"},
        body: JSON.stringify(payload)
      } : {}),
      signal: controller.signal
    });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || "Запрос не выполнен");
    return data;
  } catch (err) {
    if (err?.name === "AbortError") throw new Error("Превышено время ожидания ответа приложения");
    throw err;
  } finally {
    clearTimeout(timer);
  }
}

let noticeTimer = null;
function notify(text, error = false, force = false) {
  const notice = $("notice");
  clearTimeout(noticeTimer);
  if (!text || (!error && !force)) {
    notice.hidden = true;
    return;
  }
  notice.textContent = text;
  notice.className = error ? "error" : "";
  notice.hidden = false;
  noticeTimer = setTimeout(() => { notice.hidden = true; }, error ? 5500 : 4000);
}

const appIconPaths = {
  dark: "/icon.svg",
  light: "/icon-light.svg",
  blue: "/icon-blue.svg",
  metal: "/icon-metal.svg"
};
function applyAppIcon(key) {
  const path = appIconPaths[key] || appIconPaths.dark;
  const img = document.querySelector(".brand-logo");
  if (img && img.getAttribute("src") !== path) img.setAttribute("src", path);
  const svgLink = document.querySelector('link[rel="icon"][type="image/svg+xml"]');
  if (svgLink && svgLink.getAttribute("href") !== path) svgLink.setAttribute("href", path);
  // Keep Chromium/Edge tab & app window favicon synced with the chosen SVG icon
  for (const extra of document.querySelectorAll('link[rel="icon"]:not([type="image/svg+xml"])')) {
    extra.remove();
  }
}

async function updateState() {
  model = await api("/api/state");
  if (model.settings?.theme === "dark" || model.settings?.theme === "light") {
    applyTheme(model.settings.theme, false);
  }
  applyAppIcon(model.settings?.appIcon || "dark");
  renderRightSidebar();
  render();
}

async function act(payload, message, forceNotify = false) {
  if (pending) throw new Error("Дождитесь завершения текущей операции");
  pending = true;
  $("power-toggle")?.setAttribute("aria-busy", "true");
  try {
    const result = await api("/api/action", payload);
    if (message) notify(typeof message === "function" ? message(result) : message, false, forceNotify);
    await updateState();
    await pollRuntime();
    return result;
  } finally {
    pending = false;
    $("power-toggle")?.removeAttribute("aria-busy");
  }
}

function run(payload, message, forceNotify = false) {
  return act(payload, message, forceNotify).catch(error => {
    notify(error.message, true);
    render();
  });
}

function dialog(title, fields, onSubmit, submitText = "Сохранить", hideCancel = false) {
  $("modal-title").textContent = title;
  $("modal-submit").textContent = submitText;
  $("cancel-modal").hidden = Boolean(hideCancel);
  $("modal-error").textContent = "";
  $("modal-fields").replaceChildren(...fields.map(([name, control]) =>
    children(element("label", undefined, "dialog-field"), element("span", name), control)));
  modalSubmit = onSubmit;
  $("modal").showModal();
}

$("modal-form").addEventListener("submit", async event => {
  event.preventDefault();
  $("modal-submit").disabled = true;
  try {
    if (await modalSubmit() !== false) $("modal").close();
  } catch (error) {
    $("modal-error").textContent = error.message;
  } finally {
    $("modal-submit").disabled = false;
  }
});
$("cancel-modal").onclick = $("close-modal").onclick = () => $("modal").close();
$("modal")?.addEventListener("close", closeSelectMenu);

function addProfile() {
  const kind = select({links:"Ссылки серверов", manual:"Вручную", subscription:"Подписка"}, "links");
  const content = element("div");
  let submit;
  function fields() {
    const name = input("text", "Необязательно");
    const address = input("password","https://…");
    const links = element("textarea");
    links.placeholder = "vless://…\nsocks5://…";
    const field = (label, node) => children(element("label", undefined, "dialog-field"), element("span", label), node);
    if (kind.value === "links") {
      content.replaceChildren(field("Ссылки, по одной на строку", links));
      submit = () => act({action:"profiles",text:links.value}, result =>
        `Добавлено: ${result.imported}. Пропущено: ${result.rejected}.`);
    } else if (kind.value === "manual") {
      submit = serverForm(content);
    } else {
      content.replaceChildren(field("Название",name),field("Ссылка подписки",address));
      submit = () => act({action:"subscription",name:name.value,value:address.value},"Подписка добавлена");
    }
  }
  kind.onchange = fields;
  fields();
  dialog("Добавить серверы", [["Источник", kind]], () => submit(), "Добавить");
  $("modal-fields").append(content);
}

function serverForm(container, profile = {}, copy = false) {
  const protocols = {
    socks:"SOCKS5", http:"HTTP / HTTPS", vless:"VLESS", vmess:"VMess", shadowsocks:"Shadowsocks",
    trojan:"Trojan", hysteria2:"Hysteria 2", tuic:"TUIC", anytls:"AnyTLS", wireguard:"WireGuard"
  };
  const original = profile.outbound || {};
  const name = input("text","Название",copy ? profile.name+" — копия" : profile.name);
  const address = input("text","server.example",original.server);
  const port = input("number","443",original.server_port);
  port.min = 1;
  port.max = 65535;
  const details = element("div");
  const type = select(protocols,original.type || "vless",renderFields);
  type.disabled = Boolean(profile.id);
  const field = (label, node) => children(element("label",undefined,"dialog-field"),element("span",label),node);
  let parameters = {};

  function renderFields() {
    const protocol = type.value;
    const previous = original.type === protocol ? original : {};
    parameters = {server:address,server_port:port};
    details.replaceChildren();

    function control(parent, key, label, node) {
      parameters[key] = node;
      parent.append(field(label,node));
      return node;
    }

    function textField(parent, key, label, value, fieldType = "text") {
      const field = input(fieldType,"",value);
      return control(parent,key,label,field);
    }

    function choices(key, label, values, value, parent = details) {
      const options = {...values};
      if (value && !Object.hasOwn(options,value)) options[value] = value;
      return control(parent,key,label,select(options,value ?? ""));
    }

    const passwordProtocols = ["socks","http","shadowsocks","trojan","hysteria2","tuic","anytls"];
    if (["socks","http"].includes(protocol)) textField(details,"username","Имя пользователя",previous.username);
    if (["vless","vmess","tuic"].includes(protocol)) textField(details,"uuid","UUID",previous.uuid,"password");
    if (passwordProtocols.includes(protocol)) textField(details,"password","Пароль",previous.password,"password");
    if (protocol === "shadowsocks") textField(details,"method","Метод шифрования",previous.method);
    if (protocol === "vless") choices("flow","Поток",{"":"По умолчанию","xtls-rprx-vision":"XTLS Vision"},previous.flow);
    if (protocol === "vmess") {
      choices("security","Шифрование",{"":"По умолчанию",auto:"Auto","aes-128-gcm":"AES-128-GCM","chacha20-poly1305":"ChaCha20-Poly1305",none:"None",zero:"Zero"},previous.security);
      textField(details,"alter_id","Alter ID",previous.alter_id,"number");
    }

    if (protocol === "wireguard") {
      const addrVal = Array.isArray(previous.address) ? previous.address.join(", ") : (previous.address || "10.0.0.2/32");
      textField(details,"private_key","Приватный ключ клиента",previous.private_key,"password");
      textField(details,"peer_public_key","Публичный ключ сервера",previous.peer_public_key);
      textField(details,"pre_shared_key","Pre-shared ключ (необязательно)",previous.pre_shared_key,"password");
      textField(details,"address","Локальные IP (через запятую)",addrVal);
      textField(details,"mtu","MTU (1280–1500)",previous.mtu || 1280,"number");
    }
    if (!["socks","shadowsocks","wireguard"].includes(protocol)) {
      const required = ["trojan","hysteria2","tuic","anytls"].includes(protocol);
      const security = previous.tls || {};
      const tlsMode = security.reality?.enabled ? "reality" : security.enabled || required ? "tls" : "";
      const mode = choices("tls","TLS",{
        ...(!required ? {"":"Выключено"} : {}), tls:"TLS",
        ...(["vless","vmess","trojan"].includes(protocol) ? {reality:"Reality"} : {})
      },tlsMode);
      const tlsFields = element("div",undefined,"subfields");
      textField(tlsFields,"server_name","SNI",security.server_name);
      textField(tlsFields,"alpn","ALPN через запятую",security.alpn?.join(", "));
      textField(tlsFields,"fingerprint","Отпечаток uTLS",security.utls?.fingerprint);
      const reality = element("div");
      textField(reality,"public_key","Публичный ключ Reality",security.reality?.public_key);
      textField(reality,"short_id","Short ID",security.reality?.short_id);
      details.append(children(tlsFields,reality));
      mode.onchange = () => {
        tlsFields.hidden = mode.value === "";
        reality.hidden = mode.value !== "reality";
      };
      mode.onchange();
    }

    if (["vless","vmess","trojan"].includes(protocol)) {
      const transport = previous.transport || {};
      const mode = choices("transport","Транспорт",{"":"TCP",ws:"WebSocket",grpc:"gRPC",http:"HTTP",httpupgrade:"HTTP Upgrade",quic:"QUIC"},transport.type);
      const transportFields = element("div",undefined,"subfields");
      const host = Array.isArray(transport.host) ? transport.host.join(", ") : transport.host;
      const header = transport.headers?.Host;
      const hostField = textField(transportFields,"transport_host","Host",host ?? (Array.isArray(header) ? header.join(", ") : header));
      const pathField = textField(transportFields,"path","Путь",transport.path);
      const service = textField(transportFields,"service_name","Сервис gRPC",transport.service_name);
      const early = textField(transportFields,"max_early_data","Ранние данные WebSocket, байт",transport.max_early_data,"number");
      const earlyHeader = textField(transportFields,"early_data_header_name","Заголовок ранних данных",transport.early_data_header_name);
      details.append(transportFields);
      mode.onchange = () => {
        const pathBased = ["ws","http","httpupgrade"].includes(mode.value);
        for (const field of [hostField,pathField]) field.parentElement.hidden = !pathBased;
        service.parentElement.hidden = mode.value !== "grpc";
        for (const field of [early,earlyHeader]) field.parentElement.hidden = mode.value !== "ws";
        transportFields.hidden = !pathBased && mode.value !== "grpc";
      };
      mode.onchange();
    }

    const advanced = element("details",undefined,"profile-advanced");
    advanced.append(element("summary","Дополнительно"));
    if (["socks","vless","vmess","shadowsocks","trojan","hysteria2","tuic"].includes(protocol)) {
      choices("network","Разрешённый трафик",{"":"TCP и UDP",tcp:"Только TCP",udp:"Только UDP"},previous.network,advanced);
    }
    if (["vless","vmess"].includes(protocol)) {
      choices("packet_encoding","Кодирование UDP",{"":"По умолчанию",xudp:"XUDP",packetaddr:"PacketAddr"},previous.packet_encoding,advanced);
    }
    choices("tcp_fast_open","TCP Fast Open",{false:"Выключено",true:"Включено"},String(Boolean(previous.tcp_fast_open)),advanced);
    if (["socks","shadowsocks"].includes(protocol)) {
      choices("udp_over_tcp","UDP поверх TCP",{false:"Выключено",true:"Включено"},String(Boolean(previous.udp_over_tcp)),advanced);
    }
    if (["vless","vmess","shadowsocks","trojan"].includes(protocol)) {
      choices("multiplex","Мультиплексирование",{false:"Выключено",true:"Включено"},String(Boolean(previous.multiplex?.enabled)),advanced);
    }
    if (protocol === "tuic") {
      choices("congestion_control","Контроль перегрузки",{"":"По умолчанию",cubic:"CUBIC",bbr:"BBR",new_reno:"New Reno"},previous.congestion_control,advanced);
      choices("udp_relay_mode","Режим UDP",{"":"По умолчанию",native:"Native",quic:"QUIC"},previous.udp_relay_mode,advanced);
    }
    const upstreams = Object.fromEntries((model.settings.profiles || []).filter(item =>
      item.id !== profile.id || copy).map(item => [item.id,item.name]));
    const upstream = previous.detour?.startsWith("node-") ? previous.detour.slice(5) : "";
    if (!previous.detour || upstream) {
      choices("upstream","Подключаться к серверу через",{"":"Напрямую",...upstreams},upstream,advanced);
    }
    details.append(advanced);
  }

  container.replaceChildren(field("Протокол",type),field("Название",name),
    children(element("div",undefined,"address-fields"),field("Адрес",address),field("Порт",port)),details);
  renderFields();
  return () => act({
    action:copy ? "copy-profile" : "save-profile", id:profile.id, name:name.value,
    profile:{type:type.value,fields:Object.fromEntries(Object.entries(parameters).map(([key,node]) => [key,node.value]))}
  },current.running ? "Сервер сохранён. Переподключитесь для применения" : "Сервер сохранён");
}

async function openServerEditor(id, copy) {
  try {
    const {profile} = await api("/api/action",{action:"profile-details",id});
    const content = element("div");
    const save = serverForm(content, profile, copy);
    dialog(copy ? "Копия сервера" : "Редактировать сервер",[],save);
    $("modal-fields").append(content);
  } catch (error) {
    notify(error.message,true);
  }
}

function serverRows(profiles) {
  return profiles.map(profile => {
    const active = model.settings.activeProfile === profile.id;
    const type = profile.outbound.type === "socks" ? "SOCKS5" : profile.outbound.type.toUpperCase();
    const meta = `${type} · ${profile.outbound.server}:${profile.outbound.server_port}`;
    const details = children(element("div"),element("strong",profile.name,active ? "selected" : ""),element("small",meta));
    const actions = element("div",undefined,"actions");
    const test = button(delays.get(profile.id) || "Тест", async () => {
      test.disabled = true;
      test.textContent = "Проверка…";
      try {
        const {delay} = await api("/api/action",{action:"delay",id:profile.id});
        delays.set(profile.id, delay+" мс");
      } catch (error) {
        delays.set(profile.id, "Тест");
        notify(error.message,true);
      }
      test.textContent = delays.get(profile.id);
      test.disabled = false;
    });
    test.disabled = !current.running;
    const activate = button(active ? "Выбран" : "Выбрать",() => run({action:"profile",id:profile.id},"Сервер выбран"));
    activate.disabled = active;
    actions.append(test,activate);
    if (!profile.source) {
      actions.append(button("Изменить",() => openServerEditor(profile.id,false)));
      actions.append(button("Удалить",() => confirmAction("Удалить сервер?",profile.name,
        {action:"remove-profile",id:profile.id})));
    } else {
      actions.append(button("Копировать",() => openServerEditor(profile.id,true)));
    }
    return children(element("div",undefined,"item"),details,actions);
  });
}

function confirmAction(title,text,payload) {
  dialog(title,[],() => act(payload),"Удалить");
  $("modal-fields").append(element("p",text,"muted"));
}

function goTo(section) {
  page = section;
  notify("");
  window.scrollTo(0,0);
  render();
}

function probeDialog() {
  const target = input("text","Домен или ссылка","https://gemini.google.com/app");
  const count = select({1:"Один запрос",8:"8 запросов с интервалом 5 секунд"},"1");
  const result = element("div",undefined,"probe-result");
  dialog("Проверить сайт и маршрут",[["Адрес",target],["Режим проверки",count]],async () => {
    const address = target.value.trim();
    if (!address) throw new Error("Укажите домен или ссылку");
    const attempts = Number(count.value);
    const rows = [];
    let success = 0;
    for (let index = 0; index < attempts && $("modal").open; index++) {
      result.replaceChildren(element("p",`Запрос ${index+1} из ${attempts}…`,"muted"),...rows);
      try {
        const response = await api("/api/action",{action:"probe",value:address});
        const ok = response.code >= 200 && response.code < 400;
        if (ok) success++;
        const row = children(element("div",undefined,"probe-row"),
          element("strong",response.code ? `HTTP ${response.code} · ${response.ms} мс` : response.error),
          element("small",[[response.route,response.server].filter(Boolean).join(" → "),response.rule]
            .filter(Boolean).join(" · ") || "Маршрут не найден в журнале"));
        row.classList.toggle("probe-fail",!ok);
        rows.push(row);
      } catch (error) {
        rows.push(element("div",error.message,"probe-row probe-fail"));
      }
      if (index+1 < attempts && $("modal").open) await new Promise(resolve => setTimeout(resolve,5000));
    }
    result.replaceChildren(element("p",`Успешные HTTP-ответы: ${success} из ${rows.length}`,"muted"),...rows);
    if ($("modal").open) await pollRuntime();
    return false;
  },"Начать проверку");
  $("modal-fields").append(result);
}

function showConfiguration() {
  goTo("config");
}

function activeProfileObj() {
  const profiles = model.settings?.profiles || [];
  return profiles.find(p => p.id === model.settings?.activeProfile) || profiles[0] || null;
}

function formatDuration(startedAt) {
  if (!startedAt) return "00:00:00";
  const sec = Math.max(0, Math.floor((Date.now() - new Date(startedAt).getTime()) / 1000));
  const h = String(Math.floor(sec / 3600)).padStart(2, "0");
  const m = String(Math.floor((sec % 3600) / 60)).padStart(2, "0");
  const s = String(sec % 60).padStart(2, "0");
  return `${h}:${m}:${s}`;
}

function formatCoords(lat, lon) {
  return `${Math.abs(lat).toFixed(2)}° ${lat >= 0 ? "N" : "S"}, ${Math.abs(lon).toFixed(2)}° ${lon >= 0 ? "E" : "W"}`;
}

async function toggleConnection() {
  const status = current.status || (current.running ? "connected" : "disconnected");
  const isBusyOrOn = status === "connected" || status === "connecting" || Boolean(current.running);
  const broken = model.settings?.mode === "rules" && Boolean(model.issues?.length);
  if (!isBusyOrOn && broken) {
    notify("Не удалось подключиться: " + model.issues[0], true);
    return;
  }
  if (isBusyOrOn) {
    try {
      await api("/api/action", {action: "disconnect"});
      current = {...current, running: false, status: "disconnected", statusError: ""};
      syncShell();
      notify("Клиент отключён");
      renderRightSidebar();
      render();
    } catch (err) {
      notify(err.message, true);
    }
    return;
  }
  current = {...current, running: false, status: "connecting", statusError: ""};
  syncShell();
  try {
    await api("/api/action", {action: "connect"});
    // Poll quickly while connecting so UI/spinner react instantly
    setTimeout(pollRuntime, 250);
  } catch (err) {
    current = {...current, running: false, status: "error", statusError: err.message};
    syncShell();
    notify(err.message, true);
  }
}

function buildGlobePayload(active, running) {
  const activeGeo = geoForProfile(active);
  const profiles = model.settings?.profiles || [];
  const activeId = active?.id || "";

  // Group all profiles by country/location for disconnected overview (pick best ping per location)
  const grouped = new Map();
  for (const p of profiles) {
    const g = geoForProfile(p);
    const hint = window.RouteGlobe ? window.RouteGlobe.coordsForName(p.name) : {lat: 50.11, lon: 10.5, code: "", country: ""};
    const lat = typeof g?.lat === "number" ? g.lat : hint.lat;
    const lon = typeof g?.lon === "number" ? g.lon : hint.lon;
    const code = (g?.countryCode || hint.code || "").toUpperCase();
    const country = g?.country || hint.country || "";
    const key = code || `${Math.round(lat / 2)}_${Math.round(lon / 2)}`;
    const rawDelay = delays.get(p.id);
    const pingMs = rawDelay && rawDelay !== "ошибка" ? parseInt(rawDelay, 10) : 0;
    const isSel = p.id === activeId;
    const prev = grouped.get(key);
    const better = !prev ||
      (isSel && !prev.selected) ||
      (!prev.selected && pingMs > 0 && (prev.pingMs <= 0 || pingMs < prev.pingMs));
    if (better) {
      grouped.set(key, {
        profileId: p.id,
        code: code || p.name.slice(0, 3).toUpperCase(),
        country,
        label: p.name,
        lat,
        lon,
        pingMs,
        pingText: pingMs > 0 ? `${pingMs} мс` : "",
        selected: isSel || Boolean(prev?.selected)
      });
    }
  }

  // Secondary active servers bound to enabled rule groups when connected
  const secondaryNodes = [];
  if (running && model.settings?.mode === "rules") {
    const seen = new Set([activeId]);
    for (const grp of (model.ruleGroups || [])) {
      if (!grp.enabled) continue;
      const pol = (grp.policy || "").trim();
      if (!pol || ["DIRECT", "PROXY", "REJECT", "REJECT-DROP"].includes(pol.toUpperCase())) continue;
      const target = profiles.find(p => p.id === pol || p.name === pol);
      if (!target || seen.has(target.id)) continue;
      seen.add(target.id);
      const tg = geoForProfile(target);
      const th = window.RouteGlobe ? window.RouteGlobe.coordsForName(target.name) : {lat: 50.11, lon: 10.5, code: "", country: ""};
      secondaryNodes.push({
        label: target.name,
        country: tg?.country || th.country || target.name,
        countryCode: (tg?.countryCode || th.code || "").toUpperCase(),
        lat: typeof tg?.lat === "number" ? tg.lat : th.lat,
        lon: typeof tg?.lon === "number" ? tg.lon : th.lon
      });
    }
  }

  return {
    connected: running,
    label: active?.name || "RoutePanel",
    country: activeGeo?.country,
    countryCode: activeGeo?.countryCode,
    lat: activeGeo?.lat,
    lon: activeGeo?.lon,
    homeLocation: userGeo,
    idleNodes: [...grouped.values()],
    secondaryNodes
  };
}

function syncShell() {
  const s = model.settings || {};
  const running = Boolean(current.running);
  const status = current.status || (running ? "connected" : "disconnected");
  const active = activeProfileObj();
  const powerBtn = $("power-toggle");
  if (powerBtn) {
    powerBtn.classList.toggle("disconnected", status === "disconnected" || status === "error");
    powerBtn.classList.toggle("connecting", status === "connecting");
    powerBtn.classList.toggle("error", status === "error");
    powerBtn.setAttribute("aria-pressed", String(status === "connected"));
    const titleMap = {
      connected: "Отключить VPN",
      connecting: "Подключение…",
      error: "Ошибка подключения — повторить",
      disconnected: "Подключиться к VPN"
    };
    powerBtn.title = titleMap[status] || "Подключиться к VPN";
    const labelMap = {
      connected: "ПОДКЛЮЧЕНО",
      connecting: "ПОДКЛЮЧЕНИЕ",
      error: "ОШИБКА",
      disconnected: "ОТКЛЮЧЕНО"
    };
    const powerTextEl = $("power-text");
    if (powerTextEl && !(status === "connecting" && powerTextEl.dataset.rpConnectingLoop === "1")) {
      powerTextEl.textContent = labelMap[status] || "ОТКЛЮЧЕНО";
    }
    $("session-timer").textContent = status === "connected" ? formatDuration(current.startedAt) : "00:00:00";
    $("active-ip").textContent = active?.outbound?.server || "—";
    const proto = active?.outbound?.type ? (active.outbound.type === "socks" ? "SOCKS5" : active.outbound.type.toUpperCase()) : "—";
    $("active-proto").textContent = proto;
  }
  if (window.RouteGlobe) {
    window.RouteGlobe.update(buildGlobePayload(active, running));
  }
  if (page === "home") {
    updateHomeGlobeHUD();
  }
}

function renameServerDialog(p) {
  const nameInput = input("text", "Название сервера", p.name);
  const fields = [["Новое название", nameInput]];
  if (p.customName && p.originalName) {
    const resetRow = children(element("div", undefined, "setting"),
      element("small", `Исходное: ${p.originalName}`, "muted"),
      button("Сбросить название", async () => {
        $("modal").close();
        await run({action: "reset-profile-name", id: p.id}, "Название сброшено к исходному", true);
      }));
    fields.push(["Подписка", resetRow]);
  }
  dialog("Переименовать сервер", fields, () =>
    act({action: "rename-profile", id: p.id, name: nameInput.value.trim()}, "Сервер переименован", true));
}

function renameSubscriptionDialog(sub) {
  const nameInput = input("text", "Название подписки", sub.name);
  dialog("Переименовать подписку", [["Новое название", nameInput]], () =>
    act({action: "rename-subscription", id: sub.id, name: nameInput.value.trim()}, "Подписка переименована"));
}

const pingAnims = new Map(); // profileId -> { timer, raf }
const PING_SPINNER_FRAMES = ["⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"];
const PING_REVEAL_GLYPHS = "·:/_-01aceox";

function findPingBadge(profileId) {
  if (!profileId) return null;
  const escaped = typeof CSS !== "undefined" && typeof CSS.escape === "function"
    ? CSS.escape(profileId)
    : String(profileId).replace(/["\\]/g, "\\$&");
  return document.querySelector('[data-ping-id="' + escaped + '"]');
}

function getPingTone(label) {
  if (!label || label === "пинг" || label === "…") return "";
  if (label === "ошибка") return "bad";
  const match = String(label).match(/(\d+)/);
  if (!match) return "";
  const ms = Number(match[1]);
  if (!Number.isFinite(ms)) return "";
  if (ms < 80) return "good";
  if (ms <= 160) return "warn";
  return "bad";
}

function applyPingTone(el, label) {
  if (!el || !el.classList || !el.classList.contains("server-ping")) return;
  el.classList.remove("ping-good", "ping-warn", "ping-bad", "err");
  const tone = getPingTone(label);
  if (tone === "good") el.classList.add("ping-good");
  else if (tone === "warn") el.classList.add("ping-warn");
  else if (tone === "bad") el.classList.add("ping-bad");
  if (label === "ошибка") el.classList.add("err");
}

function stopPingAnim(profileId) {
  const prev = pingAnims.get(profileId);
  if (!prev) return;
  if (prev.timer) clearInterval(prev.timer);
  if (prev.raf) cancelAnimationFrame(prev.raf);
  pingAnims.delete(profileId);
}

function startPingAnim(profileId, explicitEl) {
  stopPingAnim(profileId);
  delays.set(profileId, "…");
  let tick = 0;

  const renderFrame = () => {
    const badge = (explicitEl && explicitEl.isConnected && explicitEl.classList.contains("server-ping"))
      ? explicitEl
      : findPingBadge(profileId);
    const spin = PING_SPINNER_FRAMES[tick % PING_SPINNER_FRAMES.length];
    const num = String(10 + ((tick * 17 + profileId.length * 13) % 89));
    if (badge) {
      badge.dataset.rpPingAnim = "1";
      badge.classList.remove("ping-good", "ping-warn", "ping-bad", "err");
      badge.classList.add("pinging");
      badge.textContent = `${spin} ${num}`;
    }
    if (explicitEl && explicitEl.isConnected && explicitEl !== badge) {
      explicitEl.textContent = `${spin} ···`;
    }
    tick++;
  };

  renderFrame();
  const timer = setInterval(renderFrame, 60);
  pingAnims.set(profileId, { timer, raf: 0 });
}

function finishPingAnim(profileId, finalLabel, explicitEl) {
  stopPingAnim(profileId);
  const badge = (explicitEl && explicitEl.isConnected && explicitEl.classList.contains("server-ping"))
    ? explicitEl
    : findPingBadge(profileId);

  if (explicitEl && explicitEl.isConnected && explicitEl !== badge) {
    explicitEl.textContent = finalLabel === "ошибка" ? "Ошибка" : finalLabel;
  }
  if (!badge) return;

  badge.classList.remove("pinging");
  applyPingTone(badge, finalLabel);
  badge.dataset.rpPingAnim = "1";

  const chars = Array.from(finalLabel);
  const duration = 140;
  const start = performance.now();
  let lastStep = -1;
  const state = { timer: 0, raf: 0 };
  pingAnims.set(profileId, state);

  const step = (now) => {
    if (!badge.isConnected) {
      stopPingAnim(profileId);
      return;
    }
    const elapsed = now - start;
    const progress = Math.min(1, elapsed / duration);
    if (progress >= 1) {
      badge.textContent = finalLabel;
      delete badge.dataset.rpPingAnim;
      pingAnims.delete(profileId);
      return;
    }
    const stepIdx = Math.floor(elapsed / 42);
    if (stepIdx !== lastStep) {
      lastStep = stepIdx;
      const revealCount = Math.floor(progress * chars.length);
      let out = "";
      for (let i = 0; i < chars.length; i++) {
        const ch = chars[i];
        if (ch === " " || i < revealCount) {
          out += ch;
        } else {
          out += PING_REVEAL_GLYPHS[Math.floor(Math.random() * PING_REVEAL_GLYPHS.length)];
        }
      }
      badge.textContent = out;
    }
    state.raf = requestAnimationFrame(step);
  };

  state.raf = requestAnimationFrame(step);
}

async function pingProfile(p, badgeEl) {
  startPingAnim(p.id, badgeEl);
  let result = "ошибка";
  try {
    const {delay} = await api("/api/action", {action: "delay", id: p.id}, 8000);
    result = delay + " мс";
  } catch {
    result = "ошибка";
  }
  delays.set(p.id, result);
  finishPingAnim(p.id, result, badgeEl);
  if (window.RouteGlobe) {
    window.RouteGlobe.update(buildGlobePayload(activeProfileObj(), Boolean(current.running)));
  }
}

async function pingServerList(items) {
  const queue = [...items];
  const activeId = model.settings?.activeProfile || "";
  const workers = Array.from({length: Math.min(4, queue.length)}, async () => {
    while (queue.length) {
      const p = queue.shift();
      await pingProfile(p, null);
      if (p.id === activeId) {
        syncShell();
      }
    }
  });
  await Promise.all(workers);
  if (window.RouteGlobe) {
    window.RouteGlobe.update(buildGlobePayload(activeProfileObj(), Boolean(current.running)));
  }
  if (page === "home") syncShell();
}

function renderRightSidebar(targetEl) {
  const listEl = targetEl || $("server-list");
  if (!listEl) return;
  const profiles = model.settings?.profiles || [];
  const subs = model.settings?.subscriptions || [];
  const q = rightSearch.trim().toLowerCase();
  const filtered = profiles.filter(p => {
    const t = (p.outbound?.type || "").toLowerCase();
    const geo = geoForProfile(p);
    const matchFilter =
      rightFilter === "all" ||
      (rightFilter === "socks" && t === "socks") ||
      (rightFilter === "http" && t === "http") ||
      (rightFilter === "vless" && t === "vless") ||
      (rightFilter === "other" && !["socks", "http", "vless"].includes(t));
    const hay = [p.name, p.outbound?.server, t, geo?.country, geo?.city].filter(Boolean).join(" ").toLowerCase();
    return matchFilter && (!q || hay.includes(q));
  });

  const activeNodeTag = "node-" + (model.settings?.activeProfile || "");
  const targetGroup = null;

  if (!filtered.length) {
    listEl.replaceChildren(element("p", profiles.length ? "Ничего не найдено" : "Нажмите «+ Сервер» выше", "muted"));
    return;
  }

  const renderServerItem = (p, fromSub = false) => {
    const nodeTag = "node-" + p.id;
    const isSel = activeNodeTag === nodeTag;
    const rawType = (p.outbound?.type || "").toLowerCase();
    const type = rawType === "socks" ? "SOCKS5" : rawType === "hysteria2" ? "HY2" : rawType === "wireguard" ? "WG" : rawType === "shadowsocks" ? "SS" : rawType.toUpperCase();
    const geo = geoForProfile(p);
    const flag = window.RouteGlobe ? window.RouteGlobe.countryFlag(geo?.countryCode) : "🌐";
    const locText = geo
      ? [geo.country, geo.city].filter(Boolean).join(", ")
      : `${p.outbound?.server || ""}:${p.outbound?.server_port || ""}`;
    const delayLabel = delays.get(p.id) || "пинг";
    const isPinging = pingAnims.has(p.id) && pingAnims.get(p.id).timer;
    const pingBadge = element("span", isPinging ? "⠋ ··" : delayLabel, "server-ping" + (isPinging ? " pinging" : ""));
    pingBadge.dataset.pingId = p.id;
    if (!isPinging) applyPingTone(pingBadge, delayLabel);
    pingBadge.title = current.running ? "Проверить задержку через прокси" : "Проверить TCP-пинг сервера";
    pingBadge.addEventListener("click", async e => {
      e.stopPropagation();
      await pingProfile(p, pingBadge);
      if (p.id === model.settings?.activeProfile) syncShell();
    });
    const editBtn = element("span", "✎", "server-mini-btn");
    editBtn.title = p.source ? "Переименовать сервер" : "Редактировать / переименовать";
    editBtn.addEventListener("click", e => {
      e.stopPropagation();
      if (p.source) renameServerDialog(p);
      else openServerEditor(p.id, false);
    });
    const delBtn = element("span", "×", "server-mini-btn del");
    delBtn.title = "Удалить сервер";
    delBtn.addEventListener("click", e => {
      e.stopPropagation();
      confirmAction("Удалить сервер?", p.name, {action: "remove-profile", id: p.id});
    });
    const metaNode = fromSub
      ? children(element("span", undefined, "server-type sub-meta"),
          element("span", type, "sub-proto-badge"),
          element("span", locText, "sub-loc-text"))
      : element("span", `${type} · ${locText}`, "server-type");
    const item = children(
      element("button", undefined, "server-item" + (isSel ? " selected" : "") + (fromSub ? " from-sub" : "")),
      element("span", flag, "server-flag"),
      children(element("span", undefined, "server-info"),
        element("span", p.name, "server-city"),
        metaNode),
      children(element("span", undefined, "server-acts"), pingBadge, editBtn, delBtn)
    );
    item.type = "button";
    item.setAttribute("role", "option");
    item.setAttribute("aria-selected", String(isSel));
    item.addEventListener("click", () => {
      if (targetGroup) {
        if (!current.running) {
          notify("Подключите RoutePanel, чтобы переключить сервер в группе", true);
          return;
        }
        run({action: "select-group-member", id: targetGroup.tag, value: nodeTag}, `Группа «${targetGroup.name}» → ${p.name}`);
      } else {
        run({action: "profile", id: p.id}, `Активный сервер: ${p.name}`);
      }
    });
    return item;
  };

  // Group into Local Servers + collapsible Subscription sections with responsive 2-column grids
  const nodes = [];
  const locals = filtered.filter(p => !p.source);
  if (locals.length) {
    nodes.push(children(
      element("section", undefined, "server-section"),
      children(element("div", undefined, "server-sec-head"),
        element("span", `Локальные (${locals.length})`)),
      children(element("div", undefined, "server-grid"),
        ...locals.map(p => renderServerItem(p, false)))
    ));
  }
  for (const sub of subs) {
    const subItems = filtered.filter(p => p.source === sub.id);
    if (!subItems.length && q) continue;
    const isCollapsed = !q && collapsedSubs.has(sub.id);
    const toggleSubBtn = element("button", `${isCollapsed ? "▸" : "▾"} ${sub.name} (${subItems.length})`, "sub-collapse-btn");
    toggleSubBtn.type = "button";
    toggleSubBtn.title = isCollapsed ? "Показать серверы подписки" : "Скрыть серверы подписки";
    toggleSubBtn.addEventListener("click", () => {
      if (collapsedSubs.has(sub.id)) collapsedSubs.delete(sub.id);
      else collapsedSubs.add(sub.id);
      saveCollapsedSubs();
      renderRightSidebar();
    });
    const pingSubBtn = children(element("button", undefined, "server-mini-btn"), boltSvgIcon());
    pingSubBtn.type = "button";
    pingSubBtn.title = "Пинговать все серверы подписки";
    pingSubBtn.addEventListener("click", () => {
      if (collapsedSubs.has(sub.id)) {
        collapsedSubs.delete(sub.id);
        saveCollapsedSubs();
        renderRightSidebar();
      }
      pingServerList(subItems);
    });
    const renameSubBtn = element("button", "✎", "server-mini-btn");
    renameSubBtn.type = "button";
    renameSubBtn.title = "Переименовать подписку";
    renameSubBtn.addEventListener("click", () => renameSubscriptionDialog(sub));
    const refreshBtn = element("button", "↻", "server-mini-btn");
    refreshBtn.type = "button";
    refreshBtn.title = "Обновить подписку";
    refreshBtn.addEventListener("click", () => run(
      {action: "refresh", id: sub.id},
      res => `Подписка «${res.name || sub.name}» обновлена · серверов: ${res.count ?? 0}`,
      true
    ));
    const rmSubBtn = element("button", "×", "server-mini-btn del");
    rmSubBtn.type = "button";
    rmSubBtn.title = "Удалить подписку и все её серверы";
    rmSubBtn.addEventListener("click", () => confirmAction("Удалить подписку?", sub.name, {action: "remove-subscription", id: sub.id}));
    const secHead = children(element("div", undefined, "server-sec-head sub-head"),
      toggleSubBtn,
      children(element("div", undefined, "server-sec-actions"), pingSubBtn, renameSubBtn, refreshBtn, rmSubBtn));
    const sec = element("section", undefined, "server-section");
    sec.append(secHead);
    if (!isCollapsed) {
      sec.append(children(element("div", undefined, "server-grid server-grid-sub"),
        ...subItems.map(p => renderServerItem(p, true))));
    }
    nodes.push(sec);
  }
  listEl.replaceChildren(...nodes);
}

function searchSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.75");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const c = document.createElementNS(ns, "circle");
  c.setAttribute("cx", "11");
  c.setAttribute("cy", "11");
  c.setAttribute("r", "7");
  const l = document.createElementNS(ns, "line");
  l.setAttribute("x1", "21");
  l.setAttribute("y1", "21");
  l.setAttribute("x2", "16.65");
  l.setAttribute("y2", "16.65");
  svg.append(c, l);
  return svg;
}

function servers() {
  const searchInput = document.createElement("input");
  searchInput.type = "text";
  searchInput.className = "search-input";
  searchInput.id = "server-search";
  searchInput.placeholder = "Поиск сервера...";
  searchInput.setAttribute("aria-label", "Поиск сервера");
  searchInput.autocomplete = "off";
  searchInput.spellcheck = false;
  searchInput.value = rightSearch;
  searchInput.addEventListener("input", e => {
    rightSearch = e.target.value;
    renderRightSidebar();
  });
  const searchBox = children(element("div", undefined, "search-box"), searchSvgIcon(), searchInput);

  const filterDefs = [
    ["all", "Все"],
    ["socks", "SOCKS5"],
    ["http", "HTTP"],
    ["vless", "VLESS"],
    ["other", "Прочие"]
  ];
  const filtersEl = element("div", undefined, "filter-tabs");
  filtersEl.id = "server-filters";
  filtersEl.setAttribute("role", "tablist");
  filtersEl.setAttribute("aria-label", "Фильтр протоколов");
  for (const [key, label] of filterDefs) {
    const tab = element("button", label, "filter-tab" + (rightFilter === key ? " active" : ""));
    tab.type = "button";
    tab.dataset.filter = key;
    tab.addEventListener("click", () => {
      for (const other of filtersEl.querySelectorAll(".filter-tab")) other.classList.remove("active");
      tab.classList.add("active");
      rightFilter = key;
      renderRightSidebar();
    });
    filtersEl.append(tab);
  }

  const controlsBar = children(element("div", undefined, "servers-page-controls"), searchBox, filtersEl);

  const listEl = element("div", undefined, "server-list");
  listEl.id = "server-list";
  listEl.setAttribute("role", "listbox");
  listEl.setAttribute("aria-label", "Список серверов");
  renderRightSidebar(listEl);

  return [controlsBar, listEl];
}

function formatSpeed(bps) {
  const n = Number(bps || 0);
  if (!Number.isFinite(n) || n <= 0) return "0 Кбит/с";
  const kbps = (n * 8) / 1000;
  if (kbps < 1000) return `${Math.round(kbps)} Кбит/с`;
  return `${(kbps / 1000).toFixed(1)} Мбит/с`;
}

function home() {
  const s = model.settings;
  const profiles = s.profiles || [];
  const selected = activeProfileObj();
  const running = Boolean(current.running);
  const broken = s.mode === "rules" && Boolean(model.issues?.length);
  const proto = selected?.outbound?.type ? (selected.outbound.type === "socks" ? "SOCKS5" : selected.outbound.type.toUpperCase()) : "—";
  const activeGeo = geoForProfile(selected);
  const coords = activeGeo ? {lat: activeGeo.lat, lon: activeGeo.lon} : (window.RouteGlobe ? window.RouteGlobe.coordsForName(selected?.name) : {lat: 50.11, lon: 14.43});
  const flag = window.RouteGlobe ? window.RouteGlobe.countryFlag(activeGeo?.countryCode) : "🌐";
  const locText = activeGeo ? [activeGeo.city, activeGeo.country].filter(Boolean).join(", ") : (selected?.outbound?.server || "");

  if (!running) ensureUserGeo();
  // 1. Dotted Globe Hero Panel (clean HUD, no duplicate connect button)
  const globePanel = element("section", undefined, "globe-panel");
  const canvas = element("canvas", undefined, "globe-canvas");
  const badge = children(element("div", undefined, "globe-badge" + (running ? "" : " disconnected")),
    element("span", undefined, "globe-badge-dot"),
    element("span", running ? "Туннель активен" : (userGeo?.country ? `Отключено · ${userGeo.country}` : "Отключено")));
  const coordsText = running
    ? formatCoords(coords.lat, coords.lon)
    : (userGeo && Number.isFinite(userGeo.lat) && Number.isFinite(userGeo.lon) ? formatCoords(userGeo.lat, userGeo.lon) : "—");
  const coordsPill = element("div", coordsText, "globe-coords");
  coordsPill.id = "home-globe-coords";
  const hudTop = children(element("div", undefined, "globe-hud-top"), badge, coordsPill);

  const nodePill = running
    ? children(element("div", undefined, "node-pill node-pill-btn"),
        element("span", flag),
        element("strong", selected?.name || "Сервер не выбран"),
        element("span", selected ? `${locText} · ${proto}` : "Нажмите, чтобы добавить сервер", "small"))
    : (userGeo && userGeo.country
      ? children(element("div", undefined, "node-pill node-pill-btn"),
          element("span", window.RouteGlobe ? window.RouteGlobe.countryFlag(userGeo.countryCode) : "🌐"),
          element("strong", userGeo.country),
          element("span", [userGeo.city, selected ? `Выбран: ${selected.name}` : "Без VPN"].filter(Boolean).join(" · "), "small"))
      : children(element("div", undefined, "node-pill node-pill-btn"),
          element("span", "🌐"),
          element("strong", "Без VPN"),
          element("span", selected ? `Выбран: ${selected.name}` : "Подключитесь к серверу", "small")));
  nodePill.id = "home-node-pill";
  nodePill.setAttribute("role", "button");
  nodePill.setAttribute("tabindex", "0");
  nodePill.title = "Открыть раздел «Серверы»";
  nodePill.addEventListener("click", () => goTo("servers"));
  nodePill.addEventListener("keydown", e => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      goTo("servers");
    }
  });
  const hudBottom = children(element("div", undefined, "globe-hud-bottom"), nodePill);
  globePanel.append(canvas, hudTop, hudBottom);
  if (window.RouteGlobe) {
    requestAnimationFrame(() => window.RouteGlobe.mount(canvas, globePanel, buildGlobePayload(selected, running)));
  }

  // 2. Live Telemetry Grid (Download, Upload, Active Server Ping)
  const downBps = running ? Number(current.downBps || 0) : 0;
  const upBps = running ? Number(current.upBps || 0) : 0;
  const downTotal = Number(current.downTotal ?? current.connections?.downloadTotal ?? 0);
  const upTotal = Number(current.upTotal ?? current.connections?.uploadTotal ?? 0);
  const downCard = children(element("div", undefined, "metric-card"),
    element("div", "Загрузка", "metric-head"),
    element("div", running ? formatSpeed(downBps) : "0 Кбит/с", "metric-value"),
    element("div", running ? `${bytes(downTotal)} за сессию` : "Нет активной сессии", "metric-sub"));
  const upCard = children(element("div", undefined, "metric-card"),
    element("div", "Отдача", "metric-head"),
    element("div", running ? formatSpeed(upBps) : "0 Кбит/с", "metric-value"),
    element("div", running ? `${bytes(upTotal)} за сессию` : "Нет активной сессии", "metric-sub"));

  const activePing = running && selected ? delays.get(selected.id) : null;
  const pingValEl = element("div",
    running ? (activePing ? (activePing === "ошибка" ? "Ошибка" : activePing) : "—") : "—",
    "metric-value");
  pingValEl.id = "home-ping-val";
  const pingSubEl = element("div",
    !selected ? "Сервер не выбран" : (running ? "Автозамер каждые 15 с" : "Подключитесь для замера"),
    "metric-sub");
  const pingCard = children(element("div", undefined, "metric-card metric-card-btn"),
    element("div", "Задержка", "metric-head"),
    pingValEl,
    pingSubEl);
  pingCard.title = running ? "Измерить пинг активного сервера" : "Подключитесь к VPN для замера задержки";
  pingCard.addEventListener("click", async () => {
    if (!current.running) {
      notify("Сначала подключитесь к VPN", true);
      return;
    }
    if (!selected) return;
    pingValEl.textContent = "…";
    await pingProfile(selected, pingValEl);
    const fresh = delays.get(selected.id);
    if (fresh) pingValEl.textContent = fresh === "ошибка" ? "Ошибка" : fresh;
  });
  const telemetry = children(element("section", undefined, "telemetry-grid"), downCard, upCard, pingCard);
  telemetry.id = "home-telemetry";

  // 3. Compact Mode Bar (zero scroll, clean selectors only)
  const mode = select(modeLabels, s.mode, value => run({action: "mode", value}));
  const configs = Object.fromEntries((s.documents || []).map(doc => [doc.name, doc.name]));
  const file = select(configs, s.activeDoc, value => run({action: "active-document", name: value}, "Файл правил выбран"));
  const capture = select(captureLabels, s.capture, value => run({action: "listen", value}));
  for (const field of [mode, file, capture]) field.disabled = running || !field.options.length;
  const modeBar = children(element("section", undefined, "home-mode-bar"),
    mode,
    ...(s.mode === "rules" && Object.keys(configs).length ? [file] : []),
    capture);

  const issues = broken ? panel("Файл требует настройки",
    element("p", "Подключение приостановлено: часть правил или групп нельзя применить.", "muted"),
    element("div", model.issues.slice(0, 2).join("\n"), "issues"),
    button("Открыть конфигурации", showConfiguration)) : null;

  return [globePanel, telemetry, ...(issues ? [issues] : []), modeBar];
}

function updateActiveGroups(roots) {
  for (const root of roots) {
    for (const field of root.querySelectorAll("[data-live-group]")) {
      const tag = field.dataset.liveGroup;
      const active = current.activeMembers?.[tag];
      if (field.tagName === "SELECT") {
        if (active && document.activeElement !== field) field.value = active;
      } else {
        const group = current.groups?.find(entry => entry.tag === tag);
        if (!group) continue;
        const kind = group.kind === "fallback" ? "Резервирование" : "Выбор по задержке";
        const label = current.routeLabels?.[active];
        field.textContent = label ? kind+" · Активен "+label : kind+" · "+group.members.join(" → ");
      }
    }
  }
}

function subscriptionUsage(raw) {
  const values = Object.fromEntries(raw.split(";").map(value => value.trim().split("=")));
  const parts = [];
  if (values.download || values.upload || values.total) {
    const used = bytes(Number(values.download || 0) + Number(values.upload || 0));
    parts.push(values.total && Number(values.total) > 0 ? used+" / "+bytes(Number(values.total)) : used);
  }
  if (Number(values.expire) > 0) parts.push("До "+new Date(Number(values.expire)*1000).toLocaleDateString("ru"));
  return parts.join(" · ");
}

function importFiles() {
  const picker = input("file","");
  picker.multiple = true;
  picker.accept = ".conf,.module,.sgmodule,.js";
  picker.onchange = async () => {
    let count = 0;
    for (const file of picker.files) {
      if (file.size > 7_000_000) {
        notify("Файл слишком большой: "+file.name,true);
        return;
      }
      try {
        await act({action:"document", name:file.name, text:await file.text(), enabled:true});
        count++;
      } catch (error) {
        notify(error.message,true);
        return;
      }
    }
    if (count) notify("Импортировано файлов: "+count);
  };
  picker.click();
}

function newConfig() {
  const name = input("text","local.conf");
  dialog("Новая конфигурация",[["Имя файла",name]],async () => {
    const file = name.value.trim() || "local.conf";
    if ((model.settings.documents || []).some(doc => doc.name === file)) throw new Error("Файл с таким именем уже есть");
    await act({action:"document",name:file,text:"[Rule]\nFINAL,DIRECT\n",enabled:true});
    openDoc(file);
  },"Создать");
}

function importConfigLink() {
  const address = input("url","https://example.com/rules.conf");
  const name = input("text","Использовать имя из ссылки");
  dialog("Импорт по ссылке",[["Ссылка на файл",address],["Имя файла",name]],async () => {
    const result = await act({action:"download-document",value:address.value,name:name.value},"Файл загружен");
    openDoc(result.name);
  },"Импортировать");
}

function duplicateDocument(doc) {
  const suggested = doc.name.replace(/(\.[^.]+)$/," — копия$1");
  const name = input("text","Имя файла",suggested);
  dialog("Дублировать файл",[["Новое имя",name]],async () => {
    await act({action:"duplicate-document",name:doc.name,value:name.value},"Копия сохранена");
    openDoc(name.value.trim());
  },"Создать копию");
}

function openDoc(name) {
  editing = name;
  showSource = false;
  render();
}

async function download(doc) {
  const isJSON = (doc.name || "").toLowerCase().endsWith(".json");
  if (typeof window.showSaveFilePicker === "function") {
    try {
      const handle = await window.showSaveFilePicker({
        suggestedName: doc.name,
        types: isJSON
          ? [{description: "JSON резервная копия", accept: {"application/json": [".json"]}}]
          : [{description: "Конфигурация / Текст", accept: {"text/plain": [".conf", ".txt", ".module", ".sgmodule", ".js"]}}]
      });
      const writable = await handle.createWritable();
      await writable.write(doc.text);
      await writable.close();
      notify(`Файл «${doc.name}» сохранён`, false, true);
      return;
    } catch (err) {
      if (err?.name === "AbortError") return;
    }
  }
  const url = URL.createObjectURL(new Blob([doc.text],{type: isJSON ? "application/json;charset=utf-8" : "text/plain;charset=utf-8"}));
  const link = element("a");
  link.href = url;
  link.download = doc.name;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url),2000);
}

function summarizeConf(text) {
  let section = "";
  let rules = 0, groups = 0, hosts = 0;
  let dns = "Системный";
  let finalPol = "PROXY";
  for (const raw of (text || "").split("\n")) {
    const line = raw.trim();
    if (!line) continue;
    if (/^\[.*\]$/.test(line)) {
      section = line.slice(1, -1).trim().toLowerCase();
      continue;
    }
    if (section === "rule") {
      if (line.startsWith("# @group ")) groups++;
      else if (!line.startsWith("#") && !line.startsWith(";")) {
        rules++;
        const up = line.toUpperCase();
        if (up.startsWith("FINAL,") || up.startsWith("MATCH,")) {
          finalPol = line.split(",")[1]?.trim() || finalPol;
        }
      }
    } else if (section === "general" && !line.startsWith("#") && !line.startsWith(";")) {
      const idx = line.indexOf("=");
      if (idx > 0 && line.slice(0, idx).trim().toLowerCase() === "dns-server") {
        const val = line.slice(idx + 1).trim();
        if (val && val.toLowerCase() !== "system") dns = val.split(",")[0].trim();
      }
    } else if (section === "host" && !line.startsWith("#") && !line.startsWith(";") && line.includes("=")) {
      hosts++;
    }
  }
  return {rules, groups, hosts, dns, finalPol, size: bytes((text || "").length)};
}

function renameDocumentDialog(doc) {
  const field = input("text", "Новое название.conf", doc.name);
  dialog("Переименовать конфигурацию", [["Новое название файла", field]], async () => {
    const res = await act({action: "rename-document", name: doc.name, value: field.value.trim()}, "Конфигурация переименована", true);
    if (editing === doc.name && res?.name) editing = res.name;
    return res;
  });
}

function createTemplateConfig(defaultPolicy) {
  const isProxy = defaultPolicy === "PROXY";
  const suggested = isProxy ? "fast-vpn.conf" : "direct-only.conf";
  const nameField = input("text", suggested, suggested);
  dialog(isProxy ? "Чистый конфиг (всё через VPN)" : "Чистый конфиг (всё напрямую)", [["Название файла", nameField]], () => {
    let fname = nameField.value.trim();
    if (!fname) throw new Error("Укажите название файла");
    if (!fname.toLowerCase().endsWith(".conf")) fname += ".conf";
    const text = [
      "[General]",
      "use-local-host-item-for-proxy = false",
      "ipv6 = false",
      "",
      "[Rule]",
      "IP-CIDR,192.168.0.0/16,DIRECT,no-resolve",
      "IP-CIDR,10.0.0.0/8,DIRECT,no-resolve",
      "IP-CIDR,172.16.0.0/12,DIRECT,no-resolve",
      "IP-CIDR,127.0.0.0/8,DIRECT,no-resolve",
      `FINAL,${defaultPolicy}`,
      ""
    ].join("\n");
    return act({action: "document", name: fname, text, enabled: true}, `Создан конфиг «${fname}»`, true);
  }, "Создать");
}

function configurations() {
  const s = model.settings;
  const configs = s.documents || [];
  const modules = s.modules || [];
  const doc = [...configs,...modules].find(item => item.name === editing);
  if (doc) return editDocument(doc);
  const docs = configs.map(file => {
    const selected = file.name === s.activeDoc;
    const info = summarizeConf(file.text);
    const choose = button(selected ? "Активна" : "Использовать", () =>
      run({action:"active-document",name:file.name}, `Активная конфигурация: ${file.name}`, true),
      selected ? "primary" : undefined);
    choose.disabled = selected || current.running;
    const delBtn = button("×", () =>
      confirmAction("Удалить конфигурацию?", file.name, {action: "delete-document", name: file.name}), "icon");
    delBtn.title = "Удалить конфигурацию";
    delBtn.disabled = selected && current.running;
    const meta = [
      `Групп: ${info.groups}`,
      `Правил: ${info.rules}`,
      `Финал: ${info.finalPol}`,
      `DNS: ${info.dns}`,
      info.size
    ].join(" · ");
    return children(element("div", undefined, "cfg-card" + (selected ? " active" : "")),
      children(element("div", undefined, "cfg-card-top"),
        children(element("div", undefined, "cfg-card-info"),
          children(element("div", undefined, "cfg-card-title"),
            element("strong", file.name),
            ...(selected ? [element("span", "Активна", "proto-pill")] : [])),
          element("small", meta, "muted")),
        children(element("div", undefined, "actions"),
          ...(!selected ? [choose] : []),
          button("Открыть", () => openDoc(file.name)),
          button("DNS", () => editDNS(file)),
          button("✎", () => renameDocumentDialog(file), "icon"),
          button("Копия", () => duplicateDocument(file)),
          button("Экспорт", () => download(file)),
          delBtn)));
  });

  const result = [
    panel(`Конфигурации (${configs.length})`, ...(docs.length ? docs : [element("p","Импортируйте файл Shadowrocket .conf или создайте новый файл.","empty")]))
  ];

  if (modules.length) {
    const extra = modules.map(file => {
      const script = file.name.toLowerCase().endsWith(".js");
      const toggle = button(file.enabled ? "Выключить" : "Включить", () => run({
        action:"document",name:file.name,text:file.text,enabled:!file.enabled
      }));
      toggle.disabled = script || current.running;
      return children(element("div",undefined,"item"),children(element("div"),element("strong",file.name),
        element("small",script ? "Сохранённый скрипт" : file.enabled ? "Модуль включён" : "Модуль выключен")),
        children(element("div",undefined,"actions"),
          button("Открыть",() => openDoc(file.name)),
          button("✎", () => renameDocumentDialog(file), "icon"),
          toggle,
          button("×", () => confirmAction("Удалить файл?", file.name, {action: "delete-document", name: file.name}), "icon")));
    });
    result.push(panel(`Модули и скрипты (${modules.length})`, ...extra));
  }
  result.push(...diagnostics());
  return result;
}

function diagnostics() {
  const result = [];
  if (model.issues?.length) {
    result.push(panel("Требуют проверки",element("div",model.issues.join("\n"),"diagnostic error")));
  }
  if (model.warnings?.length) {
    result.push(panel("Совместимость",element("div",model.warnings.join("\n"),"diagnostic")));
  }
  return result;
}

function editDocument(doc) {
  const switchMode = button(showSource ? "К настройкам файла" : "Исходный текст",() => {
    showSource = !showSource;
    render();
  });
  const actions = children(element("div",undefined,"actions"),button("Назад",() => openDoc(null)),
    switchMode,button("Переименовать",() => renameDocumentDialog(doc)),button("Дублировать",() => duplicateDocument(doc)),button("Экспорт",() => download(doc)));
  const isScript = doc.name.toLowerCase().endsWith(".js");
  switchMode.hidden = isScript;
  const header = panel(doc.name,actions);
  if (showSource || isScript) {
    const field = element("textarea",undefined,"source");
    field.value = doc.text;
    field.setAttribute("aria-label","Исходный текст файла");
    const save = button("Сохранить текст",() => run({action:"document",name:doc.name,text:field.value,enabled:doc.enabled},
      current.running ? "Файл сохранён. Переподключитесь для применения" : "Файл сохранён"),"primary");
    return [header,panel(undefined,field,save),...diagnostics()];
  }
  const lines = doc.text.split("\n");
  const searchable = input("search","Поиск по правилам");
  const container = element("div",undefined,"table-wrap");
  const add = button("Добавить правило",() => editRule(doc,null));
  const list = panel("Правила",children(element("div",undefined,"toolbar"),searchable,add),container);
  function filter() {
    let inRules = false;
    const rows = [];
    for (const [index,line] of lines.entries()) {
      if (/^\s*\[/.test(line)) inRules = /^\s*\[rule\]/i.test(line);
      else if (inRules && line.trim() && !/^\s*[#;]/.test(line) &&
        line.toLowerCase().includes(searchable.value.toLowerCase())) {
        const parts = line.trim().split(",");
        rows.push([parts[0],parts.length === 2 ? "" : parts[1],parts.length === 2 ? parts[1] : parts[2],
          button("Изменить",() => editRule(doc,index,line))]);
      }
    }
    container.replaceChildren(table(["Тип","Условие","Политика",""],rows));
  }
  searchable.oninput = filter;
  filter();
  const groups = panel("Группы прокси",button("Добавить группу",() => editProxyGroup(doc)));
  for (const group of model.groupDefinitions?.[doc.name] || []) {
    groups.append(children(element("div",undefined,"item"),children(element("div"),element("strong",group.name),
      element("small",group.kind+" · "+group.members.length+" в списке")),
      button("Изменить",() => editProxyGroup(doc,group))));
  }
  const networking = panel("Сеть",children(element("div",undefined,"actions"),
    button("Настроить DNS",() => editDNS(doc)),button("Добавить хост",() => editHost(doc))));
  let inHosts = false;
  for (const raw of lines) {
    const line = raw.trim();
    if (/^\[.*\]$/.test(line)) {
      inHosts = line.slice(1,-1).trim().toLowerCase() === "host";
    } else if (inHosts && !/^[#;]/.test(line) && line.includes("=")) {
      const separator = line.indexOf("=");
      const host = line.slice(0,separator).trim();
      const addresses = line.slice(separator+1).trim();
      networking.append(children(element("div",undefined,"item"),
        children(element("div"),element("strong",host),element("small",addresses)),
        children(element("div",undefined,"actions"),
          button("Изменить хост",() => editHost(doc,line,host,addresses)),
          button("Удалить хост",() => confirmAction("Удалить хост?",host,{action:"save-host",name:doc.name,id:line})))));
    }
  }
  return [header,groups,networking,list,...diagnostics()];
}

function editHost(doc, original = "", domain = "", currentAddresses = "") {
  const host = input("text","example.com",domain);
  host.required = true;
  const addresses = input("text","192.0.2.1, 2001:db8::1",currentAddresses);
  addresses.required = true;
  dialog(original ? "Изменить хост" : "Добавить хост",[["Домен",host],["IP-адреса через запятую",addresses]],() =>
    act({action:"save-host",name:doc.name,id:original,value:host.value,text:addresses.value},
      current.running ? "Хост сохранён. Переподключитесь для применения" : "Хост сохранён"));
}

function editDNS(doc) {
  const values = {};
  let inGeneral = false;
  for (const raw of doc.text.split("\n")) {
    const line = raw.trim();
    if (/^\[.*\]$/.test(line)) {
      inGeneral = line.slice(1,-1).trim().toLowerCase() === "general";
    } else if (inGeneral && !/^[#;]/.test(line) && line.includes("=")) {
      const separator = line.indexOf("=");
      const key = line.slice(0,separator).trim().toLowerCase();
      if (!Object.hasOwn(values,key)) values[key] = line.slice(separator+1).trim();
    }
  }
  const toggles = {"":"По умолчанию",true:"Включено",false:"Выключено"};
  const fields = [
    ["dns-server","Основные DNS-серверы",input("text","system, https://dns.example/dns-query",values["dns-server"])],
    ["fallback-dns-server","Резервные DNS-серверы",input("text","Серверы через запятую",values["fallback-dns-server"])],
    ["dns-direct-system","Системный DNS для прямого маршрута",select(toggles,(values["dns-direct-system"] || "").toLowerCase())],
    ["ipv6","IPv6",select(toggles,(values.ipv6 || "").toLowerCase())],
    ["prefer-ipv6","Приоритет IPv6",select(toggles,(values["prefer-ipv6"] || "").toLowerCase())]
  ];
  const initial = fields.map(([, ,field]) => field.value);
  dialog("DNS конфигурации",fields.map(([,label,field]) => [label,field]),() => {
    const dns = Object.fromEntries(fields.filter(([, ,field],index) => field.value !== initial[index])
      .map(([key,,field]) => [key,field.value]));
    if (!Object.keys(dns).length) return;
    return act({action:"save-dns",name:doc.name,dns},
      current.running ? "DNS сохранён. Переподключитесь для применения" : "DNS сохранён");
  });
}

function editProxyGroup(doc, group = {members:[],options:{},kind:"select",name:"",line:0}) {
  const name = input("text","Например, GOOGLE",group.name);
  name.readOnly = Boolean(group.line);
  const kind = select({select:"Ручной выбор",fallback:"Резервирование","url-test":"Выбор по задержке"},group.kind);
  if (!kind.value) {
    notify("Этот тип группы пока можно настроить в исходном тексте",true);
    return;
  }
  const options = group.options;
  const fields = {
    use:select({false:"Выключено",true:"Включено"},options.use || "false"),
    "policy-regex-filter":input("text","Необязательно",options["policy-regex-filter"]),
    url:input("url","https://www.gstatic.com/generate_204",options.url),
    interval:input("number","300",options.interval),
    timeout:input("number","5",options.timeout),
    tolerance:input("number","50",options.tolerance),
    select:input("number","0",options.select)
  };
  const labels = {
    use:"Серверы из подписок","policy-regex-filter":"Фильтр по имени (регулярное выражение)",
    url:"URL для проверки",interval:"Интервал, секунды",timeout:"Тайм-аут, секунды",
    tolerance:"Допуск задержки, мс",select:"Номер сервера при запуске (с нуля)"
  };
  const members = [...(group.members || [])];
  const choices = {DIRECT:"Напрямую",PROXY:"Выбранный сервер"};
  for (const profile of model.settings.profiles || []) choices[profile.id] = profile.name;
  const otherDocs = [doc,...(model.settings.modules || []).filter(file => file.enabled && file.name !== doc.name)];
  for (const file of otherDocs) {
    let proxySection = false;
    for (const line of file.text.split("\n")) {
      if (/^\s*\[/.test(line)) {
        proxySection = /^\s*\[proxy\]\s*$/i.test(line);
      } else if (proxySection && !/^\s*[#;]/.test(line) && line.includes("=")) {
        const key = line.slice(0,line.indexOf("=")).trim();
        if (key) choices[key] = key;
      }
    }
    for (const entry of model.groupDefinitions?.[file.name] || []) {
      if (entry.name !== group.name) choices[entry.name] = "Группа "+entry.name;
    }
  }
  for (const sub of model.settings.subscriptions || []) choices[sub.id] = "Подписка · "+sub.name;

  const list = element("div",undefined,"group-members");
  function showMembers() {
    list.replaceChildren();
    for (const [index,member] of members.entries()) {
      const move = offset => {
        [members[index],members[index+offset]] = [members[index+offset],members[index]];
        showMembers();
      };
      const up = button("↑",() => move(-1),"icon");
      up.disabled = index === 0;
      up.setAttribute("aria-label","Поднять "+(choices[member] || member));
      const down = button("↓",() => move(1),"icon");
      down.disabled = index === members.length-1;
      down.setAttribute("aria-label","Опустить "+(choices[member] || member));
      const remove = button("×",() => {members.splice(index,1);showMembers();},"icon");
      remove.setAttribute("aria-label","Убрать "+(choices[member] || member)+" из группы");
      list.append(children(element("div",undefined,"item"),
        element("span",choices[member] || member),children(element("div",undefined,"actions"),up,down,remove)));
    }
    const available = Object.fromEntries(Object.entries(choices).filter(([id]) => !members.includes(id)));
    const add = select({"":"Выберите участника",...available},"");
    add.setAttribute("aria-label","Добавить участника");
    const addButton = button("Добавить",() => {
      if (!add.value) return;
      if (model.settings.subscriptions?.some(sub => sub.id === add.value)) fields.use.value = "true";
      members.push(add.value);
      showMembers();
    });
    addButton.disabled = true;
    add.onchange = () => { addButton.disabled = !add.value; };
    list.append(children(element("div",undefined,"actions"),add,addButton));
  }
  const selectedFields = Object.entries(fields).map(([key,node]) => [labels[key],node]);
  dialog(group.line ? "Настроить группу "+group.name : "Добавить группу",
    [["Название",name],["Тип",kind]],() => {
      const values = {...options};
      for (const [key,node] of Object.entries(fields)) {
        if (!node.parentElement.hidden) values[key] = node.value;
      }
      if (values.use === "false" && options.use === undefined) delete values.use;
      return act({action:"save-group",name:doc.name,group:{...group,name:name.value,kind:kind.value,members,options:values}},
        current.running ? "Группа сохранена. Переподключитесь для применения" : "Группа сохранена");
    });
  const form = $("modal-fields");
  form.append(element("h3","Участники"),list);
  for (const [label,node] of selectedFields) {
    form.append(children(element("label",undefined,"dialog-field"),element("span",label),node));
  }
  kind.onchange = () => {
    fields.url.parentElement.hidden = fields.interval.parentElement.hidden = kind.value === "select";
    fields.timeout.parentElement.hidden = kind.value !== "fallback";
    fields.tolerance.parentElement.hidden = kind.value !== "url-test";
    fields.select.parentElement.hidden = kind.value === "url-test";
  };
  kind.onchange();
  showMembers();
}

function editRule(doc,index,line = "DOMAIN-SUFFIX,,DIRECT") {
  const columns = line.trim().split(",");
  const simpleFinal = columns.length === 2 && /^(FINAL|MATCH)$/i.test(columns[0]);
  const kind = input("text","DOMAIN-SUFFIX",columns[0]);
  const value = input("text","example.com",simpleFinal ? "" : columns[1] || "");
  const policy = input("text","DIRECT, PROXY, REJECT или группа",simpleFinal ? columns[1] : columns[2] || "");
  const flags = input("text","no-resolve",columns.slice(3).join(","));
  dialog("Правило",[["Тип",kind],["Условие",value],["Политика",policy],["Параметры",flags]],async () => {
    const type = kind.value.trim().toUpperCase();
    const final = type === "FINAL" || type === "MATCH";
    if (!type || !policy.value.trim() || !final && !value.value.trim()) throw new Error("Заполните тип, условие и политику");
    const rule = [type,...(final ? [] : [value.value.trim()]),policy.value.trim(),...(flags.value.trim() ? [flags.value.trim()] : [])].join(",");
    const lines = doc.text.split("\n");
    if (index !== null) lines[index] = rule;
    else {
      const first = lines.findIndex(row => /^\s*\[rule\]\s*$/i.test(row));
      if (first < 0) lines.push("","[Rule]",rule);
      else lines.splice(first+1,0,rule);
    }
    await act({action:"document",name:doc.name,text:lines.join("\n"),enabled:doc.enabled},
      current.running ? "Правило сохранено. Переподключитесь для применения" : "Правило сохранено");
  });
}

function bytes(value) {
  if (!Number.isFinite(value)) return "—";
  for (const unit of ["Б","КБ","МБ","ГБ","ТБ"]) {
    if (value < 1024 || unit === "ТБ") return value.toLocaleString("ru",{maximumFractionDigits:1})+" "+unit;
    value /= 1024;
  }
}

function table(headers, rows) {
  const head = element("thead");
  head.append(children(element("tr"),...headers.map(label => element("th",label))));
  const body = element("tbody");
  for (const row of rows) {
    body.append(children(element("tr"),...row.map(value =>
      value instanceof HTMLElement ? children(element("td"),value) : element("td",value))));
  }
  if (!rows.length) {
    const empty = element("td","Нет записей","empty");
    empty.colSpan = headers.length;
    body.append(children(element("tr"),empty));
  }
  return children(element("table"),head,body);
}

function policyOptions() {
  const routes = {DIRECT: "Напрямую (DIRECT)", PROXY: "Основной сервер (PROXY)", REJECT: "Блокировать (REJECT)"};
  for (const group of model.groups || []) routes[group.name] = "Группа: " + group.name;
  for (const p of model.settings?.profiles || []) {
    if (p.name && !routes[p.name]) routes[p.name] = "Сервер: " + p.name;
  }
  return routes;
}

function quickRule(domain) {
  const policy = select(policyOptions(),"DIRECT");
  const host = input("text","example.com",domain);
  dialog("Создать правило", [["Домен",host],["Политика",policy]],() =>
    act({action:"quick-rule",text:host.value.trim()+"\n"+policy.value},
      current.running ? "Правило добавлено. Переподключитесь для применения" : "Правило добавлено"));
}

function ruleGroupDialog(existing) {
  const name = input("text","Например: Банки", existing ? existing.name : "");
  const policy = select(policyOptions(), existing ? existing.policy : "DIRECT");
  const icon = iconPicker(existing ? resolveGroupIconKey(existing) : "globe");
  const rulesText = element("textarea");
  rulesText.rows = 6;
  rulesText.placeholder = "По одному правилу на строку, например:\ntbank.ru\nDOMAIN-SUFFIX,sberbank.ru\nGEOIP,RU,no-resolve";
  if (existing && existing.rules) {
    rulesText.value = existing.rules.map(r => r.extra ? `${r.kind},${r.value},${r.extra}` : `${r.kind},${r.value}`).join("\n");
  }
  dialog(existing ? "Изменить группу правил" : "Новая группа правил", [
    ["Название группы", name],
    ["Куда направлять (политика / группа)", policy],
    ["Иконка", icon],
    ["Домены и правила", rulesText]
  ], () => {
    const entries = rulesText.value.split(/\r?\n/).map(s => s.trim()).filter(Boolean).map(line => {
      const parts = line.split(",").map(s => s.trim()).filter(Boolean);
      if (parts.length === 1) return {kind: "DOMAIN-SUFFIX", value: parts[0]};
      return {kind: parts[0].toUpperCase(), value: parts[1], extra: parts.slice(2).join(",")};
    });
    return act({
      action: "save-rule-group",
      ruleGroup: {
        original: existing ? existing.name : "",
        name: name.value.trim(),
        policy: policy.value,
        enabled: existing ? existing.enabled : true,
        icon: icon.value,
        rules: entries
      }
    }, res => res.reloaded ? "Группа сохранена и применена" : "Группа сохранена");
  });
}

function manualRuleDialog(targetGroup) {
  const kind = select({
    "DOMAIN-SUFFIX": "DOMAIN-SUFFIX (домен и поддомены)",
    "DOMAIN": "DOMAIN (точный домен)",
    "DOMAIN-KEYWORD": "DOMAIN-KEYWORD (ключевое слово)",
    "DOMAIN-REGEX": "DOMAIN-REGEX (регулярное выражение)",
    "GEOSITE": "GEOSITE (категория сайтов: youtube, category-ru, openai, discord)",
    "IP-CIDR": "IP-CIDR (IP или подсеть)",
    "GEOIP": "GEOIP (код страны, напр. RU)",
    "IP-ASN": "IP-ASN (номер AS, напр. AS13335)",
    "PROCESS-NAME": "PROCESS-NAME (процесс, напр. chrome.exe)",
    "RULE-SET": "RULE-SET (ссылка на список)"
  }, "DOMAIN-SUFFIX");
  const val = input("text", "tbank.ru или RU или 10.0.0.0/8");
  const extra = input("text", "no-resolve (необязательно)");
  const fields = [["Тип правила", kind], ["Значение", val], ["Дополнительно", extra]];
  let policy;
  if (!targetGroup) {
    policy = select(policyOptions(), "DIRECT");
    fields.push(["Политика / Прокси-группа", policy]);
  }
  dialog(targetGroup ? `Добавить правило в «${targetGroup.name}»` : "Добавить правило вручную", fields, () => {
    const entry = {kind: kind.value, value: val.value.trim(), extra: extra.value.trim()};
    if (targetGroup) {
      return act({
        action: "add-rules-to-group",
        ruleGroup: {name: targetGroup.name, policy: targetGroup.policy, icon: targetGroup.icon},
        entries: [entry]
      }, res => res.reloaded ? "Правило добавлено и применено" : "Правило добавлено");
    }
    entry.policy = policy.value;
    return act({action: "add-manual-rule", ruleEntry: entry},
      res => res.reloaded ? "Правило добавлено и применено" : "Правило добавлено");
  });
}

function addSelectedFromLogsDialog() {
  const entries = [...selectedRecRules.values()];
  if (!entries.length) {
    notify("Отметьте хотя бы один домен галочкой", true);
    return;
  }
  const existingGroups = model.ruleGroups || [];
  const modeOpts = {"__new__": "+ Создать новую группу"};
  for (const g of existingGroups) modeOpts[g.name] = `${g.name} → ${g.policy}`;
  const target = select(modeOpts, existingGroups.length ? existingGroups[0].name : "__new__");
  const newName = input("text", "Например: Банки");
  const newPolicy = select(policyOptions(), "DIRECT");
  const newIcon = iconPicker("bank");
  const syncVisibility = () => {
    const isNew = target.value === "__new__";
    newName.parentElement.hidden = !isNew;
    newPolicy.parentElement.hidden = !isNew;
    newIcon.parentElement.hidden = !isNew;
  };
  target.addEventListener("change", syncVisibility);
  dialog(`Добавить выбранные (${entries.length}) в группу`, [
    ["Группа правил", target],
    ["Название новой группы", newName],
    ["Политика новой группы", newPolicy],
    ["Иконка", newIcon]
  ], async () => {
    const isNew = target.value === "__new__";
    const groupName = isNew ? newName.value.trim() : target.value;
    if (!groupName) throw new Error("Укажите название группы");
    const res = await act({
      action: "add-rules-to-group",
      ruleGroup: {name: groupName, policy: newPolicy.value, icon: newIcon.value},
      entries
    }, r => `Добавлено правил: ${r.added}` + (r.reloaded ? " · применено" : ""));
    selectedRecRules.clear();
    return res;
  }, "Добавить");
  syncVisibility();
}

let pulseRafId = 0;

function stopRoutingPulses() {
  if (pulseRafId) {
    cancelAnimationFrame(pulseRafId);
    pulseRafId = 0;
  }
}

function finalPolicyFromRules() {
  const ungrouped = model.ungroupedRules || [];
  const finalRule = ungrouped.find(r => r.kind === "FINAL" || r.kind === "MATCH");
  return finalRule?.policy || "PROXY";
}

function buildRoutingDiagram(groups) {
  stopRoutingPulses();
  const finalPol = finalPolicyFromRules();
  const shown = (groups || []).slice(0, 5);
  const nodes = [
    ...shown,
    {name: "Остальной трафик", policy: finalPol === "PROXY" ? "VPN · PROXY" : finalPol, enabled: true, isDefault: true}
  ];
  const height = Math.max(150, nodes.length * 44 + 24);
  const midY = Math.round(height / 2);
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("class", "routing-svg");
  svg.setAttribute("viewBox", `0 0 720 ${height}`);
  const running = Boolean(current.running);
  const dark = document.documentElement.dataset.theme === "dark";
  const boxFill = dark ? "#1d222c" : "#ffffff";
  const boxStroke = dark ? "#2e3543" : "#dddddd";
  const txtMain = dark ? "#f3f4f6" : "#080808";
  const txtSub = dark ? "#9ca3af" : "#777777";
  const coreFill = dark ? "#f3f4f6" : "#080808";
  const coreTxt = dark ? "#0f1115" : "#ffffff";

  const mk = (tag, attrs, text) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs || {})) el.setAttribute(k, String(v));
    if (text !== undefined) el.textContent = text;
    return el;
  };

  // Input arc
  const inPath = mk("path", {
    class: "route-arc " + (running ? "active-blue" : "inactive"),
    d: `M 116 ${midY} C 168 ${midY}, 190 ${midY}, 240 ${midY}`
  });
  svg.append(inPath);

  const pulseSpecs = [{path: inPath, active: running, direct: false, speed: 0.0085, t: 0.0}];

  nodes.forEach((g, idx) => {
    const y = 26 + idx * 44;
    const isDirect = String(g.policy).toUpperCase() === "DIRECT";
    const active = running && g.enabled;
    const cls = !active ? "inactive" : (isDirect ? "active-direct" : "active-blue");
    const arcPath = mk("path", {
      class: "route-arc " + cls,
      d: `M 352 ${midY} C 425 ${midY}, 440 ${y}, 500 ${y}`
    });
    svg.append(arcPath);
    pulseSpecs.push({path: arcPath, active, direct: isDirect, speed: 0.0055, t: ((idx + 1) * 0.19) % 1});
  });

  // Animated Data Pulses Layer
  const pulseLayer = mk("g", {id: "pulseLayer"});
  svg.append(pulseLayer);

  nodes.forEach((g, idx) => {
    const y = 26 + idx * 44;
    const isDirect = String(g.policy).toUpperCase() === "DIRECT";
    const grp = mk("g", {transform: `translate(500, ${y - 17})`, opacity: g.enabled ? "1" : "0.45"});
    grp.append(
      mk("rect", {width: 212, height: 34, rx: 17, fill: boxFill, stroke: g.isDefault ? "#3b82f6" : boxStroke, "stroke-width": 1}),
      mk("circle", {cx: 16, cy: 17, r: 4.5, fill: isDirect ? "#888888" : "#3b82f6"}),
      mk("text", {x: 28, y: 21, "font-size": 12, "font-weight": 500, fill: txtMain}, g.name.slice(0, 16)),
      mk("text", {x: 200, y: 21, "text-anchor": "end", "font-size": 11, fill: txtSub}, String(g.policy).slice(0, 14))
    );
    svg.append(grp);
  });

  // Source box
  const src = mk("g", {transform: `translate(6, ${midY - 25})`});
  src.append(
    mk("rect", {width: 110, height: 50, rx: 14, fill: boxFill, stroke: boxStroke, "stroke-width": 1}),
    mk("text", {x: 55, y: 22, "text-anchor": "middle", "font-size": 12, "font-weight": 600, fill: txtMain}, "Устройство"),
    mk("text", {x: 55, y: 38, "text-anchor": "middle", "font-size": 11, fill: txtSub}, "Весь трафик")
  );
  svg.append(src);

  // Core box
  const core = mk("g", {transform: `translate(240, ${midY - 32})`});
  core.append(
    mk("rect", {width: 112, height: 64, rx: 18, fill: coreFill}),
    mk("circle", {cx: 56, cy: 22, r: 9, fill: "none", stroke: "#3b82f6", "stroke-width": 1.5, "stroke-dasharray": "3 2"}),
    mk("circle", {cx: 56, cy: 22, r: 3.2, fill: "#3b82f6"}),
    mk("text", {x: 56, y: 46, "text-anchor": "middle", "font-size": 12, "font-weight": 600, fill: coreTxt}, "RoutePanel"),
    mk("text", {x: 56, y: 58, "text-anchor": "middle", "font-size": 10, fill: txtSub}, "sing-box")
  );
  svg.append(core);

  const dots = pulseSpecs.map(spec => {
    const c = mk("circle", {r: 3.3, class: spec.direct ? "route-pulse direct" : "route-pulse"});
    c.style.opacity = spec.active ? "0.92" : "0";
    pulseLayer.append(c);
    return {...spec, el: c};
  });

  function animatePulses() {
    if (!svg.isConnected) {
      pulseRafId = 0;
      return;
    }
    for (const d of dots) {
      if (!d.active) {
        d.el.style.opacity = "0";
        continue;
      }
      d.el.style.opacity = "0.92";
      d.t = (d.t + d.speed) % 1;
      try {
        const len = d.path.getTotalLength();
        const pt = d.path.getPointAtLength(d.t * len);
        d.el.setAttribute("cx", pt.x);
        d.el.setAttribute("cy", pt.y);
      } catch {}
    }
    pulseRafId = requestAnimationFrame(animatePulses);
  }
  if (running) {
    pulseRafId = requestAnimationFrame(animatePulses);
  }

  const legend = children(element("div", undefined, "diagram-legend"),
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot blue"), document.createTextNode("Туннель / Прокси")),
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot gray"), document.createTextNode("Напрямую")));
  return children(element("section", undefined, "diagram-panel"),
    children(element("div", undefined, "diagram-head"), element("span", "Схема разделения трафика", "diagram-label"), legend),
    svg);
}

function allUngroupedRulesDialog() {
  const rules = model.ungroupedRules || [];
  const search = input("search", "Поиск по домену, IP или политике...");
  const wrap = element("div", undefined, "rules-modal-scroll");
  const draw = () => {
    const q = search.value.trim().toLowerCase();
    const filtered = rules.filter(r => !q || (r.raw || "").toLowerCase().includes(q));
    wrap.replaceChildren(table(["Тип", "Значение", "Политика", "Опции", ""], filtered.map(r => [
      r.kind,
      r.value || "—",
      r.policy,
      r.extra || "—",
      r.kind !== "FINAL" && r.kind !== "MATCH" ? button("×", async () => {
        await run({action: "delete-manual-rule", line: r.line, text: r.raw}, "Правило удалено");
        allUngroupedRulesDialog();
      }, "icon") : ""
    ])));
  };
  search.addEventListener("input", draw);
  draw();
  dialog(`Отдельные правила файла (${rules.length})`, [], () => true, "Закрыть", true);
  $("modal-fields").replaceChildren(search, wrap);
}

function routing() {
  const groups = model.ruleGroups || [];
  const ungrouped = model.ungroupedRules || [];
  const diagram = buildRoutingDiagram(groups);
  const groupNodes = groups.map(g => {
    const isOpen = expandedRuleGroups.has(g.name);
    const card = element("div", undefined, "rg-card" + (g.enabled ? "" : " disabled"));
    const title = children(element("div", undefined, "rg-title"),
      element("span", isOpen ? "▾" : "▸", "rg-chev"),
      groupIconSvg(resolveGroupIconKey(g)),
      element("span", g.name),
      element("span", pluralRu((g.rules || []).length, "правило", "правила", "правил"), "rg-count"));
    title.addEventListener("click", () => {
      if (isOpen) expandedRuleGroups.delete(g.name);
      else expandedRuleGroups.add(g.name);
      render();
    });
    const polSel = select(policyOptions(), g.policy, value => run({
      action: "save-rule-group",
      ruleGroup: {original: g.name, name: g.name, policy: value, enabled: g.enabled, icon: g.icon, rules: g.rules}
    }, "Политика группы обновлена"));
    const toggle = element("button", undefined, "pill-switch");
    toggle.type = "button";
    toggle.setAttribute("role", "switch");
    toggle.setAttribute("aria-checked", String(Boolean(g.enabled)));
    toggle.title = "Включить / выключить группу";
    toggle.addEventListener("click", () => {
      g.enabled = !g.enabled;
      toggle.setAttribute("aria-checked", String(g.enabled));
      card.classList.toggle("disabled", !g.enabled);
      clearTimeout(toggleDebounceTimer);
      toggleDebounceTimer = setTimeout(() => {
        run({action: "toggle-rule-group", name: g.name, enabled: g.enabled},
          g.enabled ? `Группа «${g.name}» включена` : `Группа «${g.name}» выключена`);
      }, 450);
    });
    const actions = children(element("div", undefined, "actions"),
      polSel,
      button("+ Правило", () => manualRuleDialog(g)),
      button("Изменить", () => ruleGroupDialog(g)),
      button("×", () => run({action: "delete-rule-group", name: g.name}, "Группа удалена"), "icon"),
      toggle);
    card.append(children(element("div", undefined, "rg-head"), title, actions));
    if (isOpen) {
      const list = element("div", undefined, "rg-rules");
      if (!(g.rules || []).length) {
        list.append(element("small", "В группе пока нет правил. Нажмите «+ Правило» или добавьте домены из логов.", "muted"));
      }
      for (const r of g.rules || []) {
        const text = r.extra ? `${r.kind},${r.value},${r.extra}` : `${r.kind},${r.value}`;
        const row = children(element("div", undefined, "rg-rule-row"),
          element("span", text, "rg-rule-code"),
          button("×", () => {
            const nextRules = (g.rules || []).filter(item => item !== r);
            run({
              action: "save-rule-group",
              ruleGroup: {original: g.name, name: g.name, policy: g.policy, enabled: g.enabled, icon: g.icon, rules: nextRules}
            }, "Правило удалено из группы");
          }, "icon"));
        list.append(row);
      }
      card.append(list);
    }
    return card;
  });

  const finalPol = finalPolicyFromRules();
  const activeSrv = activeProfileObj();
  const defaultDest = finalPol === "PROXY"
    ? `VPN · ${activeSrv ? activeSrv.name : "PROXY"}`
    : finalPol;
  const defaultCard = children(element("div", undefined, "rg-card default-route"),
    children(element("div", undefined, "rg-head"),
      children(element("div", undefined, "rg-title"),
        groupIconSvg("globe"),
        element("span", "Весь остальной трафик")),
      element("span", defaultDest, "proto-pill")));

  const groupsScroll = children(element("div", undefined, "rg-groups-scroll"),
    ...(groupNodes.length ? groupNodes : [element("p", "Групп пока нет. Нажмите «+ Новая группа» или «+ Из логов», чтобы настроить исключения.", "muted")]),
    defaultCard);
  const groupsPanel = children(element("section", undefined, "panel routing-groups-panel"),
    element("h2", "Группы правил (" + groups.length + ")"),
    groupsScroll);

  return [children(element("div", undefined, "routing-fixed-layout"), diagram, groupsPanel)];
}

function attemptsFromLogs(logs) {
  const routes = new Map(Object.entries(current.routeLabels || model.routeLabels || {}));
  routes.set("direct", "Напрямую");
  const history = new Map();
  for (const log of logs) {
    const connection = log.match(/\[(\d+) [^\]]+\]/);
    if (!connection) continue;
    const id = connection[1];
    const destination = log.match(/inbound(?: packet)? connection to (\S+)/);
    if (destination) {
      const endpoint = destination[1];
      const host = endpoint.match(/^([^:[\]]+):\d+$/)?.[1];
      history.set(id, {endpoint, host: host && !/^\d+(?:\.\d+){3}$/.test(host) ? host : "", result:"Попытка"});
    }
    const attempt = history.get(id);
    if (!attempt) continue;
    const matched = log.match(/router: match\[\d+\] (.+) => route\(([^)]+)\)/);
    if (matched) {
      attempt.rule = matched[1];
      attempt.outbound = routes.get(matched[2]) || matched[2];
      attempt.result = "Маршрут выбран";
    }
    const route = log.match(/outbound\/[^\[]+\[([^\]]+)\]: outbound/);
    if (route && !attempt.rule) {
      attempt.outbound = routes.get(route[1]) || route[1];
      attempt.result = "Маршрут выбран";
    }
    if (/connection (?:upload|download) finished/i.test(log)) attempt.result = "Завершено";
    if (/reject|blocked/i.test(log.slice(log.indexOf(connection[0]) + connection[0].length).split(": inbound")[0])) {
      attempt.result = "Заблокировано";
    } else if (/\bERROR\b/.test(log)) {
      attempt.result = "Ошибка";
    }
  }
  return [...history.values()].reverse();
}

function domainMatchesRule(host, rule) {
  const h = (host || "").toLowerCase();
  const v = (rule.value || "").toLowerCase().replace(/^\.+|\.+$/g, "");
  if (!h || !v) return false;
  if (rule.kind === "DOMAIN") return h === v;
  if (rule.kind === "DOMAIN-SUFFIX") return h === v || h.endsWith("." + v);
  if (rule.kind === "DOMAIN-KEYWORD") return h.includes(v);
  return false;
}

function findDomainMatch(host) {
  for (const g of model.ruleGroups || []) {
    for (const r of g.rules || []) {
      if (domainMatchesRule(host, r)) {
        return {label: `${g.name} (${g.policy})`, enabled: g.enabled};
      }
    }
  }
  for (const r of model.ungroupedRules || []) {
    if (domainMatchesRule(host, r)) {
      return {label: `Правило (${r.policy})`, enabled: true};
    }
  }
  return null;
}

function trafficBody() {
  const wrapper = element("div");
  const needle = trafficFilter.toLowerCase();
  const logs = current.logs || [];
  if (trafficTab === "recorded") {
    const isRecording = Boolean(current.recording);
    const sourceList = (recPaused && recFrozenList) ? recFrozenList : (current.recordedDomains || []);
    const allGroups = sourceList.filter(g =>
      !needle || g.base.includes(needle) || (g.hosts || []).some(h => h.host.includes(needle)));
    const groups = hideExistingRec ? allGroups.filter(g => !findDomainMatch(g.base)) : allGroups;
    const toggleRecBtn = button(isRecording ? "Стоп" : "Старт", async () => {
      const next = !isRecording;
      recPaused = false;
      recFrozenList = null;
      await run({action: "toggle-domain-record", enabled: next}, next ? "Запись доменов включена" : "Запись доменов остановлена");
    }, isRecording ? undefined : "primary");
    toggleRecBtn.disabled = !current.running;
    const pauseBtn = button(recPaused ? "Продолжить" : "Пауза", () => {
      if (recPaused) {
        recPaused = false;
        recFrozenList = null;
      } else {
        recPaused = true;
        recFrozenList = current.recordedDomains || [];
      }
      $("traffic-body").replaceChildren(trafficBody());
    });
    pauseBtn.disabled = !current.running || !isRecording;
    const recordBtn = button("", async () => {
      selectedRecRules.clear();
      recPaused = false;
      recFrozenList = null;
      await run({action: "start-domain-record"}, "Запись очищена — откройте нужный сайт, и домены появятся ниже");
    }, "icon");
    recordBtn.title = "Очистить и начать заново";
    recordBtn.setAttribute("aria-label", "Очистить и начать заново");
    recordBtn.append(trashSvgIcon());
    recordBtn.disabled = !current.running;
    const addBtn = button(`Добавить выбранные (${selectedRecRules.size}) в группу`, addSelectedFromLogsDialog, "primary");
    addBtn.disabled = selectedRecRules.size === 0;
    const hideCb = element("input");
    hideCb.type = "checkbox";
    hideCb.checked = hideExistingRec;
    hideCb.addEventListener("change", () => {
      hideExistingRec = hideCb.checked;
      $("traffic-body").replaceChildren(trafficBody());
    });
    const hideLabel = children(element("label", undefined, "rec-toggle"), hideCb, element("span", "Скрыть добавленные"));
    const statusText = !current.running
      ? "Подключите RoutePanel для записи доменов"
      : (!isRecording
          ? `Запись выключена · сохранено: ${groups.length}`
          : (recPaused ? `На паузе · показано ${groups.length} из ${allGroups.length}` : `Запись активна · доменов: ${groups.length}`));
    const bar = children(element("div", undefined, "rec-bar"),
      toggleRecBtn,
      pauseBtn,
      recordBtn,
      addBtn,
      hideLabel,
      element("small", statusText, "muted"));
    wrapper.append(bar);
    if (!groups.length) {
      wrapper.append(element("p", hideExistingRec && allGroups.length
        ? "Все записанные домены уже добавлены в правила."
        : (!isRecording
            ? "Запись доменов выключена по умолчанию. Нажмите «Старт», когда нужно отследить домены."
            : "Пока нет записанных доменов. Откройте нужный сайт (например, банк) — домены появятся здесь."), "muted"));
      return wrapper;
    }
    for (const g of groups) {
      const suffixKey = "DOMAIN-SUFFIX|" + g.base;
      const baseMatch = findDomainMatch(g.base);
      const box = element("div", undefined, "rec-group" + (baseMatch ? " covered" : ""));
      const cb = element("input");
      cb.type = "checkbox";
      cb.checked = selectedRecRules.has(suffixKey);
      cb.title = `Выбрать весь домен *.${g.base} (DOMAIN-SUFFIX)`;
      cb.addEventListener("change", () => {
        if (!recPaused) {
          recPaused = true;
          recFrozenList = current.recordedDomains || [];
        }
        if (cb.checked) selectedRecRules.set(suffixKey, {kind: "DOMAIN-SUFFIX", value: g.base});
        else selectedRecRules.delete(suffixKey);
        $("traffic-body").replaceChildren(trafficBody());
      });
      const isOpen = expandedRecBases.has(g.base);
      const toggleSubs = button(`${isOpen ? "▾" : "▸"} ${pluralRu((g.hosts || []).length, "адрес", "адреса", "адресов")}`, () => {
        if (!recPaused) {
          recPaused = true;
          recFrozenList = current.recordedDomains || [];
        }
        if (isOpen) expandedRecBases.delete(g.base);
        else expandedRecBases.add(g.base);
        $("traffic-body").replaceChildren(trafficBody());
      });
      const checkLabel = children(element("label", undefined, "rec-check-label"),
        cb,
        element("span", `*.${g.base}`, "rec-base"));
      const head = children(element("div", undefined, "rec-head"), checkLabel);
      if (baseMatch) {
        head.append(element("span", (baseMatch.enabled ? "✓ " : "⏸ ") + baseMatch.label, "rec-badge" + (baseMatch.enabled ? "" : " off")));
      }
      head.append(element("span", `${g.lastRoute || "—"} · ${g.totalHits} зап.`, "rec-meta"), toggleSubs);
      box.append(head);
      if (isOpen) {
        const subs = element("div", undefined, "rec-subs");
        for (const h of g.hosts || []) {
          const exactKey = "DOMAIN|" + h.host;
          const hostMatch = findDomainMatch(h.host);
          const scb = element("input");
          scb.type = "checkbox";
          scb.checked = selectedRecRules.has(exactKey);
          scb.addEventListener("change", () => {
            if (!recPaused) {
              recPaused = true;
              recFrozenList = current.recordedDomains || [];
            }
            if (scb.checked) selectedRecRules.set(exactKey, {kind: "DOMAIN", value: h.host});
            else selectedRecRules.delete(exactKey);
            $("traffic-body").replaceChildren(trafficBody());
          });
          const subRow = children(element("label", undefined, "rec-sub"),
            scb,
            element("span", h.host));
          if (hostMatch) {
            subRow.append(element("span", (hostMatch.enabled ? "✓ " : "⏸ ") + hostMatch.label, "rec-badge" + (hostMatch.enabled ? "" : " off")));
          }
          subRow.append(element("span", `(${h.lastRoute || "—"} · ${h.hits})`));
          subs.append(subRow);
        }
        box.append(subs);
      }
      wrapper.append(box);
    }
    return wrapper;
  }
  if (trafficTab === "dns" || trafficTab === "core") {
    const filtered = logs.filter(line => (trafficTab === "core" || /\bdns\b/i.test(line)) &&
      line.toLowerCase().includes(needle));
    return children(wrapper,element("pre",filtered.join("\n") || "Нет записей"));
  }
  if (trafficTab === "history") {
    const attempts = attemptsFromLogs(logs).filter(attempt =>
      [attempt.host, attempt.endpoint, attempt.rule, attempt.outbound, attempt.result].join(" ").toLowerCase().includes(needle));
    return children(wrapper, children(element("div", undefined, "table-wrap"),
      table(["Домен или IP", "Правило", "Маршрут", "Состояние", ""], attempts.map(attempt => [
        attempt.host || attempt.endpoint,
        attempt.rule || "—",
        attempt.outbound || "—",
        attempt.result,
        attempt.host ? button("Создать правило", () => quickRule(attempt.host)) : ""
      ]))));
  }
  const session = current.connections || {};
  const labels = new Map(Object.entries(current.routeLabels || model.routeLabels || {}));
  const records = (session.connections || []).map(connection => {
    const meta = connection.metadata || {};
    const host = meta.host || meta.destinationIP || "—";
    const rule = [connection.rule,connection.rulePayload].filter(Boolean).join(" ");
    const chain = (connection.chains || []).map(tag => labels.get(tag) || tag).join(" → ");
    return {host,meta,rule,chain,connection};
  }).filter(row => [row.host,row.rule,row.chain].join(" ").toLowerCase().includes(needle));
  const stats = children(element("div",undefined,"stats"),element("small","Активные · "+records.length),
    element("small","↓ "+bytes(session.downloadTotal)),element("small","↑ "+bytes(session.uploadTotal)));
  const rows = records.map(({host,meta,rule,chain,connection}) => [
    host,meta.network || "—",rule || "—",chain || "—",bytes(connection.download),
    meta.host ? button("Создать правило",() => quickRule(meta.host)) : ""
  ]);
  return children(wrapper,stats,children(element("div",undefined,"table-wrap"),
    table(["Домен или IP","Сеть","Правило","Маршрут","Загружено",""],rows)));
}

function traffic() {
  const tabs = {recorded:"Запись доменов",active:"Активные",history:"Попытки",dns:"DNS",core:"Журнал ядра"};
  const kind = select(tabs,trafficTab,async value => {
    trafficTab = value;
    await pollRuntime();
    if ($("traffic-body")) $("traffic-body").replaceChildren(trafficBody());
  });
  const filter = input("search","Поиск по подключениям",trafficFilter);
  filter.setAttribute("aria-label","Поиск по подключениям");
  filter.oninput = () => {
    trafficFilter = filter.value;
    $("traffic-body").replaceChildren(trafficBody());
  };
  const host = children(element("div"),trafficBody());
  host.id = "traffic-body";
  const exportLog = button("Экспорт журнала",async () => {
    let lines = current.logs || [];
    if (!lines.length && current.running) {
      try {
        const snap = await api("/api/runtime?view=traffic&tab=core");
        lines = snap.logs || [];
      } catch {}
    }
    const dns = trafficTab === "dns";
    const entries = dns ? lines.filter(line => /\bdns\b/i.test(line)) : lines;
    if (!entries.length) {
      notify("В журнале пока нет записей",true);
      return;
    }
    download({name:dns ? "routepanel-dns.txt" : "routepanel-connections.txt",text:entries.join("\n")});
  });
  return [panel(undefined,children(element("div",undefined,"toolbar"),kind,filter,exportLog),host)];
}

function settings() {
  const s = model.settings;
  const capture = select(captureLabels,s.capture,value => run({action:"listen",value}));
  capture.disabled = Boolean(current.running);
  const savePerf = patch => run({
    action:"perf-settings",
    perf:{
      debugLog: Boolean(s.debugLog),
      disableHttpProxy: Boolean(s.disableHttpProxy),
      dnsStrategy: s.dnsStrategy || "prefer_ipv4",
      tunStack: s.tunStack || "mixed",
      tunMtu: Number(s.tunMtu) || 1400,
      ...patch
    }
  }, current.running ? "Сохранено. Переподключите RoutePanel для применения." : "Настройки производительности сохранены");
  const dnsStrategy = select(
    {prefer_ipv4:"Сначала IPv4 (быстрее на Windows)",ipv4_only:"Только IPv4",prefer_ipv6:"Сначала IPv6"},
    s.dnsStrategy || "prefer_ipv4",
    value => savePerf({dnsStrategy:value})
  );
  const fastHttp = element("input");
  fastHttp.type = "checkbox";
  fastHttp.checked = Boolean(s.disableHttpProxy);
  fastHttp.addEventListener("change",() => savePerf({disableHttpProxy:fastHttp.checked}));
  const debugLog = element("input");
  debugLog.type = "checkbox";
  debugLog.checked = Boolean(s.debugLog);
  debugLog.addEventListener("change",() => savePerf({debugLog:debugLog.checked}));
  const tunStack = select({mixed:"Mixed (рекомендуется)",system:"System (быстрее для TCP)",gvisor:"gVisor"},
    s.tunStack || "mixed", value => savePerf({tunStack:value}));
  const tunMtu = select({"1400":"1400 (рекомендуется)","1500":"1500","9000":"9000"},
    String(s.tunMtu || 1400), value => savePerf({tunMtu:Number(value)}));
  const autoStart = element("input");
  autoStart.type = "checkbox";
  autoStart.checked = Boolean(s.autoStart);
  autoStart.addEventListener("change", () => run(
    {action: "autostart", enabled: autoStart.checked},
    autoStart.checked ? "Автозапуск с Windows включён" : "Автозапуск с Windows отключён",
    true
  ));
  const subInterval = select({
    "0": "Выключено",
    "1": "Каждый 1 час",
    "3": "Каждые 3 часа",
    "6": "Каждые 6 часов",
    "12": "Каждые 12 часов",
    "24": "Каждые 24 часа"
  }, String(s.subUpdateHours || 0), value => run(
    {action: "sub-update-hours", hours: Number(value)},
    value === "0" ? "Автообновление подписок выключено" : `Автообновление подписок: каждые ${value} ч.`,
    true
  ));
  const currentAppIcon = s.appIcon || "dark";
  const iconChoices = children(element("div", undefined, "app-icon-picker"),
    ...[["dark", "Тёмная"], ["light", "Светлая"], ["blue", "Синяя"], ["metal", "Металл"]].map(([key, label]) => {
      const img = element("img");
      img.src = appIconPaths[key];
      img.alt = label;
      img.width = 28;
      img.height = 28;
      const btn = children(
        element("button", undefined, "app-icon-opt" + (currentAppIcon === key ? " active" : "")),
        img,
        element("span", label)
      );
      btn.type = "button";
      btn.addEventListener("click", () => {
        applyAppIcon(key);
        run({action: "app-icon", value: key}, `Иконка изменена: ${label}`, true);
      });
      return btn;
    })
  );
  const currentVer = $("app-version-pill")?.dataset.version || availableUpdate?.currentVersion || "1.1.4";
  const updateStatusText = availableUpdate?.available
    ? `Доступна новая версия v${availableUpdate.latestVersion}`
    : `Текущая версия v${currentVer}`;
  const updateCard = panel("Обновления",
    children(element("div", undefined, "setting"),
      children(element("div", undefined, "update-meta"),
        element("span", updateStatusText, availableUpdate?.available ? "update-available-text" : "muted")
      ),
      button(availableUpdate?.available ? `Обновить до v${availableUpdate.latestVersion}` : "Проверить", async () => {
        try {
          if (availableUpdate?.available) {
            notify(`Скачивание v${availableUpdate.latestVersion}… Приложение перезапустится автоматически.`, false, true);
            await api("/api/action", {action: "apply-update"}, 95000);
            setTimeout(() => window.close(), 150);
            return;
          }
          const info = await api("/api/action", {action: "check-update"}, 12000);
          availableUpdate = info;
          if (info.available) {
            notify(`Найдена новая версия v${info.latestVersion}! Нажмите «Обновить» для установки.`, false, true);
            render();
          } else {
            notify(`Установлена последняя версия v${info.currentVersion}`, false, true);
          }
        } catch (err) {
          notify(err.message, true);
        }
      }, availableUpdate?.available ? "primary" : undefined)
    )
  );
  const backupCard = panel("Резервная копия",
    children(element("div", undefined, "actions"),
      button("Импорт бэкапа", async () => {
        try {
          const res = await api("/api/action", {action: "import-backup-file"});
          if (res?.cancelled) return;
          if (!res?.fallback) {
            await updateState();
            await pollRuntime();
            notify(`Импортировано: серверов ${res.profiles ?? 0}, подписок ${res.subscriptions ?? 0}, файлов ${res.documents ?? 0}`, false, true);
            return;
          }
        } catch (err) {
          notify(err.message || "Ошибка импорта бэкапа", true, true);
          return;
        }
        const picker = input("file", "");
        picker.accept = ".json,application/json";
        picker.onchange = async () => {
          const file = picker.files?.[0];
          if (!file) return;
          try {
            const text = await file.text();
            const res = await act({action: "import-backup", text}, null);
            notify(`Импортировано: серверов ${res.profiles ?? 0}, подписок ${res.subscriptions ?? 0}, файлов ${res.documents ?? 0}`, false, true);
          } catch (err) {
            notify(err.message || "Ошибка импорта бэкапа", true, true);
          }
        };
        picker.click();
      }, "primary"),
      button("Экспорт бэкапа", async () => {
        try {
          const res = await api("/api/action", {action: "export-backup"});
          if (res?.cancelled) return;
          if (res?.saved) {
            notify(`Резервная копия сохранена: ${res.path}`, false, true);
            return;
          }
          if (res?.fallback && typeof res.text === "string") {
            await download({name: res.name || "routepanel-backup.json", text: res.text});
            return;
          }
          const resp = await (window.__rpFetch || window.fetch)("/api/backup");
          if (!resp.ok) throw new Error("Не удалось выгрузить бэкап");
          const text = await resp.text();
          await download({name: "routepanel-backup.json", text});
        } catch (err) {
          notify(err.message || "Ошибка экспорта бэкапа", true, true);
        }
      })
    )
  );
  return [
    updateCard,
    backupCard,
    panel("Трафик Windows",setting("Режим подключения",capture),
      element("p","TUN запускается с правами администратора. Локальный режим открывает прокси на 127.0.0.1.","muted")),
    panel("Приложение и подписки",
      setting("Запускать RoutePanel вместе с Windows", autoStart),
      setting("Автообновление подписок", subInterval),
      setting("Иконка приложения", iconChoices),
      children(element("div", undefined, "actions"),
        button("Ярлык на рабочем столе", async () => {
          try {
            await api("/api/action", {action: "create-shortcut"});
            notify("Ярлык RoutePanel создан на рабочем столе", false, true);
          } catch (err) {
            notify(err.message, true);
          }
        }),
        button("Завершить RoutePanel",async () => {
          await api("/api/action",{action:"quit"});
          setTimeout(() => window.close(), 150);
        }))),
    panel("Производительность",
      setting("Стратегия DNS",dnsStrategy),
      setting("Быстрый прокси (без перехвата HTTP Rewrite / User-Agent)",fastHttp),
      setting("Подробный debug-журнал ядра (снижает скорость)",debugLog),
      setting("Стек TUN",tunStack),
      setting("MTU для TUN",tunMtu))
  ];
}

let lastRenderedPage = null;
function render() {
  closeSelectMenu();
  const prevPane = $("content")?.querySelector(".scroll-pane");
  const prevScrollTop = (lastRenderedPage === page && prevPane) ? prevPane.scrollTop : 0;
  const prevGroupsScroll = (lastRenderedPage === "routing" && page === "routing")
    ? ($("content")?.querySelector(".rg-groups-scroll")?.scrollTop || 0) : 0;
  lastRenderedPage = page;

  if (page !== "home" && window.RouteGlobe) window.RouteGlobe.unmount();
  if (page !== "routing") stopRoutingPulses();
  $("page-title").textContent = titles[page];
  for (const nav of document.querySelectorAll("nav button")) {
    if (nav.dataset.page === page) nav.setAttribute("aria-current","page");
    else nav.removeAttribute("aria-current");
  }
  const toolbar = $("toolbar");
  toolbar.replaceChildren();
  if (page === "servers") {
    const pingAllBtn = button("", () => {
      const all = model.settings?.profiles || [];
      if (!all.length) {
        notify("Нет серверов для проверки", true);
        return;
      }
      pingServerList(all);
    }, "icon");
    pingAllBtn.title = "Пинговать все";
    pingAllBtn.setAttribute("aria-label", "Пинговать все");
    pingAllBtn.append(boltSvgIcon());

    const addServerBtn = button("", addProfile, "primary icon");
    addServerBtn.title = "Добавить сервер";
    addServerBtn.setAttribute("aria-label", "Добавить сервер");
    addServerBtn.append(plusSvgIcon());

    toolbar.append(pingAllBtn, addServerBtn);
  }
  if (page === "routing") toolbar.append(
    button("+ Из логов", () => { trafficTab = "recorded"; goTo("traffic"); }),
    button("+ Правило вручную", () => manualRuleDialog(null)),
    button("+ Новая группа", () => ruleGroupDialog(null), "primary"));
  if (page === "config") toolbar.append(button("Новый файл",newConfig),button("Импорт по ссылке",importConfigLink),
    button("Импорт файлов",importFiles,"primary"));
  const view = {home,servers,routing,config:configurations,traffic,settings}[page]();
  if (page === "home" || page === "routing") {
    $("content").replaceChildren(...view);
    if (page === "routing" && prevGroupsScroll > 0) {
      const gs = $("content").querySelector(".rg-groups-scroll");
      if (gs) gs.scrollTop = prevGroupsScroll;
    }
  } else {
    const pane = children(element("div", undefined, "scroll-pane"), ...view);
    $("content").replaceChildren(pane);
    if (prevScrollTop > 0) pane.scrollTop = prevScrollTop;
  }
  syncShell();
}

let connectingPollTimer = 0;
async function pollRuntime() {
  if (connectingPollTimer) {
    clearTimeout(connectingPollTimer);
    connectingPollTimer = 0;
  }
  try {
    const next = await api(`/api/runtime?view=${encodeURIComponent(page)}&tab=${encodeURIComponent(trafficTab)}`);
    const prevStatus = current.status || (current.running ? "connected" : "disconnected");
    const nextStatus = next.status || (next.running ? "connected" : "disconnected");
    const changed = Boolean(current.running) !== Boolean(next.running) || prevStatus !== nextStatus;
    const now = Date.now();
    const downBps = next.running ? Number(next.downBps || 0) : 0;
    const upBps = next.running ? Number(next.upBps || 0) : 0;
    const downTotal = Number(next.downTotal ?? next.connections?.downloadTotal ?? 0);
    const upTotal = Number(next.upTotal ?? next.connections?.uploadTotal ?? 0);
    lastTraffic.down = downTotal;
    lastTraffic.up = upTotal;
    lastTraffic.at = now;
    lastTraffic.downMbps = (downBps * 8) / 1_000_000;
    lastTraffic.upMbps = (upBps * 8) / 1_000_000;
    current = next;
    syncShell();
    if (nextStatus === "connecting") {
      connectingPollTimer = setTimeout(() => {
        connectingPollTimer = 0;
        pollRuntime();
      }, 160);
    }
    if (nextStatus === "error" && prevStatus !== "error" && next.statusError) {
      notify(next.statusError, true);
    } else if (next.ended && changed && !pending && next.logs?.at(-1) !== lastNotified) {
      lastNotified = next.logs?.at(-1);
      notify("Ядро остановилось. Подробности в журнале подключений.",true);
    } else if (nextStatus === "connected" && prevStatus === "connecting") {
      notify("Клиент подключён");
    }
    if (Boolean(prevStatus === "connected") !== Boolean(nextStatus === "connected")) {
      renderRightSidebar();
      render();
    }
    else if (page === "traffic" && $("traffic-body") && !(trafficTab === "recorded" && recPaused)) {
      $("traffic-body").replaceChildren(trafficBody());
    }
    else if (page === "home") {
      const tel = $("home-telemetry");
      if (tel) {
        const vals = tel.querySelectorAll(".metric-value");
        const subs = tel.querySelectorAll(".metric-sub");
        if (vals[0]) vals[0].textContent = next.running ? formatSpeed(downBps) : "0 Кбит/с";
        if (subs[0]) subs[0].textContent = next.running ? `${bytes(downTotal)} за сессию` : "Нет активной сессии";
        if (vals[1]) vals[1].textContent = next.running ? formatSpeed(upBps) : "0 Кбит/с";
        if (subs[1]) subs[1].textContent = next.running ? `${bytes(upTotal)} за сессию` : "Нет активной сессии";
      }
    }
  } catch {
    if ($("side-status")) $("side-status").textContent = "Приложение отключено";
  }
}

function themeSvgIcon(isDark) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "16");
  svg.setAttribute("height", "16");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.8");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const mk = (tag, attrs) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    return el;
  };
  if (isDark) {
    svg.append(
      mk("circle", {cx: 12, cy: 12, r: 4}),
      mk("line", {x1: 12, y1: 2, x2: 12, y2: 5}),
      mk("line", {x1: 12, y1: 19, x2: 12, y2: 22}),
      mk("line", {x1: 4.93, y1: 4.93, x2: 7.05, y2: 7.05}),
      mk("line", {x1: 16.95, y1: 16.95, x2: 19.07, y2: 19.07}),
      mk("line", {x1: 2, y1: 12, x2: 5, y2: 12}),
      mk("line", {x1: 19, y1: 12, x2: 22, y2: 12}),
      mk("line", {x1: 4.93, y1: 19.07, x2: 7.05, y2: 16.95}),
      mk("line", {x1: 16.95, y1: 7.05, x2: 19.07, y2: 4.93})
    );
  } else {
    svg.append(mk("path", {d: "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"}));
  }
  return svg;
}

function applyTheme(theme, persist = false) {
  const isDark = theme === "dark";
  const next = isDark ? "dark" : "light";
  document.documentElement.dataset.theme = next;
  const btn = $("theme-toggle");
  if (btn) btn.replaceChildren(themeSvgIcon(isDark));
  try { localStorage.setItem("rp-theme", next); } catch {}
  if (window.RouteGlobe && typeof window.RouteGlobe.redraw === "function") {
    window.RouteGlobe.redraw();
  }
  if (persist) {
    api("/api/action", {action: "theme", value: next}).catch(() => {});
  }
}
applyTheme(document.documentElement.dataset.theme || (() => { try { return localStorage.getItem("rp-theme") || "light"; } catch { return "light"; } })(), false);
$("theme-toggle")?.addEventListener("click", () => {
  applyTheme(document.documentElement.dataset.theme === "dark" ? "light" : "dark", true);
  if (page === "routing") render();
});

function applySidebarCollapsed(collapsed, persist = false) {
  const shell = $("app-shell") || document.querySelector(".app-shell");
  const toggleBtn = $("sidebar-toggle");
  const isCollapsed = Boolean(collapsed);
  if (shell) shell.classList.toggle("sidebar-collapsed", isCollapsed);
  if (toggleBtn) {
    const label = isCollapsed ? "Развернуть боковую панель" : "Свернуть боковую панель";
    toggleBtn.title = label;
    toggleBtn.setAttribute("aria-label", label);
    toggleBtn.setAttribute("aria-expanded", String(!isCollapsed));
  }
  if (persist) {
    try { localStorage.setItem("rp-sidebar-collapsed", isCollapsed ? "1" : "0"); } catch {}
    // Keep 3D globe canvas cleanly sized during and after the 220ms grid-template-columns transition
    setTimeout(() => window.dispatchEvent(new Event("resize")), 120);
    setTimeout(() => window.dispatchEvent(new Event("resize")), 245);
  }
}
applySidebarCollapsed((() => {
  try { return localStorage.getItem("rp-sidebar-collapsed") === "1"; } catch { return false; }
})(), false);
$("sidebar-toggle")?.addEventListener("click", () => {
  const shell = $("app-shell") || document.querySelector(".app-shell");
  applySidebarCollapsed(!(shell && shell.classList.contains("sidebar-collapsed")), true);
});

$("power-toggle")?.addEventListener("click", toggleConnection);
let resizeSaveTimer = null;
window.addEventListener("resize", () => {
  clearTimeout(resizeSaveTimer);
  resizeSaveTimer = setTimeout(() => {
    const w = Math.round(window.outerWidth || window.innerWidth);
    const h = Math.round(window.outerHeight || window.innerHeight);
    if (w >= 640 && h >= 480) {
      api("/api/action", {action: "window-size", width: w, height: h}).catch(() => {});
    }
  }, 500);
});

setInterval(() => {
  if (!document.hidden && current.running && $("session-timer")) $("session-timer").textContent = formatDuration(current.startedAt);
}, 1000);

for (const nav of document.querySelectorAll("nav button")) {
  nav.addEventListener("click",() => {
    goTo(nav.dataset.page);
  });
}

let availableUpdate = null;
async function checkUpdatesSilent() {
  try {
    const info = await api("/api/action", {action: "check-update"}, 12000);
    if (info?.available) {
      availableUpdate = info;
      notify(`Доступно обновление RoutePanel v${info.latestVersion} (откройте Настройки → Обновить)`, false, true);
      if (page === "settings") render();
    }
  } catch {}
}

$("app-version-pill")?.addEventListener("click", () => {
  api("/api/action", {action: "open-github"}).catch(() => {});
});
setTimeout(checkUpdatesSilent, 4000);

let initialAutoPingDone = false;
async function autoPingUnmeasured() {
  const profiles = (model.settings?.profiles || []).filter(p => !delays.has(p.id));
  if (!profiles.length) return;
  await pingServerList(profiles);
}

const isUiHidden = () => Boolean(document.hidden || window.__rpWindowHidden);

// Auto-refresh active server latency every 15s while connected and visible
setInterval(async () => {
  if (!current.running || isUiHidden() || pending) return;
  const active = activeProfileObj();
  if (!active) return;
  await pingProfile(active, null);
  const el = $("home-ping-val");
  if (el && current.running) {
    const fresh = delays.get(active.id);
    el.textContent = fresh ? (fresh === "ошибка" ? "Ошибка" : fresh) : "—";
  }
  if (window.RouteGlobe) window.RouteGlobe.update(buildGlobePayload(active, true));
}, 15000);

(async () => {
  try {
    await updateState();
    await pollRuntime();
    if (!initialAutoPingDone) {
      initialAutoPingDone = true;
      setTimeout(autoPingUnmeasured, 1000);
    }
    async function refresh() {
      if (!pending && !isUiHidden()) await pollRuntime();
      setTimeout(refresh, current.status === "connecting" ? 300 : 2000);
    }
    const onWake = () => {
      if (!isUiHidden() && !pending) pollRuntime();
    };
    document.addEventListener("visibilitychange", onWake);
    document.addEventListener("rp-visibility", onWake);
    setTimeout(refresh, 2000);
  } catch (error) {
    notify(error.message,true);
  }
})();
