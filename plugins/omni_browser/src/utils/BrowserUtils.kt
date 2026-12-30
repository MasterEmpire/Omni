package com.omni.plugin.browser.utils

import android.net.Uri
import java.util.Locale

const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

val DESKTOP_VIEWPORT_SCRIPT = """
(function() {
    function enforceDesktopViewport() {
        var meta = document.querySelector('meta[name="viewport"]');
        if (!meta) {
            meta = document.createElement('meta');
            meta.name = 'viewport';
            document.head.appendChild(meta);
        }
        var screenW = window.screen.width || screen.width || 412;
        var scale = Math.min(1.0, screenW / 1280).toFixed(4);
        meta.setAttribute('content', 'width=1280, initial-scale=' + scale + ', maximum-scale=3.0, user-scalable=yes');
    }
    if (document.head) enforceDesktopViewport();
    document.addEventListener('DOMContentLoaded', enforceDesktopViewport);
    window.addEventListener('load', enforceDesktopViewport);
})();
""".trimIndent()

fun convertUrlForDesktop(url: String, toDesktop: Boolean): String {
    if (url.isEmpty() || url == "about:blank") return url
    return try {
        val uri = Uri.parse(url)
        val host = uri.host ?: return url
        if (toDesktop) {
            if (host.startsWith("m.")) {
                val newHost = if (host == "m.youtube.com") "www.youtube.com" else host.removePrefix("m.")
                uri.buildUpon().authority(newHost).build().toString()
            } else if (host.startsWith("mobile.")) {
                uri.buildUpon().authority(host.removePrefix("mobile.")).build().toString()
            } else url
        } else {
            if (host == "www.youtube.com") {
                uri.buildUpon().authority("m.youtube.com").build().toString()
            } else url
        }
    } catch (_: Exception) {
        url
    }
}

fun convertLocalFileToLocalhost(rawUrl: String, port: Int): String {
    if (!rawUrl.startsWith("file://") || !rawUrl.contains("/ide/")) return rawUrl
    val subpath = rawUrl.substringAfter("/ide/").removePrefix("/")
    return when {
        subpath.isEmpty() || subpath == "index.html" -> "http://localhost:$port/"
        else -> "http://localhost:$port/$subpath"
    }
}

val BOT_BYPASS_POLYFILL = """
(function() {
    try { delete Object.getPrototypeOf(navigator).webdriver; } catch(e) {}
    const isAndroidUa = /Android/i.test(navigator.userAgent || '');
    if (!isAndroidUa) {
        try {
            if (!window.chrome) {
                window.chrome = { app: { isInstalled: false }, runtime: { connect: function(){}, sendMessage: function(){} }, csi: function(){}, loadTimes: function(){} };
                window.chrome.runtime.connect.toString = function() { return "function connect() { [native code] }"; };
                window.chrome.runtime.sendMessage.toString = function() { return "function sendMessage() { [native code] }"; };
            }
        } catch(e) {}
        try {
            if (navigator.plugins.length === 0) {
                const mockP = [
                    { name: 'PDF Viewer', filename: 'internal-pdf-viewer', description: 'Portable Document Format' },
                    { name: 'Chrome PDF Viewer', filename: 'internal-pdf-viewer', description: 'Google Chrome PDF' },
                    { name: 'Chromium PDF Viewer', filename: 'internal-pdf-viewer', description: 'Chromium PDF' },
                    { name: 'Microsoft Edge PDF Viewer', filename: 'internal-pdf-viewer', description: 'Edge PDF' },
                    { name: 'WebKit built-in PDF', filename: 'internal-pdf-viewer', description: 'WebKit PDF' }
                ];
                const pArr = [];
                mockP.forEach(p => { const pl = Object.create(Plugin.prototype); Object.assign(pl, p); pArr.push(pl); });
                Object.setPrototypeOf(pArr, PluginArray.prototype);
                const pGetter = function() { return pArr; };
                pGetter.toString = function() { return "function get plugins() { [native code] }"; };
                Object.defineProperty(Object.getPrototypeOf(navigator), 'plugins', { get: pGetter, configurable: true });
                Object.defineProperty(navigator, 'languages', { get: () => ['en-US', 'en'] });
            }
        } catch(e) {}
    }
    try {
        if (!window.Notification) window.Notification = { permission: 'default', requestPermission: function() { return Promise.resolve('default'); } };
        if (window.navigator.permissions) {
            const originalQuery = window.navigator.permissions.query;
            window.navigator.permissions.query = function(parameters) {
                if (parameters.name === 'notifications') return Promise.resolve({ state: window.Notification.permission });
                if (parameters.name === 'clipboard-read' || parameters.name === 'clipboard-write') return Promise.resolve({ state: 'granted' });
                if (parameters.name === 'microphone' || parameters.name === 'camera') return Promise.resolve({ state: 'granted' });
                return originalQuery.call(navigator, parameters);
            };
            window.navigator.permissions.query.toString = function() { return "function query() { [native code] }"; };
        } 
    } catch(e) {}
    try {
        if (!window.navigator.clipboard) {
            window.navigator.clipboard = {};
        }
        const origReadText = window.navigator.clipboard.readText;
        window.navigator.clipboard.readText = function() {
            if (window.OmniClipboardBridge && window.OmniClipboardBridge.getClipboardText) {
                return Promise.resolve(window.OmniClipboardBridge.getClipboardText());
            }
            return origReadText ? origReadText.apply(this, arguments) : Promise.resolve("");
        };
        window.navigator.clipboard.readText.toString = function() { return "function readText() { [native code] }"; };

        const origWriteText = window.navigator.clipboard.writeText;
        window.navigator.clipboard.writeText = function(text) {
            if (window.OmniClipboardBridge && window.OmniClipboardBridge.setClipboardText) {
                window.OmniClipboardBridge.setClipboardText(String(text));
                return Promise.resolve();
            }
            return origWriteText ? origWriteText.apply(this, arguments) : Promise.resolve();
        };
        window.navigator.clipboard.writeText.toString = function() { return "function writeText() { [native code] }"; };

        if (!window.navigator.clipboard.read) {
            window.navigator.clipboard.read = function() {
                const text = window.OmniClipboardBridge ? window.OmniClipboardBridge.getClipboardText() : "";
                if (typeof ClipboardItem !== 'undefined') {
                    const blob = new Blob([text], { type: 'text/plain' });
                    return Promise.resolve([new ClipboardItem({ 'text/plain': blob })]);
                }
                return Promise.resolve([]);
            };
        }
    } catch(e) {}

            // 🛡️ Viewport Zoom Unchoker: Force-enable pinch zoom on sites using user-scalable=no
        try {
            function unchokeViewport() {
                var metas = document.querySelectorAll('meta[name="viewport"]');
                metas.forEach(function(m) {
                    var c = m.getAttribute('content') || '';
                    if (c.indexOf('user-scalable=no') !== -1 || c.indexOf('user-scalable=0') !== -1 || c.indexOf('maximum-scale=1') !== -1) {
                        c = c.replace(/user-scalable\s*=\s*(?:no|0)/gi, 'user-scalable=yes')
                             .replace(/maximum-scale\s*=\s*1(?:\.0)?/gi, 'maximum-scale=5.0');
                        m.setAttribute('content', c);
                    }
                });
            }
            unchokeViewport();
            document.addEventListener('DOMContentLoaded', unchokeViewport);
            window.addEventListener('load', unchokeViewport);
        } catch(_) {}
            // 🛡️ Intelligent Keyboard & Focus Viewport Guard (Scrolls inputs into view above IME)
        try {
            var lastWindowFocusAt = 0;
            var lastVpHeight = (window.visualViewport && window.visualViewport.height) ? window.visualViewport.height : window.innerHeight;
            window.addEventListener('focus', function() {
                lastWindowFocusAt = Date.now();
            }, true);

            function scrollActiveInputIntoView(element) {
                var el = element || document.activeElement;
                if (!el) return;
                var isInput = el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.isContentEditable || el.getAttribute('contenteditable') === 'true';
                if (isInput) {
                    setTimeout(function() {
                        try {
                            el.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
                        } catch(_) {
                            try { el.scrollIntoView(false); } catch(_) {}
                        }
                    }, 280);
                }
            }

            document.addEventListener('focusin', function(e) {
                if (Date.now() - lastWindowFocusAt < 450) return;
                scrollActiveInputIntoView(e.target);
            }, true);

            document.addEventListener('click', function(e) {
                var target = e.target;
                if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)) {
                    scrollActiveInputIntoView(target);
                }
            }, true);

            function onViewportHeightChange() {
                var curH = (window.visualViewport && window.visualViewport.height) ? window.visualViewport.height : window.innerHeight;
                var keyboardOpened = curH < (lastVpHeight - 100);
                lastVpHeight = curH;
                if (keyboardOpened) {
                    scrollActiveInputIntoView();
                }
            }

            if (window.visualViewport) {
                window.visualViewport.addEventListener('resize', onViewportHeightChange);
            }
            window.addEventListener('resize', onViewportHeightChange);
        } catch(e) {}
})();
""".trimIndent()

val BLOB_INTERCEPTOR_SCRIPT = """
(function() {
    if (window.__omniBlobHooked && window.__omniIframeHooked) return;
    window.__omniBlobHooked = true;
    window.__omniIframeHooked = true;

    window.__omniBlobMap = window.__omniBlobMap || new Map();

    function getTopBlobMap() {
        try {
            if (window.top && window.top.__omniBlobMap) return window.top.__omniBlobMap;
        } catch(_) {}
        return window.__omniBlobMap;
    }

    function shipBlobToHost(dataUrl, mimeType, filename) {
        if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
            window.OmniBlobDownloader.processBlob(dataUrl, mimeType, filename);
            return;
        }
        try {
            if (window.top && window.top !== window) {
                window.top.postMessage({
                    type: '__OMNI_BLOB_SHIP__',
                    dataUrl: dataUrl,
                    mimeType: mimeType,
                    filename: filename
                }, '*');
            }
        } catch(_) {}
    }

    // Top-level listener for sandboxed iframe postMessage
    if (window === window.top) {
        window.addEventListener('message', function(ev) {
            if (ev.data && ev.data.type === '__OMNI_BLOB_SHIP__') {
                if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                    window.OmniBlobDownloader.log('BLOB_IFRAME_MSG', 'Received blob from sandboxed subframe: ' + ev.data.filename);
                }
                shipBlobToHost(ev.data.dataUrl, ev.data.mimeType, ev.data.filename);
            }
        }, true);
    }

    function hookWindowScope(targetWin) {
        if (!targetWin) return;
        try {
            if (targetWin.__omniScopeHooked) return;
            targetWin.__omniScopeHooked = true;
        } catch(_) { return; }

        function hookCreateObjectURL(target) {
            if (!target || !target.createObjectURL || target.createObjectURL.__omniHooked) return;
            const orig = target.createObjectURL;
            const hooked = function(blob) {
                const url = orig.apply(this, arguments);
                try {
                    if (blob instanceof Blob) {
                        const bMap = getTopBlobMap();
                        bMap.set(url, blob);
                        if (targetWin.__omniBlobMap) targetWin.__omniBlobMap.set(url, blob);
                        if (bMap.size > 400) {
                            const firstKey = bMap.keys().next().value;
                            bMap.delete(firstKey);
                        }
                        if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                            window.OmniBlobDownloader.log('BLOB_MAP', 'Vaulted Blob in RAM: ' + url + ' (' + blob.size + 'b, type: ' + blob.type + ')');
                        }
                    }
                } catch(e) {}
                return url;
            };
            hooked.__omniHooked = true;
            try {
                target.createObjectURL = hooked;
            } catch(e) {
                try {
                    Object.defineProperty(target, 'createObjectURL', {
                        value: hooked,
                        writable: true,
                        configurable: true
                    });
                } catch(_) {}
            }
        }

        try { hookCreateObjectURL(targetWin.URL); } catch(_) {}
        try { if (targetWin.webkitURL) hookCreateObjectURL(targetWin.webkitURL); } catch(_) {}

        const origRevoke = targetWin.URL ? targetWin.URL.revokeObjectURL : null;
        if (origRevoke && !origRevoke.__omniHooked) {
            const hookedRevoke = function(url) {
                setTimeout(function() {
                    try { origRevoke.call(targetWin.URL, url); } catch(e) {}
                    try {
                        const bMap = getTopBlobMap();
                        bMap.delete(url);
                    } catch(_) {}
                }, 30000);
            };
            hookedRevoke.__omniHooked = true;
            try { targetWin.URL.revokeObjectURL = hookedRevoke; } catch(_) {}
        }

        function extractAndShip(blobObj, mimeType, filename) {
            if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                window.OmniBlobDownloader.log('BLOB_CLICK', 'Intercepted anchor click for: ' + filename + ' (' + blobObj.size + 'b). Processing via RAM...');
            }
            const reader = new targetWin.FileReader();
            reader.onloadend = function() {
                shipBlobToHost(reader.result, mimeType || blobObj.type || 'application/octet-stream', filename || 'download');
            };
            reader.onerror = function() {
                if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
                    window.OmniBlobDownloader.processBlob('ERROR', '', 'FileReader failed to read in-memory Blob');
                }
            };
            reader.readAsDataURL(blobObj);
        }

        // Hook anchor clicks in this window scope
        if (targetWin.HTMLAnchorElement && targetWin.HTMLAnchorElement.prototype) {
            const origAnchorClick = targetWin.HTMLAnchorElement.prototype.click;
            if (origAnchorClick && !origAnchorClick.__omniHooked) {
                targetWin.HTMLAnchorElement.prototype.click = function() {
                    try {
                        const href = this.href || '';
                        const downloadName = this.getAttribute('download') || this.download || '';
                        const bMap = getTopBlobMap();
                        if (href.startsWith('blob:') && bMap && bMap.has(href)) {
                            const blob = bMap.get(href);
                            extractAndShip(blob, blob.type, downloadName || 'download');
                            return;
                        }
                    } catch(e) {}
                    return origAnchorClick.apply(this, arguments);
                };
                targetWin.HTMLAnchorElement.prototype.click.__omniHooked = true;
            }
        }

        try {
            targetWin.document.addEventListener('click', function(e) {
                const anchor = e.target && (e.target.tagName === 'A' ? e.target : (e.target.closest ? e.target.closest('a') : null));
                if (!anchor) return;

                const href = anchor.href || '';
                const downloadName = anchor.getAttribute('download') || anchor.download || '';
                const bMap = getTopBlobMap();

                if (href.startsWith('blob:') || anchor.hasAttribute('download')) {
                    if (href.startsWith('blob:') && bMap && bMap.has(href)) {
                        const blob = bMap.get(href);
                        extractAndShip(blob, blob.type, downloadName || 'download');
                        e.preventDefault();
                        e.stopPropagation();
                    } else if (href.startsWith('data:')) {
                        shipBlobToHost(href, '', downloadName || 'download');
                        e.preventDefault();
                        e.stopPropagation();
                    }
                }
            }, true);
        } catch(_) {}
    }

    // 1. Hook Current Top Window
    hookWindowScope(window);

    // 2. Hook All Existing and Future IFrames (MakerSuite / AI Studio Sub-frames)
    function scanAndHookIframes() {
        try {
            const iframes = document.querySelectorAll('iframe');
            iframes.forEach(function(ifr) {
                try {
                    if (ifr.contentWindow) {
                        hookWindowScope(ifr.contentWindow);
                    }
                } catch(_) {}
                if (!ifr.__omniLoadHooked) {
                    ifr.__omniLoadHooked = true;
                    ifr.addEventListener('load', function() {
                        try { if (ifr.contentWindow) hookWindowScope(ifr.contentWindow); } catch(_) {}
                    });
                }
            });
        } catch(_) {}
    }

    scanAndHookIframes();

    // Observe dynamic DOM insertions for sub-frames
    try {
        const observer = new MutationObserver(function(mutations) {
            scanAndHookIframes();
        });
        observer.observe(document.documentElement || document.body, {
            childList: true,
            subtree: true
        });
    } catch(_) {}
})();
""".trimIndent()

val SCREEN_ORIENTATION_POLYFILL = """
(function() {
    if (window.__omniOrientationHooked) return;
    window.__omniOrientationHooked = true;

    window.__omniDetectFullscreenOrientation = function() {
        try {
            var fsEl = document.fullscreenElement || document.webkitFullscreenElement;
            var vid = null;
            if (fsEl) {
                if (fsEl.tagName === 'VIDEO') vid = fsEl;
                else if (fsEl.querySelector) vid = fsEl.querySelector('video');
            }
            if (!vid) {
                var vids = Array.from(document.querySelectorAll('video'));
                vid = vids.find(function(v) { return !v.paused && v.videoWidth > 0; }) ||
                      vids.find(function(v) { return v.videoWidth > 0; });
            }
            if (vid && vid.videoWidth > 0 && vid.videoHeight > 0) {
                return (vid.videoWidth >= vid.videoHeight) ? 'LANDSCAPE' : 'PORTRAIT';
            }
        } catch(_) {}
        return 'AUTO';
    };

    try {
        var lockFn = function(orientation) {
            try {
                if (window.OmniOrientationBridge && window.OmniOrientationBridge.lockOrientation) {
                    window.OmniOrientationBridge.lockOrientation(String(orientation || 'any'));
                }
            } catch(_) {}
            return Promise.resolve();
        };
        var unlockFn = function() {
            try {
                if (window.OmniOrientationBridge && window.OmniOrientationBridge.unlockOrientation) {
                    window.OmniOrientationBridge.unlockOrientation();
                }
            } catch(_) {}
        };

        if (typeof ScreenOrientation !== 'undefined' && ScreenOrientation.prototype) {
            try {
                Object.defineProperty(ScreenOrientation.prototype, 'lock', {
                    value: lockFn,
                    configurable: true,
                    writable: true
                });
                Object.defineProperty(ScreenOrientation.prototype, 'unlock', {
                    value: unlockFn,
                    configurable: true,
                    writable: true
                });
            } catch(_) {}
        }

        if (window.screen && window.screen.orientation) {
            try {
                Object.defineProperty(window.screen.orientation, 'lock', {
                    value: lockFn,
                    configurable: true,
                    writable: true
                });
                Object.defineProperty(window.screen.orientation, 'unlock', {
                    value: unlockFn,
                    configurable: true,
                    writable: true
                });
            } catch(_) {}
        }
    } catch(_) {}
})();
""".trimIndent()
val DATA_SAVER_POLYFILL = """
(function() {
    try {
        if (navigator.connection) {
            Object.defineProperty(navigator.connection, 'saveData', { get: () => true, configurable: true });
        }
    } catch(_) {}
    function killMediaPreload() {
        document.querySelectorAll('video, audio').forEach(function(el) {
            try {
                el.preload = 'none';
                el.autoplay = false;
                el.removeAttribute('autoplay');
                el.pause();
            } catch(_) {}
        });
    }
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', killMediaPreload);
    } else {
        killMediaPreload();
    }
})();
""".trimIndent()

fun isMeteredOrMobileConnection(context: android.content.Context): Boolean {
    return try {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return true
        val activeNetwork = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return true
        val isWifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        val isMetered = cm.isActiveNetworkMetered
        !(isWifi && !isMetered)
    } catch (_: Exception) {
        true
    }
}

