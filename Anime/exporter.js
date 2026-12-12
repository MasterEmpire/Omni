(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  let cachedFontCss = null;

  async function fetchWithTimeout(url, ms = 2500) {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), ms);
    try {
      return await fetch(url, { signal: ctrl.signal });
    } finally {
      clearTimeout(timer);
    }
  }

  function importWithTimeout(url, ms = 2500) {
    return Promise.race([
      import(url),
      new Promise((_, rej) => setTimeout(() => rej(new Error(`CDN import timeout (${ms}ms): ${url}`)), ms))
    ]);
  }

  async function getEmbeddedFontStyleTag() {
    if (cachedFontCss !== null) return cachedFontCss;
    try {
      const cssUrl = "https://fonts.googleapis.com/css2?family=Inter:wght@500;600;700&family=Noto+Sans+Ethiopic:wght@400;600;700;800&family=Noto+Serif+Ethiopic:wght@600;700&display=swap";
      const res = await fetchWithTimeout(cssUrl, 2500);
      if (!res.ok) throw new Error(`Font CSS HTTP ${res.status}`);
      let css = await res.text();
      const urls = [...new Set([...css.matchAll(/url\((https:\/\/[^)]+)\)/g)].map(m => m[1]))].slice(0, 10);

      await Promise.all(urls.map(async (u) => {
        try {
          const fRes = await fetchWithTimeout(u, 2500);
          if (!fRes.ok) return;
          const buf = await fRes.arrayBuffer();
          const bytes = new Uint8Array(buf);
          let bin = "";
          const chunk = 0x8000;
          for (let i = 0; i < bytes.length; i += chunk) {
            bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
          }
          const b64 = btoa(bin);
          const mime = u.endsWith(".woff2") ? "font/woff2" : "font/ttf";
          css = css.split(u).join(`data:${mime};base64,${b64}`);
        } catch {}
      }));

      cachedFontCss = `<style type="text/css">${css.replace(/</g, "\x26lt;")}</style>`;
    } catch {
      cachedFontCss = "";
    }
    return cachedFontCss;
  }

  function buildCleanExportSvg(svgEl, fontStyleTag, fastMode) {
    let xml = new XMLSerializer().serializeToString(svgEl)
      .replace(/<rect\b[^>]*paperGrainRect[^>]*>(?:<\/rect>)?/gi, "")
      .replace(/<rect\b[^>]*paperGrain[^>]*>(?:<\/rect>)?/gi, "");

    if (fastMode) {
      xml = xml.replace(/\sfilter="url\(#(?:inkBleed|pencilTooth|paperGrain|softWash|neonGlow)\)"/gi, "");
    }
    if (!/xmlns=/.test(xml.slice(0, 180))) {
      xml = xml.replace("<svg", '<svg xmlns="http://www.w3.org/2000/svg"');
    }
    if (fontStyleTag) {
      xml = xml.replace(/<defs>/i, `<defs>${fontStyleTag}`);
    }
    return xml;
  }

  function applySubtlePaperGrain(ctx, W, H, frameIdx) {
    ctx.save();
    ctx.fillStyle = "rgba(95, 82, 65, 0.02)";
    const seed = (frameIdx * 73) % 97;
    for (let i = 0; i < 90; i++) {
      const gx = ((i * 197 + seed * 31) % W);
      const gy = ((i * 313 + seed * 59) % H);
      ctx.fillRect(gx, gy, 2, 2);
    }
    ctx.restore();
  }

  function loadImgSrc(src, W, H, timeoutMs = 8000, label = "SVG") {
    return new Promise((resolve, reject) => {
      const img = new Image();
      img.width = W;
      img.height = H;
      const timer = setTimeout(() => reject(new Error(`${label} timeout (${timeoutMs}ms)`)), timeoutMs);
      img.onload = () => { clearTimeout(timer); resolve(img); };
      img.onerror = () => { clearTimeout(timer); reject(new Error(`${label} decode failed`)); };
      img.src = src;
    });
  }

  async function rasterizeSvgOntoCanvas(svgXml, canvas, ctx, W, H, frameIdx, withGrain) {
    let img;
    const dataUrl = C.svgXmlToBase64Url ? C.svgXmlToBase64Url(svgXml) : ("data:image/svg+xml;charset=utf-8," + encodeURIComponent(svgXml));
    try {
      img = await loadImgSrc(dataUrl, W, H, 8000, `Frame ${frameIdx + 1} (data-url)`);
    } catch (dataErr) {
      const blob = new Blob([svgXml], { type: "image/svg+xml;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      try {
        img = await loadImgSrc(url, W, H, 6000, `Frame ${frameIdx + 1} (blob-url)`);
      } catch (blobErr) {
        throw new Error(`Frame ${frameIdx + 1} raster failed: ${dataErr.message} | ${blobErr.message}`);
      } finally {
        URL.revokeObjectURL(url);
      }
    }
    if (img.decode) { try { await img.decode(); } catch {} }
    ctx.fillStyle = "#FCF7EE";
    ctx.fillRect(0, 0, W, H);
    ctx.drawImage(img, 0, 0, W, H);
    if (withGrain) applySubtlePaperGrain(ctx, W, H, frameIdx);
  }

  function canvasToFastBlob(canvas, quality = 0.84) {
    return new Promise((resolve) => {
      canvas.toBlob((blob) => {
        if (blob) resolve(blob);
        else canvas.toBlob((pngBlob) => resolve(pngBlob), "image/png");
      }, "image/jpeg", quality);
    });
  }

  function pickSupportedVideoMime() {
    const candidates = [
      "video/mp4;codecs=avc1.42E01E,mp4a.40.2",
      "video/mp4",
      "video/webm;codecs=vp9,opus",
      "video/webm;codecs=vp8,opus",
      "video/webm;codecs=vp9",
      "video/webm"
    ];
    for (const mime of candidates) {
      if (typeof MediaRecorder !== "undefined" && MediaRecorder.isTypeSupported(mime)) return mime;
    }
    return "";
  }

  function askExportProfile() {
    return new Promise((resolve) => {
      const overlay = document.createElement("div");
      overlay.style.cssText = "position:fixed;inset:0;background:rgba(12,11,10,0.78);z-index:9999;display:flex;align-items:center;justify-content:center;padding:16px;backdrop-filter:blur(4px);";
      overlay.innerHTML = `
        <div style="background:#22201d;border:1px solid #3a3630;border-radius:12px;padding:18px;max-width:340px;width:100%;color:#efe9de;font-family:Inter,sans-serif;box-shadow:0 20px 50px rgba(0,0,0,0.6);">
          <h3 style="font-size:15px;margin-bottom:6px;color:#e09248;">Choose Video Export Speed</h3>
          <p style="font-size:12px;color:#a69f93;line-height:1.45;margin-bottom:14px;">Pick <strong>Fast Test</strong> to preview timing, scenes, and captions quickly, or <strong>Final HD</strong> for crisp full-texture publishing.</p>
          <div style="display:flex;flex-direction:column;gap:8px;">
            <button id="expFastBtn" style="background:#e09248;color:#191613;border:none;border-radius:8px;padding:10px 12px;font-weight:700;font-size:13px;cursor:pointer;text-align:left;">
              ⚡ Fast Test (270p · 10-12fps · Ultra-Fast)
              <div style="font-size:11px;font-weight:500;opacity:0.85;margin-top:2px;">Skips filters & font fetch · Best for mobile previews</div>
            </button>
            <button id="expHdBtn" style="background:#27373c;color:#cde8f0;border:1px solid #3b5861;border-radius:8px;padding:10px 12px;font-weight:600;font-size:13px;cursor:pointer;text-align:left;">
              🎬 Final HD (1080p · 24fps · Full Ink)
              <div style="font-size:11px;font-weight:400;opacity:0.8;margin-top:2px;">Full pencil texture & maximum sharpness</div>
            </button>
            <button id="expCancelBtn" style="background:transparent;color:#a69f93;border:1px solid #3a3630;border-radius:8px;padding:7px;font-size:12px;cursor:pointer;margin-top:2px;">Cancel</button>
          </div>
        </div>
      `;
      document.body.appendChild(overlay);
      const finish = (val) => { overlay.remove(); resolve(val); };
      overlay.querySelector("#expFastBtn").onclick = () => finish("fast");
      overlay.querySelector("#expHdBtn").onclick = () => finish("hd");
      overlay.querySelector("#expCancelBtn").onclick = () => finish(null);
      overlay.onclick = (e) => { if (e.target === overlay) finish(null); };
    });
  }

  async function resampleAudioTo48k(audioSrc, targetDur) {
    const AC = window.AudioContext || window.webkitAudioContext;
    const tmpCtx = new AC();
    try {
      const resp = await fetch(audioSrc);
      const arr = await resp.arrayBuffer();
      const decoded = await tmpCtx.decodeAudioData(arr);
      const ch = Math.min(2, decoded.numberOfChannels || 1);
      const totalSamples = Math.max(4800, Math.ceil(targetDur * 48000));
      const offCtx = new OfflineAudioContext(ch, totalSamples, 48000);
      const src = offCtx.createBufferSource();
      src.buffer = decoded;
      src.connect(offCtx.destination);
      src.start(0);
      return await offCtx.startRendering();
    } finally {
      try { await tmpCtx.close(); } catch {}
    }
  }

  async function tryWebCodecsExport(opts) {
    const { svgEl, studio, W, H, fps, totalDur, totalFrames, fastMode, fontStyleTag, audioEl, btn, bitrate } = opts;
    if (typeof VideoEncoder === "undefined" || typeof VideoFrame === "undefined") return null;

    let WebMMuxer;
    try {
      WebMMuxer = await importWithTimeout("https://cdn.jsdelivr.net/npm/webm-muxer@5.1.4/build/webm-muxer.mjs", 2500);
    } catch {
      try {
        WebMMuxer = await importWithTimeout("https://cdn.jsdelivr.net/npm/webm-muxer@5.0.2/build/webm-muxer.mjs", 2500);
      } catch {
        return null;
      }
    }

    // Negotiate supported VideoEncoder codec
    let vCodec = "vp09.00.10.08";
    let muxVideoCodec = "V_VP9";
    const vp9Ok = await VideoEncoder.isConfigSupported({ codec: vCodec, width: W, height: H, bitrate, framerate: fps }).catch(() => ({ supported: false }));
    if (!vp9Ok.supported) {
      vCodec = "vp8";
      muxVideoCodec = "V_VP8";
      const vp8Ok = await VideoEncoder.isConfigSupported({ codec: vCodec, width: W, height: H, bitrate, framerate: fps }).catch(() => ({ supported: false }));
      if (!vp8Ok.supported) return null;
    }

    let audioBuf48 = null;
    let useAudioEnc = false;
    if (audioEl && audioEl.src && typeof AudioEncoder !== "undefined" && typeof AudioData !== "undefined") {
      try {
        audioBuf48 = await resampleAudioTo48k(audioEl.src, totalDur);
        const aOk = await AudioEncoder.isConfigSupported({ codec: "opus", sampleRate: 48000, numberOfChannels: audioBuf48.numberOfChannels, bitrate: 96000 });
        useAudioEnc = Boolean(aOk.supported);
      } catch {
        audioBuf48 = null;
        useAudioEnc = false;
      }
    }

    const muxOpts = {
      target: new WebMMuxer.ArrayBufferTarget(),
      video: { codec: muxVideoCodec, width: W, height: H, frameRate: fps },
      firstTimestampBehavior: "offset"
    };
    if (useAudioEnc && audioBuf48) {
      muxOpts.audio = { codec: "A_OPUS", sampleRate: 48000, numberOfChannels: audioBuf48.numberOfChannels };
    }

    const muxer = new WebMMuxer.Muxer(muxOpts);
    let encError = null;

    const videoEncoder = new VideoEncoder({
      output: (chunk, meta) => muxer.addVideoChunk(chunk, meta),
      error: (e) => { encError = e; }
    });
    videoEncoder.configure({ codec: vCodec, width: W, height: H, bitrate, framerate: fps });

    let audioEncoder = null;
    if (useAudioEnc && audioBuf48) {
      audioEncoder = new AudioEncoder({
        output: (chunk, meta) => muxer.addAudioChunk(chunk, meta),
        error: (e) => { encError = e; }
      });
      audioEncoder.configure({ codec: "opus", sampleRate: 48000, numberOfChannels: audioBuf48.numberOfChannels, bitrate: 96000 });
    }

    const workCanvas = document.createElement("canvas");
    workCanvas.width = W;
    workCanvas.height = H;
    const workCtx = workCanvas.getContext("2d", { alpha: false });

    const dt = 1 / fps;
    const frameDurUs = Math.round(1000000 / fps);

    for (let i = 0; i < totalFrames; i++) {
      if (encError) throw encError;
      studio.renderAtTime(i * dt, dt);
      const xml = buildCleanExportSvg(svgEl, fontStyleTag, fastMode);
      await rasterizeSvgOntoCanvas(xml, workCanvas, workCtx, W, H, i, !fastMode);

      let qWait = 0;
      while (videoEncoder.encodeQueueSize > 8) {
        if (encError) throw encError;
        if (qWait > 4500) throw new Error("VideoEncoder queue stalled (hardware/WebView backpressure)");
        await new Promise(r => setTimeout(r, 12));
        qWait += 12;
      }
      const frame = new VideoFrame(workCanvas, { timestamp: i * frameDurUs, duration: frameDurUs });
      videoEncoder.encode(frame, { keyFrame: i % (fps * 2) === 0 });
      frame.close();

      if (i % 3 === 0 || i === totalFrames - 1) {
        const pct = Math.round(((i + 1) / totalFrames) * 100);
        if (btn) btn.textContent = `Turbo ${pct}%`;
        studio.setStatus(`Turbo encoding ${W}×${H}: ${i + 1}/${totalFrames} (${pct}%)...`);
        await new Promise(r => setTimeout(r, 0));
      }
    }

    if (audioEncoder && audioBuf48) {
      if (btn) btn.textContent = "Audio...";
      const ch = audioBuf48.numberOfChannels;
      const len = audioBuf48.length;
      const chunkFrames = 4800; // 100ms chunks
      for (let off = 0; off < len; off += chunkFrames) {
        const n = Math.min(chunkFrames, len - off);
        const planar = new Float32Array(n * ch);
        for (let c = 0; c < ch; c++) {
          planar.set(audioBuf48.getChannelData(c).subarray(off, off + n), c * n);
        }
        const aData = new AudioData({
          format: "f32-planar",
          sampleRate: 48000,
          numberOfFrames: n,
          numberOfChannels: ch,
          timestamp: Math.round((off / 48000) * 1000000),
          data: planar
        });
        audioEncoder.encode(aData);
        aData.close();
      }
      await audioEncoder.flush();
    }

    await videoEncoder.flush();
    muxer.finalize();
    return new Blob([muxer.target.buffer], { type: "video/webm" });
  }

  async function mediaRecorderFallback(opts) {
    const { svgEl, studio, W, H, fps, totalDur, totalFrames, fastMode, fontStyleTag, audioEl, btn, bitrate } = opts;
    if (typeof MediaRecorder === "undefined") throw new Error("Neither WebCodecs nor MediaRecorder is supported.");

    const workCanvas = document.createElement("canvas");
    workCanvas.width = W;
    workCanvas.height = H;
    const workCtx = workCanvas.getContext("2d", { alpha: false });

    const dt = 1 / fps;
    const frameBlobs = [];
    const jpegQ = fastMode ? 0.72 : 0.88;
    for (let i = 0; i < totalFrames; i++) {
      studio.renderAtTime(i * dt, dt);
      const xml = buildCleanExportSvg(svgEl, fontStyleTag, fastMode);
      await rasterizeSvgOntoCanvas(xml, workCanvas, workCtx, W, H, i, !fastMode);
      frameBlobs.push(await canvasToFastBlob(workCanvas, jpegQ));
      if (i % 4 === 0 || i === totalFrames - 1) {
        const pct = Math.round(((i + 1) / totalFrames) * 100);
        if (btn) btn.textContent = `Snap ${pct}%`;
        studio.setStatus(`Capturing frames (${W}×${H}): ${i + 1}/${totalFrames} (${pct}%)...`);
        await new Promise(r => setTimeout(r, 0));
      }
    }

    const outCanvas = document.createElement("canvas");
    outCanvas.width = W;
    outCanvas.height = H;
    const outCtx = outCanvas.getContext("2d", { alpha: false });
    const tracks = [...outCanvas.captureStream(fps).getVideoTracks()];

    let audioCtx = null;
    let audioSource = null;
    if (audioEl && audioEl.src) {
      try {
        const AC = window.AudioContext || window.webkitAudioContext;
        audioCtx = new AC();
        const resp = await fetchWithTimeout(audioEl.src, 3500);
        const decoded = await audioCtx.decodeAudioData(await resp.arrayBuffer());
        const dest = audioCtx.createMediaStreamDestination();
        audioSource = audioCtx.createBufferSource();
        audioSource.buffer = decoded;
        audioSource.connect(dest);
        tracks.push(...dest.stream.getAudioTracks());
      } catch {}
    }

    const mimeType = pickSupportedVideoMime();
    const recOpts = { videoBitsPerSecond: bitrate };
    if (mimeType) recOpts.mimeType = mimeType;
    const recorder = new MediaRecorder(new MediaStream(tracks), recOpts);
    const chunks = [];
    recorder.ondataavailable = (e) => { if (e.data && e.data.size > 0) chunks.push(e.data); };
    const donePromise = new Promise((res, rej) => {
      recorder.onstop = res;
      recorder.onerror = (e) => rej(e.error || new Error("MediaRecorder error"));
    });

    const firstBmp = await createImageBitmap(frameBlobs[0]);
    outCtx.drawImage(firstBmp, 0, 0, W, H);
    firstBmp.close();

    recorder.start(250);
    if (audioCtx && audioSource) {
      if (audioCtx.state === "suspended") await audioCtx.resume();
      audioSource.start(0);
    }

    const startPerf = performance.now();
    let lastIdx = -1;
    await new Promise((resolveLoop) => {
      const step = async () => {
        const elapsed = (performance.now() - startPerf) / 1000;
        const idx = Math.min(totalFrames - 1, Math.floor(elapsed * fps));
        if (idx !== lastIdx && frameBlobs[idx]) {
          lastIdx = idx;
          const bmp = await createImageBitmap(frameBlobs[idx]);
          outCtx.drawImage(bmp, 0, 0, W, H);
          bmp.close();
          if (idx % 5 === 0) {
            const pct = Math.round(((idx + 1) / totalFrames) * 100);
            if (btn) btn.textContent = `Mux ${pct}%`;
            studio.setStatus(`Recording real-time stream: ${elapsed.toFixed(1)}s / ${totalDur.toFixed(1)}s (${pct}%)...`);
          }
        }
        if (elapsed >= totalDur) { resolveLoop(); return; }
        requestAnimationFrame(step);
      };
      requestAnimationFrame(step);
    });

    if (audioSource) { try { audioSource.stop(); } catch {} }
    recorder.stop();
    await donePromise;
    if (audioCtx) { try { await audioCtx.close(); } catch {} }
    const outType = (mimeType && mimeType.includes("mp4")) ? "video/mp4" : "video/webm";
    return new Blob(chunks, { type: outType });
  }

  async function exportVideo() {
    const studio = window.AnimeStudio;
    if (!studio) return;

    const btn = document.getElementById("btnExportVideo");
    const gifBtn = document.getElementById("btnSaveGif");
    const bulkBtn = document.getElementById("btnBulkGif");
    if (btn && btn.disabled) return;

    const profile = await askExportProfile();
    if (!profile) return;

    const fastMode = profile === "fast";
    if (btn) btn.disabled = true;
    if (gifBtn) gifBtn.disabled = true;
    if (bulkBtn) bulkBtn.disabled = true;
    studio.setExporting(true);

    try {
      const svgEl = studio.getSvgElement();
      const metrics = studio.getStageMetrics();
      const timeline = studio.getTimelineInfo();
      const audioEl = studio.getAudioElement();
      const cfg = studio.getCurrentConfig();

      let totalDur = timeline.isMovie ? timeline.totalDuration : 4.0;
      if (!timeline.isMovie && audioEl && Number.isFinite(audioEl.duration) && audioEl.duration > 0.5) {
        totalDur = audioEl.duration;
      }

      const W = fastMode ? (metrics.aspect === "9:16" ? 270 : 280) : (metrics.exportW || 1080);
      const H = fastMode ? (metrics.aspect === "9:16" ? 480 : 360) : (metrics.exportH || 1920);
      const fps = fastMode ? (totalDur > 18 ? 10 : 12) : 24;
      const bitrate = fastMode ? 900000 : 6500000;
      const totalFrames = Math.max(10, Math.round(totalDur * fps));

      if (btn) btn.textContent = "Assets...";
      if (window.AnimeUniversal?.preloadConfig) {
        studio.setStatus("Preloading external SVG & image assets...");
        await Promise.race([
          window.AnimeUniversal.preloadConfig(cfg),
          new Promise(r => setTimeout(r, 3000))
        ]);
      }

      let fontStyleTag = "";
      if (!fastMode) {
        if (btn) btn.textContent = "Fonts...";
        studio.setStatus(`Preparing Final HD (${W}×${H} @ ${fps}fps, ${totalFrames} frames)...`);
        fontStyleTag = await getEmbeddedFontStyleTag();
      } else {
        studio.setStatus(`Starting Fast Test (${W}×${H} @ ${fps}fps, ${totalFrames} frames)...`);
      }

      const opts = { svgEl, studio, W, H, fps, totalDur, totalFrames, fastMode, fontStyleTag, audioEl, btn, bitrate };
      let finalBlob = null;
      let wcFailNote = "";
      try {
        finalBlob = await tryWebCodecsExport(opts);
      } catch (wcErr) {
        wcFailNote = ` | WebCodecs skipped: ${wcErr?.name || "Error"}: ${wcErr?.message || wcErr}`;
        studio.setStatus("WebCodecs fallback -> MediaRecorder" + wcFailNote);
        finalBlob = null;
      }

      if (!finalBlob) {
        try {
          finalBlob = await mediaRecorderFallback(opts);
        } catch (mrErr) {
          throw new Error(`${mrErr?.name || "MediaRecorderError"}: ${mrErr?.message || mrErr}${wcFailNote}`);
        }
      }

      const ext = finalBlob.type.includes("mp4") ? "mp4" : "webm";
      const dlUrl = URL.createObjectURL(finalBlob);
      const safeTitle = String(cfg?.title || "anime-movie").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
      const a = document.createElement("a");
      a.href = dlUrl;
      a.download = `${safeTitle || "anime-movie"}-${fastMode ? "draft" : "hd"}-${W}x${H}.${ext}`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(dlUrl), 6000);

      studio.setStatus(`Exported ${a.download} (${(finalBlob.size / (1024 * 1024)).toFixed(2)} MB)!`);
    } catch (err) {
      console.error("Video Export Error:", err);
      const stackTop = err?.stack ? "\n" + String(err.stack).split("\n").slice(0, 4).join("\n") : "";
      studio.setStatus(`Video Export Failed — ${err?.name || "Error"}: ${err?.message || String(err)}${stackTop}`, true);
    } finally {
      studio.setExporting(false);
      studio.renderAtTime(0, 0.016);
      if (btn) { btn.disabled = false; btn.textContent = "Export HD Video"; }
      if (gifBtn) gifBtn.disabled = false;
      if (bulkBtn) bulkBtn.disabled = false;
    }
  }

  C.registerExporterPlugin({ exportVideo });
})();