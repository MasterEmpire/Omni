(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  C.registerMoviePreset("psychologyMasterclass", {
    name: "Movie: Psychology 101 (14 Beats)",
    state: {
      title: "Psychology 101 Amharic",
      aspect: "9:16",
      scenes: [
        // -------------------------------------------------------------
        // ACT 1: THE ANCHOR CASE
        // -------------------------------------------------------------
        // Beat 1.1: ተኝቶ የዋለው ተማሪ
        {
          id: "beat_1_1",
          name: "1.1 The Sleeping Student",
          duration: 4.5,
          mood: "warm_dorm",
          lighting: { vignette: 0.32, spotlight: { x: 195, y: 310, r: 175, intensity: 0.45 } },
          particles: { preset: "zzz", count: 10 },
          camera: { keyframes: [{ at: 0, x: 195, y: 320, zoom: 0.88 }, { at: 1, x: 195, y: 300, zoom: 0.95 }] },
          captions: [{ from: 0.2, to: 4.2, text: "አንድ ሰው ዶርም ውስጥ ተኝቶ ውሎ...", style: "kinetic", y: 585 }],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            { id: "bed_1", family: "prop", blueprint: "dorm_bed", preset: "calm", root: { x: 195, y: 444, scale: 0.96 }, z: 1 },
            {
              id: "student_sleep", family: "character", character: "student", preset: "lying",
              attachTo: "bed_1", attachSlot: "lying",
              root: { scale: 0.82 },
              z: 2
            }
          ]
        },

        // Beat 1.2: ግጭት በዶርም
        {
          id: "beat_1_2",
          name: "1.2 Dorm Conflict",
          duration: 4.5,
          mood: "tension",
          transition: { type: "cut" },
          particles: { preset: "sparks", count: 14, color: "#E8544A" },
          camera: { keyframes: [{ at: 0, x: 195, y: 305, zoom: 0.90, shake: 0 }, { at: 0.3, x: 195, y: 305, zoom: 0.94, shake: 0.8 }, { at: 1, x: 195, y: 305, zoom: 0.92, shake: 0 }] },
          captions: [{ from: 0.2, to: 4.2, text: "...ከጓደኞቹ ጋር መጋጨት ቢጀምር...", style: "bold_pop", y: 565, accent: "#E8544A" }],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "student_angry", family: "character", character: "student", preset: "angry",
              torso: { turn: 0.6 }, head: { turn: 0.65 },
              root: { x: 130, y: 314, scale: 0.85 }, z: 2
            },
            {
              id: "peer_angry", family: "character", character: "detective", preset: "angry",
              torso: { turn: -0.6 }, head: { turn: -0.65 },
              enter: { type: "slideLeft", duration: 0.35 },
              root: { x: 260, y: 314, scale: 0.85 }, z: 2
            },
            {
              id: "conflict_bolt", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#E8544A", r: 52 }],
              root: { x: 195, y: 240, scale: 0.88 },
              content: { iconType: "lightning", accentColor: "#E8544A" }, z: 3
            }
          ]
        },

        // Beat 1.3 & 1.4: የፈተና ወረቀቱና የመነጽሮቹ መምጣት
        {
          id: "beat_1_3",
          name: "1.3 Exam Drop & Lenses",
          duration: 6.5,
          mood: "noir",
          transition: { type: "crossfade", duration: 0.5 },
          lighting: { darkness: 0.35, spotlight: { x: 195, y: 330, r: 180, intensity: 0.65 } },
          camera: { keyframes: [{ at: 0, x: 195, y: 320, zoom: 0.94 }, { at: 0.5, x: 195, y: 310, zoom: 0.75, ease: "easeInOut" }] },
          captions: [
            { from: 0.2, to: 2.8, text: "...ፈተና ቢጥለው፣ ምክንያቱ ምንድን ነው?", style: "kinetic", y: 585 },
            { from: 2.8, to: 6.2, text: "5ቱ የቀድሞ Schools እና 6ቱ ዘመናዊ Perspectives ፍጹም በተለያየ መነጽር ያዩታል!", style: "title", y: 88, accent: "#E09248" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "student_despair", family: "character", character: "student", preset: "sitting",
              torso: { lean: 8 }, head: { tilt: 8, pitch: -0.2 },
              face: { browAnger: -0.5, mouthCurve: -0.85, eyeSquint: 0.8, sweatDrops: 1.0 },
              armL: { shoulderAngle: 118, elbowAngle: -124, handPose: "fist" },
              armR: { shoulderAngle: 62, elbowAngle: 124, handPose: "fist" },
              root: { x: 195, y: 350, scale: 0.84 }, z: 2
            },
            {
              id: "exam_paper", family: "explainer", blueprint: "board", preset: "static",
              enter: { type: "drop", duration: 0.65, delay: 0.4 },
              root: { x: 278, y: 395, scale: 0.52 },
              content: { boardStyle: "card", title: "GRADE: F", lines: ["Math: 38%", "Physics: 41%"], accentColor: "#E8544A" }, z: 3
            },
            {
              id: "lens_semicircle", family: "explainer", blueprint: "kitbash", preset: "pulse",
              enter: { type: "assemble", delay: 3.2, duration: 0.9, color: "#E09248" },
              root: { x: 195, y: 310, scale: 0.95 },
              content: {
                parts: [
                  { shape: "circle", x: -110, y: -20, r: 16, color: "#6BB5CA", label: "1" },
                  { shape: "circle", x: -65, y: -70, r: 16, color: "#F2C864", label: "2" },
                  { shape: "circle", x: 0, y: -95, r: 18, color: "#E09248", label: "3" },
                  { shape: "circle", x: 65, y: -70, r: 16, color: "#5CE1E6", label: "4" },
                  { shape: "circle", x: 110, y: -20, r: 16, color: "#9D79BC", label: "5" }
                ]
              }, z: 4
            }
          ]
        },

        // -------------------------------------------------------------
        // ACT 2: THE 5 EARLY SCHOOLS
        // -------------------------------------------------------------
        // Beat 2.1: 1879 የ Wundt ላቦራቶሪ
        {
          id: "beat_2_1",
          name: "2.1 1879 Wundt Lab",
          duration: 5.0,
          mood: "blueprint",
          transition: { type: "slideLeft", duration: 0.5 },
          particles: { preset: "stars", count: 12 },
          camera: { x: 195, y: 300, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.2, text: "1879 — Leipzig, Germany", subtext: "Wilhelm Wundt", style: "title", y: 88, accent: "#5CE1E6" },
            { from: 0.3, to: 4.8, text: "ታሪኩ የሚጀምረው Wundt የመጀመሪያውን የሳይኮሎጂ ላብራቶሪ ሲከፍት ነው...", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            { id: "lab_desk", family: "prop", blueprint: "desk", preset: "calm", root: { x: 195, y: 444, scale: 0.94 }, z: 1 },
            {
              id: "wundt_hero", family: "character", character: "professor", preset: "waving",
              characterOverrides: { style: { glasses: "round" } },
              root: { x: 195, y: 314, scale: 0.86 }, z: 2
            },
            {
              id: "sign_1879", family: "explainer", blueprint: "formula", preset: "pop",
              enter: { type: "drop", duration: 0.5 },
              root: { x: 195, y: 130, scale: 0.95 },
              content: { text: "1879 — LEIPZIG LAB" }, z: 3
            }
          ]
        },

        // Beat 2.2: Structuralism እና አእምሮን መበታተን
        {
          id: "beat_2_2",
          name: "2.2 Structuralism",
          duration: 6.0,
          mood: "blueprint",
          particles: { preset: "stars", count: 14 },
          camera: { x: 195, y: 295, zoom: 0.92 },
          captions: [
            { from: 0.1, to: 2.2, text: "Structuralism", subtext: "Edward Titchener", style: "title", y: 88, accent: "#5CE1E6" },
            { from: 0.3, to: 5.7, text: "ልክ እንደ ኬሚስት፣ የሰውን አእምሮ ፈታትነው መሠረታዊ ህዋሳቱን ማግኘት ፈለጉ!", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "titchener", family: "character", character: "professor", preset: "thinking",
              enter: { type: "slideRight", duration: 0.4 },
              root: { x: 80, y: 318, scale: 0.82 }, z: 2
            },
            {
              id: "big_brain_break", family: "explainer", blueprint: "icon", preset: "pulse",
              exit: { type: "pop", duration: 0.3 },
              behaviors: [{ type: "shatter", at: 2.2, duration: 0.9, color: "#6BB5CA", count: 14 }],
              root: { x: 235, y: 220, scale: 1.15 },
              content: { iconType: "brain", color: "#6BB5CA" }, z: 3
            },
            {
              id: "three_parts", family: "explainer", blueprint: "kitbash", preset: "pop",
              enter: { type: "pop", delay: 2.6, duration: 0.45 },
              behaviors: [{ type: "highlightBox", width: 145, height: 60, color: "#5CE1E6" }],
              root: { x: 235, y: 220, scale: 0.95 },
              content: {
                parts: [
                  { shape: "box", x: -44, y: 0, w: 36, h: 32, color: "#F2C864", label: "Sensations" },
                  { shape: "box", x: 0, y: 0, w: 32, h: 32, color: "#6BB5CA", label: "Feelings" },
                  { shape: "box", x: 42, y: 0, w: 32, h: 32, color: "#E38B96", label: "Images" }
                ]
              }, z: 4
            }
          ]
        },

        // Beat 2.3: Introspection ወጥመድ
        {
          id: "beat_2_3",
          name: "2.3 The Introspection Trap",
          duration: 5.5,
          mood: "paper",
          transition: { type: "crossfade", duration: 0.4 },
          particles: { preset: "dust", count: 14 },
          camera: { x: 195, y: 295, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.2, text: "Introspection Trap", subtext: "Looking Inward", style: "title", y: 88 },
            { from: 0.3, to: 5.2, text: "ትልቁ ድክመት ግን ራስን ስትመረምሩ ሐሳቡ አረፋ ሆኖ ይበተናል!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            { id: "bench_introspect", family: "prop", blueprint: "bench", preset: "calm", root: { x: 240, y: 444, scale: 0.95 }, z: 1 },
            {
              id: "student_examinee", family: "character", character: "student", preset: "sitting",
              attachTo: "bench_introspect", attachSlot: "seat",
              cues: [{ at: 2.6, patch: { preset: "lookAround" }, tween: 0.3 }],
              root: { scale: 0.82 }, z: 2
            },
            {
              id: "wundt_tester", family: "character", character: "professor", preset: "pointing",
              armR: { prop: "magnifying_glass", handPose: "point", shoulderAngle: -22, elbowAngle: -12 },
              cues: [{ at: 1.8, patch: { root: { x: 145 } }, tween: 0.8 }],
              root: { x: 90, y: 318, scale: 0.82 }, z: 3
            },
            {
              id: "vanishing_thought", family: "explainer", blueprint: "bubble", preset: "float",
              cues: [{ at: 2.6, patch: { opacity: 0, content: { text: "POP!" } }, tween: 0.25 }],
              behaviors: [{ type: "shatter", at: 2.6, duration: 0.8, color: "#FFE885", count: 10 }],
              root: { x: 235, y: 145, scale: 0.84 },
              content: { text: "ስሜቴ ምንድን ነው?", bubbleStyle: "thought", tailDir: "left" }, z: 4
            }
          ]
        },

        // Beat 2.4: Functionalism — ሰዓቱ ምን ይሰራል?
        {
          id: "beat_2_4",
          name: "2.4 Functionalism",
          duration: 5.0,
          mood: "paper",
          transition: { type: "whipPan", duration: 0.4 },
          particles: { preset: "dust", count: 16 },
          camera: { x: 195, y: 300, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.2, text: "Functionalism", subtext: "William James", style: "title", y: 88 },
            { from: 0.3, to: 4.8, text: "William James፡ ዋናው ጥያቄ አእምሮ ምን ይሠራል ነው — Stream of Consciousness!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "william_james", family: "character", character: "detective", preset: "waving",
              characterOverrides: { style: { hatStyle: "fedora", outfitStyle: "labcoat" } },
              root: { x: 80, y: 318, scale: 0.82 }, z: 2
            },
            {
              id: "gear_func", family: "explainer", blueprint: "icon", preset: "spin",
              behaviors: [{ type: "pulseGlow", color: "#E09248", r: 54 }],
              root: { x: 225, y: 215, scale: 1.05 },
              content: { iconType: "gear" }, z: 3
            },
            {
              id: "stream_arrow", family: "explainer", blueprint: "arrow", preset: "pulse",
              enter: { type: "slideRight", delay: 0.4, duration: 0.45 },
              root: { x: 235, y: 310, scale: 0.82 },
              content: { arrowDir: "right", text: "STREAM OF CONSCIOUSNESS" }, z: 4
            }
          ]
        },

        // Beat 2.5: Gestalt — ኖታ እና ሙሉ ዜማ
        {
          id: "beat_2_5",
          name: "2.5 Gestalt Whole",
          duration: 5.5,
          mood: "sunrise",
          transition: { type: "zoom", duration: 0.5 },
          particles: { preset: "notes", count: 20 },
          camera: { x: 195, y: 295, zoom: 0.92 },
          captions: [
            { from: 0.1, to: 2.2, text: "Gestalt Psychology", subtext: "Whole > Sum of Parts", style: "title", y: 88 },
            { from: 0.3, to: 5.2, text: "ሙሉው ነገር ከክፍሎቹ ድምር ይበልጣል — ልክ እንደ አንድ ሙሉ ዜማ!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "scattered_notes", family: "explainer", blueprint: "icon", preset: "float",
              exit: { type: "fade", duration: 0.3 },
              behaviors: [{ type: "orbit", cx: 195, cy: 195, rx: 78, ry: 45, speed: 1.5, convergeAt: 2.2, convergeDuration: 0.6 }],
              root: { x: 195, y: 195, scale: 0.85 },
              content: { iconType: "music_note" }, z: 2
            },
            {
              id: "gestalt_star", family: "explainer", blueprint: "icon", preset: "pop",
              enter: { type: "pop", delay: 2.5, duration: 0.45 },
              behaviors: [{ type: "pulseGlow", color: "#FFE885", r: 64 }],
              root: { x: 195, y: 195, scale: 1.15 },
              content: { iconType: "star" }, z: 3
            },
            {
              id: "student_gestalt", family: "character", character: "student", preset: "thinking",
              cues: [{ at: 2.4, patch: { preset: "laughing" }, tween: 0.35 }],
              root: { x: 195, y: 318, scale: 0.88 }, z: 1
            }
          ]
        },

        // Beat 2.6: Behaviorism — ጥቁር ሰሌዳውን ማጽዳት
        {
          id: "beat_2_6",
          name: "2.6 Watson's Behaviorism",
          duration: 5.5,
          mood: "tension",
          transition: { type: "slideLeft", duration: 0.4 },
          particles: { preset: "sparks", count: 14, color: "#E8544A" },
          camera: { keyframes: [{ at: 0, x: 195, y: 305, zoom: 0.90, shake: 0 }, { at: 0.25, x: 195, y: 305, zoom: 0.94, shake: 0.7 }, { at: 1, x: 195, y: 305, zoom: 0.92, shake: 0 }] },
          captions: [
            { from: 0.1, to: 2.2, text: "Behaviorism", subtext: "John B. Watson", style: "title", y: 88, accent: "#E8544A" },
            { from: 0.3, to: 5.2, text: "Watson፡ ንቁ consciousnessን ተዉት፤ በዓይን የሚለካውን observable behavior ብቻ እዩ!", style: "kinetic", y: 585, accent: "#E8544A" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "watson_crush", family: "character", character: "detective", preset: "angry",
              root: { x: 95, y: 320, scale: 0.86 }, z: 2
            },
            {
              id: "banned_mind", family: "explainer", blueprint: "bubble", preset: "static",
              behaviors: [{ type: "slashX", at: 1.2, size: 36, color: "#E8544A" }],
              root: { x: 260, y: 155, scale: 0.82 },
              content: { text: "Consciousness?", bubbleStyle: "thought", tailDir: "left" }, z: 3
            },
            {
              id: "target_action", family: "explainer", blueprint: "icon", preset: "pop",
              enter: { type: "pop", delay: 1.6, duration: 0.4 },
              root: { x: 260, y: 260, scale: 0.94 },
              content: { iconType: "target" }, z: 4
            },
            {
              id: "student_running", family: "character", character: "student", preset: "running",
              root: { x: 265, y: 306, scale: 0.82 }, z: 1
            }
          ]
        },

        // Beat 2.7: Psychoanalysis — የበረዶ ግግሩ
        {
          id: "beat_2_7",
          name: "2.7 Freud's Iceberg",
          duration: 6.0,
          mood: "underwater",
          waterY: 288,
          transition: { type: "crossfade", duration: 0.55 },
          particles: { preset: "bubbles", count: 22 },
          camera: { keyframes: [{ at: 0, x: 195, y: 260, zoom: 0.94 }, { at: 1, x: 195, y: 355, zoom: 0.92, ease: "easeInOut" }] },
          captions: [
            { from: 0.1, to: 2.2, text: "Psychoanalysis", subtext: "Sigmund Freud", style: "title", y: 88, accent: "#7FE3F5" },
            { from: 0.3, to: 5.7, text: "Freud፡ ንቁው አእምሯችን የበረዶ ግግር ጫፍ ብቻ ነው፤ ግዙፉ 90% ከውኃው በታች ያለው ነው!", style: "kinetic", y: 585, accent: "#7FE3F5" }
          ],
          scene: { showGroundLine: false, groundY: 444 },
          objects: [
            {
              id: "freud_investigate", family: "character", character: "professor", preset: "thinking",
              root: { x: 75, y: 200, scale: 0.74 }, z: 3
            },
            {
              id: "iceberg_main", family: "prop", blueprint: "iceberg", preset: "calm",
              root: { x: 245, y: 370, scale: 1.08 }, z: 2
            },
            {
              id: "hidden_drive", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#7FE3F5", r: 48 }, { type: "float", amp: 6 }],
              root: { x: 245, y: 420, scale: 0.76 },
              content: { iconType: "lightning" }, z: 4
            },
            {
              id: "unconscious_label", family: "explainer", blueprint: "formula", preset: "static",
              enter: { type: "fade", delay: 1.6, duration: 0.5 },
              root: { x: 245, y: 490, scale: 0.78 },
              content: { text: "UNCONSCIOUS (90%)" }, z: 5
            }
          ]
        },

        // -------------------------------------------------------------
        // ACT 3: THE 6 MODERN PERSPECTIVES
        // -------------------------------------------------------------
        // Beat 3.1: 1. Psychodynamic — ወደ ልጅነት መቆፈር
        {
          id: "beat_3_1",
          name: "3.1 Psychodynamic",
          duration: 5.5,
          mood: "noir",
          transition: { type: "crossfade", duration: 0.5 },
          lighting: { darkness: 0.45, spotlight: { x: 195, y: 300, r: 170, intensity: 0.65 } },
          particles: { preset: "dust", count: 12 },
          camera: { x: 195, y: 310, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.2, text: "1. Psychodynamic", subtext: "Childhood Echoes", style: "title", y: 88, accent: "#8FB8DE" },
            { from: 0.3, to: 5.2, text: "ተማሪው ለምን ተስፋ ቆረጠ? ወደ ልጅነቱ ይሄዳል — ያልተፈታ የቤተሰብ ፍርሃት!", style: "kinetic", y: 585, accent: "#8FB8DE" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            { id: "couch_pd", family: "prop", blueprint: "couch", preset: "calm", root: { x: 195, y: 444, scale: 1.05 }, z: 1 },
            {
              id: "student_couch", family: "character", character: "student", preset: "sitting",
              attachTo: "couch_pd", attachSlot: "seat",
              scene: { prop: "none" }, torso: { lean: 4 },
              root: { scale: 0.84 }, z: 3
            },
            {
              id: "child_shadow", family: "character", character: "student", preset: "anxious",
              silhouette: true, silhouetteColor: "#2C334A", silhouetteOpacity: 0.6,
              enter: { type: "fade", delay: 0.5, duration: 0.8 },
              behaviors: [{ type: "float", amp: 5, speed: 1.6 }],
              root: { x: 275, y: 314, scale: 0.58 }, z: 2
            },
            {
              id: "lock_pd", family: "explainer", blueprint: "icon", preset: "pulse",
              behaviors: [{ type: "pulseGlow", color: "#8FB8DE", r: 46 }],
              root: { x: 110, y: 175, scale: 0.84 },
              content: { iconType: "lock" }, z: 4
            }
          ]
        },

        // Beat 3.2: 2. Behavioral — ጥቁሩ ሣጥን (The Black Box)
        {
          id: "beat_3_2",
          name: "3.2 Behavioral Box",
          duration: 5.5,
          mood: "blueprint",
          transition: { type: "slideUp", duration: 0.45 },
          particles: { preset: "stars", count: 12 },
          camera: { x: 195, y: 305, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.2, text: "2. Behavioral", subtext: "The Black Box Approach", style: "title", y: 88, accent: "#5CE1E6" },
            { from: 0.3, to: 5.2, text: "አእምሮ እንደ ተዘጋ ጥቁር ሣጥን ነው፤ የሚገባውን Input እና የሚወጣውን Output ብቻ እዩ!", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "student_box_body", family: "character", character: "student", preset: "idle",
              clipBottomY: 310,
              root: { x: 195, y: 344, scale: 0.84 }, z: 1
            },
            {
              id: "black_box_prop", family: "prop", blueprint: "black_box", preset: "calm",
              enter: { type: "drop", duration: 0.55 },
              props: { label: "BLACK BOX" },
              root: { x: 195, y: 346, scale: 1.08 }, z: 3
            },
            {
              id: "input_arrow", family: "explainer", blueprint: "arrow", preset: "pulse",
              enter: { type: "slideRight", delay: 0.5, duration: 0.4 },
              root: { x: 66, y: 268, scale: 0.76 },
              content: { arrowDir: "right", text: "INPUT (አካባቢ)" }, z: 4
            },
            {
              id: "output_arrow", family: "explainer", blueprint: "arrow", preset: "pulse",
              enter: { type: "slideRight", delay: 1.1, duration: 0.4 },
              root: { x: 324, y: 268, scale: 0.76 },
              content: { arrowDir: "right", text: "OUTPUT (መተኛት)" }, z: 4
            }
          ]
        },

        // Beat 3.3: 3. Humanistic — ነጻ ፈቃድ እና ወደ ፀሐይ መዘርጋት
        {
          id: "beat_3_3",
          name: "3.3 Humanistic",
          duration: 5.5,
          mood: "sunrise",
          transition: { type: "zoom", duration: 0.5 },
          particles: { preset: "confetti", count: 24 },
          camera: { keyframes: [{ at: 0, x: 195, y: 315, zoom: 0.88 }, { at: 1, x: 195, y: 278, zoom: 0.96, ease: "easeOut" }] },
          captions: [
            { from: 0.1, to: 2.2, text: "3. Humanistic", subtext: "Free Will & Self-Actualization", style: "title", y: 88 },
            { from: 0.3, to: 5.2, text: "ሰው ሮቦት አይደለም! Free Will አለው፤ ወደ ሙሉ አቅሙ (Self-Actualization) ይተጋል!", style: "kinetic", y: 585 }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "student_freed", family: "character", character: "student", preset: "anxious",
              cues: [{ at: 1.3, patch: { preset: "triumph" }, tween: 0.45 }],
              root: { x: 195, y: 314, scale: 0.90 }, z: 2
            },
            {
              id: "cage_jail", family: "prop", blueprint: "cage", preset: "static",
              behaviors: [{ type: "shatter", at: 1.25, duration: 1.0, color: "#5C6470", count: 16 }],
              root: { x: 195, y: 444, scale: 1.04 }, z: 4
            },
            {
              id: "sun_trophy", family: "explainer", blueprint: "icon", preset: "pop",
              enter: { type: "pop", delay: 1.6, duration: 0.45 },
              behaviors: [{ type: "pulseGlow", color: "#FFE885", r: 60 }],
              root: { x: 195, y: 125, scale: 0.96 },
              content: { iconType: "trophy" }, z: 5
            }
          ]
        },

        // Beat 3.4: 4. Cognitive — ውስጣዊው ንግግር (The Self-Talk)
        {
          id: "beat_3_4",
          name: "3.4 Cognitive Self-Talk",
          duration: 6.0,
          mood: "mind_space",
          transition: { type: "crossfade", duration: 0.5 },
          particles: { preset: "stars", count: 18 },
          camera: { keyframes: [{ at: 0, x: 195, y: 300, zoom: 0.90 }, { at: 0.5, x: 180, y: 220, zoom: 1.25, ease: "easeInOut" }] },
          captions: [
            { from: 0.1, to: 2.2, text: "4. Cognitive", subtext: "Self-Talk & Interpretation", style: "title", y: 88, accent: "#A48BF5" },
            { from: 0.3, to: 5.7, text: "ስሜታችንን የሚወስነው የደረሰብን ነገር ሳይሆን የሰጠነው ትርጓሜ (Internal Self-Talk) ነው!", style: "kinetic", y: 585, accent: "#A48BF5" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "student_cog", family: "character", character: "student", preset: "thinking",
              cues: [{ at: 3.2, patch: { preset: "laughing" }, tween: 0.4 }],
              root: { x: 120, y: 290, scale: 0.88 }, z: 2
            },
            {
              id: "loop_arrow", family: "explainer", blueprint: "arrow", preset: "spin",
              root: { x: 225, y: 195, scale: 0.85 },
              content: { arrowDir: "loop", accentColor: "#A48BF5" }, z: 3
            },
            {
              id: "neg_bubble", family: "explainer", blueprint: "bubble", preset: "float",
              cues: [{ at: 2.6, patch: { opacity: 0 } }, { at: 2.7, patch: { content: { text: " " } } }],
              behaviors: [{ type: "slashX", at: 2.4, size: 28, color: "#E8544A" }],
              root: { x: 275, y: 135, scale: 0.84 },
              content: { text: "እኔ አልችልም!", bubbleStyle: "thought", tailDir: "left", bgColor: "#FFD9DC" }, z: 4
            },
            {
              id: "pos_bubble", family: "explainer", blueprint: "bubble", preset: "pop",
              enter: { type: "pop", delay: 3.1, duration: 0.4 },
              root: { x: 275, y: 135, scale: 0.90 },
              content: { text: "እንደገና እሞክራለሁ!", bubbleStyle: "shout", bgColor: "#D8F5DC" }, z: 5
            }
          ]
        },

        // Beat 3.5: 5. Biological — ኬሚካል እና አንጎል
        {
          id: "beat_3_5",
          name: "3.5 Biological",
          duration: 6.0,
          mood: "blueprint",
          transition: { type: "whipPan", duration: 0.4 },
          particles: { preset: "sparks", count: 16, color: "#5CE1E6" },
          camera: { x: 195, y: 305, zoom: 0.90 },
          captions: [
            { from: 0.1, to: 2.2, text: "5. Biological", subtext: "Neurotransmitters & Brain", style: "title", y: 88, accent: "#5CE1E6" },
            { from: 0.3, to: 5.7, text: "አንጎል፣ ጀነቲክስ እና neurotransmitters (Dopamineና Serotonin) ባህሪያችንን ይቀርጻሉ።", style: "kinetic", y: 585, accent: "#5CE1E6" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "student_bio", family: "character", character: "student", preset: "lookAround",
              behaviors: [{ type: "scanBeam", height: 210, width: 105, speed: 1.4, color: "#5CE1E6" }],
              root: { x: 110, y: 318, scale: 0.88 }, z: 2
            },
            {
              id: "brain_neuro", family: "explainer", blueprint: "icon", preset: "pulse",
              cues: [
                { at: 0.0, patch: { content: { color: "#6BB5CA" } } },
                { at: 2.0, patch: { content: { color: "#E8544A" } }, tween: 0.5 },
                { at: 4.0, patch: { content: { color: "#77BF84" } }, tween: 0.5 }
              ],
              root: { x: 275, y: 175, scale: 1.05 },
              content: { iconType: "brain", color: "#6BB5CA" }, z: 3
            },
            {
              id: "atom_chem", family: "explainer", blueprint: "icon", preset: "spin",
              behaviors: [{ type: "pulseGlow", color: "#5CE1E6", r: 48 }],
              root: { x: 275, y: 285, scale: 0.90 },
              content: { iconType: "atom" }, z: 3
            },
            {
              id: "meter_neuro", family: "explainer", blueprint: "meter", preset: "static",
              enter: { type: "slideLeft", delay: 0.4, duration: 0.4 },
              root: { x: 265, y: 388, scale: 0.88 },
              content: { label: "SEROTONIN / DOPAMINE", value: 0.42, accentColor: "#5CE1E6" }, z: 4
            }
          ]
        },

        // Beat 3.6: 6. Socio-Cultural — ዓሳ እና ውኃው
        {
          id: "beat_3_6",
          name: "3.6 Socio-Cultural",
          duration: 5.5,
          mood: "noir",
          transition: { type: "slideLeft", duration: 0.45 },
          particles: { preset: "rain", count: 22 },
          camera: { x: 195, y: 305, zoom: 0.88 },
          captions: [
            { from: 0.1, to: 2.2, text: "6. Socio-Cultural", subtext: "The Fish & The Water", style: "title", y: 88, accent: "#6BB5CA" },
            { from: 0.3, to: 5.2, text: "ዓሳ ያለ ውኃ ሊኖር እንደማይችል ሁሉ፤ ሰውም ከቤተሰብና ከባህሉ ተጽዕኖ ውጭ አይታይም!", style: "kinetic", y: 585, accent: "#6BB5CA" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            { id: "bench_socio", family: "prop", blueprint: "bench", preset: "calm", root: { x: 195, y: 444, scale: 0.96 }, z: 1 },
            {
              id: "student_socio", family: "character", character: "student", preset: "sitting",
              attachTo: "bench_socio", attachSlot: "seat",
              scene: { prop: "none" }, root: { scale: 0.84 }, z: 3
            },
            {
              id: "peer_left_socio", family: "character", character: "detective", preset: "pointing",
              silhouette: true, silhouetteColor: "#252A38", silhouetteOpacity: 0.72,
              enter: { type: "slideRight", duration: 0.45 },
              root: { x: 74, y: 318, scale: 0.82 }, z: 2
            },
            {
              id: "peer_right_socio", family: "character", character: "artist", preset: "angry",
              silhouette: true, silhouetteColor: "#252A38", silhouetteOpacity: 0.72,
              torso: { turn: -0.45 }, head: { turn: -0.5 },
              enter: { type: "slideLeft", duration: 0.45 },
              root: { x: 318, y: 322, scale: 0.82 }, z: 2
            },
            {
              id: "earth_culture", family: "explainer", blueprint: "icon", preset: "float",
              behaviors: [{ type: "pulseGlow", color: "#6BB5CA", r: 54 }],
              root: { x: 195, y: 155, scale: 0.96 },
              content: { iconType: "earth" }, z: 4
            }
          ]
        },

        // -------------------------------------------------------------
        // ACT 4: THE GRAND FINALE
        // -------------------------------------------------------------
        // Beat 4.1 & 4.2: ስድስቱ መነጽሮች በአንድነት & ጽኑ እውነታ (Freeze Frame)
        {
          id: "beat_4_finale",
          name: "4.1 & 4.2 The Grand Finale",
          duration: 8.5,
          freezeAt: 7.6,
          mood: "mind_space",
          transition: { type: "zoom", duration: 0.6 },
          lighting: { vignette: 0.25, spotlight: { x: 195, y: 290, r: 200, intensity: 0.65 } },
          particles: { preset: "stars", count: 28 },
          camera: { keyframes: [{ at: 0, x: 195, y: 295, zoom: 0.92 }, { at: 0.8, x: 195, y: 280, zoom: 1.05, ease: "easeOut" }] },
          captions: [
            { from: 0.2, to: 4.4, text: "አሁን ሙሉውን ስዕል አንድ ላይ አምጡት... በስድስቱ መነጽሮች አንድን ሙሉ ሰው እንረዳለን!", style: "bold_pop", y: 555 },
            { from: 4.5, to: 8.0, text: "ሳይኮሎጂ ማለት ይኸው ነው።", style: "title", y: 88, accent: "#F5C85C" }
          ],
          scene: { showGroundLine: true, groundY: 444 },
          objects: [
            {
              id: "hero_unified", family: "character", character: "student", preset: "triumph",
              behaviors: [{ type: "pulseGlow", color: "#F5C85C", r: 76, intensity: 0.75 }],
              root: { x: 195, y: 316, scale: 0.95 }, z: 3
            },
            {
              id: "orb_pd", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 260, rx: 125, ry: 90, speed: 1.1, startAngle: 0, convergeAt: 4.8, convergeDuration: 0.9 }],
              root: { x: 195, y: 260, scale: 0.62 }, content: { iconType: "lock" }, z: 4
            },
            {
              id: "orb_beh", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 260, rx: 125, ry: 90, speed: 1.1, startAngle: 60, convergeAt: 4.8, convergeDuration: 0.9 }],
              root: { x: 195, y: 260, scale: 0.62 }, content: { iconType: "target" }, z: 4
            },
            {
              id: "orb_hum", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 260, rx: 125, ry: 90, speed: 1.1, startAngle: 120, convergeAt: 4.8, convergeDuration: 0.9 }],
              root: { x: 195, y: 260, scale: 0.62 }, content: { iconType: "trophy" }, z: 4
            },
            {
              id: "orb_cog", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 260, rx: 125, ry: 90, speed: 1.1, startAngle: 180, convergeAt: 4.8, convergeDuration: 0.9 }],
              root: { x: 195, y: 260, scale: 0.62 }, content: { iconType: "gear" }, z: 4
            },
            {
              id: "orb_bio", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 260, rx: 125, ry: 90, speed: 1.1, startAngle: 240, convergeAt: 4.8, convergeDuration: 0.9 }],
              root: { x: 195, y: 260, scale: 0.62 }, content: { iconType: "dna" }, z: 4
            },
            {
              id: "orb_soc", family: "explainer", blueprint: "icon", preset: "static",
              behaviors: [{ type: "orbit", cx: 195, cy: 260, rx: 125, ry: 90, speed: 1.1, startAngle: 300, convergeAt: 4.8, convergeDuration: 0.9 }],
              root: { x: 195, y: 260, scale: 0.62 }, content: { iconType: "earth" }, z: 4
            },
            {
              id: "psi_climax", family: "explainer", blueprint: "icon", preset: "pop",
              enter: { type: "pop", delay: 5.6, duration: 0.45 },
              behaviors: [{ type: "pulseGlow", color: "#FFFFFF", r: 72, intensity: 0.95 }],
              root: { x: 195, y: 130, scale: 1.35 },
              content: { iconType: "psi", color: "#FFFFFF" }, z: 5
            }
          ]
        }
      ]
    }
  });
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
            { id: "bench_2", family: "prop", blueprint: "bench", preset: "static", root: { x: 272, y: 444, scale: 0.92 }, z: 1 },
            {
              id: "hero_2", family: "character", character: "student", preset: "sitting",
              attachTo: "bench_2", attachSlot: "seat",
              root: { scale: 0.82 },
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
              attachTo: "couch_7", attachSlot: "seat",
              scene: { prop: "none" },
              torso: { lean: 4 },
              root: { scale: 0.84 },
              z: 3
            },</find>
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
            { id: "bench_12", family: "prop", blueprint: "bench", preset: "static", root: { x: 195, y: 444, scale: 0.92 }, z: 2 },
            {
              id: "hero_12", family: "character", character: "student", preset: "sitting",
              attachTo: "bench_12", attachSlot: "seat",
              scene: { prop: "none" },
              root: { scale: 0.84 },
              z: 3
            },</find>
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