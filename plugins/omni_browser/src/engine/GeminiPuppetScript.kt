package com.omni.plugin.browser.engine

/**
 * Dedicated Puppet Engine for Google Gemini Consumer Web App (gemini.google.com).
 * Completely separate from AiStudioPuppetScript and ChatGptPuppetScript.
 */
fun buildGeminiPuppetScript(): String {
    return """
        (function() {
            if (window.__omniGeminiPuppet) return;

            const delay = (ms) => new Promise(r => setTimeout(r, ms));
            const randomDelay = (min, max) => delay(Math.floor(Math.random() * (max - min + 1) + min));

            const DISMISS_DICTIONARY = [
                'got it', 'dismiss', 'i understand', 'accept', 'accept all', 'agree',
                'close', 'not now', 'no thanks', 'maybe later', 'continue', 'skip'
            ];

            function hostLog(tag, msg) {
                try {
                    if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onLog) {
                        window.OmniGeminiAutomator.onLog(tag, String(msg));
                    }
                } catch(_) {}
            }

            function updateStatus(msg) {
                hostLog('STATUS', msg);
                try {
                    if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onStatus) {
                        window.OmniGeminiAutomator.onStatus(String(msg));
                    }
                } catch(_) {}
            }

            function isElementVisible(el) {
                if (!el) return false;
                const rect = el.getBoundingClientRect();
                const st = window.getComputedStyle(el);
                return rect.width > 0 && rect.height > 0 && st.visibility !== 'hidden' && st.display !== 'none';
            }

            async function waitForEl(selector, timeoutMs, intervalMs) {
                const step = intervalMs || 30;
                const maxTries = Math.max(1, Math.ceil((timeoutMs || 2000) / step));
                for (let i = 0; i < maxTries; i++) {
                    const el = document.querySelector(selector);
                    if (el && isElementVisible(el)) return el;
                    await delay(step);
                }
                return null;
            }

            async function dismissInterstitials() {
                try {
                    const dialogs = document.querySelectorAll('mat-dialog-container, .mat-mdc-dialog-container, [role="dialog"], [aria-modal="true"]');
                    for (const dlg of dialogs) {
                        if (!isElementVisible(dlg)) continue;
                        const btns = Array.from(dlg.querySelectorAll('button, [role="button"]'));
                        for (const btn of btns) {
                            if (!isElementVisible(btn)) continue;
                            const txt = (btn.textContent || '').trim().toLowerCase();
                            const aria = (btn.getAttribute('aria-label') || '').trim().toLowerCase();
                            if (DISMISS_DICTIONARY.some(d => txt === d || aria === d || aria.includes('close') || aria.includes('dismiss'))) {
                                hostLog('INTERSTITIAL', 'Dismissing Gemini modal via "' + (txt || aria) + '"');
                                btn.click();
                                await delay(250);
                                break;
                            }
                        }
                    }
                } catch(e) {
                    hostLog('INTERSTITIAL_ERR', e.message);
                }
            }

            function findQuillEditor() {
                const selectors = [
                    'rich-textarea .ql-editor[role="textbox"]',
                    'div.ql-editor[aria-label="Enter a prompt for Gemini"]',
                    'div[aria-label="Enter a prompt for Gemini"][role="textbox"]',
                    'rich-textarea [contenteditable="true"]'
                ];
                for (const sel of selectors) {
                    const el = document.querySelector(sel);
                    if (el && isElementVisible(el)) return el;
                }
                return null;
            }

            function findSendButton() {
                const selectors = [
                    'button[aria-label="Send message"]',
                    'button[aria-label="Submit"]',
                    'button.send-button',
                    'button.branded-send-primary-button',
                    'button.submit-button'
                ];
                for (const sel of selectors) {
                    const btn = document.querySelector(sel);
                    if (btn && isElementVisible(btn)) return btn;
                }
                return null;
            }

            function findStopButton() {
                const selectors = [
                    'button[aria-label="Stop response"]',
                    'button[aria-label="Cancel send"]',
                    'button.stop-button'
                ];
                for (const sel of selectors) {
                    const btn = document.querySelector(sel);
                    if (btn && isElementVisible(btn)) return btn;
                }
                return null;
            }

            function isButtonReady(btn) {
                if (!btn) return false;
                if (btn.disabled || btn.hasAttribute('disabled')) return false;
                if (btn.getAttribute('aria-disabled') === 'true') return false;
                if (btn.classList.contains('disabled') || btn.classList.contains('mat-mdc-button-disabled')) return false;
                return true;
            }

            function checkUiGenerating() {
                return !!findStopButton();
            }

            function isTemporaryChatActive() {
                if (document.querySelector('button[aria-label="Turn off temporary chat"]')) return true;
                try {
                    if (window.location.search.indexOf('temporary') !== -1) return true;
                } catch(_) {}
                return false;
            }

            function injectQuillText(el, text) {
                try {
                    el.focus();
                    el.click();

                    // Clear existing blank/draft state & insert cleanly via execCommand for Quill sync
                    const sel = window.getSelection();
                    const range = document.createRange();
                    range.selectNodeContents(el);
                    sel.removeAllRanges();
                    sel.addRange(range);

                    let inserted = false;
                    try {
                        inserted = document.execCommand('insertText', false, text);
                    } catch(_) {}

                    if (!inserted) {
                        el.innerHTML = '';
                        const p = document.createElement('p');
                        p.textContent = text;
                        el.appendChild(p);
                        el.classList.remove('ql-blank');
                        el.dispatchEvent(new InputEvent('input', {
                            bubbles: true,
                            cancelable: true,
                            inputType: 'insertText',
                            data: text
                        }));
                    }
                    el.classList.remove('ql-blank');
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                } catch(e) {
                    hostLog('INJECT_ERR', 'Quill inject failed: ' + e.message);
                    try { el.textContent = text; } catch(_) {}
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                }
            }

            function prepareFileList(attachmentsList) {
                const dt = new DataTransfer();
                for (const att of attachmentsList) {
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
                    } catch (e) {
                        hostLog('ATTACHMENTS_ERR', 'Failed preparing ' + att.name + ': ' + e.message);
                    }
                }
                return dt;
            }

            const uploadedKeys = new Set();
            async function injectAttachments(attachmentsList, label) {
                if (!attachmentsList || !Array.isArray(attachmentsList) || attachmentsList.length === 0) return;
                const uniqueList = attachmentsList.filter(att => {
                    const key = (att.name || 'file') + '_' + (att.data ? att.data.length : 0);
                    if (uploadedKeys.has(key)) return false;
                    uploadedKeys.add(key);
                    return true;
                });
                if (uniqueList.length === 0) return;

                updateStatus(label + ': Uploading ' + uniqueList.length + ' file(s)...');
                const dt = prepareFileList(uniqueList);
                if (dt.files.length === 0) return;

                let fileInput = document.querySelector('input[type="file"]');

                // Gemini mounts/triggers <input type="file"> dynamically via Upload & tools menu
                if (!fileInput) {
                    let capturedInput = null;
                    const origInputClick = HTMLInputElement.prototype.click;
                    HTMLInputElement.prototype.click = function() {
                        if (this.type === 'file') {
                            capturedInput = this;
                            hostLog('ATTACHMENTS', 'Intercepted dynamic file input click cleanly.');
                            return;
                        }
                        return origInputClick.apply(this, arguments);
                    };

                    try {
                        const uploadToolsBtn = document.querySelector('button[aria-label="Upload & tools"]');
                        if (uploadToolsBtn && isElementVisible(uploadToolsBtn)) {
                            uploadToolsBtn.click();
                            await waitForEl('button[aria-label*="Upload files"], button[aria-label*="Add photos"], [role="menuitem"]', 1500, 25);
                            const menuItems = Array.from(document.querySelectorAll('button[role="menuitem"], [mat-menu-item], button[aria-label*="Upload files"], button[aria-label*="Add photos"], button[aria-label*="Files"]'));
                            const uploadOpt = menuItems.find(el => {
                                const txt = (el.textContent || '').toLowerCase();
                                const aria = (el.getAttribute('aria-label') || '').toLowerCase();
                                return aria.includes('upload files') || aria.includes('add photos') || txt.includes('upload files') || txt.includes('add photos');
                            });
                            if (uploadOpt) {
                                uploadOpt.click();
                                await delay(200);
                            } else {
                                document.body.click();
                            }
                        }
                        fileInput = capturedInput || document.querySelector('input[type="file"]');
                    } finally {
                        HTMLInputElement.prototype.click = origInputClick;
                    }
                }

                if (fileInput) {
                    fileInput.files = dt.files;
                    fileInput.dispatchEvent(new Event('change', { bubbles: true }));
                    fileInput.dispatchEvent(new Event('input', { bubbles: true }));
                } else {
                    // Fallback: Drag & drop directly onto composer surface
                    const target = findQuillEditor() || document.body;
                    target.dispatchEvent(new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt }));
                }

                await randomDelay(900, 1400);
                let waitTicks = 0;
                const maxTicks = Math.max(60, uniqueList.length * 30);
                while (waitTicks < maxTicks) {
                    const uploading = document.querySelector('mat-progress-bar, mat-spinner, [role="progressbar"]');
                    if (!uploading) break;
                    await delay(400);
                    waitTicks++;
                }
                await delay(400);
            }

            function scrapeLastModelResponse() {
                const responses = Array.from(document.querySelectorAll('model-response, model-response-content, .model-response-text'));
                if (responses.length === 0) return '';
                const last = responses[responses.length - 1];
                const content = last.querySelector('message-content, .model-response-text, .markdown') || last;
                return (content.innerText || content.textContent || '').trim();
            }

                        async function blobOrImgToDataUrl(img) {
                const src = img.currentSrc || img.getAttribute('src') || img.src || '';
                if (!src) return null;
                if (src.startsWith('data:image/')) {
                    return src;
                }
                if (src.startsWith('blob:')) {
                    try {
                        const bMap = window.__omniGeminiBlobMap;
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

            async function collectGeminiResponseImages(respContainers) {
                if (!respContainers || respContainers.length === 0) return [];
                const found = [];
                const seenNodes = new Set();
                for (const resp of respContainers) {
                    if (!resp) continue;
                    const imgs = Array.from(resp.querySelectorAll(
                        'generated-image img.image.loaded, generated-image img[src^="blob:"], generated-image img[src^="data:image/"], single-image img.loaded, single-image img[src^="blob:"], single-image img[src^="data:image/"]'
                    ));
                    for (const img of imgs) {
                        if (seenNodes.has(img)) continue;
                        seenNodes.add(img);
                        if (img.getAttribute('data-omni-released') === '1') continue;
                        const src = img.currentSrc || img.getAttribute('src') || img.src || '';
                        if (!src || src.includes('gstatic.com') || img.classList.contains('user-icon') || img.classList.contains('mavatar-image') || img.classList.contains('sparkle-image')) continue;
                        if (src.startsWith('blob:') && !img.classList.contains('loaded') && img.naturalWidth === 0) continue;

                        const dataUrl = await blobOrImgToDataUrl(img);
                        if (!dataUrl || !dataUrl.startsWith('data:image/')) continue;
                        const commaIdx = dataUrl.indexOf(',');
                        if (commaIdx === -1 || dataUrl.length - commaIdx < 64) continue;
                        const header = dataUrl.slice(5, commaIdx);
                        const semiIdx = header.indexOf(';');
                        const mimeType = (semiIdx >= 0 ? header.slice(0, semiIdx) : header).toLowerCase() || 'image/png';
                        const ext = mimeType.includes('jpeg') || mimeType.includes('jpg') ? 'jpg'
                            : (mimeType.includes('webp') ? 'webp'
                            : (mimeType.includes('gif') ? 'gif' : 'png'));
                        found.push({
                            fileName: 'gemini_image_' + (found.length + 1) + '.' + ext,
                            mimeType: mimeType,
                            dataUrl: dataUrl,
                            source: 'dom'
                        });
                    }
                }
                return found;
            }

            function isGeminiGeneratingImage(respContainers) {
                if (checkUiGenerating()) return true;
                if (!respContainers || respContainers.length === 0) return false;
                for (const resp of respContainers) {
                    if (!resp) continue;
                    if (resp.querySelector('chat-loading-animation, mat-progress-spinner, [data-test-id="loading-content-spinner"]')) {
                        return true;
                    }
                    const genBlock = resp.querySelector('generated-image');
                    if (genBlock) {
                        const readyImg = genBlock.querySelector('img.image.loaded, img.loaded');
                        if (!readyImg) return true;
                    }
                }
                return false;
            }

            function releaseGeminiTurnMemory(respContainers, wireToken) {
                try {
                    if (wireToken && window.__omniGeminiWire && window.__omniGeminiWire.purgeTurn) {
                        window.__omniGeminiWire.purgeTurn(wireToken);
                    }
                    const targets = (respContainers && respContainers.length > 0)
                        ? respContainers
                        : Array.from(document.querySelectorAll('model-response'));
                    let released = 0;
                    for (const resp of targets) {
                        if (!resp) continue;
                        resp.querySelectorAll('generated-image img, single-image img').forEach(img => {
                            if (img.getAttribute('data-omni-released') === '1') return;
                            const oldSrc = img.currentSrc || img.getAttribute('src') || img.src || '';
                            img.setAttribute('data-omni-released', '1');
                            img.removeAttribute('srcset');
                            img.src = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7';
                            if (oldSrc.startsWith('blob:') && window.__omniGeminiBlobMap) {
                                window.__omniGeminiBlobMap.delete(oldSrc);
                            }
                            released++;
                        });
                    }
                    if (released > 0) {
                        hostLog('MEM_TRIM', '🧹 Released ' + released + ' Gemini image texture(s) & purged wire/blob buffers.');
                    }
                } catch(e) {
                    hostLog('MEM_TRIM_WARN', 'Memory trim error: ' + e.message);
                }
            }

            function closeActiveOverlays() {
                try {
                    const backdrop = document.querySelector('.cdk-overlay-backdrop');
                    if (backdrop) backdrop.click();
                    else document.body.click();
                } catch(_) {}
            }
            window.__omniGeminiPuppet = {
                isConfigured: false,
                isBusy: false,
                aborted: false,
                _createImageMode: false,

                abort: function() {
                    this.aborted = true;
                    this.isBusy = false;
                    const stopBtn = findStopButton();
                    if (stopBtn) stopBtn.click();
                    hostLog('PUPPET', 'Gemini puppet execution aborted.');
                },

                init: async function() {
                    hostLog('PUPPET_INIT', 'Initializing Gemini Puppet Engine...');
                    const href = window.location.href;
                    if (href.includes('accounts.google.com') || href.includes('/signin/')) {
                        const authErr = 'Not logged into Google Gemini on this profile. Please sign in to gemini.google.com first.';
                        hostLog('AUTH_ERR', authErr);
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetReady) {
                            window.OmniGeminiAutomator.onPuppetReady(false, authErr);
                        }
                        return false;
                    }

                    await dismissInterstitials();
                    let attempts = 0;
                    let editor = null;
                    while (attempts < 700) {
                        if (attempts % 20 === 0) await dismissInterstitials();
                        editor = findQuillEditor();
                        if (editor) break;
                        await delay(50);
                        attempts++;
                    }

                    if (!editor) {
                        const err = 'Failed to locate Gemini Quill composer after 35s.';
                        hostLog('MOUNT_ERR', err);
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetReady) {
                            window.OmniGeminiAutomator.onPuppetReady(false, err);
                        }
                        return false;
                    }

                    await delay(100);
                    hostLog('PUPPET_INIT', 'Gemini Quill composer mounted and ready!');
                    if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetReady) {
                        window.OmniGeminiAutomator.onPuppetReady(true, 'Ready');
                    }
                    return true;
                },

                configure: async function(opts) {
                    opts = opts || {};
                    const TARGET_MODEL = (opts.model || '').trim();
                    const TEMPORARY_CHAT = opts.temporaryChat;
                    const HEADLESS_TURBO = opts.headlessTurbo === true;
                    const RAW_AR = (opts.aspectRatio !== undefined && opts.aspectRatio !== null) ? String(opts.aspectRatio).trim() : '';
                    const CREATE_IMAGE = opts.createImage === true ||
                        opts.tool === 'create_image' ||
                        opts.tool === 'create_images' ||
                        (RAW_AR.length > 0 && RAW_AR.toLowerCase() !== 'default');
                    const ASPECT_RATIO = RAW_AR || (CREATE_IMAGE ? '16:9' : '');

                    try {
                        if (HEADLESS_TURBO && window.__omniGeminiEnableHeadlessTurbo) {
                            window.__omniGeminiEnableHeadlessTurbo();
                        }

                        await dismissInterstitials();

                        if (typeof TEMPORARY_CHAT === 'boolean') {
                            const curTemp = isTemporaryChatActive();
                            if (TEMPORARY_CHAT !== curTemp) {
                                let tempBtn = document.querySelector(
                                    TEMPORARY_CHAT
                                        ? 'button[aria-label="Turn on temporary chat"]'
                                        : 'button[aria-label="Turn off temporary chat"]'
                                );
                                // If sidebar is collapsed, open Main menu to reveal temporary chat button
                                if (!tempBtn || !isElementVisible(tempBtn)) {
                                    const menuBtn = document.querySelector('button[aria-label="Main menu"], button[aria-label="Open sidebar"]');
                                    if (menuBtn && isElementVisible(menuBtn)) {
                                        menuBtn.click();
                                        await delay(300);
                                        tempBtn = document.querySelector(
                                            TEMPORARY_CHAT
                                                ? 'button[aria-label="Turn on temporary chat"]'
                                                : 'button[aria-label="Turn off temporary chat"]'
                                        );
                                    }
                                }
                                if (tempBtn && isElementVisible(tempBtn)) {
                                    hostLog('TEMP_CHAT', (TEMPORARY_CHAT ? 'Enabling' : 'Disabling') + ' Gemini Temporary Chat...');
                                    tempBtn.click();
                                    await delay(400);
                                } else {
                                    hostLog('TEMP_CHAT', 'Temporary Chat toggle button not found in current state.');
                                }
                            }
                        }

                        if (TARGET_MODEL && TARGET_MODEL.toLowerCase() !== 'default') {
                            try {
                                const pickerBtn = document.querySelector(
                                    'button[aria-label*="Open mode picker"], [data-test-id="bard-mode-menu-button"] button, bard-mode-switcher button'
                                );
                                if (pickerBtn && isElementVisible(pickerBtn)) {
                                    const curLabel = (pickerBtn.innerText || pickerBtn.getAttribute('aria-label') || '').toLowerCase();
                                    const targetLower = TARGET_MODEL.toLowerCase();
                                    if (!curLabel.includes(targetLower)) {
                                        hostLog('MODEL', 'Opening Gemini mode picker for: ' + TARGET_MODEL);
                                        pickerBtn.click();
                                        await waitForEl('button.bard-mode-list-button[role="menuitem"], .mat-mdc-menu-panel [role="menuitem"]', 1500, 25);
                                        const items = Array.from(document.querySelectorAll('button.bard-mode-list-button[role="menuitem"], .mat-mdc-menu-panel [role="menuitem"]'));
                                        const match = items.find(el => {
                                            const titleEl = el.querySelector('[data-test-id="bard-mode-menu-title"], .title') || el;
                                            return (titleEl.innerText || el.innerText || '').toLowerCase().includes(targetLower);
                                        });
                                        if (match) {
                                            match.click();
                                            hostLog('MODEL', 'Selected Gemini mode: ' + (match.innerText || '').trim());
                                            await delay(250);
                                        } else {
                                            document.body.click();
                                        }
                                    }
                                }
                            } catch(e) {
                                hostLog('MODEL_WARN', 'Mode switch skipped: ' + e.message);
                            }
                        }

                                                if (CREATE_IMAGE) {
                            this._createImageMode = true;
                            try {
                                let arChip = document.querySelector('button[aria-label="Aspect ratio"]');
                                if (!arChip || !isElementVisible(arChip)) {
                                    const uploadToolsBtn = document.querySelector('button[aria-label="Upload & tools"]');
                                    if (uploadToolsBtn && isElementVisible(uploadToolsBtn)) {
                                        hostLog('TOOL', 'Opening Upload & tools sheet to enable Create image...');
                                        uploadToolsBtn.click();
                                        await waitForEl('mat-bottom-sheet-container[aria-label="Upload and tools menu"], mat-bottom-sheet-container, mat-list-item[aria-label="Create image"]', 1500, 30);
                                        await delay(150);

                                        const createImgItem = document.querySelector('mat-list-item[aria-label="Create image"]') ||
                                            Array.from(document.querySelectorAll('gem-list-item[role="menuitem"], mat-list-item')).find(el => {
                                                const aria = (el.getAttribute('aria-label') || '').toLowerCase();
                                                const txt = (el.textContent || '').trim().toLowerCase();
                                                return aria === 'create image' || txt === 'create image' || txt.startsWith('create image');
                                            });

                                        if (createImgItem && isElementVisible(createImgItem)) {
                                            const isSelected = createImgItem.classList.contains('gem-list-item-selected') ||
                                                !!createImgItem.querySelector('.gem-list-item-selected') ||
                                                createImgItem.getAttribute('aria-selected') === 'true';
                                            if (!isSelected) {
                                                hostLog('TOOL', 'Toggling Create image ON...');
                                                createImgItem.click();
                                                await delay(300);
                                            } else {
                                                hostLog('TOOL', 'Create image already selected.');
                                                closeActiveOverlays();
                                                await delay(180);
                                            }
                                        } else {
                                            hostLog('TOOL_WARN', 'Create image item not found in Upload & tools; skipping.');
                                            closeActiveOverlays();
                                            await delay(150);
                                        }
                                    }
                                }
                            } catch(e) {
                                hostLog('TOOL_WARN', 'Create image toggle skipped: ' + e.message);
                                closeActiveOverlays();
                            }
                        } else if (opts.createImage === false) {
                            this._createImageMode = false;
                        }

                        if (ASPECT_RATIO && ASPECT_RATIO.toLowerCase() !== 'default') {
                            try {
                                const arBtn = await waitForEl('button[aria-label="Aspect ratio"]', 1200, 40);
                                if (arBtn && isElementVisible(arBtn)) {
                                    const curArTxt = (arBtn.innerText || arBtn.textContent || '').trim().toLowerCase();
                                    const targetArLower = ASPECT_RATIO.toLowerCase();
                                    if (!curArTxt.includes(targetArLower)) {
                                        hostLog('SETTINGS', 'Opening Aspect ratio menu for: ' + ASPECT_RATIO);
                                        arBtn.click();
                                        await waitForEl('.cdk-overlay-container [role="menuitem"], .cdk-overlay-container [role="menuitemradio"], .cdk-overlay-container button.mat-mdc-menu-item, .cdk-overlay-container [role="option"]', 1200, 30);
                                        await delay(120);
                                        const optsEls = Array.from(document.querySelectorAll('.cdk-overlay-container [role="menuitem"], .cdk-overlay-container [role="menuitemradio"], .cdk-overlay-container button.mat-mdc-menu-item, .cdk-overlay-container [role="option"]'));
                                        let matchOpt = optsEls.find(el => {
                                            const t = (el.innerText || el.textContent || el.getAttribute('aria-label') || '').trim().toLowerCase();
                                            return t.includes(targetArLower);
                                        });
                                        if (!matchOpt && targetArLower === '16:9') {
                                            matchOpt = optsEls.find(el => {
                                                const t = (el.innerText || el.textContent || el.getAttribute('aria-label') || '').trim().toLowerCase();
                                                return t.includes('landscape') || t.includes('widescreen');
                                            });
                                        }
                                        if (matchOpt && isElementVisible(matchOpt)) {
                                            matchOpt.click();
                                            hostLog('SETTINGS', 'Selected Aspect ratio: ' + (matchOpt.innerText || '').trim());
                                            await delay(200);
                                        } else {
                                            hostLog('SETTINGS_WARN', 'Aspect ratio option "' + ASPECT_RATIO + '" not found; skipping.');
                                            closeActiveOverlays();
                                            await delay(150);
                                        }
                                    }
                                } else {
                                    hostLog('SETTINGS', 'Aspect ratio chip not visible; skipping.');
                                }
                            } catch(e) {
                                hostLog('SETTINGS_WARN', 'Aspect ratio selection skipped: ' + e.message);
                                closeActiveOverlays();
                            }
                        }
this.isConfigured = true;
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetConfigured) {
                            window.OmniGeminiAutomator.onPuppetConfigured(true, 'Configured');
                        }
                        return true;
                    } catch(err) {
                        hostLog('CONFIG_ERR', err.message);
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetConfigured) {
                            window.OmniGeminiAutomator.onPuppetConfigured(false, err.message);
                        }
                        return false;
                    }
                },

                newChat: async function(opts) {
                    opts = opts || {};
                    const wantTemp = opts.temporaryChat;
                    hostLog('NEW_CHAT', 'Starting fresh Gemini chat (temporaryChat=' + wantTemp + ')...');
                    this._createImageMode = false;
                    if (window.__omniGeminiWire && window.__omniGeminiWire.resetAll) {
                        window.__omniGeminiWire.resetAll();
                    }
                    const newBtn = document.querySelector('[data-test-id="new-chat-button"] a, [data-test-id="new-chat-button"], a[aria-label="New chat"], [data-test-id="side-nav-sparkle-button"]');
                    if (newBtn && isElementVisible(newBtn)) {
                        newBtn.click();
                        await delay(300);
                        let ticks = 0;
                        while (ticks < 80) {
                            if (findQuillEditor() && document.querySelectorAll('model-response').length === 0) {
                                break;
                            }
                            await delay(50);
                            ticks++;
                        }
                        if (typeof wantTemp === 'boolean') {
                            await this.configure({ temporaryChat: wantTemp });
                        }
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetNewChat) {
                            window.OmniGeminiAutomator.onPuppetNewChat(true, 'Ready');
                        }
                        return true;
                    }

                    window.location.href = 'https://gemini.google.com/app';
                    return true;
                },

                executeTurn: async function(turnOpts) {
                    turnOpts = turnOpts || {};
                    const prompt = turnOpts.prompt || '';
                    const attachments = turnOpts.attachments || [];
                    const stepLabel = turnOpts.label || 'Turn';
                    const useDeltaMode = !!turnOpts.deltaMode;
                    const expectImage = !!turnOpts.expectImage || !!this._createImageMode;
                    const releaseImageMemory = turnOpts.releaseImageMemory !== false;
                    const keepJsDataUrl = !!turnOpts.keepJsDataUrl;
                    this.aborted = false;
                    this.isBusy = true;

                    updateStatus(stepLabel + ': Submitting prompt...');
                    const wireTurnToken = (window.__omniGeminiWire && window.__omniGeminiWire.beginTurn) ? window.__omniGeminiWire.beginTurn() : 0;
                    const baselineResponseCount = document.querySelectorAll('model-response').length;

                    if (attachments && Array.isArray(attachments) && attachments.length > 0) {
                        await injectAttachments(attachments, stepLabel);
                    }

                    let editor = null;
                    for (let i = 0; i < 60; i++) {
                        editor = findQuillEditor();
                        if (editor) break;
                        await delay(50);
                    }

                    if (!editor) {
                        this.isBusy = false;
                        const err = 'Gemini Quill composer not found.';
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnError) {
                            window.OmniGeminiAutomator.onPuppetTurnError(err);
                        }
                        return { thoughts: '', output: '', error: err };
                    }

                    if (prompt && prompt.trim().length > 0) {
                        injectQuillText(editor, prompt);
                        await delay(50);
                    }

                    let sendBtn = null;
                    for (let w = 0; w < 120; w++) {
                        if (checkUiGenerating()) break;
                        sendBtn = findSendButton();
                        if (sendBtn && isButtonReady(sendBtn)) break;
                        await delay(25);
                    }

                    if (!checkUiGenerating()) {
                        if (sendBtn && isButtonReady(sendBtn)) {
                            hostLog('RUN', 'Clicking Gemini Send button...');
                            sendBtn.click();
                        } else {
                            hostLog('RUN', 'Fallback Enter keydown on Quill...');
                            editor.focus();
                            editor.dispatchEvent(new KeyboardEvent('keydown', {
                                key: 'Enter', code: 'Enter', keyCode: 13, which: 13, shiftKey: false, bubbles: true, cancelable: true
                            }));
                        }
                    }

                    updateStatus(stepLabel + ': Streaming response...');
                    let currentTurnOutput = '';
                    let latestTurnThoughts = '';
                    let currentTurnImages = [];
                    const seenImageKeys = new Set();
                    const mergeGeminiImages = (list) => {
                        if (!Array.isArray(list) || list.length === 0) return false;
                        let added = false;
                        for (const img of list) {
                            if (!img || !img.dataUrl) continue;
                            const comma = img.dataUrl.indexOf(',');
                            const b64 = comma >= 0 ? img.dataUrl.slice(comma + 1) : img.dataUrl;
                            if (b64.length < 64) continue;
                            const key = b64.length + ':' + b64.slice(0, 48) + ':' + b64.slice(-24);
                            if (seenImageKeys.has(key)) continue;
                            seenImageKeys.add(key);
                            currentTurnImages.push({
                                fileName: img.fileName || ('gemini_image_' + (currentTurnImages.length + 1) + '.png'),
                                mimeType: img.mimeType || 'image/png',
                                dataUrl: img.dataUrl,
                                source: img.source || 'dom'
                            });
                            added = true;
                        }
                        return added;
                    };
                    let emittedOutputLen = 0;
                    let emittedThoughtsLen = 0;
                    let totalTicks = 0;
                    let idleTicks = 0;
                    let staticTicks = 0;
                    let usedWire = false;
                    let conversationId = '';
                    const MAX_TICKS = 6000;
                    const MAX_IDLE_TICKS = 360;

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
                        if (!d || (wireTurnToken && d.turnToken !== wireTurnToken)) return;
                        notifyWire();
                    };
                    window.addEventListener('__omniGeminiWireUpdate', onWireEv);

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
                        if (useDeltaMode && window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnDelta) {
                            const dt = latestTurnThoughts.slice(emittedThoughtsLen);
                            const doStr = currentTurnOutput.slice(emittedOutputLen);
                            if (dt.length > 0 || doStr.length > 0) {
                                const isFirstAny = (emittedThoughtsLen === 0 && emittedOutputLen === 0);
                                emittedThoughtsLen = latestTurnThoughts.length;
                                emittedOutputLen = currentTurnOutput.length;
                                window.OmniGeminiAutomator.onPuppetTurnDelta(dt, doStr, isFirstAny);
                            }
                        } else if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnProgress) {
                            if (latestTurnThoughts.length !== emittedThoughtsLen || currentTurnOutput.length !== emittedOutputLen) {
                                emittedThoughtsLen = latestTurnThoughts.length;
                                emittedOutputLen = currentTurnOutput.length;
                                window.OmniGeminiAutomator.onPuppetTurnProgress(latestTurnThoughts, currentTurnOutput);
                            }
                        }
                    }

                    try {
                        while (totalTicks < MAX_TICKS && !this.aborted) {
                            const preWire = (wireTurnToken && window.__omniGeminiWire) ? window.__omniGeminiWire.getTurn(wireTurnToken) : null;
                            if (!preWire || !preWire.done) {
                                await waitForWireOrTick(200);
                            }
                            totalTicks++;
                            idleTicks++;

                            const wire = (wireTurnToken && window.__omniGeminiWire) ? window.__omniGeminiWire.getTurn(wireTurnToken) : null;
                            if (wire) {
                                usedWire = true;
                                if (wire.conversationId) conversationId = wire.conversationId;
                                if (wire.thoughts && wire.thoughts.length > latestTurnThoughts.length) {
                                    latestTurnThoughts = wire.thoughts;
                                    idleTicks = 0;
                                }
                                if (wire.output && wire.output.length > currentTurnOutput.length) {
                                    currentTurnOutput = wire.output;
                                    idleTicks = 0;
                                }

                                emitTurnUpdate();

                                if (wire.error) {
                                    this.isBusy = false;
                                    if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnError) {
                                        window.OmniGeminiAutomator.onPuppetTurnError(wire.error);
                                    }
                                    return { thoughts: latestTurnThoughts, output: currentTurnOutput, conversationId: conversationId, error: wire.error };
                                }

                                if (wire.done) {
                                    const newResponses = Array.from(document.querySelectorAll('model-response')).slice(baselineResponseCount);
                                    const domImgsNow = await collectGeminiResponseImages(newResponses);
                                    if (domImgsNow.length > 0) mergeGeminiImages(domImgsNow);

                                    const lowerOut = currentTurnOutput.toLowerCase();
                                    const looksLikeImageGen = expectImage ||
                                        lowerOut.includes('creating your image') ||
                                        lowerOut.includes('generating your image') ||
                                        lowerOut.includes('generating an image') ||
                                        newResponses.some(r => !!r.querySelector('generated-image')) ||
                                        isGeminiGeneratingImage(newResponses);

                                    if (looksLikeImageGen && currentTurnImages.length === 0) {
                                        hostLog('WIRE_IMG_WAIT', 'Gemini text stream done, waiting for generated blob image to finish rendering...');
                                        let imgWaitTicks = 0;
                                        let imgIdleAfterUi = 0;
                                        while (imgWaitTicks < 180 && !this.aborted) {
                                            await delay(250);
                                            imgWaitTicks++;
                                            const curResps = Array.from(document.querySelectorAll('model-response')).slice(baselineResponseCount);
                                            const scrapedTxt = scrapeLastModelResponse();
                                            if (scrapedTxt.length > currentTurnOutput.length) {
                                                currentTurnOutput = scrapedTxt;
                                                emitTurnUpdate();
                                            }
                                            const imgs = await collectGeminiResponseImages(curResps);
                                            if (imgs.length > 0 && mergeGeminiImages(imgs)) {
                                                hostLog('WIRE_IMG_READY', 'Captured ' + currentTurnImages.length + ' Gemini blob image(s) after ' + (imgWaitTicks * 250) + 'ms.');
                                                break;
                                            }
                                            if (!isGeminiGeneratingImage(curResps)) {
                                                imgIdleAfterUi++;
                                                if (imgIdleAfterUi >= 10) break;
                                            } else {
                                                imgIdleAfterUi = 0;
                                            }
                                        }
                                    }

                                    if (currentTurnOutput.trim().length > 0 || currentTurnImages.length > 0) {
                                        hostLog('WIRE_STOP', 'Gemini wire stream completed (' + wire.transport + ', chunks=' + wire.chunkCount + ', len=' + currentTurnOutput.length + ', imgs=' + currentTurnImages.length + ')');
                                        break;
                                    } else {
                                        await delay(250);
                                        const fbResps = Array.from(document.querySelectorAll('model-response')).slice(baselineResponseCount);
                                        const fbTxt = scrapeLastModelResponse();
                                        if (fbTxt.length > currentTurnOutput.length) currentTurnOutput = fbTxt;
                                        const fbImgs = await collectGeminiResponseImages(fbResps);
                                        if (fbImgs.length > 0) mergeGeminiImages(fbImgs);
                                        emitTurnUpdate();
                                        if (currentTurnOutput.trim().length > 0 || currentTurnImages.length > 0) break;
                                    }
                                }

                                if (wire.active) {
                                    continue;
                                }
                            }

                            // Fallback DOM scraping if wire stream wasn't caught
                            if (!usedWire) {
                                const newResponses = Array.from(document.querySelectorAll('model-response')).slice(baselineResponseCount);
                                if (newResponses.length > 0) {
                                    const domTxt = scrapeLastModelResponse();
                                    const domImgs = await collectGeminiResponseImages(newResponses);
                                    const gotNewImg = domImgs.length > 0 && mergeGeminiImages(domImgs);
                                    if (domTxt.length > currentTurnOutput.length || gotNewImg) {
                                        if (domTxt.length > currentTurnOutput.length) currentTurnOutput = domTxt;
                                        idleTicks = 0;
                                        staticTicks = 0;
                                        emitTurnUpdate();
                                    } else if ((currentTurnOutput.length > 0 || currentTurnImages.length > 0) && !isGeminiGeneratingImage(newResponses)) {
                                        staticTicks++;
                                        if (staticTicks >= 10) break;
                                    }
                                }
                            }

                            if (!currentTurnOutput && !latestTurnThoughts && currentTurnImages.length === 0 && idleTicks >= MAX_IDLE_TICKS) {
                                const timeoutErr = 'Gemini response timed out with no output.';
                                this.isBusy = false;
                                if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnError) {
                                    window.OmniGeminiAutomator.onPuppetTurnError(timeoutErr);
                                }
                                return { thoughts: '', output: '', images: [], conversationId: conversationId, error: timeoutErr };
                            }
                        }
                    } finally {
                        window.removeEventListener('__omniGeminiWireUpdate', onWireEv);
                    }

                    // Final settle check for any late-mounted blob images
                    const finalResponses = Array.from(document.querySelectorAll('model-response')).slice(baselineResponseCount);
                    try {
                        const finalImgs = await collectGeminiResponseImages(finalResponses);
                        if (finalImgs.length > 0) mergeGeminiImages(finalImgs);
                    } catch(_) {}

                    this.isBusy = false;
                    if (this.aborted) {
                        return { thoughts: latestTurnThoughts, output: currentTurnOutput, images: [], conversationId: conversationId, error: 'Aborted' };
                    }
                    if (currentTurnOutput.trim().length === 0 && currentTurnImages.length === 0) {
                        const emptyErr = 'Gemini generation ended with empty output.';
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnError) {
                            window.OmniGeminiAutomator.onPuppetTurnError(emptyErr);
                        }
                        return { thoughts: latestTurnThoughts, output: '', images: [], conversationId: conversationId, error: emptyErr };
                    }

                    const exportedImages = currentTurnImages.map(img => ({
                        fileName: img.fileName,
                        mimeType: img.mimeType,
                        dataUrl: img.dataUrl,
                        source: img.source
                    }));

                    if (exportedImages.length > 0 && window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnImage) {
                        for (let idx = 0; idx < exportedImages.length; idx++) {
                            const im = exportedImages[idx];
                            try {
                                window.OmniGeminiAutomator.onPuppetTurnImage(
                                    String(idx),
                                    String(im.fileName || ('gemini_image_' + (idx + 1) + '.png')),
                                    String(im.mimeType || 'image/png'),
                                    String(im.dataUrl || '')
                                );
                            } catch(imgErr) {
                                hostLog('IMG_SHIP_ERR', 'Failed shipping Gemini image #' + idx + ': ' + imgErr.message);
                            }
                        }
                    }

                    try {
                        if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onTurnMeta) {
                            window.OmniGeminiAutomator.onTurnMeta(
                                window.location.href || '',
                                isTemporaryChatActive() ? '' : (conversationId || '')
                            );
                        }
                    } catch(_) {}
                    if (window.OmniGeminiAutomator && window.OmniGeminiAutomator.onPuppetTurnComplete) {
                        window.OmniGeminiAutomator.onPuppetTurnComplete(latestTurnThoughts, currentTurnOutput);
                    }

                    const lightImages = keepJsDataUrl
                        ? exportedImages
                        : exportedImages.map(im => ({ fileName: im.fileName, mimeType: im.mimeType, source: im.source }));
                    currentTurnImages.length = 0;
                    seenImageKeys.clear();
                    exportedImages.length = 0;

                    if (releaseImageMemory) {
                        releaseGeminiTurnMemory(finalResponses, wireTurnToken);
                    } else if (wireTurnToken && window.__omniGeminiWire && window.__omniGeminiWire.purgeTurn) {
                        window.__omniGeminiWire.purgeTurn(wireTurnToken);
                    }

                    return { thoughts: latestTurnThoughts, output: currentTurnOutput, images: lightImages, conversationId: conversationId, error: null };
                }
            };
        })();
    """.trimIndent()
}