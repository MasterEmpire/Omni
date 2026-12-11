(() => {
  "use strict";

  const C = window.AnimeCore;
  const { DEG, clamp, f, deepClone, deepMerge } = C;

  const esc = (str) => String(str ?? "")
    .replace(/&/g, "\x26amp;")
    .replace(/</g, "\x26lt;")
    .replace(/>/g, "\x26gt;")
    .replace(/"/g, "\x26quot;");

  function wrapLines(text, maxChars = 20, maxLines = 4) {
    const words = String(text ?? "").trim().split(/\s+/).filter(Boolean);
    if (words.length === 0) return [""];
    const lines = [];
    let cur = "";
    for (const w of words) {
      if ((cur + " " + w).trim().length <= maxChars) {
        cur = (cur + " " + w).trim();
      } else {
        if (cur) lines.push(cur);
        cur = w;
        if (lines.length >= maxLines - 1) break;
      }
    }
    if (cur && lines.length < maxLines) lines.push(cur);
    return lines;
  }

  // =========================================================================
  // 1. EXPLAINER & ABSTRACT BLUEPRINTS
  // =========================================================================
  const EXPLAINERS = {
    bubble: {
      id: "bubble",
      name: "Speech / Thought Bubble"
    },
    board: {
      id: "board",
      name: "Chalkboard / Info Card"
    },
    icon: {
      id: "icon",
      name: "Animated Concept Icon"
    },
    arrow: {
      id: "arrow",
      name: "Callout Arrow"
    },
    kitbash: {
      id: "kitbash",
      name: "Safe LEGO Diagram"
    }
  };

  const BASE_STATE = {
    family: "explainer",
    blueprint: "bubble",
    root: { x: 195, y: 230, rotation: 0, scale: 1.0 },
    content: {
      text: "Wait... how does gravity actually work?",
      title: "KEY IDEA",
      lines: ["Mass pulls mass", "No magic strings!", "Always downward"],
      bubbleStyle: "speech",
      tailDir: "left",
      boardStyle: "chalkboard",
      iconType: "lightbulb",
      arrowDir: "right",
      accentColor: "#E09248",
      bgColor: "#FFFDF8",
      parts: [
        { shape: "circle", x: 0, y: 0, r: 28, color: "#F7C85C", label: "SUN", pulse: 0.06 },
        { shape: "ring", x: 0, y: 0, r: 64, stroke: "#6BB5CA" },
        { shape: "circle", x: 64, y: 0, r: 14, color: "#6BB5CA", orbitR: 64, orbitSpeed: 1 }
      ]
    },
    animation: {
      mode: "float", speed: 1.0, intensity: 1.0, transitionMs: 360
    },
    scene: {
      showGroundLine: false, groundY: 444, motionLines: "none",
      camera: { x: 195, y: 250, zoom: 1.0 }
    }
  };

  const PRESETS = {
    float: deepClone(BASE_STATE),
    pulse: deepMerge(BASE_STATE, {
      animation: { mode: "pulse", speed: 1.0, intensity: 1.0, transitionMs: 320 }
    }),
    spin: deepMerge(BASE_STATE, {
      blueprint: "icon",
      content: { iconType: "gear" },
      animation: { mode: "spin", speed: 1.0, intensity: 1.0, transitionMs: 360 }
    }),
    pop: deepMerge(BASE_STATE, {
      animation: { mode: "pop", speed: 1.0, intensity: 1.0, transitionMs: 280 }
    }),
    static: deepMerge(BASE_STATE, {
      animation: { mode: "none", speed: 1.0, intensity: 0, transitionMs: 260 }
    })
  };

  function resolveBlueprint(state) {
    const id = state.blueprint && EXPLAINERS[state.blueprint] ? state.blueprint : "bubble";
    return deepClone(EXPLAINERS[id]);
  }

  // =========================================================================
  // 2. SEAMLESS PROCEDURAL ANIMATION (PERIOD = 2*PI / 2.2)
  // =========================================================================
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
    s._spinDeg = (w / (2 * Math.PI)) * 360;

    if (mode === "float") {
      s._offsetY = Math.sin(w) * 6 * amp;
    } else if (mode === "pulse") {
      s._scalePulse = 1 + Math.sin(w * 2) * 0.07 * amp;
      s._offsetY = Math.sin(w) * 3 * amp;
    } else if (mode === "pop") {
      s._scalePulse = 1 + Math.abs(Math.sin(w)) * 0.12 * amp;
      s._offsetY = -Math.abs(Math.sin(w)) * 8 * amp;
    } else if (mode === "spin") {
      s._offsetY = Math.sin(w) * 2.5 * amp;
    }

    return s;
  }

  function solve(state) {
    return {
      rootPos: { x: state.root.x, y: state.root.y + (state._offsetY || 0) },
      scale: (state.root.scale ?? 1) * (state._scalePulse || 1),
      rotation: state.root.rotation || 0
    };
  }

  // =========================================================================
  // 3. MINI & HERO ICON RENDERER
  // =========================================================================
  function renderIconShape(iconType, normCycle, wPhase, accent, ink) {
    const spinDeg = normCycle * 360;
    if (iconType === "lightbulb") {
      const glow = 0.55 + Math.sin(wPhase * 2) * 0.35;
      return `
        <circle cx="0" cy="-10" r="${f(34 + glow * 12)}" fill="#FFE885" opacity="${f(glow * 0.65)}" filter="url(#softWash)" />
        <path d="M -20 -16 C -20 -34, 20 -34, 20 -16 C 20 -4, 12 4, 10 14 L -10 14 C -12 4, -20 -4, -20 -16 Z"
              fill="#FFF1A6" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />
        <path d="M -6 10 L -6 -4 L 0 -10 L 6 -4 L 6 10" fill="none" stroke="#D48933" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
        <rect x="-9" y="14" width="18" height="12" rx="3" fill="#9E9A94" stroke="${ink}" stroke-width="2.4" />
        <path d="M -32 -22 L -42 -28 M 32 -22 L 42 -28 M 0 -42 L 0 -54 M -34 2 L -44 4 M 34 2 L 44 4"
              stroke="${accent}" stroke-width="2.8" stroke-linecap="round" opacity="${f(0.45 + glow * 0.55)}" />
      `;
    }
    if (iconType === "gear") {
      const drawGear = (cx, cy, r, teeth, rot, color) => {
        let teethHtml = "";
        for (let i = 0; i < teeth; i++) {
          const a = (i / teeth) * 360;
          teethHtml += `<rect x="-4.5" y="${f(-r - 6)}" width="9" height="10" rx="2" fill="${color}" stroke="${ink}" stroke-width="2.1" transform="rotate(${f(a)})" />`;
        }
        return `
          <g transform="translate(${f(cx)}, ${f(cy)}) rotate(${f(rot)})">
            ${teethHtml}
            <circle cx="0" cy="0" r="${f(r)}" fill="${color}" stroke="${ink}" stroke-width="2.6" />
            <circle cx="0" cy="0" r="${f(r * 0.36)}" fill="#FCF7EE" stroke="${ink}" stroke-width="2.3" />
          </g>
        `;
      };
      return drawGear(-14, -4, 22, 12, spinDeg, "#9EB4C0") + drawGear(24, 16, 13, 6, -spinDeg * 2, accent);
    }
    if (iconType === "clock") {
      return `
        <circle cx="0" cy="0" r="34" fill="#FCF7EE" stroke="${ink}" stroke-width="3.2" />
        <circle cx="0" cy="0" r="28" fill="none" stroke="#C9BFA9" stroke-width="1.5" />
        <line x1="0" y1="0" x2="0" y2="-21" stroke="${ink}" stroke-width="2.8" stroke-linecap="round" transform="rotate(${f(spinDeg)})" />
        <line x1="0" y1="0" x2="14" y2="0" stroke="${accent}" stroke-width="3.2" stroke-linecap="round" transform="rotate(${f(spinDeg * 0.25)})" />
        <circle cx="0" cy="0" r="3.5" fill="${ink}" />
      `;
    }
    if (iconType === "atom") {
      const ePos = (tilt, offset) => {
        const rad = (normCycle * 360 + offset) * DEG;
        const px = Math.cos(rad) * 38;
        const py = Math.sin(rad) * 14;
        const tr = tilt * DEG;
        return {
          x: px * Math.cos(tr) - py * Math.sin(tr),
          y: px * Math.sin(tr) + py * Math.cos(tr)
        };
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
    if (iconType === "earth") {
      const mx = Math.cos(wPhase) * 46;
      const my = Math.sin(wPhase) * 16;
      return `
        <circle cx="0" cy="0" r="28" fill="#6BB5CA" stroke="${ink}" stroke-width="2.8" />
        <path d="M -14 -12 C -6 -16, 4 -8, 2 2 C -4 8, -16 4, -14 -12 Z M 8 -4 C 16 -8, 22 4, 16 14 C 10 16, 4 6, 8 -4 Z"
              fill="#77B86C" stroke="${ink}" stroke-width="1.8" stroke-linejoin="round" />
        <circle cx="${f(mx)}" cy="${f(my)}" r="7.5" fill="#E3DDD0" stroke="${ink}" stroke-width="2.1" />
      `;
    }
    if (iconType === "chart") {
      const b1 = 16 + Math.sin(wPhase) * 3;
      const b2 = 28 + Math.sin(wPhase + 0.6) * 4;
      const b3 = 42 + Math.sin(wPhase + 1.2) * 5;
      const b4 = 56 + Math.sin(wPhase + 1.8) * 6;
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
    // Default: question mark
    return `
      <circle cx="0" cy="0" r="30" fill="#F2C864" stroke="${ink}" stroke-width="2.9" />
      <text x="0" y="13" text-anchor="middle" fill="${ink}" font-family="Georgia, serif" font-size="38" font-weight="700">?</text>
    `;
  }

  // =========================================================================
  // 4. RENDERER
  // =========================================================================
  function render(state, solved, bp) {
    const s = solved.scale;
    const cnt = state.content || {};
    const ink = "#24211F";
    const accent = cnt.accentColor || "#E09248";
    const bg = cnt.bgColor || "#FFFDF8";
    const normCycle = state._normCycle || 0;
    const wPhase = state._animPhase || 0;
    let inner = "";

    if (bp.id === "bubble") {
      const lines = wrapLines(cnt.text || "Idea!", 20, 4);
      const maxLen = Math.max(...lines.map(l => l.length), 6);
      const w = clamp(maxLen * 8.4 + 34, 108, 224);
      const h = lines.length * 18 + 26;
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
          shapeSvg += `
            <circle cx="${f(tx)}" cy="${f(hh + 10)}" r="6" fill="${bg}" stroke="${ink}" stroke-width="2.3" />
            <circle cx="${f(tx + dx)}" cy="${f(hh + 23)}" r="3.8" fill="${bg}" stroke="${ink}" stroke-width="2.1" />
          `;
        }
      } else {
        let tailPath = "";
        if (tDir === "left") {
          tailPath = `M ${f(-hw * 0.42)} ${f(hh)} L ${f(-hw * 0.58)} ${f(hh + 18)} L ${f(-hw * 0.16)} ${f(hh)}`;
        } else if (tDir === "right") {
          tailPath = `M ${f(hw * 0.16)} ${f(hh)} L ${f(hw * 0.58)} ${f(hh + 18)} L ${f(hw * 0.42)} ${f(hh)}`;
        }
        shapeSvg = `
          <rect x="${f(-hw)}" y="${f(-hh)}" width="${f(w)}" height="${f(h)}" rx="14" fill="${bg}" stroke="${ink}" stroke-width="2.8" />
          ${tailPath ? `<path d="${tailPath}" fill="${bg}" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" /><line x1="${f(tDir === "right" ? hw * 0.18 : -hw * 0.40)}" y1="${f(hh)}" x2="${f(tDir === "right" ? hw * 0.40 : -hw * 0.18)}" y2="${f(hh)}" stroke="${bg}" stroke-width="4" />` : ""}
        `;
      }

      const startY = -((lines.length - 1) * 18) * 0.5 + 4;
      const textSvg = lines.map((ln, idx) =>
        `<text x="0" y="${f(startY + idx * 18)}" text-anchor="middle" fill="${ink}" font-family="Inter, sans-serif" font-size="13" font-weight="700">${esc(ln)}</text>`
      ).join("");
      inner = shapeSvg + textSvg;
    } else if (bp.id === "board") {
      const isChalk = (cnt.boardStyle || "chalkboard") === "chalkboard";
      const boardBg = isChalk ? "#2A3631" : bg;
      const textCol = isChalk ? "#F4EFE4" : ink;
      const frameCol = isChalk ? "#966D48" : accent;
      const lines = Array.isArray(cnt.lines) ? cnt.lines.slice(0, 4) : wrapLines(cnt.text || "", 22, 4);
      const w = 196, h = 132;
      const miniIcon = cnt.iconType && cnt.iconType !== "none"
        ? `<g transform="translate(64, 22) scale(0.42)">${renderIconShape(cnt.iconType, normCycle, wPhase, accent, isChalk ? "#F4EFE4" : ink)}</g>`
        : "";

      const linesSvg = lines.map((ln, i) =>
        `<text x="-80" y="${f(-10 + i * 21)}" fill="${textCol}" font-family="Inter, sans-serif" font-size="12" font-weight="600">• ${esc(ln)}</text>`
      ).join("");

      inner = `
        <rect x="${f(-w / 2 - 6)}" y="${f(-h / 2 - 6)}" width="${f(w + 12)}" height="${f(h + 12)}" rx="8" fill="${frameCol}" stroke="${ink}" stroke-width="3.0" />
        <rect x="${f(-w / 2)}" y="${f(-h / 2)}" width="${f(w)}" height="${f(h)}" rx="4" fill="${boardBg}" stroke="${ink}" stroke-width="2.2" />
        <text x="0" y="${f(-h / 2 + 22)}" text-anchor="middle" fill="${isChalk ? "#F5D076" : accent}" font-family="Georgia, serif" font-size="14" font-weight="700" letter-spacing="1">${esc(cnt.title || "NOTE")}</text>
        <line x1="${f(-w / 2 + 14)}" y1="${f(-h / 2 + 30)}" x2="${f(w / 2 - 14)}" y2="${f(-h / 2 + 30)}" stroke="${textCol}" stroke-width="1.5" opacity="0.45" />
        ${linesSvg}
        ${miniIcon}
      `;
    } else if (bp.id === "icon") {
      inner = renderIconShape(cnt.iconType || "lightbulb", normCycle, wPhase, accent, ink);
    } else if (bp.id === "arrow") {
      const dir = cnt.arrowDir || "right";
      let rot = 0;
      if (dir === "left") rot = 180;
      else if (dir === "up") rot = -90;
      else if (dir === "down") rot = 90;

      const arrowShape = dir === "curved"
        ? `<path d="M -40 16 Q -10 -24 34 -4 M 18 -14 L 38 -3 L 22 12" fill="none" stroke="${accent}" stroke-width="7" stroke-linecap="round" stroke-linejoin="round" />
           <path d="M -40 16 Q -10 -24 34 -4 M 18 -14 L 38 -3 L 22 12" fill="none" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" />`
        : `<g transform="rotate(${rot})">
             <path d="M -38 -6 L 14 -6 L 14 -16 L 40 0 L 14 16 L 14 6 L -38 6 Z" fill="${accent}" stroke="${ink}" stroke-width="2.8" stroke-linejoin="round" />
           </g>`;
      const labelHtml = cnt.text ? `<text x="0" y="-26" text-anchor="middle" fill="${ink}" font-family="Inter, sans-serif" font-size="12" font-weight="700">${esc(cnt.text)}</text>` : "";
      inner = arrowShape + labelHtml;
    } else if (bp.id === "kitbash") {
      const parts = Array.isArray(cnt.parts) ? cnt.parts.slice(0, 24) : [];
      inner = parts.map((pt) => {
        const shape = pt.shape || "circle";
        let px = Number(pt.x) || 0;
        let py = Number(pt.y) || 0;
        if (pt.orbitR) {
          const rad = wPhase * (pt.orbitSpeed ?? 1);
          px = Math.cos(rad) * pt.orbitR;
          py = Math.sin(rad) * pt.orbitR * 0.55;
        }
        const pScale = pt.pulse ? (1 + Math.sin(wPhase * 2) * pt.pulse) : 1;
        const pRot = (Number(pt.rot) || 0) + (pt.spin ? normCycle * 360 * pt.spin : 0);
        const fill = pt.color || accent;
        const stroke = pt.stroke || ink;
        let geo = "";
        if (shape === "circle") {
          geo = `<circle cx="0" cy="0" r="${f(clamp(pt.r || 16, 2, 120))}" fill="${fill}" stroke="${stroke}" stroke-width="2.5" />`;
        } else if (shape === "ring") {
          geo = `<ellipse cx="0" cy="0" rx="${f(clamp(pt.r || 48, 4, 160))}" ry="${f(clamp((pt.r || 48) * 0.55, 4, 160))}" fill="none" stroke="${stroke}" stroke-width="2.0" stroke-dasharray="5 4" />`;
        } else if (shape === "box" || shape === "pill") {
          const w = clamp(pt.w || 48, 4, 240), h = clamp(pt.h || 32, 4, 240);
          const rx = shape === "pill" ? h * 0.5 : 4;
          geo = `<rect x="${f(-w / 2)}" y="${f(-h / 2)}" width="${f(w)}" height="${f(h)}" rx="${f(rx)}" fill="${fill}" stroke="${stroke}" stroke-width="2.5" />`;
        } else if (shape === "triangle") {
          const r = clamp(pt.r || 22, 4, 120);
          geo = `<polygon points="0,${f(-r)} ${f(r * 0.9)},${f(r * 0.7)} ${f(-r * 0.9)},${f(r * 0.7)}" fill="${fill}" stroke="${stroke}" stroke-width="2.5" stroke-linejoin="round" />`;
        } else if (shape === "line") {
          geo = `<line x1="0" y1="0" x2="${f(pt.x2 || 40)}" y2="${f(pt.y2 || 0)}" stroke="${stroke}" stroke-width="3.2" stroke-linecap="round" />`;
        }
        const lbl = pt.label ? `<text x="0" y="4" text-anchor="middle" fill="${ink}" font-family="Inter, sans-serif" font-size="11" font-weight="700">${esc(pt.label)}</text>` : "";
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
        { path: "blueprint", label: "Graphic Type", options: ["bubble", "board", "icon", "arrow", "kitbash"] },
        { path: "content.iconType", label: "Icon", options: ["lightbulb", "gear", "clock", "atom", "earth", "chart", "question", "check"] },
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
    solve,
    render,
    renderOverlay,
    getCycleSpec
  });

  // =========================================================================
  // 5. EDUCATIONAL VIDEO SCENES
  // =========================================================================
  C.registerScenePreset("scienceLesson", {
    name: "Scene: Science Lesson",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 266, zoom: 0.88 }
      },
      objects: [
        {
          id: "chalkboard", family: "explainer", blueprint: "board", preset: "static",
          root: { x: 252, y: 222, scale: 0.96 },
          content: {
            boardStyle: "chalkboard",
            title: "GRAVITY 101",
            lines: ["Mass attracts mass", "Earth pulls us down", "Moon orbits Earth"],
            iconType: "atom"
          },
          z: 1
        },
        {
          id: "teacher_artist", family: "character", character: "artist", preset: "thinking",
          root: { x: 96, y: 312, scale: 0.84 },
          legL: { fadeBottom: false },
          legR: { fadeBottom: false },
          z: 2
        },
        {
          id: "question_bubble", family: "explainer", blueprint: "bubble", preset: "float",
          root: { x: 146, y: 98, scale: 0.88 },
          content: {
            bubbleStyle: "speech",
            tailDir: "left",
            text: "Why don't we float into space?"
          },
          z: 3
        }
      ]
    }
  });

  C.registerScenePreset("eurekaMoment", {
    name: "Scene: Eureka Moment",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 264, zoom: 0.88 }
      },
      objects: [
        {
          id: "growth_board", family: "explainer", blueprint: "board", preset: "static",
          root: { x: 264, y: 245, scale: 0.92 },
          content: {
            boardStyle: "card",
            title: "COMPOUNDING",
            lines: ["Start small today", "Stack tiny habits", "Watch it explode!"],
            iconType: "chart"
          },
          z: 1
        },
        {
          id: "det_idea", family: "character", character: "detective", preset: "waving",
          root: { x: 102, y: 312, scale: 0.82 },
          z: 2
        },
        {
          id: "idea_bulb", family: "explainer", blueprint: "icon", preset: "pulse",
          root: { x: 106, y: 112, scale: 0.78 },
          content: { iconType: "lightbulb" },
          z: 3
        },
        {
          id: "idea_arrow", family: "explainer", blueprint: "arrow", preset: "pop",
          root: { x: 170, y: 170, scale: 0.75 },
          content: { arrowDir: "curved", text: "LOOK!" },
          z: 4
        }
      ]
    }
  });

  C.registerScenePreset("kitbashSolar", {
    name: "Scene: LEGO Solar System",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 266, zoom: 0.88 }
      },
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
        {
          id: "bot_host", family: "character", character: "bot", preset: "idle",
          root: { x: 76, y: 318, scale: 0.80 },
          z: 2
        }
      ]
    }
  });
})();