(() => {
  "use strict";

  const C = window.AnimeCore;
  const { DEG, clamp, f, deepClone, deepMerge } = C;

  const esc = (str) => String(str ?? "")
    .replace(/&/g, "\x26amp;")
    .replace(/</g, "\x26lt;")
    .replace(/>/g, "\x26gt;")
    .replace(/"/g, "\x26quot;");

  function wrapLines(text, maxPx = 175, fontCss = "700 13px 'Noto Sans Ethiopic', Inter, sans-serif", maxLines = 4) {
    if (C.wrapTextCanvas) return C.wrapTextCanvas(text, maxPx, fontCss, maxLines);
    return [String(text ?? "")];
  }

  // =========================================================================
  // 1. EXPLAINER & ABSTRACT BLUEPRINTS
  // =========================================================================
  const EXPLAINERS = {
    bubble: { id: "bubble", name: "Speech / Thought Bubble" },
    board: { id: "board", name: "Chalkboard / Info Card" },
    portal: { id: "portal", name: "Holographic Portal / Door" },
    icon: { id: "icon", name: "Animated Concept Icon" },
    arrow: { id: "arrow", name: "Callout Arrow" },
    formula: { id: "formula", name: "Equation / Flow Card" },
    meter: { id: "meter", name: "Level Meter / Gauge" },
    kitbash: { id: "kitbash", name: "Safe LEGO Diagram" }
  };

  const ICON_TYPES = [
    "lightbulb", "gear", "clock", "atom", "earth", "chart", "check", "question",
    "brain", "dna", "puzzle", "trophy", "target", "lightning", "heart", "pill",
    "music_note", "lock", "eye", "scale", "flame", "star", "magnifying_glass", "psi"
  ];

  const BASE_STATE = {
    family: "explainer",
    blueprint: "bubble",
    root: { x: 195, y: 230, rotation: 0, scale: 1.0 },
    content: {
      text: "አእምሮ እንዴት ይሠራል?",
      title: "KEY IDEA",
      lines: ["Mass pulls mass", "No magic strings!", "Always downward"],
      bubbleStyle: "speech",
      tailDir: "left",
      boardStyle: "chalkboard",
      iconType: "brain",
      arrowDir: "right",
      value: 0.72,
      label: "DOPAMINE",
      subtitle: "",
      portalOpen: 0.18,
      accentColor: "#E09248",
      bgColor: "#FFFDF8",
      parts: [
        { shape: "circle", x: 0, y: 0, r: 28, color: "#F7C85C", label: "SUN", pulse: 0.06 },
        { shape: "ring", x: 0, y: 0, r: 64, stroke: "#6BB5CA" },
        { shape: "circle", x: 64, y: 0, r: 14, color: "#6BB5CA", orbitR: 64, orbitSpeed: 1 }
      ]
    },
    animation: { mode: "float", speed: 1.0, intensity: 1.0, transitionMs: 360 },
    scene: { showGroundLine: false, groundY: 444, motionLines: "none", camera: { x: 195, y: 250, zoom: 1.0 } }
  };

  const PRESETS = {
    float: deepClone(BASE_STATE),
    pulse: deepMerge(BASE_STATE, { animation: { mode: "pulse", speed: 1.0, intensity: 1.0, transitionMs: 320 } }),
    spin: deepMerge(BASE_STATE, { blueprint: "icon", content: { iconType: "gear" }, animation: { mode: "spin", speed: 1.0, intensity: 1.0, transitionMs: 360 } }),
    pop: deepMerge(BASE_STATE, { animation: { mode: "pop", speed: 1.0, intensity: 1.0, transitionMs: 280 } }),
    static: deepMerge(BASE_STATE, { animation: { mode: "none", speed: 1.0, intensity: 0, transitionMs: 260 } })
  };

  function resolveBlueprint(state) {
    const id = state.blueprint && EXPLAINERS[state.blueprint] ? state.blueprint : "bubble";
    return deepClone(EXPLAINERS[id]);
  }

  function applyAnimation(base, bp, t) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "float";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const w = t * spd * 2.2;

    s._animPhase = w;
    s._normCycle = (w / (2 * Math.PI)) % 1;
    s._offsetY = 0;
    s._scalePulse = 1;

    if (mode === "float") s._offsetY = Math.sin(w) * 6 * amp;
    else if (mode === "pulse") { s._scalePulse = 1 + Math.sin(w * 2) * 0.07 * amp; s._offsetY = Math.sin(w) * 3 * amp; }
    else if (mode === "pop") { s._scalePulse = 1 + Math.abs(Math.sin(w)) * 0.12 * amp; s._offsetY = -Math.abs(Math.sin(w)) * 8 * amp; }
    else if (mode === "spin") s._offsetY = Math.sin(w) * 2.5 * amp;
    return s;
  }

  function getDefaultGrip(state, bp) {
    if (bp?.id === "icon") return { x: 0, y: 18, angle: 0 };
    if (bp?.id === "arrow") return { x: -24, y: 0, angle: 0 };
    return { x: 0, y: 0, angle: 0 };
  }

  function solve(state, bp) {
    const sc = (state.root.scale ?? 1) * (state._scalePulse || 1);
    const rot = state.root.rotation || 0;
    const rx = state.root.x;
    const ry = state.root.y + (state._offsetY || 0);
    const g = state.grip || getDefaultGrip(state, bp);
    const pt = C.rotatePt({ x: (g.x || 0) * sc, y: (g.y || 0) * sc }, rot, { x: 0, y: 0 });
    return {
      rootPos: { x: rx, y: ry },
      scale: sc,
      rotation: rot,
      anchors: {
        grip: { x: rx + pt.x, y: ry + pt.y, angle: rot, scale: sc }
      }
    };
  }

  // =========================================================================
  // 2. FULL CONCEPT ICON VAULT (23 ICONS)
  // =========================================================================
  function renderIconShape(iconType, normCycle, wPhase, accent, ink, customColor = "") {
    const spinDeg = normCycle * 360;

    if (iconType === "lightbulb") {
      const glow = 0.55 + Math.sin(wPhase * 2) * 0.35;
      return `
        <circle cx="0" cy="-10" r="${f(34 + glow * 12)}" fill="#FFE885" opacity="${f(glow * 0.65)}" filter="url(#softWash)" />
        <path d="M -20 -16 C -20 -34, 20 -34, 20 -16 C 20 -4, 12 4, 10 14 L -10 14 C -12 4, -20 -4, -20 -16 Z" fill="#FFF1A6" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />
        <path d="M -6 10 L -6 -4 L 0 -10 L 6 -4 L 6 10" fill="none" stroke="#D48933" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
        <rect x="-9" y="14" width="18" height="12" rx="3" fill="#9E9A94" stroke="${ink}" stroke-width="2.4" />
        <path d="M -32 -22 L -42 -28 M 32 -22 L 42 -28 M 0 -42 L 0 -54" stroke="${accent}" stroke-width="2.8" stroke-linecap="round" opacity="${f(0.45 + glow * 0.55)}" />
      `;
    }
    if (iconType === "gear") {
      const drawGear = (cx, cy, r, teeth, rot, color) => {
        let teethHtml = "";
        for (let i = 0; i < teeth; i++) {
          teethHtml += `<rect x="-4.5" y="${f(-r - 6)}" width="9" height="10" rx="2" fill="${color}" stroke="${ink}" stroke-width="2.1" transform="rotate(${f((i / teeth) * 360)})" />`;
        }
        return `<g transform="translate(${f(cx)}, ${f(cy)}) rotate(${f(rot)})">${teethHtml}<circle cx="0" cy="0" r="${f(r)}" fill="${color}" stroke="${ink}" stroke-width="2.6" /><circle cx="0" cy="0" r="${f(r * 0.36)}" fill="#FCF7EE" stroke="${ink}" stroke-width="2.3" /></g>`;
      };
      return drawGear(-14, -4, 22, 12, spinDeg, "#9EB4C0") + drawGear(24, 16, 13, 6, -spinDeg * 2, accent);
    }
    if (iconType === "clock") {
      return `
        <circle cx="0" cy="0" r="34" fill="#FCF7EE" stroke="${ink}" stroke-width="3.2" />
        <line x1="0" y1="0" x2="0" y2="-21" stroke="${ink}" stroke-width="2.8" stroke-linecap="round" transform="rotate(${f(spinDeg)})" />
        <line x1="0" y1="0" x2="14" y2="0" stroke="${accent}" stroke-width="3.2" stroke-linecap="round" transform="rotate(${f(spinDeg * 0.25)})" />
        <circle cx="0" cy="0" r="3.5" fill="${ink}" />
      `;
    }
    if (iconType === "atom") {
      const ePos = (tilt, offset) => {
        const rad = (normCycle * 360 + offset) * DEG;
        const px = Math.cos(rad) * 38, py = Math.sin(rad) * 14, tr = tilt * DEG;
        return { x: px * Math.cos(tr) - py * Math.sin(tr), y: px * Math.sin(tr) + py * Math.cos(tr) };
      };
      const e1 = ePos(30, 0), e2 = ePos(-30, 120), e3 = ePos(90, 240);
      return `
        <ellipse cx="0" cy="0" rx="38" ry="14" fill="none" stroke="#5FA6BD" stroke-width="2.2" transform="rotate(30)" />
        <ellipse cx="0" cy="0" rx="38" ry="14" fill="none" stroke="#5FA6BD" stroke-width="2.2" transform="rotate(-30)" />
        <ellipse cx="0" cy="0" rx="38" ry="14" fill="none" stroke="#5FA6BD" stroke-width="2.2" transform="rotate(90)" />
        <circle cx="0" cy="0" r="9" fill="${accent}" stroke="${ink}" stroke-width="2.4" />
        <circle cx="${f(e1.x)}" cy="${f(e1.y)}" r="4.5" fill="#F2D06B" stroke="${ink}" stroke-width="1.8" />
        <circle cx="${f(e2.x)}" cy="${f(e2.y)}" r="4.5" fill="#F2D06B" stroke="${ink}" stroke-width="1.8" />
        <circle cx="${f(e3.x)}" cy="${f(e3.y)}" r="4.5" fill="#F2D06B" stroke="${ink}" stroke-width="1.8" />
      `;
    }
    if (iconType === "brain") {
      const spark = 0.5 + 0.5 * Math.sin(wPhase * 2);
      const bCol = customColor || "#F2A4B4";
      return `
        <circle cx="0" cy="-2" r="42" fill="${bCol}" opacity="${f(spark * 0.32)}" filter="url(#softWash)" />
        <path d="M -2 -26 C -22 -30, -36 -14, -32 4 C -36 18, -22 28, -4 24 L -2 24 Z" fill="${bCol}" stroke="${ink}" stroke-width="2.7" stroke-linejoin="round" />
        <path d="M 2 -26 C 22 -30, 36 -14, 32 4 C 36 18, 22 28, 4 24 L 2 24 Z" fill="${bCol}" opacity="0.88" stroke="${ink}" stroke-width="2.7" stroke-linejoin="round" />
        <path d="M -18 -12 Q -10 -4 -20 6 M 18 -12 Q 10 -4 20 6 M -14 14 Q -8 8 -10 18 M 14 14 Q 8 8 10 18" fill="none" stroke="${ink}" stroke-width="2.0" stroke-linecap="round" />
        <rect x="-5" y="22" width="10" height="12" rx="3" fill="${bCol}" stroke="${ink}" stroke-width="2.2" />
        <circle cx="-14" cy="-6" r="3.2" fill="#FFF1A6" opacity="${f(spark)}" />
        <circle cx="15" cy="2" r="3.2" fill="#FFF1A6" opacity="${f(1 - spark * 0.6)}" />
      `;
    }
    if (iconType === "psi") {
      const glow = 0.65 + Math.sin(wPhase * 2) * 0.35;
      const pCol = customColor || "#FFFFFF";
      return `
        <circle cx="0" cy="-4" r="38" fill="${pCol}" opacity="${f(glow * 0.35)}" filter="url(#softWash)" />
        <line x1="0" y1="-38" x2="0" y2="34" stroke="${pCol}" stroke-width="7" stroke-linecap="round" />
        <path d="M -26 -16 C -26 14, 26 14, 26 -16" fill="none" stroke="${pCol}" stroke-width="6.5" stroke-linecap="round" />
        <line x1="0" y1="-38" x2="0" y2="34" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" />
        <path d="M -26 -16 C -26 14, 26 14, 26 -16" fill="none" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" />
      `;
    }
    if (iconType === "dna") {
      let rungs = "", strandA = "", strandB = "";
      for (let i = 0; i <= 6; i++) {
        const y = -34 + i * 11.5;
        const ph = wPhase + i * 0.85;
        const x1 = Math.sin(ph) * 20;
        const x2 = -x1;
        rungs += `<line x1="${f(x1)}" y1="${f(y)}" x2="${f(x2)}" y2="${f(y)}" stroke="#9BE0F5" stroke-width="2.6" stroke-linecap="round" />`;
        strandA += (i === 0 ? "M" : " L") + ` ${f(x1)} ${f(y)}`;
        strandB += (i === 0 ? "M" : " L") + ` ${f(x2)} ${f(y)}`;
      }
      return `
        ${rungs}
        <path d="${strandA}" fill="none" stroke="${accent}" stroke-width="4.5" stroke-linecap="round" />
        <path d="${strandB}" fill="none" stroke="#5FA6BD" stroke-width="4.5" stroke-linecap="round" />
      `;
    }
    if (iconType === "puzzle") {
      const gap = (1 - Math.abs(Math.sin(wPhase))) * 5;
      return `
        <g transform="translate(${f(-gap)}, ${f(-gap)})">
          <path d="M -28 -28 L -4 -28 C -4 -20, 6 -20, 6 -28 L 2 -28 L 2 -2 L -28 -2 Z" fill="#6BB5CA" stroke="${ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
        <g transform="translate(${f(gap)}, ${f(-gap)})">
          <path d="M 2 -28 L 28 -28 L 28 -2 L 2 -2 C 10 -2, 10 -12, 2 -12 Z" fill="#F2C864" stroke="${ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
        <g transform="translate(${f(-gap)}, ${f(gap)})">
          <path d="M -28 -2 L 2 -2 L 2 28 L -28 28 Z" fill="#77BF84" stroke="${ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
        <g transform="translate(${f(gap)}, ${f(gap)})">
          <path d="M 2 -2 L 28 -2 L 28 28 L 2 28 Z" fill="${accent}" stroke="${ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
      `;
    }
    if (iconType === "trophy") {
      return `
        <path d="M -22 -28 L 22 -28 L 16 4 C 12 16, -12 16, -16 4 Z" fill="#F5C85C" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />
        <path d="M -22 -22 C -34 -22, -34 -4, -18 -2 M 22 -22 C 34 -22, 34 -4, 18 -2" fill="none" stroke="${ink}" stroke-width="2.8" />
        <rect x="-6" y="12" width="12" height="14" fill="#D49E3B" stroke="${ink}" stroke-width="2.4" />
        <rect x="-18" y="25" width="36" height="9" rx="2" fill="#785D4E" stroke="${ink}" stroke-width="2.5" />
      `;
    }
    if (iconType === "target") {
      return `
        <circle cx="0" cy="0" r="32" fill="#FCF7EE" stroke="${ink}" stroke-width="2.8" />
        <circle cx="0" cy="0" r="22" fill="#DF564E" stroke="${ink}" stroke-width="2.2" />
        <circle cx="0" cy="0" r="12" fill="#FCF7EE" stroke="${ink}" stroke-width="2.0" />
        <circle cx="0" cy="0" r="5" fill="#DF564E" />
        <line x1="2" y1="-2" x2="32" y2="-32" stroke="${ink}" stroke-width="3.2" stroke-linecap="round" />
        <polygon points="24,-24 34,-34 38,-28 28,-20" fill="${accent}" stroke="${ink}" stroke-width="1.6" />
      `;
    }
    if (iconType === "lightning") {
      return `<polygon points="4,-36 -20,2 -2,2 -10,36 22,-6 4,-6" fill="#FFE066" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />`;
    }
    if (iconType === "heart") {
      const beat = 1 + Math.max(0, Math.sin(wPhase * 2)) * 0.12;
      return `
        <g transform="scale(${f(beat)})">
          <path d="M 0 28 C -26 12, -36 -8, -22 -24 C -10 -34, 0 -22, 0 -14 C 0 -22, 10 -34, 22 -24 C 36 -8, 26 12, 0 28 Z" fill="#E35D6A" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />
        </g>
      `;
    }
    if (iconType === "pill") {
      return `
        <g transform="rotate(-35)">
          <rect x="-28" y="-12" width="28" height="24" rx="12" fill="#E05C5C" stroke="${ink}" stroke-width="2.6" />
          <rect x="-2" y="-12" width="30" height="24" rx="12" fill="#FCF7EE" stroke="${ink}" stroke-width="2.6" />
          <line x1="0" y1="-12" x2="0" y2="12" stroke="${ink}" stroke-width="2.4" />
        </g>
      `;
    }
    if (iconType === "music_note") {
      const tilt = Math.sin(wPhase * 2) * 8;
      return `
        <g transform="rotate(${f(tilt)})">
          <path d="M -10 18 L -10 -22 L 22 -28 L 22 12" fill="none" stroke="${ink}" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round" />
          <line x1="-10" y1="-12" x2="22" y2="-18" stroke="${accent}" stroke-width="4" />
          <ellipse cx="-16" cy="18" rx="9" ry="7" transform="rotate(-20 -16 18)" fill="${accent}" stroke="${ink}" stroke-width="2.4" />
          <ellipse cx="16" cy="12" rx="9" ry="7" transform="rotate(-20 16 12)" fill="${accent}" stroke="${ink}" stroke-width="2.4" />
        </g>
      `;
    }
    if (iconType === "lock") {
      return `
        <path d="M -16 -8 L -16 -20 C -16 -32, 16 -32, 16 -20 L 16 -8" fill="none" stroke="#9EA6B0" stroke-width="6.5" stroke-linecap="round" />
        <path d="M -16 -8 L -16 -20 C -16 -32, 16 -32, 16 -20 L 16 -8" fill="none" stroke="${ink}" stroke-width="2.2" />
        <rect x="-24" y="-8" width="48" height="36" rx="5" fill="#E6B85C" stroke="${ink}" stroke-width="2.8" />
        <circle cx="0" cy="8" r="5" fill="${ink}" />
        <polygon points="-3,10 3,10 5,20 -5,20" fill="${ink}" />
      `;
    }
    if (iconType === "eye") {
      const px = Math.sin(wPhase) * 6;
      return `
        <path d="M -36 0 C -18 -24, 18 -24, 36 0 C 18 24, -18 24, -36 0 Z" fill="#FCF7EE" stroke="${ink}" stroke-width="3.0" stroke-linejoin="round" />
        <circle cx="${f(px)}" cy="0" r="12" fill="#5FA6BD" stroke="${ink}" stroke-width="2.2" />
        <circle cx="${f(px)}" cy="0" r="5" fill="${ink}" />
        <circle cx="${f(px + 3)}" cy="-3" r="2.2" fill="#FFFFFF" />
      `;
    }
    if (iconType === "scale") {
      const tilt = Math.sin(wPhase) * 12;
      return `
        <line x1="0" y1="-28" x2="0" y2="28" stroke="${ink}" stroke-width="3.5" stroke-linecap="round" />
        <rect x="-18" y="26" width="36" height="7" rx="2" fill="#785D4E" stroke="${ink}" stroke-width="2.2" />
        <g transform="translate(0, -20) rotate(${f(tilt)})">
          <line x1="-28" y1="0" x2="28" y2="0" stroke="${ink}" stroke-width="3.2" stroke-linecap="round" />
          <path d="M -28 0 L -36 22 L -20 22 Z" fill="none" stroke="${ink}" stroke-width="1.8" />
          <path d="M 28 0 L 20 22 L 36 22 Z" fill="none" stroke="${ink}" stroke-width="1.8" />
          <path d="M -38 22 Q -28 30 -18 22 Z" fill="${accent}" stroke="${ink}" stroke-width="2" />
          <path d="M 18 22 Q 28 30 38 22 Z" fill="#6BB5CA" stroke="${ink}" stroke-width="2" />
        </g>
      `;
    }
    if (iconType === "flame") {
      const sw = Math.sin(wPhase * 2) * 3;
      return `
        <path d="M 0 32 C -26 32, -30 4, -12 -14 C -14 -4, -8 2, -6 -2 C -8 -18, 2 -32, 8 -36 C 6 -22, 14 -16, 12 -4 C 24 -12, 32 10, 18 26 C 12 31, 6 32, 0 32 Z"
              transform="skewX(${f(sw)})" fill="#F27D42" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />
        <path d="M 0 28 C -10 28, -12 12, -2 2 C 4 10, 12 16, 6 25 C 4 27, 2 28, 0 28 Z" fill="#FFE066" />
      `;
    }
    if (iconType === "star") {
      return `<polygon points="0,-34 9,-11 34,-11 14,5 21,30 0,15 -21,30 -14,5 -34,-11 -9,-11" fill="#F5C85C" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />`;
    }
    if (iconType === "magnifying_glass") {
      return `
        <line x1="12" y1="12" x2="34" y2="34" stroke="#6E4E37" stroke-width="7" stroke-linecap="round" />
        <circle cx="-6" cy="-6" r="24" fill="#CFE9F2" fill-opacity="0.65" stroke="${ink}" stroke-width="3.5" />
        <path d="M -18 -14 Q -10 -22 2 -18" fill="none" stroke="#FFFFFF" stroke-width="3" stroke-linecap="round" />
      `;
    }
    if (iconType === "earth") {
      const mx = Math.cos(wPhase) * 46, my = Math.sin(wPhase) * 16;
      return `
        <circle cx="0" cy="0" r="28" fill="#6BB5CA" stroke="${ink}" stroke-width="2.8" />
        <path d="M -14 -12 C -6 -16, 4 -8, 2 2 C -4 8, -16 4, -14 -12 Z M 8 -4 C 16 -8, 22 4, 16 14 C 10 16, 4 6, 8 -4 Z" fill="#77B86C" stroke="${ink}" stroke-width="1.8" stroke-linejoin="round" />
        <circle cx="${f(mx)}" cy="${f(my)}" r="7.5" fill="#E3DDD0" stroke="${ink}" stroke-width="2.1" />
      `;
    }
    if (iconType === "chart") {
      const b1 = 16 + Math.sin(wPhase) * 3, b2 = 28 + Math.sin(wPhase + 0.6) * 4, b3 = 42 + Math.sin(wPhase + 1.2) * 5, b4 = 56 + Math.sin(wPhase + 1.8) * 6;
      return `
        <polyline points="-38,-34 -38,28 40,28" fill="none" stroke="${ink}" stroke-width="2.8" stroke-linecap="round" stroke-linejoin="round" />
        <rect x="-28" y="${f(28 - b1)}" width="12" height="${f(b1)}" rx="2" fill="#82B8C9" stroke="${ink}" stroke-width="2.1" />
        <rect x="-10" y="${f(28 - b2)}" width="12" height="${f(b2)}" rx="2" fill="#90BF7E" stroke="${ink}" stroke-width="2.1" />
        <rect x="8" y="${f(28 - b3)}" width="12" height="${f(b3)}" rx="2" fill="#ECC060" stroke="${ink}" stroke-width="2.1" />
        <rect x="26" y="${f(28 - b4)}" width="12" height="${f(b4)}" rx="2" fill="${accent}" stroke="${ink}" stroke-width="2.1" />
      `;
    }
    if (iconType === "check") {
      return `
        <circle cx="0" cy="0" r="30" fill="#77BF84" stroke="${ink}" stroke-width="2.9" />
        <polyline points="-14,1 -3,12 16,-11" fill="none" stroke="#FCF7EE" stroke-width="5.5" stroke-linecap="round" stroke-linejoin="round" />
      `;
    }
    return `<circle cx="0" cy="0" r="30" fill="#F2C864" stroke="${ink}" stroke-width="2.9" /><text x="0" y="13" text-anchor="middle" fill="${ink}" font-family="Georgia, serif" font-size="38" font-weight="700">?</text>`;
  }

  // =========================================================================
  // 3. RENDERER
  // =========================================================================
  function render(state, solved, bp, ctx = {}) {
    const uid = String(ctx.uid || "ex0").replace(/[^a-zA-Z0-9_-]/g, "");
    const s = solved.scale;
    const cnt = state.content || {};
    const ink = "#24211F";
    const accent = cnt.accentColor || "#E09248";
    const bg = cnt.bgColor || "#FFFDF8";
    const normCycle = state._normCycle || 0;
    const wPhase = state._animPhase || 0;
    let inner = "";

    if (bp.id === "bubble") {
      const fontCss = "700 13px 'Noto Sans Ethiopic', Inter, sans-serif";
      const lines = wrapLines(cnt.text || "Idea!", 182, fontCss, 4);
      const ctxM = (window.__animeMeasureCtx || (window.__animeMeasureCtx = document.createElement("canvas").getContext("2d")));
      ctxM.font = fontCss;
      const maxPxW = Math.max(...lines.map(l => ctxM.measureText(l).width), 56);
      const w = clamp(maxPxW + 36, 108, 250);
      const h = lines.length * 20 + 26;
      const hw = w * 0.5, hh = h * 0.5;
      const bStyle = cnt.bubbleStyle || "speech";
      const tDir = cnt.tailDir || "left";

      let shapeSvg = "";
      if (bStyle === "shout") {
        const pts = [];
        for (let i = 0; i < 16; i++) {
          const a = (i / 16) * Math.PI * 2;
          const mult = i % 2 === 0 ? 1.18 : 0.88;
          pts.push(`${f(Math.cos(a) * hw * mult)},${f(Math.sin(a) * hh * mult)}`);
        }
        shapeSvg = `<polygon points="${pts.join(" ")}" fill="#FFF5D6" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />`;
      } else if (bStyle === "thought") {
        shapeSvg = `<rect x="${f(-hw)}" y="${f(-hh)}" width="${f(w)}" height="${f(h)}" rx="${f(hh * 0.82)}" fill="${bg}" stroke="${ink}" stroke-width="2.8" />`;
        if (tDir !== "none") {
          const tx = tDir === "right" ? hw * 0.45 : -hw * 0.45;
          const dx = tDir === "right" ? 10 : -10;
          shapeSvg += `<circle cx="${f(tx)}" cy="${f(hh + 10)}" r="6" fill="${bg}" stroke="${ink}" stroke-width="2.3" /><circle cx="${f(tx + dx)}" cy="${f(hh + 23)}" r="3.8" fill="${bg}" stroke="${ink}" stroke-width="2.1" />`;
        }
      } else {
        let tailPath = "";
        if (tDir === "left") tailPath = `M ${f(-hw * 0.42)} ${f(hh)} L ${f(-hw * 0.58)} ${f(hh + 18)} L ${f(-hw * 0.16)} ${f(hh)}`;
        else if (tDir === "right") tailPath = `M ${f(hw * 0.16)} ${f(hh)} L ${f(hw * 0.58)} ${f(hh + 18)} L ${f(hw * 0.42)} ${f(hh)}`;
        shapeSvg = `<rect x="${f(-hw)}" y="${f(-hh)}" width="${f(w)}" height="${f(h)}" rx="14" fill="${bg}" stroke="${ink}" stroke-width="2.8" />${tailPath ? `<path d="${tailPath}" fill="${bg}" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" /><line x1="${f(tDir === "right" ? hw * 0.18 : -hw * 0.40)}" y1="${f(hh)}" x2="${f(tDir === "right" ? hw * 0.40 : -hw * 0.18)}" y2="${f(hh)}" stroke="${bg}" stroke-width="4" />` : ""}`;
      }

      const startY = -((lines.length - 1) * 20) * 0.5 + 4;
      const textSvg = lines.map((ln, idx) =>
        `<text x="0" y="${f(startY + idx * 20)}" text-anchor="middle" fill="${ink}" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="13" font-weight="700">${esc(ln)}</text>`
      ).join("");
      inner = shapeSvg + textSvg;
    } else if (bp.id === "board") {
      const isChalk = (cnt.boardStyle || "chalkboard") === "chalkboard";
      const boardBg = isChalk ? "#2A3631" : bg;
      const textCol = isChalk ? "#F4EFE4" : ink;
      const frameCol = isChalk ? "#966D48" : accent;
      const lines = Array.isArray(cnt.lines) ? cnt.lines.slice(0, 4) : wrapLines(cnt.text || "", 150, "600 12px 'Noto Sans Ethiopic', Inter, sans-serif", 4);
      const w = 210, h = 136;
      const miniIcon = cnt.iconType && cnt.iconType !== "none"
        ? `<g transform="translate(70, 22) scale(0.42)">${renderIconShape(cnt.iconType, normCycle, wPhase, accent, isChalk ? "#F4EFE4" : ink, cnt.color || "")}</g>`
        : "";
      const linesSvg = lines.map((ln, i) =>
        `<text x="-88" y="${f(-10 + i * 22)}" fill="${textCol}" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="12" font-weight="600">• ${esc(ln)}</text>`
      ).join("");
      inner = `
        <rect x="${f(-w / 2 - 6)}" y="${f(-h / 2 - 6)}" width="${f(w + 12)}" height="${f(h + 12)}" rx="8" fill="${frameCol}" stroke="${ink}" stroke-width="3.0" />
        <rect x="${f(-w / 2)}" y="${f(-h / 2)}" width="${f(w)}" height="${f(h)}" rx="4" fill="${boardBg}" stroke="${ink}" stroke-width="2.2" />
        <text x="0" y="${f(-h / 2 + 22)}" text-anchor="middle" fill="${isChalk ? "#F5D076" : accent}" font-family="'Noto Serif Ethiopic', Georgia, serif" font-size="14" font-weight="700">${esc(cnt.title || "NOTE")}</text>
        <line x1="${f(-w / 2 + 14)}" y1="${f(-h / 2 + 30)}" x2="${f(w / 2 - 14)}" y2="${f(-h / 2 + 30)}" stroke="${textCol}" stroke-width="1.5" opacity="0.45" />
        ${linesSvg}
        ${miniIcon}
      `;
    } else if (bp.id === "portal") {
      const open = clamp(cnt.portalOpen ?? 0.18, 0, 1);
      const doorSlide = open * 74;
      const doorOp = clamp(1 - open * 0.88, 0, 1);
      const glassOp = clamp(0.46 - open * 0.42, 0.02, 0.5);
      const pBg = cnt.bgColor && cnt.bgColor !== "#FFFDF8" ? cnt.bgColor : "#0C2238";
      const pAcc = cnt.accentColor || "#5CE1E6";
      const textCol = cnt.textColor || "#EDF7FF";
      const titleLines = wrapLines(cnt.title || "SCHOOL", 142, "800 13px Inter, 'Noto Sans Ethiopic', sans-serif", 2);
      const subText = cnt.subtitle ? esc(cnt.subtitle) : "";
      const pLines = Array.isArray(cnt.lines) ? cnt.lines.slice(0, 3) : [];
      const iconHtml = cnt.iconType && cnt.iconType !== "none"
        ? `<g transform="translate(0, 2) scale(0.76)">${renderIconShape(cnt.iconType, normCycle, wPhase, pAcc, textCol, cnt.color || "")}</g>`
        : "";
      const titleSvg = titleLines.map((ln, i) =>
        `<text x="0" y="${f(-122 + i * 16)}" text-anchor="middle" fill="${pAcc}" font-family="Inter, 'Noto Sans Ethiopic', sans-serif" font-size="13" font-weight="800" letter-spacing="0.9">${esc(ln)}</text>`
      ).join("");
      const linesSvg = pLines.map((ln, i) =>
        `<text x="0" y="${f(58 + i * 16)}" text-anchor="middle" fill="${textCol}" font-family="Inter, 'Noto Sans Ethiopic', sans-serif" font-size="10.5" font-weight="600" opacity="0.9">${esc(ln)}</text>`
      ).join("");

      const portalClipId = `portalClip_${uid}`;
      inner = `
        <clipPath id="${portalClipId}">
          <rect x="-68" y="-82" width="136" height="194" rx="10" />
        </clipPath>
        <!-- Outer Holographic Frame Aura (No Gravestone Base) -->
        <rect x="-82" y="-140" width="164" height="270" rx="18" fill="${pBg}" fill-opacity="${f(glassOp * 0.35)}" stroke="${pAcc}" stroke-opacity="0.28" stroke-width="6" />
        <rect x="-76" y="-134" width="152" height="258" rx="14" fill="${pBg}" fill-opacity="${f(glassOp)}" stroke="${pAcc}" stroke-width="2.6" />
        <!-- Sleek Side Frame Rails & Corner Brackets -->
        <path d="M -76 -92 L -76 -120 Q -76 -134 -62 -134 L -40 -134 M 40 -134 L 62 -134 Q 76 -134 76 -120 L 76 -92 M -76 88 L -76 110 Q -76 124 -62 124 L -32 124 M 32 124 L 62 124 Q 76 124 76 110 L 76 88" fill="none" stroke="${textCol}" stroke-width="2.2" stroke-linecap="round" opacity="0.7" />
        <!-- Floating Top Header Pill -->
        <rect x="-68" y="-146" width="136" height="52" rx="11" fill="${pBg}" fill-opacity="0.92" stroke="${pAcc}" stroke-width="2" />
        ${titleSvg}
        ${subText ? `<text x="0" y="-102" text-anchor="middle" fill="${textCol}" font-family="Inter, 'Noto Sans Ethiopic', sans-serif" font-size="10" font-weight="600" opacity="0.82">${subText}</text>` : ""}
        <!-- Openable Center Portal Aperture (Center at y = +15) -->
        <rect x="-68" y="-82" width="136" height="194" rx="10" fill="${pAcc}" fill-opacity="${f(0.06 + open * 0.1)}" stroke="${pAcc}" stroke-width="1.6" stroke-opacity="0.55" />
        <!-- Sliding Double Glass Doors Driven by portalOpen -->
        <g clip-path="url(#${portalClipId})" opacity="${f(doorOp)}">
          <g transform="translate(${f(-doorSlide)}, 0)">
            <rect x="-68" y="-82" width="68" height="194" fill="${pBg}" fill-opacity="0.84" stroke="${pAcc}" stroke-width="1.8" />
            <line x1="-10" y1="-72" x2="-10" y2="102" stroke="${pAcc}" stroke-width="2.4" stroke-linecap="round" opacity="0.8" />
            <path d="M -56 -40 L -18 -70 M -56 12 L -18 -18" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" opacity="0.16" />
          </g>
          <g transform="translate(${f(doorSlide)}, 0)">
            <rect x="0" y="-82" width="68" height="194" fill="${pBg}" fill-opacity="0.84" stroke="${pAcc}" stroke-width="1.8" />
            <line x1="10" y1="-72" x2="10" y2="102" stroke="${pAcc}" stroke-width="2.4" stroke-linecap="round" opacity="0.8" />
            <path d="M 18 -10 L 56 -40 M 18 42 L 56 12" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" opacity="0.16" />
          </g>
          <!-- Center Emblem & Info Lines (Fade & Clear Out as Doors Open) -->
          <g opacity="${f(clamp(1 - open * 1.4, 0, 1))}">
            ${iconHtml}
            ${linesSvg}
          </g>
        </g>
        <!-- Bottom Luminous Threshold Strip -->
        <rect x="-54" y="119" width="108" height="4.5" rx="2.2" fill="${pAcc}" opacity="0.85" />
      `;
    } else if (bp.id === "icon") {
      inner = renderIconShape(cnt.iconType || "lightbulb", normCycle, wPhase, accent, ink, cnt.color || "");
    } else if (bp.id === "arrow") {
      const dir = cnt.arrowDir || "right";
      const rot = dir === "left" ? 180 : (dir === "up" ? -90 : (dir === "down" ? 90 : 0));
      let arrowShape = "";
      if (dir === "curved") {
        arrowShape = `<path d="M -40 16 Q -10 -24 34 -4 M 18 -14 L 38 -3 L 22 12" fill="none" stroke="${accent}" stroke-width="7" stroke-linecap="round" stroke-linejoin="round" /><path d="M -40 16 Q -10 -24 34 -4 M 18 -14 L 38 -3 L 22 12" fill="none" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" />`;
      } else if (dir === "loop") {
        const r = 26;
        arrowShape = `
          <path d="M 0 ${f(-r)} A ${r} ${r} 0 1 1 ${f(-r)} 0 M ${f(-r - 7)} -8 L ${f(-r)} 2 L ${f(-r + 7)} -8" fill="none" stroke="${accent}" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round" />
          <path d="M 0 ${f(-r)} A ${r} ${r} 0 1 1 ${f(-r)} 0 M ${f(-r - 7)} -8 L ${f(-r)} 2 L ${f(-r + 7)} -8" fill="none" stroke="${ink}" stroke-width="2.0" stroke-linecap="round" stroke-linejoin="round" />
        `;
      } else {
        arrowShape = `<g transform="rotate(${rot})"><path d="M -38 -6 L 14 -6 L 14 -16 L 40 0 L 14 16 L 14 6 L -38 6 Z" fill="${accent}" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" /></g>`;
      }
      const labelHtml = cnt.text ? `<text x="0" y="-26" text-anchor="middle" fill="${ink}" stroke="#FCF7EE" stroke-width="3" paint-order="stroke" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="12" font-weight="700">${esc(cnt.text)}</text>` : "";
      inner = arrowShape + labelHtml;
    } else if (bp.id === "formula") {
      const txt = cnt.text || "Input → [ ? ] → Output";
      const w = clamp(txt.length * 9 + 36, 150, 290);
      inner = `
        <rect x="${f(-w / 2)}" y="-24" width="${f(w)}" height="48" rx="10" fill="${bg}" stroke="${ink}" stroke-width="2.8" />
        <text x="0" y="5" text-anchor="middle" fill="${ink}" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="14" font-weight="700">${esc(txt)}</text>
      `;
    } else if (bp.id === "meter") {
      const val = clamp(cnt.value ?? 0.7, 0, 1);
      const fillW = 152 * val;
      inner = `
        <rect x="-86" y="-28" width="172" height="56" rx="10" fill="${bg}" stroke="${ink}" stroke-width="2.6" />
        <text x="-76" y="-8" fill="${ink}" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="11" font-weight="700">${esc(cnt.label || "LEVEL")}</text>
        <rect x="-76" y="0" width="152" height="16" rx="8" fill="#DCD6CA" stroke="${ink}" stroke-width="2" />
        <rect x="-76" y="0" width="${f(fillW)}" height="16" rx="8" fill="${accent}" />
      `;
    } else if (bp.id === "kitbash") {
      const parts = Array.isArray(cnt.parts) ? cnt.parts.slice(0, 28) : [];
      inner = parts.map((pt) => {
        const shape = pt.shape || "circle";
        let px = Number(pt.x) || 0, py = Number(pt.y) || 0;
        if (pt.orbitR) {
          const rad = wPhase * (pt.orbitSpeed ?? 1) + (pt.phase || 0);
          px = Math.cos(rad) * pt.orbitR;
          py = Math.sin(rad) * pt.orbitR * 0.55;
        }
        const pScale = pt.pulse ? (1 + Math.sin(wPhase * 2) * pt.pulse) : 1;
        const pRot = (Number(pt.rot) || 0) + (pt.spin ? normCycle * 360 * pt.spin : 0);
        const fill = pt.color || accent;
        const stroke = pt.stroke || ink;
        let geo = "";
        if (shape === "circle") geo = `<circle cx="0" cy="0" r="${f(clamp(pt.r || 16, 2, 120))}" fill="${fill}" stroke="${stroke}" stroke-width="2.5" />`;
        else if (shape === "ring") geo = `<ellipse cx="0" cy="0" rx="${f(clamp(pt.r || 48, 4, 160))}" ry="${f(clamp((pt.r || 48) * 0.55, 4, 160))}" fill="none" stroke="${stroke}" stroke-width="2.0" stroke-dasharray="5 4" />`;
        else if (shape === "box" || shape === "pill") {
          const w = clamp(pt.w || 48, 4, 240), h = clamp(pt.h || 32, 4, 240);
          geo = `<rect x="${f(-w / 2)}" y="${f(-h / 2)}" width="${f(w)}" height="${f(h)}" rx="${f(shape === "pill" ? h * 0.5 : 4)}" fill="${fill}" stroke="${stroke}" stroke-width="2.5" />`;
        } else if (shape === "triangle") {
          const r = clamp(pt.r || 22, 4, 120);
          geo = `<polygon points="0,${f(-r)} ${f(r * 0.9)},${f(r * 0.7)} ${f(-r * 0.9)},${f(r * 0.7)}" fill="${fill}" stroke="${stroke}" stroke-width="2.5" stroke-linejoin="round" />`;
        } else if (shape === "star") {
          geo = `<polygon points="0,-16 4,-5 16,-5 6,3 10,14 0,7 -10,14 -6,3 -16,-5 -4,-5" fill="${fill}" stroke="${stroke}" stroke-width="2.2" stroke-linejoin="round" />`;
        } else if (shape === "line") {
          geo = `<line x1="0" y1="0" x2="${f(pt.x2 || 40)}" y2="${f(pt.y2 || 0)}" stroke="${stroke}" stroke-width="3.2" stroke-linecap="round" />`;
        } else if (shape === "path" && pt.d) {
          geo = `<path d="${esc(pt.d)}" fill="${fill}" stroke="${stroke}" stroke-width="2.4" stroke-linejoin="round" stroke-linecap="round" />`;
        }
        const lbl = pt.label ? `<text x="0" y="4" text-anchor="middle" fill="${pt.textColor || ink}" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="${pt.fontSize || 11}" font-weight="700">${esc(pt.label)}</text>` : "";
        return `<g transform="translate(${f(px)}, ${f(py)}) rotate(${f(pRot)}) scale(${f(pScale)})">${geo}${lbl}</g>`;
      }).join("");
    }

    return `
      <g class="actor-explainer" transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s)})" filter="url(#inkBleed)">
        ${inner}
      </g>
    `;
  }

  function renderOverlay(solved) {
    return `<circle class="ik-handle" data-handle="root" cx="${f(solved.rootPos.x)}" cy="${f(solved.rootPos.y)}" r="8" fill="#f3c15a" stroke="#181715" stroke-width="2" />`;
  }

  function getCycleSpec(cfg) {
    const mode = cfg.animation?.mode || "float";
    const spd = cfg.animation?.speed || 1;
    const cycleDur = (2 * Math.PI) / (2.2 * spd);
    const totalFrames = Math.round(clamp(cycleDur * 18, 14, 42));
    const delayCs = Math.max(3, Math.round((cycleDur / totalFrames) * 100));
    return { mode, cycleDur, totalFrames, delayCs };
  }

  const SLIDER_GROUPS = [
    {
      title: "Explainer Graphic & Content",
      selects: [
        { path: "blueprint", label: "Graphic Type", options: Object.keys(EXPLAINERS) },
        { path: "content.iconType", label: "Icon", options: ICON_TYPES },
        { path: "content.bubbleStyle", label: "Bubble Style", options: ["speech", "thought", "shout"] },
        { path: "content.tailDir", label: "Tail Side", options: ["left", "right", "none"] },
        { path: "content.boardStyle", label: "Board Style", options: ["chalkboard", "card"] },
        { path: "content.arrowDir", label: "Arrow Dir", options: ["right", "left", "up", "down", "curved"] },
        { path: "animation.mode", label: "Anim Mode", options: ["float", "pulse", "spin", "pop", "none"] }
      ],
      texts: [
        { path: "content.text", label: "Text / Label" },
        { path: "content.title", label: "Board Title" }
      ],
      items: [
        { path: "root.x", label: "Root X", min: 20, max: 370, step: 1 },
        { path: "root.y", label: "Root Y", min: 40, max: 460, step: 1 },
        { path: "root.scale", label: "Scale", min: 0.4, max: 1.6, step: 0.02 },
        { path: "root.rotation", label: "Rotation", min: -45, max: 45, step: 1 },
        { path: "content.value", label: "Meter Value", min: 0, max: 1, step: 0.02 },
        { path: "scene.camera.zoom", label: "Camera Zoom", min: 0.45, max: 1.8, step: 0.02 }
      ]
    }
  ];

  C.registerFamily("explainer", {
    label: "Explainer & Abstract",
    blueprintKey: "blueprint",
    defaultBlueprint: "bubble",
    defaultPreset: "float",
    defaultState: BASE_STATE,
    blueprints: EXPLAINERS,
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

  C.registerScenePreset("scienceLesson", {
    name: "Scene: Science Lesson",
    state: {
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.88 } },
      objects: [
        { id: "chalkboard", family: "explainer", blueprint: "board", preset: "static", root: { x: 252, y: 222, scale: 0.96 }, content: { boardStyle: "chalkboard", title: "GRAVITY 101", lines: ["Mass attracts mass", "Earth pulls us down", "Moon orbits Earth"], iconType: "atom" }, z: 1 },
        { id: "teacher_artist", family: "character", character: "artist", preset: "thinking", root: { x: 96, y: 312, scale: 0.84 }, legL: { fadeBottom: false }, legR: { fadeBottom: false }, z: 2 },
        { id: "question_bubble", family: "explainer", blueprint: "bubble", preset: "float", root: { x: 146, y: 98, scale: 0.88 }, content: { bubbleStyle: "speech", tailDir: "left", text: "Why don't we float into space?" }, z: 3 }
      ]
    }
  });

  C.registerScenePreset("eurekaMoment", {
    name: "Scene: Eureka Moment",
    state: {
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 264, zoom: 0.88 } },
      objects: [
        { id: "growth_board", family: "explainer", blueprint: "board", preset: "static", root: { x: 264, y: 245, scale: 0.92 }, content: { boardStyle: "card", title: "COMPOUNDING", lines: ["Start small today", "Stack tiny habits", "Watch it explode!"], iconType: "chart" }, z: 1 },
        { id: "det_idea", family: "character", character: "detective", preset: "waving", root: { x: 102, y: 312, scale: 0.82 }, z: 2 },
        { id: "idea_bulb", family: "explainer", blueprint: "icon", preset: "pulse", root: { x: 106, y: 112, scale: 0.78 }, content: { iconType: "lightbulb" }, z: 3 },
        { id: "idea_arrow", family: "explainer", blueprint: "arrow", preset: "pop", root: { x: 170, y: 170, scale: 0.75 }, content: { arrowDir: "curved", text: "LOOK!" }, z: 4 }
      ]
    }
  });

  C.registerScenePreset("kitbashSolar", {
    name: "Scene: LEGO Solar System",
    state: {
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.88 } },
      objects: [
        {
          id: "solar_diagram", family: "explainer", blueprint: "kitbash", preset: "spin",
          root: { x: 224, y: 205, scale: 1.05 },
          content: {
            parts: [
              { shape: "circle", x: 0, y: 0, r: 30, color: "#F7C85C", label: "SUN", pulse: 0.05 },
              { shape: "ring", x: 0, y: 0, r: 72, stroke: "#6BB5CA" },
              { shape: "ring", x: 0, y: 0, r: 112, stroke: "#E09248" },
              { shape: "circle", r: 13, color: "#6BB5CA", orbitR: 72, orbitSpeed: 1, label: "E" },
              { shape: "circle", r: 10, color: "#D96B52", orbitR: 112, orbitSpeed: 2 }
            ]
          },
          z: 1
        },
        { id: "bot_host", family: "character", character: "bot", preset: "idle", root: { x: 76, y: 318, scale: 0.80 }, z: 2 }
      ]
    }
  });
  C.registerScenePreset("holdAndGrabBridge", {
    name: "Scene: Hold & Grab Bridge",
    state: {
      mood: "warm_dorm",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 274, zoom: 0.88 } },
      objects: [
        {
          id: "hero_holder", family: "character", character: "artist", preset: "waving",
          armL: { grab: { target: "park_pup", slot: "head", handPose: "open" }, flipElbow: true },
          armR: { shoulderAngle: -24, elbowAngle: -48, handPose: "fist", zOrder: "front" },
          legL: { fadeBottom: false }, legR: { fadeBottom: false },
          root: { x: 126, y: 316, scale: 0.86 },
          z: 2
        },
        {
          id: "held_torch", family: "explainer", blueprint: "icon", preset: "pulse",
          attachTo: "hero_holder", attachSlot: "handR",
          grip: { x: 0, y: 24, angle: 90 },
          root: { scale: 0.62 },
          content: { iconType: "lightbulb" },
          z: 3
        },
        {
          id: "park_pup", family: "animal", blueprint: "dog", preset: "sitting",
          root: { x: 268, y: 405, scale: 0.88 },
          body: { facing: "left" },
          z: 1
        }
      ]
    }
  });
  C.registerScenePreset("handshakeDemo", {
    name: "Scene: Realistic Handshake",
    state: {
      mood: "warm_dorm",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 274, zoom: 0.90 } },
      objects: [
        { id: "cafe_bg", family: "prop", blueprint: "cafe", preset: "calm", root: { x: 76, y: 444, scale: 0.80 }, z: 0 },
        {
          id: "partner_left", family: "character", character: "student", preset: "idle",
          interaction: { type: "handshake", partner: "partner_right" },
          root: { x: 102, y: 314, scale: 0.86 }, z: 2
        },
        {
          id: "partner_right", family: "character", character: "detective", preset: "idle",
          root: { x: 286, y: 312, scale: 0.86 }, z: 3
        }
      ]
    }
  });

  C.registerScenePreset("hugDemo", {
    name: "Scene: Warm Hug",
    state: {
      mood: "sunrise",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 276, zoom: 0.92 } },
      objects: [
        {
          id: "hug_left", family: "character", character: "student", preset: "idle",
          interaction: { type: "hug", partner: "hug_right" },
          root: { x: 152, y: 314, scale: 0.86 }, z: 2
        },
        {
          id: "hug_right", family: "character", character: "artist", preset: "idle",
          root: { x: 238, y: 314, scale: 0.86 }, z: 3
        }
      ]
    }
  });

  C.registerScenePreset("debateDemo", {
    name: "Scene: Heated Debate",
    state: {
      mood: "paper",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 274, zoom: 0.90 } },
      objects: [
        {
          id: "debater_a", family: "character", character: "professor", preset: "idle",
          interaction: { type: "argue", partner: "debater_b" },
          root: { x: 112, y: 314, scale: 0.85 }, z: 2
        },
        {
          id: "debater_b", family: "character", character: "student", preset: "idle",
          root: { x: 278, y: 314, scale: 0.85 }, z: 3
        }
      ]
    }
  });

  C.registerScenePreset("nagDemo", {
    name: "Scene: Endless Nagging",
    state: {
      mood: "warm_dorm",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 274, zoom: 0.90 } },
      objects: [
        {
          id: "nagger", family: "character", character: "artist", preset: "idle",
          interaction: { type: "nag", partner: "victim" },
          root: { x: 118, y: 314, scale: 0.85 }, z: 2
        },
        {
          id: "victim", family: "character", character: "student", preset: "idle",
          root: { x: 272, y: 314, scale: 0.85 }, z: 3
        }
      ]
    }
  });

  C.registerScenePreset("fightDemo", {
    name: "Scene: Staged Action Fight",
    state: {
      mood: "tension",
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 274, zoom: 0.90 } },
      objects: [
        {
          id: "fighter_a", family: "character", character: "student", preset: "boxing",
          interaction: { type: "punch", partner: "fighter_b" },
          root: { x: 122, y: 314, scale: 0.86 }, z: 2
        },
        {
          id: "fighter_b", family: "character", character: "detective", preset: "boxing",
          root: { x: 266, y: 312, scale: 0.86 }, z: 3
        }
      ]
    }
  });
})();