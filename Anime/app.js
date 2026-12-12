(() => {
  "use strict";

  const C = window.AnimeCore;
  const {
    DEG, clamp, lerp, easeInOutCubic, easeInCubic, f,
    deepClone, deepMerge, lerpState,
    renderSceneBackdrop, getStageMetrics, evaluateCamera, evaluateObjectCues,
    cleanSvgXmlForRaster, rasterizeXmlFrames, encodeFramesToGifBlob,
    createGifWorkerPool, buildZipBlob
  } = C;

  // =========================================================================
  // 1. ENGINE RUNTIME & TIMELINE STATE
  // =========================================================================
  const charFamily = C.getFamily("character");
  let targetConfig = deepClone(charFamily.defaultState);
  let tweenFromConfig = deepClone(targetConfig);
  let tweenStartMs = 0;
  let tweenDurationMs = 0;

  const springBank = new Map();
  function getSpringFor(id, family, keyPrefix = "") {
    const key = `${keyPrefix}:${id}`;
    if (!springBank.has(key)) {
      springBank.set(key, family.createSpringState ? family.createSpringState() : {});
    }
    return springBank.get(key);
  }

  let animPaused = false;
  let isExporting = false;
  let aliveEnabled = true;
  let physicsEnabled = true;
  let showRigOverlay = false;
  let inkFxEnabled = false;
  let simTime = 0;
  let lastViewportKey = "";
  let lastTimeDisplay = "";
  let lastActiveSceneIdx = -1;
  let ghostLayerActive = false;
  let lastFrameMs = performance.now();
  let fpsCounter = 60;

  const svgHtmlCache = new WeakMap();
  function setSvgHtml(el, html) {
    if (svgHtmlCache.get(el) === html) return;
    svgHtmlCache.set(el, html);
    el.innerHTML = html;
  }
  let currentEvaluatedState = deepClone(targetConfig);
  let lastSolvedSingle = null;

  // Movie Timeline & Audio State
  let movieTime = 0;
  let movieDuration = 0;
  let sceneRanges = [];
  let activeSceneIdx = 0;
  let aspectOverride = "auto";

  const audioEl = new Audio();
  let audioLoaded = false;
  let audioMuted = false;

  // DOM References
  const svgEl = document.getElementById("characterSvg");
  const paperFrame = document.getElementById("paperFrame");
  const paperBg = document.getElementById("paperBg");
  const paperGrainRect = document.getElementById("paperGrainRect");
  const backdropLayer = document.getElementById("backdropLayer");
  const cameraWorld = document.getElementById("cameraWorld");
  const atmosphereBackLayer = document.getElementById("atmosphereBackLayer");
  const transitionGhostLayer = document.getElementById("transitionGhostLayer");
  const sceneLayer = document.getElementById("sceneLayer");
  const worldObjectsLayer = document.getElementById("worldObjectsLayer");
  const particlesLayer = document.getElementById("particlesLayer");
  const atmosphereFrontLayer = document.getElementById("atmosphereFrontLayer");
  const rigOverlayLayer = document.getElementById("rigOverlayLayer");
  const screenFxLayer = document.getElementById("screenFxLayer");
  const captionLayer = document.getElementById("captionLayer");

  const stageSelect = document.getElementById("stageSelect");
  const aspectSelect = document.getElementById("aspectSelect");
  const presetButtons = document.getElementById("presetButtons");
  const jsonInput = document.getElementById("jsonInput");
  const jsonStatus = document.getElementById("jsonStatus");
  const chkMergeBase = document.getElementById("chkMergeBase");
  const chkTween = document.getElementById("chkTween");
  const slidersContainer = document.getElementById("slidersContainer");
  const scenesContainer = document.getElementById("scenesContainer");
  const guideContainer = document.getElementById("guideContainer");

  const hudActor = document.getElementById("hudActor");
  const hudScene = document.getElementById("hudScene");
  const hudAnim = document.getElementById("hudAnim");
  const hudFps = document.getElementById("hudFps");

  const timelineScrubber = document.getElementById("timelineScrubber");
  const sceneTrack = document.getElementById("sceneTrack");
  const timeDisplay = document.getElementById("timeDisplay");
  const btnPlayPause = document.getElementById("btnPlayPause");
  const btnRewind = document.getElementById("btnRewind");
  const btnUploadAudio = document.getElementById("btnUploadAudio");
  const audioFileInput = document.getElementById("audioFileInput");
  const btnMuteAudio = document.getElementById("btnMuteAudio");
  const audioStatusPill = document.getElementById("audioStatusPill");

  const isMultiScene = (cfg) => Array.isArray(cfg?.objects);
  const isMovie = (cfg) => Array.isArray(cfg?.scenes);

  // =========================================================================
  // 2. STAGE ASPECT & TIMELINE INDEXING
  // =========================================================================
  function syncStageViewport(cfg) {
    const m = getStageMetrics(cfg, aspectOverride);
    const key = `${m.width}x${m.height}`;
    if (key !== lastViewportKey) {
      lastViewportKey = key;
      svgEl.setAttribute("viewBox", `0 0 ${m.width} ${m.height}`);
      svgEl.setAttribute("width", String(m.width));
      svgEl.setAttribute("height", String(m.height));
      paperBg.setAttribute("width", String(m.width));
      paperBg.setAttribute("height", String(m.height));
      paperGrainRect.setAttribute("width", String(m.width));
      paperGrainRect.setAttribute("height", String(m.height));
      paperFrame.style.aspectRatio = `${m.width} / ${m.height}`;
    }
    return m;
  }

  function rebuildMovieTimeline(cfg) {
    if (!isMovie(cfg)) {
      movieDuration = 0;
      sceneRanges = [];
      activeSceneIdx = 0;
      timelineScrubber.min = 0;
      timelineScrubber.max = 10;
      timelineScrubber.value = 0;
      sceneTrack.innerHTML = `<div class="scene-block active" style="flex:1;"><span>Single Loop Mode</span><span class="dur">∞</span></div>`;
      scenesContainer.innerHTML = `
        <div class="group-card">
          <h3>Single-Scene Mode</h3>
          <p style="font-size:12px;color:var(--muted);line-height:1.5;">Load a <strong>Movie Preset</strong> from the top dropdown (or paste JSON with a <code>"scenes": [...]</code> array) to unlock the multi-scene timeline, transitions, and voiceover sync.</p>
        </div>
      `;
      return;
    }

    let cursor = 0;
    sceneRanges = cfg.scenes.map((sc, idx) => {
      const dur = Math.max(0.4, Number(sc.duration) || 5.0);
      const item = { idx, id: sc.id || `scene_${idx + 1}`, name: sc.name || `Scene ${idx + 1}`, start: cursor, end: cursor + dur, duration: dur, scene: sc };
      cursor += dur;
      return item;
    });
    movieDuration = Math.max(0.5, cursor);
    movieTime = clamp(movieTime, 0, movieDuration - 0.001);
    lastActiveSceneIdx = -1;
    timelineScrubber.min = 0;
    timelineScrubber.max = movieDuration.toFixed(2);

    sceneTrack.innerHTML = "";
    scenesContainer.innerHTML = "";

    sceneRanges.forEach((r) => {
      const pct = (r.duration / movieDuration) * 100;
      const blk = document.createElement("div");
      blk.className = "scene-block";
      blk.style.width = `${pct}%`;
      blk.dataset.idx = r.idx;
      blk.title = `${r.name} (${r.duration.toFixed(1)}s)`;
      blk.innerHTML = `<span>${r.name}</span><span class="dur">${r.duration.toFixed(1)}s</span>`;
      blk.addEventListener("click", () => jumpToTime(r.start + 0.01));
      sceneTrack.appendChild(blk);

      const card = document.createElement("div");
      card.className = "scene-card";
      card.dataset.idx = r.idx;
      const objsCount = Array.isArray(r.scene.objects) ? r.scene.objects.length : 0;
      card.innerHTML = `
        <div class="scene-card-head">
          <span>${r.name}</span>
          <span style="color:var(--accent);font-family:monospace;">${r.start.toFixed(1)}s → ${r.end.toFixed(1)}s</span>
        </div>
        <div class="scene-card-meta">
          <span>Mood: <strong>${r.scene.mood || "paper"}</strong></span>
          <span>Transition: <strong>${r.scene.transition?.type || "cut"}</strong></span>
          <span>Objects: <strong>${objsCount}</strong></span>
        </div>
      `;
      card.addEventListener("click", () => jumpToTime(r.start + 0.01));
      scenesContainer.appendChild(card);
    });
  }

  function jumpToTime(t) {
    if (isMovie(targetConfig)) {
      movieTime = clamp(t, 0, Math.max(0, movieDuration - 0.01));
      if (audioLoaded && Number.isFinite(audioEl.duration)) {
        audioEl.currentTime = Math.min(movieTime, Math.max(0, audioEl.duration - 0.05));
      }
      renderAtTime(movieTime, 0.016);
    } else {
      simTime = Math.max(0, t);
    }
  }

  function formatTimecode(sec) {
    const mins = Math.floor(sec / 60);
    const rem = sec % 60;
    return `${String(mins).padStart(2, "0")}:${rem < 10 ? "0" : ""}${rem.toFixed(1)}`;
  }

  // =========================================================================
  // 3. UI BUILDERS (STAGE DROPDOWN, PRESETS, SLIDERS, GUIDE)
  // =========================================================================
  function populateStageDropdown() {
    stageSelect.innerHTML = "";
    const movies = C.listMoviePresets();
    if (movies.length > 0) {
      const mGrp = document.createElement("optgroup");
      mGrp.label = "Director Movies (Multi-Scene)";
      for (const mv of movies) {
        const opt = document.createElement("option");
        opt.value = `movie:${mv.id}`;
        opt.textContent = mv.name;
        mGrp.appendChild(opt);
      }
      stageSelect.appendChild(mGrp);
    }

    const scenes = C.listScenePresets();
    if (scenes.length > 0) {
      const sGrp = document.createElement("optgroup");
      sGrp.label = "Multi-Object Scenes";
      for (const sc of scenes) {
        const opt = document.createElement("option");
        opt.value = `scene:${sc.id}`;
        opt.textContent = sc.name;
        sGrp.appendChild(opt);
      }
      stageSelect.appendChild(sGrp);
    }

    for (const fam of C.listFamilies()) {
      const grp = document.createElement("optgroup");
      grp.label = fam.label;
      for (const bp of Object.values(fam.blueprints)) {
        const opt = document.createElement("option");
        opt.value = `${fam.id}:${bp.id}`;
        opt.textContent = bp.name;
        grp.appendChild(opt);
      }
      stageSelect.appendChild(grp);
    }
  }

  function populateGuideTab() {
    let html = `
      <div class="group-card">
        <h3>Director Studio Architecture</h3>
        <p>Run single actors, multi-object vignettes, or full <strong>Multi-Scene Movies</strong> with voiceover audio, camera keyframes, mid-scene cues, FX, and Amharic captions.</p>
      </div>
    `;
    for (const fam of C.listFamilies()) {
      const bpList = Object.keys(fam.blueprints).map(k => `<code>"${k}"</code>`).join(", ");
      const prList = Object.keys(fam.presets).map(k => `<code>"${k}"</code>`).join(", ");
      html += `
        <div class="group-card">
          <h3>${fam.label} (<code>family: "${fam.id}"</code>)</h3>
          <p><strong>Blueprints:</strong> ${bpList}</p>
          <p><strong>Presets:</strong> ${prList}</p>
        </div>
      `;
    }
    html += `
      <div class="group-card">
        <h3>Movie JSON Structure</h3>
        <p>Use <code>"aspect": "9:16"</code> and <code>"scenes": [ ... ]</code>. Each scene supports <code>duration</code>, <code>mood</code>, <code>lighting</code>, <code>particles</code>, <code>transition</code>, <code>camera.keyframes</code>, <code>captions</code>, and <code>objects</code> with <code>enter</code>, <code>exit</code>, <code>cues</code>, and <code>behaviors</code>.</p>
      </div>
    `;
    guideContainer.innerHTML = html;
  }

  let activePresetFamilyId = "";
  let activeSliderFamilyId = "";
  let sliderInputs = [];

  const getByPath = (obj, path) => path.split(".").reduce((acc, k) => (acc ? acc[k] : undefined), obj);
  function setByPath(obj, path, val) {
    const parts = path.split(".");
    let cur = obj;
    for (let i = 0; i < parts.length - 1; i++) {
      if (!cur[parts[i]] || typeof cur[parts[i]] !== "object") cur[parts[i]] = {};
      cur = cur[parts[i]];
    }
    cur[parts[parts.length - 1]] = val;
  }

  function rebuildPresetBar(cfg) {
    if (isMovie(cfg)) {
      if (activePresetFamilyId === "__movie__") return;
      activePresetFamilyId = "__movie__";
      presetButtons.innerHTML = "";
      for (const mv of C.listMoviePresets()) {
        const btn = document.createElement("button");
        btn.dataset.movie = mv.id;
        btn.textContent = mv.name.replace(/^Movie:\s*/, "");
        presetButtons.appendChild(btn);
      }
      return;
    }

    if (isMultiScene(cfg)) {
      if (activePresetFamilyId === "__scene__") return;
      activePresetFamilyId = "__scene__";
      presetButtons.innerHTML = "";
      for (const sc of C.listScenePresets()) {
        const btn = document.createElement("button");
        btn.dataset.scene = sc.id;
        btn.textContent = sc.name.replace(/^Scene:\s*/, "");
        presetButtons.appendChild(btn);
      }
      return;
    }

    const famId = cfg.family || "character";
    if (activePresetFamilyId === famId) return;
    activePresetFamilyId = famId;
    const fam = C.getFamily(famId);
    presetButtons.innerHTML = "";
    if (!fam) return;
    for (const pName of Object.keys(fam.presets)) {
      const btn = document.createElement("button");
      btn.dataset.preset = pName;
      btn.textContent = pName.charAt(0).toUpperCase() + pName.slice(1).replace(/([A-Z])/g, " $1");
      if (pName === fam.defaultPreset) btn.classList.add("active");
      presetButtons.appendChild(btn);
    }
  }

  function rebuildSliders(cfg) {
    if (isMovie(cfg)) {
      if (activeSliderFamilyId === "__movie__") return;
      activeSliderFamilyId = "__movie__";
      sliderInputs = [];
      slidersContainer.innerHTML = `
        <div class="group-card">
          <h3>Movie Studio Active</h3>
          <p style="font-size:12px;color:var(--muted);line-height:1.5;">Use the <strong>Scenes</strong> tab to jump between scenes, or edit exact timing, camera keyframes, lighting, cues, and captions inside the <strong>JSON Driver</strong> tab.</p>
        </div>
      `;
      return;
    }

    if (isMultiScene(cfg)) {
      if (activeSliderFamilyId === "__scene__") return;
      activeSliderFamilyId = "__scene__";
      sliderInputs = [];
      slidersContainer.innerHTML = `
        <div class="group-card">
          <h3>Multi-Object Stage Camera</h3>
          <div class="slider-row"><label>Camera X</label><input id="camXRange" type="range" min="0" max="390" step="1" /><span id="camXVal"></span></div>
          <div class="slider-row"><label>Camera Y</label><input id="camYRange" type="range" min="80" max="550" step="1" /><span id="camYVal"></span></div>
          <div class="slider-row"><label>Camera Zoom</label><input id="camZRange" type="range" min="0.45" max="1.8" step="0.02" /><span id="camZVal"></span></div>
        </div>
        <div class="group-card">
          <h3>Editing Stage Objects</h3>
          <p style="font-size:12px;color:var(--muted);line-height:1.5;">Turn on <strong>Core Points</strong> to drag any character or building directly on the canvas.</p>
        </div>
      `;
      const bindCam = (id, spanId, path, dec) => {
        const el = document.getElementById(id);
        const sp = document.getElementById(spanId);
        el.addEventListener("input", () => {
          const v = parseFloat(el.value);
          sp.textContent = v.toFixed(dec);
          setByPath(targetConfig, path, v);
          tweenDurationMs = 0;
          syncTextareaFromConfig(targetConfig);
        });
        sliderInputs.push({ type: "range", path, step: dec ? 0.02 : 1, el, valSpan: sp });
      };
      bindCam("camXRange", "camXVal", "scene.camera.x", 0);
      bindCam("camYRange", "camYVal", "scene.camera.y", 0);
      bindCam("camZRange", "camZVal", "scene.camera.zoom", 2);
      return;
    }

    const famId = cfg.family || "character";
    if (activeSliderFamilyId === famId) return;
    activeSliderFamilyId = famId;
    const fam = C.getFamily(famId);
    slidersContainer.innerHTML = "";
    sliderInputs = [];
    if (!fam || !fam.sliderGroups) return;

    fam.sliderGroups.forEach((grp) => {
      const card = document.createElement("div");
      card.className = "group-card";
      card.innerHTML = `<h3>${grp.title}</h3>`;

      if (grp.selects) {
        grp.selects.forEach((sel) => {
          const row = document.createElement("div");
          row.className = "select-row";
          const lbl = document.createElement("label");
          lbl.textContent = sel.label;
          const selectEl = document.createElement("select");
          sel.options.forEach((opt) => {
            const o = document.createElement("option");
            o.value = opt; o.textContent = opt;
            selectEl.appendChild(o);
          });
          selectEl.addEventListener("change", () => {
            setByPath(targetConfig, sel.path, selectEl.value);
            syncTextareaFromConfig(targetConfig);
          });
          row.appendChild(lbl); row.appendChild(selectEl);
          card.appendChild(row);
          sliderInputs.push({ type: "select", path: sel.path, el: selectEl });
        });
      }

      if (grp.texts) {
        grp.texts.forEach((txt) => {
          const row = document.createElement("div");
          row.className = "select-row";
          const lbl = document.createElement("label");
          lbl.textContent = txt.label;
          const inp = document.createElement("input");
          inp.type = "text";
          inp.style.cssText = "background:#1b1917;color:var(--text);border:1px solid var(--border);border-radius:5px;padding:4px 6px;font-size:11.5px;width:100%;";
          inp.addEventListener("input", () => {
            setByPath(targetConfig, txt.path, inp.value);
            tweenDurationMs = 0;
            syncTextareaFromConfig(targetConfig);
          });
          row.appendChild(lbl); row.appendChild(inp);
          card.appendChild(row);
          sliderInputs.push({ type: "text", path: txt.path, el: inp });
        });
      }

      grp.items.forEach((item) => {
        const row = document.createElement("div");
        row.className = "slider-row";
        const lbl = document.createElement("label");
        lbl.textContent = item.label;
        const inp = document.createElement("input");
        inp.type = "range";
        inp.min = item.min; inp.max = item.max; inp.step = item.step;
        const valSpan = document.createElement("span");
        inp.addEventListener("input", () => {
          const num = parseFloat(inp.value);
          valSpan.textContent = num.toFixed(item.step < 1 ? 2 : 0);
          if (famId === "character") {
            if (item.path.startsWith("armL.")) targetConfig.armL.mode = "fk";
            if (item.path.startsWith("armR.")) targetConfig.armR.mode = "fk";
            if (item.path.startsWith("legL.")) targetConfig.legL.mode = "fk";
            if (item.path.startsWith("legR.")) targetConfig.legR.mode = "fk";
            if (item.path === "torso.turn" && targetConfig.head) {
              const prevT = getByPath(targetConfig, "torso.turn") ?? 0;
              targetConfig.head.turn = Number(clamp((targetConfig.head.turn ?? 0) + (num - prevT), -2, 2).toFixed(2));
            }
          }
          setByPath(targetConfig, item.path, num);
          syncSlidersFromConfig(targetConfig);
          tweenDurationMs = 0;
          syncTextareaFromConfig(targetConfig);
        });
        row.appendChild(lbl); row.appendChild(inp); row.appendChild(valSpan);
        card.appendChild(row);
        sliderInputs.push({ type: "range", path: item.path, step: item.step, el: inp, valSpan });
      });

      slidersContainer.appendChild(card);
    });
  }

  function syncSlidersFromConfig(cfg) {
    sliderInputs.forEach((entry) => {
      const v = getByPath(cfg, entry.path);
      if (v === undefined) return;
      if (entry.type === "select" || entry.type === "text") entry.el.value = v;
      else { entry.el.value = v; entry.valSpan.textContent = Number(v).toFixed(entry.step < 1 ? 2 : 0); }
    });
  }

  function showStageErrorToast(msg) {
    const wrap = svgEl?.closest(".canvas-wrap");
    if (!wrap) return;
    let toast = document.getElementById("stageErrorToast");
    if (!toast) {
      toast = document.createElement("div");
      toast.id = "stageErrorToast";
      toast.style.cssText = "position:absolute;bottom:12px;left:12px;right:12px;z-index:50;background:rgba(32,14,14,0.94);border:1px solid #e26a6a;color:#ffd8d8;border-radius:8px;padding:10px 12px;font-size:11.5px;font-family:monospace;white-space:pre-wrap;word-break:break-word;max-height:170px;overflow-y:auto;box-shadow:0 12px 32px rgba(0,0,0,0.65);";
      wrap.appendChild(toast);
    }
    toast.innerHTML = `<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:5px;font-family:Inter,sans-serif;font-weight:700;color:#ff8a8a;"><span>Detailed Error</span><button id="btnCloseStageErr" style="padding:2px 7px;font-size:10.5px;">Dismiss</button></div><div>${String(msg).replace(/&/g,"\x26amp;").replace(/</g,"\x26lt;")}</div>`;
    toast.style.display = "block";
    const closeBtn = document.getElementById("btnCloseStageErr");
    if (closeBtn) closeBtn.onclick = () => { toast.style.display = "none"; };
  }

  function setStatus(msg, isErr = false) {
    jsonStatus.textContent = msg;
    jsonStatus.className = "json-status" + (isErr ? " error" : "");
    if (isErr) showStageErrorToast(msg);
  }

  function syncTextareaFromConfig(cfg) {
    jsonInput.value = JSON.stringify(cfg, null, 2);
  }

  function syncDropdownFromConfig(cfg) {
    if (isMovie(cfg) || isMultiScene(cfg)) return;
    const famId = cfg.family || "character";
    const fam = C.getFamily(famId);
    if (!fam) return;
    const bpId = cfg[fam.blueprintKey] || fam.defaultBlueprint;
    const val = `${famId}:${bpId}`;
    if ([...stageSelect.options].some(o => o.value === val)) stageSelect.value = val;
  }

  function syncLimbTweenModes(fromCfg, toCfg, rig) {
    if (!rig || isMovie(fromCfg) || isMovie(toCfg) || isMultiScene(fromCfg) || isMultiScene(toCfg)) return;
    if ((toCfg.family || "character") !== "character") return;
    const rotOffset = (fromCfg.root?.rotation || 0) + (fromCfg.torso?.lean || 0) * 0.6;
    for (const side of ["armL", "armR"]) {
      const rArm = rig[side];
      if (!rArm || !fromCfg[side] || !toCfg[side]) continue;
      if (toCfg[side].mode === "ik") {
        fromCfg[side].mode = "ik";
        fromCfg[side].targetX = rArm.wrist.x;
        fromCfg[side].targetY = rArm.wrist.y;
      } else {
        const a1 = Math.atan2(rArm.elbow.y - rArm.shoulder.y, rArm.elbow.x - rArm.shoulder.x) / DEG;
        const a2 = Math.atan2(rArm.wrist.y - rArm.elbow.y, rArm.wrist.x - rArm.elbow.x) / DEG;
        fromCfg[side].mode = "fk";
        fromCfg[side].shoulderAngle = a1 - rotOffset;
        fromCfg[side].elbowAngle = a2 - a1;
      }
    }
    for (const side of ["legL", "legR"]) {
      const rLeg = rig[side];
      if (!rLeg || !fromCfg[side] || !toCfg[side]) continue;
      if (toCfg[side].mode === "ik") {
        fromCfg[side].mode = "ik";
        fromCfg[side].targetX = rLeg.ankle.x;
        fromCfg[side].targetY = rLeg.ankle.y;
      } else {
        const a1 = Math.atan2(rLeg.knee.y - rLeg.hip.y, rLeg.knee.x - rLeg.hip.x) / DEG;
        const a2 = Math.atan2(rLeg.ankle.y - rLeg.knee.y, rLeg.ankle.x - rLeg.knee.x) / DEG;
        fromCfg[side].mode = "fk";
        fromCfg[side].hipAngle = a1 - (fromCfg.root?.rotation || 0);
        fromCfg[side].kneeAngle = a2 - a1;
      }
    }
  }

  function applyNewConfig(newCfg, useTween = true) {
    const sameSingle = !isMovie(newCfg) && !isMovie(currentEvaluatedState) &&
      !isMultiScene(newCfg) && !isMultiScene(currentEvaluatedState) &&
      (newCfg.family || "character") === (currentEvaluatedState.family || "character");

    if (useTween && chkTween.checked && sameSingle) {
      tweenFromConfig = deepClone(currentEvaluatedState);
      syncLimbTweenModes(tweenFromConfig, newCfg, lastSolvedSingle);
      tweenStartMs = performance.now();
      tweenDurationMs = newCfg.animation?.transitionMs ?? 420;
    } else {
      tweenDurationMs = 0;
    }

    targetConfig = deepClone(newCfg);
    if (isMovie(targetConfig)) {
      movieTime = 0;
      if (audioLoaded) audioEl.currentTime = 0;
    }
    syncStageViewport(targetConfig);
    rebuildMovieTimeline(targetConfig);
    rebuildPresetBar(targetConfig);
    rebuildSliders(targetConfig);
    syncDropdownFromConfig(targetConfig);
    syncTextareaFromConfig(targetConfig);
    syncSlidersFromConfig(targetConfig);
  }

  // =========================================================================
  // 4. SCENE & MOVIE COMPOSITE RENDERER
  // =========================================================================
  function resolveSceneItemState(obj) {
    const fam = C.getFamily(obj.family || "character");
    if (!fam) return null;
    let base = deepClone(fam.defaultState);
    if (obj.preset && fam.presets?.[obj.preset]) {
      base = deepMerge(base, fam.presets[obj.preset]);
    }
    return { fam, state: deepMerge(base, obj) };
  }

  function renderMultiObjectSlice(sceneObj, localT, sceneDur, dt, springKeyPrefix, metrics, allowOverlay = true, prog01 = 0) {
    const objectsArr = Array.isArray(sceneObj.objects) ? sceneObj.objects : [];
    const fx = C.getFXPlugin();
    let objectsHtml = "";
    let overlayHtml = "";
    const solvedById = {};
    const prepared = [];
    const preparedById = {};
    const grabCapsByTarget = new Map();
    const grabTargetCapsByHolder = new Map();

    const idxById = new Map();
    objectsArr.forEach((o, i) => idxById.set(o.id || `obj_${i}`, i));

    const cuedList = objectsArr.map((obj) => evaluateObjectCues(obj, localT, resolveSceneItemState));

    // Generic 3D Revolving Orbit Solver (dynamic Z-order, perspective scaling, edge foreshortening, align breakout)
    const orbit3dOverrides = new Map();
    for (let i = 0; i < objectsArr.length; i++) {
      const cuedObj = cuedList[i]?.obj || objectsArr[i];
      const st = cuedList[i]?.state;
      const o3 = cuedObj?.orbit3d;
      if (!o3 || !st) continue;

      let cx = o3.cx ?? 195;
      let cy = o3.cy ?? 255;
      if (o3.centerTarget && idxById.has(o3.centerTarget)) {
        const tSt = cuedList[idxById.get(o3.centerTarget)]?.state;
        if (tSt?.root) {
          cx = tSt.root.x + (o3.offsetX ?? 0);
          cy = tSt.root.y + (o3.offsetY ?? -65);
        }
      }

      let orbitT = localT;
      if (o3.stopAt !== undefined) {
        const decel = Math.max(0, o3.stopEase || 0);
        const startDecel = o3.stopAt - decel;
        if (decel > 0 && localT > startDecel) {
          if (localT >= o3.stopAt) {
            orbitT = startDecel + decel * 0.5;
          } else {
            const u = (localT - startDecel) / decel;
            orbitT = startDecel + decel * (u - 0.5 * u * u);
          }
        } else {
          orbitT = Math.min(localT, o3.stopAt);
        }
      }
      const ang = (o3.startAngle || 0) * DEG + orbitT * (o3.speed ?? 0.5);
      const cosA = Math.cos(ang);
      const sinA = Math.sin(ang);
      const rx = o3.rx ?? 230;
      const ry = o3.ry ?? 72;
      const persp = o3.perspective ?? 0.34;
      const baseScale = st.root?.scale ?? 1;

      let x = cx + cosA * rx;
      let y = cy + sinA * ry;
      let scaleMult = 1 + sinA * persp;
      let scaleX = o3.faceCenter !== false ? Math.max(o3.minScaleX ?? 0.24, Math.abs(sinA)) : 1;
      let opacityMult = sinA < 0 ? lerp(1, o3.backOpacity ?? 0.72, -sinA) : 1;
      let effectiveZ = (o3.baseZ ?? (cuedObj.z ?? 3)) + sinA * (o3.zSpan ?? 2.2);

      if (o3.alignAt !== undefined && localT >= o3.alignAt) {
        const uAl = easeInOutCubic(clamp((localT - o3.alignAt) / Math.max(0.05, o3.alignDuration || 1.5), 0, 1));
        const tx = o3.alignX ?? cx;
        const ty = o3.alignY ?? cy;
        x = lerp(x, tx, uAl);
        y = lerp(y, ty, uAl);
        if (o3.alignScale !== undefined) {
          scaleMult = lerp(scaleMult, o3.alignScale / Math.max(0.05, baseScale), uAl);
        } else {
          scaleMult = lerp(scaleMult, 1, uAl);
        }
        scaleX = lerp(scaleX, 1, uAl);
        opacityMult = lerp(opacityMult, 1, uAl);
        effectiveZ = lerp(effectiveZ, o3.alignZ ?? ((o3.baseZ ?? 3) + 3), uAl);
      }

      if (o3.flyThroughAt !== undefined && localT >= o3.flyThroughAt) {
        const uFly = easeInCubic(clamp((localT - o3.flyThroughAt) / Math.max(0.05, o3.flyThroughDuration || 2.0), 0, 1));
        const flyTargetScale = o3.flyThroughScale ?? 4.5;
        scaleMult = lerp(scaleMult, flyTargetScale / Math.max(0.05, baseScale), uFly);
        opacityMult *= clamp(1 - Math.pow(uFly, 1.8), 0, 1);
      }

      if (!st.root) st.root = {};
      st.root.x = x;
      st.root.y = y;
      st.root.scale = baseScale * scaleMult;
      orbit3dOverrides.set(i, { x, y, scaleX, opacityMult, effectiveZ, sinA, nearFade: o3.nearFade });
    }

    const sorted = objectsArr
      .map((obj, idx) => ({ obj, idx, zVal: orbit3dOverrides.has(idx) ? orbit3dOverrides.get(idx).effectiveZ : (obj.z ?? 0) }))
      .sort((a, b) => a.zVal - b.zVal);

    // Lifespan culling: skip solving objects strictly outside [from, to] unless referenced by another object
    const referencedIds = new Set();
    for (let i = 0; i < objectsArr.length; i++) {
      const o = cuedList[i]?.obj || objectsArr[i];
      if (o.attachTo) referencedIds.add(o.attachTo);
      if (o.interaction?.partner) referencedIds.add(o.interaction.partner);
      if (o.armL?.grab?.target) referencedIds.add(o.armL.grab.target);
      if (o.armR?.grab?.target) referencedIds.add(o.armR.grab.target);
      if (o.legL?.grab?.target) referencedIds.add(o.legL.grab.target);
      if (o.legR?.grab?.target) referencedIds.add(o.legR.grab.target);
    }
    const camCfg = sceneObj.camera || sceneObj.scene?.camera;
    if (camCfg?.follow) referencedIds.add(typeof camCfg.follow === "string" ? camCfg.follow : camCfg.follow.target);
    if (Array.isArray(camCfg?.keyframes)) {
      camCfg.keyframes.forEach(k => { if (k.follow) referencedIds.add(typeof k.follow === "string" ? k.follow : k.follow.target); });
    }
    const isCulled = (idx) => {
      const o = cuedList[idx]?.obj || objectsArr[idx];
      const uid = o?.id || `obj_${idx}`;
      if (referencedIds.has(uid)) return false;
      const startAt = o?.from ?? o?.enter?.delay ?? 0;
      if (localT < startAt - 0.02) return true;
      if (o?.to !== undefined && localT > o.to + 0.02) return true;
      return false;
    };
    const deferredArmOverlays = [];
    let interactionFxHtml = "";

    const lyingByBedId = new Map();
    for (let i = 0; i < objectsArr.length; i++) {
      const o = cuedList[i]?.obj || objectsArr[i];
      const st = cuedList[i]?.state;
      if (o.attachTo && o.attachSlot === "lying" && st && cuedList[i]?.fam?.resolveBlueprint) {
        const oBp = cuedList[i].fam.resolveBlueprint(st);
        const sc = st.root?.scale ?? 0.82;
        const p = oBp.proportions || {};
        const upperLen = ((p.spineLen || 80) + 16 + (p.neckLen || 20) + 62 * (p.headScale || 1)) * sc;
        const lowerLen = ((p.thighLen || 64) + (p.shinLen || 58) * 0.72 + 16) * sc;
        lyingByBedId.set(o.attachTo, { upperLen, totalLen: upperLen + lowerLen });
      }
    }

    // Multi-Avatar Pair Choreography Resolver (handshake, highFive, hug, debate, argue, nag, punch)
    const handledPairs = new Set();
    for (let i = 0; i < objectsArr.length; i++) {
      const resA = cuedList[i];
      const objA = resA?.obj || objectsArr[i];
      const inter = objA?.interaction;
      if (!inter || !inter.type || !inter.partner || !idxById.has(inter.partner)) continue;
      const j = idxById.get(inter.partner);
      if (i === j || !resA?.state || !cuedList[j]?.state) continue;
      const pairKey = i < j ? `${i}:${j}` : `${j}:${i}`;
      if (handledPairs.has(pairKey)) continue;
      handledPairs.add(pairKey);

      const sA = resA.state;
      const sB = cuedList[j].state;
      const uidA = objA.id || `obj_${i}`;
      const uidB = (cuedList[j].obj || objectsArr[j]).id || `obj_${j}`;
      const ax = sA.root?.x ?? 130, ay = sA.root?.y ?? 314, scA = sA.root?.scale ?? 0.86;
      const bx = sB.root?.x ?? 260, by = sB.root?.y ?? 314, scB = sB.root?.scale ?? 0.86;
      const dir = ax <= bx ? 1 : -1;
      const spd = inter.speed ?? 1;
      const amp = inter.intensity ?? 1;
      const avgSc = (scA + scB) * 0.5;
      const midX = (ax + bx) * 0.5;
      const midY = (ay + by) * 0.5;
      const kind = inter.type;

      const setTurn = (st, tVal, gVal) => {
        if (!st.torso) st.torso = {};
        if (!st.head) st.head = {};
        if (!st.face) st.face = {};
        st.torso.turn = tVal;
        st.head.turn = tVal * 1.03;
        st.face.gazeX = gVal;
      };

      if (kind === "handshake") {
        setTurn(sA, dir * 0.56, dir * 0.45);
        setTurn(sB, -dir * 0.56, -dir * 0.45);
        sA.torso.lean = dir * 3;
        sB.torso.lean = -dir * 3;
        sA.face.mouthCurve = 0.7; sA.face.mouthOpen = 0.08;
        sB.face.mouthCurve = 0.65; sB.face.mouthOpen = 0.06;
        sA.animation = { mode: "breathe", speed: 0.9, intensity: 0.6 };
        sB.animation = { mode: "breathe", speed: 0.9, intensity: 0.6 };
        const pumpY = Math.sin(localT * 5.2 * spd) * 7 * amp * avgSc;
        const handY = midY - 24 * avgSc + pumpY;
        const armFrontA = dir > 0 ? "armR" : "armL";
        const armBackA = dir > 0 ? "armL" : "armR";
        const armFrontB = dir > 0 ? "armR" : "armL";
        const armBackB = dir > 0 ? "armL" : "armR";
        Object.assign(sA[armBackA], { mode: "fk", shoulderAngle: 90 + dir * 16, elbowAngle: -dir * 4, handPose: "relaxed", zOrder: "back" });
        Object.assign(sB[armBackB], { mode: "fk", shoulderAngle: 90 - dir * 16, elbowAngle: dir * 4, handPose: "relaxed", zOrder: "back" });
        Object.assign(sA[armFrontA], { mode: "ik", ikAnchor: "palm", uprightHand: true, handPose: "shake", targetX: midX - dir * 2, targetY: handY, flipElbow: "auto", zOrder: "front" });
        Object.assign(sB[armFrontB], { mode: "ik", ikAnchor: "palm", uprightHand: true, handPose: "shake", targetX: midX + dir * 2, targetY: handY, flipElbow: "auto", zOrder: "front" });
        if (!grabCapsByTarget.has(uidA)) grabCapsByTarget.set(uidA, []);
        grabCapsByTarget.get(uidA).push({ holderIdx: j, slot: armFrontB === "armL" ? "handL" : "handR" });
      } else if (kind === "highFive") {
        setTurn(sA, dir * 0.52, dir * 0.45);
        setTurn(sB, -dir * 0.52, -dir * 0.45);
        const w = localT * 2.8 * spd;
        const clap = Math.pow(Math.max(0, Math.sin(w)), 3);
        const spread = (1 - clap) * 34 * avgSc;
        const targetY = Math.min(ay, by) - 118 * avgSc + (1 - clap) * 14 * avgSc;
        sA.torso.lean = dir * (-3 + clap * 8);
        sB.torso.lean = -dir * (-3 + clap * 8);
        sA.face.mouthOpen = 0.25 + clap * 0.6; sA.face.mouthCurve = 0.9;
        sB.face.mouthOpen = 0.25 + clap * 0.6; sB.face.mouthCurve = 0.9;
        Object.assign(sA.armL, { mode: "fk", shoulderAngle: 106, elbowAngle: -10, handPose: "relaxed", zOrder: "back" });
        Object.assign(sB.armL, { mode: "fk", shoulderAngle: 76, elbowAngle: 10, handPose: "relaxed", zOrder: "back" });
        Object.assign(sA.armR, { mode: "ik", ikAnchor: "palm", uprightHand: true, handPose: "open", targetX: midX - dir * spread, targetY, flipElbow: "auto", zOrder: "front" });
        Object.assign(sB.armR, { mode: "ik", ikAnchor: "palm", uprightHand: true, handPose: "open", targetX: midX + dir * spread, targetY, flipElbow: "auto", zOrder: "front" });
        if (clap > 0.88) {
          interactionFxHtml += `<g transform="translate(${f(midX)}, ${f(targetY)})" stroke="#24211F" stroke-width="2.4" stroke-linecap="round"><line x1="-18" y1="-16" x2="-28" y2="-24" /><line x1="18" y1="-16" x2="28" y2="-24" /><line x1="0" y1="-22" x2="0" y2="-34" /></g>`;
        }
      } else if (kind === "hug") {
        setTurn(sA, dir * 0.82, dir * 0.2);
        setTurn(sB, -dir * 0.82, -dir * 0.2);
        sA.torso.lean = dir * 7; sB.torso.lean = -dir * 7;
        sA.head.tilt = dir * 8; sB.head.tilt = -dir * 8;
        sA.face.eyeOpenL = sA.face.eyeOpenR = 0.14; sA.face.mouthCurve = 0.85; sA.face.mouthOpen = 0.03; sA.face.noseBlush = 0.55;
        sB.face.eyeOpenL = sB.face.eyeOpenR = 0.14; sB.face.mouthCurve = 0.85; sB.face.mouthOpen = 0.03; sB.face.noseBlush = 0.55;
        sA.animation = { mode: "breathe", speed: 0.75, intensity: 0.8 };
        sB.animation = { mode: "breathe", speed: 0.75, intensity: 0.8 };
        const nearA = dir > 0 ? "armL" : "armR";
        const farA = dir > 0 ? "armR" : "armL";
        const nearB = dir > 0 ? "armR" : "armL";
        const farB = dir > 0 ? "armL" : "armR";
        Object.assign(sA[farA], { mode: "ik", handPose: "open", targetX: bx + dir * 10 * scB, targetY: by - 66 * scB, flipElbow: "auto", zOrder: "back" });
        Object.assign(sB[farB], { mode: "ik", handPose: "open", targetX: ax - dir * 10 * scA, targetY: ay - 66 * scA, flipElbow: "auto", zOrder: "back" });
        Object.assign(sA[nearA], { mode: "ik", handPose: "open", uprightHand: true, targetX: bx + dir * 12 * scB, targetY: by - 84 * scB, flipElbow: "auto", zOrder: "front", _deferOverlay: (objA.z ?? 0) <= ((cuedList[j].obj || objectsArr[j]).z ?? 0) });
        Object.assign(sB[nearB], { mode: "ik", handPose: "open", uprightHand: true, targetX: ax - dir * 12 * scA, targetY: ay - 52 * scA, flipElbow: "auto", zOrder: "front", _deferOverlay: ((cuedList[j].obj || objectsArr[j]).z ?? 0) < (objA.z ?? 0) });
        if (sA[nearA]._deferOverlay) deferredArmOverlays.push({ idx: i, slot: nearA });
        if (sB[nearB]._deferOverlay) deferredArmOverlays.push({ idx: j, slot: nearB });
      } else if (kind === "debate" || kind === "argue") {
        const isArgue = kind === "argue";
        setTurn(sA, dir * 0.64, dir * 0.55);
        setTurn(sB, -dir * 0.64, -dir * 0.55);
        const turnWave = Math.sin(localT * 2.2 * spd);
        const aTalk = turnWave >= 0;
        const talkMouth = 0.22 + Math.abs(Math.sin(localT * 11.5 * spd)) * (isArgue ? 0.72 : 0.52);
        const gest = Math.sin(localT * 6.5 * spd) * 18 * amp;
        const applyDebater = (st, d, talking) => {
          st.torso.lean = d * (talking ? (isArgue ? 10 : 6) : -4);
          st.head.tilt = d * (talking ? -5 : 4);
          st.face.browAnger = isArgue ? (talking ? 0.9 : 0.6) : (talking ? 0.25 : 0.15);
          st.face.mouthOpen = talking ? talkMouth : 0.04;
          st.face.mouthCurve = isArgue ? -0.55 : (talking ? 0.15 : -0.1);
          st.face.sweatDrops = isArgue && talking ? 0.6 : 0;
          const backArm = d > 0 ? "armL" : "armR";
          const frontArm = d > 0 ? "armR" : "armL";
          Object.assign(st[backArm], { mode: "fk", shoulderAngle: 90 + d * 24, elbowAngle: -d * 78, handPose: "hip", zOrder: "back" });
          if (talking) {
            Object.assign(st[frontArm], { mode: "fk", shoulderAngle: (d > 0 ? 56 : 124) - d * gest * 0.45, elbowAngle: -d * (90 - gest * 0.65), handPose: isArgue ? "point" : "open", zOrder: "front" });
          } else {
            Object.assign(st[frontArm], { mode: "fk", shoulderAngle: 90 + d * 6, elbowAngle: -d * 18, handPose: "relaxed", zOrder: "front" });
          }
        };
        applyDebater(sA, dir, aTalk);
        applyDebater(sB, -dir, !aTalk);
      } else if (kind === "nag") {
        setTurn(sA, dir * 0.72, dir * 0.6);
        setTurn(sB, -dir * 0.52, -dir * 0.45);
        const wag = Math.sin(localT * 10.5 * spd) * 14 * amp;
        sA.torso.lean = dir * 12; sA.head.tilt = dir * 4;
        sA.face.browAnger = 0.85; sA.face.mouthOpen = 0.35 + Math.abs(Math.sin(localT * 12.5 * spd)) * 0.55; sA.face.mouthCurve = -0.55;
        Object.assign(sA[dir > 0 ? "armL" : "armR"], { mode: "fk", shoulderAngle: 90 + dir * 42, elbowAngle: -dir * 96, handPose: "hip", zOrder: "back" });
        Object.assign(sA[dir > 0 ? "armR" : "armL"], { mode: "ik", handPose: "point", uprightHand: true, targetX: bx - dir * 38 * scB, targetY: by - 118 * scB + wag, flipElbow: "auto", zOrder: "front" });

        sB.torso.lean = -dir * 10; sB.torso.squash = 0.95; sB.head.tilt = -dir * 10;
        sB.face.browAnger = -0.35; sB.face.browHeight = 0.5; sB.face.eyeSquint = 0.65; sB.face.mouthOpen = 0.08; sB.face.mouthCurve = -0.7; sB.face.sweatDrops = 0.9;
        Object.assign(sB.armL, { mode: "fk", shoulderAngle: 112, elbowAngle: -115, handPose: "fist", zOrder: "front" });
        Object.assign(sB.armR, { mode: "fk", shoulderAngle: 68, elbowAngle: 115, handPose: "fist", zOrder: "front" });
      } else if (kind === "punch" || kind === "fight") {
        const cyc = (localT * 0.85 * spd) % 1;
        setTurn(sA, dir * 0.72, dir * 0.6);
        setTurn(sB, -dir * 0.68, -dir * 0.55);
        const guardArmA = dir > 0 ? "armL" : "armR";
        const punchArmA = dir > 0 ? "armR" : "armL";
        Object.assign(sA[guardArmA], { mode: "fk", shoulderAngle: 90 - dir * 54, elbowAngle: -dir * 112, handPose: "fist", zOrder: "back" });
        Object.assign(sB.armL, { mode: "fk", shoulderAngle: 115, elbowAngle: -118, handPose: "fist", zOrder: "front" });
        Object.assign(sB.armR, { mode: "fk", shoulderAngle: 65, elbowAngle: 118, handPose: "fist", zOrder: "back" });

        if (cyc < 0.30) {
          sA.torso.lean = -dir * 8; sA.torso.turn = dir * 0.45;
          sA.face.browAnger = 0.9; sA.face.mouthOpen = 0.2;
          Object.assign(sA[punchArmA], { mode: "fk", shoulderAngle: 90 + dir * 72, elbowAngle: -dir * 105, handPose: "fist", zOrder: "front" });
          sB.torso.lean = -dir * 4; sB.face.browAnger = 0.6;
        } else if (cyc < 0.56) {
          const hitX = bx - dir * 10 * scB;
          const hitY = by - 134 * scB;
          sA.torso.lean = dir * 16; sA.torso.turn = dir * 0.84;
          sA.face.browAnger = 1.0; sA.face.mouthOpen = 0.75; sA.face.mouthCurve = -0.5;
          Object.assign(sA[punchArmA], { mode: "ik", ikAnchor: "palm", uprightHand: true, handPose: "fist", targetX: hitX, targetY: hitY, flipElbow: "auto", zOrder: "front" });
          if (cyc >= 0.34) {
            sB.torso.lean = -dir * 17; sB.head.tilt = -dir * 18;
            sB.face.browAnger = -0.4; sB.face.browHeight = 0.9; sB.face.eyeOpenL = sB.face.eyeOpenR = 1.25; sB.face.mouthOpen = 0.85; sB.face.sweatDrops = 1.0;
            if (cyc < 0.49) {
              interactionFxHtml += `<g transform="translate(${f(hitX)}, ${f(hitY)})"><polygon points="0,-24 6,-8 22,-14 10,0 24,10 6,10 0,26 -6,10 -24,10 -10,0 -22,-14 -6,-8" fill="#FFE066" stroke="#24211F" stroke-width="2.4" stroke-linejoin="round" /></g>`;
            }
          }
        } else {
          sA.torso.lean = dir * 6;
          sA.face.browAnger = 0.85; sA.face.mouthOpen = 0.15;
          Object.assign(sA[punchArmA], { mode: "fk", shoulderAngle: 90 - dir * 42, elbowAngle: -dir * 118, handPose: "fist", zOrder: "front" });
          sB.torso.lean = -dir * 6; sB.face.browAnger = 0.7;
        }
      }
    }

    const evalItem = (idx, visiting = new Set()) => {
      if (prepared[idx] || visiting.has(idx) || isCulled(idx)) return;
      visiting.add(idx);

      const obj = objectsArr[idx];
      const uid = obj.id || `obj_${idx}`;

      const depIds = [
        obj.attachTo,
        obj.armL?.grab?.target,
        obj.armR?.grab?.target,
        obj.legL?.grab?.target,
        obj.legR?.grab?.target
      ].filter(Boolean);

      for (const depId of depIds) {
        if (idxById.has(depId)) evalItem(idxById.get(depId), visiting);
      }

      const resolved = cuedList[idx];
      if (!resolved) return;
      const { fam, state: itemState } = resolved;
      const cuedObj = resolved.obj || obj;
      // 1) CARRY MODE: Snap object's "Hold Me Here" grip point onto parent's hand/seat anchor
      if (obj.attachTo && solvedById[obj.attachTo]) {
        const parent = solvedById[obj.attachTo];
        const slot = obj.attachSlot || "seat";
        const anchor = parent.anchors?.[slot] || parent.rootPos;
        if (anchor) {
          if (!itemState.root) itemState.root = {};
          const defGrip = fam.getDefaultGrip ? fam.getDefaultGrip(itemState, fam.resolveBlueprint(itemState)) : null;
          if (C.computeAttachedTransform) {
            const xform = C.computeAttachedTransform(itemState, anchor, defGrip);
            itemState.root.x = xform.x;
            itemState.root.y = xform.y;
            itemState.root.rotation = xform.rotation;
            itemState.root.scale = xform.scale;
          } else {
            itemState.root.x = anchor.x + (obj.attachOffset?.x || 0);
            itemState.root.y = anchor.y + (obj.attachOffset?.y || 0);
            itemState.root.rotation = (itemState.root.rotation || 0) + (anchor.angle || 0);
          }
        }
      }

      // 2) REACH MODE: Bend character arms/legs via IK to grab target object's anchor
      for (const limbKey of ["armL", "armR", "legL", "legR"]) {
        const grab = itemState[limbKey]?.grab;
        if (grab && grab.target && solvedById[grab.target]) {
          const tSolved = solvedById[grab.target];
          const anchor = tSolved.anchors?.[grab.slot || "grip"] || tSolved.rootPos;
          if (anchor) {
            itemState[limbKey].mode = "ik";
            if (limbKey.startsWith("arm")) {
              itemState[limbKey].ikAnchor = "palm";
              itemState[limbKey].uprightHand = grab.uprightHand !== false;
              itemState[limbKey].handPose = grab.handPose || itemState[limbKey].handPose || "fist";
              itemState[limbKey].flipElbow = grab.flipElbow !== undefined ? grab.flipElbow : "auto";
            }
            itemState[limbKey].targetX = anchor.x + (grab.offsetX || 0);
            itemState[limbKey].targetY = anchor.y + (grab.offsetY || 0);
            if (grab.fingerWrap !== false && limbKey.startsWith("arm")) {
              const targetHandSlot = (grab.slot === "handL" || grab.slot === "handR") ? grab.slot : null;
              if (targetHandSlot) {
                if (!grabTargetCapsByHolder.has(uid)) grabTargetCapsByHolder.set(uid, []);
                grabTargetCapsByHolder.get(uid).push({ targetId: grab.target, targetSlot: targetHandSlot });
              }
              if (!grabCapsByTarget.has(grab.target)) grabCapsByTarget.set(grab.target, []);
              grabCapsByTarget.get(grab.target).push({
                holderIdx: idx,
                slot: limbKey === "armL" ? "handL" : "handR"
              });
            }
          }
        }
      }

      const bp = fam.resolveBlueprint(itemState);
      if (fam.id === "prop" && bp.id === "dorm_bed" && lyingByBedId.has(uid)) {
        const slInfo = lyingByBedId.get(uid);
        const bedSc = itemState.root?.scale ?? 1;
        if (!itemState.props) itemState.props = {};
        itemState.props._hasSleeper = true;
        itemState.props._sleeperUpper = slInfo.upperLen;
        if (!obj.props?.bedLength) {
          itemState.props.bedLength = Math.max(220, (slInfo.totalLen + 48 * bedSc) / Math.max(0.2, bedSc));
        }
      }
      const springState = getSpringFor(uid, fam, springKeyPrefix);
      const animState = fam.applyAnimation(itemState, bp, localT, {
        aliveEnabled, isCapturingGif: isExporting, scene: sceneObj.scene || sceneObj, isAttached: Boolean(obj.attachTo)
      });
      const solved = fam.solve(animState, bp, dt, { springState, physicsEnabled });
      solvedById[uid] = solved;
      const entry = { fam, bp, uid, obj: cuedObj, animState, solved };
      prepared[idx] = entry;
      preparedById[uid] = entry;
    };

    for (const { idx } of sorted) evalItem(idx);

    // Evaluate camera AFTER solving items so camera.follow tracks exact live character positions
    const cam = evaluateCamera(camCfg, prog01, localT, metrics, solvedById);

    for (const { idx } of sorted) {
      const item = prepared[idx];
      if (!item) continue;
      const o3Info = orbit3dOverrides.get(idx);
      let o3Op = o3Info ? o3Info.opacityMult : 1;
      if (o3Info?.nearFade) {
        const nf = typeof o3Info.nearFade === "object" ? o3Info.nearFade : {};
        const z0 = nf.startZoom ?? 0.78;
        const z1 = nf.fullZoom ?? 1.02;
        const s0 = nf.sinStart ?? -0.08;
        const s1 = nf.sinEnd ?? 0.22;
        const camIn = clamp((cam.zoom - z0) / Math.max(0.05, z1 - z0), 0, 1);
        const sinFade = clamp((o3Info.sinA - s0) / Math.max(0.05, s1 - s0), 0, 1);
        o3Op *= clamp(1 - camIn * sinFade, 0, 1);
      }
      if (o3Op <= 0.01) continue;
      let rawHtml = item.fam.render(item.animState, item.solved, item.bp, { uid: `${springKeyPrefix}_${item.uid}` });

      if (fx?.wrapObjectWithFX) {
        rawHtml = fx.wrapObjectWithFX(rawHtml, item.obj, item.solved, localT, sceneDur);
      } else {
        let op = item.obj.opacity ?? 1;
        if (item.obj.enter && localT < (item.obj.enter.delay || 0) + (item.obj.enter.duration || 0.4)) {
          const d = item.obj.enter.delay || 0;
          const dur = Math.max(0.05, item.obj.enter.duration || 0.4);
          op *= clamp((localT - d) / dur, 0, 1);
        }
        if (item.obj.exit && sceneDur > 0) {
          const dur = Math.max(0.05, item.obj.exit.duration || 0.4);
          const startExit = sceneDur - dur;
          if (localT > startExit) op *= clamp(1 - (localT - startExit) / dur, 0, 1);
        }
        if (op < 0.999) rawHtml = `<g opacity="${f(op)}">${rawHtml}</g>`;
      }

      // Finger-Wrap Layering (Carry Mode): draw curled fingers & thumb over held object's handle
      if (item.obj.attachTo && (item.obj.attachSlot === "handL" || item.obj.attachSlot === "handR") && item.obj.fingerWrap !== false) {
        const parentItem = preparedById[item.obj.attachTo];
        const parentOp = parentItem?.animState?.opacity ?? 1;
        const selfOp = item.animState?.opacity ?? item.obj?.opacity ?? 1;
        if (parentItem?.fam.renderHandGripCap && parentOp > 0.05 && selfOp > 0.05) {
          rawHtml += parentItem.fam.renderHandGripCap(parentItem.solved, parentItem.animState, parentItem.bp, item.obj.attachSlot);
        }
      }

      // Blanket-Cover Layering (Bed Mode): tuck sleeping character under the bed's front blanket
      if (item.obj.attachTo && item.obj.attachSlot === "lying") {
        const parentItem = preparedById[item.obj.attachTo];
        if (parentItem?.fam.renderCoverCap) {
          rawHtml += parentItem.fam.renderCoverCap(parentItem.solved, parentItem.animState, parentItem.bp, "lying");
        }
      }

      // Finger-Wrap Layering (Reach Mode): wrap fingers cleanly over whichever hand/object draws behind
      const grabCaps = grabCapsByTarget.get(item.uid);
      if (grabCaps) {
        for (const gc of grabCaps) {
          const holderItem = prepared[gc.holderIdx];
          if (holderItem && (holderItem.obj.z ?? 0) <= (item.obj.z ?? 0) && holderItem.fam.renderHandGripCap) {
            rawHtml += holderItem.fam.renderHandGripCap(holderItem.solved, holderItem.animState, holderItem.bp, gc.slot);
          }
        }
      }
      const targetHandCaps = grabTargetCapsByHolder.get(item.uid);
      if (targetHandCaps) {
        for (const tc of targetHandCaps) {
          const targetItem = preparedById[tc.targetId];
          if (targetItem && (targetItem.obj.z ?? 0) <= (item.obj.z ?? 0) && targetItem.fam.renderHandGripCap) {
            rawHtml += targetItem.fam.renderHandGripCap(targetItem.solved, targetItem.animState, targetItem.bp, tc.targetSlot);
          }
        }
      }

      if (o3Info) {
        const sxAttr = o3Info.scaleX !== 1
          ? ` transform="translate(${f(o3Info.x)}, ${f(o3Info.y)}) scale(${f(o3Info.scaleX)}, 1) translate(${f(-o3Info.x)}, ${f(-o3Info.y)})"`
          : "";
        const opAttr = o3Op < 0.995 ? ` opacity="${f(o3Op)}"` : "";
        if (sxAttr || opAttr) rawHtml = `<g${opAttr}${sxAttr}>${rawHtml}</g>`;
      }

      const pFactor = item.obj.parallax;
      if (typeof pFactor === "number" && pFactor !== 1) {
        const px = (cam.x - metrics.defaultCamX) * (1 - pFactor);
        const py = (cam.y - metrics.defaultCamY) * (1 - pFactor);
        rawHtml = `<g transform="translate(${f(px)}, ${f(py)})">${rawHtml}</g>`;
      }

      objectsHtml += rawHtml;
      if (allowOverlay && showRigOverlay && !isExporting && item.fam.renderOverlay) {
        overlayHtml += `<g data-obj-idx="${idx}">${item.fam.renderOverlay(item.solved, item.animState, item.bp)}</g>`;
      }
    }
    for (const ov of deferredArmOverlays) {
      const pItem = prepared[ov.idx];
      if (pItem?.fam.renderSingleArm) {
        objectsHtml += pItem.fam.renderSingleArm(pItem.solved, pItem.animState, pItem.bp, ov.slot);
      }
    }
    objectsHtml += interactionFxHtml;

    const moodInk = fx?.getMoodInk ? fx.getMoodInk(sceneObj, localT) : "#24211F";
    const sceneBackdropHtml = renderSceneBackdrop(sceneObj.scene || {}, null, false, moodInk, cam, metrics, localT);
    return { objectsHtml, overlayHtml, sceneBackdropHtml, count: sorted.length, cam };
  }

  function renderDefaultCaptions(captions, localT, metrics) {
    if (!Array.isArray(captions) || captions.length === 0) return "";
    let out = "";
    for (const cap of captions) {
      if (localT < (cap.from ?? 0) || localT > (cap.to ?? 999)) continue;
      const y = cap.y ?? (metrics.height - 82);
      const lines = C.wrapTextCanvas(cap.text || "", metrics.width - 56, "700 15px 'Noto Sans Ethiopic', Inter, sans-serif", 2);
      const boxH = lines.length * 22 + 16;
      out += `
        <g>
          <rect x="20" y="${f(y - boxH * 0.5)}" width="${f(metrics.width - 40)}" height="${f(boxH)}" rx="10" fill="rgba(20,19,17,0.84)" stroke="rgba(255,255,255,0.16)" stroke-width="1.2" />
          ${lines.map((ln, i) => `<text x="${f(metrics.width * 0.5)}" y="${f(y - (lines.length - 1) * 11 + i * 22 + 5)}" text-anchor="middle" fill="#FFF8EC" font-family="'Noto Sans Ethiopic', Inter, sans-serif" font-size="15" font-weight="700">${ln.replace(/&/g,"\x26amp;").replace(/</g,"\x26lt;")}</text>`).join("")}
        </g>
      `;
    }
    return out;
  }

  function applyCameraTransform(el, cam, metrics) {
    const cx = metrics.width * 0.5;
    const cy = metrics.height * 0.5;
    el.setAttribute(
      "transform",
      `translate(${f(cx)}, ${f(cy)}) rotate(${f(cam.rotation || 0)}) scale(${Number(cam.zoom || 1).toFixed(3)}) translate(${Number(-(cam.x ?? cx)).toFixed(2)}, ${Number(-(cam.y ?? cy)).toFixed(2)})`
    );
  }

  function renderMovieFrame(movieCfg, tMovie, dt) {
    const metrics = syncStageViewport(movieCfg);
    const fx = C.getFXPlugin();

    if (sceneRanges.length === 0) rebuildMovieTimeline(movieCfg);
    let range = sceneRanges[sceneRanges.length - 1];
    for (const r of sceneRanges) {
      if (tMovie >= r.start && tMovie < r.end) { range = r; break; }
    }
    if (!range) return movieCfg;

    activeSceneIdx = range.idx;
    const sc = range.scene;
    let localT = Math.max(0, tMovie - range.start);
    if (sc.freezeAt && localT > sc.freezeAt) localT = sc.freezeAt;
    const prog01 = clamp(localT / range.duration, 0, 1);

    // Active Scene Render first so camera.follow resolves against live solved targets
    const activeRes = renderMultiObjectSlice(sc, localT, range.duration, dt, `m_${range.id}`, metrics, true, prog01);
    const cam = activeRes.cam;
    applyCameraTransform(cameraWorld, cam, metrics);

    // Backdrop & Mood (cached to avoid redundant DOM rebuilds)
    if (fx?.renderBackdrop) {
      setSvgHtml(backdropLayer, fx.renderBackdrop(sc, localT, range.duration, metrics));
      setSvgHtml(atmosphereBackLayer, fx.renderAtmosphereBack ? fx.renderAtmosphereBack(sc, localT, range.duration, metrics, cam) : "");
      setSvgHtml(atmosphereFrontLayer, fx.renderAtmosphereFront ? fx.renderAtmosphereFront(sc, localT, range.duration, metrics, cam) : "");
      setSvgHtml(particlesLayer, fx.renderParticles ? fx.renderParticles(sc, localT, range.duration, metrics, cam) : "");
      setSvgHtml(screenFxLayer, fx.renderScreenFX ? fx.renderScreenFX(sc, localT, range.duration, metrics) : "");
    } else {
      setSvgHtml(backdropLayer, "");
      setSvgHtml(atmosphereBackLayer, "");
      setSvgHtml(atmosphereFrontLayer, "");
      setSvgHtml(particlesLayer, "");
      setSvgHtml(screenFxLayer, "");
    }

    setSvgHtml(sceneLayer, activeRes.sceneBackdropHtml);
    setSvgHtml(worldObjectsLayer, activeRes.objectsHtml);

    // Cross-Scene Transition Ghost Layer
    const trans = sc.transition;
    const transDur = trans?.duration ?? 0.45;
    if (range.idx > 0 && trans && trans.type && trans.type !== "cut" && localT < transDur) {
      ghostLayerActive = true;
      const prevRange = sceneRanges[range.idx - 1];
      const u = easeInOutCubic(clamp(localT / transDur, 0, 1));
      const prevRes = renderMultiObjectSlice(prevRange.scene, prevRange.duration, prevRange.duration, 0.016, `m_${prevRange.id}`, metrics, false);
      const prevCam = evaluateCamera(prevRange.scene.camera || prevRange.scene.scene?.camera, 1, prevRange.duration, metrics);

      if (fx?.applyTransition) {
        fx.applyTransition(trans.type, u, {
          transitionGhostLayer, sceneLayer, worldObjectsLayer, cameraWorld, prevHtml: prevRes.sceneBackdropHtml + prevRes.objectsHtml, prevCam, activeCam: cam, metrics
        });
      } else {
        transitionGhostLayer.style.display = "block";
        transitionGhostLayer.setAttribute("opacity", f(1 - u));
        transitionGhostLayer.innerHTML = prevRes.sceneBackdropHtml + prevRes.objectsHtml;
        worldObjectsLayer.setAttribute("opacity", f(u));
        sceneLayer.setAttribute("opacity", f(u));
      }
    } else if (ghostLayerActive) {
      ghostLayerActive = false;
      transitionGhostLayer.style.display = "none";
      transitionGhostLayer.innerHTML = "";
      transitionGhostLayer.removeAttribute("transform");
      transitionGhostLayer.removeAttribute("opacity");
      worldObjectsLayer.removeAttribute("opacity");
      worldObjectsLayer.removeAttribute("transform");
      sceneLayer.removeAttribute("opacity");
      sceneLayer.removeAttribute("transform");
    }

    if (showRigOverlay && !isExporting && activeRes.overlayHtml) {
      rigOverlayLayer.style.display = "block";
      setSvgHtml(rigOverlayLayer, activeRes.overlayHtml);
    } else if (rigOverlayLayer.style.display !== "none") {
      rigOverlayLayer.style.display = "none";
    }

    // Captions
    setSvgHtml(captionLayer, fx?.renderCaptions
      ? fx.renderCaptions(sc.captions, localT, metrics)
      : renderDefaultCaptions(sc.captions, localT, metrics));

    // Sync Timeline UI (only touch DOM when values change)
    timelineScrubber.value = tMovie.toFixed(2);
    const nextTc = `${formatTimecode(tMovie)} / ${formatTimecode(movieDuration)}`;
    if (nextTc !== lastTimeDisplay) {
      lastTimeDisplay = nextTc;
      timeDisplay.textContent = nextTc;
    }
    if (activeSceneIdx !== lastActiveSceneIdx) {
      lastActiveSceneIdx = activeSceneIdx;
      sceneTrack.querySelectorAll(".scene-block").forEach((el, i) => el.classList.toggle("active", i === activeSceneIdx));
      scenesContainer.querySelectorAll(".scene-card").forEach((el, i) => el.classList.toggle("active", i === activeSceneIdx));
      hudActor.textContent = movieCfg.title || "Movie";
      hudScene.textContent = `${range.idx + 1}/${sceneRanges.length} · ${range.name}`;
      hudAnim.textContent = sc.mood || "paper";
    }
    return movieCfg;
  }

  function evaluateAndRenderFrame(baseState, t, dt) {
    if (isMovie(baseState)) {
      return renderMovieFrame(baseState, t, dt);
    }

    const metrics = syncStageViewport(baseState);
    const fx = C.getFXPlugin();
    transitionGhostLayer.style.display = "none";
    worldObjectsLayer.removeAttribute("opacity");
    sceneLayer.removeAttribute("opacity");

    setSvgHtml(captionLayer, fx?.renderCaptions
      ? fx.renderCaptions(baseState.captions, t, metrics)
      : renderDefaultCaptions(baseState.captions, t, metrics));

    if (isMultiScene(baseState)) {
      const res = renderMultiObjectSlice(baseState, t, 0, dt, "single_scene", metrics, true, 0);
      const cam = res.cam;
      applyCameraTransform(cameraWorld, cam, metrics);
      if (fx?.renderBackdrop && baseState.mood) {
        setSvgHtml(backdropLayer, fx.renderBackdrop(baseState, t, 10, metrics));
        setSvgHtml(atmosphereBackLayer, fx.renderAtmosphereBack ? fx.renderAtmosphereBack(baseState, t, 10, metrics, cam) : "");
        setSvgHtml(atmosphereFrontLayer, fx.renderAtmosphereFront ? fx.renderAtmosphereFront(baseState, t, 10, metrics, cam) : "");
        setSvgHtml(particlesLayer, fx.renderParticles ? fx.renderParticles(baseState, t, 10, metrics, cam) : "");
        setSvgHtml(screenFxLayer, fx.renderScreenFX ? fx.renderScreenFX(baseState, t, 10, metrics) : "");
      } else {
        setSvgHtml(backdropLayer, "");
        setSvgHtml(atmosphereBackLayer, "");
        setSvgHtml(atmosphereFrontLayer, "");
        setSvgHtml(particlesLayer, "");
        setSvgHtml(screenFxLayer, "");
      }
      sceneLayer.innerHTML = res.sceneBackdropHtml;
      worldObjectsLayer.innerHTML = res.objectsHtml;
      if (showRigOverlay && !isExporting && res.overlayHtml) {
        rigOverlayLayer.style.display = "block";
        rigOverlayLayer.innerHTML = res.overlayHtml;
      } else {
        rigOverlayLayer.style.display = "none";
      }
      hudActor.textContent = `Scene (${res.count} objs)`;
      hudScene.textContent = "Multi-Object";
      hudAnim.textContent = "loop";
      timeDisplay.textContent = formatTimecode(t);
      return baseState;
    }

    const cam = evaluateCamera(baseState.scene?.camera, 0, t, metrics);
    applyCameraTransform(cameraWorld, cam, metrics);
    if (fx?.renderBackdrop && baseState.mood) {
      setSvgHtml(backdropLayer, fx.renderBackdrop(baseState, t, 10, metrics));
      setSvgHtml(atmosphereBackLayer, fx.renderAtmosphereBack ? fx.renderAtmosphereBack(baseState, t, 10, metrics, cam) : "");
      setSvgHtml(atmosphereFrontLayer, fx.renderAtmosphereFront ? fx.renderAtmosphereFront(baseState, t, 10, metrics, cam) : "");
      setSvgHtml(particlesLayer, fx.renderParticles ? fx.renderParticles(baseState, t, 10, metrics, cam) : "");
      setSvgHtml(screenFxLayer, fx.renderScreenFX ? fx.renderScreenFX(baseState, t, 10, metrics) : "");
    } else {
      setSvgHtml(backdropLayer, "");
      setSvgHtml(atmosphereBackLayer, "");
      setSvgHtml(atmosphereFrontLayer, "");
      setSvgHtml(particlesLayer, "");
      setSvgHtml(screenFxLayer, "");
    }

    const famId = baseState.family || "character";
    const fam = C.getFamily(famId);
    if (!fam) return baseState;
    const bp = fam.resolveBlueprint(baseState);
    const springState = getSpringFor("__single__", fam, "single");
    const animState = fam.applyAnimation(baseState, bp, t, {
      aliveEnabled, isCapturingGif: isExporting, scene: baseState.scene
    });
    const solved = fam.solve(animState, bp, dt, { springState, physicsEnabled });
    lastSolvedSingle = solved;

    sceneLayer.innerHTML = renderSceneBackdrop(animState.scene || baseState.scene || {}, solved, true, "#24211F", cam, metrics);
    worldObjectsLayer.innerHTML = fam.render(animState, solved, bp, { uid: "single" });

    if (showRigOverlay && !isExporting && fam.renderOverlay) {
      rigOverlayLayer.style.display = "block";
      rigOverlayLayer.innerHTML = fam.renderOverlay(solved, animState, bp);
    } else {
      rigOverlayLayer.style.display = "none";
    }

    hudActor.textContent = bp.name;
    hudScene.textContent = "Single";
    hudAnim.textContent = animState.animation?.mode || "none";
    timeDisplay.textContent = formatTimecode(t);
    return animState;
  }

  function renderAtTime(tSeconds, dtStep = 0.016) {
    currentEvaluatedState = evaluateAndRenderFrame(targetConfig, tSeconds, dtStep);
    return currentEvaluatedState;
  }

  // =========================================================================
  // 5. MAIN STUDIO LOOP
  // =========================================================================
  function tick(now) {
    if (isExporting) {
      requestAnimationFrame(tick);
      return;
    }
    const dt = Math.min(0.08, Math.max(0.001, (now - lastFrameMs) / 1000));
    lastFrameMs = now;
    if (dt > 0) fpsCounter = fpsCounter * 0.85 + (1 / dt) * 0.15;
    hudFps.textContent = Math.round(fpsCounter);

    if (isMovie(targetConfig)) {
      if (!animPaused) {
        if (audioLoaded && !audioEl.paused && Number.isFinite(audioEl.currentTime)) {
          movieTime = audioEl.currentTime;
        } else {
          movieTime += dt;
        }
        if (movieTime >= movieDuration) {
          movieTime = 0;
          if (audioLoaded) audioEl.currentTime = 0;
        }
      }
      currentEvaluatedState = evaluateAndRenderFrame(targetConfig, movieTime, dt);
    } else {
      if (!animPaused) simTime += dt;
      let baseState = targetConfig;
      if (tweenDurationMs > 0) {
        const elapsed = now - tweenStartMs;
        if (elapsed < tweenDurationMs) {
          baseState = lerpState(tweenFromConfig, targetConfig, easeInOutCubic(clamp(elapsed / tweenDurationMs, 0, 1)));
        } else {
          tweenDurationMs = 0;
        }
      }
      currentEvaluatedState = evaluateAndRenderFrame(baseState, simTime, dt);
    }

    requestAnimationFrame(tick);
  }

  // =========================================================================
  // 6. UI EVENTS, TIMELINE & AUDIO SYNC
  // =========================================================================
  function togglePlayPause() {
    animPaused = !animPaused;
    btnPlayPause.textContent = animPaused ? "Play" : "Pause";
    btnPlayPause.classList.toggle("primary", !animPaused);
    if (audioLoaded) {
      if (animPaused) audioEl.pause();
      else {
        audioEl.currentTime = Math.min(movieTime, Math.max(0, (audioEl.duration || 999) - 0.05));
        audioEl.play().catch(() => {});
      }
    }
  }

  btnPlayPause.addEventListener("click", togglePlayPause);
  btnRewind.addEventListener("click", () => {
    movieTime = 0;
    simTime = 0;
    if (audioLoaded) audioEl.currentTime = 0;
    renderAtTime(0, 0.016);
  });

  timelineScrubber.addEventListener("input", () => {
    jumpToTime(parseFloat(timelineScrubber.value) || 0);
  });

  btnUploadAudio.addEventListener("click", () => audioFileInput.click());
  audioFileInput.addEventListener("change", (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const url = URL.createObjectURL(file);
    audioEl.src = url;
    audioEl.load();
    audioLoaded = true;
    audioStatusPill.textContent = file.name;
    audioStatusPill.classList.add("loaded");
    audioEl.onloadedmetadata = () => {
      setStatus(`Audio loaded: "${file.name}" (${audioEl.duration.toFixed(1)}s)`);
      if (!animPaused && isMovie(targetConfig)) {
        audioEl.currentTime = movieTime;
        audioEl.play().catch(() => {});
      }
    };
  });

  btnMuteAudio.addEventListener("click", () => {
    audioMuted = !audioMuted;
    audioEl.muted = audioMuted;
    btnMuteAudio.textContent = audioMuted ? "🔇" : "🔊";
  });

  aspectSelect.addEventListener("change", () => {
    aspectOverride = aspectSelect.value;
    syncStageViewport(targetConfig);
  });

  stageSelect.addEventListener("change", () => {
    const [kind, id] = stageSelect.value.split(":");
    if (kind === "movie") {
      const mv = C.getMoviePreset(id);
      if (!mv) return;
      applyNewConfig(deepClone(mv.state), false);
      setStatus(`Loaded ${mv.name}`);
      return;
    }
    if (kind === "scene") {
      const sc = C.getScenePreset(id);
      if (!sc) return;
      applyNewConfig(deepClone(sc.state), false);
      document.querySelectorAll("#presetButtons button").forEach(b => b.classList.toggle("active", b.dataset.scene === id));
      setStatus(`Loaded ${sc.name}`);
      return;
    }

    const fam = C.getFamily(kind);
    if (!fam) return;
    let nextCfg;
    if (!isMovie(targetConfig) && !isMultiScene(targetConfig) && (targetConfig.family || "character") === kind) {
      nextCfg = deepClone(targetConfig);
    } else {
      nextCfg = deepClone(fam.defaultState);
    }
    nextCfg.family = kind;
    nextCfg[fam.blueprintKey] = id;
    applyNewConfig(nextCfg, false);
    setStatus(`Switched to "${fam.blueprints[id].name}"`);
  });

  presetButtons.addEventListener("click", (e) => {
    const btn = e.target.closest("button");
    if (!btn) return;
    if (btn.dataset.movie) {
      const mv = C.getMoviePreset(btn.dataset.movie);
      if (!mv) return;
      stageSelect.value = `movie:${mv.id}`;
      applyNewConfig(deepClone(mv.state), false);
      setStatus(`Loaded ${mv.name}`);
      return;
    }
    if (btn.dataset.scene) {
      const sc = C.getScenePreset(btn.dataset.scene);
      if (!sc) return;
      document.querySelectorAll("#presetButtons button").forEach(b => b.classList.remove("active"));
      btn.classList.add("active");
      stageSelect.value = `scene:${sc.id}`;
      applyNewConfig(deepClone(sc.state), false);
      setStatus(`Loaded ${sc.name}`);
      return;
    }
    const name = btn.dataset.preset;
    const fam = C.getFamily(targetConfig.family || "character");
    if (!fam || !fam.presets[name]) return;
    document.querySelectorAll("#presetButtons button").forEach(b => b.classList.remove("active"));
    btn.classList.add("active");
    const nextCfg = deepClone(fam.presets[name]);
    nextCfg.family = fam.id;
    nextCfg[fam.blueprintKey] = targetConfig[fam.blueprintKey] || fam.defaultBlueprint;
    applyNewConfig(nextCfg, true);
    setStatus(`Loaded preset "${name}" on ${fam.blueprints[nextCfg[fam.blueprintKey]].name}`);
  });

  document.getElementById("btnApplyJson").addEventListener("click", () => {
    try {
      const parsed = JSON.parse(jsonInput.value);
      if (isMovie(parsed)) {
        applyNewConfig(parsed, false);
        setStatus(`Applied Movie (${parsed.scenes.length} scenes, ${movieDuration.toFixed(1)}s)!`);
        return;
      }
      if (isMultiScene(parsed)) {
        applyNewConfig(parsed, true);
        setStatus(`Applied Multi-Object Scene (${parsed.objects.length} objects)!`);
        return;
      }
      const famId = parsed.family || (!isMovie(targetConfig) && !isMultiScene(targetConfig) ? (targetConfig.family || "character") : "character");
      const fam = C.getFamily(famId) || charFamily;
      const baseWithActor = deepClone(fam.defaultState);
      if (!parsed[fam.blueprintKey] && !isMovie(targetConfig) && !isMultiScene(targetConfig) && (targetConfig.family || "character") === famId) {
        baseWithActor[fam.blueprintKey] = targetConfig[fam.blueprintKey];
      }
      const finalState = chkMergeBase.checked ? deepMerge(baseWithActor, parsed) : parsed;
      finalState.family = fam.id;
      applyNewConfig(finalState, true);
      document.querySelectorAll("#presetButtons button").forEach(b => b.classList.remove("active"));
      setStatus("Applied JSON successfully!");
    } catch (err) {
      setStatus("JSON Error: " + err.message, true);
    }
  });

  document.getElementById("btnFormatJson").addEventListener("click", () => {
    try {
      jsonInput.value = JSON.stringify(JSON.parse(jsonInput.value), null, 2);
      setStatus("Formatted JSON.");
    } catch (err) {
      setStatus("Cannot format invalid JSON: " + err.message, true);
    }
  });

  document.getElementById("btnClearJson").addEventListener("click", () => {
    jsonInput.value = "";
    jsonInput.focus();
    setStatus("JSON editor cleared.");
  });

  document.getElementById("btnPasteJson").addEventListener("click", async () => {
    try {
      const txt = await navigator.clipboard.readText();
      if (!txt || !txt.trim()) {
        setStatus("Clipboard is empty.", true);
        return;
      }
      jsonInput.value = txt;
      document.getElementById("btnApplyJson").click();
    } catch {
      jsonInput.focus();
      setStatus("Tap inside the box and paste manually (clipboard read blocked).", true);
    }
  });

  document.getElementById("btnCopyJson").addEventListener("click", async () => {
    try { await navigator.clipboard.writeText(jsonInput.value); setStatus("Copied JSON to clipboard."); }
    catch { jsonInput.select(); document.execCommand("copy"); setStatus("Copied JSON."); }
  });

  document.getElementById("btnCopyManifest").addEventListener("click", async () => {
    const manifestJson = JSON.stringify(C.exportManifest(), null, 2);
    try { await navigator.clipboard.writeText(manifestJson); setStatus("Copied AI Director Menu JSON to clipboard!"); }
    catch { jsonInput.value = manifestJson; jsonInput.select(); document.execCommand("copy"); setStatus("AI Menu placed in editor & copied!"); }
  });

  document.getElementById("btnResetBase").addEventListener("click", () => {
    if (isMovie(targetConfig)) {
      const mv = C.listMoviePresets()[0];
      if (mv) applyNewConfig(deepClone(mv.state), false);
      setStatus("Reset Movie.");
      return;
    }
    if (isMultiScene(targetConfig)) {
      const firstScene = C.listScenePresets()[0];
      if (firstScene) applyNewConfig(deepClone(firstScene.state), false);
      setStatus("Reset Multi-Object Scene.");
      return;
    }
    const fam = C.getFamily(targetConfig.family || "character") || charFamily;
    const resetCfg = deepClone(fam.defaultState);
    resetCfg[fam.blueprintKey] = targetConfig[fam.blueprintKey] || fam.defaultBlueprint;
    applyNewConfig(resetCfg, true);
    document.querySelectorAll("#presetButtons button").forEach(b => b.classList.toggle("active", b.dataset.preset === fam.defaultPreset));
    setStatus(`Reset to Base ${fam.label}.`);
  });

  document.getElementById("btnRigOverlay").addEventListener("click", (e) => {
    showRigOverlay = !showRigOverlay;
    e.target.classList.toggle("active", showRigOverlay);
  });

  document.getElementById("btnAlive").addEventListener("click", (e) => {
    aliveEnabled = !aliveEnabled;
    e.target.classList.toggle("active", aliveEnabled);
  });

  document.getElementById("btnPhysics").addEventListener("click", (e) => {
    physicsEnabled = !physicsEnabled;
    e.target.classList.toggle("active", physicsEnabled);
  });
  const btnInkFx = document.getElementById("btnInkFx");
  function syncInkFxMode() {
    document.body.classList.toggle("fast-preview", !inkFxEnabled);
    if (btnInkFx) btnInkFx.classList.toggle("active", inkFxEnabled);
  }
  if (btnInkFx) {
    btnInkFx.addEventListener("click", () => {
      inkFxEnabled = !inkFxEnabled;
      syncInkFxMode();
    });
  }
  syncInkFxMode();

  document.querySelectorAll(".tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".tab-btn").forEach(b => b.classList.remove("active"));
      document.querySelectorAll(".tab-pane").forEach(p => p.classList.remove("active"));
      btn.classList.add("active");
      document.getElementById(btn.dataset.tab).classList.add("active");
    });
  });

  // Pointer Dragging & Camera Pan/Zoom
  let activeDragHandle = null;
  let dragStart = null;
  function clientToWorld(clientX, clientY) {
    const m = getStageMetrics(targetConfig, aspectOverride);
    const rect = svgEl.getBoundingClientRect();
    const svgX = ((clientX - rect.left) / rect.width) * m.width;
    const svgY = ((clientY - rect.top) / rect.height) * m.height;
    const cam = currentEvaluatedState.scene?.camera || { x: m.defaultCamX, y: m.defaultCamY, zoom: 1 };
    return { x: (svgX - m.width * 0.5) / (cam.zoom || 1) + (cam.x ?? m.defaultCamX), y: (svgY - m.height * 0.5) / (cam.zoom || 1) + (cam.y ?? m.defaultCamY) };
  }

  svgEl.addEventListener("pointerdown", (e) => {
    const handle = e.target.closest(".ik-handle");
    if (handle) {
      const objWrap = handle.closest("[data-obj-idx]");
      const objIdx = objWrap ? parseInt(objWrap.dataset.objIdx, 10) : null;
      activeDragHandle = handle.dataset.handle;
      dragStart = {
        clientX: e.clientX, clientY: e.clientY, objIdx,
        headTurn: targetConfig.head?.turn || 0, headPitch: targetConfig.head?.pitch || 0, headTilt: targetConfig.head?.tilt || 0,
        torsoTurn: targetConfig.torso?.turn || 0, torsoLean: targetConfig.torso?.lean || 0
      };
    } else if (!isMovie(targetConfig)) {
      activeDragHandle = "pan";
      const m = getStageMetrics(targetConfig, aspectOverride);
      const cam = targetConfig.scene?.camera || { x: m.defaultCamX, y: m.defaultCamY, zoom: 1 };
      dragStart = { clientX: e.clientX, clientY: e.clientY, camX: cam.x ?? m.defaultCamX, camY: cam.y ?? m.defaultCamY, zoom: cam.zoom || 1 };
    }
    if (activeDragHandle) svgEl.setPointerCapture(e.pointerId);
  });

  svgEl.addEventListener("pointermove", (e) => {
    if (!activeDragHandle || !dragStart) return;
    tweenDurationMs = 0;
    const m = getStageMetrics(targetConfig, aspectOverride);
    const rect = svgEl.getBoundingClientRect();
    const scaleSvg = m.width / (rect.width || m.width);
    const dxScreen = (e.clientX - dragStart.clientX) * scaleSvg;
    const dyScreen = (e.clientY - dragStart.clientY) * scaleSvg;

    if (activeDragHandle === "pan") {
      if (!targetConfig.scene) targetConfig.scene = {};
      if (!targetConfig.scene.camera) targetConfig.scene.camera = { x: m.defaultCamX, y: m.defaultCamY, zoom: 1 };
      targetConfig.scene.camera.x = Math.round(dragStart.camX - dxScreen / dragStart.zoom);
      targetConfig.scene.camera.y = Math.round(dragStart.camY - dyScreen / dragStart.zoom);
    } else if (isMovie(targetConfig) && dragStart.objIdx !== null) {
      const sc = sceneRanges[activeSceneIdx]?.scene;
      const obj = sc?.objects?.[dragStart.objIdx];
      if (!obj) return;
      const pt = clientToWorld(e.clientX, e.clientY);
      if (!obj.root) obj.root = {};
      if (activeDragHandle === "root") { obj.root.x = Math.round(pt.x); obj.root.y = Math.round(pt.y); }
    } else if (isMultiScene(targetConfig) && dragStart.objIdx !== null) {
      const obj = targetConfig.objects[dragStart.objIdx];
      if (!obj) return;
      const pt = clientToWorld(e.clientX, e.clientY);
      if (!obj.root) obj.root = {};
      if (activeDragHandle === "root") { obj.root.x = Math.round(pt.x); obj.root.y = Math.round(pt.y); }
    } else if (activeDragHandle === "head" && targetConfig.head) {
      if (e.shiftKey) targetConfig.head.tilt = Math.round(clamp(dragStart.headTilt + dxScreen * 0.45, -40, 40));
      else {
        targetConfig.head.turn = Number(clamp(dragStart.headTurn + dxScreen * 0.015, -2, 2).toFixed(2));
        targetConfig.head.pitch = Number(clamp(dragStart.headPitch - dyScreen * 0.015, -1, 1).toFixed(2));
      }
    } else if (activeDragHandle === "torso" && targetConfig.torso) {
      const prevT = targetConfig.torso.turn ?? 0;
      const nextT = Number(clamp(dragStart.torsoTurn + dxScreen * 0.014, -2, 2).toFixed(2));
      targetConfig.torso.turn = nextT;
      if (targetConfig.head) {
        targetConfig.head.turn = Number(clamp((targetConfig.head.turn ?? 0) + (nextT - prevT), -2, 2).toFixed(2));
      }
      targetConfig.torso.lean = Math.round(clamp(dragStart.torsoLean + dxScreen * 0.25 - dyScreen * 0.2, -45, 45));
    } else if (activeDragHandle === "root") {
      const pt = clientToWorld(e.clientX, e.clientY);
      targetConfig.root.x = Math.round(pt.x);
      targetConfig.root.y = Math.round(pt.y);
    } else if (targetConfig[activeDragHandle]) {
      const pt = clientToWorld(e.clientX, e.clientY);
      targetConfig[activeDragHandle].mode = "ik";
      targetConfig[activeDragHandle].targetX = Math.round(pt.x);
      targetConfig[activeDragHandle].targetY = Math.round(pt.y);
    }
    syncTextareaFromConfig(targetConfig);
    syncSlidersFromConfig(targetConfig);
  });

  svgEl.addEventListener("pointerup", () => { activeDragHandle = null; dragStart = null; });
  svgEl.addEventListener("wheel", (e) => {
    if (isMovie(targetConfig)) return;
    e.preventDefault();
    const m = getStageMetrics(targetConfig, aspectOverride);
    if (!targetConfig.scene) targetConfig.scene = {};
    const cam = targetConfig.scene.camera || (targetConfig.scene.camera = { x: m.defaultCamX, y: m.defaultCamY, zoom: 1 });
    cam.zoom = Number(clamp((cam.zoom || 1) - Math.sign(e.deltaY) * 0.08, 0.45, 1.8).toFixed(2));
    syncTextareaFromConfig(targetConfig);
    syncSlidersFromConfig(targetConfig);
  }, { passive: false });

  // =========================================================================
  // 7. GIF, BULK ZIP & HD VIDEO EXPORT HANDLERS
  // =========================================================================
  function getCycleSpecForConfig(cfg) {
    if (isMovie(cfg)) {
      const dur = Math.min(movieDuration || 5, 12);
      const totalFrames = Math.round(clamp(dur * 15, 18, 90));
      return { mode: "movie", cycleDur: dur, totalFrames, delayCs: Math.max(4, Math.round((dur / totalFrames) * 100)) };
    }
    if (isMultiScene(cfg)) {
      let bestSpec = { mode: "scene", cycleDur: 2.8, totalFrames: 42, delayCs: 6 };
      for (const obj of cfg.objects) {
        const resolved = resolveSceneItemState(obj);
        if (resolved?.fam.getCycleSpec) {
          const spec = resolved.fam.getCycleSpec(resolved.state);
          if (spec.mode && spec.mode !== "none") {
            bestSpec = spec;
            if (resolved.fam.id === "character") break;
          }
        }
      }
      return bestSpec;
    }
    const fam = C.getFamily(cfg.family || "character");
    return fam?.getCycleSpec ? fam.getCycleSpec(cfg) : { mode: "loop", cycleDur: 1.4, totalFrames: 24, delayCs: 6 };
  }

  document.getElementById("btnSaveGif").addEventListener("click", async () => {
    const btn = document.getElementById("btnSaveGif");
    if (btn.disabled || isExporting) return;
    btn.disabled = true;
    const wasPaused = animPaused;
    animPaused = true;
    isExporting = true;

    try {
      const m = getStageMetrics(targetConfig, aspectOverride);
      const { mode, cycleDur, totalFrames, delayCs } = getCycleSpecForConfig(targetConfig);
      const W = 312, H = Math.round(312 * (m.height / m.width));
      const dtStep = cycleDur / totalFrames;
      for (let i = 0; i < totalFrames; i++) evaluateAndRenderFrame(targetConfig, i * dtStep, dtStep);

      const xmlFrames = [];
      for (let i = 0; i < totalFrames; i++) {
        btn.textContent = `GIF ${i + 1}/${totalFrames}`;
        setStatus(`Capturing GIF frame ${i + 1}/${totalFrames}...`);
        currentEvaluatedState = evaluateAndRenderFrame(targetConfig, i * dtStep, dtStep);
        await new Promise(r => requestAnimationFrame(r));
        xmlFrames.push(cleanSvgXmlForRaster(svgEl));
      }

      btn.textContent = "Raster...";
      const frames = await rasterizeXmlFrames(xmlFrames, W, H, "#FCF7EE", (cur, tot) => {
        btn.textContent = `Rast ${cur}/${tot}`;
        setStatus(`Rasterizing GIF frame ${cur}/${tot}...`);
      });
      const gifBlob = await encodeFramesToGifBlob(frames, W, H, delayCs, (cur, tot) => {
        btn.textContent = `Enc ${cur}/${tot}`;
        setStatus(`Encoding GIF frame ${cur}/${tot}...`);
      });
      const dlUrl = URL.createObjectURL(gifBlob);
      const a = document.createElement("a");
      a.href = dlUrl;
      a.download = isMovie(targetConfig) ? "movie-preview.gif" : (isMultiScene(targetConfig) ? `scene-${mode}.gif` : `${targetConfig[C.getFamily(targetConfig.family || "character").blueprintKey]}-${mode}.gif`);
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(dlUrl), 4000);
      setStatus(`Saved ${a.download} (${(gifBlob.size / 1024).toFixed(0)} KB)!`);
    } catch (err) {
      console.error("GIF Export Error:", err);
      const stackTop = err?.stack ? "\n" + String(err.stack).split("\n").slice(0, 4).join("\n") : "";
      setStatus(`GIF Export Error — ${err?.name || "Error"}: ${err?.message || String(err)}${stackTop}`, true);
    } finally {
      isExporting = false;
      animPaused = wasPaused;
      btn.disabled = false;
      btn.textContent = "Save GIF";
    }
  });

  document.getElementById("btnBulkGif").addEventListener("click", async () => {
    const bulkBtn = document.getElementById("btnBulkGif");
    if (bulkBtn.disabled || isExporting) return;
    bulkBtn.disabled = true;
    const wasPaused = animPaused;
    animPaused = true;
    isExporting = true;
    let pool = null;

    try {
      const m = getStageMetrics(targetConfig, aspectOverride);
      const W = 312, H = Math.round(312 * (m.height / m.width));
      const jobsList = [];
      if (isMovie(targetConfig)) {
        sceneRanges.forEach(r => jobsList.push({ name: r.id, cfg: deepClone(r.scene) }));
      } else if (isMultiScene(targetConfig)) {
        for (const sc of C.listScenePresets()) jobsList.push({ name: sc.id, cfg: deepClone(sc.state) });
      } else {
        const fam = C.getFamily(targetConfig.family || "character") || charFamily;
        const bpId = targetConfig[fam.blueprintKey] || fam.defaultBlueprint;
        for (const pName of Object.keys(fam.presets)) {
          const poseCfg = deepClone(fam.presets[pName]);
          poseCfg.family = fam.id;
          poseCfg[fam.blueprintKey] = bpId;
          jobsList.push({ name: `${bpId}-${pName}`, cfg: poseCfg });
        }
      }

      const captured = [];
      for (let idx = 0; idx < jobsList.length; idx++) {
        const job = jobsList[idx];
        bulkBtn.textContent = `Snap ${idx + 1}/${jobsList.length}`;
        springBank.clear();
        const { totalFrames, cycleDur, delayCs } = getCycleSpecForConfig(job.cfg);
        const dtStep = cycleDur / totalFrames;
        for (let i = 0; i < totalFrames; i++) evaluateAndRenderFrame(job.cfg, i * dtStep, dtStep);
        const xmlFrames = [];
        for (let i = 0; i < totalFrames; i++) {
          evaluateAndRenderFrame(job.cfg, i * dtStep, dtStep);
          xmlFrames.push(cleanSvgXmlForRaster(svgEl));
        }
        captured.push({ name: job.name, delayCs, xmlFrames });
        await new Promise(r => setTimeout(r, 0));
      }

      const rasterized = await Promise.all(captured.map(async (item) => ({
        name: item.name, delayCs: item.delayCs, frames: await rasterizeXmlFrames(item.xmlFrames, W, H)
      })));

      const zipEntries = [];
      try {
        pool = createGifWorkerPool(Math.min(jobsList.length, Math.max(2, navigator.hardwareConcurrency || 4)));
        let nextIdx = 0;
        const runWorker = (worker) => new Promise((resolve, reject) => {
          const dispatchNext = () => {
            if (nextIdx >= rasterized.length) { resolve(); return; }
            const jIdx = nextIdx++;
            const job = rasterized[jIdx];
            const buffers = job.frames.map(fr => fr.buffer);
            worker.onmessage = (ev) => {
              if (ev.data.error) { reject(new Error(ev.data.error)); return; }
              zipEntries[jIdx] = { name: `${job.name}.gif`, bytes: new Uint8Array(ev.data.bytes) };
              dispatchNext();
            };
            worker.postMessage({ id: jIdx, buffers, width: W, height: H, delayCs: job.delayCs }, buffers);
          };
          dispatchNext();
        });
        await Promise.all(pool.workers.map(w => runWorker(w)));
      } catch {
        await Promise.all(rasterized.map(async (job, idx) => {
          const blob = await encodeFramesToGifBlob(job.frames, W, H, job.delayCs);
          zipEntries[idx] = { name: `${job.name}.gif`, bytes: new Uint8Array(await blob.arrayBuffer()) };
        }));
      }

      const zipBlob = buildZipBlob(zipEntries);
      const zipUrl = URL.createObjectURL(zipBlob);
      const a = document.createElement("a");
      a.href = zipUrl; a.download = "anime-studio-bundle.zip";
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(zipUrl), 5000);
      setStatus(`Saved ${a.download} (${zipEntries.length} GIFs)!`);
    } catch (err) {
      console.error("Bulk GIF Error:", err);
      const stackTop = err?.stack ? "\n" + String(err.stack).split("\n").slice(0, 4).join("\n") : "";
      setStatus(`Bulk GIF Error — ${err?.name || "Error"}: ${err?.message || String(err)}${stackTop}`, true);
    } finally {
      if (pool) pool.dispose();
      springBank.clear();
      isExporting = false;
      animPaused = wasPaused;
      bulkBtn.disabled = false;
      bulkBtn.textContent = "Bulk (.zip)";
    }
  });

  document.getElementById("btnExportVideo").addEventListener("click", async () => {
    const exporter = C.getExporterPlugin();
    if (!exporter || !exporter.exportVideo) {
      setStatus("HD Video Exporter loads in Wave 4! Use Save GIF for preview right now.", true);
      return;
    }
    await exporter.exportVideo();
  });

  // Expose Clean Studio API for Wave 4 HD Video+Audio Exporter
  window.AnimeStudio = {
    getSvgElement: () => svgEl,
    getCurrentConfig: () => targetConfig,
    getStageMetrics: () => getStageMetrics(targetConfig, aspectOverride),
    getTimelineInfo: () => ({
      isMovie: isMovie(targetConfig),
      totalDuration: isMovie(targetConfig) ? movieDuration : 4.0,
      currentTime: movieTime,
      sceneRanges
    }),
    renderAtTime,
    getAudioElement: () => (audioLoaded ? audioEl : null),
    setExporting: (flag) => {
      isExporting = Boolean(flag);
      if (flag) {
        animPaused = true;
        btnPlayPause.textContent = "Play";
        if (audioLoaded) audioEl.pause();
      }
    },
    setStatus,
    insertAsset: (objCfg, mode = "add") => {
      if (mode === "replace" || (!isMovie(targetConfig) && !isMultiScene(targetConfig) && mode === "replace")) {
        applyNewConfig(deepClone(objCfg), false);
        setStatus(`Replaced stage with ${objCfg.content?.icon || objCfg.blueprint}`);
        return;
      }
      if (isMovie(targetConfig)) {
        const sc = sceneRanges[activeSceneIdx]?.scene || targetConfig.scenes[0];
        if (!Array.isArray(sc.objects)) sc.objects = [];
        sc.objects.push(deepClone(objCfg));
        syncTextareaFromConfig(targetConfig);
        rebuildMovieTimeline(targetConfig);
        renderAtTime(movieTime, 0.016);
        setStatus(`Added asset to "${sc.name || "active scene"}"!`);
        return;
      }
      if (isMultiScene(targetConfig)) {
        targetConfig.objects.push(deepClone(objCfg));
        syncTextareaFromConfig(targetConfig);
        renderAtTime(simTime, 0.016);
        setStatus("Added asset to current scene!");
        return;
      }
      const prevObj = deepClone(targetConfig);
      prevObj.id = "base_obj";
      prevObj.z = 1;
      const promoted = {
        scene: deepClone(prevObj.scene || { showGroundLine: true, groundY: 444, camera: { x: 195, y: 266, zoom: 0.92 } }),
        objects: [prevObj, deepClone(objCfg)]
      };
      applyNewConfig(promoted, false);
      setStatus("Promoted stage to Multi-Object Scene and added asset!");
    }
  };

  // =========================================================================
  // 8. BOOTSTRAP ENGINE
  // =========================================================================
  populateStageDropdown();
  populateGuideTab();
  const initialMovie = C.getMoviePreset("demoDirectorReel");
  if (initialMovie) {
    applyNewConfig(deepClone(initialMovie.state), false);
    stageSelect.value = "movie:demoDirectorReel";
  } else {
    applyNewConfig(deepClone(charFamily.defaultState), false);
  }
  requestAnimationFrame(tick);
})();