val PLAYBOOK_KEEPALIVE_SCRIPT = """
(function() {
    if (window.__omniPlaybookKeepAliveHooked) return;
    window.__omniPlaybookKeepAliveHooked = true;

    try {
        Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
        Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
        document.hasFocus = function() { return true; };
    } catch(_) {}

    try {
        const origAddEvent = EventTarget.prototype.addEventListener;
        EventTarget.prototype.addEventListener = function(type, listener, options) {
            if (type === 'visibilitychange' || type === 'webkitvisibilitychange' || type === 'freeze' || type === 'pagehide') {
                if (this === window || this === document) return;
            }
            return origAddEvent.call(this, type, listener, options);
        };
    } catch(_) {}

    try {
        const origRaf = window.requestAnimationFrame;
        const origCancelRaf = window.cancelAnimationFrame;
        const pendingCallbacks = new Map();
        let rafIdCounter = 1;

        window.requestAnimationFrame = function(cb) {
            const id = rafIdCounter++;
            let executed = false;
            let nativeId = null;
            try {
                nativeId = origRaf.call(window, function(ts) {
                    if (!executed) {
                        executed = true;
                        pendingCallbacks.delete(id);
                        cb(ts);
                    }
                });
            } catch(_) {}
            const timeoutId = setTimeout(function() {
                if (!executed) {
                    executed = true;
                    pendingCallbacks.delete(id);
                    try { if (nativeId !== null) origCancelRaf.call(window, nativeId); } catch(_) {}
                    cb(performance.now());
                }
            }, 32);
            pendingCallbacks.set(id, { nativeId: nativeId, timeoutId: timeoutId });
            return id;
        };

        window.cancelAnimationFrame = function(id) {
            const entry = pendingCallbacks.get(id);
            if (entry) {
                pendingCallbacks.delete(id);
                try { if (entry.nativeId !== null) origCancelRaf.call(window, entry.nativeId); } catch(_) {}
                clearTimeout(entry.timeoutId);
            }
        };
    } catch(_) {}
})();
""".trimIndent()
val AI_STUDIO_WIRE_INTERCEPTOR_SCRIPT = """
(function() {
    if (window.__omniWireHooked) return;
    try {
        var host = (window.location && window.location.hostname) ? window.location.hostname.toLowerCase() : '';
        if (host && host.indexOf('aistudio.google.com') === -1) return;
    } catch(_) {}
    window.__omniWireHooked = true;

    var turnCounter = 0;
    // Brief document-start capture for Angular Ivy numeric __ngContext__ -> LView registry
    try {
        var curHref = (window.location && window.location.href) ? window.location.href : '';
        if (curHref.indexOf('bscframe') === -1 && typeof Map !== 'undefined' && Map.prototype && !Map.prototype.set.__omniLViewHooked) {
            var origMapSet = Map.prototype.set;
            var lViewById = window.__omniLViewById = window.__omniLViewById || Object.create(null);
            var lViewMaps = window.__omniLViewMaps = window.__omniLViewMaps || [];
            var lViewStats = window.__omniLViewStats = window.__omniLViewStats || { captured: 0, maps: 0, unhooked: false };
            var hookedMapSet = function set(k, v) {
                try {
                    if (typeof k === 'number' && k >= 0 && k < 100000 && Array.isArray(v) && v.length >= 15) {
                        if (lViewById[k] !== v) {
                            lViewById[k] = v;
                            lViewStats.captured++;
                        }
                        if (lViewMaps.indexOf(this) === -1 && lViewMaps.length < 12) {
                            lViewMaps.push(this);
                            lViewStats.maps++;
                        }
                    }
                } catch(_) {}
                return origMapSet.call(this, k, v);
            };
            hookedMapSet.__omniLViewHooked = true;
            try {
                Object.defineProperty(hookedMapSet, 'toString', {
                    value: function() { return 'function set() { [native code] }'; },
                    configurable: true
                });
            } catch(_) {}
            Map.prototype.set = hookedMapSet;
            window.__omniUnhookLView = function() {
                if (lViewStats.unhooked) return;
                lViewStats.unhooked = true;
                try { Map.prototype.set = origMapSet; } catch(_) {}
            };
            setTimeout(function() {
                if (window.__omniUnhookLView) window.__omniUnhookLView();
            }, 30000);
        }
    } catch(_) {}
    var activeTurnToken = 0;
    var streamsById = {};
    var streamsByTurn = {};
    var unmatchedByTurn = {};
    var latestStreamId = 0;
    var pendingBootRpcs = 0;
    var hasAccessToken = false;
    var hasWaa = false;
    var hasListModels = false;
    var firstBootRpcAt = 0;
    var lastUserPromptAt = 0;

    function startBootRpc(url) {
        if (!firstBootRpcAt) firstBootRpcAt = Date.now();
        pendingBootRpcs++;
        var finished = false;
        return function(status) {
            if (finished) return;
            finished = true;
            if (pendingBootRpcs > 0) pendingBootRpcs--;
            var st = status || 0;
            if (st === 0 || (st >= 200 && st < 400)) {
                if (url.indexOf('GenerateAccessToken') !== -1) hasAccessToken = true;
                if (url.indexOf('Waa/Create') !== -1) hasWaa = true;
                if (url.indexOf('ListModels') !== -1) hasListModels = true;
            }
        };
    }

    function reportWirePrompt() {
        try {
            if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.recordPrompt) {
                window.OmniAnalyticsBridge.recordPrompt(window.__omniProfileId || 'default');
            }
        } catch(_) {}
    }

    function detectQuotaType(url, bodyStr, reasonText) {
        try {
            if (window.__omniSessionIsImageMode === true) return 'IMAGE';
            var u = String(url || '').toLowerCase();
            var e = String(reasonText || '').toLowerCase();
            if (u.indexOf('imagen') !== -1 || u.indexOf('-image') !== -1 || u.indexOf('nano-banana') !== -1) return 'IMAGE';
            if (e.indexOf('imagen') !== -1 || e.indexOf('image generation') !== -1 || e.indexOf('generate images') !== -1 || e.indexOf('image model') !== -1) return 'IMAGE';
            if (bodyStr && typeof bodyStr === 'string') {
                var b = bodyStr.toLowerCase();
                if (b.indexOf('imagen-') !== -1 || b.indexOf('-image') !== -1 || b.indexOf('nano-banana') !== -1 ||
                    b.indexOf('imageconfig') !== -1 || b.indexOf('aspectratio') !== -1 ||
                    /\["IMAGE"|,"IMAGE"/.test(bodyStr)) {
                    return 'IMAGE';
                }
            }
            var loc = (window.location && window.location.href ? window.location.href : '').toLowerCase();
            if (loc.indexOf('imagen') !== -1 || loc.indexOf('-image') !== -1 || loc.indexOf('nano-banana') !== -1) return 'IMAGE';
            var modelEl = document.querySelector('ms-model-setting mat-select, mat-select[aria-label*="Model"], ms-model-switcher button');
            var modelTxt = modelEl ? (modelEl.textContent || '').toLowerCase() : '';
            if (modelTxt.indexOf('imagen') !== -1 || modelTxt.indexOf('image') !== -1 || modelTxt.indexOf('banana') !== -1) return 'IMAGE';
            var arEl = document.querySelector('mat-select[aria-label="Aspect ratio"]');
            if (arEl && arEl.offsetParent !== null) return 'IMAGE';
            var imgToggle = Array.from(document.querySelectorAll('ms-button-toggle button[role="radio"][aria-checked="true"]'))
                .some(function(btn) { return (btn.textContent || '').toLowerCase().indexOf('images') !== -1; });
            if (imgToggle) return 'IMAGE';
        } catch(_) {}
        return 'TEXT';
    }

    function reportWireQuota(rec, reasonText) {
        try {
            if (!rec || rec.__omniQuotaReported) return;
            rec.__omniQuotaReported = true;
            var msg = String(reasonText || 'Quota Exhausted (429)').slice(0, 140);
            var qType = (rec.images && rec.images.length > 0)
                ? 'IMAGE'
                : (rec.quotaType === 'IMAGE' ? 'IMAGE' : detectQuotaType(rec.url, rec.reqBodySample, msg));
            rec.quotaType = qType;
            if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportTypedQuotaHit) {
                window.OmniAnalyticsBridge.reportTypedQuotaHit(window.__omniProfileId || 'default', qType, msg);
            } else if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportQuotaHit) {
                window.OmniAnalyticsBridge.reportQuotaHit(window.__omniProfileId || 'default', msg);
            }
        } catch(_) {}
    }
    function isVerificationLockMsg(lowerMsg) {
        if (!lowerMsg) return false;
        return lowerMsg.indexOf('verify-account') !== -1 ||
               lowerMsg.indexOf('must be verified') !== -1 ||
               lowerMsg.indexOf('unusual activity') !== -1 ||
               lowerMsg.indexOf('account verification is required') !== -1;
    }

    function reportWireVerificationLock(rec, reasonText) {
        try {
            if (!rec || rec.__omniVerifyReported) return;
            rec.__omniVerifyReported = true;
            if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportVerificationLock) {
                window.OmniAnalyticsBridge.reportVerificationLock(window.__omniProfileId || 'default', String(reasonText || 'Account verification required').slice(0, 180));
            }
        } catch(_) {}
    }

    function wireLog(tag, msg) {
        try {
            if (window.OmniAutomator && window.OmniAutomator.onLog) {
                window.OmniAutomator.onLog(tag, String(msg));
            } else if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                window.OmniIdeBridge.log(tag, String(msg));
            }
        } catch(_) {}
    }

    function isInterestingTraffic(url) {
        if (!url || typeof url !== 'string') return false;
        if (url.indexOf('google-analytics.com') !== -1 ||
            url.indexOf('googletagmanager.com') !== -1 ||
            url.indexOf('doubleclick.net') !== -1 ||
            url.indexOf('play.google.com/log') !== -1 ||
            url.indexOf('gstatic.com/_/mss') !== -1) {
            return false;
        }
        return url.indexOf('clients6.google.com') !== -1 ||
               url.indexOf('googleapis.com') !== -1 ||
               url.indexOf('webchannel') !== -1 ||
               url.indexOf('MakerSuiteService') !== -1 ||
               url.indexOf('Generate') !== -1 ||
               url.indexOf('Stream') !== -1 ||
               url.indexOf('Interaction') !== -1;
    }

    wireLog('WIRE_INIT', 'Wire hook armed on ' + (window.location ? window.location.href : 'unknown') + ' (fetch=' + typeof window.fetch + ', xhr=' + typeof XMLHttpRequest + ')');

    function isBootRpcUrl(url) {
        if (!url || typeof url !== 'string') return false;
        return url.indexOf('GenerateAccessToken') !== -1 ||
               url.indexOf('Waa/Create') !== -1 ||
               url.indexOf('ListModels') !== -1 ||
               url.indexOf('GetAiStudioBenefitTier') !== -1 ||
               url.indexOf('GetUserPreferences') !== -1;
    }

    function isGenerationStreamUrl(url) {
        if (!url || typeof url !== 'string') return false;
        return url.indexOf('MakerSuiteService/GenerateContent') !== -1 ||
               url.indexOf('MakerSuiteService/StreamGenerateContent') !== -1 ||
               url.indexOf('MakerSuiteService/CreateInteractionStream') !== -1 ||
               url.indexOf('MakerSuiteService/ContinueInteractionStream') !== -1 ||
               url.indexOf('MakerSuiteService/AppendInteractionStream') !== -1 ||
               url.indexOf('MakerSuiteService/ProxyStreamedCall') !== -1;
    }

    function recordUnmatchedRpc(transport, url) {
        if (activeTurnToken <= 0 || isBootRpcUrl(url) || !isInterestingTraffic(url)) return;
        var list = unmatchedByTurn[activeTurnToken] || (unmatchedByTurn[activeTurnToken] = []);
        var entry = transport + ':' + String(url).slice(0, 140);
        if (list.length < 15 && list.indexOf(entry) === -1) {
            list.push(entry);
            wireLog('WIRE_UNMATCHED_RPC', 'turn=' + activeTurnToken + ' ' + entry);
        }
    }

    // Mirrors Closure JSPB _.cc(a, b) exact indexing + sparse overflow object lookup
    function jspbGet(arr, field) {
        if (!Array.isArray(arr) || field <= 0) return undefined;
        var idx = field - 1;
        var lastIdx = arr.length - 1;
        if (lastIdx < 0) return undefined;
        var last = arr[lastIdx];
        var hasExt = last !== null && typeof last === 'object' && !Array.isArray(last);
        if (idx >= lastIdx) {
            if (hasExt) return last[field];
            if (idx === lastIdx) return last;
            return undefined;
        }
        return arr[idx];
    }

    function createStreamRecord(url, transport, reqBodySample) {
        var prev = latestStreamId > 0 ? (streamsById[latestStreamId] || null) : null;
        var now = Date.now();
        var isContinuation = false;
        if (prev && ((prev.output && prev.output.length > 0) || (prev.images && prev.images.length > 0))) {
            var gapMs = now - (prev.endedAt || prev.startedAt);
            var promptSincePrev = lastUserPromptAt > prev.startedAt;
            var prevText = prev.stitchedOutput || prev.output;
            var prevHasUnclosedCxp = /<(?:cxp|omni_cxp|patch)\b/i.test(prevText) &&
                !/<\/(?:cxp|omni_cxp|patch)>/i.test(prevText);
            if (!promptSincePrev && (gapMs < 4000 || prev.finishReason === 2 || prevHasUnclosedCxp)) {
                isContinuation = true;
            }
        }

        var id = ++latestStreamId;
        var turnTok = (isContinuation && prev && prev.turnToken > 0) ? prev.turnToken : activeTurnToken;
        if (isContinuation && prev && prev.turnToken > 0) {
            activeTurnToken = prev.turnToken;
        }
        var prefix = isContinuation ? (prev.stitchedOutput || prev.output || '') : '';
        var prevImgs = (isContinuation && Array.isArray(prev.images)) ? prev.images.slice() : [];
        var rec = {
            id: id,
            turnToken: turnTok,
            url: url,
            transport: transport,
            quotaType: detectQuotaType(url, reqBodySample, ''),
            reqBodySample: (typeof reqBodySample === 'string') ? reqBodySample.slice(0, 2000) : '',
            active: true,
            done: false,
            isContinuation: isContinuation,
            syntaxComplete: false,
            aborted: false,
            streamDropped: false,
            error: null,
            httpStatus: 0,
            statusCode: 0,
            statusDetails: '',
            finishReason: 0,
            chunkCount: 0,
            thoughts: '',
            output: '',
            images: prevImgs,
            __imgKeys: {},
            prefixOutput: prefix,
            stitchedOutput: prefix,
            rawSample: '',
            startedAt: now,
            firstThoughtAt: 0,
            firstOutputAt: 0,
            endedAt: 0
        };
        streamsById[id] = rec;
        if (turnTok > 0) {
            streamsByTurn[turnTok] = rec;
        }
        if (isContinuation) {
            wireLog('WIRE_STITCH', 'Stream #' + id + ' stitched as continuation of #' + prev.id + ' (prefix=' + prefix.length + 'c)');
        } else {
            reportWirePrompt();
        }
        return rec;
    }

    function emitUpdate(rec) {
        try {
            window.dispatchEvent(new CustomEvent('__omniWireUpdate', { detail: rec }));
        } catch(_) {}
    }

    function addWireImage(rec, mimeType, b64OrDataUrl) {
        if (!rec || !b64OrDataUrl || typeof b64OrDataUrl !== 'string') return;
        var parsedMime = (mimeType || '').toLowerCase();
        var b64 = '';
        if (b64OrDataUrl.indexOf('data:image/') === 0) {
            var comma = b64OrDataUrl.indexOf(',');
            if (comma === -1) return;
            var header = b64OrDataUrl.slice(5, comma);
            var semi = header.indexOf(';');
            parsedMime = (semi >= 0 ? header.slice(0, semi) : header).toLowerCase();
            b64 = b64OrDataUrl.slice(comma + 1).replace(/\s+/g, '');
        } else {
            b64 = b64OrDataUrl.replace(/\s+/g, '');
        }
        if (!parsedMime || parsedMime.indexOf('image/') !== 0) parsedMime = 'image/png';
        if (b64.length < 200) return;

        rec.__imgKeys = rec.__imgKeys || {};
        var dedupeKey = parsedMime + ':' + b64.length + ':' + b64.slice(0, 48) + ':' + b64.slice(-24);
        if (rec.__imgKeys[dedupeKey]) return;
        rec.__imgKeys[dedupeKey] = true;

        var ext = parsedMime.indexOf('jpeg') !== -1 || parsedMime.indexOf('jpg') !== -1 ? 'jpg'
            : (parsedMime.indexOf('webp') !== -1 ? 'webp'
            : (parsedMime.indexOf('gif') !== -1 ? 'gif' : 'png'));
        rec.images = rec.images || [];
        var idx = rec.images.length + 1;
        rec.images.push({
            fileName: 'generated_image_' + idx + '.' + ext,
            mimeType: parsedMime,
            dataUrl: 'data:' + parsedMime + ';base64,' + b64,
            source: 'wire'
        });
        if (!rec.firstOutputAt) rec.firstOutputAt = Date.now();
        wireLog('WIRE_IMAGE', 'Stream #' + rec.id + ' captured wire image #' + idx + ' (' + parsedMime + ', ' + b64.length + ' b64 chars)');
    }

    function extractImagesFromNode(rec, node, depth) {
        if (!node || depth > 5) return;
        if (typeof node === 'string') {
            if (node.indexOf('data:image/') === 0 && node.length >= 256) {
                addWireImage(rec, '', node);
            }
            return;
        }
        if (Array.isArray(node)) {
            var foundMime = '';
            var foundB64 = '';
            for (var i = 0; i < node.length; i++) {
                var el = node[i];
                if (typeof el === 'string') {
                    if (/^image\/(png|jpe?g|webp|gif|bmp)$/i.test(el)) {
                        foundMime = el.toLowerCase();
                    } else if (el.indexOf('data:image/') === 0 && el.length >= 256) {
                        addWireImage(rec, '', el);
                    } else if (el.length >= 256 && /^[A-Za-z0-9+/=]+$/.test(el.slice(0, 64))) {
                        foundB64 = el;
                    }
                }
            }
            if (foundMime && foundB64) {
                addWireImage(rec, foundMime, foundB64);
                return;
            }
            for (var j = 0; j < node.length; j++) {
                if (node[j] && typeof node[j] === 'object') {
                    extractImagesFromNode(rec, node[j], depth + 1);
                }
            }
            return;
        }
        if (typeof node === 'object') {
            var keys = Object.keys(node);
            for (var k = 0; k < keys.length; k++) {
                extractImagesFromNode(rec, node[keys[k]], depth + 1);
            }
        }
    }

    function extractChunkPayload(rec, chunk) {
        if (!Array.isArray(chunk)) return;

        // Check PromptFeedback / block reason (field 2 -> field 3)
        var feedback = jspbGet(chunk, 2);
        if (Array.isArray(feedback)) {
            var blockMsg = jspbGet(feedback, 3);
            if (typeof blockMsg === 'string' && blockMsg.length > 0) {
                rec.statusDetails = blockMsg;
            }
        }

        // _.Bx field 1 -> candidates[] (_.b7a)
        var candidates = jspbGet(chunk, 1);
        if (!Array.isArray(candidates)) return;

        for (var i = 0; i < candidates.length; i++) {
            var cand = candidates[i];
            if (!Array.isArray(cand)) continue;

            var fReason = jspbGet(cand, 2);
            if (typeof fReason === 'number' && fReason > 0) {
                rec.finishReason = fReason;
            }
            var fMsg = jspbGet(cand, 4);
            if (typeof fMsg === 'string' && fMsg.length > 0 && !rec.statusDetails) {
                rec.statusDetails = fMsg;
            }

            // _.b7a field 1 -> _.Hu (content) -> field 1 -> _.Du[] (parts)
            var content = jspbGet(cand, 1);
            if (!Array.isArray(content)) continue;
            var parts = jspbGet(content, 1);
            if (!Array.isArray(parts)) continue;

            for (var p = 0; p < parts.length; p++) {
                var part = parts[p];
                if (!Array.isArray(part)) continue;
                var isThought = !!jspbGet(part, 13);
                var txt = jspbGet(part, 2);
                if (rec.chunkCount <= 2) {
                    var nonNullFields = [];
                    for (var fi = 0; fi < part.length; fi++) {
                        if (part[fi] !== null && part[fi] !== undefined) {
                            nonNullFields.push((fi + 1) + ':' + (typeof part[fi] === 'boolean' ? String(part[fi]) : typeof part[fi]));
                        }
                    }
                    wireLog('WIRE_PART_SHAPE', 'Stream #' + rec.id + ' chunk #' + rec.chunkCount + ' isThought=' + isThought + ' fields=[' + nonNullFields.join(',') + ']');
                }
                if (typeof txt === 'string' && txt.length > 0) {
                    if (!isThought && !rec.output && /^thinking(?:\.{1,3}|…)?$/i.test(txt.trim())) {
                        wireLog('WIRE_SKIP_PLACEHOLDER', 'Stream #' + rec.id + ' skipped placeholder text: ' + JSON.stringify(txt));
                        continue;
                    }
                    if (isThought) {
                        if (!rec.firstThoughtAt) rec.firstThoughtAt = Date.now();
                        rec.thoughts += txt;
                    } else {
                        if (!rec.firstOutputAt) rec.firstOutputAt = Date.now();
                        rec.output += txt;
                        rec.stitchedOutput = (rec.prefixOutput || '') + rec.output;
                    }
                }
                if (!isThought) {
                    extractImagesFromNode(rec, part, 0);
                }
            }
        }
    }

    // Incremental O(N) streaming JSON-array parser mirroring Google's m__b.js state machine (case 0..5)
    function createStreamParser(rec, onSyntaxComplete) {
        var phase = 0;
        var acc = '';
        var scanIdx = 0;
        var elemStart = -1;
        var elemDepth = 0;
        var inString = false;
        var escaped = false;

        function isWs(ch) {
            return ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r';
        }

        function handleDataElem(jsonStr) {
            try {
                var parsed = JSON.parse(jsonStr);
                rec.chunkCount++;
                if (rec.chunkCount === 1) {
                    rec.rawSample = jsonStr.slice(0, 400);
                }
                extractChunkPayload(rec, parsed);
                if (rec.chunkCount === 1 || rec.chunkCount % 25 === 0) {
                    wireLog('WIRE_CHUNK', 'Stream #' + rec.id + ' chunk #' + rec.chunkCount + ' | out=' + rec.output.length + 'c, thoughts=' + rec.thoughts.length + 'c | sample=' + jsonStr.slice(0, 180));
                }
                emitUpdate(rec);
            } catch(err) {
                wireLog('WIRE_PARSE_ERR', 'JSON.parse failed on elem: ' + (err ? err.message : 'unknown') + ' | head=' + jsonStr.slice(0, 180));
            }
        }

        function handleStatusTuple(jsonStr) {
            try {
                var st = JSON.parse(jsonStr);
                if (Array.isArray(st) && st.length > 0) {
                    var code = Number(st[0]);
                    if (!isNaN(code)) {
                        rec.statusCode = code;
                    }
                    if (typeof st[1] === 'string' && st[1].length > 0) {
                        rec.statusDetails = st[1];
                    }
                    if (rec.statusCode !== 0 && !rec.error) {
                        rec.error = rec.statusDetails || ('RPC status error: ' + rec.statusCode);
                    }
                }
            } catch(_) {}
        }

        var loggedRawHead = false;
        return {
            feed: function(text) {
                if (!text || phase >= 5) return;
                if (!loggedRawHead) {
                    loggedRawHead = true;
                    wireLog('WIRE_RAW_HEAD', 'Stream #' + rec.id + ' (' + rec.transport + ') head: ' + text.slice(0, 250).replace(/\n/g, '\\n'));
                }
                // Strip Google XSSI prefix if present at start
                if (phase === 0 && acc.length === 0 && text.indexOf(")]}'") === 0) {
                    var nl = text.indexOf('\n');
                    text = nl >= 0 ? text.slice(nl + 1) : text.slice(4);
                }
                acc += text;

                while (scanIdx < acc.length && phase < 5) {
                    var ch = acc[scanIdx];

                    if (phase === 0) {
                        if (isWs(ch)) { scanIdx++; continue; }
                        if (ch === '[') { phase = 1; scanIdx++; continue; }
                        if (!rec.__omniBailed) {
                            rec.__omniBailed = true;
                            wireLog('WIRE_PHASE_BAIL', 'Stream #' + rec.id + ' non-array envelope at char=' + JSON.stringify(ch) + ' | head=' + acc.slice(scanIdx, scanIdx + 200));
                        }
                        phase = 6; break;
                    }

                    if (phase === 1) {
                        if (isWs(ch)) { scanIdx++; continue; }
                        if (ch === '[') { phase = 2; elemDepth = 0; elemStart = -1; scanIdx++; continue; }
                        if (ch === ',') { phase = 4; elemDepth = 0; elemStart = -1; scanIdx++; continue; }
                        if (acc.slice(scanIdx, scanIdx + 5) === 'null,') { phase = 4; elemDepth = 0; elemStart = -1; scanIdx += 5; continue; }
                        if (ch === ']') {
                            phase = 5;
                            scanIdx++;
                            if (typeof onSyntaxComplete === 'function') onSyntaxComplete();
                            continue;
                        }
                        phase = 6; break;
                    }

                    if (phase === 2 || phase === 4) {
                        if (elemDepth === 0) {
                            if (isWs(ch) || ch === ',') { scanIdx++; continue; }
                            if (ch === ']') {
                                phase = (phase === 2) ? 3 : 5;
                                scanIdx++;
                                if (phase === 5 && typeof onSyntaxComplete === 'function') {
                                    onSyntaxComplete();
                                }
                                continue;
                            }
                            if (ch === '[' || ch === '{') {
                                elemStart = scanIdx;
                                elemDepth = 1;
                                inString = false;
                                escaped = false;
                                scanIdx++;
                                continue;
                            }
                            // Primitive (e.g. null) inside array
                            scanIdx++;
                            continue;
                        } else {
                            if (inString) {
                                if (escaped) {
                                    escaped = false;
                                } else if (ch === '\\') {
                                    escaped = true;
                                } else if (ch === '"') {
                                    inString = false;
                                }
                            } else {
                                if (ch === '"') {
                                    inString = true;
                                } else if (ch === '[' || ch === '{') {
                                    elemDepth++;
                                } else if (ch === ']' || ch === '}') {
                                    elemDepth--;
                                    if (elemDepth === 0) {
                                        var slice = acc.slice(elemStart, scanIdx + 1);
                                        if (phase === 2) {
                                            handleDataElem(slice);
                                        } else {
                                            handleStatusTuple(slice);
                                        }
                                        elemStart = -1;
                                    }
                                }
                            }
                            scanIdx++;
                            continue;
                        }
                    }

                    if (phase === 3) {
                        if (isWs(ch)) { scanIdx++; continue; }
                        if (ch === ',') { phase = 4; elemDepth = 0; elemStart = -1; scanIdx++; continue; }
                        if (acc.slice(scanIdx, scanIdx + 5) === 'null,') { phase = 4; elemDepth = 0; elemStart = -1; scanIdx += 5; continue; }
                        if (ch === ']') {
                            phase = 5;
                            scanIdx++;
                            if (typeof onSyntaxComplete === 'function') onSyntaxComplete();
                            continue;
                        }
                        scanIdx++;
                        continue;
                    }
                }

                // Compact already-consumed prefix to keep memory flat on huge 100KB+ responses
                if (elemDepth === 0 && scanIdx > 0) {
                    acc = acc.slice(scanIdx);
                    scanIdx = 0;
                    elemStart = -1;
                } else if (elemDepth > 0 && elemStart > 0) {
                    acc = acc.slice(elemStart);
                    scanIdx -= elemStart;
                    elemStart = 0;
                }
            }
        };
    }

    function finalizeRecord(rec, httpStatus, errMsg) {
        if (!rec || rec.done) return;
        rec.active = false;
        rec.done = true;
        rec.endedAt = Date.now();
        rec.__imgKeys = null;
        if (httpStatus) rec.httpStatus = httpStatus;
        if (errMsg && !rec.error) rec.error = errMsg;
        if (rec.httpStatus === 429 && !rec.error) {
            rec.error = 'Quota Exhausted (429)';
        } else if (rec.httpStatus === 403 && !rec.error) {
            rec.error = 'Permission Denied (403)';
        } else if (rec.httpStatus >= 400 && !rec.error) {
            rec.error = 'HTTP Error ' + rec.httpStatus;
        }
        var lowerWireErr = String(rec.error || rec.statusDetails || '').toLowerCase();
        if (isVerificationLockMsg(lowerWireErr)) {
            reportWireVerificationLock(rec, rec.error || rec.statusDetails || 'Account verification required');
        } else {
            var isQuotaHit = rec.httpStatus === 429 || rec.statusCode === 8 ||
                lowerWireErr.indexOf('quota') !== -1 ||
                lowerWireErr.indexOf('resource exhausted') !== -1 ||
                lowerWireErr.indexOf('resource_exhausted') !== -1 ||
                lowerWireErr.indexOf('rate limit') !== -1 ||
                lowerWireErr.indexOf('429') !== -1;
            if (isQuotaHit) {
                reportWireQuota(rec, rec.error || rec.statusDetails || ('Quota Exhausted (' + (rec.httpStatus || rec.statusCode) + ')'));
            }
        }
        var tailPreview = rec.output ? rec.output.slice(-100).replace(/\r/g, '\\r').replace(/\n/g, '\\n') : '';
        wireLog('WIRE_STREAM_END', 'Stream #' + rec.id + ' (' + rec.transport + ') ended | http=' + rec.httpStatus + ' statusCode=' + rec.statusCode + ' finishReason=' + rec.finishReason + ' syntaxComplete=' + rec.syntaxComplete + ' aborted=' + rec.aborted + ' dropped=' + rec.streamDropped + ' chunks=' + rec.chunkCount + ' out=' + rec.output.length + 'c stitched=' + (rec.stitchedOutput ? rec.stitchedOutput.length : rec.output.length) + 'c thoughts=' + rec.thoughts.length + 'c imgs=' + (rec.images ? rec.images.length : 0) + ' err=' + rec.error + ' details=' + JSON.stringify(rec.statusDetails || '') + ' tail=' + JSON.stringify(tailPreview) + ' | ms=' + (rec.endedAt - rec.startedAt));
        emitUpdate(rec);
    }

    // 1. Hook window.fetch (supports both URL string and Google qy's new Request(...) object)
    if (typeof window.fetch === 'function' && !window.fetch.__omniWireWrapped) {
        var origFetch = window.fetch;
        window.fetch = function(input, init) {
            var url = '';
            try {
                url = (typeof input === 'string') ? input : (input && input.url ? input.url : String(input || ''));
            } catch(_) {}

                        if (isBootRpcUrl(url)) {
                var markFetchBootDone = startBootRpc(url);
                return origFetch.apply(this, arguments).then(function(res) {
                    markFetchBootDone(res ? res.status : 200);
                    return res;
                }, function(err) {
                    markFetchBootDone(0);
                    throw err;
                });
            }
if (!isGenerationStreamUrl(url)) {
                recordUnmatchedRpc('fetch', url);
                return origFetch.apply(this, arguments);
            }

            var fetchBody = '';
            try {
                if (init && typeof init.body === 'string') fetchBody = init.body.slice(0, 6000);
            } catch(_) {}
            var rec = createStreamRecord(url, 'fetch', fetchBody);
            wireLog('WIRE_STREAM_START', 'Stream #' + rec.id + ' [FETCH] turn=' + rec.turnToken + ' url=' + url);
            var parser = createStreamParser(rec, function() {
                rec.syntaxComplete = true;
                finalizeRecord(rec, rec.httpStatus || 200, null);
            });

            return origFetch.apply(this, arguments).then(function(res) {
                rec.httpStatus = res.status;
                try {
                    var clone = res.clone();
                    if (clone.body && clone.body.getReader) {
                        var reader = clone.body.getReader();
                        var decoder = new TextDecoder('utf-8');
                        (function pump() {
                            reader.read().then(function(step) {
                                if (step.done) {
                                    var tail = decoder.decode();
                                    if (tail) parser.feed(tail);
                                    finalizeRecord(rec, res.status, null);
                                    return;
                                }
                                if (step.value) {
                                    parser.feed(decoder.decode(step.value, { stream: true }));
                                }
                                pump();
                            }).catch(function(err) {
                                finalizeRecord(rec, res.status, err ? err.message : 'Stream read error');
                            });
                        })();
                    } else {
                        clone.text().then(function(txt) {
                            parser.feed(txt);
                            finalizeRecord(rec, res.status, null);
                        }).catch(function(err) {
                            finalizeRecord(rec, res.status, err ? err.message : 'Response text error');
                        });
                    }
                } catch(e) {
                    finalizeRecord(rec, res.status, e ? e.message : 'Clone error');
                }
                return res;
            }, function(err) {
                finalizeRecord(rec, 0, err ? err.message : 'Fetch network error');
                throw err;
            });
        };
        window.fetch.__omniWireWrapped = true;
    }

    // 2. Hook XMLHttpRequest (supports Google _.oy when oKe is false)
    if (typeof XMLHttpRequest !== 'undefined' && !XMLHttpRequest.prototype.__omniWireWrapped) {
        var origOpen = XMLHttpRequest.prototype.open;
        var origSend = XMLHttpRequest.prototype.send;
        var origAbort = XMLHttpRequest.prototype.abort;

        XMLHttpRequest.prototype.open = function(method, url) {
            this.__omniWireUrl = String(url || '');
            this.__omniWireRec = null;
            this.__omniWireDrain = null;
            return origOpen.apply(this, arguments);
        };

        XMLHttpRequest.prototype.abort = function() {
            try {
                if (this.__omniBootDone) this.__omniBootDone(this.status);
                if (this.__omniWireDrain) this.__omniWireDrain();
                var rec = this.__omniWireRec;
                if (rec && !rec.done) {
                    rec.aborted = true;
                    if (!rec.syntaxComplete && rec.finishReason === 0) {
                        rec.streamDropped = true;
                    }
                    if (rec.chunkCount > 0 || rec.output.length > 0 || rec.thoughts.length > 0 || rec.error) {
                        finalizeRecord(rec, this.status || rec.httpStatus || 0, null);
                    } else {
                        finalizeRecord(rec, this.status || 0, 'XHR aborted');
                    }
                }
            } catch(_) {}
            return origAbort.apply(this, arguments);
        };

        XMLHttpRequest.prototype.send = function() {
            var url = this.__omniWireUrl || '';
            if (isBootRpcUrl(url)) {
                var bootXhr = this;
                var markBootDone = startBootRpc(url);
                bootXhr.__omniBootDone = markBootDone;
                bootXhr.addEventListener('readystatechange', function() {
                    if (bootXhr.readyState === 4) markBootDone(bootXhr.status);
                });
                bootXhr.addEventListener('loadend', function() { markBootDone(bootXhr.status); });
                bootXhr.addEventListener('error', function() { markBootDone(bootXhr.status || -1); });
            }
            if (!isGenerationStreamUrl(url)) {
                recordUnmatchedRpc('xhr', url);
            }
            if (isGenerationStreamUrl(url)) {
                var xhr = this;
                var xhrBody = '';
                try {
                    if (arguments.length > 0 && typeof arguments[0] === 'string') xhrBody = arguments[0].slice(0, 6000);
                } catch(_) {}
                var rec = createStreamRecord(url, 'xhr', xhrBody);
                wireLog('WIRE_STREAM_START', 'Stream #' + rec.id + ' [XHR] turn=' + rec.turnToken + ' url=' + url);
                var parser = createStreamParser(rec, function() {
                    rec.syntaxComplete = true;
                    finalizeRecord(rec, xhr.status || rec.httpStatus || 200, null);
                });
                var prevLen = 0;

                var xhrDecoder = null;
                function drainXhr() {
                    try {
                        if (xhr.status && !rec.httpStatus) rec.httpStatus = xhr.status;
                        if (xhr.responseType === 'arraybuffer' && xhr.response) {
                            if (!xhrDecoder && typeof TextDecoder !== 'undefined') {
                                xhrDecoder = new TextDecoder('utf-8');
                            }
                            if (xhrDecoder) {
                                var fullTxt = xhrDecoder.decode(new Uint8Array(xhr.response), { stream: xhr.readyState < 4 });
                                if (fullTxt.length > prevLen) {
                                    parser.feed(fullTxt.slice(prevLen));
                                    prevLen = fullTxt.length;
                                }
                            }
                            return;
                        }
                        var txt = xhr.responseText || '';
                        if (txt.length > prevLen) {
                            parser.feed(txt.slice(prevLen));
                            prevLen = txt.length;
                        }
                    } catch(err) {
                        wireLog('WIRE_XHR_ERR', 'drainXhr error (type=' + xhr.responseType + '): ' + (err ? err.message : 'unknown'));
                    }
                }

                xhr.__omniWireRec = rec;
                xhr.__omniWireDrain = drainXhr;

                xhr.addEventListener('progress', drainXhr);
                xhr.addEventListener('readystatechange', function() {
                    if (xhr.readyState >= 3) drainXhr();
                    if (xhr.readyState === 4 && !rec.done) {
                        if (rec.chunkCount > 0 || rec.statusCode !== 0 || xhr.status >= 400) {
                            finalizeRecord(rec, xhr.status || 200, null);
                        }
                    }
                });
                xhr.addEventListener('load', function() {
                    drainXhr();
                    if (!rec.done) finalizeRecord(rec, xhr.status || 200, null);
                });
                xhr.addEventListener('loadend', function() {
                    drainXhr();
                    if (!rec.done) {
                        if (!rec.syntaxComplete && rec.finishReason === 0) {
                            rec.streamDropped = true;
                        }
                        var err = (xhr.status === 0 && !rec.output && !rec.thoughts) ? 'XHR aborted or network error' : null;
                        finalizeRecord(rec, xhr.status || rec.httpStatus || 0, err);
                    }
                });
                xhr.addEventListener('error', function() {
                    finalizeRecord(rec, xhr.status || 0, 'XHR network error');
                });
            }
            return origSend.apply(this, arguments);
        };
        XMLHttpRequest.prototype.__omniWireWrapped = true;
    }

    window.__omniWire = {
        hasHooked: true,
        isSessionWarm: function() {
            var bootElapsed = firstBootRpcAt ? (Date.now() - firstBootRpcAt) : 0;
                var authSettled = (hasAccessToken && hasWaa) || ((hasAccessToken || hasListModels) && bootElapsed >= 3500);
                return {
                    ready: (document.readyState !== 'loading' && pendingBootRpcs === 0 && authSettled),
                readyState: document.readyState,
                pendingBootRpcs: pendingBootRpcs,
                hasAccessToken: hasAccessToken,
                hasWaa: hasWaa,
                hasListModels: hasListModels
            };
        },
        notifyUserPrompt: function() {
            lastUserPromptAt = Date.now();
        },
        beginTurn: function() {
            lastUserPromptAt = Date.now();
            activeTurnToken = ++turnCounter;
            streamsByTurn[activeTurnToken] = null;
            unmatchedByTurn[activeTurnToken] = [];
            return activeTurnToken;
        },
        getTurn: function(token) {
            return token ? (streamsByTurn[token] || null) : null;
        },
        getUnmatched: function(token) {
            return token ? (unmatchedByTurn[token] || []) : [];
        },
        getLatest: function() {
            return latestStreamId > 0 ? (streamsById[latestStreamId] || null) : null;
        },
        purgeTurn: function(token) {
            try {
                var rec = token ? streamsByTurn[token] : null;
                if (rec) {
                    rec.images = [];
                    rec.__imgKeys = null;
                    rec.rawSample = '';
                    rec.output = '';
                    rec.prefixOutput = '';
                    rec.stitchedOutput = '';
                    rec.thoughts = '';
                }
                if (token) {
                    delete streamsByTurn[token];
                    delete unmatchedByTurn[token];
                }
                var ids = Object.keys(streamsById);
                for (var i = 0; i < ids.length; i++) {
                    var sid = Number(ids[i]);
                    var srec = streamsById[ids[i]];
                    if (!srec) continue;
                    if ((token && srec.turnToken === token) || sid < latestStreamId - 1) {
                        srec.images = [];
                        srec.__imgKeys = null;
                        srec.rawSample = '';
                        srec.output = '';
                        srec.prefixOutput = '';
                        srec.stitchedOutput = '';
                        srec.thoughts = '';
                        if (sid < latestStreamId - 1) {
                            delete streamsById[ids[i]];
                        }
                    }
                }
            } catch(_) {}
        },
        resetAll: function() {
            streamsById = {};
            streamsByTurn = {};
            unmatchedByTurn = {};
            activeTurnToken = 0;
            latestStreamId = 0;
        }
    };
})();
""".trimIndent()

