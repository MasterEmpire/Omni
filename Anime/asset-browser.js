(() => {
  "use strict";

  const tabPane = document.getElementById("searchTab");
  if (!tabPane) return;

  const QUICK_TAGS = ["house", "car", "lion", "coffee", "brain", "rocket", "tree", "money", "book"];
  let activeSource = "iconify"; // "iconify" | "commons"
  let commonsFilter = "all";   // "all" | "svg" | "raster"
  let insertMode = "add";      // "add" | "replace"
  let sketchyEnabled = false;
  let tintColor = "";
  let selectedSlot = "center";

  tabPane.innerHTML = `
    <div class="json-controls" style="gap:7px;">
      <div style="display:flex;gap:6px;">
        <input id="abQuery" type="text" placeholder="Search house, car, lion, coffee..." style="flex:1;background:#141311;color:#efe9de;border:1px solid #3a3630;border-radius:6px;padding:7px 10px;font-size:12.5px;outline:none;" />
        <button id="abSearchBtn" class="primary">Search</button>
      </div>
      <div style="display:flex;gap:5px;flex-wrap:wrap;">
        <button id="abSrcIconify" class="active" style="flex:1;">Vectors (250k+)</button>
        <button id="abSrcCommons" style="flex:1;">Real SVGs & Photos</button>
      </div>
      <div id="abCommonsSub" style="display:none;gap:5px;">
        <button data-cf="all" class="active" style="flex:1;font-size:10.5px;">All</button>
        <button data-cf="svg" style="flex:1;font-size:10.5px;">SVGs Only</button>
        <button data-cf="raster" style="flex:1;font-size:10.5px;">Photos/PNG</button>
      </div>
      <div style="display:flex;gap:6px;align-items:center;flex-wrap:wrap;font-size:11px;color:#a69f93;">
        <label style="display:flex;align-items:center;gap:4px;cursor:pointer;">
          <input id="abSketchy" type="checkbox" /> Sketchy Ink
        </label>
        <select id="abSlot" style="font-size:11px;padding:3px 5px;">
          <option value="center">Slot: Center</option>
          <option value="handR">Carry: Right Hand</option>
          <option value="handL">Carry: Left Hand</option>
          <option value="left">Slot: Left</option>
          <option value="right">Slot: Right</option>
          <option value="top">Slot: Top</option>
          <option value="ground_center">Ground Center</option>
          <option value="ground_left">Ground Left</option>
          <option value="ground_right">Ground Right</option>
        </select></find>
        <select id="abMode" style="font-size:11px;padding:3px 5px;">
          <option value="add">Add to Scene</option>
          <option value="replace">Replace Stage</option>
        </select>
        <input id="abTint" type="text" placeholder="Tint #hex" style="width:70px;background:#141311;color:#efe9de;border:1px solid #3a3630;border-radius:5px;padding:3px 6px;font-size:11px;" />
      </div>
      <div id="abQuickTags" style="display:flex;gap:4px;flex-wrap:wrap;">
        ${QUICK_TAGS.map(t => `<button data-tag="${t}" style="font-size:10.5px;padding:2px 7px;border-radius:999px;">${t}</button>`).join("")}
      </div>
      <div id="abStatus" style="font-size:11px;color:#a69f93;">Type any word or tap a tag to browse live assets.</div>
    </div>
    <div id="abGrid" style="flex:1;overflow-y:auto;padding:10px;display:grid;grid-template-columns:repeat(3,1fr);gap:8px;align-content:start;"></div>
  `;

  const qInput = document.getElementById("abQuery");
  const searchBtn = document.getElementById("abSearchBtn");
  const srcIconify = document.getElementById("abSrcIconify");
  const srcCommons = document.getElementById("abSrcCommons");
  const commonsSub = document.getElementById("abCommonsSub");
  const statusEl = document.getElementById("abStatus");
  const gridEl = document.getElementById("abGrid");

  document.getElementById("abSketchy").addEventListener("change", (e) => { sketchyEnabled = e.target.checked; });
  document.getElementById("abSlot").addEventListener("change", (e) => { selectedSlot = e.target.value; });
  document.getElementById("abMode").addEventListener("change", (e) => { insertMode = e.target.value; });
  document.getElementById("abTint").addEventListener("input", (e) => { tintColor = e.target.value.trim(); });

  const openBtn = document.getElementById("btnOpenSearch");
  if (openBtn) {
    openBtn.addEventListener("click", () => {
      const searchTabBtn = document.querySelector('.tab-btn[data-tab="searchTab"]');
      if (searchTabBtn) searchTabBtn.click();
      if (window.innerWidth <= 960) tabPane.scrollIntoView({ behavior: "smooth" });
      setTimeout(() => qInput.focus(), 180);
    });
  }

  srcIconify.addEventListener("click", () => {
    activeSource = "iconify";
    srcIconify.classList.add("active");
    srcCommons.classList.remove("active");
    commonsSub.style.display = "none";
    if (qInput.value.trim()) runSearch();
  });

  srcCommons.addEventListener("click", () => {
    activeSource = "commons";
    srcCommons.classList.add("active");
    srcIconify.classList.remove("active");
    commonsSub.style.display = "flex";
    if (qInput.value.trim()) runSearch();
  });

  commonsSub.addEventListener("click", (e) => {
    const b = e.target.closest("button[data-cf]");
    if (!b) return;
    commonsFilter = b.dataset.cf;
    commonsSub.querySelectorAll("button").forEach(x => x.classList.toggle("active", x === b));
    if (qInput.value.trim()) runSearch();
  });

  document.getElementById("abQuickTags").addEventListener("click", (e) => {
    const b = e.target.closest("button[data-tag]");
    if (!b) return;
    qInput.value = b.dataset.tag;
    runSearch();
  });

  searchBtn.addEventListener("click", runSearch);
  qInput.addEventListener("keydown", (e) => { if (e.key === "Enter") runSearch(); });

  function insertAssetItem(item) {
    const studio = window.AnimeStudio;
    if (!studio?.insertAsset) return;
    const isHandCarry = selectedSlot === "handR" || selectedSlot === "handL";
    const isGround = selectedSlot.startsWith("ground");
    const obj = {
      id: `asset_${Date.now().toString(36)}`,
      family: "universal",
      blueprint: item.blueprint,
      preset: isHandCarry ? "static" : "float",
      slot: isHandCarry ? "" : selectedSlot,
      content: {
        size: isHandCarry ? 72 : (isGround ? 170 : 140),
        anchor: isGround ? "bottom" : "center",
        sketchy: sketchyEnabled,
        color: tintColor || ""
      },
      z: 3
    };
    if (isHandCarry) {
      const cfg = studio.getCurrentConfig();
      const objs = Array.isArray(cfg?.scenes) ? (cfg.scenes[0]?.objects || []) : (cfg?.objects || []);
      const charObj = objs.find(o => !o.family || o.family === "character");
      obj.attachTo = charObj ? (charObj.id || "base_obj") : "base_obj";
      obj.attachSlot = selectedSlot;
      obj.grip = { x: 0, y: 18, angle: 90 };
      obj.z = (charObj?.z ?? 2) + 1;
    }
    if (item.blueprint === "iconify") {
      obj.content.icon = item.icon;
    } else {
      obj.content.url = item.url;
      obj.content.mime = item.mime;
    }
    studio.insertAsset(obj, insertMode);
    statusEl.textContent = isHandCarry
      ? `Equipped "${item.label}" into ${selectedSlot}!`
      : `Inserted "${item.label}" (${insertMode})!`;
  }

  async function searchIconify(query) {
    const url = `https://api.iconify.design/search?query=${encodeURIComponent(query)}&limit=36`;
    const res = await fetch(url);
    if (!res.ok) throw new Error(`Iconify HTTP ${res.status}`);
    const data = await res.json();
    const icons = Array.isArray(data.icons) ? data.icons : [];
    // Put colorful OpenMoji/Twemoji/Noto near the top alongside crisp icons
    icons.sort((a, b) => {
      const score = (id) => (id.startsWith("openmoji:") ? 0 : id.startsWith("noto:") || id.startsWith("twemoji:") ? 1 : 2);
      return score(a) - score(b);
    });
    return icons.map((id) => {
      const [prefix, name] = id.split(":");
      return {
        blueprint: "iconify",
        icon: id,
        label: name || id,
        sub: prefix,
        thumb: `https://api.iconify.design/${encodeURIComponent(prefix)}/${encodeURIComponent(name)}.svg`
      };
    });
  }

  async function searchCommons(query) {
    let qStr = query;
    if (commonsFilter === "svg") qStr = `${query} filetype:drawing`;
    else if (commonsFilter === "raster") qStr = `${query} filetype:bitmap`;
    const url = `https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=${encodeURIComponent(qStr)}&gsrlimit=24&prop=imageinfo&iiprop=url|mime|thumburl&iiurlwidth=220&origin=*&format=json`;
    const res = await fetch(url);
    if (!res.ok) throw new Error(`Wikimedia HTTP ${res.status}`);
    const data = await res.json();
    const pages = data.query?.pages ? Object.values(data.query.pages) : [];
    const out = [];
    for (const pg of pages) {
      const info = pg.imageinfo?.[0];
      if (!info || !info.url) continue;
      const mime = info.mime || "";
      if (!mime.startsWith("image/")) continue;
      if (commonsFilter === "svg" && mime !== "image/svg+xml") continue;
      if (commonsFilter === "raster" && mime === "image/svg+xml") continue;
      out.push({
        blueprint: "commons",
        url: info.url,
        mime,
        label: String(pg.title || "").replace(/^File:/i, "").replace(/\.[^.]+$/, "").slice(0, 26),
        sub: mime === "image/svg+xml" ? "SVG" : "IMG",
        thumb: info.thumburl || info.url
      });
    }
    return out;
  }

  async function runSearch() {
    const query = qInput.value.trim();
    if (!query) return;
    statusEl.textContent = `Searching ${activeSource === "iconify" ? "Iconify 250k+" : "Wikimedia Commons"} for "${query}"...`;
    gridEl.innerHTML = "";

    try {
      const items = activeSource === "iconify" ? await searchIconify(query) : await searchCommons(query);
      if (items.length === 0) {
        statusEl.textContent = `No results for "${query}". Try a simpler English keyword.`;
        return;
      }
      statusEl.textContent = `Found ${items.length} assets — tap any item to drop onto stage!`;
      items.forEach((item) => {
        const card = document.createElement("button");
        card.style.cssText = "background:#282521;border:1px solid #3a3630;border-radius:8px;padding:7px 5px;display:flex;flex-direction:column;align-items:center;gap:5px;cursor:pointer;overflow:hidden;";
        card.innerHTML = `
          <div style="width:52px;height:52px;background:#FCF7EE;border-radius:6px;display:flex;align-items:center;justify-content:center;padding:4px;overflow:hidden;">
            <img src="${item.thumb}" loading="lazy" style="max-width:100%;max-height:100%;object-fit:contain;" />
          </div>
          <span style="font-size:10px;color:#efe9de;max-width:100%;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">${item.label}</span>
          <span style="font-size:9px;color:#a69f93;">${item.sub}</span>
        `;
        card.addEventListener("click", () => insertAssetItem(item));
        gridEl.appendChild(card);
      });
    } catch (err) {
      statusEl.textContent = `Search error: ${err.message}`;
    }
  }

  // Pre-populate initial quick results
  qInput.value = "rocket";
  runSearch();
})();