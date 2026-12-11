(() => {
  "use strict";

  const C = window.AnimeCore;
  if (!C) return;

  let cachedFontCss = null;

  async function getEmbeddedFontStyleTag() {
    if (cachedFontCss !== null) return cachedFontCss;
    try {
      const cssUrl = "https://fonts.googleapis.com/css2?family=Inter:wght@500;600;700&family=Noto+Sans+Ethiopic:wght@400;600;700;800&family=Noto+Serif+Ethiopic:wght@600;700&display=swap";
      const res = await fetch(cssUrl);
      if (!res.ok) throw new Error("Font CSS fetch failed");
      let css = await res.text();
      const urls = [...new Set([...css.matchAll(/url\((https:\/\/[^)]+)\)/g)].map(m => m[1]))].slice(0, 10);

      await Promise.all(urls.map(async (u) => {
        try {
          const fRes = await fetch(u);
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

      cachedFontCss = `<style type="text/css"><![CDATA[${css}]]></style>`;
      // Fallback safe form without CDATA so XML serializers never complain
      cachedFontCss = `<style type="text/css">${css.replace(/</g, "<")}</style>`;
    } catch {
      cachedFontCss = "";
    }
    return cachedFontCss;
  }

  function buildCleanExportSvg(svgEl, fontStyleTag) {
    let xml = new XMLSerializer().serializeToString(svgEl)
      .replace(/<rect\b[^>]*paperGrainRect[^>]*>(?:<\/rect>)?/gi, "")
      .replace(/<rect\b[^>]*paperGrain[^>]*>(?:<\/rect>)?/gi, "");

    if (fontStyleTag) {
      xml = xml.replace(/<defs>/i, `<defs>${fontStyleTag}`);
    }
    return xml;
  }

  function applySubtlePaperGrain(ctx, W, H, frameIdx) {
    ctx.save();
    ctx.fillStyle = "rgba(95, 82, 65, 0.022)";
    const seed = (frameIdx * 73) % 97;
    for (let i = 0; i < 160; i++) {
      const gx = ((i * 197 + seed * 31) % W);
      const gy = ((i * 313 + seed * 59) % H);
      ctx.fillRect(gx, gy, 2, 2);
    }
    ctx.restore();
  }

  function rasterizeSvgOntoCanvas(svgXml, canvas, ctx, W, H, frameIdx) {
    return new Promise((resolve, reject) => {
      const blob = new Blob([svgXml], { type: "image/svg+xml;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const img = new Image();
      img.width = W;
      img.height = H;
      img.onload = async () => {
        try {
          if (img.decode) { try { await img.decode(); } catch {} }
          ctx.fillStyle = "#FCF7EE";
          ctx.fillRect(0, 0, W, H);
          ctx.drawImage(img, 0, 0, W, H);
          applySubtlePaperGrain(ctx, W, H, frameIdx);
          URL.revokeObjectURL(url);
          resolve();
        } catch (err) {
          URL.revokeObjectURL(url);
          reject(err);
        }
      };
      img.onerror = (e) => {
        URL.revokeObjectURL(url);
        reject(new Error("SVG rasterization failed during export"));
      };
      img.src = url;
    });
  }

  function canvasToFrameBlob(canvas) {
    return new Promise((resolve) => {
      canvas.toBlob((blob) => {
        if (blob) resolve(blob);
        else canvas.toBlob((pngBlob) => resolve(pngBlob), "image/png");
      }, "image/webp", 0.92);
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
      if (typeof MediaRecorder !== "undefined" && MediaRecorder.isTypeSupported(mime)) {
        return mime;
      }
    }
    return "";
  }

  async function exportVideo() {
    const studio = window.AnimeStudio;
    if (!studio) return;

    const btn = document.getElementById("btnExportVideo");
    const gifBtn = document.getElementById("btnSaveGif");
    const bulkBtn = document.getElementById("btnBulkGif");
    if (btn && btn.disabled) return;

    if (typeof MediaRecorder === "undefined") {
      studio.setStatus("MediaRecorder is not supported in this browser.", true);
      return;
    }

    if (btn) btn.disabled = true;
    if (gifBtn) gifBtn.disabled = true;
    if (bulkBtn) bulkBtn.disabled = true;
    studio.setExporting(true);

    let audioCtx = null;
    let audioSource = null;

    try {
      const svgEl = studio.getSvgElement();
      const metrics = studio.getStageMetrics();
      const timeline = studio.getTimelineInfo();
      const audioEl = studio.getAudioElement();
      const cfg = studio.getCurrentConfig();

      const W = metrics.exportW || 1080;
      const H = metrics.exportH || 1920;
      const fps = 24;
      const dt = 1 / fps;

      let totalDur = timeline.isMovie ? timeline.totalDuration : 4.0;
      if (!timeline.isMovie && audioEl && Number.isFinite(audioEl.duration) && audioEl.duration > 0.5) {
        totalDur = audioEl.duration;
      }
      const totalFrames = Math.max(12, Math.round(totalDur * fps));

      if (btn) btn.textContent = "Fonts...";
      studio.setStatus(`Preparing ${W}×${H} HD export (${totalFrames} frames @ ${fps}fps)...`);
      const fontStyleTag = await getEmbeddedFontStyleTag();

      // Phase 1: Deterministic Frame-by-Frame Capture
      const workCanvas = document.createElement("canvas");
      workCanvas.width = W;
      workCanvas.height = H;
      const workCtx = workCanvas.getContext("2d");

      const frameBlobs = [];
      for (let i = 0; i < totalFrames; i++) {
        const t = i * dt;
        studio.renderAtTime(t, dt);
        await new Promise(r => requestAnimationFrame(r));
        const xml = buildCleanExportSvg(svgEl, fontStyleTag);
        await rasterizeSvgOntoCanvas(xml, workCanvas, workCtx, W, H, i);
        frameBlobs.push(await canvasToFrameBlob(workCanvas));

        if (i % 4 === 0 || i === totalFrames - 1) {
          const pct = Math.round(((i + 1) / totalFrames) * 100);
          if (btn) btn.textContent = `Render ${pct}%`;
          studio.setStatus(`Rendering HD frames: ${i + 1}/${totalFrames} (${pct}%)...`);
        }
      }

      // Phase 2: Synced Stream Encoding + Audio Muxing
      if (btn) btn.textContent = "Muxing...";
      studio.setStatus("Encoding HD video & syncing audio...");

      const outCanvas = document.createElement("canvas");
      outCanvas.width = W;
      outCanvas.height = H;
      const outCtx = outCanvas.getContext("2d");

      const videoStream = outCanvas.captureStream(fps);
      const tracks = [...videoStream.getVideoTracks()];

      let audioBuffer = null;
      if (audioEl && audioEl.src) {
        try {
          const AC = window.AudioContext || window.webkitAudioContext;
          audioCtx = new AC();
          const resp = await fetch(audioEl.src);
          const arr = await resp.arrayBuffer();
          audioBuffer = await audioCtx.decodeAudioData(arr);
          const dest = audioCtx.createMediaStreamDestination();
          audioSource = audioCtx.createBufferSource();
          audioSource.buffer = audioBuffer;
          audioSource.connect(dest);
          tracks.push(...dest.stream.getAudioTracks());
        } catch (aErr) {
          studio.setStatus("Audio mux warning (exporting video only): " + aErr.message);
        }
      }

      const mixedStream = new MediaStream(tracks);
      const mimeType = pickSupportedVideoMime();
      const recOpts = { videoBitsPerSecond: 6500000 };
      if (mimeType) recOpts.mimeType = mimeType;

      const recorder = new MediaRecorder(mixedStream, recOpts);
      const chunks = [];
      recorder.ondataavailable = (e) => {
        if (e.data && e.data.size > 0) chunks.push(e.data);
      };

      const donePromise = new Promise((resolve, reject) => {
        recorder.onstop = resolve;
        recorder.onerror = (e) => reject(e.error || new Error("MediaRecorder failed"));
      });

      // Pre-decode first frame before starting recorder
      const firstBmp = await createImageBitmap(frameBlobs[0]);
      outCtx.drawImage(firstBmp, 0, 0, W, H);
      firstBmp.close();

      recorder.start(250);
      if (audioCtx && audioSource) {
        if (audioCtx.state === "suspended") await audioCtx.resume();
        audioSource.start(0);
      }

      const startPerf = performance.now();
      let lastDrawnIdx = -1;

      await new Promise((resolveLoop) => {
        const stepMux = async () => {
          const elapsed = (performance.now() - startPerf) / 1000;
          const idx = Math.min(totalFrames - 1, Math.floor(elapsed * fps));
          if (idx !== lastDrawnIdx && frameBlobs[idx]) {
            lastDrawnIdx = idx;
            const bmp = await createImageBitmap(frameBlobs[idx]);
            outCtx.drawImage(bmp, 0, 0, W, H);
            bmp.close();
            if (idx % 6 === 0) {
              const pct = Math.round(((idx + 1) / totalFrames) * 100);
              if (btn) btn.textContent = `Mux ${pct}%`;
            }
          }
          if (elapsed >= totalDur) {
            resolveLoop();
            return;
          }
          requestAnimationFrame(stepMux);
        };
        requestAnimationFrame(stepMux);
      });

      if (audioSource) { try { audioSource.stop(); } catch {} }
      recorder.stop();
      await donePromise;

      const outType = (mimeType && mimeType.includes("mp4")) ? "video/mp4" : "video/webm";
      const ext = outType === "video/mp4" ? "mp4" : "webm";
      const finalBlob = new Blob(chunks, { type: outType });
      const dlUrl = URL.createObjectURL(finalBlob);
      const safeTitle = String(cfg?.title || "anime-movie").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
      const a = document.createElement("a");
      a.href = dlUrl;
      a.download = `${safeTitle || "anime-movie"}-${W}x${H}.${ext}`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(dlUrl), 6000);

      studio.setStatus(`Exported ${a.download} (${(finalBlob.size / (1024 * 1024)).toFixed(2)} MB, ${W}×${H})!`);
    } catch (err) {
      studio.setStatus("HD Export Error: " + err.message, true);
    } finally {
      if (audioCtx) { try { await audioCtx.close(); } catch {} }
      studio.setExporting(false);
      studio.renderAtTime(0, 0.016);
      if (btn) { btn.disabled = false; btn.textContent = "Export HD Video"; }
      if (gifBtn) gifBtn.disabled = false;
      if (bulkBtn) bulkBtn.disabled = false;
    }
  }

  C.registerExporterPlugin({ exportVideo });
})();