val AI_STUDIO_HEADLESS_TURBO_SCRIPT = """
(function() {
    if (window.__omniHeadlessTurboHooked) return;
    window.__omniHeadlessTurboHooked = true;

    function maskNative(fn, name) {
        try {
            const label = 'function ' + (name || fn.name || '') + '() { [native code] }';
            Object.defineProperty(fn, 'toString', {
                value: function() { return label; },
                configurable: true
            });
        } catch(_) {}
        return fn;
    }

    try {
        Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
        Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
        document.hasFocus = maskNative(function hasFocus() { return true; }, 'hasFocus');
    } catch(_) {}

    if (!window.__omniVisibilityHooked) {
        window.__omniVisibilityHooked = true;
        const origAddEvent = EventTarget.prototype.addEventListener;
        EventTarget.prototype.addEventListener = maskNative(function addEventListener(type, listener, options) {
            if (type === 'visibilitychange' || type === 'webkitvisibilitychange' || type === 'freeze') {
                return;
            }
            return origAddEvent.call(this, type, listener, options);
        }, 'addEventListener');
    }

    if (!window.__omniRafUnchoked) {
        window.__omniRafUnchoked = true;
        const origRaf = window.requestAnimationFrame;
        const origCancelRaf = window.cancelAnimationFrame;
        const pendingCallbacks = new Map();
        let rafIdCounter = 1;

        window.requestAnimationFrame = maskNative(function requestAnimationFrame(cb) {
            const id = rafIdCounter++;
            let executed = false;
            let nativeId = null;

            try {
                nativeId = origRaf.call(window, function(ts) {
                    if (!executed) {
                        executed = true;
                        pendingCallbacks.delete(id);
                        cb(ts);
                    }
                });
            } catch(_) {}

            const fallbackMs = 24 + Math.floor(Math.random() * 12);
            const timeoutId = setTimeout(function() {
                if (!executed) {
                    executed = true;
                    pendingCallbacks.delete(id);
                    try { if (nativeId !== null) origCancelRaf.call(window, nativeId); } catch(_) {}
                    cb(performance.now());
                }
            }, fallbackMs);

            pendingCallbacks.set(id, { nativeId: nativeId, timeoutId: timeoutId });
            return id;
        }, 'requestAnimationFrame');

        window.cancelAnimationFrame = maskNative(function cancelAnimationFrame(id) {
            const entry = pendingCallbacks.get(id);
            if (entry) {
                pendingCallbacks.delete(id);
                try { if (entry.nativeId !== null) origCancelRaf.call(window, entry.nativeId); } catch(_) {}
                clearTimeout(entry.timeoutId);
            }
        }, 'cancelAnimationFrame');
    }

    window.__omniEnableHeadlessTurbo = function() {
        window.__omniHeadlessTurbo = true;
    };
})();
""".trimIndent()
val AI_STUDIO_THREAD_SWAP_SCRIPT = """
(function() {
    if (window.__omniThreadSwap && window.__omniThreadSwap.__v === 4) return;

    var state = {
        bg: null,
        col: null,
        acSig: null,
        entitiesSig: null,
        zdSig: null,
        chunkTypeKey: 'Eb',
        virginResetSignals: []
    };

    function isWritableSignal(fn) {
        return typeof fn === 'function' && typeof fn.set === 'function';
    }

    function countDomModelTurns() {
        try {
            var raw = Array.from(document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model, [data-turn-role="Model"]'));
            return raw.filter(function(el, idx) {
                return raw.indexOf(el) === idx && !raw.some(function(other) { return other !== el && other.contains(el); });
            }).length;
        } catch(_) {
            return 0;
        }
    }

    function isTemporaryChatNow() {
        return !!(
            document.querySelector('ms-incognito-mode-indicator') ||
            document.querySelector('.incognito-container') ||
            (document.querySelector('.page-title') ? (document.querySelector('.page-title').textContent || '') : '').toLowerCase().indexOf('temporary chat') !== -1
        );
    }

    function describeCtx(el) {
        if (!el) return 'MISSING';
        var c = el.__ngContext__;
        if (c === undefined) return 'undef';
        if (Array.isArray(c)) return 'Arr(' + c.length + ')';
        if (c && typeof c === 'object' && Array.isArray(c.lView)) return 'LView(' + c.lView.length + ')';
        return typeof c;
    }

    function isChunkLikeObject(v) {
        return !!(v && typeof v === 'object' && (v.role === 'user' || v.role === 'model') && typeof v.id === 'string' && (v.text !== undefined || Array.isArray(v.parts)));
    }

    function isReadableSignal(fn) {
        if (typeof fn !== 'function') return false;
        if (typeof fn.set === 'function') return true;
        try {
            return !!(Object.getOwnPropertySymbols && Object.getOwnPropertySymbols(fn).length > 0);
        } catch(_) {
            return false;
        }
    }

    function collectSeeds() {
        var sels = ['ms-chat-session', 'ms-chat-view', 'ms-playground', 'ms-prompt-box', 'ms-zero-state', 'ms-app', 'app-root', '[ng-version]'];
        var els = [];
        var ctxTypes = {};
        for (var i = 0; i < sels.length; i++) {
            var found = document.querySelector(sels[i]);
            ctxTypes[sels[i]] = describeCtx(found);
            if (found) els.push(found);
        }

        // Walk up from active prompt textarea through all ancestors
        var tas = document.querySelectorAll('textarea');
        for (var t = 0; t < tas.length; t++) {
            var cur = tas[t];
            var steps = 0;
            while (cur && cur !== document.body && steps < 18) {
                els.push(cur);
                cur = cur.parentElement;
                steps++;
            }
        }

        // Also sample ms-* custom elements in DOM
        var allEls = document.querySelectorAll('*');
        var msSet = [];
        var msSeen = {};
        for (var a = 0; a < allEls.length; a++) {
            var el = allEls[a];
            var tag = el.tagName ? el.tagName.toLowerCase() : '';
            if (tag.indexOf('ms-') === 0) {
                if (!msSeen[tag] && msSet.length < 35) {
                    msSeen[tag] = true;
                    msSet.push(tag);
                }
                if (els.length < 120 && el.__ngContext__ !== undefined) {
                    els.push(el);
                }
            }
        }

        return { els: els, ctxTypes: ctxTypes, msTags: msSet };
    }

    function locateStore(allowReadonly) {
        try {
        var checkSig = allowReadonly ? isReadableSignal : isWritableSignal;
        if (state.bg && state.col && state.acSig && state.entitiesSig && state.zdSig) {
            try {
                var curEnt = state.entitiesSig();
                var curAc = state.acSig();
                var writableOk = allowReadonly || (isWritableSignal(state.entitiesSig) && isWritableSignal(state.zdSig));
                if (writableOk && curEnt instanceof Map && Array.isArray(curAc) && curAc[0] === state.col && Array.isArray(state.zdSig())) {
                    return { store: state, diag: null };
                }
            } catch(_) {}
            state.bg = null;
            state.col = null;
            state.acSig = null;
            state.entitiesSig = null;
            state.zdSig = null;
            state.virginResetSignals = [];
        }

        var seedInfo = collectSeeds();
        var lViewById = window.__omniLViewById || null;
        var lvList = [];
        var lvSeen = new Set();

        function addLv(lv) {
            if (Array.isArray(lv) && !lvSeen.has(lv)) {
                lvSeen.add(lv);
                lvList.push(lv);
            }
        }

        // Prioritize LViews tied to mounted prompt/shell elements first
        for (var i = 0; i < seedInfo.els.length; i++) {
            var el = seedInfo.els[i];
            if (!el) continue;
            var ctx = el.__ngContext__;
            if (ctx === undefined || ctx === null) continue;
            if (Array.isArray(ctx)) addLv(ctx);
            else if (typeof ctx === 'object' && Array.isArray(ctx.lView)) addLv(ctx.lView);
            else if (typeof ctx === 'number' && lViewById && lViewById[ctx]) addLv(lViewById[ctx]);
        }
        if (lViewById) {
            var lvKeys = Object.keys(lViewById);
            for (var lvi = 0; lvi < lvKeys.length; lvi++) {
                addLv(lViewById[lvKeys[lvi]]);
            }
        }
        var lViewMaps = window.__omniLViewMaps || null;
        if (lViewMaps && lViewMaps.length) {
            for (var lmi = 0; lmi < lViewMaps.length; lmi++) {
                try {
                    lViewMaps[lmi].forEach(function(lvVal) {
                        if (Array.isArray(lvVal)) addLv(lvVal);
                    });
                } catch(_) {}
            }
        }

        var services = [];
        var seenSvc = new Set();
        var seenMap = new Set();
        var injectorsFound = 0;
        var mapSignals = [];
        var textInputKeyHits = [];
        var sigKeysSample = [];

        function addSvc(o, d) {
            if (!o || typeof o !== 'object') return;
            if (o instanceof Node || o === window || o === document) return;
            if (Array.isArray(o) || o instanceof Map || o instanceof Set) return;
            if (seenSvc.has(o) || seenSvc.size >= 12000) return;
            seenSvc.add(o);
            services.push({ obj: o, depth: d });
        }

        function drainMap(m) {
            if (!(m instanceof Map) || seenMap.has(m)) return;
            seenMap.add(m);
            injectorsFound++;
            try {
                m.forEach(function(rec) {
                    if (rec && typeof rec === 'object') {
                        if (rec.value && typeof rec.value === 'object' && rec.value !== rec) {
                            addSvc(rec.value, 0);
                        } else {
                            addSvc(rec, 0);
                        }
                    }
                });
            } catch(_) {}
        }

        // Go straight to Angular Ivy header slots: 8=CONTEXT, 9=INJECTOR, 10..13=ENVIRONMENT/R3Injector
        for (var li = 0; li < lvList.length; li++) {
            var lv = lvList[li];
            if (lv[8] && typeof lv[8] === 'object') {
                addSvc(lv[8], 0);
            }
            for (var slot = 9; slot <= 13 && slot < lv.length; slot++) {
                var slotObj = lv[slot];
                if (!slotObj || typeof slotObj !== 'object') continue;
                if (slotObj instanceof Map) {
                    drainMap(slotObj);
                    continue;
                }
                addSvc(slotObj, 0);
                var sKeys;
                try { sKeys = Object.keys(slotObj); } catch(_) { continue; }
                for (var sk = 0; sk < sKeys.length; sk++) {
                    var sv;
                    try { sv = slotObj[sKeys[sk]]; } catch(_) { continue; }
                    if (sv instanceof Map) {
                        drainMap(sv);
                    } else if (sv && typeof sv === 'object' && !(sv instanceof Node) && !Array.isArray(sv) && !(sv instanceof Set)) {
                        addSvc(sv, 0);
                        // Check 1 level deeper for env.injector.records (works even if Closure minified key names)
                        var innerKeys;
                        try { innerKeys = Object.keys(sv); } catch(_) { continue; }
                        for (var ik = 0; ik < innerKeys.length; ik++) {
                            var iv;
                            try { iv = sv[innerKeys[ik]]; } catch(_) { continue; }
                            if (iv instanceof Map) drainMap(iv);
                        }
                    }
                }
            }
        }

        var bg = null;
        var entityHolders = [];
        var fallbackHolders = [];
        var holderObjSeen = new Set();

        for (var si = 0; si < services.length; si++) {
            var cur = services[si];
            var obj = cur.obj;
            var depth = cur.depth;
            var keys;
            try { keys = Object.keys(obj); } catch(_) { continue; }

            for (var kIdx = 0; kIdx < keys.length; kIdx++) {
                var k = keys[kIdx];
                var val;
                try { val = obj[k]; } catch(_) { continue; }

                if (typeof val === 'function') {
                    if (sigKeysSample.length === 0 && (typeof val.set === 'function' || typeof val.update === 'function')) {
                        try { sigKeysSample = Object.keys(val).slice(0, 8); } catch(_) {}
                    }
                    if (checkSig(val)) {
                        var inner;
                        try { inner = val(); } catch(_) { continue; }
                        if (inner instanceof Map) {
                            if (inner.has('text-input-chunk-id')) {
                                textInputKeyHits.push(k + ':' + inner.size);
                                if (!holderObjSeen.has(obj)) {
                                    holderObjSeen.add(obj);
                                    entityHolders.push({ obj: obj, entitiesSig: val, key: k });
                                }
                            } else {
                                if (mapSignals.length < 10) {
                                    mapSignals.push(k + ':' + inner.size);
                                }
                                if (inner.size > 0 && !holderObjSeen.has(obj)) {
                                    var matchedChunk = false;
                                    try {
                                        var it = inner.values();
                                        for (var scanCnt = 0; scanCnt < 10; scanCnt++) {
                                            var step = it.next();
                                            if (!step || step.done) break;
                                            if (isChunkLikeObject(step.value)) {
                                                matchedChunk = true;
                                                break;
                                            }
                                        }
                                    } catch(_) {}
                                    if (matchedChunk) {
                                        holderObjSeen.add(obj);
                                        fallbackHolders.push({ obj: obj, entitiesSig: val, key: k });
                                    }
                                }
                            }
                        }
                    }
                } else if (val && typeof val === 'object' && depth < 2) {
                    if (val instanceof Map) {
                        if (val.has('text-input-chunk-id')) {
                            textInputKeyHits.push('RAW:' + k + ':' + val.size);
                        }
                    } else if (!(val instanceof Set) && !Array.isArray(val)) {
                        addSvc(val, depth + 1);
                    }
                }
            }
        }

        var candidates = entityHolders.length > 0 ? entityHolders : fallbackHolders;

        function findColOn(holderObj) {
            var hKeys;
            try { hKeys = Object.keys(holderObj); } catch(_) { return null; }
            var passSys = null;
            var passZd = null;
            var passModel = null;
            for (var i = 0; i < hKeys.length; i++) {
                var hk = hKeys[i];
                var hv;
                try { hv = holderObj[hk]; } catch(_) { continue; }
                if (!checkSig(hv)) continue;
                var arr;
                try { arr = hv(); } catch(_) { continue; }
                if (!Array.isArray(arr) || arr.length === 0 || arr.length > 4) continue;
                var c0 = arr[0];
                if (!c0 || typeof c0 !== 'object' || Array.isArray(c0) || c0 instanceof Map || c0 instanceof Set || c0 instanceof Node) continue;
                if (!passSys && typeof c0.systemInstructions === 'function') passSys = { col: c0, acKey: hk, via: 'sys' };
                if (!passZd && typeof c0.zd === 'function') passZd = { col: c0, acKey: hk, via: 'zd' };
                if (!passModel) {
                    var c0Keys;
                    try { c0Keys = Object.keys(c0); } catch(_) { continue; }
                    var hasArrSig = false;
                    var hasModelObj = false;
                    for (var j = 0; j < c0Keys.length; j++) {
                        var cv;
                        try { cv = c0[c0Keys[j]]; } catch(_) { continue; }
                        if (checkSig(cv)) {
                            try { if (Array.isArray(cv())) hasArrSig = true; } catch(_) {}
                        } else if (cv && typeof cv === 'object' && typeof cv.model === 'function') {
                            hasModelObj = true;
                        }
                    }
                    if (hasArrSig && hasModelObj) passModel = { col: c0, acKey: hk, via: 'model' };
                }
            }
            return passSys || passZd || passModel;
        }

        function findZdOn(colObj, entMap) {
            if (checkSig(colObj.zd)) {
                try { if (Array.isArray(colObj.zd())) return { sig: colObj.zd, key: 'zd' }; } catch(_) {}
            }
            var cKeys;
            try { cKeys = Object.keys(colObj); } catch(_) { return null; }
            var emptyArrSig = null;
            for (var i = 0; i < cKeys.length; i++) {
                var ck = cKeys[i];
                var cs;
                try { cs = colObj[ck]; } catch(_) { continue; }
                if (!checkSig(cs)) continue;
                var cv;
                try { cv = cs(); } catch(_) { continue; }
                if (Array.isArray(cv)) {
                    if (cv.length > 0 && typeof cv[0] === 'string' && entMap.has(cv[0])) {
                        return { sig: cs, key: ck };
                    }
                    if (cv.length === 0 && !emptyArrSig) {
                        emptyArrSig = { sig: cs, key: ck };
                    }
                }
            }
            return emptyArrSig;
        }

        var chosen = null;
        var hitDetails = [];
        for (var ci = 0; ci < candidates.length; ci++) {
            var cand = candidates[ci];
            var colMatch = findColOn(cand.obj);
            var entMapCheck;
            try { entMapCheck = cand.entitiesSig(); } catch(_) { entMapCheck = new Map(); }
            if (colMatch) {
                var zdMatch = findZdOn(colMatch.col, entMapCheck);
                if (zdMatch) {
                    chosen = { cand: cand, col: colMatch.col, acKey: colMatch.acKey, acSig: cand.obj[colMatch.acKey], zdSig: zdMatch.sig, zdKey: zdMatch.key, entMap: entMapCheck };
                    break;
                }
            }
            if (hitDetails.length < 4) {
                var arrSigs = [];
                var candKeys = [];
                try { candKeys = Object.keys(cand.obj); } catch(_) {}
                for (var ak = 0; ak < candKeys.length; ak++) {
                    var av;
                    try { av = cand.obj[candKeys[ak]]; } catch(_) { continue; }
                    if (isWritableSignal(av)) {
                        try {
                            var vv = av();
                            if (Array.isArray(vv)) {
                                var fType = vv.length > 0 ? (typeof vv[0] === 'object' && vv[0] ? 'obj(' + Object.keys(vv[0]).slice(0, 6).join(',') + ')' : typeof vv[0]) : 'empty';
                                arrSigs.push(candKeys[ak] + '[' + vv.length + ':' + fType + ']');
                            }
                        } catch(_) {}
                    }
                }
                hitDetails.push({
                    entKey: cand.key,
                    keys: candKeys.slice(0, 28),
                    arrSigs: arrSigs,
                    colKeys: colMatch ? Object.keys(colMatch.col).slice(0, 20) : null
                });
            }
        }

        var diag = {
            fail: chosen ? 'OK' : (lvList.length === 0 ? 'NO_LVIEW' : (candidates.length === 0 ? 'NO_BG' : 'NO_COL_OR_ZD')),
            url: String(location.href || '').slice(0, 90),
            hits: candidates.length,
            hitDetails: hitDetails,
            textHits: textInputKeyHits,
            mapSigs: mapSignals,
            sigKeys: sigKeysSample,
            injectors: injectorsFound,
            services: seenSvc.size,
            lvCount: lvList.length,
            domModelTurns: countDomModelTurns(),
            ctxTypes: seedInfo.ctxTypes,
            lViewStats: window.__omniLViewStats || null
        };

        if (!chosen) {
            return { store: null, diag: diag };
        }

        var bg = chosen.cand.obj;
        var entitiesSig = chosen.cand.entitiesSig;
        var col = chosen.col;
        var zdSig = chosen.zdSig;
        var entMap = chosen.entMap;

        var tpl = entMap.get('text-input-chunk-id');
        if (!tpl) {
            try {
                var firstChunk = entMap.values().next();
                if (firstChunk && !firstChunk.done) tpl = firstChunk.value;
            } catch(_) {}
        }
        if (tpl && typeof tpl === 'object') {
            var tplKeys = Object.keys(tpl);
            for (var tIdx = 0; tIdx < tplKeys.length; tIdx++) {
                if (tpl[tplKeys[tIdx]] === 'text') {
                    state.chunkTypeKey = tplKeys[tIdx];
                    break;
                }
            }
        }

        var virginReset = [];
        var colKeys = Object.keys(col);
        for (var rIdx = 0; rIdx < colKeys.length; rIdx++) {
            var rk = colKeys[rIdx];
            var rs = col[rk];
            if (rs !== zdSig && isWritableSignal(rs)) {
                try {
                    if (rs() === undefined) {
                        virginReset.push({ key: rk, sig: rs });
                    }
                } catch(_) {}
            }
        }

                state.bg = bg;
        state.col = col;
        state.acSig = chosen.acSig;
        state.entitiesSig = entitiesSig;
        state.zdSig = zdSig;
        state.virginResetSignals = virginReset;
        if (window.__omniUnhookLView) {
            try { window.__omniUnhookLView(); } catch(_) {}
        }
        return { store: state, diag: diag };
        } catch(fatalLocateErr) {
            return {
                store: null,
                diag: {
                    fail: 'EXCEPTION',
                    err: String(fatalLocateErr && fatalLocateErr.stack ? fatalLocateErr.stack : fatalLocateErr).slice(0, 500),
                    url: String(location.href || '').slice(0, 90),
                    domModelTurns: countDomModelTurns(),
                    lViewStats: window.__omniLViewStats || null
                }
            };
        }
    }

    function makeId(idx) {
        try {
            if (window.crypto && window.crypto.randomUUID) {
                return window.crypto.randomUUID().toUpperCase();
            }
        } catch(_) {}
        return 'SIM-' + Date.now() + '-' + idx + '-' + Math.random().toString(16).slice(2, 10);
    }

    window.__omniThreadSwap = {
        __v: 4,
        probe: function() {
            var res = locateStore();
            if (!res.store) {
                return { ok: false, error: 'Store not found', domModelTurns: countDomModelTurns(), isTemporaryChat: isTemporaryChatNow(), diag: res.diag };
            }
            var s = res.store;
            var curIds = [];
            try { curIds = s.zdSig() || []; } catch(_) {}
            return {
                ok: true,
                chunkTypeKey: s.chunkTypeKey,
                resetKeys: s.virginResetSignals.map(function(x) { return x.key; }),
                totalTurns: curIds.length,
                domModelTurns: countDomModelTurns(),
                hasSystemInstructions: isWritableSignal(s.col.systemInstructions),
                isTemporaryChat: isTemporaryChatNow()
            };
        },

        swap: function(opts) {
            opts = opts || {};
            var res = locateStore();
            if (!res.store) {
                return { ok: false, error: 'Could not locate AI Studio Angular store', diag: res.diag };
            }
            var s = res.store;

            var rawTurns = Array.isArray(opts.turns) ? opts.turns : [];
            var nextEntities = new Map();
            var oldTpl = s.entitiesSig().get('text-input-chunk-id');
            var freshInput = {};
            if (oldTpl && typeof oldTpl === 'object') {
                Object.assign(freshInput, oldTpl, { text: '' });
            } else {
                freshInput.id = 'text-input-chunk-id';
                freshInput[s.chunkTypeKey] = 'text';
                freshInput.role = 'user';
                freshInput.text = '';
            }
            nextEntities.set('text-input-chunk-id', freshInput);

            var nextIds = [];
            var baseTs = Date.now() - (rawTurns.length * 1000);
            for (var i = 0; i < rawTurns.length; i++) {
                var t = rawTurns[i];
                if (!t) continue;
                var txt = (t.text !== undefined && t.text !== null) ? String(t.text) : '';
                if (!txt.trim()) continue;
                var rawRole = String(t.role || 'user').toLowerCase();
                var role = (rawRole === 'model' || rawRole === 'assistant') ? 'model' : 'user';
                var id = makeId(i);
                var entry = {
                    id: id,
                    role: role,
                    text: txt,
                    timestamp: baseTs + (i * 1000),
                    tokenCount: 0,
                    uc: 1,
                    thought: false
                };
                entry[s.chunkTypeKey] = 'text';
                nextEntities.set(id, entry);
                nextIds.push(id);
            }

            var wiped = [];
            for (var vIdx = 0; vIdx < s.virginResetSignals.length; vIdx++) {
                var vr = s.virginResetSignals[vIdx];
                try { vr.sig.set(undefined); wiped.push(vr.key); } catch(_) {}
            }
            ['NOa', 'Io', 'Kz', 'iY'].forEach(function(k) {
                if (isWritableSignal(s.col[k])) {
                    try { s.col[k].set(undefined); if (wiped.indexOf(k) === -1) wiped.push(k); } catch(_) {}
                }
            });

            if (typeof opts.sysPrompt === 'string' && isWritableSignal(s.col.systemInstructions)) {
                try { s.col.systemInstructions.set(opts.sysPrompt); } catch(_) {}
            }

            if (isWritableSignal(s.bg.wf)) try { s.bg.wf.set([]); } catch(_) {}
            if (isWritableSignal(s.bg.chatHistory)) try { s.bg.chatHistory.set([]); } catch(_) {}
            if (isWritableSignal(s.bg.error)) try { s.bg.error.set(undefined); } catch(_) {}
            if (isWritableSignal(s.bg.V)) try { s.bg.V.set(-1); } catch(_) {}

            s.entitiesSig.set(nextEntities);
            s.zdSig.set(nextIds);
            if (isWritableSignal(s.bg.F)) try { s.bg.F.set(Date.now()); } catch(_) {}

            if (opts.resetWire !== false && window.__omniWire && window.__omniWire.resetAll) {
                try { window.__omniWire.resetAll(); } catch(_) {}
            }

            return {
                ok: true,
                injectedTurns: nextIds.length,
                chunkTypeKey: s.chunkTypeKey,
                resetKeys: wiped,
                isTemporaryChat: isTemporaryChatNow()
            };
        },

        exportThread: function(opts) {
            opts = opts || {};
            var includeThoughts = !!opts.includeThoughts;
            try {
                var res = locateStore(false);
                if (!res.store) {
                    res = locateStore(true);
                }
                if (!res.store) {
                    var rawTurns = Array.from(document.querySelectorAll('ms-chat-turn, .chat-turn-container'));
                    rawTurns = rawTurns.filter(function(el, idx) {
                        return rawTurns.indexOf(el) === idx && !rawTurns.some(function(o) { return o !== el && o.contains(el); });
                    });
                    var domTurns = [];
                    var domSkipped = 0;
                    var domIncluded = 0;
                    function readNodeText(node) {
                        if (!node) return '';
                        var box = document.createElement('div');
                        box.style.position = 'fixed';
                        box.style.left = '-99999px';
                        box.style.top = '-99999px';
                        box.style.opacity = '0';
                        box.style.pointerEvents = 'none';
                        var cl = node.cloneNode(true);
                        cl.style.display = 'block';
                        cl.querySelectorAll('ms-thought-chunk, .author-label, .header, .timestamp, .info-container, .turn-information, loading-indicator, .turn-footer, button, .actions-container, ms-run-button, [data-omni-voice-btn]').forEach(function(x) { x.remove(); });
                        cl.querySelectorAll('ms-text-chunk, ms-cmark-node, ms-code-block').forEach(function(x) { x.style.display = 'block'; });
                        box.appendChild(cl);
                        document.body.appendChild(box);
                        var out = (box.innerText || box.textContent || '').trim();
                        document.body.removeChild(box);
                        return out;
                    }
                    for (var di = 0; di < rawTurns.length; di++) {
                        var tNode = rawTurns[di];
                        var roleAttr = (tNode.getAttribute('data-turn-role') || '').toLowerCase();
                        var isUser = tNode.classList.contains('user') || roleAttr === 'user' || !!tNode.querySelector('.chat-turn-container.user, [data-turn-role="User" i]');
                        var isModel = !isUser && (tNode.classList.contains('model') || roleAttr === 'model' || !!tNode.querySelector('.chat-turn-container.model, [data-turn-role="Model" i]'));
                        if (!isUser && !isModel) continue;

                        if (isModel) {
                            var thNodes = Array.from(tNode.querySelectorAll('ms-thought-chunk'));
                            for (var ti = 0; ti < thNodes.length; ti++) {
                                var thTxt = (thNodes[ti].innerText || thNodes[ti].textContent || '').trim();
                                if (!thTxt) continue;
                                if (!includeThoughts) {
                                    domSkipped++;
                                } else {
                                    domIncluded++;
                                    domTurns.push({ role: 'model', text: thTxt, thought: true });
                                }
                            }
                        }

                        var bodyContainer = tNode.querySelector('.chat-turn-content, ms-chat-turn-content, .turn-content') || tNode;
                        var bodyTxt = readNodeText(bodyContainer);
                        if (bodyTxt) {
                            domTurns.push({ role: isUser ? 'user' : 'model', text: bodyTxt });
                        }
                    }
                    if (domTurns.length > 0) {
                        var domModelEl = document.querySelector('ms-model-setting mat-select, mat-select[aria-label*="Model"], ms-model-switcher button');
                        var domModel = domModelEl ? (domModelEl.textContent || '').trim() : '';
                        var domSysEl = document.querySelector('button.system-instructions-card .subtitle, button[data-test-system-instructions-card] .subtitle');
                        var domSys = domSysEl ? (domSysEl.textContent || '').trim() : '';
                        return {
                            ok: true,
                            model: domModel,
                            sysPrompt: domSys,
                            temporaryChat: isTemporaryChatNow(),
                            turnCount: domTurns.length,
                            skippedThoughts: domSkipped,
                            includedThoughts: domIncluded,
                            turns: domTurns,
                            source: 'dom_fallback'
                        };
                    }
                    return { ok: false, error: 'Could not locate AI Studio store', diag: res.diag };
                }
                var s = res.store;
                var entMap = s.entitiesSig();
                var ids = s.zdSig() || [];
                var outTurns = [];
                var skippedThoughts = 0;
                var includedThoughts = 0;
                for (var i = 0; i < ids.length; i++) {
                    var c = entMap.get(ids[i]);
                    if (!c || c.id === 'text-input-chunk-id') continue;
                    var isThought = !!c.thought;
                    if (isThought && !includeThoughts) {
                        skippedThoughts++;
                        continue;
                    }
                    var txt = (c.text !== undefined && c.text !== null) ? String(c.text) : '';
                    if (!txt && Array.isArray(c.parts)) {
                        txt = c.parts.map(function(p) { return (p && p.text) ? String(p.text) : ''; }).join('');
                    }
                    if (!txt.trim()) continue;
                    var entry = {
                        role: c.role === 'model' ? 'model' : 'user',
                        text: txt
                    };
                    if (isThought) {
                        entry.thought = true;
                        includedThoughts++;
                    }
                    outTurns.push(entry);
                }
                var sysPrompt = '';
                try { if (typeof s.col.systemInstructions === 'function') sysPrompt = String(s.col.systemInstructions() || ''); } catch(_) {}
                var model = '';
                try { if (s.col.Ga && typeof s.col.Ga.model === 'function') model = String(s.col.Ga.model() || ''); } catch(_) {}
                return {
                    ok: true,
                    model: model,
                    sysPrompt: sysPrompt,
                    temporaryChat: isTemporaryChatNow(),
                    turnCount: outTurns.length,
                    skippedThoughts: skippedThoughts,
                    includedThoughts: includedThoughts,
                    turns: outTurns
                };
            } catch(exportErr) {
                return {
                    ok: false,
                    error: 'Export exception: ' + (exportErr && exportErr.message ? exportErr.message : String(exportErr)),
                    diag: {
                        fail: 'EXPORT_EXCEPTION',
                        err: String(exportErr && exportErr.stack ? exportErr.stack : exportErr).slice(0, 500),
                        url: String(location.href || '').slice(0, 90),
                        lViewStats: window.__omniLViewStats || null
                    }
                };
            }
        },

        setSystemPrompt: function(sysPrompt) {
            try {
                var res = locateStore();
                if (!res.store) {
                    return { ok: false, error: 'Could not locate AI Studio store', diag: res.diag };
                }
                var s = res.store;
                var txt = String(sysPrompt || '');
                if (isWritableSignal(s.col.systemInstructions)) {
                    s.col.systemInstructions.set(txt);
                    return { ok: true, len: txt.length };
                }
                return { ok: false, error: 'systemInstructions signal unavailable' };
            } catch(e) {
                return { ok: false, error: e && e.message ? e.message : String(e) };
            }
        },
        prefillPrompt: function(text) {
            try {
                var val = String(text || '');
                var all = Array.from(document.querySelectorAll('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea'));
                var el = all.length > 0 ? all[all.length - 1] : null;
                if (!el) return false;
                el.focus();
                var desc = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value');
                if (desc && desc.set) desc.set.call(el, val);
                else el.value = val;
                el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                try {
                    el.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, inputType: 'insertText', data: val }));
                } catch(_) {}
                el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                el.scrollTop = el.scrollHeight;
                return true;
            } catch(_) {
                return false;
            }
        }
    };
})();
""".trimIndent()
val AI_STUDIO_READ_ALOUD_SCRIPT = """
(function() {
    if (window.__omniVoiceInstalled) {
        if (window.__omniVoiceSyncButtons) window.__omniVoiceSyncButtons();
        return;
    }
    window.__omniVoiceInstalled = true;
    window.__omniVoiceState = window.__omniVoiceState || 'IDLE';
    window.__omniVoiceActiveTurnId = window.__omniVoiceActiveTurnId || null;
    window.__omniVoiceTurnSeq = window.__omniVoiceTurnSeq || 1;
    window.__omniLastAutoReadWireId = (window.__omniWire && window.__omniWire.getLatest && window.__omniWire.getLatest()) ? window.__omniWire.getLatest().id : 0;

    function getModelTurns() {
        const raw = Array.from(document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model, [data-turn-role="Model"]'));
        return raw.filter((el, idx) => raw.indexOf(el) === idx && !raw.some(other => other !== el && other.contains(el)));
    }

    function hasRealAnswer(turnEl) {
        if (!turnEl) return false;
        return Array.from(turnEl.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
            .some(el => !el.closest('ms-thought-chunk'));
    }

    function checkUiGenerating() {
        const runBtn = document.querySelector('ms-run-button button, button.ctrl-enter-submits, button[aria-label*="Stop"], button.stoppable');
        if (runBtn) {
            const aria = (runBtn.getAttribute('aria-label') || '').toLowerCase();
            const label = (runBtn.querySelector('.run-button-label')?.textContent || '').toLowerCase();
            if (runBtn.classList.contains('stoppable') ||
                runBtn.querySelector('.stoppable-spinner, .stoppable-stop, svg[class*="stoppable"]') ||
                aria.includes('stop') || label.includes('stop')) {
                return true;
            }
        }
        if (document.querySelector('.run-button.stoppable, ms-run-button .stoppable-spinner, ms-run-button .stoppable-stop, button.stoppable')) return true;
        if (document.querySelector('.thinking-progress-icon.in-progress, ms-thought-chunk .in-progress')) return true;
        if (document.querySelector('ms-chat-turn loading-indicator, ms-chat-turn .loading-indicator, ms-chat-turn mat-spinner, ms-chat-turn mat-progress-bar')) return true;
        return false;
    }

    function cleanSpeechString(raw) {
        if (!raw) return '';
        let txt = String(raw);
        txt = txt.replace(new RegExp('<' + '(?:cxp|omni_cxp|patch)\\b[\\s\\S]*?<' + '\\/(?:cxp|omni_cxp|patch)>', 'gi'), ' [patch omitted] ');
        txt = txt.replace(new RegExp('<' + '(?:pull_files|execute_python|omni_action)\\b[\\s\\S]*?(?:\\/>|<' + '\\/(?:pull_files|execute_python|omni_action)>)', 'gi'), ' ');
        txt = txt.replace(/```[\s\S]*?```/g, ' [code block skipped] ');
        txt = txt.replace(/`([^`]{36,})`/g, ' [code snippet] ');
        txt = txt.replace(/`/g, '');
        txt = txt.replace(/https?:\/\/([^\/\s)]+)[^\s)]*/gi, '$1');
        txt = txt.replace(/^[|\s:-]+$/gm, ' ');
        txt = txt.replace(/^#{1,6}\s*/gm, '');
        txt = txt.replace(/[*_~]{1,3}/g, '');
        txt = txt.replace(/\s+/g, ' ').trim();
        return txt;
    }

    function extractBubbleForSpeech(turnEl) {
        if (!turnEl || !hasRealAnswer(turnEl)) return '';
        try {
            const contentContainer = turnEl.querySelector('.chat-turn-content, ms-chat-turn-content, .turn-content') || turnEl;
            const clone = contentContainer.cloneNode(true);

            clone.querySelectorAll('ms-thought-chunk, .author-label, .header, .timestamp, .info-container, .turn-information, loading-indicator, .turn-footer, button, .actions-container, ms-run-button, [data-omni-voice-btn]').forEach(el => el.remove());

            clone.querySelectorAll('ms-code-block, pre').forEach(codeEl => {
                const placeholder = document.createElement('span');
                placeholder.textContent = ' [code block skipped] ';
                codeEl.replaceWith(placeholder);
            });
            clone.querySelectorAll('code').forEach(inlineCode => {
                const len = (inlineCode.textContent || '').trim().length;
                if (len > 36) {
                    inlineCode.textContent = ' [code snippet] ';
                }
            });

            const tempDiv = document.createElement('div');
            tempDiv.style.position = 'fixed';
            tempDiv.style.left = '-99999px';
            tempDiv.style.top = '-99999px';
            tempDiv.style.opacity = '0';
            tempDiv.style.pointerEvents = 'none';
            tempDiv.appendChild(clone);
            document.body.appendChild(tempDiv);

            let text = (tempDiv.innerText || tempDiv.textContent || '').trim();
            document.body.removeChild(tempDiv);
            return cleanSpeechString(text);
        } catch(e) {
            return '';
        }
    }

    function ensureTurnId(turnEl) {
        let id = turnEl.getAttribute('data-omni-voice-id');
        if (!id) {
            id = 'turn_' + Date.now() + '_' + (window.__omniVoiceTurnSeq++);
            turnEl.setAttribute('data-omni-voice-id', id);
        }
        return id;
    }

    function setVoiceBtnVisual(btn, pathD, labelText) {
        while (btn.firstChild) btn.removeChild(btn.firstChild);
        const svgNS = 'http://www.w3.org/2000/svg';
        const svg = document.createElementNS(svgNS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('width', '16');
        svg.setAttribute('height', '16');
        svg.setAttribute('fill', 'currentColor');
        svg.style.flexShrink = '0';
        const path = document.createElementNS(svgNS, 'path');
        path.setAttribute('d', pathD);
        svg.appendChild(path);
        const span = document.createElement('span');
        span.textContent = labelText;
        btn.appendChild(svg);
        btn.appendChild(span);
    }

    function styleVoiceButton(btn, turnId) {
        const isThisTurn = (window.__omniVoiceActiveTurnId === turnId) && (window.__omniVoiceState !== 'IDLE');
        const targetState = isThisTurn ? window.__omniVoiceState : 'IDLE';
        if (btn.getAttribute('data-omni-btn-state') === targetState) return;
        btn.setAttribute('data-omni-btn-state', targetState);

        if (targetState === 'SPEAKING') {
            setVoiceBtnVisual(btn, 'M6 6h12v12H6z', 'Stop');
            btn.style.background = 'rgba(248, 81, 73, 0.22)';
            btn.style.borderColor = '#F85149';
            btn.style.color = '#FF7B72';
        } else if (targetState === 'CONNECTING') {
            setVoiceBtnVisual(btn, 'M12 2a10 10 0 1 0 10 10h-2a8 8 0 1 1-8-8V2z', 'Connecting');
            btn.style.background = 'rgba(0, 229, 255, 0.16)';
            btn.style.borderColor = '#00E5FF';
            btn.style.color = '#00E5FF';
        } else {
            setVoiceBtnVisual(btn, 'M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z', 'Read');
            btn.style.background = 'rgba(138, 180, 248, 0.14)';
            btn.style.borderColor = 'rgba(138, 180, 248, 0.45)';
            btn.style.color = '#8AB4F8';
        }
    }

    function injectTurnButtons() {
        if (window.__omniReadAloudEnabled === false) {
            document.querySelectorAll('[data-omni-voice-btn="true"]').forEach(el => el.remove());
            return;
        }
        const turns = getModelTurns();
        for (const turn of turns) {
            if (!hasRealAnswer(turn)) continue;
            const turnId = ensureTurnId(turn);
            const footer = turn.querySelector('.turn-footer, ms-turn-footer');
            let btn = turn.querySelector('[data-omni-voice-btn="true"]');
            if (btn && footer && btn.parentElement !== footer) {
                footer.appendChild(btn);
            }
            if (!btn) {
                const mountTarget = footer || turn;

                btn = document.createElement('button');
                btn.type = 'button';
                btn.setAttribute('data-omni-voice-btn', 'true');
                btn.setAttribute('data-omni-target-turn', turnId);
                btn.style.cssText = 'display:inline-flex;align-items:center;justify-content:center;gap:6px;min-height:38px;min-width:88px;padding:8px 14px;margin:6px 6px;border-radius:18px;border:1.5px solid rgba(138,180,248,0.55);font-size:13px;font-weight:700;cursor:pointer;line-height:1.2;flex-shrink:0;touch-action:manipulation;box-sizing:border-box;z-index:20;';

                btn.addEventListener('click', function(e) {
                    e.preventDefault();
                    e.stopPropagation();
                    const tId = btn.getAttribute('data-omni-target-turn');
                    if (window.__omniVoiceActiveTurnId === tId && window.__omniVoiceState !== 'IDLE') {
                        if (window.OmniVoiceBridge && window.OmniVoiceBridge.stop) {
                            window.OmniVoiceBridge.stop();
                        }
                        return;
                    }
                    const txt = extractBubbleForSpeech(turn);
                    if (!txt) {
                        if (window.OmniVoiceBridge && window.OmniVoiceBridge.log) {
                            window.OmniVoiceBridge.log('GEMINI_VOICE', 'Bubble contained no speakable prose.');
                        }
                        return;
                    }
                    if (window.OmniVoiceBridge && window.OmniVoiceBridge.speak) {
                        window.OmniVoiceBridge.speak(txt, tId, false);
                    }
                });

                mountTarget.appendChild(btn);
            }
            styleVoiceButton(btn, turnId);
        }
    }

    getModelTurns().forEach(t => {
        ensureTurnId(t);
        t.setAttribute('data-omni-voice-auto-read', 'init');
    });

    window.__omniVoiceSyncButtons = injectTurnButtons;

    window.__omniUpdateVoiceUi = function(state, activeTurnId) {
        window.__omniVoiceState = state || 'IDLE';
        window.__omniVoiceActiveTurnId = activeTurnId || null;
        document.querySelectorAll('[data-omni-voice-btn="true"]').forEach(btn => {
            styleVoiceButton(btn, btn.getAttribute('data-omni-target-turn'));
        });
    };

    window.__omniReadLastBubble = function() {
        const turns = getModelTurns().filter(hasRealAnswer);
        let text = '';
        let turnId = 'last_' + Date.now();
        if (turns.length > 0) {
            const lastTurn = turns[turns.length - 1];
            turnId = ensureTurnId(lastTurn);
            text = extractBubbleForSpeech(lastTurn);
        }
        if (!text && window.__omniWire && window.__omniWire.getLatest) {
            const latest = window.__omniWire.getLatest();
            const latestOut = latest ? (latest.stitchedOutput || latest.output) : '';
            if (latestOut) text = cleanSpeechString(latestOut);
        }
        if (text && window.OmniVoiceBridge && window.OmniVoiceBridge.speak) {
            window.OmniVoiceBridge.speak(text, turnId, false);
            return true;
        }
        return false;
    };

    function triggerAutoReadIfEligible(wireOutput) {
        if (window.__omniReadAloudEnabled === false || !window.__omniAutoReadAloud) return;
        const turns = getModelTurns().filter(hasRealAnswer);
        const lastTurn = turns.length > 0 ? turns[turns.length - 1] : null;
        if (lastTurn) {
            if (lastTurn.getAttribute('data-omni-voice-auto-read')) return;
            const turnId = ensureTurnId(lastTurn);
            const domText = extractBubbleForSpeech(lastTurn);
            const wireClean = wireOutput ? cleanSpeechString(wireOutput) : '';
            const finalText = (domText.length >= wireClean.length) ? domText : wireClean;
            if (finalText) {
                lastTurn.setAttribute('data-omni-voice-auto-read', 'true');
                if (window.OmniVoiceBridge && window.OmniVoiceBridge.speak) {
                    window.OmniVoiceBridge.speak(finalText, turnId, true);
                }
            }
        } else if (wireOutput) {
            const wireClean = cleanSpeechString(wireOutput);
            if (wireClean && window.OmniVoiceBridge && window.OmniVoiceBridge.speak) {
                window.OmniVoiceBridge.speak(wireClean, 'wire_' + Date.now(), true);
            }
        }
    }

    window.addEventListener('__omniWireUpdate', function(ev) {
        const rec = ev && ev.detail;
        const wireText = rec ? (rec.stitchedOutput || rec.output || '') : '';
        if (!rec || !rec.done || rec.statusCode !== 0 || !wireText.trim()) return;
        if (rec.id <= window.__omniLastAutoReadWireId) return;
        window.__omniLastAutoReadWireId = rec.id;
        setTimeout(function() {
            injectTurnButtons();
            triggerAutoReadIfEligible(wireText);
        }, 400);
    });

    if (window.__omniVoicePollInterval) clearInterval(window.__omniVoicePollInterval);
    let wasGenerating = false;
    window.__omniVoicePollInterval = setInterval(function() {
        const isGen = checkUiGenerating();
        if (isGen) {
            wasGenerating = true;
            return;
        }
        injectTurnButtons();
        if (wasGenerating) {
            wasGenerating = false;
            setTimeout(function() {
                injectTurnButtons();
                triggerAutoReadIfEligible('');
            }, 500);
        }
    }, 1200);

    injectTurnButtons();
})();
""".trimIndent()
fun buildAiStudioJumpNavScript(direction: String, teleport: Boolean): String {
    val dir = if (direction == "up") "up" else "down"
    val isTeleport = if (teleport) "true" else "false"
    return """
(function() {
    try {
        const dir = "$dir";
        const isTeleport = $isTeleport;
        const jumpToken = (window.__omniJumpToken = (window.__omniJumpToken || 0) + 1);

        if (!document.getElementById('omni-jump-highlight-css')) {
            const st = document.createElement('style');
            st.id = 'omni-jump-highlight-css';
            st.textContent = [
                '@keyframes omniJumpPulse {',
                '  0% { box-shadow: 0 0 0 2.5px #00E5FF, 0 0 22px rgba(0, 229, 255, 0.72); background-color: rgba(0, 229, 255, 0.16); }',
                '  65% { box-shadow: 0 0 0 2px #00E5FF, 0 0 14px rgba(0, 229, 255, 0.35); background-color: rgba(0, 229, 255, 0.08); }',
                '  100% { box-shadow: 0 0 0 0px transparent, 0 0 0px transparent; background-color: transparent; }',
                '}',
                '.omni-jump-highlight { animation: omniJumpPulse 1.25s ease-out forwards !important; border-radius: 14px !important; }'
            ].join('\n');
            (document.head || document.documentElement).appendChild(st);
        }

        function highlightBubble(el) {
            if (!el) return;
            const target = el.closest('ms-chat-turn') || el;
            target.classList.remove('omni-jump-highlight');
            void target.offsetWidth;
            target.classList.add('omni-jump-highlight');
            setTimeout(function() {
                target.classList.remove('omni-jump-highlight');
            }, 1300);
        }

        function getUserBubbles() {
            const raw = Array.from(document.querySelectorAll(
                '.chat-turn-container.user, ms-chat-turn .chat-turn-container.user, [data-turn-role="User"], [data-turn-role="user" i]'
            ));
            let deduped = raw.filter(function(el, idx) {
                return raw.indexOf(el) === idx && !raw.some(function(other) {
                    return other !== el && other.contains(el);
                });
            });
            if (deduped.length === 0) {
                deduped = Array.from(document.querySelectorAll('ms-chat-turn')).filter(function(t) {
                    return t.querySelector('.user, [data-turn-role="User" i]') ||
                           (t.getAttribute('data-turn-role') || '').toLowerCase() === 'user';
                });
            }
            return deduped.filter(function(el) {
                const r = el.getBoundingClientRect();
                return r.height > 0 && r.width > 0;
            });
        }

        function findScroller(bubbles) {
            let cur = bubbles.length > 0 ? bubbles[0].parentElement : null;
            while (cur && cur !== document.body && cur !== document.documentElement) {
                const style = window.getComputedStyle(cur);
                const ov = (style.overflowY || '').toLowerCase();
                if ((ov === 'auto' || ov === 'scroll' || ov === 'overlay') && cur.scrollHeight > cur.clientHeight + 20) {
                    return cur;
                }
                cur = cur.parentElement;
            }
            const known = Array.from(document.querySelectorAll('ms-autoscroll-container, .chat-view-container, .chat-history, ms-chat-session'));
            for (const el of known) {
                if (el.scrollHeight > el.clientHeight + 20) return el;
            }
            return document.scrollingElement || document.documentElement;
        }

        const bubbles = getUserBubbles();
        const scroller = findScroller(bubbles);
        if (!scroller) return;

        function isDocScrollerEl(s) {
            return s === document.documentElement || s === document.body || s === document.scrollingElement;
        }

        function getScrollerMetrics() {
            const isDoc = isDocScrollerEl(scroller);
            const top = isDoc ? 0 : scroller.getBoundingClientRect().top;
            const height = isDoc ? window.innerHeight : scroller.clientHeight;
            return { top: top, height: Math.max(200, height || window.innerHeight) };
        }

        function getDesiredOffsetInScroller(el, scrollerHeight) {
            const h = el.getBoundingClientRect().height || 80;
            if (h < scrollerHeight * 0.56) {
                return Math.max(64, Math.round((scrollerHeight - h) / 2));
            }
            return Math.max(64, Math.round(scrollerHeight * 0.16));
        }

        function scrollBubbleToCenterAndSettle(targetEl) {
            if (!targetEl || !targetEl.isConnected) return;
            const m0 = getScrollerMetrics();
            const desired0 = getDesiredOffsetInScroller(targetEl, m0.height);
            const curTopInView0 = targetEl.getBoundingClientRect().top - m0.top;
            const delta0 = curTopInView0 - desired0;
            const useInstant0 = Math.abs(delta0) > m0.height * 1.4;

            scroller.scrollTo({
                top: Math.max(0, scroller.scrollTop + delta0),
                behavior: useInstant0 ? 'auto' : 'smooth'
            });

            if (!useInstant0) {
                highlightBubble(targetEl);
            }

            [130, 320, 620].forEach(function(waitMs, idx) {
                setTimeout(function() {
                    if (window.__omniJumpToken !== jumpToken || !targetEl.isConnected) return;
                    const m = getScrollerMetrics();
                    const desired = getDesiredOffsetInScroller(targetEl, m.height);
                    const curTopInView = targetEl.getBoundingClientRect().top - m.top;
                    const rem = curTopInView - desired;
                    if (Math.abs(rem) > 26) {
                        scroller.scrollTo({
                            top: Math.max(0, scroller.scrollTop + rem),
                            behavior: Math.abs(rem) > m.height * 0.9 ? 'auto' : 'smooth'
                        });
                    }
                    if (idx === 0 || Math.abs(rem) > 120) {
                        highlightBubble(targetEl);
                    }
                }, waitMs);
            });
        }

        if (isTeleport) {
            if (dir === 'up') {
                scroller.scrollTo({ top: 0, behavior: 'auto' });
                setTimeout(function() {
                    if (window.__omniJumpToken !== jumpToken) return;
                    const fresh = getUserBubbles();
                    if (fresh.length > 0) highlightBubble(fresh[0]);
                }, 120);
            } else {
                scroller.scrollTo({ top: scroller.scrollHeight, behavior: 'auto' });
                setTimeout(function() {
                    if (window.__omniJumpToken !== jumpToken) return;
                    const fresh = getUserBubbles();
                    if (fresh.length > 0) highlightBubble(fresh[fresh.length - 1]);
                }, 120);
            }
            return;
        }

        const metrics = getScrollerMetrics();
        const tolerance = 28;
        const candidates = bubbles.map(function(el) {
            return {
                el: el,
                topInView: el.getBoundingClientRect().top - metrics.top,
                desired: getDesiredOffsetInScroller(el, metrics.height)
            };
        });

        if (dir === 'up') {
            let target = null;
            for (let i = candidates.length - 1; i >= 0; i--) {
                if (candidates[i].topInView < (candidates[i].desired - tolerance)) {
                    target = candidates[i];
                    break;
                }
            }
            if (target) {
                scrollBubbleToCenterAndSettle(target.el);
            } else if (scroller.scrollTop > 10) {
                scroller.scrollTo({
                    top: Math.max(0, scroller.scrollTop - Math.round(metrics.height * 0.85)),
                    behavior: 'auto'
                });
                setTimeout(function() {
                    if (window.__omniJumpToken !== jumpToken) return;
                    const fresh = getUserBubbles();
                    const m = getScrollerMetrics();
                    let nextTarget = null;
                    for (let i = fresh.length - 1; i >= 0; i--) {
                        const tv = fresh[i].getBoundingClientRect().top - m.top;
                        const des = getDesiredOffsetInScroller(fresh[i], m.height);
                        if (tv < des - tolerance) {
                            nextTarget = fresh[i];
                            break;
                        }
                    }
                    if (nextTarget) scrollBubbleToCenterAndSettle(nextTarget);
                }, 150);
            } else if (candidates.length > 0) {
                scrollBubbleToCenterAndSettle(candidates[0].el);
            }
        } else {
            let target = null;
            for (let i = 0; i < candidates.length; i++) {
                if (candidates[i].topInView > (candidates[i].desired + tolerance)) {
                    target = candidates[i];
                    break;
                }
            }
            if (target) {
                scrollBubbleToCenterAndSettle(target.el);
            } else if (scroller.scrollTop + metrics.height < scroller.scrollHeight - 24) {
                scroller.scrollTo({ top: scroller.scrollHeight, behavior: 'smooth' });
                if (candidates.length > 0) highlightBubble(candidates[candidates.length - 1].el);
            } else if (candidates.length > 0) {
                scrollBubbleToCenterAndSettle(candidates[candidates.length - 1].el);
            }
        }
    } catch(_) {}
})();
    """.trimIndent()
}

