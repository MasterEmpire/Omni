package com.omni.plugin.browser.engine

/**
 * Dedicated Google AI Studio Puppet Engine and Batch Automation Scripts.
 * Contains the complete, battle-tested DOM automation logic without omissions.
 */
fun buildAiStudioPuppetScript(): String {
    return """
        (function() {
            if (window.__omniPuppet) return;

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
            function isVerificationError(lowerMsg) {
                if (!lowerMsg) return false;
                return lowerMsg.includes('verify-account') ||
                    lowerMsg.includes('must be verified') ||
                    lowerMsg.includes('unusual activity') ||
                    lowerMsg.includes('account verification is required');
            }

            function isElementVisible(el) {
                if (!el) return false;
                const rect = el.getBoundingClientRect();
                return rect.width > 0 && rect.height > 0 && window.getComputedStyle(el).visibility !== 'hidden' && window.getComputedStyle(el).display !== 'none';
            }

            async function waitForEl(selector, timeoutMs, intervalMs) {
                const step = intervalMs || 40;
                const maxTries = Math.max(1, Math.ceil((timeoutMs || 2000) / step));
                for (let i = 0; i < maxTries; i++) {
                    const el = document.querySelector(selector);
                    if (el && isElementVisible(el)) return el;
                    await delay(step);
                }
                return null;
            }

            async function humanScrollIntoView(el) {
                if (!el) return;
                try {
                    const rect = el.getBoundingClientRect();
                    const vh = window.innerHeight || document.documentElement.clientHeight || 800;
                    const vw = window.innerWidth || document.documentElement.clientWidth || 412;
                    if (rect.top < 16 || rect.bottom > vh - 16 || rect.left < 0 || rect.right > vw) {
                        el.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
                        await randomDelay(160, 320);
                    }
                } catch(_) {}
            }

            async function humanClick(el) {
                if (!el) return false;
                await humanScrollIntoView(el);
                try {
                    const rect = el.getBoundingClientRect();
                    const w = Math.max(4, rect.width || 24);
                    const h = Math.max(4, rect.height || 24);
                    const jitterX = (Math.random() - 0.5) * w * 0.44;
                    const jitterY = (Math.random() - 0.5) * h * 0.44;
                    const clientX = Math.round(rect.left + w / 2 + jitterX);
                    const clientY = Math.round(rect.top + h / 2 + jitterY);
                    const screenX = Math.round((window.screenX || 0) + clientX);
                    const screenY = Math.round((window.screenY || 0) + clientY);

                    const mouseOpts = {
                        bubbles: true,
                        cancelable: true,
                        view: window,
                        clientX: clientX,
                        clientY: clientY,
                        screenX: screenX,
                        screenY: screenY,
                        button: 0,
                        buttons: 1
                    };
                    const pointerOpts = Object.assign({}, mouseOpts, {
                        pointerId: 1,
                        width: 14 + Math.floor(Math.random() * 8),
                        height: 14 + Math.floor(Math.random() * 8),
                        pressure: 0.45 + Math.random() * 0.35,
                        pointerType: 'touch',
                        isPrimary: true
                    });

                    try { el.dispatchEvent(new PointerEvent('pointerover', Object.assign({}, pointerOpts, { buttons: 0, pressure: 0 }))); } catch(_) {}
                    try { el.dispatchEvent(new MouseEvent('mouseover', Object.assign({}, mouseOpts, { buttons: 0 }))); } catch(_) {}
                    try { el.dispatchEvent(new PointerEvent('pointerdown', pointerOpts)); } catch(_) {}
                    try { el.dispatchEvent(new MouseEvent('mousedown', mouseOpts)); } catch(_) {}

                    await randomDelay(28, 72);

                    const upPointer = Object.assign({}, pointerOpts, { buttons: 0, pressure: 0 });
                    const upMouse = Object.assign({}, mouseOpts, { buttons: 0 });
                    try { el.dispatchEvent(new PointerEvent('pointerup', upPointer)); } catch(_) {}
                    try { el.dispatchEvent(new MouseEvent('mouseup', upMouse)); } catch(_) {}
                    el.click();
                    return true;
                } catch(e) {
                    try { el.click(); return true; } catch(_) { return false; }
                }
            }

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
                                await humanClick(btn);
                                dismissed = true;
                                await randomDelay(350, 620);
                                break;
                            }
                        }

                        if (!dismissed) {
                            const closeIconBtn = dialog.querySelector('button[aria-label*="close"], button[aria-label*="Close"], button[data-test-close-button], .close-button, .close-btn, mat-icon[fonticon="close"]');
                            if (closeIconBtn && isElementVisible(closeIconBtn)) {
                                hostLog('INTERSTITIAL', 'Dismissing popup/modal via close icon button');
                                await humanClick(closeIconBtn);
                                await randomDelay(350, 620);
                            }
                        }
                    }

                    const banners = document.querySelectorAll('ms-banner, ms-global-banner, .announcement-banner');
                    for (const banner of banners) {
                        if (!isElementVisible(banner)) continue;
                        const bannerDismiss = banner.querySelector('button[aria-label*="dismiss"], button[aria-label*="close"], button.dismiss-button, button.close');
                        if (bannerDismiss && isElementVisible(bannerDismiss)) {
                            hostLog('INTERSTITIAL', 'Dismissing announcement banner');
                            await humanClick(bannerDismiss);
                            await randomDelay(220, 420);
                        }
                    }
                } catch(e) {
                    hostLog('INTERSTITIAL_ERR', 'Error during interstitial check: ' + e.message);
                }
            }

            function isBinaryMediaFile(name, mime) {
                const n = (name || '').toLowerCase();
                const m = (mime || '').toLowerCase();
                if (m.startsWith('image/') || m.startsWith('audio/') || m.startsWith('video/')) return true;
                if (m.includes('pdf') || m.includes('zip') || m.includes('tar') || m.includes('gzip') || m.includes('octet-stream')) return true;
                const binaryExts = [
                    '.zip', '.rar', '.7z', '.tar', '.gz', '.bz2', '.xz', '.apk', '.jar',
                    '.jpg', '.jpeg', '.png', '.webp', '.gif', '.bmp', '.ico', '.tiff', '.heic', '.heif',
                    '.mp3', '.wav', '.m4a', '.flac', '.ogg', '.aac', '.opus',
                    '.mp4', '.webm', '.mkv', '.avi', '.mov', '.m4v',
                    '.pdf', '.doc', '.docx', '.xls', '.xlsx', '.ppt', '.pptx', '.exe', '.bin', '.wasm'
                ];
                return binaryExts.some(ext => n.endsWith(ext));
            }

            function base64ToUtf8Text(b64) {
                try {
                    const clean = b64.includes(',') ? b64.split(',')[1] : b64;
                    const binChars = atob(clean);
                    const bytes = new Uint8Array(binChars.length);
                    for (let i = 0; i < binChars.length; i++) {
                        bytes[i] = binChars.charCodeAt(i);
                    }
                    return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
                } catch(_) {
                    return null;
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
                const uploadPrefix = label && !label.includes('Global') ? (label + ' ') : '';
                updateStatus(uploadPrefix + 'Attaching ' + uniqueList.length + ' media file(s)...');
                hostLog('ATTACHMENTS', 'Injecting ' + uniqueList.length + ' binary file(s) into file input for ' + label);

                const fileInput = document.querySelector('input[data-test-upload-file-input], input[type="file"].file-input, input[type="file"]');
                if (fileInput) {
                    const dt = new DataTransfer();
                    for (const att of uniqueList) {
                        try {
                            const b64Clean = att.data.includes(',') ? att.data.split(',')[1] : att.data;
                            const byteChars = atob(b64Clean);
                            const byteArray = new Uint8Array(byteChars.length);
                            for (let i = 0; i < byteChars.length; i++) {
                                byteArray[i] = byteChars.charCodeAt(i);
                            }
                            const blob = new Blob([byteArray], { type: att.mime || 'application/octet-stream' });
                            const file = new File([blob], att.name || 'file', { type: att.mime || 'application/octet-stream' });
                            dt.items.add(file);
                            hostLog('ATTACHMENTS', 'Prepared File: ' + file.name + ' (' + file.size + ' bytes, mime=' + (att.mime || 'bin') + ')');
                        } catch (e) {
                            hostLog('ATTACHMENTS_ERR', 'Failed preparing ' + att.name + ': ' + e.message);
                        }
                    }

                    if (dt.files.length > 0) {
                        fileInput.files = dt.files;
                        fileInput.dispatchEvent(new Event('change', { bubbles: true }));
                        await randomDelay(1000, 1500);

                        updateStatus('Processing attachments...');
                        let uploadWait = 0;
                        const maxUploadTicks = Math.max(120, uniqueList.length * 50);
                        while (uploadWait < maxUploadTicks) {
                            const activeUploadIndicator = document.querySelector('mat-progress-bar, mat-spinner, ms-prompt-box .loading-indicator, .media-upload-progress, ms-prompt-box .loading, [role="progressbar"]');
                            if (!activeUploadIndicator) break;
                            await delay(500);
                            uploadWait++;
                            if (uploadWait % 16 === 0) {
                                updateStatus('Processing attachments (' + Math.round((uploadWait / maxUploadTicks) * 100) + '%)...');
                            }
                        }
                        await randomDelay(600, 1000);
                        hostLog('ATTACHMENTS', 'Media attachments processed for ' + label);
                    }
                }
            }

            function checkUiGenerating() {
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

            function isThinkingPlaceholder(txt) {
                const t = String(txt || '').trim();
                return /^thinking(?:\.{1,3}|…)?$/i.test(t);
            }
            function getScreenText(turnEl) {
                if (!turnEl) {
                    hostLog('SCRAPE_WARN', 'getScreenText called with null turn element.');
                    return '';
                }
                try {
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
                    clone.style.display = 'block';
                    clone.querySelectorAll('ms-thought-chunk, .author-label, .header, .timestamp, .info-container, .turn-information, loading-indicator, .turn-footer, button, .actions-container, ms-run-button').forEach(el => el.remove());
                    clone.querySelectorAll('ms-text-chunk, ms-cmark-node, ms-code-block').forEach(el => { el.style.display = 'block'; });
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

                    if (isThinkingPlaceholder(text)) return '';
                    return text;
                } catch(e) {
                    hostLog('SCRAPE_ERR', 'Exception in getScreenText: ' + e.message);
                    return '';
                }
            }

            function hasTurnAnswerContent(turnEl) {
                if (!turnEl) return false;
                const hasText = Array.from(turnEl.querySelectorAll('ms-text-chunk, ms-code-block, ms-cmark-node, pre code, .rendered-markdown'))
                    .some(el => !el.closest('ms-thought-chunk') && !isThinkingPlaceholder(el.textContent));
                if (hasText) return true;
                return Array.from(turnEl.querySelectorAll('ms-image-chunk img.loaded-image, ms-image-chunk img[src^="data:image/"], ms-image-chunk img[src^="blob:"], img.loaded-image'))
                    .some(el => !el.closest('ms-thought-chunk'));
            }

            async function imgElementToDataUrl(img) {
                const src = img.currentSrc || img.getAttribute('src') || img.src || '';
                if (!src) return null;
                if (src.startsWith('data:image/')) {
                    return src;
                }
                if (src.startsWith('blob:')) {
                    try {
                        const bMap = window.__omniBlobMap || (window.top && window.top.__omniBlobMap);
                        if (bMap && bMap.has(src)) {
                            const blob = bMap.get(src);
                            const dataUrl = await new Promise((res, rej) => {
                                const r = new FileReader();
                                r.onloadend = () => res(r.result);
                                r.onerror = rej;
                                r.readAsDataURL(blob);
                            });
                            if (dataUrl) return dataUrl;
                        }
                    } catch(_) {}
                    try {
                        const resp = await fetch(src);
                        const blob = await resp.blob();
                        const dataUrl = await new Promise((res, rej) => {
                            const r = new FileReader();
                            r.onloadend = () => res(r.result);
                            r.onerror = rej;
                            r.readAsDataURL(blob);
                        });
                        if (dataUrl) return dataUrl;
                    } catch(_) {}
                }
                if (img.complete && img.naturalWidth > 0) {
                    try {
                        const c = document.createElement('canvas');
                        c.width = img.naturalWidth;
                        c.height = img.naturalHeight;
                        const ctx = c.getContext('2d');
                        if (ctx) {
                            ctx.drawImage(img, 0, 0);
                            return c.toDataURL('image/png');
                        }
                    } catch(_) {}
                }
                if (src.startsWith('http://') || src.startsWith('https://')) {
                    try {
                        const resp = await fetch(src, { credentials: 'include' });
                        if (resp.ok) {
                            const blob = await resp.blob();
                            const dataUrl = await new Promise((res, rej) => {
                                const r = new FileReader();
                                r.onloadend = () => res(r.result);
                                r.onerror = rej;
                                r.readAsDataURL(blob);
                            });
                            if (dataUrl) return dataUrl;
                        }
                    } catch(_) {}
                }
                return null;
            }

            async function collectTurnImages(turnContainers) {
                if (!turnContainers || turnContainers.length === 0) return [];
                const found = [];
                const seenNodes = new Set();
                for (const turn of turnContainers) {
                    if (!turn) continue;
                    const imgs = Array.from(turn.querySelectorAll('ms-image-chunk img.loaded-image, ms-image-chunk img[src^="data:image/"], ms-image-chunk img[src^="blob:"], img.loaded-image'));
                    for (const img of imgs) {
                        if (seenNodes.has(img)) continue;
                        seenNodes.add(img);
                        if (img.closest('ms-thought-chunk') || img.classList.contains('avatar')) continue;
                        const dataUrl = await imgElementToDataUrl(img);
                        if (!dataUrl || !dataUrl.startsWith('data:image/')) continue;
                        const commaIdx = dataUrl.indexOf(',');
                        if (commaIdx === -1 || dataUrl.length - commaIdx < 64) continue;
                        const header = dataUrl.slice(5, commaIdx);
                        const semiIdx = header.indexOf(';');
                        const mimeType = (semiIdx >= 0 ? header.slice(0, semiIdx) : header).toLowerCase() || 'image/png';
                        const ext = mimeType.includes('jpeg') || mimeType.includes('jpg') ? 'jpg'
                            : (mimeType.includes('webp') ? 'webp'
                            : (mimeType.includes('gif') ? 'gif' : 'png'));
                        const altName = (img.getAttribute('alt') || '').trim();
                        const fileName = altName || ('generated_image_' + (found.length + 1) + '.' + ext);
                        found.push({
                            fileName: fileName,
                            mimeType: mimeType,
                            dataUrl: dataUrl,
                            source: 'dom'
                        });
                    }
                }
                return found;
            }
            function releaseTurnMemory(turnContainers, wireToken) {
                try {
                    if (wireToken && window.__omniWire && window.__omniWire.purgeTurn) {
                        window.__omniWire.purgeTurn(wireToken);
                    }
                    if (!document.getElementById('omni-headless-diet')) {
                        const st = document.createElement('style');
                        st.id = 'omni-headless-diet';
                        st.textContent = [
                            'ms-chat-turn { content-visibility: auto; contain-intrinsic-size: auto 180px; }',
                            '*, *::before, *::after { transition-duration: 0.001ms !important; animation-duration: 0.001ms !important; }',
                            'ms-thought-chunk * { backdrop-filter: none !important; box-shadow: none !important; }'
                        ].join('\n');
                        (document.head || document.documentElement).appendChild(st);
                    }
                    const targets = (turnContainers && turnContainers.length > 0)
                        ? turnContainers
                        : Array.from(document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model'));
                    let releasedImgs = 0;
                    for (const turn of targets) {
                        if (!turn) continue;
                        turn.querySelectorAll('ms-image-chunk img').forEach(img => {
                            if (img.getAttribute('data-omni-released') === '1') return;
                            img.setAttribute('data-omni-released', '1');
                            img.removeAttribute('srcset');
                            img.src = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7';
                            releasedImgs++;
                        });
                        turn.querySelectorAll('ms-thought-chunk mat-expansion-panel-header[aria-expanded="true"], ms-thought-chunk button[aria-expanded="true"]').forEach(hdr => {
                            try { hdr.click(); } catch(_) {}
                        });
                    }
                    if (releasedImgs > 0) {
                        hostLog('MEM_TRIM', '🧹 Released ' + releasedImgs + ' rendered image texture(s) & purged wire buffers.');
                    }
                } catch(e) {
                    hostLog('MEM_TRIM_WARN', 'Memory trim error: ' + e.message);
                }
            }
function isRunButtonReady(btn) {
                if (!btn) return false;
                if (btn.disabled || btn.hasAttribute('disabled')) return false;
                if (btn.getAttribute('aria-disabled') === 'true') return false;
                if (btn.classList.contains('disabled') || btn.classList.contains('mat-mdc-button-disabled') || btn.classList.contains('mdc-button--disabled')) return false;
                return true;
            }

            function setNativeElementValue(el, val) {
                const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                const descriptor = Object.getOwnPropertyDescriptor(proto, 'value');
                if (descriptor && descriptor.set) {
                    descriptor.set.call(el, val);
                } else {
                    el.value = val;
                }
            }

            async function safeInjectText(el, text, instantMode) {
                try {
                    if (instantMode) {
                        el.focus();
                        setNativeElementValue(el, text);
                        el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                        try {
                            el.dispatchEvent(new InputEvent('input', {
                                bubbles: true,
                                cancelable: true,
                                inputType: 'insertFromPaste',
                                data: null
                            }));
                        } catch(_) {}
                        el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                        return;
                    }
                    await humanClick(el);
                    el.focus();
                    await randomDelay(120, 260);

                    if (text.length <= 40) {
                        let current = '';
                        setNativeElementValue(el, '');
                        el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                        for (let i = 0; i < text.length; i++) {
                            const ch = text[i];
                            const code = ch.charCodeAt(0);
                            el.dispatchEvent(new KeyboardEvent('keydown', { key: ch, keyCode: code, which: code, bubbles: true, cancelable: true }));
                            try {
                                el.dispatchEvent(new InputEvent('beforeinput', { bubbles: true, cancelable: true, inputType: 'insertText', data: ch }));
                            } catch(_) {}
                            current += ch;
                            setNativeElementValue(el, current);
                            try {
                                el.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, inputType: 'insertText', data: ch }));
                            } catch(_) {
                                el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                            }
                            el.dispatchEvent(new KeyboardEvent('keyup', { key: ch, keyCode: code, which: code, bubbles: true, cancelable: true }));
                            await delay(18 + Math.floor(Math.random() * 36) + (Math.random() < 0.08 ? 60 : 0));
                        }
                        el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                        await randomDelay(140, 300);
                    } else {
                        await randomDelay(140, 320);
                        try {
                            const dt = new DataTransfer();
                            dt.setData('text/plain', text);
                            el.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: dt }));
                        } catch(_) {}
                        try {
                            el.dispatchEvent(new InputEvent('beforeinput', {
                                bubbles: true,
                                cancelable: true,
                                inputType: 'insertFromPaste',
                                data: null
                            }));
                        } catch(_) {}
                        setNativeElementValue(el, text);
                        try {
                            el.dispatchEvent(new InputEvent('input', {
                                bubbles: true,
                                cancelable: true,
                                inputType: 'insertFromPaste',
                                data: null
                            }));
                        } catch(_) {
                            el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                        }
                        el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                        await randomDelay(220, 480);
                    }
                } catch(e) {
                    hostLog('INJECT_ERR', 'Error typing text: ' + e.message);
                    try { el.value = text; } catch(_) {}
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                }
            }

            function isTemporaryChatActive() {
                return !!(
                    document.querySelector('ms-incognito-mode-indicator') ||
                    document.querySelector('.incognito-container') ||
                    (document.querySelector('.page-title')?.textContent || '').toLowerCase().includes('temporary chat')
                );
            }

            window.__omniPuppet = {
                isConfigured: false,
                isBusy: false,
                aborted: false,

                abort: function() {
                    this.aborted = true;
                    this.isBusy = false;
                    try {
                        const stopBtn = document.querySelector('ms-run-button button.stoppable, button.ctrl-enter-submits.stoppable, button[aria-label*="Stop"]');
                        if (stopBtn && isElementVisible(stopBtn)) stopBtn.click();
                    } catch(_) {}
                    hostLog('PUPPET', 'Puppet execution aborted by host.');
                },

                _isReady: false,
                _initPromise: null,

                init: function() {
                    if (this._isReady) return Promise.resolve(true);
                    if (this._initPromise) return this._initPromise;
                    const self = this;
                    this._initPromise = (async function() {
                        try {
                    hostLog('PUPPET_INIT', 'Initializing AI Studio Puppet Engine (Turbo)...');
                    if (window.location.href.includes('accounts.google.com') || window.location.href.includes('/signin/')) {
                        const authErr = 'Account not logged in on this profile. Please log in to Google AI Studio first.';
                        hostLog('AUTH_ERR', authErr);
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetReady) {
                            window.OmniAutomator.onPuppetReady(false, authErr);
                        }
                        return false;
                    }

                    await dismissInterstitials();
                    let mountAttempts = 0;
                    let promptArea = null;

                    while (mountAttempts < 300) {
                        if (mountAttempts % 10 === 0) await dismissInterstitials();
                        promptArea = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                        if (promptArea && isElementVisible(promptArea)) break;
                        await delay(120);
                        mountAttempts++;
                    }

                    if (!promptArea) {
                        const err = 'Failed to locate prompt textarea after 35s.';
                        hostLog('MOUNT_ERR', err);
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetReady) {
                            window.OmniAutomator.onPuppetReady(false, err);
                        }
                        return false;
                    }

                    hostLog('PUPPET_INIT', 'Prompt area mounted. Waiting for AI Studio auth/model boot RPCs to settle...');
                    let warmTicks = 0;
                    while (warmTicks < 60 && !self.aborted) {
                        const warm = (window.__omniWire && window.__omniWire.isSessionWarm) ? window.__omniWire.isSessionWarm() : null;
                        if (warm && warm.ready) {
                            hostLog('PUPPET_INIT', 'Boot settled cleanly (' + (warmTicks * 100) + 'ms, accessToken=' + warm.hasAccessToken + ', waa=' + warm.hasWaa + ', models=' + warm.hasListModels + ').');
                            break;
                        }
                        await delay(100);
                        warmTicks++;
                    }
                    await randomDelay(350, 750);
                    self._isReady = true;
                    try {
                        if (window.__omniThreadSwap && window.__omniThreadSwap.probe) {
                            const probeRes = window.__omniThreadSwap.probe();
                            hostLog('SIM_PROBE', JSON.stringify(probeRes));
                        }
                    } catch(probeErr) {
                        hostLog('SIM_PROBE_WARN', probeErr.message);
                    }
                    hostLog('PUPPET_INIT', 'Session warm and ready!');
                    if (window.OmniAutomator && window.OmniAutomator.onPuppetReady) {
                        window.OmniAutomator.onPuppetReady(true, 'Ready');
                    }
                    return true;
                        } finally {
                            self._initPromise = null;
                        }
                    })();
                    return this._initPromise;
                },

                configure: async function(opts) {
                    opts = opts || {};
                    const SYS_TITLE = opts.sysTitle || '';
                    const SYS_PROMPT = opts.sysPrompt || '';
                    const THINKING_LEVEL = opts.thinkingLevel || 'Default';
                    const TEMPORARY_CHAT = !!opts.temporaryChat;
                    const FALLBACK_ENABLED = opts.fallbackEnabled !== false;
                    const HEADLESS_TURBO = opts.headlessTurbo === true;
                    const PRESET_ACTION = String(opts.presetAction || '').toLowerCase();
                    const CREATE_IF_MISSING = opts.createIfMissing !== false;
                    const SKIP_IF_EXISTS = !!opts.skipIfExists;
                    const FORCE_UPDATE_SYS_PROMPT = PRESET_ACTION === 'create' || PRESET_ACTION === 'replace' || opts.forceUpdateSysPrompt === true;
                    let presetOutcome = 'Configured';

                    try {
                        if (HEADLESS_TURBO && window.__omniEnableHeadlessTurbo) {
                            window.__omniEnableHeadlessTurbo();
                        }

                        await dismissInterstitials();
                        const currentTempState = isTemporaryChatActive();
                        if (TEMPORARY_CHAT !== currentTempState) {
                            hostLog('TEMP_CHAT', (TEMPORARY_CHAT ? 'Enabling' : 'Disabling') + ' Temporary Chat...');
                            updateStatus(TEMPORARY_CHAT ? 'Activating Temporary Chat...' : 'Restoring persistent chat...');
                            const overflowBtn = document.querySelector('.overflow-menu-wrapper button, button[aria-label*="View more actions"]');
                            if (overflowBtn && isElementVisible(overflowBtn)) {
                                await humanClick(overflowBtn);
                                const tempChatOption = await waitForEl('button[data-test-incognito-toggle], button[aria-label*="temporary chat"]', 1500, 40);
                                if (tempChatOption) {
                                    await randomDelay(180, 380);
                                    await humanClick(tempChatOption);
                                    await randomDelay(240, 460);
                                } else {
                                    await humanClick(document.body);
                                    await randomDelay(150, 280);
                                }
                            }
                        }

                        const TARGET_MODEL = opts.model || '';
                        const OUTPUT_FORMAT = (opts.outputFormat || '').trim();
                        const HAS_TEMP = opts.temperature !== undefined && opts.temperature !== null && String(opts.temperature).trim() !== '' && String(opts.temperature).toLowerCase() !== 'default';
                        const TEMPERATURE = HAS_TEMP ? String(opts.temperature).trim() : '';
                        const ASPECT_RATIO = (opts.aspectRatio || '').trim();
                        const RESOLUTION = (opts.resolution || '').trim();
                        const needsSettings = (SYS_PROMPT && SYS_PROMPT.length > 0) ||
                            (SYS_TITLE && SYS_TITLE.length > 0) ||
                            (THINKING_LEVEL && THINKING_LEVEL !== 'Default') ||
                            (TARGET_MODEL && TARGET_MODEL !== 'Default') ||
                            (OUTPUT_FORMAT && OUTPUT_FORMAT !== 'Default') ||
                            HAS_TEMP ||
                            (ASPECT_RATIO && ASPECT_RATIO !== 'Default') ||
                            (RESOLUTION && RESOLUTION !== 'Default');
                        if (needsSettings) {
                            let runSettingsRoot = document.querySelector('ms-prompt-run-settings, button.system-instructions-card, button[data-test-system-instructions-card], ms-system-instructions-panel button');
                            if (!isElementVisible(runSettingsRoot)) {
                                updateStatus('Opening Settings Drawer...');
                                const tuneBtn = document.querySelector('button.runsettings-toggle-button, button[aria-label*="Toggle run settings"], button[aria-label*="run settings"]');
                                if (tuneBtn && isElementVisible(tuneBtn)) {
                                    await humanClick(tuneBtn);
                                    await waitForEl('ms-prompt-run-settings, ms-thinking-level-setting mat-select, button.system-instructions-card, mat-select[aria-label="Aspect ratio"]', 1500, 40);
                                    await randomDelay(220, 420);
                                }
                            }

                            if (TARGET_MODEL && TARGET_MODEL !== 'Default' && TARGET_MODEL.length > 0) {
                                try {
                                    const modelSelect = document.querySelector('ms-model-setting mat-select, mat-select[aria-label*="Model"], ms-model-switcher button');
                                    if (modelSelect) {
                                        const curModel = (modelSelect.textContent || '').trim().toLowerCase();
                                        const targetClean = TARGET_MODEL.toLowerCase().replace(/[-_]/g, ' ');
                                        if (!curModel.includes(targetClean)) {
                                            hostLog('SETTINGS', 'Switching model to: ' + TARGET_MODEL);
                                            await humanClick(modelSelect);
                                            await waitForEl('.mat-mdc-select-panel mat-option, mat-option, .model-option', 1500, 40);
                                            await randomDelay(180, 380);
                                            const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option, .model-option'));
                                            const match = options.find(o => {
                                                const oText = (o.textContent || '').trim().toLowerCase();
                                                return oText.includes(TARGET_MODEL.toLowerCase()) || oText.includes(targetClean);
                                            });
                                            if (match) {
                                                await humanClick(match);
                                                hostLog('SETTINGS', 'Model switched to: ' + (match.textContent || '').trim());
                                            } else {
                                                await humanClick(document.body);
                                            }
                                            await randomDelay(220, 440);
                                        }
                                    }
                                } catch(e) {
                                    hostLog('SETTINGS_WARN', 'Model switch attempt: ' + e.message);
                                }
                            }

                            if (THINKING_LEVEL && THINKING_LEVEL !== 'Default') {
                                try {
                                    const thinkingSelect = document.querySelector('ms-thinking-level-setting mat-select, mat-select[aria-label*="Thinking"]');
                                    if (thinkingSelect) {
                                        const currentVal = (thinkingSelect.textContent || '').trim().toLowerCase();
                                        if (!currentVal.includes(THINKING_LEVEL.toLowerCase())) {
                                            await humanClick(thinkingSelect);
                                            await waitForEl('.mat-mdc-select-panel mat-option, mat-option', 1500, 40);
                                            await randomDelay(180, 380);
                                            const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option'));
                                            const match = options.find(o => (o.textContent || '').trim().toLowerCase().includes(THINKING_LEVEL.toLowerCase()));
                                            if (match) await humanClick(match);
                                            else await humanClick(document.body);
                                            await randomDelay(220, 440);
                                        }
                                    }
                                } catch(e) {
                                    hostLog('SETTINGS_WARN', 'Thinking level setting failed: ' + e.message);
                                }
                            }

                                                        if (OUTPUT_FORMAT && OUTPUT_FORMAT !== 'Default') {
                                try {
                                    const fmtLower = OUTPUT_FORMAT.toLowerCase().replace(/[_-]/g, ' ');
                                    const wantImagesOnly = fmtLower.includes('only') || fmtLower === 'image' || fmtLower === 'images';
                                    const targetPhrase = wantImagesOnly ? 'images only' : 'images & text';
                                    const toggleBtns = Array.from(document.querySelectorAll('ms-prompt-run-settings ms-button-toggle button[role="radio"], ms-button-toggle button[role="radio"]'));
                                    const matchBtn = toggleBtns.find(b => (b.textContent || '').trim().toLowerCase().includes(targetPhrase));
                                    if (matchBtn && matchBtn.getAttribute('aria-checked') !== 'true') {
                                        hostLog('SETTINGS', 'Switching Output format to: ' + targetPhrase);
                                        await humanClick(matchBtn);
                                        await randomDelay(180, 360);
                                    }
                                } catch(e) {
                                    hostLog('SETTINGS_WARN', 'Output format setting failed: ' + e.message);
                                }
                            }

                            if (HAS_TEMP) {
                                try {
                                    const tempInput = document.querySelector('ms-slider[title="Temperature"] input[role="spinbutton"], input[type="text"][aria-label="Temperature"], input[aria-label="Temperature"][type="range"]');
                                    if (tempInput && isElementVisible(tempInput)) {
                                        const curTemp = String(tempInput.value || tempInput.getAttribute('aria-valuenow') || '').trim();
                                        if (curTemp !== TEMPERATURE) {
                                            hostLog('SETTINGS', 'Setting Temperature to: ' + TEMPERATURE);
                                            await safeInjectText(tempInput, TEMPERATURE);
                                            try {
                                                tempInput.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
                                                tempInput.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
                                                tempInput.blur();
                                            } catch(_) {}
                                            await randomDelay(180, 360);
                                        }
                                    }
                                } catch(e) {
                                    hostLog('SETTINGS_WARN', 'Temperature setting failed: ' + e.message);
                                }
                            }

                            if (ASPECT_RATIO && ASPECT_RATIO !== 'Default') {
                                try {
                                    const arSelect = document.querySelector('mat-select[aria-label="Aspect ratio"]');
                                    if (arSelect) {
                                        const curAr = (arSelect.textContent || '').trim().toLowerCase();
                                        if (curAr !== ASPECT_RATIO.toLowerCase()) {
                                            hostLog('SETTINGS', 'Setting Aspect ratio to: ' + ASPECT_RATIO);
                                            await humanClick(arSelect);
                                            await waitForEl('.mat-mdc-select-panel mat-option, mat-option', 1500, 40);
                                            await randomDelay(180, 360);
                                            const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option'));
                                            const match = options.find(o => (o.textContent || '').trim().toLowerCase() === ASPECT_RATIO.toLowerCase())
                                                || options.find(o => (o.textContent || '').trim().toLowerCase().includes(ASPECT_RATIO.toLowerCase()));
                                            if (match) await humanClick(match);
                                            else await humanClick(document.body);
                                            await randomDelay(220, 420);
                                        }
                                    }
                                } catch(e) {
                                    hostLog('SETTINGS_WARN', 'Aspect ratio setting failed: ' + e.message);
                                }
                            }

                            if (RESOLUTION && RESOLUTION !== 'Default') {
                                try {
                                    const resSelect = document.querySelector('mat-select[aria-label="Resolution"]');
                                    if (resSelect) {
                                        const curRes = (resSelect.textContent || '').trim().toLowerCase();
                                        if (curRes !== RESOLUTION.toLowerCase()) {
                                            hostLog('SETTINGS', 'Setting Resolution to: ' + RESOLUTION);
                                            await humanClick(resSelect);
                                            await waitForEl('.mat-mdc-select-panel mat-option, mat-option', 1500, 40);
                                            await randomDelay(180, 360);
                                            const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option'));
                                            const match = options.find(o => (o.textContent || '').trim().toLowerCase() === RESOLUTION.toLowerCase())
                                                || options.find(o => (o.textContent || '').trim().toLowerCase().includes(RESOLUTION.toLowerCase()));
                                            if (match) await humanClick(match);
                                            else await humanClick(document.body);
                                            await randomDelay(220, 420);
                                        }
                                    }
                                } catch(e) {
                                    hostLog('SETTINGS_WARN', 'Resolution setting failed: ' + e.message);
                                }
                            }
if ((SYS_TITLE && SYS_TITLE.length > 0) || (SYS_PROMPT && SYS_PROMPT.length > 0)) {
                                try {
                                    updateStatus('Checking System Instructions...');
                                    // Pre-seed/upsert localStorage preset list when allowed
                                    if (SYS_TITLE && SYS_TITLE.length > 0 && SYS_PROMPT && SYS_PROMPT.length > 0) {
                                        try {
                                            const lsKey = 'aistudio_all_system_instructions';
                                            const existingList = JSON.parse(window.localStorage.getItem(lsKey) || '[]');
                                            if (Array.isArray(existingList)) {
                                                const normTitle = SYS_TITLE.trim().toLowerCase();
                                                const idx = existingList.findIndex(item => item && (item.title || '').trim().toLowerCase() === normTitle);
                                                if (idx >= 0) {
                                                    if (!(PRESET_ACTION === 'create' && SKIP_IF_EXISTS) && existingList[idx].text !== SYS_PROMPT) {
                                                        existingList[idx].text = SYS_PROMPT;
                                                        window.localStorage.setItem(lsKey, JSON.stringify(existingList));
                                                        hostLog('SYS_PROMPT', 'Updated existing preset "' + SYS_TITLE + '" in localStorage.');
                                                    }
                                                } else if (PRESET_ACTION !== 'replace' || CREATE_IF_MISSING) {
                                                    existingList.push({ title: SYS_TITLE.trim(), text: SYS_PROMPT });
                                                    window.localStorage.setItem(lsKey, JSON.stringify(existingList));
                                                    hostLog('SYS_PROMPT', 'Pre-seeded new preset "' + SYS_TITLE + '" into localStorage.');
                                                }
                                            }
                                        } catch(lsErr) {
                                            hostLog('SYS_PROMPT_WARN', 'localStorage preset upsert failed: ' + lsErr.message);
                                        }
                                    }

                                    let sysCard = document.querySelector('button.system-instructions-card, button[data-test-system-instructions-card], ms-system-instructions-panel button');
                                    const cardSub = (sysCard ? (sysCard.querySelector('.subtitle')?.textContent || '') : '').trim();
                                    const alreadyMatches = (SYS_TITLE && cardSub.toLowerCase().includes(SYS_TITLE.toLowerCase())) ||
                                                           (SYS_PROMPT && cardSub.length > 15 && SYS_PROMPT.startsWith(cardSub.slice(0, 15)));

                                    if (alreadyMatches && !FORCE_UPDATE_SYS_PROMPT) {
                                        hostLog('SYS_PROMPT', 'System instructions already active on card. Skipping.');
                                    } else if (sysCard) {
                                        window.__omniConfiguringSysPrompt = true;
                                        try {
                                            await humanClick(sysCard);
                                            await waitForEl('ms-system-instructions', 1800, 40);
                                            await randomDelay(220, 420);
                                            let matchedExisting = false;
                                            let skipPresetEdit = false;

                                            const sysSelect = document.querySelector('ms-system-instructions mat-select, .select-tooltip-wrapper mat-select');
                                            if (sysSelect) {
                                                const curPreset = (sysSelect.textContent || '').trim().toLowerCase();
                                                if (SYS_TITLE && curPreset === SYS_TITLE.toLowerCase()) {
                                                    if (PRESET_ACTION === 'create' && SKIP_IF_EXISTS) {
                                                        skipPresetEdit = true;
                                                        presetOutcome = 'Skipped (already exists)';
                                                    } else {
                                                        matchedExisting = true;
                                                    }
                                                } else {
                                                    await humanClick(sysSelect);
                                                    await waitForEl('.mat-mdc-select-panel mat-option, mat-option', 1500, 40);
                                                    await randomDelay(180, 360);
                                                    const options = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option'));
                                                    if (SYS_TITLE && SYS_TITLE.length > 0) {
                                                        const match = options.find(opt => (opt.textContent || '').trim().toLowerCase() === SYS_TITLE.toLowerCase());
                                                        if (match) {
                                                            if (PRESET_ACTION === 'create' && SKIP_IF_EXISTS) {
                                                                await humanClick(document.body);
                                                                await randomDelay(140, 260);
                                                                skipPresetEdit = true;
                                                                presetOutcome = 'Skipped (already exists)';
                                                            } else {
                                                                await humanClick(match);
                                                                matchedExisting = true;
                                                                hostLog('SYS_PROMPT', 'Selected preset "' + SYS_TITLE + '" in 1 click.');
                                                                await randomDelay(260, 480);
                                                            }
                                                        }
                                                    }
                                                    if (!matchedExisting && !skipPresetEdit) {
                                                        if (PRESET_ACTION === 'replace' && !CREATE_IF_MISSING) {
                                                            await humanClick(document.body);
                                                            await randomDelay(140, 260);
                                                            skipPresetEdit = true;
                                                            presetOutcome = 'Skipped (not found)';
                                                        } else {
                                                            const createNewOpt = options.find(opt => (opt.textContent || '').includes('Create new instruction'));
                                                            if (createNewOpt) {
                                                                await humanClick(createNewOpt);
                                                                await randomDelay(220, 450);
                                                            } else {
                                                                await humanClick(document.body);
                                                                await randomDelay(140, 280);
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (!skipPresetEdit && !matchedExisting && FALLBACK_ENABLED && SYS_PROMPT && SYS_PROMPT.length > 0) {
                                                const titleInput = document.querySelector('ms-system-instructions .title-row input, ms-system-instructions input[placeholder*="Title"], ms-system-instructions input');
                                                if (titleInput && SYS_TITLE && SYS_TITLE.length > 0 && titleInput.value !== SYS_TITLE) {
                                                    await safeInjectText(titleInput, SYS_TITLE);
                                                    await randomDelay(180, 350);
                                                }
                                                const sysTa = await waitForEl('ms-system-instructions textarea, textarea.in-run-settings, textarea[aria-label*="System"], textarea[placeholder*="instructions"]', 2000, 40);
                                                if (sysTa && sysTa.value !== SYS_PROMPT) {
                                                    await safeInjectText(sysTa, SYS_PROMPT);
                                                    await randomDelay(250, 500);
                                                }
                                                let saveWait = 0;
                                                while (saveWait < 40) {
                                                    const saveIndicator = document.querySelector('mat-dialog-container .saving-status, .saving-status');
                                                    if (saveIndicator && (saveIndicator.textContent || '').toLowerCase().includes('saved')) break;
                                                    await delay(100);
                                                    saveWait++;
                                                }
                                                presetOutcome = 'Created';
                                            } else if (!skipPresetEdit && matchedExisting && FORCE_UPDATE_SYS_PROMPT && SYS_PROMPT && SYS_PROMPT.length > 0) {
                                                const sysTa = await waitForEl('ms-system-instructions textarea, textarea.in-run-settings, textarea[aria-label*="System"], textarea[placeholder*="instructions"]', 2000, 40);
                                                if (sysTa) {
                                                    if (sysTa.value !== SYS_PROMPT) {
                                                        updateStatus('Replacing preset "' + SYS_TITLE + '"...');
                                                        await safeInjectText(sysTa, SYS_PROMPT);
                                                        await randomDelay(300, 550);
                                                        let saveWait = 0;
                                                        while (saveWait < 45) {
                                                            const saveIndicator = document.querySelector('mat-dialog-container .saving-status, .saving-status');
                                                            if (saveIndicator && (saveIndicator.textContent || '').toLowerCase().includes('saved')) break;
                                                            await delay(100);
                                                            saveWait++;
                                                        }
                                                        presetOutcome = 'Replaced';
                                                    } else {
                                                        presetOutcome = 'Already up to date';
                                                    }
                                                }
                                            }

                                            const closeBtn = document.querySelector('mat-dialog-container button[mat-dialog-close], mat-dialog-container button[aria-label*="Close"], button[data-test-close-button]');
                                            if (closeBtn) {
                                                await randomDelay(180, 360);
                                                await humanClick(closeBtn);
                                                await randomDelay(220, 420);
                                            }
                                        } finally {
                                            window.__omniConfiguringSysPrompt = false;
                                        }
                                    }
                                } catch(e) {
                                    hostLog('SYS_PROMPT_ERR', 'System instructions step failed: ' + e.message);
                                }
                            }

                            let promptReady = false;
                            for (let w = 0; w < 10; w++) {
                                const pa = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                                if (pa && isElementVisible(pa)) { promptReady = true; break; }
                                await delay(40);
                            }
                            if (!promptReady) {
                                const closeSettingsBtn = document.querySelector('ms-run-settings button[aria-label="Close run settings panel"], ms-run-settings.expanded button[aria-label*="Close"], .content-container ms-run-settings:not(.collapsed) button[aria-label*="Close"]');
                                if (closeSettingsBtn && isElementVisible(closeSettingsBtn)) {
                                    await humanClick(closeSettingsBtn);
                                    await randomDelay(220, 420);
                                }
                            }
                        }

                        this.isConfigured = true;
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetConfigured) {
                            window.OmniAutomator.onPuppetConfigured(true, presetOutcome || 'Configured');
                        }
                        return true;
                    } catch(err) {
                        hostLog('CONFIG_ERR', err.message);
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetConfigured) {
                            window.OmniAutomator.onPuppetConfigured(false, err.message);
                        }
                        return false;
                    }
                },
                newChat: async function() {
                    hostLog('NEW_CHAT', 'Resetting warm AI Studio session to a fresh chat...');
                    uploadedAttachmentKeys.clear();
                    this.isConfigured = false;
                    if (window.__omniWire && window.__omniWire.resetAll) {
                        window.__omniWire.resetAll();
                    }
                    const newBtn = document.querySelector('a[href="/prompts/new_chat"], button[aria-label*="New chat"], button[data-test-new-chat], ms-nav-bar a[href*="new_chat"]');
                    if (newBtn && isElementVisible(newBtn)) {
                        await humanClick(newBtn);
                        await randomDelay(350, 650);
                        let ticks = 0;
                        while (ticks < 60) {
                            const pa = document.querySelector('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea');
                            if (pa && isElementVisible(pa) && document.querySelectorAll('ms-chat-turn').length === 0) {
                                break;
                            }
                            await delay(100);
                            ticks++;
                        }
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetNewChat) {
                            window.OmniAutomator.onPuppetNewChat(true, 'Ready');
                        }
                        return true;
                    }
                    window.location.href = 'https://aistudio.google.com/prompts/new_chat' + (window.location.search || '');
                    return true;
                },

                executeTurn: async function(turnOpts) {
                    turnOpts = turnOpts || {};
                    let prompt = turnOpts.prompt || '';
                    const allAttachments = turnOpts.attachments || [];
                    const stepLabel = turnOpts.label || 'Turn';
                    const useDeltaMode = !!turnOpts.deltaMode;
                    const instantMode = !!turnOpts.instantMode;
                    this.aborted = false;
                    const releaseImageMemory = turnOpts.releaseImageMemory !== false;
                    const keepJsDataUrl = !!turnOpts.keepJsDataUrl;
                    this.isBusy = true;

                    // Native AIS Attachment Router: Ingest text/code files via [AIS_METADATA] directly, binary via DataTransfer
                    const binaryAttachments = [];
                    const textMetadataBlocks = [];

                    for (const att of allAttachments) {
                        if (!att || !att.data) continue;
                        const name = att.name || 'file.txt';
                        const mime = att.mime || 'text/plain';

                        if (!isBinaryMediaFile(name, mime)) {
                            const decoded = base64ToUtf8Text(att.data);
                            if (decoded !== null) {
                                textMetadataBlocks.push('[AIS_METADATA] [Attached file: name="' + name + '", mime_type="' + mime + '"]\n--- START OF FILE ' + name + ' ---\n\n' + decoded);
                                continue;
                            }
                        }
                        binaryAttachments.push(att);
                    }

                    if (textMetadataBlocks.length > 0) {
                        const directTextPayload = textMetadataBlocks.join('\n\n');
                        prompt = prompt ? (directTextPayload + '\n\n' + prompt) : directTextPayload;
                        hostLog('ATTACHMENTS', '⚡ Ingested ' + textMetadataBlocks.length + ' text/code file(s) directly via [AIS_METADATA] (0ms upload).');
                    }

                    updateStatus((stepLabel + ': Submitting prompt.').trim());
                    const getModelTurnNodes = () => {
                        const raw = Array.from(document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model, [data-turn-role="Model"]'));
                        return raw.filter((el, idx) => raw.indexOf(el) === idx && !raw.some(other => other !== el && other.contains(el)));
                    };
                    const baselineModelTurnCount = getModelTurnNodes().length;
                    const wireTurnToken = (window.__omniWire && window.__omniWire.beginTurn) ? window.__omniWire.beginTurn() : 0;
                    hostLog('WIRE_TURN', 'beginTurn -> token=' + wireTurnToken + ', wireHooked=' + !!(window.__omniWire && window.__omniWire.hasHooked) + ', baselineModelTurns=' + baselineModelTurnCount);

                    if (!this.isConfigured) {
                        await dismissInterstitials();
                    }

                    if (binaryAttachments.length > 0) {
                        await injectAttachments(binaryAttachments, stepLabel);
                    }

                    let activePromptArea = null;
                    for (let a = 0; a < 100; a++) {
                        const allAreas = Array.from(document.querySelectorAll('textarea[formcontrolname="promptText"], textarea[aria-label="Enter a prompt"], textarea'));
                        activePromptArea = allAreas.length > 0 ? allAreas[allAreas.length - 1] : null;
                        if (activePromptArea && isElementVisible(activePromptArea)) break;
                        if (a % 8 === 0) await dismissInterstitials();
                        await delay(50);
                    }

                    if (activePromptArea && prompt && prompt.trim().length > 0) {
                        await safeInjectText(activePromptArea, prompt, instantMode);
                        if (!instantMode) await randomDelay(700, 1500);
                    }

                    if (!checkUiGenerating()) {
                        updateStatus((stepLabel + ': Preparing to run.').trim());
                        let readyTicks = 0;
                        let submitBtn = null;
                        const maxReadyTicks = Math.max(2400, (binaryAttachments ? binaryAttachments.length : 0) * 600);

                        while (readyTicks < maxReadyTicks) {
                            if (checkUiGenerating()) break;
                            submitBtn = document.querySelector('ms-run-button button:not(.stoppable), button.ctrl-enter-submits:not(.stoppable), button[type="submit"]:not(.stoppable)');
                            if (submitBtn && isRunButtonReady(submitBtn)) break;
                            await delay(instantMode ? 15 : 35);
                            readyTicks++;
                        }

                        if (!checkUiGenerating() && submitBtn && isRunButtonReady(submitBtn)) {
                            hostLog('RUN', 'Tapping Run button for ' + stepLabel + (instantMode ? ' [instant]...' : '...'));
                            if (instantMode) {
                                submitBtn.click();
                            } else {
                                await randomDelay(160, 420);
                                await humanClick(submitBtn);
                            }
                        } else if (!checkUiGenerating() && activePromptArea && (activePromptArea.value || '').trim().length > 0) {
                            hostLog('RUN', 'Fallback Ctrl+Enter for ' + stepLabel + '...');
                            activePromptArea.focus();
                            activePromptArea.dispatchEvent(new KeyboardEvent('keydown', {
                                key: 'Enter', code: 'Enter', keyCode: 13, which: 13, ctrlKey: true, bubbles: true, cancelable: true
                            }));
                        }
                    }

                    updateStatus((stepLabel + ': Generating answers.').trim());
                    let lastOutputText = '';
                    let lastThoughtsText = '';
                    let emittedOutputLen = 0;
                    let emittedThoughtsLen = 0;
                    let contentStaticTicks = 0;
                    let totalTurnTicks = 0;
                    let idleTicks = 0;
                    const MAX_IDLE_TICKS = 280; // ~70s silence at 250ms tick
                    const MAX_TOTAL_TICKS = 8600;
                    let turnRetryCount = 0;
                    const MAX_RETRIES = 2;
                    let currentTurnOutput = '';
                    let latestTurnThoughts = '';
                    let activeWireToken = wireTurnToken;
                    let currentTurnImages = [];
                    const seenImageKeys = new Set();
                    const mergeCapturedImages = (list) => {
                        if (!Array.isArray(list) || list.length === 0) return false;
                        let added = false;
                        for (const img of list) {
                            if (!img || !img.dataUrl) continue;
                            const comma = img.dataUrl.indexOf(',');
                            const b64 = comma >= 0 ? img.dataUrl.slice(comma + 1) : img.dataUrl;
                            if (b64.length < 64) continue;
                            const key = b64.length + ':' + b64.slice(0, 48) + ':' + b64.slice(-24);
                            if (seenImageKeys.has(key)) {
                                if (img.source === 'dom' && img.fileName && !img.fileName.startsWith('generated_image_')) {
                                    const existing = currentTurnImages.find(x => x._key === key);
                                    if (existing) existing.fileName = img.fileName;
                                }
                                continue;
                            }
                            seenImageKeys.add(key);
                            currentTurnImages.push({
                                _key: key,
                                fileName: img.fileName || ('generated_image_' + (currentTurnImages.length + 1) + '.png'),
                                mimeType: img.mimeType || 'image/png',
                                dataUrl: img.dataUrl,
                                source: img.source || 'dom'
                            });
                            added = true;
                        }
                        return added;
                    };
                    let usedWireStream = false;
                    let loggedWireMiss = false;
                    let fallbackCtrlTriggered = false;
                    let contWaitStreamId = 0;
                    let contWaitTicks = 0;

                    let wireWakeup = null;
                    const notifyWire = () => {
                        if (wireWakeup) {
                            const fn = wireWakeup;
                            wireWakeup = null;
                            fn();
                        }
                    };
                    const onWireEv = (ev) => {
                        const d = ev && ev.detail;
                        if (!d || (activeWireToken && d.turnToken !== activeWireToken)) return;
                        notifyWire();
                    };
                    window.addEventListener('__omniWireUpdate', onWireEv);

                    const waitForWireOrTick = (ms) => new Promise((resolve) => {
                        let settled = false;
                        const finish = () => {
                            if (settled) return;
                            settled = true;
                            clearTimeout(tid);
                            resolve();
                        };
                        const tid = setTimeout(() => {
                            if (wireWakeup === finish) wireWakeup = null;
                            finish();
                        }, ms);
                        wireWakeup = finish;
                    });

                    function emitTurnUpdate() {
                        const safeOutput = isThinkingPlaceholder(currentTurnOutput) ? '' : currentTurnOutput;
                        if (useDeltaMode && window.OmniAutomator && window.OmniAutomator.onPuppetTurnDelta) {
                            const dt = latestTurnThoughts.slice(emittedThoughtsLen);
                            const doStr = safeOutput.slice(emittedOutputLen);
                            if (dt.length > 0 || doStr.length > 0) {
                                const isFirstAny = (emittedThoughtsLen === 0 && emittedOutputLen === 0);
                                emittedThoughtsLen = latestTurnThoughts.length;
                                emittedOutputLen = safeOutput.length;
                                window.OmniAutomator.onPuppetTurnDelta(dt, doStr, isFirstAny);
                            }
                        } else if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnProgress) {
                            if (latestTurnThoughts.length !== emittedThoughtsLen || safeOutput.length !== emittedOutputLen) {
                                emittedThoughtsLen = latestTurnThoughts.length;
                                emittedOutputLen = safeOutput.length;
                                window.OmniAutomator.onPuppetTurnProgress(latestTurnThoughts, safeOutput);
                            }
                        }
                    }

                    try {
                        while (totalTurnTicks < MAX_TOTAL_TICKS && !this.aborted) {
                            const preWire = (activeWireToken && window.__omniWire) ? window.__omniWire.getTurn(activeWireToken) : null;
                            if (!preWire || !preWire.done) {
                                await waitForWireOrTick(250);
                            }
                            totalTurnTicks++;
                            idleTicks++;

                            if (totalTurnTicks % 18 === 0) {
                                try {
                                    const scroller = document.querySelector('ms-autoscroll-container, .chat-view-container, .chat-history');
                                    if (scroller) scroller.scrollTop += Math.floor(Math.random() * 48) - 10;
                                } catch(_) {}
                            }

                            const wire = (activeWireToken && window.__omniWire) ? window.__omniWire.getTurn(activeWireToken) : null;

                            if (!wire && !fallbackCtrlTriggered && totalTurnTicks === 6 && !checkUiGenerating()) {
                                if (activePromptArea && (activePromptArea.value || '').trim().length > 0) {
                                    fallbackCtrlTriggered = true;
                                    hostLog('RUN', 'Delayed fallback Ctrl+Enter for ' + stepLabel + '...');
                                    activePromptArea.focus();
                                    activePromptArea.dispatchEvent(new KeyboardEvent('keydown', {
                                        key: 'Enter', code: 'Enter', keyCode: 13, which: 13, ctrlKey: true, bubbles: true, cancelable: true
                                    }));
                                }
                            }

                            if (!wire && !loggedWireMiss && totalTurnTicks === 12) {
                                loggedWireMiss = true;
                                const latestSnap = (window.__omniWire && window.__omniWire.getLatest) ? window.__omniWire.getLatest() : null;
                                const unmatched = (window.__omniWire && window.__omniWire.getUnmatched) ? window.__omniWire.getUnmatched(activeWireToken) : [];
                                hostLog('WIRE_MISS', 'No stream matched token=' + activeWireToken + ' after 3s. baselineTurns=' + baselineModelTurnCount + ', curTurns=' + getModelTurnNodes().length + ', unmatched=' + JSON.stringify(unmatched) + ', latest=' + (latestSnap ? (latestSnap.url + ' (done=' + latestSnap.done + ', out=' + latestSnap.output.length + ')') : 'null'));
                            }

                            if (wire) {
                                usedWireStream = true;
                                if (wire.thoughts && wire.thoughts.length > latestTurnThoughts.length) {
                                    latestTurnThoughts = wire.thoughts;
                                    idleTicks = 0;
                                }
                                const wireText = wire.stitchedOutput || wire.output || '';
                                if (wireText && !isThinkingPlaceholder(wireText) && (wireText.length > currentTurnOutput.length || isThinkingPlaceholder(currentTurnOutput))) {
                                    currentTurnOutput = wireText;
                                    idleTicks = 0;
                                }
                                if (wire.images && wire.images.length > 0 && mergeCapturedImages(wire.images)) {
                                    idleTicks = 0;
                                }

                                emitTurnUpdate();

                                if (wire.error) {
                                    const lowerWireErr = String(wire.error).toLowerCase();
                                    if (isVerificationError(lowerWireErr)) {
                                        hostLog('VERIFICATION_LOCK', 'Account verification required (' + wire.httpStatus + '/' + wire.statusCode + '): ' + wire.error);
                                        try {
                                            if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportVerificationLock) {
                                                window.OmniAnalyticsBridge.reportVerificationLock(window.__omniProfileId || 'default', wire.error);
                                            }
                                        } catch(_) {}
                                        this.isBusy = false;
                                        const vErr = 'Verification Required: ' + wire.error;
                                        if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                            window.OmniAutomator.onPuppetTurnError(vErr);
                                        }
                                        return { thoughts: latestTurnThoughts, output: '', error: vErr };
                                    }

                                    const isWireQuota = wire.httpStatus === 429 || wire.statusCode === 8 ||
                                        lowerWireErr.includes('quota') || lowerWireErr.includes('resource exhausted') ||
                                        lowerWireErr.includes('resource_exhausted') || lowerWireErr.includes('rate limit') || lowerWireErr.includes('429');

                                    if (isWireQuota) {
                                        hostLog('WIRE_ERROR', 'Quota exhausted on wire (' + wire.httpStatus + '/' + wire.statusCode + '): ' + wire.error);
                                        this.isBusy = false;
                                        if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                            window.OmniAutomator.onPuppetTurnError('Quota Exhausted (429): ' + wire.error);
                                        }
                                        return { thoughts: latestTurnThoughts, output: '', error: 'Quota Exhausted (429): ' + wire.error };
                                    }
                                    const isWirePermission = wire.httpStatus === 403 || wire.statusCode === 7 ||
                                        lowerWireErr.includes('permission') || lowerWireErr.includes('caller does not have') ||
                                        lowerWireErr.includes('unauthenticated');

                                    if (isWirePermission) {
                                        hostLog('WIRE_PERMISSION_ERR', 'Permission error on wire (' + wire.httpStatus + '/' + wire.statusCode + '): ' + wire.error + '. Aborting session immediately!');
                                        this.isBusy = false;
                                        const pErr = 'Permission Denied: ' + wire.error;
                                        if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                            window.OmniAutomator.onPuppetTurnError(pErr);
                                        }
                                        return { thoughts: latestTurnThoughts, output: '', error: pErr };
                                    }

                                    const isWireRetryable = wire.httpStatus >= 500 ||
                                        lowerWireErr.includes('internal') || lowerWireErr.includes('overloaded') ||
                                        lowerWireErr.includes('unavailable') || lowerWireErr.includes('network');

                                    if (isWireRetryable && turnRetryCount < MAX_RETRIES) {
                                        turnRetryCount++;
                                        hostLog('WIRE_RETRY', 'Transient wire error: "' + wire.error + '". Retrying ' + turnRetryCount + '/' + MAX_RETRIES + '...');
                                        updateStatus((stepLabel + ': Retrying turn, attempt ' + turnRetryCount + '.').trim());
                                        await delay(1200 + (turnRetryCount * 500));
                                        activeWireToken = (window.__omniWire && window.__omniWire.beginTurn) ? window.__omniWire.beginTurn() : 0;
                                        const allTurns = document.querySelectorAll('ms-chat-turn, .chat-turn-container');
                                        const lastTurn = allTurns.length > 0 ? allTurns[allTurns.length - 1] : null;
                                        const rerunBtn = lastTurn ? lastTurn.querySelector('button[name="rerun-button"], button.rerun-button, button[aria-label*="Rerun"]') : null;
                                        if (rerunBtn && isElementVisible(rerunBtn)) await humanClick(rerunBtn);
                                        else {
                                            const submitBtn = document.querySelector('ms-run-button button:not(.stoppable)');
                                            if (submitBtn) await humanClick(submitBtn);
                                        }
                                        lastOutputText = '';
                                        currentTurnOutput = '';
                                        latestTurnThoughts = '';
                                        emittedOutputLen = 0;
                                        emittedThoughtsLen = 0;
                                        contentStaticTicks = 0;
                                        idleTicks = 0;
                                        continue;
                                    } else {
                                        hostLog('WIRE_ERROR', 'Fatal wire error on ' + stepLabel + ': ' + wire.error);
                                        this.isBusy = false;
                                        if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                            window.OmniAutomator.onPuppetTurnError(wire.error);
                                        }
                                        return { thoughts: latestTurnThoughts, output: '', error: wire.error };
                                    }
                                }

                                if (wire.done && wire.statusCode === 0) {
                                    // If finishReason is 2 (MAX_TOKENS) or UI is still running, wait a bounded window for auto-continuation
                                    if (wire.finishReason === 2 || checkUiGenerating()) {
                                        if (contWaitStreamId !== wire.id) {
                                            contWaitStreamId = wire.id;
                                            contWaitTicks = 0;
                                        }
                                        contWaitTicks++;
                                        const uiGen = checkUiGenerating();
                                        const maxContTicks = uiGen ? 38 : 8;
                                        if (contWaitTicks <= maxContTicks) {
                                            if (contWaitTicks === 1 || contWaitTicks % 5 === 0) {
                                                hostLog('WIRE_CONT', 'Stream #' + wire.id + ' ended with finishReason=' + wire.finishReason + ' (uiGen=' + uiGen + ', wait ' + contWaitTicks + '/' + maxContTicks + '). Waiting for auto-continuation stream...');
                                            }
                                            await delay(400);
                                            continue;
                                        }
                                        hostLog('WIRE_CONT_DONE', 'Stream #' + wire.id + ' continuation wait settled after ' + contWaitTicks + ' ticks (uiGen=' + uiGen + ', finishReason=' + wire.finishReason + ', size=' + currentTurnOutput.length + 'c).');
                                    }

                                    if (currentTurnOutput.trim().length > 0 || currentTurnImages.length > 0) {
                                        const firstTokAt = (wire.firstThoughtAt && wire.firstOutputAt) ? Math.min(wire.firstThoughtAt, wire.firstOutputAt) : (wire.firstThoughtAt || wire.firstOutputAt || 0);
                                        const wireTtft = firstTokAt && wire.startedAt ? (firstTokAt - wire.startedAt) : 0;
                                        const incompleteStream = (wire.finishReason === 0) && (!wire.syntaxComplete || !!wire.aborted || !!wire.streamDropped);
                                        if (incompleteStream) {
                                            hostLog('WIRE_INCOMPLETE', '⚠️ Stream #' + wire.id + ' closed incomplete (finishReason=0, syntaxComplete=' + wire.syntaxComplete + ', aborted=' + !!wire.aborted + ', dropped=' + !!wire.streamDropped + ', chunks=' + wire.chunkCount + ', size=' + currentTurnOutput.length + 'c, imgs=' + currentTurnImages.length + '). Handing partial payload up for continuation!');
                                        } else {
                                            hostLog('WIRE_STOP', '⚡ DECISION: Wire stream finished (' + wire.transport + ', finishReason=' + wire.finishReason + ', chunks=' + wire.chunkCount + ', wireTTFT=' + wireTtft + 'ms, size=' + currentTurnOutput.length + 'c, imgs=' + currentTurnImages.length + '). Zero stillness wait!');
                                        }
                                        break;
                                    } else {
                                        hostLog('WIRE_FALLBACK', 'Wire stream closed with 0 parsed chars/images; falling back to DOM scrape (baseline=' + baselineModelTurnCount + ').');
                                        let fbTicks = 0;
                                        while (fbTicks < 16) {
                                            const fbAllContainers = getModelTurnNodes();
                                            const fbNewContainers = fbAllContainers.slice(baselineModelTurnCount);
                                            if (fbNewContainers.length > 0) {
                                                const fbTxt = getScreenText(fbNewContainers[fbNewContainers.length - 1]);
                                                if (fbTxt.length > currentTurnOutput.length) currentTurnOutput = fbTxt;
                                                const fbImgs = await collectTurnImages(fbNewContainers);
                                                if (fbImgs.length > 0) mergeCapturedImages(fbImgs);
                                            }
                                            if (currentTurnOutput.trim().length > 0 || currentTurnImages.length > 0) break;
                                            if (!checkUiGenerating() && fbTicks >= 6) break;
                                            await delay(200);
                                            fbTicks++;
                                        }
                                        emitTurnUpdate();
                                        if (currentTurnOutput.trim().length > 0 || currentTurnImages.length > 0) break;
                                    }
                                }

                                // Fast-path: while wire is actively streaming, skip DOM scraping & UI polls entirely!
                                if (wire.active) {
                                    continue;
                                }
                            }

                            // DOM Error Banner Guard (only checked when wire is not actively streaming)
                            const errBanner = document.querySelector('ms-banner .error-banner-message, ms-global-banner');
                            const turnErr = document.querySelector('.chat-turn-container.model:last-of-type .model-error, ms-chat-turn:last-of-type .model-error');
                            const toast = document.querySelector('.cdk-overlay-container .mat-mdc-simple-snack-bar');
                            const errTxt = ((errBanner ? errBanner.innerText : "") + (turnErr ? turnErr.innerText : "") + (toast ? toast.innerText : "")).trim();

                            if (errTxt && !errTxt.toLowerCase().includes('saved')) {
                                const lowerErr = errTxt.toLowerCase();
                                if (isVerificationError(lowerErr)) {
                                    hostLog('VERIFICATION_LOCK', 'DOM verification gate detected: ' + errTxt);
                                    try {
                                        if (window.OmniAnalyticsBridge && window.OmniAnalyticsBridge.reportVerificationLock) {
                                            window.OmniAnalyticsBridge.reportVerificationLock(window.__omniProfileId || 'default', errTxt);
                                        }
                                    } catch(_) {}
                                    this.isBusy = false;
                                    const vErr = 'Verification Required: ' + errTxt;
                                    if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                        window.OmniAutomator.onPuppetTurnError(vErr);
                                    }
                                    return { thoughts: latestTurnThoughts, output: '', error: vErr };
                                }
                                const isQuota = lowerErr.includes('quota') || lowerErr.includes('resource exhausted') || lowerErr.includes('resource_exhausted') || lowerErr.includes('rate limit') || lowerErr.includes('429');
                                if (isQuota) {
                                    hostLog('STUDIO_ERROR', 'Quota exhausted (429): ' + errTxt);
                                    this.isBusy = false;
                                    if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                        window.OmniAutomator.onPuppetTurnError('Quota Exhausted (429): ' + errTxt);
                                    }
                                    return { thoughts: latestTurnThoughts, output: '', error: 'Quota Exhausted (429): ' + errTxt };
                                }
                                const isDomPermission = lowerErr.includes('permission') || lowerErr.includes('caller does not have') || lowerErr.includes('unauthenticated');
                                if (isDomPermission) {
                                    hostLog('STUDIO_PERMISSION_ERR', 'DOM permission error: ' + errTxt + '. Aborting session immediately!');
                                    this.isBusy = false;
                                    const pErr = 'Permission Denied: ' + errTxt;
                                    if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                        window.OmniAutomator.onPuppetTurnError(pErr);
                                    }
                                    return { thoughts: latestTurnThoughts, output: '', error: pErr };
                                }

                                const isRetryable = lowerErr.includes('internal error') ||
                                                    lowerErr.includes('overloaded') ||
                                                    lowerErr.includes('try again') ||
                                                    lowerErr.includes('server error');

                                if (isRetryable && turnRetryCount < MAX_RETRIES) {
                                    turnRetryCount++;
                                    hostLog('RETRY', 'Transient error: "' + errTxt + '". Retrying attempt ' + turnRetryCount + '/' + MAX_RETRIES + '...');
                                    updateStatus((stepLabel + ': Retrying turn, attempt ' + turnRetryCount + '.').trim());
                                    await delay(1200 + (turnRetryCount * 500));
                                    activeWireToken = (window.__omniWire && window.__omniWire.beginTurn) ? window.__omniWire.beginTurn() : 0;

                                    const allTurns = document.querySelectorAll('ms-chat-turn, .chat-turn-container');
                                    const lastTurn = allTurns.length > 0 ? allTurns[allTurns.length - 1] : null;
                                    const rerunBtn = lastTurn ? lastTurn.querySelector('button[name="rerun-button"], button.rerun-button, button[aria-label*="Rerun"]') : null;
                                    if (rerunBtn && isElementVisible(rerunBtn)) {
                                        await humanClick(rerunBtn);
                                    } else {
                                        const submitBtn = document.querySelector('ms-run-button button:not(.stoppable)');
                                        if (submitBtn) await humanClick(submitBtn);
                                    }
                                    lastOutputText = '';
                                    contentStaticTicks = 0;
                                    idleTicks = 0;
                                    currentTurnOutput = '';
                                    emittedOutputLen = 0;
                                    emittedThoughtsLen = 0;
                                    continue;
                                } else {
                                    hostLog('STUDIO_ERROR', 'Fatal error on ' + stepLabel + ': ' + errTxt);
                                    this.isBusy = false;
                                    if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                        window.OmniAutomator.onPuppetTurnError(errTxt);
                                    }
                                    return { thoughts: latestTurnThoughts, output: '', error: errTxt };
                                }
                            }

                            // Fallback DOM scraping strictly scoped to new turns (>= baselineModelTurnCount),
                            // held back during the first 4s so DOM placeholders cannot race ahead of wire
                            if ((!wire && totalTurnTicks >= 16) || (wire && !wire.active && !wire.done && totalTurnTicks >= 16)) {
                                const allModelContainers = getModelTurnNodes();
                                const newModelContainers = allModelContainers.slice(baselineModelTurnCount);

                                const newThoughtBlocks = [];
                                for (const nt of newModelContainers) {
                                    newThoughtBlocks.push(...Array.from(nt.querySelectorAll('ms-thought-chunk')));
                                }
                                if (newThoughtBlocks.length > 0) {
                                    latestTurnThoughts = newThoughtBlocks
                                        .map(b => (b.innerText || b.textContent || '').trim())
                                        .filter(Boolean)
                                        .join('\n\n')
                                        .trim();
                                }

                                let activeModelTurn = null;
                                for (let i = newModelContainers.length - 1; i >= 0; i--) {
                                    const t = newModelContainers[i];
                                    if (hasTurnAnswerContent(t)) {
                                        activeModelTurn = t;
                                        break;
                                    }
                                }
                                if (!activeModelTurn && newModelContainers.length > 0) {
                                    activeModelTurn = newModelContainers[newModelContainers.length - 1];
                                }

                                if (activeModelTurn) {
                                    const screenText = getScreenText(activeModelTurn);
                                    if (!screenText && !activeModelTurn.__omniLoggedEmptyDom) {
                                        const rawDomText = (activeModelTurn.innerText || activeModelTurn.textContent || '').trim();
                                        if (rawDomText.length > 0 && !activeModelTurn.querySelector('ms-image-chunk img')) {
                                            activeModelTurn.__omniLoggedEmptyDom = true;
                                            hostLog('DOM_SCRAPE_EMPTY_DIAG', 'New turn has rawText=' + rawDomText.length + 'c but getScreenText=0c | htmlHead=' + activeModelTurn.innerHTML.slice(0, 260));
                                        }
                                    }
                                    if (screenText.length >= currentTurnOutput.length) {
                                        currentTurnOutput = screenText;
                                    }
                                }

                                const domImgs = await collectTurnImages(newModelContainers);
                                if (domImgs.length > 0 && mergeCapturedImages(domImgs)) {
                                    idleTicks = 0;
                                    contentStaticTicks = 0;
                                }

                                if (totalTurnTicks % 40 === 0) {
                                    hostLog('DOM_FALLBACK_PULSE', stepLabel + ' ticks=' + totalTurnTicks + ' uiGen=' + checkUiGenerating() + ' totalTurns=' + allModelContainers.length + ' baseline=' + baselineModelTurnCount + ' newTurns=' + newModelContainers.length + ' out=' + currentTurnOutput.length + 'c imgs=' + currentTurnImages.length + ' thoughts=' + latestTurnThoughts.length + 'c');
                                }
                            }

                            const isBackendGenerating = (wire && wire.active) ? true : checkUiGenerating();
                            const hasContent = currentTurnOutput.length > 0 || currentTurnImages.length > 0;
                            const textGrew = currentTurnOutput.length > lastOutputText.length;
                            const thoughtsChanged = latestTurnThoughts !== lastThoughtsText;

                            if (textGrew) {
                                idleTicks = 0;
                                contentStaticTicks = 0;
                                lastOutputText = currentTurnOutput;
                                lastThoughtsText = latestTurnThoughts;
                            } else if (thoughtsChanged) {
                                idleTicks = 0;
                                contentStaticTicks = 0;
                                lastThoughtsText = latestTurnThoughts;
                            } else if (hasContent) {
                                if (usedWireStream) {
                                    if (!checkUiGenerating()) {
                                        contentStaticTicks++;
                                        if (contentStaticTicks >= 8) {
                                            hostLog('WIRE_SAFETY_STOP', '⚡ Wire safety settle: UI stopped generating with ' + currentTurnOutput.length + ' chars captured.');
                                            break;
                                        }
                                    } else {
                                        contentStaticTicks = 0;
                                    }
                                } else {
                                    if (isBackendGenerating) {
                                        contentStaticTicks = 0;
                                    } else {
                                        contentStaticTicks++;
                                    }
                                }
                            }

                            if (!hasContent && idleTicks >= MAX_IDLE_TICKS) {
                                if (turnRetryCount < MAX_RETRIES) {
                                    turnRetryCount++;
                                    hostLog('IDLE_RETRY', 'Silence timeout. Auto-rerun ' + turnRetryCount + '/' + MAX_RETRIES);
                                    idleTicks = 0;
                                    contentStaticTicks = 0;
                                    activeWireToken = (window.__omniWire && window.__omniWire.beginTurn) ? window.__omniWire.beginTurn() : 0;
                                    const allTurns = document.querySelectorAll('ms-chat-turn, .chat-turn-container');
                                    const lastTurn = allTurns.length > 0 ? allTurns[allTurns.length - 1] : null;
                                    const rerunBtn = lastTurn ? lastTurn.querySelector('button[name="rerun-button"], button.rerun-button, button[aria-label*="Rerun"]') : null;
                                    if (rerunBtn && isElementVisible(rerunBtn)) await humanClick(rerunBtn);
                                    else {
                                        const retrySubmit = document.querySelector('ms-run-button button:not(.stoppable)');
                                        if (retrySubmit && isRunButtonReady(retrySubmit)) await humanClick(retrySubmit);
                                    }
                                    await delay(1200);
                                    continue;
                                } else {
                                    const timeoutErr = 'AI Studio generation stalled after ' + MAX_RETRIES + ' rerun attempts.';
                                    this.isBusy = false;
                                    if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                                        window.OmniAutomator.onPuppetTurnError(timeoutErr);
                                    }
                                    return { thoughts: latestTurnThoughts, output: '', error: timeoutErr };
                                }
                            }

                            emitTurnUpdate();

                            if (!usedWireStream) {
                                const trimmedOutput = currentTurnOutput.trim();
                                const looksLikeJson = trimmedOutput.startsWith('{') || trimmedOutput.startsWith('[') || trimmedOutput.includes('"solutions"');
                                const balanced = looksLikeJson && isBracketsBalanced(trimmedOutput);
                                const targetTicks = (currentTurnImages.length > 0 && trimmedOutput.length === 0) ? 10 : (balanced ? 18 : 32);

                                if (hasContent && !isBackendGenerating && contentStaticTicks >= targetTicks && (balanced || trimmedOutput.length >= 20 || currentTurnImages.length > 0)) {
                                    hostLog('DECISION_STOP', '🛑 DECISION: Fallback DOM turn completed (' + currentTurnOutput.length + ' chars, ' + currentTurnImages.length + ' image(s)).');
                                    break;
                                }
                            }
                        }
                    } finally {
                        window.removeEventListener('__omniWireUpdate', onWireEv);
                    }

                    if (this.aborted) {
                        this.isBusy = false;
                        currentTurnImages.length = 0;
                        seenImageKeys.clear();
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                            window.OmniAutomator.onPuppetTurnError('Aborted by user');
                        }
                        return { thoughts: latestTurnThoughts, output: '', images: [], error: 'Aborted by user' };
                    }

                    // Final settle pass to capture any late-mounted <ms-image-chunk> or alt filenames</find>
                    try {
                        let settleContainers = getModelTurnNodes().slice(baselineModelTurnCount);
                        if (currentTurnImages.length === 0 && currentTurnOutput.trim().length === 0) {
                            for (let s = 0; s < 5; s++) {
                                const sImgs = await collectTurnImages(settleContainers);
                                if (sImgs.length > 0) { mergeCapturedImages(sImgs); break; }
                                await delay(200);
                                settleContainers = getModelTurnNodes().slice(baselineModelTurnCount);
                            }
                        } else {
                            const sImgs = await collectTurnImages(settleContainers);
                            if (sImgs.length > 0) mergeCapturedImages(sImgs);
                        }
                    } catch(_) {}

                    this.isBusy = false;
                    if (currentTurnOutput.trim().length === 0 && currentTurnImages.length === 0) {
                        const emptyErr = 'AI Studio generation ended with empty output';
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnError) {
                            window.OmniAutomator.onPuppetTurnError(emptyErr);
                        }
                        return { thoughts: latestTurnThoughts, output: '', images: [], error: emptyErr };
                    }

                    // Cloud Sync Grace Period: Only needed for persistent chats
                    if (!isTemporaryChatActive()) {
                        updateStatus((stepLabel + ': Committing cloud auto-save...').trim());
                        hostLog('DRIVE_SYNC', 'Waiting for Google AI Studio cloud auto-save to commit before finishing turn...');
                        let syncWaitTicks = 0;
                        while (syncWaitTicks < 10 && !this.aborted) {
                            const saveIndicator = document.querySelector('mat-dialog-container .saving-status, .saving-status, [aria-label*="Saved"], [data-test-save-status]');
                            if (saveIndicator && (saveIndicator.textContent || '').toLowerCase().includes('saved')) {
                                hostLog('DRIVE_SYNC', '✅ Google AI Studio marked chat as Saved.');
                                break;
                            }
                            await delay(400);
                            syncWaitTicks++;
                        }
                        await delay(800);
                    }

                    const finalWire = (activeWireToken && window.__omniWire) ? window.__omniWire.getTurn(activeWireToken) : null;
                    const finalFinishReason = finalWire ? (finalWire.finishReason || 0) : 0;
                    const finalFirstTokAt = finalWire ? ((finalWire.firstThoughtAt && finalWire.firstOutputAt) ? Math.min(finalWire.firstThoughtAt, finalWire.firstOutputAt) : (finalWire.firstThoughtAt || finalWire.firstOutputAt || 0)) : 0;
                    const finalWireTtftMs = (finalWire && finalFirstTokAt && finalWire.startedAt) ? Math.max(0, finalFirstTokAt - finalWire.startedAt) : null;
                    const wireIncomplete = finalWire ? (finalFinishReason === 0 && (!finalWire.syntaxComplete || !!finalWire.aborted || !!finalWire.streamDropped)) : false;
                    const isTruncated = (finalFinishReason === 2) || wireIncomplete;
                    const telemetry = {
                        usedWire: usedWireStream,
                        wireTtftMs: finalWireTtftMs,
                        finishReason: finalFinishReason,
                        truncated: isTruncated,
                        wireIncomplete: wireIncomplete,
                        httpStatus: finalWire ? (finalWire.httpStatus || 0) : 0,
                        statusCode: finalWire ? (finalWire.statusCode || 0) : 0,
                        statusDetails: finalWire ? (finalWire.statusDetails || '') : '',
                        chunkCount: finalWire ? (finalWire.chunkCount || 0) : 0,
                        transport: finalWire ? (finalWire.transport || '') : 'dom',
                        syntaxComplete: finalWire ? !!finalWire.syntaxComplete : false,
                        aborted: finalWire ? !!finalWire.aborted : false,
                        streamDropped: finalWire ? !!finalWire.streamDropped : false,
                        isContinuationStream: finalWire ? !!finalWire.isContinuation : false,
                        durationMs: finalWire && finalWire.startedAt ? ((finalWire.endedAt || Date.now()) - finalWire.startedAt) : 0,
                        outputChars: currentTurnOutput.length,
                        thoughtsChars: latestTurnThoughts.length,
                        imageCount: currentTurnImages.length
                    };
                    const telemetryJson = JSON.stringify(telemetry);
                    hostLog('TURN_SETTLE', stepLabel + ' settled | ' + telemetryJson + ' | tail=' + JSON.stringify(currentTurnOutput.slice(-100)));

                    const exportedImages = currentTurnImages.map(img => ({
                        fileName: img.fileName,
                        mimeType: img.mimeType,
                        dataUrl: img.dataUrl,
                        source: img.source
                    }));

                    if (exportedImages.length > 0 && window.OmniAutomator && window.OmniAutomator.onPuppetTurnImage) {
                        for (let idx = 0; idx < exportedImages.length; idx++) {
                            const im = exportedImages[idx];
                            try {
                                window.OmniAutomator.onPuppetTurnImage(
                                    String(idx),
                                    String(im.fileName || ('generated_image_' + (idx + 1) + '.png')),
                                    String(im.mimeType || 'image/png'),
                                    String(im.dataUrl || '')
                                );
                            } catch(imgErr) {
                                hostLog('IMG_SHIP_ERR', 'Failed shipping image #' + idx + ': ' + imgErr.message);
                            }
                        }
                    }

                    try {
                        if (window.OmniAutomator && window.OmniAutomator.onTurnUrl) {
                            window.OmniAutomator.onTurnUrl(window.location.href || '');
                        }
                    } catch(_) {}
                    if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnCompleteDetailed) {
                        window.OmniAutomator.onPuppetTurnCompleteDetailed(latestTurnThoughts, currentTurnOutput, finalFinishReason, isTruncated, telemetryJson);
                    } else if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnCompleteWithMeta) {
                        window.OmniAutomator.onPuppetTurnCompleteWithMeta(latestTurnThoughts, currentTurnOutput, finalFinishReason, isTruncated);
                    } else if (window.OmniAutomator && window.OmniAutomator.onPuppetTurnComplete) {
                        window.OmniAutomator.onPuppetTurnComplete(latestTurnThoughts, currentTurnOutput);
                    }

                    const lightImages = keepJsDataUrl
                        ? exportedImages
                        : exportedImages.map(im => ({ fileName: im.fileName, mimeType: im.mimeType, source: im.source }));
                    currentTurnImages.length = 0;
                    seenImageKeys.clear();
                    exportedImages.length = 0;

                    if (releaseImageMemory) {
                        releaseTurnMemory(getModelTurnNodes().slice(baselineModelTurnCount), activeWireToken);
                    } else if (activeWireToken && window.__omniWire && window.__omniWire.purgeTurn) {
                        window.__omniWire.purgeTurn(activeWireToken);
                    }

                    return { thoughts: latestTurnThoughts, output: currentTurnOutput, images: lightImages, finishReason: finalFinishReason, truncated: isTruncated, telemetry: telemetry, error: null };
                },

                swapThread: async function(opts) {
                    opts = opts || {};
                    if (!window.__omniThreadSwap) {
                        const errRes = { ok: false, error: 'Thread swap engine not injected on this session.' };
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetThreadSwapped) {
                            window.OmniAutomator.onPuppetThreadSwapped(false, JSON.stringify(errRes));
                        }
                        return errRes;
                    }
                    if (this.isBusy) {
                        const busyRes = { ok: false, error: 'Session is currently generating a response. Wait before swapping threads.' };
                        if (window.OmniAutomator && window.OmniAutomator.onPuppetThreadSwapped) {
                            window.OmniAutomator.onPuppetThreadSwapped(false, JSON.stringify(busyRes));
                        }
                        return busyRes;
                    }
                    if (opts.clearAttachments !== false) {
                        uploadedAttachmentKeys.clear();
                    }
                    const res = window.__omniThreadSwap.swap(opts);
                    await delay(120);
                    const domModels = document.querySelectorAll('.chat-turn-container.model, ms-chat-turn .chat-turn-container.model, [data-turn-role="Model"]').length;
                    res.domModelTurns = domModels;
                    hostLog('SIM_SWAP', 'Swapped thread -> ' + JSON.stringify(res));
                    if (window.OmniAutomator && window.OmniAutomator.onPuppetThreadSwapped) {
                        window.OmniAutomator.onPuppetThreadSwapped(!!res.ok, JSON.stringify(res));
                    }
                    return res;
                },

                setSystemPrompt: function(sysPrompt) {
                    const res = (window.__omniThreadSwap && window.__omniThreadSwap.setSystemPrompt)
                        ? window.__omniThreadSwap.setSystemPrompt(sysPrompt)
                        : { ok: false, error: 'Thread swap engine not available' };
                    hostLog('SIM_SYS_SET', JSON.stringify(res));
                    if (window.OmniAutomator && window.OmniAutomator.onPuppetSysPromptSet) {
                        window.OmniAutomator.onPuppetSysPromptSet(!!res.ok, JSON.stringify(res));
                    }
                    return res;
                },
                exportThread: function() {
                    const res = (window.__omniThreadSwap && window.__omniThreadSwap.exportThread)
                        ? window.__omniThreadSwap.exportThread()
                        : { ok: false, error: 'Thread swap engine not available' };
                    if (window.OmniAutomator && window.OmniAutomator.onPuppetThreadExported) {
                        window.OmniAutomator.onPuppetThreadExported(!!res.ok, JSON.stringify(res));
                    }
                    return res;
                },

                getThreadDiagnostics: function() {
                    const probe = (window.__omniThreadSwap && window.__omniThreadSwap.probe)
                        ? window.__omniThreadSwap.probe()
                        : { ok: false, error: 'Not injected' };
                    return Object.assign({}, probe, {
                        isBusy: !!this.isBusy,
                        wireHooked: !!(window.__omniWire && window.__omniWire.hasHooked)
                    });
                },
                runBatch: async function(config, steps) {
                    const ready = await this.init();
                    if (!ready) return;

                    await this.configure(config);
                    await randomDelay(800, 1200);

                    if (config.attachments && config.attachments.length > 0) {
                        await injectAttachments(config.attachments, 'Turn 1 Global');
                    }

                    let fullCumulativeOutput = '';
                    let latestTurnThoughts = '';
                    let totalTurnsExecuted = 0;

                    for (let stepIdx = 0; stepIdx < steps.length; stepIdx++) {
                        const currentStep = steps[stepIdx];
                        const stepNum = stepIdx + 1;
                        const maxRepeats = currentStep.isInfinite ? Infinity : (currentStep.repeatCount || 1);
                        let currentRepeat = 0;

                        while (currentRepeat < maxRepeats && !this.aborted) {
                            currentRepeat++;
                            totalTurnsExecuted++;
                            let stepPrefix = (steps.length > 1 ? 'Step ' + stepNum + '. ' : '') + (maxRepeats > 1 ? 'Repeat ' + currentRepeat + '. ' : '');
                            const label = stepPrefix.trim();

                            const result = await this.executeTurn({
                                prompt: currentStep.prompt,
                                attachments: currentStep.attachments,
                                label: label
                            });

                            if (result.error) {
                                if (window.OmniAutomator) window.OmniAutomator.onError(result.error);
                                return;
                            }

                            latestTurnThoughts = result.thoughts;
                            fullCumulativeOutput = fullCumulativeOutput.length > 0
                                ? fullCumulativeOutput + '\n\n--- [Turn ' + totalTurnsExecuted + ': ' + label + '] ---\n' + result.output
                                : result.output;

                            if (window.OmniAutomator) window.OmniAutomator.onProgress(latestTurnThoughts, fullCumulativeOutput);

                            const isLast = (stepIdx === steps.length - 1) && (currentRepeat >= maxRepeats);
                            if (!isLast) {
                                updateStatus((stepPrefix + 'Step completed. Preparing next turn.').trim());
                                await randomDelay(4500, 9000);
                            }
                        }
                    }

                    updateStatus('Solution ready.');
                    if (window.OmniAutomator) window.OmniAutomator.onComplete(latestTurnThoughts, fullCumulativeOutput);
                }
            };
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
    val puppetScript = buildAiStudioPuppetScript()
    return """
        (async function() {
            if (window.__omniAutomating) return;
            window.__omniAutomating = true;

            $puppetScript

            const config = {
                sysTitle: $sysTitle,
                sysPrompt: $sysPrompt,
                thinkingLevel: $thinkingLevel,
                model: $model,
                fallbackEnabled: $fallbackEnabled,
                temporaryChat: $temporaryChat,
                headlessTurbo: true,
                attachments: $attachmentsJson
            };

            const stepsData = $stepsJson;
            const fallbackPrompt = $prompt;
            const steps = (stepsData && Array.isArray(stepsData) && stepsData.length > 0)
                ? stepsData
                : [{ prompt: fallbackPrompt, repeatCount: 1, isInfinite: false, attachments: [] }];

            try {
                await window.__omniPuppet.runBatch(config, steps);
            } catch(e) {
                if (window.OmniAutomator) window.OmniAutomator.onError(e.message);
            } finally {
                window.__omniAutomating = false;
            }
        })();
    """.trimIndent()
}