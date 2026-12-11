(() => {
  "use strict";

  const C = window.AnimeCore;
  const { DEG, clamp, f, deepClone, deepMerge, rotatePt } = C;

  // =========================================================================
  // 1. VEHICLE BLUEPRINTS (WHEELED + WATER UNDER ONE SHARED ENGINE)
  // =========================================================================
  const VEHICLES = {
    car: {
      id: "car",
      name: "City Car",
      rigType: "wheeled",
      proportions: {
        wheelBase: 112, wheelR: 20, bodyW: 196, cabinTopY: -124, sillY: -54,
        seatX: -12, seatY: -22, wheelX: 22, wheelY: -74
      },
      palette: {
        body: "#D96B52", bodyShade: "#B3503A", roof: "#F5ECE0",
        trim: "#3A3734", glass: "#CDE6EF", tire: "#2F2C29", hub: "#DFD7C8",
        headlight: "#FFF1A8", taillight: "#E8544A", smoke: "#DED9CE", ink: "#24211F"
      }
    },
    van: {
      id: "van",
      name: "Bakery Van",
      rigType: "wheeled",
      proportions: {
        wheelBase: 116, wheelR: 21, bodyW: 206, cabinTopY: -136, sillY: -62,
        seatX: 28, seatY: -26, wheelX: 54, wheelY: -84
      },
      palette: {
        body: "#72A89C", bodyShade: "#55857A", roof: "#FAF4E8",
        trim: "#3A3734", glass: "#CDE6EF", tire: "#2F2C29", hub: "#DFD7C8",
        headlight: "#FFF1A8", taillight: "#E8544A", smoke: "#DED9CE", ink: "#24211F"
      }
    },
    bike: {
      id: "bike",
      name: "City Bike",
      rigType: "wheeled",
      proportions: {
        wheelBase: 92, wheelR: 22, bodyW: 136, cabinTopY: -78, sillY: -45,
        seatX: -14, seatY: -76, wheelX: 28, wheelY: -78
      },
      palette: {
        body: "#5691B8", bodyShade: "#3B6B8C", roof: "#5691B8",
        trim: "#3A3734", glass: "#CDE6EF", tire: "#2F2C29", hub: "#D6D1C7",
        headlight: "#FFF1A8", taillight: "#E8544A", smoke: "#DED9CE", ink: "#24211F"
      }
    },
    scooter: {
      id: "scooter",
      name: "Retro Scooter",
      rigType: "wheeled",
      proportions: {
        wheelBase: 86, wheelR: 15, bodyW: 132, cabinTopY: -86, sillY: -48,
        seatX: -18, seatY: -68, wheelX: 22, wheelY: -80
      },
      palette: {
        body: "#E6B85C", bodyShade: "#C4953D", roof: "#FAF4E8",
        trim: "#3A3734", glass: "#CDE6EF", tire: "#2F2C29", hub: "#E6DFD3",
        headlight: "#FFF1A8", taillight: "#E8544A", smoke: "#DED9CE", ink: "#24211F"
      }
    },
    boat: {
      id: "boat",
      name: "Harbor Boat",
      rigType: "water",
      proportions: {
        wheelBase: 0, wheelR: 0, bodyW: 186, cabinTopY: -64, sillY: -36,
        seatX: -6, seatY: -32, wheelX: 38, wheelY: -42
      },
      palette: {
        body: "#A67651", bodyShade: "#7D5538", roof: "#F2E6D0",
        trim: "#4A3A2E", glass: "#CDE6EF", tire: "#2F2C29", hub: "#DFD7C8",
        headlight: "#FFF1A8", taillight: "#E8544A", smoke: "#DED9CE", ink: "#24211F"
      }
    }
  };

  // =========================================================================
  // 2. BASE STATE & PRESETS
  // =========================================================================
  const BASE_STATE = {
    family: "vehicle",
    blueprint: "car",
    vehicleOverrides: {},
    root: { x: 195, y: 444, rotation: 0, scale: 1.0 },
    body: {
      facing: "right",
      pitch: 0,
      bounce: 0,
      wheelAngle: 0
    },
    fx: {
      headlight: 0.35,
      brakelight: 0,
      smokeAmount: 0.4,
      honkPulse: 0,
      speedLines: 0
    },
    animation: {
      mode: "parked", speed: 1.0, intensity: 1.0, transitionMs: 360
    },
    scene: {
      showGroundLine: true, groundY: 444, motionLines: "none",
      camera: { x: 195, y: 315, zoom: 1.0 }
    }
  };

  const PRESETS = {
    parked: deepClone(BASE_STATE),
    driving: deepMerge(BASE_STATE, {
      fx: { headlight: 0.75, smokeAmount: 0.9, speedLines: 1.0 },
      animation: { mode: "drive", speed: 1.0, intensity: 1.0, transitionMs: 320 }
    }),
    cruising: deepMerge(BASE_STATE, {
      fx: { headlight: 0.95, smokeAmount: 0.5, speedLines: 0.35 },
      animation: { mode: "cruise", speed: 0.75, intensity: 0.65, transitionMs: 380 }
    }),
    honking: deepMerge(BASE_STATE, {
      fx: { headlight: 1.0, honkPulse: 1.0, smokeAmount: 0.6 },
      animation: { mode: "honk", speed: 1.0, intensity: 1.0, transitionMs: 260 }
    }),
    braking: deepMerge(BASE_STATE, {
      body: { pitch: 5.5, bounce: 2 },
      fx: { brakelight: 1.0, smokeAmount: 0.25 },
      animation: { mode: "brake", speed: 1.0, intensity: 1.0, transitionMs: 240 }
    })
  };

  function resolveBlueprint(state) {
    const id = state.blueprint && VEHICLES[state.blueprint] ? state.blueprint : "car";
    const base = VEHICLES[id];
    return state.vehicleOverrides && Object.keys(state.vehicleOverrides).length > 0
      ? deepMerge(base, state.vehicleOverrides)
      : deepClone(base);
  }

  // =========================================================================
  // 3. PROCEDURAL VEHICLE ANIMATION (SYNCED TO 2*PI / 4.5)
  // =========================================================================
  function applyAnimation(base, bp, t, ctx = {}) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "parked";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const phase = t * spd;
    const w = phase * 4.5;
    const sc = s.root.scale ?? 1;
    const isWater = bp.rigType === "water";

    const groundY = ctx.scene?.groundY ?? s.scene?.groundY ?? 444;
    if (!ctx.isAttached) s.root.y = groundY;
    s._wavePhase = w;

    if (mode === "drive" || mode === "cruise") {
      const mult = mode === "drive" ? 1 : 0.65;
      s.body.wheelAngle = (w / (2 * Math.PI)) * 360;
      if (isWater) {
        s.body.bounce += (-10 + Math.sin(w) * 4.5) * amp;
        s.body.pitch += Math.cos(w) * 3.5 * amp;
      } else {
        s.body.bounce += (Math.sin(w * 2) * 2.8 * mult) * amp;
        s.body.pitch += Math.cos(w * 2) * 1.4 * mult * amp;
      }
      s._smokePhase = (w / (2 * Math.PI)) % 1;
    } else if (mode === "honk") {
      const pop = Math.max(0, Math.sin(w * 2));
      s.body.bounce += -pop * 5.5 * amp;
      s.body.pitch += -pop * 3.0 * amp;
      s.fx.honkPulse = pop * amp;
      s._smokePhase = (w / (2 * Math.PI)) % 1;
    } else if (mode === "brake") {
      s.body.pitch += 4.5 * amp;
      s.body.bounce += 2.0 * amp;
      s.fx.brakelight = 1.0;
      s._smokePhase = 0.25;
    } else {
      if (isWater) {
        s.body.bounce += (-10 + Math.sin(w * 0.5) * 3.2) * amp;
        s.body.pitch += Math.cos(w * 0.5) * 2.0 * amp;
      } else {
        s.body.bounce += Math.sin(w) * 0.8 * amp;
      }
      s._smokePhase = 0.2;
    }

    s._sc = sc;
    return s;
  }

  // =========================================================================
  // 4. SOLVER & SEAT ANCHOR OUTPUT
  // =========================================================================
  function solve(state, bp) {
    const p = bp.proportions;
    const sc = state.root.scale ?? 1;
    const flip = state.body.facing === "left" ? -1 : 1;
    const rootPos = { x: state.root.x, y: state.root.y };
    const rootRot = state.root.rotation || 0;
    const pitch = (state.body.pitch || 0) * flip;
    const bounce = (state.body.bounce || 0) * sc;

    const localSeat = rotatePt({ x: p.seatX * flip, y: p.seatY }, pitch, { x: 0, y: -20 });
    const seatWorld = {
      x: rootPos.x + localSeat.x * sc,
      y: rootPos.y + bounce + localSeat.y * sc,
      angle: rootRot + pitch
    };
    const localWheel = rotatePt({ x: (p.wheelX ?? 20) * flip, y: p.wheelY ?? -74 }, pitch, { x: 0, y: -20 });
    const wheelWorld = {
      x: rootPos.x + localWheel.x * sc,
      y: rootPos.y + bounce + localWheel.y * sc,
      angle: rootRot + pitch
    };

    return {
      sc, flip, rootPos, rootRot, pitch, bounce,
      anchors: {
        seat: seatWorld,
        wheel: wheelWorld,
        grip: wheelWorld
      }
    };
  }

  // =========================================================================
  // 5. VEHICLE RENDERER
  // =========================================================================
  function renderWheel(cx, cy, r, angleDeg, pal, inkW, isSpoked) {
    const spokeAngles = isSpoked ? [0, 45, 90, 135] : [0, 60, 120];
    const spokes = spokeAngles.map(a => {
      const rad = (a + angleDeg) * DEG;
      const dx = Math.cos(rad) * (r * 0.68);
      const dy = Math.sin(rad) * (r * 0.68);
      return `<line x1="${f(cx - dx)}" y1="${f(cy - dy)}" x2="${f(cx + dx)}" y2="${f(cy + dy)}" stroke="${pal.ink}" stroke-width="${isSpoked ? 1.5 : 2.2}" stroke-linecap="round" />`;
    }).join("");

    return `
      <g>
        <circle cx="${f(cx)}" cy="${f(cy)}" r="${f(r)}" fill="${pal.tire}" stroke="${pal.ink}" stroke-width="${inkW}" />
        <circle cx="${f(cx)}" cy="${f(cy)}" r="${f(r * 0.62)}" fill="${isSpoked ? "none" : pal.hub}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" />
        ${spokes}
        <circle cx="${f(cx)}" cy="${f(cy)}" r="${f(r * 0.18)}" fill="${pal.ink}" />
      </g>
    `;
  }

  function renderExhaustSmoke(cx, cy, phase, amount, smokeColor, inkColor) {
    if (amount <= 0.05) return "";
    let out = "";
    for (let i = 0; i < 3; i++) {
      const p = (phase + i / 3) % 1;
      const px = cx - p * 44;
      const py = cy - p * 16 + Math.sin(p * Math.PI * 2 + i) * 3;
      const r = (4.5 + p * 7.5) * amount;
      const op = Math.sin(p * Math.PI) * 0.72 * amount;
      out += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(r)}" fill="${smokeColor}" stroke="${inkColor}" stroke-width="1.5" opacity="${f(op)}" />`;
    }
    return out;
  }

  function render(state, solved, bp) {
    const p = bp.proportions;
    const pal = bp.palette;
    const fx = state.fx || {};
    const sc = solved.sc;
    const flip = solved.flip;
    const inkW = 2.8;
    const wAng = state.body.wheelAngle || 0;
    const bounceLocal = (state.body.bounce || 0);
    const pitchLocal = (state.body.pitch || 0);

    let bodyHtml = "";
    let wheelsHtml = "";
    let extraBehindHtml = "";

    if (bp.id === "car") {
      const halfWB = p.wheelBase * 0.5;
      extraBehindHtml = renderExhaustSmoke(-98, -20 + bounceLocal, state._smokePhase || 0.2, fx.smokeAmount || 0, pal.smoke, pal.ink);
      const beamHtml = (fx.headlight || 0) > 0.25
        ? `<polygon points="94,-38 158,-54 158,-12 94,-24" fill="${pal.headlight}" opacity="${f(fx.headlight * 0.35)}" filter="url(#softWash)" />`
        : "";
      const brakeHtml = (fx.brakelight || 0) > 0.2
        ? `<circle cx="-94" cy="-38" r="14" fill="${pal.taillight}" opacity="${f(fx.brakelight * 0.65)}" filter="url(#softWash)" />`
        : "";

      bodyHtml = `
        <g transform="translate(0, ${f(bounceLocal)}) rotate(${f(pitchLocal)}, 0, -24)">
          ${beamHtml}${brakeHtml}
          <!-- Car roof & window pillars (upper cabin around transparent glass) -->
          <path d="M -64 -54 L -48 -116 C -44 -124, -34 -126, -12 -126 L 26 -126 C 40 -126, 48 -118, 56 -96 L 64 -54 Z"
                fill="${pal.glass}" fill-opacity="0.32" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -40 -106 L -22 -64 M -26 -106 L -12 -74" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" opacity="0.55" />
          <path d="M -52 -118 C -46 -127, -34 -129, -10 -129 L 28 -129 C 42 -129, 49 -122, 54 -114 L -50 -114 Z"
                fill="${pal.roof}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <line x1="-2" y1="-116" x2="-2" y2="-54" stroke="${pal.ink}" stroke-width="3.2" />
          <!-- Steering wheel inside cabin -->
          <line x1="34" y1="-54" x2="22" y2="-74" stroke="${pal.trim}" stroke-width="3.2" stroke-linecap="round" />
          <line x1="16" y1="-78" x2="28" y2="-70" stroke="${pal.ink}" stroke-width="3.8" stroke-linecap="round" />
          <!-- Solid lower body & door (hides driver's lower body naturally) -->
          <path d="M -96 -20 L -94 -52 C -90 -58, -76 -58, -64 -56 L 64 -56 C 84 -55, 96 -46, 98 -32 L 98 -20 Z"
                fill="${pal.body}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -94 -28 L 96 -28 L 96 -20 L -96 -20 Z" fill="${pal.bodyShade}" opacity="0.65" />
          <rect x="-101" y="-24" width="16" height="9" rx="3" fill="${pal.trim}" stroke="${pal.ink}" stroke-width="2.2" />
          <rect x="85" y="-24" width="16" height="9" rx="3" fill="${pal.trim}" stroke="${pal.ink}" stroke-width="2.2" />
          <rect x="88" y="-44" width="10" height="12" rx="3" fill="${pal.headlight}" stroke="${pal.ink}" stroke-width="2" />
          <rect x="-96" y="-44" width="7" height="12" rx="2" fill="${pal.taillight}" stroke="${pal.ink}" stroke-width="2" />
          <line x1="-8" y1="-46" x2="4" y2="-46" stroke="${pal.ink}" stroke-width="2.4" stroke-linecap="round" />
        </g>
      `;
      wheelsHtml =
        renderWheel(-halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, false) +
        renderWheel(halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, false);
    } else if (bp.id === "van") {
      const halfWB = p.wheelBase * 0.5;
      extraBehindHtml = renderExhaustSmoke(-104, -20 + bounceLocal, state._smokePhase || 0.2, fx.smokeAmount || 0, pal.smoke, pal.ink);
      bodyHtml = `
        <g transform="translate(0, ${f(bounceLocal)}) rotate(${f(pitchLocal)}, 0, -24)">
          <!-- Roof rack -->
          <path d="M -78 -136 L -78 -144 L 30 -144 L 30 -136" fill="none" stroke="${pal.trim}" stroke-width="2.6" stroke-linejoin="round" />
          <rect x="-66" y="-158" width="32" height="14" rx="2" fill="#B88B5E" stroke="${pal.ink}" stroke-width="2.2" />
          <!-- Front cab window -->
          <path d="M 14 -62 L 14 -128 L 70 -126 C 84 -124, 92 -104, 96 -62 Z"
                fill="${pal.glass}" fill-opacity="0.34" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <!-- Van back & lower body -->
          <path d="M -100 -20 L -100 -122 C -100 -132, -92 -136, -80 -136 L 70 -136 C 84 -136, 92 -124, 96 -96 L 102 -54 L 102 -20 Z"
                fill="none" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -100 -122 C -100 -132, -92 -136, -80 -136 L 70 -136 L 70 -124 L 14 -124 L 14 -62 L -100 -62 Z"
                fill="${pal.roof}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -100 -62 L 100 -62 L 102 -20 L -100 -20 Z"
                fill="${pal.body}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <rect x="-78" y="-110" width="66" height="32" rx="4" fill="${pal.glass}" fill-opacity="0.7" stroke="${pal.ink}" stroke-width="2.4" />
          <rect x="92" y="-44" width="10" height="12" rx="3" fill="${pal.headlight}" stroke="${pal.ink}" stroke-width="2" />
          <rect x="-100" y="-46" width="7" height="14" rx="2" fill="${pal.taillight}" stroke="${pal.ink}" stroke-width="2" />
        </g>
      `;
      wheelsHtml =
        renderWheel(-halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, false) +
        renderWheel(halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, false);
    } else if (bp.id === "bike") {
      const halfWB = p.wheelBase * 0.5;
      const pedX = -4 + Math.cos(wAng * DEG) * 11;
      const pedY = -24 + Math.sin(wAng * DEG) * 11;
      wheelsHtml =
        renderWheel(-halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, true) +
        renderWheel(halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, true);
      bodyHtml = `
        <g transform="translate(0, ${f(bounceLocal)}) rotate(${f(pitchLocal)}, 0, -24)">
          <!-- Frame -->
          <polyline points="${f(-halfWB)},-22 -4,-24 -22,-66 26,-62 -4,-24" fill="none" stroke="${pal.body}" stroke-width="5.2" stroke-linecap="round" stroke-linejoin="round" />
          <polyline points="${f(-halfWB)},-22 -4,-24 -22,-66 26,-62 -4,-24" fill="none" stroke="${pal.ink}" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
          <line x1="${f(halfWB)}" y1="-22" x2="22" y2="-82" stroke="${pal.trim}" stroke-width="4.5" stroke-linecap="round" />
          <path d="M 18 -82 L 32 -82 C 36 -82, 36 -74, 30 -74" fill="none" stroke="${pal.ink}" stroke-width="3.2" stroke-linecap="round" />
          <!-- Saddle -->
          <line x1="-22" y1="-66" x2="-24" y2="-76" stroke="${pal.trim}" stroke-width="3.6" />
          <path d="M -34 -76 L -12 -76 C -10 -76, -12 -70, -20 -70 L -32 -70 Z" fill="${pal.trim}" stroke="${pal.ink}" stroke-width="2.2" />
          <!-- Crank & pedal -->
          <circle cx="-4" cy="-24" r="7" fill="${pal.hub}" stroke="${pal.ink}" stroke-width="2.2" />
          <line x1="-4" y1="-24" x2="${f(pedX)}" y2="${f(pedY)}" stroke="${pal.ink}" stroke-width="2.8" stroke-linecap="round" />
          <rect x="${f(pedX - 5)}" y="${f(pedY - 2)}" width="10" height="4" rx="1.5" fill="${pal.trim}" stroke="${pal.ink}" stroke-width="1.5" />
        </g>
      `;
    } else if (bp.id === "scooter") {
      const halfWB = p.wheelBase * 0.5;
      extraBehindHtml = renderExhaustSmoke(-64, -14 + bounceLocal, state._smokePhase || 0.2, fx.smokeAmount || 0, pal.smoke, pal.ink);
      wheelsHtml =
        renderWheel(-halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, false) +
        renderWheel(halfWB, -p.wheelR, p.wheelR, wAng, pal, inkW, false);
      bodyHtml = `
        <g transform="translate(0, ${f(bounceLocal)}) rotate(${f(pitchLocal)}, 0, -20)">
          <path d="M -56 -24 C -60 -42, -46 -56, -24 -56 L 0 -56 L 12 -22 L 26 -22 L 26 -72 L 38 -72 L 46 -26 L 54 -22 L -56 -20 Z"
                fill="${pal.body}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -44 -56 L -6 -56 C -2 -56, 2 -64, -6 -66 L -38 -66 C -44 -66, -46 -60, -44 -56 Z"
                fill="${pal.trim}" stroke="${pal.ink}" stroke-width="2.4" />
          <line x1="26" y1="-72" x2="20" y2="-84" stroke="${pal.trim}" stroke-width="4" stroke-linecap="round" />
          <circle cx="38" cy="-76" r="7" fill="${pal.headlight}" stroke="${pal.ink}" stroke-width="2.2" />
        </g>
      `;
    } else if (bp.id === "boat") {
      const wP = state._wavePhase || 0;
      const waveY = (x) => Math.sin(wP + x * 0.05) * 4;
      bodyHtml = `
        <g transform="translate(0, ${f(bounceLocal)}) rotate(${f(pitchLocal)}, 0, -18)">
          <!-- Boat hull -->
          <path d="M -88 -42 L 88 -42 C 78 -14, 56 -6, 0 -6 C -56 -6, -78 -14, -88 -42 Z"
                fill="${pal.body}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -82 -30 L 82 -30 L 72 -14 L -72 -14 Z" fill="${pal.bodyShade}" opacity="0.55" />
          <rect x="-24" y="-42" width="40" height="8" rx="2" fill="${pal.roof}" stroke="${pal.ink}" stroke-width="2.2" />
          <!-- Lantern on bow -->
          <line x1="72" y1="-42" x2="72" y2="-60" stroke="${pal.trim}" stroke-width="2.6" />
          <circle cx="72" cy="-64" r="6" fill="${pal.headlight}" stroke="${pal.ink}" stroke-width="2" />
        </g>
        <!-- Animated water ripples -->
        <path d="M -112 ${f(-6 + waveY(-112))} Q -56 ${f(-12 + waveY(-56))} 0 ${f(-6 + waveY(0))} T 112 ${f(-6 + waveY(112))}"
              fill="none" stroke="#5A9CB5" stroke-width="3.2" stroke-linecap="round" />
      `;
    }

    const honkSvg = (fx.honkPulse || 0) > 0.35 ? `
      <g transform="translate(102, ${f(-64 + bounceLocal)})" filter="url(#inkBleed)">
        <path d="M 4 -8 L 18 -18 M 8 0 L 24 0 M 4 8 L 16 18" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" />
        <text x="26" y="4" fill="${pal.ink}" font-family="Georgia, serif" font-size="13" font-weight="700">BEEP!</text>
      </g>
    ` : "";

    const speedSvg = (fx.speedLines || 0) > 0.3 ? `
      <g opacity="${f(fx.speedLines * 0.7)}" stroke="${pal.ink}" stroke-linecap="round">
        <line x1="-138" y1="${f(-76 + bounceLocal)}" x2="-106" y2="${f(-76 + bounceLocal)}" stroke-width="2.2" />
        <line x1="-152" y1="${f(-46 + bounceLocal)}" x2="-112" y2="${f(-46 + bounceLocal)}" stroke-width="2.6" />
      </g>
    ` : "";

    return `
      <g class="actor-vehicle" transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rootRot)}) scale(${f(sc * flip)}, ${f(sc)})" filter="url(#inkBleed)">
        ${extraBehindHtml}
        ${speedSvg}
        ${wheelsHtml}
        ${bodyHtml}
        ${honkSvg}
      </g>
    `;
  }

  function renderOverlay(solved) {
    const seat = solved.anchors?.seat;
    return `
      <g opacity="0.92">
        <circle class="ik-handle" data-handle="root" cx="${f(solved.rootPos.x)}" cy="${f(solved.rootPos.y)}" r="8" fill="#6bb5ca" stroke="#181715" stroke-width="2" />
        ${seat ? `<circle cx="${f(seat.x)}" cy="${f(seat.y)}" r="5" fill="#f3c15a" stroke="#181715" stroke-width="1.8" />` : ""}
      </g>
    `;
  }

  function getCycleSpec(cfg) {
    const mode = cfg.animation?.mode || "parked";
    const spd = cfg.animation?.speed || 1;
    const cycleDur = (2 * Math.PI) / (4.5 * spd);
    const totalFrames = Math.round(clamp(cycleDur * 18, 14, 42));
    const delayCs = Math.max(3, Math.round((cycleDur / totalFrames) * 100));
    return { mode, cycleDur, totalFrames, delayCs };
  }

  const SLIDER_GROUPS = [
    {
      title: "Vehicle & Motion",
      selects: [
        { path: "blueprint", label: "Vehicle", options: ["car", "van", "bike", "scooter", "boat"] },
        { path: "body.facing", label: "Facing", options: ["right", "left"] },
        { path: "animation.mode", label: "Mode", options: ["parked", "drive", "cruise", "honk", "brake"] }
      ],
      items: [
        { path: "root.x", label: "Root X", min: -50, max: 450, step: 1 },
        { path: "root.y", label: "Root Y", min: 200, max: 470, step: 1 },
        { path: "root.scale", label: "Scale", min: 0.4, max: 1.5, step: 0.02 },
        { path: "root.rotation", label: "Whole Rotation", min: -45, max: 45, step: 1 },
        { path: "fx.headlight", label: "Headlights", min: 0, max: 1, step: 0.05 },
        { path: "fx.smokeAmount", label: "Exhaust Smoke", min: 0, max: 1, step: 0.05 },
        { path: "scene.camera.zoom", label: "Camera Zoom", min: 0.45, max: 1.8, step: 0.02 }
      ]
    }
  ];

  C.registerFamily("vehicle", {
    label: "Vehicles",
    blueprintKey: "blueprint",
    defaultBlueprint: "car",
    defaultPreset: "parked",
    defaultState: BASE_STATE,
    blueprints: VEHICLES,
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
  // 6. MULTI-OBJECT VEHICLE & RIDER SCENES
  // =========================================================================
  C.registerScenePreset("roadTrip", {
    name: "Scene: Café Road Trip",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 274, zoom: 0.85 }
      },
      objects: [
        { id: "cafe_bg", family: "prop", blueprint: "cafe", preset: "calm", root: { x: 96, y: 444, scale: 0.88 }, z: 1 },
        { id: "tree_bg", family: "prop", blueprint: "tree", preset: "calm", root: { x: 326, y: 444, scale: 0.94 }, z: 2 },
        {
          id: "artist_driver", family: "character", character: "artist", preset: "sitting",
          attachTo: "hero_car", attachSlot: "seat", attachOffset: { x: 4, y: 4 },
          root: { scale: 0.48 },
          torso: { lean: 2, turn: 0.48 },
          head: { tilt: -2, turn: 0.45 },
          armL: { shoulderAngle: 32, elbowAngle: -20, handPose: "fist" },
          armR: { grab: { target: "hero_car", slot: "wheel", handPose: "fist" }, flipElbow: false },
          legL: { mode: "fk", hipAngle: 0, kneeAngle: 15, fadeBottom: true },
          legR: { mode: "fk", hipAngle: 0, kneeAngle: 15, fadeBottom: true },
          animation: { mode: "none" },
          scene: { prop: "none" },
          z: 3
        },
        { id: "hero_car", family: "vehicle", blueprint: "car", preset: "driving", root: { x: 185, y: 444, scale: 0.96 }, z: 4 },
        { id: "dog_chase", family: "animal", blueprint: "dog", preset: "running", root: { x: 324, y: 410, scale: 0.80 }, z: 5 }
      ]
    }
  });

  C.registerScenePreset("bikeCruise", {
    name: "Scene: Park Bike Cruise",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 274, zoom: 0.86 }
      },
      objects: [
        { id: "tree_l", family: "prop", blueprint: "tree", preset: "breezy", root: { x: 76, y: 444, scale: 1.02 }, z: 1 },
        { id: "bench_r", family: "prop", blueprint: "bench", preset: "calm", root: { x: 308, y: 444, scale: 0.94 }, z: 2 },
        { id: "city_bike", family: "vehicle", blueprint: "bike", preset: "driving", root: { x: 184, y: 444, scale: 1.0 }, z: 3 },
        {
          id: "det_rider", family: "character", character: "detective", preset: "sitting",
          attachTo: "city_bike", attachSlot: "seat", attachOffset: { x: 0, y: 2 },
          root: { scale: 0.68 },
          torso: { lean: 14, turn: 0.72 },
          head: { tilt: -6, turn: 0.76 },
          armL: { shoulderAngle: 26, elbowAngle: -16, handPose: "fist" },
          armR: { shoulderAngle: 20, elbowAngle: -14, handPose: "relaxed" },
          legL: { mode: "fk", hipAngle: 48, kneeAngle: 52, footAngle: 8, fadeBottom: false },
          legR: { mode: "fk", hipAngle: 68, kneeAngle: 28, footAngle: 8, fadeBottom: false },
          animation: { mode: "none" },
          scene: { prop: "none" },
          z: 4
        },
        { id: "bird_sky", family: "animal", blueprint: "bird", preset: "flying", root: { x: 290, y: 260, scale: 0.9 }, body: { facing: "left", flyingHeight: 140 }, z: 5 }
      ]
    }
  });

  C.registerScenePreset("harborBoat", {
    name: "Scene: Harbor Boat Cruise",
    state: {
      scene: {
        showGroundLine: false,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 280, zoom: 0.90 }
      },
      objects: [
        { id: "harbor_boat", family: "vehicle", blueprint: "boat", preset: "cruising", root: { x: 196, y: 430, scale: 1.05 }, z: 1 },
        {
          id: "bot_sailor", family: "character", character: "bot", preset: "waving",
          attachTo: "harbor_boat", attachSlot: "seat", attachOffset: { x: 0, y: 2 },
          root: { scale: 0.72 },
          torso: { lean: -4, turn: 0.25 },
          legL: { mode: "fk", hipAngle: 12, kneeAngle: 78, footAngle: 6, fadeBottom: true },
          legR: { mode: "fk", hipAngle: 20, kneeAngle: 70, footAngle: 6, fadeBottom: true },
          z: 2
        }
      ]
    }
  });
})();