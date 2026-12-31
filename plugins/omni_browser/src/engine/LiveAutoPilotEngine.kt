package com.omni.plugin.browser.engine

import android.webkit.WebView
import com.omni.hub.api.HostBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Dedicated Engine managing live on-screen AI Studio scraping,
 * conditional virtualizer autoscroll, and Nexus Python tool dispatch.
 */
object LiveAutoPilotEngine {

    fun arm(webView: WebView?, bridge: HostBridge, showToast: Boolean = true) {
        if (webView == null) return
        if (showToast) bridge.showToast("⚡ Live AI Auto-Pilot Armed!")
        bridge.log("AUTOPILOT_PIPELINE", "🟢 [ARMED] Live Auto-Pilot is now ACTIVE and watching AI Studio.")
        webView.evaluateJavascript(buildSentinelScript(), null)
        val auditCall = if (showToast) {
            "if (typeof window.__omniAuditArmedTurn === 'function') window.__omniAuditArmedTurn(true);"
        } else ""
        webView.evaluateJavascript(
            "window.__omniLiveAutoPilotActive = true; $auditCall",
            null
        )
    }

    fun disarm(webView: WebView?, bridge: HostBridge, showToast: Boolean = true) {
        if (webView == null) return
        if (showToast) bridge.showToast("Live Auto-Pilot Disarmed")
        bridge.log("AUTOPILOT_PIPELINE", "🔴 [DISARMED] Live Auto-Pilot deactivated. All scrapers silenced.")
        webView.evaluateJavascript("window.__omniLiveAutoPilotActive = false; window.__omniPendingLiveFinish = false;", null)
    }

    fun syncOnPageFinished(webView: WebView?, url: String?, isArmed: Boolean) {
        if (webView == null || url == null || !url.contains("aistudio.google.com")) return
        webView.evaluateJavascript(buildSentinelScript(), null)
        if (isArmed) {
            webView.evaluateJavascript("window.__omniLiveAutoPilotActive = true;", null)
        }
    }

