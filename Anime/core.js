(() => {
  "use strict";

  const DEG = Math.PI / 180;
  const clamp = (v, min, max) => Math.max(min, Math.min(max, v));
  const lerp = (a, b, t) => a + (b - a) * t;
  const smoothstep = (t) => t * t * (3 - 2 * t);
  const easeInOutCubic = (t) => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2);
  const easeOutCubic = (t) => 1 - Math.pow(1 - t, 3);
  const easeInCubic = (t) => t * t * t;
  const f = (n) => Number(Number(n).toFixed(2));

  function applyEase(t, name = "easeInOut") {
    const u = clamp(t, 0, 1);
    if (name === "linear") return u;
    if (name === "easeOut") return easeOutCubic(u);
    if (name === "easeIn") return easeInCubic(u);
    return easeInOutCubic(u);
  }

  function deepClone(obj) {
    if (obj === null || typeof obj !== "object") return obj;
    if (Array.isArray(obj)) {
      const len = obj.length;
      const arr = new Array(len);
      for (let i = 0; i < len; i++) arr[i] = deepClone(obj[i]);
      return arr;
    }
    const out = {};
    for (const k in obj) {
      if (Object.prototype.hasOwnProperty.call(obj, k)) out[k] = deepClone(obj[k]);
    }
    return out;
  }

  function deepMerge(target, source) {
    const out = deepClone(target);
    if (!source || typeof source !== "object") return out;
    for (const key of Object.keys(source)) {
      const val = source[key];
      if (val !== null && typeof val === "object" && !Array.isArray(val) && typeof out[key] === "object" && out[key] !== null && !Array.isArray(out[key])) {
        out[key] = deepMerge(out[key], val);
      } else {
        out[key] = deepClone(val);
      }
    }
    return out;
  }

  function lerpColor(c1, c2, t) {
    if (typeof c1 !== "string" || typeof c2 !== "string" || !c1.startsWith("#") || !c2.startsWith("#")) return t < 0.5 ? c1 : c2;
    const parse = (h) => {
      if (h.length === 4) h = "#" + h[1] + h[1] + h[2] + h[2] + h[3] + h[3];
      const n = parseInt(h.slice(1), 16);
      return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
    };
    try {
      const [r1, g1, b1] = parse(c1), [r2, g2, b2] = parse(c2);
      const r = Math.round(lerp(r1, r2, t)), g = Math.round(lerp(g1, g2, t)), b = Math.round(lerp(b1, b2, t));
      return "#" + ((1 << 24) + (r << 16) + (g << 8) + b).toString(16).slice(1);
    } catch { return t < 0.5 ? c1 : c2; }
  }

  function lerpState(a, b, t) {
    if (typeof a === "number" && typeof b === "number") return lerp(a, b, t);
    if (typeof a === "string" && typeof b === "string" && a.startsWith("#") && b.startsWith("#")) return lerpColor(a, b, t);
    if (typeof a !== typeof b || a === null || b === null) return t < 0.5 ? deepClone(a) : deepClone(b);
    if (Array.isArray(a) || Array.isArray(b)) return t < 0.5 ? deepClone(a) : deepClone(b);
    if (typeof a === "object") {
      const out = {};
      const keys = new Set([...Object.keys(a), ...Object.keys(b)]);
      for (const k of keys) {
        if (k in a && k in b) out[k] = lerpState(a[k], b[k], t);
        else out[k] = deepClone(k in b ? b[k] : a[k]);
      }
      return out;
    }
    return t < 0.5 ? a : b;
  }

  const vecAdd = (a, b) => ({ x: a.x + b.x, y: a.y + b.y });
  const vecSub = (a, b) => ({ x: a.x - b.x, y: a.y - b.y });
  const vecScale = (a, s) => ({ x: a.x * s, y: a.y * s });
  const vecNorm = (a) => {
    const l = Math.hypot(a.x, a.y) || 1;
    return { x: a.x / l, y: a.y / l };
  };

  function rotatePt(pt, deg, origin = { x: 0, y: 0 }) {
    const r = deg * DEG;
    const c = Math.cos(r), s = Math.sin(r);
    const dx = pt.x - origin.x, dy = pt.y - origin.y;
    return { x: origin.x + dx * c - dy * s, y: origin.y + dx * s + dy * c };
  }

  function solveTwoBoneIK(root, target, L1, L2, flip = false) {
    const dx = target.x - root.x;
    const dy = target.y - root.y;
    const maxReach = (L1 + L2) * 0.996;
    const minReach = Math.abs(L1 - L2) + 4;
    const dist = clamp(Math.hypot(dx, dy), minReach, maxReach);
    const baseAngle = Math.atan2(dy, dx);
    const cosA = clamp((L1 * L1 + dist * dist - L2 * L2) / (2 * L1 * dist), -1, 1);
    const angleA = Math.acos(cosA);
    const a1 = flip ? baseAngle + angleA : baseAngle - angleA;
    const joint = { x: root.x + Math.cos(a1) * L1, y: root.y + Math.sin(a1) * L1 };
    const end = { x: root.x + Math.cos(baseAngle) * dist, y: root.y + Math.sin(baseAngle) * dist };
    return { joint, end, angle1: a1 / DEG, angle2: Math.atan2(end.y - joint.y, end.x - joint.x) / DEG };
  }

  function makeCapsulePath(A, B, rA, rB) {
    const d = vecNorm(vecSub(B, A));
    const n = { x: -d.y, y: d.x };
    const a0 = vecAdd(A, vecScale(n, rA));
    const b0 = vecSub(A, vecScale(n, rA));
    const a1 = vecAdd(B, vecScale(n, rB));
    const b1 = vecSub(B, vecScale(n, rB));
    return [
      `M ${f(a0.x)} ${f(a0.y)}`,
      `L ${f(a1.x)} ${f(a1.y)}`,
      `A ${f(rB)} ${f(rB)} 0 0 0 ${f(b1.x)} ${f(b1.y)}`,
      `L ${f(b0.x)} ${f(b0.y)}`,
      `A ${f(rA)} ${f(rA)} 0 0 0 ${f(a0.x)} ${f(a0.y)} Z`
    ].join(" ");
  }

  function renderLimbTwoSegment(p0, p1, p2, r0, r1, r2, fillColor, inkColor, inkW, useTexture, extraPattern) {
    const seg1 = makeCapsulePath(p0, p1, r0, r1);
    const seg2 = makeCapsulePath(p1, p2, r1, r2);
    const d01 = vecNorm(vecSub(p1, p0));
    const d12 = vecNorm(vecSub(p2, p1));
    const cross = d01.x * d12.y - d01.y * d12.x;
    const bendMag = Math.abs(cross);

    let creaseSvg = "";
    if (bendMag > 0.25) {
      const n0 = { x: -d01.y, y: d01.x };
      const n2 = { x: -d12.y, y: d12.x };
      const avgN = vecNorm(vecAdd(n0, n2));
      const sign = cross > 0 ? 1 : -1;
      const creasePt = vecAdd(p1, vecScale(avgN, sign * r1 * 0.72));
      const tangent = vecNorm(vecSub(d12, d01));
      const cA = vecSub(creasePt, vecScale(tangent, r1 * 0.45));
      const cB = vecAdd(creasePt, vecScale(tangent, r1 * 0.45));
      creaseSvg = `<path d="M ${f(cA.x)} ${f(cA.y)} Q ${f(creasePt.x)} ${f(creasePt.y)} ${f(cB.x)} ${f(cB.y)}" fill="none" stroke="${inkColor}" stroke-width="${f(inkW * 0.7)}" stroke-linecap="round" opacity="0.8" />`;
    }

    const filterAttr = useTexture ? `filter="url(#pencilTooth)"` : "";
    const patFill = extraPattern ? `<path d="${seg1} ${seg2}" fill="${extraPattern}" />` : "";

    return `
      <g filter="url(#inkBleed)">
        <path d="${seg1}" fill="none" stroke="${inkColor}" stroke-width="${f(inkW * 2)}" stroke-linejoin="round" />
        <path d="${seg2}" fill="none" stroke="${inkColor}" stroke-width="${f(inkW * 2)}" stroke-linejoin="round" />
        <g ${filterAttr}>
          <path d="${seg1}" fill="${fillColor}" />
          <path d="${seg2}" fill="${fillColor}" />
          ${patFill}
        </g>
        ${creaseSvg}
      </g>
    `;
  }

  // =========================================================================
  // REGISTRIES & PLUGIN HOOKS (WAVE 2/4/5 PLUG RIGHT IN WITHOUT REWRITES)
  // =========================================================================
  const families = {};
  const scenePresets = {};
  const moviePresets = {};
  let fxPlugin = null;
  let exporterPlugin = null;

  function registerFamily(id, def) { families[id] = { id, ...def }; }
  function getFamily(id) { return families[id] || null; }
  function listFamilies() { return Object.values(families); }

  function registerScenePreset(id, def) { scenePresets[id] = { id, ...def }; }
  function getScenePreset(id) { return scenePresets[id] || null; }
  function listScenePresets() { return Object.values(scenePresets); }

  function registerMoviePreset(id, def) { moviePresets[id] = { id, ...def }; }
  function getMoviePreset(id) { return moviePresets[id] || null; }
  function listMoviePresets() { return Object.values(moviePresets); }

  function registerFXPlugin(plugin) { fxPlugin = plugin; }
  function getFXPlugin() { return fxPlugin; }

  function registerExporterPlugin(plugin) { exporterPlugin = plugin; }
  function getExporterPlugin() { return exporterPlugin; }

  // =========================================================================
  // MULTILINGUAL PIXEL-ACCURATE TEXT WRAPPER (ETHIOPIC / LATIN / MIXED)
  // =========================================================================
  let measureCtx = null;
  const textWrapCache = new Map();
  function getMeasureCtx() {
    if (!measureCtx) {
      const c = document.createElement("canvas");
      measureCtx = c.getContext("2d");
    }
    return measureCtx;
  }

  function wrapTextCanvas(text, maxPx = 175, fontCss = "700 13px 'Noto Sans Ethiopic', Inter, sans-serif", maxLines = 4) {
    const raw = String(text ?? "").trim();
    if (!raw) return [""];
    const cacheKey = `${raw}|${maxPx}|${fontCss}|${maxLines}`;
    const cached = textWrapCache.get(cacheKey);
    if (cached) return cached;
    const finish = (res) => {
      if (textWrapCache.size > 350) textWrapCache.clear();
      textWrapCache.set(cacheKey, res);
      return res;
    };
    const ctx = getMeasureCtx();
    ctx.font = fontCss;
    const words = raw.split(/\s+/);
    const lines = [];
    let cur = "";

    const pushOrEllipsize = (txt) => {
      if (lines.length < maxLines) lines.push(txt);
    };

    for (let i = 0; i < words.length; i++) {
      const w = words[i];
      const test = cur ? cur + " " + w : w;
      if (ctx.measureText(test).width <= maxPx) {
        cur = test;
      } else {
        if (cur) {
          if (lines.length === maxLines - 1) {
            let trimmed = cur;
            while (trimmed.length > 2 && ctx.measureText(trimmed + "…").width > maxPx) {
              trimmed = trimmed.slice(0, -1);
            }
            lines.push(trimmed + "…");
            return finish(lines);
          }
          pushOrEllipsize(cur);
          cur = w;
        } else {
          // Single very long word: slice cleanly by glyph
          let slice = "";
          for (const ch of w) {
            if (ctx.measureText(slice + ch).width > maxPx && slice.length > 0) {
              pushOrEllipsize(slice);
              slice = ch;
              if (lines.length >= maxLines) return finish(lines);
            } else {
              slice += ch;
            }
          }
          cur = slice;
        }
      }
    }
    if (cur && lines.length < maxLines) lines.push(cur);
    return finish(lines.length > 0 ? lines : [""]);
  }

  // =========================================================================
  // STAGE METRICS, CAMERA KEYFRAMES & TIMED OBJECT CUES
  // =========================================================================
  function getStageMetrics(cfg, aspectOverride = "auto") {
    const rawAspect = aspectOverride !== "auto"
      ? aspectOverride
      : (cfg?.aspect || (Array.isArray(cfg?.scenes) ? "9:16" : "classic"));
    if (rawAspect === "9:16") {
      return { aspect: "9:16", width: 390, height: 693, defaultCamX: 195, defaultCamY: 320, exportW: 1080, exportH: 1920 };
    }
    return { aspect: "classic", width: 390, height: 500, defaultCamX: 195, defaultCamY: 250, exportW: 780, exportH: 1000 };
  }

  function evaluateCamera(camCfg, progress01, localT, metrics, solvedById = null) {
    const resolveFollowPt = (src, fallbackX, fallbackY) => {
      let x = src?.x ?? fallbackX;
      let y = src?.y ?? fallbackY;
      if (src?.follow && solvedById) {
        const fId = typeof src.follow === "string" ? src.follow : src.follow.target;
        const offX = typeof src.follow === "object" ? (src.follow.offsetX ?? 0) : (src.offsetX ?? 0);
        const offY = typeof src.follow === "object" ? (src.follow.offsetY ?? -45) : (src.offsetY ?? -45);
        const fX = typeof src.follow === "object" ? (src.follow.followX !== false) : true;
        const fY = typeof src.follow === "object" ? (src.follow.followY !== false) : true;
        const tSolved = solvedById[fId];
        const pt = tSolved?.rootPos || tSolved?.chestPos;
        if (pt) {
          if (fX) x = pt.x + offX;
          if (fY) y = pt.y + offY;
        }
      }
      return { x, y };
    };

    const topPt = resolveFollowPt(camCfg, metrics.defaultCamX, metrics.defaultCamY);
    const base = {
      x: topPt.x,
      y: topPt.y,
      zoom: camCfg?.zoom ?? 1,
      rotation: camCfg?.rotation ?? 0,
      shake: camCfg?.shake ?? 0
    };

    if (Array.isArray(camCfg?.keyframes) && camCfg.keyframes.length >= 1) {
      const kfs = [...camCfg.keyframes].sort((a, b) => (a.at ?? 0) - (b.at ?? 0));
      if (progress01 <= (kfs[0].at ?? 0)) {
        const p0 = resolveFollowPt(kfs[0], base.x, base.y);
        Object.assign(base, kfs[0], p0);
      } else if (progress01 >= (kfs[kfs.length - 1].at ?? 1)) {
        const pLast = resolveFollowPt(kfs[kfs.length - 1], base.x, base.y);
        Object.assign(base, kfs[kfs.length - 1], pLast);
      } else {
        for (let i = 0; i < kfs.length - 1; i++) {
          const k0 = kfs[i], k1 = kfs[i + 1];
          const t0 = k0.at ?? 0, t1 = k1.at ?? 1;
          if (progress01 >= t0 && progress01 <= t1) {
            const u = applyEase((progress01 - t0) / Math.max(0.0001, t1 - t0), k1.ease || "easeInOut");
            const p0 = resolveFollowPt(k0, base.x, base.y);
            const p1 = resolveFollowPt(k1, base.x, base.y);
            base.x = lerp(p0.x, p1.x, u);
            base.y = lerp(p0.y, p1.y, u);
            const z0 = k0.zoom ?? base.zoom;
            const z1 = k1.zoom ?? base.zoom;
            base.zoom = (!k1.linearZoom && z0 > 0.01 && z1 > 0.01)
              ? Math.exp(lerp(Math.log(z0), Math.log(z1), u))
              : lerp(z0, z1, u);
            base.rotation = lerp(k0.rotation ?? 0, k1.rotation ?? 0, u);
            base.shake = lerp(k0.shake ?? 0, k1.shake ?? 0, u);
            break;
          }
        }
      }
    }

    if (base.shake > 0.01) {
      base.x += Math.sin(localT * 43.1) * base.shake * 5;
      base.y += Math.cos(localT * 37.7) * base.shake * 4;
      base.rotation += Math.sin(localT * 29.3) * base.shake * 1.4;
    }
    return base;
  }

  function evaluateObjectCues(objCfg, localT, resolveFn) {
    if (!Array.isArray(objCfg?.cues) || objCfg.cues.length === 0) {
      return resolveFn(objCfg);
    }
    const cues = [...objCfg.cues].sort((a, b) => (a.at ?? 0) - (b.at ?? 0));
    let curObj = deepClone(objCfg);
    let currentState = resolveFn(curObj);

    for (const cue of cues) {
      const cueAt = cue.at ?? 0;
      const tweenDur = Math.max(0.001, cue.tween ?? 0.35);
      if (localT < cueAt) break;

      const nextObj = deepMerge(curObj, cue.patch || {});
      if (curObj.opacity === undefined && nextObj.opacity !== undefined) curObj.opacity = 1;
      if (nextObj.opacity === undefined && curObj.opacity !== undefined) nextObj.opacity = 1;
      const nextState = resolveFn(nextObj);

      if (localT < cueAt + tweenDur && cue.tween > 0) {
        const u = easeInOutCubic(clamp((localT - cueAt) / tweenDur, 0, 1));
        return {
          fam: nextState.fam,
          state: lerpState(currentState.state, nextState.state, u),
          obj: lerpState(curObj, nextObj, u)
        };
      }
      curObj = nextObj;
      currentState = nextState;
    }
    return { ...currentState, obj: curObj };
  }
  // =========================================================================
  // UNIVERSAL "HOLD ME HERE" GRIP BRIDGE TRANSFORM
  // =========================================================================
  function computeAttachedTransform(objCfg, anchor, defaultGrip = null) {
    const grip = objCfg?.grip || defaultGrip || { x: 0, y: 0, angle: 0 };
    const off = objCfg?.attachOffset || {};
    const baseScale = objCfg?.root?.scale ?? 1;
    const followScale = objCfg?.attachScale !== false;
    const finalScale = baseScale * (followScale ? (anchor.scale ?? 1) : 1);
    const followRot = objCfg?.followRotation !== false;
    const flipSign = objCfg?.root?.flipX ? -1 : 1;
    const sideFlip = (anchor.side === "L" && grip.flipWithHand !== false) ? -1 : 1;
    const gripAngle = (grip.angle || 0) * sideFlip;
    const totalRot = (followRot ? (anchor.angle || 0) : 0) + (objCfg?.root?.rotation || 0) + gripAngle + (off.angle || 0);

    const gx = (grip.x || 0) * finalScale * flipSign * sideFlip;
    const gy = (grip.y || 0) * finalScale;
    const rotG = rotatePt({ x: gx, y: gy }, totalRot, { x: 0, y: 0 });

    const targetX = anchor.x + (off.x || 0) * (anchor.scale ?? 1);
    const targetY = anchor.y + (off.y || 0) * (anchor.scale ?? 1);

    return {
      x: targetX - rotG.x,
      y: targetY - rotG.y,
      rotation: totalRot,
      scale: finalScale
    };
  }

  // =========================================================================
  // SCENE BACKDROP RENDERER (PAPER GROUND + MOTION LINES)
  // =========================================================================
  function renderSceneBackdrop(scene, focusObjectSolved, isSingleMode, moodInk = "#24211F", cam = null, metrics = null, localT = 0) {
    let html = "";
    const ink = scene?.inkColor || moodInk || "#24211F";
    let groundOp = scene?.groundOpacity ?? 1;
    if (scene?.groundUntil !== undefined && localT > scene.groundUntil) {
      const fadeD = Math.max(0.05, scene.groundFadeDuration ?? 1.2);
      groundOp *= clamp(1 - (localT - scene.groundUntil) / fadeD, 0, 1);
    }
    if (scene?.showGroundLine && groundOp > 0.01) {
      if (groundOp < 0.995) html += `<g opacity="${f(groundOp)}">`;
      const gy = scene.groundY ?? 444;
      const wHalf = ((metrics?.width || 390) / Math.max(0.12, cam?.zoom || 1)) * 0.8 + 900;
      const minX = (cam?.x ?? 195) - wHalf;
      const maxX = (cam?.x ?? 195) + wHalf;
      const singleFade = isSingleMode && focusObjectSolved?.fadeBottom && focusObjectSolved?.rootPos;
      if (singleFade) {
        html += `
          <path d="M ${f(minX)} ${f(gy)} L ${f(focusObjectSolved.rootPos.x - 94)} ${f(gy)}" fill="none" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" />
          <path d="M ${f(focusObjectSolved.rootPos.x + 88)} ${f(gy)} L ${f(maxX)} ${f(gy)}" fill="none" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" />
        `;
      } else {
        html += `<path d="M ${f(minX)} ${f(gy)} L ${f(maxX)} ${f(gy)}" fill="none" stroke="${ink}" stroke-width="2.4" stroke-linecap="round" />`;
        if (scene?.showGroundMarks) {
          const step = 120;
          const startMark = Math.floor(minX / step) * step;
          for (let gx = startMark; gx <= maxX; gx += step) {
            html += `<line x1="${f(gx)}" y1="${f(gy + 10)}" x2="${f(gx + 16)}" y2="${f(gy + 10)}" stroke="${ink}" stroke-width="1.6" stroke-linecap="round" opacity="0.32" />`;
            html += `<circle cx="${f(gx + 54)}" cy="${f(gy + 16)}" r="1.8" fill="${ink}" opacity="0.24" />`;
          }
        }
      }
      if (scene.prop === "stool" && focusObjectSolved?.pelvisPos) {
        const s = focusObjectSolved.scale || 1;
        const sx = focusObjectSolved.pelvisPos.x - 4 * s;
        const sy = focusObjectSolved.pelvisPos.y + 15 * s;
        html += `
          <path d="M ${f(sx - 20 * s)} ${f(sy + 7 * s)} L ${f(sx - 27 * s)} ${f(gy)}" fill="none" stroke="${ink}" stroke-width="4.2" stroke-linecap="round" />
          <path d="M ${f(sx + 20 * s)} ${f(sy + 7 * s)} L ${f(sx + 27 * s)} ${f(gy)}" fill="none" stroke="${ink}" stroke-width="4.2" stroke-linecap="round" />
          <line x1="${f(sx - 24 * s)}" y1="${f(lerp(sy + 7 * s, gy, 0.55))}" x2="${f(sx + 24 * s)}" y2="${f(lerp(sy + 7 * s, gy, 0.55))}" stroke="${ink}" stroke-width="3.2" stroke-linecap="round" />
          <rect x="${f(sx - 28 * s)}" y="${f(sy)}" width="${f(56 * s)}" height="${f(9 * s)}" rx="3.5" fill="#9E7B56" stroke="${ink}" stroke-width="2.6" />
        `;
      }
      if (groundOp < 0.995) html += `</g>`;
    }

    const motion = scene?.motionLines || "none";
    if (motion === "rightSwoosh") {
      html += `
        <path d="M 258 304 C 299 315, 344 313, 390 293" fill="none" stroke="${ink}" stroke-width="2.3" stroke-linecap="round" />
        <path d="M 304 340 C 336 344, 365 339, 390 329" fill="none" stroke="${ink}" stroke-width="1.9" stroke-linecap="round" />
      `;
    } else if (motion === "speedLines" && focusObjectSolved?.chestPos) {
      const cy = focusObjectSolved.chestPos.y;
      const cx = focusObjectSolved.chestPos.x;
      html += `
        <path d="M ${f(cx - 165)} ${f(cy - 30)} L ${f(cx - 75)} ${f(cy - 30)}" stroke="${ink}" stroke-width="2.2" stroke-linecap="round" />
        <path d="M ${f(cx - 180)} ${f(cy + 15)} L ${f(cx - 95)} ${f(cy + 15)}" stroke="${ink}" stroke-width="2.6" stroke-linecap="round" />
        <path d="M ${f(cx - 150)} ${f(cy + 65)} L ${f(cx - 85)} ${f(cy + 65)}" stroke="${ink}" stroke-width="2.0" stroke-linecap="round" />
      `;
    } else if (motion === "actionBurst" && focusObjectSolved?.headCenter) {
      const hx = focusObjectSolved.headCenter.x, hy = focusObjectSolved.headCenter.y;
      const s = focusObjectSolved.scale || 1;
      for (let a = 0; a < 360; a += 30) {
        const rad = a * DEG;
        html += `<line x1="${f(hx + Math.cos(rad) * 105 * s)}" y1="${f(hy + Math.sin(rad) * 105 * s)}" x2="${f(hx + Math.cos(rad) * 138 * s)}" y2="${f(hy + Math.sin(rad) * 138 * s)}" stroke="${ink}" stroke-width="2.1" stroke-linecap="round" />`;
      }
    }
    return html;
  }

  // =========================================================================
  // BUILT-IN OFFLINE GIF89a & ZIP EXPORTERS
  // =========================================================================
  function buildMedianCutPalette(samples, maxColors = 256) {
    let buckets = [samples];
    while (buckets.length < maxColors) {
      let bestIdx = -1, bestRange = -1, bestCh = 0;
      for (let i = 0; i < buckets.length; i++) {
        const b = buckets[i];
        if (b.length < 2) continue;
        for (let ch = 0; ch < 3; ch++) {
          let mn = 255, mx = 0;
          for (let j = 0; j < b.length; j++) {
            const v = b[j][ch];
            if (v < mn) mn = v;
            if (v > mx) mx = v;
          }
          if (mx - mn > bestRange) { bestRange = mx - mn; bestIdx = i; bestCh = ch; }
        }
      }
      if (bestIdx === -1 || bestRange === 0) break;
      const target = buckets.splice(bestIdx, 1)[0];
      target.sort((a, b) => a[bestCh] - b[bestCh]);
      const mid = target.length >> 1;
      buckets.push(target.slice(0, mid), target.slice(mid));
    }

    const palette = new Uint8Array(256 * 3);
    const count = Math.min(256, buckets.length);
    for (let i = 0; i < count; i++) {
      const b = buckets[i];
      let r = 0, g = 0, bl = 0;
      for (let j = 0; j < b.length; j++) { r += b[j][0]; g += b[j][1]; bl += b[j][2]; }
      const n = b.length || 1;
      palette[i * 3] = Math.round(r / n);
      palette[i * 3 + 1] = Math.round(g / n);
      palette[i * 3 + 2] = Math.round(bl / n);
    }
    return { palette, count };
  }

  function encodeGif89a(framesRgba, width, height, delayCs) {
    const samples = [];
    const sampleFrames = framesRgba.length > 1 ? [framesRgba[0], framesRgba[framesRgba.length >> 1]] : [framesRgba[0]];
    for (const fr of sampleFrames) {
      for (let i = 0; i < fr.length; i += 16) samples.push([fr[i], fr[i + 1], fr[i + 2]]);
    }
    const { palette, count } = buildMedianCutPalette(samples, 256);
    const lut = new Uint8Array(32768);
    const mapPixel = (r, g, b) => {
      const key = ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
      const cached = lut[key];
      if (cached) return cached - 1;
      let best = 0, bestD = 1e9;
      for (let i = 0; i < count; i++) {
        const dr = r - palette[i * 3], dg = g - palette[i * 3 + 1], db = b - palette[i * 3 + 2];
        const d = dr * dr + dg * dg + db * db;
        if (d < bestD) { bestD = d; best = i; }
      }
      lut[key] = best + 1;
      return best;
    };

    const out = [];
    const pushBytes = (...arr) => { for (const x of arr) out.push(x & 0xff); };
    const pushU16 = (v) => { out.push(v & 0xff, (v >> 8) & 0xff); };
    const pushStr = (s) => { for (let i = 0; i < s.length; i++) out.push(s.charCodeAt(i)); };

    pushStr("GIF89a");
    pushU16(width); pushU16(height);
    pushBytes(0xF7, 0x00, 0x00);
    for (let i = 0; i < 768; i++) out.push(palette[i]);

    pushBytes(0x21, 0xFF, 0x0B);
    pushStr("NETSCAPE2.0");
    pushBytes(0x03, 0x01, 0x00, 0x00, 0x00);

    const HASH = 5003;
    const keys = new Int32Array(HASH);
    const codes = new Int32Array(HASH);

    for (const rgba of framesRgba) {
      pushBytes(0x21, 0xF9, 0x04, 0x04);
      pushU16(delayCs);
      pushBytes(0x00, 0x00);

      pushBytes(0x2C);
      pushU16(0); pushU16(0); pushU16(width); pushU16(height);
      pushBytes(0x00, 0x08);

      const pixels = new Uint8Array(width * height);
      for (let p = 0, q = 0; p < pixels.length; p++, q += 4) {
        pixels[p] = mapPixel(rgba[q], rgba[q + 1], rgba[q + 2]);
      }

      const compressed = [];
      let bitBuf = 0, bitCount = 0;
      const writeBits = (code, bits) => {
        bitBuf |= code << bitCount;
        bitCount += bits;
        while (bitCount >= 8) {
          compressed.push(bitBuf & 0xff);
          bitBuf >>= 8;
          bitCount -= 8;
        }
      };

      const clearCode = 256, eoiCode = 257;
      let nextCode = 258, codeSize = 9;
      keys.fill(-1);
      writeBits(clearCode, codeSize);

      let ent = pixels[0];
      for (let i = 1; i < pixels.length; i++) {
        const c = pixels[i];
        const fcode = (ent << 8) | c;
        let h = ((c << 4) ^ ent) % HASH;
        if (h < 0) h += HASH;
        let found = false;
        while (keys[h] !== -1) {
          if (keys[h] === fcode) { ent = codes[h]; found = true; break; }
          h = (h + 1) % HASH;
        }
        if (!found) {
          writeBits(ent, codeSize);
          if (nextCode < 4096) {
            keys[h] = fcode;
            codes[h] = nextCode++;
            if (nextCode > (1 << codeSize) && codeSize < 12) codeSize++;
          } else {
            writeBits(clearCode, codeSize);
            nextCode = 258;
            codeSize = 9;
            keys.fill(-1);
          }
          ent = c;
        }
      }
      writeBits(ent, codeSize);
      writeBits(eoiCode, codeSize);
      if (bitCount > 0) compressed.push(bitBuf & 0xff);

      for (let i = 0; i < compressed.length; i += 255) {
        const chunk = Math.min(255, compressed.length - i);
        out.push(chunk);
        for (let j = 0; j < chunk; j++) out.push(compressed[i + j]);
      }
      out.push(0x00);
    }

    out.push(0x3B);
    return new Blob([new Uint8Array(out)], { type: "image/gif" });
  }

  function svgXmlToBase64Url(xml) {
    const bytes = new TextEncoder().encode(xml);
    let bin = "";
    const chunk = 0x8000;
    for (let i = 0; i < bytes.length; i += chunk) {
      bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
    }
    return "data:image/svg+xml;base64," + btoa(bin);
  }

  function cleanSvgXmlForRaster(svgEl, keepSoftFx = false) {
    let xml = new XMLSerializer().serializeToString(svgEl)
      .replace(/<rect\b[^>]*paperGrain[^>]*>(?:<\/rect>)?/gi, "");
    if (!keepSoftFx) {
      xml = xml.replace(/\sfilter="url\(#(?:inkBleed|pencilTooth|paperGrain|softWash|neonGlow)\)"/gi, "");
    }
    if (!/xmlns=/.test(xml.slice(0, 180))) {
      xml = xml.replace("<svg", '<svg xmlns="http://www.w3.org/2000/svg"');
    }
    return xml;
  }

  function loadSvgImageWithTimeout(src, W, H, timeoutMs = 8000, label = "SVG") {
    return new Promise((resolve, reject) => {
      const img = new Image();
      img.width = W;
      img.height = H;
      const timer = setTimeout(() => reject(new Error(`${label} timed out after ${timeoutMs}ms`)), timeoutMs);
      img.onload = () => { clearTimeout(timer); resolve(img); };
      img.onerror = () => { clearTimeout(timer); reject(new Error(`${label} failed to decode`)); };
      img.src = src;
    });
  }

  async function rasterizeXmlFrames(xmlFrames, W, H, bgHex = "#FCF7EE", onProgress = null) {
    const canvas = document.createElement("canvas");
    canvas.width = W; canvas.height = H;
    const ctx = canvas.getContext("2d", { alpha: false, willReadFrequently: true });
    const out = [];
    for (let i = 0; i < xmlFrames.length; i++) {
      const xml = xmlFrames[i];
      let img;
      try {
        img = await loadSvgImageWithTimeout(svgXmlToBase64Url(xml), W, H, 8000, `Frame ${i + 1} (data-url)`);
      } catch (dataErr) {
        const blob = new Blob([xml], { type: "image/svg+xml;charset=utf-8" });
        const url = URL.createObjectURL(blob);
        try {
          img = await loadSvgImageWithTimeout(url, W, H, 6000, `Frame ${i + 1} (blob-url)`);
        } catch (blobErr) {
          throw new Error(`Frame ${i + 1}/${xmlFrames.length} raster error: ${dataErr.message} | fallback: ${blobErr.message}`);
        } finally {
          URL.revokeObjectURL(url);
        }
      }
      if (img.decode) { try { await img.decode(); } catch {} }
      ctx.fillStyle = bgHex;
      ctx.fillRect(0, 0, W, H);
      ctx.drawImage(img, 0, 0, W, H);
      out.push(new Uint8ClampedArray(ctx.getImageData(0, 0, W, H).data));
      if (onProgress) onProgress(i + 1, xmlFrames.length);
      if (i % 2 === 1) await new Promise(r => setTimeout(r, 0));
    }
    return out;
  }

  let gifencCachedMod = undefined;
  async function loadGifencFast(timeoutMs = 1600) {
    if (gifencCachedMod !== undefined) return gifencCachedMod;
    const raceImport = (url) => Promise.race([
      import(url),
      new Promise((_, rej) => setTimeout(() => rej(new Error("CDN timeout")), timeoutMs))
    ]);
    try { gifencCachedMod = await raceImport("https://cdn.jsdelivr.net/npm/gifenc@1.0.3/dist/gifenc.esm.js"); }
    catch {
      try { gifencCachedMod = await raceImport("https://unpkg.com/gifenc@1.0.3/dist/gifenc.esm.js"); }
      catch { gifencCachedMod = null; }
    }
    return gifencCachedMod;
  }

  async function encodeFramesToGifBlob(frames, W, H, delayCs, onProgress = null) {
    const mod = await loadGifencFast(1600);
    if (mod) {
      try {
        const { GIFEncoder, quantize, applyPalette } = mod;
        const gif = GIFEncoder();
        const delayMs = delayCs * 10;
        for (let i = 0; i < frames.length; i++) {
          const rgba = frames[i];
          const palette = quantize(rgba, 256);
          gif.writeFrame(applyPalette(rgba, palette), W, H, { palette, delay: delayMs, repeat: 0 });
          if (onProgress) onProgress(i + 1, frames.length);
          await new Promise(r => setTimeout(r, 0));
        }
        gif.finish();
        return new Blob([gif.bytes()], { type: "image/gif" });
      } catch {}
    }
    if (onProgress) onProgress(1, frames.length);
    await new Promise(r => setTimeout(r, 0));
    const blob = encodeGif89a(frames, W, H, delayCs);
    if (onProgress) onProgress(frames.length, frames.length);
    return blob;
  }

  function createGifWorkerPool(size) {
    const workerCode = `
      let gifencMod = null;
      async function loadGifenc() {
        if (gifencMod) return gifencMod;
        try { gifencMod = await import("https://cdn.jsdelivr.net/npm/gifenc@1.0.3/dist/gifenc.esm.js"); }
        catch { gifencMod = await import("https://unpkg.com/gifenc@1.0.3/dist/gifenc.esm.js"); }
        return gifencMod;
      }
      ${buildMedianCutPalette.toString()}
      ${encodeGif89a.toString()}
      self.onmessage = async (e) => {
        const { id, buffers, width, height, delayCs } = e.data;
        const frames = buffers.map(b => new Uint8ClampedArray(b));
        try {
          let bytes;
          try {
            const { GIFEncoder, quantize, applyPalette } = await loadGifenc();
            const gif = GIFEncoder();
            const delayMs = delayCs * 10;
            for (let i = 0; i < frames.length; i++) {
              const pal = quantize(frames[i], 256);
              gif.writeFrame(applyPalette(frames[i], pal), width, height, { palette: pal, delay: delayMs, repeat: 0 });
            }
            gif.finish();
            bytes = gif.bytes();
          } catch {
            const blob = encodeGif89a(frames, width, height, delayCs);
            bytes = new Uint8Array(await blob.arrayBuffer());
          }
          self.postMessage({ id, bytes: bytes.buffer }, [bytes.buffer]);
        } catch (err) {
          self.postMessage({ id, error: err.message || "Worker encode failed" });
        }
      };
    `;
    const blob = new Blob([workerCode], { type: "text/javascript" });
    const url = URL.createObjectURL(blob);
    const workers = [];
    for (let i = 0; i < size; i++) workers.push(new Worker(url, { type: "module" }));
    return {
      workers,
      dispose() {
        workers.forEach(w => w.terminate());
        URL.revokeObjectURL(url);
      }
    };
  }

  function buildZipBlob(entries) {
    const crcTable = new Uint32Array(256);
    for (let i = 0; i < 256; i++) {
      let c = i;
      for (let k = 0; k < 8; k++) c = (c & 1) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
      crcTable[i] = c >>> 0;
    }
    const crc32 = (bytes) => {
      let c = 0xFFFFFFFF;
      for (let i = 0; i < bytes.length; i++) c = crcTable[(c ^ bytes[i]) & 0xFF] ^ (c >>> 8);
      return (c ^ 0xFFFFFFFF) >>> 0;
    };

    const encoder = new TextEncoder();
    const localParts = [];
    const centralParts = [];
    let offset = 0;

    for (const entry of entries) {
      const nameBytes = encoder.encode(entry.name);
      const data = entry.bytes;
      const crc = crc32(data);
      const size = data.length;

      const lfh = new Uint8Array(30 + nameBytes.length);
      const lv = new DataView(lfh.buffer);
      lv.setUint32(0, 0x04034b50, true);
      lv.setUint16(4, 20, true);
      lv.setUint16(6, 0x0800, true);
      lv.setUint32(14, crc, true);
      lv.setUint32(18, size, true);
      lv.setUint32(22, size, true);
      lv.setUint16(26, nameBytes.length, true);
      lfh.set(nameBytes, 30);

      const cdh = new Uint8Array(46 + nameBytes.length);
      const cv = new DataView(cdh.buffer);
      cv.setUint32(0, 0x02014b50, true);
      cv.setUint16(4, 20, true);
      cv.setUint16(6, 20, true);
      cv.setUint16(8, 0x0800, true);
      cv.setUint32(16, crc, true);
      cv.setUint32(20, size, true);
      cv.setUint32(24, size, true);
      cv.setUint16(28, nameBytes.length, true);
      cv.setUint32(42, offset, true);
      cdh.set(nameBytes, 46);

      localParts.push(lfh, data);
      centralParts.push(cdh);
      offset += lfh.length + size;
    }

    const cdSize = centralParts.reduce((s, p) => s + p.length, 0);
    const eocd = new Uint8Array(22);
    const ev = new DataView(eocd.buffer);
    ev.setUint32(0, 0x06054b50, true);
    ev.setUint16(8, entries.length, true);
    ev.setUint16(10, entries.length, true);
    ev.setUint32(12, cdSize, true);
    ev.setUint32(16, offset, true);

    return new Blob([...localParts, ...centralParts, eocd], { type: "application/zip" });
  }

  function exportManifest() {
    const outFamilies = {};
    for (const fam of listFamilies()) {
      outFamilies[fam.id] = {
        label: fam.label,
        blueprintKey: fam.blueprintKey,
        blueprints: Object.values(fam.blueprints).map(b => ({ id: b.id, name: b.name })),
        presets: Object.keys(fam.presets || {})
      };
    }
    const fxCap = fxPlugin?.describe ? fxPlugin.describe() : {
      moods: ["paper", "warm_dorm", "noir", "underwater", "blueprint", "sunrise", "mind_space"],
      transitions: ["cut", "crossfade", "slideLeft", "slideUp", "whipPan", "zoom", "iris"],
      enters: ["none", "fade", "pop", "slideUp", "slideDown", "slideLeft", "slideRight", "drop", "assemble"],
      behaviors: ["float", "pulseGlow", "orbit", "shatter", "slashX", "scanBeam", "assemble", "shake"],
      particles: ["dust", "bubbles", "sparks", "snow", "confetti", "notes", "stars"]
    };
    return {
      engine: "Anime Director Studio — Script-to-Movie Engine",
      stages: {
        "9:16": { width: 390, height: 693, groundY: 460, exportResolution: "1080x1920" },
        classic: { width: 390, height: 500, groundY: 444, exportResolution: "780x1000" }
      },
      howToDirectMovie: {
        title: "My Scripted Movie",
        aspect: "9:16",
        scenes: [
          {
            id: "s1",
            name: "Scene 1",
            duration: 6.0,
            mood: "warm_dorm",
            transition: { type: "crossfade", duration: 0.5 },
            lighting: { vignette: 0.35, spotlight: { x: 195, y: 280, r: 170, intensity: 0.55 } },
            particles: { preset: "dust", count: 16 },
            camera: { keyframes: [{ at: 0, x: 195, y: 310, zoom: 0.88 }, { at: 1, x: 195, y: 290, zoom: 1.02 }] },
            captions: [{ from: 0.3, to: 5.5, text: "Amharic or English caption", style: "kinetic", y: 590 }],
            scene: { showGroundLine: true, groundY: 460 },
            objects: [
              {
                id: "hero", family: "character", character: "artist", preset: "thinking",
                enter: { type: "pop", duration: 0.45 },
                cues: [{ at: 2.5, patch: { preset: "laughing" }, tween: 0.4 }],
                behaviors: [{ type: "pulseGlow", color: "#F5D076" }],
                root: { x: 195, y: 330, scale: 0.9 }, z: 2
              }
            ]
          }
        ]
      },
      fxCapabilities: fxCap,
      oneTakeCinema: {
        cameraFollow: "Set camera.follow: 'charId' (or { target, offsetX, offsetY }) at scene camera level or inside camera.keyframes for tracking shots.",
        exponentialZoom: "Camera zoom interpolates exponentially by default for smooth macro-to-wide pull-backs (e.g. zoom 5.4 -> 0.85).",
        orbit3d: "Set orbit3d: { centerTarget, rx, ry, speed, startAngle, baseZ, zSpan, perspective, faceCenter, alignAt, alignDuration, alignX, alignY, alignScale, alignZ } on any object to revolve in true 3D depth behind & in front of characters.",
        parallax: "Set parallax: 0.45 (background) or 1.25 (foreground) on any object for 2.5D depth during camera pans.",
        lifespans: "Set from: seconds, to: seconds on objects so items enter and exit cleanly mid-take without slowing mobile playback.",
        moodCues: "Set moodCues: [{ at: 6.0, mood: 'noir', tween: 1.5 }] on a scene to morph sky & ink mid-take.",
        interactions: "Set interaction: { type: 'handshake|highFive|hug|debate|argue|nag|punch', partner: 'charB' } on any character."
      },
      gripBridge: {
        carryMode: "Set attachTo: 'charId', attachSlot: 'handR' or 'handL' on any object, plus optional grip: { x, y, angle } for its handle offset.",
        reachMode: "Set armR: { grab: { target: 'objId', slot: 'wheel|grip|collar|head', handPose: 'fist|open' } } on any character."
      },
      families: outFamilies,
      scenePresets: listScenePresets().map(s => s.id),
      moviePresets: listMoviePresets().map(m => m.id)
    };
  }

  // Built-in Demo Movie Preset so Wave 1 timeline works immediately
  registerMoviePreset("demoDirectorReel", {
    name: "Movie: Director Demo (3 Scenes)",
    state: {
      title: "Director Studio Demo",
      aspect: "9:16",
      scenes: [
        {
          id: "demo_1",
          name: "1. The Dilemma",
          duration: 4.5,
          mood: "noir",
          lighting: { vignette: 0.42, spotlight: { x: 195, y: 280, r: 165, intensity: 0.65 } },
          particles: { preset: "dust", count: 14 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 315, zoom: 0.86 },
              { at: 1, x: 195, y: 275, zoom: 1.02, ease: "easeOut" }
            ]
          },
          captions: [
            { from: 0.2, to: 4.2, text: "አንድ ጥያቄ ሁሉንም ነገር ይቀይራል...", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_think", family: "character", character: "detective", preset: "thinking",
              enter: { type: "fade", duration: 0.45 },
              cues: [{ at: 2.3, patch: { preset: "shocked" }, tween: 0.35 }],
              root: { x: 195, y: 330, scale: 0.92 }, z: 2
            },
            {
              id: "q_bubble", family: "explainer", blueprint: "bubble", preset: "float",
              enter: { type: "pop", duration: 0.4, delay: 0.4 },
              root: { x: 255, y: 145, scale: 0.88 },
              content: { text: "Why?", bubbleStyle: "thought", tailDir: "left" }, z: 3
            }
          ]
        },
        {
          id: "demo_2",
          name: "2. The Idea",
          duration: 4.5,
          mood: "sunrise",
          transition: { type: "crossfade", duration: 0.55 },
          particles: { preset: "sparks", count: 18 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 295, zoom: 0.9 },
              { at: 1, x: 195, y: 295, zoom: 0.98 }
            ]
          },
          captions: [
            { from: 0.3, to: 4.2, text: "ሃሳቡ ሲበራ — ሙሉ ታሪኩ ይቀጥላል!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_idea", family: "character", character: "artist", preset: "waving",
              enter: { type: "slideUp", duration: 0.45 },
              root: { x: 140, y: 318, scale: 0.88 }, z: 2
            },
            {
              id: "bulb_icon", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#FFE885" }],
              root: { x: 278, y: 225, scale: 1.05 },
              content: { iconType: "lightbulb" }, z: 3
            }
          ]
        },
        {
          id: "demo_3",
          name: "3. Action!",
          duration: 4.5,
          mood: "paper",
          transition: { type: "slideLeft", duration: 0.45 },
          camera: { x: 195, y: 290, zoom: 0.9 },
          captions: [
            { from: 0.2, to: 4.2, text: "Welcome to Anime Director Studio.", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            { id: "cafe_prop", family: "prop", blueprint: "cafe", preset: "calm", root: { x: 105, y: 444, scale: 0.88 }, z: 1 },
            { id: "dog_run", family: "animal", blueprint: "dog", preset: "running", root: { x: 280, y: 405, scale: 0.86 }, z: 3 }
          ]
        }
      ]
    }
  });

  window.AnimeCore = {
    DEG, clamp, lerp, smoothstep, easeInOutCubic, easeOutCubic, easeInCubic, applyEase, f,
    deepClone, deepMerge, lerpState, lerpColor,
    vecAdd, vecSub, vecScale, vecNorm, rotatePt,
    solveTwoBoneIK, makeCapsulePath, renderLimbTwoSegment,
    registerFamily, getFamily, listFamilies,
    registerScenePreset, getScenePreset, listScenePresets,
    registerMoviePreset, getMoviePreset, listMoviePresets,
    registerFXPlugin, getFXPlugin,
    registerExporterPlugin, getExporterPlugin,
    wrapTextCanvas, getStageMetrics, evaluateCamera, evaluateObjectCues, computeAttachedTransform,
    exportManifest,
    renderSceneBackdrop,
    svgXmlToBase64Url, cleanSvgXmlForRaster, rasterizeXmlFrames, encodeFramesToGifBlob,
    createGifWorkerPool, buildZipBlob
  };
})();