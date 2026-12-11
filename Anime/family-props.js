(() => {
  "use strict";

  const C = window.AnimeCore;
  const { clamp, f, deepClone, deepMerge } = C;

  // =========================================================================
  // 1. BUILDINGS & WORLD PROPS BLUEPRINTS
  // =========================================================================
  const PROPS = {
    cafe: {
      id: "cafe",
      name: "Street Café",
      kind: "building",
      palette: {
        wall: "#F2E6D0", wallShadow: "#D7C6A9", roof: "#785D4E",
        awningA: "#C95E52", awningB: "#FCF7EE", trim: "#463D36",
        windowDay: "#CBE4EC", windowNight: "#FCE28B", door: "#8B6448",
        ink: "#24211F", smoke: "#DED9CE"
      },
      size: { w: 170, h: 175 }
    },
    house: {
      id: "house",
      name: "Cozy House",
      kind: "building",
      palette: {
        wall: "#EFE3CF", wallShadow: "#CFC0A8", roof: "#B5624D",
        trim: "#5C4B3E", windowDay: "#CFE5ED", windowNight: "#FCE28B",
        door: "#735847", ink: "#24211F", smoke: "#DED9CE"
      },
      size: { w: 165, h: 185 }
    },
    tree: {
      id: "tree",
      name: "Park Tree",
      kind: "foliage",
      palette: {
        trunk: "#7D5E47", trunkShadow: "#5C4332",
        leafA: "#7CB06C", leafB: "#5E9254", leafHighlight: "#A8CF8E",
        ink: "#24211F"
      },
      size: { w: 130, h: 205 }
    },
    streetlight: {
      id: "streetlight",
      name: "Streetlight",
      kind: "fixture",
      palette: {
        metal: "#3D4042", metalHighlight: "#676C70",
        glass: "#FFF3C4", ink: "#24211F"
      },
      size: { w: 60, h: 220 }
    },
    bench: {
      id: "bench",
      name: "Park Bench",
      kind: "furniture",
      palette: {
        wood: "#A87E56", woodShadow: "#805D3D",
        iron: "#3B3937", ink: "#24211F"
      },
      size: { w: 135, h: 66 }
    }
  };

  const BASE_STATE = {
    family: "prop",
    blueprint: "cafe",
    propOverrides: {},
    root: { x: 195, y: 444, rotation: 0, scale: 1.0, flipX: false },
    props: {
      sway: 0,
      lightOn: 0.25,
      smokeAmount: 0.85,
      signSwing: 0
    },
    animation: {
      mode: "calm", speed: 1.0, intensity: 1.0, transitionMs: 420
    },
    scene: {
      showGroundLine: true, groundY: 444, motionLines: "none",
      camera: { x: 195, y: 270, zoom: 0.92 }
    }
  };

  const PRESETS = {
    calm: deepClone(BASE_STATE),
    breezy: deepMerge(BASE_STATE, {
      animation: { mode: "breezy", speed: 1.2, intensity: 1.4, transitionMs: 360 }
    }),
    night: deepMerge(BASE_STATE, {
      props: { lightOn: 1.0, smokeAmount: 1.0 },
      animation: { mode: "night", speed: 1.0, intensity: 1.0, transitionMs: 420 }
    }),
    static: deepMerge(BASE_STATE, {
      props: { smokeAmount: 0 },
      animation: { mode: "none", speed: 1.0, intensity: 0, transitionMs: 300 }
    })
  };

  function resolveBlueprint(state) {
    const id = state.blueprint && PROPS[state.blueprint] ? state.blueprint : "cafe";
    const base = PROPS[id];
    return state.propOverrides && Object.keys(state.propOverrides).length > 0
      ? deepMerge(base, state.propOverrides)
      : deepClone(base);
  }

  function applyAnimation(base, bp, t) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "calm";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const w = t * spd * 2.2;

    if (mode === "calm" || mode === "night") {
      s.props.sway += Math.sin(w) * 0.28 * amp;
      s.props.signSwing += Math.sin(w * 2 + 0.4) * 3.5 * amp;
      if (mode === "night") {
        s.props.lightOn = clamp(0.88 + Math.sin(w * 4) * 0.08, 0.7, 1.0);
      }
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

  function solve(state) {
    return {
      rootPos: { x: state.root.x, y: state.root.y },
      scale: state.root.scale ?? 1,
      rotation: state.root.rotation ?? 0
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
    let inner = "";

    if (bp.id === "cafe") {
      const winColor = light > 0.5 ? pal.windowNight : pal.windowDay;
      const glowHtml = light > 0.35
        ? `<ellipse cx="-24" cy="-56" rx="34" ry="26" fill="url(#lampGlow)" opacity="${f(light * 0.75)}" filter="url(#softWash)" />`
        : "";
      inner = `
        ${renderSmokePuffs(48, -196, smokePhase, smokeAmt, sway, pal.smoke, pal.ink)}
        <rect x="38" y="-194" width="20" height="32" fill="#8C7464" stroke="${pal.ink}" stroke-width="2.5" />
        <rect x="-82" y="-158" width="164" height="158" rx="3" fill="${pal.wall}" stroke="${pal.ink}" stroke-width="3.0" />
        <rect x="52" y="-158" width="30" height="158" fill="${pal.wallShadow}" opacity="0.55" />
        <path d="M -90 -158 L 90 -158 L 80 -174 L -80 -174 Z" fill="${pal.roof}" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
        ${glowHtml}
        <rect x="-64" y="-82" width="66" height="54" rx="4" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.7" />
        <line x1="-31" y1="-82" x2="-31" y2="-28" stroke="${pal.ink}" stroke-width="2.1" />
        <path d="M -56 -73 L -41 -58 M -56 -62 L -46 -52" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" opacity="0.7" />
        <rect x="18" y="-86" width="46" height="86" rx="3" fill="${pal.door}" stroke="${pal.ink}" stroke-width="2.8" />
        <rect x="27" y="-76" width="28" height="34" rx="2" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.1" />
        <circle cx="56" cy="-38" r="3" fill="#EBD075" stroke="${pal.ink}" stroke-width="1.6" />
        <!-- Striped Awning -->
        <path d="M -88 -114 L 88 -114 L 94 -88 L -94 -88 Z" fill="${pal.awningA}" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        <path d="M -62 -114 L -36 -114 L -39 -88 L -67 -88 Z M -10 -114 L 16 -114 L 16 -88 L -11 -88 Z M 42 -114 L 68 -114 L 72 -88 L 44 -88 Z" fill="${pal.awningB}" stroke="${pal.ink}" stroke-width="2.0" />
        <rect x="-46" y="-146" width="92" height="22" rx="4" fill="#3B342E" stroke="${pal.ink}" stroke-width="2.4" />
        <text x="0" y="-131" text-anchor="middle" fill="#FCE9B8" font-family="Georgia, serif" font-size="13" font-weight="700" letter-spacing="2">CAFÉ</text>
        <!-- Hanging swinging cup sign -->
        <g transform="translate(-82, -134) rotate(${f(pr.signSwing || 0)})">
          <line x1="0" y1="0" x2="-18" y2="0" stroke="${pal.ink}" stroke-width="2.5" />
          <circle cx="-16" cy="14" r="12" fill="#FCF7EE" stroke="${pal.ink}" stroke-width="2.3" />
          <path d="M -21 12 L -11 12 L -12 19 L -20 19 Z" fill="#785D4E" stroke="${pal.ink}" stroke-width="1.5" />
        </g>
      `;
    } else if (bp.id === "house") {
      const winColor = light > 0.5 ? pal.windowNight : pal.windowDay;
      inner = `
        ${renderSmokePuffs(38, -198, smokePhase, smokeAmt, sway, pal.smoke, pal.ink)}
        <rect x="28" y="-196" width="20" height="44" fill="#8C7464" stroke="${pal.ink}" stroke-width="2.6" />
        <rect x="-72" y="-116" width="144" height="116" fill="${pal.wall}" stroke="${pal.ink}" stroke-width="3.0" />
        <rect x="44" y="-116" width="28" height="116" fill="${pal.wallShadow}" opacity="0.5" />
        <path d="M -88 -112 L 0 -184 L 88 -112 Z" fill="${pal.roof}" stroke="${pal.ink}" stroke-width="3.2" stroke-linejoin="round" />
        <rect x="-20" y="-68" width="40" height="68" rx="3" fill="${pal.door}" stroke="${pal.ink}" stroke-width="2.8" />
        <circle cx="12" cy="-34" r="2.8" fill="#EBD075" stroke="${pal.ink}" stroke-width="1.5" />
        <rect x="-58" y="-88" width="28" height="32" rx="2" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.4" />
        <line x1="-44" y1="-88" x2="-44" y2="-56" stroke="${pal.ink}" stroke-width="1.8" />
        <rect x="30" y="-88" width="28" height="32" rx="2" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.4" />
        <line x1="44" y1="-88" x2="44" y2="-56" stroke="${pal.ink}" stroke-width="1.8" />
        <circle cx="0" cy="-140" r="13" fill="${winColor}" stroke="${pal.ink}" stroke-width="2.4" />
      `;
    } else if (bp.id === "tree") {
      const skew = sway * 10;
      inner = `
        <path d="M -14 0 C -11 -45, -10 -80, -14 -105 L 14 -105 C 10 -78, 12 -44, 18 0 Z" fill="${pal.trunk}" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
        <path d="M 4 -102 C 16 -116, 26 -125, 34 -132" fill="none" stroke="${pal.trunk}" stroke-width="8" stroke-linecap="round" />
        <g transform="translate(0, -100) skewX(${f(skew)})">
          <path d="M -48 -18 C -64 -26, -66 -54, -46 -64 C -52 -88, -28 -108, -2 -102 C 20 -114, 52 -96, 48 -68 C 68 -56, 66 -24, 44 -16 C 30 -2, -28 -2, -48 -18 Z"
                fill="${pal.leafB}" stroke="${pal.ink}" stroke-width="3.0" stroke-linejoin="round" />
          <path d="M -38 -32 C -50 -42, -46 -64, -28 -70 C -26 -88, 4 -94, 22 -82 C 42 -78, 46 -50, 32 -36 C 14 -24, -22 -24, -38 -32 Z"
                fill="${pal.leafA}" stroke="${pal.ink}" stroke-width="2.2" />
          <ellipse cx="-12" cy="-68" rx="18" ry="10" fill="${pal.leafHighlight}" opacity="0.65" />
        </g>
      `;
    } else if (bp.id === "streetlight") {
      const glowHtml = light > 0.15
        ? `<circle cx="0" cy="-194" r="${f(34 + light * 22)}" fill="url(#lampGlow)" opacity="${f(light)}" filter="url(#softWash)" />`
        : "";
      inner = `
        ${glowHtml}
        <path d="M -11 0 L -7 -26 L 7 -26 L 11 0 Z" fill="${pal.metal}" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        <rect x="-4" y="-176" width="8" height="152" fill="${pal.metal}" stroke="${pal.ink}" stroke-width="2.6" />
        <path d="M -14 -176 L 14 -176 L 18 -206 L -18 -206 Z" fill="${pal.glass}" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
        <path d="M -22 -206 L 0 -222 L 22 -206 Z" fill="${pal.metal}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
      `;
    } else if (bp.id === "bench") {
      inner = `
        <path d="M -52 0 L -48 -28 M 52 0 L 48 -28 M -44 -26 L -48 -56 M 44 -26 L 48 -56" fill="none" stroke="${pal.iron}" stroke-width="5.2" stroke-linecap="round" />
        <rect x="-62" y="-56" width="124" height="12" rx="3" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.5" />
        <rect x="-62" y="-41" width="124" height="11" rx="3" fill="${pal.wood}" stroke="${pal.ink}" stroke-width="2.5" />
        <path d="M -64 -26 L 64 -26 L 68 -17 L -68 -17 Z" fill="${pal.woodShadow}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
      `;
    }

    return `
      <g transform="translate(${f(solved.rootPos.x)}, ${f(solved.rootPos.y)}) rotate(${f(solved.rotation)}) scale(${f(s * flip)}, ${f(s)})" filter="url(#inkBleed)">
        ${inner}
      </g>
    `;
  }

  function renderOverlay(solved) {
    return `
      <circle class="ik-handle" data-handle="root" cx="${f(solved.rootPos.x)}" cy="${f(solved.rootPos.y)}" r="8" fill="#6ec486" stroke="#181715" stroke-width="2" />
    `;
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
        { path: "blueprint", label: "Prop Type", options: ["cafe", "house", "tree", "streetlight", "bench"] },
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
    label: "Buildings & Props",
    blueprintKey: "blueprint",
    defaultBlueprint: "cafe",
    defaultPreset: "calm",
    defaultState: BASE_STATE,
    blueprints: PROPS,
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
  // 2. STARTER MULTI-OBJECT STAGE SCENES
  // =========================================================================
  C.registerScenePreset("streetWalk", {
    name: "Scene: Café Street Walk",
    state: {
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 270, zoom: 0.85 }
      },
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
      scene: {
        showGroundLine: true,
        groundY: 444,
        motionLines: "none",
        camera: { x: 195, y: 272, zoom: 0.86 }
      },
      objects: [
        { id: "tree_left", family: "prop", blueprint: "tree", preset: "breezy", root: { x: 84, y: 444, scale: 1.05 }, z: 1 },
        { id: "bench_mid", family: "prop", blueprint: "bench", preset: "calm", root: { x: 154, y: 444, scale: 0.96 }, z: 2 },
        { id: "detective_sit", family: "character", character: "detective", preset: "sitting", root: { x: 150, y: 342, scale: 0.82 }, scene: { prop: "none" }, z: 3 },
        { id: "bot_wave", family: "character", character: "bot", preset: "waving", root: { x: 295, y: 330, scale: 0.82 }, torso: { turn: -0.22 }, z: 4 }
      ]
    }
  });
})();