val DOM_SNAPSHOT_SCRIPT = """
(function() {
    try {
        var clone = document.documentElement.cloneNode(true);
        var head = clone.querySelector('head');
        if (head) {
            var existingBase = head.querySelector('base');
            if (!existingBase) {
                var base = document.createElement('base');
                base.href = window.location.href;
                head.insertBefore(base, head.firstChild);
            }
        }
        return '<!DOCTYPE html>\n' + clone.outerHTML;
    } catch(e) {
        return document.documentElement.outerHTML;
    }
})();
""".trimIndent()

val ERUDA_DEVTOOLS_SCRIPT = """
(function() {
    if (window.eruda) {
        if (window.eruda._isInit) {
            var devtools = eruda.get();
            if (devtools && devtools._isShow) {
                eruda.hide();
            } else {
                eruda.show();
            }
        } else {
            eruda.init();
            eruda.show();
        }
        return;
    }
    var script = document.createElement('script');
    script.src = 'https://cdn.jsdelivr.net/npm/eruda';
    script.onload = function() {
        eruda.init({
            tool: ['console', 'elements', 'network', 'resource', 'info', 'snippets', 'storage'],
            defaults: {
                displaySize: 65,
                transparency: 0.95,
                theme: 'Dark'
            }
        });
        eruda.show();
    };
    document.body.appendChild(script);
})();
""".trimIndent()

