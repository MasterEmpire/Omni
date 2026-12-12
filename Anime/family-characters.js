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
  // 1. CHARACTER BLUEPRINTS (ARTIST, DETECTIVE, BOT, STUDENT, PROFESSOR)
  // =========================================================================
  const CHARACTERS = {
    artist: {
      id: "artist",
      name: "Beret Artist",
      proportions: {
        spineLen: 84, neckLen: 22, shoulderW: 33, hipW: 30,
        upperArmL: 76, foreArmL: 56, upperArmR: 76, foreArmR: 56,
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

    student: {
      id: "student",
      name: "Campus Student",
      proportions: {
        spineLen: 80, neckLen: 20, shoulderW: 31, hipW: 28,
        upperArmL: 80, foreArmL: 56, upperArmR: 80, foreArmR: 56,
        thighLen: 64, shinLen: 58, armRadius: 15.5, legRadius: 17, headScale: 0.98
      },
      palette: {
        skin: "#E8C39E", skinShadow: "#C29B75", ink: "#221E1B",
        hair: "#2A2420", hairShadow: "#1A1614",
        shirt: "#4E7EA3", shirtTorso: "#3E6B8E", collar: "#335875",
        cuff: "#335875", pants: "#39404A", boot: "#EAE4D8",
        apron: "#4E7EA3", outfitAccent: "#F2C14E"
      },
      style: {
        inkWidth: 2.8, pencilTexture: true,
        eyeStyle: "comic", noseStyle: "bulbous", hairStyle: "messy",
        hatStyle: "none", outfitStyle: "hoodie", glasses: "none", mustache: "none"
      },
      slots: { headBack: () => "", headFront: () => "", chestFront: () => "", handR: () => "" }
    },

    professor: {
      id: "professor",
      name: "Thinker Professor",
      proportions: {
        spineLen: 86, neckLen: 22, shoulderW: 35, hipW: 31,
        upperArmL: 80, foreArmL: 58, upperArmR: 80, foreArmR: 58,
        thighLen: 66, shinLen: 60, armRadius: 16.5, legRadius: 18, headScale: 0.98
      },
      palette: {
        skin: "#F5E7D6", skinShadow: "#CCBBA6", ink: "#211E1C",
        hair: "#D8D3CA", hairShadow: "#9E9990",
        shirt: "#F5F2EB", shirtTorso: "#546373", collar: "#FAF8F2",
        cuff: "#EAE6DC", pants: "#45403B", boot: "#292623",
        apron: "#F5F2EB", outfitAccent: "#9C3F3F"
      },
      style: {
        inkWidth: 2.8, pencilTexture: true,
        eyeStyle: "comic", noseStyle: "pointed", hairStyle: "scholar",
        hatStyle: "none", outfitStyle: "labcoat", glasses: "round", mustache: "bushy"
      },
      slots: { headBack: () => "", headFront: () => "", chestFront: () => "", handR: () => "" }
    },

    detective: {
      id: "detective",
      name: "Noir Detective",
      proportions: {
        spineLen: 90, neckLen: 24, shoulderW: 36, hipW: 29,
        upperArmL: 80, foreArmL: 62, upperArmR: 80, foreArmR: 62,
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
  // 2. BASE STATE & ALL POSES (PRESERVED + NEW NARRATIVE POSES)
  // =========================================================================
  const BASE_STATE = {
    family: "character",
    character: "student",
    characterOverrides: {},
    silhouette: false,
    silhouetteColor: "#191B24",
    clipBottomY: null,
    root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
    torso: { lean: 0, squash: 1, turn: 0 },
    head: { tilt: 0, turn: 0, pitch: 0 },
    armL: {
      mode: "fk", shoulderAngle: 104, elbowAngle: -12,
      targetX: 122, targetY: 344, flipElbow: true,
      handPose: "relaxed", zOrder: "front", prop: "none"
    },
    armR: {
      mode: "fk", shoulderAngle: 76, elbowAngle: 12,
      targetX: 322, targetY: 161, flipElbow: false,
      handPose: "relaxed", zOrder: "front", prop: "none"
    },
    legL: {
      mode: "fk", hipAngle: 95, kneeAngle: 2, footAngle: 0,
      targetX: 120, targetY: 482, flipKnee: false, fadeBottom: false
    },
    legR: {
      mode: "fk", hipAngle: 85, kneeAngle: -2, footAngle: 0,
      targetX: 277, targetY: 482, flipKnee: false, fadeBottom: false
    },
    face: {
      browAnger: 0, browHeight: 0.05,
      eyeOpenL: 1.0, eyeOpenR: 1.0, eyeSquint: 0.05,
      gazeX: 0, gazeY: 0,
      mouthOpen: 0.03, mouthCurve: 0.35, mouthWidth: 1.0,
      tongueOut: 0, noseBlush: 0.25, eyeBags: 0.35, sweatDrops: 0
    },
    cloth: {
      apronBillow: 0, apronLift: 0, hairWildness: 1.0, beretLift: 0, beretTilt: 0
    },
    animation: {
      mode: "breathe", speed: 0.85, intensity: 0.7, transitionMs: 420, keyframes: []
    },
    scene: {
      showGroundLine: true, groundY: 444, motionLines: "none",
      camera: { x: 195, y: 266, zoom: 0.94 }
    }
  };

  const PRESETS = {
    idle: deepClone(BASE_STATE),
    angry: deepMerge(BASE_STATE, {
      root: { x: 196, y: 345, rotation: 0, scale: 1 },
      torso: { lean: -2, squash: 1, turn: 0.14 },
      head: { tilt: -3, turn: 0.18, pitch: 0 },
      armL: { shoulderAngle: 142, elbowAngle: -98, handPose: "hip", zOrder: "front" },
      armR: { shoulderAngle: -38, elbowAngle: -6, handPose: "fist", zOrder: "back" },
      legL: { hipAngle: 108, kneeAngle: 6, footAngle: 14, fadeBottom: true },
      legR: { hipAngle: 70, kneeAngle: -2, footAngle: -10, fadeBottom: true },
      face: {
        browAnger: 1.0, browHeight: 0, eyeOpenL: 1.05, eyeOpenR: 1.05, eyeSquint: 0.08,
        gazeX: 0.35, gazeY: -0.2, mouthOpen: 0.92, mouthCurve: -0.68, mouthWidth: 1.0,
        tongueOut: 0.85, noseBlush: 1.0, eyeBags: 1.0, sweatDrops: 1.0
      },
      animation: { mode: "none", speed: 1.0, intensity: 1.0, transitionMs: 420 },
      scene: { showGroundLine: true, groundY: 397, motionLines: "rightSwoosh", camera: { x: 195, y: 250, zoom: 1.0 } }
    }),
    laughing: deepMerge(BASE_STATE, {
      torso: { lean: -6, squash: 1.02, turn: 0 },
      head: { tilt: -10, turn: 0 },
      armL: { shoulderAngle: 128, elbowAngle: -88, handPose: "hip", zOrder: "front" },
      armR: { shoulderAngle: 25, elbowAngle: -115, handPose: "open", zOrder: "front" },
      legL: { hipAngle: 100, kneeAngle: 4, fadeBottom: false },
      legR: { hipAngle: 80, kneeAngle: -4, fadeBottom: false },
      face: {
        browAnger: -0.25, browHeight: 0.55, eyeOpenL: 0.4, eyeOpenR: 0.4, eyeSquint: 0.9,
        gazeX: 0, gazeY: -0.1, mouthOpen: 0.95, mouthCurve: 1.0, mouthWidth: 1.15,
        tongueOut: 0.7, noseBlush: 1.0, eyeBags: 0.35, sweatDrops: 0.25
      },
      cloth: { beretLift: 0.12, beretTilt: -6, hairWildness: 1.08 },
      animation: { mode: "laugh", speed: 1.2, intensity: 1.0, transitionMs: 400 },
      scene: { motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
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
      root: { x: 195, y: 358, rotation: 0, scale: 0.92 },
      torso: { lean: -2, squash: 0.99, turn: 0.16 },
      head: { tilt: 2, turn: 0.14, pitch: -0.04 },
      armL: { shoulderAngle: 104, elbowAngle: -26, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: 76, elbowAngle: 26, handPose: "relaxed", zOrder: "front" },
      legL: { mode: "fk", seatedFront: true, hipAngle: 112, kneeAngle: -22, flipKnee: false, footAngle: 0, fadeBottom: false },
      legR: { mode: "fk", seatedFront: true, hipAngle: 68, kneeAngle: 22, flipKnee: false, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.1, browHeight: 0.15, eyeOpenL: 0.96, eyeOpenR: 0.96, eyeSquint: 0.08,
        gazeX: 0.12, gazeY: 0.05, mouthOpen: 0.03, mouthCurve: 0.45, tongueOut: 0,
        noseBlush: 0.32, eyeBags: 0.4, sweatDrops: 0
      },
      cloth: { apronBillow: 0.2, apronLift: 0.35 },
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
    sleeping: deepMerge(BASE_STATE, {
      root: { x: 222, y: 392, rotation: -86, scale: 0.86 },
      torso: { lean: 2, squash: 0.98, turn: 0.2 },
      head: { tilt: 10, turn: 0.22, pitch: -0.1 },
      armL: { shoulderAngle: 78, elbowAngle: -62, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: -145, elbowAngle: 92, handPose: "relaxed", zOrder: "back" },
      legL: { hipAngle: 64, kneeAngle: 62, footAngle: 12, fadeBottom: false },
      legR: { hipAngle: 74, kneeAngle: 54, footAngle: 8, fadeBottom: false },
      face: {
        browAnger: 0.1, browHeight: -0.2, eyeOpenL: 0.06, eyeOpenR: 0.06, eyeSquint: 0,
        mouthOpen: 0.06, mouthCurve: -0.15, tongueOut: 0, noseBlush: 0.45, eyeBags: 0.9, sweatDrops: 0
      },
      animation: { mode: "breathe", speed: 0.65, intensity: 0.9, transitionMs: 500 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 300, zoom: 0.86 } }
    }),
    waving: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: -2, squash: 1.01, turn: 0 },
      head: { tilt: -4, turn: 0, pitch: 0.04 },
      armL: { shoulderAngle: 122, elbowAngle: -78, handPose: "hip", zOrder: "front" },
      armR: { shoulderAngle: -18, elbowAngle: -58, handPose: "open", zOrder: "front" },
      legL: { hipAngle: 96, kneeAngle: 2, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 84, kneeAngle: -2, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.25, browHeight: 0.35, eyeOpenL: 1.05, eyeOpenR: 1.05, eyeSquint: 0.22,
        gazeX: 0, gazeY: -0.05, mouthOpen: 0.42, mouthCurve: 0.85, tongueOut: 0.3,
        noseBlush: 0.45, eyeBags: 0.35, sweatDrops: 0
      },
      animation: { mode: "wave", speed: 1.0, intensity: 1.0, transitionMs: 420 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    triumph: deepMerge(BASE_STATE, {
      root: { x: 195, y: 310, rotation: 0, scale: 0.95 },
      torso: { lean: -4, squash: 1.04, turn: 0.04 },
      head: { tilt: -6, turn: 0, pitch: 0.18 },
      armL: { shoulderAngle: -134, elbowAngle: -14, handPose: "open", zOrder: "back" },
      armR: { shoulderAngle: -46, elbowAngle: 14, handPose: "open", zOrder: "back" },
      legL: { hipAngle: 98, kneeAngle: 2, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 82, kneeAngle: -2, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.35, browHeight: 0.55, eyeOpenL: 1.05, eyeOpenR: 1.05, eyeSquint: 0.55,
        gazeX: 0, gazeY: -0.2, mouthOpen: 0.72, mouthCurve: 1.0, tongueOut: 0.3,
        noseBlush: 0.7, eyeBags: 0.2, sweatDrops: 0
      },
      animation: { mode: "breathe", speed: 1.2, intensity: 1.1, transitionMs: 380 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 264, zoom: 0.92 } }
    }),
    anxious: deepMerge(BASE_STATE, {
      root: { x: 195, y: 316, rotation: 0, scale: 0.93 },
      torso: { lean: 6, squash: 0.95, turn: 0 },
      head: { tilt: 4, turn: 0, pitch: -0.14 },
      armL: { shoulderAngle: 118, elbowAngle: -124, handPose: "fist", zOrder: "front" },
      armR: { shoulderAngle: 62, elbowAngle: 124, handPose: "fist", zOrder: "front" },
      legL: { hipAngle: 95, kneeAngle: 8, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 85, kneeAngle: -8, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: -0.5, browHeight: 0.75, eyeOpenL: 1.2, eyeOpenR: 1.2, eyeSquint: 0,
        gazeX: 0, gazeY: 0.1, mouthOpen: 0.35, mouthCurve: -0.85, mouthWidth: 0.85,
        tongueOut: 0, noseBlush: 0.4, eyeBags: 1.0, sweatDrops: 1.0
      },
      animation: { mode: "rageShake", speed: 1.35, intensity: 0.35, transitionMs: 300 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    pointing: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 4, squash: 1.0, turn: 0.38 },
      head: { tilt: -2, turn: 0.44, pitch: 0.04 },
      armL: { shoulderAngle: 126, elbowAngle: -84, handPose: "hip", zOrder: "front" },
      armR: { shoulderAngle: -8, elbowAngle: -10, handPose: "point", zOrder: "front" },
      legL: { hipAngle: 99, kneeAngle: 3, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 81, kneeAngle: -3, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: 0.25, browHeight: 0.15, eyeOpenL: 1.0, eyeOpenR: 1.0, eyeSquint: 0.1,
        gazeX: 0.65, gazeY: 0, mouthOpen: 0.38, mouthCurve: 0.2, tongueOut: 0,
        noseBlush: 0.3, eyeBags: 0.4, sweatDrops: 0
      },
      animation: { mode: "breathe", speed: 0.95, intensity: 0.75, transitionMs: 360 },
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
      root: { x: 195, y: 312, rotation: 0, scale: 0.95 },
      torso: { lean: -8, squash: 1.07, turn: 0 },
      head: { tilt: -4, turn: 0 },
      armL: { shoulderAngle: -160, elbowAngle: 55, handPose: "open", zOrder: "front" },
      armR: { shoulderAngle: -20, elbowAngle: -55, handPose: "open", zOrder: "front" },
      legL: { hipAngle: 102, kneeAngle: 6, fadeBottom: false },
      legR: { hipAngle: 78, kneeAngle: -6, fadeBottom: false },
      face: {
        browAnger: -0.45, browHeight: 1.0, eyeOpenL: 1.3, eyeOpenR: 1.3, eyeSquint: 0,
        gazeX: 0, gazeY: 0, mouthOpen: 1.0, mouthCurve: -0.25, mouthWidth: 0.85,
        tongueOut: 0.4, noseBlush: 0.6, eyeBags: 0.6, sweatDrops: 1.0
      },
      cloth: { beretLift: 0.85, beretTilt: -10, hairWildness: 1.45, apronLift: 0.25 },
      animation: { mode: "rageShake", speed: 1.2, intensity: 0.4, transitionMs: 260 },
      scene: { motionLines: "actionBurst", camera: { x: 195, y: 262, zoom: 0.94 } }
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
    }),
    backView: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 0, squash: 1, turn: 2.0 },
      head: { tilt: 0, turn: 2.0, pitch: 0 },
      armL: { shoulderAngle: 98, elbowAngle: -6, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: 82, elbowAngle: 6, handPose: "relaxed", zOrder: "front" },
      legL: { hipAngle: 94, kneeAngle: 1, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 86, kneeAngle: -1, footAngle: 0, fadeBottom: false },
      face: { sweatDrops: 0 },
      animation: { mode: "breathe", speed: 0.85, intensity: 0.7, transitionMs: 460 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    overShoulder: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 2, squash: 1, turn: 1.38 },
      head: { tilt: -4, turn: 0.62, pitch: 0.04 },
      armL: { shoulderAngle: 106, elbowAngle: -16, handPose: "relaxed", zOrder: "front" },
      armR: { shoulderAngle: 74, elbowAngle: 14, handPose: "relaxed", zOrder: "back" },
      legL: { hipAngle: 95, kneeAngle: 2, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 85, kneeAngle: -2, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: 0.05, browHeight: 0.1, eyeOpenL: 0.96, eyeOpenR: 0.96, eyeSquint: 0.1,
        gazeX: -0.35, gazeY: 0, mouthOpen: 0.02, mouthCurve: 0.25, tongueOut: 0,
        noseBlush: 0.28, eyeBags: 0.4, sweatDrops: 0
      },
      animation: { mode: "breathe", speed: 0.85, intensity: 0.7, transitionMs: 460 },
      scene: { showGroundLine: true, groundY: 444, motionLines: "none", camera: { x: 195, y: 266, zoom: 0.94 } }
    }),
    hugging: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 6, squash: 0.98, turn: 0.78 },
      head: { tilt: 8, turn: 0.8, pitch: 0 },
      armL: { shoulderAngle: 42, elbowAngle: -48, handPose: "open", zOrder: "front" },
      armR: { shoulderAngle: 52, elbowAngle: -42, handPose: "open", zOrder: "back" },
      face: {
        browAnger: -0.2, browHeight: 0.15, eyeOpenL: 0.14, eyeOpenR: 0.14, eyeSquint: 0.4,
        mouthOpen: 0.03, mouthCurve: 0.85, noseBlush: 0.55, sweatDrops: 0
      },
      animation: { mode: "breathe", speed: 0.7, intensity: 0.8, transitionMs: 420 }
    }),
    debating: deepMerge(BASE_STATE, {
      root: { x: 195, y: 312, rotation: 0, scale: 0.94 },
      torso: { lean: 6, squash: 1.0, turn: 0.58 },
      head: { tilt: -3, turn: 0.62, pitch: 0.04 },
      armL: { shoulderAngle: 118, elbowAngle: -75, handPose: "hip", zOrder: "back" },
      armR: { shoulderAngle: 18, elbowAngle: -45, handPose: "point", zOrder: "front" },
      face: {
        browAnger: 0.35, browHeight: 0.15, eyeOpenL: 1.0, eyeOpenR: 1.0, eyeSquint: 0.1,
        gazeX: 0.45, mouthOpen: 0.45, mouthCurve: 0.1, sweatDrops: 0
      },
      animation: { mode: "wave", speed: 0.85, intensity: 0.65, transitionMs: 360 }
    }),
    boxing: deepMerge(BASE_STATE, {
      root: { x: 195, y: 314, rotation: 0, scale: 0.94 },
      torso: { lean: 8, squash: 0.97, turn: 0.68 },
      head: { tilt: 6, turn: 0.72, pitch: -0.06 },
      armL: { shoulderAngle: 28, elbowAngle: -115, handPose: "fist", zOrder: "front" },
      armR: { shoulderAngle: 44, elbowAngle: -124, handPose: "fist", zOrder: "back" },
      legL: { hipAngle: 102, kneeAngle: 6, footAngle: 0, fadeBottom: false },
      legR: { hipAngle: 76, kneeAngle: -4, footAngle: 0, fadeBottom: false },
      face: {
        browAnger: 0.9, browHeight: -0.1, eyeOpenL: 0.95, eyeOpenR: 0.95, eyeSquint: 0.25,
        gazeX: 0.55, mouthOpen: 0.15, mouthCurve: -0.45, sweatDrops: 0.2
      },
      animation: { mode: "breathe", speed: 1.35, intensity: 0.9, transitionMs: 280 }
    })
  };

  function resolveBlueprint(state) {
    const id = state.character && CHARACTERS[state.character] ? state.character : "artist";
    const baseChar = CHARACTERS[id];
    const merged = state.characterOverrides && Object.keys(state.characterOverrides).length > 0
      ? deepMerge(baseChar, state.characterOverrides)
      : deepClone(baseChar);
    merged.slots = baseChar.slots;

    if (state.silhouette) {
      const sc = state.silhouetteColor || "#181A24";
      const edge = state.silhouetteEdge || "#373B4D";
      merged.palette = {
        skin: sc, skinShadow: sc, ink: edge,
        hair: sc, hairShadow: sc,
        shirt: sc, shirtTorso: sc, collar: sc,
        cuff: sc, pants: sc, boot: sc,
        apron: sc, outfitAccent: sc
      };
      merged.style.pencilTexture = false;
    }
    return merged;
  }

  function normalizeTurn(val, yawDeg) {
    let t = typeof yawDeg === "number" ? yawDeg / 90 : (val ?? 0);
    if (t > 2 || t < -2) t = ((((t + 2) % 4) + 4) % 4) - 2;
    return clamp(t, -2, 2);
  }

  function createSpringState() {
    return {
      prevHeadX: 192, prevHeadY: 160, prevRootX: 196,
      hairLagX: 0, hairLagY: 0, hairVelX: 0, hairVelY: 0,
      beretLagY: 0, beretVelY: 0,
      apronSway: 0, apronVel: 0,
      armLagLX: 0, armLagLY: 0, armVelLX: 0, armVelLY: 0, prevWristLX: null, prevWristLY: null,
      armLagRX: 0, armLagRY: 0, armVelRX: 0, armVelRY: 0, prevWristRX: null, prevWristRY: null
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
      const baseTurn = normalizeTurn(s.torso.turn ?? 0, s.torso.yaw);
      const absBT = Math.abs(baseTurn);
      const backWalkBlend = clamp((absBT - 1.35) / 0.5, 0, 1);
      const strideScale = absBT > 1 ? lerp(1, 0.12, clamp(absBT - 1, 0, 1)) : 1;
      const strideX = Math.min(44 * amp, legReach * 0.36) * strideScale;
      const lift = Math.min(25 * amp, legReach * 0.21) * lerp(1, 0.45, backWalkBlend);
      const drop = (1 - Math.cos(w * 2)) * (backWalkBlend > 0.45 ? 1.1 : 2.8) * amp;

      const hipOffsetY = 18 * sc;
      const lockGround = !anim.useRootY && (ctx.scene?.showGroundLine || s.scene?.showGroundLine);
      const floorAnkleY = lockGround
        ? ((ctx.scene?.groundY ?? s.scene?.groundY ?? 444) - 19.5 * sc)
        : (base.root.y + hipOffsetY + legReach * baseExt);
      s.root.y = (anim.useRootY ? base.root.y : (floorAnkleY - hipOffsetY - legReach * baseExt)) + drop;

      s.torso.lean += Math.sin(w * 2) * 1.2 * amp;
      s.torso.turn = normalizeTurn(baseTurn + Math.sin(w) * (0.06 * (1 - backWalkBlend * 0.65)) * amp);
      s.head.tilt += Math.sin(w * 2 - 0.6) * 1.5 * amp;

      const lSin = Math.sin(w), lCos = Math.cos(w);
      const rSin = Math.sin(w + Math.PI), rCos = Math.cos(w + Math.PI);
      const dirSign = baseTurn >= 0 ? 1 : -1;
      const frontEquiv = absBT > 1 ? (baseTurn >= 0 ? 2 - baseTurn : -2 - baseTurn) : baseTurn;
      const strideCenter = s.root.x + frontEquiv * 10 * sc;

      if (backWalkBlend > 0.45) {
        const lLift = Math.pow(Math.max(0, lSin), 1.15);
        const rLift = Math.pow(Math.max(0, rSin), 1.15);
        s.root.rotation += Math.cos(w) * 1.4 * amp;

        s.legL.mode = "fk";
        s.legL.hipAngle = 92;
        s.legL.kneeAngle = 0;
        s.legL.thighLen = char.proportions.thighLen * (1 - lLift * 0.22 * amp);
        s.legL.shinLen = char.proportions.shinLen * (1 - lLift * 0.16 * amp);
        s.legL.footAngle = lLift * 6;

        s.legR.mode = "fk";
        s.legR.hipAngle = 88;
        s.legR.kneeAngle = 0;
        s.legR.thighLen = char.proportions.thighLen * (1 - rLift * 0.22 * amp);
        s.legR.shinLen = char.proportions.shinLen * (1 - rLift * 0.16 * amp);
        s.legR.footAngle = -rLift * 6;
      } else {
        const calcWalkLeg = (sinV, cosV, xBias) => {
          const heelStrike = Math.max(0, (sinV - 0.50) / 0.50);
          const toeOff = Math.max(0, (-sinV - 0.50) / 0.50);
          const pitchClearance = (heelStrike * 3.2 * sc + toeOff * 6.5 * sc) * lerp(1, 0.4, backWalkBlend);
          const swingLift = cosV > 0 ? Math.pow(cosV, 1.35) * lift : 0;
          const footAngle = cosV > 0
            ? (-sinV * 12 + cosV * 4) * dirSign * (1 - backWalkBlend * 0.85)
            : (-heelStrike * 13 + toeOff * 16) * dirSign * (1 - backWalkBlend * 0.85);
          return { x: strideCenter + xBias + sinV * strideX * dirSign, y: floorAnkleY - (swingLift + pitchClearance), footAngle };
        };

        const footSideBias = Math.cos(baseTurn * 90 * DEG) * lerp(5, 13, backWalkBlend) * sc;
        const legLKin = calcWalkLeg(lSin, lCos, -footSideBias);
        s.legL.mode = "ik"; s.legL.flipKnee = dirSign < 0;
        s.legL.targetX = legLKin.x; s.legL.targetY = legLKin.y; s.legL.footAngle = legLKin.footAngle;

        const legRKin = calcWalkLeg(rSin, rCos, footSideBias);
        s.legR.mode = "ik"; s.legR.flipKnee = dirSign < 0;
        s.legR.targetX = legRKin.x; s.legR.targetY = legRKin.y; s.legR.footAngle = legRKin.footAngle;
      }

      const armSwingScale = lerp(1, 0.22, backWalkBlend);
      s.armL.mode = "fk";
      s.armL.shoulderAngle = lerp((dirSign > 0 ? 94 : 86), 97, backWalkBlend) - rSin * 32 * armSwingScale * amp * dirSign;
      s.armL.elbowAngle = lerp((-14 - Math.max(0, rSin) * 20) * dirSign, -6 - Math.max(0, rSin) * 14, backWalkBlend);
      s.armL.zOrder = dirSign > 0 ? "front" : "back";

      s.armR.mode = "fk";
      s.armR.shoulderAngle = lerp((dirSign > 0 ? 86 : 94), 83, backWalkBlend) - lSin * 34 * armSwingScale * amp * dirSign;
      s.armR.elbowAngle = lerp((-12 - Math.max(0, lSin) * 18) * dirSign, 6 + Math.max(0, lSin) * 14, backWalkBlend);
      s.armR.zOrder = dirSign > 0 ? "back" : "front";

      s.cloth.apronBillow = -0.1 * dirSign + Math.sin(w * 2) * 0.08 * amp;
    } else if (mode === "run") {
      const w = phase * 8.4;
      const baseExt = 0.96;
      const baseTurn = normalizeTurn(s.torso.turn ?? 0, s.torso.yaw);
      const absBT = Math.abs(baseTurn);
      const strideScale = absBT > 1 ? (1 - clamp(absBT - 1, 0, 1) * 0.68) : 1;
      const strideX = Math.min(58 * amp, legReach * 0.50) * strideScale;
      const lift = Math.min(38 * amp, legReach * 0.34);
      const flight = Math.max(0, -Math.cos(w * 2)) * 16 * amp;
      const drop = Math.max(0, Math.cos(w * 2)) * 4 * amp;

      const hipOffsetY = 18 * sc;
      const floorAnkleY = ctx.scene?.showGroundLine || s.scene?.showGroundLine
        ? ((ctx.scene?.groundY ?? s.scene?.groundY ?? 440) - 19.5 * sc)
        : (s.root.y + hipOffsetY + legReach * baseExt);
      s.root.y = (floorAnkleY - hipOffsetY - legReach * baseExt) + drop - flight;

      s.torso.lean += 2 + Math.sin(w * 2) * 2.5 * amp;
      s.torso.turn = normalizeTurn(baseTurn + Math.sin(w) * 0.07 * amp);
      s.head.tilt += Math.cos(w * 2) * 2.2 * amp;

      const lSin = Math.sin(w), lCos = Math.cos(w);
      const rSin = Math.sin(w + Math.PI), rCos = Math.cos(w + Math.PI);
      const dirSign = baseTurn >= 0 ? 1 : -1;
      const frontEquiv = absBT > 1 ? (baseTurn >= 0 ? 2 - baseTurn : -2 - baseTurn) : baseTurn;
      const strideCenter = s.root.x + frontEquiv * 10 * sc;

      const runSideBias = Math.cos(baseTurn * 90 * DEG) * 5 * sc;
      s.legL.mode = "ik"; s.legL.flipKnee = dirSign < 0;
      s.legL.targetX = strideCenter - runSideBias + lSin * strideX * dirSign;
      s.legL.targetY = floorAnkleY - flight * 0.65 - Math.max(0, lCos) * lift;
      s.legL.footAngle = (-lSin * 22 + Math.max(0, lCos) * 9) * dirSign;

      s.legR.mode = "ik"; s.legR.flipKnee = dirSign < 0;
      s.legR.targetX = strideCenter + runSideBias + rSin * strideX * dirSign;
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
      s.torso.turn = normalizeTurn((s.torso.turn || 0) + lookTurn * 0.35, s.torso.yaw);
      s.head.turn = normalizeTurn((s.head.turn || 0) + lookTurn, s.head.yaw);
      s.head.pitch = clamp((s.head.pitch || 0) + lookPitch, -1, 1);
      s.head.tilt += Math.sin(w * 2.0) * 8 * amp;
      s.torso.lean += Math.sin(w) * 3 * amp;
      s.torso.squash += Math.sin(w * 2) * 0.02 * amp;
      s.face.gazeX = clamp(lookTurn * 0.85, -0.8, 0.8);
      s.face.gazeY = clamp(-lookPitch * 0.65, -0.7, 0.7);
    }
 else if (mode === "handshake") {
      const w = phase * 5.2;
      const pump = Math.sin(w);
      const dirSign = (s.torso?.turn ?? 0.5) >= 0 ? 1 : -1;
      s.torso.lean += Math.sin(w - 0.3) * 1.6 * amp;
      s.torso.squash += Math.sin(w * 2) * 0.014 * amp;
      s.head.tilt += Math.sin(w - 0.45) * 2.4 * amp;
      if (s.armR.mode !== "ik" && !s.armR.grab) {
        s.armR.mode = "fk";
        s.armR.shoulderAngle = (dirSign > 0 ? 58 : 122) - pump * 10 * amp * dirSign;
        s.armR.elbowAngle = (-68 + pump * 13 * amp) * dirSign;
        s.armR.handPose = "shake";
        s.armR.zOrder = "front";
      }
      if (s.armL.mode !== "ik" && !s.armL.grab) {
        s.armL.shoulderAngle += Math.sin(w) * 1.8 * amp;
      }
    } else if (mode === "customKeyframes" && Array.isArray(anim.keyframes) && anim.keyframes.length >= 2) {
      const kfs = [...anim.keyframes].sort((a, b) => a.time - b.time);
      const totalDur = kfs[kfs.length - 1].time || 1;
      const localT = (phase % totalDur + totalDur) % totalDur;
      let k0 = kfs[0], k1 = kfs[kfs.length - 1];
      for (let i = 0; i < kfs.length - 1; i++) {
        if (localT >= kfs[i].time && localT <= kfs[i + 1].time) { k0 = kfs[i]; k1 = kfs[i + 1]; break; }
      }
      const segDur = (k1.time - k0.time) || 1;
      const segT = smoothstep(clamp((localT - k0.time) / segDur, 0, 1));
      return lerpState(deepMerge(s, k0.state || {}), deepMerge(s, k1.state || {}), segT);
    }

    if (aliveEnabled && !s.silhouette) {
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

    const tTurn = normalizeTurn(state.torso.turn ?? 0, state.torso.yaw);
    const absT = Math.abs(tTurn);
    const torsoBackBlend = clamp(absT - 1, 0, 1);
    const frontT = absT <= 1 ? tTurn : (tTurn >= 0 ? 1 : -1);
    const absFT = Math.min(absT, 1);
    const hipScaleW = 1 - absFT * 0.78;

    const profShLX = frontT >= 0 ? 2 : -18;
    const profShRX = frontT >= 0 ? 18 : -2;
    const shLX = torsoBackBlend > 0
      ? lerp(profShLX, p.shoulderW + 3, torsoBackBlend)
      : (tTurn >= 0 ? lerp(-p.shoulderW, 2, absFT) : lerp(-p.shoulderW, -18, absFT));
    const shRX = torsoBackBlend > 0
      ? lerp(profShRX, -(p.shoulderW + 3), torsoBackBlend)
      : (tTurn >= 0 ? lerp(p.shoulderW, 18, absFT) : lerp(p.shoulderW, -2, absFT));

    const profHipLX = -p.hipW * 0.22 + frontT * 10;
    const profHipRX = p.hipW * 0.22 + frontT * 10;
    const hipLX = torsoBackBlend > 0
      ? lerp(profHipLX, p.hipW, torsoBackBlend)
      : (-p.hipW * hipScaleW + tTurn * 10);
    const hipRX = torsoBackBlend > 0
      ? lerp(profHipRX, -p.hipW, torsoBackBlend)
      : (p.hipW * hipScaleW + tTurn * 10);

    const shoulderLLocal = vecAdd(chestLocal, rotatePt({ x: shLX, y: 4 }, torsoAngle));
    const shoulderRLocal = vecAdd(chestLocal, rotatePt({ x: shRX, y: 2 }, torsoAngle));
    const hipLLocal = rotatePt({ x: hipLX, y: 18 }, torsoAngle * 0.35);
    const hipRLocal = rotatePt({ x: hipRX, y: 18 }, torsoAngle * 0.35);

    const shoulderL = toWorld(shoulderLLocal);
    const shoulderR = toWorld(shoulderRLocal);
    const hipL = toWorld(hipLLocal);
    const hipR = toWorld(hipRLocal);

    const backMirror = clamp((absT - 1.15) / 0.35, 0, 1);
    const legMirror = clamp((absT - 1.0) / 0.40, 0, 1);
    const solveArm = (shoulder, armCfg, L1Base, L2Base) => {
      const L1 = (armCfg.upperLen ?? L1Base) * scale;
      const L2 = (armCfg.foreLen ?? L2Base) * scale;
      if (armCfg.mode === "ik") {
        let target = { x: armCfg.targetX, y: armCfg.targetY };
        const pickFlip = (tgt) => {
          if (armCfg.flipElbow !== undefined && armCfg.flipElbow !== "auto") return Boolean(armCfg.flipElbow);
          const dx = tgt.x - shoulder.x, dy = tgt.y - shoulder.y;
          const dist = clamp(Math.hypot(dx, dy), Math.abs(L1 - L2) + 4, (L1 + L2) * 0.996);
          const baseA = Math.atan2(dy, dx);
          const angA = Math.acos(clamp((L1 * L1 + dist * dist - L2 * L2) / (2 * L1 * dist), -1, 1));
          return Math.sin(baseA + angA) > Math.sin(baseA - angA);
        };
        if (armCfg.ikAnchor === "palm") {
          const ikPre = solveTwoBoneIK(shoulder, target, L1, L2, pickFlip(target));
          const dx = target.x - ikPre.joint.x;
          const dy = target.y - ikPre.joint.y;
          const len = Math.hypot(dx, dy) || 1;
          const palmOff = ((armCfg.handPose === "fist" ? 21 : (armCfg.handPose === "shake" ? 19 : 18)) + 2) * scale;
          target = { x: target.x - (dx / len) * palmOff, y: target.y - (dy / len) * palmOff };
        }
        const ik = solveTwoBoneIK(shoulder, target, L1, L2, pickFlip(target));
        return { shoulder, elbow: ik.joint, wrist: ik.end, foreAngle: ik.angle2 };
      }
      const effSh = backMirror > 0 ? lerp(armCfg.shoulderAngle, 180 - armCfg.shoulderAngle, backMirror) : armCfg.shoulderAngle;
      const effElb = backMirror > 0 ? lerp(armCfg.elbowAngle, -armCfg.elbowAngle, backMirror) : armCfg.elbowAngle;
      const a1 = (effSh + rootRot + torsoAngle * 0.6) * DEG;
      const elbow = { x: shoulder.x + Math.cos(a1) * L1, y: shoulder.y + Math.sin(a1) * L1 };
      const a2 = (effSh + effElb + rootRot + torsoAngle * 0.6) * DEG;
      const wrist = { x: elbow.x + Math.cos(a2) * L2, y: elbow.y + Math.sin(a2) * L2 };
      return { shoulder, elbow, wrist, foreAngle: a2 / DEG };
    };

    const solveLeg = (hip, legCfg) => {
      let L1 = (legCfg.thighLen ?? p.thighLen) * scale;
      let L2 = (legCfg.shinLen ?? p.shinLen) * scale;
      if (legCfg.seatedFront && absT < 0.55 && Math.abs(legCfg.hipAngle) >= 55) {
        L1 *= 0.38;
        L2 *= 0.68;
      }
      if (legCfg.mode === "ik") {
        const ik = solveTwoBoneIK(hip, { x: legCfg.targetX, y: legCfg.targetY }, L1, L2, legCfg.flipKnee);
        return { hip, knee: ik.joint, ankle: ik.end, shinAngle: ik.angle2, footAngle: rootRot + legCfg.footAngle };
      }
      const effHip = legMirror > 0 ? lerp(legCfg.hipAngle, 180 - legCfg.hipAngle, legMirror) : legCfg.hipAngle;
      const effKnee = legMirror > 0 ? lerp(legCfg.kneeAngle, -legCfg.kneeAngle, legMirror) : legCfg.kneeAngle;
      const a1 = (effHip + rootRot) * DEG;
      const knee = { x: hip.x + Math.cos(a1) * L1, y: hip.y + Math.sin(a1) * L1 };
      const a2 = (effHip + effKnee + rootRot) * DEG;
      const ankle = { x: knee.x + Math.cos(a2) * L2, y: knee.y + Math.sin(a2) * L2 };
      return { hip, knee, ankle, shinAngle: a2 / DEG, footAngle: rootRot + legCfg.footAngle };
    };

    const armLSolved = solveArm(shoulderL, state.armL, p.upperArmL, p.foreArmL);
    const armRSolved = solveArm(shoulderR, state.armR, p.upperArmR, p.foreArmR);

    const applyArmSpring = (armSolved, armCfg, prefix) => {
      if (!physicsEnabled || !(dt > 0 && dt < 0.1)) {
        spring[`armLag${prefix}X`] = spring[`armLag${prefix}Y`] = 0;
        spring[`prevWrist${prefix}X`] = armSolved.wrist.x;
        spring[`prevWrist${prefix}Y`] = armSolved.wrist.y;
        return;
      }
      const px = spring[`prevWrist${prefix}X`];
      const py = spring[`prevWrist${prefix}Y`];
      if (px !== null && py !== null) {
        const vx = clamp((armSolved.wrist.x - px) / dt, -900, 900);
        const vy = clamp((armSolved.wrist.y - py) / dt, -900, 900);
        const tgtX = clamp(-vx * 0.022, -11, 11);
        const tgtY = clamp(-vy * 0.022, -11, 11);
        spring[`armVel${prefix}X`] += ((tgtX - spring[`armLag${prefix}X`]) * 145 - spring[`armVel${prefix}X`] * 16) * dt;
        spring[`armVel${prefix}Y`] += ((tgtY - spring[`armLag${prefix}Y`]) * 145 - spring[`armVel${prefix}Y`] * 16) * dt;
        spring[`armLag${prefix}X`] += spring[`armVel${prefix}X`] * dt;
        spring[`armLag${prefix}Y`] += spring[`armVel${prefix}Y`] * dt;
      }
      spring[`prevWrist${prefix}X`] = armSolved.wrist.x;
      spring[`prevWrist${prefix}Y`] = armSolved.wrist.y;
      const lx = spring[`armLag${prefix}X`] || 0;
      const ly = spring[`armLag${prefix}Y`] || 0;
      armSolved.elbow.x += lx * 0.35;
      armSolved.elbow.y += ly * 0.35;
      if (armCfg.mode !== "ik") {
        armSolved.wrist.x += lx * 0.85;
        armSolved.wrist.y += ly * 0.85;
      }
    };

    applyArmSpring(armLSolved, state.armL, "L");
    applyArmSpring(armRSolved, state.armR, "R");

    const makeHandAnchor = (armSolved, side, armCfg) => {
      const rad = armSolved.foreAngle * DEG;
      const cos = Math.cos(rad), sin = Math.sin(rad);
      const pose = armCfg.handPose || "relaxed";
      const flipY = (pose === "shake" || armCfg.uprightHand) ? (cos < 0 ? -1 : 1) : (side === "L" ? -1 : 1);
      const ax = armSolved.wrist.x + cos * 2 * scale;
      const ay = armSolved.wrist.y + sin * 2 * scale;
      const lx = pose === "fist" ? 21 : (pose === "shake" ? 14 : 18);
      const ly = 1 * flipY;
      return {
        x: ax + (lx * cos - ly * sin) * scale,
        y: ay + (lx * sin + ly * cos) * scale,
        angle: armSolved.foreAngle,
        scale,
        side,
        handPose: pose,
        zOrder: armCfg.zOrder || "front"
      };
    };

    return {
      scale, rootPos, rootRot, torsoAngle,
      tTurn, torsoBackBlend,
      headWorldAngle: rootRot + torsoAngle + state.head.tilt,
      pelvisPos, chestPos, headPivot, headCenter,
      shoulderL, shoulderR, hipL, hipR,
      fadeBottom: Boolean(state.legL?.fadeBottom),
      spring,
      armL: armLSolved,
      armR: armRSolved,
      legL: solveLeg(hipL, state.legL),
      legR: solveLeg(hipR, state.legR),
      anchors: {
        handL: makeHandAnchor(armLSolved, "L", state.armL),
        handR: makeHandAnchor(armRSolved, "R", state.armR),
        chest: { x: chestPos.x, y: chestPos.y, angle: rootRot + torsoAngle, scale }
      }
    };
  }

  // =========================================================================
  // 5. HAND PROPS & COMPONENT RENDERERS
  // =========================================================================
  function renderHandProp(propType, ink) {
    if (propType === "magnifying_glass") {
      return `
        <g transform="translate(26, -6) rotate(-25)">
          <line x1="0" y1="6" x2="0" y2="-22" stroke="#5A422E" stroke-width="4.5" stroke-linecap="round" />
          <circle cx="0" cy="-35" r="15" fill="#CFE9F2" fill-opacity="0.55" stroke="${ink}" stroke-width="3.2" />
          <path d="M -8 -41 Q -3 -45 4 -42" fill="none" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" />
        </g>
      `;
    }
    if (propType === "book") {
      return `
        <g transform="translate(18, 2) rotate(-14)">
          <rect x="-12" y="-18" width="24" height="32" rx="2" fill="#8C3E3E" stroke="${ink}" stroke-width="2.4" />
          <line x1="-7" y1="-18" x2="-7" y2="14" stroke="#E8DEC8" stroke-width="3" />
          <rect x="-2" y="-11" width="10" height="5" rx="1" fill="#F2D06B" />
        </g>
      `;
    }
    if (propType === "pointer") {
      return `
        <g transform="translate(26, -2) rotate(-32)">
          <line x1="0" y1="10" x2="0" y2="-56" stroke="#6B4C32" stroke-width="4" stroke-linecap="round" />
          <circle cx="0" cy="-58" r="4" fill="#F2C14E" stroke="${ink}" stroke-width="1.8" />
        </g>
      `;
    }
    if (propType === "coffee") {
      return `
        <g transform="translate(18, 0)">
          <rect x="-9" y="-14" width="18" height="20" rx="3" fill="#FCF7EE" stroke="${ink}" stroke-width="2.4" />
          <rect x="-9" y="-6" width="18" height="7" fill="#9E6E46" />
          <path d="M 9 -10 C 15 -10, 15 0, 9 0" fill="none" stroke="${ink}" stroke-width="2.4" />
        </g>
      `;
    }
    if (propType === "phone") {
      return `
        <g transform="translate(18, -4) rotate(12)">
          <rect x="-8" y="-15" width="16" height="28" rx="3" fill="#2A2E36" stroke="${ink}" stroke-width="2.2" />
          <rect x="-6" y="-11" width="12" height="19" rx="1.5" fill="#8AD4EB" />
        </g>
      `;
    }
    return "";
  }

  function renderHand(wrist, foreAngle, side, handPose, scale, char, slotPropSvg, uprightHand = false, isBackHand = false) {
    const cosA = Math.cos(foreAngle * DEG);
    const flipY = (handPose === "shake" || uprightHand) ? (cosA < 0 ? -1 : 1) : (side === "L" ? -1 : 1);
    const pal = char.palette;
    const inkW = char.style.inkWidth;
    const anchorX = wrist.x + cosA * 2 * scale;
    const anchorY = wrist.y + Math.sin(foreAngle * DEG) * 2 * scale;
    let paths = "";

    if (isBackHand && (handPose === "relaxed" || handPose === "fist")) {
      paths = handPose === "fist" ? `
        <path d="M -5 -7 L 10 -8 C 20 -9, 28 -4, 29 4 C 29 12, 21 17, 11 16 L -5 10 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 16 -4 C 19 -1, 19 4, 17 8 M 10 10 Q 16 12 22 9" fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.65)}" stroke-linecap="round" opacity="0.55" />
      ` : `
        <path d="M -5 -7 C 6 -10, 18 -8, 25 -1 C 28 4, 27 11, 21 14 C 15 17, 7 15, 2 11 C -2 10, -4 9, -5 8 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" stroke-linecap="round" />
        <path d="M 16 1 C 19 3, 20 6, 17 9" fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.65)}" stroke-linecap="round" opacity="0.55" />
      `;
    } else if (handPose === "fist") {
      paths = `
        <path d="M -5 -8 L 10 -9 C 18 -13, 28 -11, 31 -3 C 34 3, 33 11, 27 15 C 21 19, 12 17, 6 11 L -5 10 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 7 -5 C 14 -8, 22 -6, 23 -1 C 21 3, 14 3, 9 1"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M 16 5 L 25 4 M 15 10 L 23 9" fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.68)}" stroke-linecap="round" opacity="0.65" />
      `;
    } else if (handPose === "hip") {
      paths = `
        <path d="M -5 -9 C 7 -12, 18 -9, 23 -2 C 27 4, 24 14, 15 17 C 7 19, -1 16, -5 10 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 5 -10 C 10 -15, 16 -14, 18 -8 C 14 -5, 9 -5, 6 -7"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linecap="round" stroke-linejoin="round" />
      `;
    } else if (handPose === "open") {
      paths = `
        <path d="M -5 -7 C 4 -12, 14 -12, 20 -9 L 36 -16 C 40 -17, 42 -13, 38 -10 L 26 -3 L 43 -4 C 47 -4, 48 1, 43 2 L 26 4 L 41 9 C 45 11, 44 15, 39 14 L 24 10 L 34 17 C 37 20, 34 23, 29 21 L 16 13 C 9 16, 2 14, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" stroke-linecap="round" />
        <path d="M 4 -9 C 7 -17, 13 -22, 18 -20 C 21 -18, 17 -12, 13 -8"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.88)}" stroke-linecap="round" stroke-linejoin="round" />
      `;
    } else if (handPose === "point") {
      paths = `
        <path d="M -5 -8 C 8 -13, 18 -11, 24 -7 L 50 -9 C 55 -9, 55 -2, 50 -1 L 25 2 C 28 8, 25 16, 17 17 C 9 19, 1 15, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
      `;
    } else if (handPose === "shake") {
      paths = `
        <path d="M -5 -7 L 10 -8 C 18 -9, 27 -5, 30 2 C 31 8, 25 14, 15 14 C 8 14, 3 11, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M 6 -7 C 11 -13, 18 -13, 20 -8 C 18 -5, 13 -5, 9 -6"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linecap="round" stroke-linejoin="round" />
      `;
    } else {
      paths = `
        <path d="M -5 -8 C 8 -12, 20 -10, 28 -3 C 33 2, 31 11, 24 14 C 20 16, 15 15, 11 12 C 13 16, 10 21, 5 19 C 0 17, -3 12, -5 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" stroke-linecap="round" />
      `;
    }

    return `
      <g transform="translate(${f(anchorX)}, ${f(anchorY)}) rotate(${f(foreAngle)}) scale(${f(scale)}, ${f(scale * flipY)})">
        ${slotPropSvg || ""}
        ${paths}
      </g>
    `;
  }

  function renderArm(armSolved, armCfg, side, scale, char, animMode, isSilhouette, handSide = side, isFrontLayer = true, isBackHand = false, chestX = null) {
    const { shoulder, elbow, wrist, foreAngle } = armSolved;
    const rBase = char.proportions.armRadius * scale;
    const pal = char.palette;
    const inkW = char.style.inkWidth;

    const limbSvg = renderLimbTwoSegment(
      shoulder, elbow, wrist,
      rBase * 1.05, rBase, rBase * 0.72,
      pal.shirt, pal.ink, inkW, char.style.pencilTexture, null
    );

    let propSvg = "";
    if (!isSilhouette) {
      if (armCfg.prop && armCfg.prop !== "none") {
        propSvg = renderHandProp(armCfg.prop, pal.ink);
      } else if (side === "R" && char.slots?.handR) {
        propSvg = char.slots.handR(armCfg.handPose, animMode);
      }
    }

    const handSvg = renderHand(wrist, foreAngle, handSide, armCfg.handPose, scale, char, propSvg, Boolean(armCfg.uprightHand || armCfg.ikAnchor === "palm"), isBackHand);
    const isCoat = char.style.outfitStyle === "trenchcoat" || char.style.outfitStyle === "labcoat";
    const blendFill = isCoat ? pal.apron : pal.shirt;
    const inwardSign = chestX !== null ? (shoulder.x <= chestX ? 1 : -1) : (side === "L" ? 1 : -1);
    const shoulderBlendSvg = isFrontLayer
      ? `<circle cx="${f(shoulder.x + inwardSign * 3.8 * scale)}" cy="${f(shoulder.y + 1.8 * scale)}" r="${f(rBase * 0.88)}" fill="${blendFill}" />`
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

  function renderLeg(legSolved, legCfg, scale, char, bootDir, fadeMaskId, isRearBoot = false, isFrontBoot = false) {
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

    const bootSvg = !legCfg.fadeBottom ? (isRearBoot ? `
      <g transform="translate(${f(ankle.x)}, ${f(ankle.y)}) rotate(${f(footAngle)}) scale(${f(scale)}, ${f(scale)})" filter="url(#inkBleed)">
        <path d="M -13 -6 L 13 -6 C 17 2, 18 12, 15 19 L -15 19 C -18 12, -17 2, -13 -6 Z"
              fill="${pal.boot}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M -15 14 L 15 14" stroke="#857E75" stroke-width="2.2" stroke-linecap="round" opacity="0.7" />
        <line x1="0" y1="-5" x2="0" y2="13" stroke="${pal.ink}" stroke-width="1.6" opacity="0.45" />
      </g>
    ` : (isFrontBoot ? `
      <g transform="translate(${f(ankle.x)}, ${f(ankle.y)}) rotate(${f(footAngle)}) scale(${f(scale)}, ${f(scale)})" filter="url(#inkBleed)">
        <path d="M -13 -6 L 13 -6 C 17 2, 19 11, 16 19 L -16 19 C -19 11, -17 2, -13 -6 Z"
              fill="${pal.boot}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M -12 8 Q 0 3 12 8" fill="none" stroke="${pal.ink}" stroke-width="1.7" stroke-linecap="round" opacity="0.55" />
        <path d="M -16 15 L 16 15" stroke="#857E75" stroke-width="2.2" stroke-linecap="round" opacity="0.7" />
      </g>
    ` : `
      <g transform="translate(${f(ankle.x)}, ${f(ankle.y)}) rotate(${f(footAngle)}) scale(${f(scale * bootDir)}, ${f(scale)})" filter="url(#inkBleed)">
        <path d="M -12 -6 L 10 -6 C 14 1, 26 5, 31 12 C 33 17, 29 20, 20 20 L -14 19 C -17 14, -16 3, -12 -6 Z"
              fill="${pal.boot}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        <path d="M -14 15 L 29 16" stroke="#857E75" stroke-width="2.1" stroke-linecap="round" opacity="0.68" />
      </g>
    `)) : "";

    return `<g ${maskAttr}>${limbSvg}${bootSvg}</g>`;
  }

  function renderHatAndHair(char, state, spring, turn, pitch, hLagLocalX, hLagLocalY, headBackBlend = 0, turnPx = 0, pitchPx = 0, headClipId = "") {
    const pal = char.palette;
    const st = char.style;
    const inkW = st.inkWidth;
    const cl = state.cloth;
    const wild = cl.hairWildness ?? 1;
    const filterTooth = st.pencilTexture ? `filter="url(#pencilTooth)"` : "";
    const visTurn = headBackBlend > 0 ? (turn >= 0 ? 2 - turn : -2 - turn) : turn;
    const absVT = Math.abs(visTurn);
    const sweepFrac = clamp(headBackBlend / 0.45, 0, 1);
    const isFullBackHead = sweepFrac >= 1;
    const faceFade = headBackBlend <= 0 ? 1 : clamp(1 - headBackBlend / 0.22, 0, 1);
    const hairShiftX = turnPx * 0.85;
    const hairShiftY = pitchPx * 0.42;
    const hairSquishX = 1 - absVT * 0.14;
    const clipAttr = headClipId ? ` clip-path="url(#${headClipId})"` : "";

    let backHairInner = "";
    let bangsSvg = "";
    let backCrownHairSvg = "";

    const buildSweepHair = (isScholar = false) => {
      if (headBackBlend <= 0 || isFullBackHead) return "";
      const dir = turn >= 0 ? 1 : -1;
      const sweepX = dir > 0 ? lerp(-16, 52, sweepFrac) : lerp(16, -52, sweepFrac);
      const topY = isScholar ? -14 : -65;
      const fillBlock = dir > 0
        ? `M -54 ${topY} L ${f(sweepX)} ${topY} C ${f(sweepX - 9)} -12, ${f(sweepX - 8)} 24, ${f(sweepX - 13)} 65 L -54 65 Z`
        : `M 54 ${topY} L ${f(sweepX)} ${topY} C ${f(sweepX + 9)} -12, ${f(sweepX + 8)} 24, ${f(sweepX + 13)} 65 L 54 65 Z`;
      return `
        <g${clipAttr} filter="url(#inkBleed)">
          <path d="${fillBlock}" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.4" stroke-linejoin="round" />
        </g>
      `;
    };

    if (st.hairStyle === "wild") {
      const windSkew = clamp((cl.apronBillow || 0) * 10 + hLagLocalX * 0.55, -14, 14);
      const leftHairSX = (headBackBlend > 0 ? lerp(1, 1.04, headBackBlend) : (visTurn >= 0 ? (1 + absVT * 0.06) : (1 - absVT * 0.56))) * clamp(wild, 0.75, 1.45);
      const rightHairSX = (headBackBlend > 0 ? lerp(1, 1.04, headBackBlend) : (visTurn >= 0 ? (1 - absVT * 0.56) : (1 + absVT * 0.06))) * clamp(wild, 0.75, 1.45);
      const hairSY = clamp(wild, 0.85, 1.15);
      backHairInner = `
        <g transform="translate(${f(-visTurn * 9 + hLagLocalX * 0.7)}, ${f(hLagLocalY * 0.7)}) skewX(${f(windSkew)})">
          <g transform="scale(${f(leftHairSX)}, ${f(hairSY)})">
            <g ${filterTooth}>
              <path d="M -51 -27 C -71 -29, -93 -25, -109 -13 C -96 -16, -80 -14, -70 -8 C -88 -7, -103 -2, -116 7 C -100 5, -85 6, -76 11 C -92 16, -103 24, -110 34 C -95 27, -84 25, -75 27 C -86 34, -95 44, -99 55 C -86 46, -75 41, -67 41 C -72 50, -74 58, -73 65 C -64 57, -57 50, -52 47 C -53 54, -53 59, -50 62 C -43 56, -37 52, -33 49 L -35 -20 Z" fill="${pal.hair}" />
            </g>
            <path d="M -51 -27 C -71 -29, -93 -25, -109 -13 C -96 -16, -80 -14, -70 -8 C -88 -7, -103 -2, -116 7 C -100 5, -85 6, -76 11 C -92 16, -103 24, -110 34 C -95 27, -84 25, -75 27 C -86 34, -95 44, -99 55 C -86 46, -75 41, -67 41 C -72 50, -74 58, -73 65 C -64 57, -57 50, -52 47 C -53 54, -53 59, -50 62 C -43 56, -37 52, -33 49"
                  fill="none" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" stroke-linecap="round" />
          </g>
          <g transform="scale(${f(rightHairSX)}, ${f(hairSY)})">
            <g ${filterTooth}>
              <path d="M 18 -61 C 33 -71, 52 -78, 63 -75 C 53 -69, 44 -62, 40 -55 C 55 -62, 72 -62, 86 -54 C 71 -53, 59 -49, 52 -44 C 68 -43, 81 -37, 88 -27 C 74 -30, 63 -30, 54 -27 C 69 -21, 78 -13, 80 -3 C 67 -9, 56 -11, 48 -10 C 60 -3, 68 6, 67 17 C 56 10, 47 7, 41 8 C 48 16, 50 22, 47 28 C 41 24, 35 21, 30 22 L 14 -51 Z" fill="${pal.hair}" />
            </g>
            <path d="M 18 -61 C 33 -71, 52 -78, 63 -75 C 53 -69, 44 -62, 40 -55 C 55 -62, 72 -62, 86 -54 C 71 -53, 59 -49, 52 -44 C 68 -43, 81 -37, 88 -27 C 74 -30, 63 -30, 54 -27 C 69 -21, 78 -13, 80 -3 C 67 -9, 56 -11, 48 -10 C 60 -3, 68 6, 67 17 C 56 10, 47 7, 41 8 C 48 16, 50 22, 47 28 C 41 24, 35 21, 30 22"
                  fill="none" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linejoin="round" stroke-linecap="round" />
          </g>
        </g>
      `;
      if (isFullBackHead) {
        backCrownHairSvg = `
          <g filter="url(#inkBleed)">
            <path d="M -44 -16 C -48 2, -45 24, -38 40 C -30 55, -16 62, 0 62 C 16 62, 30 55, 38 40 C 45 24, 48 2, 44 -16 C 39 -40, 22 -57, 0 -57 C -22 -57, -39 -40, -44 -16 Z"
                  fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />
            <path d="M -26 42 Q -12 52 0 44 Q 14 52 28 40 M -18 14 Q -4 20 12 12" fill="none" stroke="${pal.hairShadow}" stroke-width="2.1" stroke-linecap="round" opacity="0.6" />
          </g>
        `;
      } else {
        backCrownHairSvg = buildSweepHair(false);
        if (faceFade > 0.03) {
          bangsSvg = `
            <g${clipAttr} opacity="${f(faceFade)}" filter="url(#inkBleed)">
              <g transform="translate(${f(hairShiftX)}, ${f(hairShiftY)}) scale(${f(hairSquishX)}, 1)">
                <path d="M -36 -45 C -26 -37, -14 -39, -8 -45 C -2 -40, 6 -40, 12 -46 C 18 -41, 28 -43, 36 -50 L 38 -65 L -38 -65 Z"
                      fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.4" stroke-linejoin="round" />
              </g>
            </g>
          `;
        }
      }
    } else if (st.hairStyle === "messy") {
      backHairInner = `
        <g transform="translate(${f(-visTurn * 7 + hLagLocalX * 0.4)}, ${f(hLagLocalY * 0.4)})" filter="url(#inkBleed)">
          <path d="M -46 -12 C -54 -38, -36 -68, 0 -72 C 36 -68, 54 -38, 46 -12 C 48 2, 44 12, 38 18 L -38 18 C -44 12, -48 2, -46 -12 Z"
                fill="${pal.hair}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
        </g>
      `;
      if (isFullBackHead) {
        backCrownHairSvg = `
          <g filter="url(#inkBleed)">
            <path d="M -45 -16 C -49 -42, -30 -64, 0 -65 C 30 -64, 49 -42, 45 -16 C 46 6, 42 26, 36 38 C 28 48, 12 50, 0 48 C -12 50, -28 48, -36 38 C -42 26, -46 6, -45 -16 Z"
                  fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.8" stroke-linejoin="round" />
            <path d="M -18 42 Q -6 47 0 42 Q 8 47 18 42" fill="none" stroke="${pal.hairShadow}" stroke-width="2.0" stroke-linecap="round" opacity="0.55" />
          </g>
        `;
      } else {
        const sideWrapDir = visTurn >= 0 ? -1 : 1;
        const sideWrapW = absVT * 26;
        const sideWrapSvg = absVT > 0.15 ? `
          <g${clipAttr} filter="url(#inkBleed)">
            <path d="M ${f(sideWrapDir * 52)} -65 L ${f(sideWrapDir * (44 - sideWrapW))} -65 C ${f(sideWrapDir * (38 - sideWrapW))} -24, ${f(sideWrapDir * (40 - sideWrapW * 0.75))} 14, ${f(sideWrapDir * (42 - sideWrapW * 0.5))} 42 L ${f(sideWrapDir * 52)} 42 Z"
                  fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.3" stroke-linejoin="round" />
          </g>
        ` : "";
        backCrownHairSvg = sideWrapSvg + buildSweepHair(false);
        if (faceFade > 0.03) {
          bangsSvg = `
            <g${clipAttr} opacity="${f(faceFade)}" filter="url(#inkBleed)">
              <g transform="translate(${f(hairShiftX)}, ${f(hairShiftY)}) scale(${f(hairSquishX)}, 1)">
                <path d="M -54 -20 C -44 -52, -20 -68, 0 -66 C 20 -68, 44 -52, 54 -20 C 42 -35, 28 -38, 14 -27 C 5 -37, -5 -37, -14 -27 C -28 -38, -42 -35, -54 -20 Z"
                      fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
              </g>
            </g>
          `;
        }
      }
    } else if (st.hairStyle === "scholar") {
      backHairInner = `
        <g transform="translate(${f(-visTurn * 10)}, 0)" filter="url(#inkBleed)">
          <path d="M -52 -16 C -64 -8, -64 14, -48 22 L -36 16 L -38 -16 Z" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
          <path d="M 42 -16 C 58 -8, 58 14, 42 22 L 32 16 L 34 -16 Z" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
        </g>
      `;
      if (isFullBackHead) {
        backCrownHairSvg = `
          <g filter="url(#inkBleed)">
            <path d="M -44 -14 C -54 -6, -54 22, -40 34 C -28 48, 28 48, 40 34 C 54 22, 52 -6, 40 -14 C 36 8, 20 18, 0 18 C -20 18, -38 8, -44 -14 Z"
                  fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
          </g>
        `;
      } else {
        backCrownHairSvg = buildSweepHair(true);
        if (faceFade > 0.03) {
          bangsSvg = `
            <g${clipAttr} opacity="${f(faceFade)}">
              <g transform="translate(${f(hairShiftX)}, ${f(hairShiftY)}) scale(${f(hairSquishX)}, 1)">
                <path d="M -36 -46 C -26 -54, -18 -54, -10 -46 M 10 -46 C 18 -54, 26 -54, 34 -46" fill="none" stroke="${pal.hairShadow}" stroke-width="2.2" stroke-linecap="round" />
              </g>
            </g>
          `;
        }
      }
    } else if (st.hairStyle === "slick") {
      const hScaleX = 1 - absVT * 0.16;
      backHairInner = `
        <g transform="translate(${f(-visTurn * 8)}, 0) scale(${f(hScaleX)}, 1)">
          <path d="M -47 -16 C -52 -2, -50 18, -40 24 L 40 24 C 50 16, 52 -6, 44 -24 C 34 -48, 12 -58, -12 -58 C -34 -56, -44 -38, -47 -16 Z"
                fill="${pal.hair}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" filter="url(#inkBleed)" />
        </g>
      `;
      if (isFullBackHead) {
        backCrownHairSvg = `
          <g filter="url(#inkBleed)">
            <path d="M -44 -20 C -46 -40, -24 -56, 4 -56 C 28 -56, 44 -36, 44 -12 L 38 38 C 20 46, -20 46, -38 38 Z"
                  fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
          </g>
        `;
      } else {
        const sideWrapDir = visTurn >= 0 ? -1 : 1;
        const sideWrapW = absVT * 26;
        const sideWrapSvg = absVT > 0.12 ? `
          <g${clipAttr} filter="url(#inkBleed)">
            <path d="M ${f(sideWrapDir * 52)} -65 L ${f(sideWrapDir * (44 - sideWrapW))} -65 C ${f(sideWrapDir * (38 - sideWrapW))} -24, ${f(sideWrapDir * (40 - sideWrapW * 0.75))} 10, ${f(sideWrapDir * (42 - sideWrapW * 0.5))} 34 L ${f(sideWrapDir * 52)} 34 Z"
                  fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.3" stroke-linejoin="round" />
          </g>
        ` : "";
        backCrownHairSvg = sideWrapSvg + buildSweepHair(false);
        if (faceFade > 0.03) {
          bangsSvg = `
            <g${clipAttr} opacity="${f(faceFade)}" filter="url(#inkBleed)">
              <g transform="translate(${f(hairShiftX * 0.7)}, ${f(hairShiftY)}) scale(${f(hairSquishX)}, 1)">
                <path d="M -60 -34 C -26 -44, 22 -46, 60 -34 L 60 -68 L -60 -68 Z" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.4" />
              </g>
            </g>
          `;
        }
      }
    } else if (st.hairStyle === "antenna") {
      bangsSvg = `
        <g filter="url(#inkBleed)">
          <line x1="0" y1="-56" x2="0" y2="-94" stroke="${pal.ink}" stroke-width="3.2" stroke-linecap="round" />
          <circle cx="0" cy="-98" r="7" fill="${pal.outfitAccent}" stroke="${pal.ink}" stroke-width="2.5" />
        </g>
      `;
    }

    const beretY = -cl.beretLift * 18 + spring.beretLagY - pitch * 7;
    const beretRot = (cl.beretTilt || 0) - pitch * 4;
    const beretX = headBackBlend > 0 ? lerp(visTurn * 8, 0, headBackBlend) : visTurn * 8;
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
          <g filter="url(#inkBleed)" fill="none" stroke="${pal.ink}" stroke-linecap="round" stroke-linejoin="round">
            <path d="M -82 -21 C -88 -41, -75 -68, -45 -85 C -17 -101, 21 -105, 30 -87 C 36 -75, 28 -65, 18 -60 C -9 -47, -45 -27, -73 -18 C -78 -17, -81 -19, -82 -21 Z" stroke-width="3.1" />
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

    return { backHairInner, bangsSvg, hatSvg, backCrownHairSvg };
  }

  function renderHeadAndExpression(rig, state, char, uid) {
    const { headCenter, headWorldAngle, scale, spring } = rig;
    const hs = scale * char.proportions.headScale;
    const pal = char.palette;
    const st = char.style;
    const fc = state.face;
    const isSil = Boolean(state.silhouette);
    const isVisor = st.eyeStyle === "visor";
    const rawTurn = normalizeTurn(state.head?.turn ?? fc.turn ?? 0, state.head?.yaw);
    const pitch = clamp(state.head?.pitch ?? 0, -1, 1);
    const absRawT = Math.abs(rawTurn);
    const headBackBlend = clamp(absRawT - 1, 0, 1);
    const isFullBackHead = headBackBlend >= 0.45;
    const faceFade = headBackBlend <= 0 ? 1 : clamp(1 - headBackBlend / 0.22, 0, 1);
    const turn = headBackBlend > 0 ? (rawTurn >= 0 ? 2 - rawTurn : -2 - rawTurn) : rawTurn;
    const absT = Math.abs(turn);
    const turnPx = turn * 20;
    const pitchPx = -pitch * 15;
    const vertPersp = 1 - Math.abs(pitch) * 0.12;
    const leftPersp = turn >= 0 ? (1 - absT * 0.10) : (1 - absT * 0.56);
    const rightPersp = turn >= 0 ? (1 - absT * 0.56) : (1 - absT * 0.10);

    const invRot = -headWorldAngle * DEG;
    const hLagLocalX = (spring.hairLagX * Math.cos(invRot) - spring.hairLagY * Math.sin(invRot)) / hs;
    const hLagLocalY = (spring.hairLagX * Math.sin(invRot) + spring.hairLagY * Math.cos(invRot)) / hs;
    const headClipId = `headClip-${uid}`;

    const { backHairInner, bangsSvg, hatSvg, backCrownHairSvg } = renderHatAndHair(char, state, spring, rawTurn, pitch, hLagLocalX, hLagLocalY, headBackBlend, turnPx, pitchPx, headClipId);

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

    const eyeLX = turnPx - 18 * leftPersp, eyeLY = -11 * vertPersp + pitchPx;
    const eyeRX = turnPx + 18 * rightPersp, eyeRY = -11 * vertPersp + pitchPx;
    const anger = clamp(fc.browAnger, -1, 1);
    const bHeight = clamp(fc.browHeight, -1, 1) * -10 + pitchPx;
    const bLInnerY = -24 + anger * 6 + bHeight;
    const bLOuterY = -30 - anger * 3 + bHeight;
    const bRInnerY = bLInnerY;
    const bROuterY = bLOuterY;

    const noseBaseX = turnPx + turn * 10;
    const nY = pitchPx * 0.92;
    const nReach = turn * 18;
    let noseSvg = "";
    if (!isSil) {
      if (st.noseStyle === "pointed") {
        noseSvg = Math.abs(turn) < 0.14
          ? `<path d="M ${f(noseBaseX)} ${f(-12 + nY)} L ${f(noseBaseX - 3)} ${f(6 + nY)} Q ${f(noseBaseX)} ${f(9 + nY)} ${f(noseBaseX + 3)} ${f(6 + nY)}" fill="none" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" />`
          : `<path d="M ${f(noseBaseX)} ${f(-14 + nY)} L ${f(noseBaseX + nReach * 1.25)} ${f(nY - pitch * 4)} L ${f(noseBaseX)} ${f(8 + nY)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" stroke-linejoin="round" />`;
      } else if (st.noseStyle === "plate") {
        noseSvg = `<polygon points="${f(noseBaseX - 6)},${f(-8 + nY)} ${f(noseBaseX + 6)},${f(-8 + nY)} ${f(noseBaseX + 8)},${f(6 + nY)} ${f(noseBaseX - 8)},${f(6 + nY)}" fill="#6F7E87" stroke="${pal.ink}" stroke-width="2.2" />`;
      } else {
        noseSvg = Math.abs(turn) < 0.14
          ? `<path d="M ${f(noseBaseX - 5)} ${f(1 + nY)} C ${f(noseBaseX - 6)} ${f(8 + nY)}, ${f(noseBaseX + 6)} ${f(8 + nY)}, ${f(noseBaseX + 5)} ${f(1 + nY)}" fill="none" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" />`
          : `<path d="M ${f(noseBaseX)} ${f(-10 + nY)} C ${f(noseBaseX + nReach * 0.6)} ${f(-10 + nY)}, ${f(noseBaseX + nReach)} ${f(-6 + nY)}, ${f(noseBaseX + nReach)} ${f(nY)} C ${f(noseBaseX + nReach)} ${f(6 + nY)}, ${f(noseBaseX + nReach * 0.5)} ${f(9 + nY)}, ${f(noseBaseX)} ${f(8 + nY)}" fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" />`;
      }
    }

    let extrasSvg = "";
    if (!isSil) {
      if (st.glasses === "round") {
        extrasSvg += `
          <circle cx="${f(eyeLX)}" cy="${f(eyeLY)}" r="15" fill="rgba(255,255,255,0.16)" stroke="${pal.ink}" stroke-width="2.4" />
          <circle cx="${f(eyeRX)}" cy="${f(eyeRY)}" r="15" fill="rgba(255,255,255,0.16)" stroke="${pal.ink}" stroke-width="2.4" />
          <line x1="${f(eyeLX + 15)}" y1="${f(eyeLY - 2)}" x2="${f(eyeRX - 15)}" y2="${f(eyeRY + 2)}" stroke="${pal.ink}" stroke-width="2.4" />
        `;
      } else if (st.glasses === "shades") {
        extrasSvg += `
          <rect x="${f(eyeLX - 15)}" y="${f(eyeLY - 11)}" width="30" height="20" rx="4" fill="#181715" stroke="${pal.ink}" stroke-width="2.2" />
          <rect x="${f(eyeRX - 15)}" y="${f(eyeRY - 11)}" width="30" height="20" rx="4" fill="#181715" stroke="${pal.ink}" stroke-width="2.2" />
          <line x1="${f(eyeLX + 15)}" y1="${f(eyeLY - 2)}" x2="${f(eyeRX - 15)}" y2="${f(eyeRY + 2)}" stroke="${pal.ink}" stroke-width="2.4" />
        `;
      }
    }

    const mCenterX = turnPx, mCenterY = 29 + pitchPx * 0.85;
    const mW = 23 * (fc.mouthWidth ?? 1);
    const mOpen = clamp(fc.mouthOpen, 0, 1);
    const mCurve = clamp(fc.mouthCurve, -1, 1);
    const cornerDrop = -mCurve * 7;
    const mLeftX = mCenterX - mW * leftPersp, mRightX = mCenterX + mW * rightPersp;
    const mLeftY = mCenterY + cornerDrop * 0.65;
    const mRightY = mCenterY + cornerDrop * 0.65;

    let mouthSvg = "";
    if (!isSil) {
      if (mOpen < 0.08) {
        mouthSvg = `<path d="M ${f(mLeftX)} ${f(mLeftY)} Q ${f(mCenterX)} ${f(mCenterY - mCurve * 5)} ${f(mRightX)} ${f(mRightY)}" fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linecap="round" />`;
      } else {
        const smileAmt = Math.max(0, mCurve);
        const topMidY = mCurve > 0 ? lerp(mLeftY, mRightY, 0.5) + smileAmt * 2 - mOpen * 2 : mCenterY - 12 - mCurve * 2 - mOpen * 5;
        const botMidY = clamp(mCenterY + 5 + mOpen * 19 + mCurve * 2, mCenterY + 2, 54);
        const cavityPath = `M ${f(mLeftX)} ${f(mLeftY)} Q ${f(mCenterX)} ${f(topMidY)} ${f(mRightX)} ${f(mRightY)} C ${f(mRightX - 1)} ${f(mRightY + 12)}, ${f(mCenterX + 10)} ${f(botMidY)}, ${f(mCenterX)} ${f(botMidY)} C ${f(mCenterX - 10)} ${f(botMidY)}, ${f(mLeftX + 1)} ${f(mLeftY + 12)}, ${f(mLeftX)} ${f(mLeftY)} Z`;
        const mouthClipId = `clipMouth-${uid}`;
        const tongueAmt = clamp(fc.tongueOut, 0, 1);
        const tongueSvg = tongueAmt > 0.05 ? `<path d="M ${f(mLeftX + 4)} ${f(botMidY - 3)} C ${f(mLeftX + 9)} ${f(botMidY - 12 * tongueAmt)}, ${f(mCenterX + 10)} ${f(botMidY - 6)}, ${f(mCenterX + 5)} ${f(botMidY + 2)} Z" fill="#E08B95" stroke="${pal.ink}" stroke-width="1.8" />` : "";
        mouthSvg = `
          <clipPath id="${mouthClipId}"><path d="${cavityPath}" /></clipPath>
          <path d="${cavityPath}" fill="#2D2826" />
          <g clip-path="url(#${mouthClipId})">
            <path d="M ${f(mLeftX - 2)} ${f(topMidY - 2)} L ${f(mRightX + 2)} ${f(topMidY - 2)} L ${f(mRightX + 2)} ${f(topMidY + 8)} L ${f(mLeftX - 2)} ${f(topMidY + 8)} Z" fill="#EFE9DD" stroke="${pal.ink}" stroke-width="1.5" />
            ${tongueSvg}
          </g>
          <path d="${cavityPath}" fill="none" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
        `;
      }
      if (st.mustache === "bushy") {
        extrasSvg += `<path d="M ${f(mCenterX - 24)} ${f(mCenterY - 8)} C ${f(mCenterX - 12)} ${f(mCenterY - 22)}, ${f(mCenterX + 14)} ${f(mCenterY - 22)}, ${f(mCenterX + 26)} ${f(mCenterY - 10)} C ${f(mCenterX + 14)} ${f(mCenterY - 4)}, ${f(mCenterX - 10)} ${f(mCenterY - 4)}, ${f(mCenterX - 24)} ${f(mCenterY - 8)} Z" fill="${pal.hair}" stroke="${pal.ink}" stroke-width="2.3" stroke-linejoin="round" />`;
      } else if (st.mustache === "handlebar") {
        extrasSvg += `<path d="M ${f(mCenterX)} ${f(mCenterY - 14)} C ${f(mCenterX - 14)} ${f(mCenterY - 18)}, ${f(mCenterX - 26)} ${f(mCenterY - 6)}, ${f(mCenterX - 30)} ${f(mCenterY - 16)} M ${f(mCenterX)} ${f(mCenterY - 14)} C ${f(mCenterX + 14)} ${f(mCenterY - 18)}, ${f(mCenterX + 26)} ${f(mCenterY - 6)}, ${f(mCenterX + 30)} ${f(mCenterY - 16)}" fill="none" stroke="${pal.ink}" stroke-width="4.2" stroke-linecap="round" />`;
      }
    }

    let earOpacityL = clamp(1 - Math.max(0, -turn - 0.04) * 5.5, 0, 1);
    let earOpacityR = clamp(1 - Math.max(0, turn - 0.04) * 5.5, 0, 1);
    let earX = turn >= 0 ? (-46 + turn * 11) : (-46 - turn * 20);
    let earXR = turn <= 0 ? (46 + turn * 11) : (46 - turn * 20);
    if (headBackBlend > 0) {
      if (rawTurn >= 0) {
        earX = lerp(-35, 46, headBackBlend);
        earOpacityL = 1;
        earXR = -46;
        earOpacityR = clamp((headBackBlend - 0.15) / 0.45, 0, 1);
      } else {
        earXR = lerp(35, -46, headBackBlend);
        earOpacityR = 1;
        earX = 46;
        earOpacityL = clamp((headBackBlend - 0.15) / 0.45, 0, 1);
      }
    }
    const earY = 18 + pitch * 9;
    const sweatAlpha = isSil ? 0 : clamp(fc.sweatDrops ?? 0, 0, 1);
    const sweatSvg = sweatAlpha > 0.05 ? `
      <g opacity="${f(sweatAlpha)}" filter="url(#inkBleed)" fill="#FCF7EE" stroke="${pal.ink}" stroke-width="2.1" stroke-linejoin="round">
        <path d="M -82 -94 C -79 -93, -73 -84, -76 -81 C -80 -79, -85 -89, -82 -94 Z" />
        <path d="M 84 -114 C 86 -111, 79 -97, 74 -99 C 71 -102, 80 -116, 84 -114 Z" />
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
      ? `<rect x="-45" y="-56" width="90" height="114" rx="22" fill="${pal.skin}" />`
      : `<path d="M -44 -16 C -48 2, -45 24, -38 40 C -30 55, -16 62, 0 62 C 16 62, 30 55, 38 40 C 45 24, 48 2, 44 -16 C 39 -40, 22 -57, 0 -57 C -22 -57, -39 -40, -44 -16 Z" fill="${pal.skin}" />`;
    const headOutline = isVisor
      ? `<rect x="-45" y="-56" width="90" height="114" rx="22" fill="none" stroke="${pal.ink}" stroke-width="3.0" />`
      : `<path d="M -44 -16 C -48 2, -45 24, -38 40 C -30 55, -16 62, 0 62 C 16 62, 30 55, 38 40 C 45 24, 48 2, 44 -16 C 39 -40, 22 -57, 0 -57 C -22 -57, -39 -40, -44 -16 Z" fill="none" stroke="${pal.ink}" stroke-width="2.9" stroke-linejoin="round" />`;

    const botBackPlateSvg = isVisor && !isSil ? `
      <rect x="-32" y="-36" width="64" height="74" rx="8" fill="#8E9BA3" stroke="${pal.ink}" stroke-width="2.3" />
      <line x1="0" y1="-36" x2="0" y2="38" stroke="${pal.ink}" stroke-width="1.8" opacity="0.55" />
      <line x1="-18" y1="-12" x2="18" y2="-12" stroke="${pal.ink}" stroke-width="2.8" stroke-linecap="round" />
      <line x1="-18" y1="-1" x2="18" y2="-1" stroke="${pal.ink}" stroke-width="2.8" stroke-linecap="round" />
      <line x1="-18" y1="10" x2="18" y2="10" stroke="${pal.ink}" stroke-width="2.8" stroke-linecap="round" />
      <circle cx="-24" cy="-28" r="2.5" fill="${pal.ink}" /><circle cx="24" cy="-28" r="2.5" fill="${pal.ink}" />
      <circle cx="-24" cy="30" r="2.5" fill="${pal.ink}" /><circle cx="24" cy="30" r="2.5" fill="${pal.ink}" />
    ` : "";

    const leftEarShape = earOpacityL > 0.05 ? `<path d="M ${f(earX + 7)} ${f(earY - 12)} C ${f(earX - 8)} ${f(earY - 13)}, ${f(earX - 10)} ${f(earY + 12)}, ${f(earX + 8)} ${f(earY + 12)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" opacity="${f(earOpacityL)}" />` : "";
    const rightEarShape = earOpacityR > 0.05 ? `<path d="M ${f(earXR - 6)} ${f(earY - 12)} C ${f(earXR + 9)} ${f(earY - 13)}, ${f(earXR + 11)} ${f(earY + 12)}, ${f(earXR - 7)} ${f(earY + 12)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" opacity="${f(earOpacityR)}" />` : "";
    const earsBehindHtml = headBackBlend > 0
      ? `<path d="M ${f(earXR + 7)} ${f(earY - 12)} C ${f(earXR - 8)} ${f(earY - 13)}, ${f(earXR - 10)} ${f(earY + 12)}, ${f(earXR + 8)} ${f(earY + 12)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" opacity="${f(earOpacityR)}" /><path d="M ${f(earX - 6)} ${f(earY - 12)} C ${f(earX + 9)} ${f(earY - 13)}, ${f(earX + 11)} ${f(earY + 12)}, ${f(earX - 7)} ${f(earY + 12)}" fill="${pal.skin}" stroke="${pal.ink}" stroke-width="2.6" stroke-linecap="round" opacity="${f(earOpacityL)}" />`
      : `${turn < 0 ? leftEarShape : ""}${turn > 0 ? rightEarShape : ""}${Math.abs(turn) < 0.45 ? (turn >= 0 ? leftEarShape : rightEarShape) : ""}`;
    const earsFrontHtml = (headBackBlend <= 0 && Math.abs(turn) >= 0.45)
      ? (turn > 0 ? leftEarShape : rightEarShape)
      : "";

    const headClipPathSvg = isVisor
      ? `<clipPath id="${headClipId}"><rect x="-45" y="-56" width="90" height="114" rx="22" /></clipPath>`
      : `<clipPath id="${headClipId}"><path d="M -44 -16 C -48 2, -45 24, -38 40 C -30 55, -16 62, 0 62 C 16 62, 30 55, 38 40 C 45 24, 48 2, 44 -16 C 39 -40, 22 -57, 0 -57 C -22 -57, -39 -40, -44 -16 Z" /></clipPath>`;

    const faceContentSvg = faceFade > 0.03 ? `
      <g opacity="${f(faceFade)}" clip-path="url(#${headClipId})">
        ${!isSil ? makeEye(eyeLX, eyeLY, fc.eyeOpenL, fc.eyeSquint, leftPersp) : ""}
        ${!isSil ? makeEye(eyeRX, eyeRY, fc.eyeOpenR, fc.eyeSquint, rightPersp) : ""}
        ${noseSvg}
        ${!isSil && !isVisor ? `
          <path d="M ${f(eyeLX - 14 * leftPersp)} ${f(bLOuterY)} C ${f(eyeLX - 6 * leftPersp)} ${f(bLOuterY - 4)}, ${f(eyeLX + 4 * leftPersp)} ${f(bLOuterY - 1)}, ${f(eyeLX + 11 * leftPersp)} ${f(bLInnerY)}" fill="none" stroke="${pal.ink}" stroke-width="3.2" stroke-linecap="round" />
          <path d="M ${f(eyeRX - 11 * rightPersp)} ${f(bRInnerY)} C ${f(eyeRX - 4 * rightPersp)} ${f(bROuterY - 1)}, ${f(eyeRX + 6 * rightPersp)} ${f(bROuterY - 4)}, ${f(eyeRX + 14 * rightPersp)} ${f(bROuterY)}" fill="none" stroke="${pal.ink}" stroke-width="3.2" stroke-linecap="round" />
        ` : ""}
        ${mouthSvg}
        ${extrasSvg}
      </g>
    ` : "";

    const frontHeadSvg = `
      <g transform="translate(${f(headCenter.x)}, ${f(headCenter.y)}) rotate(${f(headWorldAngle)}) scale(${f(hs)})">
        ${headClipPathSvg}
        ${sweatSvg}
        ${!isVisor ? `<g filter="url(#inkBleed)">${earsBehindHtml}</g>` : ""}
        ${headShape}
        ${faceFade > 0.05 && !isSil && !isVisor ? `
          <g ${filterTooth} opacity="${f(faceFade)}" clip-path="url(#${headClipId})">
            <ellipse cx="${f(noseBaseX)}" cy="${f(-1 + pitchPx * 0.7)}" rx="20" ry="16" fill="url(#noseBlush)" opacity="${f(clamp(fc.noseBlush, 0, 1.5))}" />
          </g>
        ` : ""}
        <g filter="url(#inkBleed)">
          ${faceContentSvg}
          ${isFullBackHead ? `${backCrownHairSvg}${botBackPlateSvg}` : `${backCrownHairSvg}${isVisor && headBackBlend > 0.12 ? botBackPlateSvg : ""}`}
          ${headOutline}
          ${!isVisor ? earsFrontHtml : ""}
          ${!isSil && char.slots?.headFront ? char.slots.headFront() : ""}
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
    const rawTTurn = rig.tTurn ?? normalizeTurn(state.torso.turn ?? 0, state.torso.yaw);
    const torsoBackBlend = rig.torsoBackBlend ?? clamp(Math.abs(rawTTurn) - 1, 0, 1);
    const isTorsoBack = torsoBackBlend > 0.35;
    const tTurn = torsoBackBlend > 0 ? (rawTTurn >= 0 ? 2 - rawTTurn : -2 - rawTTurn) : rawTTurn;
    const tNarrow = 1 - Math.abs(tTurn) * 0.66;
    const tFrontShift = tTurn * 32 * s;

    if (st.outfitStyle === "tee") return "";

    if (st.outfitStyle === "hoodie") {
      const hoodieScaleX = s * Math.max(0.74, 1 - Math.abs(tTurn) * 0.34);
      const cx = rig.chestPos.x + rightDir.x * tTurn * 8 * s;
      const cy = rig.chestPos.y + rightDir.y * tTurn * 8 * s;
      return `
        <g transform="translate(${f(cx)}, ${f(cy)}) rotate(${f(torsoAngleDeg)}) scale(${f(hoodieScaleX)}, ${f(s)})" filter="url(#inkBleed)">
          ${isTorsoBack ? `
            <!-- Back view: full draped hood over upper back & clean hem -->
            <path d="M -30 -18 C -40 4, -28 36, 0 40 C 28 36, 40 4, 30 -18 C 16 -24, -16 -24, -30 -18 Z" fill="${pal.collar}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
            <path d="M -22 -14 C -16 8, -8 22, 0 26 C 8 22, 16 8, 22 -14" fill="none" stroke="${pal.ink}" stroke-width="2.2" opacity="0.65" />
            <path d="M -28 84 L 28 84" stroke="${pal.ink}" stroke-width="2.0" opacity="0.45" stroke-linecap="round" />
          ` : `
            <!-- Relaxed hood behind neck -->
            <path d="M -28 -2 C -34 -16, -24 -26, 0 -24 C 24 -26, 34 -16, 28 -2 Z" fill="${pal.collar}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
            <!-- Kangaroo front pocket & drawstrings -->
            ${!state.silhouette ? `
              <path d="M -24 58 L 24 58 L 30 82 L -30 82 Z" fill="${pal.collar}" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
              <line x1="-7" y1="-4" x2="-8" y2="20" stroke="${pal.outfitAccent}" stroke-width="2.8" stroke-linecap="round" />
              <line x1="7" y1="-4" x2="8" y2="20" stroke="${pal.outfitAccent}" stroke-width="2.8" stroke-linecap="round" />
            ` : ""}
          `}
        </g>
      `;
    }

    if (st.outfitStyle === "labcoat") {
      const coatScaleX = s * Math.max(0.72, 1 - Math.abs(tTurn) * 0.38);
      const cx = rig.chestPos.x + rightDir.x * tTurn * 8 * s;
      const cy = rig.chestPos.y + rightDir.y * tTurn * 8 * s;
      return `
        <g transform="translate(${f(cx)}, ${f(cy)}) rotate(${f(torsoAngleDeg)}) scale(${f(coatScaleX)}, ${f(s)})" filter="url(#inkBleed)">
          ${isTorsoBack ? `
            <!-- Back of Lab Coat: half-belt & center seam -->
            <path d="M -38 -12 L 38 -12 L 48 118 L -48 118 Z" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
            ${!state.silhouette ? `
              <line x1="0" y1="-12" x2="0" y2="118" stroke="${pal.ink}" stroke-width="2.0" opacity="0.55" />
              <rect x="-28" y="42" width="56" height="10" rx="2" fill="#EAE6DC" stroke="${pal.ink}" stroke-width="2.2" />
            ` : ""}
          ` : `
            <!-- Lab/Professor Coat body -->
            <path d="M -38 -12 L -10 -12 L 0 28 L 10 -12 L 38 -12 L 48 118 L -48 118 Z"
                  fill="${pal.apron}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
            ${!state.silhouette ? `
              <path d="M -18 -12 L -4 26 L -14 36 L -28 8 Z" fill="#EAE6DC" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
              <path d="M 18 -12 L 4 26 L 14 36 L 28 8 Z" fill="#EAE6DC" stroke="${pal.ink}" stroke-width="2.2" stroke-linejoin="round" />
              <line x1="0" y1="26" x2="0" y2="118" stroke="${pal.ink}" stroke-width="2.2" />
              <rect x="14" y="34" width="16" height="14" rx="2" fill="none" stroke="${pal.ink}" stroke-width="1.8" />
              <line x1="20" y1="26" x2="20" y2="34" stroke="${pal.outfitAccent}" stroke-width="3" stroke-linecap="round" />
              <!-- Bowtie / Necktie -->
              <polygon points="-10,-10 0,-4 -10,2" fill="${pal.outfitAccent}" stroke="${pal.ink}" stroke-width="1.6" />
              <polygon points="10,-10 0,-4 10,2" fill="${pal.outfitAccent}" stroke="${pal.ink}" stroke-width="1.6" />
            ` : ""}
          `}
        </g>
      `;
    }

    if (st.outfitStyle === "armor") {
      const chestCore = !state.silhouette && char.slots?.chestFront ? char.slots.chestFront() : "";
      const armorScaleX = s * Math.max(0.76, 1 - Math.abs(tTurn) * 0.28);
      return `
        <g transform="translate(${f(rig.chestPos.x + rightDir.x * tTurn * 8 * s)}, ${f(rig.chestPos.y + rightDir.y * tTurn * 8 * s)}) rotate(${f(torsoAngleDeg)}) scale(${f(armorScaleX)}, ${f(s)})" filter="url(#inkBleed)">
          <path d="M -38 -20 L 38 -20 L 34 62 L -34 62 Z" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M -36 45 L 36 45 L 32 68 L -32 68 Z" fill="${pal.outfitAccent}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          ${isTorsoBack ? (!state.silhouette ? `
            <rect x="-24" y="-10" width="48" height="46" rx="6" fill="#4A545C" stroke="${pal.ink}" stroke-width="2.4" />
            <rect x="-14" y="-2" width="28" height="8" rx="3" fill="#63E2F5" stroke="${pal.ink}" stroke-width="1.6" />
            <rect x="-18" y="34" width="12" height="10" rx="2" fill="#2B343B" stroke="${pal.ink}" stroke-width="1.8" />
            <rect x="6" y="34" width="12" height="10" rx="2" fill="#2B343B" stroke="${pal.ink}" stroke-width="1.8" />
          ` : "") : `<g transform="translate(${f(tTurn * 16)}, 0)">${chestCore}</g>`}
        </g>
      `;
    }

    const isSitting = Boolean(state.legL?.seatedFront) || (rig.legL.knee.y < rig.pelvisPos.y + 42 * s && Math.abs(rig.legL.knee.x - rig.pelvisPos.x) > 25 * s);
    const sitPush = isSitting ? 18 * s : 0;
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
    const hemDrop = isSitting ? 28 * s : (64 - liftTotal * 0.45) * s;
    const hemMid = vecAdd(rig.pelvisPos, vecScale(downDir, hemDrop));
    const hemL = vecAdd(vecSub(hemMid, vecScale(rightDir, (68 * tNarrow + legSpread * 0.35 + liftTotal + legPushL) * s)), vecScale(rightDir, swayTotal + tFrontShift * 0.72));
    const hemR = vecAdd(vecAdd(hemMid, vecScale(rightDir, (98 * tNarrow + legSpread * 0.45 + liftTotal + legPushR) * s)), vecScale(rightDir, swayTotal + tFrontShift * 0.72));

    if (st.outfitStyle === "trenchcoat") {
      const absT = Math.abs(tTurn);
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
      const coatHemCenter = vecAdd(hemMid, vecScale(rightDir, swayTotal + tTurn * 10 * s));
      const coatHemL = vecSub(coatHemCenter, vecScale(rightDir, waistHalfW + 10 * s));
      const coatHemR = vecAdd(coatHemCenter, vecScale(rightDir, waistHalfW + 10 * s));
      const coatPath = `M ${f(neckTopL.x)} ${f(neckTopL.y)} L ${f(neckTopR.x)} ${f(neckTopR.y)} L ${f(coatShR.x)} ${f(coatShR.y)} C ${f(coatWRight.x)} ${f(coatWRight.y)}, ${f(coatHemR.x)} ${f(coatHemR.y)}, ${f(coatHemR.x)} ${f(coatHemR.y)} Q ${f((coatHemL.x + coatHemR.x) / 2)} ${f((coatHemL.y + coatHemR.y) / 2 + 7 * s)} ${f(coatHemL.x)} ${f(coatHemL.y)} C ${f(coatHemL.x)} ${f(coatHemL.y)}, ${f(coatWLeft.x)} ${f(coatWLeft.y)}, ${f(coatShL.x)} ${f(coatShL.y)} Z`;
      const flapCenter = vecAdd(rig.chestPos, vecScale(downDir, 28 * s));
      const flapL = vecSub(coatShL, vecScale(downDir, -10 * s));
      const flapR = vecSub(coatShR, vecScale(downDir, -10 * s));
      return `
        <g>
          <g ${filterTooth}><path d="${coatPath}" fill="${pal.apron}" /></g>
          <g filter="url(#inkBleed)" fill="none" stroke="${pal.ink}" stroke-linejoin="round" stroke-linecap="round">
            <path d="${coatPath}" stroke-width="${inkW}" />
            ${isTorsoBack && !state.silhouette ? `
              <path d="M ${f(flapL.x)} ${f(flapL.y)} Q ${f(flapCenter.x)} ${f(flapCenter.y + 8 * s)} ${f(flapR.x)} ${f(flapR.y)}" stroke-width="2.3" />
              <line x1="${f(waistCenter.x)}" y1="${f(waistCenter.y + 4 * s)}" x2="${f(coatHemCenter.x)}" y2="${f(coatHemCenter.y)}" stroke-width="2.0" opacity="0.65" />
            ` : ""}
            <line x1="${f(coatWLeft.x)}" y1="${f(coatWLeft.y)}" x2="${f(coatWRight.x)}" y2="${f(coatWRight.y)}" stroke="${state.silhouette ? pal.ink : "#453E38"}" stroke-width="7.5" stroke-linecap="butt" />
          </g>
        </g>
      `;
    }

    if (isTorsoBack) {
      const backSkirtPath = `M ${f(waistL.x)} ${f(waistL.y)} L ${f(waistR.x)} ${f(waistR.y)} C ${f(hemR.x - downDir.x * 26 * s)} ${f(hemR.y - downDir.y * 26 * s)}, ${f(hemR.x)} ${f(hemR.y)}, ${f(hemR.x)} ${f(hemR.y)} Q ${f((hemL.x + hemR.x) / 2 + downDir.x * 8 * s)} ${f((hemL.y + hemR.y) / 2 + downDir.y * 8 * s)} ${f(hemL.x)} ${f(hemL.y)} Z`;
      const knotPt = vecAdd(rig.pelvisPos, vecScale(downDir, 18 * s));
      return `
        <g filter="url(#inkBleed)">
          <path d="M ${f(rig.shoulderL.x)} ${f(rig.shoulderL.y)} L ${f(knotPt.x)} ${f(knotPt.y)} L ${f(rig.shoulderR.x)} ${f(rig.shoulderR.y)}" fill="none" stroke="${pal.apron}" stroke-width="${f(9 * s)}" stroke-linecap="round" />
          <path d="M ${f(rig.shoulderL.x)} ${f(rig.shoulderL.y)} L ${f(knotPt.x)} ${f(knotPt.y)} L ${f(rig.shoulderR.x)} ${f(rig.shoulderR.y)}" fill="none" stroke="${pal.ink}" stroke-width="2.4" stroke-linecap="round" />
          <path d="${backSkirtPath}" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
          <path d="M ${f(waistL.x)} ${f(waistL.y + 4 * s)} L ${f(knotPt.x)} ${f(knotPt.y)} L ${f(waistR.x)} ${f(waistR.y + 4 * s)}" fill="none" stroke="${pal.ink}" stroke-width="${f(5.5 * s)}" stroke-linecap="round" />
          <path d="M ${f(knotPt.x)} ${f(knotPt.y)} L ${f(knotPt.x - 10 * s)} ${f(knotPt.y + 18 * s)} M ${f(knotPt.x)} ${f(knotPt.y)} L ${f(knotPt.x + 10 * s)} ${f(knotPt.y + 18 * s)}" stroke="${pal.apron}" stroke-width="${f(6 * s)}" stroke-linecap="round" />
          <path d="M ${f(knotPt.x)} ${f(knotPt.y)} L ${f(knotPt.x - 10 * s)} ${f(knotPt.y + 18 * s)} M ${f(knotPt.x)} ${f(knotPt.y)} L ${f(knotPt.x + 10 * s)} ${f(knotPt.y + 18 * s)}" stroke="${pal.ink}" stroke-width="2.2" stroke-linecap="round" />
          <circle cx="${f(knotPt.x)}" cy="${f(knotPt.y)}" r="${f(6.5 * s)}" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="2.4" />
        </g>
      `;
    }

    const strapTopL = vecAdd(rig.shoulderL, vecScale(rightDir, 6 * tNarrow * s));
    const strapTopR = vecSub(rig.shoulderR, vecScale(rightDir, 4 * tNarrow * s));
    const apronOutline = `M ${f(bibL.x)} ${f(bibL.y)} Q ${f((bibL.x + bibR.x) / 2)} ${f((bibL.y + bibR.y) / 2 + 4 * s)} ${f(bibR.x)} ${f(bibR.y)} C ${f(bibR.x + rightDir.x * 16 * tNarrow * s + downDir.x * 38 * s)} ${f(bibR.y + rightDir.y * 16 * tNarrow * s + downDir.y * 38 * s)}, ${f(hemR.x - downDir.x * 50 * s)} ${f(hemR.y - downDir.y * 50 * s)}, ${f(hemR.x)} ${f(hemR.y)} Q ${f((hemL.x + hemR.x) / 2 + downDir.x * 10 * s)} ${f((hemL.y + hemR.y) / 2 + downDir.y * 10 * s)} ${f(hemL.x)} ${f(hemL.y)} C ${f(waistL.x - downDir.x * 18 * s)} ${f(waistL.y - downDir.y * 18 * s)}, ${f(waistL.x + downDir.x * 10 * s)} ${f(waistL.y + downDir.y * 10 * s)}, ${f(waistL.x)} ${f(waistL.y)} Z`;
    return `
      <g filter="url(#inkBleed)">
        <path d="M ${f(strapTopL.x - rightDir.x * 5 * s)} ${f(strapTopL.y - rightDir.y * 5 * s)} L ${f(bibL.x)} ${f(bibL.y)} L ${f(bibL.x + rightDir.x * 10 * tNarrow * s)} ${f(bibL.y + rightDir.y * 10 * tNarrow * s)} L ${f(strapTopL.x + rightDir.x * 6 * s)} ${f(strapTopL.y + rightDir.y * 6 * s)} Z" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
        <path d="M ${f(strapTopR.x - rightDir.x * 6 * s)} ${f(strapTopR.y - rightDir.y * 6 * s)} L ${f(bibR.x - rightDir.x * 9 * tNarrow * s)} ${f(bibR.y - rightDir.y * 9 * tNarrow * s)} L ${f(bibR.x)} ${f(bibR.y)} L ${f(strapTopR.x + rightDir.x * 4 * s)} ${f(strapTopR.y + rightDir.y * 4 * s)} Z" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="2.7" stroke-linejoin="round" />
        <path d="${apronOutline}" fill="${pal.apron}" stroke="${pal.ink}" stroke-width="${inkW}" stroke-linejoin="round" />
      </g>
    `;
  }

  // =========================================================================
  // 6. FULL CHARACTER RENDERER (WITH SILHOUETTE & CLIPPING SUPPORT)
  // =========================================================================
  function render(state, rig, char, ctx = {}) {
    const s = rig.scale;
    const pal = char.palette;
    const filterTooth = char.style.pencilTexture ? `filter="url(#pencilTooth)"` : "";
    const uid = String(ctx.uid || "c0").replace(/[^a-zA-Z0-9_-]/g, "");
    const fadeMaskId = `legsFadeMask-${uid}`;
    const isSil = Boolean(state.silhouette);

    const fadeMaskHtml = state.legL?.fadeBottom ? `
      <mask id="${fadeMaskId}" maskUnits="userSpaceOnUse" x="-400" y="-300" width="1200" height="1200">
        <rect x="-400" y="${f(rig.pelvisPos.y + 8)}" width="1200" height="150" fill="url(#legsFadeGrad)" />
      </mask>
    ` : "";

    const rawTTurn = rig.tTurn ?? normalizeTurn(state.torso.turn ?? 0, state.torso.yaw);
    const torsoBackBlend = rig.torsoBackBlend ?? clamp(Math.abs(rawTTurn) - 1, 0, 1);
    const tTurn = torsoBackBlend > 0 ? (rawTTurn >= 0 ? 2 - rawTTurn : -2 - rawTTurn) : rawTTurn;
    const absFT = Math.abs(tTurn);
    const isRearBoot = torsoBackBlend > 0.45;
    const isFrontBoot = !isRearBoot && (absFT <= 0.25 || (Boolean(state.legL?.seatedFront) && absFT <= 0.38));
    const bootDir = torsoBackBlend > 0 ? (rawTTurn >= 0 ? 1 : -1) : (rawTTurn < -0.25 ? -1 : 1);
    const legsHtml = renderLeg(rig.legL, state.legL, s, char, bootDir, fadeMaskId, isRearBoot, isFrontBoot) +
                     renderLeg(rig.legR, state.legR, s, char, bootDir, fadeMaskId, isRearBoot, isFrontBoot);

    const torsoAngleDeg = rig.rootRot + rig.torsoAngle;
    const neckPos = rig.headPivot;
    const tN = 1 - absFT * 0.36;
    const hipScaleW = 1 - absFT * 0.78;
    const hipPad = 14 * (1 - absFT * 0.72) * s;
    const rotRadT = torsoAngleDeg * DEG;
    const rDir = { x: Math.cos(rotRadT), y: Math.sin(rotRadT) };
    const dDir = { x: -Math.sin(rotRadT), y: Math.cos(rotRadT) };
    const nBaseL = vecAdd(rig.chestPos, vecScale(rDir, (-15 * tN + tTurn * 6) * s));
    const nBaseR = vecAdd(rig.chestPos, vecScale(rDir, (15 * tN + tTurn * 6) * s));
    const torsoShHalfW = Math.max(19, char.proportions.shoulderW * (1 - absFT * 0.45)) * s;
    const torsoShCenter = vecAdd(rig.chestPos, vecScale(rDir, tTurn * 5 * s));
    const torsoShL = vecSub(torsoShCenter, vecScale(rDir, torsoShHalfW));
    const torsoShR = vecAdd(torsoShCenter, vecScale(rDir, torsoShHalfW));
    const shTopL = vecSub(torsoShL, vecScale(dDir, 10 * s));
    const shTopR = vecSub(torsoShR, vecScale(dDir, 10 * s));

    const hipCenter = vecAdd(rig.pelvisPos, vecScale(dDir, 18 * s));
    const hipShift = vecScale(rDir, tTurn * 10 * s);
    const hipHalfW = (char.proportions.hipW * hipScaleW * s) + hipPad;
    const hipScreenL = vecSub(vecAdd(hipCenter, hipShift), vecScale(rDir, hipHalfW));
    const hipScreenR = vecAdd(vecAdd(hipCenter, hipShift), vecScale(rDir, hipHalfW));

    const shRoundL = vecAdd(torsoShL, vecScale(dDir, 6 * s));
    const shRoundR = vecAdd(torsoShR, vecScale(dDir, 6 * s));
    const shirtPath = `
      M ${f(nBaseL.x)} ${f(nBaseL.y)}
      L ${f(nBaseR.x)} ${f(nBaseR.y)}
      Q ${f(shTopR.x)} ${f(shTopR.y)} ${f(shRoundR.x)} ${f(shRoundR.y)}
      L ${f(hipScreenR.x)} ${f(hipScreenR.y)}
      L ${f(hipScreenL.x)} ${f(hipScreenL.y)}
      L ${f(shRoundL.x)} ${f(shRoundL.y)}
      Q ${f(shTopL.x)} ${f(shTopL.y)} ${f(nBaseL.x)} ${f(nBaseL.y)} Z
    `;
    const neckH = char.proportions.neckLen;
    const collarScaleX = s * tN;

    const torsoHtml = `
      <g>
        <g ${filterTooth}><path d="${shirtPath}" fill="${pal.shirtTorso}" /></g>
        <path d="${shirtPath}" fill="none" filter="url(#inkBleed)" stroke="${pal.ink}" stroke-width="2.6" stroke-linejoin="round" />
        <g transform="translate(${f(neckPos.x)}, ${f(neckPos.y)}) rotate(${f(torsoAngleDeg)}) translate(${f(tTurn * 6 * s)}, 0) scale(${f(collarScaleX)}, ${f(s)})">
          <g ${filterTooth}><path d="M -14 -8 L 14 -8 L 15 ${f(neckH + 4)} L -15 ${f(neckH + 4)} Z" fill="${pal.skin}" /></g>
          <path d="M -14 -8 L 14 -8 L 15 ${f(neckH + 4)} L -15 ${f(neckH + 4)} Z" fill="none" stroke="${pal.ink}" stroke-width="2.5" />
        </g>
      </g>
    `;

    const outfitHtml = renderOutfit(rig, state, char, uid);
    let backArmsHtml = "", frontArmsHtml = "", overHeadArmsHtml = "";
    const animMode = state.animation?.mode || "none";
    const absRawT = Math.abs(rawTTurn);
    const handSideL = torsoBackBlend > 0.45 ? "R" : "L";
    const handSideR = torsoBackBlend > 0.45 ? "L" : "R";
    const isBackHand = torsoBackBlend > 0.5;

    let zL = state.armL.zOrder || "front";
    let zR = state.armR.zOrder || "front";
    if (absRawT > 1.0 && absRawT < 1.65) {
      if (zL !== "overHead") zL = rawTTurn >= 0 ? "front" : "back";
      if (zR !== "overHead") zR = rawTTurn >= 0 ? "back" : "front";
    } else if (absRawT >= 1.65) {
      if (zL !== "overHead") zL = zL === "back" ? "front" : "back";
      if (zR !== "overHead") zR = zR === "back" ? "front" : "back";
    }

    const armLHtml = state.armL._deferOverlay ? "" : renderArm(rig.armL, state.armL, "L", s, char, animMode, isSil, handSideL, zL !== "back", isBackHand, rig.chestPos.x);
    const armRHtml = state.armR._deferOverlay ? "" : renderArm(rig.armR, state.armR, "R", s, char, animMode, isSil, handSideR, zR !== "back", isBackHand, rig.chestPos.x);
    if (zL === "back") backArmsHtml += armLHtml;
    else if (zL === "overHead") overHeadArmsHtml += armLHtml;
    else frontArmsHtml += armLHtml;
    if (zR === "back") backArmsHtml += armRHtml;
    else if (zR === "overHead") overHeadArmsHtml += armRHtml;
    else frontArmsHtml += armRHtml;

    const headParts = renderHeadAndExpression(rig, state, char, uid);
    const silOp = isSil ? (state.silhouetteOpacity ?? 0.78) : 1;
    const finalOp = clamp((state.opacity ?? 1) * silOp, 0, 1);

    let clipDef = "", clipAttr = "";
    if (typeof state.clipBottomY === "number") {
      const clipId = `charClip_${uid}`;
      clipDef = `<clipPath id="${clipId}"><rect x="-600" y="-600" width="1600" height="${f(state.clipBottomY + 600)}" /></clipPath>`;
      clipAttr = ` clip-path="url(#${clipId})"`;
    }

    return `
      <g class="actor-character" opacity="${f(finalOp)}"${clipAttr}>
        ${clipDef}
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
  function renderHandGripCap(rig, state, char, slotName) {
    const side = slotName === "handL" ? "L" : "R";
    const armSolved = side === "L" ? rig.armL : rig.armR;
    const armCfg = side === "L" ? state.armL : state.armR;
    if (!armSolved || !armCfg) return "";
    const pal = char.palette;
    const inkW = char.style.inkWidth;
    const scale = rig.scale || 1;
    const pose = armCfg.handPose || "fist";
    const foreAngle = armSolved.foreAngle;
    const cosA = Math.cos(foreAngle * DEG);
    const flipY = (pose === "shake" || armCfg.uprightHand || armCfg.ikAnchor === "palm") ? (cosA < 0 ? -1 : 1) : (side === "L" ? -1 : 1);
    const anchorX = armSolved.wrist.x + cosA * 2 * scale;
    const anchorY = armSolved.wrist.y + Math.sin(foreAngle * DEG) * 2 * scale;

    let capPaths = "";
    if (pose === "shake") {
      capPaths = `
        <path d="M 7 -6 C 13 -12, 20 -11, 21 -6 C 19 -3, 13 -3, 8 -4"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.84)}" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M 14 -1 C 21 -3, 27 0, 27 5 C 26 10, 20 12, 13 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.84)}" stroke-linejoin="round" />
        <path d="M 16 4 L 24 4 M 15 8 L 22 8" fill="none" stroke="${pal.ink}" stroke-width="${f(inkW * 0.62)}" stroke-linecap="round" opacity="0.6" />
      `;
    } else if (pose === "open" || pose === "relaxed") {
      capPaths = `
        <path d="M 10 -6 C 17 -10, 25 -8, 27 -2 C 28 3, 22 6, 15 4"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.88)}" stroke-linecap="round" stroke-linejoin="round" />
        <path d="M 13 6 C 20 7, 26 9, 25 13 C 24 17, 17 17, 11 13"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.85)}" stroke-linecap="round" stroke-linejoin="round" />
      `;
    } else {
      capPaths = `
        <path d="M 13 -12 C 21 -14, 30 -11, 31 -4 C 31 0, 25 2, 16 1 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.86)}" stroke-linejoin="round" />
        <path d="M 14 -2 C 23 -3, 32 -1, 32 5 C 32 9, 24 11, 16 9 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.86)}" stroke-linejoin="round" />
        <path d="M 13 7 C 21 7, 29 9, 28 14 C 27 18, 20 19, 13 15 Z"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.86)}" stroke-linejoin="round" />
        <path d="M 8 -5 C 16 -10, 24 -8, 27 -2 C 28 2, 23 6, 16 4"
              fill="${pal.skin}" stroke="${pal.ink}" stroke-width="${f(inkW * 0.9)}" stroke-linecap="round" stroke-linejoin="round" />
      `;
    }
    return `
      <g transform="translate(${f(anchorX)}, ${f(anchorY)}) rotate(${f(foreAngle)}) scale(${f(scale)}, ${f(scale * flipY)})" filter="url(#inkBleed)">
        ${capPaths}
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
    else if (mode === "handshake") cycleDur = (2 * Math.PI) / (5.2 * spd);
    else if (mode === "jump") cycleDur = (2 * Math.PI) / (4.5 * spd);
    else if (mode === "rageShake") cycleDur = (4 * Math.PI) / (12 * spd);
    const fps = 18;
    const totalFrames = Math.round(clamp(cycleDur * fps, 12, 50));
    const delayCs = Math.max(3, Math.round((cycleDur / totalFrames) * 100));
    return { mode, cycleDur, totalFrames, delayCs };
  }

  const SLIDER_GROUPS = [
    {
      title: "Root & Torso",
      selects: [
        { path: "character", label: "Character", options: ["artist", "student", "professor", "detective", "bot"] },
        { path: "armR.prop", label: "Right Hand Prop", options: ["none", "magnifying_glass", "book", "pointer", "coffee", "phone"] }
      ],
      items: [
        { path: "root.x", label: "Root X", min: -50, max: 450, step: 1 },
        { path: "root.y", label: "Root Y", min: 150, max: 460, step: 1 },
        { path: "root.rotation", label: "Whole Rotation", min: -180, max: 180, step: 1 },
        { path: "root.scale", label: "Scale", min: 0.4, max: 1.5, step: 0.02 },
        { path: "torso.lean", label: "Torso Lean", min: -45, max: 45, step: 1 },
        { path: "torso.turn", label: "Torso 360° Turn", min: -2, max: 2, step: 0.02 },
        { path: "head.tilt", label: "Head Tilt", min: -40, max: 40, step: 1 },
        { path: "head.turn", label: "Head 360° Turn", min: -2, max: 2, step: 0.02 },
        { path: "head.pitch", label: "Head Look Up/Dn", min: -1, max: 1, step: 0.02 }
      ]
    },
    {
      title: "Face & Expression",
      items: [
        { path: "face.browAnger", label: "Brow Anger", min: -1, max: 1, step: 0.05 },
        { path: "face.eyeOpenL", label: "Eye Open L", min: 0, max: 1.35, step: 0.05 },
        { path: "face.eyeOpenR", label: "Eye Open R", min: 0, max: 1.35, step: 0.05 },
        { path: "face.eyeSquint", label: "Eye Squint", min: 0, max: 1, step: 0.05 },
        { path: "face.mouthOpen", label: "Mouth Open", min: 0, max: 1, step: 0.02 },
        { path: "face.mouthCurve", label: "Mouth Curve", min: -1, max: 1, step: 0.05 },
        { path: "face.sweatDrops", label: "Sweat Drops", min: 0, max: 1, step: 0.05 }
      ]
    },
    {
      title: "Arms & Animation",
      selects: [
        { path: "armL.handPose", label: "Left Hand", options: ["hip", "fist", "open", "point", "relaxed", "shake"] },
        { path: "armR.handPose", label: "Right Hand", options: ["fist", "open", "point", "hip", "relaxed", "shake"] },
        { path: "animation.mode", label: "Anim Mode", options: ["none", "walk", "run", "laugh", "breathe", "wave", "lookAround", "handshake", "jump", "rageShake"] }
      ],
      items: [
        { path: "armL.shoulderAngle", label: "L Shoulder", min: -180, max: 180, step: 1 },
        { path: "armL.elbowAngle", label: "L Elbow", min: -150, max: 150, step: 1 },
        { path: "armR.shoulderAngle", label: "R Shoulder", min: -180, max: 180, step: 1 },
        { path: "armR.elbowAngle", label: "R Elbow", min: -150, max: 150, step: 1 },
        { path: "scene.camera.zoom", label: "Camera Zoom", min: 0.45, max: 1.8, step: 0.02 }
      ]
    }
  ];

  function renderSingleArm(rig, state, char, slotName) {
    const side = slotName === "armL" ? "L" : "R";
    const armSolved = side === "L" ? rig.armL : rig.armR;
    const armCfg = side === "L" ? state.armL : state.armR;
    if (!armSolved || !armCfg) return "";
    const animMode = state.animation?.mode || "none";
    const isSil = Boolean(state.silhouette);
    const torsoBackBlend = rig.torsoBackBlend || 0;
    const handSide = torsoBackBlend > 0.45 ? (side === "L" ? "R" : "L") : side;
    return renderArm(armSolved, armCfg, side, rig.scale || 1, char, animMode, isSil, handSide, true, torsoBackBlend > 0.5, rig.chestPos.x);
  }

  C.registerFamily("character", {
    label: "Characters (Bipeds)",
    blueprintKey: "character",
    defaultBlueprint: "student",
    defaultPreset: "idle",
    defaultState: BASE_STATE,
    blueprints: CHARACTERS,
    presets: PRESETS,
    sliderGroups: SLIDER_GROUPS,
    resolveBlueprint,
    createSpringState,
    applyAnimation,
    solve,
    render,
    renderSingleArm,
    renderHandGripCap,
    renderOverlay,
    getCycleSpec
  });
})();