(() => {
  "use strict";

  const C = window.AnimeCore;
  const { clamp, f, deepClone, deepMerge } = C;

  // =========================================================================
  // 1. BUILDINGS, NARRATIVE PROPS & WORLD OBJECTS
  // =========================================================================
  const PROPS = {
    cafe: {
      id: "cafe", name: "Street Café", kind: "building",
      palette: {
        wall: "#F2E6D0", wallShadow: "#D7C6A9", roof: "#785D4E",
        awningA: "#C95E52", awningB: "#FCF7EE", trim: "#463D36",
        windowDay: "#CBE4EC", windowNight: "#FCE28B", door: "#8B6448",
        ink: "#24211F", smoke: "#DED9CE"
      }
    },
    house: {
      id: "house", name: "Cozy House", kind: "building",
      palette: {
        wall: "#EFE3CF", wallShadow: "#CFC0A8", roof: "#B5624D",
        trim: "#5C4B3E", windowDay: "#CFE5ED", windowNight: "#FCE28B",
        door: "#735847", ink: "#24211F", smoke: "#DED9CE"
      }
    },
    tree: {
      id: "tree", name: "Park Tree", kind: "foliage",
      palette: { trunk: "#7D5E47", leafA: "#7CB06C", leafB: "#5E9254", leafHighlight: "#A8CF8E", ink: "#24211F" }
    },
    streetlight: {
      id: "streetlight", name: "Streetlight", kind: "fixture",
      palette: { metal: "#3D4042", glass: "#FFF3C4", ink: "#24211F" }
    },
    bench: {
      id: "bench", name: "Park Bench", kind: "furniture",
      palette: { wood: "#A87E56", woodShadow: "#805D3D", iron: "#3B3937", ink: "#24211F" }
    },
    dorm_bed: {
      id: "dorm_bed", name: "Dorm Bed", kind: "narrative",
      palette: { frame: "#6E5540", mattress: "#ECE6DA", blanket: "#5B7894", blanketShade: "#445C73", pillow: "#FCF9F2", ink: "#24211F" }
    },
    desk: {
      id: "desk", name: "Study Desk & Lamp", kind: "narrative",
      palette: { wood: "#9C734E", woodShadow: "#735337", lamp: "#4A7868", glow: "#FFE899", ink: "#24211F" }
    },
    iceberg: {
      id: "iceberg", name: "Psychoanalytic Iceberg", kind: "narrative",
      palette: { tip: "#F5FCFF", tipShade: "#CBE9F5", subTop: "#5FB4CC", subDeep: "#25667D", ink: "#1B2A30" }
    },
    black_box: {
      id: "black_box", name: "Behaviorist Black Box", kind: "narrative",
      palette: { box: "#1E2026", boxSide: "#121318", border: "#4F5666", glow: "#F2C14E", ink: "#0C0D10" }
    },
    cage: {
      id: "cage", name: "Iron Cage", kind: "narrative",
      palette: { iron: "#4E545C", highlight: "#7A828C", ink: "#1D1F24" }
    },
    couch: {
      id: "couch", name: "Therapy Couch", kind: "narrative",
      palette: { leather: "#8F473E", shade: "#6B312A", wood: "#523B2A", pillow: "#E8D9C5", ink: "#24211F" }
    },
    bookshelf: {
      id: "bookshelf", name: "Library Bookshelf", kind: "narrative",
      palette: { wood: "#7D583E", back: "#4E3524", ink: "#24211F" }
    },
    mirror: {
      id: "mirror", name: "Standing Mirror", kind: "narrative",
      palette: { frame: "#C79E54", glass: "#D8EDF5", ink: "#24211F" }
    }
  };

  const BASE_STATE = {
    family: "prop",
    blueprint: "cafe",
    propOverrides: {},
    root: { x: 195, y: 444, rotation: 0, scale: 1.0, flipX: false },
    props: {
      sway: 0, lightOn: 0.4, smokeAmount: 0.8, signSwing: 0,
      blanketColor: null, label: ""
    },
    animation: { mode: "calm", speed: 1.0, intensity: 1.0, transitionMs: 420 },
    scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 270, zoom: 0.92 } }
  };

  const PRESETS = {
    calm: deepClone(BASE_STATE),
    breezy: deepMerge(BASE_STATE, { animation: { mode: "breezy", speed: 1.2, intensity: 1.4, transitionMs: 360 } }),
    night: deepMerge(BASE_STATE, { props: { lightOn: 1.0, smokeAmount: 1.0 }, animation: { mode: "night", speed: 1.0, intensity: 1.0, transitionMs: 420 } }),
    static: deepMerge(BASE_STATE, { props: { smokeAmount: 0 }, animation: { mode: "none", speed: 1.0, intensity: 0, transitionMs: 300 } })
  };

  function resolveBlueprint(state) {
    const id = state.blueprint && PROPS[state.blueprint] ? state.blueprint : "cafe";
    const base = PROPS[id];
    return state.propOverrides && Object.keys(state.propOverrides).length > 0 ? deepMerge(base, state.propOverrides) : deepClone(base);
  }

  function applyAnimation(base, bp, t) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "calm";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const w = t * spd * 2.2;
    s._phase = w;

    if (mode === "calm" || mode === "night") {
      s.props.sway += Math.sin(w) * 0.28 * amp;
      s.props.signSwing += Math.sin(w * 2 + 0.4) * 3.5 * amp;
      if (mode === "night") s.props.lightOn = clamp(0.88 + Math.sin(w * 4) * 0.08, 0.7, 1.0);
      s.props._smokePhase = (t * spd * 0.45) % 1;
    } else if (mode === "breezy") {
      s.props.sway += Math.sin(w * 1.5) * 0.7 * amp;
      s.props.signSwing += Math.sin(w * 3) * 8.5 * amp;
      s.props._smokePhase = (t * spd * 0.85) % 1;
    } else {
      s.props._smokePhase = 0.2;
    }
    return s;
  }

  function getDefaultGrip() {
    return { x: 0, y: -24, angle: 0 };
  }

  function solve(state, bp) {
    const sc = state.root.scale ?? 1;
    const rot = state.root.rotation ?? 0;
    const flip = state.root.flipX ? -1 : 1;
    const pr = state.props || {};
    const bedW = clamp(pr.bedLength || 220, 180, 380);
    const halfW = bedW * 0.5;
    const g = state.grip || { x: 0, y: -48 };
    const pt = C.rotatePt({ x: (g.x || 0) * sc * flip, y: (g.y || 0) * sc }, rot, { x: 0, y: 0 });
    const seatLocal = bp?.id === "couch"
      ? { x: -4, y: -80 }
      : (bp?.id === "dorm_bed" ? { x: 0, y: -74 } : { x: -6, y: -88 });
    const sPt = C.rotatePt({ x: seatLocal.x * sc * flip, y: seatLocal.y * sc }, rot, { x: 0, y: 0 });
    const sleeperUpper = pr._sleeperUpper ?? (115 * sc);
    const lyingLocalX = (-halfW + 34) + (sleeperUpper / Math.max(0.2, sc));
    const lyingPt = bp?.id === "dorm_bed"
      ? C.rotatePt({ x: lyingLocalX * sc * flip, y: -58 * sc }, rot, { x: 0, y: 0 })
      : sPt;
    return {
      rootPos: { x: state.root.x, y: state.root.y },
      scale: sc,
      rotation: rot,
      bedW,
      anchors: {
        grip: { x: state.root.x + pt.x, y: state.root.y + pt.y, angle: rot, scale: sc },
        seat: { x: state.root.x + sPt.x, y: state.root.y + sPt.y, angle: rot },
        lying: { x: state.root.x + lyingPt.x, y: state.root.y + lyingPt.y, angle: rot }
      }
    };
  }

  function renderSmokePuffs(cx, cy, phase, amount, windSkew, smokeColor, inkColor) {
    if (amount <= 0.05) return "";
    let out = "";
    for (let i = 0; i < 3; i++) {
      const p = (phase + i / 3) % 1;
      const py = cy - p * 46;
      const px = cx + Math.sin(p * Math.PI * 2 + i) * 5 + windSkew * p * 18;
      const r = (5 + p * 8) * amount;
      const op = Math.sin(p * Math.PI) * 0.78 * amount;
      out += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(r)}" fill="${smokeColor}" stroke="${inkColor}" stroke-width="1.6" opacity="${f(op)}" />`;
    }
    return out;
  }

  function render(state, solved, bp) {
    const s = solved.scale;
    const flip = state.root.flipX ? -1 : 1;
    const pal = bp.palette;
    const pr = state.props || {};
    const sway = pr.sway || 0;
    const light = clamp(pr.lightOn ?? 0.2, 0, 1);
    const smokeAmt = clamp(pr.smokeAmount ?? 0.8, 0, 1);
    const smokePhase = pr._smokePhase ?? 0.25;
    const wPhase = state._phase || 0;
    let inner = "";

    if (bp.id === "cafe") {
      const winColor = light > 0.5 ? pal.windowNight : pal.windowDay;
      const glowHtml = light > 0.35 ? `<ellipse cx="-24" cy="-56" rx="34" ry="26" fill="url(#lampGlow)" opacity="${f(light * 0.75)}" filter="url(#softWash)" />` : "";
      inner = `
        ${renderSmokePuffs(48, -196, smokePhase, smokeAmt, sway, pal.smoke, pal.ink)}
        <rect x="38" y="-194" width="20" height="32" fill="#8C7464" stroke="${pal.ink}" stroke-width="2.5" />
        <rect x="-82" y="-158" width="164" height="158" rx="3" fill="${pal.wall}" stroke="${pal.ink}" stroke-width="3.0" />
        <rect x="52" y="-158" width="30" height="158" fill="${pal.wallShadow}" opacity="0.55" />
        <path d="M -90 -158 L 90 -158 L 80 -174 L -80 -174 Z" fill="${pal.roof}" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
        ${glowHtml}
        <rect x="-64" y="-82" width="66" height="54" rx="4" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.7" />
        <line x1="-31" y1="-82" x2="-31" y2="-28" stroke="${pal.ink}" stroke-width="2.1" />
        <rect x="18" y="-86" width="46" height="86" rx="3" fill="${pal.door}" stroke="${pal.ink}" stroke-width="2.8" />
        <rect x="27" y="-76" width="28" height="34" rx="2" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.1" />
        <path d="M -88 -114 L 88 -114 L 94 -88 L -94 -88 Z" fill="${pal.awningA}" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        <path d="M -62 -114 L -36 -114 L -39 -88 L -67 -88 Z M -10 -114 L 16 -114 L 16 -88 L -11 -88 Z M 42 -114 L 68 -114 L 72 -88 L 44 -88 Z" fill="${pal.awningB}" stroke="${pal.ink}" stroke-width="2.0" />
        <rect x="-46" y="-146" width="92" height="22" rx="4" fill="#3B342E" stroke="${pal.ink}" stroke-width="2.4" />
        <text x="0" y="-131" text-anchor="middle" fill="#FCE9B8" font-family="Georgia, serif" font-size="13" font-weight="700" letter-spacing="2">CAFÉ</text>
      `;
    } else if (bp.id === "house") {
      const winColor = light > 0.5 ? pal.windowNight : pal.windowDay;
      inner = `
        ${renderSmokePuffs(38, -198, smokePhase, smokeAmt, sway, pal.smoke, pal.ink)}
        <rect x="28" y="-196" width="20" height="44" fill="#8C7464" stroke="${pal.ink}" stroke-width="2.6" />
        <rect x="-72" y="-116" width="144" height="116" fill="${pal.wall}" stroke="${pal.ink}" stroke-width="3.0" />
        <path d="M -88 -112 L 0 -184 L 88 -112 Z" fill="${pal.roof}" stroke="${pal.ink}" stroke-width="3.2" stroke-linejoin="round" />
        <rect x="-20" y="-68" width="40" height="68" rx="3" fill="${pal.door}" stroke="${pal.ink}" stroke-width="2.8" />
        <rect x="-58" y="-88" width="28" height="32" rx="2" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.4" />
        <rect x="30" y="-88" width="28" height="32" rx="2" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.4" />
      `;
    } else if (bp.id === "tree") {
      const skew = sway * 10;
      inner = `
        <path d="M -14 0 C -11 -45, -10 -80, -14 -105 L 14 -105 C 10 -78, 12 -44, 18 0 Z" fill="${pal.trunk}" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
        <g transform="translate(0, -100) skewX(${f(skew)})">
          <path d="M -48 -18 C -64 -26, -66 -54, -46 -64 C -52 -88, -28 -108, -2 -102 C 20 -114, 52 -96, 48 -68 C 68 -56, 66 -24, 44 -16 C 30 -2, -28 -2, -48 -18 Z" fill="${pal.leafB}" stroke="${pal.ink}" stroke-width="3.0" stroke-linejoin="round" />
          <path d="M -38 -32 C -50 -42, -46 -64, -28 -70 C -26 -88, 4 -94, 22 -82 C 42 -78, 46 -50, 32 -36 C 14 -24, -22 -24, -38 -32 Z" fill="${pal.leafA}" stroke="${pal.ink}" stroke-width="2.2" />
        </g>
      `;
    } else if (bp.id === "streetlight") {
      const glowHtml = light > 0.15 ? `<circle cx="0" cy="-194" r="${f(34 + light * 22)}" fill="url(#lampGlow)" opacity="${f(light)}" filter="url(#softWash)" />` : "";
      inner = `
        ${glowHtml}
        <path d="M -11 0 L -7 -26 L 7 -26 L 11 0 Z" fill="${pal.metal}" stroke="${pal.ink}" stroke-width="2.8" />
        <rect x="-4" y="-176" width="8" height="152" fill="${pal.metal}" stroke="${pal.ink}" stroke-width="2.6" />
        <path d="M -14 -176 L 14 -176 L 18 -206 L -18 -206 Z" fill="${pal.glass}" stroke="${pal.ink}" stroke-width="2.6" />
        <path d="M -22 -206 L 0 -222 L 22 -206 Z" fill="${pal.metal}" stroke="${pal.ink}" stroke-width="2.7" />
      `;
    } else if (bp.id === "bench") {
      inner = `
        <path d="M -64 0 L -60 -62 M 64 0 L 60 -62 M -56 -62 L -60 -118 M 56 -62 L 60 -118" fill="none" stroke="${pal.iron}" stroke-width="6" stroke-linecap="round" />
        <path d="M -72 -62 L -72 -82 L -52 -82 M 72 -62 L 72 -82 L 52 -82" fill="none" stroke="${pal.iron}" stroke-width="5" stroke-linecap="round" stroke-linejoin="round" />
        <rect x="-78" y="-116" width="156" height="17" rx="3" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.6" />
        <rect x="-78" y="-94" width="156" height="16" rx="3" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.6" />
        <path d="M -82 -64 L 82 -64 L 86 -50 L -86 -50 Z" fill="${pal.woodShadow}" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        <line x1="-60" y1="-22" x2="60" y2="-22" stroke="${pal.iron}" stroke-width="4" stroke-linecap="round" />
      `;
    } else if (bp.id === "dorm_bed") {
      const bCol = pr.blanketColor || pal.blanket;
      const bedW = solved.bedW || 220;
      const halfW = bedW * 0.5;
      const hasSleeper = Boolean(pr._hasSleeper);
      inner = `
        <!-- Bed legs & frame (dynamically sized to sleeper) -->
        <rect x="${f(-halfW - 12)}" y="-86" width="14" height="86" rx="3" fill="${pal.frame}" stroke="${pal.ink}" stroke-width="2.8" />
        <rect x="${f(halfW - 2)}" y="-56" width="12" height="56" rx="3" fill="${pal.frame}" stroke="${pal.ink}" stroke-width="2.8" />
        <!-- Mattress & Pillow -->
        <rect x="${f(-halfW)}" y="-46" width="${f(bedW)}" height="22" rx="4" fill="${pal.mattress}" stroke="${pal.ink}" stroke-width="2.6" />
        <ellipse cx="${f(-halfW + 34)}" cy="-53" rx="26" ry="10" fill="${pal.pillow}" stroke="${pal.ink}" stroke-width="2.4" />
        ${!hasSleeper ? `
          <path d="M ${f(-halfW + 72)} -50 C ${f(-halfW + 105)} -56, ${f(halfW - 35)} -56, ${f(halfW)} -48 L ${f(halfW)} -20 L ${f(-halfW + 68)} -20 Z" fill="${bCol}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
          <path d="M ${f(-halfW + 70)} -48 C ${f(-halfW + 84)} -44, ${f(-halfW + 88)} -30, ${f(-halfW + 82)} -20 L ${f(-halfW + 68)} -20 Z" fill="${pal.blanketShade}" opacity="0.65" />
          <rect x="${f(-halfW - 4)}" y="-26" width="${f(bedW + 8)}" height="13" rx="2" fill="${pal.frame}" stroke="${pal.ink}" stroke-width="2.8" />
        ` : `
          <rect x="${f(-halfW - 4)}" y="-26" width="${f(bedW + 8)}" height="13" rx="2" fill="${pal.frame}" stroke="${pal.ink}" stroke-width="2.8" />
        `}
      `;
    } else if (bp.id === "desk") {
      const cone = light > 0.2 ? `<polygon points="-50,-116 -24,-116 14,-74 -84,-74" fill="${pal.glow}" opacity="${f(light * 0.36)}" filter="url(#softWash)" />` : "";
      inner = `
        ${cone}
        <!-- Desk legs & top -->
        <rect x="-78" y="-72" width="12" height="72" fill="${pal.woodShadow}" stroke="${pal.ink}" stroke-width="2.6" />
        <rect x="66" y="-72" width="12" height="72" fill="${pal.woodShadow}" stroke="${pal.ink}" stroke-width="2.6" />
        <rect x="-90" y="-82" width="180" height="14" rx="3" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.8" />
        <!-- Books & Mug -->
        <rect x="28" y="-96" width="44" height="14" rx="2" fill="#9E4747" stroke="${pal.ink}" stroke-width="2.2" />
        <rect x="34" y="-108" width="36" height="12" rx="2" fill="#4E7EA3" stroke="${pal.ink}" stroke-width="2.2" />
        <rect x="-10" y="-100" width="16" height="18" rx="2" fill="#FAF6EC" stroke="${pal.ink}" stroke-width="2.1" />
        <!-- Articulated Lamp -->
        <rect x="-70" y="-88" width="24" height="6" rx="2" fill="${pal.lamp}" stroke="${pal.ink}" stroke-width="2.1" />
        <polyline points="-58,-88 -64,-114 -42,-124" fill="none" stroke="${pal.ink}" stroke-width="3.6" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M -52 -128 L -28 -118 L -38 -108 L -54 -116 Z" fill="${pal.lamp}" stroke="${pal.ink}" stroke-width="2.4" stroke-linejoin="round" />
      `;
    } else if (bp.id === "iceberg") {
      const bob = Math.sin(wPhase) * 3.5;
      inner = `
        <g transform="translate(0, ${f(bob)})">
          <!-- Massive Submerged Unconscious Base -->
          <polygon points="-78,-84 78,-84 108,-18 68,54 14,96 -46,84 -98,16 -92,-54"
                   fill="${pal.subDeep}" stroke="${pal.ink}" stroke-width="3.0" stroke-linejoin="round" />
          <polygon points="-78,-84 18,-84 42,-12 -18,74 -62,48 -88,-32"
                   fill="${pal.subTop}" opacity="0.72" />
          <path d="M -18 -84 L -12 -16 L -48 44 M 34 -84 L 26 24 L 64 46" fill="none" stroke="#9CEBFF" stroke-width="2.1" opacity="0.55" />
          <!-- Tiny Conscious Tip Above Water -->
          <polygon points="-44,-84 -14,-154 16,-132 36,-146 58,-84"
                   fill="${pal.tip}" stroke="${pal.ink}" stroke-width="3.0" stroke-linejoin="round" />
          <polygon points="-14,-154 16,-132 10,-84 -24,-84" fill="${pal.tipShade}" opacity="0.65" />
        </g>
      `;
    } else if (bp.id === "black_box") {
      const pulse = 0.65 + Math.sin(wPhase * 2) * 0.35;
      inner = `
        <!-- 3D Side & Top Depth -->
        <polygon points="-70,-136 -48,-156 84,-156 62,-136" fill="#2F333D" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        <polygon points="62,-136 84,-156 84,-24 62,-4" fill="${pal.boxSide}" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        <!-- Front Face -->
        <rect x="-70" y="-136" width="132" height="132" rx="4" fill="${pal.box}" stroke="${pal.ink}" stroke-width="3.2" />
        <rect x="-60" y="-126" width="112" height="112" rx="3" fill="none" stroke="${pal.border}" stroke-width="1.8" stroke-dasharray="6 4" />
        <!-- Input & Output Ports -->
        <rect x="-82" y="-82" width="14" height="24" rx="2" fill="${pal.glow}" stroke="${pal.ink}" stroke-width="2.4" />
        <rect x="60" y="-82" width="14" height="24" rx="2" fill="#5CE1E6" stroke="${pal.ink}" stroke-width="2.4" />
        <text x="-4" y="-54" text-anchor="middle" fill="${pal.glow}" font-family="Georgia, serif" font-size="48" font-weight="700" opacity="${f(pulse)}">?</text>
        ${pr.label ? `<text x="-4" y="-16" text-anchor="middle" fill="#D4DAE6" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="11" font-weight="700">${pr.label}</text>` : ""}
      `;
    } else if (bp.id === "cage") {
      inner = `
        <rect x="-74" y="-176" width="148" height="176" rx="4" fill="none" stroke="${pal.iron}" stroke-width="5.5" />
        <rect x="-74" y="-176" width="148" height="176" rx="4" fill="none" stroke="${pal.ink}" stroke-width="2.2" />
        ${[-44, -15, 15, 44].map(bx => `
          <line x1="${bx}" y1="-176" x2="${bx}" y2="0" stroke="${pal.iron}" stroke-width="6" />
          <line x1="${bx - 1.5}" y1="-176" x2="${bx - 1.5}" y2="0" stroke="${pal.highlight}" stroke-width="1.6" />
        `).join("")}
        <rect x="-78" y="-182" width="156" height="12" rx="3" fill="${pal.iron}" stroke="${pal.ink}" stroke-width="2.6" />
        <rect x="-78" y="-8" width="156" height="10" rx="3" fill="${pal.iron}" stroke="${pal.ink}" stroke-width="2.6" />
      `;
    } else if (bp.id === "couch") {
      inner = `
        <rect x="-92" y="-22" width="11" height="22" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.4" />
        <rect x="81" y="-22" width="11" height="22" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.4" />
        <path d="M -98 -78 C -102 -106, -76 -116, -52 -96 L 72 -70 C 98 -70, 108 -46, 102 -20 L -98 -20 Z" fill="${pal.leather}" stroke="${pal.ink}" stroke-width="3.0" stroke-linejoin="round" />
        <rect x="-100" y="-56" width="202" height="26" rx="7" fill="${pal.shade}" stroke="${pal.ink}" stroke-width="2.6" />
        <ellipse cx="-64" cy="-76" rx="24" ry="13" transform="rotate(-18 -64 -76)" fill="${pal.pillow}" stroke="${pal.ink}" stroke-width="2.4" />
      `;
    } else if (bp.id === "bookshelf") {
      const bookCols = ["#C95E52", "#5C8FA8", "#E0A84B", "#6F9E6B", "#8E6B9E"];
      let books = "";
      for (let row = 0; row < 3; row++) {
        const y = -132 + row * 44;
        for (let b = 0; b < 6; b++) {
          const h = 24 + ((b + row) % 3) * 4;
          books += `<rect x="${-56 + b * 18}" y="${y - h}" width="14" height="${h}" rx="1.5" fill="${bookCols[(b + row) % bookCols.length]}" stroke="${pal.ink}" stroke-width="1.8" />`;
        }
      }
      inner = `
        <rect x="-68" y="-182" width="136" height="182" rx="3" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="3.0" />
        <rect x="-60" y="-172" width="120" height="160" fill="${pal.back}" stroke="${pal.ink}" stroke-width="2.0" />
        <line x1="-60" y1="-132" x2="60" y2="-132" stroke="${pal.wood}" stroke-width="7" />
        <line x1="-60" y1="-88" x2="60" y2="-88" stroke="${pal.wood}" stroke-width="7" />
        <line x1="-60" y1="-44" x2="60" y2="-44" stroke="${pal.wood}" stroke-width="7" />
        ${books}
      `;
    } else if (bp.id === "mirror") {
      inner = `
        <path d="M -38 0 L -32 -26 M 38 0 L 32 -26" stroke="${pal.frame}" stroke-width="6" stroke-linecap="round" />
        <ellipse cx="0" cy="-98" rx="44" ry="78" fill="${pal.frame}" stroke="${pal.ink}" stroke-width="3.0" />
        <ellipse cx="0" cy="-98" rx="34" ry="68" fill="${pal.glass}" stroke="${pal.ink}" stroke-width="2.4" />
        <path d="M -18 -134 L 12 -104 M -22 -114 L 16 -76" stroke="#FFFFFF" stroke-width="3.2" stroke-linecap="round" opacity="0.7" />
      `;
    }

    return `
      <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * flip)}, ${f(s)})" filter="url(#inkBleed)">
        ${inner}
      </g>
    `;
  }

  function renderCoverCap(solved, state, bp, slot) {
    if (bp?.id !== "dorm_bed" || slot !== "lying") return "";
    const s = solved.scale;
    const flip = state.root.flipX ? -1 : 1;
    const pal = bp.palette;
    const pr = state.props || {};
    const bCol = pr.blanketColor || pal.blanket;
    const bedW = solved.bedW || 220;
    const halfW = bedW * 0.5;
    const coverStart = -halfW + 78;
    const midX = (coverStart + halfW) * 0.5;
    return `
      <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * flip)}, ${f(s)})" filter="url(#inkBleed)">
        <!-- Cozy tucked blanket draped over sleeper's torso & legs -->
        <path d="M ${f(coverStart)} -68 C ${f(coverStart + 36)} -74, ${f(midX + 24)} -72, ${f(halfW)} -52 L ${f(halfW)} -20 L ${f(coverStart - 4)} -20 C ${f(coverStart - 8)} -38, ${f(coverStart - 6)} -56, ${f(coverStart)} -68 Z"
              fill="${bCol}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
        <!-- Folded top edge & soft fabric creases -->
        <path d="M ${f(coverStart)} -68 C ${f(coverStart + 10)} -54, ${f(coverStart + 12)} -36, ${f(coverStart + 6)} -20 L ${f(coverStart - 4)} -20 C ${f(coverStart - 8)} -38, ${f(coverStart - 6)} -56, ${f(coverStart)} -68 Z"
              fill="${pal.blanketShade}" opacity="0.7" />
        <path d="M ${f(coverStart + 28)} -44 Q ${f(midX)} -52 ${f(halfW - 22)} -38" fill="none" stroke="${pal.ink}" stroke-width="1.8" opacity="0.32" stroke-linecap="round" />
        <!-- Front bed side rail over blanket bottom -->
        <rect x="${f(-halfW - 4)}" y="-26" width="${f(bedW + 8)}" height="13" rx="2" fill="${pal.frame}" stroke="${pal.ink}" stroke-width="2.8" />
      </g>
    `;
  }

  function renderOverlay(solved) {
    return `<circle class="ik-handle" data-handle="root" cx="${f(solved.rootPos.x)}" cy="${f(solved.rootPos.y)}" r="8" fill="#6ec486" stroke="#181715" stroke-width="2" />`;
  }

  function getCycleSpec(cfg) {
    const mode = cfg.animation?.mode || "calm";
    const spd = cfg.animation?.speed || 1;
    const cycleDur = mode === "none" ? 1.2 : (2 * Math.PI) / (2.2 * spd);
    const totalFrames = Math.round(clamp(cycleDur * 18, 12, 42));
    const delayCs = Math.max(4, Math.round((cycleDur / totalFrames) * 100));
    return { mode, cycleDur, totalFrames, delayCs };
  }

  const SLIDER_GROUPS = [
    {
      title: "Prop Placement & Style",
      selects: [
        { path: "blueprint", label: "Prop Type", options: Object.keys(PROPS) },
        { path: "animation.mode", label: "Motion Mode", options: ["calm", "breezy", "night", "none"] }
      ],
      items: [
        { path: "root.x", label: "Root X", min: -50, max: 450, step: 1 },
        { path: "root.y", label: "Root Y", min: 150, max: 480, step: 1 },
        { path: "root.scale", label: "Scale", min: 0.35, max: 1.5, step: 0.02 },
        { path: "root.rotation", label: "Rotation", min: -45, max: 45, step: 1 },
        { path: "props.lightOn", label: "Light Glow", min: 0, max: 1, step: 0.05 },
        { path: "props.smokeAmount", label: "Smoke Puffs", min: 0, max: 1, step: 0.05 },
        { path: "scene.camera.zoom", label: "Camera Zoom", min: 0.45, max: 1.8, step: 0.02 }
      ]
    }
  ];

  C.registerFamily("prop", {
    label: "Buildings & Narrative Props",
    blueprintKey: "blueprint",
    defaultBlueprint: "cafe",
    defaultPreset: "calm",
    defaultState: BASE_STATE,
    blueprints: PROPS,
    presets: PRESETS,
    sliderGroups: SLIDER_GROUPS,
    resolveBlueprint,
    applyAnimation,
    getDefaultGrip,
    solve,
    render,
    renderCoverCap,
    renderOverlay,
    getCycleSpec
  });

  C.registerScenePreset("streetWalk", {
    name: "Scene: Café Street Walk",
    state: {
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 270, zoom: 0.85 } },
      objects: [
        { id: "cafe_bg", family: "prop", blueprint: "cafe", preset: "night", root: { x: 112, y: 444, scale: 0.92 }, z: 1 },
        { id: "tree_bg", family: "prop", blueprint: "tree", preset: "calm", root: { x: 325, y: 444, scale: 0.96 }, z: 2 },
        { id: "lamp_bg", family: "prop", blueprint: "streetlight", preset: "night", root: { x: 255, y: 444, scale: 0.95 }, z: 3 },
        { id: "hero_walk", family: "character", character: "artist", preset: "walking", root: { x: 196, y: 312, scale: 0.82 }, z: 4 }
      ]
    }
  });

  C.registerScenePreset("parkHangout", {
    name: "Scene: Park Bench Hangout",
    state: {
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 272, zoom: 0.86 } },
      objects: [
        { id: "tree_left", family: "prop", blueprint: "tree", preset: "breezy", root: { x: 64, y: 444, scale: 1.05 }, z: 1 },
        { id: "bench_mid", family: "prop", blueprint: "bench", preset: "calm", root: { x: 152, y: 444, scale: 0.96 }, z: 2 },
        { id: "detective_sit", family: "character", character: "detective", preset: "sitting", attachTo: "bench_mid", attachSlot: "seat", root: { scale: 0.82 }, scene: { prop: "none" }, z: 3 },
        { id: "bot_wave", family: "character", character: "bot", preset: "waving", root: { x: 312, y: 330, scale: 0.82 }, torso: { turn: -0.24 }, armL: { shoulderAngle: 106, elbowAngle: -16, handPose: "relaxed" }, z: 4 }
      ]
    }
  });
})();