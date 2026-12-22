"use strict";
(function () {
  function isReducedMotion() {
    return Boolean(
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches
    );
  }
  if (isReducedMotion()) return;

  // Light, low-jitter glyph palette (no heavy block characters)
  const GLYPHS = ["·", ":", "/", "_", "-", "0", "1", "a", "c", "e", "o", "x"];
  const WATCHED_IDS = new Set([
    "page-title",
    "active-ip",
    "active-proto",
    "power-text",
    "home-globe-coords",
    "home-ping-val"
  ]);

  const EXCLUDED_SELECTOR = [
    "input",
    "textarea",
    "select",
    "option",
    "optgroup",
    "pre",
    "svg",
    "script",
    "style",
    "noscript",
    "canvas",
    "[hidden]",
    "[aria-hidden='true']",
    "#session-timer",
    ".server-flag",
    ".rg-chev",
    ".server-mini-btn",
    ".rp-select-menu",
    ".rp-glyph",
    ".rp-scramble-host",
    ".rp-conn-spinner",
    ".rp-conn-glyph",
    "[data-rp-ping-anim='1']",
    "#rp-nav-tooltip",
    ".rp-nav-tooltip"
  ].join(",");

  // Strict tracking structures so own DOM writes NEVER re-trigger MutationObserver
  const internalNodes = new WeakSet();
  const scramblingEls = new WeakSet();
  const managedSubSections = new WeakSet();
  const activeStatesByParent = new WeakMap();
  const lastTargetByNode = new WeakMap();
  const lastTargetByEl = new WeakMap();

  function markSubSectionManaged(sec) {
    if (sec && typeof sec === "object") {
      managedSubSections.add(sec);
    }
  }

  function isSubItemManaged(item) {
    if (!item || !(item instanceof Element)) return false;
    if (
      item.dataset.riftManaged === "1" ||
      item.hasAttribute("data-sub-refreshing") ||
      item.classList.contains("is-glitching") ||
      item.classList.contains("is-sub-refreshing") ||
      item.classList.contains("rift-settle") ||
      item.classList.contains("rift-new") ||
      item.classList.contains("rift-updated") ||
      item.classList.contains("rift-soft") ||
      item.classList.contains("rift-expand")
    ) {
      return true;
    }
    const sec = item.closest(".server-section");
    return Boolean(sec && managedSubSections.has(sec));
  }

  const HAS_ALNUM = /[\p{L}\p{N}]/u;

  function easeOutCubic(t) {
    return 1 - Math.pow(1 - t, 3);
  }

  function isMeaningfulText(raw) {
    if (!raw) return false;
    const core = raw.trim();
    if (!core || core === "—" || core === "…" || core === "-") return false;
    if (!HAS_ALNUM.test(core)) return false;
    return true;
  }

  function isElementVisible(el) {
    if (!el || !el.isConnected) return false;
    if (el.closest("[hidden]")) return false;
    const dlg = el.closest("dialog");
    if (dlg && !dlg.open) return false;
    if (el.offsetParent === null) {
      const style = window.getComputedStyle(el);
      if (style.display === "none" || style.visibility === "hidden" || style.opacity === "0") {
        return false;
      }
      if (style.position !== "fixed" && !dlg) {
        return false;
      }
    }
    return true;
  }

  function getCleanText(el) {
    if (!el) return "";
    const states = activeStatesByParent.get(el);
    if (states && states.size === 1) {
      const only = states.values().next().value;
      if (only && only.isPureTextParent) return only.target.trim();
    }
    return (el.textContent || "").trim();
  }

  function isInternalMutation(m) {
    if (m.type === "characterData") {
      return internalNodes.has(m.target);
    }
    if (m.type === "childList") {
      if (m.target instanceof Element && (
        m.target.classList.contains("rp-scramble-host") ||
        m.target.classList.contains("rp-glyph") ||
        m.target.classList.contains("rp-conn-spinner") ||
        m.target.classList.contains("rp-conn-glyph")
      )) {
        return true;
      }
      let sawAny = false;
      for (const n of m.addedNodes) {
        sawAny = true;
        if (!internalNodes.has(n)) return false;
      }
      for (const n of m.removedNodes) {
        sawAny = true;
        if (!internalNodes.has(n)) return false;
      }
      return sawAny;
    }
    return false;
  }

  function isTextNodeEligible(textNode) {
    if (!textNode || textNode.nodeType !== 3 || !textNode.isConnected) return false;
    const parent = textNode.parentElement;
    if (!parent) return false;
    if (scramblingEls.has(parent)) return false;
    if (parent.closest('[data-rp-ping-anim="1"]')) return false;
    if (parent.closest(EXCLUDED_SELECTOR)) return false;
    if (parent.classList.contains("icon") && textNode.nodeValue.trim().length <= 1) return false;
    if (!isMeaningfulText(textNode.nodeValue)) return false;
    if (!isElementVisible(parent)) return false;
    return true;
  }

  function unlockElementWidth(state) {
    if (!state || !state.widthLockedEl) return;
    const el = state.widthLockedEl;
    if (el.isConnected) {
      el.style.minWidth = state.prevMinWidth;
    }
    state.widthLockedEl = null;
  }

  function unregisterState(state) {
    if (!state || state.done) return;
    state.done = true;
    if (state.timer) clearTimeout(state.timer);
    if (state.raf) cancelAnimationFrame(state.raf);
    if (state.watchdog) clearTimeout(state.watchdog);
    state.timer = 0;
    state.raf = 0;
    state.watchdog = 0;

    const parent = state.parent;
    if (parent) {
      const set = activeStatesByParent.get(parent);
      if (set) {
        set.delete(state);
        if (set.size === 0) {
          activeStatesByParent.delete(parent);
          scramblingEls.delete(parent);
        }
      } else {
        scramblingEls.delete(parent);
      }
    }
    unlockElementWidth(state);
    state.parent = null;
    state.host = null;
  }

  function finishOrCancelState(state, restoreTarget) {
    if (!state || state.done) return;
    const parent = state.parent;
    const host = state.host;
    const targetText = state.target;
    const isPureTextParent = state.isPureTextParent;

    unregisterState(state);

    if (!restoreTarget) return;

    if (isPureTextParent && parent && parent.isConnected) {
      // Mark all currently attached temporary nodes as internal before clean textContent restore
      for (const child of parent.childNodes) {
        internalNodes.add(child);
      }
      parent.textContent = targetText;
      if (parent.firstChild) {
        internalNodes.add(parent.firstChild);
        lastTargetByNode.set(parent.firstChild, targetText);
      }
      lastTargetByEl.set(parent, targetText);
      if (WATCHED_IDS.has(parent.id)) {
        parent.dataset.rpScrambleTarget = targetText.trim();
      }
    } else if (host && host.isConnected) {
      internalNodes.add(host);
      const cleanNode = document.createTextNode(targetText);
      internalNodes.add(cleanNode);
      host.replaceWith(cleanNode);
      lastTargetByNode.set(cleanNode, targetText);
      if (parent && WATCHED_IDS.has(parent.id)) {
        parent.dataset.rpScrambleTarget = targetText.trim();
      }
    }
  }

  function cancelActiveStatesForParent(parent, restoreTarget) {
    const set = activeStatesByParent.get(parent);
    if (!set || set.size === 0) return;
    for (const st of Array.from(set)) {
      finishOrCancelState(st, restoreTarget);
    }
  }

  function buildScrambleFragment(lead, chars, trail, thresholds, easedProgress) {
    const frag = document.createDocumentFragment();
    let plainBuf = lead;
    let glyphBuf = "";

    const flushPlain = () => {
      if (!plainBuf) return;
      const t = document.createTextNode(plainBuf);
      internalNodes.add(t);
      frag.appendChild(t);
      plainBuf = "";
    };

    const flushGlyph = () => {
      if (!glyphBuf) return;
      const span = document.createElement("span");
      span.className = "rp-glyph";
      const t = document.createTextNode(glyphBuf);
      internalNodes.add(t);
      internalNodes.add(span);
      span.appendChild(t);
      frag.appendChild(span);
      glyphBuf = "";
    };

    for (let i = 0; i < chars.length; i++) {
      if (easedProgress >= thresholds[i]) {
        flushGlyph();
        plainBuf += chars[i];
      } else {
        flushPlain();
        glyphBuf += GLYPHS[Math.floor(Math.random() * GLYPHS.length)];
      }
    }

    flushGlyph();
    plainBuf += trail;
    flushPlain();

    return frag;
  }

  const ACCENT_SELECTOR = [
    "#page-title",
    "#power-text",
    "#active-ip",
    "#active-proto",
    "#home-globe-coords",
    "#home-ping-val",
    "#home-node-pill",
    ".node-pill",
    ".globe-badge"
  ].join(",");

  const FAST_SELECTOR = [
    "button",
    ".nav-item",
    ".filter-tab",
    ".meta-label",
    ".metric-head",
    ".metric-sub",
    ".muted",
    "small",
    ".servers-heading",
    ".privacy-pill",
    ".sidebar-footer",
    ".server-item",
    ".rg-card",
    ".rg-rule-row",
    ".rec-group",
    ".rec-row",
    ".rec-sub",
    ".cfg-card",
    ".sub-header",
    ".item",
    "li"
  ].join(",");

  function resolveScrambleDuration(parent, charCount, opts) {
    if (opts && typeof opts.duration === "number") return opts.duration;
    // Check accent elements FIRST (e.g. #power-text lives inside a <button>)
    if (parent.matches(ACCENT_SELECTOR) || parent.closest("#home-node-pill, .node-pill, .globe-badge")) {
      const jitter = (Math.random() - 0.5) * 20;
      return Math.min(460, Math.max(360, Math.round(368 + charCount * 4.4 + jitter)));
    }
    if (parent.matches(FAST_SELECTOR) || parent.closest("button, .nav-item, .filter-tab, .server-item, .rg-rule-row, .rec-row, .sidebar-footer")) {
      const jitter = (Math.random() - 0.5) * 14;
      return Math.min(200, Math.max(150, Math.round(154 + charCount * 2.1 + jitter)));
    }
    // Secondary headings/labels fall smoothly between fast and accent tiers
    const jitter = (Math.random() - 0.5) * 16;
    return Math.min(250, Math.max(185, Math.round(188 + charCount * 2.4 + jitter)));
  }

  let lastWaveMode = -1;

  function pickWaveMode() {
    // Randomly alternate between 3 wave characters:
    // 0 = edges-to-middle, 1 = right-to-left, 2 = 2-3 random off-center focal clusters
    const r = Math.random();
    let mode = r < 0.30 ? 0 : (r < 0.55 ? 1 : 2);
    if (mode === lastWaveMode && Math.random() < 0.75) {
      mode = (mode + 1 + (Math.random() < 0.5 ? 0 : 1)) % 3;
    }
    lastWaveMode = mode;
    return mode;
  }

  function buildClusterThresholds(chars) {
    const len = chars.length;
    const thresholds = new Float32Array(len);
    if (len === 0) return thresholds;

    const mode = pickWaveMode();
    const lastIdx = Math.max(1, len - 1);
    const focals = [];

    if (mode === 0) {
      // Edges-to-middle: seeds near both start and end
      focals.push(Math.random() < 0.35 && len > 4 ? 1 : 0);
      focals.push(Math.random() < 0.35 && len > 4 ? len - 2 : len - 1);
    } else if (mode === 1) {
      // Right-to-left: primary focal at right edge (+ optional secondary right-side pocket on long lines)
      focals.push(len - 1);
      if (len >= 12 && Math.random() < 0.55) {
        focals.push(Math.round(lastIdx * (0.58 + Math.random() * 0.16)));
      }
    } else {
      // 2-3 random focal points biased away from dead center (start, end, off-center pockets)
      const count = len >= 9 ? 3 : 2;
      const startSeed = Math.floor(Math.random() * Math.max(1, Math.round(len * 0.24)));
      const endSeed = len - 1 - Math.floor(Math.random() * Math.max(1, Math.round(len * 0.24)));
      focals.push(startSeed, endSeed);
      if (count === 3) {
        // Pick an off-center third focal point (left-third or right-third)
        const frac = Math.random() < 0.5
          ? (0.22 + Math.random() * 0.18)
          : (0.60 + Math.random() * 0.18);
        focals.push(Math.round(lastIdx * frac));
      }
    }

    // Group-level jitter so characters materialize in cohesive 2-3 character living fragments
    const clusterSize = Math.random() < 0.5 ? 2 : 3;
    const clusterCount = Math.ceil(len / clusterSize);
    const clusterJitter = new Float32Array(clusterCount);
    for (let c = 0; c < clusterCount; c++) {
      clusterJitter[c] = (Math.random() - 0.5) * 0.16;
    }

    // Compute distance from each character to its nearest focal point
    const dists = new Float32Array(len);
    let maxDist = 0;
    for (let i = 0; i < len; i++) {
      let minD = Infinity;
      for (let f = 0; f < focals.length; f++) {
        const d = Math.abs(i - focals[f]);
        if (d < minD) minD = d;
      }
      dists[i] = minD;
      if (minD > maxDist) maxDist = minD;
    }

    const denom = maxDist > 0 ? maxDist : 1;
    for (let i = 0; i < len; i++) {
      const ch = chars[i];
      if (ch === " " || ch === "\n" || ch === "·" || ch === ":" || ch === "," || ch === "°" || ch === "—") {
        thresholds[i] = 0;
        continue;
      }
      const norm = dists[i] / denom; // 0 at focal points -> 1 farthest away
      const cj = clusterJitter[Math.floor(i / clusterSize)];
      const microJitter = (Math.random() - 0.5) * 0.08;

      if (dists[i] <= 0.75 || norm <= 0.16) {
        // Small living seed fragments right at focal points are visible immediately at t = 0
        thresholds[i] = 0;
      } else if (norm >= 0.80) {
        // Farthest gap characters form a subtle late-settling tail
        thresholds[i] = Math.min(0.97, Math.max(0.68, 0.72 + (norm - 0.80) * 1.15 + cj * 0.45 + microJitter));
      } else {
        // Fragmented wave radiating outward from focal points in 2-3 char clusters
        const wave = 0.14 + ((norm - 0.16) / 0.64) * 0.56;
        thresholds[i] = Math.min(0.92, Math.max(0.08, wave + cj + microJitter));
      }
    }

    return thresholds;
  }

  function scrambleTextNode(textNode, targetRaw, opts) {
    if (!textNode || !textNode.isConnected) return;
    const parent = textNode.parentElement;
    if (!parent || !parent.isConnected) return;
    if (parent.closest(EXCLUDED_SELECTOR)) return;

    const raw = targetRaw != null ? String(targetRaw) : String(textNode.nodeValue || "");
    if (!isMeaningfulText(raw)) return;

    const prevTarget = lastTargetByNode.get(textNode);
    if (prevTarget === raw) return;

    const leadMatch = raw.match(/^\s*/);
    const trailMatch = raw.match(/\s*$/);
    const lead = leadMatch ? leadMatch[0] : "";
    const trail = trailMatch ? trailMatch[0] : "";
    const core = raw.slice(lead.length, raw.length - trail.length);
    const chars = [...core];
    if (!chars.length) return;

    const isButton = Boolean(parent.closest("button"));
    const duration = resolveScrambleDuration(parent, chars.length, opts);
    const delay = opts && typeof opts.delay === "number" ? opts.delay : 0;

    // Focal cluster thresholds: living 2-3 char fragments radiating from alternating wave origins
    const thresholds = buildClusterThresholds(chars);

    const isPureTextParent = parent.childNodes.length === 1 && parent.firstChild === textNode;

    // Lock minimum width on compact controls so layout never jitters horizontally
    let widthLockedEl = null;
    let prevMinWidth = "";
    const shouldLockWidth =
      isButton ||
      parent.classList.contains("globe-coords") ||
      parent.classList.contains("proto-pill") ||
      parent.classList.contains("server-ping") ||
      parent.classList.contains("privacy-pill");
    if (shouldLockWidth && !activeStatesByParent.has(parent)) {
      const rect = parent.getBoundingClientRect();
      if (rect.width > 0) {
        widthLockedEl = parent;
        prevMinWidth = parent.style.minWidth || "";
        parent.style.minWidth = Math.ceil(rect.width) + "px";
      }
    }

    // Create temporary inline host so flex/grid buttons never split glyphs with gap
    const host = document.createElement("span");
    host.className = "rp-scramble-host rp-scramble-reveal";
    if (delay > 0) {
      host.style.animationDelay = delay + "ms";
    }
    internalNodes.add(textNode);
    internalNodes.add(host);

    const stepMs = 45 + Math.random() * 10; // ~18–20 FPS calm glyph cadence

    const state = {
      done: false,
      timer: 0,
      raf: 0,
      watchdog: 0,
      target: raw,
      parent,
      host,
      isPureTextParent,
      widthLockedEl,
      prevMinWidth,
      stepMs,
      lastStepAt: 0
    };

    let set = activeStatesByParent.get(parent);
    if (!set) {
      set = new Set();
      activeStatesByParent.set(parent, set);
    }
    set.add(state);
    scramblingEls.add(parent);
    lastTargetByNode.set(textNode, raw);
    if (isPureTextParent) {
      lastTargetByEl.set(parent, raw);
    }

    // Swap original text node for temporary host
    parent.replaceChild(host, textNode);

    // Failsafe watchdog guarantees clean targetText restoration even if tab sleeps
    state.watchdog = setTimeout(() => {
      if (!state.done) {
        finishOrCancelState(state, true);
      }
    }, delay + duration + 180);

    const renderFrame = (easedProgress) => {
      if (state.done) return;
      if (!host.isConnected || !parent.isConnected) {
        finishOrCancelState(state, false);
        return;
      }
      for (const child of host.childNodes) {
        internalNodes.add(child);
      }
      const frag = buildScrambleFragment(lead, chars, trail, thresholds, easedProgress);
      host.replaceChildren(frag);
    };

    const begin = () => {
      state.timer = 0;
      if (state.done) return;
      if (!host.isConnected || !parent.isConnected) {
        finishOrCancelState(state, false);
        return;
      }
      const start = performance.now();
      state.lastStepAt = start;
      renderFrame(0);

      const tick = (now) => {
        if (state.done) return;
        if (!host.isConnected || !parent.isConnected) {
          finishOrCancelState(state, false);
          return;
        }
        const rawProgress = Math.min(1, (now - start) / duration);
        if (rawProgress >= 1) {
          finishOrCancelState(state, true);
          return;
        }
        if (now - state.lastStepAt >= state.stepMs) {
          state.lastStepAt = now;
          renderFrame(rawProgress);
        }
        if (!state.done) {
          state.raf = requestAnimationFrame(tick);
        }
      };

      state.raf = requestAnimationFrame(tick);
    };

    if (delay > 0) {
      renderFrame(0);
      state.timer = setTimeout(begin, delay);
    } else {
      begin();
    }
  }

  function hasConnectedActiveHost(parent) {
    const set = activeStatesByParent.get(parent);
    if (!set || set.size === 0) return false;
    for (const st of set) {
      if (!st.done && st.host && st.host.isConnected) return true;
    }
    return false;
  }

  function hasActiveScrambleForTarget(parent, rawText) {
    const set = activeStatesByParent.get(parent);
    if (!set || set.size === 0) return false;
    const trimmed = String(rawText || "").trim();
    for (const st of set) {
      if (!st.done && st.host && st.host.isConnected && st.target.trim() === trimmed) {
        return true;
      }
    }
    return false;
  }

  function scrambleWatchedElement(el, durationOrOpts) {
    if (!el || !el.isConnected || isReducedMotion()) return;
    if (el.id === "session-timer") return;
    if (el.closest("[data-rp-ping-anim='1']")) return;

    const opts = typeof durationOrOpts === "number"
      ? { duration: durationOrOpts }
      : (durationOrOpts || {});

    const cleanTxt = getCleanText(el);
    if (scramblingEls.has(el)) {
      const hostAttached = hasConnectedActiveHost(el);
      if (hostAttached && (!opts.force || hasActiveScrambleForTarget(el, cleanTxt))) return;
      cancelActiveStatesForParent(el, hostAttached);
      delete el.dataset.rpScrambleTarget;
      lastTargetByEl.delete(el);
    }

    const txt = (el.textContent || "").trim();
    if (!isMeaningfulText(txt)) {
      el.dataset.rpScrambleTarget = txt;
      return;
    }
    if (!opts.force && el.dataset.rpScrambleTarget === txt) return;
    el.dataset.rpScrambleTarget = txt;

    let textNode = null;
    for (const child of el.childNodes) {
      if (child.nodeType === 3 && isMeaningfulText(child.nodeValue)) {
        textNode = child;
        break;
      }
    }
    if (!textNode) return;
    if (lastTargetByNode.get(textNode) === textNode.nodeValue) {
      lastTargetByNode.delete(textNode);
    }
    scrambleTextNode(textNode, textNode.nodeValue, {
      duration: typeof opts.duration === "number" ? opts.duration : undefined,
      delay: typeof opts.delay === "number" ? opts.delay : Math.round(Math.random() * 45)
    });
  }

  function collectTextNodes(root, limit) {
    const out = [];
    if (!root || !root.isConnected) return out;
    const maxNodes = limit || 64;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
      acceptNode(node) {
        return isTextNodeEligible(node) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP;
      }
    });
    let current;
    while ((current = walker.nextNode())) {
      out.push(current);
      if (out.length >= maxNodes) break;
    }
    return out;
  }

  function scrambleSubtree(root, options) {
    if (!root || !root.isConnected) return;
    const opts = options || {};
    const maxDelay = typeof opts.maxDelay === "number"
      ? opts.maxDelay
      : (typeof opts.maxTotalDelay === "number" ? Math.min(85, opts.maxTotalDelay) : 85);
    const maxNodes = typeof opts.maxNodes === "number" ? opts.maxNodes : 64;

    const nodes = collectTextNodes(root, maxNodes);
    for (const node of nodes) {
      if (!node.isConnected) continue;
      const parent = node.parentElement;
      if (!parent || scramblingEls.has(parent)) continue;
      const raw = node.nodeValue;
      if (lastTargetByNode.get(node) === raw) continue;
      if (WATCHED_IDS.has(parent.id)) {
        parent.dataset.rpScrambleTarget = raw.trim();
      }
      // Asynchronous screen-wide start: independent random 0–85ms micro-delay (no top-down linear cascade)
      const asyncDelay = maxDelay > 0 ? Math.round(Math.random() * maxDelay) : 0;
      scrambleTextNode(node, raw, {
        delay: asyncDelay,
        duration: opts.duration
      });
    }
  }

  // Track UI snapshots so routine 2s polls & unchanged text never jitter
  let lastPageKey = "";
  let lastToolbarSig = "";
  let knownOpenRuleGroups = new Set();
  let knownServerKeys = new Set();
  let serverListInitialized = false;
  let knownRecSubKeys = new Set();
  let lastTrafficTabSig = "";
  let lastGlobeCoordsSig = "";
  let lastGlobePillSig = "";
  let lastGlobeBadgeSig = "";

  function currentPageKey() {
    const activeNav = document.querySelector('.nav-item[aria-current="page"]');
    if (activeNav && activeNav.dataset.page) return activeNav.dataset.page;
    const title = document.getElementById("page-title");
    return title ? getCleanText(title) : "";
  }

  function getOpenRuleGroupsMap(root) {
    const map = new Map();
    if (!root) return map;
    root.querySelectorAll(".rg-card").forEach((card, i) => {
      const rules = card.querySelector(".rg-rules");
      if (!rules) return;
      const nameSpan = card.querySelector(".rg-title span:not(.rg-chev):not(.rg-count)");
      const key = (nameSpan ? getCleanText(nameSpan) : "") || ("rg-" + i);
      map.set(key, rules);
    });
    return map;
  }

  function getServerItemKey(item) {
    const city = getCleanText(item.querySelector(".server-city"));
    const meta = getCleanText(item.querySelector(".server-type"));
    return city + "|" + meta;
  }

  function getTrafficTabSignature() {
    const content = document.getElementById("content");
    if (!content) return "";
    const activeSelect = content.querySelector(".rp-select-btn");
    if (activeSelect) return getCleanText(activeSelect);
    const firstBar = content.querySelector("#traffic-body > *");
    return firstBar ? firstBar.className : "";
  }

  function getOpenRecSubsMap(root) {
    const map = new Map();
    if (!root) return map;
    root.querySelectorAll(".rec-group").forEach((grp, i) => {
      const subs = grp.querySelector(".rec-subs");
      if (!subs) return;
      const base = getCleanText(grp.querySelector(".rec-base")) || ("rec-" + i);
      map.set(base, subs);
    });
    return map;
  }

  function syncGlobeHudScramble() {
    const coordsEl = document.getElementById("home-globe-coords");
    const pillEl = document.getElementById("home-node-pill");
    const badgeEl = document.querySelector(".globe-badge span:last-child");

    if (coordsEl && !scramblingEls.has(coordsEl)) {
      const cText = getCleanText(coordsEl);
      if (cText && cText !== lastGlobeCoordsSig) {
        lastGlobeCoordsSig = cText;
        if (coordsEl.dataset.rpScrambleTarget !== cText) {
          scrambleWatchedElement(coordsEl);
        }
      }
    }
    if (pillEl && !scramblingEls.has(pillEl)) {
      const pText = getCleanText(pillEl);
      if (pText && pText !== lastGlobePillSig) {
        lastGlobePillSig = pText;
        scrambleSubtree(pillEl, { maxDelay: 65, maxNodes: 6 });
      }
    }
    if (badgeEl && !scramblingEls.has(badgeEl)) {
      const bText = getCleanText(badgeEl);
      if (bText && bText !== lastGlobeBadgeSig) {
        lastGlobeBadgeSig = bText;
        scrambleSubtree(badgeEl, { maxDelay: 55, maxNodes: 2 });
      }
    }
  }

  function handleContentUpdate() {
    const content = document.getElementById("content");
    if (!content) return;

    const pageKey = currentPageKey();
    const isPageSwitch = !lastPageKey || pageKey !== lastPageKey;
    lastPageKey = pageKey;

    const openGroups = getOpenRuleGroupsMap(content);

    if (isPageSwitch) {
      knownOpenRuleGroups = new Set(openGroups.keys());
      knownRecSubKeys = new Set(getOpenRecSubsMap(content).keys());
      lastTrafficTabSig = pageKey === "traffic" ? getTrafficTabSignature() : "";
      if (pageKey === "home") {
        lastGlobeCoordsSig = getCleanText(document.getElementById("home-globe-coords"));
        lastGlobePillSig = getCleanText(document.getElementById("home-node-pill"));
        lastGlobeBadgeSig = getCleanText(document.querySelector(".globe-badge span:last-child"));
      }
      if (pageKey === "servers") {
        const list = document.getElementById("server-list");
        const items = list ? Array.from(list.querySelectorAll(".server-item")) : [];
        knownServerKeys = new Set(items.map(getServerItemKey));
        serverListInitialized = true;
      } else {
        serverListInitialized = false;
      }
      scrambleSubtree(content, { maxDelay: 85, maxNodes: 64 });
      return;
    }

    // Same-page re-render: Home globe HUD transition (connect / disconnect / server switch)
    if (pageKey === "home") {
      syncGlobeHudScramble();
    }

    // Same-page re-render: expanding a rule group on Routing
    for (const [key, rulesEl] of openGroups.entries()) {
      if (!knownOpenRuleGroups.has(key)) {
        scrambleSubtree(rulesEl, { maxDelay: 85, maxNodes: 40 });
      }
    }
    knownOpenRuleGroups = new Set(openGroups.keys());
  }

  function getToolbarSignature(toolbar) {
    const items = Array.from(toolbar.children).map(el => {
      const txt = getCleanText(el);
      const label = el.getAttribute("aria-label") || el.getAttribute("title") || "";
      return `${el.tagName}:${txt}:${label}`;
    });
    return `${currentPageKey()}|${items.join("||")}`;
  }

  function handleToolbarUpdate() {
    const toolbar = document.getElementById("toolbar");
    if (!toolbar || !toolbar.children.length) {
      lastToolbarSig = "";
      return;
    }
    const sig = getToolbarSignature(toolbar);
    if (sig === lastToolbarSig) return;
    lastToolbarSig = sig;
    scrambleSubtree(toolbar, { maxDelay: 75, maxNodes: 16 });
  }

  function handleServerListUpdate() {
    const list = document.getElementById("server-list");
    if (!list) return;
    const items = Array.from(list.querySelectorAll(".server-item"));
    const nextKeys = new Set();

    if (!serverListInitialized) {
      if (items.length || list.children.length) {
        serverListInitialized = true;
        items.forEach(item => nextKeys.add(getServerItemKey(item)));
        knownServerKeys = nextKeys;
        scrambleSubtree(list, { maxDelay: 85, maxNodes: 56 });
      }
      return;
    }

    for (const item of items) {
      const key = getServerItemKey(item);
      nextKeys.add(key);
      if (isSubItemManaged(item)) {
        continue;
      }
      if (!knownServerKeys.has(key)) {
        scrambleSubtree(item, { maxDelay: 85, maxNodes: 8 });
      }
    }
    knownServerKeys = nextKeys;
  }

  function handleTrafficBodyUpdate() {
    const body = document.getElementById("traffic-body");
    if (!body) return;
    const sig = getTrafficTabSignature();
    const openSubs = getOpenRecSubsMap(body);

    if (sig && sig !== lastTrafficTabSig) {
      lastTrafficTabSig = sig;
      knownRecSubKeys = new Set(openSubs.keys());
      scrambleSubtree(body, { maxDelay: 85, maxNodes: 48 });
      return;
    }

    for (const [base, subsEl] of openSubs.entries()) {
      if (!knownRecSubKeys.has(base)) {
        scrambleSubtree(subsEl, { maxDelay: 85, maxNodes: 36 });
      }
    }
    knownRecSubKeys = new Set(openSubs.keys());
  }

  function handleDialogOpen(dlg) {
    if (!dlg || !dlg.open) return;
    queueMicrotask(() => {
      if (!dlg.open) return;
      scrambleSubtree(dlg, { maxDelay: 85, maxNodes: 48 });
    });
  }

  // Live symbolic wave + Braille spinner for .power-toggle.connecting #power-text
  const CONNECTING_WORD = "ПОДКЛЮЧЕНИЕ";
  const CONNECTING_CHARS = [...CONNECTING_WORD];
  const BRAILLE_FRAMES = ["⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"];
  const CONNECTING_GLYPHS = ["·", ":", "/", "_", "0", "1"];
  const CONNECTING_STEP_MS = 78;

  let connectingTimer = 0;
  let connectingLoopActive = false;
  let connectingTick = 0;
  let connectingWavePos = 0;

  function isPowerConnecting() {
    const btn = document.getElementById("power-toggle");
    return Boolean(btn && btn.classList.contains("connecting"));
  }

  function renderConnectingFrame() {
    if (document.hidden || window.__rpWindowHidden) return;
    const powerBtn = document.getElementById("power-toggle");
    if (!powerBtn || !powerBtn.classList.contains("connecting")) {
      stopConnectingAnim(false);
      return;
    }
    const powerText = document.getElementById("power-text");
    if (!powerText || !powerText.isConnected) {
      stopConnectingAnim(false);
      return;
    }

    const spinnerChar = BRAILLE_FRAMES[connectingTick % BRAILLE_FRAMES.length];
    const windowSize = (connectingTick % 3 === 0) ? 2 : 3;
    const waveEnd = connectingWavePos;
    const waveStart = waveEnd - windowSize + 1;

    const frag = document.createDocumentFragment();
    const spinSpan = document.createElement("span");
    spinSpan.className = "rp-conn-spinner";
    spinSpan.setAttribute("aria-hidden", "true");
    const spinText = document.createTextNode(spinnerChar);
    internalNodes.add(spinText);
    internalNodes.add(spinSpan);
    spinSpan.appendChild(spinText);
    frag.appendChild(spinSpan);

    let plainBuf = "";
    const flushPlain = () => {
      if (!plainBuf) return;
      const t = document.createTextNode(plainBuf);
      internalNodes.add(t);
      frag.appendChild(t);
      plainBuf = "";
    };

    for (let i = 0; i < CONNECTING_CHARS.length; i++) {
      if (i >= waveStart && i <= waveEnd) {
        flushPlain();
        const gSpan = document.createElement("span");
        gSpan.className = "rp-conn-glyph";
        const gChar = CONNECTING_GLYPHS[Math.floor(Math.random() * CONNECTING_GLYPHS.length)];
        const gText = document.createTextNode(gChar);
        internalNodes.add(gText);
        internalNodes.add(gSpan);
        gSpan.appendChild(gText);
        frag.appendChild(gSpan);
      } else {
        plainBuf += CONNECTING_CHARS[i];
      }
    }
    flushPlain();

    for (const child of powerText.childNodes) {
      internalNodes.add(child);
    }
    powerText.replaceChildren(frag);

    connectingTick++;
    connectingWavePos = (connectingWavePos + 1) % (CONNECTING_CHARS.length + 2);
  }

  function startConnectingAnim() {
    if (connectingLoopActive) return;
    const powerBtn = document.getElementById("power-toggle");
    const powerText = document.getElementById("power-text");
    if (!powerBtn || !powerBtn.classList.contains("connecting") || !powerText || !powerText.isConnected) return;

    // Cancel any standard scramble currently running on #power-text
    cancelActiveStatesForParent(powerText, false);
    delete powerText.dataset.rpScrambleTarget;
    lastTargetByEl.delete(powerText);

    connectingLoopActive = true;
    connectingTick = 0;
    connectingWavePos = 0;
    powerText.dataset.rpConnectingLoop = "1";

    renderConnectingFrame();
    connectingTimer = setInterval(renderConnectingFrame, CONNECTING_STEP_MS);
  }

  function stopConnectingAnim(triggerFinalScramble, powerTextOverride) {
    if (connectingTimer) {
      clearInterval(connectingTimer);
      connectingTimer = 0;
    }
    const wasActive = connectingLoopActive;
    connectingLoopActive = false;

    const powerText = powerTextOverride || document.getElementById("power-text");
    if (!powerText) return;
    delete powerText.dataset.rpConnectingLoop;

    // Clear any leftover temporary spinner/glyph spans immediately
    if (powerText.querySelector(".rp-conn-spinner, .rp-conn-glyph")) {
      const btn = document.getElementById("power-toggle");
      const fallback = btn && btn.classList.contains("error")
        ? "ОШИБКА"
        : (btn && btn.classList.contains("disconnected") ? "ОТКЛЮЧЕНО" : "ПОДКЛЮЧЕНО");
      for (const child of powerText.childNodes) {
        internalNodes.add(child);
      }
      powerText.textContent = fallback;
      if (powerText.firstChild) internalNodes.add(powerText.firstChild);
    }

    if (!wasActive && !triggerFinalScramble) return;

    // Reset cached target so final label (ПОДКЛЮЧЕНО / ОТКЛЮЧЕНО / ОШИБКА) scrambles immediately
    delete powerText.dataset.rpScrambleTarget;
    lastTargetByEl.delete(powerText);
    if (powerText.firstChild) {
      lastTargetByNode.delete(powerText.firstChild);
    }

    if (triggerFinalScramble && powerText.isConnected && !isPowerConnecting()) {
      scrambleWatchedElement(powerText, { delay: 0, force: true });
    }
  }

  function syncPowerConnectingState() {
    const powerBtn = document.getElementById("power-toggle");
    if (!powerBtn) return;
    if (powerBtn.classList.contains("connecting")) {
      startConnectingAnim();
    } else if (connectingLoopActive) {
      // Synchronously stop connecting loop, clear lock/spans, and trigger final scramble immediately
      stopConnectingAnim(true, document.getElementById("power-text"));
    }
  }

  const powerObserver = new MutationObserver(() => {
    syncPowerConnectingState();
  });

  let contentScheduled = false;
  let toolbarScheduled = false;
  let serverListScheduled = false;
  let trafficBodyScheduled = false;
  let modalFieldsScheduled = false;
  let globeHudScheduled = false;

  const observer = new MutationObserver((mutations) => {
    for (const m of mutations) {
      // Strictly ignore mutations caused by our own scramble DOM writes
      if (isInternalMutation(m)) continue;

      // 1. Dialog open attribute toggle
      if (m.type === "attributes" && m.attributeName === "open" && m.target instanceof HTMLDialogElement) {
        if (m.target.open) handleDialogOpen(m.target);
        continue;
      }

      // 2. Character data edits (dynamic watched IDs)
      if (m.type === "characterData") {
        const textNode = m.target;
        if (!textNode.isConnected) continue;
        const parent = textNode.parentElement;
        if (!parent || !parent.isConnected || parent.closest(".rp-scramble-host, .rp-glyph, .rp-conn-spinner, .rp-conn-glyph")) continue;
        // Exclude #power-text while live connecting loop is running
        if (parent.id === "power-text" && (connectingLoopActive || isPowerConnecting())) {
          if (isPowerConnecting()) startConnectingAnim();
          continue;
        }
        if (WATCHED_IDS.has(parent.id)) {
          if (parent.closest("[data-rp-ping-anim='1']")) continue;
          if (scramblingEls.has(parent)) {
            cancelActiveStatesForParent(parent, false);
            delete parent.dataset.rpScrambleTarget;
            lastTargetByEl.delete(parent);
          }
          if (parent.id === "home-globe-coords") lastGlobeCoordsSig = parent.textContent.trim();
          scrambleWatchedElement(parent, { delay: 0 });
        }
        continue;
      }

      // 3. Child list updates
      if (m.type === "childList") {
        const target = m.target;
        if (!(target instanceof HTMLElement) || !target.isConnected) continue;
        if (target.closest(".rp-scramble-host, .rp-glyph, .rp-conn-spinner, .rp-conn-glyph")) continue;

        // Coordinate #power-text cleanly with live connecting animation
        if (target.id === "power-text") {
          if (isPowerConnecting()) {
            startConnectingAnim();
            continue;
          }
          if (connectingLoopActive) {
            stopConnectingAnim(false, target);
          }
        }

        // If target is already running a valid active scramble whose host is STILL connected,
        // do NOT cancel it on a stale queued childList mutation (prevents frozen glyphs).
        if (scramblingEls.has(target)) {
          if (hasConnectedActiveHost(target)) {
            continue;
          }
          // Host was replaced by external app text update: cancel old rAF & reset target so new text scrambles immediately
          cancelActiveStatesForParent(target, false);
          delete target.dataset.rpScrambleTarget;
          lastTargetByEl.delete(target);
        }

        if (WATCHED_IDS.has(target.id)) {
          if (target.closest("[data-rp-ping-anim='1']")) continue;
          if (lastTargetByEl.get(target) === target.textContent && target.dataset.rpScrambleTarget === target.textContent.trim()) {
            continue;
          }
          if (target.id === "home-globe-coords") lastGlobeCoordsSig = target.textContent.trim();
          scrambleWatchedElement(target, { delay: 0 });
          continue;
        }

        if (target.id === "home-node-pill" || target.classList.contains("globe-badge")) {
          if (!globeHudScheduled) {
            globeHudScheduled = true;
            queueMicrotask(() => {
              globeHudScheduled = false;
              syncGlobeHudScramble();
            });
          }
          continue;
        }

        if (target.id === "content") {
          if (!contentScheduled) {
            contentScheduled = true;
            queueMicrotask(() => {
              contentScheduled = false;
              handleContentUpdate();
            });
          }
          continue;
        }

        if (target.id === "toolbar") {
          if (!toolbarScheduled) {
            toolbarScheduled = true;
            queueMicrotask(() => {
              toolbarScheduled = false;
              handleToolbarUpdate();
            });
          }
          continue;
        }

        if (target.id === "server-list") {
          if (!serverListScheduled) {
            serverListScheduled = true;
            queueMicrotask(() => {
              serverListScheduled = false;
              handleServerListUpdate();
            });
          }
          continue;
        }

        if (target.id === "traffic-body") {
          if (!trafficBodyScheduled) {
            trafficBodyScheduled = true;
            queueMicrotask(() => {
              trafficBodyScheduled = false;
              handleTrafficBodyUpdate();
            });
          }
          continue;
        }

        if (target.id === "modal-fields" || target.id === "modal-error") {
          const dlg = target.closest("dialog");
          if (dlg && dlg.open && !modalFieldsScheduled) {
            modalFieldsScheduled = true;
            queueMicrotask(() => {
              modalFieldsScheduled = false;
              if (dlg.open) scrambleSubtree(target, { maxDelay: 85, maxNodes: 40 });
            });
          }
          continue;
        }

        // Direct insertions of expanded lists or watched elements anywhere else
        if (m.addedNodes && m.addedNodes.length) {
          for (const node of m.addedNodes) {
            if (!(node instanceof HTMLElement)) continue;
            if (
              node.classList.contains("rp-scramble-host") ||
              node.classList.contains("rp-glyph") ||
              node.classList.contains("rp-conn-spinner") ||
              node.classList.contains("rp-conn-glyph")
            ) continue;
            if (node.classList.contains("rg-rules") || node.classList.contains("rec-subs")) {
              scrambleSubtree(node, { maxDelay: 85, maxNodes: 40 });
            } else if (node.classList.contains("from-sub")) {
              if (!isSubItemManaged(node)) {
                scrambleSubtree(node, { maxDelay: 85, maxNodes: 8 });
              }
            } else if (WATCHED_IDS.has(node.id)) {
              if (!node.closest("[data-rp-ping-anim='1']")) {
                scrambleWatchedElement(node);
              }
            } else {
              const pingEl = node.querySelector && node.querySelector("#home-ping-val");
              if (pingEl && !pingEl.closest("[data-rp-ping-anim='1']")) {
                scrambleWatchedElement(pingEl);
              }
            }
          }
        }
      }
    }
  });

  // Reusable animated capsule tooltip (#rp-nav-tooltip) for the fixed 72px rail
  let navTooltipEl = null;
  let tooltipTarget = null;
  let tooltipLabel = "";
  let tooltipRaf = 0;
  let tooltipWatchdog = 0;
  let tooltipToken = 0;

  function ensureNavTooltip() {
    if (navTooltipEl && navTooltipEl.isConnected) return navTooltipEl;
    let el = document.getElementById("rp-nav-tooltip");
    if (!el) {
      el = document.createElement("div");
      el.id = "rp-nav-tooltip";
      el.className = "rp-nav-tooltip";
      el.setAttribute("role", "tooltip");
      el.setAttribute("aria-hidden", "true");
      document.body.appendChild(el);
    }
    navTooltipEl = el;
    return el;
  }

  function cancelTooltipAnim(restoreFinal) {
    tooltipToken++;
    if (tooltipRaf) {
      cancelAnimationFrame(tooltipRaf);
      tooltipRaf = 0;
    }
    if (tooltipWatchdog) {
      clearTimeout(tooltipWatchdog);
      tooltipWatchdog = 0;
    }
    if (restoreFinal && navTooltipEl && tooltipLabel) {
      navTooltipEl.textContent = tooltipLabel;
    }
  }

  function positionNavTooltip(el, tip) {
    const rect = el.getBoundingClientRect();
    const sidebar = el.closest(".sidebar-left");
    const railRight = sidebar ? sidebar.getBoundingClientRect().right : rect.right;
    const left = Math.round(Math.min(railRight + 6, rect.right + 10));
    const rawCenterY = rect.top + rect.height / 2;
    const clampedY = Math.max(18, Math.min(window.innerHeight - 18, Math.round(rawCenterY)));
    tip.style.left = left + "px";
    tip.style.top = clampedY + "px";
  }

  function scrambleTooltipText(tip, rawText) {
    cancelTooltipAnim(false);
    tooltipLabel = rawText;
    const token = tooltipToken;

    // Lock min-width to exact unscaled final text width so the tooltip never jumps while glyphs resolve
    tip.style.minWidth = "";
    tip.textContent = rawText;
    const measuredW = Math.ceil(tip.offsetWidth);
    if (measuredW > 0) tip.style.minWidth = measuredW + "px";

    const chars = [...rawText];
    if (!chars.length || !HAS_ALNUM.test(rawText)) return;

    const thresholds = buildClusterThresholds(chars);
    const duration = Math.min(140, Math.max(100, Math.round(98 + chars.length * 2)));
    const start = performance.now();
    let lastStepAt = start;
    const stepMs = 40;

    const renderTipFrame = (progress) => {
      const frag = buildScrambleFragment("", chars, "", thresholds, progress);
      tip.replaceChildren(frag);
    };

    renderTipFrame(0);
    tooltipWatchdog = setTimeout(() => {
      if (tooltipToken !== token) return;
      tooltipWatchdog = 0;
      if (tooltipRaf) {
        cancelAnimationFrame(tooltipRaf);
        tooltipRaf = 0;
      }
      if (tip.isConnected) tip.textContent = rawText;
    }, duration + 90);

    const tick = (now) => {
      if (tooltipToken !== token || !tip.isConnected) return;
      const progress = Math.min(1, (now - start) / duration);
      if (progress >= 1) {
        tooltipRaf = 0;
        if (tooltipWatchdog) {
          clearTimeout(tooltipWatchdog);
          tooltipWatchdog = 0;
        }
        tip.textContent = rawText;
        return;
      }
      if (now - lastStepAt >= stepMs) {
        lastStepAt = now;
        renderTipFrame(progress);
      }
      tooltipRaf = requestAnimationFrame(tick);
    };
    tooltipRaf = requestAnimationFrame(tick);
  }

  function showNavTooltip(el) {
    if (!el) return;
    if (el.id === "power-toggle") return;
    if (document.querySelector("dialog[open]")) return;
    const text = (el.getAttribute("data-tooltip") || "").trim();
    if (!text) return;
    const tip = ensureNavTooltip();
    const sameTargetAndText = tooltipTarget === el && tooltipLabel === text && tip.classList.contains("visible");
    tooltipTarget = el;
    positionNavTooltip(el, tip);
    tip.setAttribute("aria-hidden", "false");
    if (!sameTargetAndText) {
      scrambleTooltipText(tip, text);
    }
    tip.classList.add("visible");
  }

  function hideNavTooltip() {
    cancelTooltipAnim(true);
    tooltipTarget = null;
    if (navTooltipEl) {
      navTooltipEl.classList.remove("visible");
      navTooltipEl.setAttribute("aria-hidden", "true");
    }
  }

  const tooltipAttrObserver = new MutationObserver((mutations) => {
    if (!tooltipTarget) return;
    for (const m of mutations) {
      if (m.target === tooltipTarget && m.attributeName === "data-tooltip") {
        const nextText = (tooltipTarget.getAttribute("data-tooltip") || "").trim();
        if (!nextText || tooltipTarget.id === "power-toggle") {
          hideNavTooltip();
        } else if (nextText !== tooltipLabel) {
          const tip = ensureNavTooltip();
          positionNavTooltip(tooltipTarget, tip);
          scrambleTooltipText(tip, nextText);
        }
      }
    }
  });

  function bindNavTooltips() {
    const sidebar = document.querySelector(".sidebar-left");
    if (!sidebar) return;
    sidebar.addEventListener("pointerenter", (e) => {
      const target = e.target instanceof Element ? e.target.closest("[data-tooltip]") : null;
      if (target && sidebar.contains(target)) showNavTooltip(target);
    }, true);
    sidebar.addEventListener("pointerdown", hideNavTooltip, true);
    sidebar.addEventListener("pointerleave", (e) => {
      const target = e.target instanceof Element ? e.target.closest("[data-tooltip]") : null;
      if (!target) return;
      const related = e.relatedTarget instanceof Element ? e.relatedTarget.closest("[data-tooltip]") : null;
      if (related === target) return;
      if (related && sidebar.contains(related)) {
        showNavTooltip(related);
      } else {
        hideNavTooltip();
      }
    }, true);
    sidebar.addEventListener("focusin", (e) => {
      const target = e.target instanceof Element ? e.target.closest("[data-tooltip]") : null;
      if (target && sidebar.contains(target) && target.matches(":focus-visible")) {
        showNavTooltip(target);
      }
    }, true);
    sidebar.addEventListener("focusout", (e) => {
      const target = e.target instanceof Element ? e.target.closest("[data-tooltip]") : null;
      if (target && target === tooltipTarget) hideNavTooltip();
    }, true);

    tooltipAttrObserver.observe(sidebar, {
      subtree: true,
      attributes: true,
      attributeFilter: ["data-tooltip"]
    });

    window.addEventListener("resize", hideNavTooltip);
    window.addEventListener("blur", hideNavTooltip);
    window.addEventListener("scroll", hideNavTooltip, true);
  }

  function init() {
    const left = document.querySelector(".sidebar-left");
    const header = document.querySelector(".page-header");

    if (left) scrambleSubtree(left, { maxDelay: 85, maxNodes: 36 });
    if (header) scrambleSubtree(header, { maxDelay: 85, maxNodes: 16 });
    ensureNavTooltip();
    bindNavTooltips();

    const content = document.getElementById("content");
    if (content && content.children.length) handleContentUpdate();
    const toolbar = document.getElementById("toolbar");
    if (toolbar && toolbar.children.length) handleToolbarUpdate();
    const serverList = document.getElementById("server-list");
    if (serverList && serverList.children.length) handleServerListUpdate();

    const powerBtn = document.getElementById("power-toggle");
    if (powerBtn) {
      powerObserver.observe(powerBtn, {
        attributes: true,
        attributeFilter: ["class"]
      });
      syncPowerConnectingState();
    }

    observer.observe(document.body, {
      subtree: true,
      childList: true,
      characterData: true,
      attributes: true,
      attributeFilter: ["open"]
    });
  }

  function createScrambleText(rawText, opts) {
    const text = String(rawText == null ? "" : rawText);
    const chars = [...text];
    const duration = opts && typeof opts.duration === "number"
      ? Math.min(160, Math.max(120, Math.round(opts.duration)))
      : 150;
    if (!chars.length || !HAS_ALNUM.test(text)) {
      return {
        text,
        chars,
        duration,
        sample: () => [{ text, glyph: false }]
      };
    }
    const thresholds = buildClusterThresholds(chars);
    const stepMs = 38;
    let lastStepIdx = -1;
    let cachedRuns = null;

    function sample(progress, elapsedMs) {
      const p = Math.max(0, Math.min(1, progress));
      if (p >= 1) return [{ text, glyph: false }];
      const stepIdx = typeof elapsedMs === "number" ? Math.floor(elapsedMs / stepMs) : -1;
      if (stepIdx >= 0 && stepIdx === lastStepIdx && cachedRuns) {
        return cachedRuns;
      }
      const runs = [];
      let plainBuf = "";
      let glyphBuf = "";
      const flushPlain = () => {
        if (plainBuf) { runs.push({ text: plainBuf, glyph: false }); plainBuf = ""; }
      };
      const flushGlyph = () => {
        if (glyphBuf) { runs.push({ text: glyphBuf, glyph: true }); glyphBuf = ""; }
      };
      for (let i = 0; i < chars.length; i++) {
        if (p >= thresholds[i]) {
          flushGlyph();
          plainBuf += chars[i];
        } else {
          flushPlain();
          glyphBuf += GLYPHS[Math.floor(Math.random() * GLYPHS.length)];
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

    return { text, chars, thresholds, duration, sample };
  }

  function refreshSubRows(sectionEl, opts) {
    if (isReducedMotion() || !sectionEl || !sectionEl.isConnected) return;
    markSubSectionManaged(sectionEl);
    const cap = Math.max(1, Math.min((opts && typeof opts.cap === "number" ? opts.cap : 8), 8));
    const stepMs = opts && typeof opts.stepMs === "number" ? opts.stepMs : 14;
    const items = Array.from(sectionEl.querySelectorAll(".server-item.from-sub"));
    let count = 0;
    for (const item of items) {
      if (count >= cap) break;
      const isChanged = item.classList.contains("rift-new") || item.classList.contains("rift-updated");
      const isSoft = item.classList.contains("rift-soft") || item.classList.contains("rift-settle");
      if (!isChanged && !isSoft && !(opts && opts.all)) continue;
      const delay = Math.min(count * stepMs, 110);
      if (isChanged || (opts && opts.all)) {
        const cityEl = item.querySelector(".server-city");
        if (cityEl && cityEl.isConnected && !hasActiveScrambleForTarget(cityEl, getCleanText(cityEl))) {
          scrambleWatchedElement(cityEl, { duration: 165, delay, force: true });
        }
      }
      const pingEl = item.querySelector(".server-ping");
      if (
        pingEl &&
        pingEl.isConnected &&
        !pingEl.classList.contains("pinging") &&
        !pingEl.closest("[data-rp-ping-anim='1']") &&
        !hasActiveScrambleForTarget(pingEl, getCleanText(pingEl))
      ) {
        scrambleWatchedElement(pingEl, { duration: isChanged ? 160 : 135, delay, force: true });
      }
      count++;
    }
  }

  window.RouteEffects = Object.assign(window.RouteEffects || {}, {
    createScrambleText,
    scrambleElement: scrambleWatchedElement,
    refreshSubRows,
    markSubSectionManaged
  });

  window.addEventListener("beforeunload", () => {
    stopConnectingAnim(false);
    observer.disconnect();
    powerObserver.disconnect();
  }, { once: true });

  if (document.readyState === "loading") {
    window.addEventListener("DOMContentLoaded", init, { once: true });
  } else {
    init();
  }
})();