fun buildErudaInjectionScript(erudaSource: String): String {
    val prefix = """
        (function() {
            try {
                if (window.eruda) {
                    if (window.eruda._isInit) {
                        var devtools = eruda.get();
                        if (devtools && devtools._isShow) {
                            eruda.hide();
                        } else {
                            eruda.show();
                        }
                    } else {
                        eruda.init();
                        eruda.show();
                    }
                    return;
                }
    """.trimIndent() + "\n"

    val suffix = "\n" + """
                if (window.eruda) {
                    eruda.init({
                        tool: ['console', 'elements', 'network', 'resource', 'info', 'snippets', 'storage'],
                        defaults: {
                            displaySize: 65,
                            transparency: 0.95,
                            theme: 'Dark'
                        }
                    });
                    eruda.show();

                    var armor = document.getElementById('omni-eruda-armor');
                    if (!armor) {
                        armor = document.createElement('style');
                        armor.id = 'omni-eruda-armor';
                        armor.textContent = '#eruda, .eruda-container, .eruda-entry-btn { z-index: 2147483647 !important; pointer-events: auto !important; opacity: 1 !important; display: block !important; }';
                        (document.head || document.documentElement).appendChild(armor);
                    }
                }
            } catch(e) {
                console.error('Eruda injection failure: ' + e.message);
            }
        })();
    """.trimIndent()

    return prefix + erudaSource + suffix
}

val CAPTCHA_DETECTOR_SCRIPT = """
(function() {
    const el = document.querySelector('[data-sitekey]');
    if (el) return el.getAttribute('data-sitekey');
    const iframe = document.querySelector('iframe[src*="recaptcha"], iframe[src*="turnstile"]');
    if (iframe) {
        const m = iframe.src.match(/k=([^&]+)/) || iframe.src.match(/sitekey=([^&]+)/);
        if (m) return m[1];
    }
    return '';
})();
""".trimIndent()

fun buildCaptchaInjectionScript(token: String): String {
    return """
        javascript:(function() {
            const token = '$token';
            const textareas = document.querySelectorAll('textarea[name="g-recaptcha-response"], #g-recaptcha-response');
            textareas.forEach(t => { t.value = token; t.innerHTML = token; });
            try {
                if (window.___grecaptcha_cfg && window.___grecaptcha_cfg.clients) {
                    Object.values(window.___grecaptcha_cfg.clients).forEach(client => {
                        for (const key in client) {
                            if (client[key] && typeof client[key].callback === 'function') {
                                client[key].callback(token);
                            }
                        }
                    });
                }
            } catch(e) {}
        })();
    """.trimIndent()
}

fun buildBlobExtractionScript(url: String, safeName: String, safeMime: String): String {
    return """
        (function() {
            const blobUrl = '$url';
            const targetName = '$safeName';
            const targetMime = '$safeMime';

            if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                window.OmniBlobDownloader.log('BLOB_EXTRACT', 'Initiating CSP-safe extraction for: ' + blobUrl);
            }

            // 1. Primary Strategy: In-Memory Blob Vault (Zero network, 100% CSP-Immune)
            if (window.__omniBlobMap && window.__omniBlobMap.has(blobUrl)) {
                if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                    window.OmniBlobDownloader.log('BLOB_VAULT', 'Found Blob in RAM (' + window.__omniBlobMap.get(blobUrl).size + ' bytes). Reading via FileReader...');
                }
                const blobObj = window.__omniBlobMap.get(blobUrl);
                const reader = new FileReader();
                reader.onloadend = function() {
                    if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
                        window.OmniBlobDownloader.processBlob(reader.result, targetMime || blobObj.type || 'application/octet-stream', targetName);
                    }
                };
                reader.onerror = function(e) {
                    if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
                        window.OmniBlobDownloader.processBlob('ERROR', '', 'FileReader error: ' + (e ? e.toString() : 'unknown'));
                    }
                };
                reader.readAsDataURL(blobObj);
                return;
            }

            // 2. Secondary Strategy: CSP-Safe Hidden IFrame Extraction (Bypasses connect-src entirely)
            if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                window.OmniBlobDownloader.log('BLOB_FALLBACK', 'Blob not in RAM map. Launching CSP-immune iframe extractor...');
            }

            try {
                const iframe = document.createElement('iframe');
                iframe.style.display = 'none';
                iframe.style.width = '0px';
                iframe.style.height = '0px';
                iframe.src = blobUrl;

                let resolved = false;

                iframe.onload = function() {
                    if (resolved) return;
                    resolved = true;
                    try {
                        const iDoc = iframe.contentDocument || iframe.contentWindow.document;
                        if (iDoc) {
                            const text = iDoc.body ? (iDoc.body.innerText || iDoc.body.textContent || '') : '';
                            if (text && text.length > 0) {
                                const base64Text = btoa(unescape(encodeURIComponent(text)));
                                const dataUrl = 'data:' + (targetMime || 'text/plain') + ';base64,' + base64Text;
                                if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
                                    window.OmniBlobDownloader.processBlob(dataUrl, targetMime || 'text/plain', targetName);
                                }
                                setTimeout(function() { try { document.body.removeChild(iframe); } catch(_) {} }, 1000);
                                return;
                            }
                        }
                    } catch(e) {
                        if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                            window.OmniBlobDownloader.log('IFRAME_WARN', 'Iframe DOM read exception: ' + e.toString());
                        }
                    }
                };

                iframe.onerror = function(err) {
                    if (window.OmniBlobDownloader && window.OmniBlobDownloader.log) {
                        window.OmniBlobDownloader.log('IFRAME_ERR', 'Iframe failed to load blob URL: ' + (err ? err.toString() : 'unknown'));
                    }
                };

                document.body.appendChild(iframe);

                setTimeout(function() {
                    if (!resolved) {
                        resolved = true;
                        if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
                            window.OmniBlobDownloader.processBlob('ERROR', '', 'Extraction timed out (Blob created before vault hook)');
                        }
                        try { document.body.removeChild(iframe); } catch(_) {}
                    }
                }, 6000);

            } catch (err) {
                if (window.OmniBlobDownloader && window.OmniBlobDownloader.processBlob) {
                    window.OmniBlobDownloader.processBlob('ERROR', '', 'Extractor exception: ' + err.toString());
                }
            }
        })();
    """.trimIndent()
}