    fun executeLivePython(
        code: String,
        webView: WebView?,
        bridge: HostBridge,
        coroutineScope: CoroutineScope,
        onStatusChanged: (String) -> Unit
    ) {
        if (webView == null) return
        onStatusChanged("Executing on Nexus...")
        bridge.showToast("🐍 Running Python script on Nexus...")
        bridge.log("LIVE_AUTO", "Executing Python on Nexus:\n$code")

        val streamBuffer = StringBuilder()

        bridge.executePython(
            code = code,
            onOutput = { chunk ->
                streamBuffer.append(chunk)
                bridge.log("LIVE_PYTHON_STREAM", chunk)
            },
            onComplete = { success, output ->
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    onStatusChanged("Watching")
                    val effectiveOutput = if (output.isNotBlank()) output.trim() else streamBuffer.toString().trim()
                    bridge.log("LIVE_AUTO", "Python finished (success=$success, outputLen=${effectiveOutput.length})")
                    deliverPythonResult(webView, bridge, success, effectiveOutput)
                }
            }
        )
    }

    private fun deliverPythonResult(
        webView: WebView,
        bridge: HostBridge,
        success: Boolean,
        output: String
    ) {
        var cleanOutput = output
        var attachedFileName: String? = null
        var attachedBase64: String? = null
        var attachedMime: String? = null

        // Detect ATTACH_FILE: /path/to/file marker
        val marker = "ATTACH_FILE:"
        if (output.contains(marker)) {
            val lines = output.lines()
            val fileLine = lines.find { it.trim().startsWith(marker) }
            if (fileLine != null) {
                val filePath = fileLine.substringAfter(marker).trim()
                val targetFile = java.io.File(filePath)
                if (targetFile.exists() && targetFile.isFile) {
                    try {
                        val bytes = targetFile.readBytes()
                        attachedBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                        attachedFileName = targetFile.name
                        attachedMime = com.omni.plugin.browser.utils.resolveMimeType(targetFile)
                        bridge.log("LIVE_AUTO", "📎 Ingested attachment: ${targetFile.name} (${bytes.size} bytes)")
                        cleanOutput = lines.filter { !it.trim().startsWith(marker) }.joinToString("\n").trim()
                    } catch (e: Exception) {
                        bridge.log("LIVE_AUTO_ERR", "Failed reading attachment: ${e.message}")
                    }
                }
            }
        }

        val prefix = if (success) "[Python Output]:\n" else "[Python Error]:\n"
        val fullText = prefix + cleanOutput
        val escapedText = JSONObject.quote(fullText)
        val escapedName = if (attachedFileName != null) JSONObject.quote(attachedFileName) else "null"
        val escapedB64 = if (attachedBase64 != null) JSONObject.quote(attachedBase64) else "null"
        val escapedMime = if (attachedMime != null) JSONObject.quote(attachedMime) else "null"

        bridge.log("LIVE_AUTO", "Delivering result to AI Studio (${cleanOutput.length} chars, file=$attachedFileName)")
        val deliveryScript = """
            (function() {
                if (typeof window.__omniDeliverPythonResult === 'function') {
                    window.__omniDeliverPythonResult($escapedText, $escapedName, $escapedB64, $escapedMime);
                    return 'DELIVERED';
                } else {
                    if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                        window.OmniPythonBridge.log('LIVE_AUTO_ERR', 'window.__omniDeliverPythonResult is missing on page (loc=' + window.location.href + ')');
                    }
                    return 'MISSING_DELIVERY_FN';
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(deliveryScript) { evalResult ->
            bridge.log("LIVE_AUTO", "Delivery evaluateJavascript callback returned: $evalResult")
        }
    }

    fun buildSentinelScript(): String {
        return """
            (function() {
                if (window.__omniSentinelInterval) {
                    clearInterval(window.__omniSentinelInterval);
                }

                const delay = (ms) => new Promise(r => setTimeout(r, ms));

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

                // 🛡️ 24/7 Visibility Spoof: Deceive Angular/DOM renderer to keep streaming active even when tab/app is backgrounded
                try {
                    Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
                    Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
                    Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });
                    Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
                    document.hasFocus = maskNative(function hasFocus() { return true; }, 'hasFocus');
                } catch(_) {}

                // Trap visibility change listeners so AI Studio doesn't freeze its rendering loop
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

                // 🛡️ Background rAF Unchoker: Force token typing into DOM even when tab/app is in background!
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

                        // If backgrounded, native rAF stalls. Fallback timer fires so tokens mount to DOM!
                        const timeoutId = setTimeout(function() {
                            if (!executed) {
                                executed = true;
                                pendingCallbacks.delete(id);
                                try { if (nativeId !== null) origCancelRaf.call(window, nativeId); } catch(_) {}
                                cb(performance.now());
                            }
                        }, 24 + Math.floor(Math.random() * 10));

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

                function hookPromptSubmission() {
                    const runBtn = document.querySelector('ms-run-button button, button.ctrl-enter-submits, button[type="submit"]');
                    if (runBtn && !runBtn.__omniHooked) {
                        runBtn.__omniHooked = true;
                        runBtn.addEventListener('click', function() {
                            if (window.__omniWire && window.__omniWire.notifyUserPrompt) {
                                window.__omniWire.notifyUserPrompt();
                            }
                            if (!window.__omniWireHooked && window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.recordPrompt) {
                                window.OmniAnalyticsBridge.recordPrompt(window.__omniProfileId || 'default');
                            }
                        }, true);
                    }
                    const ta = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                    if (ta && !ta.__omniHooked) {
                        ta.__omniHooked = true;
                        ta.addEventListener('keydown', function(e) {
                            if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
                                if (window.__omniWire && window.__omniWire.notifyUserPrompt) {
                                    window.__omniWire.notifyUserPrompt();
                                }
                                if (!window.__omniWireHooked && window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.recordPrompt) {
                                    window.OmniAnalyticsBridge.recordPrompt(window.__omniProfileId || 'default');
                                }
                            }
                        }, true);
                    }
                }

                function checkQuotaErrors() {
                    const errorTargets = document.querySelectorAll('ms-banner .error-banner-message, ms-global-banner, .chat-turn-container.model .model-error, ms-chat-turn .model-error, .cdk-overlay-container .mat-mdc-simple-snack-bar, .cdk-overlay-container mat-snack-bar-container, .mat-mdc-snack-bar-label, .model-error');
                    const now = Date.now();
                    for (const el of errorTargets) {
                        const txt = (el.innerText || el.textContent || '').trim();
                        const lower = txt.toLowerCase();
                        if (lower.includes('quota') || lower.includes('resource has been exhausted') || lower.includes('resource_exhausted') || lower.includes('rate limit') || lower.includes('429')) {
                            const snippet = txt.slice(0, 140);
                            if (el.getAttribute('data-omni-quota-logged') !== 'true') {
                                el.setAttribute('data-omni-quota-logged', 'true');
                                if (window.__omniLastDomQuotaTxt === snippet && (now - (window.__omniLastDomQuotaAt || 0)) < 10000) {
                                    continue;
                                }
                                window.__omniLastDomQuotaTxt = snippet;
                                window.__omniLastDomQuotaAt = now;
                                var domQType = 'TEXT';
                                try {
                                    var loc = (window.location && window.location.href ? window.location.href : '').toLowerCase();
                                    var modelEl = document.querySelector('ms-model-setting mat-select, mat-select[aria-label*="Model"], ms-model-switcher button');
                                    var modelTxt = modelEl ? (modelEl.textContent || '').toLowerCase() : '';
                                    var arEl = document.querySelector('mat-select[aria-label="Aspect ratio"]');
                                    var imgToggle = Array.from(document.querySelectorAll('ms-button-toggle button[role="radio"][aria-checked="true"]'))
                                        .some(function(btn) { return (btn.textContent || '').toLowerCase().indexOf('images') !== -1; });
                                    if (window.__omniSessionIsImageMode === true ||
                                        lower.indexOf('imagen') !== -1 || lower.indexOf('image generation') !== -1 ||
                                        loc.indexOf('imagen') !== -1 || loc.indexOf('-image') !== -1 || loc.indexOf('nano-banana') !== -1 ||
                                        modelTxt.indexOf('imagen') !== -1 || modelTxt.indexOf('image') !== -1 || modelTxt.indexOf('banana') !== -1 ||
                                        (arEl && arEl.offsetParent !== null) || imgToggle) {
                                        domQType = 'IMAGE';
                                    }
                                } catch(_) {}
                                if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportTypedQuotaHit) {
                                    window.OmniAnalyticsBridge.reportTypedQuotaHit(window.__omniProfileId || 'default', domQType, snippet);
                                } else if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportQuotaHit) {
                                    window.OmniAnalyticsBridge.reportQuotaHit(window.__omniProfileId || 'default', snippet);
                                }
                            }
                        }
                    }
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
                    if (document.querySelector('.run-button.stoppable, ms-run-button .stoppable-spinner, ms-run-button .stoppable-stop, button.stoppable')) {
                        return true;
                    }
                    const allTurns = document.querySelectorAll('ms-chat-turn');
                    const lastTurn = allTurns.length > 0 ? allTurns[allTurns.length - 1] : null;
                    if (lastTurn && lastTurn.querySelector('.thinking-progress-icon.in-progress, ms-thought-chunk .in-progress, [class*="thinking-progress-icon"][class*="in-progress"], loading-indicator, .loading-indicator, mat-spinner, mat-progress-bar')) {
                        return true;
                    }
                    return false;
                }

                function extractXmlActionBlocks(text) {
                    const out = { cxpBlocks: [], pullBlocks: [] };
                    if (!text) return out;

                    const normalized = String(text).replace(/\r\n/g, '\n').replace(/\r/g, '\n');
                    const OP_TAGS = [
                        'replace_block', 'create_file', 'delete_file', 'rename_file',
                        'export_files', 'insert_after', 'insert_before',
                        'replace_between_anchors', 'pull_files', 'omni_action'
                    ];
                    const MUTATION_TAGS = new Set([
                        'replace_block', 'create_file', 'delete_file', 'rename_file',
                        'export_files', 'insert_after', 'insert_before', 'replace_between_anchors'
                    ]);
                    const VALID_ATTR_RX = /(?:file|file_path|to|files|paths|mode|project|repo|name)\s*=/i;
                    const nextLineOpRx = new RegExp('\\n[ \\t]*<(?:' + OP_TAGS.join('|') + ')\\b[^>]*?(?:file|file_path|project|repo|mode|files|paths|name)\\s*=', 'i');

                    function findTagEnd(str, startIdx) {
                        let quote = null;
                        for (let i = startIdx + 1; i < str.length; i++) {
                            const ch = str[i];
                            if (quote) {
                                if (ch === quote && str[i - 1] !== '\\') quote = null;
                            } else {
                                if (ch === '"' || ch === "'") quote = ch;
                                else if (ch === '>') return i;
                            }
                        }
                        return -1;
                    }

                    function hasOpenTag(inner, tagName) {
                        return new RegExp('<' + tagName + '(?:\\s+[^>]*)?>', 'i').test(inner);
                    }

                    function hasCloseTag(inner, tagName) {
                        return new RegExp('</' + tagName + '\\s*>', 'i').test(inner);
                    }

                    function extractTagPair(inner, tagName) {
                        const openRx = new RegExp('<' + tagName + '(?:\\s+[^>]*)?>', 'i');
                        const closeRx = new RegExp('</' + tagName + '\\s*>', 'i');
                        const om = openRx.exec(inner);
                        if (!om) return { found: false, hasOpen: false, hasClose: false, value: null };
                        const afterOpen = om.index + om[0].length;
                        const cm = closeRx.exec(inner.slice(afterOpen));
                        if (!cm) {
                            return { found: false, hasOpen: true, hasClose: false, openIndex: om.index, afterOpenIndex: afterOpen, value: null };
                        }
                        return {
                            found: true,
                            hasOpen: true,
                            hasClose: true,
                            openIndex: om.index,
                            afterOpenIndex: afterOpen,
                            value: inner.slice(afterOpen, afterOpen + cm.index)
                        };
                    }

                    function scanSegment(rawText) {
                        const res = { mutationCount: 0, pullCount: 0, validOpRanges: [] };
                        if (!rawText) return res;
                        const opTokenRx = new RegExp('<(' + OP_TAGS.join('|') + ')\\b', 'gi');
                        let cursor = 0;

                        while (cursor < rawText.length) {
                            opTokenRx.lastIndex = cursor;
                            const m = opTokenRx.exec(rawText);
                            if (!m) break;

                            const tagStart = m.index;
                            const actionName = m[1].toLowerCase();
                            const headerEnd = findTagEnd(rawText, tagStart);
                            if (headerEnd === -1) break;

                            const tagHeader = rawText.slice(tagStart, headerEnd + 1);
                            const isSelfClosing = /\/\s*>$/.test(tagHeader);

                            let effectiveAction = actionName;
                            if (actionName === 'omni_action') {
                                const oaNameMatch = tagHeader.match(/\bname\s*=\s*(['"])([\s\S]*?)\1/i);
                                if (!oaNameMatch || oaNameMatch[2].trim().toLowerCase() !== 'pull_files') {
                                    cursor = headerEnd + 1;
                                    continue;
                                }
                                effectiveAction = 'pull_files';
                            }

                            if (!VALID_ATTR_RX.test(tagHeader)) {
                                cursor = headerEnd + 1;
                                continue;
                            }

                            const fileMatch = tagHeader.match(/(?:file|file_path)\s*=\s*(['"])([\s\S]*?)\1/i);
                            const filePath = fileMatch ? fileMatch[2].trim() : '';
                            const hasFilesAttr = /\b(?:files|paths)\s*=\s*(['"])([\s\S]*?)\1/i.test(tagHeader);

                            if (isSelfClosing) {
                                cursor = headerEnd + 1;
                                let ok = false;
                                if (effectiveAction === 'delete_file') ok = !!filePath;
                                else if (effectiveAction === 'rename_file') ok = !!filePath && /\bto\s*=\s*(['"])([\s\S]*?)\1/i.test(tagHeader);
                                else if (effectiveAction === 'export_files') ok = hasFilesAttr || !!filePath;
                                else if (effectiveAction === 'pull_files') ok = hasFilesAttr;

                                if (ok) {
                                    if (effectiveAction === 'pull_files') res.pullCount++;
                                    else if (MUTATION_TAGS.has(effectiveAction)) res.mutationCount++;
                                    res.validOpRanges.push({ start: tagStart, end: headerEnd + 1, action: effectiveAction });
                                }
                                continue;
                            }

                            const afterHeader = rawText.slice(headerEnd + 1);
                            const closeRx = new RegExp('</' + actionName + '\\s*>', 'i');
                            const closeMatch = closeRx.exec(afterHeader);
                            let inner = '';
                            let blockEnd = rawText.length;

                            if (!closeMatch) {
                                const nextOpM = nextLineOpRx.exec(afterHeader);
                                if (nextOpM) {
                                    inner = afterHeader.slice(0, nextOpM.index);
                                    blockEnd = headerEnd + 1 + nextOpM.index;
                                } else {
                                    inner = afterHeader;
                                    blockEnd = rawText.length;
                                }
                            } else {
                                const candidateInner = afterHeader.slice(0, closeMatch.index);
                                const nextOpM = nextLineOpRx.exec(candidateInner);
                                if (nextOpM) {
                                    const beforeNext = candidateInner.slice(0, nextOpM.index);
                                    let childClosedBeforeNext = false;
                                    if (effectiveAction === 'replace_block') childClosedBeforeNext = hasCloseTag(beforeNext, 'replace_with');
                                    else if (effectiveAction === 'create_file' || effectiveAction === 'insert_after' || effectiveAction === 'insert_before' || effectiveAction === 'replace_between_anchors') {
                                        childClosedBeforeNext = hasCloseTag(beforeNext, 'content');
                                    } else if (effectiveAction === 'pull_files') {
                                        childClosedBeforeNext = hasCloseTag(beforeNext, 'file');
                                    }
                                    if (childClosedBeforeNext) {
                                        inner = beforeNext;
                                        blockEnd = headerEnd + 1 + nextOpM.index;
                                    } else {
                                        inner = candidateInner;
                                        blockEnd = headerEnd + 1 + closeMatch.index + closeMatch[0].length;
                                    }
                                } else {
                                    inner = candidateInner;
                                    blockEnd = headerEnd + 1 + closeMatch.index + closeMatch[0].length;
                                }
                            }

                            cursor = blockEnd;
                            let opValid = false;

                            if (effectiveAction === 'replace_block' && filePath) {
                                const fPair = extractTagPair(inner, 'find');
                                const rwPair = extractTagPair(inner, 'replace_with');
                                if ((fPair.found && rwPair.hasOpen) || (fPair.hasOpen && rwPair.hasOpen && fPair.afterOpenIndex <= rwPair.openIndex)) {
                                    opValid = true;
                                }
                            } else if (effectiveAction === 'create_file' && filePath) {
                                const cPair = extractTagPair(inner, 'content');
                                if (cPair.found || cPair.hasOpen || inner.trim().length > 0) opValid = true;
                            } else if ((effectiveAction === 'insert_after' || effectiveAction === 'insert_before') && filePath) {
                                const hasAncAttr = /\banchor\s*=\s*(['"])([\s\S]*?)\1/i.test(tagHeader);
                                const ancPair = extractTagPair(inner, 'anchor');
                                const cntPair = extractTagPair(inner, 'content');
                                if ((hasAncAttr || ancPair.hasOpen) && cntPair.hasOpen) opValid = true;
                            } else if (effectiveAction === 'replace_between_anchors' && filePath) {
                                const saPair = extractTagPair(inner, 'start_anchor');
                                const eaPair = extractTagPair(inner, 'end_anchor');
                                const cntPair = extractTagPair(inner, 'content');
                                if (saPair.hasOpen && eaPair.hasOpen && cntPair.hasOpen) opValid = true;
                            } else if (effectiveAction === 'delete_file' && filePath) {
                                opValid = true;
                            } else if (effectiveAction === 'rename_file' && filePath) {
                                opValid = /\bto\s*=\s*(['"])([\s\S]*?)\1/i.test(tagHeader);
                            } else if (effectiveAction === 'export_files') {
                                opValid = hasFilesAttr || !!filePath || hasOpenTag(inner, 'file');
                            } else if (effectiveAction === 'pull_files') {
                                const hasInnerFileTag = /<file\b/i.test(inner);
                                opValid = hasFilesAttr || hasInnerFileTag;
                            }

                            if (opValid) {
                                if (effectiveAction === 'pull_files') res.pullCount++;
                                else if (MUTATION_TAGS.has(effectiveAction)) res.mutationCount++;
                                res.validOpRanges.push({ start: tagStart, end: blockEnd, action: effectiveAction });
                            }
                        }

                        return res;
                    }

                    // 1. Collect all properly closed wrapper segments using tightest-bun matching
                    const openWrapperRx = /<(cxp|omni_cxp|patch)\b[^>]*>/gi;
                    const closeWrapperRx = /<\/(cxp|omni_cxp|patch)\s*>/gi;
                    const coveredRanges = [];
                    const collected = [];
                    let searchIndex = 0;

                    while (searchIndex < normalized.length) {
                        closeWrapperRx.lastIndex = searchIndex;
                        const closeMatch = closeWrapperRx.exec(normalized);
                        if (!closeMatch) break;

                        const closeStart = closeMatch.index;
                        const closeEnd = closeStart + closeMatch[0].length;
                        const closeTagName = closeMatch[1].toLowerCase();

                        openWrapperRx.lastIndex = searchIndex;
                        let lastOpenMatch = null;
                        let oMatch;
                        while ((oMatch = openWrapperRx.exec(normalized)) !== null) {
                            if (oMatch.index >= closeStart) break;
                            if (oMatch[1].toLowerCase() === closeTagName) {
                                lastOpenMatch = oMatch;
                            }
                        }

                        if (lastOpenMatch) {
                            const openEnd = lastOpenMatch.index + lastOpenMatch[0].length;
                            const inner = normalized.slice(openEnd, closeStart);
                            const scan = scanSegment(inner);
                            if (scan.mutationCount > 0 || scan.pullCount > 0) {
                                const fullSlice = normalized.slice(lastOpenMatch.index, closeEnd).trim();
                                collected.push({
                                    start: lastOpenMatch.index,
                                    kind: scan.mutationCount > 0 ? 'cxp' : 'pull',
                                    text: fullSlice
                                });
                                coveredRanges.push([lastOpenMatch.index, closeEnd]);
                            }
                        }
                        searchIndex = closeEnd;
                    }

                    // 2. Scan all uncovered gaps for unclosed wrappers OR bare op tags (handles 2+ blocks even when one forgets closing wrapper)
                    coveredRanges.sort((a, b) => a[0] - b[0]);
                    const gaps = [];
                    let gapCursor = 0;
                    for (const [cs, ce] of coveredRanges) {
                        if (cs > gapCursor) gaps.push([gapCursor, cs]);
                        gapCursor = Math.max(gapCursor, ce);
                    }
                    if (gapCursor < normalized.length) gaps.push([gapCursor, normalized.length]);

                    for (const [gs, ge] of gaps) {
                        const gapText = normalized.slice(gs, ge);
                        if (!gapText.trim()) continue;

                        // Split gap by any unclosed wrapper openers so multiple unclosed <cxp> blocks stay separate
                        const gapOpenRx = /<(cxp|omni_cxp|patch)\b[^>]*>/gi;
                        const openers = [];
                        let gm;
                        while ((gm = gapOpenRx.exec(gapText)) !== null) {
                            openers.push({ index: gm.index, tagName: gm[1].toLowerCase(), headerLen: gm[0].length });
                        }

                        if (openers.length > 0) {
                            // Scan any bare ops BEFORE the first unclosed wrapper opener
                            if (openers[0].index > 0) {
                                const preText = gapText.slice(0, openers[0].index);
                                const preScan = scanSegment(preText);
                                for (const opR of preScan.validOpRanges) {
                                    const opSlice = preText.slice(opR.start, opR.end).trim();
                                    if (opSlice) {
                                        collected.push({
                                            start: gs + opR.start,
                                            kind: opR.action === 'pull_files' ? 'pull' : 'cxp',
                                            text: opSlice
                                        });
                                    }
                                }
                            }

                            // Handle each unclosed wrapper segment individually & auto-close it
                            for (let i = 0; i < openers.length; i++) {
                                const op = openers[i];
                                const segEnd = (i + 1 < openers.length) ? openers[i + 1].index : gapText.length;
                                const innerStart = op.index + op.headerLen;
                                const inner = gapText.slice(innerStart, segEnd);
                                const segScan = scanSegment(inner);
                                if (segScan.mutationCount > 0 || segScan.pullCount > 0) {
                                    const wrapped = gapText.slice(op.index, segEnd).trim() + '\n</' + op.tagName + '>';
                                    collected.push({
                                        start: gs + op.index,
                                        kind: segScan.mutationCount > 0 ? 'cxp' : 'pull',
                                        text: wrapped
                                    });
                                }
                            }
                        } else {
                            // Pure bare ops with no wrapper at all
                            const bareScan = scanSegment(gapText);
                            for (const opR of bareScan.validOpRanges) {
                                const opSlice = gapText.slice(opR.start, opR.end).trim();
                                if (opSlice) {
                                    collected.push({
                                        start: gs + opR.start,
                                        kind: opR.action === 'pull_files' ? 'pull' : 'cxp',
                                        text: opSlice
                                    });
                                }
                            }
                        }
                    }

                    collected.sort((a, b) => a.start - b.start);
                    for (const item of collected) {
                        if (item.kind === 'cxp') out.cxpBlocks.push(item.text);
                        else out.pullBlocks.push(item.text);
                    }
                    return out;
                }

                function extractCxpBlocks(text) {
                    return extractXmlActionBlocks(text).cxpBlocks;
                }

                function extractCxpBlock(text) {
                    const blocks = extractCxpBlocks(text);
                    return blocks.length > 0 ? blocks.join('\n\n') : null;
                }

                function extractPullFilesBlocks(text) {
                    return extractXmlActionBlocks(text).pullBlocks;
                }

                function extractPythonBlock(text) {
                    if (!text) return null;

                    const pairs = [
                        {
                            open: /<execute_python\b[^>]*>/gi,
                            close: /<\/execute_python>/gi,
                            innerTagCheck: /<\/?(?:execute_python|omni_action)\b/i
                        },
                        {
                            open: /<omni_action\s+name=["']execute_python["'][^>]*>/gi,
                            close: /<\/omni_action>/gi,
                            innerTagCheck: /<\/?omni_action\b/i
                        }
                    ];

                    let foundScript = null;

                    for (const pair of pairs) {
                        let searchIndex = 0;
                        while (searchIndex < text.length) {
                            pair.close.lastIndex = searchIndex;
                            const closeMatch = pair.close.exec(text);
                            if (!closeMatch) break;

                            const closeStart = closeMatch.index;
                            const closeEnd = closeStart + closeMatch[0].length;

                            pair.open.lastIndex = searchIndex;
                            let lastOpenMatch = null;
                            let oMatch;
                            while ((oMatch = pair.open.exec(text)) !== null) {
                                if (oMatch.index >= closeStart) break;
                                lastOpenMatch = oMatch;
                            }

                            if (lastOpenMatch) {
                                const openEnd = lastOpenMatch.index + lastOpenMatch[0].length;
                                const innerCode = text.substring(openEnd, closeStart).trim();

                                if (innerCode.length > 0 && !pair.innerTagCheck.test(innerCode)) {
                                    let cleanCode = innerCode
                                        .replace(/^```(?:python|py)?[\r\n]+/i, '')
                                        .trim();
                                    if (cleanCode.endsWith('```')) {
                                        cleanCode = cleanCode.slice(0, -3).trim();
                                    }

                                    if (cleanCode.length > 0) {
                                        foundScript = cleanCode;
                                        searchIndex = closeEnd;
                                        continue;
                                    }
                                }
                            }
                            searchIndex = closeEnd;
                        }
                        if (foundScript) break;
                    }

                    return foundScript;
                }

                function extractPullFilesBlock(text) {
                    if (!text) return null;

                    const selfClosingRegex = /<(?:pull_files|omni_action\s+name=["']pull_files["'])\b[^>]*?\/>/gi;
                    let scMatch;
                    let lastSelfClosing = null;
                    while ((scMatch = selfClosingRegex.exec(text)) !== null) {
                        const raw = scMatch[0].trim();
                        if (/files?\s*=/i.test(raw)) {
                            lastSelfClosing = raw;
                        }
                    }
                    if (lastSelfClosing) return lastSelfClosing;

                    const pairs = [
                        {
                            open: /<pull_files\b[^>]*>/gi,
                            close: /<\/pull_files>/gi,
                            innerTagCheck: /<\/?pull_files\b/i
                        },
                        {
                            open: /<omni_action\s+name=["']pull_files["'][^>]*>/gi,
                            close: /<\/omni_action>/gi,
                            innerTagCheck: /<\/?omni_action\b/i
                        }
                    ];

                    let foundPull = null;

                    for (const pair of pairs) {
                        let searchIndex = 0;
                        while (searchIndex < text.length) {
                            pair.close.lastIndex = searchIndex;
                            const closeMatch = pair.close.exec(text);
                            if (!closeMatch) break;

                            const closeStart = closeMatch.index;
                            const closeEnd = closeStart + closeMatch[0].length;

                            pair.open.lastIndex = searchIndex;
                            let lastOpenMatch = null;
                            let oMatch;
                            while ((oMatch = pair.open.exec(text)) !== null) {
                                if (oMatch.index >= closeStart) break;
                                lastOpenMatch = oMatch;
                            }

                            if (lastOpenMatch) {
                                const openEnd = lastOpenMatch.index + lastOpenMatch[0].length;
                                const inner = text.substring(openEnd, closeStart).trim();
                                const fullBurger = text.substring(lastOpenMatch.index, closeEnd).trim();

                                const hasAction = /<file\b/i.test(inner) || /files?\s*=/i.test(lastOpenMatch[0]);
                                const fileOpenCount = (inner.match(/<file\b/gi) || []).length;
                                const fileCloseCount = (inner.match(/<\/file>/gi) || []).length;
                                const isBalanced = fileOpenCount === fileCloseCount;

                                if (hasAction && isBalanced && !pair.innerTagCheck.test(inner)) {
                                    foundPull = fullBurger;
                                    searchIndex = closeEnd;
                                    continue;
                                }
                            }
                            searchIndex = closeEnd;
                        }
                        if (foundPull) break;
                    }

                    return foundPull;
                }

                function getScreenText(turnEl) {
                    if (!turnEl) return '';
                    try {
                        const answerCandidates = Array.from(turnEl.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
                            .filter(el => !el.closest('ms-thought-chunk'));
                        if (answerCandidates.length === 0) return '';
                        const contentContainer = turnEl.querySelector('.chat-turn-content, ms-chat-turn-content, .turn-content') || turnEl;
                        const tempDiv = document.createElement('div');
                        tempDiv.style.position = 'fixed';
                        tempDiv.style.left = '-99999px';
                        tempDiv.style.top = '-99999px';
                        tempDiv.style.opacity = '0';
                        tempDiv.style.pointerEvents = 'none';

                        const clone = contentContainer.cloneNode(true);
                        clone.style.display = 'block';
                        clone.querySelectorAll('ms-thought-chunk, .author-label, .header, .timestamp, .info-container, .turn-information, loading-indicator, .turn-footer, button, .actions-container, ms-run-button, [data-omni-voice-btn]').forEach(el => el.remove());
                        clone.querySelectorAll('ms-text-chunk, ms-cmark-node, ms-code-block, pre, code').forEach(el => { el.style.display = 'block'; });
                        tempDiv.appendChild(clone);
                        document.body.appendChild(tempDiv);

                        let text = (tempDiv.innerText || '').trim();
                        if (!text) text = (tempDiv.textContent || '').trim();
                        document.body.removeChild(tempDiv);
                        return text;
                    } catch(e) {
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

                        if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                            var range = document.createRange();
                            range.selectNodeContents(el);
                            range.collapse(false);
                            var sel = window.getSelection();
                            sel.removeAllRanges();
                            sel.addRange(range);

                            var currentContent = (el.innerText || el.textContent || '').trim();
                            var separator = currentContent.length > 0 ? '\n\n' : '';
                            var toInsert = separator + text;

                            var inserted = false;
                            try {
                                inserted = document.execCommand('insertText', false, toInsert);
                            } catch(_) {}

                            if (!inserted) {
                                var textNode = document.createTextNode(toInsert);
                                el.appendChild(textNode);
                                var newRange = document.createRange();
                                newRange.selectNodeContents(el);
                                newRange.collapse(false);
                                sel.removeAllRanges();
                                sel.addRange(newRange);
                            }
                            el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                            el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                        } else {
                            var currentVal = el.value || '';
                            var isSingleLine = el.tagName === 'INPUT';
                            var separator = '';
                            if (currentVal.length > 0) {
                                if (isSingleLine) {
                                    separator = currentVal.endsWith(' ') ? '' : ' ';
                                } else {
                                    separator = currentVal.endsWith('\n\n') ? '' : (currentVal.endsWith('\n') ? '\n' : '\n\n');
                                }
                            }
                            var newVal = currentVal + separator + text;
                            var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                            var descriptor = Object.getOwnPropertyDescriptor(proto, 'value');
                            if (descriptor && descriptor.set) {
                                descriptor.set.call(el, newVal);
                            } else {
                                el.value = newVal;
                            }
                            try {
                                el.selectionStart = el.selectionEnd = newVal.length;
                            } catch(_) {}
                            el.dispatchEvent(new Event('focus', { bubbles: true }));
                            el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                            try {
                                el.dispatchEvent(new InputEvent('input', {
                                    bubbles: true,
                                    cancelable: true,
                                    inputType: 'insertText',
                                    data: separator + text
                                }));
                            } catch(_) {}
                            el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                            try { el.scrollTop = el.scrollHeight; } catch(_) {}
                        }
                    } catch(e) {
                        try { el.value = (el.value ? el.value + '\n\n' : '') + text; } catch(_) {}
                        el.dispatchEvent(new Event('input', { bubbles: true }));
                    }
                }

                            function isPythonBinaryFile(name, mime) {
                const n = (name || '').toLowerCase();
                const m = (mime || '').toLowerCase();
                if (m.startsWith('image/') || m.startsWith('audio/') || m.startsWith('video/')) return true;
                if (m.includes('pdf') || m.includes('zip') || m.includes('tar') || m.includes('gzip') || m.includes('octet-stream')) return true;
                const binaryExts = ['.zip', '.rar', '.7z', '.tar', '.gz', '.jpg', '.jpeg', '.png', '.webp', '.gif', '.mp3', '.wav', '.mp4', '.pdf', '.bin', '.wasm'];
                return binaryExts.some(ext => n.endsWith(ext));
            }

            window.__omniDeliverPythonResult = async function(textResult, fileName, fileBase64, mimeType, forceFileUpload) {
                if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                    window.OmniPythonBridge.log('LIVE_AUTO_JS', 'Delivering output to AI Studio (' + (textResult ? textResult.length : 0) + ' chars, file=' + fileName + ', forceUpload=' + !!forceFileUpload + ')...');
                }

                let effectivePrompt = textResult || '';
                let needsMediaUpload = false;

                // 1. Direct [AIS_METADATA] only for small (<=15KB) text/code outputs unless forceFileUpload is set
                if (fileName && fileBase64) {
                    const b64Clean = fileBase64.includes(',') ? fileBase64.split(',')[1] : fileBase64;
                    const approxBytes = Math.floor((b64Clean.length * 3) / 4);
                    if (!forceFileUpload && approxBytes <= (15 * 1024) && !isPythonBinaryFile(fileName, mimeType)) {
                        try {
                            const binStr = atob(b64Clean);
                            const bytes = new Uint8Array(binStr.length);
                            for (let i = 0; i < binStr.length; i++) bytes[i] = binStr.charCodeAt(i);
                            const textBody = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
                            effectivePrompt += '\n\n[AIS_METADATA] [Attached file: name="' + fileName + '", mime_type="' + (mimeType || 'text/plain') + '"]\n--- START OF FILE ' + fileName + ' ---\n\n' + textBody;
                            if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                                window.OmniPythonBridge.log('LIVE_AUTO_JS', '⚡ Delivered Python text file "' + fileName + '" directly via [AIS_METADATA] (0ms wait)');
                            }
                        } catch(_) {
                            needsMediaUpload = true;
                        }
                    } else {
                        needsMediaUpload = true;
                    }
                }

                // 2. Real File Upload (Binary media, >15KB text files, or forceFileUpload) via DataTransfer
                if (needsMediaUpload && fileName && fileBase64) {
                    try {
                        const fileInput = document.querySelector('input[data-test-upload-file-input], input[type="file"].file-input, input[type="file"]');
                        if (fileInput) {
                            const dt = new DataTransfer();
                            const byteChars = atob(fileBase64.includes(',') ? fileBase64.split(',')[1] : fileBase64);
                            const byteArray = new Uint8Array(byteChars.length);
                            for (let i = 0; i < byteChars.length; i++) byteArray[i] = byteChars.charCodeAt(i);
                            const blob = new Blob([byteArray], { type: mimeType || 'application/octet-stream' });
                            const file = new File([blob], fileName, { type: mimeType || 'application/octet-stream' });
                            dt.items.add(file);
                            fileInput.files = dt.files;
                            fileInput.dispatchEvent(new Event('change', { bubbles: true }));
                            fileInput.dispatchEvent(new Event('input', { bubbles: true }));
                            await delay(1200);

                            let upTicks = 0;
                            while (upTicks < 80) {
                                const prog = document.querySelector('mat-progress-bar, mat-spinner, ms-prompt-box .loading-indicator, .media-upload-progress, [role="progressbar"]');
                                if (!prog) break;
                                await delay(500);
                                upTicks++;
                            }
                            await delay(500);
                            if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                                window.OmniPythonBridge.log('LIVE_AUTO_JS', '📎 Uploaded real file "' + fileName + '" (' + byteArray.length + ' bytes) via file input');
                            }
                        } else if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                            window.OmniPythonBridge.log('LIVE_AUTO_JS_ERR', 'No file input found in DOM for "' + fileName + '"');
                        }
                    } catch(e) {
                        if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                            window.OmniPythonBridge.log('LIVE_AUTO_JS_ERR', 'Failed attaching file: ' + e.message);
                        }
                    }
                }

                async function humanTap(el) {
                    if (!el) return;
                    try {
                        const rect = el.getBoundingClientRect();
                        const w = Math.max(4, rect.width || 24);
                        const h = Math.max(4, rect.height || 24);
                        const clientX = Math.round(rect.left + w / 2 + (Math.random() - 0.5) * w * 0.4);
                        const clientY = Math.round(rect.top + h / 2 + (Math.random() - 0.5) * h * 0.4);
                        const mOpts = { bubbles: true, cancelable: true, view: window, clientX: clientX, clientY: clientY, button: 0, buttons: 1 };
                        const pOpts = Object.assign({}, mOpts, { pointerId: 1, pointerType: 'touch', isPrimary: true, pressure: 0.55 });
                        try { el.dispatchEvent(new PointerEvent('pointerdown', pOpts)); } catch(_) {}
                        try { el.dispatchEvent(new MouseEvent('mousedown', mOpts)); } catch(_) {}
                        await delay(30 + Math.floor(Math.random() * 45));
                        try { el.dispatchEvent(new PointerEvent('pointerup', Object.assign({}, pOpts, { buttons: 0, pressure: 0 }))); } catch(_) {}
                        try { el.dispatchEvent(new MouseEvent('mouseup', Object.assign({}, mOpts, { buttons: 0 }))); } catch(_) {}
                        el.click();
                    } catch(_) {
                        el.click();
                    }
                }

                // 3. Inject text into textarea and click Run
                const promptArea = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                if (promptArea) {
                    await humanTap(promptArea);
                    await delay(140 + Math.floor(Math.random() * 180));
                    safeInjectText(promptArea, effectivePrompt);
                    await delay(650 + Math.floor(Math.random() * 750));
                    let readyWait = 0;
                    while (readyWait < 40) {
                        const submitBtn = document.querySelector('ms-run-button button:not(.stoppable), button.ctrl-enter-submits:not(.stoppable), button[type="submit"]:not(.stoppable)');
                        if (submitBtn && isRunButtonReady(submitBtn)) {
                            await humanTap(submitBtn);
                            break;
                        }
                        await delay(300);
                        readyWait++;
                    }
                } else {
                    if (window.OmniPythonBridge && window.OmniPythonBridge.log) {
                        window.OmniPythonBridge.log('LIVE_AUTO_JS_ERR', 'Prompt textarea not found in DOM.');
                    }
                }
            };

                window.__omniDispatchedHashes = window.__omniDispatchedHashes || new Set();

                function hashPayload(str) {
                    const s = String(str || '').trim();
                    let h = 2166136261;
                    for (let i = 0; i < s.length; i++) {
                        h ^= s.charCodeAt(i);
                        h = Math.imul(h, 16777619);
                    }
                    return (h >>> 0).toString(16) + '_' + s.length;
                }

                window.__omniAuditPendingCxp = function() {
                    if (!window.__omniLiveAutoPilotActive || !window.__omniPendingLiveFinish) return;
                    processAutoPilotTick(false, false, false);
                };

                window.__omniAuditArmedTurn = function(logDiag) {
                    if (!window.__omniLiveAutoPilotActive) return;
                    window.__omniLastText = '';
                    window.__omniStillTicks = 0;
                    processAutoPilotTick(true, !!logDiag);
                };

                function dispatchActionsFromPayload(rawText, sourceTag, targetDomTurn) {
                    if (!rawText) return false;
                    let dispatchedAny = false;

                    // 1. Detect & Auto-Bridge CXP Patch Markup to Conduit IDE
                    const cxpPayload = extractCxpBlock(rawText);
                    if (cxpPayload) {
                        const cxpHash = 'cxp_' + hashPayload(cxpPayload);
                        if (!window.__omniDispatchedHashes.has(cxpHash)) {
                            window.__omniDispatchedHashes.add(cxpHash);
                            dispatchedAny = true;
                            if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                                window.OmniIdeBridge.log('AUTOPILOT_PIPELINE', '📦 [' + sourceTag + '] Valid CXP burger extracted (' + cxpPayload.length + ' chars, hash=' + cxpHash + '). Beaming to Conduit IDE...');
                            }
                            if (window.OmniIdeBridge && window.OmniIdeBridge.dispatchCxpToIde) {
                                window.OmniIdeBridge.dispatchCxpToIde(cxpPayload);
                            }
                        }
                    }

                    // 2. Detect & Auto-Bridge Python Tool Execution to Nexus
                    const pythonScript = extractPythonBlock(rawText);
                    if (pythonScript) {
                        const pyHash = 'py_' + hashPayload(pythonScript);
                        if (!window.__omniDispatchedHashes.has(pyHash)) {
                            window.__omniDispatchedHashes.add(pyHash);
                            dispatchedAny = true;
                            if (window.OmniPythonBridge && window.OmniPythonBridge.executeFromLivePage) {
                                window.OmniPythonBridge.log('LIVE_AUTO', '[' + sourceTag + '] Captured Python block (' + pythonScript.length + ' chars). Executing on Nexus...');
                                window.OmniPythonBridge.executeFromLivePage(pythonScript);
                            }
                        }
                    }

                    // 3. Detect & Auto-Bridge Project File Pulling to Conduit IDE
                    const pullPayload = extractPullFilesBlock(rawText);
                    if (pullPayload) {
                        const pullHash = 'pull_' + hashPayload(pullPayload);
                        if (!window.__omniDispatchedHashes.has(pullHash)) {
                            window.__omniDispatchedHashes.add(pullHash);
                            dispatchedAny = true;
                            if (window.OmniIdeBridge && window.OmniIdeBridge.requestFilePull) {
                                if (window.OmniIdeBridge.log) {
                                    window.OmniIdeBridge.log('AUTOPILOT_PIPELINE', '📂 [' + sourceTag + '] Captured pull_files request (' + pullPayload.length + ' chars). Beaming to Conduit IDE...');
                                }
                                window.OmniIdeBridge.requestFilePull(pullPayload);
                            }
                        }
                    }
                    return dispatchedAny;
                }

                function processAutoPilotTick(forceImmediate, logDiagnostics, fromWireDone) {
                    if (!window.__omniLiveAutoPilotActive) return;
                    if (!forceImmediate && !fromWireDone && !window.__omniPendingLiveFinish) return;

                    if (forceImmediate && logDiagnostics) {
                        try {
                            const scroller = document.querySelector('ms-autoscroll-container, .chat-view-container, .chat-history');
                            if (scroller) scroller.scrollTop = scroller.scrollHeight;
                        } catch(_) {}
                    }

                    const allModelContainers = Array.from(document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model, [data-turn-role="Model"], [data-turn-role="model" i], ms-chat-turn'))
                        .filter(el => {
                            if (el.classList.contains('user')) return false;
                            if ((el.getAttribute('data-turn-role') || '').toLowerCase() === 'user') return false;
                            if (el.tagName && el.tagName.toLowerCase() === 'ms-chat-turn') {
                                return !el.querySelector('.chat-turn-container.user, [data-turn-role="User" i]');
                            }
                            return !el.closest('.chat-turn-container.user, [data-turn-role="User" i]');
                        });
                    let latestTurn = null;
                    for (let i = allModelContainers.length - 1; i >= 0; i--) {
                        const t = allModelContainers[i];
                        const hasRealAnswer = Array.from(t.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
                            .some(el => !el.closest('ms-thought-chunk'));
                        if (hasRealAnswer) {
                            latestTurn = t;
                            break;
                        }
                    }
                    if (!latestTurn && allModelContainers.length > 0) {
                        latestTurn = allModelContainers[allModelContainers.length - 1];
                    }

                    // Priority 1: Wire Interceptor (Instant, zero stillness timer, immune to virtual scroll & Markdown mangling)
                    const latestWire = (window.__omniWire && window.__omniWire.getLatest) ? window.__omniWire.getLatest() : null;
                    if (latestWire) {
                        if (latestWire.error) {
                            const lowerErr = String(latestWire.error).toLowerCase();
                            if (latestWire.httpStatus === 429 || latestWire.statusCode === 8 || lowerErr.includes('quota') || lowerErr.includes('resource_exhausted')) {
                                if (!latestWire.__quotaReported) {
                                    latestWire.__quotaReported = true;
                                    var wqType = latestWire.quotaType === 'IMAGE' ? 'IMAGE' : 'TEXT';
                                    if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportTypedQuotaHit) {
                                        window.OmniAnalyticsBridge.reportTypedQuotaHit(window.__omniProfileId || 'default', wqType, String(latestWire.error).slice(0, 120));
                                    } else if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportQuotaHit) {
                                        window.OmniAnalyticsBridge.reportQuotaHit(window.__omniProfileId || 'default', String(latestWire.error).slice(0, 120));
                                    }
                                }
                            }
                        }
                        const wirePayload = latestWire.stitchedOutput || latestWire.output || '';
                        if (latestWire.done && latestWire.statusCode === 0 && wirePayload.trim().length > 0) {
                            if (latestWire.id !== window.__omniLastDispatchedWireId) {
                                window.__omniLastDispatchedWireId = latestWire.id;
                                window.__omniPendingLiveFinish = false;
                                const didDispatch = dispatchActionsFromPayload(wirePayload, 'WIRE_INTERCEPT', latestTurn);
                                if (didDispatch || !forceImmediate) return;
                            }
                            // Do NOT return early here: allow DOM Fallback to catch subsequent turns if wire missed them!
                        }</find>
                        if (latestWire.active) {
                            const wireLen = (latestWire.output ? latestWire.output.length : 0) + (latestWire.thoughts ? latestWire.thoughts.length : 0);
                            if (window.__omniTrackedWireId !== latestWire.id || wireLen !== window.__omniTrackedWireLen) {
                                const isNewWire = window.__omniTrackedWireId !== latestWire.id;
                                window.__omniTrackedWireId = latestWire.id;
                                window.__omniTrackedWireLen = wireLen;
                                window.__omniLastWireActivityAt = isNewWire ? (latestWire.startedAt || Date.now()) : Date.now();
                            }
                            const uiStillGen = checkUiGenerating();
                            const idleMs = Date.now() - (window.__omniLastWireActivityAt || latestWire.startedAt || Date.now());
                            const staleLimit = uiStillGen ? 12000 : 2500;
                            if (!forceImmediate && (uiStillGen || idleMs <= staleLimit)) {
                                return; // Actively streaming over wire; wait for exact stream close
                            }
                        }
                    }

                    // Priority 2: DOM Fallback (covers unhooked endpoints & pre-existing turns)
                    const uiGen = checkUiGenerating();
                    if (uiGen || !latestTurn) {
                        if (logDiagnostics && window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PIPELINE', 'ℹ️ [ARM_AUDIT] Skipped DOM scan (uiGenerating=' + uiGen + ', hasLatestTurn=' + !!latestTurn + ')');
                        }
                        return;
                    }

                    if (window.__omniLastTurnRef !== latestTurn || window.__omniLastTurnCount !== allModelContainers.length) {
                        window.__omniLastTurnRef = latestTurn;
                        window.__omniLastTurnCount = allModelContainers.length;
                        window.__omniLastText = '';
                        window.__omniStillTicks = 0;
                    }

                    const screenText = getScreenText(latestTurn);
                    if (!screenText) {
                        if (logDiagnostics && window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PIPELINE', 'ℹ️ [ARM_AUDIT] Latest model turn yielded 0 chars from DOM.');
                        }
                        return;
                    }

                    if (forceImmediate) {
                        window.__omniLastText = screenText;
                        window.__omniStillTicks = 4;
                        const didDispatchDom = dispatchActionsFromPayload(screenText, 'DOM_ARM_AUDIT', latestTurn);
                        if (!didDispatchDom && logDiagnostics && window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PIPELINE', 'ℹ️ [ARM_AUDIT] Scanned ' + screenText.length + ' chars in latest turn; no new CXP/Python/Pull block found.');
                        }
                        return;
                    }

                    window.__omniLastText = window.__omniLastText || '';
                    window.__omniStillTicks = window.__omniStillTicks || 0;

                    if (screenText !== window.__omniLastText) {
                        window.__omniStillTicks = 0;
                        window.__omniLastText = screenText;
                        return;
                    } else {
                        window.__omniStillTicks++;
                    }

                    if (window.__omniStillTicks < 4) return;
                    window.__omniPendingLiveFinish = false;
                    dispatchActionsFromPayload(screenText, 'DOM_FALLBACK', latestTurn);
                }

                if (!window.__omniWireListenerAttached) {
                    window.__omniWireListenerAttached = true;
                    window.addEventListener('__omniWireUpdate', function(ev) {
                        var rec = ev && ev.detail;
                        if (rec && rec.done) {
                            processAutoPilotTick(false, false, true);
                        }
                    });
                }

                window.__omniSentinelInterval = setInterval(() => {
                    hookPromptSubmission();
                    checkQuotaErrors();

                    const latestWire = (window.__omniWire && window.__omniWire.getLatest) ? window.__omniWire.getLatest() : null;
                    const isGen = (latestWire && latestWire.active) ? true : checkUiGenerating();

                    if (isGen !== window.__omniLastReportedGenState) {
                        window.__omniLastReportedGenState = isGen;
                        if (window.OmniIdeBridge && window.OmniIdeBridge.reportGenerationActive) {
                            window.OmniIdeBridge.reportGenerationActive(isGen);
                        }
                    }

                    if (!window.__omniLiveAutoPilotActive) return;

                    if (isGen) {
                        try {
                            const scroller = document.querySelector('ms-autoscroll-container, .chat-view-container, .chat-history');
                            if (scroller) scroller.scrollTop = scroller.scrollHeight;
                        } catch(_) {}
                        window.__omniWasGenerating = true;
                        window.__omniPendingLiveFinish = true;
                        window.__omniStillTicks = 0;
                        return;
                    }

                    if (window.__omniWasGenerating) {
                        window.__omniWasGenerating = false;
                        window.__omniPendingLiveFinish = true;
                        if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PIPELINE', '🔍 [STAGE 1: SETTLED] Generation finished.');
                        }
                    }

                    if (!window.__omniPendingLiveFinish) return;
                    processAutoPilotTick(false, false, false);</find>
                }, 400);
            })();
        """.trimIndent()
    }
}