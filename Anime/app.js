(() => {
  "use strict";

  const C = window.AnimeCore;
  const {
    DEG, clamp, easeInOutCubic,
    deepClone, deepMerge, lerpState,
    renderSceneBackdrop,
    cleanSvgXmlForRaster, rasterizeXmlFrames, encodeFramesToGifBlob,
    createGifWorkerPool, buildZipBlob
  } = C;

  // =========================================================================
  // 1. ENGINE RUNTIME STATE
  // =========================================================================
  const charFamily = C.getFamily("character");
  let targetConfig = deepClone(charFamily.defaultState);
  let tweenFromConfig = deepClone(targetConfig);
  let tweenStartMs = 0;
  let tweenDurationMs = 0;

  const springBank = new Map();
  function getSpringFor(id, family) {
    if (!springBank.has(id)) {
      springBank.set(id, family.createSpringState ? family.createSpringState() : {});
    }
    return springBank.get(id);
  }

  let animPaused = false;
  let isCapturingGif = false;
  let aliveEnabled = true;
  let physicsEnabled = true;
  let showRigOverlay = false;
  let simTime = 0;
  let lastFrameMs = performance.now();
  let fpsCounter = 60;
  let currentEvaluatedState = deepClone(targetConfig);
  let lastSolvedSingle = null;
  let lastSceneObjects = [];

  // DOM References
  const svgEl = document.getElementById("characterSvg");
  const cameraWorld = document.getElementById("cameraWorld");
  const sceneLayer = document.getElementById("sceneLayer");
  const worldObjectsLayer = document.getElementById("worldObjectsLayer");
  const rigOverlayLayer = document.getElementById("rigOverlayLayer");

  const stageSelect = document.getElementById("stageSelect");
  const presetButtons = document.getElementById("presetButtons");
  const jsonInput = document.getElementById("jsonInput");
  const jsonStatus = document.getElementById("jsonStatus");
  const chkMergeBase = document.getElementById("chkMergeBase");
  const chkTween = document.getElementById("chkTween");
  const slidersContainer = document.getElementById("slidersContainer");
  const guideContainer = document.getElementById("guideContainer");
  const hudActor = document.getElementById("hudActor");
  const hudAnim = document.getElementById("hudAnim");
  const hudFps = document.getElementById("hudFps");

  const isMultiScene = (cfg) => Array.isArray(cfg?.objects);

  // =========================================================================
  // 2. STAGE SELECTOR, PRESETS, SLIDERS & GUIDE UI BUILDERS
  // =========================================================================
  function populateStageDropdown() {
    stageSelect.innerHTML = "";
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
  }

  function populateGuideTab() {
    let html = `
      <div class="group-card">
        <h3>Modular Family Architecture</h3>
        <p>Everything inside <code>Anime/</code> runs on one shared engine (<code>core.js</code>). Each object family lives in its own plugin file so you can stack animals, vehicles, and props cleanly.</p>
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
        <h3>Multi-Object Stage JSON</h3>
        <p>Put an <code>"objects": [...]</code> list in JSON to combine characters, buildings, and props on one stage. Each item supports <code>family</code>, <code>blueprint</code>/<code>character</code>, <code>preset</code>, <code>root</code>, and depth <code>z</code>.</p>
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
    if (isMultiScene(cfg)) {
      if (activeSliderFamilyId === "__scene__") return;
      activeSliderFamilyId = "__scene__";
      sliderInputs = [];
      slidersContainer.innerHTML = `
        <div class="group-card">
          <h3>Multi-Object Stage Camera</h3>
          <div class="slider-row"><label>Camera X</label><input id="camXRange" type="range" min="0" max="390" step="1" /><span id="camXVal"></span></div>
          <div class="slider-row"><label>Camera Y</label><input id="camYRange" type="range" min="100" max="420" step="1" /><span id="camYVal"></span></div>
          <div class="slider-row"><label>Camera Zoom</label><input id="camZRange" type="range" min="0.45" max="1.8" step="0.02" /><span id="camZVal"></span></div>
        </div>
        <div class="group-card">
          <h3>Editing Stage Objects</h3>
          <p style="font-size:12px;color:var(--muted);line-height:1.5;">Turn on <strong>Show Core Points</strong> to drag any character or building directly on the canvas, or edit individual items in the <strong>JSON Driver</strong> tab.</p>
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
          }
          setByPath(targetConfig, item.path, num);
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

  function setStatus(msg, isErr = false) {
    jsonStatus.textContent = msg;
    jsonStatus.className = "json-status" + (isErr ? " error" : "");
  }

  function syncTextareaFromConfig(cfg) {
    jsonInput.value = JSON.stringify(cfg, null, 2);
  }

  function syncDropdownFromConfig(cfg) {
    if (isMultiScene(cfg)) return;
    const famId = cfg.family || "character";
    const fam = C.getFamily(famId);
    if (!fam) return;
    const bpId = cfg[fam.blueprintKey] || fam.defaultBlueprint;
    const val = `${famId}:${bpId}`;
    if ([...stageSelect.options].some(o => o.value === val)) stageSelect.value = val;
  }

  function syncLimbTweenModes(fromCfg, toCfg, rig) {
    if (!rig || isMultiScene(fromCfg) || isMultiScene(toCfg)) return;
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
    const sameMode = isMultiScene(newCfg) === isMultiScene(currentEvaluatedState) &&
      (isMultiScene(newCfg) || (newCfg.family || "character") === (currentEvaluatedState.family || "character"));

    if (useTween && chkTween.checked && sameMode) {
      tweenFromConfig = deepClone(currentEvaluatedState);
      syncLimbTweenModes(tweenFromConfig, newCfg, lastSolvedSingle);
      tweenStartMs = performance.now();
      tweenDurationMs = newCfg.animation?.transitionMs ?? 420;
    } else {
      tweenDurationMs = 0;
    }

    targetConfig = deepClone(newCfg);
    rebuildPresetBar(targetConfig);
    rebuildSliders(targetConfig);
    syncDropdownFromConfig(targetConfig);
    syncTextareaFromConfig(targetConfig);
    syncSlidersFromConfig(targetConfig);
  }

  // =========================================================================
  // 3. MULTI-OBJECT & SINGLE-OBJECT EVALUATOR + RENDERER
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

  function evaluateAndRenderFrame(baseState, t, dt) {
    const cam = baseState.scene?.camera || { x: 195, y: 250, zoom: 1 };
    cameraWorld.setAttribute(
      "transform",
      `translate(195, 250) scale(${Number(cam.zoom || 1).toFixed(3)}) translate(${Number(-(cam.x ?? 195)).toFixed(2)}, ${Number(-(cam.y ?? 250)).toFixed(2)})`
    );

    if (isMultiScene(baseState)) {
      const sorted = baseState.objects
        .map((obj, idx) => ({ obj, idx }))
        .sort((a, b) => (a.obj.z ?? 0) - (b.obj.z ?? 0));

      let objectsHtml = "";
      let overlayHtml = "";
      lastSceneObjects = [];
      const solvedById = {};
      const prepared = [];

      const evalItem = (obj, idx) => {
        const resolved = resolveSceneItemState(obj);
        if (!resolved) return;
        const { fam, state: itemState } = resolved;
        const uid = obj.id || `obj_${idx}`;
        if (obj.attachTo && solvedById[obj.attachTo]) {
          const parent = solvedById[obj.attachTo];
          const anchor = parent.anchors?.[obj.attachSlot || "seat"] || parent.rootPos;
          if (anchor) {
            if (!itemState.root) itemState.root = {};
            itemState.root.x = anchor.x + (obj.attachOffset?.x || 0);
            itemState.root.y = anchor.y + (obj.attachOffset?.y || 0);
            itemState.root.rotation = (itemState.root.rotation || 0) + (anchor.angle || 0);
          }
        }
        const bp = fam.resolveBlueprint(itemState);
        const springState = getSpringFor(uid, fam);
        const animState = fam.applyAnimation(itemState, bp, t, {
          aliveEnabled, isCapturingGif, scene: baseState.scene
        });
        const solved = fam.solve(animState, bp, dt, { springState, physicsEnabled });
        solvedById[uid] = solved;
        prepared[idx] = { fam, bp, uid, animState, solved };
        lastSceneObjects[idx] = { fam, solved, animState };
      };

      for (const { obj, idx } of sorted) { if (!obj.attachTo) evalItem(obj, idx); }
      for (const { obj, idx } of sorted) { if (obj.attachTo) evalItem(obj, idx); }

      for (const { idx } of sorted) {
        const item = prepared[idx];
        if (!item) continue;
        objectsHtml += item.fam.render(item.animState, item.solved, item.bp, { uid: item.uid });
        if (showRigOverlay && !isCapturingGif && item.fam.renderOverlay) {
          overlayHtml += `<g data-obj-idx="${idx}">${item.fam.renderOverlay(item.solved, item.animState, item.bp)}</g>`;
        }
      }

      sceneLayer.innerHTML = renderSceneBackdrop(baseState.scene || {}, null, false);
      worldObjectsLayer.innerHTML = objectsHtml;
      if (showRigOverlay && !isCapturingGif) {
        rigOverlayLayer.style.display = "block";
        rigOverlayLayer.innerHTML = overlayHtml;
      } else {
        rigOverlayLayer.style.display = "none";
      }

      hudActor.textContent = `Scene (${sorted.length} objs)`;
      hudAnim.textContent = "multi";
      return baseState;
    }

    const famId = baseState.family || "character";
    const fam = C.getFamily(famId);
    if (!fam) return baseState;
    const bp = fam.resolveBlueprint(baseState);
    const springState = getSpringFor("__single__", fam);
    const animState = fam.applyAnimation(baseState, bp, t, {
      aliveEnabled, isCapturingGif, scene: baseState.scene
    });
    const solved = fam.solve(animState, bp, dt, { springState, physicsEnabled });
    lastSolvedSingle = solved;

    sceneLayer.innerHTML = renderSceneBackdrop(animState.scene || baseState.scene || {}, solved, true);
    worldObjectsLayer.innerHTML = fam.render(animState, solved, bp, { uid: "single" });

    if (showRigOverlay && !isCapturingGif && fam.renderOverlay) {
      rigOverlayLayer.style.display = "block";
      rigOverlayLayer.innerHTML = fam.renderOverlay(solved, animState, bp);
    } else {
      rigOverlayLayer.style.display = "none";
    }

    hudActor.textContent = bp.name;
    hudAnim.textContent = animState.animation?.mode || "none";
    return animState;
  }

  // =========================================================================
  // 4. MAIN LOOP
  // =========================================================================
  function tick(now) {
    if (isCapturingGif) {
      requestAnimationFrame(tick);
      return;
    }
    const dt = Math.min(0.05, (now - lastFrameMs) / 1000);
    lastFrameMs = now;
    if (!animPaused) simTime += dt;

    if (dt > 0) fpsCounter = fpsCounter * 0.9 + (1 / dt) * 0.1;
    hudFps.textContent = Math.round(fpsCounter);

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
    requestAnimationFrame(tick);
  }

  // =========================================================================
  // 5. UI EVENTS & INTERACTIVE DRAGGING
  // =========================================================================
  stageSelect.addEventListener("change", () => {
    const [kind, id] = stageSelect.value.split(":");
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
    if (!isMultiScene(targetConfig) && (targetConfig.family || "character") === kind) {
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
      if (isMultiScene(parsed)) {
        applyNewConfig(parsed, true);
        setStatus(`Applied Multi-Object Scene (${parsed.objects.length} objects)!`);
        return;
      }
      const famId = parsed.family || (isMultiScene(targetConfig) ? "character" : (targetConfig.family || "character"));
      const fam = C.getFamily(famId) || charFamily;
      const baseWithActor = deepClone(fam.defaultState);
      if (!parsed[fam.blueprintKey] && !isMultiScene(targetConfig) && (targetConfig.family || "character") === famId) {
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

  document.getElementById("btnCopyJson").addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(jsonInput.value);
      setStatus("Copied JSON to clipboard.");
    } catch {
      jsonInput.select();
      document.execCommand("copy");
      setStatus("Copied JSON.");
    }
  });
  document.getElementById("btnCopyManifest").addEventListener("click", async () => {
    const manifestJson = JSON.stringify(C.exportManifest(), null, 2);
    try {
      await navigator.clipboard.writeText(manifestJson);
      setStatus("Copied AI Menu JSON to clipboard! Paste into your AI prompt.");
    } catch {
      jsonInput.value = manifestJson;
      jsonInput.select();
      document.execCommand("copy");
      setStatus("AI Menu placed in editor & copied!");
    }
  });

  document.getElementById("btnResetBase").addEventListener("click", () => {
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
    e.target.textContent = showRigOverlay ? "Hide Core Points" : "Show Core Points";
  });

  document.getElementById("btnPause").addEventListener("click", (e) => {
    animPaused = !animPaused;
    e.target.classList.toggle("active", animPaused);
    e.target.textContent = animPaused ? "Resume Anim" : "Pause Anim";
  });

  document.getElementById("btnAlive").addEventListener("click", (e) => {
    aliveEnabled = !aliveEnabled;
    e.target.classList.toggle("active", aliveEnabled);
  });

  document.getElementById("btnPhysics").addEventListener("click", (e) => {
    physicsEnabled = !physicsEnabled;
    e.target.classList.toggle("active", physicsEnabled);
  });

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
    const rect = svgEl.getBoundingClientRect();
    const svgX = ((clientX - rect.left) / rect.width) * 390;
    const svgY = ((clientY - rect.top) / rect.height) * 500;
    const cam = currentEvaluatedState.scene?.camera || { x: 195, y: 250, zoom: 1 };
    return { x: (svgX - 195) / (cam.zoom || 1) + (cam.x ?? 195), y: (svgY - 250) / (cam.zoom || 1) + (cam.y ?? 250) };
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
    } else {
      activeDragHandle = "pan";
      const cam = targetConfig.scene?.camera || { x: 195, y: 250, zoom: 1 };
      dragStart = { clientX: e.clientX, clientY: e.clientY, camX: cam.x ?? 195, camY: cam.y ?? 250, zoom: cam.zoom || 1 };
    }
    svgEl.setPointerCapture(e.pointerId);
  });

  svgEl.addEventListener("pointermove", (e) => {
    if (!activeDragHandle || !dragStart) return;
    tweenDurationMs = 0;
    const rect = svgEl.getBoundingClientRect();
    const scaleSvg = 390 / (rect.width || 390);
    const dxScreen = (e.clientX - dragStart.clientX) * scaleSvg;
    const dyScreen = (e.clientY - dragStart.clientY) * scaleSvg;

    if (activeDragHandle === "pan") {
      if (!targetConfig.scene) targetConfig.scene = {};
      if (!targetConfig.scene.camera) targetConfig.scene.camera = { x: 195, y: 250, zoom: 1 };
      targetConfig.scene.camera.x = Math.round(dragStart.camX - dxScreen / dragStart.zoom);
      targetConfig.scene.camera.y = Math.round(dragStart.camY - dyScreen / dragStart.zoom);
    } else if (isMultiScene(targetConfig) && dragStart.objIdx !== null) {
      const obj = targetConfig.objects[dragStart.objIdx];
      if (!obj) return;
      const pt = clientToWorld(e.clientX, e.clientY);
      if (!obj.root) obj.root = {};
      if (activeDragHandle === "root") {
        obj.root.x = Math.round(pt.x);
        obj.root.y = Math.round(pt.y);
      } else if (obj[activeDragHandle] || (obj.family || "character") === "character") {
        if (!obj[activeDragHandle]) obj[activeDragHandle] = {};
        obj[activeDragHandle].mode = "ik";
        obj[activeDragHandle].targetX = Math.round(pt.x);
        obj[activeDragHandle].targetY = Math.round(pt.y);
      }
    } else if (activeDragHandle === "head" && targetConfig.head) {
      if (e.shiftKey) {
        targetConfig.head.tilt = Math.round(clamp(dragStart.headTilt + dxScreen * 0.45, -40, 40));
      } else {
        targetConfig.head.turn = Number(clamp(dragStart.headTurn + dxScreen * 0.015, -1, 1).toFixed(2));
        targetConfig.head.pitch = Number(clamp(dragStart.headPitch - dyScreen * 0.015, -1, 1).toFixed(2));
      }
    } else if (activeDragHandle === "torso" && targetConfig.torso) {
      targetConfig.torso.turn = Number(clamp(dragStart.torsoTurn + dxScreen * 0.014, -1, 1).toFixed(2));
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
    e.preventDefault();
    if (!targetConfig.scene) targetConfig.scene = {};
    const cam = targetConfig.scene.camera || (targetConfig.scene.camera = { x: 195, y: 250, zoom: 1 });
    cam.zoom = Number(clamp((cam.zoom || 1) - Math.sign(e.deltaY) * 0.08, 0.45, 1.8).toFixed(2));
    syncTextareaFromConfig(targetConfig);
    syncSlidersFromConfig(targetConfig);
  }, { passive: false });
  svgEl.addEventListener("dblclick", () => {
    if (!targetConfig.scene) targetConfig.scene = {};
    targetConfig.scene.camera = { x: 195, y: 250, zoom: 1.0 };
    syncTextareaFromConfig(targetConfig);
    syncSlidersFromConfig(targetConfig);
  });

  // =========================================================================
  // 6. GIF & BULK ZIP EXPORT HANDLERS
  // =========================================================================
  function getCycleSpecForConfig(cfg) {
    if (isMultiScene(cfg)) {
      let bestSpec = { mode: "scene", cycleDur: 2.8, totalFrames: 42, delayCs: 6 };
      for (const obj of cfg.objects) {
        const resolved = resolveSceneItemState(obj);
        if (resolved && resolved.fam.getCycleSpec) {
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

  function serializeCfgSvgFrames(cfg) {
    const { mode, cycleDur, totalFrames, delayCs } = getCycleSpecForConfig(cfg);
    const dtStep = cycleDur / totalFrames;
    for (let i = 0; i < totalFrames; i++) {
      evaluateAndRenderFrame(cfg, i * dtStep, dtStep);
    }
    const xmlFrames = [];
    for (let i = 0; i < totalFrames; i++) {
      evaluateAndRenderFrame(cfg, i * dtStep, dtStep);
      xmlFrames.push(cleanSvgXmlForRaster(svgEl));
    }
    return { mode, totalFrames, delayCs, xmlFrames };
  }

  document.getElementById("btnSaveGif").addEventListener("click", async () => {
    const btn = document.getElementById("btnSaveGif");
    const bulkBtn = document.getElementById("btnBulkGif");
    if (btn.disabled) return;
    btn.disabled = true;
    bulkBtn.disabled = true;
    const wasPaused = animPaused;
    const savedTime = simTime;
    animPaused = true;
    isCapturingGif = true;

    try {
      const { mode, cycleDur, totalFrames, delayCs } = getCycleSpecForConfig(targetConfig);
      const W = 312, H = 400;
      const dtStep = cycleDur / totalFrames;
      for (let i = 0; i < totalFrames; i++) {
        evaluateAndRenderFrame(targetConfig, i * dtStep, dtStep);
      }

      const xmlFrames = [];
      for (let i = 0; i < totalFrames; i++) {
        btn.textContent = `GIF ${i + 1}/${totalFrames}`;
        setStatus(`Capturing frame ${i + 1} of ${totalFrames}...`);
        currentEvaluatedState = evaluateAndRenderFrame(targetConfig, i * dtStep, dtStep);
        await new Promise(r => requestAnimationFrame(r));
        xmlFrames.push(cleanSvgXmlForRaster(svgEl));
      }

      btn.textContent = "Encoding...";
      setStatus("Encoding GIF...");
      const frames = await rasterizeXmlFrames(xmlFrames, W, H);
      const gifBlob = await encodeFramesToGifBlob(frames, W, H, delayCs);
      const dlUrl = URL.createObjectURL(gifBlob);
      const a = document.createElement("a");
      a.href = dlUrl;
      if (isMultiScene(targetConfig)) {
        a.download = `scene-${mode}.gif`;
      } else {
        const fam = C.getFamily(targetConfig.family || "character");
        const bpId = targetConfig[fam.blueprintKey] || fam.defaultBlueprint;
        a.download = `${bpId}-${mode}.gif`;
      }
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(dlUrl), 4000);
      setStatus(`Saved ${a.download} (${(gifBlob.size / 1024).toFixed(0)} KB, ${totalFrames} frames)!`);
    } catch (err) {
      setStatus("GIF Export Error: " + err.message, true);
    } finally {
      isCapturingGif = false;
      simTime = savedTime;
      animPaused = wasPaused;
      btn.disabled = false;
      bulkBtn.disabled = false;
      btn.textContent = "Save GIF";
    }
  });

  document.getElementById("btnBulkGif").addEventListener("click", async () => {
    const bulkBtn = document.getElementById("btnBulkGif");
    const saveBtn = document.getElementById("btnSaveGif");
    if (bulkBtn.disabled) return;
    bulkBtn.disabled = true;
    saveBtn.disabled = true;
    const wasPaused = animPaused;
    const savedTime = simTime;
    animPaused = true;
    isCapturingGif = true;

    let pool = null;
    try {
      const W = 312, H = 400;
      const jobsList = [];

      if (isMultiScene(targetConfig)) {
        for (const sc of C.listScenePresets()) {
          jobsList.push({ name: sc.id, cfg: deepClone(sc.state) });
        }
        if (jobsList.length === 0) jobsList.push({ name: "custom-scene", cfg: deepClone(targetConfig) });
      } else {
        const fam = C.getFamily(targetConfig.family || "character") || charFamily;
        const bpId = targetConfig[fam.blueprintKey] || fam.defaultBlueprint;
        for (const pName of Object.keys(fam.presets)) {
          const poseCfg = deepClone(fam.presets[pName]);
          poseCfg.family = fam.id;
          poseCfg[fam.blueprintKey] = bpId;
          if (targetConfig.characterOverrides && Object.keys(targetConfig.characterOverrides).length > 0) {
            poseCfg.characterOverrides = deepClone(targetConfig.characterOverrides);
          }
          jobsList.push({ name: `${bpId}-${pName}`, cfg: poseCfg });
        }
      }

      const captured = [];
      for (let idx = 0; idx < jobsList.length; idx++) {
        const job = jobsList[idx];
        bulkBtn.textContent = `Snap ${idx + 1}/${jobsList.length}`;
        setStatus(`Capturing "${job.name}" (${idx + 1}/${jobsList.length})...`);
        springBank.clear();
        const spec = serializeCfgSvgFrames(job.cfg);
        captured.push({ name: job.name, ...spec });
        await new Promise(r => setTimeout(r, 0));
      }

      bulkBtn.textContent = "Rasterizing...";
      setStatus(`Rasterizing ${captured.length} items in parallel...`);
      const rasterized = await Promise.all(
        captured.map(async (item) => ({
          name: item.name,
          delayCs: item.delayCs,
          frames: await rasterizeXmlFrames(item.xmlFrames, W, H)
        }))
      );

      let encodedCount = 0;
      const zipEntries = [];
      try {
        const poolSize = Math.min(jobsList.length, Math.max(2, navigator.hardwareConcurrency || 4));
        pool = createGifWorkerPool(poolSize);
        let nextIdx = 0;

        const runWorker = (worker) => new Promise((resolve, reject) => {
          const dispatchNext = () => {
            if (nextIdx >= rasterized.length) { resolve(); return; }
            const jobIdx = nextIdx++;
            const job = rasterized[jobIdx];
            const buffers = job.frames.map(fArr => fArr.buffer);
            worker.onmessage = (ev) => {
              if (ev.data.error) { reject(new Error(ev.data.error)); return; }
              encodedCount++;
              bulkBtn.textContent = `GIFs ${encodedCount}/${rasterized.length}`;
              setStatus(`Encoded ${job.name}.gif (${encodedCount}/${rasterized.length}) in parallel...`);
              zipEntries[jobIdx] = { name: `${job.name}.gif`, bytes: new Uint8Array(ev.data.bytes) };
              dispatchNext();
            };
            worker.onerror = (err) => reject(new Error(err.message || "Worker error"));
            worker.postMessage({ id: jobIdx, buffers, width: W, height: H, delayCs: job.delayCs }, buffers);
          };
          dispatchNext();
        });

        await Promise.all(pool.workers.map(w => runWorker(w)));
      } catch {
        setStatus("Parallel worker fallback encoding...");
        await Promise.all(rasterized.map(async (job, idx) => {
          const blob = await encodeFramesToGifBlob(job.frames, W, H, job.delayCs);
          zipEntries[idx] = { name: `${job.name}.gif`, bytes: new Uint8Array(await blob.arrayBuffer()) };
          encodedCount++;
          bulkBtn.textContent = `GIFs ${encodedCount}/${rasterized.length}`;
        }));
      }

      bulkBtn.textContent = "Zipping...";
      const zipBlob = buildZipBlob(zipEntries);
      const zipUrl = URL.createObjectURL(zipBlob);
      const a = document.createElement("a");
      a.href = zipUrl;
      const prefix = isMultiScene(targetConfig) ? "scenes" : (targetConfig[C.getFamily(targetConfig.family || "character").blueprintKey] || "bundle");
      a.download = `${prefix}-all.zip`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(zipUrl), 5000);
      setStatus(`Saved ${a.download} (${zipEntries.length} GIFs, ${(zipBlob.size / 1024).toFixed(0)} KB)!`);
    } catch (err) {
      setStatus("Bulk GIF Error: " + err.message, true);
    } finally {
      if (pool) pool.dispose();
      springBank.clear();
      isCapturingGif = false;
      simTime = savedTime;
      animPaused = wasPaused;
      bulkBtn.disabled = false;
      saveBtn.disabled = false;
      bulkBtn.textContent = "Bulk GIF (.zip)";
    }
  });

  // =========================================================================
  // 7. BOOTSTRAP ENGINE
  // =========================================================================
  populateStageDropdown();
  populateGuideTab();
  applyNewConfig(deepClone(charFamily.defaultState), false);
  requestAnimationFrame(tick);
})();