fun buildAiStudioAutomationScript(
    prompt: String,
    sysTitle: String,
    sysPrompt: String,
    thinkingLevel: String,
    model: String,
    fallbackEnabled: Boolean = true,
    temporaryChat: Boolean = false,
    attachmentsJson: String = "[]",
    stepsJson: String = "[]"
): String {
    return """
        (async function() {
            if (window.__omniAutomating) {
                return;
            }
            window.__omniAutomating = true;

            const STEPS_DATA = $stepsJson;
            const FALLBACK_PROMPT = $prompt;
            const SYS_TITLE = $sysTitle;
            const SYS_PROMPT = $sysPrompt;
            const THINKING_LEVEL = $thinkingLevel;
            const TARGET_MODEL = $model;
            const FALLBACK_ENABLED = $fallbackEnabled;
            const TEMPORARY_CHAT = $temporaryChat;
            const ATTACHMENTS = $attachmentsJson;

            const STEPS = (STEPS_DATA && Array.isArray(STEPS_DATA) && STEPS_DATA.length > 0)
                ? STEPS_DATA
                : [{ prompt: FALLBACK_PROMPT, repeatCount: 1, isInfinite: false, attachments: [] }];

            const delay = (ms) => new Promise(r => setTimeout(r, ms));
            const randomDelay = (min, max) => delay(Math.floor(Math.random() * (max - min + 1) + min));

            // Comprehensive English Interstitial & Dialog Dismissal Dictionary
            const DISMISS_DICTIONARY = [
                'got it', 'dismiss', 'i understand', 'accept', 'agree', 'i agree',
                'close', 'not now', 'no thanks', 'maybe later', 'continue', 'get started',
                'try it', 'try now', 'acknowledge', 'confirm', 'ok', 'done', 'skip',
                'remind me later', 'never', 'dismiss all', 'accept all', 'stay here',
                'keep using web', 'close dialog', 'understand'
            ];

            async function dismissInterstitials() {
                try {
                    const dialogContainers = document.querySelectorAll(
                        'mat-dialog-container, .mat-mdc-dialog-container, [role="dialog"], [aria-modal="true"], ms-announcement-modal, ms-onboarding-dialog, ms-welcome-dialog, ms-terms-dialog, .modal, .popup'
                    );

                    for (const dialog of dialogContainers) {
                        if (!isElementVisible(dialog)) continue;
                        if (dialog.querySelector('ms-system-instructions') && window.__omniConfiguringSysPrompt) {
                            continue;
                        }

                        const buttons = Array.from(dialog.querySelectorAll('button, [role="button"], a.btn'));
                        let dismissed = false;

                        for (const btn of buttons) {
                            if (!isElementVisible(btn)) continue;
                            const txt = (btn.textContent || '').trim().toLowerCase();
                            const aria = (btn.getAttribute('aria-label') || '').trim().toLowerCase();
                            const testId = (btn.getAttribute('data-testid') || btn.getAttribute('data-test') || '').toLowerCase();

                            if (DISMISS_DICTIONARY.some(d => txt === d || txt.startsWith(d + ' ') || aria.includes(d) || testId.includes(d)) ||
                                aria.includes('close') || aria.includes('dismiss')) {
                                hostLog('INTERSTITIAL', 'Dismissing popup/modal with button: "' + (txt || aria) + '"');
                                btn.click();
                                dismissed = true;
                                await delay(400);
                                break;
                            }
                        }

                        if (!dismissed) {
                            const closeIconBtn = dialog.querySelector('button[aria-label*="close"], button[aria-label*="Close"], button[data-test-close-button], .close-button, .close-btn, mat-icon[fonticon="close"]');
                            if (closeIconBtn && isElementVisible(closeIconBtn)) {
                                hostLog('INTERSTITIAL', 'Dismissing popup/modal via close icon button');
                                closeIconBtn.click();
                                await delay(400);
                            }
                        }
                    }

                    const banners = document.querySelectorAll('ms-banner, ms-global-banner, .announcement-banner');
                    for (const banner of banners) {
                        if (!isElementVisible(banner)) continue;
                        const bannerDismiss = banner.querySelector('button[aria-label*="dismiss"], button[aria-label*="close"], button.dismiss-button, button.close');
                        if (bannerDismiss && isElementVisible(bannerDismiss)) {
                            hostLog('INTERSTITIAL', 'Dismissing announcement banner');
                            bannerDismiss.click();
                            await delay(200);
                        }
                    }
                } catch(e) {
                    hostLog('INTERSTITIAL_ERR', 'Error during interstitial check: ' + e.message);
                }
            }

            const uploadedAttachmentKeys = new Set();
            async function injectAttachments(attachmentsList, label) {
                if (!attachmentsList || !Array.isArray(attachmentsList) || attachmentsList.length === 0) return;
                const uniqueList = attachmentsList.filter(att => {
                    const key = (att.name || 'file') + '_' + (att.size || (att.data ? att.data.length : 0));
                    if (uploadedAttachmentKeys.has(key)) return false;
                    uploadedAttachmentKeys.add(key);
                    return true;
                });
                if (uniqueList.length === 0) {
                    hostLog('ATTACHMENTS', 'Skipping already uploaded attachments for ' + label);
                    return;
                }
                const fileWord = uniqueList.length === 1 ? 'image' : 'images';
                const uploadPrefix = label && !label.includes('Global') ? (label + ' ') : '';
                updateStatus(uploadPrefix + 'Uploading ' + uniqueList.length + ' ' + fileWord + '.');
                hostLog('ATTACHMENTS', 'Injecting ' + uniqueList.length + ' file(s) into file input for ' + label);

                const fileInput = document.querySelector('input[data-test-upload-file-input], input[type="file"].file-input, input[type="file"]');
                if (fileInput) {
                    const dt = new DataTransfer();
                    for (const att of uniqueList) {
                        try {
                            const b64Clean = att.data.includes(',') ? att.data.split(',')[1] : att.data;
                            const byteChars = atob(b64Clean);
                            // Allocate contiguous typed array directly (avoids 8x V8 heap pointer bloat)
                            const byteArray = new Uint8Array(byteChars.length);
                            for (let i = 0; i < byteChars.length; i++) {
                                byteArray[i] = byteChars.charCodeAt(i);
                            }
                            const blob = new Blob([byteArray], { type: att.mime || 'application/octet-stream' });
                            const file = new File([blob], att.name || 'file', { type: att.mime || 'application/octet-stream' });
                            dt.items.add(file);
                            hostLog('ATTACHMENTS', 'Prepared File: ' + file.name + ' (' + file.size + ' bytes)');
                        } catch (e) {
                            hostLog('ATTACHMENTS_ERR', 'Failed preparing ' + att.name + ': ' + e.message);
                        }
                    }

                    if (dt.files.length > 0) {
                        fileInput.files = dt.files;
                        fileInput.dispatchEvent(new Event('change', { bubbles: true }));
                        await randomDelay(1200, 1800);

                        updateStatus('Processing attached images.');
                        let uploadWait = 0;
                        // Dynamically scale upload window: up to 100s for 5 files on poor networks
                        const maxUploadTicks = Math.max(80, uniqueList.length * 40);
                        while (uploadWait < maxUploadTicks) {
                            const activeUploadIndicator = document.querySelector('mat-progress-bar, mat-spinner, ms-prompt-box .loading-indicator, .media-upload-progress, ms-prompt-box .loading');
                            if (!activeUploadIndicator) break;
                            await delay(500);
                            uploadWait++;
                            if (uploadWait % 16 === 0) { // Heartbeat every 8s
                                updateStatus('Still uploading images...');
                            }
                        }
                        await randomDelay(800, 1200);
                        hostLog('ATTACHMENTS', 'Media attachments processed for ' + label);
                    }
                }
            }

            function hostLog(tag, msg) {
                try {
                    if (window.OmniAutomator && window.OmniAutomator.onLog) {
                        window.OmniAutomator.onLog(tag, String(msg));
                    }
                } catch(_) {}
            }

            function updateStatus(msg) {
                hostLog('STATUS', msg);
                try {
                    if (window.OmniAutomator && window.OmniAutomator.onStatus) {
                        window.OmniAutomator.onStatus(String(msg));
                    }
                } catch(_) {}
            }

            function isElementVisible(el) {
                if (!el) return false;
                const rect = el.getBoundingClientRect();
                return rect.width > 0 && rect.height > 0 && window.getComputedStyle(el).visibility !== 'hidden' && window.getComputedStyle(el).display !== 'none';
            }

            function checkUiGenerating(latest) {
                const runBtn = document.querySelector('ms-run-button button, button.ctrl-enter-submits');
                if (runBtn) {
                    if (runBtn.classList.contains('stoppable') ||
                        runBtn.querySelector('.stoppable-spinner, .stoppable-stop, svg[class*="stoppable"]') ||
                        (runBtn.getAttribute('aria-label') || '').toLowerCase().includes('stop') ||
                        (runBtn.querySelector('.run-button-label')?.textContent || '').toLowerCase().includes('stop')) {
                        return true;
                    }
                }
                if (document.querySelector('.run-button.stoppable, ms-run-button .stoppable-spinner, ms-run-button .stoppable-stop, button.stoppable, button[aria-label*="Stop"]')) {
                    return true;
                }
                if (document.querySelector('.thinking-progress-icon.in-progress, ms-thought-chunk .in-progress, [class*="thinking-progress-icon"][class*="in-progress"]')) {
                    return true;
                }
                if (document.querySelector('ms-chat-turn loading-indicator, ms-chat-turn .loading-indicator, ms-chat-turn mat-spinner, ms-chat-turn mat-progress-bar')) {
                    return true;
                }
                return false;
            }

            function isGenerating(latest) {
                return checkUiGenerating(latest);
            }

            function isBracketsBalanced(text) {
                if (!text) return false;
                const trimmed = text.trim();
                if (!trimmed.endsWith('}') && !trimmed.endsWith('```')) return false;
                let braceCount = 0;
                let bracketCount = 0;
                let inString = false;
                let escaped = false;
                for (let i = 0; i < trimmed.length; i++) {
                    const char = trimmed[i];
                    if (escaped) {
                        escaped = false;
                        continue;
                    }
                    if (char === '\\') {
                        escaped = true;
                        continue;
                    }
                    if (char === '"') {
                        inString = !inString;
                        continue;
                    }
                    if (!inString) {
                        if (char === '{') braceCount++;
                        else if (char === '}') braceCount--;
                        else if (char === '[') bracketCount++;
                        else if (char === ']') bracketCount--;
                    }
                }
                return !inString && braceCount === 0 && bracketCount === 0;
            }

            function getScreenText(turnEl) {
                if (!turnEl) {
                    hostLog('SCRAPE_WARN', 'getScreenText called with null turn element.');
                    return '';
                }
                try {
                    // Gatekeeper: Only scrape if this turn contains actual answer nodes outside of thoughts
                    const answerCandidates = Array.from(turnEl.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
                        .filter(el => !el.closest('ms-thought-chunk'));

                    if (answerCandidates.length === 0) {
                        return '';
                    }

                    const contentContainer = turnEl.querySelector('.chat-turn-content, ms-chat-turn-content, .turn-content') || turnEl;
                    const tempDiv = document.createElement('div');
                    tempDiv.style.position = 'fixed';
                    tempDiv.style.left = '-99999px';
                    tempDiv.style.top = '-99999px';
                    tempDiv.style.opacity = '0';
                    tempDiv.style.pointerEvents = 'none';

                    const clone = contentContainer.cloneNode(true);
                    clone.querySelectorAll('ms-thought-chunk, .author-label, .header, .timestamp, .info-container, .turn-information, loading-indicator, .turn-footer, button, .actions-container, ms-run-button').forEach(el => el.remove());
                    tempDiv.appendChild(clone);
                    document.body.appendChild(tempDiv);

                    let text = (tempDiv.innerText || '').trim();
                    if (!text) {
                        text = (tempDiv.textContent || '').trim();
                        if (text) {
                            hostLog('SCRAPE_FALLBACK', 'innerText returned empty, fell back to textContent (' + text.length + ' chars)');
                        }
                    }
                    document.body.removeChild(tempDiv);

                    return text;
                } catch(e) {
                    hostLog('SCRAPE_ERR', 'Exception in getScreenText: ' + e.message);
                    return '';
                }
            }

            function isRunButtonReady(btn) {
                if (!btn) return false;
                if (btn.disabled || btn.hasAttribute('disabled')) return false;
                if (btn.getAttribute('aria-disabled') === 'true') return false;
                if (btn.classList.contains('disabled') || btn.classList.contains('mat-mdc-button-disabled') || btn.classList.contains('mdc-button--disabled')) return false;
                return true;
            }

            function safeInjectText(el, text) {
                try {
                    el.focus();
                    el.click();

                    const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    const descriptor = Object.getOwnPropertyDescriptor(proto, 'value');
                    if (descriptor && descriptor.set) {
                        descriptor.set.call(el, text);
                    } else {
                        el.value = text;
                    }

                    el.dispatchEvent(new Event('focus', { bubbles: true }));
                    el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                    try {
                        el.dispatchEvent(new InputEvent('input', {
                            bubbles: true,
                            cancelable: true,
                            inputType: 'insertText',
                            data: text
                        }));
                    } catch(_) {}
                    el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                    el.dispatchEvent(new KeyboardEvent('keydown', { key: 'a', bubbles: true }));
                    el.dispatchEvent(new KeyboardEvent('keyup', { key: 'a', bubbles: true }));
                } catch(e) {
                    hostLog('INJECT_ERR', 'Error typing text: ' + e.message);
                    try { el.value = text; } catch(_) {}
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                }
            }

            try {
                hostLog('INIT', 'AI Studio Automator script launched. URL: ' + window.location.href);

                // 1. Auth check
                if (window.location.href.includes('accounts.google.com') || window.location.href.includes('/signin/')) {
                    const authErr = 'Account not logged in on this profile. Please log in to Google AI Studio first.';
                    hostLog('AUTH_ERR', authErr);
                    if (window.OmniAutomator) window.OmniAutomator.onError(authErr);
                    window.__omniAutomating = false;
                    return;
                }

                updateStatus('Checking solver interface.');
                await dismissInterstitials();

                updateStatus('Connecting to Omni solver.');
                let mountAttempts = 0;
                let promptArea = null;

                while (mountAttempts < 35) {
                    await dismissInterstitials();
                    promptArea = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                    if (promptArea && isElementVisible(promptArea)) break;
                    await delay(1000);
                    mountAttempts++;
                    if (mountAttempts % 5 === 0) {
                        hostLog('MOUNT', 'Polling UI (' + mountAttempts + '/35)...');
                    }
                }

                if (!promptArea) {
                    const err = 'Failed to locate prompt textarea after 30s.';
                    hostLog('MOUNT_ERR', err);
                    if (window.OmniAutomator) window.OmniAutomator.onError(err);
                    window.__omniAutomating = false;
                    return;
                }

                await randomDelay(1000, 1600);

                function isTemporaryChatActive() {
                    return !!(
                        document.querySelector('ms-incognito-mode-indicator') ||
                        document.querySelector('.incognito-container') ||
                        (document.querySelector('.page-title')?.textContent || '').toLowerCase().includes('temporary chat')
                    );
                }

                // 1.5 Sync Temporary Chat Mode with User Preference (Bi-directional)
                const currentTempState = isTemporaryChatActive();
                if (TEMPORARY_CHAT !== currentTempState) {
                    const actionLabel = TEMPORARY_CHAT ? 'Enabling Temporary Chat' : 'Disabling Temporary Chat (Restoring persistent mode)';
                    hostLog('TEMP_CHAT', actionLabel + ' in Google AI Studio...');
                    updateStatus(TEMPORARY_CHAT ? 'Activating Temporary Chat...' : 'Restoring persistent chat...');

                    const overflowBtn = document.querySelector('.overflow-menu-wrapper button, button[aria-label*="View more actions"]');
                    if (overflowBtn && isElementVisible(overflowBtn)) {
                        overflowBtn.click();
                        await randomDelay(800, 1200);

                        const tempChatOption = document.querySelector('button[data-test-incognito-toggle], button[aria-label*="temporary chat"]');
                        if (tempChatOption) {
                            tempChatOption.click();
                            await randomDelay(1000, 1400);
                            hostLog('TEMP_CHAT', 'Temporary Chat state synchronized. Now active: ' + isTemporaryChatActive());
                        } else {
                            document.body.click();
                            await randomDelay(300, 500);
                        }
                    }
                } else {
                    hostLog('TEMP_CHAT', 'Temporary Chat already matches desired state (' + TEMPORARY_CHAT + '). Skipping.');
                }

                // 2. Open Settings Drawer if System Prompt or Thinking Level is configured
                const needsSettings = (SYS_PROMPT && SYS_PROMPT.length > 0) || (SYS_TITLE && SYS_TITLE.length > 0) || (THINKING_LEVEL && THINKING_LEVEL !== 'Default');

                if (needsSettings) {
                    let sysCard = document.querySelector('button.system-instructions-card, button[data-test-system-instructions-card], ms-system-instructions-panel button');

                    if (!isElementVisible(sysCard)) {
                        updateStatus('Opening Settings Drawer...');
                        const tuneBtn = document.querySelector('button.runsettings-toggle-button, button[aria-label*="Toggle run settings"], button[aria-label*="run settings"]');
                        if (tuneBtn && isElementVisible(tuneBtn)) {
                            hostLog('SETTINGS', 'Clicking run settings toggle button (tune icon)...');
                            tuneBtn.click();
                            await randomDelay(1000, 1500);
                        }
                    }

                    // A. Configure Thinking Level if present
                    if (THINKING_LEVEL && THINKING_LEVEL !== 'Default') {
                        try {
                            const thinkingSelect = document.querySelector('ms-thinking-level-setting mat-select, mat-select[aria-label*="Thinking"]');
                            if (thinkingSelect) {
                                const currentThinkingVal = (thinkingSelect.textContent || '').trim().toLowerCase();
                                if (currentThinkingVal.includes(THINKING_LEVEL.toLowerCase())) {
                                    hostLog('SETTINGS', 'Thinking Level already set to "' + THINKING_LEVEL + '". Skipping.');
                                } else {
                                    hostLog('SETTINGS', 'Opening Thinking Level dropdown...');
                                    thinkingSelect.click();
                                    await randomDelay(800, 1200);

                                    const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option'));
                                    const match = options.find(o => (o.textContent || '').trim().toLowerCase().includes(THINKING_LEVEL.toLowerCase()));
                                    if (match) {
                                        match.click();
                                        hostLog('SETTINGS', 'Applied Thinking Level: ' + (match.textContent || '').trim());
                                    } else {
                                        document.body.click();
                                    }
                                    await randomDelay(600, 1000);
                                }
                            }
                        } catch(e) {
                            hostLog('SETTINGS_WARN', 'Thinking level setting failed: ' + e.message);
                        }
                    }

                    // B. Select or Inject System Instructions
                    if ((SYS_TITLE && SYS_TITLE.length > 0) || (SYS_PROMPT && SYS_PROMPT.length > 0)) {
                        try {
                            updateStatus('Checking System Instructions...');
                            sysCard = document.querySelector('button.system-instructions-card, button[data-test-system-instructions-card], ms-system-instructions-panel button');
                            
                            const cardSub = (sysCard ? (sysCard.querySelector('.subtitle')?.textContent || '') : '').trim();
                            const alreadyMatches = (SYS_TITLE && cardSub.toLowerCase().includes(SYS_TITLE.toLowerCase())) ||
                                                   (SYS_PROMPT && cardSub.length > 15 && SYS_PROMPT.startsWith(cardSub.slice(0, 15)));

                            if (alreadyMatches && !FALLBACK_ENABLED) {
                                hostLog('SYS_PROMPT', 'System instructions already match active card preview. Skipping dialog.');
                            } else if (sysCard) {
                                hostLog('SYS_PROMPT', 'Opening System Instructions dialog...');
                                sysCard.click();
                                await randomDelay(1200, 1800);

                                let matchedExisting = false;

                                // 1. Scan AI Studio mat-select dropdown for existing saved preset by title
                                const sysSelect = document.querySelector('ms-system-instructions mat-select, .select-tooltip-wrapper mat-select');
                                if (sysSelect) {
                                    const currentPresetText = (sysSelect.textContent || '').trim().toLowerCase();
                                    if (SYS_TITLE && currentPresetText === SYS_TITLE.toLowerCase()) {
                                        hostLog('SYS_PROMPT', 'Preset "' + SYS_TITLE + '" already active in dropdown.');
                                        matchedExisting = true;
                                    } else {
                                        hostLog('SYS_PROMPT', 'Opening System Instructions preset dropdown...');
                                        sysSelect.click();
                                        await randomDelay(800, 1200);

                                        const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option'));

                                        if (SYS_TITLE && SYS_TITLE.length > 0) {
                                            const match = options.find(opt => {
                                                const txt = (opt.textContent || '').trim().toLowerCase();
                                                return txt === SYS_TITLE.toLowerCase();
                                            });
                                            if (match) {
                                                hostLog('SYS_PROMPT', 'Found existing preset in AI Studio for title: "' + SYS_TITLE + '". Selecting...');
                                                match.click();
                                                matchedExisting = true;
                                                await randomDelay(800, 1200);
                                            }
                                        }

                                        if (!matchedExisting) {
                                            const createNewOpt = options.find(opt => (opt.textContent || '').includes('Create new instruction'));
                                            if (createNewOpt) {
                                                hostLog('SYS_PROMPT', 'Selecting "+ Create new instruction" option...');
                                                createNewOpt.click();
                                                await randomDelay(800, 1200);
                                            } else {
                                                document.body.click();
                                                await randomDelay(400, 600);
                                            }
                                        }
                                    }
                                }

                                // 2. If new or not matched in studio, inject title + body from local vault
                                if (!matchedExisting) {
                                    if (FALLBACK_ENABLED && SYS_PROMPT && SYS_PROMPT.length > 0) {
                                        hostLog('SYS_PROMPT', 'Injecting custom title and instructions body into dialog...');

                                        const titleInput = document.querySelector('ms-system-instructions .title-row input, ms-system-instructions input[placeholder*="Title"], ms-system-instructions input');
                                        if (titleInput && SYS_TITLE && SYS_TITLE.length > 0) {
                                            if (titleInput.value !== SYS_TITLE) {
                                                safeInjectText(titleInput, SYS_TITLE);
                                                await randomDelay(400, 700);
                                            }
                                        }

                                        let sysTa = null;
                                        for (let a = 0; a < 15; a++) {
                                            sysTa = document.querySelector('ms-system-instructions textarea, textarea.in-run-settings, textarea[aria-label*="System"], textarea[placeholder*="instructions"]');
                                            if (sysTa && isElementVisible(sysTa)) break;
                                            await delay(400);
                                        }

                                        if (sysTa) {
                                            if (sysTa.value !== SYS_PROMPT) {
                                                updateStatus('Typing System Instructions...');
                                                safeInjectText(sysTa, SYS_PROMPT);
                                                hostLog('SYS_PROMPT', 'Injected ' + SYS_PROMPT.length + ' chars into System Instructions.');
                                                await randomDelay(800, 1400);
                                            }
                                        }
                                    } else {
                                        hostLog('SYS_PROMPT_WARN', 'Preset title "' + SYS_TITLE + '" not in AI Studio and no fallback body provided.');
                                    }
                                }

                                // Wait for auto-save status
                                let saveWait = 0;
                                while (saveWait < 12) {
                                    const saveIndicator = document.querySelector('mat-dialog-container .saving-status, .saving-status');
                                    if (saveIndicator && (saveIndicator.textContent || '').toLowerCase().includes('saved')) {
                                        hostLog('SYS_PROMPT', 'System instructions saved status confirmed.');
                                        break;
                                    }
                                    await delay(300);
                                    saveWait++;
                                }
                                await randomDelay(500, 800);

                                // 3. Close dialog via close button
                                const closeBtn = document.querySelector('mat-dialog-container button[mat-dialog-close], mat-dialog-container button[aria-label*="Close"], button[data-test-close-button]');
                                if (closeBtn) {
                                    hostLog('SYS_PROMPT', 'Closing System Instructions dialog...');
                                    closeBtn.click();
                                    await randomDelay(1000, 1500);
                                }
                            } else {
                                hostLog('SYS_PROMPT_WARN', 'Could not find System Instructions card button.');
                            }
                        } catch(e) {
                            hostLog('SYS_PROMPT_ERR', 'System instructions step failed: ' + e.message);
                        } finally {
                            window.__omniConfiguringSysPrompt = false;
                        }
                    }

                    // C. Target-First Viewport Check: Check if prompt area is already visible/unblocked
                    let promptReady = false;
                    for (let w = 0; w < 6; w++) {
                        const pa = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                        if (pa && isElementVisible(pa)) {
                            promptReady = true;
                            break;
                        }
                        await delay(250);
                    }

                    // Only attempt manual drawer close if prompt area remains blocked by an open drawer
                    if (!promptReady) {
                        const openDrawer = document.querySelector('ms-run-settings.expanded, .content-container ms-run-settings:not(.collapsed)');
                        if (openDrawer && isElementVisible(openDrawer)) {
                            const closeSettingsBtn = openDrawer.querySelector('button[aria-label*="Close run settings"], button[aria-label*="Close"]');
                            if (closeSettingsBtn && isElementVisible(closeSettingsBtn)) {
                                hostLog('SETTINGS', 'Prompt still obscured. Manually closing settings drawer...');
                                closeSettingsBtn.click();
                                await randomDelay(800, 1200);
                            }
                        }
                    } else {
                        hostLog('SETTINGS', 'Settings drawer auto-collapsed with dialog. UI ready.');
                    }
                }

                await randomDelay(800, 1200);

                // 3. Initial Attachments Dispatch (Turn 1 Global)
                if (ATTACHMENTS && Array.isArray(ATTACHMENTS) && ATTACHMENTS.length > 0) {
                    await injectAttachments(ATTACHMENTS, 'Turn 1 Global');
                }

                // 4. Sequential Multi-Turn Prompt Chain Execution
                let totalTurnsExecuted = 0;
                let fullCumulativeOutput = '';
                let latestTurnThoughts = '';

                for (let stepIdx = 0; stepIdx < STEPS.length; stepIdx++) {
                    const currentStep = STEPS[stepIdx];
                    const stepNum = stepIdx + 1;
                    const maxRepeats = currentStep.isInfinite ? Infinity : (currentStep.repeatCount || 1);
                    let currentRepeat = 0;

                    while (currentRepeat < maxRepeats) {
                        currentRepeat++;
                        totalTurnsExecuted++;

                        let stepPrefix = '';
                        if (STEPS.length > 1) {
                            stepPrefix += 'Step ' + stepNum + '. ';
                        }
                        if (currentStep.isInfinite) {
                            stepPrefix += 'Loop ' + currentRepeat + '. ';
                        } else if (maxRepeats > 1) {
                            stepPrefix += 'Repeat ' + currentRepeat + '. ';
                        }
                        const stepLabel = stepPrefix.trim();

                        updateStatus((stepPrefix + 'Submitting prompt.').trim());
                        hostLog('CHAIN', 'Executing Step ' + stepNum + '/' + STEPS.length + ' (Repeat ' + currentRepeat + '/' + maxRepeats + ') [Total Turns: ' + totalTurnsExecuted + ']');

                        await dismissInterstitials();

                        // Ingest step-specific attachments if provided
                        if (currentStep.attachments && Array.isArray(currentStep.attachments) && currentStep.attachments.length > 0) {
                            await injectAttachments(currentStep.attachments, stepLabel);
                        }

                        // Find the bottom-most active textarea
                        let activePromptArea = null;
                        for (let a = 0; a < 25; a++) {
                            const allAreas = Array.from(document.querySelectorAll('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea'));
                            activePromptArea = allAreas.length > 0 ? allAreas[allAreas.length - 1] : null;
                            if (activePromptArea && isElementVisible(activePromptArea)) break;
                            await dismissInterstitials();
                            await delay(400);
                        }

                        if (activePromptArea && currentStep.prompt && currentStep.prompt.trim().length > 0) {
                            safeInjectText(activePromptArea, currentStep.prompt);
                            await randomDelay(800, 1400);
                        }

                        // Ingestion Readiness & State-Verified Submit
                        if (!isGenerating()) {
                            updateStatus((stepPrefix + 'Preparing to run.').trim());
                            let readyTicks = 0;
                            let submitBtn = null;
                            const totalFiles = (currentStep.attachments ? currentStep.attachments.length : 0) + (ATTACHMENTS ? ATTACHMENTS.length : 0);
                            // Scale button readiness wait: up to 90s for multi-image chips
                            const maxReadyTicks = Math.max(120, totalFiles * 30);

                            while (readyTicks < maxReadyTicks) {
                                if (isGenerating()) break;
                                submitBtn = document.querySelector('ms-run-button button:not(.stoppable), button.ctrl-enter-submits:not(.stoppable), button[type="submit"]:not(.stoppable)');
                                if (submitBtn && isRunButtonReady(submitBtn)) break;
                                await delay(500);
                                readyTicks++;
                                if (readyTicks % 16 === 0) { // Heartbeat every 8s
                                    updateStatus((stepPrefix + 'Attaching images to prompt.').trim());
                                }
                            }

                            let submitTriggered = false;

                            if (!isGenerating() && submitBtn && isRunButtonReady(submitBtn)) {
                                hostLog('RUN', 'Clicking Run button for ' + stepLabel + '...');
                                submitBtn.click();
                                submitTriggered = true;

                                // Guard against race conditions: verify if AI Studio transitions into generation state
                                let verifyTicks = 0;
                                while (verifyTicks < 8) { // Wait up to 4s for network transition
                                    await delay(500);
                                    if (isGenerating() || document.querySelector('ms-thought-chunk')) {
                                        hostLog('RUN', 'Generation confirmed active via Run button. Suppressing fallback shortcuts.');
                                        break;
                                    }
                                    verifyTicks++;
                                }
                            }

                            // Only execute Ctrl+Enter fallback if the primary button click completely failed to engage
                            if (!isGenerating() && !submitTriggered && activePromptArea && (activePromptArea.value || '').trim().length > 0) {
                                hostLog('RUN', 'Fallback Ctrl+Enter for ' + stepLabel + '...');
                                activePromptArea.focus();
                                activePromptArea.dispatchEvent(new KeyboardEvent('keydown', {
                                    key: 'Enter',
                                    code: 'Enter',
                                    keyCode: 13,
                                    which: 13,
                                    ctrlKey: true,
                                    bubbles: true,
                                    cancelable: true
                                }));
                                
                                let fallbackVerify = 0;
                                while (fallbackVerify < 6) {
                                    await delay(500);
                                    if (isGenerating()) break;
                                    fallbackVerify++;
                                }
                            }
                        }

                        // Dynamic Response Polling via Screen Stillness Watchdog
                        updateStatus((stepPrefix + 'Generating answers.').trim());
                        let lastOutputText = '';
                        let lastThoughtsText = '';
                        let contentStaticTicks = 0;
                        let totalTurnTicks = 0;
                        let idleTicks = 0;
                        const MAX_IDLE_TICKS = 100; // 60s of absolute silence before timeout/retry
                        const MAX_TOTAL_TICKS = 300; // 3 minutes hard ceiling (300 * 0.6s = 180s)
                        let turnRetryCount = 0;
                        const MAX_RETRIES = 2;
                        let currentTurnOutput = '';
                        let lastDispatchedOutput = '';
                        let lastDispatchedThoughts = '';
                        let lastReportedStage = '';

                        while (totalTurnTicks < MAX_TOTAL_TICKS) {
                            await delay(600);
                            totalTurnTicks++;
                            idleTicks++;

                            // Force active autoscroll so Angular renders nodes below viewport
                            try {
                                const autoscroll = document.querySelector('ms-autoscroll-container, .chat-view-container');
                                if (autoscroll) autoscroll.scrollTop = autoscroll.scrollHeight;
                                window.scrollTo(0, document.body.scrollHeight);
                            } catch(_) {}

                            const errBanner = document.querySelector('ms-banner .error-banner-message, ms-global-banner');
                            const turnErr = document.querySelector('.chat-turn-container.model:last-of-type .model-error, ms-chat-turn:last-of-type .model-error');
                            const toast = document.querySelector('.cdk-overlay-container .mat-mdc-simple-snack-bar');
                            const errTxt = ((errBanner ? errBanner.innerText : "") + (turnErr ? turnErr.innerText : "") + (toast ? toast.innerText : "")).trim();

                            if (errTxt && !errTxt.toLowerCase().includes('saved')) {
                                const lowerErr = errTxt.toLowerCase();
                                const isRetryable = lowerErr.includes('internal error') ||
                                                    lowerErr.includes('permission denied') ||
                                                    lowerErr.includes('overloaded') ||
                                                    lowerErr.includes('resource exhausted') ||
                                                    lowerErr.includes('quota') ||
                                                    lowerErr.includes('try again') ||
                                                    lowerErr.includes('server error');

                                if (isRetryable && turnRetryCount < MAX_RETRIES) {
                                    turnRetryCount++;
                                    hostLog('RETRY', 'Transient error: "' + errTxt + '". Retrying attempt ' + turnRetryCount + '/' + MAX_RETRIES + '...');
                                    updateStatus((stepPrefix + 'Retrying turn, attempt ' + turnRetryCount + '.').trim());
                                    await delay(1800 + (turnRetryCount * 600));

                                    const allTurns = document.querySelectorAll('ms-chat-turn, .chat-turn-container');
                                    const lastTurn = allTurns.length > 0 ? allTurns[allTurns.length - 1] : null;
                                    const rerunBtn = lastTurn ? lastTurn.querySelector('button[name="rerun-button"], button.rerun-button, button[aria-label*="Rerun"]') : null;

                                    if (rerunBtn && isElementVisible(rerunBtn)) {
                                        rerunBtn.click();
                                    } else {
                                        const submitBtn = document.querySelector('ms-run-button button:not(.stoppable)');
                                        if (submitBtn) submitBtn.click();
                                    }

                                    lastOutputText = '';
                                    contentStaticTicks = 0;
                                    idleTicks = 0;
                                    currentTurnOutput = '';
                                    await delay(1200);
                                    continue;
                                } else {
                                    hostLog('STUDIO_ERROR', 'Fatal error on ' + stepLabel + ': ' + errTxt);
                                    if (window.OmniAutomator) window.OmniAutomator.onError(errTxt);
                                    window.__omniAutomating = false;
                                    return;
                                }
                            }

                            // Capture Thoughts
                            const thoughtBlocks = Array.from(document.querySelectorAll('ms-thought-chunk'));
                            if (thoughtBlocks.length > 0) {
                                latestTurnThoughts = thoughtBlocks
                                    .map(b => (b.innerText || b.textContent || '').trim())
                                    .filter(Boolean)
                                    .join('\n\n')
                                    .trim();
                            }

                            // Scrape the visual content: prioritize turns containing mounted answer nodes
                            const allModelContainers = Array.from(document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model, [data-turn-role="Model"]'));
                            let activeModelTurn = null;
                            for (let i = allModelContainers.length - 1; i >= 0; i--) {
                                const t = allModelContainers[i];
                                const hasRealAnswer = Array.from(t.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
                                    .some(el => !el.closest('ms-thought-chunk'));
                                if (hasRealAnswer) {
                                    activeModelTurn = t;
                                    break;
                                }
                            }
                            if (!activeModelTurn && allModelContainers.length > 0) {
                                activeModelTurn = allModelContainers[allModelContainers.length - 1];
                            }

                            // Audit DOM State transitions
                            const hasThoughtContent = latestTurnThoughts.length > 0 || document.querySelector('ms-thought-chunk, .thinking-progress-icon') !== null;
                            const hasAnswerElements = activeModelTurn && Array.from(activeModelTurn.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
                                .some(el => !el.closest('ms-thought-chunk'));

                            let currentStage = 'STAGE_1_WAITING';
                            if (hasAnswerElements) {
                                currentStage = 'STAGE_3_ANSWERING';
                            } else if (hasThoughtContent) {
                                currentStage = 'STAGE_2_THINKING';
                            }

                            if (currentStage !== lastReportedStage) {
                                lastReportedStage = currentStage;
                                if (currentStage === 'STAGE_1_WAITING') {
                                    hostLog('DOM_STATE', '⏳ Stage 1: Waiting for model turn or thinking to mount. Stillness timer frozen.');
                                } else if (currentStage === 'STAGE_2_THINKING') {
                                    hostLog('DOM_STATE', '🧠 Stage 2: Deep Thinking in progress (' + latestTurnThoughts.length + ' chars). Answer nodes not mounted yet. Stillness timer frozen at 0.');
                                } else if (currentStage === 'STAGE_3_ANSWERING') {
                                    hostLog('DOM_STATE', '🎯 Stage 3: Real answer container mounted! Activating character growth and stillness watchdog.');
                                }
                            } else if (currentStage === 'STAGE_2_THINKING' && totalTurnTicks % 8 === 0) {
                                hostLog('DOM_STATE', '🧠 Deep Thinking pulse: still reasoning (' + (totalTurnTicks * 0.6).toFixed(1) + 's elapsed, ' + latestTurnThoughts.length + ' thought chars). Stillness timer held at 0.');
                            }

                            if (activeModelTurn) {
                                const screenText = getScreenText(activeModelTurn);
                                if (screenText.length >= currentTurnOutput.length) {
                                    currentTurnOutput = screenText;
                                }
                            }

                            // Screen Stillness Watchdog & Deep Telemetry
                            const hasContent = currentTurnOutput.length > 0;
                            const textGrew = currentTurnOutput.length > lastOutputText.length;
                            const thoughtsChanged = latestTurnThoughts !== lastThoughtsText;
                            const isContentChanged = (currentTurnOutput !== lastOutputText) || thoughtsChanged;

                            if (textGrew) {
                                const diff = currentTurnOutput.length - lastOutputText.length;
                                hostLog('WATCHDOG_GROWTH', '📈 Growth: ' + lastOutputText.length + ' -> ' + currentTurnOutput.length + ' chars (+' + diff + ')');
                                idleTicks = 0;
                                contentStaticTicks = 0;
                                lastOutputText = currentTurnOutput;
                                lastThoughtsText = latestTurnThoughts;
                            } else if (thoughtsChanged) {
                                hostLog('WATCHDOG_THOUGHTS', '🧠 Thoughts updated (' + latestTurnThoughts.length + ' chars). Resetting stillness ticks.');
                                idleTicks = 0;
                                contentStaticTicks = 0;
                                lastThoughtsText = latestTurnThoughts;
                            } else if (hasContent) {
                                contentStaticTicks++;
                                if (contentStaticTicks % 2 === 0 || contentStaticTicks >= 8) {
                                    hostLog('WATCHDOG_STILL', '⏳ Stillness tick ' + contentStaticTicks + '/10: ' + currentTurnOutput.length + ' chars on screen, no changes for ' + (contentStaticTicks * 0.6).toFixed(1) + 's.');
                                }
                            }

                            // Dead Man Watchdog: Auto-rerun if completely silent before any text appears (60s)
                            if (!hasContent && idleTicks >= MAX_IDLE_TICKS) {
                                if (turnRetryCount < MAX_RETRIES) {
                                    turnRetryCount++;
                                    hostLog('IDLE_RETRY', '⚠️ Idle watchdog tripped (' + (idleTicks * 0.6).toFixed(0) + 's silence). Executing auto-rerun attempt ' + turnRetryCount + '/' + MAX_RETRIES + '...');
                                    updateStatus((stepPrefix + 'Silence timeout, rerunning attempt ' + turnRetryCount + '.').trim());
                                    idleTicks = 0;
                                    contentStaticTicks = 0;

                                    const allTurns = document.querySelectorAll('ms-chat-turn, .chat-turn-container');
                                    const lastTurn = allTurns.length > 0 ? allTurns[allTurns.length - 1] : null;
                                    const rerunBtn = lastTurn ? lastTurn.querySelector('button[name="rerun-button"], button.rerun-button, button[aria-label*="Rerun"]') : null;

                                    if (rerunBtn && isElementVisible(rerunBtn)) {
                                        rerunBtn.click();
                                    } else {
                                        const retrySubmit = document.querySelector('ms-run-button button:not(.stoppable), button[type="submit"]:not(.stoppable)');
                                        if (retrySubmit && isRunButtonReady(retrySubmit)) {
                                            retrySubmit.click();
                                        }
                                    }
                                    await delay(2000);
                                    continue;
                                } else {
                                    const timeoutErr = 'AI Studio generation stalled after ' + MAX_RETRIES + ' rerun attempts.';
                                    hostLog('STUDIO_TIMEOUT', timeoutErr);
                                    if (window.OmniAutomator) window.OmniAutomator.onError(timeoutErr);
                                    window.__omniAutomating = false;
                                    return;
                                }
                            }

                            const combinedDisplay = fullCumulativeOutput.length > 0
                                ? fullCumulativeOutput + '\n\n--- [Turn ' + totalTurnsExecuted + ': ' + stepLabel + '] ---\n' + currentTurnOutput
                                : currentTurnOutput;

                            if (combinedDisplay !== lastDispatchedOutput || latestTurnThoughts !== lastDispatchedThoughts) {
                                lastDispatchedOutput = combinedDisplay;
                                lastDispatchedThoughts = latestTurnThoughts;
                                if (window.OmniAutomator) window.OmniAutomator.onProgress(latestTurnThoughts, combinedDisplay);
                            }

                            // Bracket-Aware Screen Stillness Completion:
                            const trimmedOutput = currentTurnOutput.trim();
                            const looksLikeJson = trimmedOutput.startsWith('{') || trimmedOutput.startsWith('[') || trimmedOutput.includes('"solutions"');
                            const balanced = looksLikeJson && isBracketsBalanced(trimmedOutput);

                            // If JSON is verified and fully closed, 5 ticks (3.0s) of stillness is enough.
                            // Otherwise, wait at least 25 ticks (15.0s) across the board so pauses during thinking or multi-image ingestion never get sniped!
                            const targetTicks = balanced ? 5 : 25;

                            if (hasContent && contentStaticTicks >= targetTicks && (balanced || trimmedOutput.length >= 20)) {
                                hostLog('DECISION_STOP', '🛑 DECISION: Stop waiting. Target stillness reached (' + contentStaticTicks + '/' + targetTicks + ' ticks, ' + (contentStaticTicks * 0.6).toFixed(1) + 's). balanced=' + balanced + ', looksLikeJson=' + looksLikeJson);
                                hostLog('SCRAPE_TAIL', 'Scraped content tail (last 300 chars):\n' + currentTurnOutput.slice(-300));
                                hostLog('RAW_SCRAPE_DUMP', '=== [BEGIN FULL RAW SCRAPE PAYLOAD (' + currentTurnOutput.length + ' chars)] ===\n' + currentTurnOutput + '\n=== [END FULL RAW SCRAPE PAYLOAD] ===');

                                fullCumulativeOutput = fullCumulativeOutput.length > 0
                                    ? fullCumulativeOutput + '\n\n--- [Turn ' + totalTurnsExecuted + ': ' + stepLabel + '] ---\n' + currentTurnOutput
                                    : currentTurnOutput;
                                break;
                            }
                        }

                        // Settle delay before triggering next turn in chain
                        const isLastRepeatOfLastStep = (stepIdx === STEPS.length - 1) && (currentRepeat >= maxRepeats);
                        if (!isLastRepeatOfLastStep) {
                            updateStatus((stepPrefix + 'Step completed. Preparing next turn.').trim());
                            await randomDelay(1800, 2600);
                        }
                    }
                }

                updateStatus('Solution ready.');
                hostLog('CHAIN_DONE', 'Finished prompt chain. Total turns executed: ' + totalTurnsExecuted + '.');
                if (window.OmniAutomator) window.OmniAutomator.onComplete(latestTurnThoughts, fullCumulativeOutput);
                window.__omniAutomating = false;

            } catch (fatalErr) {
                hostLog('FATAL_ERR', (fatalErr.stack || fatalErr.message || String(fatalErr)));
                if (window.OmniAutomator) window.OmniAutomator.onError('Script error: ' + fatalErr.message);
                window.__omniAutomating = false;
            }
        })();
    """.trimIndent()
}

