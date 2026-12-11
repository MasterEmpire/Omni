(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  const { clamp, f, deepClone, deepMerge } = C;

  const BLUEPRINTS = {
    iconify: { id: "iconify", name: "Iconify / OpenMoji Search (250k+)" },
    commons: { id: "commons", name: "Wikimedia SVG & Photo Search" }
  };

  const BASE_STATE = {
    family: "universal",
    blueprint: "iconify",
    slot: "",
    root: { x: 195, y: 260, rotation: 0, scale: 1.0, flipX: false },
    content: {
      icon: "openmoji:rocket",
      url: "",
      mime: "image/svg+xml",
      size: 155,
      anchor: "center",
      color: "",
      sketchy: false,
      roughness: 1.35,
      colorMap: null,
      animateParts: [],
      borderRadius: 8
    },
    animation: { mode: "float", speed: 1.0, intensity: 1.0, transitionMs: 360 },
    scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 260, zoom: 0.95 } }
  };

  const PRESETS = {
    float: deepClone(BASE_STATE),
    pulse: deepMerge(BASE_STATE, { animation: { mode: "pulse", speed: 1.0, intensity: 1.0 } }),
    bounce: deepMerge(BASE_STATE, { animation: { mode: "bounce", speed: 1.2, intensity: 1.0 } }),
    spin: deepMerge(BASE_STATE, { animation: { mode: "spin", speed: 1.0, intensity: 1.0 } }),
    static: deepMerge(BASE_STATE, { animation: { mode: "none", speed: 1.0, intensity: 0 } })
  };

  // =========================================================================
  // CACHES & ASYNC FETCHERS (OFFLINE-SAFE + EXPORT BASE64 CONVERTER)
  // =========================================================================
  const LS_PREFIX = "anime_univ_v2:";
  const svgRawCache = new Map();
  const svgNormCache = new Map();
  const dataUrlCache = new Map();
  const failedSvgUrls = new Set();
  const inFlight = new Map();
  let roughLoadPromise = null;

  function loadScriptOnce(url) {
    return new Promise((resolve, reject) => {
      const s = document.createElement("script");
      s.src = url;
      s.async = true;
      s.onload = resolve;
      s.onerror = () => reject(new Error("Failed to load " + url));
      document.head.appendChild(s);
    });
  }

  function ensureRough() {
    if (window.rough) return Promise.resolve(window.rough);
    if (!roughLoadPromise) {
      roughLoadPromise = loadScriptOnce("https://cdn.jsdelivr.net/npm/roughjs@4.6.6/bundled/rough.js")
        .catch(() => loadScriptOnce("https://unpkg.com/roughjs@latest/bundled/rough.js"))
        .then(() => window.rough)
        .catch(() => null);
    }
    return roughLoadPromise;
  }

  function readLs(key) {
    try { return localStorage.getItem(LS_PREFIX + key); } catch { return null; }
  }
  function writeLs(key, val) {
    try { if (val && val.length < 180000) localStorage.setItem(LS_PREFIX + key, val); } catch {}
  }

  function fetchSvgCached(url) {
    if (svgRawCache.has(url)) return Promise.resolve(svgRawCache.get(url));
    const ls = readLs(url);
    if (ls) {
      svgRawCache.set(url, ls);
      return Promise.resolve(ls);
    }
    if (inFlight.has(url)) return inFlight.get(url);

    const p = fetch(url)
      .then(r => { if (!r.ok) throw new Error(`HTTP ${r.status}`); return r.text(); })
      .then(txt => {
        if (txt && txt.includes("<svg")) {
          svgRawCache.set(url, txt);
          writeLs(url, txt);
        } else {
          failedSvgUrls.add(url);
        }
        inFlight.delete(url);
        return txt;
      })
      .catch(() => {
        failedSvgUrls.add(url);
        inFlight.delete(url);
        return "";
      });
    inFlight.set(url, p);
    return p;
  }

  function fetchImageDataUrl(url) {
    if (dataUrlCache.has(url)) return Promise.resolve(dataUrlCache.get(url));
    if (inFlight.has("data:" + url)) return inFlight.get("data:" + url);

    const p = fetch(url)
      .then(r => { if (!r.ok) throw new Error("Img fetch failed"); return r.blob(); })
      .then(blob => new Promise((res) => {
        const reader = new FileReader();
        reader.onloadend = () => {
          const out = typeof reader.result === "string" ? reader.result : "";
          if (out) dataUrlCache.set(url, out);
          inFlight.delete("data:" + url);
          res(out);
        };
        reader.onerror = () => { inFlight.delete("data:" + url); res(""); };
        reader.readAsDataURL(blob);
      }))
      .catch(() => {
        inFlight.delete("data:" + url);
        return "";
      });
    inFlight.set("data:" + url, p);
    return p;
  }

  function buildIconifyUrl(iconName) {
    const clean = String(iconName || "openmoji:rocket").trim();
    const parts = clean.includes(":") ? clean.split(":") : ["mdi", clean];
    return `https://api.iconify.design/${encodeURIComponent(parts[0])}/${encodeURIComponent(parts[1])}.svg`;
  }

  function isSvgAsset(bpId, cnt) {
    if (bpId === "iconify") return true;
    const u = String(cnt.url || "").toLowerCase();
    return cnt.mime === "image/svg+xml" || u.endsWith(".svg") || u.includes(".svg?");
  }

  function getAssetUrl(bpId, cnt) {
    if (bpId === "iconify") return buildIconifyUrl(cnt.icon);
    if (bpId === "commons") return cnt.url || "";
    return "";
  }

  // =========================================================================
  // SVG NORMALIZER, SCOPING, ROUGH.JS SKETCHIFIER & PART ANIMATOR
  // =========================================================================
  function scopeSvgIds(str, uid) {
    const ids = [...str.matchAll(/\bid="([^"]+)"/g)].map(m => m[1]);
    let out = str;
    for (const id of ids) {
      const scoped = `${uid}_${id}`;
      out = out.split(`id="${id}"`).join(`id="${scoped}"`);
      out = out.split(`url(#${id})`).join(`url(#${scoped})`);
      out = out.split(`href="#${id}"`).join(`href="#${scoped}"`);
    }
    return out;
  }

  function convertNodeToRough(rc, el, roughness) {
    const tag = el.tagName?.toLowerCase();
    const fill = el.getAttribute("fill") || el.closest("[fill]")?.getAttribute("fill") || "#24211F";
    const stroke = el.getAttribute("stroke") || el.closest("[stroke]")?.getAttribute("stroke") || "#24211F";
    const sw = parseFloat(el.getAttribute("stroke-width")) || 1.6;
    const opts = {
      roughness: roughness || 1.35,
      bowing: 1.2,
      stroke: stroke === "none" ? "#24211F" : stroke,
      strokeWidth: sw,
      fill: fill === "none" ? undefined : fill,
      fillStyle: "hachure",
      hachureGap: 4.5,
      fillWeight: 1.2
    };
    try {
      if (tag === "path" && el.getAttribute("d")) return rc.path(el.getAttribute("d"), opts);
      if (tag === "rect") {
        return rc.rectangle(
          parseFloat(el.getAttribute("x") || 0),
          parseFloat(el.getAttribute("y") || 0),
          parseFloat(el.getAttribute("width") || 10),
          parseFloat(el.getAttribute("height") || 10),
          opts
        );
      }
      if (tag === "circle") {
        return rc.circle(
          parseFloat(el.getAttribute("cx") || 0),
          parseFloat(el.getAttribute("cy") || 0),
          parseFloat(el.getAttribute("r") || 5) * 2,
          opts
        );
      }
      if (tag === "ellipse") {
        return rc.ellipse(
          parseFloat(el.getAttribute("cx") || 0),
          parseFloat(el.getAttribute("cy") || 0),
          parseFloat(el.getAttribute("rx") || 5) * 2,
          parseFloat(el.getAttribute("ry") || 5) * 2,
          opts
        );
      }
      if (tag === "polygon" && el.getAttribute("points")) {
        const pts = el.getAttribute("points").trim().split(/[\s,]+/).map(Number);
        const pairs = [];
        for (let i = 0; i + 1 < pts.length; i += 2) pairs.push([pts[i], pts[i + 1]]);
        if (pairs.length >= 3) return rc.polygon(pairs, opts);
      }
    } catch {}
    return null;
  }

  function normalizeSvg(rawSvg, uid, cnt, wPhase) {
    const waitingRough = Boolean(cnt.sketchy && !window.rough);
    const cacheKey = JSON.stringify({
      uid, rawLen: rawSvg.length, rawHead: rawSvg.slice(0, 80),
      color: cnt.color, sketchy: Boolean(cnt.sketchy), roughness: cnt.roughness,
      colorMap: cnt.colorMap
    });

    let prepared = !waitingRough ? svgNormCache.get(cacheKey) : null;
    if (!prepared) {
      const parser = new DOMParser();
      const doc = parser.parseFromString(rawSvg, "image/svg+xml");
      const svg = doc.querySelector("svg");
      if (!svg) return null;

      svg.querySelectorAll("script, foreignObject").forEach(n => n.remove());

      let vx = 0, vy = 0, vw = 100, vh = 100;
      const vb = svg.getAttribute("viewBox");
      if (vb) {
        const nums = vb.trim().split(/[\s,]+/).map(Number);
        if (nums.length === 4 && nums.every(Number.isFinite)) {
          [vx, vy, vw, vh] = nums;
        }
      } else {
        vw = parseFloat(svg.getAttribute("width")) || 100;
        vh = parseFloat(svg.getAttribute("height")) || 100;
      }

      const inkFallback = cnt.color || "#24211F";
      svg.querySelectorAll("[fill='currentColor']").forEach(el => el.setAttribute("fill", inkFallback));
      svg.querySelectorAll("[stroke='currentColor']").forEach(el => el.setAttribute("stroke", inkFallback));
      if (cnt.color) {
        if (!svg.innerHTML.includes("fill=\"#") && !svg.innerHTML.includes("fill='#")) {
          svg.setAttribute("fill", cnt.color);
        }
      } else if (svg.getAttribute("fill") === "currentColor") {
        svg.setAttribute("fill", inkFallback);
      }

      if (cnt.sketchy && window.rough) {
        const dummySvg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        const rc = window.rough.svg(dummySvg);
        const targets = [...svg.querySelectorAll("path, rect, circle, ellipse, polygon")].slice(0, 80);
        targets.forEach((el) => {
          const rNode = convertNodeToRough(rc, el, cnt.roughness);
          if (rNode) el.replaceWith(rNode);
        });
      }

      let inner = new XMLSerializer().serializeToString(svg)
        .replace(/^<svg[^>]*>/i, "")
        .replace(/<\/svg>\s*$/i, "");

      if (cnt.colorMap && typeof cnt.colorMap === "object") {
        for (const [fromC, toC] of Object.entries(cnt.colorMap)) {
          inner = inner.split(fromC).join(toC);
        }
      }
      inner = scopeSvgIds(inner, uid);
      prepared = { vx, vy, vw: Math.max(1, vw), vh: Math.max(1, vh), inner };
      if (!waitingRough) svgNormCache.set(cacheKey, prepared);
    }

    let innerHtml = prepared.inner;
    if (Array.isArray(cnt.animateParts) && cnt.animateParts.length > 0) {
      const tmpDoc = new DOMParser().parseFromString(`<svg xmlns="http://www.w3.org/2000/svg">${innerHtml}</svg>`, "image/svg+xml");
      for (const rule of cnt.animateParts) {
        if (!rule?.selector) continue;
        tmpDoc.querySelectorAll(rule.selector).forEach((el) => {
          const mode = rule.mode || "spin";
          const spd = rule.speed ?? 1;
          let tx = 0, ty = 0, rot = 0;
          if (mode === "spin") rot = ((wPhase / (2 * Math.PI)) * 360 * spd) % 360;
          else if (mode === "bob") ty = Math.sin(wPhase * spd) * (rule.amp ?? 6);
          else if (mode === "rock") rot = Math.sin(wPhase * spd) * (rule.amp ?? 10);
          const cx = rule.cx ?? (prepared.vx + prepared.vw * 0.5);
          const cy = rule.cy ?? (prepared.vy + prepared.vh * 0.5);
          const curT = el.getAttribute("transform") || "";
          el.setAttribute("transform", `translate(${f(cx + tx)}, ${f(cy + ty)}) rotate(${f(rot)}) translate(${f(-cx)}, ${f(-cy)}) ${curT}`);
        });
      }
      innerHtml = new XMLSerializer().serializeToString(tmpDoc.documentElement)
        .replace(/^<svg[^>]*>/i, "")
        .replace(/<\/svg>\s*$/i, "");
    }

    return { ...prepared, inner: innerHtml };
  }

  // =========================================================================
  // FAMILY LIFECYCLE METHODS
  // =========================================================================
  function resolveBlueprint(state) {
    const id = state.blueprint && BLUEPRINTS[state.blueprint] ? state.blueprint : "iconify";
    return deepClone(BLUEPRINTS[id]);
  }

  function applyAnimation(base, bp, t) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "float";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const w = t * spd * 2.4;

    s._t = t;
    s._w = w;
    s._offY = 0;
    s._scPulse = 1;
    s._spinDeg = 0;
    if (mode === "float") s._offY = Math.sin(w) * 6 * amp;
    else if (mode === "pulse") s._scPulse = 1 + Math.sin(w * 2) * 0.06 * amp;
    else if (mode === "bounce") s._offY = -Math.abs(Math.sin(w)) * 12 * amp;
    else if (mode === "spin") s._spinDeg = (t * spd * 60) % 360;
    return s;
  }

  function getDefaultGrip(state) {
    const sz = state.content?.size ?? 155;
    const anchor = state.content?.anchor || (state.slot?.startsWith("ground") ? "bottom" : "center");
    return { x: 0, y: Math.round(anchor === "bottom" ? -sz * 0.18 : sz * 0.25), angle: 90 };
  }

  function solve(state) {
    const slots = {
      left: { x: 86, y: 270 },
      center: { x: 195, y: 270 },
      right: { x: 304, y: 270 },
      top: { x: 195, y: 155 },
      bottom: { x: 195, y: 390 },
      ground_left: { x: 86, y: 444 },
      ground_center: { x: 195, y: 444 },
      ground_right: { x: 304, y: 444 }
    };
    const sl = state.slot && slots[state.slot] ? slots[state.slot] : null;
    const rx = sl ? sl.x : (state.root?.x ?? 195);
    const ry = sl ? sl.y : (state.root?.y ?? 260);
    const sc = (state.root?.scale ?? 1) * (state._scPulse || 1);
    const rot = (state.root?.rotation ?? 0) + (state._spinDeg || 0);
    const finalY = ry + (state._offY || 0);
    const g = state.grip || getDefaultGrip(state);
    const pt = C.rotatePt({ x: (g.x || 0) * sc, y: (g.y || 0) * sc }, rot, { x: 0, y: 0 });
    return {
      rootPos: { x: rx, y: finalY },
      scale: sc,
      rotation: rot,
      anchors: {
        grip: { x: rx + pt.x, y: finalY + pt.y, angle: rot, scale: sc }
      }
    };
  }

  function render(state, solved, bp, ctx = {}) {
    const s = solved.scale;
    const flip = state.root?.flipX ? -1 : 1;
    const cnt = state.content || {};
    const uid = String(ctx.uid || "u0").replace(/[^a-zA-Z0-9_-]/g, "");
    const targetSize = cnt.size ?? 155;
    const anchor = cnt.anchor || (state.slot?.startsWith("ground") ? "bottom" : "center");

    if (cnt.sketchy && !window.rough) ensureRough();
    const url = getAssetUrl(bp.id, cnt);

    if (bp.id === "commons" && !url) {
      return `
        <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)})">
          <rect x="-86" y="-34" width="172" height="68" rx="10" fill="#2A2722" stroke="#E09248" stroke-width="2.2" stroke-dasharray="6 4" />
          <text x="0" y="-4" text-anchor="middle" fill="#FFE8B8" font-family="Inter, sans-serif" font-size="12" font-weight="700">Wikimedia Commons</text>
          <text x="0" y="15" text-anchor="middle" fill="#A69F93" font-family="Inter, sans-serif" font-size="11">Tap 🔍 Search to pick an item</text>
        </g>
      `;
    }

    if (isSvgAsset(bp.id, cnt) && url && !failedSvgUrls.has(url)) {
      const rawSvg = svgRawCache.get(url) || readLs(url) || "";
      if (!rawSvg) {
        fetchSvgCached(url);
        return `
          <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)})">
            <circle cx="0" cy="0" r="18" fill="none" stroke="#E09248" stroke-width="2.5" stroke-dasharray="10 6" opacity="0.75" />
          </g>
        `;
      }
      svgRawCache.set(url, rawSvg);
      const norm = normalizeSvg(rawSvg, uid, cnt, state._w || 0);
      if (!norm) return "";
      const fitScale = targetSize / Math.max(norm.vw, norm.vh);
      const ox = -(norm.vx + norm.vw * 0.5);
      const oy = anchor === "bottom" ? -(norm.vy + norm.vh) : -(norm.vy + norm.vh * 0.5);

      return `
        <g class="actor-universal" transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * fitScale * flip)}, ${f(s * fitScale)}) translate(${f(ox)}, ${f(oy)})">
          ${norm.inner}
        </g>
      `;
    }

    // Raster image from Wikimedia Commons (PNG / JPG / WebP)
    const imgHref = dataUrlCache.get(url) || url;
    if (url && !dataUrlCache.has(url)) fetchImageDataUrl(url);
    const ay = anchor === "bottom" ? -targetSize : -targetSize * 0.5;
    const rad = cnt.borderRadius ?? 8;
    const clipHtml = rad > 0 ? `<clipPath id="cmClip_${uid}"><rect x="${f(-targetSize * 0.5)}" y="${f(ay)}" width="${f(targetSize)}" height="${f(targetSize)}" rx="${f(rad)}" /></clipPath>` : "";
    const clipAttr = rad > 0 ? ` clip-path="url(#cmClip_${uid})"` : "";
    return `
      <g class="actor-universal" transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * flip)}, ${f(s)})">
        ${clipHtml}
        <image href="${imgHref}" x="${f(-targetSize * 0.5)}" y="${f(ay)}" width="${f(targetSize)}" height="${f(targetSize)}" preserveAspectRatio="xMidYMid meet"${clipAttr} />
      </g>
    `;
  }

  function renderOverlay(solved) {
    return `<circle class="ik-handle" data-handle="root" cx="${f(solved.rootPos.x)}" cy="${f(solved.rootPos.y)}" r="8" fill="#6bb5ca" stroke="#181715" stroke-width="2" />`;
  }

  function getCycleSpec(cfg) {
    const spd = cfg.animation?.speed || 1;
    const cycleDur = (2 * Math.PI) / (2.4 * spd);
    const totalFrames = Math.round(clamp(cycleDur * 18, 12, 42));
    const delayCs = Math.max(4, Math.round((cycleDur / totalFrames) * 100));
    return { mode: cfg.animation?.mode || "float", cycleDur, totalFrames, delayCs };
  }

  async function preloadConfig(cfg) {
    const jobs = [];
    const scanObj = (obj) => {
      if (!obj || obj.family !== "universal") return;
      const cnt = obj.content || {};
      const bpId = obj.blueprint || "iconify";
      if (cnt.sketchy) jobs.push(ensureRough());
      const url = getAssetUrl(bpId, cnt);
      if (!url) return;
      if (isSvgAsset(bpId, cnt)) jobs.push(fetchSvgCached(url));
      else jobs.push(fetchImageDataUrl(url));
    };
    if (Array.isArray(cfg?.scenes)) cfg.scenes.forEach(sc => (sc.objects || []).forEach(scanObj));
    else if (Array.isArray(cfg?.objects)) cfg.objects.forEach(scanObj);
    else scanObj(cfg);
    await Promise.all(jobs);
  }

  const SLIDER_GROUPS = [
    {
      title: "Searchable Asset Controls",
      selects: [
        { path: "blueprint", label: "Source Engine", options: Object.keys(BLUEPRINTS) },
        { path: "slot", label: "Auto Slot", options: ["", "left", "center", "right", "top", "bottom", "ground_left", "ground_center", "ground_right"] },
        { path: "animation.mode", label: "Anim Mode", options: ["float", "pulse", "bounce", "spin", "none"] }
      ],
      texts: [
        { path: "content.icon", label: "Iconify ID" },
        { path: "content.color", label: "Tint Color" }
      ],
      items: [
        { path: "root.x", label: "Root X", min: 0, max: 390, step: 1 },
        { path: "root.y", label: "Root Y", min: 40, max: 600, step: 1 },
        { path: "content.size", label: "Target Size", min: 40, max: 360, step: 2 },
        { path: "root.scale", label: "Scale", min: 0.3, max: 2.0, step: 0.02 },
        { path: "root.rotation", label: "Rotation", min: -180, max: 180, step: 1 }
      ]
    }
  ];

  C.registerFamily("universal", {
    label: "Searchable Assets (Iconify + Wikimedia)",
    blueprintKey: "blueprint",
    defaultBlueprint: "iconify",
    defaultPreset: "float",
    defaultState: BASE_STATE,
    blueprints: BLUEPRINTS,
    presets: PRESETS,
    sliderGroups: SLIDER_GROUPS,
    resolveBlueprint,
    applyAnimation,
    getDefaultGrip,
    solve,
    render,
    renderOverlay,
    getCycleSpec
  });

  C.registerScenePreset("universalSandbox", {
    name: "Scene: Searchable Assets Demo",
    state: {
      mood: "sunrise",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.90 } },
      objects: [
        {
          id: "hero_student", family: "character", character: "student", preset: "waving",
          root: { x: 100, y: 316, scale: 0.86 }, z: 2
        },
        {
          id: "house_openmoji", family: "universal", blueprint: "iconify", preset: "static",
          slot: "ground_right",
          content: { icon: "openmoji:house-with-garden", size: 175, anchor: "bottom", sketchy: true },
          z: 1
        },
        {
          id: "rocket_sky", family: "universal", blueprint: "iconify", preset: "bounce",
          slot: "top",
          content: { icon: "openmoji:rocket", size: 95 },
          z: 3
        }
      ]
    }
  });

  window.AnimeUniversal = { preloadConfig };
})();