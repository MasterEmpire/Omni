(() => {
  "use strict";

  const C = window.AnimeCore;
  const {
    DEG, clamp, lerp, f,
    deepClone, deepMerge,
    vecAdd, vecSub, vecScale, rotatePt,
    solveTwoBoneIK, makeCapsulePath, renderLimbTwoSegment
  } = C;

  // =========================================================================
  // 1. ANIMAL BLUEPRINTS (4-LEGGED + BIRD UNDER ONE SHARED ENGINE)
  // =========================================================================
  const ANIMALS = {
    dog: {
      id: "dog",
      name: "Scruffy Dog",
      rigType: "quadruped",
      proportions: {
        bodyLen: 56, chestR: 19, hipR: 16,
        neckLen: 16, headR: 20,
        legL1: 24, legL2: 24, legRBase: 7.2, pawH: 5,
        tailLen: 34, earLen: 18
      },
      palette: {
        fur: "#E3B983", furShadow: "#B88C57", belly: "#F7E9D2",
        ear: "#A67346", nose: "#2D2724", collar: "#C95248", tag: "#F2C95C",
        ink: "#24211F"
      },
      style: {
        inkWidth: 2.6, pencilTexture: true,
        earStyle: "floppy", tailStyle: "perky", snoutStyle: "dog",
        markings: "collar", pupilStyle: "round"
      }
    },

    cat: {
      id: "cat",
      name: "Alley Cat",
      rigType: "quadruped",
      proportions: {
        bodyLen: 52, chestR: 15, hipR: 14,
        neckLen: 14, headR: 18,
        legL1: 22, legL2: 22, legRBase: 6.0, pawH: 4,
        tailLen: 48, earLen: 14
      },
      palette: {
        fur: "#D99152", furShadow: "#AD6A34", belly: "#F5DEC4",
        ear: "#D99152", nose: "#DF8492", collar: "#5F9EA0", tag: "#F2C95C",
        ink: "#24211F"
      },
      style: {
        inkWidth: 2.5, pencilTexture: true,
        earStyle: "pointy", tailStyle: "longS", snoutStyle: "cat",
        markings: "tabby", pupilStyle: "slit"
      }
    },

    horse: {
      id: "horse",
      name: "Trotter Horse",
      rigType: "quadruped",
      proportions: {
        bodyLen: 82, chestR: 25, hipR: 23,
        neckLen: 38, headR: 22,
        legL1: 42, legL2: 40, legRBase: 8.5, pawH: 6,
        tailLen: 52, earLen: 13
      },
      palette: {
        fur: "#9E6444", furShadow: "#73442B", belly: "#BA7D59",
        ear: "#4A3123", nose: "#4A3123", collar: "#3D352E", tag: "#D9B35F",
        ink: "#24211F"
      },
      style: {
        inkWidth: 2.8, pencilTexture: true,
        earStyle: "pointy", tailStyle: "maneTail", snoutStyle: "horse",
        markings: "mane", pupilStyle: "round"
      }
    },

    bird: {
      id: "bird",
      name: "City Pigeon",
      rigType: "bird",
      proportions: {
        bodyLen: 34, chestR: 16, hipR: 12,
        neckLen: 12, headR: 13,
        legL1: 14, legL2: 14, legRBase: 2.4, pawH: 3,
        wingLen1: 22, wingLen2: 20, tailLen: 26
      },
      palette: {
        fur: "#96A5B0", furShadow: "#697782", belly: "#BCC8D1",
        ear: "#718C87", nose: "#E09A48", collar: "#77A88D", tag: "#D6C0E0",
        ink: "#24211F"
      },
      style: {
        inkWidth: 2.4, pencilTexture: true,
        markings: "neckBand", pupilStyle: "round"
      }
    }
  };

  // =========================================================================
  // 2. BASE STATE & PRESETS
  // =========================================================================
  const BASE_STATE = {
    family: "animal",
    blueprint: "dog",
    animalOverrides: {},
    root: { x: 195, y: 396, rotation: 0, scale: 1.0 },
    body: {
      facing: "right",
      spineTilt: 0,
      squash: 1.0,
      flyingHeight: 0
    },
    head: { tilt: 0, nod: 0 },
    tail: { angle: -35, wag: 0 },
    wing: { angle: 15, flap: 0 },
    face: {
      eyeOpen: 1.0,
      mouthOpen: 0,
      tongueOut: 0.25,
      earPerky: 0.2
    },
    legs: {
      mode: "pose",
      strideFL: 0.1, liftFL: 0,
      strideFR: -0.1, liftFR: 0,
      strideBL: -0.1, liftBL: 0,
      strideBR: 0.1, liftBR: 0,
      sitFactor: 0,
      sleepFactor: 0
    },
    animation: {
      mode: "idle", speed: 1.0, intensity: 1.0, transitionMs: 380
    },
    scene: {
      showGroundLine: true, groundY: 444, motionLines: "none",
      camera: { x: 195, y: 310, zoom: 1.0 }
    }
  };

  const PRESETS = {
    idle: deepClone(BASE_STATE),
    walking: deepMerge(BASE_STATE, {
      animation: { mode: "walk", speed: 1.0, intensity: 1.0, transitionMs: 360 }
    }),
    running: deepMerge(BASE_STATE, {
      face: { mouthOpen: 0.45, tongueOut: 0.85, earPerky: -0.45 },
      animation: { mode: "run", speed: 1.0, intensity: 1.0, transitionMs: 320 }
    }),
    sitting: deepMerge(BASE_STATE, {
      body: { spineTilt: -34 },
      head: { tilt: 14 },
      face: { mouthOpen: 0.35, tongueOut: 0.75, earPerky: 0.4 },
      legs: { sitFactor: 1.0 },
      animation: { mode: "sit", speed: 1.0, intensity: 1.0, transitionMs: 420 }
    }),
    sleeping: deepMerge(BASE_STATE, {
      body: { spineTilt: 4, squash: 0.96 },
      head: { tilt: 28, nod: 10 },
      face: { eyeOpen: 0, mouthOpen: 0, tongueOut: 0, earPerky: -0.3 },
      legs: { sleepFactor: 1.0 },
      animation: { mode: "sleep", speed: 0.85, intensity: 0.8, transitionMs: 500 }
    }),
    barking: deepMerge(BASE_STATE, {
      body: { spineTilt: -10 },
      head: { tilt: -18 },
      face: { eyeOpen: 1.1, mouthOpen: 0.92, tongueOut: 0.5, earPerky: 0.85 },
      animation: { mode: "bark", speed: 1.1, intensity: 1.0, transitionMs: 280 }
    }),
    flying: deepMerge(BASE_STATE, {
      body: { flyingHeight: 75, spineTilt: -8 },
      face: { earPerky: -0.5 },
      animation: { mode: "fly", speed: 1.0, intensity: 1.0, transitionMs: 380 }
    })
  };

  function resolveBlueprint(state) {
    const id = state.blueprint && ANIMALS[state.blueprint] ? state.blueprint : "dog";
    const base = ANIMALS[id];
    return state.animalOverrides && Object.keys(state.animalOverrides).length > 0
      ? deepMerge(base, state.animalOverrides)
      : deepClone(base);
  }

  // =========================================================================
  // 3. PROCEDURAL ANIMATION DRIVER (SYNCED LOOP PERIODS)
  // =========================================================================
  function applyAnimation(base, bp, t, ctx = {}) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "idle";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const phase = t * spd;
    const p = bp.proportions;
    const sc = s.root.scale ?? 1;
    const isBird = bp.rigType === "bird";

    const origRootY = base.root.y;
    const groundY = ctx.scene?.groundY ?? s.scene?.groundY ?? 444;
    const standLegH = isBird
      ? (p.legL1 + p.legL2) * 0.92 + p.pawH
      : (p.legL1 + p.legL2) * 0.94 + p.pawH;
    const standRootY = groundY - standLegH * sc;

    if (mode === "idle" || mode === "sit") {
      const w = phase * 2.2;
      const sitF = s.legs.sitFactor || (mode === "sit" ? 1 : 0);
      s.legs.sitFactor = sitF;
      s.root.y = standRootY + sitF * (standLegH * 0.28 * sc) - (s.body.flyingHeight || 0) * sc;
      s.body.squash += Math.sin(w) * 0.025 * amp;
      s.head.tilt += Math.sin(w - 0.4) * 2.5 * amp;
      s.tail.wag = Math.sin(w * 2) * (sitF > 0.5 ? 24 : 14) * amp;
      s.wing.flap = Math.sin(w) * 4 * amp;
    } else if (mode === "sleep") {
      const w = phase * 2.2;
      const sleepDrop = isBird ? standLegH * 0.52 * sc : standLegH * 0.72 * sc;
      s.legs.sleepFactor = 1.0;
      s.root.y = standRootY + sleepDrop;
      s.body.squash += Math.sin(w) * 0.032 * amp;
      s.tail.wag = Math.sin(w) * 4 * amp;
      s.face.eyeOpen = 0;
      s._sleepPhase = ((phase * 2.2) / (2 * Math.PI)) % 1;
    } else if (mode === "walk") {
      const w = phase * 4.5;
      s.legs.sitFactor = 0;
      s.legs.sleepFactor = 0;
      if (isBird) {
        const hop = Math.abs(Math.sin(w)) * 5 * amp;
        s.root.y = standRootY - hop * sc;
        s.head.nod += Math.sin(w * 2) * 4.5 * amp;
        s.body.spineTilt += Math.cos(w * 2) * 4 * amp;
        s.legs.strideFL = Math.sin(w) * 0.85 * amp;
        s.legs.liftFL = Math.max(0, Math.cos(w)) * 0.85 * amp;
        s.legs.strideFR = Math.sin(w + Math.PI) * 0.85 * amp;
        s.legs.liftFR = Math.max(0, Math.cos(w + Math.PI)) * 0.85 * amp;
        s.tail.wag = Math.sin(w * 2) * 8 * amp;
      } else {
        const bounce = Math.abs(Math.sin(w * 2)) * 2.6 * amp;
        s.root.y = standRootY - bounce * sc;
        s.body.spineTilt += Math.sin(w * 2) * 2.2 * amp;
        s.head.tilt += Math.sin(w * 2 - 0.5) * 3.0 * amp;
        s.tail.wag = Math.sin(w * 2) * 18 * amp;

        const pBL = w, pFL = w + Math.PI * 0.5, pBR = w + Math.PI, pFR = w + Math.PI * 1.5;
        s.legs.strideBL = Math.sin(pBL) * amp; s.legs.liftBL = Math.max(0, Math.cos(pBL)) * amp;
        s.legs.strideFL = Math.sin(pFL) * amp; s.legs.liftFL = Math.max(0, Math.cos(pFL)) * amp;
        s.legs.strideBR = Math.sin(pBR) * amp; s.legs.liftBR = Math.max(0, Math.cos(pBR)) * amp;
        s.legs.strideFR = Math.sin(pFR) * amp; s.legs.liftFR = Math.max(0, Math.cos(pFR)) * amp;
      }
    } else if (mode === "run") {
      const w = phase * 8.4;
      s.legs.sitFactor = 0;
      s.legs.sleepFactor = 0;
      if (isBird) {
        s.root.y = standRootY - (52 + Math.sin(w) * 8 * amp) * sc;
        s.body.spineTilt += -8 + Math.cos(w) * 6 * amp;
        s.wing.flap = Math.sin(w) * 58 * amp;
        s.tail.wag = Math.sin(w) * 10 * amp;
      } else {
        const flight = Math.max(0, Math.sin(w)) * 16 * amp;
        s.root.y = standRootY - flight * sc;
        s.body.spineTilt += Math.cos(w) * 12 * amp;
        s.body.squash += Math.sin(w * 2) * 0.04 * amp;
        s.head.tilt += -Math.cos(w) * 7 * amp;
        s.tail.wag = Math.sin(w) * 20 * amp;

        const pF1 = w, pF2 = w + 0.45, pB1 = w + Math.PI, pB2 = w + Math.PI + 0.45;
        s.legs.strideFL = Math.sin(pF1) * 1.35 * amp; s.legs.liftFL = Math.max(0, Math.cos(pF1)) * 1.3 * amp;
        s.legs.strideFR = Math.sin(pF2) * 1.35 * amp; s.legs.liftFR = Math.max(0, Math.cos(pF2)) * 1.3 * amp;
        s.legs.strideBL = Math.sin(pB1) * 1.35 * amp; s.legs.liftBL = Math.max(0, Math.cos(pB1)) * 1.3 * amp;
        s.legs.strideBR = Math.sin(pB2) * 1.35 * amp; s.legs.liftBR = Math.max(0, Math.cos(pB2)) * 1.3 * amp;
      }
    } else if (mode === "bark") {
      const w = phase * 8.0;
      const barkPulse = Math.max(0, Math.sin(w));
      s.root.y = standRootY - barkPulse * 4.5 * amp * sc;
      s.body.spineTilt += -barkPulse * 5 * amp;
      s.head.tilt += -barkPulse * 8 * amp;
      s.face.mouthOpen = clamp(0.2 + barkPulse * 0.8 * amp, 0, 1);
      s.tail.wag = Math.sin(w * 1.5) * 28 * amp;
      s.wing.flap = barkPulse * 24 * amp;
      s._barkPulse = barkPulse;
    } else if (mode === "fly") {
      const w = phase * 8.4;
      const hoverH = Math.max(40, s.body.flyingHeight || 70);
      s.root.y = standRootY - (hoverH + Math.sin(w) * 10 * amp) * sc;
      s.body.spineTilt += Math.cos(w) * 6 * amp;
      s.wing.flap = Math.sin(w) * 62 * amp;
      s.tail.wag = Math.sin(w) * 12 * amp;
      s.legs.strideFL = -0.7; s.legs.liftFL = 0.8;
      s.legs.strideFR = -0.7; s.legs.liftFR = 0.8;
    } else {
      s.root.y = standRootY - (s.body.flyingHeight || 0) * sc;
    }

    if (ctx.aliveEnabled !== false && mode !== "sleep" && s.face.eyeOpen > 0.5) {
      const blinkCycle = t % 4.1;
      if (blinkCycle > 3.94) {
        const b = Math.sin(((blinkCycle - 3.94) / 0.16) * Math.PI);
        s.face.eyeOpen = Math.max(0.05, s.face.eyeOpen * (1 - b * 0.95));
      }
    }

    if (ctx.isAttached) {
      s.root.y = origRootY + (s.root.y - standRootY);
    }

    return s;
  }

  // =========================================================================
  // 4. ANIMAL KINEMATIC SOLVER
  // =========================================================================
  function solve(state, bp) {
    const p = bp.proportions;
    const sc = state.root.scale ?? 1;
    const flip = state.body.facing === "left" ? -1 : 1;
    const rootPos = { x: state.root.x, y: state.root.y };
    const rootRot = state.root.rotation || 0;
    const spineTilt = state.body.spineTilt || 0;
    const squash = state.body.squash || 1;
    const isBird = bp.rigType === "bird";

    const toWorld = (pt) => {
      const scaled = { x: pt.x * sc * flip, y: pt.y * sc };
      const rot = rotatePt(scaled, rootRot, { x: 0, y: 0 });
      return { x: rootPos.x + rot.x, y: rootPos.y + rot.y };
    };

    const halfB = (p.bodyLen * 0.5) / squash;
    const hipLocal = rotatePt({ x: -halfB, y: 2 }, spineTilt);
    const chestLocal = rotatePt({ x: halfB, y: -2 }, spineTilt);
    const neckTipLocal = vecAdd(chestLocal, rotatePt({ x: 8, y: -p.neckLen }, spineTilt + state.head.tilt * 0.5));
    const headLocal = vecAdd(neckTipLocal, rotatePt({ x: 6 + (state.head.nod || 0) * 0.3, y: -p.headR * 0.45 }, spineTilt + state.head.tilt));

    const hipPos = toWorld(hipLocal);
    const chestPos = toWorld(chestLocal);
    const neckTip = toWorld(neckTipLocal);
    const headPos = toWorld(headLocal);

    const legSpan = (p.legL1 + p.legL2) * 0.94;
    const sitF = clamp(state.legs.sitFactor || 0, 0, 1);
    const sleepF = clamp(state.legs.sleepFactor || 0, 0, 1);
    const strideMax = p.legL1 * 0.68;
    const liftMax = p.legL2 * 0.65;

    const solveLocalLeg = (attachLocal, stride, lift, isFront, xBias, flipBend) => {
      let tx, ty;
      if (sleepF > 0.5) {
        tx = attachLocal.x + (isFront ? 14 : 10);
        ty = attachLocal.y + 8;
      } else if (sitF > 0.5 && !isFront) {
        tx = attachLocal.x + 22;
        ty = attachLocal.y + 10;
      } else {
        tx = attachLocal.x + xBias + stride * strideMax;
        ty = attachLocal.y + legSpan - lift * liftMax;
      }
      const ik = solveTwoBoneIK(attachLocal, { x: tx, y: ty }, p.legL1, p.legL2, flipBend);
      return {
        hip: toWorld(attachLocal),
        knee: toWorld(ik.joint),
        paw: toWorld(ik.end),
        localPaw: ik.end
      };
    };

    let legs;
    if (isBird) {
      const birdAttachL = { x: -2, y: p.hipR * 0.55 };
      const birdAttachR = { x: 4, y: p.hipR * 0.55 };
      legs = {
        backFar: solveLocalLeg(birdAttachR, state.legs.strideFR, state.legs.liftFR, true, 0, true),
        backNear: solveLocalLeg(birdAttachL, state.legs.strideFL, state.legs.liftFL, true, 0, true)
      };
    } else {
      const bAttach = vecAdd(hipLocal, { x: 4, y: p.hipR * 0.45 });
      const fAttach = vecAdd(chestLocal, { x: -4, y: p.chestR * 0.45 });
      legs = {
        BR: solveLocalLeg(vecAdd(bAttach, { x: 4, y: -2 }), state.legs.strideBR, state.legs.liftBR, false, 0, false),
        FR: solveLocalLeg(vecAdd(fAttach, { x: 5, y: -2 }), state.legs.strideFR, state.legs.liftFR, true, 0, true),
        BL: solveLocalLeg(bAttach, state.legs.strideBL, state.legs.liftBL, false, 0, false),
        FL: solveLocalLeg(fAttach, state.legs.strideFL, state.legs.liftFL, true, 0, true)
      };
    }

    const headWorldAngle = rootRot + (spineTilt + state.head.tilt) * flip;
    return {
      sc, flip, rootPos, rootRot, spineTilt,
      hipLocal, chestLocal, headLocal,
      hipPos, chestPos, neckTip, headPos,
      headWorldAngle,
      legs,
      anchors: {
        head: { x: headPos.x, y: headPos.y, angle: headWorldAngle, scale: sc },
        collar: { x: neckTip.x, y: neckTip.y, angle: rootRot + spineTilt * flip, scale: sc },
        grip: { x: rootPos.x, y: rootPos.y, angle: rootRot + spineTilt * flip, scale: sc }
      }
    };
  }

  // =========================================================================
  // 5. RENDERERS (4-LEGGED + BIRD)
  // =========================================================================
  function renderAnimalLeg(leg, rBase, pawH, fillColor, inkColor, inkW, useTex, isHorse, flip) {
    const limb = renderLimbTwoSegment(
      leg.hip, leg.knee, leg.paw,
      rBase * 1.15, rBase * 0.9, rBase * 0.72,
      fillColor, inkColor, inkW * 0.9, useTex, null
    );
    const pw = (isHorse ? rBase * 1.15 : rBase * 1.35);
    const pawFill = isHorse ? "#3D352E" : fillColor;
    const pawSvg = `
      <path d="M ${f(leg.paw.x - pw * 0.6 * flip)} ${f(leg.paw.y - 1)}
               C ${f(leg.paw.x + pw * 1.1 * flip)} ${f(leg.paw.y - 2)}, ${f(leg.paw.x + pw * 1.2 * flip)} ${f(leg.paw.y + pawH)}, ${f(leg.paw.x - pw * 0.5 * flip)} ${f(leg.paw.y + pawH)} Z"
            fill="${pawFill}" stroke="${inkColor}" stroke-width="${f(inkW * 0.85)}" stroke-linejoin="round" filter="url(#inkBleed)" />
    `;
    return limb + pawSvg;
  }

  function renderTail(solved, state, bp) {
    const p = bp.proportions;
    const pal = bp.palette;
    const st = bp.style;
    const sc = solved.sc;
    const flip = solved.flip;
    const tailAng = ((state.tail.angle ?? -35) + (state.tail.wag || 0)) * DEG;
    const tLen = p.tailLen * sc;
    const base = solved.hipPos;
    const mid = {
      x: base.x - Math.cos(tailAng) * tLen * 0.55 * flip,
      y: base.y + Math.sin(tailAng) * tLen * 0.55
    };
    const tip = {
      x: base.x - Math.cos(tailAng - 0.35) * tLen * flip,
      y: base.y + Math.sin(tailAng - 0.35) * tLen
    };

    if (st.tailStyle === "maneTail") {
      return `
        <path d="M ${f(base.x)} ${f(base.y)} Q ${f(mid.x - 10 * sc * flip)} ${f(mid.y)} ${f(tip.x)} ${f(tip.y + 18 * sc)} Q ${f(mid.x + 4 * sc * flip)} ${f(mid.y + 10 * sc)} ${f(base.x)} ${f(base.y + 5 * sc)} Z"
              fill="${pal.ear}" stroke="${pal.ink}" stroke-width="${st.inkWidth}" stroke-linejoin="round" filter="url(#inkBleed)" />
      `;
    }
    const w = st.tailStyle === "longS" ? 7 * sc : 9 * sc;
    return `
      <path d="M ${f(base.x)} ${f(base.y)} Q ${f(mid.x)} ${f(mid.y)} ${f(tip.x)} ${f(tip.y)}"
            fill="none" stroke="${pal.ink}" stroke-width="${f(w + st.inkWidth * 1.8)}" stroke-linecap="round" filter="url(#inkBleed)" />
      <path d="M ${f(base.x)} ${f(base.y)} Q ${f(mid.x)} ${f(mid.y)} ${f(tip.x)} ${f(tip.y)}"
            fill="none" stroke="${pal.fur}" stroke-width="${f(w)}" stroke-linecap="round" />
    `;
  }

  function renderAnimalHead(solved, state, bp) {
    const p = bp.proportions;
    const pal = bp.palette;
    const st = bp.style;
    const fc = state.face;
    const sc = solved.sc;
    const flip = solved.flip;
    const r = p.headR;
    const inkW = st.inkWidth;
    const filterTooth = st.pencilTexture ? `filter="url(#pencilTooth)"` : "";

    const mouthOpen = clamp(fc.mouthOpen || 0, 0, 1);
    const eyeOpen = clamp(fc.eyeOpen ?? 1, 0, 1.3);
    const earTilt = (fc.earPerky || 0) * 18;

    let headInner = "";
    if (bp.rigType === "bird") {
      const beakOpen = mouthOpen * 12;
      headInner = `
        <circle cx="0" cy="0" r="${f(r)}" fill="${pal.fur}" stroke="${pal.ink}" stroke-width="${inkW}" />
        <path d="M ${f(r * 0.78)} ${f(-4)} L ${f(r * 1.55)} ${f(-1 - beakOpen * 0.4)} L ${f(r * 0.85)} ${f(2)}" fill="${pal.nose}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linejoin="round" />
        <path d="M ${f(r * 0.78)} ${f(2)} L ${f(r * 1.45)} ${f(4 + beakOpen * 0.7)} L ${f(r * 0.72)} ${f(6)}" fill="${pal.nose}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linejoin="round" />
        ${eyeOpen < 0.15
          ? `<path d="M 2 -2 Q 6 2 10 -2" fill="none" stroke="${pal.ink}" stroke-width="2.2" stroke-linecap="round" />`
          : `<circle cx="6" cy="-3" r="${f(3.2 * eyeOpen)}" fill="#1E1C1A" /><circle cx="7" cy="-4" r="1.1" fill="#FFFFFF" />`}
      `;
    } else {
      const snoutLen = st.snoutStyle === "horse" ? r * 1.28 : (st.snoutStyle === "dog" ? r * 0.88 : r * 0.56);
      const snoutH = st.snoutStyle === "horse" ? r * 0.52 : r * 0.44;
      const jawDrop = mouthOpen * (st.snoutStyle === "horse" ? 9 : 11);

      const earSvg = st.earStyle === "floppy" ? `
        <g transform="translate(${f(-r * 0.35)}, ${f(-r * 0.45)}) rotate(${f(14 - earTilt)})">
          <path d="M -5 -4 C -14 2, -16 ${f(p.earLen + 4)}, -6 ${f(p.earLen + 6)} C 2 ${f(p.earLen + 4)}, 6 6, 3 -3 Z"
                fill="${pal.ear}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" />
        </g>
      ` : `
        <path d="M ${f(-r * 0.55)} ${f(-r * 0.58)} L ${f(-r * 0.75 - earTilt * 0.25)} ${f(-r * 0.58 - p.earLen)} L ${f(-r * 0.05)} ${f(-r * 0.84)} Z"
              fill="${pal.ear}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" />
        <path d="M ${f(r * 0.02)} ${f(-r * 0.82)} L ${f(r * 0.25 + earTilt * 0.2)} ${f(-r * 0.65 - p.earLen * 0.9)} L ${f(r * 0.48)} ${f(-r * 0.68)} Z"
              fill="${pal.ear}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" />
      `;

      const eyeSvg = eyeOpen < 0.15
        ? `<path d="M ${f(r * 0.08)} ${f(-r * 0.18)} Q ${f(r * 0.28)} ${f(-r * 0.04)} ${f(r * 0.46)} ${f(-r * 0.20)}" fill="none" stroke="${pal.ink}" stroke-width="2.4" stroke-linecap="round" />`
        : (st.pupilStyle === "slit"
          ? `<ellipse cx="${f(r * 0.28)}" cy="${f(-r * 0.2)}" rx="4.4" ry="${f(5.2 * eyeOpen)}" fill="#EBF291" stroke="${pal.ink}" stroke-width="2.0" /><ellipse cx="${f(r * 0.29)}" cy="${f(-r * 0.2)}" rx="1.4" ry="${f(3.8 * eyeOpen)}" fill="#1A1816" />`
          : `<circle cx="${f(r * 0.28)}" cy="${f(-r * 0.2)}" r="${f(4.2 * eyeOpen)}" fill="#FFFFFF" stroke="${pal.ink}" stroke-width="2.0" /><circle cx="${f(r * 0.33)}" cy="${f(-r * 0.2)}" r="2.2" fill="#1C1A19" />`);

      const tongueSvg = (mouthOpen > 0.2 && (fc.tongueOut || 0) > 0.1)
        ? `<path d="M ${f(r * 0.52)} ${f(snoutH * 0.55)} C ${f(r * 0.56)} ${f(snoutH * 0.55 + jawDrop + 9 * fc.tongueOut)}, ${f(r * 0.82)} ${f(snoutH * 0.55 + jawDrop + 8 * fc.tongueOut)}, ${f(r * 0.82)} ${f(snoutH * 0.45)} Z" fill="#E38B96" stroke="${pal.ink}" stroke-width="1.6" />`
        : "";

      const mouthSvg = mouthOpen > 0.08 ? `
        <path d="M ${f(r * 0.35)} ${f(snoutH * 0.25)} L ${f(r * 0.45 + snoutLen * 0.88)} ${f(snoutH * 0.25)} C ${f(r * 0.42 + snoutLen * 0.72)} ${f(snoutH * 0.45 + jawDrop)}, ${f(r * 0.36)} ${f(snoutH * 0.45 + jawDrop)}, ${f(r * 0.35)} ${f(snoutH * 0.25)} Z"
              fill="#332624" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
        ${tongueSvg}
      ` : `
        <path d="M ${f(r * 0.55)} ${f(snoutH * 0.35)} Q ${f(r * 0.72)} ${f(snoutH * 0.55)} ${f(r * 0.85)} ${f(snoutH * 0.28)}" fill="none" stroke="${pal.ink}" stroke-width="2.2" stroke-linecap="round" />
      `;

      const whiskersSvg = st.snoutStyle === "cat" ? `
        <path d="M ${f(r * 0.55)} 2 L ${f(r * 1.15)} -1 M ${f(r * 0.55)} 5 L ${f(r * 1.15)} 6 M ${f(r * 0.18)} 2 L ${f(-r * 0.25)} 0 M ${f(r * 0.18)} 5 L ${f(-r * 0.25)} 7"
              stroke="${pal.ink}" stroke-width="1.4" stroke-linecap="round" opacity="0.72" />
      ` : "";

      const barkLinesSvg = (state._barkPulse || 0) > 0.45 ? `
        <path d="M ${f(r * 0.65 + snoutLen + 8)} -8 L ${f(r * 0.65 + snoutLen + 19)} -14 M ${f(r * 0.65 + snoutLen + 10)} 2 L ${f(r * 0.65 + snoutLen + 22)} 2 M ${f(r * 0.65 + snoutLen + 8)} 12 L ${f(r * 0.65 + snoutLen + 18)} 18"
              stroke="${pal.ink}" stroke-width="2.1" stroke-linecap="round" />
      ` : "";

      headInner = `
        <g ${filterTooth}>
          <circle cx="0" cy="0" r="${f(r)}" fill="${pal.fur}" />
          <path d="M ${f(r * 0.3)} ${f(-r * 0.36)} L ${f(r * 0.42 + snoutLen)} ${f(-snoutH * 0.25)} C ${f(r * 0.55 + snoutLen)} ${f(snoutH * 0.3)}, ${f(r * 0.4 + snoutLen * 0.85)} ${f(snoutH * 0.7)}, ${f(r * 0.2)} ${f(snoutH * 0.7)} Z" fill="${pal.belly}" />
        </g>
        <g filter="url(#inkBleed)">
          <circle cx="0" cy="0" r="${f(r)}" fill="none" stroke="${pal.ink}" stroke-width="${inkW}" />
          <path d="M ${f(r * 0.35)} ${f(-r * 0.34)} L ${f(r * 0.42 + snoutLen)} ${f(-snoutH * 0.25)} C ${f(r * 0.55 + snoutLen)} ${f(snoutH * 0.3)}, ${f(r * 0.4 + snoutLen * 0.85)} ${f(snoutH * 0.68)}, ${f(r * 0.2)} ${f(snoutH * 0.68)}"
                fill="none" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linecap="round" stroke-linejoin="round" />
          <ellipse cx="${f(r * 0.44 + snoutLen * 0.94)}" cy="${f(-snoutH * 0.14)}" rx="4.5" ry="3.5" fill="${pal.nose}" stroke="${pal.ink}" stroke-width="1.8" />
          ${mouthSvg}
          ${eyeSvg}
          ${whiskersSvg}
          ${earSvg}
          ${barkLinesSvg}
        </g>
      `;
    }

    return `
      <g transform="translate(${f(solved.headPos.x)}, ${f(solved.headPos.y)}) rotate(${f(solved.headWorldAngle)}) scale(${f(sc * flip)}, ${f(sc)})">
        ${headInner}
      </g>
    `;
  }

  function render(state, solved, bp) {
    const p = bp.proportions;
    const pal = bp.palette;
    const st = bp.style;
    const sc = solved.sc;
    const flip = solved.flip;
    const inkW = st.inkWidth;
    const filterTooth = st.pencilTexture ? `filter="url(#pencilTooth)"` : "";
    const isBird = bp.rigType === "bird";
    const isHorse = bp.id === "horse";

    const neckPath = makeCapsulePath(solved.chestPos, solved.neckTip, p.chestR * 0.65 * sc, p.headR * 0.58 * sc);
    const bodyPath = makeCapsulePath(solved.hipPos, solved.chestPos, p.hipR * sc, p.chestR * sc);

    let extraBodySvg = "";
    if (st.markings === "collar") {
      const cPt = vecAdd(solved.chestPos, vecScale(vecSub(solved.neckTip, solved.chestPos), 0.38));
      const cAng = Math.atan2(solved.neckTip.y - solved.chestPos.y, solved.neckTip.x - solved.chestPos.x) / DEG;
      extraBodySvg = `
        <g transform="translate(${f(cPt.x)}, ${f(cPt.y)}) rotate(${f(cAng)}) scale(${f(sc)})" filter="url(#inkBleed)">
          <rect x="-5" y="${f(-p.chestR * 0.64)}" width="9" height="${f(p.chestR * 1.28)}" rx="3" fill="${pal.collar}" stroke="${pal.ink}" stroke-width="2.2" />
          <circle cx="8" cy="${f(p.chestR * 0.52)}" r="4.5" fill="${pal.tag}" stroke="${pal.ink}" stroke-width="1.8" />
        </g>
      `;
    } else if (st.markings === "tabby") {
      const midB = vecAdd(solved.hipPos, vecScale(vecSub(solved.chestPos, solved.hipPos), 0.5));
      extraBodySvg = `
        <g transform="translate(${f(midB.x)}, ${f(midB.y)}) rotate(${f(solved.spineTilt * flip)}) scale(${f(sc * flip)}, ${f(sc)})" opacity="0.72">
          <path d="M -12 -13 L -8 -2 M 0 -14 L 3 -1 M 12 -14 L 14 -2" stroke="${pal.furShadow}" stroke-width="3.6" stroke-linecap="round" />
        </g>
      `;
    } else if (st.markings === "mane") {
      const m1 = vecAdd(solved.chestPos, { x: -4 * sc * flip, y: -p.chestR * 0.5 * sc });
      const m2 = vecAdd(solved.neckTip, { x: -8 * sc * flip, y: -4 * sc });
      extraBodySvg = `
        <path d="M ${f(m1.x)} ${f(m1.y)} Q ${f((m1.x + m2.x) * 0.5 - 12 * sc * flip)} ${f((m1.y + m2.y) * 0.5)} ${f(m2.x)} ${f(m2.y)}"
              fill="none" stroke="${pal.ear}" stroke-width="${f(9 * sc)}" stroke-linecap="round" filter="url(#inkBleed)" />
      `;
    } else if (st.markings === "neckBand") {
      const cPt = vecAdd(solved.chestPos, vecScale(vecSub(solved.neckTip, solved.chestPos), 0.45));
      extraBodySvg = `<ellipse cx="${f(cPt.x)}" cy="${f(cPt.y)}" rx="${f(9 * sc)}" ry="${f(5 * sc)}" fill="${pal.collar}" stroke="${pal.ink}" stroke-width="1.8" />`;
    }

    const sleepZSvg = state.animation?.mode === "sleep" ? `
      <g fill="${pal.ink}" font-family="Georgia, serif" font-weight="700" opacity="0.78">
        <text x="${f(solved.headPos.x + 18 * sc)}" y="${f(solved.headPos.y - (24 + (state._sleepPhase || 0) * 28) * sc)}" font-size="${f(14 * sc)}">z</text>
        <text x="${f(solved.headPos.x + 28 * sc)}" y="${f(solved.headPos.y - (38 + (state._sleepPhase || 0) * 32) * sc)}" font-size="${f(18 * sc)}">Z</text>
      </g>
    ` : "";

    let backLegsHtml = "", frontLegsHtml = "", wingBackHtml = "", wingFrontHtml = "";
    if (isBird) {
      backLegsHtml = renderAnimalLeg(solved.legs.backFar, p.legRBase * sc, p.pawH * sc, pal.furShadow, pal.ink, st.inkWidth, false, false, flip);
      frontLegsHtml = renderAnimalLeg(solved.legs.backNear, p.legRBase * sc, p.pawH * sc, pal.fur, pal.ink, st.inkWidth, false, false, flip);
      const wingFlap = (state.wing.angle || 15) + (state.wing.flap || 0);
      const wBase = vecAdd(solved.chestPos, { x: -8 * sc * flip, y: -2 * sc });
      wingBackHtml = `
        <g transform="translate(${f(wBase.x)}, ${f(wBase.y)}) rotate(${f((-wingFlap - 10) * flip)}) scale(${f(sc * flip)}, ${f(sc)})" opacity="0.88">
          <path d="M 0 0 C -14 -14, -32 -12, -38 2 C -26 10, -8 10, 0 0 Z" fill="${pal.furShadow}" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
        </g>
      `;
      wingFrontHtml = `
        <g transform="translate(${f(wBase.x)}, ${f(wBase.y)}) rotate(${f(wingFlap * flip)}) scale(${f(sc * flip)}, ${f(sc)})" filter="url(#inkBleed)">
          <path d="M 4 -2 C -12 -18, -36 -14, -42 3 C -28 12, -8 11, 4 -2 Z" fill="${pal.belly}" stroke="${pal.ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
      `;
    } else {
      backLegsHtml =
        renderAnimalLeg(solved.legs.BR, p.legRBase * sc, p.pawH * sc, pal.furShadow, pal.ink, st.inkWidth, st.pencilTexture, isHorse, flip) +
        renderAnimalLeg(solved.legs.FR, p.legRBase * sc, p.pawH * sc, pal.furShadow, pal.ink, st.inkWidth, st.pencilTexture, isHorse, flip);
      frontLegsHtml =
        renderAnimalLeg(solved.legs.BL, p.legRBase * sc, p.pawH * sc, pal.fur, pal.ink, st.inkWidth, st.pencilTexture, isHorse, flip) +
        renderAnimalLeg(solved.legs.FL, p.legRBase * sc, p.pawH * sc, pal.fur, pal.ink, st.inkWidth, st.pencilTexture, isHorse, flip);
    }

    return `
      <g class="actor-animal">
        ${wingBackHtml}
        ${backLegsHtml}
        ${renderTail(solved, state, bp)}
        <g filter="url(#inkBleed)">
          <path d="${neckPath}" fill="none" stroke="${pal.ink}" stroke-width="${f(st.inkWidth * 2)}" stroke-linejoin="round" />
          <path d="${bodyPath}" fill="none" stroke="${pal.ink}" stroke-width="${f(st.inkWidth * 2)}" stroke-linejoin="round" />
          <g ${filterTooth}>
            <path d="${neckPath}" fill="${pal.fur}" />
            <path d="${bodyPath}" fill="${pal.fur}" />
          </g>
        </g>
        ${extraBodySvg}
        ${renderAnimalHead(solved, state, bp)}
        ${frontLegsHtml}
        ${wingFrontHtml}
        ${sleepZSvg}
      </g>
    `;
  }

  function renderOverlay(solved) {
    return `
      <g opacity="0.92">
        <line x1="${f(solved.hipPos.x)}" y1="${f(solved.hipPos.y)}" x2="${f(solved.chestPos.x)}" y2="${f(solved.chestPos.y)}" stroke="#e09248" stroke-width="2.5" stroke-dasharray="4 3" />
        <line x1="${f(solved.chestPos.x)}" y1="${f(solved.chestPos.y)}" x2="${f(solved.headPos.x)}" y2="${f(solved.headPos.y)}" stroke="#e09248" stroke-width="2.5" stroke-dasharray="4 3" />
        <circle class="ik-handle" data-handle="root" cx="${f(solved.rootPos.x)}" cy="${f(solved.rootPos.y)}" r="7.5" fill="#e09248" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="head" cx="${f(solved.headPos.x)}" cy="${f(solved.headPos.y)}" r="7.5" fill="#e97e9a" stroke="#181715" stroke-width="2" />
      </g>
    `;
  }

  function getCycleSpec(cfg) {
    const mode = cfg.animation?.mode || "idle";
    const spd = cfg.animation?.speed || 1;
    let cycleDur = (2 * Math.PI) / (2.2 * spd);
    if (mode === "walk") cycleDur = (2 * Math.PI) / (4.5 * spd);
    else if (mode === "run" || mode === "fly") cycleDur = (2 * Math.PI) / (8.4 * spd);
    else if (mode === "bark") cycleDur = (2 * Math.PI) / (4.0 * spd);
    const totalFrames = Math.round(clamp(cycleDur * 18, 12, 46));
    const delayCs = Math.max(3, Math.round((cycleDur / totalFrames) * 100));
    return { mode, cycleDur, totalFrames, delayCs };
  }

  const SLIDER_GROUPS = [
    {
      title: "Creature Body & Facing",
      selects: [
        { path: "blueprint", label: "Animal", options: ["dog", "cat", "horse", "bird"] },
        { path: "body.facing", label: "Facing", options: ["right", "left"] },
        { path: "animation.mode", label: "Anim Mode", options: ["idle", "walk", "run", "sit", "sleep", "bark", "fly"] }
      ],
      items: [
        { path: "root.x", label: "Root X", min: -50, max: 450, step: 1 },
        { path: "root.y", label: "Root Y", min: 150, max: 460, step: 1 },
        { path: "root.scale", label: "Scale", min: 0.4, max: 1.6, step: 0.02 },
        { path: "root.rotation", label: "Whole Rotation", min: -180, max: 180, step: 1 },
        { path: "body.spineTilt", label: "Spine Tilt", min: -45, max: 45, step: 1 },
        { path: "body.flyingHeight", label: "Fly Height", min: 0, max: 180, step: 2 },
        { path: "head.tilt", label: "Head Tilt", min: -40, max: 40, step: 1 },
        { path: "tail.angle", label: "Tail Angle", min: -90, max: 60, step: 1 }
      ]
    },
    {
      title: "Expression & Camera",
      items: [
        { path: "face.eyeOpen", label: "Eye Open", min: 0, max: 1.3, step: 0.05 },
        { path: "face.mouthOpen", label: "Mouth Open", min: 0, max: 1, step: 0.05 },
        { path: "face.tongueOut", label: "Tongue", min: 0, max: 1, step: 0.05 },
        { path: "face.earPerky", label: "Ear Perk", min: -1, max: 1, step: 0.05 },
        { path: "scene.camera.zoom", label: "Camera Zoom", min: 0.45, max: 1.8, step: 0.02 }
      ]
    }
  ];

  C.registerFamily("animal", {
    label: "Animals & Creatures",
    blueprintKey: "blueprint",
    defaultBlueprint: "dog",
    defaultPreset: "idle",
    defaultState: BASE_STATE,
    blueprints: ANIMALS,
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
  // 6. MULTI-OBJECT PET SCENES (COMBINING WAVE 1 + WAVE 2)
  // =========================================================================
  C.registerScenePreset("morningDogWalk", {
    name: "Scene: Morning Dog Walk",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 274, zoom: 0.85 }
      },
      objects: [
        { id: "cafe_bg", family: "prop", blueprint: "cafe", preset: "calm", root: { x: 108, y: 444, scale: 0.90 }, z: 1 },
        { id: "tree_bg", family: "prop", blueprint: "tree", preset: "calm", root: { x: 332, y: 444, scale: 0.94 }, z: 2 },
        { id: "artist_walk", family: "character", character: "artist", preset: "walking", root: { x: 175, y: 312, scale: 0.82 }, z: 3 },
        { id: "dog_walk", family: "animal", blueprint: "dog", preset: "walking", root: { x: 266, y: 400, scale: 0.88 }, z: 4 }
      ]
    }
  });

  C.registerScenePreset("parkPets", {
    name: "Scene: Park Pets",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 274, zoom: 0.85 }
      },
      objects: [
        { id: "tree_l", family: "prop", blueprint: "tree", preset: "breezy", root: { x: 75, y: 444, scale: 1.02 }, z: 1 },
        { id: "bench_m", family: "prop", blueprint: "bench", preset: "calm", root: { x: 152, y: 444, scale: 0.96 }, z: 2 },
        { id: "lamp_r", family: "prop", blueprint: "streetlight", preset: "night", root: { x: 328, y: 444, scale: 0.95 }, z: 3 },
        { id: "det_sit", family: "character", character: "detective", preset: "sitting", attachTo: "bench_m", attachSlot: "seat", root: { scale: 0.82 }, scene: { prop: "none" }, z: 4 },
        { id: "cat_sit", family: "animal", blueprint: "cat", preset: "sitting", root: { x: 256, y: 405, scale: 0.90 }, body: { facing: "left" }, z: 5 },
        { id: "bird_fly", family: "animal", blueprint: "bird", preset: "flying", root: { x: 292, y: 310, scale: 0.92 }, body: { facing: "left", flyingHeight: 118 }, z: 6 }
      ]
    }
  });
})();