fun optimizeImageForAiStudio(
    context: android.content.Context,
    uri: android.net.Uri,
    maxDimension: Int = 2048,
    jpegQuality: Int = 90
): Pair<ByteArray, String> {
    val mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"

    if (!mimeType.startsWith("image/")) {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        return Pair(rawBytes, mimeType)
    }

    try {
        var orientation = android.media.ExifInterface.ORIENTATION_NORMAL
        context.contentResolver.openInputStream(uri)?.use { input ->
            try {
                val exif = android.media.ExifInterface(input)
                orientation = exif.getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
            } catch (_: Exception) {}
        }

        val boundsOptions = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        context.contentResolver.openInputStream(uri)?.use { input ->
            android.graphics.BitmapFactory.decodeStream(input, null, boundsOptions)
        }

        val origW = boundsOptions.outWidth
        val origH = boundsOptions.outHeight
        if (origW <= 0 || origH <= 0) {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            return Pair(rawBytes, mimeType)
        }

        var inSampleSize = 1
        var tempW = origW
        var tempH = origH
        while (tempW > maxDimension * 1.4 || tempH > maxDimension * 1.4) {
            inSampleSize *= 2
            tempW /= 2
            tempH /= 2
        }

        val decodeOptions = android.graphics.BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val decodedBitmap = context.contentResolver.openInputStream(uri)?.use { input ->
            android.graphics.BitmapFactory.decodeStream(input, null, decodeOptions)
        } ?: return Pair(context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0), mimeType)

        var targetW = decodedBitmap.width
        var targetH = decodedBitmap.height
        if (targetW > maxDimension || targetH > maxDimension) {
            val ratio = if (targetW > targetH) {
                maxDimension.toFloat() / targetW
            } else {
                maxDimension.toFloat() / targetH
            }
            targetW = (targetW * ratio).toInt().coerceAtLeast(1)
            targetH = (targetH * ratio).toInt().coerceAtLeast(1)
        }

        val matrix = android.graphics.Matrix()
        if (targetW != decodedBitmap.width || targetH != decodedBitmap.height) {
            val scaleX = targetW.toFloat() / decodedBitmap.width
            val scaleY = targetH.toFloat() / decodedBitmap.height
            matrix.postScale(scaleX, scaleY)
        }

        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }

        val finalBitmap = if (!matrix.isIdentity) {
            val transformed = android.graphics.Bitmap.createBitmap(
                decodedBitmap, 0, 0, decodedBitmap.width, decodedBitmap.height, matrix, true
            )
            if (transformed != decodedBitmap) {
                decodedBitmap.recycle()
            }
            transformed
        } else {
            decodedBitmap
        }

        val baos = java.io.ByteArrayOutputStream()
        finalBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        finalBitmap.recycle()

        return Pair(baos.toByteArray(), "image/jpeg")
    } catch (e: Exception) {
        val fallback = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        return Pair(fallback, mimeType)
    }
}

fun getFileEmoji(filename: String): String {
    val ext = filename.substringAfterLast('.', "").lowercase(Locale.US)
    return when (ext) {
        "zip", "tar", "gz", "rar", "7z" -> "📦"
        "html", "htm", "js", "ts", "json", "kt", "java", "py", "css" -> "💻"
        "png", "jpg", "jpeg", "webp", "gif", "svg" -> "🖼️"
        "mp4", "mkv", "webm", "mov" -> "🎬"
        "mp3", "wav", "m4a", "flac" -> "🎵"
        "pdf", "doc", "docx", "txt", "md" -> "📄"
        "apk" -> "🤖"
        else -> "📁"
    }
}

fun resolveMimeType(file: java.io.File): String {
    val ext = file.extension.lowercase(Locale.US)
    return when (ext) {
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        "json" -> "application/json"
        "html", "htm" -> "text/html"
        "txt", "log", "md", "kt", "py", "js", "ts", "xml", "yaml", "yml", "csv" -> "text/plain"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "ogg" -> "audio/ogg"
        "aac" -> "audio/aac"
        else -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

fun getShareableUri(context: android.content.Context, file: java.io.File): Uri {
    // 1. Primary & Recommended: FileProvider (Direct content URI, zero collision)
    try {
        val fileProviderClass = Class.forName("androidx.core.content.FileProvider")
        val getUriMethod = fileProviderClass.getMethod(
            "getUriForFile",
            android.content.Context::class.java,
            String::class.java,
            java.io.File::class.java
        )
        val uri = getUriMethod.invoke(null, context, "${context.packageName}.fileprovider", file) as? Uri
        if (uri != null) return uri
    } catch (_: Exception) {}

    // 2. Secondary: MediaStore lookup strictly verified by exact absolute disk path
    try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
            val exactPathSelection = "${android.provider.MediaStore.MediaColumns.DATA} = ?"
            val exactPathArgs = arrayOf(file.absolutePath)

            val queryUri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            context.contentResolver.query(queryUri, projection, exactPathSelection, exactPathArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID))
                    return android.content.ContentUris.withAppendedId(queryUri, id)
                }
            }

            val filesUri = android.provider.MediaStore.Files.getContentUri("external")
            context.contentResolver.query(filesUri, projection, exactPathSelection, exactPathArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID))
                    return android.content.ContentUris.withAppendedId(filesUri, id)
                }
            }
        }
    } catch (_: Exception) {}

    // 3. Fallback: Relax VM policy and return direct file:// URI
    try {
        val builder = android.os.StrictMode.VmPolicy.Builder()
        android.os.StrictMode.setVmPolicy(builder.build())
    } catch (_: Exception) {}

    return Uri.fromFile(file)
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.1f KB", kb)
        else -> "$bytes B"
    }
}

fun openDownloadedFile(context: android.content.Context, file: java.io.File, bridge: com.omni.hub.api.HostBridge) {
    try {
        if (!file.exists()) {
            bridge.showToast("File no longer exists on storage")
            return
        }
        val mime = resolveMimeType(file)
        val contentUri = getShareableUri(context, file)
        bridge.log("DOWNLOAD_OPEN", "Opening ${file.name} ($mime, ${formatFileSize(file.length())}) via $contentUri")
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mime)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: android.content.ActivityNotFoundException) {
        bridge.showToast("No installed app found to open .${file.extension} files")
    } catch (e: Exception) {
        bridge.showToast("Could not open file: ${e.message}")
    }
}

val BACKGROUND_MEDIA_SCRIPT = """
(function() {
    if (window.__omniMediaHooked) return;
    window.__omniMediaHooked = true;

    function hostLog(tag, msg) {
        try {
            if (window.OmniMediaBridge && window.OmniMediaBridge.log) {
                window.OmniMediaBridge.log(tag, msg);
            }
        } catch(_) {}
    }

    // 1. Defang Visibility & Focus Snitches
    try {
        Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
        Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
        document.hasFocus = function() { return true; };
    } catch(e) {}

    // Trap property event setters
    try {
        Object.defineProperty(document, 'onvisibilitychange', { get: () => null, set: () => {}, configurable: true });
        Object.defineProperty(window, 'onblur', { get: () => null, set: () => {}, configurable: true });
        Object.defineProperty(window, 'onpagehide', { get: () => null, set: () => {}, configurable: true });
    } catch(e) {}

    // Trap listener registrations that pause background video silently
    const origAddEvent = EventTarget.prototype.addEventListener;
    EventTarget.prototype.addEventListener = function(type, listener, options) {
        if (type === 'visibilitychange' || type === 'webkitvisibilitychange') {
            return;
        }
        if (type === 'blur' || type === 'pagehide' || type === 'freeze') {
            if (this === window || this === document) {
                return;
            }
        }
        return origAddEvent.call(this, type, listener, options);
    };

    // 2. Wrap IntersectionObserver so player element is treated as 100% on-screen
    if (window.IntersectionObserver) {
        try {
            const OrigIO = window.IntersectionObserver;
            window.IntersectionObserver = function(callback, options) {
                const wrappedCallback = function(entries, observer) {
                    const spoofedEntries = entries.map(entry => {
                        if (entry.target && (entry.target.tagName === 'VIDEO' || entry.target.querySelector('video') || entry.target.classList?.contains('html5-video-player'))) {
                            return new Proxy(entry, {
                                get: function(target, prop) {
                                    if (prop === 'isIntersecting') return true;
                                    if (prop === 'intersectionRatio') return 1.0;
                                    return target[prop];
                                }
                            });
                        }
                        return entry;
                    });
                    return callback(spoofedEntries, observer);
                };
                return new OrigIO(wrappedCallback, options);
            };
            window.IntersectionObserver.prototype = OrigIO.prototype;
        } catch(e) {}
    }

    // 3. Hook MediaSession action handlers (YouTube internal player controller)
    if (navigator.mediaSession) {
        navigator.mediaSession.__omniActionHandlers = navigator.mediaSession.__omniActionHandlers || {};
        const origSetAction = navigator.mediaSession.setActionHandler;
        navigator.mediaSession.setActionHandler = function(action, handler) {
            navigator.mediaSession.__omniActionHandlers[action] = handler;
            hostLog('MEDIA_JS', 'Captured navigator.mediaSession action handler: ' + action);
            return origSetAction.call(this, action, handler);
        };
    }

    // 4. Two-Way Host Playback Toggle Command
    window.__omniTogglePlay = function(play) {
        hostLog('MEDIA_JS', 'window.__omniTogglePlay command received (play=' + play + ')');

        let handledBySession = false;
        if (navigator.mediaSession && navigator.mediaSession.__omniActionHandlers) {
            const targetAction = play ? 'play' : 'pause';
            const actionFn = navigator.mediaSession.__omniActionHandlers[targetAction];
            if (typeof actionFn === 'function') {
                try {
                    actionFn();
                    handledBySession = true;
                    hostLog('MEDIA_JS', 'Successfully dispatched to navigator.mediaSession.' + targetAction + '()');
                } catch(e) {
                    hostLog('MEDIA_JS_WARN', 'MediaSession action failed: ' + e.message);
                }
            }
        }

        // Direct HTMLMediaElement control
        const media = Array.from(document.querySelectorAll('video, audio'));
        hostLog('MEDIA_JS', 'Direct control applied to ' + media.length + ' media element(s)');
        media.forEach(m => {
            try {
                if (play) {
                    const p = m.play();
                    if (p && p.catch) p.catch(err => hostLog('MEDIA_JS_WARN', 'play() caught: ' + err.message));
                } else {
                    m.pause();
                }
            } catch(e) {}
        });

        // UI button fallback
        if (!handledBySession) {
            const playBtn = document.querySelector('.ytp-play-button, button.play-button');
            if (playBtn) {
                const label = (playBtn.getAttribute('aria-label') || playBtn.getAttribute('data-title-no-tooltip') || '').toLowerCase();
                const isPaused = label.includes('play');
                if ((play && isPaused) || (!play && !isPaused)) {
                    playBtn.click();
                    hostLog('MEDIA_JS', 'Toggled YouTube player button via DOM click');
                }
            }
        }
    };

    function getMediaTitle() {
        if (navigator.mediaSession && navigator.mediaSession.metadata && navigator.mediaSession.metadata.title) {
            return navigator.mediaSession.metadata.title;
        }
        const ytTitle = document.querySelector('.ytp-title-link, h1.title, .slim-video-metadata-title');
        if (ytTitle && ytTitle.textContent) return ytTitle.textContent.trim();
        return document.title.replace(' - YouTube', '').trim() || 'Audio Track';
    }

    function getMediaArtist() {
        if (navigator.mediaSession && navigator.mediaSession.metadata && navigator.mediaSession.metadata.artist) {
            return navigator.mediaSession.metadata.artist;
        }
        const ytChannel = document.querySelector('#owner-name, #channel-name, .ytm-channel-name');
        if (ytChannel && ytChannel.textContent) return ytChannel.textContent.trim();
        return window.location.hostname;
    }

    function notifyState(isPlaying) {
        if (window.OmniMediaBridge && window.OmniMediaBridge.reportMediaState) {
            const title = getMediaTitle();
            const artist = getMediaArtist();
            hostLog('MEDIA_JS', 'Notifying state -> title: "' + title + '" | artist: "' + artist + '" | isPlaying: ' + isPlaying);
            window.OmniMediaBridge.reportMediaState(title, artist, isPlaying);
        }
    }

    function hookMedia(el) {
        if (el.__omniHooked) return;
        el.__omniHooked = true;
        el.addEventListener('play', () => notifyState(true));
        el.addEventListener('playing', () => notifyState(true));
        el.addEventListener('pause', () => notifyState(false));
        el.addEventListener('ended', () => notifyState(false));
        hostLog('MEDIA_JS', 'Hooked events on ' + el.tagName + ' element');
    }

    document.querySelectorAll('video, audio').forEach(hookMedia);

    try {
        const observer = new MutationObserver((mutations) => {
            mutations.forEach(m => {
                m.addedNodes.forEach(node => {
                    if (node.nodeType === 1) {
                        if (node.tagName === 'VIDEO' || node.tagName === 'AUDIO') hookMedia(node);
                        node.querySelectorAll && node.querySelectorAll('video, audio').forEach(hookMedia);
                    }
                });
            });
        });
        observer.observe(document.documentElement || document.body, { childList: true, subtree: true });
    } catch(e) {}
})();
""".trimIndent()

fun extractDomain(url: String): String {
    return try {
        val clean = if (!url.startsWith("http://") && !url.startsWith("https://")) "https://$url" else url
        val uri = Uri.parse(clean)
        uri.host?.removePrefix("www.") ?: url
    } catch (_: Exception) {
        url
    }
}

fun sanitizeUrlForCopy(rawUrl: String): String {
    if (rawUrl.isEmpty() || rawUrl == "about:blank") return rawUrl
    return try {
        val uri = Uri.parse(rawUrl)
        val host = uri.host?.lowercase(Locale.US) ?: return rawUrl
        val scheme = uri.scheme ?: "https"

        // 1. Google Search Sanitizer (Preserve query & filters only)
        if (host.contains("google.") && uri.path?.contains("/search") == true) {
            val q = uri.getQueryParameter("q")
            if (!q.isNullOrEmpty()) {
                val builder = Uri.Builder()
                    .scheme(scheme)
                    .authority(host)
                    .path(uri.path)
                    .appendQueryParameter("q", q)

                listOf("tbm", "tbs", "udm", "start", "hl").forEach { param ->
                    uri.getQueryParameter(param)?.let { builder.appendQueryParameter(param, it) }
                }
                return builder.build().toString()
            }
        }

        // 2. YouTube Watch Sanitizer (Preserve video ID, playlist, timestamp)
        if (host.contains("youtube.com") && uri.path?.contains("/watch") == true) {
            val v = uri.getQueryParameter("v")
            if (!v.isNullOrEmpty()) {
                val builder = Uri.Builder()
                    .scheme(scheme)
                    .authority(host)
                    .path(uri.path)
                    .appendQueryParameter("v", v)
                listOf("t", "list", "index").forEach { param ->
                    uri.getQueryParameter(param)?.let { builder.appendQueryParameter(param, it) }
                }
                return builder.build().toString()
            }
        }

        if (host == "youtu.be") {
            val videoId = uri.path?.removePrefix("/")
            if (!videoId.isNullOrEmpty()) {
                val builder = Uri.Builder()
                    .scheme(scheme)
                    .authority("youtu.be")
                    .path("/$videoId")
                uri.getQueryParameter("t")?.let { builder.appendQueryParameter("t", it) }
                return builder.build().toString()
            }
        }

        // 3. Amazon ASIN Canonicalizer (/dp/ASIN)
        if (host.contains("amazon.")) {
            val asinRegex = Regex("/(?:dp|gp/product)/([A-Z0-9]{10})")
            val match = asinRegex.find(uri.path ?: "")
            if (match != null) {
                val asin = match.groupValues[1]
                return "$scheme://$host/dp/$asin"
            }
        }

        // 4. Universal Marketing & Tracking Parameter Stripper
        val trackingParams = setOf(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
            "fbclid", "gclid", "gclsrc", "dclid", "msclkid", "twclid", "igshid", "igsh",
            "_ga", "_gl", "_hsenc", "_hsmi", "yclid", "wickedid", "rb_clickid", "s_kwcid",
            "ref", "ref_", "ref_src", "ref_url", "si", "pp", "embeds_referring_euri", "source_ve_path",
            "feature", "oq", "ved", "sclient", "gs_lp", "gs_lcrp", "biw", "bih", "dpr", "ei", "sei",
            "sca_esv", "sca_upv", "pccc", "rdt", "is_from_webapp", "_r", "_d"
        )

        val queryNames = uri.queryParameterNames
        if (queryNames.isEmpty()) {
            return rawUrl
        }

        val builder = uri.buildUpon().clearQuery()
        for (name in queryNames) {
            if (!trackingParams.contains(name.lowercase(Locale.US))) {
                val values = uri.getQueryParameters(name)
                for (v in values) {
                    builder.appendQueryParameter(name, v)
                }
            }
        }

        val result = builder.build().toString()
        result.removeSuffix("?")
    } catch (_: Exception) {
        rawUrl
    }
}

