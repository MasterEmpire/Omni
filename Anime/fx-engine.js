(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  const { DEG, clamp, lerp, lerpColor, easeInOutCubic, easeOutCubic, easeInCubic, f } = C;

  const esc = (str) => String(str ?? "")
    .replace(/&/g, "\x26amp;")
    .replace(/</g, "\x26lt;")
    .replace(/>/g, "\x26gt;")
    .replace(/"/g, "\x26quot;");

  // Deterministic pseudo-random helper [0..1]
  function hash01(seed) {
    const x = Math.sin(seed * 127.1 + 311.7) * 43758.5453123;
    return x - Math.floor(x);
  }

  // =========================================================================
  // 1. WORLD MOODS & ATMOSPHERE PALETTES
  // =========================================================================
  const MOODS = {
    paper: {
      bgTop: "#FCF7EE", bgBot: "#F5EDE0", ink: "#24211F",
      accent: "#E09248", ambientType: "paper"
    },
    melancholy: {
      bgTop: "#B7C1CB", bgBot: "#7E8996", ink: "#1F2226",
      accent: "#5D7A96", ambientType: "overcast"
    },
    warm_dorm: {
      bgTop: "#F2DFC4", bgBot: "#DFC3A0", ink: "#24211F",
      accent: "#E09248", ambientType: "windowRays"
    },
    noir: {
      bgTop: "#191C24", bgBot: "#0C0E13", ink: "#C9CFD9",
      accent: "#8FB8DE", ambientType: "noirFog"
    },
    underwater: {
      bgTop: "#D9EAF2", bgMid: "#2A7A91", bgBot: "#07202B", ink: "#1B2A30",
      accent: "#7FE3F5", ambientType: "underwater"
    },
    blueprint: {
      bgTop: "#12293D", bgBot: "#0B1B29", ink: "#A9E4FF",
      accent: "#5CE1E6", ambientType: "grid"
    },
    sunrise: {
      bgTop: "#FFE8BE", bgBot: "#F7B97E", ink: "#24211F",
      accent: "#F5A623", ambientType: "sunburst"
    },
    mind_space: {
      bgTop: "#1E1838", bgBot: "#0D0A1C", ink: "#D9D2F2",
      accent: "#A48BF5", ambientType: "cosmos"
    },
    tension: {
      bgTop: "#301419", bgBot: "#17090C", ink: "#F0C7C7",
      accent: "#E8544A", ambientType: "tension"
    }
  };

  function getMood(name) {
    return MOODS[name] || MOODS.paper;
  }

  function resolveMoodAtTime(sc, localT = 0) {
    let cur = getMood(sc?.mood);
    if (!Array.isArray(sc?.moodCues) || sc.moodCues.length === 0) return cur;
    const cues = [...sc.moodCues].sort((a, b) => (a.at ?? 0) - (b.at ?? 0));
    for (const cue of cues) {
      const at = cue.at ?? 0;
      const tween = Math.max(0.001, cue.tween ?? 1.2);
      if (localT < at) break;
      const nxt = getMood(cue.mood);
      if (localT < at + tween && (cue.tween ?? 1.2) > 0) {
        const u = easeInOutCubic(clamp((localT - at) / tween, 0, 1));
        return {
          ...nxt,
          bgTop: lerpColor(cur.bgTop, nxt.bgTop, u),
          bgBot: lerpColor(cur.bgBot, nxt.bgBot, u),
          ink: lerpColor(cur.ink, nxt.ink, u),
          accent: lerpColor(cur.accent, nxt.accent, u)
        };
      }
      cur = nxt;
    }
    return cur;
  }

  function getMoodInk(moodOrScene, localT = 0) {
    if (moodOrScene && typeof moodOrScene === "object") return resolveMoodAtTime(moodOrScene, localT).ink;
    return getMood(moodOrScene).ink;
  }

  // =========================================================================
  // 2. SCREEN-SPACE BACKDROP & WORLD-SPACE ATMOSPHERE LAYERS
  // =========================================================================
  function renderBackdrop(sc, localT, sceneDur, metrics) {
    const m = resolveMoodAtTime(sc, localT);
    const W = metrics.width;
    const H = metrics.height;
    const bgTop = sc?.backdropTop || m.bgTop;
    const bgBot = sc?.backdropBot || m.bgBot;
    const uid = String(sc?.id || "sc").replace(/[^a-zA-Z0-9_-]/g, "");
    const gradId = `moodBg_${uid}`;

    let extra = "";
    if (m.ambientType === "grid") {
      const step = 26;
      let lines = "";
      for (let x = 0; x <= W; x += step) {
        lines += `<line x1="${x}" y1="0" x2="${x}" y2="${H}" stroke="#6AD4FF" stroke-width="${x % (step * 4) === 0 ? 0.9 : 0.4}" opacity="${x % (step * 4) === 0 ? 0.24 : 0.12}" />`;
      }
      for (let y = 0; y <= H; y += step) {
        lines += `<line x1="0" y1="${y}" x2="${W}" y2="${y}" stroke="#6AD4FF" stroke-width="${y % (step * 4) === 0 ? 0.9 : 0.4}" opacity="${y % (step * 4) === 0 ? 0.24 : 0.12}" />`;
      }
      extra = lines;
    } else if (m.ambientType === "cosmos") {
      const twT = Math.floor(localT * 10) / 10;
      let stars = "";
      for (let i = 0; i < 28; i++) {
        const sx = hash01(i * 3.1) * W;
        const sy = hash01(i * 7.7) * H;
        const r = 0.8 + hash01(i * 11.3) * 1.8;
        const tw = 0.25 + 0.65 * Math.abs(Math.sin(twT * (1.2 + hash01(i) * 2) + i));
        stars += `<circle cx="${f(sx)}" cy="${f(sy)}" r="${f(r)}" fill="#EFE9FF" opacity="${f(tw)}" />`;
      }
      extra = `
        <circle cx="${f(W * 0.5)}" cy="${f(H * 0.36)}" r="165" fill="#5D3FD3" opacity="0.12" />
        <circle cx="${f(W * 0.5)}" cy="${f(H * 0.36)}" r="105" fill="#5D3FD3" opacity="0.14" />
        ${stars}
      `;
    } else if (m.ambientType === "sunburst") {
      const sy = H * 0.34;
      extra = `
        <circle cx="${f(W * 0.5)}" cy="${f(sy)}" r="145" fill="#FFF7D6" opacity="0.35" />
        <circle cx="${f(W * 0.5)}" cy="${f(sy)}" r="72" fill="#FFFDF0" opacity="0.85" />
      `;
    } else if (m.ambientType === "tension") {
      const pulse = 0.18 + Math.sin((Math.floor(localT * 10) / 10) * 5.2) * 0.08;
      extra = `<circle cx="${f(W * 0.5)}" cy="${f(H * 0.42)}" r="190" fill="#D93838" opacity="${f(pulse)}" />`;
    }

    return `
      <defs>
        <linearGradient id="${gradId}" x1="0%" y1="0%" x2="0%" y2="100%">
          <stop offset="0%" stop-color="${bgTop}" />
          <stop offset="100%" stop-color="${bgBot}" />
        </linearGradient>
      </defs>
      <rect x="0" y="0" width="${W}" height="${H}" fill="url(#${gradId})" />
      ${extra}
    `;
  }

  function renderAtmosphereBack(sc, localT, sceneDur = 10, metrics = null, cam = null) {
    const m = resolveMoodAtTime(sc, localT);
    const wSpan = ((metrics?.width || 390) / Math.max(0.15, cam?.zoom || 1)) * 0.8 + 800;
    const minX = (cam?.x ?? 195) - wSpan;
    const spanW = wSpan * 2;
    let out = "";

    if (m.ambientType === "windowRays") {
      out += `
        <g opacity="0.26">
          <polygon points="-140,-120 10,-120 260,520 70,520" fill="#FFF7DE" />
          <polygon points="40,-120 120,-120 380,520 280,520" fill="#FFF7DE" opacity="0.65" />
        </g>
      `;
    } else if (m.ambientType === "underwater") {
      const wy = sc?.waterY ?? 300;
      const wWave = (x) => Math.sin(localT * 2.4 + x * 0.04) * 5;
      const maxX = minX + spanW;
      out += `
        <rect x="${f(minX)}" y="${f(wy)}" width="${f(spanW)}" height="1200" fill="#0B3B4D" opacity="0.86" />
        <g opacity="0.22">
          <polygon points="90,${f(wy)} 160,${f(wy)} 210,720 60,720" fill="#9EEBFF" />
          <polygon points="230,${f(wy)} 285,${f(wy)} 360,720 210,720" fill="#9EEBFF" />
        </g>
        <path d="M ${f(minX)} ${f(wy + wWave(minX))} Q ${f(minX + spanW * 0.25)} ${f(wy - 8 + wWave(minX + spanW * 0.25))} ${f(minX + spanW * 0.5)} ${f(wy + wWave(minX + spanW * 0.5))} T ${f(maxX)} ${f(wy + wWave(maxX))} L ${f(maxX)} 1200 L ${f(minX)} 1200 Z"
              fill="#11536B" opacity="0.35" />
      `;
    } else if (m.ambientType === "overcast") {
      out += `
        <ellipse cx="${f(cam?.x ?? 195)}" cy="120" rx="${f(Math.max(280, wSpan * 0.45))}" ry="78" fill="#E3E9EF" opacity="0.18" filter="url(#softWash)" />
      `;
    } else if (m.ambientType === "noirFog") {
      const drift = Math.sin(localT * 0.7) * 28;
      out += `
        <ellipse cx="${f((cam?.x ?? 195) + drift)}" cy="430" rx="${f(Math.max(230, wSpan * 0.4))}" ry="38" fill="#8A99B5" opacity="0.14" filter="url(#softWash)" />
      `;
    }

    // Optional soft back spotlight pool
    const spot = sc?.lighting?.spotlight;
    if (spot) {
      const sx = spot.x ?? 195;
      const sy = spot.y ?? 280;
      const sr = spot.r ?? 160;
      const sInt = clamp(spot.intensity ?? 0.55, 0, 1);
      const sCol = spot.color || "#FFF3C4";
      out += `
        <polygon points="${f(sx - sr * 0.28)},-260 ${f(sx + sr * 0.28)},-260 ${f(sx + sr * 0.95)},${f(sy + sr * 0.4)} ${f(sx - sr * 0.95)},${f(sy + sr * 0.4)}"
                 fill="${sCol}" opacity="${f(sInt * 0.16)}" filter="url(#softWash)" />
        <ellipse cx="${f(sx)}" cy="${f(sy)}" rx="${f(sr)}" ry="${f(sr * 0.75)}" fill="${sCol}" opacity="${f(sInt * 0.24)}" filter="url(#softWash)" />
      `;
    }
    return out;
  }

  function renderAtmosphereFront(sc, localT, sceneDur = 10, metrics = null, cam = null) {
    const m = resolveMoodAtTime(sc, localT);
    const wSpan = ((metrics?.width || 390) / Math.max(0.15, cam?.zoom || 1)) * 0.8 + 800;
    const minX = (cam?.x ?? 195) - wSpan;
    const spanW = wSpan * 2;
    const maxX = minX + spanW;
    let out = "";

    if (m.ambientType === "underwater") {
      const wy = sc?.waterY ?? 300;
      const wWave = (x) => Math.sin(localT * 2.4 + x * 0.04) * 5;
      out += `
        <path d="M ${f(minX)} ${f(wy + wWave(minX))} Q ${f(minX + spanW * 0.25)} ${f(wy - 8 + wWave(minX + spanW * 0.25))} ${f(minX + spanW * 0.5)} ${f(wy + wWave(minX + spanW * 0.5))} T ${f(maxX)} ${f(wy + wWave(maxX))}"
              fill="none" stroke="#B8F1FF" stroke-width="3.2" stroke-linecap="round" opacity="0.88" />
        <rect x="${f(minX)}" y="${f(wy + 4)}" width="${f(spanW)}" height="1200" fill="#062938" opacity="0.22" />
      `;
    }

    // Darkroom cutout spotlight mask if lighting.darkness > 0
    const light = sc?.lighting;
    if (light && (light.darkness || 0) > 0.02) {
      const dark = clamp(light.darkness, 0, 0.95);
      const spot = light.spotlight || { x: cam?.x ?? 195, y: cam?.y ?? 270, r: 155 };
      const uid = String(sc?.id || "d").replace(/[^a-zA-Z0-9_-]/g, "");
      const mId = `spotMask_${uid}`;
      out += `
        <defs>
          <radialGradient id="${mId}_grad" cx="50%" cy="50%" r="50%">
            <stop offset="0%" stop-color="#000000" stop-opacity="1" />
            <stop offset="65%" stop-color="#000000" stop-opacity="0.7" />
            <stop offset="100%" stop-color="#000000" stop-opacity="0" />
          </radialGradient>
          <mask id="${mId}" maskUnits="userSpaceOnUse" x="${f(minX)}" y="-600" width="${f(spanW)}" height="2000">
            <rect x="${f(minX)}" y="-600" width="${f(spanW)}" height="2000" fill="#FFFFFF" />
            <circle cx="${f(spot.x ?? 195)}" cy="${f(spot.y ?? 270)}" r="${f(spot.r ?? 155)}" fill="url(#${mId}_grad)" />
          </mask>
        </defs>
        <rect x="${f(minX)}" y="-600" width="${f(spanW)}" height="2000" fill="#07080C" opacity="${f(dark)}" mask="url(#${mId})" />
      `;
    }
    return out;
  }

  function renderScreenFX(sc, localT, sceneDur, metrics) {
    const W = metrics.width;
    const H = metrics.height;
    const light = sc?.lighting || {};
    let out = "";

    const vig = clamp(light.vignette ?? (sc?.mood === "noir" || sc?.mood === "mind_space" || sc?.mood === "tension" ? 0.38 : 0.12), 0, 0.85);
    if (vig > 0.02) {
      out += `
        <defs>
          <radialGradient id="fxVignette" cx="50%" cy="48%" r="68%">
            <stop offset="52%" stop-color="#000000" stop-opacity="0" />
            <stop offset="100%" stop-color="#000000" stop-opacity="${f(vig)}" />
          </radialGradient>
        </defs>
        <rect x="0" y="0" width="${W}" height="${H}" fill="url(#fxVignette)" />
      `;
    }

    if ((light.tintOpacity || 0) > 0.01 && light.tint) {
      out += `<rect x="0" y="0" width="${W}" height="${H}" fill="${light.tint}" opacity="${f(clamp(light.tintOpacity, 0, 0.85))}" />`;
    }

    if (light.flash && localT < (light.flashDuration || 0.25)) {
      const fOp = clamp(1 - localT / (light.flashDuration || 0.25), 0, 1) * (light.flashIntensity || 0.75);
      out += `<rect x="0" y="0" width="${W}" height="${H}" fill="${light.flashColor || "#FFFFFF"}" opacity="${f(fOp)}" />`;
    }

    if (light.cinemaBars) {
      const bh = Number(light.cinemaBars) > 5 ? Number(light.cinemaBars) : 44;
      out += `
        <rect x="0" y="0" width="${W}" height="${f(bh)}" fill="#0D0C0B" />
        <rect x="0" y="${f(H - bh)}" width="${W}" height="${f(bh)}" fill="#0D0C0B" />
      `;
    }
    return out;
  }

  // =========================================================================
  // 3. DETERMINISTIC PARTICLE EMITTERS
  // =========================================================================
  function renderParticles(sc, localT, sceneDur, metrics, cam = null) {
    const pCfg = sc?.particles;
    if (!pCfg || !pCfg.preset || pCfg.preset === "none") return "";
    if (pCfg.from !== undefined && localT < pCfg.from) return "";
    if (pCfg.to !== undefined && localT > pCfg.to) return "";
    const preset = pCfg.preset;
    const count = clamp(pCfg.count ?? 18, 1, 65);
    const speed = pCfg.speed ?? 1;
    const W = metrics.width;
    const H = metrics.height;
    const z = Math.max(0.25, cam?.zoom || 1);
    const spanX = Math.max(W + 80, (W / z) * 1.25);
    const viewLeft = (cam?.x ?? W * 0.5) - spanX * 0.5;
    const spanY = Math.max(H + 60, (H / z) * 1.2);
    const minY = pCfg.minY ?? ((cam?.y ?? H * 0.5) - spanY * 0.55);
    const maxY = pCfg.maxY ?? (minY + spanY);
    const effSpanY = Math.max(100, maxY - minY);
    let out = "";

    for (let i = 0; i < count; i++) {
      const r1 = hash01(i * 1.7 + 3);
      const r2 = hash01(i * 4.3 + 9);
      const r3 = hash01(i * 9.1 + 17);
      const worldX = r1 * spanX;
      const baseX = viewLeft + (((worldX - viewLeft) % spanX + spanX) % spanX);
      const baseY = minY + r2 * effSpanY;
      const size = 2.2 + r3 * 4.2;

      if (preset === "dust") {
        const px = baseX + Math.sin(localT * 0.8 * speed + i) * 14;
        const py = minY + ((baseY - minY - localT * 12 * speed + effSpanY * 10) % effSpanY);
        const op = 0.25 + Math.sin(localT * 1.6 + i) * 0.2;
        out += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(size * 0.65)}" fill="${pCfg.color || "#FFF4D1"}" opacity="${f(clamp(op, 0.08, 0.7))}" />`;
      } else if (preset === "bubbles") {
        const wy = sc?.waterY ?? 300;
        const bSpan = Math.max(80, maxY - wy);
        const py = wy + ((baseY - wy - localT * (28 + r3 * 24) * speed + bSpan * 10) % bSpan);
        const px = baseX + Math.sin(localT * 2.8 + i) * 7;
        out += `
          <circle cx="${f(px)}" cy="${f(py)}" r="${f(size)}" fill="none" stroke="${pCfg.color || "#B6F2FF"}" stroke-width="1.3" opacity="0.65" />
          <circle cx="${f(px - size * 0.3)}" cy="${f(py - size * 0.3)}" r="${f(size * 0.22)}" fill="#FFFFFF" opacity="0.7" />
        `;
      } else if (preset === "sparks") {
        const py = minY + ((baseY - minY - localT * (48 + r3 * 36) * speed + effSpanY * 10) % effSpanY);
        const px = baseX + Math.sin(localT * 3.5 + i * 2) * 10;
        const op = 0.4 + 0.55 * Math.abs(Math.sin(localT * 4 + i));
        out += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(size * 0.7)}" fill="${pCfg.color || "#FFD166"}" opacity="${f(op)}" filter="url(#softWash)" />`;
      } else if (preset === "stars") {
        const tw = 0.2 + 0.75 * Math.abs(Math.sin(localT * 2.2 * speed + i * 1.7));
        const col = pCfg.color || "#FFF2B2";
        out += `
          <g transform="translate(${f(baseX)}, ${f(baseY)}) scale(${f(0.55 + r3 * 0.6)})" opacity="${f(tw)}">
            <path d="M 0 -7 L 2 -2 L 7 0 L 2 2 L 0 7 L -2 2 L -7 0 L -2 -2 Z" fill="${col}" />
          </g>
        `;
      } else if (preset === "notes") {
        const py = minY + ((baseY - minY - localT * 26 * speed + effSpanY * 10) % effSpanY);
        const px = baseX + Math.sin(localT * 2.0 + i) * 16;
        const rot = Math.sin(localT * 2.5 + i) * 18;
        const glyph = i % 2 === 0 ? "♪" : "♫";
        out += `<text x="${f(px)}" y="${f(py)}" transform="rotate(${f(rot)}, ${f(px)}, ${f(py)})" fill="${pCfg.color || getMoodInk(sc, localT)}" font-size="${f(14 + r3 * 8)}" font-weight="700" opacity="0.72">${glyph}</text>`;
      } else if (preset === "confetti") {
        const cols = ["#E85D75", "#F4B942", "#5EB1BF", "#7BC96F", "#9D79BC"];
        const py = minY + ((baseY - minY + localT * (55 + r3 * 35) * speed) % effSpanY);
        const px = baseX + Math.sin(localT * 3 + i) * 18;
        const rot = (localT * 140 * (i % 2 === 0 ? 1 : -1) + i * 35) % 360;
        out += `<rect x="${f(px - 4)}" y="${f(py - 2.5)}" width="8" height="5" rx="1" fill="${cols[i % cols.length]}" transform="rotate(${f(rot)}, ${f(px)}, ${f(py)})" opacity="0.88" />`;
      } else if (preset === "rain") {
        const py = minY + ((baseY - minY + localT * 240 * speed) % effSpanY);
        const px = baseX - ((localT * 45 * speed) % 80);
        out += `<line x1="${f(px)}" y1="${f(py)}" x2="${f(px - 5)}" y2="${f(py + 16)}" stroke="${pCfg.color || "#A4C2D6"}" stroke-width="1.3" opacity="0.45" stroke-linecap="round" />`;
      } else if (preset === "snow") {
        const py = minY + ((baseY - minY + localT * (24 + r3 * 16) * speed) % effSpanY);
        const px = baseX + Math.sin(localT * 1.4 + i) * 16;
        out += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(size * 0.65)}" fill="#FFFFFF" opacity="0.78" />`;
      } else if (preset === "zzz") {
        const py = minY + ((baseY - minY - localT * 22 * speed + effSpanY * 10) % effSpanY);
        const px = baseX + Math.sin(localT * 1.8 + i) * 10;
        out += `<text x="${f(px)}" y="${f(py)}" fill="${pCfg.color || getMoodInk(sc, localT)}" font-family="Georgia, serif" font-size="${f(11 + r3 * 7)}" font-weight="700" opacity="0.65">Z</text>`;
      }
    }
    return out;
  }

  // =========================================================================
  // 4. PER-OBJECT ENTER / EXIT / SPECIAL ACTION BEHAVIORS
  // =========================================================================
  function getObjectCenter(objCfg, solved) {
    if (solved?.chestPos) {
      return { x: solved.chestPos.x, y: solved.chestPos.y + 8 * (solved.scale || 1) };
    }
    const rx = solved?.rootPos?.x ?? objCfg?.root?.x ?? 195;
    const ry = solved?.rootPos?.y ?? objCfg?.root?.y ?? 260;
    const sc = solved?.scale ?? objCfg?.root?.scale ?? 1;
    if (objCfg?.family === "prop" || objCfg?.family === "vehicle") {
      return { x: rx, y: ry - 68 * sc };
    }
    if (objCfg?.family === "animal") {
      return { x: rx, y: ry - 12 * sc };
    }
    return { x: rx, y: ry };
  }

  function wrapObjectWithFX(rawHtml, objCfg, solved, localT, sceneDur) {
    const center = getObjectCenter(objCfg, solved);
    let tx = 0, ty = 0, scale = 1, rot = 0, op = objCfg?.opacity ?? 1;
    let preUnderHtml = "";
    let postOverHtml = "";
    let hideOriginal = false;

    // 1) LIFESPAN WINDOW & ENTER CHOREOGRAPHY
    const objFrom = objCfg?.from ?? objCfg?.enter?.delay ?? 0;
    if (localT < objFrom) {
      return "";
    }
    if (objCfg?.to !== undefined && localT > objCfg.to) {
      return "";
    }

    const ent = objCfg?.enter;
    if (ent && ent.type && ent.type !== "none") {
      const delay = ent.delay ?? objFrom;
      const dur = Math.max(0.05, ent.duration || 0.45);
      if (localT < delay) {
        op = 0;
      } else if (localT < delay + dur) {
        const u = clamp((localT - delay) / dur, 0, 1);
        const eOut = easeOutCubic(u);
        if (ent.type === "fade") {
          op *= eOut;
        } else if (ent.type === "pop") {
          op *= clamp(u * 2.5, 0, 1);
          const overshoot = u < 0.7 ? lerp(0.2, 1.14, u / 0.7) : lerp(1.14, 1.0, (u - 0.7) / 0.3);
          scale *= overshoot;
        } else if (ent.type === "slideUp") {
          op *= eOut;
          ty += (1 - eOut) * (ent.distance || 65);
        } else if (ent.type === "slideDown") {
          op *= eOut;
          ty -= (1 - eOut) * (ent.distance || 65);
        } else if (ent.type === "slideLeft") {
          op *= eOut;
          tx += (1 - eOut) * (ent.distance || 95);
        } else if (ent.type === "slideRight") {
          op *= eOut;
          tx -= (1 - eOut) * (ent.distance || 95);
        } else if (ent.type === "drop") {
          op *= clamp(u * 3, 0, 1);
          const bounce = u < 0.65
            ? lerp(-110, 0, easeInCubic(u / 0.65))
            : Math.sin(((u - 0.65) / 0.35) * Math.PI) * -14;
          ty += bounce;
        } else if (ent.type === "zoomIn") {
          op *= eOut;
          scale *= lerp(1.5, 1.0, eOut);
        } else if (ent.type === "assemble") {
          const scatter = 1 - eOut;
          op *= eOut;
          scale *= lerp(0.55, 1.0, eOut);
          for (let k = 0; k < 8; k++) {
            const ang = (k / 8) * Math.PI * 2 + scatter * 2.4;
            const dist = scatter * 88;
            const px = center.x + Math.cos(ang) * dist;
            const py = center.y + Math.sin(ang) * dist;
            postOverHtml += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(4.5 * scatter + 1.5)}" fill="${ent.color || "#F5C85C"}" stroke="#24211F" stroke-width="1.4" opacity="${f(scatter)}" />`;
          }
        }
      }
    }

    // 2) EXIT CHOREOGRAPHY (supports mid-shot obj.to OR end-of-scene)
    const ext = objCfg?.exit || (objCfg?.to !== undefined ? { type: "fade", duration: 0.35 } : null);
    const endBoundary = objCfg?.to !== undefined ? objCfg.to : sceneDur;
    if (ext && ext.type && ext.type !== "none" && endBoundary > 0) {
      const dur = Math.max(0.05, ext.duration || 0.4);
      const startExit = endBoundary - dur;
      if (localT > startExit) {
        const u = clamp((localT - startExit) / dur, 0, 1);
        const eIn = easeInCubic(u);
        if (ext.type === "fade") op *= (1 - eIn);
        else if (ext.type === "pop") { scale *= (1 - eIn * 0.7); op *= (1 - eIn); }
        else if (ext.type === "slideUp") { ty -= eIn * 65; op *= (1 - eIn); }
        else if (ext.type === "slideDown") { ty += eIn * 65; op *= (1 - eIn); }
        else if (ext.type === "slideLeft") { tx -= eIn * 95; op *= (1 - eIn); }
        else if (ext.type === "slideRight") { tx += eIn * 95; op *= (1 - eIn); }
      }
    }

    // 3) SPECIAL ACTION BEHAVIORS
    const behaviors = Array.isArray(objCfg?.behaviors) ? objCfg.behaviors : [];
    for (const b of behaviors) {
      if (!b || !b.type) continue;
      if (b.from !== undefined && localT < b.from) continue;
      if (b.to !== undefined && localT > b.to) continue;

      if (b.type === "float") {
        ty += Math.sin(localT * (b.speed ?? 2.4) + (b.phase || 0)) * (b.amp ?? 7);
      } else if (b.type === "spin") {
        rot += (localT * (b.speed ?? 90)) % 360;
      } else if (b.type === "shake") {
        const amp = b.intensity ?? 3.5;
        tx += Math.sin(localT * 47) * amp;
        ty += Math.cos(localT * 53) * amp;
      } else if (b.type === "pulseGlow") {
        const col = b.color || "#FFE885";
        const baseR = b.r ?? 58;
        const pulse = 1 + Math.sin(localT * (b.speed ?? 3.5)) * 0.14;
        const gOp = clamp((b.intensity ?? 0.65) * (0.75 + Math.sin(localT * 3.5) * 0.25), 0.1, 0.95);
        const gId = `pg_${String(objCfg?.id || "o").replace(/[^a-zA-Z0-9_-]/g, "")}_${col.replace(/[^a-zA-Z0-9]/g, "")}`;
        preUnderHtml += `<defs><radialGradient id="${gId}" cx="50%" cy="50%" r="50%"><stop offset="0%" stop-color="${col}" stop-opacity="0.92" /><stop offset="45%" stop-color="${col}" stop-opacity="0.42" /><stop offset="100%" stop-color="${col}" stop-opacity="0" /></radialGradient></defs><circle cx="${f(center.x)}" cy="${f(center.y)}" r="${f(baseR * 1.35 * pulse)}" fill="url(#${gId})" opacity="${f(gOp)}" />`;
      } else if (b.type === "orbit") {
        const cx = b.cx ?? 195;
        const cy = b.cy ?? 250;
        let rx = b.rx ?? 105;
        let ry = b.ry ?? 85;
        if (b.convergeAt !== undefined && localT >= b.convergeAt) {
          const uConv = easeInOutCubic(clamp((localT - b.convergeAt) / Math.max(0.05, b.convergeDuration || 0.8), 0, 1));
          rx = lerp(rx, b.rxEnd ?? 0, uConv);
          ry = lerp(ry, b.ryEnd ?? 0, uConv);
        }
        const ang = (b.startAngle || 0) * DEG + localT * (b.speed ?? 1.2);
        const targetX = cx + Math.cos(ang) * rx;
        const targetY = cy + Math.sin(ang) * ry;
        tx += targetX - center.x;
        ty += targetY - center.y;
      } else if (b.type === "slashX" || b.type === "crossOut") {
        const at = b.at ?? 0.6;
        if (localT >= at) {
          const u = clamp((localT - at) / 0.28, 0, 1);
          const slam = u < 0.6 ? lerp(1.85, 0.94, u / 0.6) : lerp(0.94, 1.0, (u - 0.6) / 0.4);
          const sz = b.size ?? 34;
          const xCol = b.color || "#E04848";
          postOverHtml += `
            <g transform="translate(${f(center.x)}, ${f(center.y)}) scale(${f(slam)})" opacity="${f(clamp(u * 2, 0, 1))}">
              <line x1="${f(-sz)}" y1="${f(-sz)}" x2="${f(sz)}" y2="${f(sz)}" stroke="#1B1614" stroke-width="11" stroke-linecap="round" />
              <line x1="${f(sz)}" y1="${f(-sz)}" x2="${f(-sz)}" y2="${f(sz)}" stroke="#1B1614" stroke-width="11" stroke-linecap="round" />
              <line x1="${f(-sz)}" y1="${f(-sz)}" x2="${f(sz)}" y2="${f(sz)}" stroke="${xCol}" stroke-width="6.5" stroke-linecap="round" />
              <line x1="${f(sz)}" y1="${f(-sz)}" x2="${f(-sz)}" y2="${f(sz)}" stroke="${xCol}" stroke-width="6.5" stroke-linecap="round" />
            </g>
          `;
        }
      } else if (b.type === "scanBeam") {
        const h = b.height ?? 130;
        const w = b.width ?? 100;
        const speed = b.speed ?? 1.6;
        const scanY = center.y + Math.sin(localT * speed * Math.PI) * (h * 0.5);
        const col = b.color || "#5CE1E6";
        postOverHtml += `
          <g opacity="0.92">
            <rect x="${f(center.x - w * 0.5)}" y="${f(scanY - 12)}" width="${f(w)}" height="24" fill="${col}" opacity="0.18" filter="url(#softWash)" />
            <line x1="${f(center.x - w * 0.55)}" y1="${f(scanY)}" x2="${f(center.x + w * 0.55)}" y2="${f(scanY)}" stroke="${col}" stroke-width="3.2" stroke-linecap="round" filter="url(#neonGlow)" />
          </g>
        `;
      } else if (b.type === "shatter") {
        const at = b.at ?? 1.2;
        if (localT >= at) {
          const dtS = localT - at;
          const fade = clamp(1 - dtS / (b.duration || 1.1), 0, 1);
          if (dtS > 0.08) hideOriginal = true;
          const col = b.color || "#B8B2A6";
          const shards = b.count ?? 12;
          for (let k = 0; k < shards; k++) {
            const ang = (k / shards) * Math.PI * 2 + (hash01(k * 5) - 0.5) * 0.4;
            const vel = 85 + hash01(k * 13) * 110;
            const sx = center.x + Math.cos(ang) * vel * dtS;
            const sy = center.y + Math.sin(ang) * vel * dtS + 140 * dtS * dtS;
            const sRot = dtS * (hash01(k * 7) > 0.5 ? 320 : -320);
            const sz = 7 + hash01(k * 19) * 8;
            postOverHtml += `
              <polygon points="0,${f(-sz)} ${f(sz * 0.8)},${f(sz * 0.5)} ${f(-sz * 0.7)},${f(sz * 0.8)}"
                       fill="${col}" stroke="#24211F" stroke-width="2"
                       transform="translate(${f(sx)}, ${f(sy)}) rotate(${f(sRot)})"
                       opacity="${f(fade)}" />
            `;
          }
        }
      } else if (b.type === "highlightBox") {
        const w = b.width ?? 100;
        const h = b.height ?? 120;
        const col = b.color || "#F5C85C";
        const pulse = 1 + Math.sin(localT * 4) * 0.03;
        postOverHtml += `
          <rect x="${f(center.x - w * 0.5 * pulse)}" y="${f(center.y - h * 0.5 * pulse)}"
                width="${f(w * pulse)}" height="${f(h * pulse)}" rx="8"
                fill="none" stroke="${col}" stroke-width="2.6" stroke-dasharray="8 6" opacity="0.88" />
        `;
      }
    }

    const bodyHtml = hideOriginal ? "" : rawHtml;
    const needsTransform = tx !== 0 || ty !== 0 || scale !== 1 || rot !== 0;
    const transformAttr = needsTransform
      ? ` transform="translate(${f(center.x + tx)}, ${f(center.y + ty)}) rotate(${f(rot)}) scale(${f(scale)}) translate(${f(-center.x)}, ${f(-center.y)})"`
      : "";
    const opAttr = op < 0.999 ? ` opacity="${f(clamp(op, 0, 1))}"` : "";

    return `<g${opAttr}>${preUnderHtml}<g${transformAttr}>${bodyHtml}</g>${postOverHtml}</g>`;
  }

  // =========================================================================
  // 5. CROSS-SCENE TRANSITIONS
  // =========================================================================
  function applyTransition(type, u, ctx) {
    const { transitionGhostLayer, sceneLayer, worldObjectsLayer, metrics, prevHtml } = ctx;
    const W = metrics.width;
    const H = metrics.height;

    transitionGhostLayer.style.display = "block";
    transitionGhostLayer.innerHTML = prevHtml;

    if (type === "slideLeft" || type === "whipPan") {
      const ease = type === "whipPan" ? easeOutCubic(u) : easeInOutCubic(u);
      transitionGhostLayer.setAttribute("transform", `translate(${f(-W * ease)}, 0)`);
      transitionGhostLayer.setAttribute("opacity", f(1 - ease * 0.2));
      worldObjectsLayer.setAttribute("transform", `translate(${f(W * (1 - ease))}, 0)`);
      sceneLayer.setAttribute("transform", `translate(${f(W * (1 - ease))}, 0)`);
      worldObjectsLayer.setAttribute("opacity", "1");
      sceneLayer.setAttribute("opacity", "1");
    } else if (type === "slideRight") {
      const ease = easeInOutCubic(u);
      transitionGhostLayer.setAttribute("transform", `translate(${f(W * ease)}, 0)`);
      transitionGhostLayer.setAttribute("opacity", f(1 - ease * 0.2));
      worldObjectsLayer.setAttribute("transform", `translate(${f(-W * (1 - ease))}, 0)`);
      sceneLayer.setAttribute("transform", `translate(${f(-W * (1 - ease))}, 0)`);
      worldObjectsLayer.setAttribute("opacity", "1");
      sceneLayer.setAttribute("opacity", "1");
    } else if (type === "slideUp") {
      const ease = easeInOutCubic(u);
      transitionGhostLayer.setAttribute("transform", `translate(0, ${f(-H * ease)})`);
      transitionGhostLayer.setAttribute("opacity", f(1 - ease * 0.3));
      worldObjectsLayer.setAttribute("transform", `translate(0, ${f(H * (1 - ease))})`);
      sceneLayer.setAttribute("transform", `translate(0, ${f(H * (1 - ease))})`);
      worldObjectsLayer.setAttribute("opacity", "1");
      sceneLayer.setAttribute("opacity", "1");
    } else if (type === "zoom" || type === "iris") {
      const ease = easeInOutCubic(u);
      const cx = W * 0.5, cy = H * 0.45;
      const prevSc = lerp(1, 1.35, ease);
      const nextSc = lerp(0.78, 1, ease);
      transitionGhostLayer.setAttribute("transform", `translate(${f(cx)}, ${f(cy)}) scale(${f(prevSc)}) translate(${f(-cx)}, ${f(-cy)})`);
      transitionGhostLayer.setAttribute("opacity", f(1 - ease));
      worldObjectsLayer.setAttribute("transform", `translate(${f(cx)}, ${f(cy)}) scale(${f(nextSc)}) translate(${f(-cx)}, ${f(-cy)})`);
      sceneLayer.setAttribute("transform", `translate(${f(cx)}, ${f(cy)}) scale(${f(nextSc)}) translate(${f(-cx)}, ${f(-cy)})`);
      worldObjectsLayer.setAttribute("opacity", f(ease));
      sceneLayer.setAttribute("opacity", f(ease));
    } else {
      // crossfade default
      transitionGhostLayer.removeAttribute("transform");
      worldObjectsLayer.removeAttribute("transform");
      sceneLayer.removeAttribute("transform");
      transitionGhostLayer.setAttribute("opacity", f(1 - u));
      worldObjectsLayer.setAttribute("opacity", f(u));
      sceneLayer.setAttribute("opacity", f(u));
    }
  }

  // =========================================================================
  // 6. KINETIC MULTILINGUAL CAPTIONS (AMHARIC + ENGLISH)
  // =========================================================================
  function renderCaptions(captions, localT, metrics) {
    if (!Array.isArray(captions) || captions.length === 0) return "";
    const W = metrics.width;
    let out = "";

    for (const cap of captions) {
      const from = cap.from ?? 0;
      const to = cap.to ?? 999;
      if (localT < from || localT > to) continue;

      const age = localT - from;
      const rem = to - localT;
      const popIn = age < 0.22 ? lerp(0.86, 1.0, easeOutCubic(age / 0.22)) : 1.0;
      const fade = clamp(Math.min(age / 0.16, rem / 0.16), 0, 1);
      const style = cap.style || "kinetic";
      const y = cap.y ?? (metrics.height - 84);
      const accent = cap.accent || "#F5C85C";

      if (style === "title") {
        const lines = C.wrapTextCanvas(cap.text || "", W - 48, "800 22px 'Noto Serif Ethiopic', Georgia, serif", 2);
        const subLines = cap.subtext
          ? C.wrapTextCanvas(cap.subtext, W - 64, "600 13px 'Noto Sans Ethiopic', Inter, sans-serif", 2)
          : [];
        const boxH = lines.length * 28 + subLines.length * 18 + 26;
        out += `
          <g transform="translate(${f(W * 0.5)}, ${f(y)}) scale(${f(popIn)}) translate(${f(-W * 0.5)}, ${f(-y)})" opacity="${f(fade)}">
            <rect x="22" y="${f(y - boxH * 0.5)}" width="${f(W - 44)}" height="${f(boxH)}" rx="10" fill="rgba(18, 17, 15, 0.9)" stroke="${accent}" stroke-width="2" />
            ${lines.map((ln, i) => `<text x="${f(W * 0.5)}" y="${f(y - boxH * 0.5 + 28 + i * 28)}" text-anchor="middle" fill="${accent}" font-family="'Noto Serif Ethiopic', Georgia, serif" font-size="21" font-weight="800">${esc(ln)}</text>`).join("")}
            ${subLines.map((ln, i) => `<text x="${f(W * 0.5)}" y="${f(y - boxH * 0.5 + 26 + lines.length * 28 + i * 18)}" text-anchor="middle" fill="#F2ECE1" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="13" font-weight="600">${esc(ln)}</text>`).join("")}
          </g>
        `;
      } else if (style === "bold_pop") {
        const lines = C.wrapTextCanvas(cap.text || "", W - 44, "800 18px 'Noto Sans Ethiopic', Inter, sans-serif", 3);
        const startY = y - ((lines.length - 1) * 24) * 0.5;
        out += `
          <g transform="translate(${f(W * 0.5)}, ${f(y)}) scale(${f(popIn)}) translate(${f(-W * 0.5)}, ${f(-y)})" opacity="${f(fade)}">
            ${lines.map((ln, i) => `
              <text x="${f(W * 0.5)}" y="${f(startY + i * 24)}" text-anchor="middle"
                    fill="#FFFDF5" stroke="#181614" stroke-width="5" paint-order="stroke" stroke-linejoin="round"
                    font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="18" font-weight="800">${esc(ln)}</text>
            `).join("")}
          </g>
        `;
      } else if (style === "whisper") {
        const lines = C.wrapTextCanvas(cap.text || "", W - 64, "600 13px 'Noto Sans Ethiopic', Inter, sans-serif", 2);
        out += `
          <g opacity="${f(fade * 0.88)}">
            ${lines.map((ln, i) => `<text x="${f(W * 0.5)}" y="${f(y + i * 18)}" text-anchor="middle" fill="#E8DFD1" stroke="#141311" stroke-width="3.5" paint-order="stroke" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="13" font-weight="600">${esc(ln)}</text>`).join("")}
          </g>
        `;
      } else {
        // Default kinetic pill box
        const lines = C.wrapTextCanvas(cap.text || "", W - 58, "700 15px 'Noto Sans Ethiopic', Inter, sans-serif", 3);
        const boxH = lines.length * 22 + 18;
        const startY = y - ((lines.length - 1) * 22) * 0.5 + 5;
        out += `
          <g transform="translate(${f(W * 0.5)}, ${f(y)}) scale(${f(popIn)}) translate(${f(-W * 0.5)}, ${f(-y)})" opacity="${f(fade)}">
            <rect x="20" y="${f(y - boxH * 0.5)}" width="${f(W - 40)}" height="${f(boxH)}" rx="11" fill="rgba(18, 17, 15, 0.88)" stroke="rgba(255,255,255,0.16)" stroke-width="1.3" />
            <rect x="20" y="${f(y - boxH * 0.5 + 8)}" width="4.5" height="${f(boxH - 16)}" rx="2" fill="${accent}" />
            ${lines.map((ln, i) => `<text x="${f(W * 0.5 + 2)}" y="${f(startY + i * 22)}" text-anchor="middle" fill="#FFF8EC" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="15" font-weight="700">${esc(ln)}</text>`).join("")}
          </g>
        `;
      }
    }
    return out;
  }

  function describe() {
    return {
      moods: Object.keys(MOODS),
      transitions: ["cut", "crossfade", "slideLeft", "slideRight", "slideUp", "whipPan", "zoom", "iris"],
      enters: ["none", "fade", "pop", "slideUp", "slideDown", "slideLeft", "slideRight", "drop", "zoomIn", "assemble"],
      exits: ["none", "fade", "pop", "slideUp", "slideDown", "slideLeft", "slideRight"],
      behaviors: ["float", "pulseGlow", "orbit", "spin", "shake", "slashX", "scanBeam", "shatter", "highlightBox"],
      particles: ["none", "dust", "bubbles", "sparks", "stars", "notes", "confetti", "rain", "snow", "zzz"],
      captionStyles: ["kinetic", "bold_pop", "title", "whisper"]
    };
  }

  C.registerFXPlugin({
    getMoodInk,
    renderBackdrop,
    renderAtmosphereBack,
    renderAtmosphereFront,
    renderScreenFX,
    renderParticles,
    wrapObjectWithFX,
    applyTransition,
    renderCaptions,
    describe
  });
})();