(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  const { clamp, f, deepClone, deepMerge } = C;

  const BLUEPRINTS = {
    iconify: { id: "iconify", name: "Iconify / OpenMoji (250k+)" },
    peep: { id: "peep", name: "Open Peeps Character (CC0)" },
    svg: { id: "svg", name: "External / Custom SVG Prop" },
    lottie: { id: "lottie", name: "Lottie Animated Vector" },
    media: { id: "media", name: "2.5D Image / Cutout Layer" }
  };

  const BASE_STATE = {
    family: "universal",
    blueprint: "iconify",
    slot: "",
    root: { x: 195, y: 260, rotation: 0, scale: 1.0, flipX: false },
    content: {
      icon: "openmoji:rocket",
      url: "",
      svg: "",
      lottieJson: null,
      size: 150,
      anchor: "center",
      color: "",
      sketchy: false,
      roughness: 1.35,
      colorMap: null,
      animateParts: [],
      peep: {
        seed: "Student",
        face: "smileBig",
        head: "short1",
        clothingColor: "4e7ea3",
        skinColor: "d08b5b",
        accessories: ""
      },
      width: 240,
      height: 240,
      borderRadius: 0
    },
    animation: { mode: "float", speed: 1.0, intensity: 1.0, transitionMs: 360 },
    scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 260, zoom: 0.95 } }
  };

  const PRESETS = {
    float: deepClone(BASE_STATE),
    pulse: deepMerge(BASE_STATE, { animation: { mode: "pulse", speed: 1.0, intensity: 1.0 } }),
    bounce: deepMerge(BASE_STATE, { animation: { mode: "bounce", speed: 1.2, intensity: 1.0 } }),
    static: deepMerge(BASE_STATE, { animation: { mode: "none", speed: 1.0, intensity: 0 } })
  };

  // =========================================================================
  // CACHES & ASYNC FETCHERS (OFFLINE-SAFE LOCALSTORAGE + MEMORY CACHE)
  // =========================================================================
  const LS_PREFIX = "anime_univ_v1:";
  const svgRawCache = new Map();
  const svgNormCache = new Map();
  const inFlight = new Map();
  const lottieBank = new Map();
  let roughLoadPromise = null;
  let lottieLoadPromise = null;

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

  function ensureLottie() {
    if (window.lottie) return Promise.resolve(window.lottie);
    if (!lottieLoadPromise) {
      lottieLoadPromise = loadScriptOnce("https://cdn.jsdelivr.net/npm/lottie-web@5.12.2/build/player/lottie_svg.min.js")
        .catch(() => loadScriptOnce("https://cdnjs.cloudflare.com/ajax/libs/lottie-web/5.12.2/lottie_svg.min.js"))
        .then(() => window.lottie)
        .catch(() => null);
    }
    return lottieLoadPromise;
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
        }
        inFlight.delete(url);
        return txt;
      })
      .catch(() => {
        inFlight.delete(url);
        return "";
      });
    inFlight.set(url, p);
    return p;
  }

  function buildIconifyUrl(iconName) {
    const clean = String(iconName || "openmoji:rocket").trim();
    const parts = clean.includes(":") ? clean.split(":") : ["mdi", clean];
    return `https://api.iconify.design/${encodeURIComponent(parts[0])}/${encodeURIComponent(parts[1])}.svg`;
  }

  function buildPeepUrl(peepCfg = {}) {
    const params = new URLSearchParams();
    params.set("seed", peepCfg.seed || "Student");
    if (peepCfg.face) params.set("face", peepCfg.face);
    if (peepCfg.head) params.set("head", peepCfg.head);
    if (peepCfg.accessories) params.set("accessories", peepCfg.accessories);
    if (peepCfg.clothingColor) params.set("clothingColor", String(peepCfg.clothingColor).replace(/^#/, ""));
    if (peepCfg.skinColor) params.set("skinColor", String(peepCfg.skinColor).replace(/^#/, ""));
    return `https://api.dicebear.com/11.x/open-peeps/svg?${params.toString()}`;
  }

  function getAssetUrl(bpId, cnt) {
    if (bpId === "iconify") return buildIconifyUrl(cnt.icon);
    if (bpId === "peep") return buildPeepUrl(cnt.peep);
    if (bpId === "svg" && cnt.url) return cnt.url;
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
    const fill = el.getAttribute("fill") || "#24211F";
    const stroke = el.getAttribute("stroke") || "#24211F";
    const sw = parseFloat(el.getAttribute("stroke-width")) || 1.6;
    const opts = {
      roughness: roughness || 1.3,
      bowing: 1.2,
      stroke: stroke === "none" ? (fill === "none" ? "#24211F" : "#24211F") : stroke,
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
    const cacheKey = JSON.stringify({
      uid, rawLen: rawSvg.length, rawHead: rawSvg.slice(0, 80),
      color: cnt.color, sketchy: Boolean(cnt.sketchy), roughness: cnt.roughness,
      colorMap: cnt.colorMap, hasParts: Array.isArray(cnt.animateParts) && cnt.animateParts.length > 0
    });

    let prepared = svgNormCache.get(cacheKey);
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

      if (cnt.color) {
        svg.querySelectorAll("[fill='currentColor']").forEach(el => el.setAttribute("fill", cnt.color));
        svg.querySelectorAll("[stroke='currentColor']").forEach(el => el.setAttribute("stroke", cnt.color));
        if (!svg.innerHTML.includes("fill=\"#") && !svg.innerHTML.includes("fill='#")) {
          svg.setAttribute("fill", cnt.color);
        }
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
      svgNormCache.set(cacheKey, prepared);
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
  // LOTTIE DETERMINISTIC SYNCHRONIZER
  // =========================================================================
  function getLottieEntry(key, cnt) {
    if (lottieBank.has(key)) return lottieBank.get(key);
    const entry = { status: "loading", anim: null, container: null, vw: 200, vh: 200 };
    lottieBank.set(key, entry);

    const loadData = cnt.lottieJson
      ? Promise.resolve(cnt.lottieJson)
      : fetch(cnt.url).then(r => r.json());

    Promise.all([ensureLottie(), loadData]).then(([lottieLib, data]) => {
      if (!lottieLib || !data) { entry.status = "error"; return; }
      const host = document.createElement("div");
      host.style.cssText = "position:fixed;left:-9999px;top:-9999px;width:300px;height:300px;pointer-events:none;opacity:0;";
      document.body.appendChild(host);
      const anim = lottieLib.loadAnimation({
        container: host,
        renderer: "svg",
        loop: true,
        autoplay: false,
        animationData: data
      });
      entry.container = host;
      entry.anim = anim;
      entry.vw = data.w || 200;
      entry.vh = data.h || 200;
      entry.status = "ready";
    }).catch(() => {
      entry.status = "error";
    });

    return entry;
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
    if (mode === "float") s._offY = Math.sin(w) * 6 * amp;
    else if (mode === "pulse") s._scPulse = 1 + Math.sin(w * 2) * 0.06 * amp;
    else if (mode === "bounce") s._offY = -Math.abs(Math.sin(w)) * 12 * amp;
    return s;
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
    return {
      rootPos: { x: rx, y: ry + (state._offY || 0) },
      scale: (state.root?.scale ?? 1) * (state._scPulse || 1),
      rotation: state.root?.rotation ?? 0
    };
  }

  function render(state, solved, bp, ctx = {}) {
    const s = solved.scale;
    const flip = state.root?.flipX ? -1 : 1;
    const cnt = state.content || {};
    const uid = String(ctx.uid || "u0").replace(/[^a-zA-Z0-9_-]/g, "");
    const targetSize = cnt.size ?? 150;
    const anchor = cnt.anchor || (state.slot?.startsWith("ground") ? "bottom" : "center");

    if (bp.id === "media") {
      const w = cnt.width || 240, h = cnt.height || 240;
      const ay = anchor === "bottom" ? -h : -h * 0.5;
      const clipHtml = cnt.borderRadius ? `<clipPath id="medClip_${uid}"><rect x="${f(-w * 0.5)}" y="${f(ay)}" width="${f(w)}" height="${f(h)}" rx="${f(cnt.borderRadius)}" /></clipPath>` : "";
      const clipAttr = cnt.borderRadius ? ` clip-path="url(#medClip_${uid})"` : "";
      return `
        <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * flip)}, ${f(s)})">
          ${clipHtml}
          <image href="${cnt.url || ""}" x="${f(-w * 0.5)}" y="${f(ay)}" width="${f(w)}" height="${f(h)}" preserveAspectRatio="xMidYMid slice"${clipAttr} />
        </g>
      `;
    }

    if (bp.id === "lottie") {
      const lKey = `${uid}:${cnt.url || "inline"}`;
      const entry = getLottieEntry(lKey, cnt);
      if (entry.status !== "ready" || !entry.anim) {
        return `
          <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)})">
            <circle cx="0" cy="0" r="22" fill="none" stroke="#E09248" stroke-width="3" stroke-dasharray="14 8" />
          </g>
        `;
      }
      const total = entry.anim.totalFrames || 60;
      const fr = entry.anim.frameRate || 30;
      const spd = state.animation?.speed ?? 1;
      const curFrame = ((state._t || 0) * spd * fr) % total;
      entry.anim.goToAndStop(curFrame, true);
      const lSvg = entry.container.querySelector("svg");
      let lInner = lSvg ? lSvg.innerHTML : "";
      lInner = scopeSvgIds(lInner, `lot_${uid}`);
      const fitScale = targetSize / Math.max(entry.vw, entry.vh);
      const ay = anchor === "bottom" ? -entry.vh : -entry.vh * 0.5;
      return `
        <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * fitScale * flip)}, ${f(s * fitScale)}) translate(${f(-entry.vw * 0.5)}, ${f(ay)})">
          ${lInner}
        </g>
      `;
    }

    // Iconify, Open Peeps, or External/Inline SVG
    if (cnt.sketchy && !window.rough) ensureRough();
    let rawSvg = cnt.svg || "";
    if (!rawSvg) {
      const url = getAssetUrl(bp.id, cnt);
      if (url) {
        rawSvg = svgRawCache.get(url) || readLs(url) || "";
        if (!rawSvg) {
          fetchSvgCached(url);
          return `
            <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)})">
              <circle cx="0" cy="0" r="18" fill="none" stroke="#E09248" stroke-width="2.5" stroke-dasharray="10 6" opacity="0.7" />
            </g>
          `;
        }
        svgRawCache.set(url, rawSvg);
      }
    }
    if (!rawSvg) return "";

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

  // Preloads all external SVGs, Peeps, Rough.js, and Lottie assets before Export
  async function preloadConfig(cfg) {
    const jobs = [];
    const scanObj = (obj) => {
      if (!obj || obj.family !== "universal") return;
      const cnt = obj.content || {};
      const bpId = obj.blueprint || "iconify";
      if (cnt.sketchy) jobs.push(ensureRough());
      const url = getAssetUrl(bpId, cnt);
      if (url) jobs.push(fetchSvgCached(url));
      if (bpId === "lottie" && (cnt.url || cnt.lottieJson)) {
        const entry = getLottieEntry(`pre:${cnt.url || "inline"}`, cnt);
        if (entry.status === "loading") {
          jobs.push(new Promise((res) => {
            const t0 = Date.now();
            const poll = () => {
              if (entry.status !== "loading" || Date.now() - t0 > 6000) res();
              else setTimeout(poll, 40);
            };
            poll();
          }));
        }
      }
    };
    if (Array.isArray(cfg?.scenes)) {
      cfg.scenes.forEach(sc => (sc.objects || []).forEach(scanObj));
    } else if (Array.isArray(cfg?.objects)) {
      cfg.objects.forEach(scanObj);
    } else {
      scanObj(cfg);
    }
    await Promise.all(jobs);
  }

  const SLIDER_GROUPS = [
    {
      title: "Universal Asset Controls",
      selects: [
        { path: "blueprint", label: "Asset Loader", options: Object.keys(BLUEPRINTS) },
        { path: "slot", label: "Auto Slot", options: ["", "left", "center", "right", "top", "bottom", "ground_left", "ground_center", "ground_right"] },
        { path: "animation.mode", label: "Anim Mode", options: ["float", "pulse", "bounce", "none"] }
      ],
      texts: [
        { path: "content.icon", label: "Iconify ID" },
        { path: "content.url", label: "SVG/Lottie/Img URL" },
        { path: "content.color", label: "Tint Color" },
        { path: "content.peep.seed", label: "Peep Seed" },
        { path: "content.peep.face", label: "Peep Face" }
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
    label: "Universal Assets (250k+ SVG / Peeps / Lottie)",
    blueprintKey: "blueprint",
    defaultBlueprint: "iconify",
    defaultPreset: "float",
    defaultState: BASE_STATE,
    blueprints: BLUEPRINTS,
    presets: PRESETS,
    sliderGroups: SLIDER_GROUPS,
    resolveBlueprint,
    applyAnimation,
    solve,
    render,
    renderOverlay,
    getCycleSpec
  });

  C.registerScenePreset("universalSandbox", {
    name: "Scene: Universal Asset Mix",
    state: {
      mood: "sunrise",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.90 } },
      objects: [
        {
          id: "peep_hero", family: "universal", blueprint: "peep", preset: "float",
          slot: "ground_left",
          content: { size: 175, anchor: "bottom", peep: { seed: "Abebe", face: "smileBig", head: "short1", clothingColor: "4e7ea3" } },
          z: 2
        },
        {
          id: "house_openmoji", family: "universal", blueprint: "iconify", preset: "static",
          slot: "ground_right",
          content: { icon: "openmoji:house-with-garden", size: 170, anchor: "bottom", sketchy: true },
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