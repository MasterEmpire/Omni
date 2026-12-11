(() => {
  "use strict";

  const C = window.AnimeCore;
  const {
    DEG, clamp, lerp, smoothstep, f,
    deepClone, deepMerge, lerpState,
    vecAdd, vecSub, vecScale, rotatePt,
    solveTwoBoneIK, renderLimbTwoSegment
  } = C;

  // =========================================================================
  // 1. CHARACTER BLUEPRINTS (PROPORTIONS, PALETTE, STYLE, CUSTOM SLOTS)
  // =========================================================================
  const CHARACTERS = {
    artist: {
      id: "artist",
      name: "Beret Artist",
      proportions: {
        spineLen: 84, neckLen: 22, shoulderW: 33, hipW: 30,
        upperArmL: 96, foreArmL: 56, upperArmR: 68, foreArmR: 56,
        thighLen: 64, shinLen: 58, armRadius: 17.5, legRadius: 19, headScale: 1.0
      },
      palette: {
        skin: "#FAF6EC", skinShadow: "#CFC9BE", ink: "#24211F",
        hair: "#EAE5DC", hairShadow: "#9E9A94",
        shirt: "#E6F2F5", shirtTorso: "#B4DFEB", collar: "#B0DBE7",
        cuff: "#E8F3F6", pants: "#625D58", boot: "#3F3B37",
        apron: "#FCF9F2", outfitAccent: "#EBD792"
      },
      style: {
        inkWidth: 2.8, pencilTexture: true,
        eyeStyle: "comic", noseStyle: "bulbous", hairStyle: "wild",
        hatStyle: "beret", outfitStyle: "apron", glasses: "none", mustache: "none"
      },
      slots: { headBack: () => "", headFront: () => "", chestFront: () => "", handR: () => "" }
    },

    detective: {
      id: "detective",
      name: "Noir Detective",
      proportions: {
        spineLen: 90, neckLen: 24, shoulderW: 36, hipW: 29,
        upperArmL: 84, foreArmL: 62, upperArmR: 78, foreArmR: 62,
        thighLen: 70, shinLen: 64, armRadius: 16, legRadius: 17.5, headScale: 0.96
      },
      palette: {
        skin: "#F4E8D8", skinShadow: "#C9B7A2", ink: "#1F1D1B",
        hair: "#3F3934", hairShadow: "#282420",
        shirt: "#9D8E79", shirtTorso: "#7A6D5D", collar: "#DFD7C8",
        cuff: "#857764", pants: "#383532", boot: "#262320",
        apron: "#9D8E79", outfitAccent: "#6E6151"
      },
      style: {
        inkWidth: 2.8, pencilTexture: true,
        eyeStyle: "comic", noseStyle: "pointed", hairStyle: "slick",
        hatStyle: "fedora", outfitStyle: "trenchcoat", glasses: "none", mustache: "bushy"
      },
      slots: {
        headBack: () => "",
        headFront: () => "",
        chestFront: () => "",
        handR: (handPose, animMode) => (handPose === "fist" || handPose === "point") && animMode !== "run" && animMode !== "walk" ? `
          <g transform="translate(26, -6) rotate(-25)">
            <line x1="0" y1="6" x2="0" y2="-22" stroke="#5A422E" stroke-width="4.5" stroke-linecap="round" />
            <circle cx="0" cy="-35" r="15" fill="#CFE9F2" fill-opacity="0.55" stroke="#24211F" stroke-width="3.2" />
            <path d="M -8 -41 Q -3 -45 4 -42" fill="none" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" />
          </g>
        ` : ""
      }
    },

    bot: {
      id: "bot",
      name: "Scrap Bot",
      proportions: {
        spineLen: 78, neckLen: 20, shoulderW: 38, hipW: 32,
        upperArmL: 78, foreArmL: 52, upperArmR: 78, foreArmR: 52,
        thighLen: 60, shinLen: 56, armRadius: 16.5, legRadius: 18, headScale: 1.02
      },
      palette: {
        skin: "#C9D4DA", skinShadow: "#8E9BA3", ink: "#1E2226",
        hair: "#7B8A94", hairShadow: "#525E66",
        shirt: "#7BA7BC", shirtTorso: "#5F8BA1", collar: "#4A6675",
        cuff: "#48545C", pants: "#4F5A61", boot: "#31383D",
        apron: "#8CA2AE", outfitAccent: "#F2B649"
      },
      style: {
        inkWidth: 3.0, pencilTexture: false,
        eyeStyle: "visor", noseStyle: "plate", hairStyle: "antenna",
        hatStyle: "none", outfitStyle: "armor", glasses: "none", mustache: "none"
      },
      slots: {
        headBack: () => "",
        headFront: () => `
          <circle cx="-46" cy="22" r="7" fill="#5D6B73" stroke="#1E2226" stroke-width="2.4" />
          <circle cx="44" cy="18" r="5.5" fill="#5D6B73" stroke="#1E2226" stroke-width="2.4" />
        `,
        chestFront: () => `
          <circle cx="0" cy="-2" r="13" fill="#2B343B" stroke="#1E2226" stroke-width="2.5" />
          <circle cx="0" cy="-2" r="7" fill="#63E2F5" stroke="#1E2226" stroke-width="1.6" />
        `,
        handR: () => ""
      }
    }
  };

  // =========================================================================
  // 2. BASE STATE & ALL FIXED POSES
  // =========================================================================
  const BASE_STATE = {
    family: "character",
    character: "artist",
    characterOverrides: {},
    root: { x: 196, y: 345, rotation: 0, scale: 1 },
    torso: { lean: -2, squash: 1, turn: 0 },
    head: { tilt: -3, turn: 0.14, pitch: 0 },
    armL: {
      mode: "fk", shoulderAngle: 142, elbowAngle: -98,
      targetX: 122, targetY: 344, flipElbow: true,
      handPose: "hip", zOrder: "front"
    },
    armR: {
      mode: "fk", shoulderAngle: -38, elbowAngle: -6,
      targetX: 322, targetY: 161, flipElbow: false,
      handPose: "fist", zOrder: "back"
    },
    legL: {
      mode: "fk", hipAngle: 108, kneeAngle: 6, footAngle: 14,
      targetX: 120, targetY: 482, flipKnee: false, fadeBottom: true
    },
    legR: {
      mode: "fk", hipAngle: 70, kneeAngle: -2, footAngle: -10,
      targetX: 277, targetY: 482, flipKnee: false, fadeBottom: true
    },
    face: {
      browAnger: 1.0, browHeight: 0,
      eyeOpenL: 1.05, eyeOpenR: 1.05, eyeSquint: 0.08,
      gazeX: 0.35, gazeY: -0.2,
      mouthOpen: 0.92, mouthCurve: -0.68, mouthWidth: 1.0,
      tongueOut: 0.85, noseBlush: 1.0, eyeBags: 1.0, sweatDrops: 1.0
    },
    cloth: {
      apronBillow: 0, apronLift: 0, hairWildness: 1.0, beretLift: 0, beretTilt: 0
    },
    animation: {
      mode: "none", speed: 1.0, intensity: 1.0, transitionMs: 420, keyframes: []
    },
    scene: {
      showGroundLine: true, groundY: 397, motionLines: "rightSwoosh",
      camera: { x: 195, y: 250, zoom: 1.0 }
    }
  };

  const PRESETS = {
    angry: deepClone(BASE_STATE),
    idle: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 1, squash: 1, turn: 0.16 },
      head: { tilt: 2, turn: 0.12, pitch: 0 },
      armL: { shoulderAngle: 108, elbowAngle: -16, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: 72, elbowAngle: 14, handPose: "relaxed", zOrder: "back" },
      legL: { hipAngle: 96, kneeAngle: 2, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 84, kneeAngle: -2, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.05, browHeight: 0.1, eyeOpenL: 1.0, eyeOpenR: 1.0, eyeSquint: 0.05,
        gazeX: 0.12, gazeY: 0, mouthOpen: 0.03, mouthCurve: 0.38, tongueOut: 0,
        noseBlush: 0.28, eyeBags: 0.45, sweatDrops: 0
      },
      animation: { mode: "breathe", speed: 0.85, intensity: 0.7, transitionMs: 460 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    laughing: deepMerge(BASE_STATE, {
      torso: { lean: -8, squash: 1.02 },
      head: { tilt: -14, turn: 0.08 },
      armL: { shoulderAngle: 128, elbowAngle: -88, handPose: "hip", zOrder: "front" },
      armR: { shoulderAngle: 25, elbowAngle: -115, handPose: "open", zOrder: "front" },
      legL: { hipAngle: 103, kneeAngle: 5, fadeBottom: true },
      legR: { hipAngle: 75, kneeAngle: -4, fadeBottom: true },
      face: {
        browAnger: -0.25, browHeight: 0.55, eyeOpenL: 0.4, eyeOpenR: 0.4, eyeSquint: 0.9,
        gazeX: 0.1, gazeY: -0.1, mouthOpen: 0.95, mouthCurve: 1.0, mouthWidth: 1.15,
        tongueOut: 0.7, noseBlush: 1.15, eyeBags: 0.35, sweatDrops: 0.3
      },
      cloth: { beretLift: 0.12, beretTilt: -6, hairWildness: 1.08 },
      animation: { mode: "laugh", speed: 1.2, intensity: 1.0, transitionMs: 400 },
      scene: { motionLines: "none", camera: { x: 195, y: 250, zoom: 1.0 } }
    }),
    walking: deepMerge(BASE_STATE, {
      root: { x: 195, y: 304, rotation: 0, scale: 0.92 },
      torso: { lean: 1, squash: 1, turn: 0.76 },
      head: { tilt: 0, turn: 0.84 },
      armL: { handPose: "relaxed", zOrder: "front" },
      armR: { handPose: "relaxed", zOrder: "back" },
      legL: { fadeBottom: false, flipKnee: false },
      legR: { fadeBottom: false, flipKnee: false },
      face: {
        browAnger: 0.0, browHeight: 0.1, eyeOpenL: 0.95, eyeOpenR: 0.95, eyeSquint: 0.05,
        gazeX: 0.65, gazeY: 0, mouthOpen: 0.04, mouthCurve: 0.4, tongueOut: 0,
        noseBlush: 0.22, eyeBags: 0.45, sweatDrops: 0
      },
      animation: { mode: "walk", speed: 1.0, intensity: 1.0, transitionMs: 420 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 268, zoom: 0.92 } }
    }),
    running: deepMerge(BASE_STATE, {
      root: { x: 195, y: 298, rotation: 0, scale: 0.9 },
      torso: { lean: 18, squash: 0.97, turn: 0.84 },
      head: { tilt: -6, turn: 0.86 },
      armL: { handPose: "fist", zOrder: "front" },
      armR: { handPose: "fist", zOrder: "back" },
      legL: { fadeBottom: false, flipKnee: false },
      legR: { fadeBottom: false, flipKnee: false },
      face: {
        browAnger: 0.75, eyeOpenL: 1.0, eyeOpenR: 1.0, eyeSquint: 0.25,
        gazeX: 0.55, gazeY: 0, mouthOpen: 0.68, mouthCurve: -0.35, tongueOut: 0.4,
        noseBlush: 1.15, sweatDrops: 0.9
      },
      cloth: { apronBillow: -0.68, apronLift: 0.48, hairWildness: 1.03, beretTilt: -8 },
      animation: { mode: "run", speed: 1.2, intensity: 1.05, transitionMs: 380 },
      scene: { showGroundLine: true, groundY: 440, motionLines: "speedLines", camera: { x: 195, y: 265, zoom: 0.9 } }
    }),
    sitting: deepMerge(BASE_STATE, {
      root: { x: 186, y: 342, rotation: 0, scale: 0.92 },
      torso: { lean: -5, squash: 0.99, turn: 0.32 },
      head: { tilt: 3, turn: 0.24, pitch: -0.08 },
      armL: { shoulderAngle: 98, elbowAngle: -44, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: 64, elbowAngle: -28, handPose: "relaxed", zOrder: "back" },
      legL: { mode: "ik", targetX: 252, targetY: 426, flipKnee: false, footAngle: 0, fadeBottom: false },
      legR: { mode: "ik", targetX: 238, targetY: 426, flipKnee: false, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.1, browHeight: 0.15, eyeOpenL: 0.96, eyeOpenR: 0.96, eyeSquint: 0.08,
        gazeX: 0.25, gazeY: 0.05, mouthOpen: 0.03, mouthCurve: 0.45, tongueOut: 0,
        noseBlush: 0.32, eyeBags: 0.4, sweatDrops: 0
      },
      cloth: { apronBillow: 0.42, apronLift: 0.45 },
      animation: { mode: "breathe", speed: 0.75, intensity: 0.65, transitionMs: 500 },
      scene: { showGroundLine: true, groundY: 444, prop: "stool", motionLines: "none", camera: { x: 195, y: 275, zoom: 0.92 } }
    }),
    lying: deepMerge(BASE_STATE, {
      root: { x: 248, y: 366, rotation: -88, scale: 0.92 },
      torso: { lean: 4, squash: 0.98 },
      head: { tilt: 16, turn: 0.12 },
      armL: { shoulderAngle: 102, elbowAngle: -48, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: -128, elbowAngle: 108, handPose: "relaxed", zOrder: "back" },
      legL: { hipAngle: 96, kneeAngle: -10, footAngle: 16, fadeBottom: false },
      legR: { hipAngle: 84, kneeAngle: 8, footAngle: -10, fadeBottom: false },
      face: {
        browAnger: -0.2, browHeight: -0.1, eyeOpenL: 0.08, eyeOpenR: 0.08, eyeSquint: 0,
        mouthOpen: 0.02, mouthCurve: 0.1, tongueOut: 0, noseBlush: 0.75, eyeBags: 0.7, sweatDrops: 0
      },
      cloth: { apronBillow: 0.25, apronLift: 0.1, hairWildness: 0.85, beretTilt: 6 },
      animation: { mode: "breathe", speed: 0.8, intensity: 0.7, transitionMs: 550 },
      scene: { showGroundLine: true, groundY: 438, motionLines: "none", camera: { x: 188, y: 315, zoom: 0.78 } }
    }),
    waving: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: -3, squash: 1.01, turn: 0.14 },
      head: { tilt: -5, turn: 0.12, pitch: 0.04 },
      armL: { shoulderAngle: 122, elbowAngle: -78, handPose: "hip", zOrder: "front" },
      armR: { shoulderAngle: -18, elbowAngle: -58, handPose: "open", zOrder: "front" },
      legL: { hipAngle: 97, kneeAngle: 3, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 83, kneeAngle: -3, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.25, browHeight: 0.35, eyeOpenL: 1.05, eyeOpenR: 1.05, eyeSquint: 0.22,
        gazeX: 0.18, gazeY: -0.05, mouthOpen: 0.42, mouthCurve: 0.85, tongueOut: 0.3,
        noseBlush: 0.45, eyeBags: 0.35, sweatDrops: 0
      },
      animation: { mode: "wave", speed: 1.0, intensity: 1.0, transitionMs: 420 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    lookAround: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 0, squash: 1, turn: 0 },
      head: { tilt: 0, turn: 0, pitch: 0 },
      armL: { shoulderAngle: 108, elbowAngle: -16, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: 72, elbowAngle: 14, handPose: "relaxed", zOrder: "back" },
      legL: { hipAngle: 96, kneeAngle: 2, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 84, kneeAngle: -2, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: 0.05, browHeight: 0.2, eyeOpenL: 1.0, eyeOpenR: 1.0, eyeSquint: 0.05,
        gazeX: 0, gazeY: 0, mouthOpen: 0.04, mouthCurve: 0.1, tongueOut: 0,
        noseBlush: 0.3, eyeBags: 0.45, sweatDrops: 0
      },
      animation: { mode: "lookAround", speed: 1.0, intensity: 1.0, transitionMs: 450 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    shocked: deepMerge(BASE_STATE, {
      root: { x: 196, y: 332, rotation: 0, scale: 1 },
      torso: { lean: -10, squash: 1.07 },
      head: { tilt: -6, turn: -0.05 },
      armL: { shoulderAngle: -160, elbowAngle: 55, handPose: "open", zOrder: "front" },
      armR: { shoulderAngle: -20, elbowAngle: -55, handPose: "open", zOrder: "front" },
      legL: { hipAngle: 114, kneeAngle: 8, fadeBottom: true },
      legR: { hipAngle: 64, kneeAngle: -8, fadeBottom: true },
      face: {
        browAnger: -0.45, browHeight: 1.0, eyeOpenL: 1.3, eyeOpenR: 1.3, eyeSquint: 0,
        gazeX: 0, gazeY: 0, mouthOpen: 1.0, mouthCurve: -0.25, mouthWidth: 0.85,
        tongueOut: 0.4, noseBlush: 0.6, eyeBags: 0.6, sweatDrops: 1.0
      },
      cloth: { beretLift: 0.85, beretTilt: -10, hairWildness: 1.45, apronLift: 0.25 },
      animation: { mode: "rageShake", speed: 1.2, intensity: 0.4, transitionMs: 260 },
      scene: { motionLines: "actionBurst", camera: { x: 195, y: 245, zoom: 0.98 } }
    }),
    thinking: deepMerge(BASE_STATE, {
      torso: { lean: 3, squash: 1, turn: 0.08 },
      head: { tilt: 11, turn: 0.24, pitch: 0.1 },
      armL: { shoulderAngle: 138, elbowAngle: -96, handPose: "hip", zOrder: "front" },
      armR: { mode: "fk", shoulderAngle: 34, elbowAngle: -146, handPose: "point", zOrder: "overHead" },
      legL: { hipAngle: 102, kneeAngle: 4, fadeBottom: true },
      legR: { hipAngle: 78, kneeAngle: -4, fadeBottom: true },
      face: {
        browAnger: 0.35, browHeight: 0.25, eyeOpenL: 0.72, eyeOpenR: 0.98, eyeSquint: 0.2,
        gazeX: -0.45, gazeY: -0.55, mouthOpen: 0.04, mouthCurve: -0.2, tongueOut: 0,
        noseBlush: 0.65, eyeBags: 0.85, sweatDrops: 0
      },
      cloth: { beretTilt: 5, hairWildness: 0.92 },
      animation: { mode: "breathe", speed: 0.7, intensity: 0.6, transitionMs: 450 },
      scene: { motionLines: "none", camera: { x: 195, y: 250, zoom: 1.0 } }
    })
  };

  function resolveBlueprint(state) {
    const id = state.character && CHARACTERS[state.character] ? state.character : "artist";
    const baseChar = CHARACTERS[id];
    const merged = state.characterOverrides && Object.keys(state.characterOverrides).length > 0
      ? deepMerge(baseChar, state.characterOverrides)
      : deepClone(baseChar);
    merged.slots = baseChar.slots;
    return merged;
  }

  function createSpringState() {
    return {
      prevHeadX: 192, prevHeadY: 160, prevRootX: 196,
      hairLagX: 0, hairLagY: 0, hairVelX: 0, hairVelY: 0,
      beretLagY: 0, beretVelY: 0,
      apronSway: 0, apronVel: 0
    };
  }

  // =========================================================================
  // 3. PROCEDURAL ANIMATION
  // =========================================================================
  function applyAnimation(base, char, t, ctx = {}) {
    const s = deepClone(base);
    const anim = s.animation || {};
    const mode = anim.mode || "none";
    const spd = anim.speed ?? 1;
    const amp = anim.intensity ?? 1;
    const phase = t * spd;
    const sc = s.root.scale || 1;
    const legReach = (char.proportions.thighLen + char.proportions.shinLen) * sc;
    const aliveEnabled = ctx.aliveEnabled !== false;
    const isCapturingGif = Boolean(ctx.isCapturingGif);

    if (mode === "walk") {
      const w = phase * 4.5;
      const baseExt = 0.992;
      const strideX = Math.min(44 * amp, legReach * 0.36);
      const lift = Math.min(25 * amp, legReach * 0.21);
      const drop = (1 - Math.cos(w * 2)) * 2.8 * amp;

      const hipOffsetY = 18 * sc;
      const floorAnkleY = ctx.scene?.showGroundLine || s.scene?.showGroundLine
        ? ((ctx.scene?.groundY ?? s.scene?.groundY ?? 444) - 19.5 * sc)
        : (s.root.y + hipOffsetY + legReach * baseExt);
      s.root.y = (floorAnkleY - hipOffsetY - legReach * baseExt) + drop;

      s.torso.lean += Math.sin(w * 2) * 1.2 * amp;
      const baseTurn = s.torso.turn ?? 0;
      s.torso.turn = clamp(baseTurn + Math.sin(w) * 0.06 * amp, -1, 1);
      s.head.tilt += Math.sin(w * 2 - 0.6) * 1.5 * amp;

      const lSin = Math.sin(w), lCos = Math.cos(w);
      const rSin = Math.sin(w + Math.PI), rCos = Math.cos(w + Math.PI);
      const dirSign = baseTurn >= 0 ? 1 : -1;
      const strideCenter = s.root.x + baseTurn * 10 * sc;

      const calcWalkLeg = (sinV, cosV, xBias) => {
        const heelStrike = Math.max(0, (sinV - 0.50) / 0.50);
        const toeOff = Math.max(0, (-sinV - 0.50) / 0.50);
        const pitchClearance = heelStrike * 3.2 * sc + toeOff * 6.5 * sc;
        const swingLift = cosV > 0 ? Math.pow(cosV, 1.35) * lift : 0;
        const footAngle = cosV > 0
          ? (-sinV * 12 + cosV * 4) * dirSign
          : (-heelStrike * 13 + toeOff * 16) * dirSign;
        return { x: strideCenter + xBias + sinV * strideX * dirSign, y: floorAnkleY - (swingLift + pitchClearance), footAngle };
      };

      const legLKin = calcWalkLeg(lSin, lCos, -2.5 * sc);
      s.legL.mode = "ik"; s.legL.flipKnee = dirSign < 0;
      s.legL.targetX = legLKin.x; s.legL.targetY = legLKin.y; s.legL.footAngle = legLKin.footAngle;

      const legRKin = calcWalkLeg(rSin, rCos, 2.5 * sc);
      s.legR.mode = "ik"; s.legR.flipKnee = dirSign < 0;
      s.legR.targetX = legRKin.x; s.legR.targetY = legRKin.y; s.legR.footAngle = legRKin.footAngle;

      s.armL.mode = "fk";
      s.armL.shoulderAngle = (dirSign > 0 ? 94 : 86) - rSin * 32 * amp * dirSign;
      s.armL.elbowAngle = (-14 - Math.max(0, rSin) * 20) * dirSign;
      s.armL.zOrder = dirSign > 0 ? "front" : "back";

      s.armR.mode = "fk";
      s.armR.shoulderAngle = (dirSign > 0 ? 86 : 94) - lSin * 34 * amp * dirSign;
      s.armR.elbowAngle = (-12 - Math.max(0, lSin) * 18) * dirSign;
      s.armR.zOrder = dirSign > 0 ? "back" : "front";

      s.cloth.apronBillow = -0.1 * dirSign + Math.sin(w * 2) * 0.08 * amp;
    } else if (mode === "run") {
      const w = phase * 8.4;
      const baseExt = 0.96;
      const strideX = Math.min(58 * amp, legReach * 0.50);
      const lift = Math.min(38 * amp, legReach * 0.34);
      const flight = Math.max(0, -Math.cos(w * 2)) * 16 * amp;
      const drop = Math.max(0, Math.cos(w * 2)) * 4 * amp;

      const hipOffsetY = 18 * sc;
      const floorAnkleY = ctx.scene?.showGroundLine || s.scene?.showGroundLine
        ? ((ctx.scene?.groundY ?? s.scene?.groundY ?? 440) - 19.5 * sc)
        : (s.root.y + hipOffsetY + legReach * baseExt);
      s.root.y = (floorAnkleY - hipOffsetY - legReach * baseExt) + drop - flight;

      s.torso.lean += 2 + Math.sin(w * 2) * 2.5 * amp;
      const baseTurn = s.torso.turn ?? 0;
      s.torso.turn = clamp(baseTurn + Math.sin(w) * 0.07 * amp, -1, 1);
      s.head.tilt += Math.cos(w * 2) * 2.2 * amp;

      const lSin = Math.sin(w), lCos = Math.cos(w);
      const rSin = Math.sin(w + Math.PI), rCos = Math.cos(w + Math.PI);
      const dirSign = baseTurn >= 0 ? 1 : -1;
      const strideCenter = s.root.x + baseTurn * 10 * sc;

      s.legL.mode = "ik"; s.legL.flipKnee = dirSign < 0;
      s.legL.targetX = strideCenter - 2 * sc + lSin * strideX * dirSign;
      s.legL.targetY = floorAnkleY - flight * 0.65 - Math.max(0, lCos) * lift;
      s.legL.footAngle = (-lSin * 22 + Math.max(0, lCos) * 9) * dirSign;

      s.legR.mode = "ik"; s.legR.flipKnee = dirSign < 0;
      s.legR.targetX = strideCenter + 2 * sc + rSin * strideX * dirSign;
      s.legR.targetY = floorAnkleY - flight * 0.65 - Math.max(0, rCos) * lift;
      s.legR.footAngle = (-rSin * 22 + Math.max(0, rCos) * 9) * dirSign;

      s.armL.mode = "fk";
      s.armL.shoulderAngle = 92 - rSin * 56 * amp * dirSign;
      s.armL.elbowAngle = (-76 - Math.max(0, rSin) * 16) * dirSign;
      s.armL.zOrder = dirSign > 0 ? "front" : "back";

      s.armR.mode = "fk";
      s.armR.shoulderAngle = 88 - lSin * 56 * amp * dirSign;
      s.armR.elbowAngle = (-76 - Math.max(0, lSin) * 16) * dirSign;
      s.armR.zOrder = dirSign > 0 ? "back" : "front";

      s.cloth.apronBillow = -0.68 * dirSign + Math.sin(w * 2) * 0.14 * amp;
      s.cloth.apronLift = 0.48 + Math.abs(Math.sin(w)) * 0.18;
      s.cloth.hairWildness = 1.02 + Math.sin(w * 2) * 0.03;
      s.cloth.beretTilt = -6 + Math.cos(w * 2) * 3;
    } else if (mode === "laugh") {
      const w = phase * 11.5;
      s.root.y += Math.sin(w) * 3.5 * amp;
      s.torso.lean += Math.sin(w * 0.5) * 4 * amp;
      s.head.tilt += Math.sin(w) * 5.5 * amp;
      s.face.mouthOpen = clamp(s.face.mouthOpen + Math.sin(w) * 0.14 * amp, 0.4, 1.0);
      s.armR.shoulderAngle += Math.sin(w) * 8 * amp;
      s.armR.elbowAngle += Math.cos(w) * 7 * amp;
      s.cloth.beretLift += Math.max(0, Math.sin(w)) * 0.18 * amp;
    } else if (mode === "breathe") {
      const w = phase * 2.2;
      s.torso.squash += Math.sin(w) * 0.025 * amp;
      s.head.tilt += Math.sin(w - 0.5) * 1.8 * amp;
      s.armL.shoulderAngle += Math.sin(w) * 2 * amp;
      s.armR.shoulderAngle -= Math.sin(w) * 2 * amp;
    } else if (mode === "jump") {
      const w = phase * 4.5;
      const jumpY = Math.abs(Math.sin(w)) * 45 * amp;
      s.root.y -= jumpY;
      s.torso.squash = 1 + Math.sin(w * 2) * 0.06 * amp;
      s.armL.shoulderAngle = -140 + Math.sin(w) * 20;
      s.armR.shoulderAngle = -40 - Math.sin(w) * 20;
      s.cloth.apronLift = 0.2 + Math.abs(Math.sin(w)) * 0.45;
      s.cloth.beretLift = Math.abs(Math.sin(w)) * 0.35;
    } else if (mode === "rageShake") {
      const w = phase * 12;
      s.root.x += Math.sin(w * 2) * 2.5 * amp;
      s.root.y += Math.cos(w * 3) * 2.0 * amp;
      s.head.tilt += Math.sin(w * 2) * 3.0 * amp;
      s.armR.shoulderAngle += Math.sin(w * 3) * 5 * amp;
    } else if (mode === "wave") {
      const w = phase * 6.8;
      s.torso.squash += Math.sin(w * 0.5) * 0.02 * amp;
      s.head.tilt += Math.sin(w * 0.5) * 3.0 * amp;
      s.armR.elbowAngle += Math.sin(w) * 20 * amp;
      s.armR.shoulderAngle += Math.sin(w * 0.5) * 5 * amp;
    } else if (mode === "lookAround") {
      const w = phase * 1.25;
      const lookTurn = Math.sin(w) * 0.72 * amp;
      const lookPitch = Math.sin(w * 2 + 0.7) * 0.50 * amp;
      s.torso.turn = clamp((s.torso.turn || 0) + lookTurn * 0.35, -1, 1);
      s.head.turn = clamp((s.head.turn || 0) + lookTurn, -1, 1);
      s.head.pitch = clamp((s.head.pitch || 0) + lookPitch, -1, 1);
      s.head.tilt += Math.sin(w * 2.0) * 8 * amp;
      s.torso.lean += Math.sin(w) * 3 * amp;
      s.torso.squash += Math.sin(w * 2) * 0.02 * amp;
      s.face.gazeX = clamp(lookTurn * 0.85, -0.8, 0.8);
      s.face.gazeY = clamp(-lookPitch * 0.65, -0.7, 0.7);
    } else if (mode === "customKeyframes" && Array.isArray(anim.keyframes) && anim.keyframes.length >= 2) {
      const kfs = [...anim.keyframes].sort((a, b) => a.time - b.time);
      const totalDur = kfs[kfs.length - 1].time || 1;
      const localT = (phase % totalDur + totalDur) % totalDur;
      let k0 = kfs[0], k1 = kfs[kfs.length - 1];
      for (let i = 0; i < kfs.length - 1; i++) {
        if (localT >= kfs[i].time && localT <= kfs[i + 1].time) {
          k0 = kfs[i]; k1 = kfs[i + 1]; break;
        }
      }
      const segDur = (k1.time - k0.time) || 1;
      const segT = smoothstep(clamp((localT - k0.time) / segDur, 0, 1));
      return lerpState(deepMerge(s, k0.state || {}), deepMerge(s, k1.state || {}), segT);
    }

    if (aliveEnabled) {
      if (mode === "none") {
        const bw = isCapturingGif ? t * ((2 * Math.PI) / 1.2) : t * 2.1;
        const tw = isCapturingGif ? t * ((2 * Math.PI) / 1.2) : t * 1.5 - 0.5;
        s.torso.squash += Math.sin(bw) * 0.014;
        s.head.tilt += Math.sin(tw) * 1.1;
      }
      if (s.face.eyeOpenL > 0.6 && s.face.eyeSquint < 0.65) {
        const blinkCycle = t % 3.8;
        if (blinkCycle > 3.64) {
          const b = Math.sin(((blinkCycle - 3.64) / 0.16) * Math.PI);
          s.face.eyeOpenL = Math.max(0.06, s.face.eyeOpenL * (1 - b * 0.94));
          s.face.eyeOpenR = Math.max(0.06, s.face.eyeOpenR * (1 - b * 0.94));
        }
      }
    }

    return s;
  }

  // =========================================================================
  // 4. KINEMATIC RIG SOLVER
  // =========================================================================
  function solve(state, char, dt, ctx = {}) {
    const p = char.proportions;
    const rootPos = { x: state.root.x, y: state.root.y };
    const rootRot = state.root.rotation;
    const scale = state.root.scale;
    const squash = state.torso.squash || 1;
    const spring = ctx.springState || createSpringState();
    const physicsEnabled = ctx.physicsEnabled !== false;

    const toWorld = (pt) => {
      const scaled = { x: pt.x * scale, y: pt.y * scale };
      const rot = rotatePt(scaled, rootRot, { x: 0, y: 0 });
      return { x: rootPos.x + rot.x, y: rootPos.y + rot.y };
    };

    const torsoAngle = state.torso.lean;
    const spineLen = (p.spineLen + 16) * squash;
    const neckLen = p.neckLen * squash;

    const chestLocal = rotatePt({ x: 0, y: -spineLen }, torsoAngle);
    const headPivotLocal = rotatePt({ x: 0, y: -(spineLen + neckLen) }, torsoAngle);
    const headCenterLocal = vecAdd(
      headPivotLocal,
      rotatePt({ x: 0, y: -62 * p.headScale }, torsoAngle + state.head.tilt)
    );

    const chestPos = toWorld(chestLocal);
    const pelvisPos = toWorld({ x: 0, y: 0 });
    const headPivot = toWorld(headPivotLocal);
    const headCenter = toWorld(headCenterLocal);

    if (physicsEnabled && dt > 0 && dt < 0.1) {
      const hVx = (headCenter.x - spring.prevHeadX) / dt;
      const hVy = (headCenter.y - spring.prevHeadY) / dt;
      const rVx = (rootPos.x - spring.prevRootX) / dt;

      const targetHairX = clamp(-hVx * 0.035, -18, 18);
      const targetHairY = clamp(-hVy * 0.03, -14, 14);
      spring.hairVelX += ((targetHairX - spring.hairLagX) * 120 - spring.hairVelX * 12) * dt;
      spring.hairVelY += ((targetHairY - spring.hairLagY) * 120 - spring.hairVelY * 12) * dt;
      spring.hairLagX += spring.hairVelX * dt;
      spring.hairLagY += spring.hairVelY * dt;

      const targetBeretY = clamp(-hVy * 0.025, -12, 8);
      spring.beretVelY += ((targetBeretY - spring.beretLagY) * 150 - spring.beretVelY * 11) * dt;
      spring.beretLagY += spring.beretVelY * dt;

      const targetApron = clamp(-rVx * 0.05, -24, 24);
      spring.apronVel += ((targetApron - spring.apronSway) * 85 - spring.apronVel * 8) * dt;
      spring.apronSway += spring.apronVel * dt;

      spring.prevHeadX = headCenter.x;
      spring.prevHeadY = headCenter.y;
      spring.prevRootX = rootPos.x;
    } else if (!physicsEnabled) {
      spring.hairLagX = spring.hairLagY = spring.beretLagY = spring.apronSway = 0;
    }

    const tTurn = clamp(state.torso.turn ?? 0, -1, 1);
    const absT = Math.abs(tTurn);
    const hipScaleW = 1 - absT * 0.78;
    const shLX = tTurn >= 0 ? lerp(-p.shoulderW, 2, absT) : lerp(-p.shoulderW, -18, absT);
    const shRX = tTurn >= 0 ? lerp(p.shoulderW, 18, absT) : lerp(p.shoulderW, -2, absT);
    const shoulderLLocal = vecAdd(chestLocal, rotatePt({ x: shLX, y: 4 }, torsoAngle));
    const shoulderRLocal = vecAdd(chestLocal, rotatePt({ x: shRX, y: 2 }, torsoAngle));
    const hipLLocal = rotatePt({ x: -p.hipW * hipScaleW + tTurn * 10, y: 18 }, torsoAngle * 0.35);
    const hipRLocal = rotatePt({ x: p.hipW * hipScaleW + tTurn * 10, y: 18 }, torsoAngle * 0.35);

    const shoulderL = toWorld(shoulderLLocal);
    const shoulderR = toWorld(shoulderRLocal);
    const hipL = toWorld(hipLLocal);
    const hipR = toWorld(hipRLocal);

    const solveArm = (shoulder, armCfg, L1Base, L2Base) => {
      const L1 = (armCfg.upperLen ?? L1Base) * scale;
      const L2 = (armCfg.foreLen ?? L2Base) * scale;
      if (armCfg.mode === "ik") {
        const ik = solveTwoBoneIK(shoulder, { x: armCfg.targetX, y: armCfg.targetY }, L1, L2, armCfg.flipElbow);
        return { shoulder, elbow: ik.joint, wrist: ik.end, foreAngle: ik.angle2 };
      }
      const a1 = (armCfg.shoulderAngle + rootRot + torsoAngle * 0.6) * DEG;
      const elbow = { x: shoulder.x + Math.cos(a1) * L1, y: shoulder.y + Math.sin(a1) * L1 };
      const a2 = (armCfg.shoulderAngle + armCfg.elbowAngle + rootRot + torsoAngle * 0.6) * DEG;
      const wrist = { x: elbow.x + Math.cos(a2) * L2, y: elbow.y + Math.sin(a2) * L2 };
      return { shoulder, elbow, wrist, foreAngle: a2 / DEG };
    };

    const solveLeg = (hip, legCfg) => {
      const L1 = (legCfg.thighLen ?? p.thighLen) * scale;
      const L2 = (legCfg.shinLen ?? p.shinLen) * scale;
      if (legCfg.mode === "ik") {
        const ik = solveTwoBoneIK(hip, { x: legCfg.targetX, y: legCfg.targetY }, L1, L2, legCfg.flipKnee);
        return { hip, knee: ik.joint, ankle: ik.end, shinAngle: ik.angle2, footAngle: rootRot + legCfg.footAngle };
      }
      const a1 = (legCfg.hipAngle + rootRot) * DEG;
      const knee = { x: hip.x + Math.cos(a1) * L1, y: hip.y + Math.sin(a1) * L1 };
      const a2 = (legCfg.hipAngle + legCfg.kneeAngle + rootRot) * DEG;
      const ankle = { x: knee.x + Math.cos(a2) * L2, y: knee.y + Math.sin(a2) * L2 };
      return { hip, knee, ankle, shinAngle: a2 / DEG, footAngle: rootRot + legCfg.footAngle };
    };

    return {
      scale, rootPos, rootRot, torsoAngle,
      headWorldAngle: rootRot + torsoAngle + state.head.tilt,
      pelvisPos, chestPos, headPivot, headCenter,
      shoulderL, shoulderR, hipL, hipR,
      fadeBottom: Boolean(state.legL?.fadeBottom),
      spring,
      armL: solveArm(shoulderL, state.armL, p.upperArmL, p.foreArmL),
      armR: solveArm(shoulderR, state.armR, p.upperArmR, p.foreArmR),
      legL: solveLeg(hipL, state.legL),
      legR: solveLeg(hipR, state.legR)
    };
  }

  // =========================================================================
  // 5. COMPONENT RENDERERS (ISOLATED CLIP-PATHS PER CHARACTER INSTANCE)
  // =========================================================================
  function renderHand(wrist, foreAngle, side, handPose, scale, char, slotPropSvg) {
    const flipY = side === "L" ? -1 : 1;
    const pal = char.palette;
    const inkW = char.style.inkWidth;
    const anchorX = wrist.x + Math.cos(foreAngle * DEG) * 2 * scale;
    const anchorY = wrist.y + Math.sin(foreAngle * DEG) * 2 * scale;
    let paths = "";

    if (handPose === "fist") {
      paths = `
        <path d="M -5 -8 L 11 -10 L 13 9 L -5 10 Z" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 8 -14 C 13 -22, 24 -25, 31 -20 C 37 -24, 46 -19, 45 -11 C 50 -7, 51 1, 45 8 C 44 15, 37 21, 28 21 C 18 22, 9 16, 7 8 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 11 11 C 20 12, 31 12, 38 15 C 30 21, 18 21, 11 11 Z" fill="${pal.skinShadow}" stroke="none" opacity="0.7" />
        <path d="M 10 -4 C 18 -9, 27 -8, 32 -2 C 36 3, 35 10, 29 12 C 23 11, 19 6, 19 2"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.88)}" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M 18 -20 C 23 -18, 28 -14, 29 -8 M 32 -20 C 31 -14, 29 -9, 26 -5 M 44 -10 C 42 -5, 38 -1, 34 1 M 34 8 C 39 10, 42 12, 43 15"
              fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.78)}" stroke-linecap="round" />
      `;
    } else if (handPose === "hip") {
      paths = `
        <path d="M -5 -9 C 7 -12, 18 -9, 23 -2 C 27 4, 24 14, 15 17 C 7 19, -1 16, -5 10 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 5 -10 C 10 -15, 16 -14, 18 -8 C 14 -5, 9 -5, 6 -7"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M 15 1 C 20 3, 22 8, 19 12 M 10 6 C 14 8, 16 12, 13 15"
              fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.78)}" stroke-linecap="round" />
      `;
    } else if (handPose === "open") {
      paths = `
        <path d="M -5 -7 C 4 -12, 14 -12, 20 -9 L 36 -16 C 40 -17, 42 -13, 38 -10 L 26 -3 L 43 -4 C 47 -4, 48 1, 43 2 L 26 4 L 41 9 C 45 11, 44 15, 39 14 L 24 10 L 34 17 C 37 20, 34 23, 29 21 L 16 13 C 9 16, 2 14, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" stroke-linecap="round" />
        <path d="M 4 -9 C 7 -17, 13 -22, 18 -20 C 21 -18, 17 -12, 13 -8"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.88)}" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M 11 1 C 15 1, 18 3, 19 6" fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.7)}" stroke-linecap="round" />
      `;
    } else if (handPose === "point") {
      paths = `
        <path d="M -5 -8 C 8 -13, 18 -11, 24 -7 L 50 -9 C 55 -9, 55 -2, 50 -1 L 25 2 C 28 8, 25 16, 17 17 C 9 19, 1 15, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 10 -9 C 14 -16, 20 -17, 23 -12 C 25 -8, 20 -4, 15 -4 M 15 4 C 21 5, 24 9, 20 13 M 11 11 C 16 12, 18 15, 14 17"
              fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.78)}" stroke-linecap="round" />
      `;
    } else {
      paths = `
        <path d="M -5 -8 C 8 -12, 20 -10, 28 -3 C 33 2, 31 11, 24 14 C 20 16, 15 15, 11 12 C 13 16, 10 21, 5 19 C 0 17, -3 12, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" stroke-linecap="round" />
        <path d="M 13 -1 C 19 1, 24 5, 25 10 M 17 -6 C 22 -4, 27 0, 28 5"
              fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.72)}" stroke-linecap="round" />
      `;
    }

    return `
      <g transform="translate(${f(anchorX)}, ${f(anchorY)}) rotate(${f(foreAngle)}) scale(${f(scale)}, ${f(scale * flipY)})">
        ${slotPropSvg || ""}
        ${paths}
      </g>
    `;
  }

  function renderArm(armSolved, armCfg, side, scale, char, animMode) {
    const { shoulder, elbow, wrist, foreAngle } = armSolved;
    const rBase = char.proportions.armRadius * scale;
    const pal = char.palette;
    const inkW = char.style.inkWidth;

    const limbSvg = renderLimbTwoSegment(
      shoulder, elbow, wrist,
      rBase * 1.05, rBase, rBase * 0.72,
      pal.shirt, pal.ink, inkW, char.style.pencilTexture, null
    );

    const propSvg = side === "R" && char.slots?.handR ? char.slots.handR(armCfg.handPose, animMode) : "";
    const handSvg = renderHand(wrist, foreAngle, side, armCfg.handPose, scale, char, propSvg);
    const shoulderBlendSvg = char.style.outfitStyle === "trenchcoat" && armCfg.zOrder === "front"
      ? `<circle cx="${f(shoulder.x)}" cy="${f(shoulder.y - 1.5 * scale)}" r="${f(rBase * 0.98)}" fill="${pal.apron}" />`
      : "";

    return `
      <g>
        ${limbSvg}
        ${shoulderBlendSvg}
        <g filter="url(#inkBleed)">
          <g transform="translate(${f(wrist.x)}, ${f(wrist.y)}) rotate(${f(foreAngle)}) scale(${f(scale)})">
            <path d="M -6 -15 C 2 -16, 6 -9, 6 0 C 6 9, 2 16, -6 15 C -11 14, -13 8, -13 0 C -13 -8, -11 -14, -6 -15 Z"
                  fill="${pal.cuff}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          </g>
          ${handSvg}
        </g>
      </g>
    `;
  }

  function renderLeg(legSolved, legCfg, scale, char, bootDir, fadeMaskId) {
    const { hip, knee, ankle, footAngle } = legSolved;
    const rBase = char.proportions.legRadius * scale;
    const pal = char.palette;
    const inkW = char.style.inkWidth;
    const maskAttr = legCfg.fadeBottom ? `mask="url(#${fadeMaskId})"` : "";

    const limbSvg = renderLimbTwoSegment(
      hip, knee, ankle,
      rBase * 1.05, rBase * 0.96, rBase * 0.88,
      pal.pants, pal.ink, inkW * 0.92, char.style.pencilTexture,
      char.style.pencilTexture ? "url(#legPencilHatch)" : null
    );

    const bootSvg = !legCfg.fadeBottom ? `
      <g transform="translate(${f(ankle.x)}, ${f(ankle.y)}) rotate(${f(footAngle)}) scale(${f(scale * bootDir)}, ${f(scale)})" filter="url(#inkBleed)">
        <path d="M -12 -6 L 10 -6 C 14 1, 26 5, 31 12 C 33 17, 29 20, 20 20 L -14 19 C -17 14, -16 3, -12 -6 Z"
              fill="${pal.boot}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M -14 15 L 29 16" stroke="#857E75" stroke-width="2.1" stroke-linecap="round" opacity="0.68" />
      </g>
    ` : "";

    return `<g ${maskAttr}>${limbSvg}${bootSvg}</g>`;
  }

  function renderHatAndHair(char, state, spring, turn, pitch, hLagLocalX, hLagLocalY) {
    const pal = char.palette;
    const st = char.style;
    const inkW = st.inkWidth;
    const cl = state.cloth;
    const wild = cl.hairWildness ?? 1;
    const filterTooth = st.pencilTexture ? `filter="url(#pencilTooth)"` : "";

    let backHairInner = "";
    let bangsSvg = "";
    if (st.hairStyle === "wild") {
      const absT = Math.abs(turn);
      const windSkew = clamp((cl.apronBillow || 0) * 10 + hLagLocalX * 0.55, -14, 14);
      const leftHairSX = (turn >= 0 ? (1 + absT * 0.06) : (1 - absT * 0.56)) * clamp(wild, 0.75, 1.45);
      const rightHairSX = (turn >= 0 ? (1 - absT * 0.56) : (1 + absT * 0.06)) * clamp(wild, 0.75, 1.45);
      const hairSY = clamp(wild, 0.85, 1.15);
      backHairInner = `
        <g transform="translate(${f(-turn * 8 + hLagLocalX * 0.7)}, ${f(hLagLocalY * 0.7)}) skewX(${f(windSkew)})">
          <g transform="scale(${f(leftHairSX)}, ${f(hairSY)})">
            <g ${filterTooth}>
              <path d="M -51 -27 C -71 -29, -93 -25, -109 -13 C -96 -16, -80 -14, -70 -8 C -88 -7, -103 -2, -116 7 C -100 5, -85 6, -76 11 C -92 16, -103 24, -110 34 C -95 27, -84 25, -75 27 C -86 34, -95 44, -99 55 C -86 46, -75 41, -67 41 C -72 50, -74 58, -73 65 C -64 57, -57 50, -52 47 C -53 54, -53 59, -50 62 C -43 56, -37 52, -33 49 L -35 -20 Z" fill="${pal.hair}" />
              <path d="M -56 -7 C -78 -2, -96 13, -94 29 C -82 22, -68 23, -64 35 C -76 40, -83 49, -76 58 C -63 51, -52 47, -40 48 L -39 -1 Z" fill="${pal.hairShadow}" opacity="0.82" />
            </g>
            <path d="M -51 -27 C -71 -29, -93 -25, -109 -13 C -96 -16, -80 -14, -70 -8 C -88 -7, -103 -2, -116 7 C -100 5, -85 6, -76 11 C -92 16, -103 24, -110 34 C -95 27, -84 25, -75 27 C -86 34, -95 44, -99 55 C -86 46, -75 41, -67 41 C -72 50, -74 58, -73 65 C -64 57, -57 50, -52 47 C -53 54, -53 59, -50 62 C -43 56, -37 52, -33 49"
                  fill="none" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" stroke-linecap="round" />
          </g>
          <g transform="scale(${f(rightHairSX)}, ${f(hairSY)})">
            <g ${filterTooth}>
              <path d="M 18 -61 C 33 -71, 52 -78, 63 -75 C 53 -69, 44 -62, 40 -55 C 55 -62, 72 -62, 86 -54 C 71 -53, 59 -49, 52 -44 C 68 -43, 81 -37, 88 -27 C 74 -30, 63 -30, 54 -27 C 69 -21, 78 -13, 80 -3 C 67 -9, 56 -11, 48 -10 C 60 -3, 68 6, 67 17 C 56 10, 47 7, 41 8 C 48 16, 50 22, 47 28 C 41 24, 35 21, 30 22 L 14 -51 Z" fill="${pal.hair}" />
              <path d="M 32 -52 C 49 -53, 66 -46, 76 -32 C 61 -35, 51 -32, 46 -25 C 59 -21, 68 -14, 71 -7 C 59 -10, 48 -8, 42 -1 C 53 3, 61 9, 63 13 L 29 17 Z" fill="${pal.hairShadow}" opacity="0.8" />
            </g>
            <path d="M 18 -61 C 33 -71, 52 -78, 63 -75 C 53 -69, 44 -62, 40 -55 C 55 -62, 72 -62, 86 -54 C 71 -53, 59 -49, 52 -44 C 68 -43, 81 -37, 88 -27 C 74 -30, 63 -30, 54 -27 C 69 -21, 78 -13, 80 -3 C 67 -9, 56 -11, 48 -10 C 60 -3, 68 6, 67 17 C 56 10, 47 7, 41 8 C 48 16, 50 22, 47 28 C 41 24, 35 21, 30 22"
                  fill="none" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" stroke-linecap="round" />
          </g>
        </g>
      `;
      bangsSvg = `
        <g filter="url(#inkBleed)">
          <path d="M -43 -23 C -40 -16, -38 -8, -42 0 C -36 -4, -33 -11, -34 -19" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" />
          <path d="M ${f(-27 + turn * 3)} -43 C ${f(-21 + turn * 3)} -38, ${f(-13 + turn * 3)} -39, ${f(-9 + turn * 3)} -44 C ${f(-5 + turn * 3)} -40, ${f(3 + turn * 3)} -41, ${f(7 + turn * 3)} -49 C ${f(12 + turn * 3)} -44, ${f(20 + turn * 3)} -47, ${f(21 + turn * 3)} -57 L ${f(-27 + turn * 3)} -50 Z"
                fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
      `;
    } else if (st.hairStyle === "slick") {
      const hScaleX = 1 - Math.abs(turn) * 0.16;
      backHairInner = `
        <g transform="translate(${f(-turn * 14)}, 0) scale(${f(hScaleX)}, 1)">
          <path d="M -47 -16 C -54 -2, -53 18, -43 24 L 34 15 C 39 0, 36 -31, 16 -50 L -34 -43 Z"
                fill="${pal.hair}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" filter="url(#inkBleed)" />
        </g>
      `;
    } else if (st.hairStyle === "antenna") {
      bangsSvg = `
        <g filter="url(#inkBleed)">
          <line x1="-2" y1="-55" x2="-4" y2="-92" stroke="${pal.ink}" stroke-width="3.2" stroke-linecap="round" />
          <circle cx="-4" cy="-96" r="7" fill="${pal.outfitAccent}" stroke="${pal.ink}" stroke-width="2.5" />
        </g>
      `;
    }

    const beretY = -cl.beretLift * 18 + spring.beretLagY - pitch * 7;
    const beretRot = (cl.beretTilt || 0) - pitch * 4;
    const beretX = turn * 4;
    let hatSvg = "";

    if (st.hatStyle === "beret") {
      hatSvg = `
        <g transform="translate(${f(beretX)}, ${f(beretY)}) rotate(${f(beretRot)}, -20, -45)">
          <path d="M -48 -80 L -57 -89 C -55 -93, -50 -94, -47 -92 L -39 -84 Z"
                fill="#5C5854" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
          <g ${filterTooth}>
            <path d="M -82 -21 C -88 -41, -75 -68, -45 -85 C -17 -101, 21 -105, 30 -87 C 36 -75, 28 -65, 18 -60 C -9 -47, -45 -27, -73 -18 C -78 -17, -81 -19, -82 -21 Z"
                  fill="#76726D" />
          </g>
          <g clip-path="url(#clipBeret)" ${filterTooth}>
            <rect x="-95" y="-110" width="142" height="105" fill="url(#pencilHatch)" />
            <ellipse cx="-17" cy="-77" rx="34" ry="13" transform="rotate(-21 -17 -77)" fill="#C9C4BD" opacity="0.48" filter="url(#softWash)" />
            <path d="M -85 -27 C -48 -41, -7 -59, 32 -74 L 36 -58 L -81 -12 Z" fill="#252220" opacity="0.5" />
            <path d="M -71 -33 L -47 -60 M -61 -34 L -31 -67 M -49 -38 L -15 -73 M -35 -43 L 1 -79 M -19 -49 L 15 -83 M -1 -57 L 25 -81"
                  stroke="#221F1D" stroke-width="1.6" stroke-linecap="round" opacity="0.38" />
          </g>
          <g filter="url(#inkBleed)" fill="none" stroke="${pal.ink}" stroke-linecap="round" stroke-linejoin="round">
            <path d="M -82 -21 C -88 -41, -75 -68, -45 -85 C -17 -101, 21 -105, 30 -87 C 36 -75, 28 -65, 18 -60 C -9 -47, -45 -27, -73 -18 C -78 -17, -81 -19, -82 -21 Z" stroke-width="3.1" />
            <path d="M -75 -25 C -48 -36, -12 -53, 23 -69" stroke-width="1.9" opacity="0.72" />
          </g>
        </g>
      `;
    } else if (st.hatStyle === "fedora") {
      hatSvg = `
        <g transform="translate(${f(beretX)}, ${f(beretY + 3)}) rotate(${f(beretRot - 3)}, 0, -48)" filter="url(#inkBleed)">
          <path d="M -42 -42 L -30 -88 C -10 -94, 15 -92, 32 -84 L 40 -42 Z" fill="#46413C" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
          <path d="M -41 -52 L 39 -52 L 38 -42 L -42 -42 Z" fill="#24211E" />
          <path d="M -72 -38 C -30 -49, 25 -49, 68 -36 C 55 -30, -45 -28, -72 -38 Z" fill="#544E48" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
        </g>
      `;
    } else if (st.hatStyle === "cap") {
      hatSvg = `
        <g transform="translate(${f(beretX)}, ${f(beretY)}) rotate(${f(beretRot)}, 0, -50)" filter="url(#inkBleed)">
          <path d="M -46 -36 C -48 -72, -16 -92, 22 -84 C 42 -78, 48 -58, 46 -38 Z" fill="#C94E4E" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
          <path d="M 12 -42 C 38 -45, 70 -40, 78 -30 C 60 -28, 30 -32, 10 -36 Z" fill="#9E3838" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
        </g>
      `;
    } else if (st.hatStyle === "crown") {
      hatSvg = `
        <g transform="translate(${f(beretX)}, ${f(beretY - 4)}) rotate(${f(beretRot)}, 0, -55)" filter="url(#inkBleed)">
          <path d="M -38 -46 L -44 -86 L -18 -64 L 0 -95 L 18 -64 L 44 -86 L 38 -46 Z" fill="#F0C24B" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
        </g>
      `;
    }

    return { backHairInner, bangsSvg, hatSvg };
  }

  function renderHeadAndExpression(rig, state, char, uid) {
    const { headCenter, headWorldAngle, scale, spring } = rig;
    const hs = scale * char.proportions.headScale;
    const pal = char.palette;
    const st = char.style;
    const fc = state.face;
    const isVisor = st.eyeStyle === "visor";
    const turn = clamp(state.head?.turn ?? fc.turn ?? 0, -1, 1);
    const pitch = clamp(state.head?.pitch ?? 0, -1, 1);
    const absT = Math.abs(turn);
    const turnPx = turn * 20;
    const pitchPx = -pitch * 15;
    const vertPersp = 1 - Math.abs(pitch) * 0.12;
    const leftPersp = turn >= 0 ? (1 - absT * 0.10) : (1 - absT * 0.56);
    const rightPersp = turn >= 0 ? (1 - absT * 0.56) : (1 - absT * 0.10);

    const invRot = -headWorldAngle * DEG;
    const hLagLocalX = (spring.hairLagX * Math.cos(invRot) - spring.hairLagY * Math.sin(invRot)) / hs;
    const hLagLocalY = (spring.hairLagX * Math.sin(invRot) + spring.hairLagY * Math.cos(invRot)) / hs;

    const { backHairInner, bangsSvg, hatSvg } = renderHatAndHair(char, state, spring, turn, pitch, hLagLocalX, hLagLocalY);

    const makeEye = (cx, cy, openVal, squintVal, persp = 1) => {
      const open = clamp(openVal, 0, 1.35);
      const sq = clamp(squintVal, 0, 1);
      if (isVisor) {
        const ry = Math.max(2, 9 * open * (1 - sq * 0.4));
        const rw = 28 * persp;
        return `
          <rect x="${f(cx - rw * 0.5)}" y="${f(cy - ry)}" width="${f(rw)}" height="${f(ry * 2)}" rx="4" fill="#232B30" stroke="${pal.ink}" stroke-width="2.4" />
          <circle cx="${f(cx + clamp(fc.gazeX, -1, 1) * 7 * persp)}" cy="${f(cy + clamp(fc.gazeY, -1, 1) * 3)}" r="${f(3.8 * Math.max(0.75, persp))}" fill="#63E2F5" />
        `;
      }
      if (open < 0.15) {
        return `<path d="M ${f(cx - 11 * persp)} ${f(cy + 2)} Q ${f(cx)} ${f(cy + 8)} ${f(cx + 11 * persp)} ${f(cy + 1)}" fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" />`;
      }
      if (sq > 0.65 && fc.mouthCurve > 0.25) {
        return `<path d="M ${f(cx - 11 * persp)} ${f(cy + 3)} Q ${f(cx)} ${f(cy - 10)} ${f(cx + 11 * persp)} ${f(cy + 2)}" fill="none" stroke="${pal.ink}" stroke-width="3.0" stroke-linecap="round" />`;
      }
      const rx = 11.5 * persp;
      const ry = (12.5 * open) * (1 - sq * 0.42);
      const pupilX = cx + clamp(fc.gazeX, -1, 1) * (rx * 0.45);
      const pupilY = cy + clamp(fc.gazeY, -1, 1) * (ry * 0.42);
      return `
        <ellipse cx="${f(cx)}" cy="${f(cy)}" rx="${f(rx)}" ry="${f(ry)}" fill="#FFFFFF" stroke="${pal.ink}" stroke-width="2.6" />
        <circle cx="${f(pupilX)}" cy="${f(pupilY)}" r="${f(2.8 * Math.max(0.78, persp))}" fill="#1C1A19" />
      `;
    };

    const eyeLX = turnPx - 15 * leftPersp, eyeLY = -8 * vertPersp + pitchPx;
    const eyeRX = turnPx + 22 * rightPersp, eyeRY = -16 * vertPersp + pitchPx;

    const anger = clamp(fc.browAnger, -1, 1);
    const bHeight = clamp(fc.browHeight, -1, 1) * -10 + pitchPx;
    const bLInnerY = -22 + anger * 6 + bHeight;
    const bLOuterY = -30 - anger * 2 + bHeight;
    const bRInnerY = -23 + anger * 6 + bHeight;
    const bROuterY = -39 - anger * 3 + bHeight;

    const browMidX = turnPx + 3 * rightPersp;
    const browFurrowSvg = anger > 0.35 ? `
      <path d="M ${f(browMidX - 4)} ${f(-32 + bHeight)} C ${f(browMidX - 2)} ${f(-28 + bHeight)}, ${f(browMidX - 1)} ${f(-24 + bHeight)}, ${f(browMidX - 1)} ${f(-20 + bHeight)}
               M ${f(browMidX - 12)} ${f(-37 + bHeight)} C ${f(browMidX - 8)} ${f(-35 + bHeight)}, ${f(browMidX - 5)} ${f(-33 + bHeight)}, ${f(browMidX - 3)} ${f(-30 + bHeight)}
               M ${f(browMidX + 2)} ${f(-38 + bHeight)} C ${f(browMidX + 4)} ${f(-40 + bHeight)}, ${f(browMidX + 7)} ${f(-42 + bHeight)}, ${f(browMidX + 9)} ${f(-43 + bHeight)}"
            fill="none" stroke="${pal.ink}" stroke-width="1.8" stroke-linecap="round" opacity="${f(clamp((anger - 0.3) * 1.4, 0, 1))}" />
    ` : "";

    const noseBaseX = turnPx + 12 * rightPersp;
    const noseDir = turn >= -0.15 ? 1 : -1;
    const nY = pitchPx * 0.92;
    let noseSvg = "";
    if (st.noseStyle === "pointed") {
      noseSvg = `<path d="M ${f(noseBaseX)} ${f(-14 + nY)} L ${f(noseBaseX + 25 * noseDir)} ${f(nY - pitch * 4)} L ${f(noseBaseX - 1)} ${f(8 + nY)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" stroke-linejoin="round" />`;
    } else if (st.noseStyle === "plate") {
      noseSvg = `<polygon points="${f(noseBaseX - 2)},${f(-8 + nY)} ${f(noseBaseX + 10)},${f(-8 + nY)} ${f(noseBaseX + 13)},${f(6 + nY)} ${f(noseBaseX - 4)},${f(6 + nY)}" fill="#6F7E87" stroke="${pal.ink}" stroke-width="2.2" />`;
    } else {
      noseSvg = `<path d="M ${f(noseBaseX + 5)} ${f(-11 + nY)} C ${f(noseBaseX + 14)} ${f(-11 + nY)}, ${f(noseBaseX + 20)} ${f(-7 + nY)}, ${f(noseBaseX + 20)} ${f(-1 + nY)} C ${f(noseBaseX + 20)} ${f(5 + nY)}, ${f(noseBaseX + 12)} ${f(9 + nY)}, ${f(noseBaseX + 3)} ${f(8 + nY)} C ${f(noseBaseX - 1)} ${f(7 + nY)}, ${f(noseBaseX - 3)} ${f(5 + nY)}, ${f(noseBaseX - 3)} ${f(3 + nY)}"
                      fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" stroke-linejoin="round" />`;
    }

    let extrasSvg = "";
    if (st.glasses === "round") {
      extrasSvg += `
        <circle cx="${f(eyeLX)}" cy="${f(eyeLY)}" r="15" fill="none" stroke="${pal.ink}" stroke-width="2.4" />
        <circle cx="${f(eyeRX)}" cy="${f(eyeRY)}" r="15" fill="none" stroke="${pal.ink}" stroke-width="2.4" />
        <line x1="${f(eyeLX + 15)}" y1="${f(eyeLY - 2)}" x2="${f(eyeRX - 15)}" y2="${f(eyeRY + 2)}" stroke="${pal.ink}" stroke-width="2.4" />
      `;
    } else if (st.glasses === "shades") {
      extrasSvg += `
        <rect x="${f(eyeLX - 15)}" y="${f(eyeLY - 11)}" width="30" height="20" rx="4" fill="#181715" stroke="${pal.ink}" stroke-width="2.2" />
        <rect x="${f(eyeRX - 15)}" y="${f(eyeRY - 11)}" width="30" height="20" rx="4" fill="#181715" stroke="${pal.ink}" stroke-width="2.2" />
        <line x1="${f(eyeLX + 15)}" y1="${f(eyeLY - 2)}" x2="${f(eyeRX - 15)}" y2="${f(eyeRY + 2)}" stroke="${pal.ink}" stroke-width="2.4" />
      `;
    }

    const mCenterX = turnPx + 6 * rightPersp, mCenterY = 30 + pitchPx * 0.85;
    const mW = 24 * (fc.mouthWidth ?? 1);
    const mOpen = clamp(fc.mouthOpen, 0, 1);
    const mCurve = clamp(fc.mouthCurve, -1, 1);
    const cornerDrop = -mCurve * 7;
    const mLeftX = mCenterX - mW * leftPersp, mRightX = mCenterX + mW * rightPersp;
    const mLeftY = mCenterY + cornerDrop * 0.7;
    const mRightY = mCenterY - 3 + cornerDrop * 0.5;

    let mouthSvg = "";
    let mouthBottomY = mCenterY + 4;
    if (mOpen < 0.08) {
      mouthSvg = `<path d="M ${f(mLeftX)} ${f(mLeftY)} Q ${f(mCenterX)} ${f(mCenterY - mCurve * 5)} ${f(mRightX)} ${f(mRightY)}" fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" />`;
    } else {
      const smileAmt = Math.max(0, mCurve);
      const topMidY = mCurve > 0
        ? lerp(mLeftY, mRightY, 0.5) + smileAmt * 2 - mOpen * 2
        : mCenterY - 12 - mCurve * 2 - mOpen * 5;
      const botMidY = clamp(mCenterY + 5 + mOpen * 19 + mCurve * 2, mCenterY + 2, 54);
      mouthBottomY = botMidY;

      const cavityPath = mCurve > 0
        ? `M ${f(mLeftX)} ${f(mLeftY)} Q ${f(mCenterX)} ${f(topMidY)} ${f(mRightX)} ${f(mRightY)} C ${f(mRightX - 1)} ${f(mRightY + 12)}, ${f(mCenterX + (mRightX - mCenterX) * 0.55)} ${f(botMidY)}, ${f(mCenterX)} ${f(botMidY)} C ${f(mCenterX - (mCenterX - mLeftX) * 0.55)} ${f(botMidY)}, ${f(mLeftX + 1)} ${f(mLeftY + 12)}, ${f(mLeftX)} ${f(mLeftY)} Z`
        : `M ${f(mLeftX)} ${f(mLeftY)} C ${f(mLeftX + 7)} ${f(topMidY)}, ${f(mRightX - 10)} ${f(topMidY - 1)}, ${f(mRightX)} ${f(mRightY)} C ${f(mRightX - 2)} ${f(mRightY + 10)}, ${f(mRightX - 1)} ${f(botMidY - 8)}, ${f(mRightX)} ${f(botMidY - 5)} C ${f(mCenterX + 8)} ${f(botMidY - 3)}, ${f(mCenterX)} ${f(botMidY + 3)}, ${f(mLeftX + 4)} ${f(botMidY)} C ${f(mLeftX - 2)} ${f(botMidY - 4)}, ${f(mLeftX - 1)} ${f(mLeftY + 4)}, ${f(mLeftX)} ${f(mLeftY)} Z`;

      const mouthClipId = `clipMouth-${uid}`;
      const teethTopL = Math.min(mLeftY, topMidY) - 2;
      const teethTopR = Math.min(mRightY, topMidY) - 2;
      const teethBotY = mCurve > 0 ? Math.max(topMidY, (mLeftY + mRightY) * 0.5) + 7 : topMidY + 11;

      const tongueAmt = clamp(fc.tongueOut, 0, 1);
      const tongueSvg = tongueAmt > 0.05 ? `
        <path d="M ${f(mLeftX + 4)} ${f(botMidY - 3)} C ${f(mLeftX + 9)} ${f(botMidY - 12 * tongueAmt)}, ${f(mCenterX + 4)} ${f(botMidY - 13 * tongueAmt)}, ${f(mCenterX + 10)} ${f(botMidY - 6)} C ${f(mCenterX + 12)} ${f(botMidY - 1)}, ${f(mCenterX + 5)} ${f(botMidY + 2)}, ${f(mLeftX + 4)} ${f(botMidY - 3)} Z"
              fill="#E08B95" stroke="${pal.ink}" stroke-width="1.8" />
      ` : "";

      mouthSvg = `
        <clipPath id="${mouthClipId}"><path d="${cavityPath}" /></clipPath>
        <path d="${cavityPath}" fill="#2D2826" />
        <g clip-path="url(#${mouthClipId})">
          <path d="M ${f(mLeftX - 2)} ${f(teethTopL)} L ${f(mRightX + 2)} ${f(teethTopR)} L ${f(mRightX + 2)} ${f(teethBotY)} Q ${f(mCenterX)} ${f(teethBotY - 2)} ${f(mLeftX - 2)} ${f(teethBotY)} Z" fill="#EFE9DD" stroke="${pal.ink}" stroke-width="1.6" />
          ${tongueSvg}
        </g>
        <path d="${cavityPath}" fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" stroke-linejoin="round" />
      `;
    }

    if (st.mustache === "bushy") {
      extrasSvg += `<path d="M ${f(mCenterX - 24)} ${f(mCenterY - 8)} C ${f(mCenterX - 12)} ${f(mCenterY - 22)}, ${f(mCenterX + 14)} ${f(mCenterY - 22)}, ${f(mCenterX + 26)} ${f(mCenterY - 10)} C ${f(mCenterX + 14)} ${f(mCenterY - 4)}, ${f(mCenterX - 10)} ${f(mCenterY - 4)}, ${f(mCenterX - 24)} ${f(mCenterY - 8)} Z" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.3" stroke-linejoin="round" />`;
    } else if (st.mustache === "handlebar") {
      extrasSvg += `<path d="M ${f(mCenterX)} ${f(mCenterY - 14)} C ${f(mCenterX - 14)} ${f(mCenterY - 18)}, ${f(mCenterX - 26)} ${f(mCenterY - 6)}, ${f(mCenterX - 30)} ${f(mCenterY - 16)} M ${f(mCenterX)} ${f(mCenterY - 14)} C ${f(mCenterX + 14)} ${f(mCenterY - 18)}, ${f(mCenterX + 26)} ${f(mCenterY - 6)}, ${f(mCenterX + 30)} ${f(mCenterY - 16)}" fill="none" stroke="${pal.ink}" stroke-width="4.2" stroke-linecap="round" />`;
    }

    const earOpacityL = clamp(1 - Math.max(0, -turn - 0.2) * 1.5, 0, 1);
    const earOpacityR = clamp(1 - Math.max(0, turn - 0.2) * 1.5, 0, 1);
    const earX = -49 + turn * 11;
    const earXR = 46 + turn * 11;
    const earY = 23 + pitch * 9;
    const sweatAlpha = clamp(fc.sweatDrops ?? 0, 0, 1);
    const sweatSvg = sweatAlpha > 0.05 ? `
      <g opacity="${f(sweatAlpha)}" filter="url(#inkBleed)" fill="#FCF7EE" stroke="${pal.ink}" stroke-width="2.1" stroke-linejoin="round">
        <path d="M -82 -94 C -79 -93, -73 -84, -76 -81 C -80 -79, -85 -89, -82 -94 Z" />
        <path d="M -106 -92 C -102 -91, -90 -79, -95 -75 C -100 -72, -109 -87, -106 -92 Z" />
        <path d="M -128 -56 C -123 -57, -109 -53, -110 -49 C -112 -46, -129 -50, -128 -56 Z" />
        <path d="M 84 -114 C 86 -111, 79 -97, 74 -99 C 71 -102, 80 -116, 84 -114 Z" />
        <path d="M 104 -95 C 106 -92, 97 -82, 93 -85 C 90 -88, 101 -97, 104 -95 Z" />
        <path d="M 111 -72 C 112 -69, 101 -62, 98 -66 C 96 -69, 109 -75, 111 -72 Z" />
      </g>
    ` : "";

    const backHairSvg = `
      <g transform="translate(${f(headCenter.x)}, ${f(headCenter.y)}) rotate(${f(headWorldAngle)}) scale(${f(hs)})">
        ${backHairInner}
        ${char.slots?.headBack ? char.slots.headBack() : ""}
      </g>
    `;

    const filterTooth = st.pencilTexture ? `filter="url(#pencilTooth)"` : "";
    const headShape = isVisor
      ? `<rect x="-46" y="-56" width="90" height="114" rx="22" fill="${pal.skin}" />`
      : `<path d="M -44 -20 C -48 -8, -45 3, -42 13 C -39 24, -40 34, -39 36 C -33 50, -20 61, -1 62 C 20 63, 36 52, 43 34 C 49 19, 47 -1, 39 -20 C 33 -36, 24 -51, 10 -56 C -15 -58, -36 -40, -44 -20 Z" fill="${pal.skin}" />`;
    const headOutline = isVisor
      ? `<rect x="-46" y="-56" width="90" height="114" rx="22" fill="none" stroke="${pal.ink}" stroke-width="3.0" />`
      : `<path d="M -44 -20 C -48 -8, -45 3, -42 13 C -39 24, -40 34, -39 36 C -33 50, -20 61, -1 62 C 20 63, 36 52, 43 34 C 49 19, 47 -1, 39 -20 C 33 -36, 24 -51, 10 -56 C -15 -58, -36 -40, -44 -20 Z" fill="none" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />`;

    const leftEarSvg = !isVisor && earOpacityL > 0.05 ? `
      <g opacity="${f(earOpacityL)}">
        <path d="M ${f(earX + 7)} ${f(earY - 12)} C ${f(earX - 8)} ${f(earY - 13)}, ${f(earX - 10)} ${f(earY + 12)}, ${f(earX + 8)} ${f(earY + 12)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" />
        <path d="M ${f(earX - 3)} ${f(earY)} C ${f(earX - 3)} ${f(earY - 4)}, ${f(earX + 2)} ${f(earY - 6)}, ${f(earX + 5)} ${f(earY - 3)} C ${f(earX + 2)} ${f(earY)}, ${f(earX + 2)} ${f(earY + 5)}, ${f(earX + 6)} ${f(earY + 6)}" fill="none" stroke="${pal.ink}" stroke-width="2.1" stroke-linecap="round" />
      </g>
    ` : "";
    const rightEarSvg = !isVisor && earOpacityR > 0.05 ? `
      <g opacity="${f(earOpacityR)}">
        <path d="M ${f(earXR - 6)} ${f(earY - 12)} C ${f(earXR + 9)} ${f(earY - 13)}, ${f(earXR + 11)} ${f(earY + 12)}, ${f(earXR - 7)} ${f(earY + 12)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" />
        <path d="M ${f(earXR + 3)} ${f(earY)} C ${f(earXR + 3)} ${f(earY - 4)}, ${f(earXR - 2)} ${f(earY - 6)}, ${f(earXR - 5)} ${f(earY - 3)}" fill="none" stroke="${pal.ink}" stroke-width="2.1" stroke-linecap="round" />
      </g>
    ` : "";

    const frontHeadSvg = `
      <g transform="translate(${f(headCenter.x)}, ${f(headCenter.y)}) rotate(${f(headWorldAngle)}) scale(${f(hs)})">
        ${sweatSvg}
        ${headShape}
        <g ${filterTooth}>
          <path d="M -36 37 C -27 52, -12 60, 5 59 C 22 58, 33 49, 39 36 C 30 48, 15 55, -1 55 C -17 54, -29 47, -36 37 Z" fill="${pal.skinShadow}" opacity="0.68" />
          ${!isVisor ? `
          <g opacity="${f(clamp(fc.eyeBags, 0, 1.5))}">
            <path d="M ${f(eyeLX - 15 * leftPersp)} ${f(eyeLY + 7)} C ${f(eyeLX - 10 * leftPersp)} ${f(eyeLY + 19)}, ${f(eyeLX + 2 * leftPersp)} ${f(eyeLY + 21)}, ${f(eyeLX + 11 * leftPersp)} ${f(eyeLY + 11)} C ${f(eyeLX + 4 * leftPersp)} ${f(eyeLY + 15)}, ${f(eyeLX - 7 * leftPersp)} ${f(eyeLY + 15)}, ${f(eyeLX - 15 * leftPersp)} ${f(eyeLY + 7)} Z" fill="#524E4A" opacity="0.68" />
            <path d="M ${f(eyeRX + 2 * rightPersp)} ${f(eyeRY + 13)} C ${f(eyeRX + 10 * rightPersp)} ${f(eyeRY + 17)}, ${f(eyeRX + 18 * rightPersp)} ${f(eyeRY + 13)}, ${f(eyeRX + 20 * rightPersp)} ${f(eyeRY + 3)} C ${f(eyeRX + 16 * rightPersp)} ${f(eyeRY + 9)}, ${f(eyeRX + 10 * rightPersp)} ${f(eyeRY + 11)}, ${f(eyeRX + 2 * rightPersp)} ${f(eyeRY + 13)} Z" fill="#524E4A" opacity="0.64" />
          </g>
          <ellipse cx="${f(turnPx + 12 * rightPersp)}" cy="${f(-3 + pitchPx * 0.7)}" rx="20" ry="16" fill="url(#noseBlush)" opacity="${f(clamp(fc.noseBlush, 0, 1.5))}" />
          ` : ""}
        </g>

        <g filter="url(#inkBleed)">
          ${headOutline}
          ${leftEarSvg}
          ${rightEarSvg}
          ${makeEye(eyeLX, eyeLY, fc.eyeOpenL, fc.eyeSquint, leftPersp)}
          ${makeEye(eyeRX, eyeRY, fc.eyeOpenR, fc.eyeSquint, rightPersp)}
          ${noseSvg}
          ${!isVisor ? `
          <path d="M ${f(eyeLX - 24 * leftPersp)} ${f(bLOuterY)} C ${f(eyeLX - 14 * leftPersp)} ${f(bLOuterY - 6)}, ${f(eyeLX - 3 * leftPersp)} ${f(bLOuterY - 2)}, ${f(eyeLX + 11 * leftPersp)} ${f(bLInnerY)} C ${f(eyeLX - 2 * leftPersp)} ${f(bLInnerY - 6)}, ${f(eyeLX - 13 * leftPersp)} ${f(bLOuterY - 1)}, ${f(eyeLX - 24 * leftPersp)} ${f(bLOuterY)} Z" fill="${pal.ink}" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
          <path d="M ${f(eyeRX - 17 * rightPersp)} ${f(bRInnerY)} C ${f(eyeRX - 11 * rightPersp)} ${f(bROuterY + 9)}, ${f(eyeRX - 2 * rightPersp)} ${f(bROuterY - 2)}, ${f(eyeRX + 9 * rightPersp)} ${f(bROuterY)} C ${f(eyeRX + 12 * rightPersp)} ${f(bROuterY + 1)}, ${f(eyeRX + 13 * rightPersp)} ${f(bROuterY + 4)}, ${f(eyeRX + 11 * rightPersp)} ${f(bROuterY + 8)} C ${f(eyeRX + 6 * rightPersp)} ${f(bROuterY + 3)}, ${f(eyeRX - 6 * rightPersp)} ${f(bRInnerY - 12)}, ${f(eyeRX - 17 * rightPersp)} ${f(bRInnerY)} Z" fill="${pal.ink}" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
          ${browFurrowSvg}
          ` : ""}
          ${mouthSvg}
          ${extrasSvg}
          ${!isVisor ? `
          <path d="M ${f(mLeftX - 7)} ${f(mLeftY - 9)} C ${f(mLeftX - 10)} ${f(mLeftY + 1)}, ${f(mLeftX - 8)} ${f(mLeftY + 13)}, ${f(mLeftX - 2)} ${f(mLeftY + 20)}" fill="none" stroke="${pal.ink}" stroke-width="1.8" stroke-linecap="round" />
          <path d="M ${f(mCenterX + 5)} ${f(Math.min(58, Math.max(mCenterY + 22, mouthBottomY + 4)))} C ${f(mCenterX + 10)} ${f(Math.min(57, Math.max(mCenterY + 21, mouthBottomY + 3)))}, ${f(mCenterX + 14)} ${f(Math.min(56, Math.max(mCenterY + 19, mouthBottomY + 2)))}, ${f(mCenterX + 17)} ${f(Math.min(55, Math.max(mCenterY + 17, mouthBottomY + 1)))}" fill="none" stroke="${pal.ink}" stroke-width="1.7" stroke-linecap="round" />
          ` : ""}
          ${char.slots?.headFront ? char.slots.headFront() : ""}
        </g>
        ${bangsSvg}
        ${hatSvg}
      </g>
    `;

    return { backHairSvg, frontHeadSvg };
  }

  function renderOutfit(rig, state, char, uid) {
    const s = rig.scale;
    const pal = char.palette;
    const st = char.style;
    const inkW = st.inkWidth;
    const torsoAngleDeg = rig.rootRot + rig.torsoAngle;
    const rotRad = torsoAngleDeg * DEG;
    const rightDir = { x: Math.cos(rotRad), y: Math.sin(rotRad) };
    const downDir = { x: -Math.sin(rotRad), y: Math.cos(rotRad) };
    const filterTooth = st.pencilTexture ? `filter="url(#pencilTooth)"` : "";

    const tTurn = clamp(state.torso.turn ?? 0, -1, 1);
    const tNarrow = 1 - Math.abs(tTurn) * 0.66;
    const tFrontShift = tTurn * 32 * s;

    const sitPush = (state.legL.mode === "ik" && rig.legL.knee.y < rig.pelvisPos.y + 34 * s && rig.legL.knee.x > rig.pelvisPos.x + 15 * s) ? 18 * s : 0;
    const legPushL = Math.max(0, (rig.pelvisPos.x - rig.legL.knee.x) * 0.25);
    const legPushR = Math.max(0, (rig.legR.knee.x - rig.pelvisPos.x) * 0.25) + sitPush;
    const legSpread = Math.abs(rig.legR.ankle.x - rig.legL.ankle.x) * 0.22;
    const swayTotal = (state.cloth.apronBillow || 0) * 42 * s + rig.spring.apronSway;
    const liftTotal = (state.cloth.apronLift || 0) * 28 * s;

    const bibMid = vecAdd(rig.chestPos, vecScale(downDir, 18 * s));
    const bibL = vecAdd(vecSub(bibMid, vecScale(rightDir, 30 * tNarrow * s)), vecScale(rightDir, tFrontShift * 0.8));
    const bibR = vecAdd(vecAdd(bibMid, vecScale(rightDir, 35 * tNarrow * s)), vecScale(rightDir, tFrontShift * 0.8));
    const waistL = vecAdd(vecSub(rig.pelvisPos, vecScale(rightDir, 52 * tNarrow * s)), vecScale(rightDir, tFrontShift * 0.78));
    const waistR = vecAdd(vecAdd(rig.pelvisPos, vecScale(rightDir, 44 * tNarrow * s)), vecScale(rightDir, tFrontShift * 0.78));

    const hemMid = vecAdd(rig.pelvisPos, vecScale(downDir, (64 - liftTotal * 0.45) * s));
    const hemL = vecAdd(
      vecSub(hemMid, vecScale(rightDir, (68 * tNarrow + legSpread * 0.35 + liftTotal + legPushL) * s)),
      vecScale(rightDir, swayTotal + tFrontShift * 0.72)
    );
    const hemR = vecAdd(
      vecAdd(hemMid, vecScale(rightDir, (98 * tNarrow + legSpread * 0.45 + liftTotal + legPushR) * s)),
      vecScale(rightDir, swayTotal + tFrontShift * 0.72)
    );

    const strapTopL = vecAdd(rig.shoulderL, vecScale(rightDir, 6 * tNarrow * s));
    const strapTopR = vecSub(rig.shoulderR, vecScale(rightDir, 4 * tNarrow * s));

    if (st.outfitStyle === "tee") return "";

    if (st.outfitStyle === "armor") {
      const chestCore = char.slots?.chestFront ? char.slots.chestFront() : "";
      const armorScaleX = s * Math.max(0.76, 1 - Math.abs(tTurn) * 0.28);
      return `
        <g transform="translate(${f(rig.chestPos.x + rightDir.x * tTurn * 8 * s)}, ${f(rig.chestPos.y + rightDir.y * tTurn * 8 * s)}) rotate(${f(torsoAngleDeg)}) scale(${f(armorScaleX)}, ${f(s)})" filter="url(#inkBleed)">
          <path d="M -38 -20 L 38 -20 L 34 62 L -34 62 Z" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -36 45 L 36 45 L 32 68 L -32 68 Z" fill="${pal.outfitAccent}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <g transform="translate(${f(tTurn * 16)}, 0)">${chestCore}</g>
        </g>
      `;
    }

    if (st.outfitStyle === "trenchcoat") {
      const absT = Math.abs(tTurn);
      const dirSign = tTurn >= 0 ? 1 : -1;
      const neckTopL = vecAdd(rig.chestPos, vecScale(rightDir, (-15 * tNarrow + tTurn * 6) * s));
      const neckTopR = vecAdd(rig.chestPos, vecScale(rightDir, (15 * tNarrow + tTurn * 6) * s));
      const coatShHalfW = Math.max(20, char.proportions.shoulderW * (1 - absT * 0.42)) * s;
      const coatShCenter = vecAdd(rig.chestPos, vecScale(rightDir, tTurn * 6 * s));
      const coatShL = vecSub(vecSub(coatShCenter, vecScale(rightDir, coatShHalfW)), vecScale(downDir, 5 * s));
      const coatShR = vecSub(vecAdd(coatShCenter, vecScale(rightDir, coatShHalfW)), vecScale(downDir, 5 * s));

      const waistCenter = vecAdd(rig.pelvisPos, vecScale(rightDir, tTurn * 10 * s));
      const waistHalfW = Math.max(26 * s, (char.proportions.hipW * (1 - absT * 0.72) + char.proportions.legRadius + 4) * s);
      const coatWLeft = vecSub(waistCenter, vecScale(rightDir, waistHalfW));
      const coatWRight = vecAdd(waistCenter, vecScale(rightDir, waistHalfW));

      const backFlare = lerp(12, 3, absT) * s;
      const frontFlare = (12 + legSpread * 0.42) * s;
      const hemHalfL = waistHalfW + (dirSign > 0 ? backFlare : frontFlare);
      const hemHalfR = waistHalfW + (dirSign > 0 ? frontFlare : backFlare);
      const coatHemCenter = vecAdd(hemMid, vecScale(rightDir, swayTotal + tTurn * 10 * s));
      const coatHemL = vecSub(coatHemCenter, vecScale(rightDir, hemHalfL));
      const coatHemR = vecAdd(coatHemCenter, vecScale(rightDir, hemHalfR));

      const coatLineTop = vecAdd(bibMid, vecScale(rightDir, tTurn * coatShHalfW * 0.78));
      const coatLineBot = vecAdd(coatHemCenter, vecScale(rightDir, tTurn * (dirSign > 0 ? hemHalfR : hemHalfL) * 0.76));
      const bucklePos = {
        x: lerp(coatWLeft.x, coatWRight.x, clamp(0.5 + tTurn * 0.40, 0.16, 0.84)),
        y: lerp(coatWLeft.y, coatWRight.y, clamp(0.5 + tTurn * 0.40, 0.16, 0.84))
      };
      const coatPath = `
        M ${f(neckTopL.x)} ${f(neckTopL.y)}
        L ${f(neckTopR.x)} ${f(neckTopR.y)}
        L ${f(coatShR.x)} ${f(coatShR.y)}
        C ${f(coatWRight.x)} ${f(coatWRight.y)}, ${f(coatHemR.x - downDir.x * 26 * s)} ${f(coatHemR.y - downDir.y * 26 * s)}, ${f(coatHemR.x)} ${f(coatHemR.y)}
        Q ${f((coatHemL.x + coatHemR.x) / 2)} ${f((coatHemL.y + coatHemR.y) / 2 + 7 * s)} ${f(coatHemL.x)} ${f(coatHemL.y)}
        C ${f(coatHemL.x - downDir.x * 26 * s)} ${f(coatHemL.y - downDir.y * 26 * s)}, ${f(coatWLeft.x)} ${f(coatWLeft.y)}, ${f(coatShL.x)} ${f(coatShL.y)} Z
      `;
      const pocketPos = vecAdd({ x: lerp(waistCenter.x, coatHemCenter.x, 0.34), y: lerp(waistCenter.y, coatHemCenter.y, 0.34) }, vecScale(rightDir, tTurn * 10 * s));
      return `
        <g>
          <g ${filterTooth}><path d="${coatPath}" fill="${pal.apron}" /></g>
          <g filter="url(#inkBleed)" fill="none" stroke="${pal.ink}" stroke-linejoin="round" stroke-linecap="round">
            <path d="${coatPath}" stroke-width="${inkW}" />
            <path d="M ${f(neckTopL.x)} ${f(neckTopL.y)} L ${f(coatLineTop.x)} ${f(coatLineTop.y)} L ${f(neckTopR.x)} ${f(neckTopR.y)}" stroke-width="2.2" />
            <line x1="${f(coatLineTop.x)}" y1="${f(coatLineTop.y)}" x2="${f(coatLineBot.x)}" y2="${f(coatLineBot.y)}" stroke-width="2.1" />
            <line x1="${f(coatWLeft.x)}" y1="${f(coatWLeft.y)}" x2="${f(coatWRight.x)}" y2="${f(coatWRight.y)}" stroke="#453E38" stroke-width="7.5" stroke-linecap="butt" />
            <rect x="${f(bucklePos.x - 5 * s)}" y="${f(bucklePos.y - 5 * s)}" width="${f(10 * s)}" height="${f(10 * s)}" rx="1.5" fill="#D5B25C" stroke="${pal.ink}" stroke-width="2" transform="rotate(${f(torsoAngleDeg)}, ${f(bucklePos.x)}, ${f(bucklePos.y)})" />
            <path d="M ${f(pocketPos.x - 8 * s)} ${f(pocketPos.y)} L ${f(pocketPos.x + 8 * s)} ${f(pocketPos.y + 1.5 * s)}" stroke-width="2.1" opacity="0.72" />
          </g>
        </g>
      `;
    }

    const apronOutline = `
      M ${f(bibL.x)} ${f(bibL.y)}
      Q ${f((bibL.x + bibR.x) / 2)} ${f((bibL.y + bibR.y) / 2 + 4 * s)} ${f(bibR.x)} ${f(bibR.y)}
      C ${f(bibR.x + rightDir.x * 16 * tNarrow * s + downDir.x * 38 * s)} ${f(bibR.y + rightDir.y * 16 * tNarrow * s + downDir.y * 38 * s)},
        ${f(hemR.x - downDir.x * 50 * s)} ${f(hemR.y - downDir.y * 50 * s)},
        ${f(hemR.x)} ${f(hemR.y)}
      Q ${f((hemL.x + hemR.x) / 2 + downDir.x * 10 * s)} ${f((hemL.y + hemR.y) / 2 + downDir.y * 10 * s)} ${f(hemL.x)} ${f(hemL.y)}
      C ${f(waistL.x - downDir.x * 18 * s)} ${f(waistL.y - downDir.y * 18 * s)},
        ${f(waistL.x + downDir.x * 10 * s)} ${f(waistL.y + downDir.y * 10 * s)},
        ${f(waistL.x)} ${f(waistL.y)} Z
    `;
    const apronClipId = `clipApron-${uid}`;

    const pocketPos = {
      x: lerp(waistL.x, hemL.x, 0.56) + rightDir.x * (26 * tNarrow + tTurn * 10) * s,
      y: lerp(waistL.y, hemL.y, 0.56) + rightDir.y * (26 * tNarrow + tTurn * 10) * s
    };
    const apronSkirtAngle = Math.atan2(hemR.y - hemL.y, hemR.x - hemL.x) / DEG;
    const tieAnchor = tTurn < -0.35 ? waistR : waistL;
    const tieDir = tTurn < -0.35 ? -1 : 1;

    return `
      <g>
        <clipPath id="${apronClipId}"><path d="${apronOutline}" /></clipPath>
        <g filter="url(#inkBleed)">
          <path d="M ${f(strapTopL.x - rightDir.x * 5 * s)} ${f(strapTopL.y - rightDir.y * 5 * s)} L ${f(bibL.x)} ${f(bibL.y)} L ${f(bibL.x + rightDir.x * 10 * tNarrow * s)} ${f(bibL.y + rightDir.y * 10 * tNarrow * s)} L ${f(strapTopL.x + rightDir.x * 6 * s)} ${f(strapTopL.y + rightDir.y * 6 * s)} Z"
                fill="${pal.apron}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
          <path d="M ${f(strapTopR.x - rightDir.x * 6 * s)} ${f(strapTopR.y - rightDir.y * 6 * s)} L ${f(bibR.x - rightDir.x * 9 * tNarrow * s)} ${f(bibR.y - rightDir.y * 9 * tNarrow * s)} L ${f(bibR.x)} ${f(bibR.y)} L ${f(strapTopR.x + rightDir.x * 4 * s)} ${f(strapTopR.y + rightDir.y * 4 * s)} Z"
                fill="${pal.apron}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
        </g>
        <path d="${apronOutline}" fill="${pal.apron}" />
        <g clip-path="url(#${apronClipId})" ${filterTooth}>
          <g transform="translate(${f(pocketPos.x)}, ${f(pocketPos.y)}) rotate(${f(apronSkirtAngle)}) scale(${f(s * tNarrow)}, ${f(s)})">
            <path d="M 10 -4 C 32 -28, 58 -54, 82 -72 L 99 -60 C 73 -34, 46 -7, 23 10 Z" fill="${pal.outfitAccent}" opacity="0.62" filter="url(#softWash)" />
            <path d="M 39 44 C 62 26, 89 3, 110 -12 L 126 14 C 100 34, 76 49, 52 54 Z" fill="${pal.outfitAccent}" opacity="0.56" filter="url(#softWash)" />
            <path d="M 56 -50 L 80 -70 M 48 -30 L 86 -61 M 38 -9 L 79 -43 M 68 34 L 107 4" stroke="#DFC77A" stroke-width="2.4" stroke-linecap="round" opacity="0.48" />
          </g>
          <path d="M ${f(bibL.x)} ${f(bibL.y)} L ${f(waistL.x)} ${f(waistL.y)} L ${f(hemL.x)} ${f(hemL.y)} L ${f(hemL.x + rightDir.x * 24 * tNarrow * s)} ${f(hemL.y + rightDir.y * 24 * tNarrow * s)} L ${f(bibL.x + rightDir.x * 12 * tNarrow * s)} ${f(bibL.y + rightDir.y * 12 * tNarrow * s)} Z"
                fill="#D2CDC4" opacity="0.5" />
        </g>
        <g filter="url(#inkBleed)" fill="none" stroke="${pal.ink}" stroke-linecap="round" stroke-linejoin="round">
          <path d="${apronOutline}" stroke-width="${inkW}" />
          <path d="M ${f(tieAnchor.x)} ${f(tieAnchor.y)} C ${f(tieAnchor.x - rightDir.x * 12 * tieDir * s)} ${f(tieAnchor.y - downDir.y * 7 * s)}, ${f(tieAnchor.x - rightDir.x * 16 * tieDir * s)} ${f(tieAnchor.y + downDir.y * 2 * s)}, ${f(tieAnchor.x - rightDir.x * 9 * tieDir * s)} ${f(tieAnchor.y + downDir.y * 6 * s)}"
                fill="#EDE8DF" stroke-width="2.3" />
          <g transform="translate(${f(pocketPos.x)}, ${f(pocketPos.y)}) rotate(${f(apronSkirtAngle)}) scale(${f(s * tNarrow)}, ${f(s)})">
            <path d="M -18 -8 C -4 -6, 9 -7, 21 -9 C 20 3, 18 17, 17 27 C 4 29, -8 29, -19 26 C -18 15, -18 3, -18 -8 Z" fill="${pal.apron}" stroke-width="2.4" />
            <path d="M -17 -4 C -5 -2, 8 -3, 20 -5" stroke="#635F5B" stroke-width="1.3" opacity="0.65" />
          </g>
        </g>
      </g>
    `;
  }

  // =========================================================================
  // 6. FULL CHARACTER RENDERER
  // =========================================================================
  function render(state, rig, char, ctx = {}) {
    const s = rig.scale;
    const pal = char.palette;
    const filterTooth = char.style.pencilTexture ? `filter="url(#pencilTooth)"` : "";
    const uid = String(ctx.uid || "c0").replace(/[^a-zA-Z0-9_-]/g, "");
    const fadeMaskId = `legsFadeMask-${uid}`;

    const fadeMaskHtml = state.legL?.fadeBottom ? `
      <mask id="${fadeMaskId}" maskUnits="userSpaceOnUse" x="-400" y="-300" width="1200" height="1200">
        <rect x="-400" y="${f(rig.pelvisPos.y + 8)}" width="1200" height="150" fill="url(#legsFadeGrad)" />
      </mask>
    ` : "";

    const bootDir = (state.torso?.turn ?? 0) < -0.25 ? -1 : 1;
    const legsHtml = renderLeg(rig.legL, state.legL, s, char, bootDir, fadeMaskId) +
                     renderLeg(rig.legR, state.legR, s, char, bootDir, fadeMaskId);

    const torsoAngleDeg = rig.rootRot + rig.torsoAngle;
    const neckPos = rig.headPivot;
    const tTurn = clamp(state.torso.turn ?? 0, -1, 1);
    const tN = 1 - Math.abs(tTurn) * 0.36;
    const hipPad = 14 * (1 - Math.abs(tTurn) * 0.72) * s;
    const rotRadT = torsoAngleDeg * DEG;
    const rDir = { x: Math.cos(rotRadT), y: Math.sin(rotRadT) };
    const dDir = { x: -Math.sin(rotRadT), y: Math.cos(rotRadT) };
    const nBaseL = vecAdd(rig.chestPos, vecScale(rDir, (-15 * tN + tTurn * 6) * s));
    const nBaseR = vecAdd(rig.chestPos, vecScale(rDir, (15 * tN + tTurn * 6) * s));
    const torsoShHalfW = Math.max(19, char.proportions.shoulderW * (1 - Math.abs(tTurn) * 0.45)) * s;
    const torsoShCenter = vecAdd(rig.chestPos, vecScale(rDir, tTurn * 5 * s));
    const torsoShL = vecSub(torsoShCenter, vecScale(rDir, torsoShHalfW));
    const torsoShR = vecAdd(torsoShCenter, vecScale(rDir, torsoShHalfW));
    const shTopL = vecSub(torsoShL, vecScale(dDir, 10 * s));
    const shTopR = vecSub(torsoShR, vecScale(dDir, 10 * s));

    const shirtPath = `
      M ${f(nBaseL.x)} ${f(nBaseL.y)}
      L ${f(nBaseR.x)} ${f(nBaseR.y)}
      L ${f(shTopR.x)} ${f(shTopR.y)}
      L ${f(torsoShR.x)} ${f(torsoShR.y)}
      L ${f(rig.hipR.x + hipPad)} ${f(rig.hipR.y)}
      L ${f(rig.hipL.x - hipPad)} ${f(rig.hipL.y)}
      L ${f(torsoShL.x)} ${f(torsoShL.y)}
      L ${f(shTopL.x)} ${f(shTopL.y)} Z
    `;
    const collarScaleX = s * tN;
    const neckH = char.proportions.neckLen;
    const showOpenCollar = char.style.outfitStyle === "apron" || char.style.outfitStyle === "tee";
    const collarFillHtml = showOpenCollar ? `
      <g ${filterTooth}>
        <path d="M -16 ${f(neckH - 6)} C -20 ${f(neckH - 2)}, -24 ${f(neckH + 2)}, -24 ${f(neckH + 8)} L -11 ${f(neckH + 28)} L 3 ${f(neckH + 10)} L -14 ${f(neckH - 6)} Z" fill="${pal.collar}" />
        <path d="M 15 ${f(neckH - 7)} L 29 ${f(neckH - 1)} L 33 ${f(neckH + 14)} L 21 ${f(neckH + 22)} L 9 ${f(neckH + 10)} Z" fill="${pal.collar}" />
      </g>
    ` : (char.style.outfitStyle === "trenchcoat" ? `
      <path d="M -15 ${f(neckH - 2)} L 0 ${f(neckH + 14)} L 15 ${f(neckH - 2)} L 15 ${f(neckH + 5)} L 0 ${f(neckH + 20)} L -15 ${f(neckH + 5)} Z" fill="${pal.collar}" />
    ` : "");
    const collarStrokeHtml = showOpenCollar ? `
      <path d="M -16 ${f(neckH - 6)} C -20 ${f(neckH - 2)}, -24 ${f(neckH + 2)}, -24 ${f(neckH + 8)} L -11 ${f(neckH + 28)} L 3 ${f(neckH + 10)} L -14 ${f(neckH - 6)} Z" stroke-width="2.6" />
      <path d="M 15 ${f(neckH - 7)} L 29 ${f(neckH - 1)} L 33 ${f(neckH + 14)} L 21 ${f(neckH + 22)} L 9 ${f(neckH + 10)} Z" stroke-width="2.6" />
    ` : (char.style.outfitStyle === "trenchcoat" ? `
      <path d="M -15 ${f(neckH - 2)} L 0 ${f(neckH + 14)} L 15 ${f(neckH - 2)}" stroke-width="2.2" />
    ` : "");

    const torsoHtml = `
      <g>
        <g ${filterTooth}><path d="${shirtPath}" fill="${pal.shirtTorso}" /></g>
        <path d="${shirtPath}" fill="none" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
        <g transform="translate(${f(neckPos.x)}, ${f(neckPos.y)}) rotate(${f(torsoAngleDeg)}) translate(${f(tTurn * 6 * s)}, 0) scale(${f(collarScaleX)}, ${f(s)})">
          <g ${filterTooth}><path d="M -14 -8 L 14 -8 L 15 ${f(neckH + 4)} L -15 ${f(neckH + 4)} Z" fill="${pal.skin}" /></g>
          ${collarFillHtml}
          <g filter="url(#inkBleed)" fill="none" stroke="${pal.ink}" stroke-linejoin="round">
            <path d="M -14 -8 L 14 -8 L 15 ${f(neckH + 4)} L -15 ${f(neckH + 4)} Z" stroke-width="2.5" />
            <path d="M -14 -8 L 14 -8 L 14 2 C 5 6, -6 6, -14 2 Z" fill="#7D7872" stroke="none" opacity="0.52" />
            ${collarStrokeHtml}
          </g>
        </g>
      </g>
    `;

    const outfitHtml = renderOutfit(rig, state, char, uid);

    let backArmsHtml = "", frontArmsHtml = "", overHeadArmsHtml = "";
    const animMode = state.animation?.mode || "none";
    const armLHtml = renderArm(rig.armL, state.armL, "L", s, char, animMode);
    const armRHtml = renderArm(rig.armR, state.armR, "R", s, char, animMode);
    if (state.armL.zOrder === "back") backArmsHtml += armLHtml;
    else if (state.armL.zOrder === "overHead") overHeadArmsHtml += armLHtml;
    else frontArmsHtml += armLHtml;
    if (state.armR.zOrder === "back") backArmsHtml += armRHtml;
    else if (state.armR.zOrder === "overHead") overHeadArmsHtml += armRHtml;
    else frontArmsHtml += armRHtml;

    const headParts = renderHeadAndExpression(rig, state, char, uid);

    return `
      <g class="actor-character">
        ${fadeMaskHtml}
        ${backArmsHtml}
        ${legsHtml}
        ${headParts.backHairSvg}
        ${torsoHtml}
        ${outfitHtml}
        ${frontArmsHtml}
        ${headParts.frontHeadSvg}
        ${overHeadArmsHtml}
      </g>
    `;
  }

  function renderOverlay(rig) {
    return `
      <g opacity="0.92">
        <line x1="${f(rig.pelvisPos.x)}" y1="${f(rig.pelvisPos.y)}" x2="${f(rig.chestPos.x)}" y2="${f(rig.chestPos.y)}" stroke="#e09248" stroke-width="2.5" stroke-dasharray="4 3" />
        <line x1="${f(rig.chestPos.x)}" y1="${f(rig.chestPos.y)}" x2="${f(rig.headCenter.x)}" y2="${f(rig.headCenter.y)}" stroke="#e09248" stroke-width="2.5" stroke-dasharray="4 3" />
        <polyline points="${f(rig.armL.shoulder.x)},${f(rig.armL.shoulder.y)} ${f(rig.armL.elbow.x)},${f(rig.armL.elbow.y)} ${f(rig.armL.wrist.x)},${f(rig.armL.wrist.y)}" fill="none" stroke="#5cc9e8" stroke-width="2.2" />
        <polyline points="${f(rig.armR.shoulder.x)},${f(rig.armR.shoulder.y)} ${f(rig.armR.elbow.x)},${f(rig.armR.elbow.y)} ${f(rig.armR.wrist.x)},${f(rig.armR.wrist.y)}" fill="none" stroke="#5cc9e8" stroke-width="2.2" />
        <polyline points="${f(rig.legL.hip.x)},${f(rig.legL.hip.y)} ${f(rig.legL.knee.x)},${f(rig.legL.knee.y)} ${f(rig.legL.ankle.x)},${f(rig.legL.ankle.y)}" fill="none" stroke="#85e096" stroke-width="2.2" />
        <polyline points="${f(rig.legR.hip.x)},${f(rig.legR.hip.y)} ${f(rig.legR.knee.x)},${f(rig.legR.knee.y)} ${f(rig.legR.ankle.x)},${f(rig.legR.ankle.y)}" fill="none" stroke="#85e096" stroke-width="2.2" />
        <circle class="ik-handle" data-handle="root" cx="${f(rig.rootPos.x)}" cy="${f(rig.rootPos.y)}" r="7" fill="#e09248" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="torso" cx="${f(rig.chestPos.x)}" cy="${f(rig.chestPos.y)}" r="7.5" fill="#f3c15a" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="head" cx="${f(rig.headCenter.x)}" cy="${f(rig.headCenter.y)}" r="8" fill="#e97e9a" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="armL" cx="${f(rig.armL.wrist.x)}" cy="${f(rig.armL.wrist.y)}" r="7" fill="#5cc9e8" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="armR" cx="${f(rig.armR.wrist.x)}" cy="${f(rig.armR.wrist.y)}" r="7" fill="#5cc9e8" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="legL" cx="${f(rig.legL.ankle.x)}" cy="${f(rig.legL.ankle.y)}" r="7" fill="#85e096" stroke="#181715" stroke-width="2" />
        <circle class="ik-handle" data-handle="legR" cx="${f(rig.legR.ankle.x)}" cy="${f(rig.legR.ankle.y)}" r="7" fill="#85e096" stroke="#181715" stroke-width="2" />
      </g>
    `;
  }

  function getCycleSpec(cfg) {
    const anim = cfg.animation || {};
    const mode = anim.mode || "none";
    const spd = anim.speed || 1;
    let cycleDur = 1.2;
    if (mode === "walk") cycleDur = (2 * Math.PI) / (4.5 * spd);
    else if (mode === "run") cycleDur = (2 * Math.PI) / (8.4 * spd);
    else if (mode === "laugh") cycleDur = (2 * Math.PI) / (5.75 * spd);
    else if (mode === "breathe") cycleDur = (2 * Math.PI) / (2.2 * spd);
    else if (mode === "wave") cycleDur = (2 * Math.PI) / (3.4 * spd);
    else if (mode === "lookAround") cycleDur = (2 * Math.PI) / (1.25 * spd);
    else if (mode === "jump") cycleDur = (2 * Math.PI) / (4.5 * spd);
    else if (mode === "rageShake") cycleDur = (4 * Math.PI) / (12 * spd);
    else if (mode === "customKeyframes" && Array.isArray(anim.keyframes) && anim.keyframes.length >= 2) {
      const maxT = Math.max(...anim.keyframes.map(k => k.time || 0));
      cycleDur = (maxT || 1) / spd;
    }
    const fps = 18;
    const totalFrames = Math.round(clamp(cycleDur * fps, 12, 50));
    const delayCs = Math.max(3, Math.round((cycleDur / totalFrames) * 100));
    return { mode, cycleDur, totalFrames, delayCs };
  }

  const SLIDER_GROUPS = [
    {
      title: "Root & Torso",
      items: [
        { path: "root.x", label: "Root X", min: -50, max: 450, step: 1 },
        { path: "root.y", label: "Root Y", min: 150, max: 460, step: 1 },
        { path: "root.rotation", label: "Whole Rotation", min: -180, max: 180, step: 1 },
        { path: "root.scale", label: "Scale", min: 0.4, max: 1.5, step: 0.02 },
        { path: "torso.lean", label: "Torso Lean", min: -45, max: 45, step: 1 },
        { path: "torso.turn", label: "Torso 2.5D Turn", min: -1, max: 1, step: 0.02 },
        { path: "torso.squash", label: "Squash/Stretch", min: 0.75, max: 1.25, step: 0.01 },
        { path: "head.tilt", label: "Head Tilt", min: -40, max: 40, step: 1 },
        { path: "head.turn", label: "Head Turn L/R", min: -1, max: 1, step: 0.02 },
        { path: "head.pitch", label: "Head Look Up/Dn", min: -1, max: 1, step: 0.02 }
      ]
    },
    {
      title: "Face & Expression",
      items: [
        { path: "face.browAnger", label: "Brow Anger", min: -1, max: 1, step: 0.05 },
        { path: "face.browHeight", label: "Brow Height", min: -1, max: 1, step: 0.05 },
        { path: "face.eyeOpenL", label: "Eye Open L", min: 0, max: 1.35, step: 0.05 },
        { path: "face.eyeOpenR", label: "Eye Open R", min: 0, max: 1.35, step: 0.05 },
        { path: "face.eyeSquint", label: "Eye Squint", min: 0, max: 1, step: 0.05 },
        { path: "face.gazeX", label: "Gaze X", min: -1, max: 1, step: 0.05 },
        { path: "face.gazeY", label: "Gaze Y", min: -1, max: 1, step: 0.05 },
        { path: "face.mouthOpen", label: "Mouth Open", min: 0, max: 1, step: 0.02 },
        { path: "face.mouthCurve", label: "Mouth Curve", min: -1, max: 1, step: 0.05 },
        { path: "face.tongueOut", label: "Tongue", min: 0, max: 1, step: 0.05 },
        { path: "face.noseBlush", label: "Nose Blush", min: 0, max: 1.5, step: 0.05 },
        { path: "face.sweatDrops", label: "Sweat Drops", min: 0, max: 1, step: 0.05 }
      ]
    },
    {
      title: "Arms (FK & Hands)",
      selects: [
        { path: "armL.handPose", label: "Left Hand", options: ["hip", "fist", "open", "point", "relaxed"] },
        { path: "armL.zOrder", label: "Left Z-Order", options: ["front", "back", "overHead"] },
        { path: "armR.handPose", label: "Right Hand", options: ["fist", "open", "point", "hip", "relaxed"] },
        { path: "armR.zOrder", label: "Right Z-Order", options: ["back", "front", "overHead"] }
      ],
      items: [
        { path: "armL.shoulderAngle", label: "L Shoulder", min: -180, max: 180, step: 1 },
        { path: "armL.elbowAngle", label: "L Elbow", min: -150, max: 150, step: 1 },
        { path: "armR.shoulderAngle", label: "R Shoulder", min: -180, max: 180, step: 1 },
        { path: "armR.elbowAngle", label: "R Elbow", min: -150, max: 150, step: 1 }
      ]
    },
    {
      title: "Legs, Cloth & Camera",
      selects: [
        { path: "animation.mode", label: "Anim Mode", options: ["none", "walk", "run", "laugh", "breathe", "wave", "lookAround", "jump", "rageShake"] },
        { path: "scene.motionLines", label: "Motion FX", options: ["none", "rightSwoosh", "speedLines", "actionBurst"] }
      ],
      items: [
        { path: "legL.hipAngle", label: "L Hip Angle", min: 20, max: 165, step: 1 },
        { path: "legL.kneeAngle", label: "L Knee Angle", min: -120, max: 120, step: 1 },
        { path: "legR.hipAngle", label: "R Hip Angle", min: 15, max: 160, step: 1 },
        { path: "legR.kneeAngle", label: "R Knee Angle", min: -120, max: 120, step: 1 },
        { path: "cloth.apronBillow", label: "Apron Billow", min: -1, max: 1, step: 0.05 },
        { path: "cloth.apronLift", label: "Apron Lift", min: 0, max: 1, step: 0.05 },
        { path: "cloth.hairWildness", label: "Hair Wildness", min: 0.6, max: 1.5, step: 0.05 },
        { path: "cloth.beretLift", label: "Beret Lift", min: 0, max: 1, step: 0.05 },
        { path: "scene.camera.zoom", label: "Camera Zoom", min: 0.45, max: 1.8, step: 0.02 }
      ]
    }
  ];

  C.registerFamily("character", {
    label: "Characters (Bipeds)",
    blueprintKey: "character",
    defaultBlueprint: "artist",
    defaultPreset: "angry",
    defaultState: BASE_STATE,
    blueprints: CHARACTERS,
    presets: PRESETS,
    sliderGroups: SLIDER_GROUPS,
    resolveBlueprint,
    createSpringState,
    applyAnimation,
    solve,
    render,
    renderOverlay,
    getCycleSpec
  });
})();