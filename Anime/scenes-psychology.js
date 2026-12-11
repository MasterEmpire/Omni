(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  C.registerMoviePreset("psychologyMasterclass", {
    name: "Movie: Psychology 101 (13 Scenes)",
    state: {
      title: "Psychology 101 Amharic",
      aspect: "9:16",
      scenes: [
        // SCENE 1: The Hook & The Anchor Case
        {
          id: "s1_hook",
          name: "1. The Hook",
          duration: 6.5,
          mood: "warm_dorm",
          lighting: { vignette: 0.34, spotlight: { x: 195, y: 310, r: 175, intensity: 0.45 } },
          particles: { preset: "zzz", count: 8 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 325, zoom: 0.86 },
              { at: 1, x: 195, y: 295, zoom: 0.96, ease: "easeOut" }
            ]
          },
          captions: [
            { from: 0.2, to: 3.3, text: "አንድ ተማሪ ዶርም ውስጥ ተኝቶ ውሎ ፈተና ቢጥለው...", style: "kinetic", y: 585 },
            { from: 3.3, to: 6.3, text: "11 የሳይኮሎጂ መነጽሮች ፍጹም በተለያየ መንገድ ያዩታል!", style: "kinetic", y: 585, accent: "#E09248" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            { id: "bed_1", family: "prop", blueprint: "dorm_bed", preset: "calm", root: { x: 195, y: 444, scale: 0.95 }, z: 1 },
            {
              id: "hero_1", family: "character", character: "student", preset: "sleeping",
              root: { x: 185, y: 392, rotation: -86, scale: 0.80 },
              cues: [{ at: 3.4, patch: { face: { eyeOpenL: 0.9, eyeOpenR: 0.9, sweatDrops: 1.0, mouthCurve: -0.7 } }, tween: 0.3 }],
              z: 2
            },
            {
              id: "worry_1", family: "explainer", blueprint: "bubble", preset: "float",
              enter: { type: "fade", delay: 0.5, duration: 0.45 },
              root: { x: 112, y: 175, scale: 0.84 },
              content: { text: "ምን እየሆነብኝ ነው?", bubbleStyle: "thought", tailDir: "right" },
              z: 3
            },
            {
              id: "grade_1", family: "explainer", blueprint: "icon", preset: "pulse",
              enter: { type: "pop", delay: 1.2, duration: 0.4 },
              behaviors: [{ type: "pulseGlow", color: "#E8544A", r: 48 }],
              root: { x: 298, y: 175, scale: 0.82 },
              content: { iconType: "chart", accentColor: "#E8544A" },
              z: 3
            }
          ]
        },

        // SCENE 2: 1879 — Structuralism & Introspection
        {
          id: "s2_structuralism",
          name: "2. Structuralism",
          duration: 6.5,
          mood: "blueprint",
          transition: { type: "slideLeft", duration: 0.5 },
          particles: { preset: "stars", count: 14 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 310, zoom: 0.90 },
              { at: 1, x: 210, y: 280, zoom: 1.0 }
            ]
          },
          captions: [
            { from: 0.1, to: 2.5, text: "1879 — Structuralism", subtext: "Wilhelm Wundt · Introspection", style: "title", y: 86, accent: "#5CE1E6" },
            { from: 0.3, to: 6.2, text: "አእምሮ ከ Sensations፣ Feelings እና Images የተገነባ ነው አሉ።", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "wundt_2", family: "character", character: "professor", preset: "pointing",
              enter: { type: "slideRight", duration: 0.45 },
              armR: { prop: "magnifying_glass", handPose: "point", shoulderAngle: -28, elbowAngle: -10 },
              root: { x: 74, y: 318, scale: 0.82 },
              z: 3
            },
            { id: "bench_2", family: "prop", blueprint: "bench", preset: "static", root: { x: 278, y: 444, scale: 0.58 }, z: 1 },
            {
              id: "hero_2", family: "character", character: "student", preset: "sitting",
              root: { x: 278, y: 344, scale: 0.82 },
              scene: { prop: "none" },
              z: 2
            },
            {
              id: "mind_blocks", family: "explainer", blueprint: "kitbash", preset: "float",
              enter: { type: "assemble", delay: 0.6, duration: 0.9, color: "#5CE1E6" },
              behaviors: [{ type: "highlightBox", width: 132, height: 56, color: "#5CE1E6" }],
              root: { x: 266, y: 152, scale: 0.95 },
              content: {
                parts: [
                  { shape: "box", x: -40, y: 0, w: 30, h: 30, color: "#F2C864", label: "S", pulse: 0.05 },
                  { shape: "box", x: 0, y: 0, w: 30, h: 30, color: "#6BB5CA", label: "F", pulse: 0.05 },
                  { shape: "box", x: 40, y: 0, w: 30, h: 30, color: "#E38B96", label: "I", pulse: 0.05 }
                ]
              },
              z: 3
            }
          ]
        },

        // SCENE 3: Functionalism & Stream of Consciousness
        {
          id: "s3_functionalism",
          name: "3. Functionalism",
          duration: 6.0,
          mood: "paper",
          transition: { type: "whipPan", duration: 0.45 },
          particles: { preset: "dust", count: 16 },
          camera: { x: 195, y: 305, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.3, text: "Functionalism", subtext: "William James · Stream of Consciousness", style: "title", y: 86 },
            { from: 0.3, to: 5.7, text: "ዋናው ጥያቄ አእምሮ ምን እንደሆነ ሳይሆን ምን ይሠራል ነው!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "james_3", family: "character", character: "detective", preset: "waving",
              characterOverrides: { style: { hatStyle: "fedora", outfitStyle: "labcoat" } },
              root: { x: 72, y: 320, scale: 0.80 },
              z: 2
            },
            {
              id: "hero_3", family: "character", character: "student", preset: "walking",
              root: { x: 248, y: 310, scale: 0.84 },
              z: 3
            },
            {
              id: "gear_3", family: "explainer", blueprint: "icon", preset: "spin",
              behaviors: [{ type: "pulseGlow", color: "#E09248", r: 52 }],
              root: { x: 224, y: 150, scale: 0.92 },
              content: { iconType: "gear" },
              z: 4
            },
            {
              id: "arrow_3", family: "explainer", blueprint: "arrow", preset: "pulse",
              enter: { type: "slideRight", delay: 0.6, duration: 0.4 },
              root: { x: 320, y: 150, scale: 0.72 },
              content: { arrowDir: "right", text: "ADAPT" },
              z: 4
            }
          ]
        },

        // SCENE 4: Gestalt — The Whole Melody
        {
          id: "s4_gestalt",
          name: "4. Gestalt",
          duration: 6.5,
          mood: "sunrise",
          transition: { type: "zoom", duration: 0.5 },
          particles: { preset: "notes", count: 18 },
          camera: { x: 195, y: 298, zoom: 0.92 },
          captions: [
            { from: 0.1, to: 2.3, text: "Gestalt Psychology", subtext: "The Whole > Sum of Parts", style: "title", y: 86 },
            { from: 0.3, to: 6.2, text: "ሙሉው ነገር ከክፍሎቹ ድምር ይበልጣል — ልክ እንደ አንድ ዘፈን!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "parts_4", family: "explainer", blueprint: "kitbash", preset: "float",
              enter: { type: "assemble", duration: 1.2, color: "#F5C85C" },
              root: { x: 108, y: 175, scale: 0.90 },
              content: {
                parts: [
                  { shape: "triangle", x: -24, y: -12, r: 12, color: "#E09248" },
                  { shape: "circle", x: 14, y: -16, r: 10, color: "#6BB5CA" },
                  { shape: "star", x: 0, y: 18, color: "#F2C864" }
                ]
              },
              z: 3
            },
            {
              id: "arrow_4", family: "explainer", blueprint: "arrow", preset: "pulse",
              root: { x: 195, y: 175, scale: 0.62 },
              content: { arrowDir: "right" },
              z: 3
            },
            {
              id: "puzzle_4", family: "explainer", blueprint: "icon", preset: "pop",
              enter: { type: "pop", delay: 0.8, duration: 0.45 },
              behaviors: [{ type: "pulseGlow", color: "#FFE885", r: 60 }],
              root: { x: 282, y: 175, scale: 1.05 },
              content: { iconType: "puzzle" },
              z: 3
            },
            {
              id: "hero_4", family: "character", character: "student", preset: "thinking",
              legL: { fadeBottom: false }, legR: { fadeBottom: false },
              cues: [{ at: 2.5, patch: { preset: "laughing" }, tween: 0.4 }],
              root: { x: 195, y: 318, scale: 0.88 },
              z: 2
            }
          ]
        },

        // SCENE 5: Behaviorism — Out with the Ghost, In with Action
        {
          id: "s5_behaviorism",
          name: "5. Behaviorism",
          duration: 6.5,
          mood: "tension",
          transition: { type: "slideLeft", duration: 0.45 },
          particles: { preset: "sparks", count: 14, color: "#E8544A" },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 305, zoom: 0.90, shake: 0 },
              { at: 0.22, x: 195, y: 305, zoom: 0.94, shake: 0.8 },
              { at: 0.45, x: 195, y: 305, zoom: 0.92, shake: 0 }
            ]
          },
          captions: [
            { from: 0.1, to: 2.3, text: "Behaviorism", subtext: "John B. Watson · Overt Behavior", style: "title", y: 86, accent: "#E8544A" },
            { from: 0.3, to: 6.2, text: "ውስጣዊ ንቃትን ተዉት፤ በዓይን የሚታየውን ባህሪ ብቻ ተመልከቱ!", style: "kinetic", y: 585, accent: "#E8544A" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "watson_5", family: "character", character: "detective", preset: "angry",
              legL: { fadeBottom: false }, legR: { fadeBottom: false },
              root: { x: 88, y: 325, scale: 0.86 },
              z: 2
            },
            {
              id: "hero_5", family: "character", character: "student", preset: "running",
              root: { x: 266, y: 306, scale: 0.84 },
              z: 2
            },
            {
              id: "slash_mind", family: "explainer", blueprint: "bubble", preset: "static",
              behaviors: [{ type: "slashX", at: 1.2, size: 36, color: "#E8544A" }],
              root: { x: 266, y: 145, scale: 0.82 },
              content: { text: "Consciousness?", bubbleStyle: "thought", tailDir: "left" },
              z: 4
            },
            {
              id: "check_5", family: "explainer", blueprint: "icon", preset: "pulse",
              enter: { type: "pop", delay: 1.8, duration: 0.4 },
              root: { x: 332, y: 350, scale: 0.78 },
              content: { iconType: "check" },
              z: 4
            }
          ]
        },

        // SCENE 6: Psychoanalysis — The Unconscious Iceberg
        {
          id: "s6_psychoanalysis",
          name: "6. Psychoanalysis",
          duration: 7.0,
          mood: "underwater",
          waterY: 288,
          transition: { type: "crossfade", duration: 0.65 },
          particles: { preset: "bubbles", count: 22 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 260, zoom: 0.94 },
              { at: 1, x: 195, y: 355, zoom: 0.92, ease: "easeInOut" }
            ]
          },
          captions: [
            { from: 0.1, to: 2.4, text: "Psychoanalysis", subtext: "Sigmund Freud · Unconscious Iceberg", style: "title", y: 86, accent: "#7FE3F5" },
            { from: 0.3, to: 6.7, text: "ንቁው አእምሯችን የበረዶ ግግር ጫፍ ብቻ ነው፤ ዋናው ከውኃው በታች ያለው ነው!", style: "kinetic", y: 585, accent: "#7FE3F5" }
          ],
          scene: { showGroundLine: false, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "pier_6", family: "explainer", blueprint: "kitbash", preset: "static",
              root: { x: 64, y: 300, scale: 1.0 },
              content: {
                parts: [
                  { shape: "box", x: 0, y: 0, w: 120, h: 16, color: "#785D4E" },
                  { shape: "box", x: -24, y: 56, w: 12, h: 100, color: "#523E33" },
                  { shape: "box", x: 24, y: 56, w: 12, h: 100, color: "#523E33" }
                ]
              },
              z: 2
            },
            {
              id: "freud_6", family: "character", character: "professor", preset: "thinking",
              legL: { fadeBottom: false }, legR: { fadeBottom: false },
              root: { x: 72, y: 192, scale: 0.72 },
              z: 3
            },
            {
              id: "iceberg_6", family: "prop", blueprint: "iceberg", preset: "calm",
              root: { x: 248, y: 372, scale: 1.08 },
              z: 2
            },
            {
              id: "drive_6", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#7FE3F5", r: 48 }, { type: "float", amp: 6 }],
              root: { x: 248, y: 416, scale: 0.76 },
              content: { iconType: "lightning" },
              z: 4
            },
            {
              id: "uncon_lbl", family: "explainer", blueprint: "formula", preset: "static",
              enter: { type: "fade", delay: 1.8, duration: 0.5 },
              root: { x: 248, y: 486, scale: 0.78 },
              content: { text: "UNCONSCIOUS MIND" },
              z: 5
            }
          ]
        },

        // SCENE 7: Psychodynamic — Echoes of Childhood
        {
          id: "s7_psychodynamic",
          name: "7. Psychodynamic",
          duration: 6.0,
          mood: "noir",
          transition: { type: "crossfade", duration: 0.6 },
          lighting: { darkness: 0.45, spotlight: { x: 195, y: 300, r: 170, intensity: 0.65 } },
          particles: { preset: "dust", count: 14 },
          camera: { x: 195, y: 310, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.3, text: "1. Psychodynamic Perspective", style: "title", y: 86, accent: "#8FB8DE" },
            { from: 0.3, to: 5.7, text: "ያልተፈቱ የልጅነት ስሜቶች እና ፍርሃቶች ዛሬም ድርጊታችንን ይመራሉ።", style: "kinetic", y: 585, accent: "#8FB8DE" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            { id: "couch_7", family: "prop", blueprint: "couch", preset: "calm", root: { x: 195, y: 444, scale: 1.05 }, z: 1 },
            {
              id: "child_shadow_7", family: "character", character: "student", preset: "anxious",
              silhouette: true, silhouetteColor: "#2C334A", silhouetteOpacity: 0.65,
              enter: { type: "fade", delay: 0.6, duration: 0.8 },
              behaviors: [{ type: "float", amp: 5, speed: 1.6 }],
              root: { x: 118, y: 312, scale: 0.66 },
              z: 2
            },
            {
              id: "hero_7", family: "character", character: "student", preset: "sitting",
              scene: { prop: "none" },
              torso: { lean: 4 },
              legL: { mode: "ik", targetX: 256, targetY: 428, fadeBottom: false },
              legR: { mode: "ik", targetX: 242, targetY: 428, fadeBottom: false },
              root: { x: 206, y: 344, scale: 0.84 },
              z: 3
            },
            {
              id: "lock_7", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#8FB8DE", r: 46 }],
              root: { x: 298, y: 178, scale: 0.84 },
              content: { iconType: "lock" },
              z: 4
            }
          ]
        },

        // SCENE 8: Behavioral Perspective — The Black Box
        {
          id: "s8_behavioral",
          name: "8. Behavioral Box",
          duration: 6.0,
          mood: "blueprint",
          transition: { type: "slideUp", duration: 0.5 },
          particles: { preset: "stars", count: 12 },
          camera: { x: 195, y: 305, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.3, text: "2. Behavioral Perspective", subtext: "The Black Box Approach", style: "title", y: 86, accent: "#5CE1E6" },
            { from: 0.3, to: 5.7, text: "አእምሮ እንደ ተዘጋ ጥቁር ሣጥን ነው፤ Input እና Output ብቻ እዩ!", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_8", family: "character", character: "student", preset: "idle",
              clipBottomY: 310,
              root: { x: 195, y: 344, scale: 0.84 },
              z: 1
            },
            {
              id: "cube_8", family: "prop", blueprint: "black_box", preset: "calm",
              enter: { type: "drop", duration: 0.6 },
              props: { label: "BLACK BOX" },
              root: { x: 195, y: 346, scale: 1.08 },
              z: 3
            },
            {
              id: "in_arrow_8", family: "explainer", blueprint: "arrow", preset: "pulse",
              enter: { type: "slideRight", delay: 0.5, duration: 0.45 },
              root: { x: 66, y: 268, scale: 0.76 },
              content: { arrowDir: "right", text: "INPUT" },
              z: 4
            },
            {
              id: "out_arrow_8", family: "explainer", blueprint: "arrow", preset: "pulse",
              enter: { type: "slideRight", delay: 1.1, duration: 0.45 },
              root: { x: 324, y: 268, scale: 0.76 },
              content: { arrowDir: "right", text: "OUTPUT" },
              z: 4
            }
          ]
        },

        // SCENE 9: Humanistic — Breaking Free & Self-Actualization
        {
          id: "s9_humanistic",
          name: "9. Humanistic",
          duration: 6.5,
          mood: "sunrise",
          transition: { type: "zoom", duration: 0.5 },
          particles: { preset: "confetti", count: 22 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 315, zoom: 0.88 },
              { at: 1, x: 195, y: 278, zoom: 0.96, ease: "easeOut" }
            ]
          },
          captions: [
            { from: 0.1, to: 2.2, text: "3. Humanistic Perspective", subtext: "Free Will & Self-Actualization", style: "title", y: 86 },
            { from: 0.3, to: 6.2, text: "ሰው ሮቦት አይደለም! Free will አለው፤ ወደ ሙሉ አቅሙ ይተጋል።", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_9", family: "character", character: "student", preset: "anxious",
              cues: [{ at: 1.45, patch: { preset: "triumph" }, tween: 0.45 }],
              root: { x: 195, y: 314, scale: 0.90 },
              z: 2
            },
            {
              id: "cage_9", family: "prop", blueprint: "cage", preset: "static",
              behaviors: [{ type: "shatter", at: 1.4, duration: 1.1, color: "#5C6470", count: 16 }],
              root: { x: 195, y: 444, scale: 1.04 },
              z: 4
            },
            {
              id: "trophy_9", family: "explainer", blueprint: "icon", preset: "pop",
              enter: { type: "pop", delay: 1.7, duration: 0.45 },
              behaviors: [{ type: "pulseGlow", color: "#FFE885", r: 58 }],
              root: { x: 195, y: 128, scale: 0.94 },
              content: { iconType: "trophy" },
              z: 5
            }
          ]
        },

        // SCENE 10: Cognitive — Thoughts Drive Emotion
        {
          id: "s10_cognitive",
          name: "10. Cognitive",
          duration: 6.5,
          mood: "mind_space",
          transition: { type: "crossfade", duration: 0.55 },
          particles: { preset: "stars", count: 20 },
          camera: { x: 195, y: 305, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.3, text: "4. Cognitive Perspective", style: "title", y: 86, accent: "#A48BF5" },
            { from: 0.3, to: 6.2, text: "ስሜታችንን የሚወስነው የደረሰብን ነገር ሳይሆን የሰጠነው ትርጓሜ ነው!", style: "kinetic", y: 585, accent: "#A48BF5" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_10", family: "character", character: "student", preset: "thinking",
              legL: { fadeBottom: false }, legR: { fadeBottom: false },
              cues: [{ at: 3.3, patch: { preset: "laughing" }, tween: 0.45 }],
              root: { x: 118, y: 320, scale: 0.88 },
              z: 2
            },
            {
              id: "brain_10", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#F5A3B7", r: 58 }],
              root: { x: 274, y: 248, scale: 1.08 },
              content: { iconType: "brain" },
              z: 3
            },
            {
              id: "neg_10", family: "explainer", blueprint: "bubble", preset: "float",
              exit: { type: "fade", duration: 0.3 },
              behaviors: [{ type: "slashX", at: 2.5, size: 28, color: "#E8544A" }],
              root: { x: 274, y: 145, scale: 0.84 },
              content: { text: "እኔ ደካማ ነኝ...", bubbleStyle: "thought", tailDir: "left", bgColor: "#FFD9DC" },
              z: 4
            },
            {
              id: "pos_10", family: "explainer", blueprint: "bubble", preset: "pop",
              enter: { type: "pop", delay: 3.2, duration: 0.4 },
              root: { x: 274, y: 145, scale: 0.90 },
              content: { text: "እችላለሁ!", bubbleStyle: "shout", bgColor: "#D8F5DC" },
              z: 5
            }
          ]
        },

        // SCENE 11: Biological — Neurotransmitters & Brain Hardware
        {
          id: "s11_biological",
          name: "11. Biological",
          duration: 6.5,
          mood: "blueprint",
          transition: { type: "whipPan", duration: 0.45 },
          particles: { preset: "sparks", count: 16, color: "#5CE1E6" },
          camera: { x: 195, y: 305, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.3, text: "5. Biological Perspective", style: "title", y: 86, accent: "#5CE1E6" },
            { from: 0.3, to: 6.2, text: "አንጎላችን፣ ጀነቲክስ እና neurotransmitters ባህሪያችንን ይቀርጻሉ።", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_11", family: "character", character: "student", preset: "lookAround",
              behaviors: [{ type: "scanBeam", height: 220, width: 110, speed: 1.4, color: "#5CE1E6" }],
              root: { x: 112, y: 318, scale: 0.88 },
              z: 2
            },
            {
              id: "dna_11", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#5CE1E6", r: 52 }],
              root: { x: 278, y: 175, scale: 1.05 },
              content: { iconType: "dna" },
              z: 3
            },
            {
              id: "pill_11", family: "explainer", blueprint: "icon", preset: "float",
              root: { x: 278, y: 295, scale: 0.88 },
              content: { iconType: "pill" },
              z: 3
            },
            {
              id: "meter_11", family: "explainer", blueprint: "meter", preset: "static",
              enter: { type: "slideLeft", delay: 0.5, duration: 0.45 },
              root: { x: 266, y: 392, scale: 0.88 },
              content: { label: "SEROTONIN / DOPAMINE", value: 0.42, accentColor: "#5CE1E6" },
              z: 4
            }
          ]
        },

        // SCENE 12: Socio-Cultural — The Fish and the Water
        {
          id: "s12_sociocultural",
          name: "12. Socio-Cultural",
          duration: 6.5,
          mood: "noir",
          transition: { type: "slideLeft", duration: 0.5 },
          particles: { preset: "rain", count: 24 },
          camera: { x: 195, y: 305, zoom: 0.88 },
          captions: [
            { from: 0.1, to: 2.3, text: "6. Socio-Cultural Perspective", style: "title", y: 86, accent: "#6BB5CA" },
            { from: 0.3, to: 6.2, text: "ዓሳ ያለ ውኃ እንደማይኖር ሁሉ፤ ሰውም ከባህሉ ተጽዕኖ ውጭ አይታይም።", style: "kinetic", y: 585, accent: "#6BB5CA" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            { id: "bench_12", family: "prop", blueprint: "bench", preset: "static", root: { x: 195, y: 444, scale: 0.62 }, z: 2 },
            {
              id: "hero_12", family: "character", character: "student", preset: "sitting",
              scene: { prop: "none" },
              root: { x: 195, y: 344, scale: 0.84 },
              z: 3
            },
            {
              id: "peer_12_l", family: "character", character: "detective", preset: "pointing",
              silhouette: true, silhouetteColor: "#252A38", silhouetteOpacity: 0.72,
              enter: { type: "slideRight", duration: 0.5 },
              root: { x: 74, y: 318, scale: 0.82 },
              z: 2
            },
            {
              id: "peer_12_r", family: "character", character: "artist", preset: "angry",
              silhouette: true, silhouetteColor: "#252A38", silhouetteOpacity: 0.72,
              torso: { turn: -0.45 }, head: { turn: -0.5 },
              legL: { fadeBottom: false }, legR: { fadeBottom: false },
              enter: { type: "slideLeft", duration: 0.5 },
              root: { x: 318, y: 322, scale: 0.82 },
              z: 2
            },
            {
              id: "world_12", family: "explainer", blueprint: "icon", preset: "float",
              behaviors: [{ type: "pulseGlow", color: "#6BB5CA", r: 54 }],
              root: { x: 195, y: 158, scale: 0.96 },
              content: { iconType: "earth" },
              z: 4
            }
          ]
        },

        // SCENE 13: Climax & Synthesis — The Complete Picture
        {
          id: "s13_climax",
          name: "13. Synthesis",
          duration: 7.5,
          mood: "mind_space",
          transition: { type: "zoom", duration: 0.6 },
          lighting: { vignette: 0.25, spotlight: { x: 195, y: 290, r: 200, intensity: 0.6 } },
          particles: { preset: "stars", count: 28 },
          camera: {
            keyframes: [
              { at: 0, x: 195, y: 295, zoom: 1.04 },
              { at: 1, x: 195, y: 285, zoom: 0.86, ease: "easeOut" }
            ]
          },
          captions: [
            { from: 0.2, to: 3.6, text: "አሁን ሙሉውን ስዕል አንድ ላይ አምጡት!", style: "bold_pop", y: 555 },
            { from: 3.6, to: 7.3, text: "በስድስቱ መነጽሮች አንድን ሙሉ ሰው እንረዳለን — ሳይኮሎጂ ማለት ይኸው ነው!", style: "kinetic", y: 585, accent: "#F5C85C" }
          ],
          scene: { showGroundLine: true, groundY: 444, motionLines: "none" },
          objects: [
            {
              id: "hero_13", family: "character", character: "student", preset: "triumph",
              characterOverrides: { style: { glasses: "shades" } },
              behaviors: [{ type: "pulseGlow", color: "#F5C85C", r: 78, intensity: 0.75 }],
              root: { x: 195, y: 316, scale: 0.95 },
              z: 3
            },
            {
              id: "orb_1", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 252, rx: 126, ry: 95, speed: 0.85, startAngle: 0 }],
              root: { x: 195, y: 252, scale: 0.62 }, content: { iconType: "lock" }, z: 4
            },
            {
              id: "orb_2", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 252, rx: 126, ry: 95, speed: 0.85, startAngle: 60 }],
              root: { x: 195, y: 252, scale: 0.62 }, content: { iconType: "target" }, z: 4
            },
            {
              id: "orb_3", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 252, rx: 126, ry: 95, speed: 0.85, startAngle: 120 }],
              root: { x: 195, y: 252, scale: 0.62 }, content: { iconType: "star" }, z: 4
            },
            {
              id: "orb_4", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 252, rx: 126, ry: 95, speed: 0.85, startAngle: 180 }],
              root: { x: 195, y: 252, scale: 0.62 }, content: { iconType: "brain" }, z: 4
            },
            {
              id: "orb_5", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 252, rx: 126, ry: 95, speed: 0.85, startAngle: 240 }],
              root: { x: 195, y: 252, scale: 0.62 }, content: { iconType: "dna" }, z: 4
            },
            {
              id: "orb_6", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 252, rx: 126, ry: 95, speed: 0.85, startAngle: 300 }],
              root: { x: 195, y: 252, scale: 0.62 }, content: { iconType: "earth" }, z: 4
            }
          ]
        }
      ]
    }
  });
})();