fun normalizeLocalFilePath(rawPath: String): String {
    var path = rawPath.trim()
    try {
        path = Uri.decode(path)
    } catch (_: Exception) {}

    while (path.startsWith("file://")) {
        path = path.removePrefix("file://")
    }
    while (path.startsWith("file:/")) {
        path = path.removePrefix("file:/")
    }
    if (path.startsWith("/sdcard/")) {
        path = "/storage/emulated/0/" + path.removePrefix("/sdcard/")
    } else if (path.startsWith("sdcard/")) {
        path = "/storage/emulated/0/" + path.removePrefix("sdcard/")
    }
    if (!path.startsWith("/") && (path.startsWith("storage/") || path.startsWith("data/"))) {
        path = "/$path"
    }
    return path.trim()
}

val OMNI_SHIELD_BLOCKED_HTML = """
    <!DOCTYPE html>
    <html>
    <head>
        <meta name="viewport" content="width=device-width, initial-scale=1.0">
        <title>Blocked by Omni Shield</title>
        <style>
            body {
                background-color: #0D1117;
                color: #E8EAED;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
                display: flex;
                flex-direction: column;
                align-items: center;
                justify-content: center;
                height: 100vh;
                margin: 0;
                padding: 24px;
                box-sizing: border-box;
                text-align: center;
            }
            .shield-icon { font-size: 54px; margin-bottom: 16px; }
            h1 { color: #F85149; font-size: 22px; margin: 0 0 10px 0; }
            p { color: #8B949E; font-size: 13px; line-height: 1.5; max-width: 320px; margin: 0; }
            .badge {
                margin-top: 24px;
                background: #161B22;
                border: 1px solid rgba(248, 81, 73, 0.4);
                color: #F85149;
                font-size: 11px;
                font-weight: bold;
                padding: 6px 12px;
                border-radius: 12px;
            }
        </style>
    </head>
    <body>
        <div class="shield-icon">🛡️</div>
        <h1>Access Strictly Restricted</h1>
        <p>Omni Shield is permanently active in microkernel hardware mode. Explicit adult content and domains are restricted at all times.</p>
        <div class="badge">HARDCODED SENTINEL ACTIVE</div>
    </body>
    </html>
""".trimIndent()

private val ADULT_DOMAINS = setOf(
    "pornhub", "xvideos", "xnxx", "xhamster", "onlyfans", "chaturbate", "redtube",
    "youporn", "spankbang", "tube8", "beeg", "stripchat", "cam4", "brazzers",
    "bangbros", "naughtyamerica", "eporner", "tnaflix", "rule34", "erome", "fapello",
    "heavy-r", "motherless", "literotica", "danbooru", "gelbooru", "e-hentai",
    "nhentai", "hitomi", "livejasmin", "myfreecams", "camsoda", "imlive",
    "thothub", "coomer", "kemono", "hqporner", "daftsex", "vporn", "redgifs",
    "pornhat", "sunporno", "nuvid", "txxx", "cumlouder", "porndoe", "upornia",
    "nudostar", "bunkr", "fansly", "manyvids", "simpcity", "cyberdrop"
)

private val DISTRACTION_DOMAINS = setOf(
    "twitter", "twitter.com", "x.com", "twimg.com", "sotwe.com", "twstalker.com",
    "nitter.net", "nitter.poast.org", "nitter.privacydev.net", "xcancel.com", "twiiit.com",
    "twitter-viewer.com", "twitterwebviewer.com", "twexapi.io", "xquik.com", "postel.app",
    "fxtwitter.com", "vxtwitter.com", "fixupx.com",
    "bsky.app", "bsky.social", "threads.net", "threads.com",
    "reddit", "reddit.com", "old.reddit.com", "redd.it",
    "instagram", "tiktok", "facebook", "tumblr", "pinterest",
    "4chan", "4chan.org", "8kun", "8kun.top", "4plebs.org", "archived.moe", "desuarchive.org",
    "snapchat", "tinder", "bumble", "badoo", "of.com", "fansly",
    "vk.com", "ok.ru", "my.mail.ru",
    "mastodon.social", "mastodon.art", "mstdn.jp", "pawoo.net", "baraag.net",
    "misskey.io", "misskey.art", "fedibird.com",
    "lemmy.world", "lemmynsfw.com", "sh.itjust.works", "fedia.io", "kbin.social",
    "minds.com", "mewe.com",
    "discord.com", "discordapp.com", "discordapp.net",
    "pixiv.net", "fanbox.cc", "fantia.jp", "unifans.io",
    "deviantart.com", "newgrounds.com", "flickr.com",
    "furaffinity.net", "inkbunny.net", "weasyl.com", "sofurry.com", "pillowfort.social", "picarto.tv",
    "itch.io", "steampowered.com", "steamcommunity.com",
    "patreon.com", "subscribestar.com", "subscribestar.adult", "boosty.to",
    "vimeo.com", "dailymotion.com", "odysee.com", "bitchute.com",
    "blogspot.com", "wordpress.com", "medium.com", "substack.com",
    "archiveofourown.org", "soundgasm.net",
    "linktr.ee", "beacons.ai", "allmylinks.com", "carrd.co",
    "imgchest.com", "catbox.moe", "pixeldrain.com", "gofile.io", "mega.nz", "archive.org",
    "yandex.com", "yandex.ru", "search.brave.com", "qwant.com"
)

val EXTENSIVE_EXPLICIT_TOKENS = setOf(
    "porn", "porno", "xxx", "hentai", "jav", "incest", "milf", "milfs", "gangbang",
    "blowjob", "handjob", "cumshot", "deepthroat", "masturbat", "masturbation",
    "creampie", "shemale", "cuckold", "bdsm", "camgirl", "stripclub", "hardcoresex",
    "nude", "nudes", "nudity", "naked", "sex", "sexy", "sexx", "pussy", "pussies",
    "tits", "titties", "titty", "boobs", "boobies", "dick", "dicks", "cock", "cocks",
    "vagina", "penis", "slut", "sluts", "whore", "whores", "rule34", "danbooru",
    "gelbooru", "e-hentai", "nhentai", "hitomi", "thothub", "coomer", "kemono",
    "squirt", "dildo", "vibrator", "stepmom", "stepbro", "futa", "erotica", "erotic",
    "fetish", "kink", "bondage", "orgasm", "escorts", "smut", "doujin", "bitch",
    "cunt", "faggot", "motherfucker", "camshow", "stripchat", "chaturbate",
    "spankbang", "xvideos", "pornhub", "eporner", "beeg", "naughtyamerica",
    "brazzers", "bangbros", "faketaxi", "publicagent", "onlyfans", "fansly",
    "manyvids", "loyalfans", "xhamster", "redtube", "xnxx", "xnx", "tube8",
    "youporn", "nsfw", "gore", "bestiality", "zoophilia", "necrophilia",
    "pedophile", "loli", "shota", "snuff", "scat", "pegging", "gloryhole",
    "bukkake", "threesome", "swinger", "cuck", "jerkoff", "joi", "ceb",
    "sph", "sissy", "chastity", "findom", "footfetish", "dominatrix",
    "submissive", "hentaigasm", "hanime", "asshole", "buttplug", "anal",
    "facesitting", "facial", "cum", "swallow", "redgifs"
)

private var lastFocusLockCheckTime = 0L
private var cachedFocusLockState = false

fun resetFocusLockCache() {
    lastFocusLockCheckTime = 0L
}

fun isFocusLockActive(context: android.content.Context): Boolean {
    val now = System.currentTimeMillis()
    if (now - lastFocusLockCheckTime < 500L) return cachedFocusLockState

    var isActive = false

    // 1. Automatic Night Curfew (10:00 PM – 6:00 AM)
    val cal = java.util.Calendar.getInstance()
    val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
    if (hour >= 22 || hour < 6) {
        isActive = true
    }

    if (!isActive) {
        try {
            // 2. Check ScrollLock (both self-imposed 1-hour lock and 30m doomscroll penalty box)
            val slState = java.io.File(context.getDir("plugins_data", android.content.Context.MODE_PRIVATE), "scroll_lock/scroll_lock_state.json")
            if (slState.exists()) {
                val json = org.json.JSONObject(slState.readText(Charsets.UTF_8))
                val manualUntil = json.optLong("manual_lock_until_ms", 0L)
                val penaltyUntil = json.optLong("penalty_until_ms", 0L)
                if (now < manualUntil || now < penaltyUntil) {
                    isActive = true
                }
            }

            // 3. Check FocusShield (checking config/ subpath & root, and manual_lock_until_ms)
            val fsDirs = listOf(
                java.io.File(context.getDir("plugins_data", android.content.Context.MODE_PRIVATE), "focus_shield/config/focus_shield_state.json"),
                java.io.File(context.getDir("plugins_data", android.content.Context.MODE_PRIVATE), "focus_shield/focus_shield_state.json")
            )
            for (fsFile in fsDirs) {
                if (fsFile.exists() && !isActive) {
                    val json = org.json.JSONObject(fsFile.readText(Charsets.UTF_8))
                    val manualUntil = json.optLong("manual_lock_until_ms", 0L)
                    val lockUntil = json.optLong("lock_until_ms", 0L)
                    val isExplicitActive = json.optBoolean("is_active", false)
                    if (now < manualUntil || now < lockUntil || isExplicitActive) {
                        isActive = true
                        break
                    }
                }
            }
        } catch (_: Exception) {}
    }

    cachedFocusLockState = isActive
    lastFocusLockCheckTime = now
    return isActive
}

fun buildFocusWatchdogScript(): String {
    val regexStr = EXTENSIVE_EXPLICIT_TOKENS.joinToString("|")
    return """
    (function() {
        if (window.__omniFocusWatchdogActive) return;
        const host = (window.location.hostname || '').toLowerCase();
        if (host.includes('aistudio.google.com') || host.includes('localhost') || host.includes('127.0.0.1')) {
            return;
        }
        window.__omniFocusWatchdogActive = true;
        const badWords = new RegExp('\\b(' + '$regexStr' + ')\\b', 'i');
        
        function checkText(txt) {
            if (txt && badWords.test(txt)) {
                if (window.OmniFocusBridge) window.OmniFocusBridge.violationDetected();
                return true;
            }
            return false;
        }
        
        ['input', 'change', 'keyup'].forEach(evt => {
            document.addEventListener(evt, e => {
                const target = e.target;
                if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable || target.getAttribute('contenteditable') === 'true')) {
                    const val = target.value || target.innerText || target.textContent;
                    if (checkText(val)) {
                        try { target.value = ''; target.innerText = ''; target.textContent = ''; } catch(_) {}
                    }
                }
            }, true);
        });
        
        setInterval(() => {
            document.querySelectorAll('input, textarea, [contenteditable="true"]').forEach(el => {
                const val = el.value || el.innerText || el.textContent;
                if (checkText(val)) {
                    try { el.value = ''; el.innerText = ''; el.textContent = ''; } catch(_) {}
                }
            });
        }, 2000);
    })();
    """.trimIndent()
}

fun isOmniShieldBlocked(rawUrl: String?, context: android.content.Context? = null): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val clean = rawUrl.lowercase(Locale.US).trim()
    if (clean == "about:blank" ||
        clean.startsWith("http://localhost") ||
        clean.startsWith("http://127.0.0.1") ||
        clean.contains("aistudio.google.com") ||
        clean.contains("generativelanguage.googleapis.com") ||
        clean.contains("alkalimakersuite")) return false

    val isFocusLocked = context != null && isFocusLockActive(context)
    val activeDomains = if (isFocusLocked) ADULT_DOMAINS + DISTRACTION_DOMAINS else ADULT_DOMAINS
    val activeTokens = EXTENSIVE_EXPLICIT_TOKENS

    try {
        val uri = Uri.parse(if (!clean.startsWith("http://") && !clean.startsWith("https://")) "https://$clean" else clean)
        val host = uri.host?.lowercase(Locale.US) ?: clean

        // 1. Search Engine Exemption: Query strings on engines are guarded by enforceSafeSearch, not domain evictions
        val isSearchEngine = host.contains("google.") || host.contains("duckduckgo.com") ||
                             host.contains("bing.com") || host.contains("ecosia.org")
        if (isSearchEngine) {
            return false
        }

        // 2. Strict Host-Only Domain Boundary Matching (Prevents URL path/query false alarms)
        for (domain in activeDomains) {
            val cleanDomain = domain.removePrefix("www.").lowercase(Locale.US)
            val matches = if (cleanDomain.contains(".")) {
                host == cleanDomain || host.endsWith(".$cleanDomain")
            } else {
                host == "$cleanDomain.com" || host.endsWith(".$cleanDomain.com") || host.split('.').contains(cleanDomain)
            }
            if (matches) return true
        }

        // 3. Exact word tokens (split on non-alphanumeric delimiters)
        val tokens = clean.split(Regex("[^a-z0-9]")).filter { it.length >= 3 }
        for (token in tokens) {
            if (activeTokens.contains(token)) {
                // Protect engineering keywords against ambiguous roots
                if (token == "anal" && (clean.contains("analytics") || clean.contains("analysis") || clean.contains("analog") || clean.contains("analyze"))) continue
                if (token == "cock" && (clean.contains("peacock") || clean.contains("cocktail") || clean.contains("cockpit"))) continue
                return true
            }
        }

        // 4. Substring matching for distinct compound explicit words (skipping ambiguous roots)
        val ambiguousTokens = setOf("anal", "cock", "dick", "cuck", "tit", "tits", "jerk")
        for (token in activeTokens) {
            if (token.length >= 4 && !ambiguousTokens.contains(token) && clean.contains(token)) {
                return true
            }
        }

        // 5. Word-boundary regex for short high-risk tokens
        val shortExplicitRegex = Regex("(?:^|[^a-z])(sex|xxx|cum|fap|joi|sph)(?:[^a-z]|$)")
        if (shortExplicitRegex.containsMatchIn(clean)) return true
    } catch (_: Exception) {
        for (domain in activeDomains) {
            val cleanDomain = domain.removePrefix("www.").lowercase(Locale.US)
            if (clean.contains(cleanDomain)) return true
        }
    }
    return false
}

fun enforceSafeSearch(rawUrl: String): String {
    return try {
        val uri = Uri.parse(rawUrl)
        val host = uri.host?.lowercase(Locale.US) ?: return rawUrl

        if (host.contains("google.") && uri.path?.contains("/search") == true) {
            return uri.buildUpon().appendQueryParameter("safe", "active").build().toString()
        }

        if (host.contains("duckduckgo.com")) {
            return uri.buildUpon().appendQueryParameter("kp", "1").build().toString()
        }

        if (host.contains("bing.com") && uri.path?.contains("/search") == true) {
            return uri.buildUpon().appendQueryParameter("adlt", "strict").build().toString()
        }

        if (host.contains("youtube.com") || host == "youtu.be") {
            return uri.buildUpon().appendQueryParameter("safe", "strict").build().toString()
        }

        if (host.contains("reddit.com")) {
            return uri.buildUpon()
                .appendQueryParameter("include_over_18", "0")
                .appendQueryParameter("nsfw", "0")
                .build().toString()
        }

        rawUrl
    } catch (_: Exception) {
        rawUrl
    }
}

fun sanitizeSafeUrl(rawUrl: String?, context: android.content.Context? = null): String {
    if (rawUrl.isNullOrBlank() || rawUrl == "about:blank") return "about:blank"
    val trimmed = rawUrl.trim()
    if (isOmniShieldBlocked(trimmed, context)) {
        return "about:blank"
    }
    val safeEnforced = enforceSafeSearch(trimmed)
    if (safeEnforced.length > 1200) {
        val cleanBase = safeEnforced.substringBefore('?')
        return if (cleanBase.length in 1..1200) cleanBase else "about:blank"
    }
    return safeEnforced
}

fun isLocalFilePath(input: String): Boolean {
    val clean = input.trim().lowercase()
    return clean.startsWith("/") ||
           clean.startsWith("file:") ||
           clean.startsWith("content:") ||
           clean.startsWith("sdcard/") ||
           clean.startsWith("storage/") ||
           clean.endsWith(".html") ||
           clean.endsWith(".htm") ||
           (clean.contains("localhost") && (clean.contains("/ide") || clean.contains("vault_")))
}

private fun isBitmapPureBlack(bitmap: android.graphics.Bitmap): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return true
    val steps = 5
    for (iy in 1..steps) {
        val y = ((h * iy) / (steps + 1)).coerceIn(0, h - 1)
        for (ix in 1..steps) {
            val x = ((w * ix) / (steps + 1)).coerceIn(0, w - 1)
            val px = bitmap.getPixel(x, y)
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r >= 5 || g >= 5 || b >= 5) return false
        }
    }
    return true
}

fun android.webkit.WebView.captureThumbnail(): android.graphics.Bitmap? {
    if (width <= 0 || height <= 0) return null
    return try {
        val scale = 0.5f
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.RGB_565)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.scale(scale, scale)
        draw(canvas)
        if (isBitmapPureBlack(bitmap)) {
            bitmap.recycle()
            null
        } else {
            bitmap
        }
    } catch (_: Exception) {
        null
    }
}

fun android.webkit.WebView.captureThumbnailAsync(onDone: (android.graphics.Bitmap?) -> Unit) {
    if (width <= 0 || height <= 0) {
        onDone(null)
        return
    }
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
        visibility != android.view.View.VISIBLE ||
        !isAttachedToWindow
    ) {
        onDone(captureThumbnail())
        return
    }

    var ctx: android.content.Context? = context
    var act: android.app.Activity? = null
    while (ctx is android.content.ContextWrapper) {
        if (ctx is android.app.Activity) {
            act = ctx
            break
        }
        ctx = ctx.baseContext
    }
    val win = act?.window
    val decor = win?.decorView
    if (win == null || decor == null || decor.width <= 0 || decor.height <= 0) {
        onDone(captureThumbnail())
        return
    }

    val loc = IntArray(2)
    getLocationInWindow(loc)
    val left = loc[0].coerceAtLeast(0)
    val top = loc[1].coerceAtLeast(0)
    val right = (loc[0] + width).coerceAtMost(decor.width)
    val bottom = (loc[1] + height).coerceAtMost(decor.height)
    if (right - left < 8 || bottom - top < 8) {
        onDone(captureThumbnail())
        return
    }

    val scale = 0.5f
    val w = ((right - left) * scale).toInt().coerceAtLeast(1)
    val h = ((bottom - top) * scale).toInt().coerceAtLeast(1)
    val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.RGB_565)
    val srcRect = android.graphics.Rect(left, top, right, bottom)
    val handler = android.os.Handler(android.os.Looper.getMainLooper())
    val finished = java.util.concurrent.atomic.AtomicBoolean(false)

    val timeoutRunnable = Runnable {
        if (finished.compareAndSet(false, true)) {
            try { bitmap.recycle() } catch (_: Exception) {}
            onDone(captureThumbnail())
        }
    }
    handler.postDelayed(timeoutRunnable, 120L)

    try {
        android.view.PixelCopy.request(win, srcRect, bitmap, { copyResult ->
            handler.removeCallbacks(timeoutRunnable)
            if (finished.compareAndSet(false, true)) {
                if (copyResult == android.view.PixelCopy.SUCCESS && !isBitmapPureBlack(bitmap)) {
                    onDone(bitmap)
                } else {
                    try { bitmap.recycle() } catch (_: Exception) {}
                    onDone(captureThumbnail())
                }
            } else {
                try { bitmap.recycle() } catch (_: Exception) {}
            }
        }, handler)
    } catch (_: Exception) {
        handler.removeCallbacks(timeoutRunnable)
        if (finished.compareAndSet(false, true)) {
            try { bitmap.recycle() } catch (_: Exception) {}
            onDone(captureThumbnail())
        }
    }
}

fun handleExternalUri(context: android.content.Context, url: String, view: android.webkit.WebView?, bridge: com.omni.hub.api.HostBridge): Boolean {
    if (url.startsWith("http://") || url.startsWith("https://")) {
        if (url.contains("play.google.com/store/apps/details")) {
            val uri = Uri.parse(url)
            val pkg = uri.getQueryParameter("id")
            if (!pkg.isNullOrEmpty()) {
                val marketIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
                    setPackage("com.android.vending")
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                return try {
                    context.startActivity(marketIntent)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
        return false
    }

    if (url.startsWith("intent://")) {
        return try {
            val parsedIntent = android.content.Intent.parseUri(url, android.content.Intent.URI_INTENT_SCHEME).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolveInfo = context.packageManager.resolveActivity(parsedIntent, 0)
            if (resolveInfo != null) {
                context.startActivity(parsedIntent)
                true
            } else {
                val fallbackUrl = parsedIntent.getStringExtra("browser_fallback_url")
                if (!fallbackUrl.isNullOrEmpty()) {
                    view?.loadUrl(fallbackUrl)
                    true
                } else {
                    val pkg = parsedIntent.`package`
                    if (!pkg.isNullOrEmpty()) {
                        val marketIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(marketIntent)
                        true
                    } else false
                }
            }
        } catch (e: Exception) {
            bridge.log("INTENT_ERR", "Could not dispatch intent URI: ${e.message}")
            false
        }
    }

    if (url.startsWith("market://")) {
        return try {
            val marketIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(marketIntent)
            true
        } catch (e: Exception) {
            val pkg = Uri.parse(url).getQueryParameter("id")
            if (!pkg.isNullOrEmpty()) {
                view?.loadUrl("https://play.google.com/store/apps/details?id=$pkg")
                true
            } else false
        }
    }

    return try {
        val genericIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(genericIntent)
        true
    } catch (e: Exception) {
        bridge.log("INTENT_WARN", "No handler for scheme: $url")
        false
    }
}

fun saveHtmlSnapshot(context: android.content.Context, bridge: com.omni.hub.api.HostBridge, rawHtml: String, prefix: String = "DOM_Dump"): String {
    val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())
    val filename = "${prefix}_$timestamp.html"
    var savedToDownloads = false

    try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val contentValues = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/html")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/OmniSnapshots")
            }
            val uri = context.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(rawHtml.toByteArray(Charsets.UTF_8))
                }
                savedToDownloads = true
            }
        } else {
            val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            val targetDir = java.io.File(downloadsDir, "OmniSnapshots").apply { mkdirs() }
            val targetFile = java.io.File(targetDir, filename)
            java.io.FileOutputStream(targetFile).use { os ->
                os.write(rawHtml.toByteArray(Charsets.UTF_8))
            }
            savedToDownloads = true
        }
    } catch (e: Exception) {
        bridge.log("DOM_SNAPSHOT_ERR", "Downloads folder write failed: ${e.message}")
    }

    bridge.saveFile("snapshots/$filename", rawHtml.toByteArray(Charsets.UTF_8))
    val locationMsg = if (savedToDownloads) "Downloads/OmniSnapshots/$filename" else "snapshots/$filename"
    bridge.log("DOM_SNAPSHOT", "Saved DOM snapshot: $locationMsg (${rawHtml.length} bytes)")
    bridge.showToast("✅ Saved DOM to $locationMsg")
    return locationMsg
}
fun getAnalyticsTodayKey(timeMs: Long = System.currentTimeMillis()): String {
    return java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(timeMs))
}

fun getLastNDaysKeys(days: Int = 7, nowMs: Long = System.currentTimeMillis()): List<String> {
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
    val keys = mutableListOf<String>()
    cal.add(java.util.Calendar.DAY_OF_YEAR, -(days - 1))
    repeat(days) {
        keys.add(fmt.format(cal.time))
        cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
    }
    return keys
}

fun getLastPacificMidnightMs(nowMs: Long = System.currentTimeMillis()): Long {
    val ptZone = java.util.TimeZone.getTimeZone("America/Los_Angeles")
    val cal = java.util.Calendar.getInstance(ptZone).apply {
        timeInMillis = nowMs
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

fun getNextPacificMidnightMs(nowMs: Long = System.currentTimeMillis()): Long {
    val ptZone = java.util.TimeZone.getTimeZone("America/Los_Angeles")
    val cal = java.util.Calendar.getInstance(ptZone).apply {
        timeInMillis = nowMs
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
        add(java.util.Calendar.DAY_OF_MONTH, 1)
    }
    return cal.timeInMillis
}

fun isQuotaCurrentlyActive(lastQuotaHitTimestamp: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
    if (lastQuotaHitTimestamp <= 0L) return false
    return lastQuotaHitTimestamp >= getLastPacificMidnightMs(nowMs)
}
fun isImageModelOrConfig(
    model: String = "",
    outputFormat: String = "",
    aspectRatio: String = "",
    resolution: String = ""
): Boolean {
    if (outputFormat.isNotBlank() || aspectRatio.isNotBlank() || resolution.isNotBlank()) return true
    val lower = model.trim().lowercase(Locale.US)
    if (lower.isEmpty()) return false
    return lower.contains("imagen") ||
        lower.contains("-image") ||
        lower.contains("image-") ||
        lower.endsWith("image") ||
        lower.contains("nano-banana") ||
        lower.contains("nanobanana") ||
        lower.contains("banana")
}